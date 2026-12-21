package com.skyler.repofetch;

import android.content.Context;
import android.net.Uri;
import android.provider.DocumentsContract;
import android.util.TypedValue;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class Util {

    public static String prettySize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format(Locale.US, "%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format(Locale.US, "%.1f MB", mb);
        return String.format(Locale.US, "%.2f GB", mb / 1024.0);
    }

    public static String mimeOf(String name) {
        String n = name == null ? "" : name.toLowerCase(Locale.US);
        if (n.endsWith(".zip")) return "application/zip";
        if (n.endsWith(".apk")) return "application/vnd.android.package-archive";
        if (n.endsWith(".tar.gz") || n.endsWith(".tgz") || n.endsWith(".gz")) return "application/gzip";
        if (n.endsWith(".rar")) return "application/vnd.rar";
        if (n.endsWith(".7z")) return "application/x-7z-compressed";
        if (n.endsWith(".pdf")) return "application/pdf";
        if (n.endsWith(".png")) return "image/png";
        if (n.endsWith(".jpg") || n.endsWith(".jpeg")) return "image/jpeg";
        if (n.endsWith(".gif")) return "image/gif";
        if (n.endsWith(".webp")) return "image/webp";
        if (n.endsWith(".svg")) return "image/svg+xml";
        if (n.endsWith(".mp4")) return "video/mp4";
        if (n.endsWith(".mp3")) return "audio/mpeg";
        if (n.endsWith(".json")) return "application/json";
        if (n.endsWith(".xml")) return "text/xml";
        if (n.endsWith(".html") || n.endsWith(".htm")) return "text/html";
        if (n.endsWith(".txt") || n.endsWith(".md") || n.endsWith(".log")) return "text/plain";
        return "application/octet-stream";
    }

    public static String timeStr(long t) {
        if (t <= 0) return "";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault()).format(new Date(t));
    }

    public static int color(Context c, int attr) {
        TypedValue tv = new TypedValue();
        if (c.getTheme().resolveAttribute(attr, tv, true)) {
            if (tv.resourceId != 0) return c.getResources().getColor(tv.resourceId);
            return tv.data;
        }
        return 0xFF888888;
    }

    /** 从 Content-Disposition（或 response-content-disposition 参数）里取文件名。 */
    public static String filenameFromDisposition(String cd) {
        if (cd == null) return "";
        String s = cd.replace('+', ' ');
        try {
            Matcher m = Pattern.compile("filename\\*\\s*=\\s*(?:UTF-8''|utf-8''|\"?)([^\";\\r\\n]+)",
                    Pattern.CASE_INSENSITIVE).matcher(s);
            if (m.find()) return tidy(Uri.decode(m.group(1)));
            m = Pattern.compile("filename\\s*=\\s*\"?([^\";\\r\\n]+)\"?", Pattern.CASE_INSENSITIVE).matcher(s);
            if (m.find()) return tidy(Uri.decode(m.group(1)));
        } catch (Exception ignored) {
        }
        return "";
    }

    private static String tidy(String s) {
        if (s == null) return "";
        String r = s.trim();
        while (r.length() > 0 && (r.charAt(0) == '"' || r.charAt(0) == '\'')) r = r.substring(1).trim();
        while (r.length() > 0 && (r.endsWith("\"") || r.endsWith("'") || r.endsWith(";") || r.endsWith(","))) {
            r = r.substring(0, r.length() - 1).trim();
        }
        int cut = r.indexOf(';');
        if (cut >= 0) r = r.substring(0, cut).trim();
        return r;
    }

    /** 仓库地址/简写解析：支持 owner/repo、github.com/owner/repo、https://github.com/owner/repo/...。 */
    public static String[] parseRepoRef(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.length() == 0) return null;
        int sp = s.indexOf(' ');
        if (sp > 0) s = s.substring(0, sp);
        String lower = s.toLowerCase(Locale.US);
        String[] prefixes = {"https://github.com/", "http://github.com/",
                "https://www.github.com/", "http://www.github.com/",
                "github.com/", "www.github.com/"};
        for (String p : prefixes) {
            if (lower.startsWith(p)) {
                s = s.substring(p.length());
                break;
            }
        }
        int cut = s.length();
        int q = s.indexOf('?');
        if (q >= 0 && q < cut) cut = q;
        int hash = s.indexOf('#');
        if (hash >= 0 && hash < cut) cut = hash;
        s = s.substring(0, cut);
        String[] parts = s.split("/");
        java.util.List<String> seg = new java.util.ArrayList<String>();
        for (String part : parts) {
            if (part != null && part.length() > 0) seg.add(part);
        }
        if (seg.size() < 2) return null;
        String owner = seg.get(0);
        String repo = seg.get(1);
        if (repo.toLowerCase(Locale.US).endsWith(".git")) repo = repo.substring(0, repo.length() - 4);
        String ok = "[A-Za-z0-9_.\\-]+";
        if (!owner.matches(ok) || !repo.matches(ok) || owner.equals(".") || owner.equals("..")
                || repo.equals(".") || repo.equals("..")) {
            return null;
        }
        return new String[]{owner, repo};
    }

    /** ISO 时间取日期部分，例如 2026-12-20T10:00:00Z → 2026-12-20。 */
    public static String shortDate(String iso) {
        if (iso == null) return "";
        String t = iso.trim();
        if (t.length() >= 10) return t.substring(0, 10);
        return t;
    }

    public static String countStr(int n) {
        if (n >= 10000) return String.format(Locale.US, "%.1fw", n / 10000.0);
        if (n >= 1000) return String.format(Locale.US, "%.1fk", n / 1000.0);
        return String.valueOf(n);
    }

    /** 从目录 tree uri 里取一个可读的名字，例如 Download/Repo。 */
    public static String dirName(Uri treeUri) {
        try {
            String id = DocumentsContract.getTreeDocumentId(treeUri);
            if (id == null || id.length() == 0) return "已选文件夹";
            int idx = id.indexOf(':');
            if (idx >= 0) {
                String tail = id.substring(idx + 1);
                return tail.length() == 0 ? "内部存储" : tail;
            }
            return id;
        } catch (Exception e) {
            return "已选文件夹";
        }
    }
}
