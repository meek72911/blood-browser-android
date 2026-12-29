package io.meek.bloodreader;
import java.util.*;
class TileGeometryTest{
 static int checks=0;static void ok(boolean b){if(!b)throw new AssertionError("check "+checks);checks++;}
 public static void main(String[] args){
  ok(TileGeometry.nearest(new int[]{0,450},600,3000,400)==400);
  ok(TileGeometry.nearest(new int[]{0,450},600,3000,900)==450);
  ok(TileGeometry.nearest(new int[]{0,900},600,3000,400)==0);
  ok(TileGeometry.request(new int[]{0},600,3000,0,1,true)==450);
  ok(TileGeometry.request(new int[]{0,450},600,3000,100,1,true)==-1);
  ok(TileGeometry.request(new int[]{0,450},600,3000,400,1,true)==900);
  ok(TileGeometry.request(new int[]{450,900},600,3000,500,-1,true)==0);
  ok(TileGeometry.request(new int[]{0},600,3000,50,1,false)==50);
  ok(TileGeometry.request(new int[]{0},600,600,0,1,true)==-1);
  Random r=new Random(992);
  for(int i=0;i<3000;i++){
   int h=1+r.nextInt(1300),ph=h+r.nextInt(16000-h),max=ph-h,y=r.nextInt(max+1);
   int[] s=new int[1+r.nextInt(3)];for(int k=0;k<s.length;k++)s[k]=r.nextInt(max+1);
   int n=TileGeometry.nearest(s,h,ph,y);ok(n>=0&&n<=max);
   for(int row:new int[]{n,n+h/2,n+h-1}){boolean covered=false;for(int p:s)if(row>=p&&row<p+h)covered=true;ok(covered);}
   int next=TileGeometry.request(s,h,ph,y,r.nextBoolean()?1:-1,true);ok(next==-1||(next>=0&&next<=max));
  }
  System.out.println(checks+" exact-viewport tile geometry checks PASS");
 }
}
