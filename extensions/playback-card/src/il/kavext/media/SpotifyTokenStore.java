package il.kavext.media;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** Scoped to this extension. Refresh-token bytes are encrypted; the key is non-exportable. */
final class SpotifyTokenStore {
    private static final String ALIAS = "kavext.spotify-card-private.oauth.v1";
    private static final String VALUE = "refresh";
    private final SharedPreferences prefs;

    SpotifyTokenStore(Context context) {
        prefs = context.getSharedPreferences("kavext.spotify-card-private.oauth", Context.MODE_PRIVATE);
    }

    String read() throws Exception {
        String encrypted = prefs.getString(VALUE, null);
        if (encrypted == null) return null;
        String[] parts = encrypted.split("\\.", -1);
        if (parts.length != 2) throw new IllegalStateException();
        KeyStore store = keyStore();
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key == null) throw new IllegalStateException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, decode(parts[0])));
        return new String(cipher.doFinal(decode(parts[1])), StandardCharsets.UTF_8);
    }

    void write(String refreshToken) throws Exception {
        KeyStore store = keyStore();
        SecretKey key = (SecretKey) store.getKey(ALIAS, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        String encrypted = encode(cipher.getIV()) + "." + encode(cipher.doFinal(refreshToken.getBytes(StandardCharsets.UTF_8)));
        if (!prefs.edit().putString(VALUE, encrypted).commit()) throw new IllegalStateException();
    }

    void clear() throws Exception {
        boolean cleared = prefs.edit().remove(VALUE).commit();
        KeyStore store = keyStore();
        if (store.containsAlias(ALIAS)) store.deleteEntry(ALIAS);
        if (!cleared) throw new IllegalStateException();
    }

    private static KeyStore keyStore() throws Exception {
        KeyStore store = KeyStore.getInstance("AndroidKeyStore");
        store.load(null);
        return store;
    }

    private static String encode(byte[] bytes) { return Base64.encodeToString(bytes, Base64.NO_WRAP); }
    private static byte[] decode(String value) { return Base64.decode(value, Base64.NO_WRAP); }
}
