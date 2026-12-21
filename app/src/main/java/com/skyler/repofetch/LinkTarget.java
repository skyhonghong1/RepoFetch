package com.skyler.repofetch;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析链接：仓库 / 单文件（blob、raw）/ Release 资源。 */
public class LinkTarget {

    public static final int REPO = 0;
    public static final int FILE = 1;
    public static final int ASSET = 2;

    public int kind = REPO;
    public String owner = "";
    public String repo = "";
    public String branch;
    public String path;
    public String fileName = "";
    public String assetUrl;

    public String title() {
        if (kind == ASSET || kind == FILE) {
            return fileName.length() > 0 ? fileName : owner + "/" + repo;
        }
        return owner + "/" + repo;
    }

    private static String stripGit(String s) {
        String r = s == null ? "" : s.trim();
        if (r.toLowerCase().endsWith(".git")) r = r.substring(0, r.length() - 4);
        return r;
    }

    private static String lastSegment(String path) {
        if (path == null) return "";
        String p = path;
        int q = p.indexOf('?');
        if (q >= 0) p = p.substring(0, q);
        int h = p.indexOf('#');
        if (h >= 0) p = p.substring(0, h);
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        int i = p.lastIndexOf('/');
        return i >= 0 ? p.substring(i + 1) : p;
    }

    public static LinkTarget parse(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.length() == 0) return null;

        Matcher m = Pattern.compile(
                "raw\\.githubusercontent\\.com/([A-Za-z0-9_.\\-]+)/([A-Za-z0-9_.\\-]+)/([^/\\s]+)/([^\\s\"'）]+)")
                .matcher(s);
        if (m.find()) {
            LinkTarget t = new LinkTarget();
            t.kind = FILE;
            t.owner = m.group(1);
            t.repo = stripGit(m.group(2));
            t.branch = m.group(3);
            t.path = m.group(4);
            t.fileName = lastSegment(t.path);
            return t;
        }

        m = Pattern.compile("github\\.com/([A-Za-z0-9_.\\-]+)/([A-Za-z0-9_.\\-]+)/(?:blob|raw)/([^/\\s]+)/([^\\s\"'）]+)")
                .matcher(s);
        if (m.find()) {
            LinkTarget t = new LinkTarget();
            t.kind = FILE;
            t.owner = m.group(1);
            t.repo = stripGit(m.group(2));
            t.branch = m.group(3);
            t.path = lastPath(m.group(4));
            t.fileName = lastSegment(t.path);
            return t;
        }

        m = Pattern.compile("github\\.com/([A-Za-z0-9_.\\-]+)/([A-Za-z0-9_.\\-]+)/releases/download/([^/\\s]+)/([^\\s\"'）]+)")
                .matcher(s);
        if (m.find()) {
            LinkTarget t = new LinkTarget();
            t.kind = ASSET;
            t.owner = m.group(1);
            t.repo = stripGit(m.group(2));
            t.branch = m.group(3);
            t.fileName = lastSegment(lastPath(m.group(4)));
            t.assetUrl = "https://github.com/" + t.owner + "/" + t.repo
                    + "/releases/download/" + m.group(3) + "/" + lastPath(m.group(4));
            return t;
        }

        m = Pattern.compile("github\\.com\\s*[/:]\\s*([A-Za-z0-9_.\\-]+)\\s*/\\s*([A-Za-z0-9_.\\-]+)")
                .matcher(s);
        if (m.find()) {
            LinkTarget t = new LinkTarget();
            t.kind = REPO;
            t.owner = m.group(1);
            t.repo = stripGit(m.group(2));
            t.branch = branchOf(s.substring(m.end()));
            if (t.owner.length() > 0 && t.repo.length() > 0) return t;
        }

        m = Pattern.compile("^\\s*([A-Za-z0-9_.\\-]+)\\s*/\\s*([A-Za-z0-9_.\\-]+)\\s*$").matcher(s);
        if (m.find()) {
            String owner = m.group(1);
            if (!owner.equals("http") && !owner.equals("https")) {
                LinkTarget t = new LinkTarget();
                t.kind = REPO;
                t.owner = owner;
                t.repo = stripGit(m.group(2));
                return t;
            }
        }
        return null;
    }

    private static String lastPath(String raw) {
        String p = raw;
        while (p.endsWith("/")) p = p.substring(0, p.length() - 1);
        return p;
    }

    private static String branchOf(String rest) {
        if (rest == null) return null;
        Matcher t = Pattern.compile("/tree/([^/\\s?#\"'）]+)").matcher(rest);
        if (t.find()) return t.group(1);
        return null;
    }
}
