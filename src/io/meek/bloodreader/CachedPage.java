package io.meek.bloodreader;

import java.io.IOException;
import java.util.Arrays;

/** One serialized top-level navigation. A fresh cache hit never delegates new network
 * permissions to the renderer. The caller owns the profile, request and lifecycle. */
final class CachedPage {
    final byte[] html;
    final String url;
    final Object recordIdentity;
    final boolean noStore,imageAllowed,fromCache,direct;

    private CachedPage(byte[] html,String url,boolean noStore,boolean imageAllowed,Object recordIdentity,boolean direct){
        this.direct=direct;
        this.html=html;this.url=url;this.noStore=noStore;
        this.imageAllowed=imageAllowed;
        this.recordIdentity=recordIdentity;this.fromCache=recordIdentity!=null;
    }
    interface FullGet {
        SecureHttps.Page fetch(String url,SecureHttps.Cancellation cancel,SecureHttps.Approval approval,
                               SecureHttps.CacheSession session)throws IOException;
    }

    static CachedPage load(CacheOwner owner,RouteGate.Approved route,boolean forceReload,
                           boolean sensitive,SecureHttps.Cancellation cancel)throws IOException{
        return load(owner,route,forceReload,sensitive,cancel,SecureHttps::fetch);
    }
    private static void check(CacheOwner owner,SecureHttps.Cancellation cancel)throws IOException{
        if(cancel==null||Thread.currentThread().isInterrupted()||(owner!=null&&!owner.session.active()))
            throw new IOException("Navigation no longer active");
        cancel.check();
    }
    static CachedPage load(CacheOwner owner,RouteGate.Approved route,boolean forceReload,
                           boolean sensitive,SecureHttps.Cancellation cancel,FullGet get)throws IOException{
        check(owner,cancel);
        if(route==null||route.url==null||get==null)throw new IOException("Missing navigation");
        String initial=route.url.toString();
        if(!route.initial(initial).toASCIIString().equals(initial))throw new IOException("Unapproved route");
        boolean query=route.url.getRawQuery()!=null;
        if(owner!=null&&!query&&!sensitive&&!forceReload){
            CacheOwner.Hit fresh=owner.lookupHit(owner.session,route,false,null);
            if(fresh!=null){
                try{check(owner,cancel);}
                catch(IOException stopped){Arrays.fill(fresh.html,(byte)0);throw stopped;}
                return new CachedPage(fresh.html,initial,false,false,fresh.recordIdentity,false);
            }
        }
        check(owner,cancel);
        // begin evicts the prior exact key even for a protected request or failed reload.
        CacheOwner.Ticket ticket=owner==null||query?null:owner.begin(owner.session,route,sensitive);
        try{
            check(owner,cancel);
            SecureHttps.Page page=get.fetch(initial,cancel,route,ticket==null?null:owner.session);
            check(owner,cancel);
            if(page==null||page.url==null)throw new IOException("Missing response");
            String destination=page.url.toString();
            RouteGate.Approved end=RouteGate.approveUrl(destination);
            if(!end.url.toASCIIString().equals(destination)||!route.origin.equals(end.origin))
                throw new IOException("Unapproved response origin");
            boolean redirected=!initial.equals(destination);
            boolean ephemeral=sensitive||page.noStore||(redirected&&end.url.getRawQuery()!=null);
            // A protected or query-bearing source has no ticket. A redirected destination
            // can still replace a previously cacheable page, even when conversion fails.
            if(owner!=null&&redirected&&end.url.getRawQuery()==null){
                owner.begin(owner.session,end,true);
                ticket=null;
            }
            check(owner,cancel);
            byte[] html=NetworkDocument.html(page.contentType,page.text);
            try{
                check(owner,cancel);
                if(ticket!=null){
                    synchronized(owner){
                        check(owner,cancel);
                        boolean stored=owner.commit(ticket,page,ephemeral);
                        try{check(owner,cancel);}
                        catch(IOException stopped){
                            if(stored)owner.begin(owner.session,route,true);
                            throw stopped;
                        }
                    }
                }
                boolean image=!ephemeral&&!query&&end.url.getRawQuery()==null&&!page.hasCsp&&
                    page.contentType.split(";",2)[0].trim().equalsIgnoreCase("text/html");
                return new CachedPage(html,destination,ephemeral,image,null,page.direct&&image&&!redirected);
            }catch(IOException stopped){Arrays.fill(html,(byte)0);throw stopped;}
        }finally{if(ticket!=null)owner.cancel(ticket);}
    }
}
