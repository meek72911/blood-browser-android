package io.meek.bloodreader;
import java.util.Random;
class TileCoverageTest {
 static long n;static volatile long sink;
 static void ok(boolean x){if(!x)throw new AssertionError("case "+n);n++;}
 static void rebuild(TileCoverage c,int[] v,int h,int ph){c.rebuild(v.length,v.length>0?v[0]:0,v.length>1?v[1]:0,v.length>2?v[2]:0,h,ph);}
 public static void main(String[] args){
  Random r=new Random(1926);TileCoverage c=new TileCoverage();
  c.rebuild(2,0,599,0,600,3000,8);ok(c.nearest(20)==0);c.rebuild(2,0,590,0,600,3000,8);ok(c.nearest(20)==20);
  for(int i=0;i<25000;i++){int h=1+r.nextInt(1500),ph=h+r.nextInt(16384-h+1),max=ph-h;int[] s=new int[r.nextInt(4)];for(int k=0;k<s.length;k++)s[k]=r.nextInt(max+1);rebuild(c,s,h,ph);
   for(int j=0;j<6;j++){int y=r.nextInt(20000)-1000;ok(c.nearest(y)==TileGeometry.nearest(s,h,ph,y));for(int dir=-1;dir<=1;dir++){ok(c.request(y,dir,true)==TileGeometry.request(s,h,ph,y,dir,true));ok(c.request(y,dir,false)==TileGeometry.request(s,h,ph,y,dir,false));}}
   c.reset(h,0);ok(c.nearest(1)==-1);ok(c.request(30,1,true)==30);
  }
  System.out.println(n+" fixed-capacity coverage oracle comparisons PASS");
  int[] s={450,0,900};rebuild(c,s,600,3000);for(int i=0;i<20000;i++){sink+=c.nearest(i%2000);sink+=TileGeometry.nearest(s,600,3000,i%2000);}
  java.lang.management.ThreadMXBean generic=java.lang.management.ManagementFactory.getThreadMXBean();
  if(generic instanceof com.sun.management.ThreadMXBean){com.sun.management.ThreadMXBean m=(com.sun.management.ThreadMXBean)generic;if(m.isThreadAllocatedMemorySupported()){
   if(!m.isThreadAllocatedMemoryEnabled())m.setThreadAllocatedMemoryEnabled(true);long id=Thread.currentThread().getId(),before=m.getThreadAllocatedBytes(id),sum=0;
   for(int i=0;i<200000;i++){sum+=c.nearest(i%2000);sum+=c.request(i%2000,1,true);}sink=sum;long optimized=m.getThreadAllocatedBytes(id)-before;before=m.getThreadAllocatedBytes(id);sum=0;
   for(int i=0;i<200000;i++){sum+=TileGeometry.nearest(s,600,3000,i%2000);sum+=TileGeometry.request(s,600,3000,i%2000,1,true);}sink=sum;
   long prior=m.getThreadAllocatedBytes(id)-before;System.out.println("Host JVM diagnostic, 200k nearest+request pairs: precomputed allocated bytes="+optimized+", old clone/sort allocated bytes="+prior+" (not Android ART)");
  }}
 }
}
