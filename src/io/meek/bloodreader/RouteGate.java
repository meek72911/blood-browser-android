package io.meek.bloodreader;
import java.io.IOException;
import java.net.URI;
import java.util.Locale;
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
/** Restrictive Java intersection of standalone Blood A4 URL policy and A5 transport; no DNS or IO here. */
final class RouteGate {
 static final int MAX_URL=2048,MAX_QUERY_BYTES=512,MAX_QUERY_CHARS=300;
 static final String EXAMPLE="https://example.com/",DDG="https://html.duckduckgo.com/html/?q=";
 private static IOException bad(String s){return new IOException(s);}
 private static boolean lower(char c){return c>='a'&&c<='z';}
 private static boolean alnum(char c){return lower(c)||c>='0'&&c<='9';}
 private static int hex(char c){if(c>='0'&&c<='9')return c-'0';if(c>='a'&&c<='f')return c-'a'+10;if(c>='A'&&c<='F')return c-'A'+10;return -1;}
 private static void clean(String s)throws IOException{
  if(s==null||s.length()>MAX_URL)throw bad("URL size");
  for(int i=0;i<s.length();i++){char c=s.charAt(i);if(c<33||c>126||c=='\\'||c=='"'||c=='\''||c=='<'||c=='>'||c=='`')throw bad("Invalid URL character");
   if(c=='%'){if(i+2>=s.length()||hex(s.charAt(i+1))<0||hex(s.charAt(i+2))<0)throw bad("Invalid escape");int decoded=16*hex(s.charAt(i+1))+hex(s.charAt(i+2));if(decoded<32||decoded==127||decoded==92)throw bad("Control escape");}
  }
 }
 private static String host(String h)throws IOException{
  if(h==null||h.length()<4||h.length()>253||h.indexOf('.')<0)throw bad("Public DNS hostname required");
  String[] labels=h.split("\\.",-1);
  for(String l:labels){if(l.isEmpty()||l.length()>63||!alnum(l.charAt(0))||!alnum(l.charAt(l.length()-1)))throw bad("Host label");for(int i=0;i<l.length();i++)if(!alnum(l.charAt(i))&&l.charAt(i)!='-')throw bad("Canonical lowercase DNS name required");}
  String last=labels[labels.length-1];if(last.length()<2)throw bad("Host suffix");for(int i=0;i<last.length();i++)if(!lower(last.charAt(i)))throw bad("Host suffix");
  if(last.equals("local")||last.equals("localhost")||last.equals("internal")||last.equals("lan")||last.equals("onion")||last.equals("test")||last.equals("invalid")||last.equals("home")||last.equals("arpa"))throw bad("Nonpublic suffix");
  return h;
 }
 private static String rawAuthority(String s,int start)throws IOException{int end=start;while(end<s.length()&&s.charAt(end)!='/'&&s.charAt(end)!='?'&&s.charAt(end)!='#')end++;return host(s.substring(start,end));}
 static URI absolute(String raw)throws IOException{
  clean(raw);if(!raw.startsWith("https://"))throw bad("Use explicit https:// URL");
  String rawHost=rawAuthority(raw,8);
  URI u=SecureHttps.validate(raw);
  if(!"https".equals(u.getScheme())||u.getPort()!=-1||u.getUserInfo()!=null||u.getRawFragment()!=null||!rawHost.equals(u.getHost())||!rawHost.equals(u.getRawAuthority()))throw bad("Canonical HTTPS origin required");
  return u;
 }
 static String origin(URI u){return "https://"+u.getHost();}
 static final class Approved implements SecureHttps.Approval{
  final URI url;final String origin;
  Approved(URI u){url=u;origin=RouteGate.origin(u);}
  @Override public URI initial(String raw)throws IOException{
   URI u=absolute(raw);if(!url.toASCIIString().equals(u.toASCIIString())||!origin.equals(RouteGate.origin(u)))throw bad("Initial route not approved");return u;
  }
  @Override public URI redirect(URI previous,String raw,int hop)throws IOException{
   if(hop<1||hop>3||!origin.equals(RouteGate.origin(absolute(previous.toASCIIString()))))throw bad("Redirect limits");
   clean(raw);if(raw.startsWith("https://")){absolute(raw);}else if(raw.startsWith("//")){rawAuthority(raw,2);}else{
    for(int i=0;i<raw.length();i++){char c=raw.charAt(i);if(c=='/'||c=='?'||c=='#')break;if(c==':')throw bad("Redirect scheme");}
   }
   try{URI next=absolute(SecureHttps.resolveReference(previous,raw).toASCIIString());if(!origin.equals(RouteGate.origin(next)))throw bad("Cross-origin redirect refused");return next;}
   catch(IllegalArgumentException|URISyntaxException e){throw bad("Redirect syntax");}
  }
 }
 static Approved approveUrl(String raw)throws IOException{return new Approved(absolute(raw));}
 static Approved approveSearch(String raw)throws IOException{
  if(raw==null||raw.trim().isEmpty()||raw.length()>MAX_QUERY_CHARS)throw bad("Search query size");
  for(int i=0;i<raw.length();i++){char c=raw.charAt(i);if(Character.isISOControl(c)||c=='\\')throw bad("Search control");if(Character.isHighSurrogate(c)){if(i+1>=raw.length()||!Character.isLowSurrogate(raw.charAt(++i)))throw bad("Malformed Unicode");}else if(Character.isLowSurrogate(c))throw bad("Malformed Unicode");}
  byte[] bytes=raw.getBytes(StandardCharsets.UTF_8);if(bytes.length>MAX_QUERY_BYTES)throw bad("Search query size");
  StringBuilder out=new StringBuilder(DDG);String hex="0123456789ABCDEF";
  for(byte x:bytes){int c=x&255;if(c==32)out.append('+');else if(alnum((char)c)||(c>='A'&&c<='Z')||c=='-'||c=='.'||c=='_'||c=='~')out.append((char)c);else out.append('%').append(hex.charAt(c>>4)).append(hex.charAt(c&15));}
  return approveUrl(out.toString());
 }
 /** Revalidate the resolved destination after unwrapping an explicit search result. */
 static Approved fromUserLink(String base,String href)throws IOException{
  if(href==null||href.isEmpty()||href.startsWith("#")||href.startsWith("///"))throw bad("Unsupported link");
  clean(href);
  URI target=SecureHttps.resolveUserLink(absolute(base),href);
  return approveUrl(target.toASCIIString());
 }
 /** Omnibox only. Preserve ASCII and existing escapes exactly. The canonical gate
  * below still rejects controls, fragments, malformed escapes and oversized results. */
 private static String typedSuffix(String suffix)throws IOException{
  boolean nonAscii=false;
  for(int i=0;i<suffix.length();){
   int cp=suffix.codePointAt(i);i+=Character.charCount(cp);
   if(cp<128)continue;
   nonAscii=true;
   int kind=Character.getType(cp);
   if(kind==Character.SURROGATE||kind==Character.FORMAT||Character.isISOControl(cp)||
      Character.isSpaceChar(cp)||Character.isWhitespace(cp)||cp==0xfffd||
      (cp>=0xfdd0&&cp<=0xfdef)||(cp&0xffff)>=0xfffe)throw bad("Invalid URL character");
  }
  if(!nonAscii)return suffix;
  StringBuilder out=new StringBuilder(suffix.length());
  String hex="0123456789ABCDEF";
  for(byte b:suffix.getBytes(StandardCharsets.UTF_8)){
   int c=b&255;
   if(c<128)out.append((char)c);
   else out.append('%').append(hex.charAt(c>>>4)).append(hex.charAt(c&15));
   if(out.length()>MAX_URL)throw bad("URL size");
  }
  return out.toString();
 }
 /** An unambiguous DNS name may omit the scheme. Never send a rejected URL to search. */
 static Approved fromUserGo(String raw)throws IOException{
  if(raw==null||raw.length()>MAX_URL||raw.trim().isEmpty())throw bad("Enter HTTPS URL or search words");
  for(int i=0;i<raw.length();i++)if(Character.isISOControl(raw.charAt(i)))throw bad("Control character");
  String t=raw.trim();
  if(t.startsWith("search:"))return approveSearch(t.substring(7).trim());
  boolean secure=t.regionMatches(true,0,"https://",0,8);
  int start=secure?8:0,end=start;
  while(end<t.length()&&"/?#".indexOf(t.charAt(end))<0)end++;
  String authority=t.substring(start,end);
  if(secure||authority.indexOf('.')>=0&&authority.indexOf(' ')==-1){
   // Check before case folding. Unicode lookalikes must never become an ASCII origin.
   for(int i=0;i<end;i++)if(t.charAt(i)>127)throw bad("ASCII HTTPS origin required");
   if(secure&&authority.endsWith(":443"))authority=authority.substring(0,authority.length()-4);
   String h=host(authority.toLowerCase(Locale.ROOT));
   String path=typedSuffix(t.substring(end));
   return approveUrl("https://"+h+(path.startsWith("/")?path:"/"+path));
  }
  // This is the automatic-search boundary only. Explicit search: was handled above.
  // Keep sentence-ending dots and question marks, but not query assignments,
  // invisible formatting or internal dots even next to malformed domain labels.
  int query=t.indexOf('?');
  if(query>=0&&t.indexOf('=',query+1)>=0)throw bad("Ambiguous query; use explicit search: prefix");
  boolean whitespace=false,uriPunctuation=false;
  for(int i=0;i<t.length();){
   int cp=t.codePointAt(i);i+=Character.charCount(cp);
   if(Character.isWhitespace(cp)||Character.isSpaceChar(cp))whitespace=true;
   if(Character.getType(cp)==Character.FORMAT||cp=='/'||cp==':'||cp=='@'||cp=='%'||cp=='\\'||
      cp==0x3002||cp==0xff0e||cp==0xff61)throw bad("Ambiguous query; use explicit search: prefix");
   if(cp=='.'||cp=='?'||cp=='#'){
    uriPunctuation=true;
    if(i<t.length()&&!Character.isWhitespace(t.codePointAt(i))&&!Character.isSpaceChar(t.codePointAt(i)))
     throw bad("Ambiguous query; use explicit search: prefix");
   }
  }
  if(!whitespace&&uriPunctuation)throw bad("Enter full canonical https:// URL");
  return approveSearch(raw);
 }
 static boolean knownExample(String raw){return EXAMPLE.equals(raw)||"https://example.com".equals(raw);}
 static String label(String raw){try{return absolute(raw).getHost();}catch(IOException e){return "Public HTTPS";}}
}
