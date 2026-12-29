package io.meek.bloodreader;
class FrameTimingTest{
 static int n;static void ok(boolean x){if(!x)throw new AssertionError(n);n++;}
 public static void main(String[] args){
  FrameTiming t=new FrameTiming();ok(t.snapshot().count==0);t.record(-1,1);t.record(0,2);t.record(5000000001L,0);ok(t.snapshot().count==0&&t.snapshot().dropped==3);
  for(int i=1;i<=10;i++)t.record(i*1000000L,0);FrameTiming.Stats a=t.snapshot();ok(a.count==10&&a.p50==5000000L&&a.p95==10000000L&&a.p99==10000000L&&a.above120==2&&a.deadlineSamples==0);
  t=new FrameTiming();for(int i=1;i<=300;i++)t.record(i*1000000L,0);a=t.snapshot();ok(a.count==256&&a.p95==288000000L&&a.above120==256);
  t=new FrameTiming();t.record(8333333L,0);t.record(8333334L,0);ok(t.snapshot().above120==1);
  t=new FrameTiming();t.recordWindow(50000000L,8000000L,true,2);t.recordWindow(7000000L,8000000L,false,0);t.recordWindow(9000000L,8000000L,false,0);t.recordWindow(8000000L,8000000L,false,0);t.recordWindow(9000000L,-1,false,0);
  a=t.snapshot();ok(a.count==4&&a.deadlineSamples==3&&a.deadlineMisses==1&&a.firstExcluded==1&&a.dropped==2&&a.above120==2);
  t=new FrameTiming();for(int i=0;i<256;i++)t.recordWindow(20000000L,8333333L,false,0);for(int i=0;i<256;i++)t.recordWindow(10000000L,16000000L,false,0);a=t.snapshot();ok(a.count==256&&a.deadlineSamples==256&&a.deadlineMisses==0&&a.above120==256);
  System.out.println(n+" bounded frame timing statistic checks PASS");
 }
}
