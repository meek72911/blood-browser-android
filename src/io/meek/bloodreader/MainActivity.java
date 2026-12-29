package io.meek.bloodreader;
import android.app.Activity;
import android.content.*;
import android.graphics.*;
import android.os.*;
import android.view.*;
import android.view.inputmethod.*;
import android.widget.*;
import java.nio.ByteBuffer;
import java.util.Locale;
import java.util.concurrent.*;
/** UI-only host. The isolated Blood worker creates all content pixels. */
public final class MainActivity extends Activity {
    private final int ink=0xff172223,paper=0xfff7f0e5,accent=0xffb23e2b;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private BrowserState browser=new BrowserState();
    private static final String SESSION="v1", REMEMBER=SessionStore.REMEMBER;
    private BrowserState normal;
    private SessionStore store;
    private boolean remember,restoring;
    private Future<?> queuedWrite;
    private Runnable unregisterBack;
    private Button reloadButton,pagesButton;
    private boolean privateMode(){return normal!=null;}
    private byte[] liveHtml;private String liveUrl;private int liveRequest;private SecureHttps.Cancellation liveCancel;
    private final ThreadPoolExecutor fetcher=new ThreadPoolExecutor(1,1,0L,TimeUnit.MILLISECONDS,new ArrayBlockingQueue<Runnable>(1));
    private final ExecutorService decoder=Executors.newSingleThreadExecutor();
    private Future<?> fetchJob;private Runnable fetchTimeout;
    private int page=0,desired=0,pageHeight=0,epoch=1,serial=0,pending=0,pendingEpoch=0,pendingStart;
    private boolean bound,waiting,closed,decodeOutstanding;
    private int tapToken,hitToken,hitRequest,hitNavigation;
    private boolean requestedForm,requestedImage,protectRequest,loadingImage;
    private int replacementFrame=-1,layoutFrame=-1;
    private long priorPaint;
    private static final int IMAGE_ATTEMPTS=4;
    // Each confirmed attempt reserves one entire bounded response before dispatch,
    // even on timeout, cancellation, rejected execution or invalid bytes. Identity
    // follows the in-memory document across tab switches without keeping it alive.
    private final java.util.WeakHashMap<byte[],Integer> imageAttempts=new java.util.WeakHashMap<>();
    private long lastImageGrant;
    private int attemptsUsed(){
        Integer value=imageAttempts.get(liveHtml);
        return value==null?0:value;
    }
    private boolean canReviewImage(){return imagePage()&&attemptsUsed()<IMAGE_ATTEMPTS;}
    private void revisionComplete(){
        replacementFrame=layoutFrame=-1;
        priorPaint=0;
    }
    private void failedFrame(int gen,String reason){
        if(closed||gen!=pending||pendingEpoch!=epoch)return;
        waiting=false;ui.removeCallbacks(watchdog);
        status.setText(reason);
        if(pendingPair||paired()){
            // A failed decode can follow a successful native PAINT. Never keep
            // a speculative latest sequence. Reopen once at the exact position.
            clearFrame();requestIfNeeded(true,scrollDirection);return;
        }
        if(replacementFrame<0)return;
        // Replacements use exactly one bitmap. Its content may now disagree with
        // the retained DOM. Retire it before permitting any later interactions.
        while(cacheCount>0)removeTile(cacheCount-1);
        frame=null;visibleY=-1;rebuildCoverage();viewport.invalidate();
        // One PAINT-only recovery for a failed mutation reply. Never resubmit
        // the PNG or text, and never repeat after failure of the retry itself.
        if(gen==replacementFrame&&remote!=null&&remote==lastRenderer&&!decodeOutstanding)
            requestIfNeeded(true,scrollDirection);
    }
    private DownloadPanel downloads;
    private PageCache pageCache;
    private SitePanel site;
    private byte[] directDocument;
    private int addressEpoch;
    private void endSite(){if(site!=null){site.close();site=null;}}
    private boolean canReviewSite(BrowserState.Entry entry,int version){
        return resumed&&!closed&&!isFinishing()&&!restoring&&!privateMode()&&!isLocal()&&
            entry==browser.active().current()&&version==epoch&&!entry.noStore&&!entry.fromCache&&
            entry.html!=null&&entry.html==directDocument&&entry.html==liveHtml&&entry.url.equals(liveUrl)&&
            liveCancel==null&&!downloads.active()&&exporting==null&&replacementFrame<0&&
            imageReview==null&&searchDialog==null&&!loadingImage&&(!waiting||pending!=hitRequest);
    }
    private void reviewSite(BrowserState.Entry entry,int version){
        if(!canReviewSite(entry,version)||!pageCache.available())return;
        final RouteGate.Approved approved;
        try{approved=RouteGate.approveUrl(liveUrl);}catch(java.io.IOException denied){return;}
        final int navigation=liveRequest;
        // Retire asynchronous replies from the original anonymous document.
        tapToken++;buttonListener=null;endSite();
        site=new SitePanel(this,pageCache,status::setText);
        site.start(approved,new Object(),()->canReviewSite(entry,version)&&navigation==liveRequest&&
            !TrackerBlocker.blocks(filterState(),approved.url));
    }
    private android.app.AlertDialog searchDialog;
    private void closeSearch(){
        if(imageReview!=null)imageReview.abandon();
        android.app.AlertDialog d=searchDialog;
        searchDialog=null;
        if(d!=null)d.dismiss();
    }
    private void protectChoice(Button button){
        button.setFilterTouchesWhenObscured(true);
        if(Build.VERSION.SDK_INT>=29)button.setOnTouchListener((v,e)->
            (e.getFlags()&MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)!=0);
    }
    private final InPage inPage=new InPage();
    private Messenger remote;private ViewportPlan plan,pendingPlan;
    private Frame frame;private final Frame[] cache=new Frame[TileCoverage.CAP];private int cacheCount,visibleY=-1;private final TileCoverage coverage=new TileCoverage();private int scrollDirection=1;
    private boolean renderPosted;private final Runnable renderTick=()->{renderPosted=false;requestIfNeeded(false,scrollDirection);};
    private int coalesced,dropped,cacheMoves,cacheMissMoves,renderCount;
    private final FrameTiming windowTiming=new FrameTiming(),gestureTiming=new FrameTiming();
    private HandlerThread metricsThread;private Window.OnFrameMetricsAvailableListener metricsListener;
    private boolean gestureRunning;private long lastVsync;
    private final Choreographer.FrameCallback gestureFrame=new Choreographer.FrameCallback(){@Override public void doFrame(long frameTimeNanos){if(!gestureRunning||closed)return;if(lastVsync>0)gestureTiming.record(frameTimeNanos-lastVsync,0);lastVsync=frameTimeNanos;Choreographer.getInstance().postFrameCallback(this);}};
    private long sentAt,workerMs,totalMs,decodeMs;
    private boolean pixelProbeDone,rawPixelCopy;
    private ManualAddress address;private TextView status;private Button back,next,tabsButton;private Viewport viewport;
    private static final class Frame {
        final Bitmap map;final ViewportPlan plan;final int start,pageHeight,epoch;
        final long sequence;
        Frame(Bitmap b,ViewportPlan p,int start,int ph,int epoch,long sequence){this.sequence=sequence;map=b;plan=p;this.start=start;pageHeight=ph;this.epoch=epoch;}
    }
    private final Messenger receiver=new Messenger(new Handler(Looper.getMainLooper()){
        @Override public void handleMessage(Message msg){
            if(msg.what==RenderService.HIT_RESULT){receiveHit(msg);return;}
            if(msg.what!=RenderService.FRAME)return;
            SharedMemory mem=null;
            try{
                Bundle d=msg.getData();mem=(SharedMemory)d.getParcelable(RenderService.MEM);int gen=d.getInt(RenderService.GEN,-1);
                if(closed||!waiting||gen!=pending||gen==hitRequest){dropped++;return;}
                if(pendingEpoch!=epoch){waiting=false;ui.removeCallbacks(watchdog);dropped++;requestIfNeeded(true,0);return;}
                final int e=pendingEpoch;final ViewportPlan p=pendingPlan;
                String error=d.getString(RenderService.ERR);
                
                if(error!=null||mem==null){
                    if(gen==replacementFrame&&error!=null&&mem==null&&frame!=null&&priorPaint>0&&
                            d.getLong(RenderService.RETAINED,0)==priorPaint&&frame.sequence==priorPaint)
                        revisionComplete();
                    failedFrame(gen,error==null?"Empty Blood frame. Reload.":error);return;
                }
                int w=d.getInt(RenderService.PXW),h=d.getInt(RenderService.PXH),ph=d.getInt(RenderService.HEIGHT),start=d.getInt(RenderService.Y);
                if(p==null||w!=p.pxW||h!=p.pxH||ph<p.cssH||ph>16384||start<0||start>Math.max(0,ph-p.cssH)||mem.getSize()!=(long)w*h*4){
                    failedFrame(gen,"Invalid Blood frame. Reload.");return;
                }
                if(decodeOutstanding){waiting=false;ui.removeCallbacks(watchdog);status.setText("Previous bitmap decode still finishing. Reload if needed.");return;}
                final long work=d.getLong(RenderService.WORK_MS,-1),sequence=d.getLong(RenderService.PAINT_SEQ,0);
                if(replacementFrame>=0&&(sequence<=priorPaint||remote==null||remote!=lastRenderer)){
                    failedFrame(gen,"Outdated replacement. Reload.");return;
                }
                final SharedMemory owned=mem;mem=null;decodeOutstanding=true;
                try {
                    decoder.execute(()->{
                        long begin=SystemClock.elapsedRealtime();Bitmap bmp=null;String fail=null;
                        try {bmp=decode(owned,w,h);}catch(Exception|OutOfMemoryError ex){fail="Bitmap allocation/decode failed. Reload.";}finally{owned.close();}
                        final Bitmap result=bmp;final String failure=fail;final long decodeTime=SystemClock.elapsedRealtime()-begin;
                        ui.post(()->{
                            decodeOutstanding=false;
                            if(closed||gen!=pending||!waiting||epoch!=e){if(result!=null)result.recycle();dropped++;if(!closed&&waiting&&gen==pending){waiting=false;ui.removeCallbacks(watchdog);}if(!closed&&!waiting&&remote!=null)requestIfNeeded(true,scrollDirection);return;}
                            waiting=false;ui.removeCallbacks(watchdog);
                            if(result==null){failedFrame(gen,failure);return;}
                            if(layoutFrame>=0){inPage.clear();updateNavigation();}
                            pageHeight=ph;desired=p.clampScroll(ph,desired);
                            insertFrame(new Frame(result,p,start,ph,e,sequence));revisionComplete();updateVisible();workerMs=work;totalMs=SystemClock.elapsedRealtime()-sentAt;decodeMs=decodeTime;renderCount++;
                            viewport.invalidate();showStatus();
                            requestIfNeeded(false,scrollDirection);
                        });
                    });
                }catch(RejectedExecutionException ex){decodeOutstanding=false;owned.close();failedFrame(gen,"Renderer decode unavailable.");}
            }catch(Exception|OutOfMemoryError ex){if(!closed)status.setText("Invalid frame. Reload.");}
            finally{if(mem!=null)mem.close();}
        }
    });
    Bitmap decode(SharedMemory mem,int w,int h)throws Exception{
        ByteBuffer raw=mem.mapReadOnly();Bitmap bmp=null;
        try{
            if(!pixelProbeDone){
                // Check actual Android native bitmap byte order and premultiplication first.
                Bitmap sample=Bitmap.createBitmap(2,1,Bitmap.Config.ARGB_8888);
                ByteBuffer bytes=ByteBuffer.allocateDirect(8);bytes.put(new byte[]{(byte)180,40,90,(byte)255,64,32,16,(byte)128}).rewind();
                sample.copyPixelsFromBuffer(bytes);
                int a=sample.getPixel(0,0),b=sample.getPixel(1,0);sample.recycle();
                rawPixelCopy=Color.red(a)==180&&Color.green(a)==40&&Color.blue(a)==90&&Color.alpha(a)==255&&Color.alpha(b)==128&&Math.abs(Color.red(b)-128)<=2&&Math.abs(Color.green(b)-64)<=2&&Math.abs(Color.blue(b)-32)<=2;
                pixelProbeDone=true;
            }
            if(rawPixelCopy){bmp=Bitmap.createBitmap(w,h,Bitmap.Config.ARGB_8888);bmp.copyPixelsFromBuffer(raw);}
            else{
                int[] pixels=new int[w*h];for(int i=0;i<pixels.length;i++){int r=raw.get()&255,g=raw.get()&255,bl=raw.get()&255,a=raw.get()&255;
                    if(a>0&&a<255){r=Math.min(255,(r*255+a/2)/a);g=Math.min(255,(g*255+a/2)/a);bl=Math.min(255,(bl*255+a/2)/a);}pixels[i]=(a<<24)|(r<<16)|(g<<8)|bl;}
                bmp=Bitmap.createBitmap(pixels,w,h,Bitmap.Config.ARGB_8888);
            }
            return bmp;
        }catch(Exception|OutOfMemoryError ex){if(bmp!=null)bmp.recycle();throw ex;}finally{SharedMemory.unmap(raw);}
    }
    private ArticleTiles article;
    private final Runnable watchdog=()->{waiting=false;pending=0;remote=null;if(replacementFrame>=0||article!=null)clearFrame();status.setText("Renderer timed out. Reload to reconnect.");if(bound){unbindService(this.connection);bound=false;}};
    private final ServiceConnection connection=new ServiceConnection(){
        public void onServiceConnected(ComponentName name,IBinder service){if(closed)return;if(service==null){onNullBinding(name);return;}ui.removeCallbacks(watchdog);remote=new Messenger(service);waiting=false;if(article!=null)clearFrame();requestIfNeeded(true,0);}
        public void onServiceDisconnected(ComponentName name){closeSearch();if(loadingImage){cancelFetch();updateChrome();}buttonListener=null;remote=null;waiting=false;pending=0;if(replacementFrame>=0||article!=null)clearFrame();ui.removeCallbacks(watchdog);status.setText("Renderer stopped. Reload to reconnect.");if(bound){unbindService(this);bound=false;}}
        public void onBindingDied(ComponentName name){onServiceDisconnected(name);}
        public void onNullBinding(ComponentName name){onServiceDisconnected(name);status.setText("Renderer failed to bind. Reload.");}
    };
    private int dp(float v){return (int)(v*getResources().getDisplayMetrics().density+0.5f);}
    @Override public void onCreate(Bundle state){
        super.onCreate(state);downloads=new DownloadPanel(this);getWindow().setStatusBarColor(ink);getWindow().setNavigationBarColor(ink);
        LinearLayout root=new LinearLayout(this);root.setOrientation(LinearLayout.VERTICAL);root.setBackgroundColor(paper);
        if(Build.VERSION.SDK_INT>=30)root.setOnApplyWindowInsetsListener((v,i)->{android.graphics.Insets s=i.getInsets(WindowInsets.Type.systemBars()|WindowInsets.Type.ime()|WindowInsets.Type.displayCutout());v.setPadding(s.left,s.top,s.right,s.bottom);return i;});
        setContentView(root);
        LinearLayout row=new LinearLayout(this);row.setPadding(dp(8),dp(6),dp(8),dp(4));row.setGravity(Gravity.CENTER_VERTICAL);
        address=new ManualAddress(this);
        address.setThreshold(2);
        address.setDropDownHeight(dp(224));
        address.setBackground(surface(0xfffffcf6,0xffd7d4c8,22));
        address.setPadding(dp(16),0,dp(8),0);
        address.setOnItemClickListener((parent,v,position,id)->{address.invalidateSource();status.setText("Press Go to open this address.");});
        address.setSingleLine();address.setHint("Search or enter address");address.setTextDirection(View.TEXT_DIRECTION_LTR);address.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(2049)});address.setSelectAllOnFocus(true);address.setTextColor(ink);address.setTextSize(16);address.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI);address.setImeOptions(EditorInfo.IME_ACTION_GO|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);address.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);address.setSaveEnabled(false);address.setContentDescription("HTTPS address or search query");
        row.addView(address,new LinearLayout.LayoutParams(0,dp(48),1));row.addView(button("Go",()->goAddress()),new LinearLayout.LayoutParams(dp(56),dp(48)));tabsButton=button("Tabs 1",()->chooseTab());tabsButton.setContentDescription("Manage tabs");row.addView(tabsButton,new LinearLayout.LayoutParams(dp(78),dp(48)));root.addView(row);
        address.setOnEditorActionListener((v,id,event)->{if(id==EditorInfo.IME_ACTION_GO||(event!=null&&event.getKeyCode()==KeyEvent.KEYCODE_ENTER&&event.getAction()==KeyEvent.ACTION_UP)){goAddress();return true;}return false;});
        LinearLayout nav=new LinearLayout(this);nav.setPadding(dp(8),dp(2),dp(8),dp(6));back=button("‹",()->move(-1));back.setContentDescription("Back");next=button("›",()->move(1));next.setContentDescription("Forward");
        nav.addView(back,new LinearLayout.LayoutParams(0,dp(48),1));nav.addView(next,new LinearLayout.LayoutParams(0,dp(48),1));reloadButton=button("Reload",this::reload);nav.addView(reloadButton,new LinearLayout.LayoutParams(0,dp(48),2));pagesButton=button("Pages",this::choosePage);nav.addView(pagesButton,new LinearLayout.LayoutParams(0,dp(48),2));Button menu=button("⋯",()->showMenu());menu.setContentDescription("Browser menu");nav.addView(menu,new LinearLayout.LayoutParams(0,dp(48),1));root.addView(nav);
        viewport=new Viewport();root.addView(viewport,new LinearLayout.LayoutParams(-1,0,1));
        status=new TextView(this);status.setTextSize(13);status.setGravity(Gravity.CENTER_VERTICAL);status.setTextColor(ink);status.setPadding(dp(10),dp(4),dp(10),dp(4));status.setMaxLines(2);status.setOnClickListener(v->showMetrics());status.setContentDescription("Renderer status. Tap for timing and pixel metrics.");root.addView(status,new LinearLayout.LayoutParams(-1,dp(38)));
        String saved=state==null?getPreferences(MODE_PRIVATE).getString(SESSION,null):state.getString(SESSION);
        browser=BrowserState.decode(saved);page=browser.active().current().route;desired=browser.active().current().scroll;liveHtml=browser.active().current().html;liveUrl=browser.active().current().url;
        updateChrome();status.setText("Starting isolated Blood renderer…");startMetrics();connect();
        pageCache=PageCache.android(getApplicationContext(),message->{
            if(!closed&&!privateMode())status.setText(message);
        });
        store=new SessionStore(this);
        if(getPreferences(MODE_PRIVATE).getBoolean(REMEMBER,false))restoreWeb(false);
        if(state==null)inspectExternal(getIntent());
        setIntent(new Intent(Intent.ACTION_MAIN));
    }
    private ExternalNavigation incoming;
    private android.app.AlertDialog externalDialog;
    private boolean resumed;
    private void discardExternal(){
        ExternalNavigation previous=incoming;
        incoming=null;
        if(previous!=null)previous.approve(false);
        android.app.AlertDialog prior=externalDialog;
        externalDialog=null;
        if(prior!=null)prior.dismiss();
    }
    private void inspectExternal(Intent intent){
        // Never replace one foreground confirmation with another under a user's finger.
        if(incoming!=null||externalDialog!=null){discardExternal();return;}
        if(privateMode()||browser.active().current().noStore||liveCancel!=null||closed)return;
        incoming=ExternalNavigation.inspect(intent,getPackageName());
    }
    @Override protected void onNewIntent(Intent intent){
        super.onNewIntent(intent);dismissTabs();addressEpoch++;address.invalidateSource();endSite();dismissValidation();if(runningValidation!=null){cancelFetch();updateChrome();}closeSearch();tapToken++;
        setIntent(new Intent(Intent.ACTION_MAIN));
        inspectExternal(intent);
        offerExternal();
    }
    @Override protected void onPostResume(){
        super.onPostResume();resumed=true;showCacheWarning();offerExternal();
    }
    private void offerExternal(){
        if(!resumed||restoring||incoming==null||externalDialog!=null)return;
        if(closed||isFinishing()||privateMode()||browser.active().current().noStore||liveCancel!=null){
            discardExternal();return;
        }
        final ExternalNavigation candidate=incoming;
        final BrowserState.Entry owner=browser.active().current();
        final int navigation=liveRequest,profile=profileEpoch;
        android.app.AlertDialog prompt=dialog().setTitle("Open external link?")
            .setMessage(candidate.origin+"\n\n"+candidate.address)
            .setPositiveButton("New tab",(d,which)->{
                if(incoming!=candidate||externalDialog!=d)return;
                boolean current=resumed&&!closed&&!isFinishing()&&!restoring&&!privateMode()&&
                    liveCancel==null&&navigation==liveRequest&&profile==profileEpoch&&
                    browser.active().current()==owner&&!owner.noStore;
                incoming=null;
                RouteGate.Approved approved=candidate.approve(current);
                if(approved==null)return;
                if(TrackerBlocker.blocks(filterState(),approved.url)){
                    status.setText("Navigation blocked by tracker filter.");return;
                }
                saveScroll();
                if(!browser.newTab()){status.setText("Close a tab first.");return;}
                // Bind privacy to the reviewed input before a redirect can drop the query.
                boolean transientInput=approved.url.getRawQuery()!=null;
                cancelFetch();activate();loadNetwork(approved,transientInput);
            }).setNegativeButton("Cancel",null).create();
        externalDialog=prompt;
        prompt.setOnDismissListener(d->{
            if(externalDialog==d)externalDialog=null;
            if(incoming==candidate){incoming=null;candidate.approve(false);}
        });
        prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prompt.show();
        Button open=prompt.getButton(android.app.AlertDialog.BUTTON_POSITIVE);
        protectChoice(open);
        TextView message=prompt.findViewById(android.R.id.message);
        if(message!=null)message.setTextDirection(View.TEXT_DIRECTION_LTR);
    }
    private void saveScroll(){browser.scroll(desired);}
    private void persist(){
        saveScroll();
        if(privateMode()||restoring)return;
        getPreferences(MODE_PRIVATE).edit().putString(SESSION,browser.encode()).apply();
        if(!remember)return;
        try{
            byte[] payload=browser.snapshot();
            if(queuedWrite!=null)queuedWrite.cancel(false);
            queuedWrite=SessionStore.IO.submit(()->{
                try{store.write(payload);getPreferences(MODE_PRIVATE).edit().putBoolean(REMEMBER,true).remove(SessionStore.PAUSED).apply();
                    ui.post(()->{if(!closed&&remember&&"Saving encrypted tabs…".contentEquals(status.getText()))status.setText("Encrypted tabs saved.");});}
                catch(Exception failure){ui.post(()->{if(!closed&&remember)status.setText("Could not save encrypted session.");});}
                finally{java.util.Arrays.fill(payload,(byte)0);}
            });
        }catch(java.io.IOException invalid){status.setText("Could not encode session.");}
    }
    private void restoreWeb(boolean manual){
        if(closed||restoring||privateMode()||remember)return;
        final SharedPreferences prefs=getPreferences(MODE_PRIVATE);
        final int profile=profileEpoch;
        restoring=true;
        final int request=liveRequest;
        final String typed=address.getText().toString();
        final BrowserState original=browser;
        final String local=browser.encode();
        SessionStore.IO.execute(()->{
            BrowserState result=null;
            try{result=SessionStore.restore(prefs,manual,store::read);}catch(Exception unavailable){}
            final BrowserState recovered=result;
            ui.post(()->{
                if(closed)return;
                restoring=false;
                ui.post(this::offerExternal);
                if(profile!=profileEpoch||request!=liveRequest||privateMode()||browser!=original||
                    !local.equals(browser.encode())||!typed.contentEquals(address.getText())||
                    remember||isFinishing()||!SessionStore.restorePending(prefs))return;
                if(recovered==null){status.setText("Encrypted restore paused. Use Encrypted web tabs to retry.");return;}
                revokeCache(false);remember=true;browser=recovered;activate();
            });
        });
    }
    private android.app.AlertDialog.Builder dialog(){
        return new android.app.AlertDialog.Builder(this){
            @Override public android.app.AlertDialog show(){
                android.app.AlertDialog dialog=create();
                if(privateMode()||browser.active().current().noStore)dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                dialog.show();return dialog;
            }
        };
    }
    private void sessionOptions(){
        if(restoring||privateMode())return;
        boolean exists=getPreferences(MODE_PRIVATE).getBoolean(REMEMBER,false);
        android.app.AlertDialog.Builder d=dialog().setTitle("Encrypted web tabs")
            .setNegativeButton("Cancel",null);
        if(remember||exists){
            d.setMessage((remember?"":"Restore replaces your open tabs. Saved pages wait for Reload.\n\n")+"Forget saved web addresses, history, group names and web bookmarks on this device? Open tabs stay in memory. Local pages are kept.")
             .setPositiveButton("Forget", (x,y)->{
                cancelFetch();updateChrome();revokeCache(false);remember=false;browser.clearWebBookmarks();refreshSuggestions();
                SessionStore.IO.execute(()->{
                    try{store.forget();getPreferences(MODE_PRIVATE).edit().remove(REMEMBER).remove(SessionStore.PAUSED).apply();
                        ui.post(()->{if(!closed)status.setText("Saved web session removed.");});}
                    catch(Exception error){ui.post(()->{if(!closed)status.setText("Could not remove saved session.");});}
                });
             });
            if(!remember)d.setNeutralButton("Restore tabs",(x,y)->{if(!closed&&!privateMode()&&!restoring&&!remember){cancelFetch();hideKeyboard();restoreWeb(true);}});
        }else d.setMessage("Remember normal tabs, including full URLs, searches, group names and web bookmarks, encrypted on this device. No page bodies. Restored pages wait for Reload.")
            .setPositiveButton("Enable",(x,y)->{remember=true;persist();status.setText("Saving encrypted tabs…");});
        d.show();
    }
    private void togglePrivate(){
        revokeCache(false);profileEpoch++;importing=false;pendingSource=null;
        if(exporting!=null)exporting.set(true);
        hideKeyboard();cancelFetch();persist();browser.active().discardTransient();
        if(privateMode()){
            browser=normal;normal=null;
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }else{
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            normal=browser;browser=new BrowserState();
        }
        activate();
        showCacheWarning();
    }
    private void showCacheWarning(){
        if(!privateMode()&&pageCache.needsCleanup())
            status.setText("Check cache cleanup in the menu. Files may remain.");
    }
    @Override protected void onSaveInstanceState(Bundle b){persist();b.putString(SESSION,(privateMode()?normal:browser).encode());super.onSaveInstanceState(b);}
    private LocalInteraction interaction;
    private void endInteraction(){
        if(interaction!=null){interaction.close();interaction=null;}
    }
    private void startInteraction(){
        if(!resumed||closed||privateMode()||isFinishing()||restoring||!isLocal()||
                liveCancel!=null||Build.VERSION.SDK_INT<29)return;
        endInteraction();
        final int bound=epoch;
        interaction=new LocalInteraction(this,decoder,()->resumed&&!closed&&!privateMode()&&
                !isFinishing()&&epoch==bound&&isLocal()&&liveCancel==null);
        interaction.show();
    }
    @Override protected void onPause(){endInteraction();dismissHistoryPreview();dismissTabs();addressEpoch++;address.invalidateSource();endSite();dismissValidation();if(runningValidation!=null){cancelFetch();updateChrome();}buttonListener=null;resumed=false;settleFractional();closeCacheOptions();tapToken++;closeSearch();if(loadingImage){cancelFetch();updateChrome();}super.onPause();}
    @Override protected void onStop(){revokeCache(false);downloads.onStop();discardExternal();stopGestureMetrics();cancelRenderTick();if(liveCancel!=null){cancelFetch();updateChrome();status.setText("Request canceled while app backgrounded.");}persist();super.onStop();}
    private android.graphics.drawable.GradientDrawable surface(int color,int line,int radius){
        android.graphics.drawable.GradientDrawable bg=new android.graphics.drawable.GradientDrawable();
        bg.setColor(color);bg.setCornerRadius(dp(radius));bg.setStroke(dp(1),line);return bg;
    }
    private Button button(String text,Runnable action){Button b=new Button(this);b.setText(text);b.setMinWidth(0);b.setMinimumWidth(0);b.setPadding(dp(3),0,dp(3),0);b.setSingleLine();b.setTextSize(14);b.setAllCaps(false);boolean go="Go".equals(text);
        boolean arrow="‹".equals(text)||"›".equals(text)||"⋯".equals(text);
        if(arrow)b.setTextSize(25);
        b.setTextColor(new android.content.res.ColorStateList(new int[][]{new int[]{-android.R.attr.state_enabled},new int[]{}},new int[]{0xff988e85,go?Color.WHITE:ink}));
        b.setBackground(new android.graphics.drawable.InsetDrawable(
            new android.graphics.drawable.RippleDrawable(android.content.res.ColorStateList.valueOf(0x26777666),
                surface(go?accent:paper,go?accent:paper,20),null),dp(3),dp(3),dp(3),dp(3)));
        b.setStateListAnimator(null);
        b.setOnClickListener(v->action.run());return b;}
    private void connect(){if(closed||bound)return;bound=bindService(new Intent(this,RenderService.class),connection,Context.BIND_AUTO_CREATE);if(!bound)status.setText("Could not start Blood renderer. Reload.");else{ui.removeCallbacks(watchdog);ui.postDelayed(watchdog,15000);}}
    private void goAddress(){
        boolean entered=address.consumeDirect()&&resumed&&!privateMode()&&!restoring&&!browser.active().current().noStore;
        directDocument=null;
        String raw=address.getText().toString();if(raw.length()>2048){status.setText("Address too long.");return;}int id=Pages.index(raw);
        if(id>=0){hideKeyboard();navigate(id);return;}
        try{
            RouteGate.Approved approved=RouteGate.fromUserGo(raw);
            boolean protect=browser.active().current().noStore&&(approved.url.toASCIIString().equals(liveUrl)||approved.url.getRawQuery()!=null);
            hideKeyboard();
            loadNetwork(approved,protect,false,entered&&raw.equals(approved.url.toASCIIString()));
        }
        catch(java.io.IOException e){cancelFetch();updateChrome();status.setText("Enter a public HTTPS address or search words. Use search: for ambiguous text.");}
    }
    private void hideKeyboard(){((InputMethodManager)getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(address.getWindowToken(),0);address.clearFocus();}
    private void cancelFetch(){
        cancelHistoryExport();
        endSite();dismissValidation();
        if(validationLive!=null){validationLive.set(false);validationLive=null;}
        if(runningValidation!=null){runningValidation.close();runningValidation=null;}
        if(activeImage!=null){cancelReview(imageOwner,(int)activeImage.generation,activeImage.ticket);activeImage=null;imageOwner=null;}
        buttonListener=null;loadingImage=false;protectRequest=false;liveRequest++;if(fetchTimeout!=null){ui.removeCallbacks(fetchTimeout);fetchTimeout=null;}if(liveCancel!=null){liveCancel.cancel();liveCancel=null;}if(fetchJob!=null){fetchJob.cancel(true);fetchJob=null;}fetcher.getQueue().clear();}
    private String routeTitle(int id){return id==BrowserState.LIVE?"example.com":Pages.TITLES[id];}
    private String entryTitle(BrowserState.Entry e){return e.route==BrowserState.LIVE?RouteGate.label(e.url):Pages.TITLES[e.route];}
    private String title(){return entryTitle(browser.active().current());}
    private boolean bookmarkable(){return page<BrowserState.LOCAL_COUNT||RouteGate.knownExample(liveUrl);}
    private int filterState(){return TrackerBlocker.state(getPreferences(MODE_PRIVATE).getInt("tracker-filter",0));}
    private void trackingOptions(){
        int old=filterState();
        boolean installed=old!=TrackerBlocker.ABSENT;
        boolean active=old==TrackerBlocker.ENABLED;
        android.app.AlertDialog.Builder d=dialog().setTitle("Tracker filter")
            .setMessage("Built-in list of "+TrackerBlocker.ruleCount()+" hosts. Blocks navigation to listed hosts in normal and private tabs. No scripts or updates. "+
                (active?"Enabled.":installed?"Disabled.":"Not installed."))
            .setPositiveButton(!installed?"Install":active?"Disable":"Enable",(x,y)->setFilter(!installed?TrackerBlocker.install(old):active?TrackerBlocker.disable(old):TrackerBlocker.enable(old)))
            .setNegativeButton("Cancel",null);
        if(installed)d.setNeutralButton("Remove",(x,y)->setFilter(TrackerBlocker.remove(old)));
        d.show();
    }
    private android.app.AlertDialog cacheDialog;
    private void closeCacheOptions(){
        android.app.AlertDialog old=cacheDialog;
        cacheDialog=null;
        if(old!=null)old.dismiss();
    }
    private void revokeCache(boolean explicit){
        endSite();dismissValidation();if(runningValidation!=null){cancelFetch();updateChrome();}
        closeCacheOptions();
        pageCache.disable(explicit);
    }
    private boolean consumeChoice(android.content.DialogInterface choice,int profile,int token){
        if(choice!=cacheDialog||cacheDialog==null||!cacheDialog.isShowing())return false;
        cacheDialog=null;
        return resumed&&!closed&&!privateMode()&&profile==profileEpoch&&token==tapToken&&!pageCache.busy();
    }
    private android.app.AlertDialog validationDialog;
    private UserRevalidation offeredValidation,runningValidation;
    private void dismissValidation(){
        android.app.AlertDialog old=validationDialog;
        validationDialog=null;
        if(offeredValidation!=null){offeredValidation.close();offeredValidation=null;}
        if(old!=null)old.dismiss();
    }
    private boolean cacheReviewable(BrowserState.Entry entry,CacheOwner owner){
        return !closed&&resumed&&!isFinishing()&&!privateMode()&&!isLocal()&&liveCancel==null&&
            owner!=null&&owner==pageCache.owner()&&owner.session.active()&&entry.cacheSession==owner.session&&entry.cacheRecord!=null&&
            entry==browser.active().current()&&entry.fromCache&&!entry.noStore&&liveHtml!=null&&
            liveHtml==entry.html&&liveUrl!=null&&liveUrl.equals(entry.url);
    }
    private void reviewCached(BrowserState.Entry entry,int version){
        final CacheOwner owner=pageCache.owner();
        if(version!=epoch||!cacheReviewable(entry,owner))return;
        final RouteGate.Approved route;
        try{route=RouteGate.approveUrl(liveUrl);}catch(java.io.IOException denied){return;}
        if(TrackerBlocker.blocks(filterState(),route.url)||!route.url.toASCIIString().equals(liveUrl))return;
        dismissValidation();
        final int nav=liveRequest,token=tapToken;
        final java.util.concurrent.atomic.AtomicBoolean current=new java.util.concurrent.atomic.AtomicBoolean(true);
        final UserRevalidation review=UserRevalidation.prepareDocument(owner,route,true,false,false,current::get,entry.cacheRecord);
        if(review==null)return;
        String address=review.reviewUrl();
        if(address==null||!address.equals(liveUrl)){review.close();return;}
        android.app.AlertDialog prompt=dialog().setTitle("Check cached version?")
            .setMessage(address+"\n\nIf the cached entry expired and still has a version identifier, send it to this site once. The site can recognize your earlier visit and may replace this page. Otherwise no request is sent.")
            .setNegativeButton("Cancel",null)
            .setPositiveButton("Check once",(d,i)->{
                if(d!=validationDialog||!validationDialog.isShowing()||offeredValidation!=review)return;
                if(!linkCurrent(version,token,nav)||!cacheReviewable(entry,owner)||
                   TrackerBlocker.blocks(filterState(),route.url)||!review.confirmDocument(true)){
                    dismissValidation();return;
                }
                offeredValidation=null;
                dismissValidation();
                validatePage(review,owner,route,entry,version,current);
            }).create();
        validationDialog=prompt;offeredValidation=review;
        prompt.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        prompt.setOnDismissListener(d->{if(validationDialog==d)dismissValidation();});
        prompt.show();protectChoice(prompt.getButton(-1));
        TextView text=prompt.findViewById(android.R.id.message);
        if(text!=null)text.setTextDirection(View.TEXT_DIRECTION_LTR);
    }
    private java.util.concurrent.atomic.AtomicBoolean validationLive;
    private void validatePage(UserRevalidation review,CacheOwner owner,RouteGate.Approved route,
                              BrowserState.Entry entry,int version,java.util.concurrent.atomic.AtomicBoolean current){
        cancelFetch();
        final Object expectedRecord=entry.cacheRecord;
        final CacheOwner.ValidationWire wire=pageCache.validationWire;
        validationLive=current;runningValidation=review;
        final int gen=liveRequest;
        final BrowserState.Tab target=browser.active();
        liveCancel=review.cancellation();
        updateChrome();status.setText("Checking cached version…");
        fetchTimeout=()->{
            if(!closed&&gen==liveRequest&&runningValidation==review){
                cancelFetch();updateChrome();status.setText("Version check timed out. Prior page retained.");
            }
        };
        ui.postDelayed(fetchTimeout,15000);
        try{fetchJob=fetcher.submit(()->{
            UserRevalidation.Document decoded=null;
            try{decoded=review.load(wire);}catch(Exception rejected){/* keep previous document */}
            final UserRevalidation.Document received=decoded;
            ui.post(()->{
                boolean transferred=false;
                try{
                    if(closed||gen!=liveRequest||runningValidation!=review)return;
                    if(received==null||!current.get()||epoch!=version||!resumed||isFinishing()||
                       privateMode()||target!=browser.active()||entry!=target.current()||liveHtml!=entry.html||
                       !owner.session.active()||owner!=pageCache.owner()||entry.cacheSession!=owner.session||
                       expectedRecord!=entry.cacheRecord||(received.fromCache&&received.recordIdentity!=expectedRecord)||
                       !received.url.equals(liveUrl)||TrackerBlocker.blocks(filterState(),route.url)){
                        cancelFetch();updateChrome();
                        status.setText("No validation result. Prior page retained. Reload to request a new copy.");
                        return;
                    }
                    commitNetwork(gen,target,received.url,received.html,received.noStore,false,received.fromCache,received.recordIdentity);
                    transferred=target.current().html==received.html;
                }finally{
                    if(!transferred&&received!=null)java.util.Arrays.fill(received.html,(byte)0);
                    if(!closed)pageCache.checkAfterUse(owner);
                }
            });
        });}catch(RejectedExecutionException busy){
            cancelFetch();updateChrome();status.setText("Previous request still running. Try later.");
        }
    }

    private void cacheOptions(){
        closeCacheOptions();
        if(closed||!resumed||privateMode())return;
        if(pageCache.busy()){status.setText("Updating cache. Try again shortly.");return;}
        final int profile=profileEpoch,token=tapToken;
        final boolean enabled=pageCache.enabled();
        android.content.DialogInterface.OnClickListener clear=(d,i)->{
            if(consumeChoice(d,profile,token)){
                cancelFetch();updateChrome();revokeCache(true);
            }
        };
        android.app.AlertDialog.Builder options=dialog().setTitle("Encrypted page cache")
            .setNegativeButton("Cancel",null);
        if(enabled)options.setMessage("Reuse up to four fresh public pages. Reload always checks the site. Turning off clears these files. Open tabs stay in memory.")
            .setPositiveButton("Turn off and clear",clear);
        else if(pageCache.needsCleanup())options.setMessage("Files may remain. Retry cleanup before enabling storage.")
            .setNeutralButton("Clear files",clear);
        else options.setMessage("Reuse up to four fresh public pages for up to 5 minutes. Stores up to 128 KiB encrypted on this device. The cache index stays in memory. Clears on leaving the app or entering private tabs. No private pages or searches.")
            .setNeutralButton("Clear files",clear)
            .setPositiveButton("Enable",(d,i)->{
                if(consumeChoice(d,profile,token)){
                    if(liveCancel!=null){status.setText("Finish the request before enabling the cache.");return;}
                    pageCache.enable();
                }
            });
        android.app.AlertDialog shown=cacheDialog=options.show();
        shown.setOnDismissListener(d->{if(cacheDialog==d)cacheDialog=null;});
        if(!enabled)protectChoice(shown.getButton(-3));
        protectChoice(shown.getButton(-1));
    }
    private void setFilter(int value){
        revokeCache(false);
        getPreferences(MODE_PRIVATE).edit().putInt("tracker-filter",value).apply();
        if(liveCancel!=null){cancelFetch();updateChrome();}
        status.setText(value==TrackerBlocker.ENABLED?"Tracker filter enabled.":value==TrackerBlocker.ABSENT?"Tracker filter removed.":"Filter installed and disabled.");
    }
    private void loadNetwork(RouteGate.Approved approved,boolean protect){
        loadNetwork(approved,protect,false);
    }
    private void loadNetwork(RouteGate.Approved approved,boolean protect,boolean forceReload){
        loadNetwork(approved,protect,forceReload,false);
    }
    private void loadNetwork(RouteGate.Approved approved,boolean protect,boolean forceReload,boolean entered){
        if(pageCache.reserved()){endSite();status.setText("Site session ending. Try again.");return;}
        if(TrackerBlocker.blocks(filterState(),approved.url)){cancelFetch();updateChrome();status.setText("Navigation blocked by tracker filter.");return;}
        cancelFetch();protectRequest=protect;final int gen=liveRequest;final BrowserState.Tab target=browser.active();final SecureHttps.Cancellation cancellation=new SecureHttps.Cancellation();liveCancel=cancellation;
        final int sourceEpoch=addressEpoch;
        final CacheOwner lease=privateMode()?null:pageCache.owner();
        updateChrome();status.setText("Requesting "+approved.origin+" · public HTTPS only…");
        fetchTimeout=()->{if(!closed&&gen==liveRequest){cancelFetch();updateChrome();status.setText("Request timed out; prior page retained.");}};ui.postDelayed(fetchTimeout,15000);
        try{fetchJob=fetcher.submit(()->{
            try{
                CachedPage response=CachedPage.load(lease,approved,forceReload,protect,cancellation);
                ui.post(()->{
                    if(closed||gen!=liveRequest||browser.active()!=target||liveCancel!=cancellation)return;
                    if(lease!=null&&lease!=pageCache.owner()||TrackerBlocker.blocks(filterState(),approved.url)){
                        cancelFetch();updateChrome();return;
                    }
                    if(response.fromCache&&(privateMode()||protect||forceReload||lease==null||!lease.session.active())){
                        cancelFetch();updateChrome();status.setText("Cached page unavailable. Reload.");return;
                    }
                    boolean direct=entered&&sourceEpoch==addressEpoch&&resumed&&response.direct&&!privateMode()&&!protect&&!forceReload;
                    commitNetwork(gen,target,response.url,response.html,response.noStore,
                        !response.fromCache&&response.imageAllowed,response.fromCache,response.recordIdentity);
                    if(direct&&liveHtml==response.html)directDocument=liveHtml;
                });
            }catch(Exception e){final String reason=NetworkDocument.failure(e);ui.post(()->{if(!closed&&gen==liveRequest){cancelFetch();updateChrome();status.setText(reason+" Prior page retained.");}});}
            finally{if(lease!=null)ui.post(()->{if(!closed)pageCache.checkAfterUse(lease);});}
        });}catch(RejectedExecutionException e){cancelFetch();updateChrome();status.setText("Previous resolver busy. Try again later.");}
    }
    private void commitNetwork(int gen,BrowserState.Tab target,String finalUrl,byte[] bytes,boolean noStore){
        commitNetwork(gen,target,finalUrl,bytes,noStore,false);
    }
    private void commitNetwork(int gen,BrowserState.Tab target,String finalUrl,byte[] bytes,boolean noStore,boolean imageAllowed){
        commitNetwork(gen,target,finalUrl,bytes,noStore,imageAllowed,false,null);
    }
    private void commitNetwork(int gen,BrowserState.Tab target,String finalUrl,byte[] bytes,boolean noStore,boolean imageAllowed,boolean fromCache,Object recordIdentity){
        if(closed||gen!=liveRequest||browser.active()!=target||liveCancel==null)return;
        saveScroll();
        boolean committed=browser.navigateNetwork(finalUrl,bytes,protectRequest||noStore);
        cancelFetch();
        if(!committed){updateChrome();status.setText("Response rejected. Prior page retained.");return;}
        target.current().fromCache=fromCache;
        target.current().cacheRecord=fromCache?recordIdentity:null;
        target.current().cacheSession=fromCache&&pageCache.owner()!=null?pageCache.owner().session:null;
        target.current().imageEligible=!fromCache&&imageAllowed&&!privateMode()&&!target.current().noStore;
        activate();
        if(remote==null){if(bound){unbindService(connection);bound=false;}connect();}
    }
    private void choosePage(){if(!isLocal()){showLinks();return;}localPages();}
    private void localPages(){dialog().setTitle("Local Blood pages").setItems(Pages.TITLES,(dialog,which)->navigate(which)).setNegativeButton("Cancel",null).show();}
    private android.app.AlertDialog tabDialog;
    private void dismissTabs(){
        android.app.AlertDialog current=tabDialog;tabDialog=null;
        if(current!=null)current.dismiss();
    }
    private static String isolatedName(String label){return "\u2068"+label+"\u2069";}
    private final class TabChoice {
        final BrowserState profile=browser;
        final BrowserState.Tab selected=browser.active();
        final BrowserState.Entry document=selected.current();
        final int version=epoch,token=tapToken,nav=liveRequest;
        boolean current(){
            return resumed&&!closed&&!isFinishing()&&!restoring&&version==epoch&&token==tapToken&&nav==liveRequest&&
                browser==profile&&selected==browser.active()&&selected.current()==document&&incoming==null&&externalDialog==null&&
                !pageCache.reserved()&&searchDialog==null&&imageReview==null;
        }
        boolean take(android.content.DialogInterface from){
            if(tabDialog==null||tabDialog!=from||!tabDialog.isShowing()||!current())return false;
            dismissTabs();return true;
        }
        android.app.AlertDialog open(android.app.AlertDialog.Builder builder){
            dismissTabs();
            android.app.AlertDialog d=builder.create();
            tabDialog=d;
            d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            View decor=d.getWindow().getDecorView();
            decor.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            if(Build.VERSION.SDK_INT>=30)decor.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
            d.setOnDismissListener(x->{if(tabDialog==d)tabDialog=null;});
            d.show();
            if(d.getListView()!=null)d.getListView().setFilterTouchesWhenObscured(true);
            for(int i=-3;i<=-1;i++)if(d.getButton(i)!=null)protectChoice(d.getButton(i));
            return d;
        }
        void list(){
            int[] order=profile.groupOrder();
            String[] rows=new String[order.length+1];
            for(int i=0;i<order.length;i++){
                BrowserState.Tab t=profile.tab(order[i]);
                String group=t.group().isEmpty()?"":isolatedName(t.group())+" · ";
                rows[i]=(t==selected?"✓ ":"")+group+(order[i]+1)+" · "+(t.current().noStore?"Not saved":entryTitle(t.current()));
            }
            rows[order.length]="Manage tab groups";
            open(dialog().setTitle((privateMode()?"Private tabs ":"Tabs ")+profile.size()+"/"+BrowserState.MAX_TABS)
                .setItems(rows,(d,i)->{
                    if(i<0||i>=rows.length||!take(d))return;
                    if(i==order.length)groups();else switchTab(order[i]);
                })
                .setPositiveButton("New tab",(d,i)->{
                    if(!take(d))return;
                    saveScroll();if(browser.newTab()){cancelFetch();activate();}else status.setText("Six-tab limit. Close a tab first.");
                })
                .setNeutralButton("Close current",(d,i)->{
                    if(!take(d))return;
                    saveScroll();cancelFetch();browser.closeActive();activate();
                }).setNegativeButton("Cancel",null));
        }
        void changed(){persist();list();}
        void groups(){
            java.util.ArrayList<String> labels=new java.util.ArrayList<>();
            java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
            labels.add("Create group");actions.add(()->edit(false));
            for(String label:profile.groups())if(!selected.group().equals(label)){
                labels.add("Move tab to "+isolatedName(label));
                actions.add(()->{if(profile.groupCurrent(label,false))changed();});
            }
            if(!selected.group().isEmpty()){
                labels.add("Rename group");actions.add(()->edit(true));
                labels.add("Remove tab from group");actions.add(()->{profile.leaveGroup();changed();});
                labels.add("Ungroup all in "+isolatedName(selected.group()));
                actions.add(()->{
                    open(dialog().setTitle("Ungroup these tabs?").setMessage("All tabs stay open.")
                        .setPositiveButton("Ungroup",(d,i)->{if(take(d)&&profile.changeGroup("",true))changed();})
                        .setNegativeButton("Cancel",null));
                });
            }
            open(dialog().setTitle("Group current tab").setItems(labels.toArray(new String[0]),(d,i)->{
                if(i>=0&&i<actions.size()&&take(d))actions.get(i).run();
            }).setNegativeButton("Back",(d,i)->{if(take(d))list();}));
        }
        void edit(boolean rename){
            EditText name=new EditText(MainActivity.this);
            name.setHint("Group name");name.setSingleLine(true);name.setSaveEnabled(false);
            name.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
            name.setImeOptions(EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING|EditorInfo.IME_FLAG_NO_EXTRACT_UI);
            name.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(81)});
            name.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
            if(rename){name.setText(selected.group());name.selectAll();}
            android.app.AlertDialog d=open(dialog().setTitle(rename?"Rename group":"Create group")
                .setMessage(privateMode()?"Private groups stay in memory.":remember?"Names are saved with encrypted tabs.":"Names stay in memory unless you enable encrypted tabs.")
                .setView(name).setPositiveButton("Save",null).setNegativeButton("Cancel",null));
            d.setOnDismissListener(x->{name.getText().clear();if(tabDialog==d)tabDialog=null;});
            d.getButton(-1).setOnClickListener(v->{
                if(tabDialog!=d||!d.isShowing()||!current())return;
                String label=name.getText().toString();
                if(!(rename?profile.changeGroup(label,false):profile.groupCurrent(label,true))){
                    name.setError("Use a unique name of 1–32 characters without outer spaces.");return;
                }
                dismissTabs();changed();
            });
            name.requestFocus();
        }
    }
    private void chooseTab(){
        if(!new TabChoice().current()){
            if(restoring)status.setText("Wait for tab restore.");
            return;
        }
        // Retire a pending hit even if its result arrives after the picker closes.
        tapToken++;buttonListener=null;pendingSubmit=null;
        new TabChoice().list();
    }
    private void switchTab(int id){if(id==browser.activeIndex())return;saveScroll();cancelFetch();if(browser.select(id))activate();}
    private void showLinks(){
        if(liveHtml==null){status.setText("Reload this page to list links.");return;}
        final BrowserState.Entry entry=browser.active().current();
        final int version=epoch;
        final byte[] source=liveHtml;final String base=liveUrl;
        decoder.execute(()->{
            java.util.List<NetworkDocument.Link> links=NetworkDocument.links(base,source);
            ui.post(()->{
                if(closed||isFinishing()||version!=epoch||entry!=browser.active().current())return;
                if(links.isEmpty()){status.setText("No supported HTTPS links found.");return;}
                String[] rows=new String[links.size()];
                for(int i=0;i<rows.length;i++){
                    NetworkDocument.Link link=links.get(i);
                    rows[i]=link.route.origin+"\n"+link.title;
                }
                dialog().setTitle("Page links").setItems(rows,(d,i)->{
                    if(version==epoch&&entry==browser.active().current())confirmLink(links.get(i).route,version,tapToken,liveRequest);
                }).setNegativeButton("Close",null).show();
            });
        });
    }
    private boolean linkCurrent(int version,int token,int navigation){
        return tabDialog==null&&!pageCache.reserved()&&replacementFrame<0&&!closed&&!isFinishing()&&version==epoch&&token==tapToken&&navigation==liveRequest&&liveCancel==null;
    }
    private void confirmLink(RouteGate.Approved link,int version,int token,int navigation){
        if(!linkCurrent(version,token,navigation))return;
        final boolean transientSource=browser.active().current().noStore;
        dialog().setTitle("Open HTTPS link?").setMessage(link.url.toASCIIString())
            .setPositiveButton("Open",(x,y)->{if(linkCurrent(version,token,navigation))loadNetwork(link,transientSource);})
            .setNeutralButton("New tab",(x,y)->{
                if(!linkCurrent(version,token,navigation))return;
                saveScroll();
                if(!browser.newTab()){status.setText("Close a tab first.");return;}
                cancelFetch();activate();loadNetwork(link,transientSource);
            }).setNegativeButton("Cancel",null).show();
    }
    // A document-bound internal event receiver. No production runtime is installed yet.
    private java.util.function.Consumer<String> buttonListener;
    private boolean requestedButton;
    private long requestedPaint;
    private SubmitReview pendingSubmit;
    private final class SubmitReview {
        final BrowserState.Entry entry=browser.active().current();
        final byte[] source=liveHtml;
        final String url=liveUrl;
        final Messenger owner=remote;
        final long paint=frame.sequence;
        final int scroll=visibleY;
        boolean current(){
            // Reuse the fresh-document policy bit. Do not grant the shortcut on
            // cache, CSP, no-store, private or superseded documents.
            return imagePage()&&!entry.fromCache&&browser.active().current()==entry&&
                liveHtml==source&&liveUrl.equals(url)&&remote==owner&&
                frame!=null&&frame.sequence==paint&&frame.epoch==epoch&&paint>0&&
                visibleY==scroll&&desired==scroll&&frame.start==scroll&&
                !waiting&&!decodeOutstanding&&liveCancel==null;
        }
    }
    private boolean armButton(int version,Messenger owner,byte[] source,java.util.function.Consumer<String> listener){
        if(pageCache.reserved()||replacementFrame>=0||listener==null||buttonListener!=null||version!=epoch||owner==null||owner!=remote||owner!=lastRenderer||
           privateMode()||isLocal()||!resumed||closed||isFinishing()||liveCancel!=null||waiting||decodeOutstanding||
           frame==null||frame.epoch!=epoch||frame.sequence<=0||source==null||source!=liveHtml||
           source!=browser.active().current().html||browser.active().current().fromCache||browser.active().current().noStore)return false;
        buttonListener=listener;
        return true;
    }
    private void hitLink(float x,float y){
        if(replacementFrame>=0||closed||isLocal()||liveHtml==null||liveCancel!=null||remote==null||remote!=lastRenderer||
           frame==null||frame.epoch!=epoch||waiting||decodeOutstanding||desired!=visibleY||visibleY!=frame.start)return;
        ViewportPlan p=frame.plan;
        int w=viewport.getWidth(),h=viewport.getHeight();
        if(pageHeight>p.cssH&&x>=w-dp(4))return;
        int cx=HitCoordinates.css(x,w,p.displayWidth(w),p.pxW,p.scaleQ,p.cssW);
        int cy=HitCoordinates.css(y,h,p.displayHeight(h),p.pxH,p.scaleQ,p.cssH);
        if(cx<0||cy<0)return;
        lookup(false,cx,cy);
    }
    private void lookup(boolean form,int cx,int cy){lookup(form,cx,cy,false);}
    private void lookup(boolean form,int cx,int cy,boolean image){
        if(tabDialog!=null||pageCache.reserved()||replacementFrame>=0||closed||isLocal()||liveHtml==null||liveCancel!=null||remote==null||remote!=lastRenderer||
           frame==null||frame.epoch!=epoch||waiting||decodeOutstanding||desired!=visibleY||visibleY!=frame.start){
            if(form||image)status.setText("Wait for the page to finish rendering.");
            return;
        }
        ViewportPlan p=frame.plan;
        if(image&&!canReviewImage()){status.setText("No further images available for this page.");return;}
        if(imageReview!=null)closeSearch();
        requestedForm=form;requestedImage=image;
        requestedButton=!form&&!image&&buttonListener!=null;
        requestedPaint=frame.sequence;
        pendingSubmit=null;
        if(!form&&!image&&!requestedButton&&imagePage()){
            SubmitReview candidate=new SubmitReview();
            if(candidate.current())pendingSubmit=candidate;
        }
        hitToken=tapToken;hitNavigation=liveRequest;hitRequest=++serial;
        pending=hitRequest;pendingEpoch=epoch;pendingStart=visibleY;waiting=true;
        Bundle b=new Bundle();
        b.putInt(RenderService.GEN,pending);b.putInt(RenderService.DOC,epoch);b.putInt(RenderService.PAGE,page);
        b.putInt(RenderService.W,p.cssW);b.putInt(RenderService.H,p.cssH);b.putInt(RenderService.SCALE,p.scaleQ);
        b.putInt(RenderService.Y,visibleY);b.putInt(RenderService.TAP_X,cx);b.putInt(RenderService.TAP_Y,cy);
        b.putLong(RenderService.PAINT_SEQ,requestedPaint);
        if(pendingSubmit!=null)b.putBoolean(RenderService.TRY_SUBMIT,true);
        Message m=Message.obtain(null,requestedButton?RenderService.BUTTON:image?RenderService.IMAGE_REF:form?RenderService.SEARCH_FORM:RenderService.HIT);m.setData(b);m.replyTo=receiver;
        try{remote.send(m);ui.removeCallbacks(watchdog);ui.postDelayed(watchdog,15000);}
        catch(RemoteException ex){waiting=false;remote=null;if(replacementFrame>=0||article!=null)clearFrame();status.setText("Renderer disconnected. Reload.");}
    }
    private void receiveHit(Message m){
        if(closed||!waiting||pending!=hitRequest)return;
        try{
            Bundle data=m.getData();
            if(data.getInt(RenderService.GEN,-1)!=hitRequest)return;
            waiting=false;ui.removeCallbacks(watchdog);
            final int version=pendingEpoch,token=hitToken,navigation=hitNavigation;
            final SubmitReview submit=pendingSubmit;
            pendingSubmit=null;
            if(linkCurrent(version,token,navigation)&&pendingStart==visibleY&&desired==visibleY&&liveHtml!=null){
                final byte[] raw=data.getByteArray(RenderService.HREF),html=liveHtml;
                final String base=liveUrl;
                final int anchor=data.getInt(RenderService.ANCHOR_Y,-1);
                if(data.containsKey(RenderService.SUBMIT_RESULT)){
                    if(submit!=null&&submit.current()&&raw==null&&anchor<0&&
                            data.getLong(RenderService.PAINT_SEQ,-1)==submit.paint){
                        try{
                            SearchForm form=SearchForm.inspect(base,data.getByteArray(RenderService.SUBMIT_RESULT),
                                data.getInt(RenderService.ACTION_BYTES,-1),data.getInt(RenderService.NAME_BYTES,-1));
                            showSearchForm(form,version,token,navigation,submit);
                        }catch(java.io.IOException denied){status.setText("Unsupported search destination.");}
                    }
                }else if(requestedButton){
                    byte[] id=data.getByteArray(RenderService.BUTTON_ID);
                    java.util.function.Consumer<String> listener=buttonListener;
                    buttonListener=null;
                    if(listener!=null&&id!=null&&id.length>0&&id.length<=64&&raw==null&&anchor<0&&
                       data.getLong(RenderService.PAINT_SEQ,-1)==requestedPaint&&frame!=null&&
                       frame.sequence==requestedPaint&&frame.epoch==epoch&&frame.start==visibleY&&
                       lastRenderer!=null&&lastRenderer==remote&&resumed&&!privateMode()){
                        String name=new String(id,java.nio.charset.StandardCharsets.US_ASCII);
                        if(name.matches("[A-Za-z_][A-Za-z0-9_-]{0,63}"))listener.accept(name);
                    }
                }else if(requestedImage){
                    reviewImage(version,token,navigation,raw,data.getIntArray(RenderService.SIZES),data.getLong(RenderService.TICKET,0));
                }else if(requestedForm){
                    try{
                        SearchForm form=SearchForm.inspect(base,raw,data.getInt(RenderService.ACTION_BYTES,-1),
                            data.getInt(RenderService.NAME_BYTES,-1));
                        showSearchForm(form,version,token,navigation);
                    }catch(java.io.IOException denied){
                        status.setText("No supported same-site search form on this page.");
                    }
                }else if(raw!=null&&raw.length>0&&raw.length<=2048){
                    decoder.execute(()->{
                        try{
                            if(raw[0]=='#'){
                                InPage.target(raw);
                                String href=new String(raw,java.nio.charset.StandardCharsets.UTF_8);
                                if(anchor>=0&&NetworkDocument.hasFragment(html,href)){
                                    ui.post(()->{
                                        if(linkCurrent(version,token,navigation)&&html==liveHtml&&plan!=null&&
                                           anchor<=plan.maxScroll(pageHeight)&&desired==visibleY&&!waiting){
                                            inPage.jump(desired,anchor);
                                            jumpTo(anchor);
                                        }
                                    });
                                }
                                return;
                            }
                            if(anchor>=0)return;
                            RouteGate.Approved link=HitDestination.resolve(base,html,raw);
                            ui.post(()->confirmLink(link,version,token,navigation));
                        }catch(java.io.IOException rejected){
                            ui.post(()->{if(linkCurrent(version,token,navigation))status.setText("Unsupported destination. Check Links.");});
                        }
                    });
                }
            }else if(requestedImage)cancelReview(remote,version,data.getLong(RenderService.TICKET,0));
        }catch(RuntimeException invalid){waiting=false;ui.removeCallbacks(watchdog);}
        if(!waiting)requestIfNeeded(true,scrollDirection);
    }
    private boolean imagePage(){
        BrowserState.Entry entry=browser.active().current();
        return !pageCache.reserved()&&replacementFrame<0&&!privateMode()&&!isLocal()&&entry.imageEligible&&!entry.noStore&&
                liveHtml!=null&&liveHtml==entry.html&&liveUrl!=null&&liveUrl.equals(entry.url)&&
                remote!=null&&remote==lastRenderer;
    }
    private ImageReview imageReview;
    private ImageChoices activeImage;
    private Messenger imageOwner;
    private void cancelReview(Messenger owner,int version,long ticket){
        if(owner==null||owner!=remote||ticket<=0||version<=0)return;
        Bundle b=new Bundle();b.putInt(RenderService.DOC,version);b.putLong(RenderService.TICKET,ticket);
        Message m=Message.obtain(null,RenderService.IMAGE_CANCEL);m.setData(b);m.replyTo=receiver;
        try{owner.send(m);}catch(RemoteException ignored){}
    }
    private final class ImageReview {
        final int version,token,navigation;
        final long ticket;
        final Messenger owner=remote;
        final byte[] document=liveHtml;
        final String url=liveUrl;
        final int filter=filterState();
        ImageReview(int version,int token,int navigation,long ticket){
            this.version=version;this.token=token;this.navigation=navigation;this.ticket=ticket;
        }
        boolean current(){
            return imageReview==this&&formCurrent(version,token,navigation)&&canReviewImage()&&remote==owner&&
                document==liveHtml&&filter==filterState();
        }
        void abandon(){
            if(imageReview!=this)return;
            imageReview=null;cancelReview(owner,version,ticket);
        }
        void display(android.app.AlertDialog d){
            d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            searchDialog=d;
            d.setOnDismissListener(ignored->{if(searchDialog==d){searchDialog=null;abandon();}});
            d.show();
        }
        void offer(java.util.List<ImageChoices> choices){
            if(!current()){abandon();return;}
            if(choices.isEmpty()){
                abandon();status.setText("No supported same-site image on this page.");return;
            }
            if(choices.size()==1){confirm(choices.get(0));return;}
            String[] labels=new String[choices.size()];
            for(int i=0;i<labels.length;i++)labels[i]=choices.get(i).target.url.toASCIIString();
            android.app.AlertDialog picker=dialog().setTitle("Choose one image to review")
                .setItems(labels,(d,i)->{
                    if(searchDialog!=d||!searchDialog.isShowing()||!current()||i<0||i>=choices.size())return;
                    searchDialog=null;confirm(choices.get(i));
                }).setNegativeButton("Cancel",null).create();
            display(picker);
            ListView list=picker.getListView();
            list.setTextDirection(View.TEXT_DIRECTION_LTR);list.setFilterTouchesWhenObscured(true);
            if(Build.VERSION.SDK_INT>=29)list.setOnTouchListener((v,e)->
                (e.getFlags()&MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)!=0);
        }
        void confirm(ImageChoices choice){
            android.app.AlertDialog confirm=dialog().setTitle("Load one PNG from this site?")
                .setMessage(choice.target.url.toASCIIString())
                .setPositiveButton("Load image",(d,i)->{
                    if(searchDialog!=d||!searchDialog.isShowing()||!current()||choice.ticket!=ticket||
                            choice.generation!=version||TrackerBlocker.blocks(filterState(),choice.target.url))return;
                    imageReview=null;closeSearch();
                    loadImage(choice,version,owner);
                }).setNegativeButton("Cancel",null).create();
            display(confirm);protectChoice(confirm.getButton(-1));
            TextView text=confirm.findViewById(android.R.id.message);
            if(text!=null)text.setTextDirection(View.TEXT_DIRECTION_LTR);
        }
    }
    private void reviewImage(int version,int token,int navigation,byte[] raw,int[] sizes,long ticket){
        if(!canReviewImage()||!formCurrent(version,token,navigation)||ticket<=lastImageGrant){
            cancelReview(remote,version,ticket);return;
        }
        closeSearch();
        if(raw==null||raw.length<1||raw.length>2048||sizes==null||sizes.length!=4||ticket<=0){
            cancelReview(remote,version,ticket);
            status.setText("No supported same-site image on this page.");return;
        }
        ImageReview review=new ImageReview(version,token,navigation,ticket);
        imageReview=review;
        // Never scan four declarations in a full document on the UI thread.
        byte[] packed=raw.clone();int[] lengths=sizes.clone();
        try{
            decoder.execute(()->{
                java.util.List<ImageChoices> offered=ImageChoices.review(review.url,review.document,true,
                    review.filter,version,ticket,packed,lengths);
                ui.post(()->review.offer(offered));
            });
        }catch(RejectedExecutionException closing){review.abandon();}
    }
    private void loadImage(ImageChoices choice,int version,Messenger owner){
        if(!canReviewImage()||owner!=remote||choice.ticket<=lastImageGrant||
                choice.generation!=epoch||version!=epoch){
            cancelReview(owner,version,choice.ticket);return;
        }
        imageAttempts.put(liveHtml,attemptsUsed()+1);
        lastImageGrant=choice.ticket;
        cancelFetch();loadingImage=true;
        activeImage=choice;imageOwner=owner;
        RouteGate.Approved target=choice.target;
        final int gen=liveRequest;
        final SecureHttps.Cancellation cancel=new SecureHttps.Cancellation();liveCancel=cancel;
        updateChrome();status.setText("Loading PNG from "+target.origin+"…");
        fetchTimeout=()->commitImage(gen,version,owner,null);
        ui.postDelayed(fetchTimeout,15000);
        try{fetchJob=fetcher.submit(()->{
            try{
                byte[] png=SecureHttps.fetchPng(target,cancel);
                ui.post(()->commitImage(gen,version,owner,png));
            }catch(Exception denied){ui.post(()->commitImage(gen,version,owner,null));}
        });}catch(RejectedExecutionException busy){commitImage(gen,version,owner,null);}
    }
    private void commitImage(int gen,int version,Messenger owner,byte[] png){
        if(closed||!loadingImage||gen!=liveRequest)return;
        ImageChoices choice=activeImage;
        if(choice==null||owner!=imageOwner||version!=choice.generation||!resumed||isFinishing()||
                version!=epoch||remote!=owner||!imagePage()||TrackerBlocker.blocks(filterState(),choice.target.url)||
                png==null||png.length==0||png.length>12288||waiting||decodeOutstanding||frame==null||
                frame.epoch!=epoch||desired!=visibleY||visibleY!=frame.start||plan==null){
            cancelFetch();updateChrome();status.setText("Image unavailable. Page retained.");return;
        }
        activeImage=null;imageOwner=null;cancelFetch();updateChrome();
        requestViewport(scrollDirection,png,0,0,choice);
    }
    private boolean formCurrent(int version,int token,int navigation){
        return resumed&&incoming==null&&externalDialog==null&&linkCurrent(version,token,navigation);
    }
    private void showSearchForm(SearchForm form,int version,int token,int navigation){
        showSearchForm(form,version,token,navigation,null);
    }
    private void showSearchForm(SearchForm form,int version,int token,int navigation,SubmitReview submit){
        if(!formCurrent(version,token,navigation)||(submit!=null&&!submit.current()))return;
        EditText query=new EditText(this);
        query.setHint("Search terms");query.setSingleLine(true);query.setSaveEnabled(false);
        query.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        query.setImeOptions(EditorInfo.IME_ACTION_DONE|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        query.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        query.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(300)});
        android.app.AlertDialog editor=dialog().setTitle("Search form on this page")
            .setMessage(form.origin+"\nField: "+form.field+"\nSearch terms will appear in the URL. Avoid sensitive information.")
            .setView(query).setPositiveButton("Review",null).setNegativeButton("Cancel",null).create();
        editor.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        closeSearch();searchDialog=editor;
        editor.setOnDismissListener(d->{if(searchDialog==editor)searchDialog=null;query.getText().clear();});
        editor.show();
        protectChoice(editor.getButton(-1));
        editor.getButton(-1).setOnClickListener(v->{
            if(searchDialog!=editor||!editor.isShowing())return;
            if(!formCurrent(version,token,navigation)||(submit!=null&&!submit.current())){editor.dismiss();return;}
            final RouteGate.Approved target;
            try{target=form.submit(query.getText().toString());}
            catch(java.io.IOException invalid){query.setError("Enter shorter, nonempty search terms.");return;}
            closeSearch();
            android.app.AlertDialog confirm=dialog().setTitle("Send this search?")
                .setMessage(target.url.toASCIIString())
                .setPositiveButton("Search",(d,i)->{
                    if(searchDialog!=d||!searchDialog.isShowing())return;
                    closeSearch();
                    if(formCurrent(version,token,navigation)&&(submit==null||submit.current())){tapToken++;loadNetwork(target,true);}
                }).setNegativeButton("Cancel",null).create();
            confirm.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
            searchDialog=confirm;
            confirm.setOnDismissListener(d->{if(searchDialog==d)searchDialog=null;});
            confirm.show();
            protectChoice(confirm.getButton(-1));
            TextView addressView=confirm.findViewById(android.R.id.message);
            if(addressView!=null)addressView.setTextDirection(View.TEXT_DIRECTION_LTR);
        });
    }
    private static final int CREATE_SOURCE=812,IMPORT_MARKS=813;
    private boolean importing,readerPending;
    private int profileEpoch;
    private void showReader(){
        final int doc=epoch;
        if(readerPending)return;
        final byte[] body=isLocal()?Pages.bytes(page):liveHtml;
        if(body==null){status.setText("Reload to read this page.");return;}
        readerPending=true;
        decoder.execute(()->{
            String text=ReadingView.extract(body);
            ui.post(()->{
                readerPending=false;
                if(closed||isFinishing()||epoch!=doc)return;
                if(text.isEmpty()){status.setText("No readable text found.");return;}
                readingDialog(text);
            });
        });
    }
    private void readingDialog(String text){
        LinearLayout pane=new LinearLayout(this);pane.setOrientation(LinearLayout.VERTICAL);
        pane.setPadding(dp(16),dp(8),dp(16),0);pane.setBackgroundColor(paper);
        LinearLayout row=new LinearLayout(this);
        EditText term=new EditText(this);term.setSingleLine();term.setHint("Find text");
        term.setSaveEnabled(false);term.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);
        term.setImeOptions(EditorInfo.IME_ACTION_SEARCH|EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        term.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        term.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(ReadingView.MAX_QUERY)});
        row.addView(term,new LinearLayout.LayoutParams(0,dp(48),1));
        TextView body=new TextView(this);body.setTextColor(ink);body.setTextSize(18);
        body.setLineSpacing(dp(5),1);body.setSaveEnabled(false);body.setText(text);body.setPadding(0,dp(12),0,dp(24));
        ScrollView scroll=new ScrollView(this);scroll.addView(body);
        class Search{
            String query="";int cursor=-1;
            void locate(boolean backwards){
                String next=term.getText().toString();
                int start=query.equals(next)&&cursor>=0?cursor+(backwards?-1:1):backwards?text.length():0;
                cursor=ReadingView.find(text,next,start,backwards);query=next;
                if(cursor<0){body.setText(text);term.setError(next.isEmpty()?"Type a word":"No match");return;}
                term.setError(null);
                android.text.SpannableString highlighted=new android.text.SpannableString(text);
                highlighted.setSpan(new android.text.style.BackgroundColorSpan(0xffffd37a),cursor,cursor+query.length(),android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                body.setText(highlighted);
                final int at=cursor;
                body.post(()->{if(body.getLayout()!=null){
                    int line=body.getLayout().getLineForOffset(at);
                    scroll.scrollTo(0,Math.max(0,body.getLayout().getLineTop(line)-dp(20)));
                }});
            }
        }
        Search search=new Search();
        term.setOnEditorActionListener((v,action,event)->{if(action!=EditorInfo.IME_ACTION_SEARCH)return false;search.locate(false);return true;});
        Button prev=button("‹",()->search.locate(true)),next=button("›",()->search.locate(false));
        prev.setContentDescription("Previous result");next.setContentDescription("Next result");
        row.addView(prev,dp(48),dp(48));row.addView(next,dp(48),dp(48));
        pane.addView(row);pane.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        pane.setFocusableInTouchMode(true);pane.requestFocus();
        dialog().setTitle("Reading view").setView(pane).setPositiveButton("Done",null).show();
    }
    private void startImport(){
        if(privateMode()||closed||importing||pendingHistory!=null||pendingSource!=null||exporting!=null)return;
        importing=true;
        try{startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("text/plain")
                .addCategory(Intent.CATEGORY_OPENABLE),IMPORT_MARKS);}
        catch(RuntimeException error){importing=false;status.setText("No bookmark file picker available.");}
    }
    private void importResult(int result,Intent data){
        if(!importing)return;
        importing=false;
        if(privateMode()||closed||result!=RESULT_OK||data==null)return;
        android.net.Uri uri=data.getData();
        if(uri==null||!"content".equals(uri.getScheme())||uri.getAuthority()==null||
                (data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)==0){status.setText("Choose a readable text file.");return;}
        final int owner=profileEpoch;
        exportIo.execute(()->{
            try(java.io.InputStream input=getContentResolver().openInputStream(uri)){
                String[] marks=BookmarkExchange.decode(input);
                ui.post(()->{
                    if(closed||owner!=profileEpoch||privateMode()||isFinishing())return;
                    dialog().setTitle("Import web bookmarks?").setMessage("Merge "+marks.length+" HTTPS links without opening them. "+(remember?"Encrypted tabs are on.":"New web links stay in memory unless encrypted tabs are enabled."))
                        .setNegativeButton("Cancel",null).setPositiveButton("Import",(d,i)->{
                            if(owner!=profileEpoch||privateMode())return;
                            try{
                                int count=browser.mergeMarks(marks);refreshSuggestions();persist();
                                status.setText("Imported "+count+" new links.");
                            }catch(java.io.IOException error){status.setText("Too many bookmarks. No changes made.");}
                        }).show();
                });
            }catch(Exception failure){ui.post(()->{if(!closed&&owner==profileEpoch)status.setText("Use up to 64 HTTPS addresses, one per line.");});}
        });
    }
    private android.app.AlertDialog historyPreview;
    private HistoryPicker pendingHistory;
    private java.util.concurrent.atomic.AtomicBoolean historyWrite;
    private void dismissHistoryPreview(){
        if(historyPreview!=null){historyPreview.dismiss();historyPreview=null;}
    }
    private void cancelHistoryExport(){
        pendingHistory=null;
        dismissHistoryPreview();
        if(historyWrite!=null)historyWrite.set(true);
    }
    private boolean historyAvailable(){
        return !closed&&!isFinishing()&&!privateMode()&&!restoring&&!browser.active().current().noStore&&
            !importing&&pendingSource==null&&exporting==null&&!downloads.active()&&
            liveCancel==null&&!pageCache.reserved();
    }
    private boolean historyCurrent(HistoryPicker h){
        return historyAvailable()&&h.profile==profileEpoch&&h.epoch==epoch&&h.navigation==liveRequest&&
            h.tab==browser.active()&&h.preview.equals(HistoryExport.preview(browser,false));
    }
    private void exportHistory(){
        if(!resumed||!historyAvailable()||historyPreview!=null||pendingHistory!=null)return;
        String sites=HistoryExport.preview(browser,privateMode());
        if(sites.isEmpty()){status.setText("No eligible sites in this tab.");return;}
        final HistoryPicker h;
        try{h=new HistoryPicker(profileEpoch,epoch,liveRequest,browser.active(),sites);}
        catch(java.io.IOException failure){status.setText("History export unavailable.");return;}
        TextView text=new TextView(this);text.setSaveEnabled(false);
        text.setTextDirection(View.TEXT_DIRECTION_LTR);text.setPadding(dp(22),dp(12),dp(22),dp(12));
        text.setTextSize(16);text.setTextColor(ink);text.setBackgroundColor(paper);
        text.setText("This tab through the current page, oldest first. Only HTTPS sites are included. "+
            "Paths and visits with query strings are omitted. Anyone with the file can read these visits. "+
            "Choose a new, empty .txt file. Canceling after a write starts may leave a partial or complete copy.\n\n"+sites);
        ScrollView scroll=new ScrollView(this);scroll.setSaveEnabled(false);scroll.addView(text);
        android.app.AlertDialog preview=dialog().setTitle("Export tab history?").setView(scroll)
            .setNegativeButton("Cancel",null).setPositiveButton("Choose file",(owner,i)->{
                if(owner!=historyPreview||!((android.app.AlertDialog)owner).isShowing()||
                   !resumed||pendingHistory!=null||!historyCurrent(h))return;
                pendingHistory=h;
                try{startActivityForResult(h.create(),h.request);}
                catch(RuntimeException unavailable){pendingHistory=null;status.setText("No file picker available.");}
            }).create();
        historyPreview=preview;
        preview.setOnDismissListener(d->{if(historyPreview==d)historyPreview=null;});
        preview.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        preview.show();
        preview.getButton(DialogInterface.BUTTON_POSITIVE).setFilterTouchesWhenObscured(true);
    }
    private void historyResult(int result,Intent data){
        HistoryPicker h=pendingHistory;pendingHistory=null;
        if(h==null||!historyCurrent(h))return;
        if(result!=RESULT_OK){status.setText("History export canceled.");return;}
        final android.net.Uri uri;
        try{uri=HistoryPicker.destination(this,data);}
        catch(Exception refused){status.setText("Choose a new readable and writable .txt document.");return;}
        final DocumentExport.Snapshot snapshot=h.snapshot;
        final java.util.concurrent.atomic.AtomicBoolean stop=new java.util.concurrent.atomic.AtomicBoolean();
        historyWrite=exporting=stop;status.setText("Saving tab history · cancel in menu");
        exportIo.execute(()->{
            String message="History export unverified. Check the new file for partial data.";
            try{
                HistoryPicker.save(getContentResolver(),uri,snapshot,stop);
                message="Verified tab history · "+snapshot.size+" bytes";
            }catch(Exception failed){/* Provider messages can include private paths. */}
            final String outcome=message;
            ui.post(()->{
                if(historyWrite==stop)historyWrite=null;
                if(exporting==stop)exporting=null;
                if(!closed&&!privateMode()&&!stop.get())status.setText(outcome);
            });
        });
    }
    private void exportMarks(){
        if(privateMode()||closed||pendingHistory!=null||pendingSource!=null||exporting!=null||importing)return;
        dialog().setTitle("Export web bookmarks?").setMessage("The text file includes full URLs, including searches or access tokens. Choose a trusted location. Local pages are excluded.")
            .setNegativeButton("Cancel",null).setPositiveButton("Export",(d,i)->{
                if(privateMode()||closed)return;
                try{
                    pendingSource=DocumentExport.bookmarks(BookmarkExchange.encode(browser.interchangeMarks()));
                    chooseDestination();
                }catch(java.io.IOException|RuntimeException failure){
                    pendingSource=null;status.setText("Export requires 1–64 web bookmarks and a file picker.");
                }
            }).show();
    }
    private void chooseDestination(){
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(Intent.EXTRA_TITLE,pendingSource.filename);
        startActivityForResult(picker,CREATE_SOURCE);
    }
    private DocumentExport.Snapshot pendingSource;
    private final ExecutorService exportIo=Executors.newSingleThreadExecutor();
    private java.util.concurrent.atomic.AtomicBoolean exporting;
    private void saveSource(){
        if(browser.active().current().noStore)return;
        if(privateMode()||closed||pendingHistory!=null||pendingSource!=null||exporting!=null)return;
        try{
            pendingSource=DocumentExport.snapshot(isLocal()?Pages.bytes(page):liveHtml);
            chooseDestination();
        }catch(java.io.IOException|RuntimeException e){
            pendingSource=null;status.setText("Could not start saving. Reload the page or check the file picker.");
        }
    }
    @Override protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(pendingHistory!=null&&request==pendingHistory.request){historyResult(result,data);return;}
        if(downloads.result(request,result,data))return;
        if(request==IMPORT_MARKS){importResult(result,data);return;}
        if(request!=CREATE_SOURCE)return;
        final DocumentExport.Snapshot source=pendingSource;pendingSource=null;
        if(source==null||closed||privateMode())return;
        if(result!=RESULT_OK||data==null){status.setText("Save canceled.");return;}
        final android.net.Uri uri=data.getData();
        if(uri==null||!"content".equals(uri.getScheme())||uri.getAuthority()==null||
            (data.getFlags()&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==0){
            status.setText("Missing document write permission.");return;
        }
        final boolean canRead=(data.getFlags()&Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0;
        final java.util.concurrent.atomic.AtomicBoolean stop=new java.util.concurrent.atomic.AtomicBoolean();
        exporting=stop;status.setText("Saving source · cancel in menu");
        exportIo.execute(()->{
            String message="Could not save. The selected file may be incomplete.";
            try{
                ContentResolver resolver=getContentResolver();
                String name=null;
                try(android.database.Cursor c=resolver.query(uri,new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
                    if(c!=null&&c.moveToFirst())name=c.getString(0);
                }
                if(!DocumentExport.safeDestination(name,resolver.getType(uri)))throw new java.io.IOException();
                if(stop.get())throw new java.io.InterruptedIOException();
                try(java.io.OutputStream out=resolver.openOutputStream(uri,"wt")){
                    if(out==null)throw new java.io.IOException();
                    source.write(out,stop);
                }
                message="Saved "+source.size+" bytes. Readback unavailable.";
                if(canRead&&!stop.get()){
                    message="File saved but verification failed.";
                    try(java.io.InputStream in=resolver.openInputStream(uri)){
                        if(in==null)throw new java.io.IOException();
                        source.verify(in);
                    }
                    message="Verified "+source.size+" bytes · SHA-256 "+source.sha256.substring(0,12);
                }
            }catch(Exception failure){/* Provider errors may contain private paths. */}
            String outcome=stop.get()?"Save canceled. Check for a partial file.":message;
            ui.post(()->{if(exporting==stop)exporting=null;if(!closed&&!privateMode())status.setText(outcome);});
        });
    }
    private long menuSequence;
    private void showMenu(){
        if(!resumed||closed||isFinishing()||pageCache.reserved()||imageReview!=null||searchDialog!=null)return;
        final long handle=++menuSequence;
        final int menuEpoch=epoch,menuToken=tapToken,menuNavigation=liveRequest;
        final BrowserState.Entry entry=browser.active().current();
        boolean saved=bookmarkable()?browser.isBookmarked(page):browser.marked(liveUrl);
        java.util.ArrayList<String> rows=new java.util.ArrayList<>();
        java.util.ArrayList<Runnable> actions=new java.util.ArrayList<>();
        rows.add(privateMode()?"Close private tabs":"Open private tabs");actions.add(this::togglePrivate);
        rows.add("Reading view and find");actions.add(this::showReader);
        if(!privateMode()&&isLocal()&&Build.VERSION.SDK_INT>=29){
            rows.add("Interactive local page");actions.add(this::startInteraction);
        }
        if(canReviewSite(entry,menuEpoch)&&pageCache.available()){
            rows.add("Temporary site session");actions.add(()->reviewSite(entry,menuEpoch));
        }
        if(!isLocal()&&liveHtml!=null){
            if(!privateMode()&&!entry.noStore&&(entry.imageEligible||downloads.active())){
                rows.add("Downloads");
                actions.add(()->{
                    final int nav=liveRequest,token=tapToken;
                    final byte[] html=liveHtml;
                    if(menuEpoch!=epoch||entry!=browser.active().current()||privateMode()||entry.noStore||
                            !entry.imageEligible||html!=entry.html||!formCurrent(menuEpoch,token,nav))return;
                    downloads.show(liveUrl,html,false,
                        uri->TrackerBlocker.blocks(filterState(),uri),
                        ()->!closed&&!isFinishing()&&menuEpoch==epoch&&nav==liveRequest&&!privateMode()&&!pageCache.reserved()&&
                            entry==browser.active().current()&&!entry.noStore&&entry.imageEligible&&
                            html==liveHtml&&html==entry.html);
                });
            }
            rows.add("Search form on this page");actions.add(()->lookup(true,-1,-1));
            if(canReviewImage()) {rows.add("Load page image");actions.add(()->lookup(false,-1,-1,true));}
        }
        rows.add("Home");actions.add(()->navigate(0));
        rows.add("Local pages");actions.add(this::localPages);
        Runnable bookmarkAction=()->{
            try{
                boolean kept=browser.toggleCurrentBookmark(page,liveUrl);
                refreshSuggestions();persist();status.setText(!kept?"Bookmark removed.":privateMode()||(!bookmarkable()&&!remember)?"In memory only.":"Bookmark added.");
            }catch(java.io.IOException e){status.setText("Could not add bookmark. Limit 64.");}
        };
        rows.add(saved?"Remove bookmark":"Bookmark page");actions.add(()->{
            if(!saved&&entry.noStore){
                dialog().setTitle("Save this address?").setMessage("This site requested no storage. A bookmark keeps the full address, including any sensitive query.")
                    .setNegativeButton("Cancel",null).setPositiveButton("Save",(d,i)->{
                        if(menuEpoch==epoch&&entry==browser.active().current())bookmarkAction.run();
                    }).show();
            }else bookmarkAction.run();
        });
        rows.add("Bookmarks");actions.add(this::showBookmarks);
        rows.add("Tab history");actions.add(this::showHistory);
        rows.add("Recent local pages");actions.add(()->showRouteList("Recent pages",browser.recent()));
        if(!privateMode()){
            if(exporting!=null){
                if(historyWrite!=null){
                    rows.add("Cancel history export");actions.add(()->{
                        if(historyWrite!=null){historyWrite.set(true);status.setText("Canceled. Check for a partial history file.");}
                    });
                }else{rows.add("Cancel saving source");actions.add(()->{if(exporting!=null)exporting.set(true);});}
            }else if(!entry.noStore&&(isLocal()||liveHtml!=null)){
                rows.add("Save page source");actions.add(this::saveSource);
            }
            rows.add("Import web bookmarks");actions.add(this::startImport);
            rows.add("Export web bookmarks");actions.add(this::exportMarks);
            if(historyAvailable()&&pendingHistory==null&&!HistoryExport.preview(browser,false).isEmpty()){
                rows.add("Export tab history");actions.add(this::exportHistory);
            }
            if(cacheReviewable(entry,pageCache.owner())){
                rows.add("Check cached version");actions.add(()->reviewCached(entry,menuEpoch));
            }
            if(pageCache.needsCleanup()){rows.add("Files may remain · retry cache cleanup");actions.add(this::cacheOptions);}
            rows.add("Encrypted page cache"+(pageCache.enabled()?" · on":""));actions.add(this::cacheOptions);
            rows.add("Tracker filter");actions.add(this::trackingOptions);
            rows.add("Encrypted web tabs"+(remember?" · on":getPreferences(MODE_PRIVATE).getBoolean(SessionStore.PAUSED,false)?" · paused":""));actions.add(this::sessionOptions);
            if(!isLocal()&&!entry.noStore){rows.add("Share address");actions.add(()->{
                String link=liveUrl;
                dialog().setTitle("Share the full address?").setMessage("This includes any search terms and access tokens.\n\n"+link)
                    .setNegativeButton("Cancel",null).setPositiveButton("Share",(d,i)->{
                        if(!privateMode()&&!entry.noStore&&menuEpoch==epoch&&entry==browser.active().current())startActivity(Intent.createChooser(
                            new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT,link),"Share address"));
                    }).show();
            });}
        }
        rows.add("Clear history and page cache");actions.add(()->confirmClear(false));
        rows.add("Clear bookmarks");actions.add(()->confirmClear(true));
        rows.add("Frame metrics");actions.add(this::showMetrics);
        dialog().setTitle(privateMode()?"Private · memory only":"Browser menu")
          .setItems(rows.toArray(new String[0]),(d,i)->{
              if(handle!=menuSequence||!((android.app.AlertDialog)d).isShowing()||i<0||i>=actions.size())return;
              menuSequence++;
              if(resumed&&!closed&&!isFinishing()&&menuEpoch==epoch&&menuToken==tapToken&&menuNavigation==liveRequest&&
                      !pageCache.reserved()&&imageReview==null&&searchDialog==null&&entry==browser.active().current())
                  actions.get(i).run();
          }).setNegativeButton("Cancel",null).show();
    }
    private void showBookmarks(){
        int[] local=browser.bookmarks();String[] web=browser.webBookmarks();
        String[] rows=new String[local.length+web.length];
        if(rows.length==0){status.setText("No bookmarks yet.");return;}
        for(int i=0;i<local.length;i++)rows[i]=routeTitle(local[i]);
        System.arraycopy(web,0,rows,local.length,web.length);
        dialog().setTitle("Bookmarks").setItems(rows,(d,i)->{
            if(i<local.length&&local[i]!=BrowserState.LIVE){navigate(local[i]);return;}
            cancelFetch();updateChrome();address.setText(i<local.length?RouteGate.EXAMPLE:web[i-local.length],false);
            status.setText("Press Go to open this bookmark.");
        }).setNegativeButton("Close",null).show();
    }
    private void showHistory(){
        BrowserState.Tab t=browser.active();String[] rows=new String[t.history.size()];
        for(int i=0;i<rows.length;i++){BrowserState.Entry e=t.history.get(i);rows[i]=(i==t.at?"✓ ":"")+(e.noStore?"Current page · not saved":e.url==null?entryTitle(e):e.url);}
        int version=epoch;
        dialog().setTitle("Tab history").setItems(rows,(d,i)->{
            if(version!=epoch||t!=browser.active()||i==t.at)return;
            saveScroll();cancelFetch();if(browser.jump(i))activate();
        }).setNegativeButton("Close",null).show();
    }
    private void confirmClear(boolean bookmarks){
        dialog().setTitle(bookmarks?"Clear bookmarks?":"Close tabs and clear history?")
          .setMessage(bookmarks?"Remove saved links for this mode.":"Closes all tabs in this mode and clears cached pages and recents. Bookmarks stay.")
          .setPositiveButton("Clear",(d,i)->{
              if(bookmarks){browser.clearBookmarks();browser.clearWebBookmarks();refreshSuggestions();persist();}
              else{cancelFetch();if(!privateMode())revokeCache(true);browser.clearTabs();activate();}
          }).setNegativeButton("Cancel",null).show();
    }
    private void showRouteList(String name,int[] ids){
        if(ids.length==0){status.setText(name+" is empty.");return;}
        String[] rows=new String[ids.length];for(int i=0;i<ids.length;i++)rows[i]=routeTitle(ids[i])+(ids[i]==BrowserState.LIVE?" · requires Go":"");
        dialog().setTitle(name).setItems(rows,(dialog,which)->{int id=ids[which];if(id==BrowserState.LIVE){cancelFetch();address.setText(RouteGate.EXAMPLE,false);status.setText("Press Go to request example.com.");}else navigate(id);}).setNegativeButton("Cancel",null).show();
    }
    private void navigate(int id){saveScroll();cancelFetch();if(browser.navigate(id))activate();}
    private void jumpTo(int y){
        tapToken++;
        viewport.endMotion();cancelRenderTick();
        scrollDirection=Integer.compare(y,desired);
        desired=plan.clampScroll(pageHeight,y);
        updateVisible();updateNavigation();persist();
        viewport.invalidate();requestIfNeeded(true,scrollDirection);
    }
    private void move(int d){
        saveScroll();cancelFetch();
        int y=inPage.move(d,desired);
        if(y>=0&&plan!=null){jumpTo(y);return;}
        if(browser.move(d))activate();
    }
    private void activate(){dismissTabs();endSite();directDocument=null;downloads.clear();page=browser.active().current().route;desired=browser.active().current().scroll;liveHtml=browser.active().current().html;liveUrl=browser.active().current().url;newDocument();}
    private void newDocument(){stopGestureMetrics();epoch++;pageHeight=0;scrollDirection=1;plan=ViewportPlan.choose(viewport.getWidth(),viewport.getHeight(),getResources().getDisplayMetrics().density);clearFrame();updateChrome();persist();status.setText("Blood native · rendering "+title()+"…");requestIfNeeded(true,0);}
    private void reload(){if(liveCancel!=null){cancelFetch();updateChrome();status.setText("Stopped.");return;}if(page==BrowserState.LIVE){try{loadNetwork(RouteGate.approveUrl(liveUrl),browser.active().current().noStore,true);}catch(java.io.IOException e){status.setText("Enter an HTTPS URL and press Go.");}return;}cancelFetch();newDocument();if(remote==null){if(bound){unbindService(connection);bound=false;}connect();}}
    private void refreshSuggestions(){
        address.dismissDropDown();
        java.util.LinkedHashSet<String> entries=new java.util.LinkedHashSet<>();
        java.util.Collections.addAll(entries,Pages.URLS);
        if(!privateMode()){
            java.util.Collections.addAll(entries,browser.webBookmarks());
            for(int i=browser.active().history.size()-1;i>=0;i--){
                BrowserState.Entry item=browser.active().history.get(i);if(item.noStore)continue;
                String url=item.url;
                if(url!=null)entries.add(url);
            }
        }
        address.setAdapter(new LocalSuggestions(this,new java.util.ArrayList<>(entries)));
    }
    private void updateChrome(){
        if(privateMode()||browser.active().current().noStore)getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_SECURE);
        refreshSuggestions();
        address.setText(page==BrowserState.LIVE?liveUrl:Pages.URLS[page],false);
        address.setSelection(0);
        tabsButton.setText((privateMode()?"Private ":"Tabs ")+browser.size());
        tabsButton.setTextColor(privateMode()?accent:ink);
        tabsButton.setContentDescription(privateMode()?"Manage private tabs":"Manage tabs");
        reloadButton.setText(liveCancel==null?"Reload":"Stop");
        pagesButton.setText(isLocal()?"Pages":"Links");
        updateNavigation();
    }
    private void updateNavigation(){
        back.setEnabled(inPage.can(-1)||browser.active().canBack());next.setEnabled(inPage.can(1)||browser.active().canForward());
        if(Build.VERSION.SDK_INT>=33){
            if(unregisterBack!=null){unregisterBack.run();unregisterBack=null;}
            if(liveCancel!=null||inPage.can(-1)||browser.active().canBack()||privateMode()){
                android.window.OnBackInvokedCallback callback=this::handleBack;
                getOnBackInvokedDispatcher().registerOnBackInvokedCallback(android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,callback);
                unregisterBack=()->getOnBackInvokedDispatcher().unregisterOnBackInvokedCallback(callback);
            }
        }
    }
    private boolean isLocal(){return page<Pages.URLS.length;}
    private Messenger lastRenderer;
    // Fractional reuse never enters the integer CSS coverage compositor.
    private final ExactRows rows=new ExactRows();
    private boolean pendingPair;
    private void settleFractional(){
        if(article==null||plan==null||plan.scaleQ!=11)return;
        viewport.endMotion();cancelRenderTick();viewport.settleArticle();
    }
    private boolean articleBudget(){
        if(plan.scaleQ==11)return plan.cssH>=32&&3L*plan.pxW*plan.pxH<=ViewportPlan.CACHE_PIXELS;
        return plan.canPhaseCache()&&plan.frameCap()==3&&4L*plan.pxW*plan.pxH<=ViewportPlan.CACHE_PIXELS;
    }
    private boolean paired(){return cacheCount==2&&plan!=null&&plan.scaleQ==11&&!isLocal();}
    private Frame upper(){return cache[0].start<cache[1].start?cache[0]:cache[1];}
    private Frame lower(){return upper()==cache[0]?cache[1]:cache[0];}
    private boolean represented(int y){
        if(!paired()||!liveTiles())return false;
        int a=upper().start,b=lower().start;
        return y==a||y==b||rows.plan(11,plan.cssW,plan.cssH,plan.pxW,plan.pxH,
            viewport.getWidth(),viewport.getHeight(),pageHeight,a,y,b);
    }
    private int fractionalStart(){
        if(frame==null)return desired;
        if(!movingArticle()){
            if(frame.start==desired&&paired())singleFrame();
            return frame.start==desired?TileCoverage.NONE:desired;
        }
        if(frame.start==desired||represented(desired))return TileCoverage.NONE;
        if(cacheCount!=1||frame.start!=visibleY||frame.sequence<=0)return desired;
        int delta=desired-frame.start;
        if(delta%4!=0)return desired;
        int extent=delta>0?plan.maxScroll(pageHeight)-frame.start:frame.start;
        int stride=plan.alignDown(Math.min(extent,Math.min(3*plan.cssH/4,plan.cssH-8)));
        // Change only the additional tile's origin. Never round a requested scroll.
        if(Math.abs(delta)>=stride)return desired;
        return frame.start+(delta>0?stride:-stride);
    }
    private boolean articleEligible(){
        if(isLocal()||privateMode()||liveHtml==null||liveUrl==null||liveUrl.indexOf('?')>=0||
            remote==null||replacementFrame>=0||plan==null||!articleBudget()||
            viewport==null||!plan.fitsDisplay(viewport.getWidth(),viewport.getHeight()))return false;
        BrowserState.Entry entry=browser.active().current();
        return !entry.fromCache&&!entry.noStore&&entry.imageEligible&&entry.html==liveHtml&&liveUrl.equals(entry.url);
    }
    private boolean liveTiles(){
        return article!=null&&articleEligible()&&remote==lastRenderer&&
                article.current(epoch,remote,browser.active().current(),liveHtml);
    }
    private boolean movingArticle(){
        return resumed&&liveCancel==null&&!pageCache.reserved()&&viewport.preview==1f&&
                (viewport.flinging||(viewport.singleTouch&&viewport.moved));
    }
    private void singleFrame(){
        while(cacheCount>1)removeTile(0);
        rebuildCoverage();updateVisible();
    }
    private boolean canStitch(){return isLocal()?plan!=null&&plan.canPhaseCache():liveTiles();}
    private boolean phaseCache(){return plan!=null&&plan.integerScale()&&canStitch()&&cacheCount>0;}
    private void updateVisible(){
        if(paired()){
            if(represented(desired))visibleY=desired;
            else if(!represented(visibleY))visibleY=-1;
            return;
        }
        visibleY=frame==null||plan==null?-1:phaseCache()?coverage.nearest(desired):frame.start;
    }
    private void cancelRenderTick(){if(renderPosted&&viewport!=null){viewport.removeCallbacks(renderTick);renderPosted=false;}}
    private void scheduleLatest(){if(renderPosted){coalesced++;return;}renderPosted=true;viewport.postOnAnimation(renderTick);}
    private void clearFrame(){
        endInteraction();
        // Never reclassify an outstanding speculative reply as an exact frame
        // when the same entry loses eligibility before the worker returns.
        if(pendingPair&&waiting&&pendingEpoch==epoch)epoch++;
        pendingPair=false;article=null;revisionComplete();lastImageGrant=0;pendingSubmit=null;
        endSite();dismissValidation();
        if(runningValidation!=null||loadingImage){cancelFetch();updateChrome();}
        buttonListener=null;
        closeSearch();inPage.clear();
        if(back!=null&&!closed)updateNavigation();
        cancelRenderTick();viewport.endMotion();
        // A replaced or evicted document must relinquish its native session even if there is no next OPEN.
        if(remote!=null&&lastRenderer==remote){
            try{remote.send(Message.obtain(null,RenderService.DISCARD));}catch(RemoteException ignored){}
        }
        lastRenderer=null;
        for(int i=0;i<cacheCount;i++){cache[i].map.recycle();cache[i]=null;}cacheCount=0;frame=null;visibleY=-1;coverage.reset(plan==null?0:plan.cssH,pageHeight);viewport.invalidate();}
    private void removeTile(int i){cache[i].map.recycle();for(int j=i;j+1<cacheCount;j++)cache[j]=cache[j+1];cache[--cacheCount]=null;}
    private void rebuildCoverage(){coverage.rebuild(cacheCount,cacheCount>0?cache[0].start:0,cacheCount>1?cache[1].start:0,cacheCount>2?cache[2].start:0,plan==null?0:plan.cssH,pageHeight,canStitch()?plan.phaseStep()*2:0);}
    private void insertFrame(Frame newFrame){
        newFrame.map.prepareToDraw();
        boolean fractional=!isLocal()&&newFrame.plan.scaleQ==11;
        boolean join=fractional?pendingPair:canStitch()&&(isLocal()||movingArticle()||newFrame.start!=desired);
        if(fractional&&pendingPair){
            pendingPair=false;
            if(!liveTiles()||cacheCount!=1||frame==null||frame!=cache[0]||frame.start!=visibleY||
               !newFrame.plan.same(frame.plan)||newFrame.pageHeight!=frame.pageHeight||newFrame.epoch!=frame.epoch||
               newFrame.start!=pendingStart||newFrame.sequence<=frame.sequence||
               !plan.phaseAligned(Math.abs(newFrame.start-frame.start))||
               Math.abs(newFrame.start-frame.start)>plan.cssH-8||newFrame.start==frame.start){
                newFrame.map.recycle();clearFrame();return;
            }
        }
        if(!isLocal()&&join&&frame!=null&&(newFrame.pageHeight!=frame.pageHeight||newFrame.epoch!=frame.epoch)){
            article=null;join=false;
        }
        if(!join)while(cacheCount>0)removeTile(cacheCount-1);
        for(int i=cacheCount-1;i>=0;i--)if(cache[i].start==newFrame.start)removeTile(i);
        int cap=join?(fractional?2:plan.frameCap()):1;
        while(cacheCount>=cap){int victim=0,far=-1;for(int i=0;i<cacheCount;i++){int dist=Math.abs(cache[i].start-desired);if(dist>far){far=dist;victim=i;}}removeTile(victim);}
        cache[cacheCount++]=newFrame;frame=newFrame;rebuildCoverage();
    }
    private int nextStart(int direction){
        if(!isLocal()&&article!=null){
            if(!liveTiles()){clearFrame();}
            else if(plan.scaleQ==11)return fractionalStart();
            else return ArticleTiles.request(coverage,desired,direction,movingArticle());
        }
        return coverage.request(desired,direction,canStitch());
    }
    private void requestIfNeeded(boolean force,int direction){requestViewport(direction,null,0,0,null);}
    // Internal adapter seam for a document-bound runtime. No JS engine or external message entry here.
    private boolean applyText(int version,Messenger owner,byte[] source,String id,String token,String text){
        if(pageCache.reserved()||replacementFrame>=0||version!=epoch||owner==null||remote!=owner||lastRenderer!=owner||isLocal()||source==null||
           source!=liveHtml||!resumed||isFinishing()||closed||liveCancel!=null||waiting||decodeOutstanding||
           frame==null||frame.epoch!=epoch||desired!=visibleY||frame.start!=visibleY||plan==null||
           id==null||token==null||text==null||!id.matches("[A-Za-z0-9_-]{1,64}")||
           !token.matches("[A-Za-z0-9_-]{0,64}")||text.length()>2048)return false;
        byte[] bytes=(id+token+text).getBytes(java.nio.charset.StandardCharsets.UTF_8);
        if(bytes.length>id.length()+token.length()+2048||
                !(id+token+text).equals(new String(bytes,java.nio.charset.StandardCharsets.UTF_8)))return false;
        tapToken++;closeSearch();
        requestViewport(scrollDirection,bytes,id.length(),token.length(),null);
        return waiting;
    }
    private void requestViewport(int direction,byte[] payload,int idLength,int classLength,ImageChoices image){
        if(closed||remote==null||plan==null||decodeOutstanding)return;
        if(payload!=null&&(replacementFrame>=0||frame==null||frame.sequence<=0||remote!=lastRenderer))return;
        boolean recovering=replacementFrame>=0;
        int start=recovering?plan.clampScroll(pageHeight,desired):payload==null?nextStart(direction):visibleY;
        if(start<0)return;
        if(waiting){if(pendingEpoch!=epoch||pendingStart!=start)coalesced++;return;}
        pendingPair=article!=null&&plan.scaleQ==11&&payload==null&&!recovering&&start!=desired&&frame!=null;
        int req=++serial;pending=req;pendingEpoch=epoch;pendingPlan=plan;pendingStart=start;waiting=true;sentAt=SystemClock.elapsedRealtime();
        Bundle b=new Bundle();b.putInt(RenderService.GEN,req);b.putInt(RenderService.PAGE,page);b.putInt(RenderService.W,plan.cssW);b.putInt(RenderService.H,plan.cssH);b.putInt(RenderService.SCALE,plan.scaleQ);b.putInt(RenderService.Y,start);
        boolean open=lastRenderer!=remote||(frame==null&&!recovering);
        if(open&&recovering)revisionComplete();
        // Discard joined tiles before any revision or renderer replacement.
        if(payload!=null||open||recovering){
            if(article!=null){article=null;singleFrame();}
            if(open&&!recovering&&payload==null&&articleEligible()&&ArticleTiles.simple(liveHtml))
                article=new ArticleTiles(epoch,remote,browser.active().current(),liveHtml);
        }
        b.putBoolean(RenderService.OPEN,open);b.putInt(RenderService.DOC,epoch);
        if(open&&!isLocal()){if(liveHtml==null){waiting=false;status.setText("Page body no longer cached. Press Go or Reload to fetch it.");return;}b.putByteArray(RenderService.HTML,liveHtml);}
        int command=RenderService.RENDER;
        if(payload!=null){
            priorPaint=frame.sequence;
            b.putLong(RenderService.PAINT_SEQ,priorPaint);
            replacementFrame=req;b.putByteArray(RenderService.HTML,payload);
            if(image!=null){
                command=RenderService.IMAGE_SET;
                b.putLong(RenderService.TICKET,image.ticket);b.putInt(RenderService.SLOT,image.slot);
            }else{
                command=RenderService.TEXT_UPDATE;layoutFrame=req;
                b.putInt(RenderService.ID_LENGTH,idLength);b.putInt(RenderService.CLASS_LENGTH,classLength);
            }
        }
        Message msg=Message.obtain(null,command);msg.setData(b);msg.replyTo=receiver;
        try{remote.send(msg);lastRenderer=remote;ui.removeCallbacks(watchdog);ui.postDelayed(watchdog,15000);}catch(RemoteException ex){waiting=false;remote=null;if(replacementFrame>=0||article!=null)clearFrame();status.setText("Renderer disconnected. Reload.");}
    }
    private void showStatus(){
        if(frame==null){status.setText("Blood native · "+title()+" · rendering…");return;}
        if(liveCancel==null&&exporting==null)status.setText((privateMode()?"Private  ·  ":"")+title()+(isLocal()?"  ·  On device":browser.active().current().noStore?"  ·  Not saved":browser.active().current().fromCache?"  ·  Cached HTTPS":"  ·  Static HTTPS")+"  ·  Tap for metrics");
    }
    private void startMetrics(){
        try{metricsThread=new HandlerThread("blood-frame-metrics");metricsThread.start();metricsListener=(window,m,droppedReports)->windowTiming.recordWindow(m.getMetric(FrameMetrics.TOTAL_DURATION),Build.VERSION.SDK_INT>=31?m.getMetric(FrameMetrics.DEADLINE):-1,m.getMetric(FrameMetrics.FIRST_DRAW_FRAME)==1,droppedReports);getWindow().addOnFrameMetricsAvailableListener(metricsListener,new Handler(metricsThread.getLooper()));}catch(RuntimeException ex){if(metricsThread!=null)metricsThread.quitSafely();metricsThread=null;metricsListener=null;}
    }
    private void startGestureMetrics(){stopGestureMetrics();gestureRunning=true;lastVsync=0;Choreographer.getInstance().postFrameCallback(gestureFrame);}
    private void stopGestureMetrics(){gestureRunning=false;lastVsync=0;Choreographer.getInstance().removeFrameCallback(gestureFrame);}
    private void stopMetrics(){stopGestureMetrics();if(metricsListener!=null){try{getWindow().removeOnFrameMetricsAvailableListener(metricsListener);}catch(RuntimeException ignored){}metricsListener=null;}if(metricsThread!=null){metricsThread.quitSafely();metricsThread=null;}}
    private void showMetrics(){
        Frame f=frame;if(f==null){status.setText("No committed frame yet.");return;}
        String detail=String.format(Locale.US,"CSS viewport %d×%d\nBlood raster %d×%d (%.2fx)\nPhysical view %d×%d (%s)\nFrame cap %,d pixels; cache cap %,d pixels\nWorker %d ms; request-to-commit %d ms; decode %d ms\nRetained tiles %d; renders %d; cached moves %d\nCoalesced %d; stale frames dropped %d\nActual measured stage timing, not FPS.",f.plan.cssW,f.plan.cssH,f.plan.pxW,f.plan.pxH,f.plan.scaleQ/4.0,viewport.getWidth(),viewport.getHeight(),f.plan.fitsDisplay(viewport.getWidth(),viewport.getHeight())?"native fit":"display fit",ViewportPlan.MAX_PIXELS,ViewportPlan.CACHE_PIXELS,workerMs,totalMs,decodeMs,cacheCount,renderCount,cacheMoves,coalesced,dropped);
        FrameTiming.Stats w=windowTiming.snapshot(),g=gestureTiming.snapshot();
        Display active=viewport.getDisplay();
        float hz=active==null?0:active.getRefreshRate();
        if(active!=null){
            Display.Mode m=active.getMode();
            detail+=String.format(Locale.US,"\nCanvas View · window layer · mode %d · %d×%d at %.3f Hz",
                m.getModeId(),m.getPhysicalWidth(),m.getPhysicalHeight(),m.getRefreshRate());
        }
        detail+=String.format(Locale.US,"\n\nDisplay reported %.1f Hz; target 120 fps budget 8.33 ms.\nWindow TOTAL_DURATION (first draws excluded): %d samples, p50/95/99 %.2f/%.2f/%.2f ms, raw over 8.33ms %d.\nDeadline: %d paired samples, %d app deadline misses; first draws excluded %d, metric reports dropped %d.\nGesture vsync callback intervals: %d samples, p95 %.2f ms, over 8.33 ms %d.\nCache-served drag updates %d, missing viewport updates %d. Not presented FPS; compare on phone.",hz,w.count,w.p50/1e6,w.p95/1e6,w.p99/1e6,w.above120,w.deadlineSamples,w.deadlineMisses,w.firstExcluded,w.dropped,g.count,g.p95/1e6,g.above120,cacheMoves,cacheMissMoves);
        if(!isLocal())detail+="\nStatic HTTPS pages support one small embedded PNG. Tap text links or use Links. The menu supports simple search forms. Scripts and remote assets are unavailable.";
        dialog().setTitle("Renderer metrics").setMessage(detail).setPositiveButton("Close",null).show();
    }
    @Override public boolean onKeyShortcut(int keyCode,KeyEvent event){
        if(event.hasModifiers(KeyEvent.META_CTRL_ON)){
            switch(keyCode){
                case KeyEvent.KEYCODE_L:address.requestFocus();address.selectAll();return true;
                case KeyEvent.KEYCODE_R:if(liveCancel==null)reload();return true;
                case KeyEvent.KEYCODE_F:showReader();return true;
                case KeyEvent.KEYCODE_T:saveScroll();if(browser.newTab()){cancelFetch();activate();address.requestFocus();address.selectAll();}
                    else status.setText("Six-tab limit. Close a tab first.");return true;
                case KeyEvent.KEYCODE_W:saveScroll();cancelFetch();browser.closeActive();activate();return true;
            }
        }
        return super.onKeyShortcut(keyCode,event);
    }
    @Override public boolean onKeyUp(int keyCode,KeyEvent event){
        if(keyCode==KeyEvent.KEYCODE_ESCAPE&&address.hasFocus()){hideKeyboard();updateChrome();return true;}
        return super.onKeyUp(keyCode,event);
    }
    private void handleBack(){if(liveCancel!=null)reload();else if(inPage.can(-1)||browser.active().canBack())move(-1);else if(privateMode())togglePrivate();else finish();}
    @Override public void onBackPressed(){handleBack();}
    @Override protected void onDestroy(){endInteraction();closed=true;dismissTabs();revokeCache(false);pageCache.shutdown();downloads.clear();closeSearch();discardExternal();pendingSource=null;if(exporting!=null)exporting.set(true);exportIo.shutdownNow();if(unregisterBack!=null)unregisterBack.run();cancelRenderTick();stopMetrics();cancelFetch();fetcher.shutdownNow();decoder.shutdown();ui.removeCallbacks(watchdog);if(bound){unbindService(connection);bound=false;}for(int i=0;i<cacheCount;i++){cache[i].map.recycle();cache[i]=null;}cacheCount=0;frame=null;super.onDestroy();}
    private final class Viewport extends View{
        private float last,carry;private boolean singleTouch;private final Paint paint=new Paint(Paint.FILTER_BITMAP_FLAG);private final Rect source=new Rect(),target=new Rect();
        private final OverScroller fling=new OverScroller(MainActivity.this);
        private final ViewConfiguration config=ViewConfiguration.get(MainActivity.this);
        private VelocityTracker velocity;
        private float preview=1f,anchorX,anchorY;
        private boolean moved,flinging,canTap;
        private float downX,downY;
        private Frame pressed;
        private final ScaleGestureDetector pinch=new ScaleGestureDetector(MainActivity.this,new ScaleGestureDetector.SimpleOnScaleGestureListener(){
            @Override public boolean onScale(ScaleGestureDetector d){
                if(plan==null||frame==null)return false;
                float density=getResources().getDisplayMetrics().density;
                float current=getWidth()/(float)plan.cssW;
                float target=Math.max(Math.min(4f,density*.8f),Math.min(4f,current*preview*d.getScaleFactor()));
                preview=target/current;
                anchorX=d.getFocusX();anchorY=d.getFocusY();
                postInvalidateOnAnimation();
                return true;
            }
        });
        Viewport(){super(MainActivity.this);pinch.setQuickScaleEnabled(false);setBackgroundColor(paper);setContentDescription("Blood rendered document, swipe to scroll or tap supported text links");setFocusable(true);}
        @Override protected void onSizeChanged(int w,int h,int oldw,int oldh){
            ViewportPlan nextPlan=ViewportPlan.choose(w,h,getResources().getDisplayMetrics().density);
            if(nextPlan==null)return;
            if(plan==null||!plan.same(nextPlan)||(article!=null&&plan.scaleQ==11&&!plan.fitsDisplay(w,h))){plan=nextPlan;epoch++;pageHeight=0;clearFrame();requestIfNeeded(true,0);}else{if(!canStitch())while(cacheCount>1)removeTile(0);rebuildCoverage();updateVisible();invalidate();requestIfNeeded(true,scrollDirection);}
        }
        @Override protected void onDraw(Canvas c){
            super.onDraw(c);Frame f=frame;int y=visibleY;if(f==null||f.map.isRecycled()||f.epoch!=epoch||y<0)return;
            // Mark only valid content draws. No address, document, query or scroll data.
            // Perfetto must correlate this marker with a presented SurfaceFlinger frame.
            boolean trace=Build.VERSION.SDK_INT>=29&&Trace.isEnabled();
            if(trace){
                Display display=getDisplay();
                if(display==null)trace=false;
                else{
                    Display.Mode mode=display.getMode();
                    Trace.beginSection("Blood.Viewport/"+mode.getModeId()+"/"+
                        Math.round(mode.getRefreshRate()*1000)+"/"+Math.round(display.getRefreshRate()*1000)+
                        (c.isHardwareAccelerated()?"/hw":"/sw"));
                }
            }
            try{drawDocument(c,f,y);}finally{if(trace)Trace.endSection();}
        }
        private void drawPair(Canvas c,int y,int width,int height){
            if(!represented(y))return;
            Frame a=upper(),b=lower();
            if(y==a.start||y==b.start){
                source.set(0,0,width,height);target.set(source);
                c.drawBitmap(y==a.start?a.map:b.map,source,target,paint);return;
            }
            source.set(0,rows.skip,width,rows.skip+rows.cut);
            target.set(0,0,width,rows.cut);c.drawBitmap(a.map,source,target,paint);
            source.set(0,0,width,height-rows.cut);
            target.set(0,rows.cut,width,height);c.drawBitmap(b.map,source,target,paint);
        }
        private void drawDocument(Canvas c,Frame f,int y){
            int h=f.plan.cssH,end=y+h,row=y,q=f.plan.scaleQ;
            int width=f.plan.displayWidth(getWidth()),height=f.plan.displayHeight(getHeight());
            paint.setFilterBitmap(preview!=1f||!f.plan.fitsDisplay(width,height));
            if(preview!=1f){c.save();c.scale(preview,preview,anchorX,anchorY);}
            if(paired())drawPair(c,y,width,height);
            else if(!phaseCache()){source.set(0,0,f.map.getWidth(),f.map.getHeight());target.set(0,0,width,height);c.drawBitmap(f.map,source,target,paint);}
            else while(row<end){
                Frame tile=null;
                for(int i=0;i<cacheCount;i++){Frame cand=cache[i];if(cand.start<=row&&cand.start+h>row&&(tile==null||cand.start<tile.start))tile=cand;}
                if(tile==null)break;
                int next=Math.min(end,tile.start+h),top=row-tile.start;
                source.set(0,ViewportPlan.raster(top,q),tile.map.getWidth(),ViewportPlan.raster(top+next-row,q));
                target.set(0,Math.round((row-y)*height/(float)h),width,Math.round((next-y)*height/(float)h));
                c.drawBitmap(tile.map,source,target,paint);row=next;
            }
            if(preview!=1f)c.restore();
            if(f.pageHeight>h){float bar=Math.max(dp(24),getHeight()*((float)h/f.pageHeight));float pos=(getHeight()-bar)*y/Math.max(1,f.pageHeight-h);paint.setColor(accent);c.drawRect(getWidth()-dp(4),pos,getWidth()-dp(1),pos+bar,paint);}
        }
        private void settleArticle(){
            if(article==null)return;
            if(frame!=null&&frame.start==desired)singleFrame();
            else requestIfNeeded(true,scrollDirection);
        }
        void endMotion(){
            pressed=null;fling.forceFinished(true);flinging=false;singleTouch=false;preview=1f;
            if(velocity!=null){velocity.recycle();velocity=null;}
            stopGestureMetrics();
        }
        @Override protected void onWindowVisibilityChanged(int visibility){
            super.onWindowVisibilityChanged(visibility);
            if(visibility!=VISIBLE&&fling!=null)endMotion();
        }
        private void moveTo(int y){
            if(plan==null||pageHeight<=0)return;
            int proposed=plan.clampScroll(pageHeight,y);
            if(proposed==desired)return;
            int oldVisible=visibleY;
            scrollDirection=Integer.compare(proposed,desired);desired=proposed;moved=true;
            updateVisible();
            if(frame!=null&&visibleY==desired)cacheMoves++;else cacheMissMoves++;
            if(oldVisible!=visibleY)postInvalidateOnAnimation();
            scheduleLatest();
        }
        private void commitZoom(){
            if(plan==null||preview==1f)return;
            float ratio=preview;
            preview=1f;invalidate();
            ViewportPlan nextPlan=ViewportPlan.choose(getWidth(),getHeight(),ratio*getWidth()/plan.cssW);
            if(nextPlan==null||plan.same(nextPlan))return;
            desired=Math.max(0,Math.min(16384,desired+Math.round((plan.cssH-nextPlan.cssH)*anchorY/Math.max(1,getHeight()))));
            epoch++;plan=nextPlan;pageHeight=0;clearFrame();
        }
        @Override public void computeScroll(){
            if(!flinging||closed)return;
            if(fling.computeScrollOffset()){moveTo(fling.getCurrY());postInvalidateOnAnimation();}
            else{endMotion();settleArticle();persist();showStatus();}
        }
        @Override public boolean onTouchEvent(MotionEvent e){
            final int action=e.getActionMasked();
            if(action==MotionEvent.ACTION_DOWN){
                tapToken++;
                canTap=replacementFrame<0&&!flinging&&!waiting&&!decodeOutstanding;
                endMotion();pressed=frame;downX=e.getX();downY=e.getY();
                last=downY;carry=0;singleTouch=true;moved=false;
                velocity=VelocityTracker.obtain();startGestureMetrics();
            }
            if(canTap){
                final int count=e.getHistorySize();
                int slop=config.getScaledTouchSlop();
                if(e.getPointerCount()!=1||e.getEventTime()-e.getDownTime()>=ViewConfiguration.getLongPressTimeout())canTap=false;
                for(int i=0;canTap&&i<=count;i++){
                    float dx=(i==count?e.getX():e.getHistoricalX(i))-downX;
                    float dy=(i==count?e.getY():e.getHistoricalY(i))-downY;
                    if(!(dx*dx+dy*dy<=slop*slop))canTap=false;
                }
            }
            if(velocity!=null)velocity.addMovement(e);
            if(action==MotionEvent.ACTION_POINTER_DOWN||action==MotionEvent.ACTION_POINTER_UP)singleTouch=false;
            pinch.onTouchEvent(e);
            if(action==MotionEvent.ACTION_MOVE&&singleTouch&&(!canTap||isLocal())&&e.getPointerCount()==1&&plan!=null&&pageHeight>0){
                carry+=(last-e.getY())*plan.cssH/Math.max(1f,getHeight());last=e.getY();
                int delta=(int)carry;carry-=delta;
                moveTo(desired+delta);
            }
            if(action==MotionEvent.ACTION_UP||action==MotionEvent.ACTION_CANCEL){
                boolean click=singleTouch&&canTap&&!moved&&pressed==frame&&action==MotionEvent.ACTION_UP;
                if(singleTouch&&moved&&velocity!=null&&plan!=null&&action==MotionEvent.ACTION_UP){
                    velocity.computeCurrentVelocity(1000,config.getScaledMaximumFlingVelocity());
                    float speed=-velocity.getYVelocity();
                    if(Math.abs(speed)>=config.getScaledMinimumFlingVelocity()){
                        fling.fling(0,desired,0,Math.round(speed*plan.cssH/Math.max(1,getHeight())),0,0,0,plan.maxScroll(pageHeight));
                        flinging=true;postInvalidateOnAnimation();
                    }
                }
                if(velocity!=null){velocity.recycle();velocity=null;}
                if(action==MotionEvent.ACTION_UP)commitZoom();else{preview=1f;invalidate();}
                cancelRenderTick();
                if(!flinging&&article!=null)singleTouch=false;
                requestIfNeeded(true,scrollDirection);
                if(!flinging){endMotion();settleArticle();persist();showStatus();}
                if(click){performClick();hitLink(e.getX(),e.getY());}
            }
            return true;
        }
        @Override public boolean performClick(){super.performClick();return true;}
    }
}
