package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

import com.skyler.repofetch.core.Mirror;
import com.skyler.repofetch.core.Task;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.net.InetSocketAddress;
import java.net.Proxy;
import java.util.ArrayList;
import java.util.List;

/** 全部持久化配置。升级时只增不删键名。 */
public final class Store {
    public static final int MAX_RECORDS = 120;
    /** 旧版本(<=1.2)明文 Token 可能使用的键名。拿到旧源码后请核对。 */
    private static final String[] LEGACY_TOKEN_KEYS = {"token", "github_token"};

    public final SharedPreferences p;

    public Store(Context c) { p = c.getSharedPreferences("repofetch", Context.MODE_PRIVATE); }

    public String get(String k) { return p.getString(k, ""); }

    public void put(String k, String v) { p.edit().putString(k, v).apply(); }

    // ---- 下载目录 ----
    public String dirUri() { return get("dir_uri"); }
    public String dirName() { return get("dir_name"); }
    public void setDir(String uri, String name) { p.edit().putString("dir_uri", uri).putString("dir_name", name).apply(); }

    // ---- 镜像 ----
    public List<Mirror> mirrors() {
        String raw = get("mirrors");
        if (raw.isEmpty()) return Mirror.defaults();
        List<Mirror> list = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(raw);
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                list.add(new Mirror(o.optString("name"), o.optString("prefix"), o.optBoolean("strip")));
            }
        } catch (JSONException e) {
            return Mirror.defaults();
        }
        return Mirror.normalize(list);
    }

    public void setMirrors(List<Mirror> list) {
        JSONArray a = new JSONArray();
        try {
            for (Mirror m : Mirror.normalize(list))
                a.put(new JSONObject().put("name", m.name).put("prefix", m.prefix).put("strip", m.stripScheme));
        } catch (JSONException ignored) { /* 只写字符串和布尔值 */ }
        put("mirrors", a.toString());
    }

    public Mirror selected() {
        List<Mirror> list = mirrors();
        String want = p.getString("mirror_selected", null);
        for (Mirror m : list) if (m.prefix.equals(want)) return m;
        select(list.get(0));
        return list.get(0);
    }

    public void select(Mirror m) { put("mirror_selected", m.prefix); }

    // ---- 代理 ----
    public boolean proxyOn() { return p.getBoolean("proxy_on", false); }
    public String proxyHost() { return p.getString("proxy_host", "127.0.0.1"); }
    public int proxyPort() { return p.getInt("proxy_port", 7890); }
    public void setProxy(boolean on, String host, int port) {
        p.edit().putBoolean("proxy_on", on).putString("proxy_host", host).putInt("proxy_port", port).apply();
    }

    public Proxy proxy() {
        try {
            if (proxyOn() && !proxyHost().trim().isEmpty() && proxyPort() > 0 && proxyPort() <= 65535)
                return new Proxy(Proxy.Type.HTTP, InetSocketAddress.createUnresolved(proxyHost().trim(), proxyPort()));
        } catch (RuntimeException ignored) { /* 配置损坏时按无代理处理 */ }
        return Proxy.NO_PROXY;
    }

    public String legacyToken() {
        for (String k : LEGACY_TOKEN_KEYS) {
            try {
                String v = get(k);
                if (!v.isEmpty()) return v;
            } catch (ClassCastException ignored) { /* 同名但类型不同 */ }
        }
        return "";
    }

    public void removeLegacyToken() {
        SharedPreferences.Editor e = p.edit();
        for (String k : LEGACY_TOKEN_KEYS) e.remove(k);
        e.apply();
    }

    // ---- 并发连接数 ----
    public int connections() {
        int n = p.getInt("connections", Task.DEFAULT_CONNECTIONS);
        return n == 8 || n == 16 ? n : Task.DEFAULT_CONNECTIONS;
    }

    public void setConnections(int n) { p.edit().putInt("connections", n).apply(); }

    private static long[] longs(JSONArray a) throws JSONException {
        long[] v = new long[a.length()];
        for (int i = 0; i < v.length; i++) v[i] = a.getLong(i);
        return v;
    }

    // ---- 任务 ----
    public List<Task> loadTasks() {
        List<Task> out = new ArrayList<>();
        try {
            JSONArray a = new JSONArray(p.getString("tasks", "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.getJSONObject(i);
                Task t = new Task();
                t.id = o.getString("id");
                t.url = o.getString("url");
                t.fileName = o.getString("fileName");
                t.owner = o.optString("owner");
                t.repo = o.optString("repo");
                t.tag = o.optString("tag");
                t.treeUri = o.optString("treeUri");
                t.dirName = o.optString("dirName");
                t.partUri = o.optString("partUri");
                t.partName = o.optString("partName");
                t.mirrorPrefix = o.optString("mirror");
                t.stripScheme = o.optBoolean("strip");
                t.state = o.optInt("state", Task.PAUSED);
                if (t.state != Task.FAILED) t.state = Task.PAUSED; // 重启后绝不自动开始
                t.total = o.optLong("total", -1);
                t.downloaded = o.optLong("downloaded");
                JSONArray blocks = o.optJSONArray("blocks");
                if (blocks != null) t.loadBlocks(longs(blocks));
                else {
                    JSONArray old = o.optJSONArray("segments");
                    if (old != null) t.loadEqualSegments(longs(old));
                }
                t.ranged = o.optBoolean("ranged");
                t.etag = o.optString("etag");
                t.lastModified = o.optString("modified");
                t.sourceHost = o.optString("host");
                t.error = o.optString("error");
                t.retry = o.optInt("retry");
                out.add(t);
            }
        } catch (JSONException e) {
            p.edit().putString("tasks_corrupt_backup", get("tasks")).apply();
        }
        return out;
    }

    public void saveTasks(List<Task> tasks) {
        JSONArray a = new JSONArray();
        try {
            for (Task t : tasks) {
                JSONArray s = new JSONArray();
                for (long v : t.saveBlocks()) s.put(v);
                a.put(new JSONObject().put("id", t.id).put("url", t.url).put("fileName", t.fileName)
                        .put("owner", t.owner).put("repo", t.repo).put("tag", t.tag)
                        .put("treeUri", t.treeUri).put("dirName", t.dirName)
                        .put("partUri", t.partUri).put("partName", t.partName)
                        .put("mirror", t.mirrorPrefix).put("strip", t.stripScheme).put("state", t.state)
                        .put("total", t.total).put("downloaded", t.downloaded).put("blocks", s)
                        .put("ranged", t.ranged).put("etag", t.etag).put("modified", t.lastModified)
                        .put("host", t.sourceHost).put("error", t.error).put("retry", t.retry));
            }
        } catch (JSONException ignored) { /* 只写基本类型 */ }
        put("tasks", a.toString());
    }

    // ---- 记录 ----
    public JSONArray records() {
        try { return new JSONArray(p.getString("records", "[]")); }
        catch (JSONException e) { return new JSONArray(); }
    }

    public void addRecord(JSONObject r) {
        JSONArray old = records(), a = new JSONArray();
        a.put(r);
        for (int i = 0; i < old.length() && a.length() < MAX_RECORDS; i++) a.put(old.opt(i));
        put("records", a.toString());
    }

    public void removeRecord(String uri, long time) {
        JSONArray old = records(), a = new JSONArray();
        for (int i = 0; i < old.length(); i++) {
            JSONObject o = old.optJSONObject(i);
            if (o != null && !(o.optString("uri").equals(uri) && o.optLong("time") == time)) a.put(o);
        }
        put("records", a.toString());
    }
}
