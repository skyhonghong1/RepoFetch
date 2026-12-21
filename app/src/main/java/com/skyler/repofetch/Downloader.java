package com.skyler.repofetch;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import org.json.JSONObject;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 按链接类型下载到用户选择的目录（SAF），不改变文件本身格式。 */
public class Downloader {

    public interface Cb {
        void onStage(String msg);

        void onProgress(long done, long total);

        void onDone(String docUri, String filename, long size, String label);

        void onError(String msg);
    }

    public static String archiveUrl(String prefix, String owner, String repo, String branch) {
        return prefix + "https://github.com/" + owner + "/" + repo + "/archive/refs/heads/" + branch + ".zip";
    }

    public static String rawUrl(String prefix, String owner, String repo, String branch, String path) {
        return prefix + "https://raw.githubusercontent.com/" + owner + "/" + repo + "/" + branch + "/" + path;
    }

    private static JSONObject meta(Context ctx, LinkTarget t) {
        HttpURLConnection c = null;
        try {
            c = Net.open("https://api.github.com/repos/" + t.owner + "/" + t.repo, Net.proxy(ctx), 8000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            String token = Net.token(ctx);
            if (token.length() > 0) c.setRequestProperty("Authorization", "Bearer " + token);
            if (c.getResponseCode() == 200) {
                return new JSONObject(Net.readAll(c.getInputStream()));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    /** API 不可用时，从仓库网页里取默认分支。 */
    private static String htmlBranch(Context ctx, LinkTarget t, String prefix) {
        HttpURLConnection c = null;
        try {
            c = Net.open(prefix + "https://github.com/" + t.owner + "/" + t.repo, Net.proxy(ctx), 12000);
            if (c.getResponseCode() != 200) return null;
            InputStream in = c.getInputStream();
            byte[] buf = new byte[32 * 1024];
            StringBuilder sb = new StringBuilder();
            int n;
            int total = 0;
            while ((n = in.read(buf)) > 0 && total < 400 * 1024) {
                sb.append(new String(buf, 0, n, "UTF-8"));
                total += n;
            }
            in.close();
            String html = sb.toString();
            Matcher m = Pattern.compile("\"defaultBranch\"\\s*:\\s*\"([^\"]+)\"").matcher(html);
            if (m.find()) return m.group(1);
            m = Pattern.compile("data-default-branch=\"([^\"]+)\"").matcher(html);
            if (m.find()) return m.group(1);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    public static void run(Context ctx, LinkTarget t, String prefix, String treeUri, Cb cb) {
        try {
            if (t.kind == LinkTarget.ASSET) {
                cb.onStage("下载 Release 资源…");
                fetch(ctx, prefix + t.assetUrl, safeName(t.fileName), Util.mimeOf(t.fileName),
                        false, treeUri, t.branch == null ? "release" : t.branch, cb);
                return;
            }

            String defaultBranch = null;
            JSONObject m = meta(ctx, t);
            if (m != null) defaultBranch = m.optString("default_branch", null);
            if (defaultBranch == null || defaultBranch.length() == 0) {
                defaultBranch = htmlBranch(ctx, t, prefix);
            }

            Set<String> branches = new LinkedHashSet<String>();
            if (t.branch != null && t.branch.length() > 0) branches.add(t.branch);
            if (defaultBranch != null && defaultBranch.length() > 0) branches.add(defaultBranch);
            branches.add("main");
            branches.add("master");

            String lastErr = "未知错误";
            for (String b : branches) {
                String url;
                String filename;
                boolean zipOnly;
                if (t.kind == LinkTarget.REPO) {
                    url = archiveUrl(prefix, t.owner, t.repo, b);
                    filename = safeName(t.repo + "-" + b + ".zip");
                    zipOnly = true;
                } else {
                    url = rawUrl(prefix, t.owner, t.repo, b, t.path);
                    filename = safeName(t.fileName);
                    zipOnly = false;
                }
                cb.onStage(t.kind == LinkTarget.REPO ? ("尝试分支 " + b + " …") : ("读取文件 · " + b));
                try {
                    fetch(ctx, url, filename, Util.mimeOf(filename), zipOnly, treeUri, b, cb);
                    return;
                } catch (Exception e) {
                    lastErr = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                }
            }
            cb.onError(lastErr);
        } catch (Exception e) {
            cb.onError(e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage());
        }
    }

    private static void fetch(Context ctx, String url, String filename, String mime, boolean zipOnly,
                              String treeUri, String label, Cb cb) throws Exception {
        HttpURLConnection conn = null;
        Uri doc = null;
        OutputStream os = null;
        boolean ok = false;
        try {
            conn = Net.open(url, Net.proxy(ctx), 15000);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code != 200) throw new IOException("HTTP " + code);

            String ct = conn.getContentType();
            String lower = ct == null ? "" : ct.toLowerCase();
            String fname = filename.toLowerCase();
            boolean isHtml = fname.endsWith(".html") || fname.endsWith(".htm");
            if (!zipOnly && lower.startsWith("text/html") && !isHtml) {
                throw new IOException("镜像返回的是网页，不是文件");
            }
            if (zipOnly && lower.startsWith("text/html")) {
                throw new IOException("镜像返回的是网页，不是 zip");
            }

            InputStream in = conn.getInputStream();
            byte[] head = new byte[4];
            int got = 0;
            if (zipOnly) {
                while (got < 4) {
                    int n = in.read(head, got, 4 - got);
                    if (n <= 0) break;
                    got += n;
                }
                if (got < 4 || head[0] != 'P' || head[1] != 'K') {
                    in.close();
                    throw new IOException("镜像返回的内容不是 zip");
                }
            }

            long total = conn.getContentLength();
            doc = createDoc(ctx, treeUri, filename, mime);
            if (doc == null) throw new IOException("无法在所选文件夹创建文件，请重新选择下载位置");
            // 系统文件提供器有时会按 MIME 自动加后缀（如 README.md → README.md.txt），这里改回原始文件名
            doc = ensureExactName(ctx, doc, filename);
            os = ctx.getContentResolver().openOutputStream(doc, "w");
            if (os == null) throw new IOException("无法写入所选文件夹，请重新选择下载位置");

            long done = 0;
            if (got > 0) {
                os.write(head, 0, got);
                done += got;
            }
            byte[] buf = new byte[64 * 1024];
            int n;
            long last = 0;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 120) {
                    last = now;
                    cb.onProgress(done, total);
                }
            }
            os.flush();
            os.close();
            os = null;
            in.close();
            ok = true;
            cb.onProgress(done, total > 0 ? total : done);
            String finalName = displayName(ctx, doc);
            cb.onDone(doc.toString(), finalName != null ? finalName : filename, done, label);
        } finally {
            if (conn != null) conn.disconnect();
            if (!ok) {
                try {
                    if (os != null) os.close();
                } catch (Exception ignored) {
                }
                if (doc != null) {
                    try {
                        DocumentsContract.deleteDocument(ctx.getContentResolver(), doc);
                    } catch (Exception ignored) {
                    }
                }
            }
        }
    }

    private static Uri createDoc(Context ctx, String treeUriStr, String filename, String mime) {
        try {
            Uri tree = Uri.parse(treeUriStr);
            String docId = DocumentsContract.getTreeDocumentId(tree);
            Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
            return DocumentsContract.createDocument(ctx.getContentResolver(), parent, mime, filename);
        } catch (Exception e) {
            return null;
        }
    }

    private static String displayName(Context ctx, Uri doc) {
        Cursor c = null;
        try {
            c = ctx.getContentResolver().query(doc,
                    new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME}, null, null, null);
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    private static Uri ensureExactName(Context ctx, Uri doc, String filename) {
        String cur = displayName(ctx, doc);
        if (cur == null || cur.equals(filename)) return doc;
        try {
            Uri renamed = DocumentsContract.renameDocument(ctx.getContentResolver(), doc, filename);
            if (renamed != null) return renamed;
        } catch (Exception ignored) {
        }
        return doc;
    }

    private static String safeName(String name) {
        if (name == null || name.length() == 0) return "download.bin";
        String n = name.replace('/', '_').replace('\\', '_').replace(':', '_').replace("\n", "");
        while (n.startsWith(".") && n.length() > 1) n = n.substring(1);
        return n;
    }
}
