package io.meek.bloodreader;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import java.io.IOException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

/** Foreground opt-in only. Disk I/O is serialized across Activity recreation.
 * Only the UI thread may enable, revoke, or obtain a lease. A revoked session
 * immediately refuses lookups even while its disk cleanup is queued. */
final class PageCache {
    interface Store {
        CacheDisk open() throws IOException;
        void clear() throws IOException;
    }
    private static final ExecutorService STORAGE=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"page-cache-lifecycle");t.setDaemon(true);return t;
    });
    private final Store store;
    private final Consumer<String> notice;
    private final Handler main=new Handler(Looper.getMainLooper());
    private boolean busy,opening,cleanupFailed;
    private volatile int generation;
    private CacheDisk disk;

    final CacheOwner.ValidationWire validationWire;
    PageCache(Store store,Consumer<String> notice){
        this(store,notice,SecureHttps::validateDocument);
    }
    PageCache(Store store,Consumer<String> notice,CacheOwner.ValidationWire wire){
        validationWire=wire;
        this.store=store;this.notice=notice;
    }
    static PageCache android(Context app,Consumer<String> notice){
        PageCache cache=new PageCache(new Store(){
            public CacheDisk open()throws IOException{return AndroidCacheDisk.open(app,true,false);}
            public void clear()throws IOException{AndroidCacheDisk.clear(app);}
        },notice);
        // A killed process cannot close its descriptor or erase the previous alias.
        // No URL index or key is reused, even if cleanup previously failed.
        STORAGE.execute(()->{
            try{
                if(new java.io.File(app.getNoBackupFilesDir(),"http-cache-v1").exists())
                    cache.store.clear();
            }catch(Exception problem){
                cache.main.post(()->{
                    if(cache.generation==0){cache.cleanupFailed=true;notice.accept("Could not clear old cache files. Retry in the cache menu.");}
                });
            }
        });
        return cache;
    }
    CacheOwner owner(){return disk==null?null:disk.owner;}
    boolean enabled(){return disk!=null;}
    boolean busy(){return busy;}
    boolean needsCleanup(){return cleanupFailed;}

    void enable(){
        if(busy||disk!=null)return;
        busy=opening=true;
        final int token=++generation;
        STORAGE.execute(()->{
            if(generation!=token)return;
            CacheDisk candidate=null;
            try{candidate=store.open();}catch(Exception unavailable){}
            final CacheDisk opened=candidate;
            synchronized(this){
                if(generation==token){
                    // Publish to the UI via a handoff. Revocation can reclaim a pending open.
                    handoff=opened;
                    main.post(()->{
                        if(generation!=token)return;
                        synchronized(this){disk=handoff;handoff=null;}
                        busy=opening=false;
                        cleanupFailed=disk==null;
                        notice.accept(disk==null?"Encrypted cache unavailable. Browsing without it.":
                            "Encrypted page cache on until you leave.");
                    });
                    return;
                }
            }
            // A close is already queued after this open. Release our lock first.
            if(opened!=null)try{opened.close();}catch(Exception ignored){}
        });
    }
    private CacheDisk handoff;
    void disable(boolean explicit){
        if(busy&&!opening)return;
        if(!explicit&&!opening&&disk==null)return;
        final int token;
        final CacheDisk retiring;
        synchronized(this){
            token=++generation;
            retiring=disk!=null?disk:handoff;
            disk=null;handoff=null;
        }
        if(retiring!=null)retiring.owner.session.close();
        boolean wasOpening=opening;
        opening=false;busy=true;
        STORAGE.execute(()->{
            boolean success=true;
            try{
                if(retiring!=null)retiring.close();
                else if(explicit||wasOpening)store.clear();
            }catch(Exception incomplete){
                try{store.clear();}catch(Exception failure){success=false;}
            }
            final boolean cleared=success;
            main.post(()->{
                if(token!=generation)return;
                busy=false;
                cleanupFailed=!cleared;
                if(!cleared)notice.accept("Cache off. File cleanup failed. Retry Clear files.");
                else if(explicit)notice.accept("Encrypted cache off. Files cleared.");
            });
        });
    }
    void checkAfterUse(CacheOwner lease){
        if(lease!=null&&lease==owner()&&!lease.session.active()){
            disable(false);
            notice.accept("Cache storage failed. Browsing without it.");
        }
    }
}
