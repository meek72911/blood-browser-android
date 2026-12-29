package io.meek.bloodreader;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;
import io.meek.bloodreader.RouteGate.Approved;
import static io.meek.bloodreader.CacheOwnerTest.*;
import static io.meek.bloodreader.ConditionalCacheTest.*;

/** Synthetic parser, owner, and user-approved revalidation. No live transport. */
public final class OriginQuotaTest {
    static final int MAX=65536-28;
    static Approved peer(String path)throws Exception{return RouteGate.approveUrl("https://sub.example.org/"+path);}
    static Approved other(int n)throws Exception{return RouteGate.approveUrl("https://site"+n+".example.org/item");}
    static String fill(int n){char[] c=new char[n];Arrays.fill(c,'x');return new String(c);}
    static int bytes(Memory m){int n=0;for(byte[] v:m.records.values())n+=v.length;return n;}
    static boolean present(CacheOwner o,Approved r){return o.lookup(o.session,r,false)!=null;}

    static void count()throws Exception{
        now=10*S;
        Memory m=new Memory();
        Approved a=route("a"),b=route("b"),c=route("c"),x=peer("a"),y=peer("b");
        try(CacheOwner o=owner(m)){
            put(o,x,BODY);put(o,y,BODY);put(o,a,BODY);put(o,b,BODY);
            ok(present(o,a));put(o,c,BODY);
            ok(m.records.size()==4&&!present(o,b)&&present(o,c)&&present(o,a));
            // Older records at another origin survive repeated local pressure.
            for(int i=0;i<16;i++)put(o,route("next"+i),BODY);
            ok(present(o,x)&&present(o,y)&&m.records.size()==4);
            ok(present(o,route("next15"))&&present(o,route("next14")));
            put(o,other(1),BODY);
            ok(!present(o,x)&&present(o,y)&&m.records.size()==4);
        }
        ok(m.records.isEmpty());
    }
    static void capacity()throws Exception{
        now=10*S;
        Memory m=new Memory();
        Approved a=route("a"),b=route("b"),x=peer("x");
        try(CacheOwner o=owner(m)){
            put(o,x,fill(MAX));
            put(o,a,fill(32740));put(o,b,fill(32740));
            ok(bytes(m)==131072&&m.records.size()==3);
            Set<String> ids=new HashSet<>(m.records.keySet());
            for(int n:new int[]{MAX+1,65536}){
                Approved z=route("large"+n);
                String data=fill(n);
                SecureHttps.Page reply=page(o,z,NORMAL,data);
                CachedPage loaded=CachedPage.load(o,z,false,false,new SecureHttps.Cancellation(),
                    (url,token,approved,session)->reply);
                ok(loaded.html.length==n&&!loaded.fromCache&&!loaded.noStore&&!present(o,z));
                ok(ids.equals(m.records.keySet())&&bytes(m)==131072&&o.session.active());
            }
            // Replace one record with one additional byte. Local pressure must spare x.
            put(o,b,fill(32741));
            ok(!present(o,a)&&present(o,b)&&present(o,x));
            char[] unicode=new char[MAX/2];Arrays.fill(unicode,'é');
            put(o,a,new String(unicode));
            ok(!present(o,b)&&present(o,x)&&o.lookup(o.session,a,false).length==MAX);
            ok(bytes(m)==131072);
            put(o,other(1),"x");
            ok(bytes(m)==65536+29&&!present(o,x)&&present(o,a));
        }
        ok(m.records.isEmpty());
    }
    static void partitions()throws Exception{
        now=10*S;
        Memory m=new Memory();
        Approved a=route("a"),b=route("b"),x=peer("a");
        try(CacheOwner o=owner(m);CacheOwner other=owner(new Memory())){
            put(o,x,BODY);put(o,a,BODY);put(o,b,BODY);
            ok(o.begin(other.session,a,false)==null&&o.lookup(other.session,a,false)==null);
            ok(o.begin(o.session,route("b?q=x"),false)==null);
            ok(!o.commit(o.begin(o.session,route("c"),false),page(o,route("c"),NORMAL,BODY),true));
            ok(m.records.size()==3&&m.writes==3);
            ok(!o.commit(o.begin(o.session,a,false),page(o,a,"Cache-Control: no-store\r\n",BODY),false));
            ok(!present(o,a)&&present(o,b)&&present(o,x));
            ok(o.begin(o.session,b,true)==null&&!present(o,b)&&present(o,x));
            for(boolean[] flags:new boolean[][]{{true,true},{false,false}}){
                try(CacheOwner off=new CacheOwner(flags[0],flags[1],()->now,store(m))){
                    ok(!off.session.active()&&off.begin(off.session,x,false)==null);
                    ok(off.lookup(o.session,x,false)==null&&present(o,x)&&m.records.size()==1);
                }
            }
        }
    }
    static void expiry()throws Exception{
        long start=now=10*S;
        Memory m=new Memory();
        Approved a=route("a"),b=route("b"),x=peer("x");
        try(CacheOwner o=owner(m)){
            put(o,x,BODY);put(o,a,BODY);
            ok(o.commit(o.begin(o.session,b,false),page(o,b,CC,BODY),false));
            now=start+60*S-1;
            ok(present(o,a)&&present(o,b));
            now++;
            ok(!present(o,b)&&!present(o,a)&&o.validator(o.session,a,false)!=null);
            ok(m.records.size()==2); // no validator on b
            put(o,b,BODY);put(o,route("c"),BODY);
            ok(o.validator(o.session,a,false)==null&&o.validator(o.session,x,false)!=null);
            now=start+600*S-1;
            ok(o.validator(o.session,x,false)!=null);
            now++;
            ok(o.validator(o.session,x,false)==null&&m.records.size()==2);
            now+=60*S;
            ok(o.validator(o.session,b,false)==null&&m.records.isEmpty());
        }
    }
    static void conditional()throws Exception{
        article=route("article");
        Approved x=peer("x"),b=route("b");
        for(int mode=0;mode<4;mode++){
            now=10*S;
            Memory m=new Memory();
            try(CacheOwner o=owner(m)){
                // Keep a different origin's oldest record and a same-origin sibling fresh.
                for(Approved r:new Approved[]{x,b})
                    ok(o.commit(o.begin(o.session,r,false),page(o,r,NORMAL.replace("60","300"),BODY),false));
                put(o,article,BODY);
                Object id=o.lookupHit(o.session,article,false,null).recordIdentity;
                now+=60*S;
                int n=mode==2?MAX+1:MAX;
                String reply=mode==0?OK:"HTTP/1.1 200 OK\r\n"+DATE1+TYPE+
                    (mode==3?"Cache-Control: no-store\r\n":CC)+TAG+"Content-Length: "+n+"\r\n\r\n"+fill(n);
                try(UserRevalidation h=UserRevalidation.prepareDocument(o,article,true,false,false,()->true,id)){
                    ok(h!=null&&h.confirmDocument(true));
                    int[] sends={0};
                    UserRevalidation.Document d=h.load((request,token)->{
                        ok(++sends[0]==1&&Arrays.equals(request.request(),data(GET)));
                        return request.receiveDocument(stream(reply),()->DATE+60000);
                    });
                    ok(sends[0]==1&&d.noStore==(mode==3)&&d.fromCache==(mode==0)&&!d.imageAllowed);
                    ok(present(o,x)&&present(o,b)==(mode!=1));
                    ok(present(o,article)==(mode<=1)&&m.writes==(mode==1?4:3));
                    if(mode==0){
                        ok(d.recordIdentity==id&&m.records.size()==3);
                        put(o,route("c"),BODY);ok(!present(o,b)&&present(o,x)&&present(o,article));
                        now+=540*S;ok(o.validator(o.session,article,false)==null);
                    }else{
                        ok(d.html.length==n&&d.recordIdentity==null);
                        if(mode==1)ok(o.lookupHit(o.session,article,false,null).recordIdentity!=id);
                    }
                }
            }
        }
    }
    public static void main(String[] args)throws Exception{
        count();capacity();partitions();expiry();conditional();
        System.out.println("PASS "+checks+" synthetic origin quota assertions");
    }
}
