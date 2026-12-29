package io.meek.bloodreader;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.*;
import android.view.*;
import android.widget.*;
import java.util.Arrays;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

/** Single-address, transient text only. No tab, history, renderer or storage writes. */
final class SitePanel implements AutoCloseable {
    private static final ExecutorService WORK=Executors.newSingleThreadExecutor(r->{
        Thread t=new Thread(r,"site-reader");t.setDaemon(true);return t;
    });
    private final Activity activity;
    private final PageCache cache;
    private final Consumer<String> status;
    private final FirstPartyTransport.Wire wire;
    private final Handler main=new Handler(Looper.getMainLooper());
    private final AtomicBoolean valid=new AtomicBoolean(true);
    private StorageLifetime.Reservation lease;
    private BooleanSupplier current;
    private RouteGate.Approved address;
    private Object document;
    private AlertDialog dialog;
    private boolean waiting;
    SitePanel(Activity activity,PageCache cache,Consumer<String> status){
        this(activity,cache,status,SecureHttps::firstParty);
    }
    SitePanel(Activity activity,PageCache cache,Consumer<String> status,FirstPartyTransport.Wire wire){
        this.activity=activity;this.cache=cache;this.status=status;this.wire=wire;
    }
    private boolean foreground(){
        return valid.get()&&!activity.isFinishing()&&!activity.isDestroyed()&&current.getAsBoolean();
    }
    void start(RouteGate.Approved route,Object source,BooleanSupplier active){
        if(!valid.get()||current!=null)return;
        current=active;address=route;document=source;
        if(!foreground()||(lease=cache.reserve(route,source))==null){fail();return;}
        review();
    }
    private void show(String title,String message,String positive,Runnable action){
        if(!foreground()){close();return;}
        AlertDialog d=new AlertDialog.Builder(activity).setTitle(title).setMessage(message)
            .setNegativeButton("End session",(x,i)->close()).create();
        if(positive!=null)d.setButton(AlertDialog.BUTTON_POSITIVE,positive,(x,i)->{
            if(dialog!=x||!d.isShowing()||!foreground()){close();return;}
            dismiss();action.run();
        });
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setOnDismissListener(x->{if(dialog==x)close();});
        dialog=d;d.show();
        TextView text=d.findViewById(android.R.id.message);
        if(text!=null){
            text.setTextDirection(View.TEXT_DIRECTION_LTR);
            text.setSaveEnabled(false);text.setTextIsSelectable(false);
            text.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            if(Build.VERSION.SDK_INT>=29)text.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        }
        if(positive!=null){
            Button yes=d.getButton(-1);
            yes.setFilterTouchesWhenObscured(true);
            if(Build.VERSION.SDK_INT>=29)yes.setOnTouchListener((v,e)->
                (e.getFlags()&MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)!=0);
        }
    }
    private void review(){
        FirstPartySession.Review prompt=lease.session().review(document,FirstPartySession.Source.RELOAD,address,false);
        if(prompt==null){fail();return;}
        show("Allow one site request?",prompt.target+
             "\n\nReload this exact page with temporary cookies. The site can use these cookies to recognize repeat requests. Only readable text will appear. Leaving the app ends the session.",
             "Allow once",()->{
                 FirstPartySession.Request grant=lease.session().confirm(prompt,document,true);
                 if(grant==null){fail();return;}
                 run(grant);
             });
    }
    private void run(FirstPartySession.Request grant){
        show("Temporary site session","Requesting "+address.origin+"…",null,null);
        if(!foreground()){close();return;}
        Object source=document,next=new Object();
        waiting=true;
        try{
            WORK.execute(()->{
                String text=null;
                FirstPartyTransport.Document result=null;
                try{
                    result=FirstPartyTransport.load(lease,grant,source,next,address,valid::get,wire);
                    if(valid.get())text=ReadingView.extract(result.html);
                }catch(Exception rejected){/* generic UI message only */}
                finally{
                    if(result!=null)Arrays.fill(result.html,(byte)0);
                    String value=text;
                    main.post(()->finish(next,value));
                }
            });
        }catch(RejectedExecutionException busy){waiting=false;fail();}
    }
    private void finish(Object next,String text){
        waiting=false;
        if(!foreground()){close();return;}
        if(text==null||text.isEmpty()||!lease.session().published(next)){fail();return;}
        dismiss();document=next;
        show("Temporary · "+address.origin,text,"Review reload",this::review);
    }
    private void fail(){
        if(valid.get())status.accept("Site session unavailable. No automatic retry.");
        close();
    }
    private void dismiss(){
        AlertDialog old=dialog;dialog=null;
        if(old!=null){
            TextView text=old.findViewById(android.R.id.message);
            if(text!=null)text.setText("");
            old.setMessage("");old.dismiss();
        }
    }
    @Override public void close(){
        valid.set(false);
        if(lease!=null)lease.session().close();
        dismiss();
        if(lease!=null&&!waiting){cache.drained(lease);lease=null;}
    }
}
