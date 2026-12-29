package io.meek.bloodreader;
import android.content.Context;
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
    BrowserState read() throws Exception {
        if(file.getBaseFile().length()>BrowserState.MAX_SNAPSHOT+28)throw new IOException("Size");
        byte[] data=file.readFully();
        if(data.length<28)throw new IOException("Missing record");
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
