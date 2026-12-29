package io.meek.bloodreader;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import android.view.*;
import android.widget.*;
import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Locale;
import java.util.function.BooleanSupplier;
import java.util.function.Predicate;

/** Activity-owned foreground flow. All methods and policy callbacks run on the main thread. */
final class DownloadPanel {
    private static final int REQUEST=816;
    private static final String MIME="application/octet-stream";
    private final Activity activity;
    private final Handler ui=new Handler(Looper.getMainLooper());
    private AlertDialog dialog;
    private DownloadWorker worker;
    private RouteGate.Approved top,target;
    private Predicate<URI> blocked;
    private BooleanSupplier current;
    private volatile int generation;
    private int picking=-1;
    private ProgressBar progress;
    private TextView status;
    private Button primary,secondary;
    private byte[] expected;
    private EditText checksum;
    private boolean checking;

    private final DownloadTransfer.Exchange exchange;
    DownloadPanel(Activity a){this(a,SecureHttps::download);}
    DownloadPanel(Activity a,DownloadTransfer.Exchange transport){activity=a;exchange=transport;}
    boolean active(){return dialog!=null||worker!=null;}
    private boolean alive(){return !activity.isFinishing()&&!activity.isDestroyed();}
    private boolean allowed(RouteGate.Approved route){
        try{
            return alive()&&current.getAsBoolean()&&top.origin.equals(route.origin)&&
                !blocked.test(ImageRequest.checked(top))&&!blocked.test(ImageRequest.checked(route));
        }catch(IOException|RuntimeException denied){return false;}
    }
    private void notice(String message){
        if(alive())Toast.makeText(activity,message,Toast.LENGTH_LONG).show();
    }
    private void exit(String message){clear();notice(message);}
    private static void protect(View v){
        v.setFilterTouchesWhenObscured(true);
        v.setSaveEnabled(false);
        if(Build.VERSION.SDK_INT>=29)v.setOnTouchListener((view,event)->
            (event.getFlags()&MotionEvent.FLAG_WINDOW_IS_PARTIALLY_OBSCURED)!=0);
    }
    private void present(AlertDialog d){
        if(dialog!=null)dialog.dismiss();
        dialog=d;
        d.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        d.setCanceledOnTouchOutside(false);
        d.setOnCancelListener(which->{if(dialog==which)clear();});
        d.show();
        for(int id:new int[]{-1,-2,-3}){
            Button button=d.getButton(id);
            if(button!=null)protect(button);
        }
        TextView text=d.findViewById(android.R.id.message);
        if(text!=null){
            text.setTextDirection(View.TEXT_DIRECTION_LTR);
            text.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
            text.setSaveEnabled(false);text.setEllipsize(null);text.setMaxLines(Integer.MAX_VALUE);
        }
    }
    void show(String currentUrl,byte[] html,boolean restricted,Predicate<URI> blocked,BooleanSupplier current){
        if(!alive()||active())return;
        if(picking!=-1){notice("Finish the previous file picker first.");return;}
        if(restricted||current==null||blocked==null||html==null||html.length>SecureHttps.MAX_BODY){
            notice("Downloads require a public, non-private HTTPS page.");return;
        }
        this.current=current;this.blocked=blocked;
        ArrayList<RouteGate.Approved> choices=new ArrayList<>();
        ArrayList<String> urls=new ArrayList<>();
        try{
            top=RouteGate.approveUrl(currentUrl);
            if(!currentUrl.equals(top.url.toASCIIString())||!allowed(top))throw new IOException();
            String source=new String(html,StandardCharsets.UTF_8);
            if(source.indexOf(0)>=0||source.toLowerCase(Locale.ROOT).contains("<base"))throw new IOException();
            for(NetworkDocument.Link link:NetworkDocument.downloads(currentUrl,html)){
                if(!allowed(link.route))continue;
                choices.add(link.route);
                urls.add(link.route.url.toASCIIString());
            }
        }catch(IOException|RuntimeException rejected){exit("Downloads unavailable for this page.");return;}
        if(choices.isEmpty()){exit("No eligible same-origin HTTPS links on this page.");return;}
        // Show resolved URLs only. Never use a site's label or suggested filename.
        ArrayAdapter<String> rows=new ArrayAdapter<String>(activity,android.R.layout.simple_list_item_1,urls){
            @Override public View getView(int position,View convert,ViewGroup parent){
                TextView text=(TextView)super.getView(position,convert,parent);
                text.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                text.setTextDirection(View.TEXT_DIRECTION_LTR);
                text.setSingleLine(false);text.setMaxLines(3);text.setEllipsize(android.text.TextUtils.TruncateAt.END);
                text.setSaveEnabled(false);
                return text;
            }
        };
        AlertDialog chooser=new AlertDialog.Builder(activity).setTitle("Download a link")
            .setAdapter(rows,(owner,i)->{
                if(owner!=dialog||!dialog.isShowing())return;
                target=choices.get(i);
                if(!allowed(target)){exit("The page or download policy changed.");return;}
                confirm();
            }).setNegativeButton("Cancel",(owner,i)->{if(owner==dialog)clear();}).create();
        present(chooser);
        protect(chooser.getListView());
    }
    // Empty or malformed input must never silently switch to an unchecked transfer.
    static byte[] parseDigest(CharSequence text){
        if(text==null||text.length()!=64)return null;
        byte[] result=new byte[32];
        for(int i=0;i<64;i++){
            char c=text.charAt(i);
            int digit=c<128?Character.digit(c,16):-1;
            if(digit<0)return null;
            result[i/2]=(byte)((result[i/2]<<4)|digit);
        }
        return result;
    }
    private void forgetDigest(){
        if(checksum!=null){checksum.getText().clear();checksum=null;}
        if(expected!=null){java.util.Arrays.fill(expected,(byte)0);expected=null;}
    }
    private void editDigest(){
        forgetDigest();
        EditText input=checksum=new EditText(activity);
        input.setHint("64 hexadecimal characters");
        input.setContentDescription("Expected SHA-256");
        input.setTypeface(android.graphics.Typeface.MONOSPACE);
        input.setTextDirection(View.TEXT_DIRECTION_LTR);
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE|
            android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setMaxLines(4);
        // One extra character ensures a long paste can never be truncated to a valid digest.
        input.setFilters(new android.text.InputFilter[]{(source,start,end,dest,first,last)->{
            int remaining=65-(dest.length()-(last-first));
            if(end-start<=remaining)return null;
            return remaining<=0?"":source.subSequence(start,start+remaining-1).toString()+"…";
        }});
        input.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        input.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
        if(Build.VERSION.SDK_INT>=29)input.setImportantForContentCapture(View.IMPORTANT_FOR_CONTENT_CAPTURE_NO_EXCLUDE_DESCENDANTS);
        protect(input);
        AlertDialog editor=new AlertDialog.Builder(activity).setTitle("Expected SHA-256")
            .setMessage("Use a checksum from a trusted source. A mismatch stops the download before you choose a file.")
            .setView(input).setNegativeButton("Cancel",(d,i)->{if(d==dialog)clear();})
            .setPositiveButton("Review",null).create();
        present(editor);
        editor.getButton(-1).setOnClickListener(v->{
            if(dialog!=editor||!editor.isShowing()||input!=checksum)return;
            if(!allowed(target)){exit("The page or download policy changed.");return;}
            byte[] digest=parseDigest(input.getText());
            if(digest==null){input.setError("Enter exactly 64 digits using 0–9 and A–F.");return;}
            expected=digest;checksum=null;input.getText().clear();confirm();
        });
    }
    private String expectedText(){
        if(expected==null)return "";
        StringBuilder b=new StringBuilder("\n\nExpected SHA-256\n");
        for(byte value:expected)b.append(Character.forDigit((value>>>4)&15,16)).append(Character.forDigit(value&15,16));
        return b.toString();
    }
    private void confirm(){
        AlertDialog approve=new AlertDialog.Builder(activity).setTitle("Download up to 32 MiB?")
            .setMessage(target.url.toASCIIString()+"\n\nThis sends a request to the site. Check the full address. "+
                "No cookies or redirects. Keep this screen open. You can choose a .bin file after the transfer."+
                expectedText())
            .setNeutralButton(expected==null?"SHA-256":"Edit hash",(owner,i)->{
                if(owner!=dialog||!dialog.isShowing())return;
                if(!allowed(target)){exit("The page or download policy changed.");return;}
                editDigest();
            })
            .setNegativeButton("Cancel",(owner,i)->{if(owner==dialog)clear();})
            .setPositiveButton("Download",(owner,i)->{
                if(owner!=dialog||!dialog.isShowing())return;
                if(!allowed(target)){exit("The page or download policy changed.");return;}
                start();
            }).create();
        present(approve);
    }
    private void start(){
        int version=++generation;
        worker=new DownloadWorker(activity.getNoBackupFilesDir(),()->ui.post(()->{
            if(generation==version&&worker!=null)refresh();
        }),exchange);
        checking=expected!=null;
        boolean started=worker.start(top,target,false,false,expected);
        forgetDigest();
        if(!started){exit("Another transfer is busy or this link is unsupported.");return;}
        LinearLayout body=new LinearLayout(activity);
        body.setOrientation(LinearLayout.VERTICAL);
        int dp=(int)(activity.getResources().getDisplayMetrics().density*20);
        body.setPadding(dp,dp/2,dp,dp/2);
        status=new TextView(activity);
        status.setTextDirection(View.TEXT_DIRECTION_LTR);status.setSaveEnabled(false);
        status.setTextSize(15);
        body.addView(status);
        progress=new ProgressBar(activity,null,android.R.attr.progressBarStyleHorizontal);
        progress.setMax(1000);progress.setSaveEnabled(false);
        body.addView(progress);
        AlertDialog d=new AlertDialog.Builder(activity).setTitle("Downloading").setView(body)
            .setPositiveButton("Pause",null).setNegativeButton("Cancel",null).create();
        present(d);
        d.setOnCancelListener(owner->{
            if(dialog==owner){
                boolean writing=worker.snapshot().state==DownloadWorker.State.SAVING;
                exit(writing?"Save canceled. Check for a partial file.":"Download closed.");
            }
        });
        primary=d.getButton(-1);secondary=d.getButton(-2);
        refresh();
    }
    private void refresh(){
        DownloadWorker.Snapshot s=worker.snapshot();
        if(!allowed(target)){exit("The page or download policy changed.");return;}
        String size=String.format(Locale.US,"%,d of %,d bytes",s.bytes,s.total);
        String title,detail,action=null;
        Runnable command=null;
        boolean done=false;
        switch(s.state){
            case RUNNING:
                title="Downloading";detail=s.total==0?"Connecting securely…":size;
                action="Pause";command=()->worker.pause();break;
            case PAUSING:title="Pausing";detail=size;break;
            case PAUSED:
                title="Download paused";detail=size+"\nResume checks the server’s file version.";
                action="Resume";command=()->worker.resume();break;
            case READY:
                title="Ready to save";detail=size+(checking?"\nExpected SHA-256 matched.":"\nNo expected checksum supplied.")+"\nChoose a trusted location and enter a name ending in .bin. "+
                    "A matching checksum does not guarantee a safe file.";
                action="Save as…";command=this::choose;break;
            case PICKING:title="Choose a destination";detail="Enter a name ending in .bin.";break;
            case SAVING:title="Saving";detail="Writing and checking the selected file…";break;
            case CANCELLING:title="Canceling";detail="Closing the transfer…";break;
            case CANCELED:title="Download canceled";detail="Temporary file discarded.";done=true;break;
            case RESTART_REQUIRED:title="Cannot pause this file";detail="Start a new download to try again.";done=true;break;
            case SAVED_VERIFIED:title="Saved and verified";detail=size+"\nSHA-256\n"+s.sha256;done=true;break;
            case SAVED_UNVERIFIED:title="Saved without verification";detail="The provider did not grant readback access.";done=true;break;
            case OUTPUT_INCOMPLETE:title="Save not verified";detail="The selected file may be empty, incomplete or incorrect.";done=true;break;
            default:
                if(s.digestMismatch){
                    title="SHA-256 mismatch";detail="File discarded. Verify the checksum with a trusted source before retrying.";
                    action="Try again";done=true;
                    command=()->{generation++;worker.close();worker=null;checking=false;editDigest();};
                }else{
                    title="Download failed";detail="The request failed or the response was unsupported. Check the link and try again.";done=true;
                }
                break;
        }
        dialog.setTitle(title);status.setText(detail);
        progress.setVisibility(done?View.GONE:View.VISIBLE);
        progress.setIndeterminate(s.total==0||s.state==DownloadWorker.State.SAVING);
        if(s.total>0)progress.setProgress((int)(1000*s.bytes/s.total));
        final Runnable run=command;
        final DownloadWorker instance=worker;
        primary.setVisibility(run==null?View.GONE:View.VISIBLE);
        primary.setText(action);
        primary.setOnClickListener(v->{
            if(worker!=instance||worker.snapshot().state!=s.state)return;
            if(!allowed(target)){exit("The page or download policy changed.");return;}
            if(run!=null)run.run();
        });
        secondary.setText(done?"Done":"Cancel");
        secondary.setEnabled(s.state!=DownloadWorker.State.CANCELLING);
        final boolean terminal=done;
        secondary.setOnClickListener(v->{
            if(worker!=instance)return;
            if(terminal)clear();else if(!worker.cancel())refresh();
        });
    }
    private void choose(){
        if(picking!=-1||!worker.beginPicker())return;
        picking=generation;
        Intent picker=new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType(MIME);
        // No EXTRA_TITLE, server filename, URI hint or persistent grants.
        try{activity.startActivityForResult(picker,REQUEST);}
        catch(RuntimeException failure){picking=-1;exit("No available file picker.");}
    }
    private static boolean destination(ContentResolver resolver,Uri uri){
        if(!MIME.equalsIgnoreCase(resolver.getType(uri)))return false;
        try(Cursor c=resolver.query(uri,new String[]{OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(c==null||!c.moveToFirst())return false;
            String name=c.getString(0);
            if(name==null||name.length()<5||name.length()>255||name.startsWith(".")||
               !name.regionMatches(true,name.length()-4,".bin",0,4)||c.moveToNext())return false;
            for(int i=0;i<name.length();){
                int cp=name.codePointAt(i);i+=Character.charCount(cp);
                int type=Character.getType(cp);
                if(cp=='/'||cp=='\\'||cp==':'||Character.isISOControl(cp)||type==Character.FORMAT||
                   type==Character.SURROGATE||type==Character.LINE_SEPARATOR||type==Character.PARAGRAPH_SEPARATOR)return false;
            }
            return true;
        }
    }
    boolean result(int request,int result,Intent data){
        if(request!=REQUEST)return false;
        int pending=picking;picking=-1;
        if(pending!=generation||worker==null||worker.snapshot().state!=DownloadWorker.State.PICKING)return true;
        if(!allowed(target)){exit("The page or download policy changed.");return true;}
        if(result!=Activity.RESULT_OK||data==null){exit("Save canceled.");return true;}
        try{
            Uri uri=data.getData();
            int flags=data.getFlags();
            if(uri==null||!"content".equals(uri.getScheme())||uri.getAuthority()==null||
               uri.getAuthority().isEmpty()||uri.getUserInfo()!=null||uri.getFragment()!=null||
               uri.getQuery()!=null||data.getClipData()!=null||data.getSelector()!=null||
               (flags&Intent.FLAG_GRANT_WRITE_URI_PERMISSION)==0||DocumentsContract.isTreeUri(uri)||
               !DocumentsContract.isDocumentUri(activity,uri))throw new IOException();
            ContentResolver resolver=activity.getContentResolver();
            boolean read=(flags&Intent.FLAG_GRANT_READ_URI_PERMISSION)!=0;
            DownloadWorker instance=worker;
            if(!instance.save(()->{
                if(pending!=generation||!destination(resolver,uri)||pending!=generation||
                   instance.snapshot().state!=DownloadWorker.State.SAVING)throw new IOException();
                return resolver.openOutputStream(uri,"wt");
            },read?()->{
                if(pending!=generation||instance.snapshot().state!=DownloadWorker.State.SAVING)throw new IOException();
                return resolver.openInputStream(uri);
            }:null))throw new IOException();
        }catch(IOException|RuntimeException denied){exit("Choose a writable .bin document using the system picker.");}
        return true;
    }
    void onStop(){
        if(worker==null||worker.snapshot().state!=DownloadWorker.State.PICKING)clear();
        else worker.stop();
    }
    void clear(){
        generation++;
        if(worker!=null){worker.close();worker=null;}
        AlertDialog old=dialog;dialog=null;
        if(old!=null)old.dismiss();
        forgetDigest();checking=false;
        top=null;target=null;current=null;blocked=null;
        status=null;progress=null;primary=null;secondary=null;
        // A previously launched picker keeps its generation until that result is consumed.
    }
}
