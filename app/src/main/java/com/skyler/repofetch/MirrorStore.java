package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * 镜像源存储。支持三类：
 * KIND_PREFIX  —— 前缀代理：前缀 + 完整 GitHub 链接（gh-proxy 等）
 * KIND_DAO     —— DaoCloud：前缀 + 去掉 https:// 的 GitHub 链接
 * KIND_RELEASE —— 收录制 Release 镜像：前缀 + owner/repo/tag/file（阿里云、清华 TUNA、中科大等）
 */
public class MirrorStore {

    private static final String PREF = "mirrors";
    private static final String KEY_LIST = "list";
    private static final String KEY_SEL = "selected";
    private static final String KEY_VER = "ver";
    private static final int VER = 2;

    public static final int KIND_PREFIX = 0;
    public static final int KIND_DAO = 1;
    public static final int KIND_RELEASE = 2;

    /** 测速探针：小文件，支持 Range 只取 1 字节。 */
    public static final String PROBE_RAW = "https://raw.githubusercontent.com/github/gitignore/main/README.md";

    public static class Mirror {
        public String name;
        public String prefix;
        public int kind;

        public Mirror(String name, String prefix) {
            this(name, prefix, KIND_PREFIX);
        }

        public Mirror(String name, String prefix, int kind) {
            this.name = name;
            this.prefix = prefix == null ? "" : prefix;
            this.kind = kind;
        }

        public String label() {
            return prefix == null || prefix.length() == 0 ? "直连 GitHub" : prefix;
        }

        /** 设置页里显示的一行说明。 */
        public String desc() {
            if (prefix.length() == 0) return "直连（不使用镜像前缀）";
            if (kind == KIND_RELEASE) return "Release 镜像 · " + prefix;
            if (kind == KIND_DAO) return "Release 镜像 · " + prefix;
            return prefix;
        }

        /** 测速状态行里显示的短地址。 */
        public String shortUrl() {
            return prefix.length() == 0 ? "直连" : prefix;
        }
    }

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Mirror> defaults() {
        List<Mirror> l = new ArrayList<Mirror>();
        // 常用加速代理
        l.add(new Mirror("gh-proxy.com", "https://gh-proxy.com/"));
        l.add(new Mirror("gh-proxy.org", "https://gh-proxy.org/"));
        l.add(new Mirror("ghproxy.net", "https://ghproxy.net/"));
        l.add(new Mirror("githubproxy.cc", "https://githubproxy.cc/"));
        // 大厂 / 高校 Release 镜像
        l.add(new Mirror("DaoCloud 镜像", "https://files.m.daocloud.io/", KIND_DAO));
        l.add(new Mirror("阿里云 Release 镜像", "https://mirrors.aliyun.com/github/releases/", KIND_RELEASE));
        l.add(new Mirror("清华 TUNA Release 镜像", "https://mirrors.tuna.tsinghua.edu.cn/github-release/", KIND_RELEASE));
        l.add(new Mirror("中科大 Release 镜像", "https://mirrors.ustc.edu.cn/github-release/", KIND_RELEASE));
        l.add(new Mirror("直连 GitHub", ""));
        return l;
    }

    /** 1.1 及以前的默认源，升级时清理掉（其中 ghfast.top / gh.ddlc.top 经常不可用）。 */
    private static final String[] OLD_DEFAULT_PREFIXES = {
            "https://gh-proxy.com/", "https://ghproxy.net/", "https://gh.ddlc.top/", "https://ghfast.top/", ""
    };

    public static List<Mirror> load(Context c) {
        SharedPreferences sp = sp(c);
        int ver = sp.getInt(KEY_VER, 1);
        List<Mirror> list = new ArrayList<Mirror>();
        String raw = sp.getString(KEY_LIST, null);
        if (raw != null) {
            try {
                JSONArray a = new JSONArray(raw);
                for (int i = 0; i < a.length(); i++) {
                    JSONObject o = a.optJSONObject(i);
                    if (o == null) continue;
                    list.add(new Mirror(o.optString("name", ""), o.optString("prefix", ""),
                            o.optInt("kind", KIND_PREFIX)));
                }
            } catch (Exception ignored) {
            }
        }
        if (list.isEmpty()) {
            list = defaults();
            save(c, list);
        } else if (ver < VER) {
            // 升级迁移：换成新的默认列表（常用代理 + 大厂 Release 镜像），保留用户自己添加的源
            Set<String> old = new HashSet<String>();
            for (String p : OLD_DEFAULT_PREFIXES) old.add(p);
            List<Mirror> merged = defaults();
            Set<String> have = new HashSet<String>();
            for (Mirror m : merged) have.add(m.kind + "|" + m.prefix);
            for (Mirror m : list) {
                if (m.kind == KIND_PREFIX && old.contains(m.prefix)) continue;
                String key = m.kind + "|" + m.prefix;
                if (!have.contains(key)) {
                    merged.add(merged.size() - 1, m); // 放在“直连 GitHub”前面
                    have.add(key);
                }
            }
            list = merged;
            save(c, list);
        }
        if (ver < VER) sp.edit().putInt(KEY_VER, VER).apply();

        String sel = sp.getString(KEY_SEL, null);
        boolean found = false;
        for (Mirror m : list) {
            if (m.prefix.equals(sel)) {
                found = true;
                break;
            }
        }
        if (!found && !list.isEmpty()) sp.edit().putString(KEY_SEL, list.get(0).prefix).apply();
        return list;
    }

    public static void save(Context c, List<Mirror> list) {
        JSONArray a = new JSONArray();
        for (Mirror m : list) {
            try {
                JSONObject o = new JSONObject();
                o.put("name", m.name);
                o.put("prefix", m.prefix == null ? "" : m.prefix);
                o.put("kind", m.kind);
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
        List<Mirror> all = load(c);
        for (Mirror m : all) {
            if (m.prefix.equals(sel)) return m;
        }
        return all.isEmpty() ? new Mirror("直连 GitHub", "") : all.get(0);
    }

    /** 测速地址：前缀代理走 raw 小文件；收录制 Release 镜像与 DaoCloud 测站点根地址。 */
    public static String probeUrl(Mirror m) {
        if (m.kind == KIND_PREFIX) {
            return (m.prefix == null ? "" : m.prefix) + PROBE_RAW;
        }
        return m.prefix;
    }
}