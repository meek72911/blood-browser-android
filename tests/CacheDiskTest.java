package io.meek.bloodreader;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import static io.meek.bloodreader.CacheOwnerTest.*;

/** Host filesystem and JCA. No Android provider, network, or real pages. */
public final class CacheDiskTest {
    static final class TestKeys implements CacheDisk.Keys {
        int created,deleted;
        boolean failCreate,failDelete;
        SecretKey active;
        public SecretKey create()throws Exception{
            created++;
            KeyGenerator gen=KeyGenerator.getInstance("AES");
            gen.init(256);
            active=gen.generateKey();
            if(failCreate)throw new IOException("injected creation failure");
            return active;
        }
        public void destroy()throws Exception{
            if(failDelete)throw new IOException("injected deletion failure");
            if(active!=null)deleted++;
            active=null;
        }
    }
    interface Action{void run()throws Exception;}
    static void denied(Action a)throws Exception{
        try{a.run();throw new AssertionError("unexpected success");}
        catch(IOException expected){ok(true);}
    }
    static Path root,dir;
    static final TestKeys keys=new TestKeys();
    static CacheDisk open()throws Exception{return CacheDisk.open(root,true,false,()->now,keys);}
    static List<Path> records()throws Exception{
        List<Path> list=new ArrayList<>();
        try(DirectoryStream<Path> stream=Files.newDirectoryStream(dir)){
            for(Path p:stream)if(!".lock".equals(p.getFileName().toString()))list.add(p);
        }
        return list;
    }
    static void lifecycle()throws Exception{
        for(boolean[] flags:new boolean[][]{{false,false},{true,true},{false,true}}){
            ok(CacheDisk.open(root,flags[0],flags[1],()->now,keys)==null);
            ok(!Files.exists(dir)&&keys.created==0);
        }
        RouteGate.Approved a=route("sensitiveRoute");
        CacheOwner previous;
        SecretKey old;
        try(CacheDisk disk=open()){
            previous=disk.owner;old=keys.active;
            denied(()->open());
            denied(()->CacheDisk.clear(root,keys));
            ok(keys.created==1&&keys.deleted==0);
            ok(previous.begin(previous.session,route("z?name=hidden"),false)==null);
            ok(previous.begin(previous.session,a,true)==null);
            ok(!previous.commit(previous.begin(previous.session,a,false),page(previous,a,NORMAL,BODY),true));
            ok(!previous.commit(previous.begin(previous.session,a,false),page(previous,a,NORMAL+"Cache-Control: no-store\r\n",BODY),false));
            ok(records().isEmpty());
            put(previous,a,BODY);
            Path path=records().get(0);
            ok(UUID.fromString(path.getFileName().toString()).toString().equals(path.getFileName().toString()));
            byte[] record=Files.readAllBytes(path);
            ok(record.length==BODY.length()+28);
            String raw=new String(record,StandardCharsets.ISO_8859_1);
            ok(!raw.contains(BODY)&&!raw.contains("sensitiveRoute")&&!raw.contains("example.org")&&!raw.contains("choice087"));
            ok(Arrays.equals(previous.lookup(previous.session,a,false),BODY.getBytes(StandardCharsets.UTF_8)));
            ok(previous.lookup(previous.session,a,true)==null);
            ok(!previous.commit(previous.begin(previous.session,a,false),page(previous,a,NORMAL+"Cache-Control: no-store\r\n",BODY),false));
            ok(records().isEmpty());
            put(previous,a,BODY);
        }
        ok(keys.active==null&&keys.deleted==1&&records().isEmpty());
        ok(previous.lookup(previous.session,a,false)==null);
        Files.write(dir.resolve(".pending"),new byte[12]);
        Files.write(dir.resolve(UUID.randomUUID().toString()),new byte[4096]);
        try(CacheDisk disk=open()){
            ok(!keys.active.equals(old)&&records().isEmpty());
            ok(disk.owner.lookup(previous.session,a,false)==null);
            ok(disk.owner.lookup(disk.owner.session,a,false)==null);
            for(int i=0;i<7;i++)put(disk.owner,route("page"+i),BODY);
            ok(records().size()==CacheOwner.ORIGIN_COUNT);
            char[] large=new char[CacheOwner.ORIGIN_BYTES-CacheOwner.SealedStore.OVERHEAD];Arrays.fill(large,'x');
            put(disk.owner,route("first"),new String(large));
            put(disk.owner,route("second"),new String(large));
            ok(records().size()==1&&Files.size(records().get(0))==CacheOwner.ORIGIN_BYTES);
        }
    }
    static void originPressure()throws Exception{
        RouteGate.Approved x=RouteGate.approveUrl("https://peer.example.org/page");
        char[] large=new char[65508];Arrays.fill(large,'b');
        try(CacheDisk disk=open()){
            CacheOwner o=disk.owner;
            put(o,x,new String(large));
            Path protectedRecord=records().get(0);
            put(o,route("first"),new String(large));
            put(o,route("second"),new String(large));
            ok(Files.exists(protectedRecord)&&o.lookup(o.session,x,false).length==large.length);
            ok(records().size()==2&&records().stream().allMatch(t->t.toFile().length()==65536));
            for(int i=0;i<3;i++)put(o,route("a"+i),BODY);
            for(int i=0;i<3;i++)put(o,RouteGate.approveUrl("https://peer.example.org/b"+i),BODY);
            ok(records().size()==4&&o.lookup(o.session,x,false)==null);
        }
        ok(records().isEmpty());
        CacheDisk blocked=open();
        CacheOwner o=blocked.owner;
        put(o,route("old"),BODY);
        Path victim=records().get(0);
        put(o,x,BODY);put(o,route("new"),BODY);
        // The synthetic temporary directory belongs only to this test. The adapter
        // must neither follow nor recursively remove an unexpected directory.
        Files.delete(victim);Files.createDirectory(victim);
        RouteGate.Approved incoming=route("next");
        ok(!o.commit(o.begin(o.session,incoming,false),page(o,incoming,NORMAL,BODY),false));
        ok(!o.session.active()&&o.lookup(o.session,x,false)==null);
        denied(blocked::close);
        ok(keys.active==null&&Files.isDirectory(victim)&&records().size()==1);
        denied(()->CacheDisk.clear(root,keys));
        Files.delete(victim);
        CacheDisk.clear(root,keys);
        ok(records().isEmpty());
        try(CacheDisk clean=open()){
            ok(clean.owner.lookup(clean.owner.session,incoming,false)==null);
            put(clean.owner,x,BODY);
        }
    }
    static void corruption()throws Exception{
        RouteGate.Approved a=route("A"),b=route("B");
        for(int kind=0;kind<6;kind++){
            try(CacheDisk disk=open()){
                CacheOwner o=disk.owner;
                put(o,a,BODY);
                Path p=records().get(0);
                byte[] record=Files.readAllBytes(p);
                switch(kind){
                    case 0:record[0]^=1;break;
                    case 1:record[record.length-1]^=1;break;
                    case 2:record=Arrays.copyOf(record,record.length-1);break;
                    case 3:record=new byte[65565];break;
                    case 4:record=new byte[0];break;
                    default:
                        put(o,b,BODY);
                        for(Path q:records())if(!q.equals(p))record=Files.readAllBytes(q);
                }
                Files.write(p,record);
                ok(o.lookup(o.session,a,false)==null&&o.begin(o.session,a,false)==null);
                ok(records().isEmpty());
            }
        }
    }
    static void failures()throws Exception{
        keys.failCreate=true;
        denied(()->open());
        ok(keys.active==null);
        keys.failCreate=false;
        RouteGate.Approved a=route("a");
        try(CacheDisk disk=open()){
            CacheOwner o=disk.owner;
            Files.write(dir.resolve(".pending"),new byte[11]);
            ok(!o.commit(o.begin(o.session,a,false),page(o,a,NORMAL,BODY),false));
            ok(o.lookup(o.session,a,false)==null&&o.begin(o.session,a,false)==null);
        }
        ok(records().isEmpty());
        CacheDisk disk=open();
        put(disk.owner,a,BODY);
        keys.failDelete=true;
        denied(disk::close);
        ok(keys.active!=null&&records().isEmpty());
        denied(()->open());
        keys.failDelete=false;
        CacheDisk.clear(root,keys);
        ok(keys.active==null);
        Path outside=root.resolve("unrelated"),link=dir.resolve(UUID.randomUUID().toString());
        Files.write(outside,new byte[]{42});
        Files.createSymbolicLink(link,outside);
        denied(()->open());
        ok(Files.isSymbolicLink(link)&&Files.readAllBytes(outside)[0]==42);
        Files.delete(link);
        Files.write(dir.resolve(".pending"),new byte[7]);
        CacheDisk.clear(root,keys);
        ok(records().isEmpty()&&Files.readAllBytes(outside)[0]==42);
        Files.delete(outside);
    }
    public static void main(String[] args)throws Exception{
        root=Files.createTempDirectory("cache-disk-test-");
        dir=root.resolve("http-cache-v1");
        lifecycle();originPressure();corruption();failures();
        Files.write(dir.resolve(".lock"),new byte[]{42});
        denied(()->open());
        ok(Files.size(dir.resolve(".lock"))==1);
        Files.delete(dir.resolve(".lock"));Files.delete(dir);Files.delete(root);
        System.out.println("PASS "+checks+" disk assertions, synthetic Java key provider and local filesystem");
    }
}
