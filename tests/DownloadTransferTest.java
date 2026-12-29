package io.meek.bloodreader;

import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import io.meek.bloodreader.SecureHttps.Cancellation;
import io.meek.bloodreader.DownloadTransfer.*;

public final class DownloadTransferTest {
    static final String ROOT="https://example.org/", TARGET=ROOT+"file.bin";
    static final String OK="HTTP/1.1 200 OK\r\n", TAG="ETag: \"release-v1\"\r\n";
    static final String FULL=OK+"Content-Length: 6\r\n"+TAG+"\r\nabcdef";
    static final String PARTIAL=FULL.substring(0,FULL.length()-3);
    static final String REST="HTTP/1.1 206 Partial Content\r\nContent-Length: 3\r\n"+
        "Content-Range: bytes 3-5/6\r\n"+TAG+"\r\ndef";
    static final Progress SILENT=(done,total)->{};
    static int checks;
    static FileChannel file;
    interface Action{void check()throws Exception;}
    static void ok(boolean pass){if(!pass)throw new AssertionError("download check "+checks);checks++;}
    static void deny(Action action)throws Exception{
        try{action.check();throw new AssertionError("unexpected success "+checks);}
        catch(IOException refused){ok(true);}
    }
    static byte[] ascii(String text){return text.getBytes(StandardCharsets.US_ASCII);}
    static byte[] hash(String body)throws Exception{return MessageDigest.getInstance("SHA-256").digest(ascii(body));}
    static DownloadTransfer job(byte[] hash)throws IOException{
        return DownloadTransfer.create(RouteGate.approveUrl(ROOT),RouteGate.approveUrl(TARGET),false,false,file,hash);
    }
    static Receipt replay(DownloadTransfer d,String wire)throws IOException{
        return d.run(new Cancellation(),SILENT,a->a.receive(new ByteArrayInputStream(ascii(wire))));
    }
    static void validate()throws Exception{
        RouteGate.Approved normal=RouteGate.approveUrl(ROOT);
        for(String url:new String[]{"https://other.org/file","https://cdn.example.org/file",TARGET+"?item",
                TARGET+"%2f",TARGET+"//tail"}){
            deny(()->DownloadTransfer.create(normal,RouteGate.approveUrl(url),false,false,file,null));
        }
        deny(()->DownloadTransfer.create(RouteGate.approveUrl(ROOT+"?private"),normal,false,false,file,null));
        deny(()->DownloadTransfer.create(normal,normal,true,false,file,null));
        deny(()->DownloadTransfer.create(normal,normal,false,true,file,null));
        deny(()->job(new byte[31]));
        file.write(ByteBuffer.wrap(ascii("keep")));
        deny(()->job(null));ok(file.size()==4);file.truncate(0);
        Cancellation stop=new Cancellation();stop.cancel();
        deny(()->job(null).fetch(stop,SILENT)); // cancelled before invoking the live transport
        for(String bad:new String[]{
            FULL.replace("200","206"),FULL.replace("200","302"),FULL.replace("200","404"),
            FULL.replace(TAG,"Content-Range: bytes 0-5/6\r\n"),FULL.replace(TAG,TAG+TAG),
            FULL.replace(TAG,"Location: https://other.org/file\r\n"),FULL.replace(TAG,"Location: /other\r\n"),
            FULL.replace(TAG,"Transfer-Encoding: chunked\r\n"),FULL.replace(TAG,"Content-Encoding: gzip\r\n"),
            FULL.replace(TAG,"Content-Type: multipart/byteranges\r\n"),
            FULL.replace(TAG,"Trailer: ETag\r\n"),FULL.replace(TAG,"Cache-Control: public, no-store\r\n"),
            FULL.replace(TAG,"Cache-Control: private\r\n"),FULL.replace(TAG,"Set-Cookie: blocked\r\n"),
            FULL.replace(TAG,"Content-Length: 6\r\n"),FULL.replace("Content-Length: 6\r\n",""),
            FULL.replace(": 6",": 0"),FULL.replace(": 6",": 06"),FULL.replace(": 6",": 33554433"),
            FULL.replace(": 6",": +6"),FULL.replace(": 6",": 6, 6"),FULL+"g",
            PARTIAL.replace(TAG,""),PARTIAL.replace(TAG,"ETag: W/\"weak\"\r\n"),
            PARTIAL.replace(TAG,"ETag: \"invalid tag\"\r\n")}){
            DownloadTransfer d=job(null);
            deny(()->replay(d,bad));ok(!d.canResume()&&file.size()==0);
        }
    }
    static void clean()throws Exception{
        byte[] expected=hash("abcdef");
        DownloadTransfer d=job(expected);expected[0]^=1;
        List<Long> progress=new ArrayList<>();
        Receipt result=d.run(new Cancellation(),(done,total)->{ok(total==6);progress.add(done);},a->{
            String request=new String(a.request(),StandardCharsets.US_ASCII);
            ok(request.equals("GET /file.bin HTTP/1.1\r\nHost: example.org\r\nAccept: */*\r\nAccept-Encoding: identity\r\n"+
                "User-Agent: BloodBrowser/0.8 (Android)\r\nConnection: close\r\n\r\n"));
            String wire=FULL.replace(TAG,"Content-Disposition: attachment; filename=\"../../bad.bin\"\r\n");
            return a.receive(new ByteArrayInputStream(ascii(wire)));
        });
        ok(progress.equals(Arrays.asList(0L,6L)));
        ok(result.size==6&&result.sha256.equals("bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721"));
        ok(!d.canResume()&&file.size()==6);
        deny(()->replay(d,FULL));
        d.discard();ok(file.size()==0);
        deny(()->replay(job(hash("abcdeg")),FULL));ok(file.size()==0);
        deny(()->job(null).run(new Cancellation(),(done,total)->{
            if(done==total)try{file.write(ByteBuffer.wrap(new byte[]{42}),0);}catch(IOException error){throw new AssertionError();}
        },a->a.receive(new ByteArrayInputStream(ascii(FULL)))));
        ok(file.size()==0);
    }
    static DownloadTransfer suspended()throws Exception{
        DownloadTransfer d=job(hash("abcdef"));
        deny(()->replay(d,PARTIAL));
        ok(file.size()==3&&d.canResume());
        return d;
    }
    static void resume()throws Exception{
        DownloadTransfer d=suspended();
        Receipt result=d.run(new Cancellation(),SILENT,a->{
            String req=new String(a.request(),StandardCharsets.US_ASCII);
            ok(req.contains("\r\nRange: bytes=3-\r\nIf-Range: \"release-v1\"\r\n"));
            return a.receive(new ByteArrayInputStream(ascii(REST)));
        });
        ok(result.size==6&&!d.canResume());d.discard();
        for(String bad:new String[]{FULL,REST.replace("206","302"),REST.replace("206","416"),REST.replace(TAG,""),
                REST.replace("release-v1","release-v2"),REST.replace(TAG,TAG+"Location: /next\r\n"),
                REST.replace("3-5/6","2-5/6"),REST.replace("3-5/6","3-4/6"),REST.replace("3-5/6","3-5/7"),
                REST.replace(TAG,"Content-Range: bytes 3-5/6\r\n"+TAG),REST.replace("Length: 3","Length: 4"),
                REST.replace("def","xyz"),REST+"g"}){
            DownloadTransfer test=suspended();
            deny(()->replay(test,bad));
            ok(!test.canResume()&&file.size()==0);
        }
        for(String field:new String[]{"Authorization","Proxy-Authorization","Cookie","Proxy-Authentication-Info"}){
            String extra=field+": unsupported\r\n";
            deny(()->replay(job(null),FULL.replace(TAG,TAG+extra)));
            DownloadTransfer test=suspended();
            deny(()->replay(test,REST.replace(TAG,TAG+extra)));
            ok(!test.canResume()&&file.size()==0);
        }
        DownloadTransfer corrupt=suspended();
        file.write(ByteBuffer.wrap(new byte[]{7}),1);
        deny(()->replay(corrupt,REST));ok(file.size()==0);
        DownloadTransfer truncated=suspended();
        file.truncate(2);
        deny(()->replay(truncated,REST));ok(file.size()==0);
        DownloadTransfer paused=suspended();
        paused.discard();ok(file.size()==0&&!paused.canResume());
    }
    static Receipt generated(Attempt a,int length)throws IOException{
        try(InputStream header=new ByteArrayInputStream(ascii(OK+"Content-Length: "+length+"\r\n"+TAG+"\r\n"));
            InputStream body=new InputStream(){
                int left=length;
                public int read(){if(left==0)return -1;left--;return 3;}
                public int read(byte[] b,int off,int len){
                    if(len>8192)throw new AssertionError("read too large");
                    if(left==0)return -1;
                    int n=Math.min(left,len);
                    Arrays.fill(b,off,off+n,(byte)3);left-=n;return n;
                }
            };
            InputStream wire=new SequenceInputStream(header,body)){
            return a.receive(wire);
        }
    }
    static void large()throws Exception{
        int size=DownloadTransfer.MAX_BYTES;
        Cancellation cancel=new Cancellation();
        DownloadTransfer d=job(null);
        deny(()->d.run(cancel,(done,total)->{if(done>=8192)cancel.cancel();},a->generated(a,size)));
        ok(d.canResume()&&file.size()>0&&file.size()<size);
        d.discard();
        DownloadTransfer big=job(null);
        long[] last={-1};
        Receipt r=big.run(new Cancellation(),(done,total)->{
            if(total!=size||done<=last[0]||done>total||done-last[0]>8192)throw new AssertionError("progress");
            last[0]=done;
        },a->generated(a,size));
        ok(r.size==size&&last[0]==size&&file.size()==size);
        big.discard();
    }
    public static void main(String[] args)throws Exception{
        Path p=Files.createTempFile("transfer-test-",".part");
        try(FileChannel channel=FileChannel.open(p,StandardOpenOption.READ,StandardOpenOption.WRITE)){
            file=channel;
            validate();clean();resume();large();
        }finally{Files.delete(p);}
        System.out.println("PASS "+checks+" synthetic download checks including 32 MiB streaming, no network");
    }
}
