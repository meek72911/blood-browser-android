package io.meek.bloodreader;

import android.app.Service;
import android.content.Intent;
import android.os.*;
import java.nio.ByteBuffer;
import java.util.concurrent.*;

/** One isolated process, one Blood session, one accepted viewport at a time. */
public final class RenderService extends Service {
    static final int RENDER=1, FRAME=2, DISCARD=3, HIT=4, HIT_RESULT=5, SEARCH_FORM=6, IMAGE_REF=7, IMAGE_SET=8, TEXT_UPDATE=9, BUTTON=10, IMAGE_CANCEL=11;
    static final String LOCAL_EVENT="local-event",NODES="nodes";
    static final String TRY_SUBMIT="try-submit",SUBMIT_RESULT="submit-result";
    static final String RETAINED="retained-seq";
    static final String SLOT="image-slot",TICKET="image-ticket",SIZES="image-sizes";
    static final String PAINT_SEQ="paint-seq",BUTTON_ID="button-id";
    static final String ID_LENGTH="id-length",CLASS_LENGTH="class-length";
    static final String ACTION_BYTES="action-length",NAME_BYTES="name-length";
    static final String TAP_X="tap-x",TAP_Y="tap-y",HREF="href",ANCHOR_Y="anchor-y";
    static final String GEN="gen",PAGE="page",W="w",H="h",Y="y",MEM="mem",HEIGHT="height",ERR="error",HTML="html",PXW="pxw",PXH="pxh",WORK_MS="work_ms",SCALE="scale",DOC="doc",OPEN="open";
    private final ScheduledThreadPoolExecutor timeout=new ScheduledThreadPoolExecutor(1);
    private final ArrayBlockingQueue<Request> requests=new ArrayBlockingQueue<>(4);
    private static final byte[] EMPTY=new byte[0];
    private static final Request RESET=new Request(null,new Bundle());
    private static final Request STOP=new Request(null,new Bundle());
    private volatile boolean busy,stopping;

    private static final class Request {
        final Messenger to;
        final int gen,doc,page,w,h,q,y,pw,ph;
        final boolean open,hit,form,image,imageSet,textUpdate,button,cancelImage;
        final int slot;
        final boolean trySubmit;
        final boolean local;
        boolean submitHit,snapshot;
        long ticket;
        int[] lengths;
        long paintSeq,retainedSeq;
        final int idLen,classLen;
        int actionBytes=-1,nameBytes=-1;
        final int tapX,tapY;
        int paintedY=-1,anchorY=-1,lastAccepted;
        byte[] html;
        ScheduledFuture<?> deadline;
        Request(Messenger target,Bundle b) {this(target,b,RENDER);}
        Request(Messenger target,Bundle b,int command) {
            local=b.getBoolean(LOCAL_EVENT,false);
            trySubmit=command==HIT&&b.getBoolean(TRY_SUBMIT,false);
            slot=b.getInt(SLOT,0);ticket=b.getLong(TICKET,0);cancelImage=command==IMAGE_CANCEL;
            button=command==BUTTON;paintSeq=b.getLong(PAINT_SEQ,0);
            textUpdate=command==TEXT_UPDATE;
            idLen=b.getInt(ID_LENGTH,-1);classLen=b.getInt(CLASS_LENGTH,-1);
            image=command==IMAGE_REF;imageSet=command==IMAGE_SET;
            form=command==SEARCH_FORM;hit=image||form||button||command==HIT;tapX=b.getInt(TAP_X,-1);tapY=b.getInt(TAP_Y,-1);
            to=target;gen=b.getInt(GEN);doc=b.getInt(DOC);page=b.getInt(PAGE,-1);
            w=b.getInt(W);h=b.getInt(H);q=b.getInt(SCALE);y=b.getInt(Y);
            pw=ViewportPlan.raster(w,q);ph=ViewportPlan.raster(h,q);
            html=b.getByteArray(HTML);open=b.getBoolean(OPEN);
        }
        boolean valid(){
            if(local){
                if(page!=BrowserState.LIVE||y!=0||trySubmit||imageSet||image||form)return false;
                if(open){
                    if(hit||textUpdate||html!=null||tapX!=-1||tapY!=-1)return false;
                }else if(!button&&!textUpdate)return false;
            }
            if(doc<=0||gen<=0||page<0||page>Pages.URLS.length||w<1||w>1080||h<1||h>1920||
                    q<4||q>16||y<0||y>16384||(long)pw*ph>ViewportPlan.MAX_PIXELS)return false;
            if((hit||imageSet||textUpdate)?paintSeq<=0:paintSeq!=0)return false;
            if(imageSet?(slot<1||slot>4||ticket<=0):(slot!=0||ticket!=0))return false;
            if(textUpdate)return !open&&page==Pages.URLS.length&&tapX==-1&&tapY==-1&&html!=null&&
                idLen>=1&&idLen<=64&&classLen>=0&&classLen<=64&&html.length>=idLen+classLen&&
                html.length<=idLen+classLen+2048;
            if(idLen!=-1||classLen!=-1)return false;
            if(imageSet)return !open&&page==Pages.URLS.length&&html!=null&&html.length>0&&html.length<=12288&&tapX==-1&&tapY==-1;
            if(form||image)return !open&&page==Pages.URLS.length&&html==null&&tapX==-1&&tapY==-1;
            if(hit)return !open&&page==Pages.URLS.length&&html==null&&tapX>=0&&tapY>=0&&tapX<w&&tapY<h;
            if(open&&page==Pages.URLS.length&&!local)return html!=null&&html.length>0&&html.length<=65536;
            return html==null;
        }
        boolean matches(Request prior){
            return prior!=null&&to.equals(prior.to)&&doc==prior.doc&&gen>prior.lastAccepted&&
                    local==prior.local&&page==prior.page&&w==prior.w&&h==prior.h&&q==prior.q;
        }
        void hitReply(byte[] href){
            Bundle b=new Bundle();b.putInt(GEN,gen);
            if(href!=null)b.putByteArray(snapshot?NODES:button?BUTTON_ID:submitHit?SUBMIT_RESULT:HREF,href);
            if(button||submitHit)b.putLong(PAINT_SEQ,paintSeq);
            if(image&&href!=null){b.putIntArray(SIZES,lengths);b.putLong(TICKET,ticket);}
            if(anchorY>=0)b.putInt(ANCHOR_Y,anchorY);
            if(form||submitHit){b.putInt(ACTION_BYTES,actionBytes);b.putInt(NAME_BYTES,nameBytes);}
            Message m=Message.obtain(null,HIT_RESULT);m.setData(b);
            try{to.send(m);}catch(RemoteException ignored){}
        }
        void reply(String error,SharedMemory mem,int[] meta,long elapsed){
            if(hit){hitReply(null);return;}
            Bundle b=new Bundle();
            b.putInt(GEN,gen);
            if(error!=null)b.putString(ERR,error);
            if(retainedSeq>0)b.putLong(RETAINED,retainedSeq);
            if(mem!=null){
                b.putLong(PAINT_SEQ,paintSeq);b.putInt(PXW,pw);b.putInt(PXH,ph);b.putLong(WORK_MS,elapsed);
                b.putInt(HEIGHT,meta[0]);b.putInt(Y,meta[1]);b.putParcelable(MEM,mem);
            }
            Message m=Message.obtain(null,FRAME);m.setData(b);
            try{to.send(m);}catch(RemoteException ignored){}
        }
    }

    private static void terminate(){android.os.Process.killProcess(android.os.Process.myPid());}
    private final Messenger server=new Messenger(new Handler(Looper.getMainLooper()){
        @Override public void handleMessage(Message m){
            if(m.what==DISCARD&&!stopping){
                if(!requests.contains(RESET)&&!requests.offer(RESET))terminate();
                return;
            }
            // Cancel uses the same ordered worker as OPEN and PAINT. It never
            // claims the foreground request slot or consumes a frame callback.
            if(m.what==IMAGE_CANCEL){
                if(stopping||m.replyTo==null)return;
                Request cancel=new Request(m.replyTo,m.getData(),m.what);
                if(cancel.doc>0&&cancel.ticket>0&&cancel.slot==0&&cancel.html==null&&!cancel.open&&
                        requests.remainingCapacity()>2)requests.offer(cancel);
                return;
            }
            if((m.what!=RENDER&&m.what!=HIT&&m.what!=SEARCH_FORM&&m.what!=IMAGE_REF&&m.what!=IMAGE_SET&&m.what!=TEXT_UPDATE&&m.what!=BUTTON)||m.replyTo==null||stopping)return;
            Request r=new Request(m.replyTo,m.getData(),m.what);
            if(!r.valid()){r.reply("Invalid viewport",null,null,0);return;}
            if(busy){r.reply("Renderer busy",null,null,0);return;}
            busy=true;
            r.deadline=timeout.schedule(RenderService::terminate,12,TimeUnit.SECONDS);
            if(!requests.offer(r))terminate();
        }
    });

    private final class Session extends RetainedWorker {
        private Request active,current;
        private long generation,sequence,begin;
        private boolean opening,installing;
        private SharedMemory mem;
        private ByteBuffer mapping,hrefBuffer;
        private byte[] fragment,localHref;

        @Override byte[] next(long[] fields)throws Exception {
            while(current==null){
                current=requests.take();
                if(current==STOP)return null;
                if(current==RESET){
                    active=null;
                    fields[0]=1;fields[1]=4;fields[2]=++generation;fields[3]=++sequence;
                    return EMPTY;
                }
                if(current.cancelImage){
                    if(active==null||current.doc!=active.doc||!current.to.equals(active.to)){
                        current=null;continue;
                    }
                    fields[0]=1;fields[1]=14;fields[2]=generation;fields[3]=++sequence;
                    fields[6]=current.ticket;
                    return EMPTY;
                }
                begin=SystemClock.elapsedRealtime();
                opening=current.open;
                if(current.hit){
                    if(!current.matches(active)||current.y!=active.paintedY||current.paintSeq!=active.paintSeq){
                        finishHit(null);
                        continue;
                    }
                    active.lastAccepted=current.gen;
                    fields[0]=1;fields[1]=current.button?12:current.image?15:current.form?8:6;fields[2]=generation;fields[3]=++sequence;
                    if(current.image||current.form)return EMPTY;
                    if(current.button)fields[6]=current.paintSeq;
                    fields[4]=current.tapX;fields[5]=current.tapY;fields[7]=current.y;
                    return EMPTY;
                }
                if(opening){active=null;generation++;}
                else if(!current.matches(active)||((current.imageSet||current.textUpdate)&&
                        (current.paintSeq!=active.paintSeq||current.y!=active.paintedY))){
                    if(!current.imageSet&&!current.textUpdate)throw new IllegalStateException("Stale page");
                    Request stale=current;current=null;stale.deadline.cancel(false);busy=false;
                    stale.reply("Stale document.",null,null,0);continue;
                }
            }
            if(current.snapshot){
                fields[0]=1;fields[1]=17;fields[2]=generation;fields[3]=++sequence;
                fields[4]=current.tapX;fields[5]=current.tapY;fields[6]=current.paintSeq;fields[7]=current.y;
                return EMPTY;
            }
            if(current.submitHit){
                fields[0]=1;fields[1]=16;fields[2]=generation;fields[3]=++sequence;
                fields[4]=current.tapX;fields[5]=current.tapY;fields[6]=current.paintSeq;fields[7]=current.y;
                return EMPTY;
            }
            if((current.imageSet||current.textUpdate)&&current.html!=null){
                installing=true;
                byte[] data=current.html;current.html=null;
                fields[0]=1;fields[1]=current.textUpdate?11:14;
                if(current.imageSet){fields[4]=current.slot;fields[6]=current.ticket;}fields[2]=generation;fields[3]=++sequence;
                if(current.textUpdate){fields[4]=current.idLen;fields[5]=current.classLen;if(current.local)fields[6]=current.paintSeq;}
                fields[8]=data.length;
                return data;
            }
            if(fragment!=null){
                fields[0]=1;fields[1]=7;fields[2]=generation;fields[3]=++sequence;
                fields[8]=fragment.length;
                return fragment;
            }
            fields[0]=1;fields[1]=opening?1:2;fields[2]=generation;fields[3]=++sequence;
            if(!opening){fields[7]=current.y;return EMPTY;}
            fields[4]=current.w;fields[5]=current.h;fields[6]=current.q;
            byte[] bytes=current.local?LocalDocument.HTML.getBytes(java.nio.charset.StandardCharsets.UTF_8):current.html==null?Pages.bytes(current.page):current.html;
            current.html=null;
            fields[8]=bytes.length;
            return bytes;
        }
        private void clearBuffer(){
            if(hrefBuffer!=null){
                hrefBuffer.clear();
                while(hrefBuffer.hasRemaining())hrefBuffer.put((byte)0);
                hrefBuffer=null;
            }
        }
        private void finishHit(byte[] href){
            Request r=current;
            current=null;
            fragment=null;localHref=null;
            clearBuffer();
            r.deadline.cancel(false);busy=false;
            r.hitReply(href);
        }
        @Override ByteBuffer reserve(int bytes)throws Exception {
            if(current.hit){
                if(bytes<=0||bytes>(current.button?64:2048)||hrefBuffer!=null)throw new IllegalStateException("Unsafe link size");
                return hrefBuffer=ByteBuffer.allocateDirect(bytes);
            }
            if(installing||opening||mem!=null||bytes!=current.pw*current.ph*4)throw new IllegalStateException("Bad frame");
            mem=SharedMemory.create("blood-retained-rgba",bytes);
            mapping=mem.mapReadWrite();
            return mapping;
        }
        @Override void complete(long doc,long seq,int rc,int[] meta)throws Exception{
            if(doc!=generation||seq!=sequence)throw new IllegalStateException("Invalid reply");
            if(current.cancelImage){
                if(rc!=0&&rc!=-2&&rc!=-1)throw new IllegalStateException("Bad image cancellation");
                current=null;return;
            }
            if(current==RESET){
                if(rc!=0)throw new IllegalStateException("Reset rejected");
                current=null;
                return;
            }
            if(current.hit){
                // One fallback on a plain link miss, within the same owner request and deadline.
                if(rc==0&&hrefBuffer==null&&meta==null&&current.trySubmit&&!current.submitHit&&
                        fragment==null&&localHref==null){
                    current.submitHit=true;
                    return;
                }
                if(rc<=0&&hrefBuffer==null){finishHit(null);return;}
                if(rc<=0||rc>2048||hrefBuffer==null||rc!=hrefBuffer.capacity()||meta==null||meta.length!=4||
                        (!current.image&&(meta[2]|meta[3])!=0))throw new IllegalStateException("Unsafe lookup reply");
                if(current.image){
                    int remaining=rc;boolean end=false;
                    for(int length:meta){
                        if(length==0)end=true;
                        else if(end||length<0||length>remaining)throw new IllegalStateException("Invalid image sizes");
                        remaining-=length;
                    }
                    if(remaining!=0||seq<=0)throw new IllegalStateException("Invalid image reply");
                    current.lengths=meta.clone();current.ticket=seq;
                    byte[] payload=new byte[rc];hrefBuffer.get(payload);finishHit(payload);
                    return;
                }
                if(current.form||current.submitHit){
                    if(meta[0]<0||meta[0]>=rc||meta[1]!=rc-meta[0])throw new IllegalStateException("Invalid form reply");
                    current.actionBytes=meta[0];current.nameBytes=meta[1];
                    byte[] payload=new byte[rc];hrefBuffer.get(payload);finishHit(payload);
                    return;
                }
                if((meta[0]|meta[1])!=0)throw new IllegalStateException("Invalid link metadata");
                if(fragment!=null){
                    if(rc!=4)throw new IllegalStateException("Invalid anchor reply");
                    int y=hrefBuffer.order(java.nio.ByteOrder.LITTLE_ENDIAN).getInt();
                    if(y<0||y>16384)throw new IllegalStateException("Invalid anchor position");
                    current.anchorY=y;
                    finishHit(localHref);
                    return;
                }
                byte[] raw=new byte[rc];
                hrefBuffer.get(raw);
                if(current.button){
                    if(current.local){
                        if(current.snapshot){finishHit(raw);return;}
                        if(!java.util.Arrays.equals(raw,new byte[]{117,112,100,97,116,101})){finishHit(null);return;}
                        clearBuffer();
                        current.snapshot=true;
                        return;
                    }
                    String id=new String(raw,java.nio.charset.StandardCharsets.US_ASCII);
                    finishHit(id.matches("[A-Za-z_][A-Za-z0-9_-]{0,63}")?raw:null);
                    return;
                }
                if(!current.image&&raw[0]=='#'){
                    try{fragment=InPage.target(raw);}
                    catch(java.io.IOException invalid){finishHit(null);return;}
                    if(fragment.length>0){
                        localHref=raw;
                        clearBuffer();
                        return;
                    }
                    current.anchorY=0;
                }
                finishHit(raw);
                return;
            }
            if(installing){
                installing=false;
                if(rc>0||(rc< -2&&!(current.textUpdate&&rc== -4))||mem!=null)throw new IllegalStateException("Invalid update response");
                if(rc==0)return; // PAINT the same retained document on the next iteration.
                active.lastAccepted=current.gen;
                // A checked mutation rejection is the only branch that certifies old pixels.
                current.retainedSeq=active.paintSeq;
                Request rejected=current;current=null;
                rejected.deadline.cancel(false);busy=false;
                rejected.reply(rejected.textUpdate?"Update rejected. Page retained.":"Image unsupported. Page retained.",null,null,0);
                return;
            }
            if(opening&&rc==0){opening=false;return;}
            if(mapping!=null){SharedMemory.unmap(mapping);mapping=null;}
            Request r=current;
            if(rc<0){
                // A checked rejection during OPEN consumed the generation. Keep no stale page.
                active=null;
                if(!opening)throw new IllegalStateException("Session lost");
            }else{
                if(opening||mem==null||rc!=r.pw*r.ph*4||meta==null||meta[0]<r.h||meta[0]>16384||
                        meta[1]!=Math.min(r.y,meta[0]-r.h)||meta[2]!=r.pw||meta[3]!=r.ph||
                        !mem.setProtect(android.system.OsConstants.PROT_READ))
                    throw new IllegalStateException("Unsafe frame");
                r.paintSeq=seq;r.paintedY=meta[1];r.lastAccepted=r.gen;active=r;
            }
            current=null;
            r.deadline.cancel(false);busy=false;
            try{r.reply(rc<0?"Blood render error "+rc:null,mem,meta,SystemClock.elapsedRealtime()-begin);}
            finally{if(mem!=null){mem.close();mem=null;}}
        }
    }

    @Override public void onCreate(){
        super.onCreate();
        timeout.setRemoveOnCancelPolicy(true);
        new Thread(null,()->{
            // Any JNI exception, trap or unexpected return invalidates all retained state.
            try{if(new Session().runSession()!=0||!stopping)terminate();}
            finally{if(!stopping)terminate();timeout.shutdownNow();}
        },"Blood viewport",8L*1024*1024).start();
    }
    @Override public IBinder onBind(Intent i){return server.getBinder();}
    @Override public void onDestroy(){
        stopping=true;
        if(busy)terminate();
        else{
            timeout.schedule(RenderService::terminate,2,TimeUnit.SECONDS);
            if(!requests.offer(STOP))terminate();
        }
        super.onDestroy();
    }
}
