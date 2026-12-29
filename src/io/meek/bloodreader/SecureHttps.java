package io.meek.bloodreader;
import java.io.*;
import java.net.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.*;
import java.util.function.LongSupplier;
import java.util.function.BooleanSupplier;
import java.time.*;
import java.time.format.*;
import java.util.zip.GZIPInputStream;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.security.GeneralSecurityException;
import javax.net.ssl.*;

/** Narrow user-initiated HTTPS GET adapter. Documents, opt-in PNG and explicit downloads. No cookies, credentials, proxy or JS. */
public final class SecureHttps {
    public static final int MAX_BODY=64*1024, MAX_HEADER=32768, MAX_URL=4096, MAX_REDIRECTS=3;
    static final int MAX_LINE=4096, MAX_HEADERS=128, TIMEOUT_MS=15000;
    private static final AtomicBoolean ACTIVE=new AtomicBoolean();
    private static final ScheduledThreadPoolExecutor TIMER=new ScheduledThreadPoolExecutor(1,r->{
        Thread t=new Thread(r,"https-deadline"); t.setDaemon(true); return t;
    });
    static { TIMER.setRemoveOnCancelPolicy(true); }
    // Native DNS may ignore interrupts. Keep stale work isolated and bounded, with no queue.
    private static final ThreadPoolExecutor RESOLVERS=new ThreadPoolExecutor(
        0,2,10,TimeUnit.SECONDS,new SynchronousQueue<Runnable>(),r->{
            Thread t=new Thread(r,"https-dns");t.setDaemon(true);return t;
        });
    public static final class Cancellation {
        private boolean cancelled, started;
        private long expires;
        private Socket socket;
        private Future<?> lookup;
        synchronized void watch(Future<?> task)throws IOException{
            check();lookup=task;
        }
        synchronized void unwatch(){lookup=null;}
        synchronized void start() throws IOException { if(started||cancelled)throw bad("cancelled or already used"); started=true;expires=System.nanoTime()+TimeUnit.MILLISECONDS.toNanos(TIMEOUT_MS); }
        public synchronized void cancel(){ cancelled=true; if(lookup!=null)lookup.cancel(true); close(socket); }
        synchronized void check() throws IOException { if(cancelled||(started&&System.nanoTime()-expires>=0))throw bad("cancelled/deadline"); }
        synchronized void attach(Socket s) throws IOException { try{check();}catch(IOException e){close(s);throw e;}socket=s; }
        synchronized void detach(){socket=null;}
    }
    public static final class Page {
        public final URI url;
        public final String contentType, text;
        /** Ephemeral navigation. A false value grants no HTTP cache permission. */
        public final boolean noStore;
        final boolean direct;
        /** Enforcing, report-only or legacy CSP on the chain, or ambiguous HTML policy metadata. */
        public final boolean hasCsp;
        final ResponsePolicy policy;
        private Page(URI u,Response response,boolean direct){
            this.direct=direct;
            url=u;
            contentType=response.contentType;
            text=response.text;
            noStore=response.noStore;
            hasCsp=response.hasCsp;
            policy=response.policy;
        }
    }
    /** Identity capability for one normal-profile lifetime only. Supply a monotonic
     * sleep-aware clock (Android SystemClock::elapsedRealtimeNanos). Never persist. */
    static final class CacheSession implements AutoCloseable {
        private volatile boolean active;
        private final LongSupplier elapsed;
        CacheSession(boolean optedIn,boolean privateMode,LongSupplier elapsedNanos){
            active=optedIn&&!privateMode&&elapsedNanos!=null;
            elapsed=elapsedNanos;
        }
        boolean active(){return active;}
        @Override public void close(){active=false;}
    }

    /** Metadata only. No body storage, implicit replay or header injection. */
    static final class ResponsePolicy {
        private static final long SECOND=1_000_000_000L;
        private static final long MAX_AGE=600*SECOND;
        private static final ResponsePolicy DISABLED=new ResponsePolicy(null,null,null,0,0,0,null,null,0,0);
        private final CacheSession owner;
        private final String exactUrl,etag,media,coding;
        private final long receivedNanos,initialAgeNanos,lifetimeNanos,dateMillis,budgetNanos;
        private ResponsePolicy(CacheSession owner,String url,String etag,long received,long age,long life,
                               String media,String coding,long date,long budget){
            this.media=media;this.coding=coding;dateMillis=date;budgetNanos=budget;
            this.owner=owner;exactUrl=url;this.etag=etag;
            receivedNanos=received;initialAgeNanos=age;lifetimeNanos=life;
        }
        private long age(CacheSession session,URI candidate,long nowNanos){
            if(owner==null||owner!=session||!owner.active||candidate==null||
               nowNanos<receivedNanos||!exactUrl.equals(candidate.toString()))return -1;
            long residence=nowNanos-receivedNanos;
            if(residence<0||residence>=budgetNanos)return -1;
            return initialAgeNanos+residence;
        }
        boolean reusableFor(CacheSession session,URI candidate,long nowNanos){
            long current=age(session,candidate,nowNanos);
            return current>=0&&current<lifetimeNanos;
        }
        String revalidationTag(CacheSession session,URI candidate,long nowNanos){
            return age(session,candidate,nowNanos)>=lifetimeNanos?etag:null;
        }
    }

    /** Per-response bounded allowlist. The parser still enforces no-store independently.
     * Unknown directives, quoted arguments and ambiguous validators disable eligibility. */
    static final class CacheProbe {
        private static final DateTimeFormatter DATE=DateTimeFormatter
            .ofPattern("EEE, dd MMM uuuu HH:mm:ss 'GMT'",Locale.US)
            .withResolverStyle(ResolverStyle.STRICT);
        private final CacheSession session;
        private final String url;
        private final long requestNanos;
        private int ccBytes,maxAge=-1,age=-1;
        private boolean blocked,isPublic,mustRevalidate,used,connectionSeen;
        private String date,tag,media,coding="identity";
        private ResponsePolicy previous;

        private CacheProbe(CacheSession session,String url){
            this.session=session;this.url=url;requestNanos=session.elapsed.getAsLong();
        }
        static CacheProbe start(CacheSession session,URI url,int hop){
            if(session==null||!session.active||hop!=0||url==null||url.getRawQuery()!=null)return null;
            try{
                String canonical=url.toString();
                if(!RouteGate.absolute(canonical).toASCIIString().equals(canonical))return null;
                return new CacheProbe(session,canonical);
            }catch(IOException|RuntimeException unavailable){return null;}
        }
        private static int seconds(String value){
            if(value.isEmpty()||value.length()>5)return -1;
            int result=0;
            for(int i=0;i<value.length();i++){
                char c=value.charAt(i);
                if(c<'0'||c>'9')return -1;
                result=10*result+c-'0';
            }
            return result;
        }
        private void control(String value){
            ccBytes+=value.length();
            if(ccBytes>1024){blocked=true;return;}
            // Only unquoted public, max-age=N and must-revalidate are recognized.
            // The first non-allowlisted item rejects the entire field and all later fields.
            for(String raw:value.split(",",-1)){
                String item=raw.trim().toLowerCase(Locale.ROOT);
                if(item.equals("public")&&!isPublic)isPublic=true;
                else if(item.equals("must-revalidate")&&!mustRevalidate)mustRevalidate=true;
                else if(item.startsWith("max-age=")&&maxAge<0){
                    maxAge=seconds(item.substring(8));
                    if(maxAge<0){blocked=true;return;}
                }else{blocked=true;return;}
            }
        }
        void header(String name,String value){
            if(blocked)return;
            // No nominated hop-by-hop metadata or ambiguous intermediary aliases on 200 or 304.
            if(name.equals("connection")){
                if(connectionSeen||!"close".equalsIgnoreCase(value))blocked=true;
                connectionSeen=true;return;
            }
            if(name.indexOf('_')>=0||name.startsWith("content-security-policy")||
               name.startsWith("x-content-security-policy")||name.startsWith("x-webkit-csp")){
                blocked=true;return;
            }
            if(previous!=null){
                // 304 metadata allowlist. Unrecognized representation or policy fields require a full GET.
                switch(name){
                    case "etag":case "date":case "age":case "cache-control":
                    case "content-type":case "content-encoding":break;
                    default:blocked=true;return;
                }
            }
            switch(name){
                case "content-type":media=value;break;
                case "content-encoding":coding=value.toLowerCase(Locale.ROOT);break;
                case "cache-control":control(value);break;
                case "date":
                    if(date!=null||value.length()!=29)blocked=true;
                    else date=value;
                    break;
                case "age":
                    if(age>=0||(age=seconds(value))<0)blocked=true;
                    break;
                case "etag":
                    if(tag!=null||value.length()>98||!value.matches("\"[a-zA-Z0-9._~-]{1,96}\""))blocked=true;
                    else tag=value;
                    break;
                case "vary":case "set-cookie":case "set-cookie2":case "www-authenticate":
                case "proxy-authenticate":case "authentication-info":case "proxy-authentication-info":
                case "proxy-authorization":case "proxy-connection":case "keep-alive":case "upgrade":case "te":
                case "trailer":case "authorization":case "cookie":case "pragma":case "expires":case "content-range":
                case "content-location":case "clear-site-data":case "location":case "content-disposition":
                    blocked=true;break;
                default:break;
            }
        }
        ResponsePolicy finish(boolean noStore,boolean framed,long receivedMillis){
            if(noStore||blocked||!framed||!session.active||!isPublic||maxAge<0||date==null)
                return ResponsePolicy.DISABLED;
            try{
                long received=session.elapsed.getAsLong();
                long delay=received-requestNanos;
                long sentMillis=LocalDateTime.parse(date,DATE).toInstant(ZoneOffset.UTC).toEpochMilli();
                if(requestNanos<0||received<requestNanos||delay>TIMEOUT_MS*1_000_000L||sentMillis<0||receivedMillis<sentMillis||
                   receivedMillis-sentMillis>=600_000L)return ResponsePolicy.DISABLED;
                // RFC 9111 section 4.2.3. The Date is whole seconds. Include the full
                // monotonic request delay and reject implausible timestamps outright.
                long apparent=(receivedMillis-sentMillis)*1_000_000L;
                long fromAge=Math.max(age,0)*ResponsePolicy.SECOND+delay;
                long initial=Math.max(apparent,fromAge);
                if(initial>=ResponsePolicy.MAX_AGE)return ResponsePolicy.DISABLED;
                long budget=ResponsePolicy.MAX_AGE-initial;
                if(previous!=null){
                    long elapsed=received-previous.receivedNanos;
                    if(elapsed<0||elapsed>=previous.budgetNanos||sentMillis<=previous.dateMillis||
                       tag==null||!tag.equals(previous.etag)||media==null||!media.equals(previous.media)||
                       !coding.equals(previous.coding))return ResponsePolicy.DISABLED;
                    // A new 304 freshness window can never extend the original validator's lifetime.
                    budget=Math.min(budget,previous.budgetNanos-elapsed);
                }
                return new ResponsePolicy(session,url,tag,received,initial,
                    Math.min(maxAge,300)*ResponsePolicy.SECOND,media,coding,sentMillis,budget);
            }catch(RuntimeException unavailable){return ResponsePolicy.DISABLED;}
        }
    }
    static IOException bad(String msg){ return new IOException(msg); }
    static void close(Socket s){if(s!=null)try{s.close();}catch(IOException ignored){}}
    /** Strict ASCII DNS hostname, no IP literal/legacy numeric aliases/userinfo/fragment. */
    public static URI validate(String raw) throws IOException {
        if(raw==null || raw.length()==0 || raw.length()>MAX_URL) throw bad("URL size");
        for(int i=0;i<raw.length();i++){
            char c=raw.charAt(i);
            if(c<=32||c>=127||c=='\\')throw bad("URL character");
        }
        String lower=raw.toLowerCase(Locale.ROOT);
        if(lower.contains("%00")||lower.contains("%0a")||lower.contains("%0d"))throw bad("URL control escape");
        URI u;
        try{u=new URI(raw);}catch(URISyntaxException e){throw bad("URL syntax");}
        if(!"https".equalsIgnoreCase(u.getScheme())||u.isOpaque()||u.getRawUserInfo()!=null||u.getRawFragment()!=null||
           u.getHost()==null || (u.getPort()!=-1 && u.getPort()!=443))throw bad("HTTPS DNS host and port 443 required");
        String h=u.getHost().toLowerCase(Locale.ROOT);
        if(h.length()>253||h.endsWith(".")||h.indexOf('.')<0)throw bad("hostname");
        String[] labels=h.split("\\.",-1);
        for(String l:labels)if(!l.matches("[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?"))throw bad("hostname label");
        if(!labels[labels.length-1].matches("[a-z][a-z0-9-]*"))throw bad("numeric hostname");
        if(labels[labels.length-1].equals("local")||labels[labels.length-1].equals("localhost")||labels[labels.length-1].equals("internal"))
            throw bad("local suffix");
        // Exact authority spelling excludes malformed/empty explicit ports.
        String a=u.getRawAuthority().toLowerCase(Locale.ROOT);
        if(!a.equals(h)&&!a.equals(h+":443"))throw bad("authority");
        return canonicalPath(u);
    }
    // WHATWG special URLs treat percent-encoded "." as a dot in whole dot segments.
    // Keep escaped slashes, empty segments and the original query byte-for-byte.
    private static URI canonicalPath(URI u)throws IOException {
        String path=u.getRawPath();
        if(path.isEmpty()||path.indexOf('.')<0&&path.indexOf('%')<0)return u;
        String[] parts=path.substring(1).split("/",-1);
        List<String> kept=new ArrayList<>();
        boolean changed=false;
        for(int i=0;i<parts.length;i++){
            String p=parts[i].replace("%2e",".").replace("%2E",".");
            if(".".equals(p)||"..".equals(p)){
                changed=true;
                if("..".equals(p)&&!kept.isEmpty())kept.remove(kept.size()-1);
                if(i==parts.length-1)kept.add("");
            }else kept.add(parts[i]);
        }
        if(!changed)return u;
        StringBuilder target=new StringBuilder(u.getScheme()).append("://").append(u.getRawAuthority());
        for(String p:kept)target.append('/').append(p);
        if(u.getRawQuery()!=null)target.append('?').append(u.getRawQuery());
        try{return new URI(target.toString());}catch(URISyntaxException e){throw bad("URL syntax");}
    }
    public static URI searchUrl(String query) throws IOException {
        if(query==null || query.trim().isEmpty()||query.length()>300)throw bad("search query size");
        for(int i=0;i<query.length();i++)if(Character.isISOControl(query.charAt(i)))throw bad("search control");
        return validate("https://html.duckduckgo.com/html/?q="+URLEncoder.encode(query,"UTF-8"));
    }
    /** Conservative IPv4 global policy; no IPv6 transitional/ULA/mapped/NAT64. */
    static boolean isPublic(InetAddress address) {
        if(address==null)return false;
        byte[] b=address.getAddress();
        int a=b[0]&255,c=b[1]&255,d=b[2]&255;
        if(b.length==4){
            if((a==168&&c==63&&d==129&&(b[3]&255)==16)||a==0||a==10||a==127||a>=224|| (a==100&&c>=64&&c<=127)||
              (a==169&&c==254)||(a==172&&c>=16&&c<=31)||(a==192&&c==168)||
              (a==192&&c==0&&(d==0||d==2))||(a==192&&c==88&&d==99)||
              (a==198&&(c==18||c==19))||(a==198&&c==51&&d==100)||(a==203&&c==0&&d==113))return false;
            return true;
        }
        if(b.length!=16 || !(address instanceof Inet6Address) || ((Inet6Address)address).getScopeId()!=0) return false;
        if((a&0xe0)!=0x20) return false; // allow only global unicast 2000::/3
        if(a==0x20&&c==0x01&&((d<2)||(d==0x0d&&(b[3]&255)==0xb8)))return false; // special 2001::/23, documentation
        if(a==0x20&&c==0x02)return false; // 6to4
        if(a==0x3f&&c==0xff)return false; // documentation conservative
        return true;
    }
    static InetAddress[] validated(InetAddress[] addresses) throws IOException {
        if(addresses==null||addresses.length==0||addresses.length>16)throw bad("DNS answer count");
        for(InetAddress a:addresses)if(!isPublic(a))throw bad("nonpublic DNS answer");
        return addresses;
    }
    // URI.resolve historically drops the last path segment for a query-only reference.
    static URI resolveReference(URI base, String raw) throws URISyntaxException {
        if (raw.startsWith("?")) {
            String path=base.getRawPath();
            return new URI(base.getScheme()+"://"+base.getRawAuthority()+
                           (path.isEmpty()?"/":path)+raw);
        }
        return base.resolve(new URI(raw));
    }
    // A redirected query may contain a server-provided token that the user never reviewed.
    // Retain the restriction through later query-free hops of this navigation.
    static boolean carryPrivacy(boolean noStore,URI approvedTarget) {
        return noStore || approvedTarget.getRawQuery()!=null;
    }
    static URI redirect(URI origin,String location) throws IOException {
        try{
            URI target=validate(resolveReference(origin,location).toASCIIString());
            if(!origin.getHost().equalsIgnoreCase(target.getHost()))throw bad("cross-origin redirect requires new user navigation");
            return target;
        }
        catch(IllegalArgumentException|URISyntaxException e){throw bad("redirect syntax");}
    }
    /** Resolve a visible link only after a real user click. No network. Reapply Blood route policy. */
    public static URI resolveUserLink(URI origin,String href) throws IOException {
        validate(origin.toASCIIString());
        if(href==null||href.isEmpty()||href.length()>MAX_URL)throw bad("link size");
        for(int i=0;i<href.length();i++)if(href.charAt(i)<=32||href.charAt(i)>=127||href.charAt(i)=='\\')throw bad("link character");
        URI target;
        try{target=validate(resolveReference(origin,href).toASCIIString());}
        catch(IllegalArgumentException|URISyntaxException e){throw bad("link syntax");}
        // DuckDuckGo no-JS visible result wrappers only; decode target once; never follow redirects automatically.
        if(origin.getHost().equalsIgnoreCase("html.duckduckgo.com") &&
           (target.getHost().equalsIgnoreCase("duckduckgo.com") || target.getHost().equalsIgnoreCase("html.duckduckgo.com")) && "/l/".equals(target.getRawPath())){
            String query=target.getRawQuery(), destination=null;
            if(query==null)throw bad("missing result target");
            try{
                for(String f:query.split("&",-1)){
                    int eq=f.indexOf('=');
                    if(eq<0)continue;
                    String k=URLDecoder.decode(f.substring(0,eq),"UTF-8");
                    if(k.equals("uddg")){
                        if(destination!=null)throw bad("duplicate result target");
                        destination=URLDecoder.decode(f.substring(eq+1),"UTF-8");
                    }
                }
            }catch(IllegalArgumentException e){throw bad("result URL encoding");}
            if(destination==null)throw bad("missing result target");
            return validate(destination);
        }
        return target;
    }
    /** Explicit user action. Run off UI thread. OS DNS can block after deadline; no socket then opened. */
    interface Approval {
        URI initial(String raw) throws IOException;
        URI redirect(URI previous,String rawLocation,int hop) throws IOException;
    }
    // Never re-resolve on fallback, and never retry a failed handshake or an HTTP write.
    // Do not let the first unreachable IPv6 address consume the whole navigation budget.
    static Socket connect(InetAddress[] answers,Cancellation cancel) throws IOException {
        InetAddress[] ips=validated(answers);
        int attempts=Math.min(ips.length,4);
        int otherFamily=-1;
        for(int i=1;i<ips.length;i++){
            if(ips[i].getClass()!=ips[0].getClass()){otherFamily=i;break;}
        }
        for(int i=0;i<attempts;i++){
            int index=(i==1&&otherFamily>1)?otherFamily:(i==otherFamily&&i>1?1:i);
            InetAddress destination=ips[index];
            cancel.check();
            Socket raw=new Socket(Proxy.NO_PROXY);
            cancel.attach(raw);
            try {
                raw.connect(new InetSocketAddress(destination,443),i+1<attempts?2500:TIMEOUT_MS);
            } catch(IOException e) {
                close(raw);cancel.detach();cancel.check();
                if(i+1==attempts)throw e;
                continue;
            }
            try {
                cancel.check();
                raw.setSoTimeout(TIMEOUT_MS);
                if(!destination.equals(raw.getInetAddress()))throw bad("peer mismatch");
                return raw;
            } catch(IOException e) {close(raw);cancel.detach();throw e;}
        }
        throw bad("DNS answer count");
    }
    static void startTls(SSLSocket tls,String host)throws IOException{
        SSLParameters cfg=tls.getSSLParameters();
        cfg.setEndpointIdentificationAlgorithm("HTTPS");
        cfg.setServerNames(Collections.singletonList(new SNIHostName(host)));
        tls.setSSLParameters(cfg);
        List<String> protocols=new ArrayList<>();
        for(String protocol:tls.getSupportedProtocols())if(protocol.equals("TLSv1.2")||protocol.equals("TLSv1.3"))protocols.add(protocol);
        if(protocols.isEmpty())throw bad("TLS 1.2/1.3 unavailable");
        tls.setEnabledProtocols(protocols.toArray(new String[0]));
        tls.startHandshake(); // platform default trust + endpoint verification, no bypass
    }
    static InetAddress[] resolve(String host,Cancellation cancel)throws IOException{
        FutureTask<InetAddress[]> task=new FutureTask<>(()->InetAddress.getAllByName(host));
        cancel.watch(task);
        try{
            RESOLVERS.execute(task);
            return task.get(TIMEOUT_MS,TimeUnit.MILLISECONDS);
        }catch(InterruptedException e){
            Thread.currentThread().interrupt();throw bad("cancelled");
        }catch(TimeoutException|CancellationException e){
            throw bad("cancelled/deadline");
        }catch(ExecutionException e){
            if(e.getCause() instanceof IOException)throw (IOException)e.getCause();
            throw bad("DNS failure");
        }catch(RejectedExecutionException e){
            throw bad("DNS busy");
        }finally{cancel.unwatch();task.cancel(true);}
    }
    static Page fetch(String url,Cancellation cancel,Approval approval) throws IOException {
        return fetch(url,cancel,approval,null);
    }
    static Page fetch(String url,Cancellation cancel,Approval approval,CacheSession session) throws IOException {
        if(approval==null)throw bad("explicit route approval required");
        URI current=validate(approval.initial(url).toASCIIString());
        return transfer(cancel,context->{
            URI target=current;
            boolean inheritedNoStore=false,inheritedCsp=false;
            for(int hop=0;hop<=MAX_REDIRECTS;hop++){
                final boolean ephemeral=inheritedNoStore,csp=inheritedCsp;
                final CacheProbe probe=CacheProbe.start(session,target,hop);
                Response r=exchange(context,target,cancel,false,in->parse(in,ephemeral,csp,
                    probe,System::currentTimeMillis));
                if(r.location==null)return new Page(target,r,hop==0);
                if(hop==MAX_REDIRECTS)throw bad("redirect limit");
                URI transportTarget=redirect(target,r.location);
                URI approvedTarget=approval.redirect(target,r.location,hop+1);
                if(!transportTarget.toASCIIString().equals(approvedTarget.toASCIIString()))throw bad("route-policy disagreement");
                inheritedNoStore=carryPrivacy(r.noStore,approvedTarget);
                inheritedCsp=r.hasCsp;
                target=transportTarget;
            }
            throw bad("redirect limit");
        });
    }

    /** One stale policy and one request. Only explicit document mode may take a 200 body. */
    static final class Conditional {
        private final CacheSession session;
        private final URI target;
        private final CacheProbe probe;
        private final BooleanSupplier current;
        private boolean requested,read;
        private ResponsePolicy validated;
        private Page replacement;
        private final ResponsePolicy stale;
        Conditional(CacheSession session,URI target,ResponsePolicy stale,BooleanSupplier current)throws IOException{
            this.session=session;this.target=target;this.current=current;
            probe=CacheProbe.start(session,target,0);
            if(probe==null||stale==null||current==null)throw bad("conditional unavailable");
            this.stale=stale;
            requireStale();
        }
        private String requireStale()throws IOException{
            if(!current.getAsBoolean())throw bad("conditional expired");
            String tag=stale.revalidationTag(session,target,session.elapsed.getAsLong());
            if(tag==null)throw bad("missing stale validator");
            return tag;
        }
        byte[] request()throws IOException{
            if(requested||read)throw bad("conditional already issued");
            String tag=requireStale();
            requested=true;
            String original=new String(SecureHttps.request(target,false),StandardCharsets.US_ASCII);
            return (original.substring(0,original.length()-2)+"If-None-Match: "+tag+"\r\n\r\n")
                .getBytes(StandardCharsets.US_ASCII);
        }
        ResponsePolicy receive(InputStream input,LongSupplier wallMillis)throws IOException{
            return receive(input,wallMillis,false);
        }
        ResponsePolicy receiveDocument(InputStream input,LongSupplier wallMillis)throws IOException{
            return receive(input,wallMillis,true);
        }
        private ResponsePolicy receive(InputStream input,LongSupplier wallMillis,boolean document)throws IOException{
            if(!requested||read)throw bad("unsolicited validation");
            read=true;
            requireStale();
            Framing f=new Framing(input);
            Headers headers=new Headers(f,probe,false,stale);
            if(document&&headers.code==200){
                if(headers.fields.containsKey("location"))throw bad("conditional redirect refused");
                Page page=readBody(f,headers,false,false,probe,wallMillis).page(target);
                if(f.in.read()!=-1)throw bad("trailing conditional bytes");
                requireStale();
                replacement=page;
                return page.policy;
            }
            if(headers.code!=304||headers.noStore||headers.hasCsp||probe.blocked||f.in.read()!=-1)
                throw bad("conditional response rejected");
            ResponsePolicy next=probe.finish(false,true,wallMillis.getAsLong());
            requireStale();
            if(!next.reusableFor(session,target,session.elapsed.getAsLong()))throw bad("stale validation");
            validated=next;
            return next;
        }
        Page replacement(ResponsePolicy result){
            return replacement!=null&&replacement.policy==result?replacement:null;
        }
        boolean accepted(ResponsePolicy result){return result!=null&&validated==result;}
    }
    static ResponsePolicy validateConditional(Conditional c,Cancellation cancel)throws IOException{
        return transfer(cancel,context->exchange(context,c.target,cancel,c::request,
            input->c.receive(input,System::currentTimeMillis)));
    }
    static ResponsePolicy validateDocument(Conditional c,Cancellation cancel)throws IOException{
        return transfer(cancel,context->exchange(context,c.target,cancel,c::request,
            input->c.receiveDocument(input,System::currentTimeMillis)));
    }
    static byte[] fetchPng(RouteGate.Approved approved,Cancellation cancel)throws IOException{
        URI target=ImageRequest.checked(approved);
        return transfer(cancel,context->exchange(context,target,cancel,true,SecureHttps::parsePng));
    }
    private interface Transfer<T>{T run(SSLContext context)throws IOException;}
    private interface Reader<T>{T read(InputStream input)throws IOException;}
    private static <T> T transfer(Cancellation cancel,Transfer<T> operation)throws IOException{
        if(cancel==null)throw bad("missing cancellation");
        if(!ACTIVE.compareAndSet(false,true))throw bad("another fetch active");
        ScheduledFuture<?> deadline=null;
        try{
            cancel.start();
            deadline=TIMER.schedule(cancel::cancel,TIMEOUT_MS,TimeUnit.MILLISECONDS);
            SSLContext context;
            try{context=SSLContext.getInstance("TLS");context.init(new KeyManager[0],null,null);}
            catch(GeneralSecurityException e){throw bad("platform TLS unavailable");}
            T result=operation.run(context);
            cancel.check();
            return result;
        }finally{if(deadline!=null)deadline.cancel(false);ACTIVE.set(false);}
    }
    static byte[] request(URI target,boolean png)throws IOException{
        if(png)target=ImageRequest.checked(new RouteGate.Approved(target));
        String path=target.getRawPath();
        if(path==null||path.isEmpty())path="/";
        if(target.getRawQuery()!=null)path+="?"+target.getRawQuery();
        String accept=png?"image/png\r\nAccept-Encoding: identity":"text/html, text/plain;q=0.9\r\nAccept-Encoding: gzip, identity";
        String wire="GET "+path+" HTTP/1.1\r\nHost: "+target.getHost().toLowerCase(Locale.ROOT)+
                    "\r\nAccept: "+accept+"\r\nUser-Agent: BloodBrowser/0.8 (Android)\r\nConnection: close\r\n\r\n";
        return wire.getBytes(StandardCharsets.US_ASCII);
    }
    private static <T> T exchange(SSLContext context,URI target,Cancellation cancel,boolean png,Reader<T> reader)throws IOException{
        return exchange(context,target,cancel,request(target,png),reader);
    }
    static DownloadTransfer.Receipt download(DownloadTransfer.Attempt a)throws IOException{
        return transfer(a.cancel,context->exchange(context,a.target,a.cancel,a.request(),a::receive));
    }
    // Dedicated credential-capable one-shot path. No cache delegate or redirect loop.
    static void firstParty(FirstPartyTransport request)throws IOException{
        Cancellation cancel=request.cancellation;
        transfer(cancel,context->exchange(context,request.target.url,cancel,request::write,input->{
            request.receive(input);return Boolean.TRUE;
        }));
    }
    private interface Write { void send(OutputStream output)throws IOException; }
    private interface WireRequest { byte[] encode()throws IOException; }
    private static <T> T exchange(SSLContext context,URI target,Cancellation cancel,byte[] bytes,Reader<T> reader)throws IOException{
        return exchange(context,target,cancel,()->bytes,reader);
    }
    private static <T> T exchange(SSLContext context,URI target,Cancellation cancel,WireRequest request,Reader<T> reader)throws IOException{
        return exchange(context,target,cancel,out->{
            byte[] bytes=request.encode();
            cancel.check();
            out.write(bytes);out.flush();
        },reader);
    }
    private static <T> T exchange(SSLContext context,URI target,Cancellation cancel,Write writer,Reader<T> reader)throws IOException{
        cancel.check();
        String host=target.getHost().toLowerCase(Locale.ROOT);
        Socket raw=connect(resolve(host,cancel),cancel);
        try{
            InetAddress peer=raw.getInetAddress();
            SSLSocket tls=(SSLSocket)context.getSocketFactory().createSocket(raw,host,443,true);
            try{
                // Keep raw socket tracked so cancellation does not wait for TLS close-notify.
                cancel.check();
                startTls(tls,host);
                if(!peer.equals(tls.getInetAddress()))throw bad("TLS peer mismatch");
                cancel.check();
                writer.send(tls.getOutputStream()); // recheck ownership after DNS and TLS
                T result=reader.read(tls.getInputStream());
                cancel.check();
                return result;
            }finally{close(tls);}
        }finally{close(raw);cancel.detach();}
    }
    static final class Response {
        final String location,contentType,text;
        final boolean noStore,hasCsp;
        final ResponsePolicy policy;
        Response(String l,String c,String t,boolean sensitive,boolean csp,ResponsePolicy policy){
            location=l;contentType=c;text=t;noStore=sensitive;hasCsp=csp;this.policy=policy;
        }
        Page page(URI current){
            if(location!=null)throw new IllegalStateException("Uncommitted redirect");
            return new Page(current,this,false);
        }
    }
    static final class Framing {
        final InputStream in; int metadata=0;
        final byte[] buf=new byte[8192];
        Framing(InputStream in){this.in=new BufferedInputStream(in,8192);}
        String line() throws IOException {
            ByteArrayOutputStream b=new ByteArrayOutputStream();
            while(true){
                int c=in.read();
                if(c<0)throw bad("truncated line");
                if(++metadata>MAX_HEADER)throw bad("framing metadata cap");
                if(c==13){
                    if(in.read()!=10)throw bad("CRLF required");
                    if(++metadata>MAX_HEADER)throw bad("framing metadata cap");
                    return new String(b.toByteArray(),StandardCharsets.US_ASCII);
                }
                if(c!=9&&(c<32||c>126))throw bad("line character");
                if(b.size()>=MAX_LINE)throw bad("line cap");b.write(c);
            }
        }
        void exact(ByteArrayOutputStream out,int n)throws IOException {
            if(n<0||n>MAX_BODY-out.size())throw bad("body cap");
            while(n>0){int got=in.read(buf,0,Math.min(buf.length,n));if(got<=0)throw bad("truncated body");out.write(buf,0,got);n-=got;}
        }
    }
    private static boolean token(char c){
        return c>='A'&&c<='Z'||c>='a'&&c<='z'||c>='0'&&c<='9'||
               "!#$%&'*+.^_`|~-".indexOf(c)>=0;
    }
    private static int ows(String field,int i){
        while(i<field.length()&&(field.charAt(i)==' '||field.charAt(i)=='\t'))i++;
        return i;
    }
    /** RFC 9111 section 5.2. Scan each field as a bounded list, never split quoted commas.
     * Framing has already rejected control bytes other than horizontal tab. Treat malformed
     * directives as ephemeral rather than guessing whether a hidden no-store was intended. */
    private static boolean requiresNoStore(String field){
        int n=field.length(),i=0;
        while((i=ows(field,i))<n){
            if(field.charAt(i)==','){i++;continue;}
            int begin=i;
            while(i<n&&token(field.charAt(i)))i++;
            if(i==begin)return true;
            if(i-begin==8&&field.regionMatches(true,begin,"no-store",0,8))return true;
            i=ows(field,i);
            if(i<n&&field.charAt(i)=='='){
                i=ows(field,i+1);
                if(i==n)return true;
                if(field.charAt(i)=='"'){
                    i++;
                    boolean closed=false;
                    while(i<n){
                        char c=field.charAt(i++);
                        if(c=='"'){closed=true;break;}
                        if(c=='\\'){
                            if(i==n)return true;
                            i++;
                        }
                    }
                    if(!closed)return true;
                }else{
                    int value=i;
                    while(i<n&&token(field.charAt(i)))i++;
                    if(i==value)return true;
                }
                i=ows(field,i);
            }
            if(i<n&&field.charAt(i)!=',')return true;
            if(i<n)i++;
        }
        return false;
    }
    static Response parse(InputStream input) throws IOException {
        return parse(input,false);
    }
    static Response parse(InputStream input,boolean inheritedNoStore) throws IOException {
        return parse(input,inheritedNoStore,null,System::currentTimeMillis);
    }
    static Response parse(InputStream input,boolean inheritedNoStore,CacheProbe probe,LongSupplier wallMillis) throws IOException {
        return parse(input,inheritedNoStore,false,probe,wallMillis);
    }
    static Response parse(InputStream input,boolean inheritedNoStore,boolean inheritedCsp,CacheProbe probe,LongSupplier wallMillis)throws IOException{
        if(probe!=null){
            if(probe.used)probe=null;
            else probe.used=true;
        }
        Framing f=new Framing(input);
        Headers headers=new Headers(f,probe);
        return readBody(f,headers,inheritedNoStore,inheritedCsp,probe,wallMillis);
    }
    private static Response readBody(Framing f,Headers headers,boolean inheritedNoStore,boolean inheritedCsp,
                                     CacheProbe probe,LongSupplier wallMillis)throws IOException{
        int code=headers.code;
        Map<String,String> h=headers.fields;
        boolean noStore=inheritedNoStore||headers.noStore,hasCsp=inheritedCsp||headers.hasCsp;
        String cl=h.get("content-length"),te=h.get("transfer-encoding"),enc=h.get("content-encoding");
        if(cl!=null&&te!=null)throw bad("ambiguous framing");
        boolean gzip="gzip".equalsIgnoreCase(enc);
        if(enc!=null&&!gzip&&!"identity".equalsIgnoreCase(enc))throw bad("unsupported content encoding");
        if(code==301||code==302||code==303||code==307||code==308){
            String loc=h.get("location"); if(loc==null||loc.isEmpty()||loc.length()>MAX_URL)throw bad("redirect location");
            return new Response(loc,null,null,noStore,hasCsp,ResponsePolicy.DISABLED);
        }
        if(code!=200)throw bad("response code "+code);
        String contentType=h.get("content-type");
        if(contentType==null||!contentType.toLowerCase(Locale.ROOT).matches("(text/html|text/plain)(?:\\s*;\\s*charset\\s*=\\s*(?:utf-8|\"utf-8\"))?"))
            throw bad("unsupported content type");
        ByteArrayOutputStream out=new ByteArrayOutputStream();
        if(cl!=null){
            if(!cl.matches("0|[1-9][0-9]{0,6}"))throw bad("content length");
            f.exact(out,Integer.parseInt(cl));
        }else if(te!=null){
            if(!"chunked".equalsIgnoreCase(te))throw bad("transfer encoding");
            while(true){
                String size=f.line();if(!size.matches("[0-9a-fA-F]{1,6}"))throw bad("chunk size");
                int n=Integer.parseInt(size,16);
                if(n==0){if(!f.line().isEmpty())throw bad("trailers unsupported");break;}
                f.exact(out,n);
                if(f.in.read()!=13||f.in.read()!=10)throw bad("chunk delimiter");
            }
        }else{
            byte[] buf=f.buf;int n;
            while((n=f.in.read(buf))!=-1){if(n==0)throw bad("stalled body");if(n>MAX_BODY-out.size())throw bad("body cap");out.write(buf,0,n);}
        }
        byte[] decoded=out.toByteArray();
        if(gzip){
            // Bound encoded bytes above and expanded bytes here, including concatenated members.
            try(GZIPInputStream zip=new GZIPInputStream(new ByteArrayInputStream(decoded),8192)){
                out.reset();int n;
                while((n=zip.read(f.buf))!=-1){
                    if(n==0)throw bad("stalled gzip");
                    if(n>MAX_BODY-out.size())throw bad("body cap");
                    out.write(f.buf,0,n);
                }
                decoded=out.toByteArray();
            }
        }
        String text;
        try{text=StandardCharsets.UTF_8.newDecoder().onMalformedInput(CodingErrorAction.REPORT).onUnmappableCharacter(CodingErrorAction.REPORT).decode(ByteBuffer.wrap(decoded)).toString();}
        catch(CharacterCodingException e){throw bad("invalid UTF-8");}
        if(!hasCsp&&contentType.regionMatches(true,0,"text/html",0,9))hasCsp=possibleMetaPolicy(text);
        ResponsePolicy policy=probe==null?ResponsePolicy.DISABLED:
            probe.finish(noStore||hasCsp,cl!=null||te!=null,wallMillis.getAsLong());
        return new Response(null,contentType,text,noStore,hasCsp,policy);
    }
    // Conservative refusal only, not proof of a parsed policy. Check after decoding so
    // compressed bodies and entity-encoded attribute values cannot hide a pragma.
    private static boolean possibleMetaPolicy(String text){
        for(int i=0;i<text.length();i++){
            char c=text.charAt(i);
            if(c==0)return true;
            if((c=='h'||c=='H')&&(text.regionMatches(true,i,"http-equiv",0,10)||
               text.regionMatches(true,i,"http_equiv",0,10)))return true;
        }
        return false;
    }
    private static boolean policyHeader(String name){
        String normalized=name.replace('_','-');
        if(normalized.endsWith("-report-only"))normalized=normalized.substring(0,normalized.length()-12);
        return normalized.equals("content-security-policy")||normalized.equals("x-content-security-policy")||
            normalized.equals("x-webkit-csp");
    }
    static byte[] firstPartyBody(InputStream input,FirstPartyTransport capture)throws IOException{
        Framing frame=new Framing(input);
        try{
            Headers h=new Headers(frame,null,false,null,capture);
            String length=h.fields.get("content-length");
            if(h.code!=200||h.noStore||length==null||!length.matches("[1-9][0-9]{0,4}"))
                throw bad("Session response refused");
            Response response=readBody(frame,h,true,false,null,System::currentTimeMillis);
            if(frame.in.read()!=-1)throw bad("Trailing response bytes");
            return NetworkDocument.html(response.contentType,response.text);
        }finally{Arrays.fill(frame.buf,(byte)0);}
    }
    static final class Headers {
        final int code;
        final Map<String,String> fields=new HashMap<>();
        boolean noStore,hasCsp,unsafeImage;
        Headers(Framing f,CacheProbe probe)throws IOException{this(f,probe,false);}
        Headers(Framing f,CacheProbe probe,boolean download)throws IOException{this(f,probe,download,null);}
        Headers(Framing f,CacheProbe probe,boolean download,ResponsePolicy stale)throws IOException{
            this(f,probe,download,stale,null);
        }
        Headers(Framing f,CacheProbe probe,boolean download,ResponsePolicy stale,FirstPartyTransport capture)throws IOException{
            String status=f.line();
            if(!status.matches("HTTP/1\\.[01] [0-9]{3}(?: [ -~]*)?"))throw bad("status line");
            code=Integer.parseInt(status.substring(9,12));
            // Select the 304 allowlist before consuming any headers. A 200 gets its own
            // complete normal policy, with the original request start time and no inherited age.
            if(code==304&&stale!=null)probe.previous=stale;
            for(int i=0;;i++){
                String line=capture==null?f.line():capture.headerLine(f);
                if(line==null){if(i>=MAX_HEADERS)throw bad("header count");continue;}
                if(line.isEmpty())break;
                if(i>=MAX_HEADERS)throw bad("header count");
                int colon=line.indexOf(':');if(colon<1)throw bad("header syntax");
                String name=line.substring(0,colon).toLowerCase(Locale.ROOT);
                if(!name.matches("[!#$%&'*+.^_`|~0-9a-z-]+"))throw bad("header name");
                String value=line.substring(colon+1).trim();
                if(capture!=null)capture.checkHeader(name,value);
                if(download){
                    // A hop-by-hop ETag cannot authorize a later range request. Refuse
                    // connection nominations and ambiguous framing/privacy aliases on every leg.
                    if(name.equals("connection")&&(!"close".equalsIgnoreCase(value)||fields.put(name,value)!=null))
                        throw bad("unsupported download connection");
                    if(name.indexOf('_')>=0||name.equals("proxy-connection")||name.equals("keep-alive")||
                       name.equals("upgrade")||name.equals("te"))throw bad("unsupported download metadata");
                    if(name.equals("etag")||name.equals("content-range")){
                        if(fields.put(name,value)!=null)throw bad("duplicate download validator");
                    }
                    if(name.equals("trailer")||name.equals("set-cookie")||name.equals("set-cookie2")||
                       name.equals("www-authenticate")||name.equals("proxy-authenticate")||
                       name.equals("content-location")||name.equals("authentication-info")||
                       name.equals("proxy-authentication-info")||name.equals("cookie")||
                       name.equals("authorization")||name.equals("proxy-authorization")||
                       (name.equals("cache-control")&&value.toLowerCase(Locale.ROOT).contains("private")))
                        throw bad("unsupported download metadata");
                }
                if(probe!=null)probe.header(name,value);
                if(policyHeader(name))hasCsp=true;
                if(name.equals("content-range")||name.equals("trailer")||name.equals("content-disposition"))unsafeImage=true;
                if("cache-control".equals(name)&&!noStore)noStore=requiresNoStore(value);
                if(Arrays.asList("content-length","transfer-encoding","content-type","content-encoding","location").contains(name)&&fields.put(name,value)!=null)
                    throw bad("duplicate critical header");
            }
        }
    }
    static final int MAX_PNG=12288;
    // Single close-delimited connection with mandatory length and no trailing data.
    // Signature only. Structural validation, dimensions and decoding belong to the isolated renderer.
    static byte[] parsePng(InputStream input)throws IOException{
        Framing f=new Framing(input);
        Headers headers=new Headers(f,null);
        Map<String,String> h=headers.fields;
        String length=h.get("content-length");
        if(headers.code!=200||headers.unsafeImage||h.containsKey("location")||
           h.containsKey("transfer-encoding")||h.containsKey("content-encoding")||
           !"image/png".equalsIgnoreCase(h.get("content-type"))||
           length==null||!length.matches("[1-9][0-9]{0,4}"))throw bad("unsupported PNG response");
        int size=Integer.parseInt(length);
        byte[] signature={(byte)137,80,78,71,13,10,26,10};
        if(size<signature.length||size>MAX_PNG)throw bad("PNG size");
        ByteArrayOutputStream out=new ByteArrayOutputStream(size);
        f.exact(out,size);
        byte[] bytes=out.toByteArray();
        for(int i=0;i<signature.length;i++)if(bytes[i]!=signature[i])throw bad("PNG signature");
        if(f.in.read()!=-1)throw bad("unexpected PNG framing");
        return bytes;
    }
}
