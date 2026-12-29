package io.meek.bloodreader;
import java.util.Random;
class ViewportPlanTest{
 static int n=0;static void ok(boolean b){if(!b)throw new AssertionError(n);n++;}
 public static void main(String[] args){
  ViewportPlan p=ViewportPlan.choose(1080,1800,3);ok(p.cssW==360&&p.cssH==600&&p.scaleQ==12&&p.pxW==1080&&p.pxH==1800&&p.fitsDisplay(1080,1800)&&p.integerScale());
  p=ViewportPlan.choose(1080,1815,2.75f);ok(p.cssW==393&&p.cssH==660&&p.scaleQ==11&&!p.integerScale()&&!p.canPhaseCache());
  p=ViewportPlan.choose(1440,2800,4);ok(p.scaleQ<16&&!p.fitsDisplay(1440,2800));
  ViewportPlan odd=ViewportPlan.choose(1050,1948,2.5f);ok(odd.scaleQ==10&&odd.cssH==779&&!odd.canPhaseCache());ok(ViewportPlan.choose(0,0,1)==null);ok(ViewportPlan.choose(1,1,Float.NaN)==null);
  Random r=new Random(1525);
  for(int i=0;i<6000;i++){
   int w=1+r.nextInt(4500),h=1+r.nextInt(5000);float den=0.5f+r.nextFloat()*5f;p=ViewportPlan.choose(w,h,den);ok(p!=null);ok(p.phaseAligned(p.alignDown(16383))&&16383-p.alignDown(16383)<p.phaseStep());ok(!p.canPhaseCache()||p.phaseAligned(p.cssH));
   ok(p.cssW<=1080&&p.cssH<=1920&&(long)p.cssW*p.cssH<=1048576);ok(p.scaleQ>=4&&p.scaleQ<=16);
   ok(p.pxW==((long)p.cssW*p.scaleQ+3)/4&&p.pxH==((long)p.cssH*p.scaleQ+3)/4);
   ok((long)p.pxW*p.pxH<=ViewportPlan.MAX_PIXELS);ok(p.frameCap()>=1&&p.frameCap()<=3&&(long)p.frameCap()*p.pxW*p.pxH<=ViewportPlan.CACHE_PIXELS);
  }
  System.out.println(n+" pure CSS viewport/physical DPR/cache budget checks PASS");
 }
}
