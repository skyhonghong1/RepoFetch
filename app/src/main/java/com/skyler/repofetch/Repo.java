package com.skyler.repofetch;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 从各种形态文本中解析 GitHub 仓库。 */
public class Repo {

    public String owner;
    public String name;
    public String branch;

    public Repo(String owner, String name, String branch) {
        this.owner = owner;
        this.name = name;
        this.branch = branch;
    }

    public String full() {
        return owner + "/" + name;
    }

    private static String clean(String s) {
        if (s == null) return "";
        String r = s.trim();
        if (r.toLowerCase().endsWith(".git")) r = r.substring(0, r.length() - 4);
        return r;
    }

    /** 支持 https://github.com/o/r、git@github.com:o/r.git、o/r、带 /tree/branch 的链接。 */
    public static Repo parse(String text) {
        if (text == null) return null;
        String s = text.trim();
        if (s.length() == 0) return null;

        Matcher m = Pattern.compile("github\\.com\\s*[/:]\\s*([A-Za-z0-9_.\\-]+)\\s*/\\s*([A-Za-z0-9_.\\-]+)")
                .matcher(s);
        if (m.find()) {
            String owner = m.group(1);
            String name = clean(m.group(2));
            String rest = s.substring(m.end());
            if (owner.length() > 0 && name.length() > 0) {
                return new Repo(owner, name, branchOf(rest));
            }
        }

        m = Pattern.compile("^\\s*([A-Za-z0-9_.\\-]+)\\s*/\\s*([A-Za-z0-9_.\\-]+)\\s*$").matcher(s);
        if (m.find()) {
            String owner = m.group(1);
            String name = clean(m.group(2));
            if (owner.length() > 0 && name.length() > 0 && !owner.equals("http") && !owner.equals("https")) {
                return new Repo(owner, name, null);
            }
        }
        return null;
    }

    private static String branchOf(String rest) {
        if (rest == null) return null;
        Matcher t = Pattern.compile("/tree/([^/\\s?#\"'）]+)").matcher(rest);
        if (t.find()) return t.group(1);
        return null;
    }

    public static String prettySize(long bytes) {
        if (bytes < 1024) return bytes + " B";
        double kb = bytes / 1024.0;
        if (kb < 1024) return String.format("%.1f KB", kb);
        double mb = kb / 1024.0;
        if (mb < 1024) return String.format("%.1f MB", mb);
        return String.format("%.2f GB", mb / 1024.0);
    }
}
