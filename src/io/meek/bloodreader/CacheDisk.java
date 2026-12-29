package io.meek.bloodreader;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;
import javax.crypto.SecretKey;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;
import static java.nio.file.StandardOpenOption.*;

/** Single normal-profile cache slot. Ciphertext survives a write, but keys, records
 * and indexes never carry over to the next owner. Run all I/O off the UI thread. */
final class CacheDisk implements AutoCloseable {
    interface Keys {
        SecretKey create() throws Exception;
        void destroy() throws Exception;
    }
    private static final AtomicBoolean BUSY=new AtomicBoolean();
    private static final Pattern ID=Pattern.compile("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    private static final int MAX=SecureHttps.MAX_BODY+CacheOwner.SealedStore.OVERHEAD;
    private static final String PENDING=".pending";
    private final Slot slot;
    final CacheOwner owner;
    private boolean closed;

    private CacheDisk(Slot slot,LongSupplier clock)throws Exception{
        this.slot=slot;
        SecretKey key=slot.keys.create();
        if(key==null)throw failure();
        owner=new CacheOwner(true,false,clock,new CacheOwner.SealedStore(slot,key));
    }
    private static IOException failure(){return new IOException("Cache storage unavailable");}

    static CacheDisk open(Path noBackup,boolean optedIn,boolean privateMode,LongSupplier clock,Keys keys)throws IOException{
        if(!optedIn||privateMode)return null;
        if(clock==null)throw failure();
        Slot slot=acquire(noBackup,keys);
        try{
            slot.reset();
            return new CacheDisk(slot,clock);
        }catch(Exception error){
            // A provider may have created the key before throwing.
            try{slot.reset();}finally{slot.release();}
            throw failure();
        }
    }
    static void clear(Path noBackup,Keys keys)throws IOException{
        Slot slot=acquire(noBackup,keys);
        try{slot.reset();}finally{slot.release();}
    }
    @Override public synchronized void close()throws IOException{
        if(closed)return;
        closed=true;
        try{owner.close();}
        finally{try{slot.reset();}finally{slot.release();}}
    }
    private static Slot acquire(Path parent,Keys keys)throws IOException{
        if(parent==null||keys==null||!BUSY.compareAndSet(false,true))throw failure();
        FileChannel lock=null;
        try{
            if(!Files.isDirectory(parent,NOFOLLOW_LINKS))throw failure();
            Path dir=parent.resolve("http-cache-v1");
            try{Files.createDirectory(dir);}catch(FileAlreadyExistsException exists){
                if(!Files.isDirectory(dir,NOFOLLOW_LINKS))throw failure();
            }
            Path path=dir.resolve(".lock");
            if(!Files.notExists(path,NOFOLLOW_LINKS)&&!Files.isRegularFile(path,NOFOLLOW_LINKS))throw failure();
            lock=FileChannel.open(path,CREATE,WRITE,NOFOLLOW_LINKS);
            FileLock held=lock.tryLock();
            if(held==null||lock.size()!=0)throw failure();
            return new Slot(dir,keys,held);
        }catch(Exception error){
            try{if(lock!=null)lock.close();}finally{BUSY.set(false);}
            throw failure();
        }
    }

    private static final class Slot implements CacheOwner.Backend {
        final Path dir;
        final Keys keys;
        final FileLock held;
        Slot(Path dir,Keys keys,FileLock held){this.dir=dir;this.keys=keys;this.held=held;}
        void release()throws IOException{
            try{held.channel().close();}finally{BUSY.set(false);}
        }
        private void verify()throws IOException{
            if(!held.isValid()||!Files.isDirectory(dir,NOFOLLOW_LINKS))throw failure();
        }
        private Path file(String id)throws IOException{
            verify();
            if(id==null||!ID.matcher(id).matches())throw failure();
            return dir.resolve(id);
        }
        private static long size(Path p)throws IOException{
            BasicFileAttributes attr=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
            if(!attr.isRegularFile())throw failure();
            return attr.size();
        }
        private ArrayList<Path> entries()throws IOException{
            verify();
            ArrayList<Path> files=new ArrayList<>();
            try(DirectoryStream<Path> paths=Files.newDirectoryStream(dir)){
                for(Path p:paths){
                    String name=p.getFileName().toString();
                    if(".lock".equals(name))continue;
                    if(files.size()>=CacheOwner.COUNT+1||
                       !(PENDING.equals(name)||ID.matcher(name).matches()))throw failure();
                    files.add(p);
                }
            }
            return files;
        }
        void reset()throws IOException{
            boolean failed=false;
            try{keys.destroy();}catch(Exception unavailable){failed=true;}
            // Delete only dedicated regular records. Never recurse or follow links.
            try{
                for(Path p:entries()){
                    try{size(p);Files.delete(p);}catch(Exception unavailable){failed=true;}
                }
                if(!entries().isEmpty())failed=true;
            }catch(Exception unavailable){failed=true;}
            if(failed)throw failure();
        }
        private static void length(int bytes)throws IOException{
            if(bytes<CacheOwner.SealedStore.OVERHEAD||bytes>MAX)throw failure();
        }
        @Override public void replace(String id,byte[] record)throws IOException{
            Path target=file(id),temp=dir.resolve(PENDING);
            length(record.length);
            long budget=record.length;
            int count=1;
            for(Path p:entries()){
                long stored=size(p);
                if(p.equals(temp)||stored<CacheOwner.SealedStore.OVERHEAD||stored>MAX)throw failure();
                budget+=stored; // reserve space for both old and new until the atomic move
                if(!p.equals(target))count++;
            }
            if(count>CacheOwner.COUNT||budget>CacheOwner.BYTES)throw failure();
            try{
                try(FileChannel out=FileChannel.open(temp,CREATE_NEW,WRITE,NOFOLLOW_LINKS)){
                    ByteBuffer buffer=ByteBuffer.wrap(record);
                    while(buffer.hasRemaining())if(out.write(buffer)<=0)throw failure();
                    out.force(true);
                }
                Files.move(temp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(temp);}
        }
        @Override public byte[] read(String id,int exact)throws IOException{
            Path target=file(id);
            length(exact);
            if(size(target)!=exact)throw failure();
            try(FileChannel in=FileChannel.open(target,READ,NOFOLLOW_LINKS)){
                ByteBuffer buffer=ByteBuffer.allocate(exact);
                while(buffer.hasRemaining())if(in.read(buffer)<=0)throw failure();
                if(in.read(ByteBuffer.allocate(1))!=-1)throw failure();
                return buffer.array();
            }
        }
        @Override public void remove(String id)throws IOException{
            Path p=file(id);
            if(!Files.notExists(p,NOFOLLOW_LINKS)){
                size(p);
                Files.delete(p);
            }
            if(!Files.notExists(p,NOFOLLOW_LINKS))throw failure();
        }
    }
}
