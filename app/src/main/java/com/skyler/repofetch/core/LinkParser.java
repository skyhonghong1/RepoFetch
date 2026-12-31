package com.skyler.repofetch.core;

import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 识别 GitHub Release 资源直链。纯 Java，可在 JVM 上单测。 */
public final class LinkParser {
    public enum Reject { NONE, EMPTY, RELEASE_PAGE, REPO_OR_SOURCE, NOT_GITHUB }

    public static final class Result {
        public final String url, owner, repo, tag, fileName;
        public final boolean signed;
        public final Reject reject;

        private Result(String url, String owner, String repo, String tag, String fileName, boolean signed, Reject reject) {
            this.url = url; this.owner = owner; this.repo = repo; this.tag = tag;
            this.fileName = fileName; this.signed = signed; this.reject = reject;
        }

        public boolean ok() { return reject == Reject.NONE; }

        public String message() {
            switch (reject) {
                case EMPTY: return "请输入 Release 资源下载链接";
                case RELEASE_PAGE: return "这是 Release 页面，请复制具体文件的下载直链";
                case REPO_OR_SOURCE: return "只支持 Release 资源直链，不支持仓库、源码或单文件链接";
                case NOT_GITHUB: return "未识别到 Release 资源链接";
                default: return "";
            }
        }
    }

    private static final Pattern URL = Pattern.compile("(?i)https?://[^\\s<>\"'，。；！？、（）【】《》「」“”‘’]+");
    private static final String TRAILING = ".,;:!?)]}>'\"。，；：！？、）】》」』”’…";

    private LinkParser() {}

    public static Result parse(String text) {
        if (text == null || text.trim().isEmpty()) return fail(Reject.EMPTY);
        List<String> urls = new ArrayList<>();
        Matcher m = URL.matcher(text);
        while (m.find()) urls.add(trimTail(m.group()));
        Reject best = Reject.NOT_GITHUB;
        for (String u : urls) {
            Result r = parseOne(u);
            if (r.ok()) return r;
            if (r.reject == Reject.RELEASE_PAGE || best == Reject.NOT_GITHUB) best = r.reject;
        }
        return fail(best);
    }

    private static String trimTail(String s) {
        while (!s.isEmpty() && TRAILING.indexOf(s.charAt(s.length() - 1)) >= 0) s = s.substring(0, s.length() - 1);
        return s;
    }

    private static Result fail(Reject r) { return new Result(null, null, null, null, null, false, r); }

    private static Result parseOne(String url) {
        int schemeEnd = url.indexOf("://") + 3;
        String rest = url.substring(schemeEnd);
        int hash = rest.indexOf('#');
        if (hash >= 0) rest = rest.substring(0, hash);
        String query = "";
        int q = rest.indexOf('?');
        if (q >= 0) { query = rest.substring(q + 1); rest = rest.substring(0, q); }
        int slash = rest.indexOf('/');
        String host = (slash < 0 ? rest : rest.substring(0, slash)).toLowerCase(Locale.ROOT);
        String path = slash < 0 ? "" : rest.substring(slash + 1);
        String clean = url.indexOf('#') >= 0 ? url.substring(0, url.indexOf('#')) : url;

        if (host.equals("release-assets.githubusercontent.com")) {
            if (!path.startsWith("github-production-release-asset/")) return fail(Reject.REPO_OR_SOURCE);
            return new Result(clean, "", "", "", signedName(path, query), true, Reject.NONE);
        }
        if (host.equals("raw.githubusercontent.com")) return fail(Reject.REPO_OR_SOURCE);
        if (!host.equals("github.com") && !host.equals("www.github.com")) return fail(Reject.NOT_GITHUB);

        String[] p = path.split("/");
        if (p.length < 2 || p[0].isEmpty() || p[1].isEmpty()) return fail(Reject.REPO_OR_SOURCE);
        String owner = p[0];
        String repo = p[1].toLowerCase(Locale.ROOT).endsWith(".git") ? p[1].substring(0, p[1].length() - 4) : p[1];
        if (p.length >= 4 && p[2].equals("releases") && p[3].equals("tag")) return fail(Reject.RELEASE_PAGE);
        if (p.length == 3 && p[2].equals("releases")) return fail(Reject.RELEASE_PAGE);
        if (p.length == 4 && p[2].equals("releases") && p[3].equals("latest")) return fail(Reject.RELEASE_PAGE);
        if (path.endsWith("/") || p.length < 6 && !(p.length >= 5 && p[2].equals("releases")))
            return fail(Reject.REPO_OR_SOURCE);

        String tag;
        if (p[2].equals("releases") && p[3].equals("latest") && p.length == 6 && p[4].equals("download")) {
            tag = "latest";
        } else if (p[2].equals("releases") && p[3].equals("download") && p.length >= 6) {
            StringBuilder b = new StringBuilder(p[4]);
            for (int i = 5; i < p.length - 1; i++) b.append('/').append(p[i]);
            tag = decode(b.toString());
        } else {
            return fail(Reject.REPO_OR_SOURCE);
        }
        String file = FileNames.sanitize(decode(p[p.length - 1]));
        String canonical = url.substring(0, schemeEnd) + "github.com/" + owner + "/" + repo + "/"
                + path.substring(p[0].length() + p[1].length() + 2) + (query.isEmpty() ? "" : "?" + query);
        return new Result(canonical, owner, repo, tag, file, false, Reject.NONE);
    }

    private static String signedName(String path, String query) {
        String fallback = null;
        String[] params = query.split("&");
        for (String key : new String[]{"response-content-disposition", "rscd"}) {
            for (String kv : params) {
                int eq = kv.indexOf('=');
                if (eq > 0 && decode(kv.substring(0, eq)).equalsIgnoreCase(key)) {
                    String n = FileNames.fromDisposition(decodeForm(kv.substring(eq + 1)));
                    if (n != null) return FileNames.sanitize(n);
                }
            }
        }
        for (String kv : params) {
            String d = decodeForm(kv);
            int at = d.toLowerCase(Locale.ROOT).indexOf("filename=");
            if (at >= 0) {
                String n = FileNames.fromDisposition(d.substring(at));
                if (n != null) { fallback = n; break; }
            }
        }
        if (fallback == null) fallback = decode(path.substring(path.lastIndexOf('/') + 1));
        return FileNames.sanitize(fallback);
    }

    static String decode(String s) { return decodeForm(s.replace("+", "%2B")); }

    private static String decodeForm(String s) {
        try { return URLDecoder.decode(s, "UTF-8"); } catch (Exception e) { return s; }
    }
}
