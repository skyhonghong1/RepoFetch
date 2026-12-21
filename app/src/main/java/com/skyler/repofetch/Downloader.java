package com.skyler.repofetch;

import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.DocumentsContract;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 只下载 GitHub Release 资源，原样保存到用户选择的目录（SAF），不改变文件本身格式。 */
public class Downloader {

    public interface Cb {
        void onStage(String msg);

        void onProgress(long done, long total);

        void onDone(String docUri, String filename, long size, String label);

        void onError(String msg);
    }

    private static class Candidate {
        final String url;
        final String stage;

        Candidate(String url, String stage) {
            this.url = url;
            this.stage = stage;
        }
    }

    public static void run(Context ctx, LinkTarget t, MirrorStore.Mirror mirror, String treeUri, Cb cb) {
        try {
            if (t == null || t.kind != LinkTarget.ASSET || t.assetUrl == null || t.assetUrl.length() == 0) {
                cb.onError("只支持 Release 资源链接");
                return;
            }
            String label = t.branch == null || t.branch.length() == 0 ? "release" : t.branch;
            List<Candidate> list = new ArrayList<Candidate>();
            String friendly = mirror == null ? "直连 GitHub"
                    : (mirror.name != null && mirror.name.length() > 0 ? mirror.name : mirror.label());

            if (t.signed) {
                // release-assets.githubusercontent.com 是 GitHub 的临时签名直链，不能走镜像前缀
                list.add(new Candidate(t.assetUrl, "下载 Release 资源…"));
            } else {
                if (mirror != null) {
                    if (mirror.kind == MirrorStore.KIND_RELEASE && mirror.prefix.length() > 0) {
                        // 收录制镜像：base + owner/repo/tag/file（再试一次展平目录）
                        list.add(new Candidate(mirror.prefix + t.owner + "/" + t.repo + "/"
                                + enc(t.branch) + "/" + enc(t.fileName), "通过 " + friendly + " 下载…"));
                        list.add(new Candidate(mirror.prefix + t.owner + "/" + t.repo + "/"
                                + enc(t.fileName), "通过 " + friendly + " 下载…"));
                    } else if (mirror.kind == MirrorStore.KIND_DAO && mirror.prefix.length() > 0) {
                        list.add(new Candidate(mirror.prefix + stripScheme(t.assetUrl),
                                "通过 " + friendly + " 下载…"));
                    } else if (mirror.kind == MirrorStore.KIND_PREFIX && mirror.prefix.length() > 0) {
                        list.add(new Candidate(mirror.prefix + t.assetUrl, "通过 " + friendly + " 下载…"));
                    }
                }
                boolean dup = false;
                for (Candidate c : list) {
                    if (c.url.equals(t.assetUrl)) dup = true;
                }
                if (!dup) {
                    list.add(new Candidate(t.assetUrl,
                            list.isEmpty() ? "直连 GitHub 下载…" : "镜像不可用，改直连 GitHub…"));
                }
            }

            String lastErr = "未知错误";
            for (Candidate cd : list) {
                cb.onStage(cd.stage);
                try {
                    fetch(ctx, cd.url, t.fileName, treeUri, label, cb);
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

    private static void fetch(Context ctx, String url, String filename, String treeUri, String label, Cb cb)
            throws Exception {
        HttpURLConnection conn = null;
        Uri doc = null;
        OutputStream os = null;
        boolean ok = false;
        try {
            conn = Net.open(url, Net.proxy(ctx), 15000);
            conn.setRequestProperty("Accept-Encoding", "identity");
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) throw new IOException(friendlyHttp(code));

            String ct = conn.getContentType();
            String lower = ct == null ? "" : ct.toLowerCase(Locale.US);
            String name = filename == null ? "" : filename;
            if (name.length() == 0) name = Util.filenameFromDisposition(conn.getHeaderField("Content-Disposition"));
            if (name == null || name.length() == 0) name = "release-asset.bin";
            String fnameLower = name.toLowerCase(Locale.US);
            boolean isHtml = fnameLower.endsWith(".html") || fnameLower.endsWith(".htm");
            if (lower.startsWith("text/html") && !isHtml) {
                throw new IOException("服务器返回的是网页，不是文件（链接可能已失效）");
            }

            long total = conn.getContentLength();
            if (total <= 0) {
                String cr = conn.getHeaderField("Content-Range");
                if (cr != null) {
                    int slash = cr.lastIndexOf('/');
                    if (slash >= 0) {
                        try {
                            total = Long.parseLong(cr.substring(slash + 1).trim());
                        } catch (Exception ignored) {
                        }
                    }
                }
            }

            InputStream in = conn.getInputStream();
            String finalName = safeName(name);
            doc = createDoc(ctx, treeUri, finalName, Util.mimeOf(finalName));
            if (doc == null) throw new IOException("无法在所选文件夹创建文件，请重新选择下载位置");
            // 系统文件提供器有时会按 MIME 自动加后缀（如 app.exe → app.exe.bin），这里改回原始文件名
            doc = ensureExactName(ctx, doc, finalName);
            os = ctx.getContentResolver().openOutputStream(doc, "w");
            if (os == null) throw new IOException("无法写入所选文件夹，请重新选择下载位置");

            long done = 0;
            byte[] buf = new byte[64 * 1024];
            int n;
            long last = 0;
            while ((n = in.read(buf)) > 0) {
                os.write(buf, 0, n);
                done += n;
                long now = System.currentTimeMillis();
                if (now - last > 120) {
                    last = now;
                    cb.onProgress(done, total > 0 ? total : -1);
                }
            }
            os.flush();
            os.close();
            os = null;
            in.close();
            ok = true;
            cb.onProgress(done, total > 0 ? total : done);
            String actual = displayName(ctx, doc);
            cb.onDone(doc.toString(), actual != null ? actual : finalName, done, label);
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

    private static String friendlyHttp(int code) {
        if (code == 404) return "文件不存在或链接已失效（HTTP 404）";
        if (code == 403) return "无权限或链接已过期（HTTP 403）";
        if (code == 401) return "需要登录或无权限（HTTP 401）";
        if (code == 429) return "请求过于频繁（HTTP 429）";
        return "HTTP " + code;
    }

    private static String stripScheme(String url) {
        if (url.startsWith("https://")) return url.substring("https://".length());
        if (url.startsWith("http://")) return url.substring("http://".length());
        return url;
    }

    private static String enc(String s) {
        return s == null ? "" : Uri.encode(s);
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
        if (name == null || name.length() == 0) return "release-asset.bin";
        String n = name.replace('/', '_').replace('\\', '_').replace(':', '_').replace("\n", "").replace("\r", "");
        while (n.startsWith(".") && n.length() > 1) n = n.substring(1);
        return n.trim().length() == 0 ? "release-asset.bin" : n;
    }
}