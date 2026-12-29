package io.meek.bloodreader;
import java.io.*;
import java.util.*;
final class ExactRowsTest {
    public static void main(String[] args)throws Exception{
        if(!ExactRowsTest.class.desiredAssertionStatus())throw new AssertionError("-ea required");
        ExactRows r=new ExactRows();
        int pass=0,reject=0,resize=0;
        try(BufferedReader in=new BufferedReader(new FileReader(args[0]))){
            for(String line;(line=in.readLine())!=null;){
                int[] m=Arrays.stream(line.split(" ")).mapToInt(Integer::parseInt).toArray();
                int w=m[0],h=m[1],a=m[2],y=m[3],b=m[4],W=(w*11+3)/4,H=(h*11+3)/4;
                boolean ok=r.plan(11,w,h,W,H,W,H,m[9],a,y,b);
                assert ok==((y-a)%4==0&&(b-y)%4==0);
                if(ok){
                    assert m[7]==1&&m[5]==r.skip&&m[6]==r.cut;
                    assert 4*r.cut==11*(b-y)&&4*r.skip==11*(y-a);
                    assert r.skip+r.cut<=H&&r.skip>0&&r.cut>0;
                    if(m[8]!=0)resize++;
                    pass++;
                }else{
                    assert r.skip==-1&&r.cut==-1&&m[7]==0;
                    reject++;
                }
            }
        }
        assert pass==939&&reject==134&&resize>0;
        System.out.println("JAVA native rows compared="+pass+" unsafe rejected="+reject+" avoided CSS-proportional resize="+resize);
        int allowed=0,denied=0;
        Random rng=new Random(97275);
        for(int i=0;i<100000;i++){
            int h=48+rng.nextInt(550),w=100+rng.nextInt(275);
            int W=(11*w+3)/4,H=(11*h+3)/4;
            int a=rng.nextInt(12000),b=a+8+rng.nextInt(h-15),y=a+1+rng.nextInt(b-a-1);
            boolean valid=(y-a)%4==0&&(b-y)%4==0;
            assert r.plan(11,w,h,W,H,W,H,16384,a,y,b)==valid;
            if(valid){allowed++;assert 4*r.cut==11*(b-y)&&4*r.skip==11*(y-a);}
            else{denied++;assert r.skip== -1&&r.cut== -1;}
            assert !r.plan(11,w,h,W,H,W+1,H,16384,a,y,b);
            assert !r.plan(11,w,h,W,H,W,H-1,16384,a,y,b);
            assert !r.plan(10,w,h,W,H,W,H,16384,a,y,b);
            assert !r.plan(11,w,h,W,H,W,H,b+h-1,a,y,b);
            assert !r.plan(11,w,h,W,H,W,H,16384,b,y,a);
            assert !r.plan(11,w,h,W,H,W,H,16384,a,a,b);
        }
        assert !r.plan(11,400,800,1100,2200,1100,2200,9000,0,4,600);
        assert !r.plan(11,393,601,1081,1653,1080,1653,9000,0,4,448);
        assert !r.plan(11,393,601,1081,1653,1081,1653,9000,0,4,596);
        assert r.plan(11,393,601,1081,1653,1081,1653,9000,1,5,449);
        System.out.println("Geometry eligible="+allowed+" off-phase="+denied+" denials=600000 plus cap/fit/overlap checks");
    }
}
