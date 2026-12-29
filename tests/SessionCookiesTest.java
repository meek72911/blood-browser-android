package io.meek.bloodreader;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import io.meek.bloodreader.SessionCookies.Request;
import io.meek.bloodreader.RouteGate.Approved;

/** Synthetic values only. Assertions deliberately avoid printing any headers. */
public final class SessionCookiesTest {
    static final String ROOT="https://example.org";
    static final String FLAGS="; Secure; HttpOnly; SameSite=Strict";
    static final String ONE="unit=abc", TWO="item=next";
    static final long TIME=784111777000L;
    static long wall=TIME,elapsed=1;
    static int checks;
    static void ok(boolean pass){if(!pass)throw new AssertionError("cookie check "+checks);checks++;}
    static SessionCookies fresh(){wall=TIME;elapsed=1;return new SessionCookies(true,false,()->wall,()->elapsed);}
    static byte[] ascii(String raw){return raw.getBytes(StandardCharsets.US_ASCII);}
    static Approved at(String path)throws Exception{return RouteGate.approveUrl(ROOT+path);}
    static Request begin(SessionCookies jar,String path)throws Exception{
        Request r=jar.begin(jar.profile,at("/"),at(path),0,false);
        ok(r!=null);return r;
    }
    static boolean set(SessionCookies jar,String path,String field)throws Exception{
        Request r=begin(jar,path);
        byte[] sent=jar.headerForNetwork(r);
        if(sent!=null)Arrays.fill(sent,(byte)0);
        boolean accepted=jar.acceptFromNetwork(r,200,false,ascii(field));
        jar.end(r);return accepted;
    }
    static void expect(SessionCookies jar,String path,String expected)throws Exception{
        Request r=begin(jar,path);
        byte[] received=jar.headerForNetwork(r);
        ok(Arrays.equals(expected==null?null:ascii(expected),received));
        if(received!=null)Arrays.fill(received,(byte)0);
        ok(jar.headerForNetwork(r)==null);
        jar.end(r);
    }
    static void isolation()throws Exception{
        SessionCookies jar=fresh();
        Approved root=at("/"),other=RouteGate.approveUrl("https://other.org/");
        for(boolean[] flags:new boolean[][]{{false,false},{false,true},{true,true}}){
            SessionCookies denied=new SessionCookies(flags[0],flags[1],()->{throw new AssertionError();},()->1);
            ok(denied.begin(denied.profile,root,root,0,false)==null);
            denied.close();
        }
        ok(set(jar,"/",ONE+FLAGS+"; Partitioned"));
        SessionCookies second=fresh();
        expect(second,"/",null);
        ok(jar.begin(second.profile,root,root,0,false)==null);
        ok(jar.begin(jar.profile,root,root,0,true)==null);
        for(int hop:new int[]{-1,1,2,3})ok(jar.begin(jar.profile,root,root,hop,false)==null);
        for(Approved bad:new Approved[]{other,RouteGate.approveUrl("https://a.example.org/"),at("/?"),
                at("/?test=1"),at("/a%2fb"),at("/a//b"),null}){
            ok(jar.begin(jar.profile,root,bad,0,false)==null);
            ok(jar.begin(jar.profile,bad,root,0,false)==null);
        }
        Request b=jar.begin(jar.profile,other,other,0,false);
        ok(b!=null&&jar.headerForNetwork(b)==null);
        ok(jar.acceptFromNetwork(b,200,false,ascii(TWO+FLAGS)));
        expect(jar,"/",ONE);
        ok(!jar.clearOrigin(second.profile,root));
        ok(jar.clearOrigin(jar.profile,other));
        b=jar.begin(jar.profile,other,other,0,false);
        ok(jar.headerForNetwork(b)==null);
        expect(jar,"/",ONE);
        ok(jar.clearOrigin(jar.profile,root));
        expect(jar,"/",null);
        ok(set(jar,"/",ONE+FLAGS));
        Request stale=begin(jar,"/");
        ok(jar.headerForNetwork(stale)!=null);
        Request active=begin(jar,"/");
        ok(!jar.acceptFromNetwork(stale,200,false,ascii(TWO+FLAGS)));
        ok(!jar.acceptFromNetwork(active,200,false,ascii(TWO+FLAGS)));
        ok(jar.headerForNetwork(active)!=null);
        jar.clear();
        ok(!jar.acceptFromNetwork(active,200,false,ascii(TWO+FLAGS)));
        expect(jar,"/",null);
        for(int code:new int[]{204,301,302,303,307,308,400,500,200}){
            Request r=begin(jar,"/");
            ok(jar.headerForNetwork(r)==null);
            ok(!jar.acceptFromNetwork(r,code,code==200,ascii(ONE+FLAGS)));
            ok(!jar.acceptFromNetwork(r,200,false,ascii(ONE+FLAGS)));
        }
        jar.close();
        ok(jar.begin(jar.profile,root,root,0,false)==null);
        second.close();
    }
    static void parse()throws Exception{
        SessionCookies jar=fresh();
        for(String bad:new String[]{"",ONE,ONE+"; Secure; HttpOnly",ONE+"; SameSite=Strict; Secure",
                ONE+"; HttpOnly; SameSite=Strict",ONE+"; Secure; HttpOnly; SameSite=Lax",
                ONE+"; Secure; HttpOnly; SameSite=None","=x"+FLAGS,"a b=x"+FLAGS,"a=x y"+FLAGS,
                "a=x\ty"+FLAGS,"a=\"x\""+FLAGS,"a=x,y"+FLAGS,"a=x\\y"+FLAGS,ONE+FLAGS+"\r\n",
                "__Host-a=x"+FLAGS,"__host-a=x"+FLAGS+"; Path=/a","a="+repeat(513)+FLAGS,
                repeat(65)+"=a"+FLAGS,ONE+FLAGS+"; Path=/"+repeat(1024)})ok(!set(jar,"/a",bad));
        for(String extra:new String[]{"Domain=example.org","Domain=.org","Domain=","Path=relative",
                "Path=/else","Path=/a/../","Path=//","Path=/a%2f","Path=/; Path=/","sEcUrE",
                "HttpOnly=","Partitioned=1","SameSite=Strict","Max-Age=1; Max-Age=2","Max-Age=01",
                "Max-Age=+5","Max-Age=99999999999","Expires=bad","Expires=Mon, 06 Nov 1994 08:49:37 GMT",
                "Unknown=abc",""})ok(!set(jar,"/a",ONE+FLAGS+"; "+extra));
        Request r=begin(jar,"/");
        ok(jar.headerForNetwork(r)==null);
        ok(!jar.acceptFromNetwork(r,200,false,null));
        byte[] invalid=ascii(ONE+FLAGS);invalid[5]=(byte)0xff;
        ok(!jar.acceptFromNetwork(r,200,false,invalid));
        expect(jar,"/",null);
        ok(set(jar,"/","__Host-a=x; SECURE; HTTPONLY; SaMeSite=strict; Path=/"));
        expect(jar,"/a","__Host-a=x");
        jar.close();
    }
    static void paths()throws Exception{
        SessionCookies jar=fresh();
        ok(set(jar,"/a/b",ONE+FLAGS));
        expect(jar,"/a",ONE);expect(jar,"/a/b",ONE);expect(jar,"/abc",null);
        expect(jar,"/A",null);expect(jar,"/",null);
        ok(set(jar,"/a/b",TWO+FLAGS+"; Path=/a/"));
        expect(jar,"/a/b",TWO+"; "+ONE);
        expect(jar,"/a",ONE);
        ok(!set(jar,"/a/b",ONE+FLAGS+"; Path=/"));
        ok(set(jar,"/a/b","unit=changed"+FLAGS));
        expect(jar,"/a","unit=changed");
        ok(set(jar,"/a/b","unit="+FLAGS+"; Max-Age=0"));
        expect(jar,"/a",null);
        ok(set(jar,"/a/b",TWO+FLAGS+"; Path=/a/; Max-Age=-1"));
        expect(jar,"/a/b",null);
        jar.close();
    }
    static void expiration()throws Exception{
        SessionCookies jar=fresh();
        ok(set(jar,"/",ONE+FLAGS+"; Max-Age=1"));
        elapsed+=999;expect(jar,"/",ONE);
        elapsed++;expect(jar,"/",null);
        ok(set(jar,"/",ONE+FLAGS+"; Expires=Sun, 06 Nov 1994 08:49:38 GMT"));
        wall+=1000;expect(jar,"/",null);
        ok(set(jar,"/",ONE+FLAGS+"; Expires=Sun, 06 Nov 1994 08:49:37 GMT; Max-Age=2"));
        expect(jar,"/",ONE);elapsed+=2000;expect(jar,"/",null);
        ok(set(jar,"/",ONE+FLAGS+"; Max-Age=9999999999"));
        elapsed+=SessionCookies.MAX_AGE_MS;expect(jar,"/",null);
        ok(set(jar,"/",ONE+FLAGS));wall+=SessionCookies.MAX_AGE_MS;expect(jar,"/",null);
        ok(set(jar,"/",ONE+FLAGS));wall--;
        ok(jar.begin(jar.profile,at("/"),at("/"),0,false)==null);
        wall++;ok(jar.begin(jar.profile,at("/"),at("/"),0,false)==null);
        jar=fresh();ok(set(jar,"/",ONE+FLAGS));elapsed--;
        ok(jar.begin(jar.profile,at("/"),at("/"),0,false)==null);
    }
    static String repeat(int len){char[] chars=new char[len];Arrays.fill(chars,'x');return new String(chars);}
    static void limits()throws Exception{
        SessionCookies jar=fresh();
        for(int n=0;n<4;n++){
            Approved a=RouteGate.approveUrl("https://site"+n+".org/");
            Request r=jar.begin(jar.profile,a,a,0,false);
            ok(jar.headerForNetwork(r)==null);
            for(int i=0;i<8;i++)ok(jar.acceptFromNetwork(r,200,false,ascii("x"+i+"=1"+FLAGS)));
            ok(!jar.acceptFromNetwork(r,200,false,ascii(ONE+FLAGS)));
            r=jar.begin(jar.profile,a,a,0,false);
            ok(jar.headerForNetwork(r)!=null);
            ok(!jar.acceptFromNetwork(r,200,false,ascii(ONE+FLAGS)));
        }
        ok(!set(jar,"/",ONE+FLAGS));
        jar.clear();
        for(int i=0;i<8;i++)ok(set(jar,"/","k"+i+"="+repeat(512)+FLAGS));
        expect(jar,"/",null);
        jar.close();
    }
    public static void main(String[] args)throws Exception{
        isolation();parse();paths();expiration();limits();
        System.out.println("PASS "+checks+" synthetic session-cookie checks, no networking");
    }
}
