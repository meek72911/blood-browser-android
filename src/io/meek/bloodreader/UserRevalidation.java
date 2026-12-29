package io.meek.bloodreader;

import java.io.IOException;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;

/** One user-reviewed conditional check. Never starts a second GET.
 * Serialized by the caller with all other navigations for this foreground owner. */
final class UserRevalidation implements AutoCloseable {
    enum Outcome { NOT_APPROVED, REVOKED, NO_VALIDATOR, NOT_VALIDATED, VERIFIED }
    private enum Phase { REVIEW, APPROVED, DOCUMENT_APPROVED, RUNNING, CLOSED }
    private final AtomicReference<Phase> phase=new AtomicReference<>(Phase.REVIEW);
    private final SecureHttps.Cancellation cancel=new SecureHttps.Cancellation();
    private final CacheOwner owner;
    private final RouteGate.Approved route;
    private final BooleanSupplier current;
    private final Object recordIdentity;

    private UserRevalidation(CacheOwner owner,RouteGate.Approved route,BooleanSupplier current,Object identity){
        this.owner=owner;this.route=route;this.current=current;recordIdentity=identity;
    }

    /** UI-safe. current must be a fast thread-safe revocation gate tied to this exact
     * document and profile generation. No cache lookup, validator access, DNS or I/O. */
    static UserRevalidation prepare(CacheOwner owner,RouteGate.Approved route,boolean optIn,
                                    boolean privateMode,boolean sensitive,BooleanSupplier current){
        return prepare(owner,route,optIn,privateMode,sensitive,current,null);
    }
    static UserRevalidation prepareDocument(CacheOwner owner,RouteGate.Approved route,boolean optIn,
                    boolean privateMode,boolean sensitive,BooleanSupplier current,Object recordIdentity){
        if(recordIdentity==null)return null;
        return prepare(owner,route,optIn,privateMode,sensitive,current,recordIdentity);
    }
    private static UserRevalidation prepare(CacheOwner owner,RouteGate.Approved route,boolean optIn,
                    boolean privateMode,boolean sensitive,BooleanSupplier current,Object identity){
        if(!optIn||privateMode||sensitive||owner==null||!owner.session.active()||current==null||
           route==null||route.url==null||route.url.getRawQuery()!=null)return null;
        try{
            String raw=route.url.toString();
            if(!raw.equals(route.initial(raw).toASCIIString()))return null;
            UserRevalidation review=new UserRevalidation(owner,route,current,identity);
            return review.live(Phase.REVIEW)?review:null;
        }catch(IOException|RuntimeException denied){return null;}
    }
    private boolean live(Phase expected){
        if(phase.get()!=expected||!owner.session.active()||Thread.currentThread().isInterrupted())return false;
        try{return current.getAsBoolean()&&phase.get()==expected&&owner.session.active();}
        catch(RuntimeException unavailable){return false;}
    }
    String reviewUrl(){
        if(live(Phase.REVIEW))return route.url.toASCIIString();
        phase.compareAndSet(Phase.REVIEW,Phase.CLOSED);
        return null;
    }
    /** Invoke only from the protected approval dialog. Dismissal consumes the opportunity. */
    boolean confirm(boolean approved){return confirm(approved,Phase.APPROVED);}
    /** Only the dialog that discloses a possible document replacement may call this. */
    boolean confirmDocument(boolean approved){return confirm(approved,Phase.DOCUMENT_APPROVED);}
    private boolean confirm(boolean approved,Phase grant){
        if(!approved||(grant==Phase.DOCUMENT_APPROVED)!=(recordIdentity!=null)||!live(Phase.REVIEW)){
            phase.compareAndSet(Phase.REVIEW,Phase.CLOSED);
            return false;
        }
        return phase.compareAndSet(Phase.REVIEW,grant);
    }
    /** Worker only. Use the existing foreground fetch queue. No automatic retries. */
    Outcome execute(){return execute(SecureHttps::validateConditional);}
    Outcome execute(CacheOwner.ValidationWire wire){
        if(!phase.compareAndSet(Phase.APPROVED,Phase.RUNNING)){
            phase.compareAndSet(Phase.REVIEW,Phase.CLOSED);
            return Outcome.NOT_APPROVED;
        }
        byte[] authenticated=null;
        try{
            if(wire==null||!live(Phase.RUNNING))return Outcome.REVOKED;
            // Avoid exposing validator contents to the UI or persisting a second copy.
            if(owner.validator(owner.session,route,false)==null)
                return live(Phase.RUNNING)?Outcome.NO_VALIDATOR:Outcome.REVOKED;
            if(!live(Phase.RUNNING))return Outcome.REVOKED;
            boolean renewed=owner.refresh(owner.session,route,false,()->live(Phase.RUNNING),cancel,wire);
            if(!live(Phase.RUNNING))return Outcome.REVOKED;
            if(!renewed)return Outcome.NOT_VALIDATED;
            // The metadata result alone does not authenticate the stored response.
            authenticated=owner.lookup(owner.session,route,false);
            if(!live(Phase.RUNNING))return Outcome.REVOKED;
            if(authenticated==null||authenticated.length==0)return Outcome.NOT_VALIDATED;
            return phase.compareAndSet(Phase.RUNNING,Phase.CLOSED)?Outcome.VERIFIED:Outcome.REVOKED;
        }finally{
            if(authenticated!=null)Arrays.fill(authenticated,(byte)0);
            phase.set(Phase.CLOSED);
        }
    }
    /** One response only. Distinguish server replacement from a verified prior body.
     * Both paths require explicit approval. This result never authorizes a subresource. */
    static final class Document {
        final byte[] html;
        final String url;
        final boolean fromCache,noStore;
        final boolean imageAllowed=false;
        final Object recordIdentity;
        private Document(byte[] html,String url,Object identity,boolean noStore){
            this.html=html;this.url=url;recordIdentity=identity;fromCache=identity!=null;this.noStore=noStore;
        }
    }
    SecureHttps.Cancellation cancellation(){return cancel;}
    Document load()throws IOException{return load(SecureHttps::validateDocument);}
    private void checkLive()throws IOException{
        cancel.check();
        if(!live(Phase.RUNNING))throw new IOException("Revalidation expired");
    }
    Document load(CacheOwner.ValidationWire wire)throws IOException{
        if(!phase.compareAndSet(Phase.DOCUMENT_APPROVED,Phase.RUNNING)){
            phase.compareAndSet(Phase.REVIEW,Phase.CLOSED);
            throw new IOException("Revalidation not approved");
        }
        Document[] changed=new Document[1];
        byte[] body=null;
        boolean delivered=false;
        try{
            checkLive();
            boolean success=owner.refresh(owner.session,route,false,()->live(Phase.RUNNING),cancel,wire,recordIdentity,page->{
                checkLive();
                if(!route.url.toASCIIString().equals(page.url.toASCIIString()))return false;
                byte[] bytes=NetworkDocument.html(page.contentType,page.text);
                boolean keep=false;
                try{
                    checkLive();
                    CacheOwner.Ticket ticket=owner.begin(owner.session,route,false);
                    if(ticket==null)return false;
                    try{
                        checkLive();
                        boolean stored=owner.commit(ticket,page,page.noStore);
                        try{checkLive();}
                        catch(IOException stopped){
                            if(stored)owner.begin(owner.session,route,true);
                            throw stopped;
                        }
                        changed[0]=new Document(bytes,page.url.toASCIIString(),null,page.noStore);
                        keep=true;
                        return true;
                    }finally{owner.cancel(ticket);}
                }finally{if(!keep)Arrays.fill(bytes,(byte)0);}
            });
            if(!success)throw new IOException("Conditional request was not accepted");
            checkLive();
            Document result=changed[0];
            if(result==null){
                CacheOwner.Hit hit=owner.lookupHit(owner.session,route,false,recordIdentity);
                if(hit==null||hit.html.length==0)throw new IOException("Validated record unavailable");
                body=hit.html;
                result=new Document(body,route.url.toASCIIString(),hit.recordIdentity,false);
            }
            checkLive();
            if(!phase.compareAndSet(Phase.RUNNING,Phase.CLOSED))throw new IOException("Revalidation canceled");
            delivered=true;
            return result;
        }finally{
            phase.set(Phase.CLOSED);
            if(!delivered){
                if(body!=null)Arrays.fill(body,(byte)0);
                if(changed[0]!=null)Arrays.fill(changed[0].html,(byte)0);
            }
        }
    }
    /** Revoke on new navigation, filter/profile changes, dismissal, stop or destruction.
     * Cache/session shutdown remains the owner's responsibility. */
    @Override public void close(){
        if(phase.getAndSet(Phase.CLOSED)!=Phase.CLOSED)cancel.cancel();
    }
}
