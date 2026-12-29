package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
import java.util.Random;
final class TransientTest{
 static void check(boolean ok){if(!ok)throw new AssertionError();}
 public static void main(String[] args)throws Exception{
  Random random=new Random(802);
  BrowserState b=new BrowserState();
  String sensitive="https://example.org/one-time?erase=yes";
  byte[] bytes={1,2,3};
  for(int i=0;i<2500;i++){
   switch(random.nextInt(10)){
    case 0:b.newTab();break;
    case 1:b.closeActive();break;
    case 2:b.select(random.nextInt(6));break;
    case 3:b.move(1);break;
    case 4:b.move(-1);break;
    case 5:b.navigate(random.nextInt(3));break;
    case 6:b.jump(random.nextInt(b.active().history.size()));break;
    case 7:case 8:check(b.navigateNetwork(sensitive,bytes,true));break;
    default:check(b.navigateNetwork("https://example.org/page/"+i,bytes));
   }
   byte[] encoded=b.snapshot();
   check(!new String(encoded,StandardCharsets.ISO_8859_1).contains("erase=yes"));
   BrowserState decoded=BrowserState.restore(encoded);
   for(int t=0;t<b.size();t++)for(BrowserState.Entry e:b.tab(t).history)check(!e.noStore||e==b.active().current());
   check(decoded.active().current().html==null);
  }
  b=new BrowserState();b.navigateNetwork(sensitive,bytes,true);BrowserState.Entry old=b.active().current();
  check(!b.navigateNetwork("http://invalid",bytes,false)&&b.active().current()==old);
  check(b.newTab()&&old.html==null&&old.url==null);
  check(b.select(0)&&b.active().current().route==0&&!b.move(1));
  System.out.println("PASS 2500 seeded no-store transitions, cold snapshot exclusion and eviction");
 }
}
