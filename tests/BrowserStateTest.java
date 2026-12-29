package io.meek.bloodreader;
import java.util.*;
class BrowserStateTest{
 static int n;static void ok(boolean x){if(!x)throw new AssertionError("case "+n);n++;}
 static void validate(BrowserState b){
  ok(b.size()>=1&&b.size()<=BrowserState.MAX_TABS);ok(b.activeIndex()>=0&&b.activeIndex()<b.size());
  for(int i=0;i<b.size();i++){BrowserState.Tab t=b.tab(i);ok(t.history.size()>=1&&t.history.size()<=BrowserState.MAX_HISTORY);ok(t.at>=0&&t.at<t.history.size());for(BrowserState.Entry e:t.history)ok(BrowserState.route(e.route)&&e.scroll>=0&&e.scroll<=16384);}
  ok(b.bookmarks().length<=4&&b.recent().length<=4);
 }
 public static void main(String[] args){
  BrowserState b=new BrowserState();b.navigate(1);b.scroll(400);b.navigate(2);b.scroll(700);
  ok(b.move(-1)&&b.active().current().route==1&&b.active().current().scroll==400);
  ok(b.newTab());b.navigate(2);b.scroll(88);ok(b.select(0)&&b.active().current().scroll==400);ok(b.move(1)&&b.active().current().scroll==700);
  ok(b.select(1)&&b.active().current().route==2&&b.active().current().scroll==88);
  ok(b.toggleBookmark(3)&&b.isBookmarked(3));ok(!b.toggleBookmark(3)&&!b.isBookmarked(3));
  b.toggleBookmark(1);ok(b.navigateNetwork(RouteGate.EXAMPLE,new byte[65536]));ok(!b.navigateNetwork(RouteGate.EXAMPLE,new byte[65537]));
  BrowserState saved=BrowserState.decode(b.encode());ok(saved.size()==2&&saved.activeIndex()==1&&saved.active().current().route==2&&saved.active().current().scroll==88&&saved.active().current().html==null);
  ok(saved.isBookmarked(1)&&saved.recent()[0]==3);saved.clearRecent();saved.clearBookmarks();ok(saved.recent().length==0&&saved.bookmarks().length==0);
  saved.closeActive();saved.closeActive();ok(saved.size()==1&&saved.active().current().route==0);
  for(String bad:new String[]{null,"","2|0|0:0.0||","1|1|0:0.0||","1|0|0:3.0||","1|0|0:0.-1||","1|0|0:0.16385||","1|0|0:0.0|1,1|","1|0|0:0.0||4","1|0|0:0.0;0:0.0;0:0.0;0:0.0;0:0.0;0:0.0;0:0.0||"}){
   BrowserState x=BrowserState.decode(bad);ok(x.size()==1&&x.active().current().route==0&&x.recent().length==0&&x.bookmarks().length==0);
  }
  BrowserState web=new BrowserState();for(int i=0;i<5;i++)ok(web.navigateNetwork("https://example.org/page"+i+"?private=abc",new byte[]{1}));int cached=0;for(BrowserState.Entry e:web.active().history)if(e.html!=null)cached++;ok(cached==3);ok(web.move(-1)&&web.active().current().url.contains("page3"));ok(web.active().current().html!=null);ok(!web.encode().contains("private")&&!web.encode().contains("example.org"));ok(web.recent().length==0);
  Random r=new Random(4242);b=new BrowserState();
  for(int i=0;i<10000;i++){
   switch(r.nextInt(9)){case 0:b.newTab();break;case 1:b.closeActive();break;case 2:b.select(r.nextInt(8)-1);break;case 3:b.navigate(r.nextInt(6)-1);break;case 4:b.move(r.nextBoolean()?1:-1);break;case 5:b.scroll(r.nextInt(23000)-3000);break;case 6:b.toggleBookmark(r.nextInt(6)-1);break;case 7:b.clearRecent();break;default:b.clearBookmarks();}
   validate(b);String wire=b.encode();ok(wire.length()<=4096);BrowserState x=BrowserState.decode(wire);ok(wire.equals(x.encode()));validate(x);for(int j=0;j<x.size();j++)for(BrowserState.Entry e:x.tab(j).history)ok(e.route<BrowserState.LOCAL_COUNT);
  }
  System.out.println(n+" bounded tab, history, bookmark and persistence checks PASS");
 }
}
