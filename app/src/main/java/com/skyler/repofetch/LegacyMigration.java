package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.Base64;

import com.skyler.repofetch.core.FileNames;
import com.skyler.repofetch.core.Mirror;
import com.skyler.repofetch.core.Task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/** 从 v1.9.2（及更早版本）的 SharedPreferences 一次性迁移到新版 Store。 */
final class LegacyMigration {
    private static final String DONE = "legacy_v192_migrated";
    private static final String OLD_TOKEN_ALIAS = "repofetch_token_key";

    private LegacyMigration() {}

    static void migrate(Context context, Store store) {
        SharedPreferences cfg = context.getSharedPreferences("cfg", Context.MODE_PRIVATE);
        SharedPreferences mirrors = context.getSharedPreferences("mirrors", Context.MODE_PRIVATE);
        SharedPreferences oldTasks = context.getSharedPreferences("tasks_v1", Context.MODE_PRIVATE);
        SharedPreferences history = context.getSharedPreferences("history", Context.MODE_PRIVATE);

        boolean oldExists = !cfg.getAll().isEmpty() || !mirrors.getAll().isEmpty()
                || !oldTasks.getAll().isEmpty() || !history.getAll().isEmpty();
        if (!oldExists || store.p.getBoolean(DONE, false)) return;

        String oldDir = str(cfg, "dir_uri", "");
        String oldDirName = str(cfg, "dir_name", "");
        if (!oldDir.isEmpty() && store.dirUri().isEmpty())
            store.setDir(oldDir, oldDirName.isEmpty() ? dirName(oldDir, "", "") : oldDirName);

        Map<String, ?> cfgMap = cfg.getAll();
        if (cfgMap.containsKey("proxy_on") || cfgMap.containsKey("proxy_host") || cfgMap.containsKey("proxy_port")) {
            boolean on = bool(cfg, "proxy_on", false);
            String host = str(cfg, "proxy_host", "127.0.0.1").trim();
            if (host.isEmpty()) host = "127.0.0.1";
            int port = integer(cfg, "proxy_port", 7890);
            if (port < 1 || port > 65535) port = 7890;
            store.setProxy(on, host, port);
        }

        String oldMirrors = str(mirrors, "list", null);
        if (oldMirrors != null && store.get("mirrors").isEmpty()) {
            List<Mirror> list = new ArrayList<>();
            try {
                JSONArray a = new JSONArray(oldMirrors);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    int kind = o.optInt("kind", 0);
                    list.add(new Mirror(o.optString("name", ""), o.optString("prefix", ""), kind == 1));
                }
            } catch (Exception ignored) { /* 损坏的旧列表回退默认 */ }
            if (list.isEmpty()) list = Mirror.defaults();
            store.setMirrors(list);
            String sel = str(mirrors, "selected", null);
            if (sel != null) store.p.edit().putString("mirror_selected", sel).apply();
        }

        String oldRecords = str(history, "items", null);
        if (oldRecords != null && store.get("records").isEmpty()) {
            try {
                JSONArray old = new JSONArray(oldRecords), out = new JSONArray();
                for (int i = 0; i < old.length() && out.length() < Store.MAX_RECORDS; i++) {
                    JSONObject o = old.optJSONObject(i);
                    if (o == null) continue;
                    String dirUri = o.optString("dirUri", "");
                    out.put(new JSONObject()
                            .put("name", o.optString("filename", ""))
                            .put("uri", o.optString("uri", ""))
                            .put("dirUri", dirUri)
                            .put("dirName", dirName(dirUri, oldDir, oldDirName))
                            .put("mime", o.optString("mime", "application/octet-stream"))
                            .put("owner", o.optString("owner", ""))
                            .put("repo", o.optString("repo", ""))
                            .put("tag", o.optString("branch", ""))
                            .put("size", o.optLong("size", 0))
                            .put("time", o.optLong("time", 0)));
                }
                store.put("records", out.toString());
            } catch (Exception ignored) { /* 旧记录损坏则放弃迁移，不阻塞启动 */ }
        }

        String oldTaskJson = str(oldTasks, "items", null);
        if (oldTaskJson != null && store.get("tasks").isEmpty()) {
            try {
                JSONArray old = new JSONArray(oldTaskJson);
                List<Task> out = new ArrayList<>();
                Mirror selected = store.selected();
                for (int i = 0; i < old.length(); i++) {
                    JSONObject o = old.optJSONObject(i);
                    if (o == null) continue;
                    Task t = fromOldTask(context, o, selected, oldDir, oldDirName);
                    if (t != null) out.add(t);
                }
                store.saveTasks(out);
            } catch (Exception ignored) { /* 旧任务损坏则保留空任务列表 */ }
        }

        // <=1.2 的明文 Token 若仍留在旧 cfg 里，交给新版启动后的联网验证逻辑处理。
        String oldPlainToken = str(cfg, "token", "");
        if (!oldPlainToken.trim().isEmpty() && store.get("token").isEmpty() && store.get("github_token").isEmpty())
            store.put("token", oldPlainToken.trim());

        store.p.edit().putBoolean(DONE, true).apply();
    }

    /** 旧版 TokenStore（token_store + Android Keystore 别名 repofetch_token_key）迁移到新 TokenVault。 */
    static void migrateTokenStore(Context context, Store store, TokenVault vault) {
        SharedPreferences old = context.getSharedPreferences("token_store", Context.MODE_PRIVATE);
        String data = str(old, "tok", "");
        if (data.isEmpty() || !vault.load().isEmpty()) return;
        String token = decryptOldToken(data, bool(old, "enc", false));
        if (token.isEmpty()) return;
        try {
            vault.save(token);
            if (store.get("login").isEmpty()) store.put("login", str(old, "login", ""));
            if (store.get("scopes").isEmpty()) store.put("scopes", str(old, "scopes", ""));
            old.edit().clear().apply();
        } catch (Exception ignored) { /* 保存失败则保留旧数据，下次启动重试 */ }
    }

    private static String decryptOldToken(String data, boolean encrypted) {
        try {
            byte[] raw;
            if (encrypted) {
                String[] p = data.split(":", 2);
                if (p.length != 2) return "";
                byte[] iv = Base64.decode(p[0], Base64.NO_WRAP);
                byte[] ct = Base64.decode(p[1], Base64.NO_WRAP);
                KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
                ks.load(null);
                SecretKey key = (SecretKey) ks.getKey(OLD_TOKEN_ALIAS, null);
                if (key == null) return "";
                Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
                c.init(Cipher.DECRYPT_MODE, key, new GCMParameterSpec(128, iv));
                raw = c.doFinal(ct);
            } else {
                raw = Base64.decode(data, Base64.NO_WRAP);
            }
            return new String(raw, StandardCharsets.UTF_8);
        } catch (Exception e) {
            return "";
        }
    }

    private static Task fromOldTask(Context context, JSONObject o, Mirror selected,
                                    String oldDirUri, String oldDirName) {
        String id = o.optString("id", ""), url = o.optString("url", "");
        if (id.isEmpty() || url.isEmpty()) return null;
        Task t = new Task();
        t.id = id;
        t.url = url;
        t.owner = o.optString("owner", "");
        t.repo = o.optString("repo", "");
        t.tag = o.optString("branch", "");
        t.fileName = FileNames.sanitize(o.optString("fileName", ""));
        t.treeUri = o.optString("treeUri", "");
        t.dirName = o.optString("dirName", "");
        if (t.dirName.isEmpty()) t.dirName = dirName(t.treeUri, oldDirUri, oldDirName);
        t.useMirror(Mirror.isSigned(url) ? Mirror.directMirror() : selected);

        String status = o.optString("status", "paused");
        boolean failed = "failed".equals(status);
        t.state = failed ? Task.FAILED : Task.PAUSED;
        t.retry = failed ? Math.max(0, Math.min(3, o.optInt("autoRetries", 0))) : 0;
        t.error = failed ? o.optString("error", "") : "";

        String partUri = o.optString("partUri", ""), partName = "";
        if (!partUri.isEmpty()) {
            String actual = SafPart.displayName(context.getContentResolver(), Uri.parse(partUri));
            if (actual != null && actual.endsWith(".part")) partName = actual;
            else partUri = "";
        }
        t.partUri = partUri;
        t.partName = partName;
        boolean partOk = !partUri.isEmpty();

        long total = o.optLong("total", -1);
        boolean ranged = o.optBoolean("rangeSupported", false);
        boolean segmented = o.optBoolean("segmented", false);
        long[] start = readLongs(o.optJSONArray("segStart"));
        long[] end = readLongs(o.optJSONArray("segEnd"));
        long[] done = readLongs(o.optJSONArray("segDone"));
        boolean keep = false;
        long[] segDone = null;
        long downloaded = 0;
        if (total > 0 && validOldSegments(start, end, done, total)) {
            if (segmented) {
                segDone = remapSegments(total, start, end, done);
                for (long d : segDone) downloaded += d;
                keep = true;
            } else if (start[0] == 0 && end[0] == total - 1 && done[0] >= 0 && done[0] <= total) {
                segDone = new long[]{done[0]};
                downloaded = done[0];
                keep = true;
            }
        }
        if (keep && partOk) {
            t.total = total;
            t.downloaded = downloaded;
            t.segDone = segDone;
            t.ranged = ranged;
            t.etag = o.optString("etag", "");
            t.lastModified = o.optString("lastModified", "");
            t.sourceHost = o.optString("sourceHost", "");
        } else {
            // 旧进度无法安全续接（.part 丢失/损坏）：保留任务和旧文件 URI，继续时重下并清理旧 .part。
            t.total = -1;
            t.downloaded = 0;
            t.segDone = new long[0];
            t.ranged = false;
        }
        return t;
    }

    private static long[] readLongs(JSONArray a) {
        long[] r = new long[8];
        for (int i = 0; i < 8; i++) r[i] = a == null ? -1 : a.optLong(i, -1);
        return r;
    }

    private static boolean validOldSegments(long[] start, long[] end, long[] done, long total) {
        long expect = 0;
        for (int i = 0; i < 8; i++) {
            long s = start[i], e = end[i], d = done[i];
            if (s != expect || e < s || d < 0 || d > e - s + 1) return false;
            expect = e + 1;
        }
        return expect == total;
    }

    /**
     * 旧版按 total*i/8 分段，新版按 total/8*i 分段。旧 .part 的字节始终位于真实文件偏移，
     * 因此按新旧分段覆盖区间重新计算每个新分段已连续下载的前缀长度即可安全续传。
     */
    static long[] remapSegments(long total, long[] oldStart, long[] oldEnd, long[] oldDone) {
        long q = total / 8;
        long[] out = new long[8];
        for (int i = 0; i < 8; i++) {
            long newStart = q * i;
            long newEnd = i == 7 ? total - 1 : q * (i + 1) - 1;
            long pos = newStart;
            for (int j = 0; j < 8; j++) {
                long len = oldDone[j];
                if (len <= 0) continue;
                long s = oldStart[j], e = s + len - 1;
                if (e < pos) continue;
                if (s > pos) break;
                pos = e + 1;
                if (pos > newEnd) break;
            }
            out[i] = Math.max(0, Math.min(newEnd + 1, pos) - newStart);
        }
        return out;
    }

    private static String dirName(String uri, String knownUri, String knownName) {
        if (uri == null || uri.isEmpty()) return "";
        if (!knownUri.isEmpty() && uri.equals(knownUri) && !knownName.isEmpty()) return knownName;
        try {
            String id = DocumentsContract.getTreeDocumentId(Uri.parse(uri));
            return id.startsWith("primary:") ? "内部存储/" + id.substring(8) : id;
        } catch (Exception e) {
            return "";
        }
    }

    private static String str(SharedPreferences p, String key, String def) {
        Map<String, ?> all = p.getAll();
        Object v = all.get(key);
        return v instanceof String ? (String) v : def;
    }

    private static boolean bool(SharedPreferences p, String key, boolean def) {
        Object v = p.getAll().get(key);
        return v instanceof Boolean ? (Boolean) v : def;
    }

    private static int integer(SharedPreferences p, String key, int def) {
        Object v = p.getAll().get(key);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try { return Integer.parseInt(((String) v).trim()); }
            catch (NumberFormatException ignored) { /* 使用默认值 */ }
        }
        return def;
    }
}
