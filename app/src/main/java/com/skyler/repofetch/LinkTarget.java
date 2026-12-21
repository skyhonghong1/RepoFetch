package com.skyler.repofetch;

import android.net.Uri;

import java.net.URLDecoder;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 解析链接：只接受 GitHub Release 资源直链。
 * 支持两种形式：
 * 1) https://github.com/{owner}/{repo}/releases/download/{tag}/{file}
 *    https://github.com/{owner}/{repo}/releases/latest/download/{file}
 * 2) https://release-assets.githubusercontent.com/github-production-release-asset/...（浏览器下载地址，带临时签名）
 */
public class LinkTarget {

    public static final int ASSET = 2;

    public int kind = ASSET;
    public String owner = "";
    public String repo = "";
    public String branch;       // Release tag，或 latest
    public String fileName = "";
    public String assetUrl;
    public boolean signed;      // 是否为 release-assets.githubusercontent.com 临时签名直链

    public String title() {
        if (fileName != null && fileName.length() > 0) return fileName;
        if (owner.length() > 0 && repo.length() > 0) return owner + "/" + repo;
        return "Release 资源";
    }

    private static final String HOST_GITHUB = "(?:www\\.)?github\\.com/";
    private static final Pattern P_SIGNED = Pattern.compile(
            "https?://release-assets\\.githubusercontent\\.com/[^\\s\"'<>）】]+");
    private static final Pattern P_LATEST = Pattern.compile(
            HOST_GITHUB + "([A-Za-z0-9_.\\-]+)/([A-Za-z0-9_.\\-]+)/releases/latest/download/([^\\s\"'?#）]+)");
    private static final Pattern P_DOWNLOAD = Pattern.compile(
            HOST_GITHUB + "([A-Za-z0-9_.\\-]+)/([A-Za-z0-9_.\\-]+)/releases/download/([^\\s\"'?#）]+)/([^/\\s\"'?#）]+)");
    private static final Pattern P_RELEASE_PAGE = Pattern.compile(
            ".*github\\.com/[^/\\s]+/[^/\\s]+/releases/?\\s*$");
    private static final Pattern P_RELEASE_LATEST_PAGE = Pattern.compile(
            ".*github\\.com/[^/\\s]+/[^/\\s]+/releases/latest/?\\s*$");

    public static LinkTarget parse(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.length() == 0) return null;

        // 1) 浏览器复制到的临时签名直链（GitHub Release 资源）
        Matcher m = P_SIGNED.matcher(s);
        if (m.find()) {
            String url = trimTail(m.group(0));
            if (!url.contains("/github-production-release-asset")) return null;
            LinkTarget t = new LinkTarget();
            t.kind = ASSET;
            t.signed = true;
            t.assetUrl = url;
            t.branch = "release";
            t.fileName = filenameFromSignedUrl(url);
            return t;
        }

        // 2) /releases/latest/download/{file}（自动指向最新版本资源）
        m = P_LATEST.matcher(s);
        if (m.find()) {
            String file = cleanName(Uri.decode(m.group(3)));
            if (file.length() == 0) return null;
            LinkTarget t = new LinkTarget();
            t.kind = ASSET;
            t.owner = m.group(1);
            t.repo = stripGit(m.group(2));
            t.branch = "latest";
            t.fileName = file;
            t.assetUrl = "https://github.com/" + t.owner + "/" + t.repo + "/releases/latest/download/" + Uri.encode(file);
            return t;
        }

        // 3) /releases/download/{tag}/{file}（tag 允许包含斜杠，例如 release/1.0）
        m = P_DOWNLOAD.matcher(s);
        if (m.find()) {
            String tag = cleanName(Uri.decode(m.group(3)));
            String file = cleanName(Uri.decode(m.group(4)));
            if (tag.length() == 0 || file.length() == 0) return null;
            LinkTarget t = new LinkTarget();
            t.kind = ASSET;
            t.owner = m.group(1);
            t.repo = stripGit(m.group(2));
            t.branch = tag;
            t.fileName = file;
            t.assetUrl = "https://github.com/" + t.owner + "/" + t.repo + "/releases/download/"
                    + Uri.encode(tag, "/") + "/" + Uri.encode(file);
            return t;
        }
        return null;
    }

    /** 是不是“看起来像 GitHub 链接但类型不对”，用于给出更准确的提示。 */
    public static boolean isReleasePageLink(String text) {
        if (text == null) return false;
        String s = text.toLowerCase(Locale.US);
        return s.contains("github.com/") && (s.contains("/releases/tag/")
                || P_RELEASE_PAGE.matcher(s).matches()
                || P_RELEASE_LATEST_PAGE.matcher(s).matches());
    }

    private static String stripGit(String s) {
        String r = s == null ? "" : s.trim();
        if (r.toLowerCase().endsWith(".git")) r = r.substring(0, r.length() - 4);
        return r;
    }

    /** 去掉粘贴文本末尾常见的中文标点 / 引号 / 括号。 */
    private static String trimTail(String s) {
        String r = s;
        while (r.length() > 0) {
            char c = r.charAt(r.length() - 1);
            if (c == '。' || c == '，' || c == '、' || c == '；' || c == '：' || c == '！' || c == '？'
                    || c == '）' || c == '】' || c == '》' || c == '”' || c == '’' || c == '"' || c == '\''
                    || c == ',' || c == ';') {
                r = r.substring(0, r.length() - 1);
            } else {
                break;
            }
        }
        return r;
    }

    private static String cleanName(String s) {
        return s == null ? "" : trimTail(s.trim());
    }

    /** 从 release-assets 签名链接的查询参数里取文件名（response-content-disposition / rscd）。 */
    private static String filenameFromSignedUrl(String url) {
        int q = url.indexOf('?');
        if (q < 0) return "";
        String query = url.substring(q + 1);
        String fallback = "";
        String[] parts = query.split("&");
        for (String kv : parts) {
            int eq = kv.indexOf('=');
            if (eq <= 0) continue;
            String k = kv.substring(0, eq);
            String v = kv.substring(eq + 1);
            String dv;
            try {
                dv = URLDecoder.decode(v, "UTF-8");
            } catch (Exception e) {
                dv = v;
            }
            String fn = Util.filenameFromDisposition(dv);
            if (fn.length() == 0) continue;
            if (k.equalsIgnoreCase("response-content-disposition")) return cleanName(fn);
            if (fallback.length() == 0) fallback = fn;
        }
        if (fallback.length() > 0) return cleanName(fallback);
        // 兜底：整个查询串解码后再找一次 filename=
        String dq;
        try {
            dq = URLDecoder.decode(query, "UTF-8");
        } catch (Exception e) {
            dq = query;
        }
        String fn = Util.filenameFromDisposition(dq);
        return cleanName(fn);
    }
}