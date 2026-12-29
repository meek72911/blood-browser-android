package io.meek.bloodreader;
import java.util.Arrays;
final class FrameTiming {
 static final long TARGET_120_NS=8333333L,MAX_SAMPLE_NS=5_000_000_000L;static final int CAPACITY=256;
 private final long[] durations=new long[CAPACITY],deadlines=new long[CAPACITY];private int cursor,count;private long reportsDropped,firstExcluded;
 synchronized void record(long nanos,int dropped){recordWindow(nanos,-1,false,dropped);}
 synchronized void recordWindow(long nanos,long deadline,boolean first,int dropped){
  if(dropped>0)reportsDropped=Math.min(Long.MAX_VALUE-dropped,reportsDropped)+dropped;
  if(first){if(firstExcluded<Long.MAX_VALUE)firstExcluded++;return;}
  if(nanos<=0||nanos>MAX_SAMPLE_NS)return;
  durations[cursor]=nanos;deadlines[cursor]=deadline>0&&deadline<=MAX_SAMPLE_NS?deadline:-1;cursor=(cursor+1)%CAPACITY;count=Math.min(CAPACITY,count+1);
 }
 static final class Stats {
  final int count,above120,deadlineSamples,deadlineMisses;final long p50,p95,p99,dropped,firstExcluded;
  Stats(int c,int over,int samples,int misses,long p50,long p95,long p99,long dropped,long first){count=c;above120=over;deadlineSamples=samples;deadlineMisses=misses;this.p50=p50;this.p95=p95;this.p99=p99;this.dropped=dropped;firstExcluded=first;}
 }
 private static int idx(int count,int percent){return (count*percent+99)/100-1;}
 synchronized Stats snapshot(){
  if(count==0)return new Stats(0,0,0,0,0,0,0,reportsDropped,firstExcluded);
  int over=0,samples=0,misses=0;for(int i=0;i<count;i++){long n=durations[i],d=deadlines[i];if(n>TARGET_120_NS)over++;if(d>0){samples++;if(n>d)misses++;}}
  long[] sorted=Arrays.copyOf(durations,count);Arrays.sort(sorted);
  return new Stats(count,over,samples,misses,sorted[idx(count,50)],sorted[idx(count,95)],sorted[idx(count,99)],reportsDropped,firstExcluded);
 }
}
