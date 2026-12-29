package io.meek.bloodreader;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import java.io.IOException;
import java.util.concurrent.*;
import java.util.function.Consumer;
import static io.meek.bloodreader.StorageLifetime.State.*;

/** One shared reservation for the anonymous cache and the site panel.
 * UI thread owns admission and revocation. Only STORAGE touches the disk. */
final class PageCache {
    interface Store extends StorageLifetime.Store {}
    private static final ExecutorService STORAGE=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"page-cache-lifecycle");t.setDaemon(true);return t;
    });
    private static StorageLifetime retired; // accessed on STORAGE only
    private final Store store;
    private final Consumer<String> notice;
    private final Handler main=new Handler(Looper.getMainLooper());
    private StorageLifetime gate;
    private boolean busy,closed;
    private int generation;
    final CacheOwner.ValidationWire validationWire;
    PageCache(Store store,Consumer<String> notice){this(store,notice,SecureHttps::validateDocument);}
    PageCache(Store store,Consumer<String> notice,CacheOwner.ValidationWire wire){
        validationWire=wire;this.store=store;this.notice=notice;start();
    }
    static PageCache android(Context app,Consumer<String> notice){
        return new PageCache(new Store(){
            public CacheDisk open()throws IOException{return AndroidCacheDisk.open(app,true,false);}
            public void clear()throws IOException{AndroidCacheDisk.clear(app);}
        },notice);
    }
    private static void retire(StorageLifetime g){
        if(g==null)return;
        g.close();g.maintain();
        if(g.state()!=CLOSED)retired=g;
    }
    private void start(){
        if(closed||busy||gate!=null)return;
        busy=true;
        final int token=++generation;
        STORAGE.execute(()->{
            if(retired!=null){
                if(retired.retry())retired.maintain();
                if(retired.state()==CLOSED)retired=null;
            }
            StorageLifetime g=StorageLifetime.acquire(store);
            if(g!=null)g.maintain(); // unconditional startup purge, even if only the alias survived
            main.post(()->{
                if(closed||token!=generation){STORAGE.execute(()->retire(g));return;}
                busy=false;gate=g;
                if(g!=null)g.resumeNormal();
                if(needsCleanup())notice.accept("Storage unavailable. Retry Clear files.");
            });
        });
    }
    CacheOwner owner(){return gate==null||closed?null:gate.owner();}
    boolean enabled(){return owner()!=null;}
    boolean busy(){return busy||reserved();}
    boolean needsCleanup(){return !closed&&!busy&&(gate==null||gate.state()==FAILED);}
    boolean reserved(){return gate!=null&&gate.reserved();}
    boolean available(){return !closed&&!busy()&&gate!=null&&gate.state()==OFF;}
    StorageLifetime.Reservation reserve(RouteGate.Approved top,Object document){
        if(!available())return null;
        return gate.reserve(top,document,FirstPartySession.Source.DIRECT_PUBLIC_DOCUMENT,false,
                            System::currentTimeMillis,SystemClock::elapsedRealtime);
    }
    void drained(StorageLifetime.Reservation lease){
        if(gate!=null)gate.drained(lease);
    }
    private void schedule(boolean explicit){
        final int token=++generation;
        final StorageLifetime g=gate;
        busy=true;
        STORAGE.execute(()->{
            g.maintain();
            main.post(()->{
                if(closed||token!=generation)return;
                busy=false;
                if(g.state()==FAILED)notice.accept("Cache unavailable. Storage operation failed. Retry Clear files.");
                else if(enabled())notice.accept("Encrypted cache on until you leave.");
                else if(explicit)notice.accept("Encrypted cache off. Files cleared.");
            });
        });
    }
    void enable(){
        if(available()&&gate.enableCache())schedule(false);
    }
    void disable(boolean explicit){
        if(closed)return;
        if(gate==null){if(explicit)start();return;}
        if(gate.state()==FAILED){
            if(explicit&&gate.retry())schedule(true);
            return;
        }
        if(!explicit&&gate.state()==OFF&&!reserved())return;
        gate.clear();schedule(explicit);
    }
    void checkAfterUse(CacheOwner lease){
        if(lease!=null&&lease==owner()&&!lease.session.active()){
            disable(false);notice.accept("Cache storage failed. Browsing without it.");
        }
    }
    void shutdown(){
        if(closed)return;
        closed=true;generation++;busy=false;
        StorageLifetime g=gate;
        if(g!=null){g.close();STORAGE.execute(()->retire(g));}
    }
}
