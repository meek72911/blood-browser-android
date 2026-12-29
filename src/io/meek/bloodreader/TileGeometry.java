package io.meek.bloodreader;
import java.util.Arrays;
/** Geometry only. Static local documents may reuse full-height overlapping tiles. */
final class TileGeometry {
 static final int NONE=-1;
 static int[] sorted(int[] starts){int[] a=starts.clone();Arrays.sort(a);return a;}
 static int nearest(int[] starts,int h,int pageHeight,int y){
  if(starts.length==0||h<=0)return NONE;
  int max=Math.max(0,pageHeight-h),desired=Math.max(0,Math.min(max,y)),best=NONE,dist=Integer.MAX_VALUE;
  int[] a=sorted(starts);int lo=a[0],hi=lo+h;
  for(int i=1;i<=a.length;i++){
   if(i<a.length&&a[i]<=hi){hi=Math.max(hi,a[i]+h);continue;}
   int end=Math.min(max,hi-h);if(end>=lo){int cur=Math.max(lo,Math.min(end,desired)),d=Math.abs(cur-desired);if(d<dist){dist=d;best=cur;}}
   if(i<a.length){lo=a[i];hi=lo+h;}
  }
  return best;
 }
 static int request(int[] starts,int h,int pageHeight,int desired,int direction,boolean local){
  if(h<=0)return NONE;
  int max=pageHeight>0?Math.max(0,pageHeight-h):16384;
  desired=Math.max(0,Math.min(max,desired));
  if(starts.length==0)return desired;
  if(!local){return starts[starts.length-1]==desired?NONE:desired;}
  if(nearest(starts,h,pageHeight,desired)!=desired)return desired;
  int[] a=sorted(starts);int lo=a[0],hi=lo+h;
  for(int i=1;i<=a.length;i++){
   if(i<a.length&&a[i]<=hi){hi=Math.max(hi,a[i]+h);continue;}
   if(desired>=lo&&desired+h<=hi){
    int stride=Math.max(1,3*h/4);
    if(direction>=0&&hi<pageHeight&&hi-h-desired<=h/3){int next=Math.min(max,hi-h+stride);return next>hi-h?next:NONE;}
    if(direction<0&&lo>0&&desired-lo<=h/3){int next=Math.max(0,lo-stride);return next<lo?next:NONE;}
    return NONE;
   }
   if(i<a.length){lo=a[i];hi=lo+h;}
  }
  return NONE;
 }
}
