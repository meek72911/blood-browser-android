package io.meek.bloodreader;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.format.*;
import java.util.*;
import java.util.function.LongSupplier;

/** Isolated first-party HTTP state. No script interface, persistent state or transport.
 * One outstanding explicit document transaction per opted-in normal profile. */
final class SessionCookies implements AutoCloseable {
    static final int TOTAL=32, PER_ORIGIN=8, MAX_LINE=1024, MAX_VALUE=512, MAX_HEADER=4096;
    static final long MAX_AGE_MS=3600_000L;
    private static final DateTimeFormatter DATE=DateTimeFormatter
        .ofPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'",Locale.US).withResolverStyle(ResolverStyle.STRICT);

    static final class Profile {private Profile(){}}
    final Profile profile=new Profile();
    static final class Request {
        private final String top,origin,path;
        private boolean issued;
        private int fields;
        private Request(String top,String origin,String path){this.top=top;this.origin=origin;this.path=path;}
    }
    private static final class Cookie {
        final String top,origin,path,name;
        final byte[] value;
        final long wallExpiry,elapsedExpiry;
        Cookie(Request r,String path,String name,byte[] value,long wall,long elapsed){
            this.top=r.top;this.origin=r.origin;this.path=path;this.name=name;this.value=value;
            wallExpiry=wall;elapsedExpiry=elapsed;
        }
        boolean partition(Request r){return top.equals(r.top)&&origin.equals(r.origin);}
        void erase(){Arrays.fill(value,(byte)0);}
    }
    private final LongSupplier wallClock,elapsedClock;
    private long wall=-1,elapsed=-1;
    private final ArrayList<Cookie> jar=new ArrayList<>();
    private Request active;
    private boolean closed;

    SessionCookies(boolean optIn,boolean privateMode,LongSupplier wallMillis,LongSupplier elapsedMillis){
        closed=!optIn||privateMode||wallMillis==null||elapsedMillis==null;
        wallClock=wallMillis;elapsedClock=elapsedMillis;
    }
    private boolean prune(){
        if(closed)return false;
        long w,e;
        try{w=wallClock.getAsLong();e=elapsedClock.getAsLong();}
        catch(RuntimeException failure){close();return false;}
        if(closed||w<=0||e<0||w<wall||e<elapsed||w>Long.MAX_VALUE-MAX_AGE_MS||e>Long.MAX_VALUE-MAX_AGE_MS){
            close();return false;
        }
        wall=w;elapsed=e;
        for(Iterator<Cookie> it=jar.iterator();it.hasNext();){
            Cookie item=it.next();
            if(w>=item.wallExpiry||e>=item.elapsedExpiry){item.erase();it.remove();}
        }
        return true;
    }
    private static boolean pathAllowed(String path){
        if(path.length()>512||!path.startsWith("/")||path.contains("//")||!path.matches("[A-Za-z0-9._~/-]+"))return false;
        for(String part:path.split("/",-1))if(part.equals(".")||part.equals(".."))return false;
        return true;
    }
    private static boolean matches(String request,String path){
        return request.startsWith(path)&&(request.length()==path.length()||path.endsWith("/")||request.charAt(path.length())=='/');
    }
    private static String path(RouteGate.Approved route)throws IOException{
        if(route==null||route.url==null)return null;
        String raw=route.url.toString();
        URI canonical=route.initial(raw);
        if(!raw.equals(canonical.toASCIIString())||canonical.getRawQuery()!=null)return null;
        String path=canonical.getRawPath();
        if(path.isEmpty())return "/";
        return pathAllowed(path)?path:null;
    }

    // Top is the trusted initiating document, never inferred from a redirect or from page data.
    synchronized Request begin(Profile p,RouteGate.Approved top,RouteGate.Approved target,int hop,boolean sensitive){
        if(p!=profile||closed)return null;
        active=null;
        if(hop!=0||sensitive)return null;
        try{
            String path=path(target);
            if(path==null||path(top)==null||!top.origin.equals(target.origin)||!prune())return null;
            active=new Request(top.origin,target.origin,path);
            return active;
        }catch(IOException malformed){return null;}
    }

    /** One-shot Cookie field value, without field name or CRLF. Null means no field.
     * Caller owns and should erase the returned buffer immediately after use. */
    synchronized byte[] headerForNetwork(Request r){
        if(r==null||r!=active||r.issued||!prune()||active!=r)return null;
        r.issued=true;
        List<Cookie> result=new ArrayList<>();
        int size=0;
        for(Cookie item:jar)if(item.partition(r)&&matches(r.path,item.path)){
            size+=(result.isEmpty()?0:2)+item.name.length()+1+item.value.length;
            if(size>MAX_HEADER){active=null;return null;}
            result.add(item);
        }
        if(result.isEmpty())return null;
        result.sort((a,b)->Integer.compare(b.path.length(),a.path.length()));
        byte[] output=new byte[size];
        int offset=0;
        for(Cookie item:result){
            if(offset>0){output[offset++]=';';output[offset++]=' ';}
            for(int i=0;i<item.name.length();i++)output[offset++]=(byte)item.name.charAt(i);
            output[offset++]='=';
            System.arraycopy(item.value,0,output,offset,item.value.length);
            offset+=item.value.length;
        }
        return output;
    }

    /** Supply each raw Set-Cookie field separately, after full transport verification.
     * Refuse redirects, non-200 responses and any inherited or final privacy restriction. */
    synchronized boolean acceptFromNetwork(Request r,int status,boolean sensitive,byte[] field){
        if(r==null||r!=active||!r.issued)return false;
        if(status!=200||sensitive||++r.fields>PER_ORIGIN||!prune()||active!=r){active=null;return false;}
        if(field==null||field.length==0||field.length>MAX_LINE)return false;
        int eq=-1,semi=-1;
        for(int i=0;i<field.length;i++){
            byte b=field[i];
            if(b<32||b>126)return false;
            if(b=='='&&eq<0)eq=i;
            if(b==';'&&semi<0)semi=i;
        }
        if(eq<1||eq>64||semi<=eq||semi-eq-1>MAX_VALUE)return false;
        String name=new String(field,0,eq,StandardCharsets.US_ASCII);
        if(!name.matches("[a-zA-Z0-9._-]+"))return false;
        for(int i=eq+1;i<semi;i++){
            byte b=field[i];
            if(b==' '||b=='"'||b==','||b=='\\')return false;
        }
        String attrs=new String(field,semi+1,field.length-semi-1,StandardCharsets.US_ASCII);
        String[] parts=attrs.split(";",-1);
        if(parts.length>7)return false;
        int slash=r.path.lastIndexOf('/');
        String path=slash==0?"/":r.path.substring(0,slash);
        Set<String> seen=new HashSet<>();
        Long maxAge=null,expires=null;
        for(String raw:parts){
            String attr=raw.trim();
            int sep=attr.indexOf('=');
            String key=(sep<0?attr:attr.substring(0,sep)).toLowerCase(Locale.ROOT);
            String value=sep<0?"":attr.substring(sep+1);
            if(!seen.add(key))return false;
            switch(key){
                case "secure":case "httponly":case "partitioned":
                    if(sep>=0)return false;break;
                case "samesite":
                    if(!value.equalsIgnoreCase("Strict"))return false;break;
                case "path":
                    if(!pathAllowed(value)||!matches(r.path,value))return false;
                    path=value;break;
                case "max-age":
                    if(!value.matches("0|-?[1-9][0-9]{0,9}"))return false;
                    maxAge=Long.parseLong(value)*1000;break;
                case "expires":
                    if(value.length()!=29)return false;
                    try{expires=LocalDateTime.parse(value,DATE).toInstant(ZoneOffset.UTC).toEpochMilli();}
                    catch(DateTimeException malformed){return false;}
                    break;
                default:return false; // includes all Domain attributes
            }
        }
        if(!seen.contains("secure")||!seen.contains("httponly")||!seen.contains("samesite"))return false;
        if(name.regionMatches(true,0,"__Host-",0,7)&&(!seen.contains("path")||!"/".equals(path)))return false;
        long ttl=MAX_AGE_MS;
        if(maxAge!=null)ttl=Math.min(ttl,maxAge);
        else if(expires!=null)ttl=expires<=wall?0:Math.min(ttl,expires-wall);
        int count=0;
        Cookie existing=null;
        for(Cookie item:jar)if(item.partition(r)){
            count++;
            if(item.name.equals(name)){
                if(!item.path.equals(path))return false; // disallow ambiguous same-name paths
                existing=item;
            }
        }
        if(existing!=null){existing.erase();jar.remove(existing);}
        if(ttl<=0)return true;
        if(existing==null&&(count>=PER_ORIGIN||jar.size()>=TOTAL))return false;
        jar.add(new Cookie(r,path,name,Arrays.copyOfRange(field,eq+1,semi),wall+ttl,elapsed+ttl));
        return true;
    }
    // A missing header is legitimate only when the jar actually issued this request.
    synchronized boolean issued(Request r){return !closed&&r!=null&&active==r&&r.issued;}
    synchronized void end(Request r){if(active==r)active=null;}
    synchronized boolean clearOrigin(Profile p,RouteGate.Approved site){
        if(p!=profile||closed)return false;
        try{if(path(site)==null)return false;}catch(IOException malformed){return false;}
        active=null;
        for(Iterator<Cookie> it=jar.iterator();it.hasNext();){
            Cookie item=it.next();
            if(item.top.equals(site.origin)||item.origin.equals(site.origin)){item.erase();it.remove();}
        }
        return true;
    }
    synchronized void clear(){
        active=null;
        for(Cookie item:jar)item.erase();
        jar.clear();
    }
    @Override public synchronized void close(){closed=true;clear();}
}
