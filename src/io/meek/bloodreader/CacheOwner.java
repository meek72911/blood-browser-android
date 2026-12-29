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
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Offline staging only. One owner and one injected sealed store per normal profile lifetime.
 * The caller must apply route, tracker and lifecycle checks before and after accessing it. */
final class CacheOwner implements AutoCloseable {
    static final int COUNT=4, BYTES=128*1024;
    final SecureHttps.CacheSession session;
    private final LongSupplier clock;
    private final SealedStore store;
    private final Map<String,Entry> index=new LinkedHashMap<>(COUNT,0.75f,true);
    private Ticket pending;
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
        final String id=UUID.randomUUID().toString();
        final int length;
        final URI url;
        final SecureHttps.ResponsePolicy policy;
        Entry(SecureHttps.Page page,int bytes){
            url=page.url;policy=page.policy;length=bytes+SealedStore.OVERHEAD;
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

    /** A fresh hit is a new copy of the renderer input. Never serve stale bytes. */
    synchronized byte[] lookup(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive){
        if(closed||owner!=session||sensitive)return null;
        byte[] plain=null;
        try{
            String url=key(route);
            long now=prune();
            Entry e=index.get(url);
            if(e==null||!e.policy.reusableFor(session,e.url,now))return null;
            plain=store.read(e);
            if(e.policy.reusableFor(session,e.url,prune()))return plain;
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

    /** Begin a full GET after a miss or explicit reload. Evict before replacement, including
     * protected requests, so a rejected/no-store reload cannot resurrect prior bytes. */
    synchronized Ticket begin(SecureHttps.CacheSession owner,RouteGate.Approved route,boolean sensitive){
        if(closed||owner!=session)return null;
        pending=null;
        try{
            String url=key(route);
            if(url==null)return null;
            prune();
            forget(url);
            if(!sensitive)pending=new Ticket(url);
            return pending;
        }catch(Exception failed){close();return null;}
    }
    synchronized void cancel(Ticket ticket){if(pending==ticket)pending=null;}

    synchronized boolean commit(Ticket ticket,SecureHttps.Page page,boolean sensitive){
        if(closed||ticket==null||ticket!=pending)return false;
        pending=null;
        byte[] body=null;
        Entry e=null;
        try{
            if(page==null)return false;
            if(sensitive||page.noStore||!ticket.url.equals(page.url.toString())){
                forget(page.url.toString());
                return false;
            }
            if(!page.policy.reusableFor(session,page.url,prune()))return false;
            body=NetworkDocument.html(page.contentType,page.text);
            e=new Entry(page,body.length);
            while(index.size()>=COUNT||size+e.length>BYTES)forget(index.keySet().iterator().next());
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
        closed=true;session.close();pending=null;
        store.key=null;
        for(Entry e:index.values())try{store.backend.remove(e.id);}catch(Exception ignored){}
        index.clear();size=0;
    }
}
