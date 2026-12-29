package io.meek.bloodreader;
import android.content.Context;
import android.content.SharedPreferences;
import java.util.concurrent.Callable;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.AtomicFile;
import java.io.*;
import java.security.KeyStore;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;

/** One process-wide queue orders writes across Activity recreation. No plaintext fallback. */
final class SessionStore {
    static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final String ALIAS="blood.browser.session.v1";
    private final AtomicFile file;
    SessionStore(Context context) {
        file=new AtomicFile(new File(context.getNoBackupFilesDir(),"web.session"));
    }
    private SecretKey key(boolean create) throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey key=(SecretKey)keys.getKey(ALIAS,null);
        if(key!=null)return key;
        if(!create)throw new IOException("Missing key");
        KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
        generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).build());
        return generator.generateKey();
    }
    void write(byte[] plain) throws Exception {
        Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.ENCRYPT_MODE,key(true));
        byte[] iv=aes.getIV(), data=aes.doFinal(plain);
        if(iv.length!=12)throw new IOException("Unexpected IV size");
        FileOutputStream out=file.startWrite();
        try{out.write(iv);out.write(data);file.finishWrite(out);}
        catch(Exception error){file.failWrite(out);throw error;}
    }
    // Access only on IO. Mark the attempt durably before touching the Keystore or
    // the selected AtomicFile record, even when Android recovers a legacy backup.
    static final String PAUSED="encrypted-restore-paused";
    static final String REMEMBER="remember-web";
    // One preference snapshot at each boundary. Forget removes both flags,
    // and a successful save retires the pause marker for this attempt.
    static boolean restorePending(SharedPreferences prefs){
        try{
            java.util.Map<String,?> flags=prefs.getAll();
            return Boolean.TRUE.equals(flags.get(REMEMBER))&&Boolean.TRUE.equals(flags.get(PAUSED));
        }catch(RuntimeException invalid){return false;}
    }
    static BrowserState restore(SharedPreferences prefs, boolean manual, Callable<BrowserState> read) throws Exception {
        if(!prefs.getBoolean(REMEMBER,false)||(!manual&&prefs.getBoolean(PAUSED,false)))return null;
        if(!prefs.edit().putBoolean(PAUSED,true).commit())throw new IOException("Cannot guard restore");
        if(!restorePending(prefs))return null;
        // A decoded session can be stale before UI handoff. Only the existing
        // successful save after activation (or Forget) resumes automatic reads.
        BrowserState decoded=read.call();
        return restorePending(prefs)?decoded:null;
    }
    private static final int MAX_RECORD=BrowserState.MAX_SNAPSHOT+28;
    static byte[] bounded(InputStream input)throws IOException{
        byte[] buffer=new byte[MAX_RECORD+1];
        int used=0;
        while(used<buffer.length){
            int count=input.read(buffer,used,buffer.length-used);
            if(count<0)break;
            if(count==0)throw new IOException("Stalled record");
            used+=count;
        }
        if(used<28||used>MAX_RECORD)throw new IOException("Invalid record size");
        return java.util.Arrays.copyOf(buffer,used);
    }
    BrowserState read() throws Exception {
        byte[] data;
        try(FileInputStream in=file.openRead()){data=bounded(in);}
        Cipher aes=Cipher.getInstance("AES/GCM/NoPadding");
        aes.init(Cipher.DECRYPT_MODE,key(false),new GCMParameterSpec(128,data,0,12));
        return BrowserState.restore(aes.doFinal(data,12,data.length-12));
    }
    void forget() throws Exception {
        KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        keys.deleteEntry(ALIAS);
        file.delete();
        if(file.getBaseFile().exists())throw new IOException("Session remains");
    }
}
