package io.meek.bloodreader;

import android.app.AlertDialog;
import android.content.*;
import android.graphics.Bitmap;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.function.BooleanSupplier;

/** A transient built-in document, with its own isolated renderer and no tab or network input. */
final class LocalInteraction implements ServiceConnection {
    interface Engine { String click(Context app) throws Exception; }
    private static final String RESULT="[[\"panel\",\"\",\"Queued\"],[\"panel\",\"expanded\",\"Updated · पुणे\"]]";
    private static final String[] PANELS={"Ready\t","Queued\t","Updated · पुणे\texpanded"};
    private enum State { START, OPEN, IDLE, HIT, SCRIPT, WRITE, READ, DONE, CLOSED }
    private final MainActivity activity;
    private final Executor decoder;
    private final BooleanSupplier owner;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private final Messenger receiver=new Messenger(new Handler(Looper.getMainLooper(),this::receive));
    private final Runnable timeout=()->fail("Local page timed out. Reopen to retry.");
    private AlertDialog dialog;
    private ImageView page;
    private TextView status;
    private ViewportPlan size;
    private Messenger service;
    private FutureTask<Void> task;
    private boolean bound;
    private int request,revision,x,y;
    private long paint;
    private State state=State.START;
    private Bitmap staged;
    private Engine engine=app->((Engine)Class.forName("io.meek.bloodreader.PageIsolate")
            .getDeclaredConstructor().newInstance()).click(app);

    LocalInteraction(MainActivity activity,Executor decoder,BooleanSupplier owner){
        this.activity=activity;this.decoder=decoder;this.owner=owner;
    }
    void show(){
        LinearLayout body=new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        status=new TextView(activity);
        status.setPadding(24,12,24,12);
        status.setText("Opening a built-in page in a separate renderer…");
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        body.addView(status,new LinearLayout.LayoutParams(-1,-2));
        page=new ImageView(activity);
        page.setScaleType(ImageView.ScaleType.FIT_XY);
        page.setContentDescription("Local page. Tap the Update button.");
        page.setFilterTouchesWhenObscured(true);
        page.setOnTouchListener((v,e)->{
            if(state!=State.IDLE)return true;
            if(e.getActionMasked()==MotionEvent.ACTION_DOWN){
                x=-1;
                if(state==State.IDLE&&e.getPointerCount()==1){
                    x=(int)e.getX();y=(int)e.getY();
                }
            }else if(e.getActionMasked()==MotionEvent.ACTION_UP&&x>=0){
                int slop=ViewConfiguration.get(activity).getScaledTouchSlop();
                if(Math.abs(e.getX()-x)<=slop&&Math.abs(e.getY()-y)<=slop)tap(x,y);
            }else if(e.getActionMasked()!=MotionEvent.ACTION_MOVE||e.getPointerCount()!=1)x=-1;
            return true;
        });
        int h=Math.round(340*activity.getResources().getDisplayMetrics().density);
        body.addView(page,new LinearLayout.LayoutParams(-1,h));
        dialog=new AlertDialog.Builder(activity).setTitle("Interactive local page")
                .setView(body).setNegativeButton("Close",null).create();
        dialog.setOnDismissListener(d->close());
        dialog.show();
        arm();
        page.post(()->{
            if(!current()||state!=State.START)return;
            size=ViewportPlan.choose(page.getWidth(),page.getHeight(),activity.getResources().getDisplayMetrics().density);
            if(size==null||size.cssW<120||size.cssH<112){fail("More screen space is required.");return;}
            try{
                bound=activity.bindIsolatedService(new Intent(activity,RenderService.class),
                    Context.BIND_AUTO_CREATE,"local"+java.util.UUID.randomUUID().toString().replace("-",""),
                    activity.getMainExecutor(),this);
                if(!bound)fail("Local renderer unavailable.");
            }catch(RuntimeException unavailable){fail("Local renderer unavailable.");}
        });
    }
    private void arm(){ui.removeCallbacks(timeout);ui.postDelayed(timeout,10000);}
    private boolean current(){return state!=State.CLOSED&&owner.getAsBoolean()&&dialog.isShowing();}
    private void release(){
        ui.removeCallbacks(timeout);
        if(task!=null){task.cancel(true);task=null;}
        if(bound){bound=false;activity.unbindService(this);}
        service=null;
        if(staged!=null){staged.recycle();staged=null;}
    }
    void close(){
        state=State.CLOSED;release();
        if(dialog!=null&&dialog.isShowing())dialog.dismiss();
    }
    private void fail(String message){
        if(state==State.CLOSED||state==State.DONE)return;
        state=State.CLOSED;release();status.setText(message);
    }
    @Override public void onServiceConnected(ComponentName component,IBinder binder){
        if(!current()||state!=State.START||size==null)return;
        service=new Messenger(binder);
        send(State.OPEN);
    }
    @Override public void onServiceDisconnected(ComponentName name){fail("Renderer stopped.");}
    @Override public void onBindingDied(ComponentName name){fail("Renderer binding ended.");}
    @Override public void onNullBinding(ComponentName name){fail("Renderer unavailable.");}
    private void tap(int px,int py){
        if(!current()||state!=State.IDLE||px<0||py<0||px>=page.getWidth()||py>=page.getHeight())return;
        x=(int)((long)px*size.cssW/page.getWidth());
        y=(int)((long)py*size.cssH/page.getHeight());
        send(State.HIT);
    }
    private void send(State next){
        if(!current()||service==null){close();return;}
        Bundle b=new Bundle();
        b.putBoolean(RenderService.LOCAL_EVENT,true);
        b.putInt(RenderService.GEN,++request);b.putInt(RenderService.DOC,1);
        b.putInt(RenderService.PAGE,BrowserState.LIVE);
        b.putInt(RenderService.W,size.cssW);b.putInt(RenderService.H,size.cssH);
        b.putInt(RenderService.SCALE,size.scaleQ);
        int command=RenderService.RENDER;
        if(next==State.OPEN)b.putBoolean(RenderService.OPEN,true);
        else{
            b.putLong(RenderService.PAINT_SEQ,paint);
            if(next==State.WRITE){
                String token=revision==1?"":"expanded";
                String text=revision==1?"Queued":"Updated · पुणे";
                command=RenderService.TEXT_UPDATE;
                b.putInt(RenderService.ID_LENGTH,5);b.putInt(RenderService.CLASS_LENGTH,token.length());
                b.putByteArray(RenderService.HTML,("panel"+token+text).getBytes(StandardCharsets.UTF_8));
            }else{
                command=RenderService.BUTTON;
                b.putInt(RenderService.TAP_X,x);b.putInt(RenderService.TAP_Y,y);
            }
        }
        state=next;arm();
        Message m=Message.obtain(null,command);m.setData(b);m.replyTo=receiver;
        try{service.send(m);}catch(RemoteException e){fail("Local renderer disconnected.");}
    }
    private boolean receive(Message m){
        SharedMemory mem=null;
        try{
            Bundle b=m.getData();
            mem=(SharedMemory)b.getParcelable(RenderService.MEM);
            if(!current()||b.getInt(RenderService.GEN,-1)!=request)return true;
            long seq=b.getLong(RenderService.PAINT_SEQ,0);
            if(m.what==RenderService.HIT_RESULT&&(state==State.HIT||state==State.READ)&&seq==paint&&mem==null){
                for(String key:b.keySet()){
                    if(!RenderService.GEN.equals(key)&&!RenderService.PAINT_SEQ.equals(key)&&
                            !RenderService.NODES.equals(key)){fail("Unexpected event data.");return true;}
                }
                byte[] nodes=b.getByteArray(RenderService.NODES);
                if(nodes==null&&state==State.HIT){
                    state=State.IDLE;ui.removeCallbacks(timeout);status.setText("Tap Update to run the built-in script.");return true;
                }
                byte[] expected=("update\tUpdate\t\npanel\t"+PANELS[revision]+"\n").getBytes(StandardCharsets.UTF_8);
                if(!Arrays.equals(nodes,expected)){fail("Unexpected document state.");return true;}
                if(revision==0)runScript();
                else if(revision==1){revision=2;send(State.WRITE);}
                else{
                    page.setImageBitmap(staged);staged=null;
                    page.setContentDescription("Updated · पुणे");
                    state=State.DONE;release();status.setText("Updated · पुणे");
                }
                return true;
            }
            if(m.what!=RenderService.FRAME||(state!=State.OPEN&&state!=State.WRITE)||seq<=paint||
               b.containsKey(RenderService.ERR)||mem==null||mem.getSize()!=size.pxW*size.pxH*4||
               b.getInt(RenderService.PXW)!=size.pxW||b.getInt(RenderService.PXH)!=size.pxH||
               b.getInt(RenderService.Y,-1)!=0||b.getInt(RenderService.HEIGHT)<size.cssH||
               b.getInt(RenderService.HEIGHT)>16384){fail("Invalid local frame.");return true;}
            for(String key:b.keySet()){
                if(!Arrays.asList(RenderService.GEN,RenderService.PAINT_SEQ,RenderService.MEM,RenderService.WORK_MS,
                        RenderService.PXW,RenderService.PXH,RenderService.Y,RenderService.HEIGHT).contains(key)){
                    fail("Unexpected frame data.");return true;
                }
            }
            paint=seq;
            if(revision==1){send(State.READ);return true;}
            final SharedMemory owned=mem;
            final int ticket=request;
            decoder.execute(()->{
                Bitmap pixels=null;
                try{pixels=activity.decode(owned,size.pxW,size.pxH);}
                catch(Exception|OutOfMemoryError ignored){}
                finally{owned.close();}
                final Bitmap result=pixels;
                ui.post(()->{
                    if(!current()||ticket!=request||paint!=seq){if(result!=null)result.recycle();return;}
                    if(result==null){fail("Frame decode unavailable.");return;}
                    if(revision==0){
                        page.setImageBitmap(result);state=State.IDLE;ui.removeCallbacks(timeout);
                        status.setText("Tap Update to run the built-in script.");
                    }else{staged=result;send(State.READ);}
                });
            });
            mem=null;
        }catch(RuntimeException e){fail("Local page stopped.");}
        finally{if(mem!=null)mem.close();}
        return true;
    }
    private void runScript(){
        state=State.SCRIPT;arm();status.setText("Running the local click handler…");
        final long original=paint;
        final Context app=activity.getApplicationContext();
        final Engine selected=engine;
        task=new FutureTask<>(()->{
            boolean accepted=false;
            try{accepted=RESULT.equals(selected.click(app));}
            catch(Exception|LinkageError unavailable){}
            final boolean ok=accepted;
            ui.post(()->{
                if(!current()||state!=State.SCRIPT||paint!=original)return;
                task=null;
                if(!ok){fail("Isolated JavaScript unavailable or the page response was rejected.");return;}
                revision=1;send(State.WRITE);
            });
            return null;
        });
        Thread worker=new Thread(task,"Blood local click");
        worker.setDaemon(true);worker.start();
    }
}
