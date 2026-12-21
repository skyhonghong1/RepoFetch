package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import java.security.Key;
import java.security.KeyStore;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * GitHub Token 本地存储：优先用 Android Keystore 的 AES-GCM 加密，
 * Keystore 不可用时退回到应用私有目录内的 Base64 编码存储（不落明文）。
 */
public class TokenStore {

    private static final String PREF = "token_store";
    private static final String K_DATA = "tok";
    private static final String K_ENC = "enc";
    private static final String K_LOGIN = "login";
    private static final String K_SCOPES = "scopes";
    private static final String K_TIME = "saved_at";
    private static final String ALIAS = "repofetch_token_key";

    public interface Listener {
        void onTokenMigrated(String login);
    }

    private static boolean migrating = false;
    private static final List<Listener> migratingListeners = new ArrayList<Listener>();

    /**
     * 兼容 1.2 及以前明文存在 cfg.token 里的旧 Token：
     * 不删除旧值，先验证并迁移到 TokenStore 加密保存；成功后移除 cfg 里的明文。
     * 网络失败或旧 Token 无效时保留旧值，下次再试，绝不主动清除。
     */
    public static void migrateLegacy(final Context c, Listener listener) {
        final Context app = c.getApplicationContext();
        final SharedPreferences cfg = app.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        if (hasToken(app)) {
            if (cfg.contains("token")) cfg.edit().remove("token").apply();
            return;
        }
        final String legacy = cfg.getString("token", "");
        if (legacy == null || legacy.trim().length() == 0) return;
        final String tok = legacy.trim();
        synchronized (TokenStore.class) {
            if (listener != null) migratingListeners.add(listener);
            if (migrating) return;
            migrating = true;
        }
        new Thread(new Runnable() {
            public void run() {
                String login = null;
                try {
                    GitHubApi.UserInfo u = GitHubApi.verifyToken(app, tok);
                    if (!hasToken(app)) save(app, tok, u.login, u.scopes);
                    cfg.edit().remove("token").apply();
                    login = u.login;
                } catch (Exception ignored) {
                    // 保留旧值，不打断也不清除
                } finally {
                    final String flogin = login;
                    final List<Listener> copy;
                    synchronized (TokenStore.class) {
                        migrating = false;
                        copy = new ArrayList<Listener>(migratingListeners);
                        migratingListeners.clear();
                    }
                    if (flogin != null && !copy.isEmpty()) {
                        new Handler(Looper.getMainLooper()).post(new Runnable() {
                            public void run() {
                                for (int i = 0; i < copy.size(); i++) {
                                    copy.get(i).onTokenMigrated(flogin);
                                }
                            }
                        });
                    }
                }
            }
        }, "repofetch-token-migrate").start();
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static String getToken(Context c) {
        String data = sp(c).getString(K_DATA, "");
        if (data == null || data.length() == 0) return "";
        try {
            if (sp(c).getBoolean(K_ENC, false)) {
                String[] p = data.split(":", 2);
                if (p.length != 2) return "";
                byte[] iv = Base64.decode(p[0], Base64.NO_WRAP);
                byte[] ct = Base64.decode(p[1], Base64.NO_WRAP);
                SecretKey key = getKey(false);
                if (key == null) return "";
                Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
                cipher.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
                return new String(cipher.doFinal(ct), StandardCharsets.UTF_8);
            }
            return new String(Base64.decode(data, Base64.NO_WRAP), StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    public static String getLogin(Context c) {
        return sp(c).getString(K_LOGIN, "");
    }

    public static String getScopes(Context c) {
        return sp(c).getString(K_SCOPES, "");
    }

    public static long savedAt(Context c) {
        return sp(c).getLong(K_TIME, 0);
    }

    public static boolean hasToken(Context c) {
        return getToken(c).length() > 0;
    }

    public static void save(Context c, String token, String login, String scopes) {
        String data;
        boolean enc = true;
        try {
            SecretKey key = getKey(true);
            if (key == null) throw new Exception("no key");
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.ENCRYPT_MODE, key);
            byte[] ct = cipher.doFinal(token.getBytes(StandardCharsets.UTF_8));
            data = Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":"
                    + Base64.encodeToString(ct, Base64.NO_WRAP);
        } catch (Exception e) {
            enc = false;
            data = Base64.encodeToString(token.getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP);
        }
        sp(c).edit().putString(K_DATA, data)
                .putBoolean(K_ENC, enc)
                .putString(K_LOGIN, login == null ? "" : login)
                .putString(K_SCOPES, scopes == null ? "" : scopes)
                .putLong(K_TIME, System.currentTimeMillis())
                .apply();
    }

    public static void clear(Context c) {
        sp(c).edit().remove(K_DATA).remove(K_ENC).remove(K_LOGIN)
                .remove(K_SCOPES).remove(K_TIME).apply();
    }

    public static String masked(Context c) {
        String t = getToken(c);
        if (t.length() == 0) return "";
        if (t.length() <= 8) return "••••••••";
        return t.substring(0, 4) + "••••••••" + t.substring(t.length() - 4);
    }

    private static SecretKey getKey(boolean create) throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (ks.containsAlias(ALIAS)) {
            Key k = ks.getKey(ALIAS, null);
            if (k instanceof SecretKey) return (SecretKey) k;
        }
        if (!create) return null;
        KeyGenerator kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
        KeyGenParameterSpec spec = new KeyGenParameterSpec.Builder(ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build();
        kg.init(spec);
        return kg.generateKey();
    }
}
