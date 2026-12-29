package io.meek.bloodreader;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** One owner and one injected sealed store per normal profile lifetime.
 * The caller must apply route, tracker and lifecycle checks before and after accessing it. */
final class CacheOwner implements AutoCloseable {
    static final int COUNT=4, BYTES=128*1024;
    // Count ciphertext, including the IV and authentication tag, just like CacheDisk.
    static final int ORIGIN_COUNT=COUNT/2, ORIGIN_BYTES=BYTES/2;
    final SecureHttps.CacheSession session;
    private final LongSupplier clock;
    private final SealedStore store;
    private final Map<String,Entry> index=new LinkedHashMap<>(COUNT,0.75f,true);
    private Ticket pending;
    private Object validating;
    private long lastTime=-1;
    private int size;
    private boolean closed;

    /** The backend handles only random record IDs and ciphertext, never URLs or keys.
     * read must bound its allocation. replace must be atomic or throw. */
    interface Backend {
        void replace(String id,byte[] record) throws IOException;
        byte[] read(String id,int exactSize) throws IOException;
        void remove(String id) throws IOException;
    }

    static final class SealedStore {
        static final int OVERHEAD=28;
        private final Backend backend;
        private SecretKey key;
        private boolean claimed;
        SealedStore(Backend backend,SecretKey key){this.backend=backend;this.key=key;}
        private synchronized boolean claim(){
            if(claimed||backend==null||key==null)return false;
            claimed=true;
            return true;
        }
        private void write(Entry e,byte[] body)throws GeneralSecurityException,IOException{
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.ENCRYPT_MODE,key);
            byte[] iv=c.getIV();
            if(iv.length!=12)throw new IOException("Invalid IV");
            c.updateAAD(e.id.getBytes(StandardCharsets.US_ASCII));
            byte[] record=new byte[e.length];
            System.arraycopy(iv,0,record,0,12);
            if(c.doFinal(body,0,body.length,record,12)!=e.length-12)throw new IOException("Invalid size");
            backend.replace(e.id,record);
        }
        private byte[] read(Entry e)throws GeneralSecurityException,IOException{
            byte[] record=backend.read(e.id,e.length);
            if(record==null||record.length!=e.length)throw new IOException("Record unavailable");
            Cipher c=Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,record,0,12));
            c.updateAAD(e.id.getBytes(StandardCharsets.US_ASCII));
            return c.doFinal(record,12,record.length-12);
        }
    }

    private static final class Entry {
        // A tab can keep this opaque token without retaining the record, URL or validator.
        final Object identity=new Object();
        final String id=UUID.randomUUID().toString();
        final int length;
        final URI url;
        final String origin;
        SecureHttps.ResponsePolicy policy;
        Entry(SecureHttps.Page page,int bytes){
            url=page.url;origin=RouteGate.origin(url);policy=page.policy;length=bytes+SealedStore.OVERHEAD;
        }
    }
    static final class Ticket {
        private final String url;
        private Ticket(String url){this.url=url;}
    }

    CacheOwner(boolean optIn,boolean privateMode,LongSupplier elapsedNanos,SealedStore supplied){
        closed=!optIn||privateMode||elapsedNanos==null||supplied==null||!supplied.claim();
        store=closed?null:supplied;
        clock=elapsedNanos;
        session=new SecureHttps.CacheSession(!closed,privateMode,elapsedNanos);
    }
    private static String key(RouteGate.Approved route)throws IOException{
        if(route==null||route.url.getRawQuery()!=null)return null;
        String raw=route.url.toString();
        if(!route.initial(raw).toASCIIString().equals(raw))return null;
        return raw;
    }
    private void forget(String url)throws IOException{
        Entry e=index.remove(url);
        if(e!=null){size-=e.length;store.backend.remove(e.id);}
    }
    private long prune()throws IOException{
        long now=clock.getAsLong();
        if(now<0||now<lastTime)throw new IOException("Invalid cache clock");
        lastTime=now;
        Iterator<Entry> it=index.values().iterator();
        while(it.hasNext()){
            Entry e=it.next();
            if(!e.policy.reusableFor(session,e.url,now)&&e.policy.revalidationTag(session,e.url,now)==null){
                it.remove();size-=e.length;store.backend.remove(e.id);
            }
        }
        return now;
    }

    static final class Hit {
        final byte[] html;
        final Object recordIdentity;
        private Hit(byte[] bytes,Entry e){html=bytes;recordIdentity=e.identity;}
    }
    byte[] lookup(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive){
        Hit hit=lookupHit(owner,route,sensitive,null);
        return hit==null?null:hit.html;
    }
    /** Return bytes and the matching in-memory identity atomically. Recheck identity after a 304. */
    synchronized Hit lookupHit(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive,
                               Object expected){
        if(closed||owner!=session||sensitive)return null;
        byte[] plain=null;
        try{
            String url=key(route);
            long now=prune();
            Entry e=index.get(url);
            if(e==null||(expected!=null&&e.identity!=expected)||!e.policy.reusableFor(session,e.url,now))return null;
            plain=store.read(e);
            if(e.policy.reusableFor(session,e.url,prune())&&index.get(url)==e)return new Hit(plain,e);
        }catch(Exception failed){close();}
        if(plain!=null)Arrays.fill(plain,(byte)0);
        return null;
    }

    /** A stale ETag is a validation candidate only. This class never sends headers. */
    synchronized String validator(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive){
        if(closed||owner!=session||sensitive)return null;
        try{
            String url=key(route);
            long now=prune();
            Entry e=index.get(url);
            return e==null?null:e.policy.revalidationTag(session,e.url,now);
        }catch(Exception failed){close();return null;}
    }

    interface ValidationWire {
        SecureHttps.ResponsePolicy execute(SecureHttps.Conditional request,SecureHttps.Cancellation cancel)throws IOException;
    }
    /** No network with this monitor held. stillAllowed must be a fast thread-safe live gate,
     * including the initiating profile, route, opt-in, generation and anonymous request policy. */
    boolean refresh(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive,
                    BooleanSupplier stillAllowed,SecureHttps.Cancellation cancel){
        return refresh(owner,route,sensitive,stillAllowed,cancel,SecureHttps::validateConditional);
    }
    private synchronized boolean current(Object token,Entry entry,BooleanSupplier allowed){
        // A synchronous policy check can revoke the session or supersede this request.
        if(closed||!session.active()||validating!=token||!allowed.getAsBoolean())return false;
        return session.active()&&validating==token&&index.get(entry.url.toString())==entry;
    }
    boolean refresh(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive,
                    BooleanSupplier stillAllowed,SecureHttps.Cancellation cancel,ValidationWire wire){
        return refresh(owner,route,sensitive,stillAllowed,cancel,wire,null,null);
    }
    interface Replacement {boolean commit(SecureHttps.Page page)throws IOException;}
    boolean refresh(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive,
                    BooleanSupplier stillAllowed,SecureHttps.Cancellation cancel,ValidationWire wire,
                    Object expected,Replacement replacement){
        final Object token=new Object();
        final Entry entry;
        final String url;
        synchronized(this){
            if(closed||!session.active()||owner!=session||sensitive||stillAllowed==null||cancel==null||wire==null||
               pending!=null||validating!=null||(replacement==null)!=(expected==null))return false;
            try{
                url=key(route);
                if(expected!=null){
                    // Refuse a displaced record before touching its successor, including LRU order.
                    boolean match=false;
                    for(Entry e:index.values())if(e.identity==expected&&e.url.toString().equals(url)){
                        match=true;break;
                    }
                    if(!match)return false;
                }
                long now=prune();
                entry=index.get(url);
                if(entry==null||(expected!=null&&entry.identity!=expected)||
                   entry.policy.revalidationTag(session,entry.url,now)==null)return false;
            }catch(Exception failure){close();return false;}
            validating=token;
        }
        boolean accepted=false;
        try{
            cancel.check();
            SecureHttps.Conditional request=new SecureHttps.Conditional(session,entry.url,entry.policy,
                ()->current(token,entry,stillAllowed));
            SecureHttps.ResponsePolicy next=wire.execute(request,cancel);
            synchronized(this){
                cancel.check();
                if(!current(token,entry,stillAllowed))return false;
                long now=prune();
                if(entry.policy.revalidationTag(session,entry.url,now)==null||
                   !current(token,entry,stillAllowed))return false;
                SecureHttps.Page changed=request.replacement(next);
                if(changed!=null){
                    // Still under the owner lock. The callback uses begin to retire the
                    // exact stale ticket before installing the new representation.
                    return replacement!=null&&replacement.commit(changed);
                }
                if(!request.accepted(next)||!next.reusableFor(session,entry.url,now))return false;
                entry.policy=next;
                accepted=true;
                return true;
            }
        }catch(Exception rejected){return false;}
        finally{
            synchronized(this){
                if(validating==token){
                    validating=null;
                    if(!accepted&&index.get(url)==entry)try{forget(url);}catch(Exception error){close();}
                }
            }
        }
    }

    /** Begin a full GET after a miss or explicit reload. Evict before replacement, including
     * protected requests, so a rejected/no-store reload cannot resurrect prior bytes. */
    synchronized Ticket begin(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive){
        if(closed||!session.active()||owner!=session)return null;
        validating=null;pending=null;
        try{
            String url=key(route);
            if(url==null)return null;
            prune();
            forget(url);
            if(!sensitive&&session.active())pending=new Ticket(url);
            return pending;
        }catch(Exception failed){close();return null;}
    }
    synchronized void cancel(Ticket ticket){if(pending==ticket)pending=null;}

    // Admission runs under the owner monitor. Scan the four access-ordered slots
    // without touching their order. Retained validators consume their full record.
    private String victim(Entry next){
        String oldest=null;
        int count=1, bytes=next.length;
        for(Map.Entry<String,Entry> item:index.entrySet()){
            Entry e=item.getValue();
            if(!e.origin.equals(next.origin))continue;
            if(oldest==null)oldest=item.getKey();
            count++;bytes+=e.length;
            if(count>ORIGIN_COUNT||bytes>ORIGIN_BYTES)return oldest;
        }
        // Only compete with other origins after this origin fits its own budget.
        return index.size()>=COUNT||size+next.length>BYTES?index.keySet().iterator().next():null;
    }

    synchronized boolean commit(Ticket ticket,SecureHttps.Page page,boolean sensitive){
        if(closed||!session.active()||ticket==null||ticket!=pending)return false;
        pending=null;
        byte[] body=null;
        Entry e=null;
        try{
            // begin retired the ticket URL. Only CachedPage may invalidate a separately
            // approved same-origin redirect target. A mismatched reply has no authority.
            if(page==null||page.url==null||!ticket.url.equals(page.url.toString())||
               sensitive||page.noStore||page.hasCsp)return false;
            if(!page.policy.reusableFor(session,page.url,prune()))return false;
            body=NetworkDocument.html(page.contentType,page.text);
            // Oversized pages remain displayable. Never evict a sibling to fit one.
            if(body.length>ORIGIN_BYTES-SealedStore.OVERHEAD)return false;
            e=new Entry(page,body.length);
            String oldest;
            while(session.active()&&(oldest=victim(e))!=null)forget(oldest);
            if(!session.active())return false;
            store.write(e,body);
            if(!page.policy.reusableFor(session,page.url,prune())){
                store.backend.remove(e.id);
                return false;
            }
            index.put(ticket.url,e);
            size+=e.length;
            return true;
        }catch(Exception failed){
            if(e!=null)try{store.backend.remove(e.id);}catch(Exception ignored){}
            close();return false;
        }finally{if(body!=null)Arrays.fill(body,(byte)0);}
    }
    @Override public synchronized void close(){
        if(closed)return;
        closed=true;session.close();pending=null;validating=null;
        store.key=null;
        for(Entry e:index.values())try{store.backend.remove(e.id);}catch(Exception ignored){}
        index.clear();size=0;
    }
}
