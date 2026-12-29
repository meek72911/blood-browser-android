package io.meek.bloodreader;

import android.content.Context;
import android.os.SystemClock;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.IOException;
import java.security.KeyStore;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;

/** One dedicated Android Keystore alias, never shared with the session store. */
final class AndroidCacheDisk {
    private AndroidCacheDisk(){}
    private static final String ALIAS="blood.browser.http-cache.v1";
    private static final CacheDisk.Keys KEYS=new CacheDisk.Keys(){
        @Override public SecretKey create()throws Exception{
            KeyGenerator generator=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT)
                    .setKeySize(256).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setRandomizedEncryptionRequired(true).build());
            return generator.generateKey();
        }
        @Override public void destroy()throws Exception{
            KeyStore keys=KeyStore.getInstance("AndroidKeyStore");
            keys.load(null);
            if(keys.containsAlias(ALIAS))keys.deleteEntry(ALIAS);
            if(keys.containsAlias(ALIAS))throw new IOException("Cache key removal failed");
        }
    };
    static CacheDisk open(Context context,boolean optedIn,boolean privateMode)throws IOException{
        if(!optedIn||privateMode)return null;
        return CacheDisk.open(context.getNoBackupFilesDir().toPath(),true,false,SystemClock::elapsedRealtimeNanos,KEYS);
    }
    static void clear(Context context)throws IOException{
        CacheDisk.clear(context.getNoBackupFilesDir().toPath(),KEYS);
    }
}
