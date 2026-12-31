package com.skyler.repofetch.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

public final class Mirror {
    public static final String DIRECT_NAME = "直连 GitHub";
    public static final String DAOCLOUD_PREFIX = "https://files.m.daocloud.io/";

    public final String name, prefix;
    public final boolean stripScheme;

    public Mirror(String name, String prefix, boolean stripScheme) {
        this.prefix = prefix == null ? "" : prefix.trim();
        this.stripScheme = stripScheme || this.prefix.equalsIgnoreCase(DAOCLOUD_PREFIX);
        String n = name == null ? "" : name.trim();
        this.name = !n.isEmpty() ? n : this.prefix.isEmpty() ? DIRECT_NAME : this.prefix;
    }

    public boolean direct() { return prefix.isEmpty(); }

    public static Mirror directMirror() { return new Mirror(DIRECT_NAME, "", false); }

    public static List<Mirror> defaults() {
        return new ArrayList<>(Arrays.asList(
                new Mirror("gh-proxy.org", "https://gh-proxy.org/", false),
                new Mirror("gh-proxy.com", "https://gh-proxy.com/", false),
                new Mirror("githubproxy.cc", "https://githubproxy.cc/", false),
                new Mirror("ghproxy.net", "https://ghproxy.net/", false),
                new Mirror("DaoCloud 镜像", DAOCLOUD_PREFIX, true),
                directMirror()));
    }

    /** 临时签名直链永远直连。 */
    public String apply(String url) {
        if (direct() || isSigned(url)) return url;
        return prefix + (stripScheme ? url.replaceFirst("(?i)^https?://", "") : url);
    }

    public static boolean isSigned(String url) {
        return url.toLowerCase(Locale.ROOT).matches("^https?://release-assets\\.githubusercontent\\.com/.*");
    }

    /** 返回错误提示；null 表示可添加。 */
    public static String validate(String prefix, List<Mirror> existing) {
        String p = prefix == null ? "" : prefix.trim();
        if (!p.isEmpty()) {
            if (!p.matches("(?i)^https?://[^\\s/?#]+\\S*$")) return "前缀必须是以 http:// 或 https:// 开头的完整 URL";
            String host = p.replaceFirst("(?i)^https?://", "").split("[/?#:]")[0].toLowerCase(Locale.ROOT);
            if (host.equals("shturl.cc") || host.endsWith(".shturl.cc")) return "不接受短链，请填写完整的镜像地址";
        }
        for (Mirror m : existing) if (m.prefix.equalsIgnoreCase(p)) return "该镜像前缀已存在";
        return null;
    }

    /** 保证：无收录制旧源、直连唯一且存在、前缀不重复。 */
    public static List<Mirror> normalize(List<Mirror> in) {
        List<Mirror> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        boolean hasDirect = false;
        for (Mirror m : in) {
            String p = m.prefix.toLowerCase(Locale.ROOT);
            if (p.contains("mirrors.aliyun.com") || p.contains("mirrors.tuna.tsinghua.edu.cn")
                    || p.contains("mirrors.ustc.edu.cn")) continue;
            if (!seen.add(p)) continue;
            if (m.direct()) { hasDirect = true; out.add(directMirror()); } else out.add(m);
        }
        if (!hasDirect) out.add(directMirror());
        return out;
    }
}
