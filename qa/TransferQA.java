package io.meek.bloodreader;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import io.meek.bloodreader.SecureHttps.Cancellation;
import io.meek.bloodreader.SessionCookies.Request;
import io.meek.bloodreader.RouteGate.Approved;

/** Independent offline adapter checks. No sockets, provider access, or real credentials. */
public final class TransferQA {
    static int checks;
    static byte[] bytes(String x){return x.getBytes(StandardCharsets.US_ASCII);}
    static void check(boolean x){if(!x)throw new AssertionError("check "+checks);checks++;}
    static Approved route(String p)throws IOException{return RouteGate.approveUrl("https://example.org"+p);}
    static DownloadTransfer fresh(FileChannel f)throws IOException{
        return DownloadTransfer.create(route("/"),route("/bin"),false,false,f,null);
    }
    static ByteArrayInputStream wire(int start,String extra,String body){
        String status=start==0?"200 OK":"206 Partial Content";
        String range=start==0?"":"Content-Range: bytes "+start+"-5/6\r\n";
        return new ByteArrayInputStream(bytes("HTTP/1.1 "+status+"\r\n"+range+
            "ETag: \"a\"\r\nContent-Length: "+(6-start)+"\r\n"+extra+"\r\n"+body));
    }
    static void metadata(FileChannel f)throws IOException{
        List<String> accepted=new ArrayList<>();
        for(int offset:new int[]{0,2})for(String header:new String[]{"Set-Cookie2","WwW-Authenticate","Proxy-Authenticate",
            "Authentication-Info","Proxy-Authentication-Info","Authorization","Proxy-Authorization",
            "Cookie","Content-Location"}){
            DownloadTransfer d=fresh(f);
            if(offset!=0)partial(f,d,0,"ab");
            try{
                d.run(new Cancellation(),(n,t)->{},a->a.receive(wire(offset,header+": synthetic\r\n","abcdef".substring(offset))));
                accepted.add((offset==0?"200 ":"206 ")+header);
            }catch(IOException expected){ check(f.size()==0&&!d.canResume()); }
            d.discard();
        }
        if(!accepted.isEmpty())throw new AssertionError("accepted credential-related metadata "+accepted);
    }
    static void partial(FileChannel f,DownloadTransfer d,int offset,String data)throws IOException{
        try{
            d.run(new Cancellation(),(n,t)->{},a->a.receive(wire(offset,"",data)));
            throw new AssertionError("truncated transfer yielded receipt");
        }catch(IOException expected){check(d.canResume()&&f.size()==offset+data.length());}
    }
    static void lifecycle(FileChannel f)throws IOException{
        DownloadTransfer d=fresh(f);
        partial(f,d,0,"ab");
        partial(f,d,2,"cd");
        List<Long> progress=new ArrayList<>();
        DownloadTransfer.Receipt receipt=d.run(new Cancellation(),(n,t)->progress.add(n),a->{
            check(new String(a.request(),StandardCharsets.US_ASCII).contains("Range: bytes=4-\r\n"));
            return a.receive(wire(4,"","ef"));
        });
        check(progress.equals(Arrays.asList(4L,6L)));
        check(receipt.size==6&&receipt.sha256.equals("bef57ec7f53a6d40beb640a780a639c83bc29ac8a9816f1fc6c5c6dcd93c4721"));
        d.discard();
        DownloadTransfer exhausted=fresh(f);
        partial(f,exhausted,0,"a");
        for(int i=2;i<=8;i++){
            try{
                exhausted.run(new Cancellation(),(n,t)->{},a->{throw new IOException("offline");});
                throw new AssertionError("offline exchange yielded receipt");
            }catch(IOException expected){
                check(exhausted.canResume()==(i<8)&&f.size()==(i<8?1:0));
            }
        }
        try{
            exhausted.run(new Cancellation(),(n,t)->{},a->{throw new AssertionError("ninth attempt");});
            throw new AssertionError("attempt limit");
        }catch(IOException expected){check(f.size()==0);}
        for(boolean beforeEOF:new boolean[]{true,false}){
            DownloadTransfer cancelled=fresh(f);
            Cancellation c=new Cancellation();
            try{
                cancelled.run(c,(n,t)->{if(beforeEOF&&n==t)c.cancel();},a->{
                    DownloadTransfer.Receipt r=a.receive(wire(0,"","abcdef"));
                    c.cancel();
                    return r;
                });
                throw new AssertionError("cancelled receipt escaped");
            }catch(IOException expected){check(f.size()==0&&!cancelled.canResume());}
        }
        // A callback cannot accidentally report a previous transfer's receipt.
        DownloadTransfer newJob=fresh(f);
        try{
            newJob.run(new Cancellation(),(n,t)->{},a->receipt);
            throw new AssertionError("stale receipt replayed");
        }catch(IOException expected){check(f.size()==0&&!newJob.canResume());}
    }
    static final String FLAGS="; Secure; HttpOnly; SameSite=Strict";
    static Request begin(SessionCookies jar)throws IOException{
        Request r=jar.begin(jar.profile,route("/"),route("/a/b"),0,false);
        check(r!=null);
        return r;
    }
    static void sessions()throws IOException{
        long[] clock={10};
        try(SessionCookies jar=new SessionCookies(true,false,()->100,()->clock[0])){
            Request one=begin(jar);
            check(jar.headerForNetwork(one)==null);
            byte[] field=bytes("token=a"+FLAGS);
            check(jar.acceptFromNetwork(one,200,false,field));
            Arrays.fill(field,(byte)0);
            Request two=begin(jar);
            jar.end(one); // late worker cleanup must not kill a newer operation
            byte[] output=jar.headerForNetwork(two);
            check(Arrays.equals(output,bytes("token=a")));
            Arrays.fill(output,(byte)0);
            check(!jar.acceptFromNetwork(two,200,false,bytes("token="+FLAGS+"; Path=/; Max-Age=0")));
            jar.end(two);
            check(!jar.acceptFromNetwork(two,200,false,bytes("token=b"+FLAGS)));
            Request active=begin(jar);
            check(Arrays.equals(jar.headerForNetwork(active),bytes("token=a")));
            check(jar.clearOrigin(jar.profile,route("/")));
            check(!jar.acceptFromNetwork(active,200,false,bytes("token=b"+FLAGS)));
            Request clean=begin(jar);
            check(jar.headerForNetwork(clean)==null);
            clock[0]=Long.MAX_VALUE;
            check(!jar.acceptFromNetwork(clean,200,false,bytes("token=b"+FLAGS)));
            clock[0]=20;
            check(jar.begin(jar.profile,route("/"),route("/"),0,false)==null);
        }
    }
    public static void main(String[] args)throws Exception{
        Path p=Files.createTempFile("transfer-qa-",".tmp");
        try(FileChannel f=FileChannel.open(p,StandardOpenOption.READ,StandardOpenOption.WRITE,
                                            StandardOpenOption.DELETE_ON_CLOSE)){
            lifecycle(f);
            sessions();
            metadata(f);
        }
        System.out.println("PASS "+checks+" independent offline transport checks");
    }
}
