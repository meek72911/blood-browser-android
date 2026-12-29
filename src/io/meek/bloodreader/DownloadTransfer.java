package io.meek.bloodreader;

import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Locale;
import java.util.Map;

/** Single explicit anonymous HTTPS download. The owner supplies an empty, private,
 * read/write staging channel, retains exclusive ownership and gates publication on a receipt.
 * No server path, filename, persistent validator, cookie, redirect or implicit retry. */
final class DownloadTransfer {
    static final int MAX_BYTES=32*1024*1024, MAX_ATTEMPTS=8;
    interface Progress {void update(long written,long total);}
    interface Exchange {Receipt execute(Attempt a)throws IOException;}
    static final class DigestMismatch extends IOException {
        private static final long serialVersionUID=1L;
    }
    static final class Receipt {
        final long size;
        final String sha256;
        private Receipt(long size,byte[] digest){
            this.size=size;
            StringBuilder text=new StringBuilder(64);
            for(byte b:digest)text.append(Character.forDigit((b>>4)&15,16)).append(Character.forDigit(b&15,16));
            sha256=text.toString();
        }
    }
    private final FileChannel stage;
    private final URI url;
    private final byte[] expected;
    private long offset,total;
    private String tag;
    private byte[] checkpoint;
    private boolean busy,terminal;
    private int attempts;

    private DownloadTransfer(URI url,FileChannel stage,byte[] hash){
        this.url=url;this.stage=stage;
        expected=hash==null?null:hash.clone();
    }
    static DownloadTransfer create(RouteGate.Approved top,RouteGate.Approved target,boolean privateMode,
                                   boolean sensitive,FileChannel stage,byte[] expectedSha256)throws IOException{
        if(privateMode||sensitive||stage==null||(expectedSha256!=null&&expectedSha256.length!=32))throw failed();
        // Reuse the stricter unescaped asset URL subset. No queries, fragments or wrapper rewriting.
        URI parent=ImageRequest.checked(top),url=ImageRequest.checked(target);
        if(!RouteGate.origin(parent).equals(RouteGate.origin(url))||stage.size()!=0)throw failed();
        return new DownloadTransfer(url,stage,expectedSha256);
    }
    private static IOException failed(){return new IOException("Download unavailable or invalid");}
    private static MessageDigest digest()throws IOException{
        try{return MessageDigest.getInstance("SHA-256");}
        catch(NoSuchAlgorithmException absent){throw failed();}
    }
    synchronized boolean canResume(){return !busy&&!terminal&&checkpoint!=null&&attempts<MAX_ATTEMPTS;}
    synchronized void discard()throws IOException{
        if(busy)throw failed();
        terminal=true;tag=null;checkpoint=null;offset=0;
        stage.truncate(0);
    }
    Receipt fetch(SecureHttps.Cancellation cancel,Progress progress)throws IOException{
        return run(cancel,progress,SecureHttps::download);
    }
    // Synthetic tests supply a byte stream here. The live path always uses SecureHttps.
    synchronized Receipt run(SecureHttps.Cancellation cancel,Progress progress,Exchange exchange)throws IOException{
        if(busy||terminal||attempts>=MAX_ATTEMPTS||cancel==null||progress==null||exchange==null)throw failed();
        busy=true;
        boolean success=false;
        Attempt a=new Attempt(cancel,progress);
        try{
            attempts++;
            cancel.check();
            if(stage.size()!=offset){checkpoint=null;throw failed();}
            Receipt receipt=exchange.execute(a);
            cancel.check();
            if(receipt==null||receipt!=a.verified)throw failed();
            terminal=true;success=true;tag=null;checkpoint=null;
            return receipt;
        }finally{
            a.ended=true;
            busy=false;
            if(!success&&(checkpoint==null||attempts>=MAX_ATTEMPTS))discard();
        }
    }
    final class Attempt {
        final URI target=url;
        final SecureHttps.Cancellation cancel;
        private final Progress progress;
        private boolean started,ended;
        private Receipt verified;
        private Attempt(SecureHttps.Cancellation cancel,Progress progress){this.cancel=cancel;this.progress=progress;}
        byte[] request()throws IOException{
            if(started||ended)throw failed();
            String path=url.getRawPath();
            String range=offset==0?"":"Range: bytes="+offset+"-\r\nIf-Range: "+tag+"\r\n";
            String wire="GET "+(path.isEmpty()?"/":path)+" HTTP/1.1\r\nHost: "+url.getHost()+
                "\r\nAccept: */*\r\nAccept-Encoding: identity\r\n"+range+
                "User-Agent: BloodBrowser/0.8 (Android)\r\nConnection: close\r\n\r\n";
            return wire.getBytes(StandardCharsets.US_ASCII);
        }
        private void headers(SecureHttps.Headers h)throws IOException{
            Map<String,String> fields=h.fields;
            String length=fields.get("content-length"),etag=fields.get("etag"),range=fields.get("content-range");
            String type=fields.get("content-type"),encoding=fields.get("content-encoding");
            if(h.noStore||fields.containsKey("location")||fields.containsKey("transfer-encoding")||
               (encoding!=null&&!"identity".equalsIgnoreCase(encoding))||
               (type!=null&&type.toLowerCase(Locale.ROOT).startsWith("multipart"))||
               length==null||!length.matches("[1-9][0-9]{0,7}"))throw failed();
            long size=Long.parseLong(length);
            if(size>MAX_BYTES)throw failed();
            if(offset==0){
                if(h.code!=200||range!=null)throw failed();
                total=size;
                tag=etag!=null&&etag.matches("\"[A-Za-z0-9._~-]{1,96}\"")?etag:null;
            }else{
                String wanted="bytes "+offset+"-"+(total-1)+"/"+total;
                if(h.code!=206||tag==null||!tag.equals(etag)||!wanted.equals(range)||size!=total-offset)throw failed();
            }
        }
        private byte[] readback(long length,byte[] scratch,MessageDigest seed)throws IOException{
            MessageDigest check=digest();
            if(stage.size()!=length)throw failed();
            stage.position(0);
            long count=0;
            while(count<length){
                cancel.check();
                int n=stage.read(ByteBuffer.wrap(scratch,0,(int)Math.min(length-count,scratch.length)));
                if(n<=0)throw failed();
                check.update(scratch,0,n);
                if(seed!=null)seed.update(scratch,0,n);
                count+=n;
            }
            if(stage.size()!=length)throw failed();
            cancel.check();
            return check.digest();
        }
        Receipt receive(InputStream input)throws IOException{
            if(ended||started||input==null)throw failed();
            started=true;
            byte[] prior=checkpoint;
            checkpoint=null; // discard on rejected metadata or corrupt prefix
            cancel.check();
            SecureHttps.Framing framing=new SecureHttps.Framing(input);
            headers(new SecureHttps.Headers(framing,null,true));
            MessageDigest network=digest();
            byte[] buf=framing.buf;
            if(offset>0&&!MessageDigest.isEqual(readback(offset,buf,network),prior))throw failed();
            stage.position(offset);
            progress.update(offset,total);
            try{
                while(offset<total){
                    cancel.check();
                    int limit=(int)Math.min(total-offset,buf.length);
                    int n=framing.in.read(buf,0,limit);
                    if(n<=0||n>limit)throw failed();
                    cancel.check();
                    ByteBuffer bytes=ByteBuffer.wrap(buf,0,n);
                    while(bytes.hasRemaining()){
                        cancel.check();
                        if(stage.write(bytes)<=0)throw failed();
                    }
                    network.update(buf,0,n);
                    offset+=n;
                    progress.update(offset,total);
                }
            }catch(IOException stopped){
                // Resume only from complete writes and a strong, tightly restricted validator.
                if(tag!=null&&offset>0&&offset<total&&stage.size()==offset)checkpoint=network.digest();
                throw stopped;
            }
            cancel.check();
            if(framing.in.read()!=-1)throw failed();
            byte[] hash=network.digest();
            if(expected!=null&&!MessageDigest.isEqual(expected,hash))throw new DigestMismatch();
            stage.force(true);
            if(!MessageDigest.isEqual(hash,readback(total,buf,null)))throw failed();
            verified=new Receipt(total,hash);
            return verified;
        }
    }
}
