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

/** Scoped to this extension. Username and stored credential are encrypted; the key is non-exportable. */
final class SpotifyCredentialStore {
    private static final String ALIAS = "kavext.spotify-card-private.login5.v1";
    private static final String VALUE = "credential";
    private final SharedPreferences prefs;

    SpotifyCredentialStore(Context context) {
        prefs = context.getSharedPreferences("kavext.spotify-card-private.login5", Context.MODE_PRIVATE);
    }

    static final class Credential {
        final String username;
        final byte[] stored;
        Credential(String username, byte[] stored) { this.username = username; this.stored = stored; }
    }

    Credential read() throws Exception {
        String encrypted = prefs.getString(VALUE, null);
        if (encrypted == null) return null;
        String[] parts = encrypted.split("\\.", -1);
        if (parts.length != 2) throw new IllegalStateException();
        SecretKey key = (SecretKey) keyStore().getKey(ALIAS, null);
        if (key == null) throw new IllegalStateException();
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, decode(parts[0])));
        String plain = new String(cipher.doFinal(decode(parts[1])), StandardCharsets.UTF_8);
        int nl = plain.indexOf('\n');
        if (nl < 0) throw new IllegalStateException();
        return new Credential(plain.substring(0, nl), Base64.decode(plain.substring(nl + 1), Base64.NO_WRAP));
    }

    void write(String username, byte[] stored) throws Exception {
        SecretKey key = (SecretKey) keyStore().getKey(ALIAS, null);
        if (key == null) {
            KeyGenerator generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            generator.init(new KeyGenParameterSpec.Builder(ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256).build());
            key = generator.generateKey();
        }
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, key);
        String plain = username + "\n" + Base64.encodeToString(stored, Base64.NO_WRAP);
        String encrypted = encode(cipher.getIV()) + "." + encode(cipher.doFinal(plain.getBytes(StandardCharsets.UTF_8)));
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
