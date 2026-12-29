package io.meek.bloodreader;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/** Restricted image source from an untrusted renderer. The caller enforces the live
 * document, consent, privacy and CSP gates before issuing any request. */
final class ImageRequest {
    private ImageRequest() {}
    private static IOException denied(){return new IOException("Unsupported image destination");}

    // Keep only literal, unreserved ASCII path segments. Never decode escaped separators,
    // normalize ambiguous aliases, interpret search wrappers or accept network paths.
    private static void path(String value)throws IOException{
        if(value.contains("//")||!value.matches("[A-Za-z0-9._~/-]*"))throw denied();
        for(String part:value.split("/",-1))if(part.equals(".")||part.equals(".."))throw denied();
    }
    private static RouteGate.Approved absolute(String raw)throws IOException{
        RouteGate.Approved result=RouteGate.approveUrl(raw);
        URI url=result.url;
        if(!raw.equals(url.toASCIIString())||url.getRawQuery()!=null)throw denied();
        path(url.getRawPath());
        return result;
    }
    static RouteGate.Approved approve(String currentUrl,byte[] rawSrc)throws IOException{
        if(rawSrc==null||rawSrc.length==0||rawSrc.length>RouteGate.MAX_URL)throw denied();
        RouteGate.Approved base=absolute(currentUrl);
        String src=StandardCharsets.US_ASCII.newDecoder().decode(java.nio.ByteBuffer.wrap(rawSrc)).toString();
        String target=src;
        if(!src.startsWith("https://")){
            path(src);
            String basePath=base.url.getRawPath();
            String directory=basePath.isEmpty()?"/":basePath.substring(0,basePath.lastIndexOf('/')+1);
            target=base.origin+(src.startsWith("/")?"":directory)+src;
        }
        RouteGate.Approved image=absolute(target);
        if(!base.origin.equals(image.origin))throw denied();
        return image;
    }
    static URI checked(RouteGate.Approved approved)throws IOException{
        if(approved==null||approved.url==null)throw denied();
        RouteGate.Approved result=absolute(approved.url.toString());
        if(!result.origin.equals(approved.origin))throw denied();
        return result.url;
    }
    // An isolated process can propose a candidate, never mint a network destination.
    // Accept only simple static markup. Reject raw text, malformed markup and ambiguous attributes.
    static boolean declared(byte[] html,byte[] rawSrc){
        if(html==null||html.length>SecureHttps.MAX_BODY||rawSrc==null||rawSrc.length==0)return false;
        String doc=new String(html,StandardCharsets.UTF_8);
        String src=new String(rawSrc,StandardCharsets.US_ASCII);
        if(doc.indexOf(0)>=0||doc.toLowerCase(java.util.Locale.ROOT).contains("http-equiv"))return false;
        boolean found=false;
        int start=0;
        while((start=doc.indexOf('<',start))>=0){
            int end=doc.indexOf('>',start+1);
            if(end<0)return false;
            String tag=doc.substring(start+1,end);
            start=end+1;
            if(tag.equalsIgnoreCase("!doctype html"))continue;
            if(tag.indexOf('<')>=0)return false;
            int pos=tag.startsWith("/")?1:0,first=pos;
            while(pos<tag.length()&&Character.isLetterOrDigit(tag.charAt(pos)))pos++;
            String name=tag.substring(first,pos).toLowerCase(java.util.Locale.ROOT);
            if(!TAGS.contains(name))return false;
            if(first==1){if(!tag.substring(pos).trim().isEmpty())return false;continue;}
            java.util.Map<String,String> attrs=new java.util.HashMap<>();
            java.util.regex.Matcher next=ATTRIBUTE.matcher(tag);
            while(pos<tag.length()){
                if(next.region(pos,tag.length()).lookingAt()){
                    String key=next.group(1).toLowerCase(java.util.Locale.ROOT);
                    if(attrs.put(key,next.group(2)!=null?next.group(2):next.group(3))!=null)return false;
                    pos=next.end();
                }else{
                    String tail=tag.substring(pos).trim();
                    if(!tail.isEmpty()&&!tail.equals("/"))return false;
                    break;
                }
            }
            if(name.equals("style")||name.equals("title")){
                int closing=doc.indexOf('<',start);
                String expected="</"+name+">";
                if(closing<0||!doc.regionMatches(true,closing,expected,0,expected.length()))return false;
                start=closing+expected.length();
            }
            if(name.equals("img")&&src.equals(attrs.get("src"))){
                if(found||!dimensions(attrs.get("width"))||!dimensions(attrs.get("height"))||
                    attrs.containsKey("hidden")||attrs.containsKey("srcset")||attrs.containsKey("crossorigin")||
                    attrs.containsKey("referrerpolicy")||attrs.containsKey("usemap")||attrs.containsKey("ismap"))return false;
                found=true;
            }
        }
        return found;
    }
    private static boolean dimensions(String value){
        return value!=null&&value.matches("[0-9]{1,4}")&&Integer.parseInt(value)>=4;
    }
    private static final java.util.Set<String> TAGS=new java.util.HashSet<>(java.util.Arrays.asList(
        "html","head","body","meta","title","style","main","header","article","section","footer",
        "div","span","a","h1","h2","h3","h4","p","figure","figcaption","img","br","hr","b","i",
        "em","strong","code","pre","ul","ol","li","nav"));
    private static final java.util.regex.Pattern ATTRIBUTE=java.util.regex.Pattern.compile(
        "[ \\t\\r\\n\\f]++([A-Za-z][\\w:-]*+)[ \\t\\r\\n\\f]*+=[ \\t\\r\\n\\f]*+(?:\"([^\"]*+)\"|'([^']*+)')");
}
