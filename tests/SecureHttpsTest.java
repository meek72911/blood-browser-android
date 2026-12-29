package io.meek.bloodreader;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;

public class SecureHttpsTest {
    static int count=0;
    interface Run { void run() throws Exception; }
    static void yes(boolean ok,String detail){++count;if(!ok)throw new AssertionError(detail);}
    static void reject(Run r,String detail)throws Exception{++count;try{r.run();}catch(IOException e){return;}throw new AssertionError("accepted "+detail);}
    static InetAddress ip(int... n)throws Exception{byte[] b=new byte[n.length];for(int i=0;i<n.length;i++)b[i]=(byte)n[i];return InetAddress.getByAddress(b);}
    static InetAddress v6(int... n)throws Exception{byte[] b=new byte[16];for(int i=0;i<n.length;i++)b[i]=(byte)n[i];return Inet6Address.getByAddress(null,b,0);}
    static SecureHttps.Response parse(String s)throws Exception{return SecureHttps.parse(new ByteArrayInputStream(s.getBytes(StandardCharsets.UTF_8)));}
    static String head="HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=UTF-8\r\n";
    public static void main(String[] args)throws Exception{
        String[] valid={"https://example.test","https://example.test:443/a?q=%E0%A4%AE","HTTPS://EXAMPLE.TEST/a","https://sub.example.test/path","https://html.duckduckgo.com/html/?q=coffee"};
        for(String u:valid)yes(SecureHttps.validate(u).getHost()!=null,u);
        String[] bad={"http://example.test","file:///x","data:text/html,x","javascript:alert(1)","https://localhost","https://x.local","https://a.internal","https://127.0.0.1","https://2130706433","https://0177.0.0.1","https://0x7f000001","https://127.0.0.0x1","https://a.123","https://[::1]/","https://example.test:","https://example.test:444","https://example.test:0443","https://example.test./","https://evil.test@public.test","https://user:pass@public.test","https://example.test/#x","https://example.test/\r\nX:1","https://example.test/%0a","https://example.test/%0D","https://example.test/%00","https://example.test\\foo","https://bücher.test","https://example.test/%gg","https://a..test","https://-a.test","https://a_.test","https://.test","https://a","https://a.test/x y"};
        for(String u:bad)reject(()->SecureHttps.validate(u),u);
        URI ddg=new URI("https://html.duckduckgo.com/html/?q=test");
        yes(SecureHttps.resolveUserLink(ddg,"//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.test%2Fa%3Fx%3D1%26y%3D2&rut=synthetic").toString().equals("https://example.test/a?x=1&y=2"),"visible result decoded once");
        yes(SecureHttps.resolveUserLink(ddg,"https://example.test/a").toString().equals("https://example.test/a"),"direct visible result");
        yes(SecureHttps.resolveUserLink(new URI("https://example.test/a"),"../b").toString().equals("https://example.test/../b")||SecureHttps.resolveUserLink(new URI("https://example.test/a"),"../b").toString().equals("https://example.test/b"),"relative user link");
        for(String link:new String[]{"javascript:alert(1)","https://127.0.0.1","//duckduckgo.com/l/?uddg=http%3A%2F%2Fexample.test","//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.test&uddg=https%3A%2F%2Fother.test","//duckduckgo.com/l/?uddg=https%253A%252F%252Fexample.test","//duckduckgo.com/l/?uddg=https%3A%2F%2F127.0.0.1","//duckduckgo.com/l/?rut=synthetic"})
            reject(()->SecureHttps.resolveUserLink(ddg,link),"unsafe result link");
        String q=SecureHttps.searchUrl("मराठी & Hindi+").toASCIIString();
        yes(q.equals("https://html.duckduckgo.com/html/?q=%E0%A4%AE%E0%A4%B0%E0%A4%BE%E0%A4%A0%E0%A5%80+%26+Hindi%2B"),q);
        reject(()->SecureHttps.searchUrl(""),"blank search");
        reject(()->SecureHttps.searchUrl("a\nb"),"control search");
        reject(()->SecureHttps.searchUrl("a".repeat(301)),"long search");
        yes(SecureHttps.redirect(new URI("https://a.test/a"),"/next").toString().equals("https://a.test/next"),"relative redirect");
        for(String u:new String[]{"http://b.test/","//127.0.0.1/a","https://u:p@b.test/","https://b.test:444/a","https://b.test/#x","https://b.test/path"})
            reject(()->SecureHttps.redirect(new URI("https://a.test/a"),u),"redirect");
        int[][] blocked={{168,63,129,16},{0,1,2,3},{10,0,0,1},{127,255,255,255},{100,64,0,1},{100,127,255,255},{169,254,0,1},{172,16,0,1},{172,31,255,255},{192,168,0,1},{192,0,0,1},{192,0,2,1},{192,88,99,1},{198,18,0,1},{198,19,0,1},{198,51,100,1},{203,0,113,1},{224,0,0,1},{240,0,0,1},{255,255,255,255}};
        for(int[] b:blocked)yes(!SecureHttps.isPublic(ip(b)),Arrays.toString(b));
        yes(SecureHttps.isPublic(ip(8,8,8,8)),"public ipv4");
        yes(SecureHttps.isPublic(ip(100,63,255,255)),"CGN boundary lower");
        yes(SecureHttps.isPublic(ip(100,128,0,0)),"CGN boundary upper");
        for(InetAddress a:Arrays.asList(v6(0),v6(0xfe,0x80),v6(0xfc),v6(0xff),v6(0x20,1,0,0),v6(0x20,1,0x0d,0xb8),v6(0x20,2),v6(0x3f,0xff),v6(0x00,0x64,0xff,0x9b)))
            yes(!SecureHttps.isPublic(a),"denied v6 "+a);
        yes(!SecureHttps.isPublic(v6(0,0,0,0,0,0,0,0,0,0,255,255,8,8,8,8)),"mapped v6");
        yes(SecureHttps.isPublic(v6(0x26,0x06,0x47,0,0,0,0,0,0,0,0,0,0,0,0x11,0x11)),"public v6");
        reject(()->SecureHttps.validated(new InetAddress[]{ip(8,8,8,8),ip(10,1,1,1)}),"mixed DNS");
        reject(()->SecureHttps.validated(new InetAddress[]{}),"empty DNS");
        InetAddress[] many=new InetAddress[17];Arrays.fill(many,ip(8,8,8,8));reject(()->SecureHttps.validated(many),"many DNS");
        yes(SecureHttps.validated(new InetAddress[]{ip(8,8,8,8)}).length==1,"public DNS fixture");
        yes(parse(head+"Content-Length: 65536\r\n\r\n"+"a".repeat(65536)).text.length()==65536,"exact renderer cap");
        yes(parse(head+"Content-Length: 4\r\n\r\n<hi>").text.equals("<hi>"),"length");
        yes(parse(head+"Transfer-Encoding: chunked\r\n\r\n2\r\n<e\r\n2\r\n/>\r\n0\r\n\r\n").text.equals("<e/>"),"chunked");
        yes(parse(head+"\r\nमराठी").text.equals("मराठी"),"EOF UTF8");
        yes(parse("HTTP/1.1 302 Found\r\nLocation: /x\r\n\r\n").location.equals("/x"),"redirect");
        yes(parse(head+"Set-Cookie: a=b\r\nSet-Cookie: c=d\r\nContent-Length: 0\r\n\r\n").text.isEmpty(),"ignore cookies");
        String[] malformed={"HTTP/1.1 101 Switching\r\n\r\n","HTTP/1.1 100 Continue\r\n\r\n","HTTP/1.1 403 Forbidden\r\n\r\n","HTTP/1.1 200 OK\nContent-Type: text/html\n\n","HTTP/1.1 200 OK\r\nContent-Type: application/javascript\r\n\r\nx","HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=iso-8859-1\r\n\r\n","HTTP/1.1 200 OK\r\n\r\n",head+" folded\r\n\r\n",head+"X : val\r\n\r\n",head+"Content-Length: 3\r\nContent-Length: 3\r\n\r\nabc",head+"Content-Length: 3\r\nTransfer-Encoding: chunked\r\n\r\nabc",head+"Content-Length: 65537\r\n\r\n",head+"Content-Length: 04\r\n\r\ntest",head+"Content-Length: -1\r\n\r\n",head+"Content-Length: 4\r\n\r\nabc",head+"Transfer-Encoding: gzip\r\n\r\n",head+"Content-Encoding: gzip\r\n\r\n",head+"Transfer-Encoding: chunked\r\n\r\n1;ext=x\r\na\r\n0\r\n\r\n",head+"Transfer-Encoding: chunked\r\n\r\n1\r\na\n0\r\n\r\n",head+"Transfer-Encoding: chunked\r\n\r\n0\r\nX: x\r\n\r\n",head+"Transfer-Encoding: chunked\r\n\r\n10001\r\n","HTTP/1.1 302 Found\r\n\r\n",head+"X: "+"a".repeat(4097)+"\r\n\r\n",head+("X: x\r\n".repeat(129))+"\r\n",head+("X: "+"a".repeat(4090)+"\r\n").repeat(9)+"\r\n"};
        for(String s:malformed)reject(()->parse(s),"response malformed");
        reject(()->parse(head+"\r\n"+"x".repeat(SecureHttps.MAX_BODY+1)),"EOF cap");
        byte[] prefix=(head+"Content-Length: 1\r\n\r\n").getBytes(StandardCharsets.US_ASCII);
        byte[] invalid=Arrays.copyOf(prefix,prefix.length+1);invalid[prefix.length]=(byte)0xff;
        reject(()->SecureHttps.parse(new ByteArrayInputStream(invalid)),"invalid UTF8");
        SecureHttps.Cancellation c=new SecureHttps.Cancellation();c.cancel();reject(c::start,"pre-cancelled");
        SecureHttps.Cancellation c2=new SecureHttps.Cancellation();c2.start();reject(c2::start,"single-use");
        c2.cancel();reject(c2::check,"cancelled");
        System.out.println("PASS "+count+"/"+count+" synthetic checks (no DNS or sockets used)");
    }
}
