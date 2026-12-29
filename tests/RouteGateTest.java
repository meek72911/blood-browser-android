package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
class RouteGateTest{
 static int n;static void ok(boolean b){if(!b)throw new AssertionError(n);n++;}
 interface F{void run()throws Exception;}
 static void deny(F f){try{f.run();throw new AssertionError("accepted "+n);}catch(java.io.IOException e){n++;}catch(Exception e){throw new AssertionError(e);}}
 static void typed(String input,String target)throws Exception{
  RouteGate.Approved a=RouteGate.fromUserGo(input);
  String url="https://example.com"+target;
  ok(url.equals(a.url.toASCIIString()));
  ok(a.origin.equals("https://example.com")&&a.url.getPort()==-1&&a.url.getRawUserInfo()==null);
  ok(a.initial(url).toASCIIString().equals(url)&&RouteGate.absolute(url).equals(a.url));
  ok(RouteGate.fromUserGo(url).url.toASCIIString().equals(url));
  ok(new String(SecureHttps.request(a.url,false),StandardCharsets.US_ASCII)
      .startsWith("GET "+target+" HTTP/1.1\r\nHost: example.com\r\n"));
  deny(()->a.initial(input));
 }
 static void typedCases()throws Exception{
  int start=n;
  typed("https://example.com:443/","/");
  typed(" hTtPs://ExAmPlE.COM:443 ","/");
  typed("HTTPS://EXAMPLE.COM:443?x=東京&y=+%2F","/?x=%E6%9D%B1%E4%BA%AC&y=+%2F");
  typed("https://EXAMPLE.com:443/Café/😃?q=न","/Caf%C3%A9/%F0%9F%98%83?q=%E0%A4%A8");
  typed("ExAmPlE.COM/a/%2E%2E/न?x=é+%20","/%E0%A4%A8?x=%C3%A9+%20");
  typed("https://example.com/e\u0301?x=%c3%a9","/e%CC%81?x=%c3%a9");
  typed("example.com?α=β??","/?%CE%B1=%CE%B2??");
  typed("https://example.com:443//x?","//x?");
  String base="https://example.com/";
  char[] fill=new char[RouteGate.MAX_URL-base.length()-6];
  java.util.Arrays.fill(fill,'x');
  String path=new String(fill);
  typed(base+path+"é","/"+path+"%C3%A9");
  deny(()->RouteGate.fromUserGo(base+path+"éx"));
  for(String authority:new String[]{"example.com:","example.com:0","example.com:0443","example.com:443:443",
      "example.com:+443","example.com:４４３","example.com:443.","example.com:443@evil.org",
      "example.com%3a443","%65xample.com:443","example.com%40evil.org:443","example.com.:443",
      "user@example.com:443","user:pass@example.com:443","example.com\\@evil.org","é.com","K.com","例え.テスト",
      "example。com","example.com\u200d","example.com\u00a0","example.com:444","localhost:443",
      "127.0.0.1:443","[::1]:443","2130706433:443","0x7f000001:443","x.LOCAL:443","x.INTERNAL:443",
      "x.HOME:443","x.ONION:443","x.TEST:443","x.LAN:443","x.ARPA:443"})
   deny(()->RouteGate.fromUserGo("https://"+authority+"/न?q=fixture"));
  for(String s:new String[]{"\ud800","\udfff","\u0085","\u202e","\u2069","\u2028","\u200b","\u00a0",
      "\ufeff","\uffff","\ufffd","\ufdd0","\u0000","#x","'","%0A","%0d","%00","%5C","%","%G1","a b","\\"}){
   deny(()->RouteGate.fromUserGo(base+"é"+s));
   deny(()->RouteGate.fromUserGo(base+"?q=é"+s));
  }
  for(String s:new String[]{"httpſ://example.com:443/","http://example.com:443/é","ftp://example.com/é",
     "javascript:alert(1)","data:text/html,é","intent://example.com/é","//example.com/é",
     "example.com:443/é","https://bad host.com/path?fixture","https://example.com/é?q=two words",
     "example.com/é?q=two words","read https://example.com:443/é","user:fixture@example.com/é"})
   deny(()->RouteGate.fromUserGo(s));
  RouteGate.Approved canonical=RouteGate.approveUrl(base);
  for(String s:new String[]{"https://example.com:443/","https://EXAMPLE.COM/","https://example.com/é"}){
   deny(()->RouteGate.absolute(s));
   deny(()->RouteGate.fromUserLink(base,s));
   deny(()->canonical.redirect(canonical.url,s,1));
  }
  ok(RouteGate.fromUserGo("search: café").url.toASCIIString().equals(RouteGate.DDG+"caf%C3%A9"));
  for(String ambiguous:new String[]{"example .org/é?fixture","example. org?fixture","example .com",
      "read 例え.テスト","example。com","example．com","example｡com","https :example","read a/path?q=fixture"}){
   deny(()->RouteGate.fromUserGo(ambiguous));
   ok(RouteGate.fromUserGo("search: "+ambiguous).url.equals(RouteGate.approveSearch(ambiguous).url));
  }
  for(String words:new String[]{"how are you?","Mr. Bean","पुणे हवामान","music + books"})
   ok(RouteGate.fromUserGo(words).url.equals(RouteGate.approveSearch(words).url));
  for(String ambiguous:new String[]{"intranet?token=mock value","host ?k=v","read cafe\u0301.com",
      "go test\u202E.com","read example..org","read example-.org","read host ? k = value",
      "read host?fixture","read host#fixture","go \u200bexample","read 👩‍💻","read example._org"}){
   deny(()->RouteGate.fromUserGo(ambiguous));
   ok(RouteGate.fromUserGo("search: "+ambiguous).url.equals(RouteGate.approveSearch(ambiguous).url));
  }
  for(String words:new String[]{"how are you?","Mr. Bean","Where is St. Louis?","what is C# used for?",
      "नमस्कार जग","test é","a + b = c","coffee ☕","today weather","weather"}){
   ok(RouteGate.fromUserGo(words).url.equals(RouteGate.approveSearch(words).url));
   ok(RouteGate.fromUserGo("search: "+words).url.equals(RouteGate.approveSearch(words).url));
  }
  System.out.println("PASS "+(n-start)+" typed HTTPS checks (included in total)");
 }
 public static void main(String[] args)throws Exception{
  RouteGate.Approved a=RouteGate.approveUrl("https://example.com/a/b?q=1");ok(a.origin.equals("https://example.com"));ok(a.initial(a.url.toASCIIString()).equals(a.url));
  ok(a.redirect(a.url,"../c",1).toASCIIString().equals("https://example.com/c"));
  ok(a.redirect(a.url,"https://example.com/last",3).toASCIIString().equals("https://example.com/last"));
  deny(()->a.initial("https://example.com/other"));deny(()->a.redirect(a.url,"https://other.example.com/",1));deny(()->a.redirect(a.url,"/x",4));deny(()->a.redirect(a.url,"//example.com:443/x",1));deny(()->a.redirect(a.url,"/x%0a",1));deny(()->a.redirect(a.url,"#frag",1));
  String[] bad={"https://example.com@evil.com/","https://example.com:443/","https://EXAMPLE.COM/","https://example.com./","https://%65xample.com/","https://127.0.0.1/","https://2130706433/","https://0x7f000001/","https://example.local/","https://example.home/","https://example.arpa/","https://foo.onion/","https://example.c0m/","https://example.com/a%5c","https://example.com/%ZZ","https://example.com/#x","https://example.com/a b","https://example.com/'x","http://example.com"};
  typedCases();
  for(String u:bad){deny(()->RouteGate.approveUrl(u));if(!u.equals("https://EXAMPLE.COM/")&&!u.equals("https://example.com:443/"))deny(()->RouteGate.fromUserGo(u));}
  for(String u:new String[]{"javascript:alert(1)","file:///tmp/a","intent://x","magnet:?xt=foo","//example.com","example.com#frag","127.0.0.1","192.168.0.1/path","foo.local?x","user@host.example","example.com:443","what about example.com?token=abc","private user@host.example","domain 192.168.1.1","http:foo","https://"})deny(()->RouteGate.fromUserGo(u));
  ok(RouteGate.fromUserGo("example.com").url.toASCIIString().equals(RouteGate.EXAMPLE));
  ok(RouteGate.fromUserGo("example.com?token=abc").url.toASCIIString().equals(RouteGate.EXAMPLE+"?token=abc"));
  ok(RouteGate.fromUserGo("https://EXAMPLE.COM/").url.toASCIIString().equals(RouteGate.EXAMPLE));
  RouteGate.Approved s=RouteGate.fromUserGo("hello world + मराठी");ok(s.origin.equals("https://html.duckduckgo.com"));ok(s.url.toASCIIString().startsWith(RouteGate.DDG+"hello+world+%2B+"));
  ok(RouteGate.approveSearch("a*~").url.toASCIIString().endsWith("a%2A~"));ok(RouteGate.fromUserGo("search: C# docs").url.toASCIIString().endsWith("C%23+docs"));deny(()->RouteGate.approveSearch("line\nfeed"));deny(()->RouteGate.approveSearch("a\\b"));deny(()->RouteGate.approveSearch(""));deny(()->RouteGate.approveSearch("\ud800"));
  byte[] text=NetworkDocument.html("text/plain; charset=utf-8","<script>x</script>&");String escaped=new String(text,StandardCharsets.UTF_8);ok(escaped.contains("&lt;script&gt;")&&escaped.contains("&amp;")&&!escaped.contains("<script>"));
  ok(new String(NetworkDocument.html("text/html","<h1>Hello</h1>"),StandardCharsets.UTF_8).equals("<h1>Hello</h1>"));
  deny(()->NetworkDocument.html("application/json","{}"));deny(()->NetworkDocument.html("text/html",""));
  char[] huge=new char[40000];java.util.Arrays.fill(huge,'<');deny(()->NetworkDocument.html("text/plain",new String(huge)));
  java.nio.file.Files.write(java.nio.file.Paths.get("out/live-fixture.html"),NetworkDocument.html("text/html","<!doctype html><html><title>Synthetic static search response</title><body><h1>Synthetic search response</h1><p>Host fixture, no website contacted.</p><p><a href=\"https://example.org/\">Example result text</a></p><p>Link displayed only; no click bridge.</p></body></html>"));
  System.out.println(n+" strict explicit-route/search/per-hop/body wrapper checks PASS (no network)");
 }
}
