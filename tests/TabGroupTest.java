package io.meek.bloodreader;
import java.util.Arrays;
import java.io.IOException;
public final class TabGroupTest {
 static int n;
 static void check(boolean ok){if(!ok)throw new AssertionError("tab group "+n);n++;}
 static void denied(byte[] bytes)throws Exception{
  try{BrowserState.restore(bytes);throw new AssertionError("accepted incomplete group data");}catch(IOException expected){n++;}
 }
 public static void main(String[] args)throws Exception{
  BrowserState b=new BrowserState();
  byte[] old=b.snapshot();check(old[3]==49);
  check(Arrays.equals(old,BrowserState.restore(old).snapshot()));
  for(String bad:new String[]{null,"","  ","⠀","ㅤ","ᅟ","ᅠ","ﾠ"," x","x ","\t","x\n","a\u202eb","\ud800","\u0301","012345678901234567890123456789012"})
   check(!b.groupCurrent(bad,true));
  check(b.groupCurrent("पुणे",true));
  check(!b.groupCurrent("पुणे",true));
  check(b.newTab()&&b.groupCurrent("Cafe\u0301",true));
  check(b.active().group().equals("Café"));
  check(b.newTab()&&b.groupCurrent("पुणे",false));
  check(!b.changeGroup("Café",false));
  check(b.changeGroup("Reading",false));
  check(b.tab(0).group().equals("Reading"));
  check(Arrays.equals(new int[]{0,2,1},b.groupOrder()));
  check(b.navigateNetwork("https://example.org/no-store",new byte[]{42},true));
  check(!b.encode().contains("Reading")&&!b.encode().contains("Café"));
  byte[] raw=b.snapshot();check(raw[3]==50);
  check(!new String(raw,"ISO-8859-1").contains("no-store"));
  for(int i=0;i<raw.length;i++)denied(Arrays.copyOf(raw,i));
  denied(Arrays.copyOf(raw,raw.length+1));
  BrowserState copy=BrowserState.restore(raw);
  check(copy.activeIndex()==2&&copy.active().current().url==null);
  check(Arrays.equals(copy.snapshot(),raw));
  check(Arrays.equals(new String[]{"Reading","Café"},copy.groups()));
  check(copy.changeGroup("",true));check(copy.tab(0).group().isEmpty());
  check(copy.select(1));copy.leaveGroup();check(copy.groups().length==0&&copy.snapshot()[3]==49);
  b.clearTabs();check(b.size()==1&&b.groups().length==0);
  System.out.println("PASS "+n+" group checks including local privacy, normalized labels and v1/v2 session restore");
 }
}
