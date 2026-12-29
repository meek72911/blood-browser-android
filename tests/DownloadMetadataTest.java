package io.meek.bloodreader;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.concurrent.atomic.AtomicInteger;
import static io.meek.bloodreader.DownloadTransferTest.*;
import static io.meek.bloodreader.DownloadWorker.State.*;

/** Offline only. Check both full and partial responses on the initial and resumed request. */
public final class DownloadMetadataTest {
    private static int cases,escaped,issued;
    private static String add(String wire,String extra,boolean first){
        return wire.replace(TAG,first?extra+TAG:TAG+extra);
    }
    private static void refusal(String extra,boolean resume,boolean partial)throws Exception{
        DownloadTransfer d=resume?suspended():job(null);
        String wire=add(resume?REST:FULL,extra,resume);
        String body=partial?wire.substring(0,wire.length()-1):wire;
        int[] progress={0};
        boolean receipt=false;
        try{
            d.run(new SecureHttps.Cancellation(),(n,t)->progress[0]++,a->{
                issued++;
                return a.receive(new ByteArrayInputStream(ascii(body)));
            });
            receipt=true;
        }catch(IOException expected){}
        cases++;
        if(receipt||d.canResume()||file.size()!=0||progress[0]!=0)escaped++;
        d.discard();
    }
    private static void controls()throws Exception{
        for(String safe:new String[]{"","Connection: cLosE\r\n","Connection:\tclose  \r\n",
            "Connection: close\r\nContent-Disposition: attachment; filename=\"ignored\"\r\n"}){
            DownloadTransfer d=job(hash("abcdef"));
            deny(()->replay(d,add(PARTIAL,safe,true)));
            ok(d.canResume()&&file.size()==3);
            DownloadTransfer.Receipt result=replay(d,add(REST,safe,false));
            ok(result.size==6&&!d.canResume());
            d.discard();
        }
        // Confirm the change stays confined to the download parser.
        ok(SecureHttps.parse(new ByteArrayInputStream(ascii(add(FULL,"Connection: keep-alive\r\nContent-Type: text/html\r\n",true)))).text.equals("abcdef"));
    }
    private static void foreground(Path root)throws Exception{
        for(boolean resume:new boolean[]{false,true}){
            AtomicInteger calls=new AtomicInteger();
            try(DownloadWorker w=new DownloadWorker(root.toFile(),null,a->{
                int run=calls.incrementAndGet();
                if(resume&&run==1)return a.receive(new ByteArrayInputStream(ascii(PARTIAL)));
                String wire=add(resume?REST:FULL,"Connection: ETag\r\n",true);
                return a.receive(new ByteArrayInputStream(ascii(wire)));
            })){
                ok(w.start(RouteGate.approveUrl(ROOT),RouteGate.approveUrl(TARGET),false,false,hash("abcdef")));
                if(resume){
                    DownloadWorkerTest.await(w,PAUSED);
                    ok(w.snapshot().bytes==3&&!w.beginPicker());
                    ok(w.resume());
                }
                DownloadWorkerTest.await(w,FAILED);
                ok(calls.get()==(resume?2:1)&&w.snapshot().sha256==null&&!w.snapshot().digestMismatch);
                ok(!w.resume()&&!w.beginPicker()&&!w.save(()->{throw new AssertionError("unexpected output");},null));
                try(DirectoryStream<Path> ds=Files.newDirectoryStream(root)){ok(!ds.iterator().hasNext());}
            }
        }
    }
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory("download-boundary-");
        Path stage=root.resolve("synthetic");
        try{
            try(FileChannel channel=FileChannel.open(stage,StandardOpenOption.CREATE_NEW,StandardOpenOption.READ,StandardOpenOption.WRITE)){
                file=channel;
                for(String field:new String[]{"Connection: ETag","Connection: close, Content-Range","cOnNeCtIoN: Content-Length",
                    "Connection: close\r\nConnection: close","Connection: keep-alive","Connection:","Connection: Upgrade",
                    "Proxy-Connection: close","Keep-Alive: timeout=1","Upgrade: h2c","TE: trailers","Content_Length: 8",
                    "Content_Range: bytes 0-5/6","Cache_Control: no-store","Set_Cookie: synthetic","Transfer_Encoding: chunked",
                    "Proxy_Authorization: unsupported","Authentication_Info: unsupported"})
                    for(boolean resume:new boolean[]{false,true})
                        for(boolean partial:new boolean[]{false,true})
                            refusal(field+"\r\n",resume,partial);
                System.out.println("unsafe metadata outcomes="+escaped+" of "+cases);
                if(issued!=cases||escaped!=0)throw new AssertionError("unsafe response consumed");
                controls();
            }finally{Files.deleteIfExists(stage);}
            foreground(root);
            System.out.println("PASS "+cases+" download metadata cases plus strong resume, anonymous staging and worker export gates");
        }finally{Files.delete(root);}
    }
}
