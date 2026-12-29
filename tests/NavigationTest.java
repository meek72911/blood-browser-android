package io.meek.bloodreader;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.FutureTask;
import java.util.zip.GZIPOutputStream;

public class NavigationTest {
    static int checks;
    interface Action { void run() throws Exception; }
    static void expect(boolean b){ if(!b)throw new AssertionError("check "+(checks+1));checks++; }
    static void reject(Action a)throws Exception {
        try{a.run();}catch(IOException e){checks++;return;}
        throw new AssertionError("accepted case "+(checks+1));
    }
    static byte[] bytes(String s){ return s.getBytes(StandardCharsets.UTF_8); }
    static byte[] gzip(byte[] b)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        try(GZIPOutputStream g=new GZIPOutputStream(out)){g.write(b);}
        return out.toByteArray();
    }
    static String body(byte[] b,boolean chunked)throws IOException{
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        out.write(bytes("HTTP/1.1 200 OK\r\nContent-Type: text/html\r\nContent-Encoding: gzip\r\n"));
        if(chunked)out.write(bytes("Transfer-Encoding: chunked\r\n\r\n"+Integer.toHexString(b.length)+"\r\n"));
        else out.write(bytes("Content-Length: "+b.length+"\r\n\r\n"));
        out.write(b);
        if(chunked)out.write(bytes("\r\n0\r\n\r\n"));
        return SecureHttps.parse(new ByteArrayInputStream(out.toByteArray())).text;
    }
    static void wpt()throws Exception {
        int before=checks;
        // Adapted from url/resources/urltestdata.json. See WPT-LICENSE.md and docs/NETWORK.md.
        String[] invalid={
            "https://\ufffd",
            "https://%EF%BF%BD",
            "https://x x:12",
            "https://example.com%80/",
            "https://example.com%A0/",
            "https://0x100000000/test",
            "https://256.0.0.1/test",
            "https://%43%7C/",
            "https://[0:1:2:3:4:5:192.0.02.1]/",
            "https://[192.0.2.1::]/",
            "https://[0::0::0]",
            "https://[0:.0]",
            "https://[0:0:]",
            "https://[0:1:2:3:4:5:6:7.0.0.0.1]",
            "https://[0:1.00.0.0.0]",
            "https://[0:1.290.0.0.0]",
            "https://[0:1.23.23]",
            "https://\0y",
            "https://\uffffy",
            "https://\u00ad/",
            "https://%C2%AD/"
        };
        for(String s:invalid)reject(()->RouteGate.fromUserGo(s));
        expect(RouteGate.approveUrl("https://example.com/aaa/bbb/%2e%2e?query").url.toString().equals("https://example.com/aaa/?query"));
        // Cases 37, 596, 597, upgrading just the scheme of the base and expected URL.
        String base="https://example.org/foo/bar";
        for(String q:new String[]{"?","?a=b&c=d","??a=b&c=d"})
            expect(RouteGate.fromUserLink(base,q).url.toASCIIString().equals(base+q));
        System.out.println("PASS "+(checks-before)+" adapted WPT URL cases (included in total)");
    }
    public static void main(String[] args)throws Exception{
        String top="https://example.org/read";
        byte[] download=bytes("<a download='spoof.exe' href='/test.bin'>Open</a><a href='/no' hidden download>Hidden</a>");
        expect(NetworkDocument.links(top,download).isEmpty());
        java.util.List<NetworkDocument.Link> files=NetworkDocument.downloads(top,download);
        expect(files.size()==1&&files.get(0).route.url.toASCIIString().equals("https://example.org/test.bin"));
        expect(!files.get(0).title.contains("spoof")&&!files.get(0).title.contains("Open"));
        expect(NetworkDocument.downloads(top,bytes("<a download href='/x?y'>Query</a><a href='https://other.org/x'>Other</a>")).isEmpty());
        wpt();
        String base="https://example.com/docs/page?q=x";
        RouteGate.Approved approval=RouteGate.approveUrl(base);
        URI redirected=approval.redirect(approval.url,"?q=y",1);
        expect(redirected.toString().equals("https://example.com/docs/page?q=y"));
        expect(redirected.equals(SecureHttps.redirect(approval.url,"?q=y")));
        expect(RouteGate.fromUserGo(" HTTPS://Example.Com/Case?a=Z ").url.toString().equals("https://example.com/Case?a=Z"));
        expect(RouteGate.fromUserGo("Example.COM/docs").url.toString().equals("https://example.com/docs"));
        expect(RouteGate.fromUserGo("new search").url.toString().equals(RouteGate.DDG+"new+search"));
        for(String s:new String[]{"foo.bar.local","https://user:pass@example.com","x.local/path","example.com/with space","example.com:443","é.com","https://foo.test","example.com\n","ftp://example.com"})
            reject(()->RouteGate.fromUserGo(s));
        for(String s:new String[]{"javascript:alert(1)","#anchor","//internal.local/path","https://u:p@example.org","file:///a","///other.org","http://example.org","?q=%0D","https://127.0.0.1"})
            reject(()->RouteGate.fromUserLink(base,s));
        String html="<!--<a href='/comment'>comment</a>--><script>\"<a href='/evil'>script</a>\"</script>"+
            "<textarea><a href='/evil'>bad</a></textarea><a hidden href='/evil'>bad</a>"+
            "<a title='a > b' HREF='../path?x=1&amp;y=2'> <b>Open</b>\n now &amp; \u202Ehere </a>"+
            "<a href='/path?x=1&amp;y=2'>duplicate</a><a href='/one' href='/two'>duplicate attribute</a>"+
            "<a href=//example.org/next>Next</a><a href='javascript:void(0)'>skip</a>";
        List<NetworkDocument.Link> links=NetworkDocument.links(base,bytes(html));
        expect(links.size()==2);
        expect(links.get(0).title.equals("Open now & here"));
        expect(links.get(0).route.url.toString().equals("https://example.com/path?x=1&y=2"));
        expect(links.get(1).route.origin.equals("https://example.org"));
        expect(NetworkDocument.links(base,NetworkDocument.html("text/plain",html)).isEmpty());
        expect(NetworkDocument.links(base,bytes("<base href='/sub/'>"+html)).isEmpty());
        expect(NetworkDocument.links(null,bytes(html)).isEmpty());
        String ddg="<a class='result__a' href='//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.com%2F&amp;rut=fake'>Example</a>";
        links=NetworkDocument.links(RouteGate.DDG+"test",bytes(ddg));
        expect(links.size()==1&&links.get(0).route.url.toString().equals(RouteGate.EXAMPLE));
        links=NetworkDocument.links(RouteGate.DDG+"test",bytes(ddg.replace("//duckduckgo.com","")));
        expect(links.size()==1&&links.get(0).route.url.toString().equals(RouteGate.EXAMPLE));
        expect(NetworkDocument.links(RouteGate.DDG+"test",bytes(ddg.replace("https%3A","http%3A"))).isEmpty());
        StringBuilder many=new StringBuilder();
        for(int i=0;i<1000;i++)many.append("<a href=/").append(i).append(">More</a>");
        expect(NetworkDocument.links(base,bytes(many.toString())).size()==64);
        String text="नमस्कार & hello";
        expect(body(gzip(bytes(text)),false).equals(text));
        expect(body(gzip(bytes(text)),true).equals(text));
        expect(body(gzip(new byte[65536]),true).length()==65536);
        reject(()->body(gzip(new byte[65537]),false));
        reject(()->body(gzip(new byte[]{(byte)0xff}),true));
        byte[] corrupt=gzip(bytes(text));corrupt[corrupt.length-8]^=1;
        reject(()->body(corrupt,true));
        reject(()->body(Arrays.copyOf(corrupt,corrupt.length-9),false));
        expect(NetworkDocument.failure(new IOException("response code 202")).equals("Website returned HTTP 202."));
        SecureHttps.Cancellation cancelled=new SecureHttps.Cancellation();cancelled.start();
        FutureTask<String> pending=new FutureTask<>(()->"pending");
        cancelled.watch(pending);
        Socket raw=new Socket();cancelled.attach(raw);cancelled.cancel();
        expect(raw.isClosed()&&pending.isCancelled());
        reject(()->SecureHttps.resolve("example.com",cancelled));
        reject(()->SecureHttps.connect(new InetAddress[]{InetAddress.getByAddress(new byte[]{127,0,0,1})},new SecureHttps.Cancellation()));
        System.out.println("PASS "+checks+" static navigation, gzip, WPT and cancellation checks (no network)");
    }
}
