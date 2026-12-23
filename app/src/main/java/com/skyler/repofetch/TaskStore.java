package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 未完成下载任务的持久化存储：不设数量上限，不自动清理。 */
public class TaskStore {

    private static final String PREF = "tasks_v1";
    private static final String KEY = "items";
    private static final Object LOCK = new Object();

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<DownloadManager.Task> load(Context c) {
        synchronized (LOCK) {
            List<DownloadManager.Task> list = new ArrayList<DownloadManager.Task>();
            try {
                JSONArray a = new JSONArray(sp(c).getString(KEY, "[]"));
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    DownloadManager.Task t = new DownloadManager.Task();
                    t.id = o.optString("id", "");
                    t.url = o.optString("url", "");
                    t.owner = o.optString("owner", "");
                    t.repo = o.optString("repo", "");
                    t.branch = o.optString("branch", "");
                    t.fileName = o.optString("fileName", "");
                    t.treeUri = o.optString("treeUri", "");
                    t.dirName = o.optString("dirName", "");
                    t.partUri = o.optString("partUri", "");
                    t.status = o.optString("status", DownloadManager.PAUSED);
                    t.error = o.optString("error", "");
                    t.autoRetries = Math.max(0, Math.min(DownloadManager.MAX_AUTO_RETRIES,
                            o.optInt("autoRetries", 0)));
                    t.retryPending = false;
                    t.total = o.optLong("total", -1);
                    t.done = o.optLong("done", 0);
                    t.createdAt = o.optLong("createdAt", 0);
                    t.etag = o.optString("etag", "");
                    t.lastModified = o.optString("lastModified", "");
                    t.sourceHost = o.optString("sourceHost", "");
                    t.rangeSupported = o.optBoolean("rangeSupported", false);
                    t.segmented = o.optBoolean("segmented", false);
                    t.threadCount = o.optInt("threadCount", 1);
                    t.segStart = readLongs(o.optJSONArray("segStart"));
                    t.segEnd = readLongs(o.optJSONArray("segEnd"));
                    t.segDone = readLongs(o.optJSONArray("segDone"));
                    if (t.id.length() == 0 || t.url.length() == 0) continue;
                    if (t.fileName.length() == 0) t.fileName = "release-asset.bin";
                    // 上次还在下载中的任务，重开后恢复为“已暂停”，不自动开跑；失败任务保留失败状态供重试
                    if (!DownloadManager.FAILED.equals(t.status)) {
                        t.status = DownloadManager.PAUSED;
                        t.autoRetries = 0;
                    }
                    list.add(t);
                }
            } catch (Exception ignored) {
            }
            return list;
        }
    }

    private static long[] readLongs(JSONArray a) {
        long[] r = new long[8];
        for (int i = 0; i < 8; i++) r[i] = -1;
        if (a == null) return r;
        for (int i = 0; i < 8 && i < a.length(); i++) {
            r[i] = a.optLong(i, i == 0 ? 0 : -1);
        }
        if (r[0] < 0) r[0] = 0;
        return r;
    }

    private static JSONArray writeLongs(long[] v) {
        JSONArray a = new JSONArray();
        int len = v == null ? 0 : v.length;
        for (int i = 0; i < 8; i++) a.put(i < len ? v[i] : -1);
        return a;
    }

    public static void save(Context c, List<DownloadManager.Task> list) {
        synchronized (LOCK) {
            JSONArray arr = new JSONArray();
            for (DownloadManager.Task t : list) {
                try {
                    arr.put(toJson(t));
                } catch (Exception ignored) {
                }
            }
            sp(c).edit().putString(KEY, arr.toString()).apply();
        }
    }

    private static JSONObject toJson(DownloadManager.Task t) throws Exception {
        JSONObject o = new JSONObject();
        synchronized (t) {
            o.put("id", t.id);
            o.put("url", t.url);
            o.put("owner", t.owner);
            o.put("repo", t.repo);
            o.put("branch", t.branch);
            o.put("fileName", t.fileName);
            o.put("treeUri", t.treeUri);
            o.put("dirName", t.dirName);
            o.put("partUri", t.partUri);
            o.put("status", t.status);
            o.put("error", t.error);
            o.put("autoRetries", t.autoRetries);
            o.put("total", t.total);
            o.put("done", t.done);
            o.put("createdAt", t.createdAt);
            o.put("etag", t.etag);
            o.put("lastModified", t.lastModified);
            o.put("sourceHost", t.sourceHost);
            o.put("rangeSupported", t.rangeSupported);
            o.put("segmented", t.segmented);
            o.put("threadCount", t.threadCount);
            o.put("segStart", writeLongs(t.segStart));
            o.put("segEnd", writeLongs(t.segEnd));
            o.put("segDone", writeLongs(t.segDone));
        }
        return o;
    }
}