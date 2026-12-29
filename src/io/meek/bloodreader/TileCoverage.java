package io.meek.bloodreader;
/** Fixed metadata. Rebuild at tile commit/evict only; all hot queries allocation-free. */
final class TileCoverage {
 static final int NONE=-1,CAP=3;
 private final int[] starts=new int[CAP],lo=new int[CAP],hi=new int[CAP];
 private int count,ranges,height,pageHeight,latestStart;
 void reset(int h,int page){rebuild(0,0,0,0,h,page);}
 void rebuild(int c,int a,int b,int d,int h,int page){rebuild(c,a,b,d,h,page,0);}
 void rebuild(int c,int a,int b,int d,int h,int page,int overlap){
  if(c<0||c>CAP||h<0||page<0||overlap<0||overlap>h)throw new IllegalArgumentException();
  count=c;height=h;pageHeight=page;ranges=0;latestStart=c==3?d:c==2?b:a;
  starts[0]=a;starts[1]=b;starts[2]=d;
  for(int i=1;i<count;i++){int v=starts[i],j=i;while(j>0&&starts[j-1]>v){starts[j]=starts[j-1];j--;}starts[j]=v;}
  for(int i=0;i<count;i++){int y=starts[i],end=y+h;if(ranges>0&&y<=hi[ranges-1]-overlap)hi[ranges-1]=Math.max(hi[ranges-1],end);else{lo[ranges]=y;hi[ranges]=end;ranges++;}}
 }
 boolean contains(int y){for(int i=0;i<count;i++)if(starts[i]==y)return true;return false;}
 int nearest(int desired){
  if(count==0||height<=0)return NONE;
  int max=Math.max(0,pageHeight-height);desired=Math.max(0,Math.min(max,desired));int best=NONE,dist=Integer.MAX_VALUE;
  for(int i=0;i<ranges;i++){int end=Math.min(max,hi[i]-height);if(end<lo[i])continue;int cur=Math.max(lo[i],Math.min(end,desired)),delta=Math.abs(cur-desired);if(delta<dist){dist=delta;best=cur;}}
  return best;
 }
 int request(int desired,int direction,boolean local){
  if(height<=0)return NONE;int max=pageHeight>0?Math.max(0,pageHeight-height):16384;desired=Math.max(0,Math.min(max,desired));
  if(count==0)return desired;if(!local)return latestStart==desired?NONE:desired;if(nearest(desired)!=desired)return desired;
  for(int i=0;i<ranges;i++)if(desired>=lo[i]&&desired+height<=hi[i]){
   int stride=Math.max(1,3*height/4);
   if(direction>=0&&hi[i]<pageHeight&&hi[i]-height-desired<=height/3){int next=Math.min(max,hi[i]-height+stride);return next>hi[i]-height?next:NONE;}
   if(direction<0&&lo[i]>0&&desired-lo[i]<=height/3){int next=Math.max(0,lo[i]-stride);return next<lo[i]?next:NONE;}
   return NONE;
  }
  return NONE;
 }
}
