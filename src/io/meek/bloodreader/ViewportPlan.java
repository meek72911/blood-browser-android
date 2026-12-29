package io.meek.bloodreader;
/** CSS viewport remains logical; Blood paints independent physical-pixel scale in quarter steps. */
final class ViewportPlan {
 static final int MAX_PIXELS=3000000,CACHE_PIXELS=6000000;
 final int cssW,cssH,pxW,pxH,scaleQ;
 private ViewportPlan(int w,int h,int q){cssW=w;cssH=h;scaleQ=q;pxW=raster(w,q);pxH=raster(h,q);}
 static int raster(int css,int q){return (int)(((long)css*q+3L)/4);}
 static ViewportPlan choose(int w,int h,float density){
  if(w<1||h<1||!Float.isFinite(density)||density<=0)return null;
  int[] dim=Pages.viewport(Math.max(1,Math.round(w/density)),Math.max(1,Math.round(h/density)));
  if(dim[0]<1||dim[1]<1)return null;
  int q=Math.min(16,Math.max(4,(int)Math.round(Math.min((double)w/dim[0],(double)h/dim[1])*4)));
  while(q>4&&(long)raster(dim[0],q)*raster(dim[1],q)>MAX_PIXELS)q--;
  if((long)raster(dim[0],q)*raster(dim[1],q)>MAX_PIXELS)return null;
  return new ViewportPlan(dim[0],dim[1],q);
 }
 boolean integerScale(){return scaleQ%4==0;}
 int phaseStep(){return scaleQ%4==0?1:scaleQ%2==0?2:4;}
 boolean phaseAligned(int y){return y%phaseStep()==0;}
 boolean canPhaseCache(){return integerScale()&&frameCap()>1&&cssH>=8;}
 int alignDown(int y){return Math.max(0,y-y%phaseStep());}
 int frameCap(){return Math.max(1,Math.min(3,CACHE_PIXELS/(pxW*pxH)));}
 // Roundoff at fractional DPR can otherwise resample every glyph for one extra column.
 int displayWidth(int view){return pxW>=view&&pxW-view<=2?pxW:view;}
 int displayHeight(int view){return pxH>=view&&pxH-view<=2?pxH:view;}
 boolean fitsDisplay(int w,int h){return pxW==w&&pxH==h;}
 int maxScroll(int height){return Math.max(0,height-cssH);}
 int clampScroll(int height,int y){return Math.min(maxScroll(height),Math.max(0,y));}
 boolean same(ViewportPlan p){return p!=null&&cssW==p.cssW&&cssH==p.cssH&&scaleQ==p.scaleQ;}
}
