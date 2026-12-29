package io.meek.bloodreader;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;
import android.provider.OpenableColumns;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileLock;
import java.util.concurrent.atomic.AtomicBoolean;

/** Single, user-selected SAF document. No fallback to a truncating or write-only stream. */
final class HistoryPicker {
    private static final int GRANTS=Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION;
    private static int next=17000;
    final int request,profile,epoch,navigation;
    final BrowserState.Tab tab;
    final String preview;
    final DocumentExport.Snapshot snapshot;

    HistoryPicker(int profile,int epoch,int navigation,BrowserState.Tab tab,String preview)throws IOException{
        if(next>65535)throw new IOException();
        request=next++;this.profile=profile;this.epoch=epoch;this.navigation=navigation;
        this.tab=tab;this.preview=preview;
        snapshot=DocumentExport.history(preview);
    }
    Intent create(){
        return new Intent(Intent.ACTION_CREATE_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain").putExtra(Intent.EXTRA_TITLE,snapshot.filename);
    }
    static Uri destination(Activity activity,Intent data)throws IOException{
        Uri uri=data==null?null:data.getData();
        if(uri==null||!"content".equals(uri.getScheme())||uri.getAuthority()==null||
           uri.getAuthority().isEmpty()||!uri.getAuthority().equals(uri.getEncodedAuthority())||
           uri.getUserInfo()!=null||uri.getPort()!=-1||uri.getFragment()!=null||uri.getQuery()!=null||
           data.getClipData()!=null||data.getSelector()!=null||(data.getFlags()&GRANTS)!=GRANTS||
           DocumentsContract.isTreeUri(uri)||!DocumentsContract.isDocumentUri(activity,uri))
            throw new IOException();
        return uri;
    }
    static void save(ContentResolver resolver,Uri uri,DocumentExport.Snapshot snapshot,AtomicBoolean stop)throws IOException{
        if(stop.get())throw new IOException();
        String[] columns={OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE};
        try(Cursor c=resolver.query(uri,columns,null,null,null)){
            if(c==null||!c.moveToFirst())throw new IOException();
            int name=c.getColumnIndexOrThrow(columns[0]),size=c.getColumnIndexOrThrow(columns[1]);
            if(c.getType(size)!=Cursor.FIELD_TYPE_INTEGER||c.getLong(size)!=0||
               !DocumentExport.safeDestination(c.getString(name),resolver.getType(uri))||c.moveToNext())
                throw new IOException();
        }
        if(stop.get())throw new IOException();
        // Require a new, empty, seekable file. Check the actual descriptor under
        // a lock as well as the provider's metadata. Never use "w", "wt" or truncate.
        try(ParcelFileDescriptor fd=resolver.openFileDescriptor(uri,"rw")){
            if(fd==null||fd.getStatSize()!=0||stop.get())throw new IOException();
            try(ParcelFileDescriptor.AutoCloseOutputStream out=new ParcelFileDescriptor.AutoCloseOutputStream(fd);
                FileLock lock=out.getChannel().tryLock()){
                if(lock==null||out.getChannel().size()!=0||out.getChannel().position()!=0||stop.get())
                    throw new IOException();
                snapshot.write(out,stop);
                if(out.getChannel().size()!=snapshot.size)throw new IOException();
            }
        }
        if(stop.get())throw new IOException();
        try(InputStream in=resolver.openInputStream(uri)){snapshot.verify(in);}
        if(stop.get())throw new IOException();
    }
}
