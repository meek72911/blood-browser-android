package io.meek.bloodreader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;

public final class HitDestinationTest {
    private static final String BASE="https://example.org/docs/current?old=yes";
    private static int count;

    private static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    private static String anchor(String href){return "<a href=\""+href+"\">Synthetic</a>";}
    private static void allow(String base,String html,String href,String expected)throws IOException{
        RouteGate.Approved r=HitDestination.resolve(base,bytes(html),bytes(href));
        if(!expected.equals(r.url.toASCIIString())||!r.initial(expected).toASCIIString().equals(expected))
            throw new AssertionError("wrong target "+count);
        count++;
    }
    private static void reject(String base,byte[] html,byte[] href){
        try{HitDestination.resolve(base,html,href);throw new AssertionError("accepted "+count);}
        catch(IOException expected){
            if(!"Unverified link destination".equals(expected.getMessage())||expected.getCause()!=null)
                throw new AssertionError("unredacted error");
            count++;
        }
    }
    private static void refuse(String html,String href){reject(BASE,bytes(html),bytes(href));}
    private static String fill(int n){char[] c=new char[n];Arrays.fill(c,'x');return new String(c);}

    public static void main(String[] args)throws Exception{
        allow(BASE,anchor("../intro"),"../intro","https://example.org/intro");
        allow(BASE,anchor("/x"),"https://example.org/x","https://example.org/x");
        allow(BASE,anchor("//other.example.org/path"),"//other.example.org/path","https://other.example.org/path");
        allow(BASE,anchor("?q=a&amp;k=b"),"?q=a&k=b","https://example.org/docs/current?q=a&k=b");
        allow(BASE,anchor("/%E0%A4%95%20a"),"/%E0%A4%95%20a","https://example.org/%E0%A4%95%20a");
        allow(BASE,anchor("/a%2Fb?q=a+b"),"/a%2Fb?q=a+b","https://example.org/a%2Fb?q=a+b");
        allow(BASE,anchor("/one")+anchor("/two"),"/two","https://example.org/two");
        String wrapper="//duckduckgo.com/l/?uddg=https%3A%2F%2Fexample.org%2Fabc&rut=fixture";
        allow(RouteGate.DDG+"synthetic",anchor(wrapper.replace("&","&amp;")),wrapper,"https://example.org/abc");
        String prefix="https://example.org/";
        String exact=prefix+fill(2048-prefix.length());
        allow(BASE,anchor(exact),exact,exact);
        refuse(anchor(exact+"a"),exact+"a");
        refuse(anchor(exact),"./"+fill(2048));
        String doc=anchor("/x");
        allow(BASE,doc+fill(65536-doc.length()),"/x",prefix+"x");
        refuse(doc+fill(65537-doc.length()),"/x");
        refuse(anchor("/x"),"/y");
        refuse(anchor("/x"),"https://other.example.org/x");
        refuse(anchor("/token?a=1"),"/token?a=2");
        refuse(anchor("/a%2Fb"),"/a%2fb");
        refuse(anchor("/a%2Fb"),"/a/b");
        refuse(anchor("/q?a=1&amp;b=2"),"/q?a=1&amp;b=2");
        refuse(anchor("/x"),"");
        refuse("<!--"+doc+"-->","/x");
        refuse("<script>"+doc+"</script>","/x");
        refuse("<a href='/x' download>Skip</a>","/x");
        refuse("<a hidden href='/x'>Skip</a>","/x");
        refuse("<a href='/x' href='/y'>Skip</a>","/x");
        refuse("<base href='https://other.example.org/'>"+doc,"/x");
        refuse(doc+"<BASE/HREF='https://other.example.org/'>","/x");
        refuse(doc+"\0","/x");
        StringBuilder longDoc=new StringBuilder();
        for(int i=0;i<65;i++)longDoc.append(anchor("/"+i));
        refuse(longDoc.toString(),"/64");
        refuse(longDoc.append("<BaSe href='/other/'>").toString(),"/0");
        for(String href:new String[]{"http://example.org/","javascript:void(0)","data:text/plain,test",
            "file:///data","intent://example.org","search:secret","https://user@example.org/","https://127.0.0.1/",
            "https://a.local/","//internal.home/","///other.example.org/"," #x","#local","/p#frag",
            " foo","two words","/line\nfeed","/nul\0","/tab\t","/\\bad","/%0a","/%5c","/%FF",
            "/%C2%80","/%E2%80%AE","/%E2%80%A8","/%C0%AF","/%ZZ","/é","/\u202e"})refuse(anchor(href),href);
        for(String base:new String[]{null,"","blood://home","http://example.org/","https://example.org/../x",
            "https://example.org/#frag",exact+"z"})reject(base,bytes(doc),bytes("/x"));
        reject(BASE,null,bytes("/x"));reject(BASE,new byte[0],bytes("/x"));
        reject(BASE,bytes(doc),null);
        for(byte[] invalid:new byte[][]{{(byte)0xc0,(byte)0xaf},{(byte)0xff},{(byte)0xe2,(byte)0x82},
                {(byte)0xed,(byte)0xa0,(byte)0x80}}){
            reject(BASE,bytes(doc),invalid);
            byte[] broken=Arrays.copyOf(bytes(doc),bytes(doc).length+invalid.length);
            System.arraycopy(invalid,0,broken,bytes(doc).length,invalid.length);
            reject(BASE,broken,bytes("/x"));
        }
        System.out.println("PASS "+count+" renderer hit destination checks (host only, no network)");
    }
}
