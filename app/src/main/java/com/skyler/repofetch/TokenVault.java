package com.skyler.repofetch;

import android.content.Context;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.DataInputStream;
import java.security.KeyStore;
import java.security.SecureRandom;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;
import javax.crypto.spec.SecretKeySpec;

/** AES-GCM 加密保存 Token。优先 Keystore；不可用时用私有目录中的随机密钥。永不落明文。 */
public final class TokenVault {
    private static final String ALIAS = "repofetch_token";
    private final Context context;
    private final Store store;

    public TokenVault(Context c, Store s) { context = c; store = s; }

    public void save(String token) throws Exception {
        String value;
        try {
            value = "k:" + encrypt(keystoreKey(), token);
        } catch (Exception e) {
            value = "f:" + encrypt(fileKey(), token);
        }
        store.put("token_enc", value);
    }

    /** 没有或无法解密时返回空串。 */
    public String load() {
        String v = store.get("token_enc");
        if (v.length() < 3) return "";
        try {
            SecretKey key = v.startsWith("k:") ? keystoreKey() : fileKey();
            byte[] all = Base64.decode(v.substring(2), Base64.NO_WRAP);
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, all, 0, 12));
            return new String(c.doFinal(all, 12, all.length - 12), "UTF-8");
        } catch (Exception e) {
            return "";
        }
    }

    public void clear() {
        store.p.edit().remove("token_enc").remove("login").remove("scopes").apply();
        store.removeLegacyToken();
    }

    private static String encrypt(SecretKey key, String s) throws Exception {
        Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
        c.init(Cipher.ENCRYPT_MODE, key);
        byte[] iv = c.getIV(), body = c.doFinal(s.getBytes("UTF-8"));
        byte[] all = new byte[iv.length + body.length];
        System.arraycopy(iv, 0, all, 0, iv.length);
        System.arraycopy(body, 0, all, iv.length, body.length);
        return Base64.encodeToString(all, Base64.NO_WRAP);
    }

    private SecretKey keystoreKey() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        SecretKey k = (SecretKey) ks.getKey(ALIAS, null);
        if (k != null) return k;
        KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .build());
        return g.generateKey();
    }

    private SecretKey fileKey() throws Exception {
        File f = new File(context.getFilesDir(), "vault.key");
        byte[] raw = new byte[32];
        if (f.length() == 32) {
            try (DataInputStream in = new DataInputStream(new FileInputStream(f))) { in.readFully(raw); }
        } else {
            new SecureRandom().nextBytes(raw);
            try (FileOutputStream out = new FileOutputStream(f)) { out.write(raw); }
        }
        return new SecretKeySpec(raw, "AES");
    }
}
