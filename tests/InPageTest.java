package io.meek.bloodreader;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
public final class InPageTest {
    static void check(boolean ok){if(!ok)throw new AssertionError();}
    static void expect(String raw,String expected)throws Exception{
        try{
            byte[] actual=InPage.target(raw.getBytes(StandardCharsets.UTF_8));
            check(expected!=null&&Arrays.equals(actual,expected.getBytes(StandardCharsets.UTF_8)));
        }catch(IOException e){check(expected==null);}
    }
    public static void main(String[] args)throws Exception{
        expect("#","");expect("#a+b%20c","a+b c");expect("#%25ff","%ff");
        expect("#पुणे","पुणे");expect("#%E0%A4%AA","प");expect("#%23x","#x");
        char[] a=new char[512];Arrays.fill(a,'q');String edge=new String(a);
        expect("#"+edge,edge);expect("#"+edge+"x",null);
        for(String invalid:new String[]{"","http://example.org","#%","#%a","#%FF","#%C0%80","#a%00","#%0D","#%09","#%C2%80","#%zz","#x:~:text=y"})expect(invalid,null);
        InPage trail=new InPage();
        check(!trail.can(-1)&&!trail.can(1));
        for(int i=0;i<200;i++)trail.jump(i,i+1);
        for(int i=200;i>169;i--)check(trail.move(-1,i)==i-1);
        check(!trail.can(-1)&&trail.move(1,170)==170);
        check(trail.move(1,171)==171);
        check(trail.move(-1,182)==171);
        check(trail.move(1,172)==182);
        check(trail.move(-1,183)==172);
        trail.jump(177,32);check(!trail.can(1)&&trail.move(-1,35)==177);
        trail.clear();check(!trail.can(-1)&&!trail.can(1));
        check(NetworkDocument.hasFragment("<a href='#abc'>one</a>".getBytes("UTF-8"),"#abc"));
        check(!NetworkDocument.hasFragment("<a href='#ABC'>one</a>".getBytes("UTF-8"),"#abc"));
        check(!NetworkDocument.hasFragment("<base href='/x'><a href='#abc'>one</a>".getBytes("UTF-8"),"#abc"));
        check(!NetworkDocument.hasFragment("<script><a href='#abc'>one</a></script>".getBytes("UTF-8"),"#abc"));
        System.out.println("PASS UTF-8 fragments, single decoding, 512-byte cap, committed anchors, 200 jumps, history bounds, forks and reset");
    }
}
