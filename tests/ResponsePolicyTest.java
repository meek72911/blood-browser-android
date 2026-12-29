package io.meek.bloodreader;

import io.meek.bloodreader.SecureHttps.*;
import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.Instant;

public final class ResponsePolicyTest {
    private static final URI URL=URI.create("https://example.org/item");
    private static final String DATE="Date: Sun, 06 Nov 1994 08:49:37 GMT\r\n";
    private static final String CC="Cache-Control: public, max-age=60\r\n";
    private static final String TAG="ETag: \"a3-b.2_~\"\r\n";
    private static final String NORMAL=DATE+CC+TAG;
    private static final String BODY="Content-Length: 4\r\n\r\nbody";
    private static final long DATE_MS=Instant.parse("1994-11-06T08:49:37Z").toEpochMilli();
    private static final long S=1_000_000_000L, NOW=100*S;
    private static long clock;
    private static int checks;
    private static final CacheSession SESSION=new CacheSession(true,false,()->clock);
    private static void check(boolean ok,String why){
        if(!ok)throw new AssertionError(why);
        checks++;
    }
    private static InputStream stream(String headers,String body){
        String message="HTTP/1.1 200 OK\r\nContent-Type: text/plain\r\n"+headers+body;
        return new ByteArrayInputStream(message.getBytes(StandardCharsets.US_ASCII));
    }
    private static ResponsePolicy parse(String fields,String framing,long apparentMs,long delay,boolean inherited)throws IOException{
        clock=NOW-delay;
        CacheProbe probe=CacheProbe.start(SESSION,URL,0);
        clock=NOW;
        Page page=SecureHttps.parse(stream(fields,framing),inherited,probe,()->DATE_MS+apparentMs).page(URL);
        check("body".equals(page.text),"policy changed body");
        return page.policy;
    }
    private static ResponsePolicy policy(String headers)throws IOException{
        return parse(headers,BODY,0,0,false);
    }
    private static void denied(ResponsePolicy p,CacheSession s,URI u){
        for(long t:new long[]{NOW,NOW+60*S,NOW+300*S}){
            check(!p.reusableFor(s,u,t),"unexpected freshness "+checks);
            check(p.revalidationTag(s,u,t)==null,"unexpected validator "+checks);
        }
    }
    private static void denied(ResponsePolicy p){denied(p,SESSION,URL);}
    private static void cutoff(ResponsePolicy p,long duration){
        if(duration>0)check(p.reusableFor(SESSION,URL,NOW+duration-1),"too early "+checks);
        check(p.revalidationTag(SESSION,URL,NOW+duration-1)==null,"tag too early");
        check(!p.reusableFor(SESSION,URL,NOW+duration),"too late");
        check("\"a3-b.2_~\"".equals(p.revalidationTag(SESSION,URL,NOW+duration)),"wrong tag");
    }
    private static void timing()throws IOException{
        cutoff(policy(NORMAL),60*S);
        cutoff(parse(NORMAL+"Age: 21\r\n",BODY,0,2*S+1,false),37*S-1);
        cutoff(parse(NORMAL+"Age: 02\r\n",BODY,10250,3*S,false),49*S+750000000L);
        cutoff(parse(NORMAL,BODY,0,S,false),59*S);
        cutoff(policy(DATE+"Cache-Control: PuBlic\r\ncache-CONTROL: max-age=0, must-revalidate\r\n"+TAG),0);
        cutoff(policy(NORMAL.replace("=60","=99999")),300*S);
        cutoff(parse(NORMAL,"Transfer-Encoding: chunked\r\n\r\n4\r\nbody\r\n0\r\n\r\n",0,0,false),60*S);
        ResponsePolicy stale=policy(NORMAL+"Age: 599\r\n");
        check(stale.revalidationTag(SESSION,URL,NOW+S-1)!=null,"stale tag prematurely lost");
        check(stale.revalidationTag(SESSION,URL,NOW+S)==null,"stale tag too long");
        ResponsePolicy fresh=policy(NORMAL);
        for(long t:new long[]{NOW-1,Long.MIN_VALUE,Long.MAX_VALUE,NOW+600*S}){
            check(!fresh.reusableFor(SESSION,URL,t)&&fresh.revalidationTag(SESSION,URL,t)==null,"time out of range");
        }
        for(long wall:new long[]{-1,600000,Long.MAX_VALUE-DATE_MS})denied(parse(NORMAL,BODY,wall,0,false));
        for(long delay:new long[]{-1,15*S+1})denied(parse(NORMAL,BODY,0,delay,false));
        ResponsePolicy noTag=policy(DATE+CC);
        check(noTag.reusableFor(SESSION,URL,NOW)&&noTag.revalidationTag(SESSION,URL,NOW+60*S)==null,"invented tag");
    }
    private static void fields()throws IOException{
        for(String h:new String[]{"",DATE,CC+TAG,DATE+TAG,NORMAL+DATE,NORMAL+CC,NORMAL+TAG,
            NORMAL.replace("Sun","Mon"),NORMAL.replace("GMT","UTC"),NORMAL.replace("Nov","Nan"),
            NORMAL.replace("06"," 6"),NORMAL.replace("1994","1900"),NORMAL.replace("49","62"),
            NORMAL.replace("1994","1995")})denied(policy(h));
        for(String v:new String[]{"no-store","no-cache","private","public","max-age=50","s-maxage=20",
            "max-stale","stale-if-error=60","immutable","extension=\"a,b\"","must-revalidate,must-revalidate",
            "no-cache=\"Set-Cookie\"","no-transform","public,","",",",new String(new char[1025]).replace('\0','x')})
            denied(policy(NORMAL+"Cache-Control: "+v+"\r\n"));
        for(String v:new String[]{"-1","+1","1x","100000","2147483647","1.5","\"30\"","1, 2","","1 2"}){
            denied(policy(NORMAL+"Age: "+v+"\r\n"));
            denied(policy(NORMAL.replace("=60","="+v)));
        }
        denied(policy(NORMAL+"Age: 0\r\nAge: 0\r\n"));
        denied(policy(NORMAL+"Age: 600\r\n"));
        denied(policy(NORMAL.replace("public, ","")));
        denied(policy(NORMAL.replace(", max-age=60","")));
        for(String v:new String[]{"\"\"","W/\"abc\"","abc","\"a b\"","\"a\" , \"b\"","\"foo\\bar\"",
            "\"a\tb\"","\""+new String(new char[97]).replace('\0','b')+"\""})
            denied(policy(DATE+CC+"ETag: "+v+"\r\n"));
        for(String h:new String[]{"Vary","Set-Cookie","Set-Cookie2","WWW-Authenticate","Proxy-Authenticate",
            "Authentication-Info","Proxy-Authentication-Info","Authorization","Cookie","Pragma","Expires",
            "Content-Range","Content-Location","Clear-Site-Data","Location","Content-Disposition"})
            denied(policy(NORMAL+h+": *\r\n"));
        denied(parse(NORMAL,"\r\nbody",0,0,false));
        denied(parse(NORMAL,BODY,0,0,true));
    }
    private static void scope()throws IOException{
        ResponsePolicy p=policy(NORMAL);
        denied(p,null,URL);
        denied(p,SESSION,null);
        denied(p,new CacheSession(true,false,()->clock),URL);
        for(CacheSession s:new CacheSession[]{null,new CacheSession(false,false,()->clock),
            new CacheSession(true,true,()->clock),new CacheSession(true,false,null),
            new CacheSession(true,false,()->{throw new IllegalStateException();})})
            check(CacheProbe.start(s,URL,0)==null,"unavailable session");
        for(String u:new String[]{"https://example.org/ITEM","https://other.example/item","https://example.org/item/",
            "https://example.org/%69tem","https://example.org/item?query","https://example.org/item#frag",
            "https://user@example.org/item","http://example.org/item","https://example.org:443/item","/item"})
            denied(p,SESSION,URI.create(u));
        for(String u:new String[]{"https://example.org/item?query","https://example.org/item?","https://example.org/item#frag",
            "https://user@example.org/item","https://example.org/item/../item","https://example.org/café","https://example.org:443/item",
            "https://127.0.0.1/item","http://example.org/item","/item"})
            check(CacheProbe.start(SESSION,URI.create(u),0)==null,"ineligible URL");
        check(CacheProbe.start(SESSION,URL,1)==null,"redirect hop");
        denied(SecureHttps.parse(stream(NORMAL,BODY)).page(URL).policy);
        CacheProbe probe=CacheProbe.start(SESSION,URL,0);
        Response redirect=SecureHttps.parse(new ByteArrayInputStream(("HTTP/1.1 302 Found\r\nLocation: /item\r\n"+NORMAL+"\r\n")
            .getBytes(StandardCharsets.US_ASCII)),false,probe,()->DATE_MS);
        denied(redirect.policy);
        denied(SecureHttps.parse(stream(NORMAL,BODY),false,probe,()->DATE_MS).policy);
        try{
            SecureHttps.parse(new ByteArrayInputStream("HTTP/1.1 304 Not Modified\r\n\r\n".getBytes(StandardCharsets.US_ASCII)),
                false,CacheProbe.start(SESSION,URL,0),()->DATE_MS);
            throw new AssertionError("accepted unpaired 304");
        }catch(IOException expected){checks++;}
        for(String body:new String[]{"Content-Length: 5\r\n\r\nbody","Content-Length: 4\r\nTransfer-Encoding: chunked\r\n\r\nbody"}){
            try{parse(NORMAL,body,0,0,false);throw new AssertionError("accepted broken body");}
            catch(IOException expected){checks++;}
        }
        SESSION.close();
        denied(p);
        check(CacheProbe.start(SESSION,URL,0)==null,"revoked session");
    }
    public static void main(String[] args)throws Exception{
        timing();fields();scope();
        System.out.println("ResponsePolicyTest passed "+checks+" offline assertions");
    }
}
