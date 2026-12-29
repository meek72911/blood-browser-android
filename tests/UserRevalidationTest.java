package io.meek.bloodreader;

import java.io.*;
import java.net.URI;
import java.util.concurrent.*;
import java.util.concurrent.atomic.*;
import static io.meek.bloodreader.UserRevalidation.Outcome.*;
import static io.meek.bloodreader.CacheOwnerTest.*;
import io.meek.bloodreader.RouteGate.Approved;
import io.meek.bloodreader.UserRevalidation.Outcome;

public final class UserRevalidationTest {
    static final long WALL=ConditionalCacheTest.DATE+60_000L;
    static final String OK=ConditionalCacheTest.OK;
    static final CacheOwner.ValidationWire NEVER=(request,cancel)->{throw new AssertionError("unexpected transmission");};
    static final AtomicBoolean eligible=new AtomicBoolean();
    static Approved page;
    static Memory backend;
    static CacheOwner cache;
    static int requests;
    static void reset()throws Exception{
        if(cache!=null)cache.close();
        eligible.set(true);
        requests=0;
        backend=new Memory();
        cache=owner(backend);
        now=10*S;
    }
    static void stale()throws Exception{
        reset();put(cache,page,BODY);now+=60*S;
    }
    static UserRevalidation review(){
        return UserRevalidation.prepare(cache,page,true,false,false,eligible::get);
    }
    static UserRevalidation confirmed(){
        UserRevalidation handle=review();
        if(handle==null||!handle.confirm(true))throw new AssertionError("review unavailable");
        return handle;
    }
    static CacheOwner.ValidationWire wire(String raw){
        return (request,cancel)->{
            if(++requests!=1)throw new AssertionError("second request");
            cancel.check();
            return ConditionalCacheTest.verify(request,raw,WALL);
        };
    }
    static void gates()throws Exception{
        stale();
        ok(UserRevalidation.prepare(null,page,true,false,false,eligible::get)==null);
        ok(UserRevalidation.prepare(cache,page,false,false,false,eligible::get)==null);
        ok(UserRevalidation.prepare(cache,page,true,true,false,eligible::get)==null);
        ok(UserRevalidation.prepare(cache,page,true,false,true,eligible::get)==null);
        ok(UserRevalidation.prepare(cache,page,true,false,false,null)==null);
        ok(UserRevalidation.prepare(cache,page,true,false,false,()->{throw new IllegalStateException();})==null);
        for(Approved bad:new Approved[]{null,route("article?"),route("article?query"),
            new Approved(URI.create("https://example.org:443/article")),new Approved(URI.create("https://example.org/other/../article"))})
            ok(UserRevalidation.prepare(cache,bad,true,false,false,eligible::get)==null);
        eligible.set(false);ok(review()==null);eligible.set(true);
        try(UserRevalidation h=review()){
            ok(h.reviewUrl().equals(page.url.toString()));
            ok(!h.confirm(false)&&!h.confirm(true)&&h.reviewUrl()==null);
            ok(h.execute(NEVER)==NOT_APPROVED);
        }
        try(UserRevalidation h=review()){
            ok(h.execute(NEVER)==NOT_APPROVED&&!h.confirm(true));
        }
        try(UserRevalidation h=review()){
            eligible.set(false);ok(!h.confirm(true));eligible.set(true);
            ok(!h.confirm(true)&&h.execute(NEVER)==NOT_APPROVED);
        }
        try(UserRevalidation h=confirmed()){
            eligible.set(false);ok(h.execute(NEVER)==REVOKED);eligible.set(true);
        }
        try(UserRevalidation h=confirmed()){
            cache.session.close();
            ok(h.execute(NEVER)==REVOKED&&review()==null);
        }
        ok(requests==0);
    }
    static void noCandidate()throws Exception{
        reset();
        try(UserRevalidation h=confirmed()){ok(h.execute(NEVER)==NO_VALIDATOR);}
        put(cache,page,BODY);
        try(UserRevalidation h=confirmed()){ok(h.execute(NEVER)==NO_VALIDATOR);}
        now+=600*S;
        try(UserRevalidation h=confirmed()){ok(h.execute(NEVER)==NO_VALIDATOR);}
        ok(backend.records.isEmpty());
        ok(cache.commit(cache.begin(cache.session,page,false),page(cache,page,ConditionalCacheTest.CC,BODY),false));
        now+=60*S;
        try(UserRevalidation h=confirmed()){ok(h.execute(NEVER)==NO_VALIDATOR);}
        ok(requests==0);
    }
    static void success()throws Exception{
        stale();
        try(UserRevalidation h=confirmed()){
            ok(!h.confirm(true)&&h.reviewUrl()==null);
            ok(h.execute(wire(OK))==VERIFIED&&requests==1);
            ok(h.execute(NEVER)==NOT_APPROVED&&!h.confirm(true));
            ok(backend.writes==1&&cache.lookup(cache.session,page,false)!=null);
            try(UserRevalidation again=confirmed()){ok(again.execute(NEVER)==NO_VALIDATOR);}
        }
        stale();
        backend.records.values().iterator().next()[12]^=1;
        try(UserRevalidation h=confirmed()){ok(h.execute(wire(OK))==REVOKED);}
        ok(backend.records.isEmpty()&&!cache.session.active());
    }
    static void refusals()throws Exception{
        for(String raw:new String[]{OK.replace("304","200"),OK.replace("304","302"),OK.replace("304","412"),
            OK.replace("choice087","other"),OK.replace("public","no-store"),OK.replace("public","private"),
            OK.replace("Content-Type:","Set-Cookie:"),OK+"x",""}){
            stale();
            try(UserRevalidation h=confirmed()){
                ok(h.execute(wire(raw))==NOT_VALIDATED&&requests==1);
                ok(h.execute(NEVER)==NOT_APPROVED&&backend.records.isEmpty());
            }
        }
        stale();
        try(UserRevalidation h=confirmed()){
            ok(h.execute((request,cancel)->{
                requests++;request.request();throw new IOException();
            })==NOT_VALIDATED&&requests==1);
            ok(h.execute(NEVER)==NOT_APPROVED);
        }
        stale();
        try(UserRevalidation h=confirmed()){
            ok(h.execute((request,cancel)->{
                eligible.set(false);request.request();throw new AssertionError("stale request");
            })==REVOKED);
        }
        stale();
        try(UserRevalidation h=confirmed()){
            ok(h.execute((request,cancel)->{
                SecureHttps.ResponsePolicy next=wire(OK).execute(request,cancel);
                eligible.set(false);return next;
            })==REVOKED);
            ok(backend.records.isEmpty());
        }
    }
    static void cancellation()throws Exception{
        stale();
        CountDownLatch entered=new CountDownLatch(1),release=new CountDownLatch(1);
        UserRevalidation h=confirmed();
        FutureTask<Outcome> call=new FutureTask<>(()->h.execute((request,cancel)->{
            request.request();entered.countDown();
            try{if(!release.await(5,TimeUnit.SECONDS))throw new AssertionError();}
            catch(InterruptedException interrupted){throw new IOException();}
            cancel.check();throw new AssertionError("no cancellation");
        }));
        Thread thread=new Thread(call);thread.setDaemon(true);thread.start();
        try{
            ok(entered.await(5,TimeUnit.SECONDS));
            ok(h.execute(NEVER)==NOT_APPROVED&&!h.confirm(true));
        }finally{h.close();release.countDown();}
        ok(call.get(5,TimeUnit.SECONDS)==REVOKED);
        ok(backend.records.isEmpty()&&cache.lookup(cache.session,page,false)==null);
    }
    public static void main(String[] args)throws Exception{
        page=route("article");
        gates();noCandidate();success();refusals();cancellation();
        cache.close();
        System.out.println("PASS "+checks+" user revalidation checks, synthetic only");
    }
}
