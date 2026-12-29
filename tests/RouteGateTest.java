package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
class RouteGateTest{
 static int n;static void ok(boolean b){if(!b)throw new AssertionError(n);n++;}
 interface F{void run()throws Exception;}
 static void deny(F f){try{f.run();throw new AssertionError("accepted "+n);}catch(java.io.IOException e){n++;}catch(Exception e){throw new AssertionError(e);}}
 public static void main(String[] args)throws Exception{
  RouteGate.Approved a=RouteGate.approveUrl("https://example.com/a/b?q=1");ok(a.origin.equals("https://example.com"));ok(a.initial(a.url.toASCIIString()).equals(a.url));
  ok(a.redirect(a.url,"../c",1).toASCIIString().equals("https://example.com/c"));
  ok(a.redirect(a.url,"https://example.com/last",3).toASCIIString().equals("https://example.com/last"));
  deny(()->a.initial("https://example.com/other"));deny(()->a.redirect(a.url,"https://other.example.com/",1));deny(()->a.redirect(a.url,"/x",4));deny(()->a.redirect(a.url,"//example.com:443/x",1));deny(()->a.redirect(a.url,"/x%0a",1));deny(()->a.redirect(a.url,"#frag",1));
  String[] bad={"https://example.com@evil.com/","https://example.com:443/","https://EXAMPLE.COM/","https://example.com./","https://%65xample.com/","https://127.0.0.1/","https://2130706433/","https://0x7f000001/","https://example.local/","https://example.home/","https://example.arpa/","https://foo.onion/","https://example.c0m/","https://example.com/a%5c","https://example.com/%ZZ","https://example.com/#x","https://example.com/a b","https://example.com/'x","http://example.com"};
  for(String u:bad){deny(()->RouteGate.approveUrl(u));if(!u.equals("https://EXAMPLE.COM/"))deny(()->RouteGate.fromUserGo(u));}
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
