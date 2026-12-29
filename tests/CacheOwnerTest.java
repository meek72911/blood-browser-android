package io.meek.bloodreader;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import javax.crypto.KeyGenerator;
import io.meek.bloodreader.SecureHttps.*;

public final class CacheOwnerTest {
    static final long S=1_000_000_000L;
    static long now=10*S;
    static int checks;
    static final String NORMAL="Cache-Control: public, max-age=60\r\nETag: \"choice087\"\r\n";
    static final String BODY="uniqueBodyMarker", ROOT="https://example.org/";
    static final class Memory implements CacheOwner.Backend {
        Map<String,byte[]> records=new LinkedHashMap<>();
        boolean fail;
        int writes;
        public void replace(String id,byte[] bytes)throws IOException{
            writes++;
            if(fail)throw new IOException("synthetic");
            records.put(id,bytes.clone());
        }
        public void remove(String id){records.remove(id);}
        public byte[] read(String id,int cap)throws IOException{
            byte[] record=records.get(id);
            if(record==null||record.length>cap)throw new IOException("bound");
            return record.clone();
        }
    }
    static void ok(boolean value){if(!value)throw new AssertionError("check "+checks);checks++;}
    static CacheOwner.SealedStore store(Memory m)throws Exception{
        KeyGenerator generator=KeyGenerator.getInstance("AES");
        generator.init(256);
        return new CacheOwner.SealedStore(m,generator.generateKey());
    }
    static CacheOwner owner(Memory m)throws Exception{return new CacheOwner(true,false,()->now,store(m));}
    static RouteGate.Approved route(String name)throws Exception{return RouteGate.approveUrl(ROOT+name);}
    static Page page(CacheOwner o,RouteGate.Approved r,String headers,String body)throws Exception{
        byte[] data=body.getBytes(StandardCharsets.UTF_8);
        String wire="HTTP/1.1 200 OK\r\nDate: Sun, 06 Nov 1994 08:49:37 GMT\r\n"+headers+
            "Content-Type: text/html\r\nContent-Length: "+data.length+"\r\n\r\n"+body;
        CacheProbe probe=CacheProbe.start(o.session,r.url,0);
        return SecureHttps.parse(new ByteArrayInputStream(wire.getBytes(StandardCharsets.UTF_8)),
            false,probe,()->784111777000L).page(r.url);
    }
    static void put(CacheOwner o,RouteGate.Approved r,String body)throws Exception{
        CacheOwner.Ticket t=o.begin(o.session,r,false);
        ok(t!=null&&o.commit(t,page(o,r,NORMAL,body),false));
    }
    static void lifecycle()throws Exception{
        Memory m=new Memory();
        CacheOwner.SealedStore vault=store(m);
        CacheOwner o=new CacheOwner(true,false,()->now,vault);
        RouteGate.Approved a=route("A"),b=route("a");
        put(o,a,BODY);
        ok(m.records.size()==1);
        for(Map.Entry<String,byte[]> record:m.records.entrySet()){
            String data=record.getKey()+new String(record.getValue(),StandardCharsets.ISO_8859_1);
            ok(!data.contains("choice087")&&!data.contains("example.org")&&!data.contains(BODY));
        }
        byte[] hit=o.lookup(o.session,a,false);
        ok(BODY.equals(new String(hit,StandardCharsets.UTF_8)));
        hit[0]=0;
        ok(o.lookup(o.session,a,false)[0]=='u');
        ok(o.lookup(o.session,b,false)==null&&o.lookup(o.session,a,true)==null);
        ok(o.validator(o.session,a,false)==null);
        CacheOwner p=owner(new Memory());
        ok(o.lookup(p.session,a,false)==null&&o.begin(p.session,a,false)==null);
        ok(!p.commit(p.begin(p.session,a,false),page(o,a,NORMAL,BODY),false));
        CacheOwner duplicate=new CacheOwner(true,false,()->now,vault);
        ok(duplicate.begin(duplicate.session,a,false)==null);
        duplicate.close();
        ok(o.lookup(o.session,a,false)!=null);
        now+=60*S;
        ok(o.lookup(o.session,a,false)==null);
        ok("\"choice087\"".equals(o.validator(o.session,a,false)));
        ok(o.validator(p.session,a,false)==null&&o.validator(o.session,a,true)==null);
        now+=540*S;
        ok(o.validator(o.session,a,false)==null&&m.records.isEmpty());
        put(o,a,BODY);
        o.session.close();
        ok(o.lookup(o.session,a,false)==null&&m.records.isEmpty());
        o.close();
        ok(m.records.isEmpty()&&o.lookup(o.session,a,false)==null);
        ok(o.begin(o.session,a,false)==null);
        p.close();
    }
    static void deny()throws Exception{
        Memory m=new Memory();
        RouteGate.Approved a=route("item");
        for(boolean[] flags:new boolean[][]{{false,false},{true,true},{false,true}}){
            CacheOwner d=new CacheOwner(flags[0],flags[1],()->now,store(m));
            ok(d.begin(d.session,a,false)==null&&d.lookup(d.session,a,false)==null);
            d.close();
        }
        CacheOwner o=owner(m);
        for(String bad:new String[]{"item?q=never","item?"})ok(o.begin(o.session,route(bad),false)==null);
        ok(o.begin(o.session,a,true)==null);
        for(String h:new String[]{"","Cache-Control: max-age=60\r\n",NORMAL+"Cache-Control: no-store\r\n",
            NORMAL+"Cache-Control: private\r\n",NORMAL+"Cache-Control: no-cache\r\n",NORMAL+"Vary: *\r\n",
            NORMAL+"Set-Cookie: synthetic=1\r\n",NORMAL+"Age: 60\r\n",NORMAL+"ETag: \"b\"\r\n",
            NORMAL+"Authorization: synthetic\r\n",NORMAL.replace("choice087","invalid tag")})
            ok(!o.commit(o.begin(o.session,a,false),page(o,a,h,BODY),false));
        ok(!o.commit(o.begin(o.session,a,false),page(o,a,NORMAL,BODY),true));
        ok(!o.commit(o.begin(o.session,a,false),page(o,route("redirect"),NORMAL,BODY),false));
        ok(!o.commit(o.begin(o.session,a,false),page(o,route("item?q=no"),NORMAL,BODY),false));
        ok(m.writes==0);
        put(o,a,BODY);
        CacheOwner.Ticket stale=o.begin(o.session,a,false);
        CacheOwner.Ticket newer=o.begin(o.session,a,false);
        ok(!o.commit(stale,page(o,a,NORMAL,BODY),false));
        o.cancel(newer);
        ok(!o.commit(newer,page(o,a,NORMAL,BODY),false)&&m.records.isEmpty());
        put(o,a,BODY);
        ok(!o.commit(o.begin(o.session,a,false),page(o,a,NORMAL+"Cache-Control: no-store\r\n",BODY),false));
        ok(o.lookup(o.session,a,false)==null&&m.records.isEmpty());
        put(o,a,BODY);
        ok(o.begin(o.session,a,true)==null&&m.records.isEmpty());
        o.close();
    }
    static void bounded()throws Exception{
        Memory m=new Memory();
        CacheOwner o=owner(m);
        for(int i=0;i<2;i++)put(o,route("p"+i),BODY);
        for(int i=2;i<4;i++)put(o,RouteGate.approveUrl("https://peer.example.org/p"+i),BODY);
        ok(o.lookup(o.session,route("p0"),false)!=null);
        put(o,route("p4"),BODY);
        ok(m.records.size()==4&&o.lookup(o.session,route("p1"),false)==null);
        o.close();
        o=owner(m);
        int limit=CacheOwner.ORIGIN_BYTES-CacheOwner.SealedStore.OVERHEAD;
        char[] chars=new char[limit];Arrays.fill(chars,'b');
        put(o,route("x"),new String(chars));
        put(o,route("y"),new String(chars));
        ok(m.records.size()==1&&o.lookup(o.session,route("x"),false)==null);
        ok(o.lookup(o.session,route("y"),false).length==limit);
        o.close();
    }
    static void failures()throws Exception{
        RouteGate.Approved a=route("x"),b=route("y");
        for(int i=0;i<4;i++){
            Memory m=new Memory();
            CacheOwner o=owner(m);
            put(o,a,BODY);put(o,b,BODY);
            Iterator<String> ids=m.records.keySet().iterator();
            String x=ids.next(),y=ids.next();
            switch(i){
            case 0:m.records.get(x)[12]^=1;break;
            case 1:m.records.put(x,m.records.get(y));break;
            case 2:m.records.put(x,new byte[65566]);break;
            default:now--;
            }
            ok(o.lookup(o.session,a,false)==null&&m.records.isEmpty());
            ok(o.begin(o.session,a,false)==null);
        }
        Memory m=new Memory();
        CacheOwner o=owner(m);
        put(o,a,BODY);
        m.fail=true;
        ok(!o.commit(o.begin(o.session,b,false),page(o,b,NORMAL,BODY),false));
        ok(m.records.isEmpty()&&o.lookup(o.session,a,false)==null);
    }
    public static void main(String[] args)throws Exception{
        lifecycle();deny();bounded();failures();
        System.out.println("PASS "+checks+" synthetic cache-owner assertions, host JCA only");
    }
}
