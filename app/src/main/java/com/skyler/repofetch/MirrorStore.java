package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** 镜像源存储：前缀式镜像，下载地址 = 前缀 + 原始 GitHub 链接。 */
public class MirrorStore {

    private static final String PREF = "mirrors";
    private static final String KEY_LIST = "list";
    private static final String KEY_SEL = "selected";

    public static class Mirror {
        public String name;
        public String prefix;

        public Mirror(String name, String prefix) {
            this.name = name;
            this.prefix = prefix;
        }

        public String label() {
            return prefix == null || prefix.length() == 0 ? "直连 GitHub" : prefix;
        }
    }

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Mirror> defaults() {
        List<Mirror> l = new ArrayList<Mirror>();
        l.add(new Mirror("gh-proxy.com", "https://gh-proxy.com/"));
        l.add(new Mirror("ghproxy.net", "https://ghproxy.net/"));
        l.add(new Mirror("gh.ddlc.top", "https://gh.ddlc.top/"));
        l.add(new Mirror("ghfast.top", "https://ghfast.top/"));
        l.add(new Mirror("直连 GitHub", ""));
        return l;
    }

    public static List<Mirror> load(Context c) {
        List<Mirror> list = new ArrayList<Mirror>();
        String raw = sp(c).getString(KEY_LIST, null);
        if (raw != null) {
            try {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    list.add(new Mirror(o.optString("name", ""), o.optString("prefix", "")));
                }
            } catch (Exception ignored) {
            }
        }
        if (list.isEmpty()) {
            list = defaults();
            save(c, list);
        }
        if (!sp(c).contains(KEY_SEL)) {
            sp(c).edit().putString(KEY_SEL, list.get(0).prefix).apply();
        }
        return list;
    }

    public static void save(Context c, List<Mirror> list) {
        JSONArray a = new JSONArray();
        for (Mirror m : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("name", m.name);
                o.put("prefix", m.prefix == null ? "" : m.prefix);
                a.put(o);
            } catch (Exception ignored) {
            }
        }
        sp(c).edit().putString(KEY_LIST, a.toString()).apply();
    }

    public static String selected(Context c) {
        return sp(c).getString(KEY_SEL, "");
    }

    public static void setSelected(Context c, String prefix) {
        sp(c).edit().putString(KEY_SEL, prefix == null ? "" : prefix).apply();
    }

    public static Mirror findSelected(Context c) {
        String sel = selected(c);
        for (Mirror m : load(c)) {
            if (m.prefix.equals(sel)) return m;
        }
        List<Mirror> all = load(c);
        return all.isEmpty() ? new Mirror("直连 GitHub", "") : all.get(0);
    }
}
