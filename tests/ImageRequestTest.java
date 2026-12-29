package io.meek.bloodreader;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;

/** Host synthetic input only. No DNS or network operation. */
public final class ImageRequestTest {
    private static final String DOC="https://example.org/a/document";
    private static final String PNG="https://example.org/a/image.png";
    private static final byte[] IMAGE=Base64.getDecoder().decode(
        "iVBORw0KGgoAAAANSUhEUgAAAAQAAAAECAYAAACp8Z5+AAAAEklEQVR4nGMQq076j4wZSBcAAA2wHyFhBdbXAAAAAElFTkSuQmCC");
    private static final String HEAD="HTTP/1.1 200 OK\r\nContent-Type: image/png\r\n";
    private static final String LENGTH="Content-Length: "+IMAGE.length+"\r\n";
    private static int checks;
    interface Attempt{void attempt()throws IOException;}
    private static void yes(boolean ok){if(!ok)throw new AssertionError("check "+checks);checks++;}
    private static void deny(Attempt test){
        try{test.attempt();throw new AssertionError("accepted at "+checks);}
        catch(IOException expected){yes(!String.valueOf(expected.getMessage()).contains("PRIVATE"));}
    }
    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static byte[] read(String head,byte[] data)throws IOException{
        ByteArrayOutputStream b=new ByteArrayOutputStream();
        b.write(bytes(head+"\r\n"));b.write(data);
        return SecureHttps.parsePng(new ByteArrayInputStream(b.toByteArray()));
    }
    private static SecureHttps.Response document(boolean redirect,String custom,boolean csp)throws IOException{
        String wire=redirect?"HTTP/1.1 302 Found\r\nLocation: /next\r\n":
            "HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Length: 0\r\n";
        return SecureHttps.parse(new ByteArrayInputStream(bytes(wire+custom+"\r\n")),false,csp,null,System::currentTimeMillis);
    }
    public static void main(String[] args)throws Exception{
        for(String ref:new String[]{"image.png","/a/image.png",PNG})
            yes(PNG.equals(ImageRequest.approve(DOC,bytes(ref)).url.toASCIIString()));
        yes("https://example.org/a~b_C-5.png".equals(ImageRequest.approve("https://example.org",bytes("a~b_C-5.png")).url.toString()));
        for(String ref:new String[]{""," ","?PRIVATE","image.png?","a#","a#PRIVATE","https://example.org:443/image.png",
                "https://example.org:/x","https://PRIVATE@example.org/image.png","https://example.org.evil.org/x",
                "https://a.example.org/x","https://Example.org/x","//example.org/image.png","///example.org",
                "http://example.org/image.png","https:/image.png","data:image/png,PRIVATE","file:///PRIVATE",
                "image\n.png","\timage.png","i\u0000","i\\mage.png","ा","//","a//b","../image.png","./a",
                "https://example.org/a/../b","/a/.","/a/..","/x%2f.png","%5C","%252f","%40","%2e%2e","%0a",
                "a%","%E0","%23","/x%3FPRIVATE","a;id=PRIVATE","a&b","a+b"})
            deny(()->ImageRequest.approve(DOC,bytes(ref)));
        for(String page:new String[]{"http://example.org/","https://example.org:443/a",DOC+"?",DOC+"?PRIVATE",
                DOC+"#PRIVATE",DOC+"/../x",DOC+"%2fPRIVATE",DOC+"//x",null})deny(()->ImageRequest.approve(page,bytes("/img")));
        deny(()->ImageRequest.approve(DOC,null));
        deny(()->ImageRequest.approve(DOC,new byte[]{(byte)0xc3,0x28}));
        byte[] longRef=new byte[2049];Arrays.fill(longRef,(byte)'a');
        deny(()->ImageRequest.approve(DOC,longRef));
        deny(()->ImageRequest.approve(DOC,Arrays.copyOf(longRef,2048)));
        // Exact request contains no referrer, credentials, cookies, client hints or document path.
        RouteGate.Approved approved=ImageRequest.approve(DOC,bytes("image.png"));
        String expected="GET /a/image.png HTTP/1.1\r\nHost: example.org\r\nAccept: image/png\r\n"+
            "Accept-Encoding: identity\r\nUser-Agent: BloodBrowser/0.8 (Android)\r\nConnection: close\r\n\r\n";
        yes(Arrays.equals(bytes(expected),SecureHttps.request(approved.url,true)));
        SecureHttps.Cancellation stop=new SecureHttps.Cancellation();stop.cancel();
        deny(()->SecureHttps.fetchPng(approved,stop));
        deny(()->SecureHttps.fetchPng(approved,null));
        deny(()->SecureHttps.fetchPng(null,new SecureHttps.Cancellation()));
        deny(()->SecureHttps.fetchPng(RouteGate.approveUrl(PNG+"?PRIVATE"),new SecureHttps.Cancellation()));
        deny(()->SecureHttps.fetchPng(new RouteGate.Approved(URI.create(PNG+"%2fPRIVATE")),new SecureHttps.Cancellation()));
        deny(()->SecureHttps.request(URI.create(PNG+"?PRIVATE"),true));
        yes(Arrays.equals(IMAGE,read(HEAD+LENGTH,IMAGE)));
        yes(Arrays.equals(IMAGE,read(HEAD.replace("image/png","IMAGE/PNG")+LENGTH+"Set-Cookie: synthetic=x\r\n",IMAGE)));
        byte[] bound=Arrays.copyOf(IMAGE,12288);
        yes(Arrays.equals(bound,read(HEAD+"Content-Length: 12288\r\n",bound)));
        deny(()->read(HEAD+"Content-Length: 12289\r\n",Arrays.copyOf(IMAGE,12289)));
        deny(()->read(HEAD+LENGTH,Arrays.copyOf(IMAGE,IMAGE.length-1)));
        deny(()->read(HEAD+LENGTH,Arrays.copyOf(IMAGE,IMAGE.length+1)));
        deny(()->read(HEAD+LENGTH,new byte[IMAGE.length]));
        for(String field:new String[]{"","Content-Length: 0","Content-Length: -1","Content-Length: 000"+IMAGE.length,
                "Content-Length: +"+IMAGE.length,"Content-Length: "+IMAGE.length+", "+IMAGE.length,
                "Content-Length: 99999999999999999999","Transfer-Encoding: chunked"})
            deny(()->read(HEAD+field+"\r\n",IMAGE));
        for(String extra:new String[]{"Location: /next","Transfer-Encoding: chunked","Content-Encoding: gzip",
                "Content-Encoding: br","Content-Encoding: identity","Trailer: Foo","Content-Disposition: attachment",
                "Content-Range: bytes 0-74/80","Content-Type: image/png","Content-Length: "+IMAGE.length,
                "bad header: ignored"," Location: /next","X: bad\nX: bad"})deny(()->read(HEAD+LENGTH+extra+"\r\n",IMAGE));
        for(String mime:new String[]{"image/jpeg","image/png; charset=UTF-8","image/png, text/html","image/svg+xml","text/html",""})
            deny(()->read(HEAD.replace("image/png",mime)+LENGTH,IMAGE));
        for(int code:new int[]{101,204,206,301,302,303,304,307,308,401,403,404,500})
            deny(()->read(HEAD.replace("200",""+code)+LENGTH,IMAGE));
        for(String field:new String[]{"Content-Security-Policy: default-src 'none'\r\n",
                "cONtent-security-POLICY-report-only:\r\n","content-security-policy:\r\nContent-Security-Policy: img-src *\r\n"}){
            SecureHttps.Response hop=document(true,field,false);
            yes(hop.hasCsp);
            yes(document(false,field,false).page(approved.url).hasCsp);
            yes(document(false,"",document(true,"",hop.hasCsp).hasCsp).page(approved.url).hasCsp);
        }
        yes(!document(false,"X-Content-Security-Policy-Note: none\r\n",false).page(approved.url).hasCsp);
        System.out.println("PASS ImageRequest "+checks+" synthetic assertions");
    }
}
