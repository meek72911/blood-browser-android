package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.zip.GZIPOutputStream;
import io.meek.bloodreader.SecureHttps.*;
import static io.meek.bloodreader.CacheOwnerTest.*;

/** Synthetic HTTP input only. The validator never uses the live transport in this suite. */
public final class ConditionalCacheTest {
    static final long DATE=784111777000L;
    static final String HEADER="HTTP/1.1 304 Not Modified\r\n";
    static final String DATE1="Date: Sun, 06 Nov 1994 08:50:37 GMT\r\n";
    static final String TYPE="Content-Type: text/html\r\n";
    static final String CC="Cache-Control: public, max-age=60\r\n";
    static final String TAG="ETag: \"choice087\"\r\n";
    static final String OK=HEADER+DATE1+CC+TAG+TYPE+"\r\n";
    static final String GET="GET /article HTTP/1.1\r\nHost: example.org\r\nAccept: text/html, text/plain;q=0.9\r\n"+
        "Accept-Encoding: gzip, identity\r\nUser-Agent: BloodBrowser/0.8 (Android)\r\nConnection: close\r\n"+
        "If-None-Match: \"choice087\"\r\n\r\n";
    static RouteGate.Approved article;
    static CacheOwner owner;
    static Memory records;
    static final CacheOwner.ValidationWire NEVER=(request,cancel)->{throw new AssertionError("unexpected request");};
    static byte[] data(String wire){return wire.getBytes(StandardCharsets.US_ASCII);}
    static InputStream stream(String wire){return new ByteArrayInputStream(data(wire));}
    static void stale()throws Exception{
        if(owner!=null)owner.close();
        records=new Memory();now=10*S;owner=owner(records);
        put(owner,article,BODY);
        now+=60*S;
        ok(owner.lookup(owner.session,article,false)==null);
    }
    static ResponsePolicy verify(Conditional c,String wire,long wall)throws IOException{
        ok(GET.equals(new String(c.request(),StandardCharsets.US_ASCII)));
        return c.receive(stream(wire),()->wall);
    }
    static boolean renew(String wire,long wall){
        return owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->verify(c,wire,wall));
    }
    static void rejected(String wire)throws Exception{
        stale();
        ok(!renew(wire,DATE+60000));
        ok(records.records.isEmpty()&&owner.lookup(owner.session,article,false)==null);
    }
    interface Task{void run()throws Exception;}
    static void denied(Task task)throws Exception{
        try{task.run();throw new AssertionError("accepted unmatched 304");}
        catch(IOException expected){ok(true);}
    }
    static void success()throws Exception{
        stale();
        ok(renew(OK,DATE+60000));
        ok(records.writes==1&&BODY.equals(new String(owner.lookup(owner.session,article,false),StandardCharsets.UTF_8)));
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),NEVER));
        now+=60*S;
        ok(owner.lookup(owner.session,article,false)==null);
        ok(!renew(OK,DATE+120000));
        stale();now+=539*S;
        String late=OK.replace("08:50:37","08:59:36");
        ok(renew(late,DATE+599000));
        ok(owner.lookup(owner.session,article,false)!=null);
        now+=S;
        ok(owner.lookup(owner.session,article,false)==null&&records.records.isEmpty());
        stale();
        ok(renew(OK.replace(TYPE,TYPE+"Age: 58\r\n"),DATE+60000));
        now+=2*S;
        ok(owner.lookup(owner.session,article,false)==null);
        stale();
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->{
            ResponsePolicy next=verify(c,OK,DATE+60000);
            now+=60*S;return next;
        }));
        stale();
        records.records.values().iterator().next()[12]^=1;
        ok(renew(OK,DATE+60000));
        ok(owner.lookup(owner.session,article,false)==null&&records.records.isEmpty());
    }
    static void malformed()throws Exception{
        denied(()->SecureHttps.parse(stream(OK)));
        for(String field:new String[]{DATE1,CC,TAG,TYPE})rejected(OK.replace(field,""));
        for(String bad:new String[]{"W/\"choice087\"","\"Choice087\"","\"other\"","\"two\", \"choice087\"","*","\"\""})
            rejected(OK.replace("\"choice087\"",bad));
        for(String extra:new String[]{DATE1,CC,TAG,TYPE,"Content-Length: 0\r\n","Content-Length: 4\r\n",
            "Content-Encoding: gzip\r\n","Transfer-Encoding: chunked\r\n","Age: 60\r\n","Age: 1\r\nAge: 1\r\n",
            "Connection: ETag\r\n","Cache-Control: private\r\n","Cache-Control: no-store\r\n","Cache-Control: no-cache\r\n"})
            rejected(OK.replace(TYPE,TYPE+extra));
        for(String field:new String[]{"Set-Cookie","Set-Cookie2","WWW-Authenticate","Proxy-Authenticate",
            "Authorization","Proxy-Authorization","Authentication-Info","Proxy-Authentication-Info","Cookie",
            "Content-Security-Policy","Content-Security-Policy-Report-Only","Location","Content-Range","Content-Location",
            "Vary","Clear-Site-Data","Trailer","Expires","Warning","X-Unsupported"})
            rejected(OK.replace(TYPE,TYPE+field+": synthetic\r\n"));
        for(String wire:new String[]{OK+"x",OK+"\r\n",OK.replace("304","200"),OK.replace("304","302"),
            OK.replace("304","206"),OK.replace("08:50:37","08:49:37"),OK.replace("08:50:37","08:50:38"),
            OK.replace("=60","=0"),OK.replace("text/html","text/plain"),OK.replace("public, ",""),
            OK.replace("GMT","UTC"),OK.substring(0,OK.length()-2)})rejected(wire);
    }
    static void scope()throws Exception{
        stale();
        CacheSession other=new CacheSession(true,false,()->now);
        ok(!owner.refresh(other,article,false,()->true,new Cancellation(),NEVER));
        ok(!owner.refresh(owner.session,article,true,()->true,new Cancellation(),NEVER));
        for(String raw:new String[]{"ARTICLE","article?","article?name=1","other"})
            ok(!owner.refresh(owner.session,route(raw),false,()->true,new Cancellation(),NEVER));
        ok(!owner.refresh(owner.session,article,false,()->false,new Cancellation(),NEVER));
        ok(records.records.isEmpty());
        stale();
        Cancellation canceled=new Cancellation();canceled.cancel();
        ok(!owner.refresh(owner.session,article,false,()->true,canceled,NEVER));
        stale();
        AtomicBoolean live=new AtomicBoolean(true);
        ok(!owner.refresh(owner.session,article,false,live::get,new Cancellation(),(c,t)->{
            ResponsePolicy next=verify(c,OK,DATE+60000);
            live.set(false);
            return next;
        }));
        ok(records.records.isEmpty());
        stale();
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->{
            ResponsePolicy next=verify(c,OK,DATE+60000);
            t.cancel();return next;
        }));
        stale();
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->{
            c.request();owner.begin(owner.session,article,true);
            return c.receive(stream(OK),()->DATE+60000);
        }));
        ok(records.records.isEmpty());
        stale();
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->{
            owner.session.close();c.request();throw new AssertionError();
        }));
        stale();
        Conditional[] saved=new Conditional[1];
        ok(owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->{
            saved[0]=c;return verify(c,OK,DATE+60000);
        }));
        denied(()->saved[0].request());
        denied(()->saved[0].receive(stream(OK),()->DATE+60000));
        stale();
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),
            (c,t)->c.receive(stream(OK),()->DATE+60000)));
        stale();
        ok(!owner.refresh(owner.session,article,false,()->true,new Cancellation(),(c,t)->{
            c.request();now+=16*S;return c.receive(stream(OK),()->DATE+76000);
        }));
    }
    static void gzip(boolean repeat)throws Exception{
        owner.close();records=new Memory();owner=owner(records);
        ByteArrayOutputStream compressed=new ByteArrayOutputStream();
        try(GZIPOutputStream gzip=new GZIPOutputStream(compressed)){gzip.write(data(BODY));}
        ByteArrayOutputStream wire=new ByteArrayOutputStream();
        wire.write(data("HTTP/1.1 200 OK\r\n"+DATE1+CC+TAG+TYPE+"Content-Encoding: gzip\r\nContent-Length: "+
            compressed.size()+"\r\n\r\n"));compressed.writeTo(wire);
        Page p=SecureHttps.parse(new ByteArrayInputStream(wire.toByteArray()),false,
            CacheProbe.start(owner.session,article.url,0),()->DATE+60000).page(article.url);
        ok(owner.commit(owner.begin(owner.session,article,false),p,false));
        now+=60*S;
        String reply=OK.replace("08:50:37","08:51:37");
        if(repeat)reply=reply.replace(TYPE,TYPE+"Content-Encoding: gzip\r\n");
        ok(renew(reply,DATE+120000)==repeat);
        ok((owner.lookup(owner.session,article,false)!=null)==repeat);
    }
    private static void admissionCase(String extra,String mime,String body,boolean gzip,boolean csp,boolean allow)throws Exception{
        owner.close();records=new Memory();owner=owner(records);
        byte[] payload=data(body);
        if(gzip){
            ByteArrayOutputStream encoded=new ByteArrayOutputStream();
            try(GZIPOutputStream zip=new GZIPOutputStream(encoded)){zip.write(payload);}
            payload=encoded.toByteArray();extra+="Content-Encoding: gzip\r\n";
        }
        ByteArrayOutputStream wire=new ByteArrayOutputStream();
        wire.write(data("HTTP/1.1 200 OK\r\n"+DATE1+CC+TAG+extra+"Content-Type: "+mime+
            "\r\nContent-Length: "+payload.length+"\r\n\r\n"));wire.write(payload);
        Page p=SecureHttps.parse(new ByteArrayInputStream(wire.toByteArray()),false,
            CacheProbe.start(owner.session,article.url,0),()->DATE+60000).page(article.url);
        ok(p.hasCsp==csp);
        ok(p.policy.reusableFor(owner.session,article.url,now)==allow);
        ok((p.policy.revalidationTag(owner.session,article.url,now+60*S)!=null)==allow);
        ok(owner.commit(owner.begin(owner.session,article,false),p,false)==allow);
        ok((owner.lookup(owner.session,article,false)!=null)==allow);
        now+=60*S;
        ok((owner.validator(owner.session,article,false)!=null)==allow);
        ok(records.writes==(allow?1:0));
    }
    static void admission()throws Exception{
        String meta="<MeTa hTtP-EqUiV = 'Content-Security-Policy' content=\"default-src 'none'\">";
        for(String field:new String[]{"Connection: ETag","Connection: Cache-Control","Connection: close, ETag",
                "Connection: close\r\nConnection: close","Connection: keep-alive","Connection: ","Proxy-Connection: close",
                "Keep-Alive: timeout=2","Upgrade: h2c","TE: trailers","Cache_Control: no-store","Set_Cookie: synthetic",
                "Proxy_Authorization: synthetic","Content_Location: /other","X-Content-Security-Policy-Note: none"})
            admissionCase(field+"\r\n","text/html",BODY,false,false,false);
        for(String name:new String[]{"Content_Security_Policy","CONTENT-SECURITY_POLICY-report_only",
                "X-Content-Security-Policy","X-WebKit-CSP","X_WebKit_CSP_Report_Only","Content-Security-Policy-Report-Only"})
            admissionCase(name+": default-src 'none'\r\n","text/html",BODY,false,true,false);
        admissionCase("","text/html",meta,false,true,false);
        admissionCase("","TEXT/HTML; charset=UTF-8",meta,true,true,false);
        admissionCase("","text/html","<meta http-equiv=Content-Security-Polic&#121;>",false,true,false);
        admissionCase("","text/html","<meta http_equiv=refresh>",false,true,false);
        admissionCase("","text/html","<m\0eta>",false,true,false);
        admissionCase("Connection: ClOsE\r\n","text/html","<meta charset=utf-8>ok",false,false,true);
        admissionCase("","text/plain",meta,false,false,true);
        rejected(OK.replace(TYPE,TYPE+"Connection: close\r\nConnection: close\r\n"));
        stale();ok(renew(OK.replace(TYPE,TYPE+"Connection: close\r\n"),DATE+60000));
    }
    public static void main(String[] args)throws Exception{
        article=route("article");
        success();malformed();scope();gzip(false);gzip(true);admission();owner.close();
        System.out.println("PASS "+checks+" conditional cache checks, synthetic only");
    }
}
