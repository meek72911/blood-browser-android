package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicBoolean;
import io.meek.bloodreader.UserRevalidation.Document;
import static io.meek.bloodreader.CacheOwnerTest.*;
import static io.meek.bloodreader.ConditionalCacheTest.*;

public final class RevalidationDocumentTest {
    static final long WALL=DATE+60000;
    static final String VALUE="updated";
    static final String NEW_TAG="ETag: \"fresh-v2\"\r\n";
    static final String FULL="HTTP/1.1 200 OK\r\n"+DATE1+CC+NEW_TAG+TYPE+"Content-Length: 7\r\n\r\n"+VALUE;
    static final AtomicBoolean live=new AtomicBoolean();
    static final CacheOwner.ValidationWire NEVER=(request,token)->{throw new AssertionError("unexpected request");};
    static int requests;
    static Object displayed;
    static Object freshIdentity()throws Exception{
        CachedPage p=CachedPage.load(owner,article,false,false,new SecureHttps.Cancellation(),
            (url,token,approved,session)->{throw new AssertionError("unexpected GET");});
        ok(p.fromCache&&p.recordIdentity!=null);
        return p.recordIdentity;
    }
    static void staleDisplay()throws Exception{
        if(owner!=null)owner.close();
        records=new Memory();now=10*S;owner=owner(records);
        put(owner,article,BODY);
        displayed=freshIdentity();
        now+=60*S;
        ok(owner.lookup(owner.session,article,false)==null);
    }
    static UserRevalidation review(Object identity){
        return UserRevalidation.prepareDocument(owner,article,true,false,false,live::get,identity);
    }

    static UserRevalidation prompt()throws Exception{return prompt(true);}
    static UserRevalidation prompt(boolean document)throws Exception{
        live.set(true);requests=0;staleDisplay();
        UserRevalidation h=document?review(displayed):UserRevalidation.prepare(owner,article,true,false,false,live::get);
        ok(h!=null&&h.reviewUrl().equals(article.url.toString())&&(document?h.confirmDocument(true):h.confirm(true)));
        return h;
    }
    static CacheOwner.ValidationWire wire(String response){
        return (request,cancel)->{
            ok(++requests==1&&Arrays.equals(request.request(),data(GET)));
            return request.receiveDocument(stream(response),()->WALL);
        };
    }
    static void accepted()throws Exception{
        try(UserRevalidation h=prompt()){
            Document d=h.load(wire(OK));
            ok(d.recordIdentity==displayed&&freshIdentity()==displayed);
            ok(d.fromCache&&!d.noStore&&!d.imageAllowed&&Arrays.equals(d.html,data(BODY)));
            ok(d.url.equals(article.url.toString())&&requests==1&&records.writes==1);
            denied(()->h.load(NEVER));
        }
        try(UserRevalidation h=prompt()){
            Document d=h.load(wire(FULL));
            ok(d.recordIdentity==null&&freshIdentity()!=displayed);
            ok(!d.fromCache&&!d.noStore&&!d.imageAllowed&&Arrays.equals(d.html,data(VALUE)));
            ok(requests==1&&records.writes==2&&records.records.size()==1);
            d.html[0]=0;
            ok(Arrays.equals(owner.lookup(owner.session,article,false),data(VALUE)));
            now+=60*S;
            ok("\"fresh-v2\"".equals(owner.validator(owner.session,article,false)));
            denied(()->h.load(NEVER));
        }
        for(String policy:new String[]{"Cache-Control: no-store\r\n","Cache-Control: private\r\n",CC+"Set-Cookie: fixture\r\n",
            CC+"Content-Security-Policy: default-src 'none'\r\n",""}){
            try(UserRevalidation h=prompt()){
                Document d=h.load(wire(FULL.replace(CC,policy)));
                ok(!d.fromCache&&!d.imageAllowed&&d.noStore==policy.contains("no-store"));
                ok(requests==1&&records.writes==1&&records.records.isEmpty());
                ok(owner.lookup(owner.session,article,false)==null);
            }
        }
        try(UserRevalidation h=prompt()){
            Document d=h.load(wire(FULL.replace(TYPE,"Content-Type: text/plain\r\n").replace(VALUE,"<hello>")));
            ok(new String(d.html,StandardCharsets.UTF_8).contains("&lt;hello&gt;"));
            ok(!d.imageAllowed&&requests==1);
        }
        try(UserRevalidation h=prompt()){
            Document d=h.load(wire(FULL.replace("Content-Length: 7","Transfer-Encoding: chunked").replace(VALUE,"7\r\nupdated\r\n0\r\n\r\n")));
            ok(Arrays.equals(d.html,data(VALUE))&&requests==1);
        }
    }
    static void reject()throws Exception{
        for(String response:new String[]{FULL.replace("200","302").replace(TYPE,"Location: /next\r\n"),
                FULL.replace("200","307").replace(TYPE,"Location: https://other.org/\r\n"),
                FULL.replace(TYPE,TYPE+"Location: /elsewhere\r\n"),FULL.replace("200","206"),
                FULL.replace("200","412"),FULL.replace("200","500"),FULL+"X",FULL.substring(0,FULL.length()-1),
                FULL.replace(TYPE,TYPE+"Content-Length: 7\r\n"),FULL.replace("text/html","application/octet-stream"),
                FULL.replace("Content-Length: 7","Content-Length: 65537"),OK.replace(TAG,NEW_TAG),OK+"X",
                OK.replace(CC,"Cache-Control: no-store\r\n"),OK.replace(DATE1,""),OK.replace(TYPE,"")}){
            try(UserRevalidation h=prompt()){
                denied(()->h.load(wire(response)));
                ok(requests==1&&records.records.isEmpty());
                denied(()->h.load(NEVER));
            }
        }
        try(UserRevalidation h=prompt()){
            records.records.values().iterator().next()[12]^=1;
            denied(()->h.load(wire(OK)));
            ok(requests==1&&records.records.isEmpty());
        }
        try(UserRevalidation h=prompt()){
            ok(h.execute(NEVER)==UserRevalidation.Outcome.NOT_APPROVED);
            ok(requests==0&&!h.confirm(true));
        }
        try(UserRevalidation h=prompt(false)){
            denied(()->h.load(NEVER));
            ok(requests==0&&!h.confirmDocument(true));
            ok(h.execute(wire(FULL))==UserRevalidation.Outcome.NOT_VALIDATED);
            ok(records.records.isEmpty()&&requests==1);
        }
    }
    static void late()throws Exception{
        for(String response:new String[]{FULL,OK}){
            try(UserRevalidation h=prompt()){
                denied(()->h.load((request,cancel)->{
                    SecureHttps.ResponsePolicy result=wire(response).execute(request,cancel);
                    cancel.cancel();return result;
                }));
                ok(requests==1&&records.records.isEmpty());
            }
            try(UserRevalidation h=prompt()){
                denied(()->h.load((request,cancel)->{
                    SecureHttps.ResponsePolicy result=wire(response).execute(request,cancel);
                    live.set(false);return result;
                }));
                ok(requests==1&&records.records.isEmpty());
            }
            try(UserRevalidation h=prompt()){
                denied(()->h.load((request,cancel)->{
                    SecureHttps.ResponsePolicy result=wire(response).execute(request,cancel);
                    now+=600*S;return result;
                }));
                ok(requests==1&&records.records.isEmpty());
            }
            try(UserRevalidation h=prompt()){
                denied(()->h.load((request,cancel)->{
                    SecureHttps.ResponsePolicy result=wire(response).execute(request,cancel);
                    try{put(owner,article,"newer");}catch(Exception failure){throw new IOException();}
                    return result;
                }));
                ok(requests==1&&Arrays.equals(owner.lookup(owner.session,article,false),data("newer")));
            }
        }
        try(UserRevalidation h=prompt()){
            denied(()->h.load((request,cancel)->{
                request.request();h.close();
                return request.receiveDocument(stream(FULL),()->WALL);
            }));
            ok(records.records.isEmpty());
        }
        live.set(true);staleDisplay();
        try(UserRevalidation h=review(displayed)){
            ok(!h.confirmDocument(false)&&!h.confirmDocument(true)&&!h.confirm(true));
            denied(()->h.load(NEVER));
        }
        UserRevalidation canceled=prompt();canceled.close();
        denied(()->canceled.load(NEVER));
        try(UserRevalidation h=prompt()){
            owner.session.close();
            denied(()->h.load(NEVER));
        }
    }
    static void displaced()throws Exception{
        live.set(true);staleDisplay();
        ok(review(null)==null);
        try(UserRevalidation h=UserRevalidation.prepare(owner,article,true,false,false,live::get)){
            ok(!h.confirmDocument(true)&&!h.confirm(true));
        }
        try(UserRevalidation h=review(displayed)){
            ok(!h.confirm(true)&&!h.confirmDocument(true));
        }
        for(boolean sameTag:new boolean[]{false,true}){
            staleDisplay();
            Object old=displayed;
            // A's review is queued. B installs a new record for the same URL in this session.
            try(UserRevalidation a=review(old)){
                ok(a.confirmDocument(true));
                CacheOwner.Ticket b=owner.begin(owner.session,article,false);
                String tag=sameTag?TAG:NEW_TAG;
                String value=sameTag?BODY:VALUE;
                ok(owner.commit(b,page(owner,article,CC+tag,value),false));
                Object current=freshIdentity();
                ok(current!=old&&owner.lookupHit(owner.session,article,false,old)==null);
                now+=60*S;
                denied(()->a.load(NEVER));
                // Approval obtained after replacement is subject to the same identity check.
                for(Object invalid:new Object[]{old,new Object()}){
                    try(UserRevalidation wrong=review(invalid)){
                        ok(wrong.confirmDocument(true));
                        denied(()->wrong.load(NEVER));
                    }
                }
                ok(records.writes==2&&records.records.size()==1);
                ok((sameTag?"\"choice087\"":"\"fresh-v2\"").equals(owner.validator(owner.session,article,false)));
                try(UserRevalidation right=review(current)){
                    ok(right.confirmDocument(true));
                    Document d=right.load((request,cancel)->{
                        String expected=sameTag?GET:GET.replace("choice087","fresh-v2");
                        ok(Arrays.equals(request.request(),data(expected)));
                        return request.receiveDocument(stream(OK.replace(TAG,tag)),()->WALL);
                    });
                    ok(d.recordIdentity==current&&d.fromCache&&Arrays.equals(d.html,data(value)));
                    ok(freshIdentity()==current&&records.writes==2);
                }
            }
        }
        Object priorSession=displayed;
        staleDisplay();
        try(UserRevalidation crossed=review(priorSession)){
            ok(crossed.confirmDocument(true));
            denied(()->crossed.load(NEVER));
            ok(records.records.size()==1&&records.writes==1);
        }
    }
    public static void main(String[] args)throws Exception{
        article=route("article");
        accepted();reject();late();displaced();owner.close();
        System.out.println("PASS "+checks+" single-response document checks, synthetic only");
    }
}
