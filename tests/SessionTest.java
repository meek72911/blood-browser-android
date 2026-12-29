package io.meek.bloodreader;
import java.io.IOException;
import java.util.Arrays;
public final class SessionTest {
 static int n;
 static void check(boolean b){if(!b)throw new AssertionError("session "+n);n++;}
 static void reject(byte[] bytes)throws Exception{
  try{BrowserState.restore(bytes);throw new AssertionError("accepted malformed");}catch(IOException ok){n++;}
 }
 public static void main(String[] args)throws Exception{
  BrowserState s=new BrowserState();s.navigate(1);s.scroll(80);
  String u="https://example.org/path?private=abc";
  s.navigateNetwork(u,new byte[]{0,1,2});s.scroll(77);s.toggleWeb(u);
  s.newTab();s.navigate(2);s.select(0);
  check(!s.encode().contains("private"));
  byte[] raw=s.snapshot();BrowserState x=BrowserState.restore(raw);
  check(x.size()==2&&x.activeIndex()==0&&x.marked(u)&&x.active().current().url.equals(u));
  check(x.active().current().html==null&&x.active().current().scroll==77);
  check(Arrays.equals(x.snapshot(),raw));
  check(x.move(-1)&&x.active().current().scroll==80&&x.move(1)&&x.active().current().url.equals(u));
  for(int i=0;i<raw.length;i++)reject(Arrays.copyOf(raw,i));
  reject(Arrays.copyOf(raw,raw.length+1));reject(null);reject(new byte[BrowserState.MAX_SNAPSHOT+1]);
  for(int i=0;i<BrowserState.MAX_BOOKMARKS-1;i++)check(x.toggleWeb("https://example.org/"+i));
  try{x.toggleWeb("https://example.org/full");throw new Error();}catch(IOException ok){n++;}
  check(!x.toggleWeb(u));x.clearWebBookmarks();check(x.webBookmarks().length==0);
  try{x.toggleWeb("http://example.org/");throw new Error();}catch(IOException ok){n++;}
  System.out.println(n+" encrypted-session payload checks PASS (codec only)");
 }
}
