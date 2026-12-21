package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 下载记录，最多保留 120 条。 */
public class HistoryStore {

    private static final String PREF = "history";
    private static final String KEY = "items";
    private static final int MAX = 120;
    private static final Object LOCK = new Object();

    public static class Item {
        public String filename = "";
        public String uri = "";
        public String dirUri = "";
        public String mime = "application/octet-stream";
        public String owner = "";
        public String repo = "";
        public String branch = "";
        public long size;
        public long time;
    }

    private static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Item> load(Context c) {
        synchronized (LOCK) {
            return loadLocked(c);
        }
    }

    private static List<Item> loadLocked(Context c) {
        List<Item> list = new ArrayList<Item>();
        try {
            JSONArray a = new JSONArray(sp(c).getString(KEY, "[]"));
            for (int i = 0; i < a.length(); i++) {
                JSONObject o = a.optJSONObject(i);
                if (o == null) continue;
                Item it = new Item();
                it.filename = o.optString("filename", "");
                it.uri = o.optString("uri", "");
                it.dirUri = o.optString("dirUri", "");
                it.mime = o.optString("mime", "application/octet-stream");
                it.owner = o.optString("owner", "");
                it.repo = o.optString("repo", "");
                it.branch = o.optString("branch", "");
                it.size = o.optLong("size", 0);
                it.time = o.optLong("time", 0);
                list.add(it);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    private static void saveLocked(Context c, List<Item> list) {
        JSONArray a = new JSONArray();
        for (Item it : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("filename", it.filename);
                o.put("uri", it.uri);
                o.put("dirUri", it.dirUri);
                o.put("mime", it.mime);
                o.put("owner", it.owner);
                o.put("repo", it.repo);
                o.put("branch", it.branch);
                o.put("size", it.size);
                o.put("time", it.time);
                a.put(o);
            } catch (Exception ignored) {
            }
        }
        sp(c).edit().putString(KEY, a.toString()).apply();
    }

    public static void add(Context c, Item item) {
        synchronized (LOCK) {
            List<Item> list = loadLocked(c);
            list.add(0, item);
            while (list.size() > MAX) list.remove(list.size() - 1);
            saveLocked(c, list);
        }
    }

    public static void removeUri(Context c, String uri) {
        synchronized (LOCK) {
            List<Item> list = loadLocked(c);
            for (int i = list.size() - 1; i >= 0; i--) {
                if (list.get(i).uri.equals(uri)) list.remove(i);
            }
            saveLocked(c, list);
        }
    }
}
