package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;

public final class DocumentExportTest {
    private static int count;
    interface Check {void run()throws IOException;}
    private static void ok(boolean pass){
        if(!pass)throw new AssertionError("export case "+(count+1));
        count++;
    }
    private static void rejects(Check action)throws IOException{
        try{action.run();throw new AssertionError("unexpected success "+(count+1));}
        catch(InterruptedIOException wrong){throw wrong;}
        catch(IOException expected){count++;}
    }
    private static void cancels(Check action,int transferred)throws IOException{
        try{action.run();throw new AssertionError("unexpected success "+(count+1));}
        catch(InterruptedIOException expected){ok(expected.bytesTransferred==transferred);}
    }
    private static class Sink extends OutputStream {
        final ByteArrayOutputStream data=new ByteArrayOutputStream();
        int writes,flushes,closes;
        boolean failFlush,failWrite,failClose;
        AtomicBoolean cancelAtWrite,cancelAtFlush;
        public void write(int b){throw new AssertionError("unbuffered");}
        public void write(byte[] b,int off,int len)throws IOException{
            writes++;
            if(failWrite){data.write(b,off,1);throw new IOException("provider write");}
            data.write(b,off,len);
            Arrays.fill(b,(byte)'!'); // foreign stream must not have access to the snapshot
            if(cancelAtWrite!=null)cancelAtWrite.set(true);
        }
        public void flush()throws IOException{
            flushes++;
            if(cancelAtFlush!=null)cancelAtFlush.set(true);
            if(failFlush)throw new IOException("provider flush");
        }
        public void close()throws IOException{
            closes++;
            if(failClose)throw new IOException("provider close");
        }
    }
    public static void main(String[] args)throws Exception{
        AtomicBoolean flag=new AtomicBoolean();
        rejects(()->DocumentExport.snapshot(null));
        rejects(()->DocumentExport.snapshot(new byte[0]));
        rejects(()->DocumentExport.snapshot(new byte[65537]));
        rejects(()->DocumentExport.snapshot(new byte[]{(byte)0xc3,0x28}));
        DocumentExport.Snapshot abc=DocumentExport.snapshot("abc".getBytes(StandardCharsets.UTF_8));
        ok(abc.sha256.equals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"));
        ok(abc.size==3&&abc.filename.equals("blood-page.txt"));
        DocumentExport.Snapshot marks=DocumentExport.bookmarks(new byte[131200]);
        ok(marks.size==131200&&marks.filename.equals("blood-bookmarks.txt"));
        rejects(()->DocumentExport.bookmarks(new byte[131201]));
        rejects(()->DocumentExport.bookmarks(new byte[]{(byte)0xff}));
        rejects(()->DocumentExport.bookmarks(null));
        ok(DocumentExport.safeDestination(abc.filename,"text/plain"));
        ok(DocumentExport.safeDestination("नमस्कार (1).TXT","TEXT/PLAIN"));
        for(String name:new String[]{null,"",".txt",".hidden.txt"," x.txt","bad.html","x.txt.svg","x.txt ",
            "a/b.txt","a\\b.txt","C:x.txt","x\u202etxt.txt","x\0.txt","x\n.txt","x\u2028.txt","x\ud800.txt"})
            ok(!DocumentExport.safeDestination(name,"text/plain"));
        for(String type:new String[]{null,"","text/html","application/xhtml+xml","application/octet-stream"})
            ok(!DocumentExport.safeDestination("file.txt",type));
        byte[] original="\ufeff<p>नमस्कार 🌍</p>\r\n<script>0</script>\n".getBytes(StandardCharsets.UTF_8);
        byte[] input=original.clone();
        DocumentExport.Snapshot doc=DocumentExport.snapshot(input);
        Arrays.fill(input,(byte)0);
        Sink sink=new Sink();
        doc.write(sink,flag);
        ok(Arrays.equals(original,sink.data.toByteArray()));
        ok(sink.flushes==1&&sink.closes==0&&sink.writes==1);
        ByteArrayOutputStream second=new ByteArrayOutputStream();
        doc.write(second,flag);
        ok(Arrays.equals(original,second.toByteArray()));
        rejects(()->doc.write(null,flag));
        rejects(()->doc.write(sink,null));
        byte[] max=new byte[65536];Arrays.fill(max,(byte)'a');
        DocumentExport.Snapshot large=DocumentExport.snapshot(max);
        Sink full=new Sink();
        large.write(full,flag);
        ok(full.data.size()==65536&&full.writes==16&&full.flushes==1);
        ok(MessageDigest.isEqual(MessageDigest.getInstance("SHA-256").digest(max),
                                 MessageDigest.getInstance("SHA-256").digest(full.data.toByteArray())));
        Sink partial=new Sink();partial.failWrite=true;
        rejects(()->large.write(partial,flag));
        ok(partial.data.size()==1&&partial.writes==1&&partial.flushes==0&&partial.closes==0);
        Sink flush=new Sink();flush.failFlush=true;
        rejects(()->large.write(flush,flag));
        ok(flush.flushes==1&&flush.closes==0);
        Sink close=new Sink();close.failClose=true;
        rejects(()->{try(OutputStream out=close){doc.write(out,flag);}});
        ok(close.closes==1);
        Sink before=new Sink();flag.set(true);
        cancels(()->large.write(before,flag),0);
        ok(before.writes==0&&before.flushes==0);
        flag.set(false);Sink during=new Sink();during.cancelAtWrite=flag;
        cancels(()->large.write(during,flag),4096);
        ok(during.writes==1&&during.flushes==0);
        flag.set(false);Sink end=new Sink();end.cancelAtFlush=flag;
        cancels(()->large.write(end,flag),large.size);
        ok(end.data.size()==large.size&&end.flushes==1);
        flag.set(false);Thread.currentThread().interrupt();
        try{cancels(()->abc.write(before,flag),0);ok(Thread.currentThread().isInterrupted());}
        finally{Thread.interrupted();}
        rejects(()->abc.verify(null));
        rejects(()->abc.verify(new ByteArrayInputStream(new byte[0])));
        rejects(()->abc.verify(new ByteArrayInputStream(new byte[]{97,98})));
        rejects(()->abc.verify(new ByteArrayInputStream(new byte[]{97,98,100})));
        rejects(()->abc.verify(new ByteArrayInputStream(new byte[]{97,98,99,0})));
        rejects(()->abc.verify(new InputStream(){
            public int read(){return -1;}
            public int read(byte[] b,int off,int len){return 0;}
        }));
        rejects(()->abc.verify(new InputStream(){
            public int read()throws IOException{throw new IOException("provider unavailable");}
        }));
        ByteArrayInputStream oversize=new ByteArrayInputStream(Arrays.copyOf(max,max.length+4097));
        rejects(()->large.verify(oversize));
        ok(oversize.available()==4096);
        ByteArrayInputStream fragmented=new ByteArrayInputStream(max){
            public int read(byte[] b,int off,int len){return super.read(b,off,Math.min(len,37));}
            public void close(){throw new AssertionError("caller owns close");}
        };
        large.verify(fragmented);
        ok(fragmented.available()==0);
        Thread.currentThread().interrupt();
        try{cancels(()->abc.verify(new ByteArrayInputStream(max)),0);}
        finally{Thread.interrupted();}
        System.out.println("PASS "+count+" cached source export checks (host streams only)");
    }
}
