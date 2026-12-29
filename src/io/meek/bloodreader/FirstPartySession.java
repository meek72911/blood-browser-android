package io.meek.bloodreader;

import java.io.IOException;
import java.util.Arrays;
import java.util.function.LongSupplier;
import java.util.function.Supplier;
import io.meek.bloodreader.RouteGate.Approved;

/** One foreground profile, tab and origin. No transport or persistent state.
 * The trusted controller supplies a fail-closed atomic boundary, never page data. */
final class FirstPartySession implements AutoCloseable {
    enum Boundary { NORMAL_CACHE_OFF, CACHE_ON, CACHE_TRANSITION, CLEANUP_FAILED, PRIVATE, BACKGROUND, REVOKED }
    enum Source { DIRECT_PUBLIC_DOCUMENT, RELOAD, USER_LINK, VIEW, SEARCH, SUBRESOURCE, RESTORE, REDIRECT, SCRIPT, DOWNLOAD }
    static final class Review {
        final String initiator,target;
        private final Approved route;
        private Review(Approved top,Approved target){
            initiator=top.url.toASCIIString();this.target=target.url.toASCIIString();route=target;
        }
    }
    static final class Request {
        final String target;
        final boolean transientOnly=true,cacheAllowed=false,redirectAllowed=false;
        private final SessionCookies.Request ticket;
        private final Approved route;
        final SecureHttps.Cancellation cancellation=new SecureHttps.Cancellation();
        private boolean issued,claimed;
        private Request(Review review,SessionCookies.Request ticket){
            route=review.route;target=review.target;this.ticket=ticket;
        }
    }
    private final Supplier<Boundary> boundary;
    private final LongSupplier wall,elapsed;
    private Approved top;
    private Object document;
    private Review prompt;
    private Request active;
    private SessionCookies jar;
    private boolean closed;

    private FirstPartySession(Approved top,Object document,Supplier<Boundary> boundary,
                              LongSupplier wall,LongSupplier elapsed){
        this.top=top;this.document=document;this.boundary=boundary;this.wall=wall;this.elapsed=elapsed;
    }
    static FirstPartySession start(Approved top,Object document,Source source,boolean sensitive,
                                  Supplier<Boundary> boundary,LongSupplier wall,LongSupplier elapsed){
        if(source!=Source.DIRECT_PUBLIC_DOCUMENT||sensitive||document==null||!eligible(top)||
           boundary==null||wall==null||elapsed==null)return null;
        FirstPartySession session=new FirstPartySession(top,document,boundary,wall,elapsed);
        return session.live()?session:null;
    }
    private static boolean eligible(Approved route){
        try{
            if(route==null||route.url==null||route.url.getRawQuery()!=null)return false;
            String s=route.url.toString(),p=route.url.getRawPath();
            return route.initial(s).toASCIIString().equals(s)&&p!=null&&p.length()<=512&&
                p.matches("[a-zA-Z0-9._~/-]*")&&!p.contains("//");
        }catch(IOException|RuntimeException denied){return false;}
    }
    private boolean live(){
        if(closed)return false;
        try{if(boundary.get()==Boundary.NORMAL_CACHE_OFF&&!closed)return true;}
        catch(RuntimeException unavailable){/* Revoked. */}
        close();return false;
    }
    /** Reserve the anonymous-cache exclusion from prompt through opt-out, even with an empty jar. */
    synchronized boolean excludesCache(){return !closed&&(prompt!=null||jar!=null);}
    synchronized Review review(Object current,Source action,Approved target,boolean sensitive){
        if(!live()||current!=document||prompt!=null||active!=null||sensitive||!eligible(target)||
           !top.origin.equals(target.origin))return null;
        if(action!=Source.USER_LINK&&(action!=Source.RELOAD||!top.url.equals(target.url)))return null;
        return prompt=new Review(top,target);
    }
    synchronized Request confirm(Review review,Object current,boolean grant){
        if(!live()||review==null||prompt!=review)return null;
        prompt=null;
        if(!grant||current!=document)return null;
        if(jar==null)jar=new SessionCookies(true,false,wall,elapsed);
        SessionCookies.Request ticket=jar.begin(jar.profile,top,review.route,0,false);
        if(ticket==null||!live()){close();return null;}
        return active=new Request(review,ticket);
    }
    synchronized boolean claim(Request request,Object current,Approved target){
        if(!live()||request==null||request!=active||request.claimed||request.issued||
           current!=document||!eligible(target)||!request.target.equals(target.url.toASCIIString()))return false;
        request.claimed=true;return true;
    }
    synchronized boolean current(Request request,Object initiator){
        return live()&&request!=null&&active==request&&initiator==document&&request.claimed;
    }
    synchronized boolean published(Object next){return live()&&document==next;}
    synchronized void abort(Request request){
        if(request!=null&&active==request)close();
    }
    /** One field for the exact reviewed target only. Null means an empty jar.
     * The future transport must wipe the returned buffer immediately after one use. */
    synchronized byte[] issue(Request request,Object current,Approved target)throws IOException{
        if(!live()||request==null||request!=active)throw new IOException("Request unavailable");
        if(current!=document||request.issued||!eligible(target)||!request.target.equals(target.url.toASCIIString())){
            cancel(request);throw new IOException("Request changed");
        }
        byte[] header=jar.headerForNetwork(request.ticket);
        if(!live()||request!=active||jar==null||!jar.issued(request.ticket)){
            if(header!=null)Arrays.fill(header,(byte)0);
            close();throw new IOException("Session unavailable");
        }
        request.issued=true;
        return header;
    }
    /** Only a complete, trusted final response may install state. Supplying fields transfers
     * no buffer ownership. A rejected batch revokes this session, including earlier fields. */
    synchronized boolean complete(Request request,Object current,Object next,Approved target,
                                  boolean verified,int status,int redirects,boolean sensitive,byte[][] fields){
        if(!live()||request==null||request!=active)return false;
        if(!request.issued||current!=document||next==null||next==current||!verified||status!=200||
           redirects!=0||sensitive||!eligible(target)||!request.target.equals(target.url.toASCIIString())||
           fields==null||fields.length>SessionCookies.PER_ORIGIN){
            close();return false;
        }
        for(byte[] field:fields)if(active!=request||jar==null||!jar.acceptFromNetwork(request.ticket,200,false,field)){
            close();return false;
        }
        if(!live()||request!=active||jar==null){close();return false;}
        jar.end(request.ticket);active=null;top=request.route;document=next;
        return true;
    }
    synchronized void cancel(Request request){
        if(request!=null&&request==active){request.cancellation.cancel();jar.end(request.ticket);active=null;}
    }
    /** Clearing also revokes outstanding prompts and handles. Never recycle this owner. */
    @Override public synchronized void close(){
        if(active!=null)active.cancellation.cancel();
        closed=true;active=null;prompt=null;document=null;top=null;
        if(jar!=null){jar.close();jar=null;}
    }
}
