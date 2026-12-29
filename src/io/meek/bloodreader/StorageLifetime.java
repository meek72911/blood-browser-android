package io.meek.bloodreader;

import java.io.IOException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import io.meek.bloodreader.RouteGate.Approved;

/** Process-wide foreground storage reservation. No executor, UI or transport.
 * Call maintain() on a storage worker while pending(). A failed cleanup needs retry(). */
final class StorageLifetime implements AutoCloseable {
    interface Store {
        CacheDisk open()throws IOException;
        void clear()throws IOException; // unconditionally purge both records and alias
    }
    enum State { PURGE, DRAIN, FAILED, OFF, OPEN, ON, COOKIES, CLOSED }
    enum Navigation { GO, RELOAD }
    static final class Visit {
        final CacheOwner owner;
        final SecureHttps.Cancellation cancellation=new SecureHttps.Cancellation();
        final boolean forceReload;
        private Visit(CacheDisk disk,Navigation action){
            owner=disk==null?null:disk.owner;
            forceReload=action==Navigation.RELOAD;
        }
    }
    static final class Reservation {
        private volatile FirstPartySession.Boundary boundary=FirstPartySession.Boundary.NORMAL_CACHE_OFF;
        private FirstPartySession session;
        FirstPartySession session(){return session;}
        private void revoke(){
            boundary=FirstPartySession.Boundary.REVOKED;
            if(session!=null)session.close();
        }
    }
    private static final AtomicBoolean CLAIMED=new AtomicBoolean();
    static StorageLifetime acquire(Store store){
        return store!=null&&CLAIMED.compareAndSet(false,true)?new StorageLifetime(store):null;
    }
    private final Store store;
    private State state=State.PURGE;
    private boolean foreground,closing,working;
    private CacheDisk disk;
    private Visit visit;
    private Reservation cookies;
    private StorageLifetime(Store store){this.store=store;}
    synchronized CacheOwner owner(){return state==State.ON&&disk!=null?disk.owner:null;}
    synchronized boolean reserved(){return cookies!=null;}
    synchronized State state(){return state;}
    synchronized boolean pending(){return !working&&(state==State.PURGE||state==State.OPEN);}
    private boolean idle(){
        return !closing&&foreground&&!working&&visit==null&&cookies==null;
    }
    synchronized void resumeNormal(){if(!closing)foreground=true;}
    synchronized boolean enableCache(){
        if(!idle()||state!=State.OFF)return false;
        state=State.OPEN;return true;
    }
    /** Anonymous document actions only. A denied action must never fall through to a bare GET. */
    synchronized Visit begin(Navigation action){
        if(action==null||!idle()||(state!=State.OFF&&state!=State.ON))return null;
        if(state==State.ON&&!disk.owner.session.active()){clear();return null;}
        return visit=new Visit(disk,action);
    }
    /** Ack after the last callback and any live transfer have been drained. */
    synchronized void drained(Visit done){
        if(done!=null&&done==visit){done.cancellation.cancel();visit=null;retireIfReady();}
    }
    synchronized Reservation reserve(Approved top,Object document,FirstPartySession.Source source,
                                     boolean sensitive,LongSupplier wall,LongSupplier elapsed){
        if(!idle()||state!=State.OFF)return null;
        Reservation r=new Reservation();
        r.session=FirstPartySession.start(top,document,source,sensitive,()->r.boundary,wall,elapsed);
        if(r.session==null)return null;
        state=State.COOKIES;return cookies=r;
    }
    /** Ack only after revoking, draining the sender and discarding all personalized UI state. */
    synchronized void drained(Reservation done){
        if(done==null||done!=cookies)return;
        done.revoke();cookies=null;
        if(state==State.COOKIES)state=State.OFF;
        retireIfReady();
    }
    synchronized void clear(){
        if(state==State.CLOSED)return;
        if(cookies!=null)cookies.revoke();
        if(visit!=null)visit.cancellation.cancel();
        if(disk!=null)disk.owner.session.close();
        if(state!=State.FAILED)state=State.PURGE;
    }
    synchronized void pause(){foreground=false;clear();}
    @Override public synchronized void close(){closing=true;pause();}
    synchronized boolean retry(){
        if(working||state!=State.FAILED)return false;
        state=State.PURGE;return true;
    }
    private void retireIfReady(){
        if(state==State.OFF&&(cookies!=null||visit!=null))state=State.DRAIN;
        if(state==State.DRAIN&&cookies==null&&visit==null)state=State.OFF;
        if(closing&&state==State.OFF&&!working&&cookies==null&&visit==null){
            state=State.CLOSED;
            CLAIMED.set(false);
        }
    }
    /** Exactly one I/O owner. A revoked open can never publish its handle or skip cleanup. */
    void maintain(){
        final boolean open;
        CacheDisk candidate;
        synchronized(this){
            if(!pending())return;
            working=true;open=state==State.OPEN;
            candidate=disk;disk=null;
        }
        boolean success=true;
        if(open){
            try{candidate=store.open();}catch(Exception unavailable){success=false;}
            synchronized(this){
                if(candidate==null||!candidate.owner.session.active())success=false;
                if(success&&state==State.OPEN&&foreground&&!closing){
                    disk=candidate;state=State.ON;working=false;return;
                }
                state=State.PURGE;
            }
        }
        if(candidate!=null)try{candidate.close();}catch(Exception incomplete){success=false;}
        // Even a missing directory does not prove a previous Keystore alias is gone.
        try{store.clear();}catch(Exception incomplete){success=false;}
        synchronized(this){
            working=false;state=success?State.OFF:State.FAILED;
            retireIfReady();
        }
    }
}
