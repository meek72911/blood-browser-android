package io.meek.bloodreader;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPOutputStream;

/** Offline response framing and propagation only. The browser state tests own history. */
public final class NoStoreHeaderTest {
    static final URI URL=URI.create("https://example.org/page");
    static final String HEAD="HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n";
    static final String END="Content-Length: 4\r\n\r\nbody";
    static int count;
    static void expect(boolean value){
        if(!value)throw new AssertionError("case "+(count+1));
        count++;
    }
    static byte[] ascii(String text){return text.getBytes(StandardCharsets.US_ASCII);}
    static SecureHttps.Response receive(String wire,boolean previous)throws IOException{
        return SecureHttps.parse(new ByteArrayInputStream(ascii(wire)),previous);
    }
    static boolean marked(String headers)throws IOException{
        return SecureHttps.parse(new ByteArrayInputStream(ascii(HEAD+headers+END))).page(URL).noStore;
    }
    static String cc(String value){return "Cache-Control: "+value+"\r\n";}
    static void reject(String headers)throws IOException{
        try{marked(headers);throw new AssertionError("bad framing accepted");}
        catch(IOException expected){count++;}
    }
    public static void main(String[] args)throws Exception{
        expect(!marked(""));
        expect(!marked("Expires: 0\r\nPragma: no-cache\r\nX-Cache-Control: no-store\r\n"));
        expect(!receive(HEAD+"Content-Length: 8\r\n\r\nno-store",false).noStore);
        for(String value:new String[]{
            "no-store","NO-STORE","private, max-age=0, no-store","no-store, public, s-maxage=300",
            " , ,\tno-STORE\t, ","no-store=0","no-store=\"false\"","must-understand, no-store",
            "foo=\"ab,c\", no-store, max-age=120","foo=\"\\\"inside,comma\\\"\",no-store",
            "foo=\"ends-in-escaped-backslash\\\\\",no-store","no-store, no-store"
        })expect(marked(cc(value)));
        for(String value:new String[]{
            "","  , , ","private","no-cache, max-age=0","must-revalidate, private=\"X, Y\"",
            "public, max-age=600","s-maxage=300","x-no-store","no-stored","no-store-extra",
            "key=no-store","key=\"no-store\"","private=\"no-store, foo\",public",
            "key=\"x\\\",no-store,hidden\", max-age=600","key=\"x\\\\,no-store\", max-age=60",
            "key=\"escaped\\,no-store,comma\"","foo=\"\",immutable","custom\t=\tno-store"
        })expect(!marked(cc(value)));
        // Syntactically ambiguous cache metadata triggers stricter history treatment.
        for(String value:new String[]{
            "x=\"unterminated, no-store","x=\"end\\","no-store; public","public;no-store",
            "public no-store","=\"invalid\"","foo=","foo=\"value\"x","\"no-store\"","x==1"
        })expect(marked(cc(value)));
        expect(marked(cc("public")+cc("no-store")+cc("public")));
        expect(marked(cc("no-store")+cc("public")));
        expect(marked("cAcHe-CoNtRoL:\tprivate=\"X, Y\"\r\nCACHE-CONTROL:\tNo-StOrE\r\n"));
        expect(!marked(cc("private=\"foo, no-store\"")+cc("max-age=600")));
        expect(marked(cc("x=\"open")+cc("public")));
        for(int bits=0;bits<128;bits++){
            StringBuilder word=new StringBuilder();
            int bit=0;
            for(char c:"no-store".toCharArray()){
                if(c!='-'&&(bits&(1<<bit++))!=0)c=Character.toUpperCase(c);
                word.append(c);
            }
            expect(marked(cc("public, "+word+", max-age=900")));
        }
        for(int status:new int[]{301,302,303,307,308}){
            SecureHttps.Response r=receive("HTTP/1.1 "+status+" Redirect\r\n"+cc("no-store")+"Location: /next\r\n\r\n",false);
            expect(r.noStore&&"/next".equals(r.location));
            try{r.page(URL);throw new AssertionError("redirect exposed as page");}
            catch(IllegalStateException expected){count++;}
        }
        // An injected query must remain transient even if a later hop removes it.
        for(int mask=0;mask<8;mask++){
            boolean inherited=false;
            URI current=URL;
            RouteGate.Approved approved=RouteGate.approveUrl(URL.toASCIIString());
            for(int i=0;i<3;i++){
                String path="/next"+i+((mask&(1<<i))!=0?"?token=synthetic":"");
                SecureHttps.Response redir=receive("HTTP/1.1 302 Found\r\n"+cc("public")+"Location: "+path+"\r\n\r\n",inherited);
                URI target=approved.redirect(current,redir.location,i+1);
                expect(target.equals(SecureHttps.redirect(current,redir.location)));
                inherited=SecureHttps.carryPrivacy(redir.noStore,target);
                current=target;
            }
            expect(receive(HEAD+cc("public")+END,inherited).page(current).noStore==(mask!=0));
        }
        expect(SecureHttps.carryPrivacy(true,URL));
        expect(!SecureHttps.carryPrivacy(false,URI.create("https://example.org/p%3Fq")));
        // Every combination over three redirects and a final response.
        for(int flags=0;flags<16;flags++){
            boolean inherited=false;
            for(int i=0;i<3;i++){
                String value=(flags&(1<<i))==0?"public":"no-store";
                inherited=receive("HTTP/1.1 302 Found\r\n"+cc(value)+"Location: /hop\r\n\r\n",inherited).noStore;
            }
            String value=(flags&8)==0?"max-age=120":"no-store";
            SecureHttps.Page page=receive(HEAD+cc(value)+END,inherited).page(URL);
            expect(page.noStore==(flags!=0)&&URL.equals(page.url)&&"body".equals(page.text));
        }
        expect(!marked(cc("public")));
        ByteArrayOutputStream gz=new ByteArrayOutputStream();
        try(GZIPOutputStream compressed=new GZIPOutputStream(gz)){compressed.write(ascii("body"));}
        ByteArrayOutputStream wire=new ByteArrayOutputStream();
        wire.write(ascii(HEAD+cc("private, no-store")+"Content-Encoding: gzip\r\nTransfer-Encoding: chunked\r\n\r\n"+
                         Integer.toHexString(gz.size())+"\r\n"));
        gz.writeTo(wire);
        wire.write(ascii("\r\n0\r\n\r\n"));
        SecureHttps.Page compressed=SecureHttps.parse(new ByteArrayInputStream(wire.toByteArray())).page(URL);
        expect(compressed.noStore&&"body".equals(compressed.text));
        StringBuilder many=new StringBuilder();
        for(int i=0;i<125;i++)many.append(cc("public"));
        expect(marked(many.toString()+cc("no-store")));
        reject(many.toString()+cc("no-store")+cc("public"));
        reject("Cache-Control : no-store\r\n");
        reject(cc("public")+" no-store\r\n");
        reject(cc("no-store")+"Content-Length: 4\r\n");
        reject(cc("no-store")+"Transfer-Encoding: chunked\r\n");
        System.out.println("PASS "+count+" no-store header and redirect checks (host, synthetic HTTP only)");
    }
}
