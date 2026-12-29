package io.meek.bloodreader;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;

/** One foreground job, one anonymous staging descriptor. Listener may run on any thread.
 * Post a UI refresh and read snapshot() again. Never block in the listener. */
final class DownloadWorker implements AutoCloseable {
    enum State { NEW,RUNNING,PAUSING,PAUSED,READY,PICKING,SAVING,CANCELLING,
        CANCELED,RESTART_REQUIRED,FAILED,OUTPUT_INCOMPLETE,SAVED_VERIFIED,SAVED_UNVERIFIED,CLOSED }
    static final class Snapshot {
        final State state;
        final long bytes,total;
        final String sha256;
        final boolean digestMismatch;
        private Snapshot(State state,long bytes,long total,String sha256,boolean mismatch){
            digestMismatch=state==State.FAILED&&mismatch;
            this.state=state;this.bytes=bytes;this.total=total;this.sha256=sha256;
        }
    }
    interface Output {OutputStream open()throws IOException;}
    interface Readback {InputStream open()throws IOException;}
    private static final AtomicBoolean OCCUPIED=new AtomicBoolean();
    private static final ExecutorService IO=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"download-io");t.setDaemon(true);return t;
    });
    private final File noBackup;
    private final DownloadTransfer.Exchange transport;
    private Runnable changed;
    private State state=State.NEW;
    private boolean closed,ownsSlot,outputTouched,digestMismatch;
    private SecureHttps.Cancellation active;
    private long count,total,nextUpdate;
    private DownloadTransfer.Receipt receipt;
    // Only accessed on IO.
    private FileChannel channel;
    private DownloadTransfer transfer;

    DownloadWorker(File noBackup,Runnable changed){this(noBackup,changed,SecureHttps::download);}
    DownloadWorker(File noBackup,Runnable changed,DownloadTransfer.Exchange transport){
        this.noBackup=noBackup;this.changed=changed;this.transport=transport;
    }
    synchronized Snapshot snapshot(){
        return new Snapshot(state,count,total,receipt==null?null:receipt.sha256,digestMismatch);
    }
    private void signal(){
        if(!closed&&changed!=null)try{changed.run();}catch(RuntimeException ignored){}
    }
    synchronized boolean start(RouteGate.Approved top,RouteGate.Approved target,boolean privateMode,
                               boolean sensitive,byte[] expectedSha256){
        if(closed||state!=State.NEW||privateMode||sensitive||noBackup==null||
           (expectedSha256!=null&&expectedSha256.length!=32))return false;
        try{
            if(!ImageRequest.checked(top).getHost().equals(ImageRequest.checked(target).getHost()))return false;
        }catch(IOException denied){return false;}
        if(!OCCUPIED.compareAndSet(false,true))return false;
        ownsSlot=true;
        byte[] expected=expectedSha256==null?null:expectedSha256.clone();
        schedule(()->{
            channel=anonymous(noBackup.toPath());
            transfer=DownloadTransfer.create(top,target,false,false,channel,expected);
        });
        return true;
    }
    private static FileChannel anonymous(Path root)throws IOException{
        if(!Files.isDirectory(root,LinkOption.NOFOLLOW_LINKS))throw new IOException();
        // No payload until unlink succeeds. The kernel releases the inode on exit or close.
        Path path=Files.createTempFile(root,"download-",".tmp");
        FileChannel file=null;
        try{
            file=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);
            Files.delete(path);
            if(!Files.notExists(path,LinkOption.NOFOLLOW_LINKS))throw new IOException();
            return file;
        }catch(IOException|RuntimeException error){
            try{if(file!=null)file.close();}finally{Files.deleteIfExists(path);}
            throw error;
        }
    }
    private interface Setup {void run()throws IOException;}
    private void schedule(Setup setup){
        SecureHttps.Cancellation token=new SecureHttps.Cancellation();
        active=token;
        state=State.RUNNING;
        IO.execute(()->{
            DownloadTransfer.Receipt result=null;
            boolean mismatch=false;
            try{
                token.check();
                if(setup!=null)setup.run();
                result=transfer.run(token,this::progress,transport);
            }catch(DownloadTransfer.DigestMismatch rejected){mismatch=true;}
            catch(Exception ignored){}
            synchronized(this){
                if(state==State.CANCELLING||closed)return; // cleanup already queued
                active=null;
                if(mismatch){digestMismatch=true;finish(State.FAILED);return;}
                if(result!=null){
                    receipt=result;state=State.READY;signal();
                }else if(transfer!=null&&transfer.canResume()){
                    state=State.PAUSED;signal();
                }else{
                    finish(state==State.PAUSING?State.RESTART_REQUIRED:State.FAILED);
                }
            }
        });
        signal();
    }
    private synchronized void progress(long bytes,long size){
        if(closed||state==State.CANCELLING)return;
        count=bytes;total=size;
        if(bytes==0||bytes==size||bytes>=nextUpdate){nextUpdate=bytes+262144;signal();}
    }
    synchronized boolean pause(){
        if(closed||state!=State.RUNNING)return false;
        state=State.PAUSING;active.cancel();signal();return true;
    }
    synchronized boolean resume(){
        if(closed||state!=State.PAUSED)return false;
        schedule(null);return true;
    }
    synchronized boolean beginPicker(){
        if(closed||state!=State.READY)return false;
        state=State.PICKING;signal();return true;
    }
    synchronized boolean save(Output destination,Readback readback){
        if(closed||state!=State.PICKING||destination==null)return false;
        state=State.SAVING;
        IO.execute(()->{
            State result=State.FAILED;
            try{
                copy(destination,readback);
                result=readback==null?State.SAVED_UNVERIFIED:State.SAVED_VERIFIED;
            }catch(Exception failure){
                if(outputTouched)result=State.OUTPUT_INCOMPLETE;
            }
            synchronized(this){
                if(!closed&&state!=State.CANCELLING)finish(result);
            }
        });
        signal();return true;
    }
    private synchronized void check()throws IOException{
        if(closed||state!=State.SAVING)throw new InterruptedIOException();
    }
    private void verify(InputStream in,OutputStream out)throws Exception{
        MessageDigest digest=MessageDigest.getInstance("SHA-256");
        byte[] data=new byte[8192];
        long left=receipt.size;
        while(left>0){
            check();
            int limit=(int)Math.min(left,data.length);
            int n=in==null?channel.read(ByteBuffer.wrap(data,0,limit)):in.read(data,0,limit);
            if(n<=0||n>limit)throw new IOException();
            digest.update(data,0,n);
            check();
            if(out!=null)out.write(data,0,n);
            left-=n;
        }
        check();
        if(in==null?channel.size()!=receipt.size:in.read()!=-1)throw new IOException();
        StringBuilder hex=new StringBuilder(64);
        for(byte b:digest.digest())hex.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
        if(!receipt.sha256.contentEquals(hex))throw new IOException();
        check();
    }
    private void copy(Output destination,Readback readback)throws Exception{
        check();channel.position(0);
        verify(null,null); // recheck after an arbitrary wait in the system picker, before opening output
        channel.position(0);
        synchronized(this){check();outputTouched=true;}
        try(OutputStream out=destination.open()){
            if(out==null)throw new IOException();
            verify(null,out);
            out.flush();
        }
        check();
        if(readback!=null)try(InputStream in=readback.open()){
            if(in==null)throw new IOException();
            verify(in,null);
        }
    }
    // IO only, with the worker monitor held. Release the process slot before notifying observers.
    private void finish(State result){
        try{if(channel!=null)channel.close();}
        catch(IOException failure){result=outputTouched?State.OUTPUT_INCOMPLETE:State.FAILED;}
        channel=null;transfer=null;active=null;
        if(ownsSlot){ownsSlot=false;OCCUPIED.set(false);}
        state=closed?State.CLOSED:result;
        if(state!=State.SAVED_VERIFIED&&state!=State.SAVED_UNVERIFIED)receipt=null;
        signal();
    }
    synchronized boolean cancel(){
        if(!ownsSlot||state==State.CANCELLING)return false;
        state=State.CANCELLING;
        if(active!=null)active.cancel();
        IO.execute(()->{
            synchronized(this){finish(outputTouched?State.OUTPUT_INCOMPLETE:State.CANCELED);}
        });
        signal();return true;
    }
    /** Preserve only an explicitly launched system create-document picker. */
    synchronized void stop(){if(state!=State.PICKING)cancel();}
    @Override public synchronized void close(){
        closed=true;changed=null;
        if(ownsSlot)cancel();
        else{state=State.CLOSED;receipt=null;}
    }
}
