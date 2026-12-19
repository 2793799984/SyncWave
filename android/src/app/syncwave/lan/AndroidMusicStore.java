package app.syncwave.lan;

import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import java.io.File;
import java.nio.ByteBuffer;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import syncwave.MusicStore;

final class AndroidMusicStore extends MusicStore {
    private static final String ALIAS = "syncwave.music.v1";
    AndroidMusicStore(File folder) { super(folder); }

    protected byte[] crypt(byte[] input, boolean encrypt) throws Exception {
        KeyStore keys = KeyStore.getInstance("AndroidKeyStore");
        keys.load(null);
        SecretKey key = (SecretKey)keys.getKey(ALIAS,null);
        if (key==null && encrypt) {
            KeyGenerator generator = KeyGenerator.getInstance("AES","AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        if (!encrypt) {
            cipher.init(Cipher.DECRYPT_MODE,key,new GCMParameterSpec(128,input,0,12));
            return cipher.doFinal(input,12,input.length-12);
        }
        cipher.init(Cipher.ENCRYPT_MODE,key);
        byte[] sealed = cipher.doFinal(input);
        return ByteBuffer.allocate(12+sealed.length).put(cipher.getIV()).put(sealed).array();
    }
}
