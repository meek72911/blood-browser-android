package io.meek.bloodreader;

import java.io.*;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.KeyGenerator;
import static io.meek.bloodreader.CacheOwnerTest.*;
import io.meek.bloodreader.SecureHttps.*;
import io.meek.bloodreader.RouteGate.Approved;

public final class CachedPageTest {
    static Approved a,b,q;
    static CacheOwner owner;
    static final CachedPage.FullGet NEVER=(url,cancel,approval,session)->{throw new AssertionError("unexpected GET");};
    static final class Records implements CacheOwner.Backend {
        final Map<String,byte[]> data=new HashMap<>();
        Runnable onRead,onWrite;
        int writes,reads;
        public void replace(String id,byte[] bytes){
            writes++;data.put(id,bytes.clone());
            if(onWrite!=null)onWrite.run();
        }
        public byte[] read(String id,int length)throws IOException{
            reads++;
            if(onRead!=null)onRead.run();
            byte[] bytes=data.get(id);
            if(bytes==null||bytes.length!=length)throw new IOException();
            return bytes.clone();
        }
        public void remove(String id){data.remove(id);}
    }
    static Records records;
    static void reset()throws Exception{
        if(owner!=null)owner.close();
        now=10*S;
        records=new Records();
        KeyGenerator generator=KeyGenerator.getInstance("AES");generator.init(256);
        owner=new CacheOwner(true,false,()->now,new CacheOwner.SealedStore(records,generator.generateKey()));
    }
    interface Action{void run()throws Exception;}
    static void deny(Action a)throws Exception{
        try{a.run();throw new AssertionError("unexpected success");}
        catch(IOException denied){ok(true);}
    }
    static byte[] bytes(String s){return s.getBytes(StandardCharsets.UTF_8);}
    static final class Wire implements CachedPage.FullGet {
        final Approved initial;
        Approved end;
        CacheSession expected;
        String mime="text/html",headers=NORMAL,body=BODY;
        Runnable after;
        int requests;
        Wire(Approved initial,CacheSession session){this.initial=initial;this.end=initial;expected=session;}
        public Page fetch(String url,Cancellation cancel,SecureHttps.Approval approved,CacheSession session)throws IOException{
            ok(++requests==1&&initial==approved&&url.equals(initial.url.toString())&&session==expected);
            cancel.check();
            String response="HTTP/1.1 200 OK\r\nDate: Sun, 06 Nov 1994 08:49:37 GMT\r\n"+
                headers+"Content-Type: "+mime+"\r\nContent-Length: "+bytes(body).length+"\r\n\r\n"+body;
            CacheProbe probe=CacheProbe.start(session,end.url,end==initial?0:1);
            Page page=SecureHttps.parse(new ByteArrayInputStream(bytes(response)),false,probe,()->784111777000L).page(end.url);
            if(after!=null)after.run();
            return page;
        }
        CachedPage load(boolean force,boolean protectedRequest)throws IOException{
            return CachedPage.load(owner,initial,force,protectedRequest,new Cancellation(),this);
        }
    }
    static void flow()throws Exception{
        reset();
        Wire only=new Wire(a,null);
        CachedPage uncached=CachedPage.load(null,a,false,false,new Cancellation(),only);
        ok(!uncached.fromCache&&uncached.imageAllowed&&!uncached.noStore&&only.requests==1);
        Wire first=new Wire(a,owner.session);first.mime="TEXT/HTML; charset=UTF-8";
        CachedPage live=first.load(false,false);
        ok(first.requests==1&&records.writes==1&&live.url.equals(a.url.toString()));
        ok(Arrays.equals(live.html,bytes(BODY))&&!live.noStore&&live.imageAllowed&&!live.fromCache);
        live.html[0]=0;
        CachedPage hit=CachedPage.load(owner,a,false,false,new Cancellation(),NEVER);
        ok(hit.fromCache&&!hit.imageAllowed&&!hit.noStore&&Arrays.equals(hit.html,bytes(BODY)));
        hit.html[0]=0;
        ok(Arrays.equals(CachedPage.load(owner,a,false,false,new Cancellation(),NEVER).html,bytes(BODY)));
        now+=60*S;
        ok(owner.validator(owner.session,a,false)!=null);
        Wire replacement=new Wire(a,owner.session);replacement.body="changed";
        CachedPage refreshed=replacement.load(false,false);
        ok(!refreshed.fromCache&&replacement.requests==1&&records.writes==2);
        ok(Arrays.equals(refreshed.html,bytes("changed")));
        int reads=records.reads;
        Wire reload=new Wire(a,owner.session);reload.body="replacement";
        CachedPage forced=reload.load(true,false);
        ok(!forced.fromCache&&reload.requests==1&&records.reads==reads&&records.writes==3);
        ok(Arrays.equals(CachedPage.load(owner,a,false,false,new Cancellation(),NEVER).html,bytes("replacement")));
        deny(()->CachedPage.load(owner,a,true,false,new Cancellation(),(u,c,g,s)->{throw new IOException();}));
        ok(records.data.isEmpty()&&owner.lookup(owner.session,a,false)==null);
    }
    static void privacy()throws Exception{
        reset();
        put(owner,a,BODY);
        Wire hidden=new Wire(a,null);hidden.body="sensitive";
        CachedPage p=hidden.load(false,true);
        ok(p.noStore&&!p.fromCache&&!p.imageAllowed&&records.data.isEmpty()&&records.reads==0);
        put(owner,a,BODY);
        Wire noStore=new Wire(a,owner.session);noStore.headers="Cache-Control: no-store\r\n";
        p=noStore.load(true,false);
        ok(p.noStore&&!p.imageAllowed&&records.data.isEmpty());
        Wire query=new Wire(q,null);
        p=query.load(false,false);
        ok(!p.fromCache&&!p.imageAllowed&&records.data.isEmpty());
        put(owner,b,BODY);
        Wire redirected=new Wire(q,null);
        redirected.end=b;redirected.headers="Cache-Control: no-store\r\n";
        p=redirected.load(false,false);
        ok(p.noStore&&!p.imageAllowed&&records.data.isEmpty()&&p.url.equals(b.url.toString()));
        put(owner,b,BODY);
        Wire other=new Wire(a,owner.session);other.end=b;
        p=other.load(false,false);
        ok(!p.fromCache&&records.data.isEmpty()&&other.requests==1);
        Wire token=new Wire(a,owner.session);token.end=q;
        p=token.load(false,false);
        ok(p.noStore&&!p.imageAllowed&&records.data.isEmpty());
        Wire csp=new Wire(a,owner.session);csp.headers+="Content-Security-Policy: default-src 'none'\r\n";
        p=csp.load(false,false);
        ok(!p.imageAllowed&&records.data.isEmpty());
        Wire meta=new Wire(a,owner.session);meta.body="<meta http-equiv='Content-Security-Policy'>";
        ok(!meta.load(false,false).imageAllowed&&records.data.isEmpty());
        Wire plain=new Wire(a,owner.session);plain.mime="text/plain";plain.body="<img>";
        p=plain.load(false,false);
        ok(!p.imageAllowed&&new String(p.html,StandardCharsets.UTF_8).contains("&lt;img&gt;"));
        ok(Arrays.equals(CachedPage.load(owner,a,false,false,new Cancellation(),NEVER).html,p.html));
        Wire cross=new Wire(a,owner.session);cross.end=RouteGate.approveUrl("https://other.org/");
        deny(()->cross.load(true,false));ok(records.data.isEmpty());
        Wire huge=new Wire(a,owner.session);huge.mime="text/plain";
        char[] chars=new char[40000];Arrays.fill(chars,'<');huge.body=new String(chars);
        deny(()->huge.load(false,false));ok(records.data.isEmpty());
    }
    static void revoked()throws Exception{
        reset();
        Cancellation before=new Cancellation();before.cancel();
        deny(()->CachedPage.load(owner,a,false,false,before,NEVER));
        deny(()->CachedPage.load(owner,a,false,false,null,NEVER));
        deny(()->CachedPage.load(owner,null,false,false,new Cancellation(),NEVER));
        deny(()->CachedPage.load(owner,new Approved(URI.create("https://example.org:443/x")),false,false,new Cancellation(),NEVER));
        put(owner,a,BODY);
        Cancellation duringRead=new Cancellation();records.onRead=duringRead::cancel;
        deny(()->CachedPage.load(owner,a,false,false,duringRead,NEVER));
        records.onRead=owner.session::close;
        deny(()->CachedPage.load(owner,a,false,false,new Cancellation(),NEVER));
        deny(()->CachedPage.load(owner,a,true,false,new Cancellation(),NEVER));
        reset();
        Cancellation duringFetch=new Cancellation();
        Wire stop=new Wire(a,owner.session);stop.after=duringFetch::cancel;
        deny(()->CachedPage.load(owner,a,false,false,duringFetch,stop));
        ok(records.data.isEmpty()&&records.writes==0);
        Wire revoke=new Wire(a,owner.session);revoke.after=owner.session::close;
        deny(()->revoke.load(false,false));
        ok(records.writes==0);
        reset();
        Cancellation duringCommit=new Cancellation();records.onWrite=duringCommit::cancel;
        deny(()->CachedPage.load(owner,a,false,false,duringCommit,new Wire(a,owner.session)));
        ok(records.writes==1&&records.data.isEmpty()&&owner.lookup(owner.session,a,false)==null);
        records.onWrite=owner.session::close;
        deny(()->new Wire(a,owner.session).load(false,false));
        ok(records.data.isEmpty());
        owner.close();
    }
    public static void main(String[] args)throws Exception{
        a=route("a");b=route("b");q=route("q?term=test");
        flow();privacy();revoked();
        System.out.println("PASS "+checks+" cached navigation checks using synthetic full GETs only");
    }
}
