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
 * 镜像源存储。支持两类通用源：
 * KIND_PREFIX —— 前缀代理：前缀 + 完整 GitHub 链接（gh-proxy 等）
 * KIND_DAO    —— DaoCloud：前缀 + 去掉 https:// 的 GitHub 链接
 *
 * 已移除收录制 Release 镜像（阿里云 / 清华 / 中科大）：它们只镜像热门项目，未收录就 404，
 * 不符合“访问所有 GitHub Release”的要求。
 */
public class MirrorStore {

    private static final String PREF = "mirrors";
    private static final String KEY_LIST = "list";
    private static final String KEY_SEL = "selected";
    private static final String KEY_VER = "ver";
    private static final int VER = 3;

    public static final int KIND_PREFIX = 0;
    public static final int KIND_DAO = 1;

    /** 测速探针：真实的 GitHub Release 小文件，只取 1 字节。 */
    public static final String PROBE_RELEASE =
            "https://github.com/skyhonghong1/RepoFetch/releases/download/v1.2/RepoFetch-1.2.apk";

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
            if (kind == KIND_DAO) return "通用镜像（去掉 https:// 拼接）· " + prefix;
            return "通用前缀代理 · " + prefix;
        }

        /** 测速状态行里显示的短地址。 */
        public String shortUrl() {
            return prefix.length() == 0 ? "直连" : prefix;
        }

        public boolean isDirect() {
            return prefix == null || prefix.length() == 0;
        }
    }

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences(PREF, Context.MODE_PRIVATE);
    }

    public static List<Mirror> defaults() {
        List<Mirror> l = new ArrayList<Mirror>();
        l.add(new Mirror("gh-proxy.org", "https://gh-proxy.org/"));
        l.add(new Mirror("gh-proxy.com", "https://gh-proxy.com/"));
        l.add(new Mirror("githubproxy.cc", "https://githubproxy.cc/"));
        l.add(new Mirror("ghproxy.net", "https://ghproxy.net/"));
        l.add(new Mirror("DaoCloud 镜像", "https://files.m.daocloud.io/", KIND_DAO));
        l.add(new Mirror("直连 GitHub", ""));
        return l;
    }

    /** 1.1 / 1.2 的默认源，升级时清理掉，避免重复或把已被移除的收录制源带回来。 */
    private static final String[] OLD_DEFAULT_PREFIXES = {
            "https://gh-proxy.com/", "https://gh-proxy.org/", "https://ghproxy.net/",
            "https://githubproxy.cc/", "https://gh.ddlc.top/", "https://ghfast.top/",
            "https://files.m.daocloud.io/",
            "https://mirrors.aliyun.com/github/releases/",
            "https://mirrors.tuna.tsinghua.edu.cn/github-release/",
            "https://mirrors.ustc.edu.cn/github-release/", ""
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
                    int kind = o.optInt("kind", KIND_PREFIX);
                    if (kind != KIND_PREFIX && kind != KIND_DAO) continue;
                    list.add(new Mirror(o.optString("name", ""), o.optString("prefix", ""), kind));
                }
            } catch (Exception ignored) {
            }
        }
        if (list.isEmpty()) {
            list = defaults();
            save(c, list);
        } else if (ver < VER) {
            // 升级迁移：换成新的通用源默认列表，保留用户自己添加的通用前缀源（放在“直连 GitHub”前面）
            Set<String> old = new HashSet<String>();
            for (String p : OLD_DEFAULT_PREFIXES) old.add(p);
            List<Mirror> merged = defaults();
            Set<String> have = new HashSet<String>();
            for (Mirror m : merged) have.add(m.kind + "|" + m.prefix);
            for (Mirror m : list) {
                if (m.kind != KIND_PREFIX) continue;
                if (old.contains(m.prefix)) continue;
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

        // 直连 GitHub 始终存在且唯一（旧版本被删除过也要补回），保证可与 HTTP 代理绑定。
        boolean hasDirect = false;
        boolean fixed = false;
        List<Mirror> normalized = new ArrayList<Mirror>();
        for (Mirror m : list) {
            if (m == null) { fixed = true; continue; }
            if (m.isDirect()) {
                if (hasDirect) { fixed = true; continue; }
                hasDirect = true;
                m.name = "直连 GitHub";
                m.prefix = "";
                m.kind = KIND_PREFIX;
            }
            normalized.add(m);
        }
        if (!hasDirect) {
            normalized.add(new Mirror("直连 GitHub", ""));
            fixed = true;
        }
        if (fixed) {
            list = normalized;
            save(c, list);
        }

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

    /** 把原始 GitHub Release 文件链接映射到指定镜像；signed 临时直链只能直连，不走镜像。 */
    public static String apply(Mirror m, String originalUrl) {
        if (originalUrl == null || originalUrl.length() == 0) return originalUrl;
        boolean signed = originalUrl.startsWith("https://release-assets.githubusercontent.com/");
        if (signed || m == null || m.isDirect()) return originalUrl;
        if (m.kind == KIND_DAO) return m.prefix + stripScheme(originalUrl);
        return m.prefix + originalUrl;
    }

    private static String stripScheme(String url) {
        if (url.startsWith("https://")) return url.substring("https://".length());
        if (url.startsWith("http://")) return url.substring("http://".length());
        return url;
    }

    public static String probeUrl(Mirror m) {
        return apply(m, PROBE_RELEASE);
    }
}