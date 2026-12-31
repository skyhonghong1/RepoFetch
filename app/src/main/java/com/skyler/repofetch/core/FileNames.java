package com.skyler.repofetch.core;

import java.net.URLDecoder;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public final class FileNames {
    private static final Pattern EXT = Pattern.compile("(?i)filename\\*\\s*=\\s*([\\w-]+)'[^']*'([^;]+)");
    private static final Pattern PLAIN = Pattern.compile("(?i)filename\\s*=\\s*(\"([^\"]*)\"|[^;&]+)");

    private FileNames() {}

    /** 安全清洗：分隔符替换为 _，去换行，去开头点号，空名回退。不改后缀。 */
    public static String sanitize(String name) {
        if (name == null) name = "";
        name = name.replace("\r", "").replace("\n", "").replace('/', '_').replace('\\', '_')
                .replace(':', '_').replace("\u0000", "").trim();
        while (name.startsWith(".")) name = name.substring(1);
        return name.isEmpty() ? "release-asset.bin" : name;
    }

    /** 解析 Content-Disposition；没有则返回 null。 */
    public static String fromDisposition(String header) {
        if (header == null) return null;
        Matcher m = EXT.matcher(header);
        if (m.find()) {
            try { return URLDecoder.decode(m.group(2).trim().replace("+", "%2B"), m.group(1)); }
            catch (Exception ignored) { /* 回退到普通 filename */ }
        }
        m = PLAIN.matcher(header);
        if (!m.find()) return null;
        String v = m.group(2) != null ? m.group(2) : m.group(1).trim();
        return v.isEmpty() ? null : v;
    }

    /** "a.apk" -> "a (1).apk" */
    public static String numbered(String name, int n) {
        int dot = name.lastIndexOf('.');
        if (dot <= 0) return name + " (" + n + ")";
        return name.substring(0, dot) + " (" + n + ")" + name.substring(dot);
    }
}
