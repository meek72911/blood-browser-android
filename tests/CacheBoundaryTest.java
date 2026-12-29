package io.meek.bloodreader;
import java.io.IOException;
import java.util.Arrays;
import java.util.function.BooleanSupplier;
import io.meek.bloodreader.RouteGate.Approved;
import static io.meek.bloodreader.CacheOwnerTest.*;

/** No sockets. Directly exercise the owner even when its normal callers would refuse first. */
public final class CacheBoundaryTest {
    private static int failures, cases;
    private static void check(boolean passed,String label){
        cases++;
        if(!passed){failures++;System.out.println("FAIL "+label);}
    }
    private static void mismatch()throws Exception{
        Approved a=route("article");
        for(Approved end:new Approved[]{route("sibling"),OriginQuotaTest.peer("article"),OriginQuotaTest.other(9)}){
            for(int i=0;i<4;i++){
                now=10*S;
                Memory m=new Memory();
                try(CacheOwner o=owner(m)){
                    put(o,end,BODY);
                    Object identity=o.lookupHit(o.session,end,false,null).recordIdentity;
                    if(i==3)now+=60*S;
                    CacheOwner.Ticket t=o.begin(o.session,a,false);
                    String headers=i==1?"Cache-Control: no-store\r\n":NORMAL;
                    check(!o.commit(t,page(o,end,headers,BODY),i==2),"mismatched reply accepted");
                    check(!o.commit(t,page(o,a,NORMAL,BODY),false),"ticket reused");
                    boolean kept=i==3?o.validator(o.session,end,false)!=null:
                        o.lookupHit(o.session,end,false,identity)!=null;
                    check(kept&&m.writes==1&&m.records.size()==1&&o.session.active(),"other record removed");
                }
            }
        }
    }
    private static void revoked()throws Exception{
        now=10*S;
        Approved a=route("article"),b=route("sibling");
        Memory m=new Memory();
        try(CacheOwner o=owner(m)){
            CacheOwner.Ticket t=o.begin(o.session,a,false);
            SecureHttps.Page reply=page(o,a,NORMAL,BODY);
            o.session.close();
            check(!o.commit(t,reply,false)&&m.writes==0,"late commit");
            check(o.begin(o.session,b,false)==null,"revoked owner issued ticket");
            check(o.lookup(o.session,a,false)==null&&o.validator(o.session,b,false)==null,"revoked read");
        }
        CacheOwner[] ref=new CacheOwner[1];
        try(CacheOwner o=new CacheOwner(true,false,()->{ref[0].session.close();return now;},store(new Memory()))){
            ref[0]=o;
            check(o.begin(o.session,a,false)==null,"revocation during clock check");
        }
        try(CacheOwner o=owner(new Memory())){
            put(o,a,BODY);now+=60*S;
            int[] calls={0};
            BooleanSupplier changed=()->{o.begin(o.session,b,true);return true;};
            boolean result=o.refresh(o.session,a,false,changed,new SecureHttps.Cancellation(),(req,c)->{
                calls[0]++;throw new IOException("unexpected transport");
            });
            check(!result&&calls[0]==0,"superseded validation reached transport");
            check(o.validator(o.session,a,false)!=null,"unrelated stale record lost");
        }
    }
    private static final class RevokingBackend implements CacheOwner.Backend {
        final Memory memory=new Memory();
        CacheOwner owner;
        boolean onRemove,onWrite;
        public void replace(String id,byte[] bytes)throws IOException{
            memory.replace(id,bytes);
            if(onWrite)owner.session.close();
        }
        public void remove(String id){
            memory.remove(id);
            if(onRemove)owner.session.close();
        }
        public byte[] read(String id,int length)throws IOException{return memory.read(id,length);}
    }
    private static void eviction()throws Exception{
        for(boolean duringWrite:new boolean[]{false,true}){
            now=10*S;
            RevokingBackend backend=new RevokingBackend();
            CacheDiskTest.TestKeys keys=new CacheDiskTest.TestKeys();
            CacheOwner.SealedStore store=new CacheOwner.SealedStore(backend,keys.create());
            try(CacheOwner o=new CacheOwner(true,false,()->now,store)){
                backend.owner=o;
                put(o,route("one"),BODY);put(o,route("two"),BODY);
                backend.onRemove=!duringWrite;backend.onWrite=duringWrite;
                Approved a=route("three");
                boolean accepted=o.commit(o.begin(o.session,a,false),page(o,a,NORMAL,BODY),false);
                check(!accepted&&!o.session.active(),"revoked quota write accepted");
                check(backend.memory.writes==(duringWrite?3:2),"new write after quota revocation");
            }finally{keys.destroy();}
            check(backend.memory.records.isEmpty(),"cleanup failed");
        }
    }
    private static void redirect()throws Exception{
        now=10*S;
        Approved a=route("start"),b=route("end"),x=OriginQuotaTest.peer("end");
        try(CacheOwner o=owner(new Memory())){
            put(o,b,BODY);put(o,x,BODY);
            SecureHttps.Page moved=page(o,b,"Cache-Control: no-store\r\n",BODY);
            CachedPage result=CachedPage.load(o,a,true,false,new SecureHttps.Cancellation(),
                (url,cancel,route,session)->moved);
            check(result.noStore&&!result.fromCache&&result.url.equals(b.url.toString()),"approved redirect");
            check(o.lookup(o.session,b,false)==null,"approved no-store missed target");
            check(Arrays.equals(o.lookup(o.session,x,false),ConditionalCacheTest.data(BODY)),"peer removed");
        }
    }
    public static void main(String[] args)throws Exception{
        mismatch();revoked();eviction();redirect();
        if(failures!=0)throw new AssertionError(failures+" failures of "+cases);
        System.out.println("PASS "+cases+" exact URL and owner revocation checks");
    }
}
