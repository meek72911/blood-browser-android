package io.meek.bloodreader;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static io.meek.bloodreader.DownloadWorker.State.*;

/** Synthetic transport, local unlinked file and simulated provider. No DNS. */
public final class DownloadWorkerTest {
    private static final String TAG="ETag: \"v1\"\r\n";
    private static final String HEAD="HTTP/1.1 200 OK\r\nContent-Length: 6\r\n"+TAG+"\r\n";
    private static final String FULL=HEAD+"abcdef";
    private static final String REST="HTTP/1.1 206 Partial Content\r\nContent-Length: 3\r\n"+
        "Content-Range: bytes 3-5/6\r\n"+TAG+"\r\ndef";
    private static Path root;
    private static RouteGate.Approved top,file;
    private static int checks;
    static void ok(boolean b){if(!b)throw new AssertionError("worker check "+checks);checks++;}
    static byte[] bytes(String data){return data.getBytes(StandardCharsets.US_ASCII);}
    static ByteArrayInputStream data(String s){return new ByteArrayInputStream(bytes(s));}
    static void await(DownloadWorker worker,DownloadWorker.State state)throws Exception{
        long until=System.nanoTime()+TimeUnit.SECONDS.toNanos(8);
        while(worker.snapshot().state!=state){
            if(System.nanoTime()>until)throw new AssertionError("Expected "+state+", received "+worker.snapshot().state);
            Thread.sleep(2);
        }
        ok(true);
    }
    static void empty()throws Exception{
        try(DirectoryStream<Path> ds=Files.newDirectoryStream(root)){ok(!ds.iterator().hasNext());}
    }
    static DownloadWorker create(DownloadTransfer.Exchange wire){
        return new DownloadWorker(root.toFile(),null,wire);
    }
    static DownloadWorker ready()throws Exception{
        DownloadWorker w=create(a->a.receive(data(FULL)));
        ok(w.start(top,file,false,false,null));
        await(w,READY);
        ok(w.snapshot().bytes==6&&w.snapshot().total==6&&w.snapshot().sha256.length()==64);
        empty();
        return w;
    }
    static void policy()throws Exception{
        try(DownloadWorker w=create(a->{throw new AssertionError();})){
            ok(!w.start(top,file,true,false,null));
            ok(!w.start(top,file,false,true,null));
            ok(!w.start(top,file,false,false,new byte[31]));
            ok(!w.start(top,RouteGate.approveUrl("https://another.org/d"),false,false,null));
            ok(!w.start(top,RouteGate.approveUrl("https://example.org/d?q"),false,false,null));
            ok(!w.pause()&&!w.resume()&&!w.beginPicker()&&!w.cancel());
            ok(!w.save(()->{throw new AssertionError();},null));
            ok(w.snapshot().state==NEW);empty();
        }
        try(DownloadWorker w=create(a->a.receive(data(FULL)))){
            ok(w.start(top,file,false,false,new byte[32]));
            await(w,FAILED);ok(!w.beginPicker());empty();
        }
        try(DownloadWorker w=create(a->a.receive(data(HEAD+"abc")))){
            ok(w.start(top,file,false,false,null));
            await(w,PAUSED);
            ok(!w.beginPicker()&&!w.save(()->{throw new AssertionError();},null));
            w.stop();await(w,CANCELED);ok(!w.resume());empty();
        }
    }
    static void pause(boolean tag)throws Exception{
        CountDownLatch arrived=new CountDownLatch(1),release=new CountDownLatch(1);
        AtomicInteger runs=new AtomicInteger();
        try(DownloadWorker w=create(a->{
            if(runs.getAndIncrement()==0){
                return a.receive(new ByteArrayInputStream(bytes((tag?HEAD:HEAD.replace(TAG,""))+"abc")){
                    @Override public synchronized int read(byte[] b,int off,int len){
                        if(pos==count){
                            arrived.countDown();
                            try{if(!release.await(5,TimeUnit.SECONDS))throw new AssertionError();}
                            catch(InterruptedException failure){throw new AssertionError();}
                        }
                        return super.read(b,off,len);
                    }
                });
            }
            if(!new String(a.request(),StandardCharsets.US_ASCII).contains("Range: bytes=3-"))throw new AssertionError();
            return a.receive(data(REST));
        })){
            ok(w.start(top,file,false,false,null));
            ok(arrived.await(5,TimeUnit.SECONDS));
            ok(w.snapshot().bytes==3);empty();
            ok(w.pause());ok(!w.resume()&&!w.pause());
            release.countDown();
            if(tag){
                await(w,PAUSED);ok(w.resume());await(w,READY);
                ok(runs.get()==2&&w.snapshot().bytes==6);
                ok(w.cancel());await(w,CANCELED);
            }else{
                await(w,RESTART_REQUIRED);
                ok(!w.resume()&&runs.get()==1);
            }
        }finally{release.countDown();}
    }
    static void lifecycle()throws Exception{
        try(DownloadWorker w=ready(); DownloadWorker other=create(a->a.receive(data(FULL)))){
            ok(!other.start(top,file,false,false,null));
            w.stop();await(w,CANCELED);
            ok(other.start(top,file,false,false,null));
            await(other,READY);ok(other.beginPicker());
            other.stop();ok(other.snapshot().state==PICKING);
            ok(!other.beginPicker());ok(other.cancel());await(other,CANCELED);
            ok(!other.save(()->{throw new AssertionError();},null));
        }
        AtomicInteger notices=new AtomicInteger();
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        DownloadWorker w=new DownloadWorker(root.toFile(),notices::incrementAndGet,a->{
            entered.countDown();
            try{if(!release.await(5,TimeUnit.SECONDS))throw new IOException();}
            catch(InterruptedException interrupted){throw new IOException();}
            return a.receive(data(FULL));
        });
        try{
            ok(w.start(top,file,false,false,null));ok(entered.await(5,TimeUnit.SECONDS));
        }finally{w.close();release.countDown();}
        int before=notices.get();
        await(w,CLOSED);ok(notices.get()==before&&!w.resume()&&!w.beginPicker());empty();
    }
    static void handoff()throws Exception{
        for(int i=0;i<7;i++){
            final int which=i;
            try(DownloadWorker w=ready()){
                ByteArrayOutputStream out=new ByteArrayOutputStream();
                ok(!w.save(()->out,null));
                ok(w.beginPicker());w.stop();
                ok(w.save(()->{
                    if(which==4)throw new IOException();
                    if(which==5)return new OutputStream(){public void write(int b)throws IOException{throw new IOException();}};
                    if(which==6)return new ByteArrayOutputStream(){@Override public void close()throws IOException{throw new IOException();}};
                    return out;
                },which==1?null:()->data(which==2?"abc":which==3?"abcdefg":"abcdef")));
                await(w,which==0?SAVED_VERIFIED:which==1?SAVED_UNVERIFIED:OUTPUT_INCOMPLETE);
                if(which<=1)ok(Arrays.equals(out.toByteArray(),bytes("abcdef")));
                ok(!w.beginPicker()&&!w.save(()->out,null));empty();
            }
        }
        try(DownloadWorker w=ready()){
            java.lang.reflect.Field field=DownloadWorker.class.getDeclaredField("channel");
            field.setAccessible(true);
            ((FileChannel)field.get(w)).write(ByteBuffer.wrap(new byte[]{0}),0);
            ok(w.beginPicker());
            ok(w.save(()->{throw new AssertionError("opened on changed bytes");},null));
            await(w,FAILED);empty();
        }
        try(DownloadWorker w=ready()){
            ok(w.beginPicker());
            ok(w.save(()->new ByteArrayOutputStream(){
                @Override public void write(byte[] data,int offset,int length){w.stop();}
            },null));
            await(w,OUTPUT_INCOMPLETE);empty();
        }
    }
    public static void main(String[] args)throws Exception{
        top=RouteGate.approveUrl("https://example.org/");
        file=RouteGate.approveUrl("https://example.org/a");
        root=Files.createTempDirectory("worker-");
        try{policy();pause(true);pause(false);lifecycle();handoff();empty();}
        finally{Files.delete(root);}
        System.out.println("PASS "+checks+" synthetic download worker checks, no networking");
    }
}
