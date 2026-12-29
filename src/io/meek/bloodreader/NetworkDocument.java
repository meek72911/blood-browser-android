package io.meek.bloodreader;
import java.nio.charset.StandardCharsets;
import java.io.IOException;
import java.util.*;
/** Render received bytes only; no silent truncation or remote script execution. */
final class NetworkDocument {
 static String failure(Exception error){
  if(error instanceof java.net.NoRouteToHostException)return "Network unavailable. Check your connection.";
  if(error instanceof java.net.ConnectException)return "Connection to the site failed.";
  if(error instanceof java.util.zip.ZipException)return "Invalid gzip response.";
  if(error instanceof java.net.UnknownHostException)return "DNS lookup failed.";
  if(error instanceof javax.net.ssl.SSLException)return "TLS certificate or handshake rejected.";
  if(error instanceof java.net.SocketTimeoutException)return "HTTPS connection timed out.";
  String msg=error.getMessage();if(msg==null)return "HTTPS request failed.";
  String m=msg.toLowerCase(java.util.Locale.ROOT);
  if(m.contains("body cap")||m.contains("exceeds 64 kib"))return "Response exceeds 64 KiB.";
  if(m.contains("redirect")||m.contains("route-policy"))return "Redirect rejected by same-origin policy.";
  if(m.contains("dns answer")||m.contains("peer mismatch"))return "Public DNS or pinned address rejected.";
  if(m.contains("content type")||m.contains("encoding")||m.contains("charset")||m.contains("utf-8")||m.contains("not html or text"))return "Unsupported response type or encoding.";
  if(m.matches("response code [0-9]{3}"))return "Website returned HTTP "+m.substring(14)+".";
  if(m.contains("status")||m.contains("response code"))return "Website returned an unsupported HTTP status.";
  if(m.contains("cancelled")||m.contains("deadline"))return "Request cancelled or timed out.";
  if(m.contains("another fetch active"))return "Previous network request still finishing.";
  return "HTTPS request failed or was rejected.";
 }
 static byte[] html(String type,String text)throws IOException{
  if(type==null||text==null||text.isEmpty())throw new IOException("Empty response");
  String mime=type.split(";",-1)[0].trim().toLowerCase(java.util.Locale.ROOT);
  byte[] body=text.getBytes(StandardCharsets.UTF_8);
  if(body.length>SecureHttps.MAX_BODY)throw new IOException("Response exceeds 64 KiB");
  if(mime.equals("text/html"))return body;
  if(!mime.equals("text/plain"))throw new IOException("Not HTML or text");
  StringBuilder b=new StringBuilder("<!doctype html><html><head><meta charset=\"utf-8\"><style>pre{white-space:pre-wrap;word-wrap:break-word;}</style></head><body><pre>");
  for(int i=0;i<text.length();i++){char c=text.charAt(i);if(c=='&')b.append("&amp;");else if(c=='<')b.append("&lt;");else if(c=='>')b.append("&gt;");else b.append(c);if(b.length()>SecureHttps.MAX_BODY)throw new IOException("Escaped text exceeds 64 KiB");}
  b.append("</pre></body></html>");byte[] result=b.toString().getBytes(StandardCharsets.UTF_8);
  if(result.length>SecureHttps.MAX_BODY)throw new IOException("Escaped text exceeds 64 KiB");return result;
 }

 /** Static anchor candidates only. The chooser must identify the approved origin
  * separately from the untrusted label. No scripts, auto-navigation or DNS. */
 static final class Link {
  final String title;
  final RouteGate.Approved route;
  Link(String title, RouteGate.Approved route){this.title=title;this.route=route;}
 }

 private static final int MAX_LINKS=64, MAX_CANDIDATES=256;
 private static boolean space(char c){return c==' '||c=='\n'||c=='\r'||c=='\t'||c=='\f';}
 private static int tagEnd(String html,int index){
  char quote=0;
  for(int i=index;i<html.length();i++){
   char c=html.charAt(i);
   if(quote!=0){if(c==quote)quote=0;}
   else if(c=='"'||c=='\'')quote=c;
   else if(c=='>')return i;
  }
  return -1;
 }
 private static String href(String html,int index,int end,boolean download){
  String value=null;
  while(index<end){
   while(index<end&&space(html.charAt(index)))index++;
   if(index==end||html.charAt(index)=='/')break;
   int start=index;
   while(index<end&&!space(html.charAt(index))&&html.charAt(index)!='=')index++;
   if(start==index)return null;
   String attr=html.substring(start,index);
   if("hidden".equalsIgnoreCase(attr)||(!download&&"download".equalsIgnoreCase(attr)))return null;
   while(index<end&&space(html.charAt(index)))index++;
   if(index==end||html.charAt(index)!='=')continue;
   index++;
   while(index<end&&space(html.charAt(index)))index++;
   if(index==end)return null;
   char quote=html.charAt(index);
   boolean quoted=quote=='"'||quote=='\'';
   if(quoted)index++;
   int from=index;
   while(index<end&&(quoted?html.charAt(index)!=quote:!space(html.charAt(index))))index++;
   if("href".equalsIgnoreCase(attr)){
    if(value!=null||index-from>RouteGate.MAX_URL)return null;
    value=entities(html.substring(from,index));
   }
   if(quoted)index++;
  }
  return value;
 }
 private static String entities(String s){
  return s.replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"")
     .replace("&#39;","'").replace("&#x27;","'").replace("&#38;","&").replace("&amp;","&");
 }
 private static String label(StringBuilder text,String fallback){
  String raw=entities(text.toString());
  StringBuilder safe=new StringBuilder();
  for(int i=0;i<raw.length()&&safe.length()<96;){
   int c=raw.codePointAt(i);i+=Character.charCount(c);
   if(Character.isWhitespace(c)||Character.isISOControl(c)){
    if(safe.length()>0&&safe.charAt(safe.length()-1)!=' ')safe.append(' ');
   }else if(Character.getType(c)!=Character.FORMAT)safe.appendCodePoint(c);
  }
  return safe.length()==0?fallback:safe.toString().trim();
 }
 static boolean hasFragment(byte[] html,String href){
  if(href==null||!href.startsWith("#")||html==null||html.length>SecureHttps.MAX_BODY)return false;
  String doc=new String(html,StandardCharsets.UTF_8);
  if(doc.indexOf(0)>=0||doc.toLowerCase(Locale.ROOT).contains("<base"))return false;
  return scan("",html,href,new ArrayList<Link>(),false);
 }
 static List<Link> links(String base,byte[] html){List<Link> result=new ArrayList<>();scan(base,html,null,result,false);return result;}
 // Deliberate download choices only. The download attribute conveys no filename or authority.
 static List<Link> downloads(String base,byte[] html){
  List<Link> result=new ArrayList<>();scan(base,html,null,result,true);return result;
 }
 private static boolean scan(String base,byte[] html,String fragment,List<Link> result,boolean download){
  if(base==null||html==null||html.length>SecureHttps.MAX_BODY)return false;
  String doc=new String(html,StandardCharsets.UTF_8);
  Set<String> seen=new HashSet<>();
  StringBuilder title=new StringBuilder();
  String pending=null;
  int candidates=0;
  for(int i=0;i<doc.length()&&result.size()<MAX_LINKS;){
   if(doc.charAt(i)!='<'){
    if(pending!=null&&title.length()<192)title.append(doc.charAt(i));
    i++;continue;
   }
   if(doc.startsWith("<!--",i)){
    int end=doc.indexOf("-->",i+4);
    if(end<0)break;
    i=end+3;continue;
   }
   int end=tagEnd(doc,++i);
   if(end<0)break;
   int nameEnd=i;
   while(nameEnd<end&&!space(doc.charAt(nameEnd)))nameEnd++;
   String name=doc.substring(i,nameEnd).toLowerCase(Locale.ROOT);
   i=end+1;
   if("base".equals(name)){result.clear();return false;} // ambiguous relative references
   if("script".equals(name)||"style".equals(name)||"title".equals(name)||
      "textarea".equals(name)||"iframe".equals(name)||"template".equals(name)){
    String closing="</"+name+">";
    while(i<doc.length()&&!doc.regionMatches(true,i,closing,0,closing.length()))i++;
    i+=closing.length();continue;
   }
   if("a".equals(name)){
    if(++candidates>MAX_CANDIDATES)break;
    pending=href(doc,nameEnd,end,download);
    title.setLength(0);
   }else if("/a".equals(name)&&pending!=null){
    if(fragment!=null){
     if(fragment.equals(pending))return true;
     pending=null;continue;
    }
    try{
     RouteGate.Approved route=download?ImageRequest.approve(base,pending.getBytes(StandardCharsets.UTF_8)):
         RouteGate.fromUserLink(base,pending);
     if(seen.add(route.url.toASCIIString()))result.add(new Link(download?route.origin:label(title,route.origin),route));
    }catch(IOException ignored){/* unsupported destination */}
    pending=null;
   }
  }
  return false;
 }
}
