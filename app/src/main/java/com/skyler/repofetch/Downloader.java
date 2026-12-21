package com.skyler.repofetch;

import android.annotation.TargetApi;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.util.LinkedHashSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.Set;

/** 下载 GitHub 仓库 zip 包，支持镜像前缀。 */
public class Downloader {

    public static final String DIR_NAME = "RepoFetch";

    public interface Cb {
        void onStage(String msg);

        void onProgress(long done, long total);

        void onDone(String uri, String filename, long size, String branch);

        void onError(String msg);
    }

    public static String archiveUrl(String prefix, String owner, String repo, String branch) {
        return prefix + "https://github.com/" + owner + "/" + repo + "/archive/refs/heads/" + branch + ".zip";
    }

    private static JSONObject meta(Context ctx, Repo r) {
        HttpURLConnection c = null;
        try {
            c = Net.open("https://api.github.com/repos/" + r.owner + "/" + r.name, Net.proxy(ctx), 8000);
            c.setRequestProperty("Accept", "application/vnd.github+json");
            String t = Net.token(ctx);
            if (t.length() > 0) c.setRequestProperty("Authorization", "Bearer " + t);
            if (c.getResponseCode() == 200) {
                return new JSONObject(Net.readAll(c.getInputStream()));
            }
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.disconnect();
        }
        return null;
    }

    /** API 不可用时，从仓库网页里抠出默认分支。 */
    private static String htmlBranch(Context ctx, Repo r, String prefix) {
        HttpURLConnection c = null;
        try {
            c = Net.open(prefix + "https://github.com/" + r.owner + "/" + r.name, Net.proxy(ctx), 12000);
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

    private static class Out {
        OutputStream stream;
        String uri;
        String filename;
        File file;
        Uri pendingUri;
    }

    private static Out openOut(Context ctx, String filename) {
        if (Build.VERSION.SDK_INT >= 29) return openOutQ(ctx, filename);
        return openOutLegacy(ctx, filename);
    }

    @TargetApi(29)
    private static Out openOutQ(Context ctx, String filename) {
        try {
            ContentValues cv = new ContentValues();
            cv.put(MediaStore.MediaColumns.DISPLAY_NAME, filename);
            cv.put(MediaStore.MediaColumns.MIME_TYPE, "application/zip");
            cv.put(MediaStore.MediaColumns.RELATIVE_PATH,
                    Environment.DIRECTORY_DOWNLOADS + "/" + DIR_NAME);
            Uri uri = ctx.getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, cv);
            if (uri == null) return null;
            OutputStream os = ctx.getContentResolver().openOutputStream(uri);
            if (os == null) return null;
            Out out = new Out();
            out.stream = os;
            out.uri = uri.toString();
            out.pendingUri = uri;
            out.filename = filename;
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static Out openOutLegacy(Context ctx, String filename) {
        try {
            File dir = new File(Environment.getExternalStoragePublicDirectory(
                    Environment.DIRECTORY_DOWNLOADS), DIR_NAME);
            if (!dir.exists() && !dir.mkdirs()) {
                dir = new File(ctx.getExternalFilesDir(null), DIR_NAME);
                dir.mkdirs();
            }
            String name = filename;
            File f = new File(dir, name);
            int i = 1;
            while (f.exists()) {
                name = filename.substring(0, filename.length() - 4) + "(" + i + ").zip";
                f = new File(dir, name);
                i++;
            }
            Out out = new Out();
            out.stream = new FileOutputStream(f);
            out.file = f;
            out.uri = FileProviderLite.uriFor(f).toString();
            out.filename = name;
            return out;
        } catch (Throwable t) {
            return null;
        }
    }

    private static void cleanup(Context ctx, Out out) {
        try {
            if (out == null) return;
            try {
                if (out.stream != null) out.stream.close();
            } catch (Exception ignored) {
            }
            if (out.pendingUri != null) ctx.getContentResolver().delete(out.pendingUri, null, null);
            if (out.file != null) out.file.delete();
        } catch (Exception ignored) {
        }
    }

    public static void run(Context ctx, Repo r, String prefix, Cb cb) {
        cb.onStage("读取仓库信息…");
        JSONObject m = meta(ctx, r);
        String defaultBranch = null;
        if (m != null) {
            defaultBranch = m.optString("default_branch", null);
        }

        Set<String> branches = new LinkedHashSet<String>();
        if (r.branch != null && r.branch.length() > 0) branches.add(r.branch);
        if (defaultBranch != null && defaultBranch.length() > 0) {
            branches.add(defaultBranch);
        } else {
            String hb = htmlBranch(ctx, r, prefix);
            if (hb != null && hb.length() > 0) branches.add(hb);
        }
        branches.add("main");
        branches.add("master");

        String lastErr = "未知错误";
        for (String b : branches) {
            String url = archiveUrl(prefix, r.owner, r.name, b);
            cb.onStage("尝试分支 " + b + " …");
            HttpURLConnection conn = null;
            Out out = null;
            try {
                conn = Net.open(url, Net.proxy(ctx), 15000);
                conn.setRequestProperty("Accept-Encoding", "identity");
                int code = conn.getResponseCode();
                if (code != 200) {
                    lastErr = "HTTP " + code;
                    conn.disconnect();
                    continue;
                }
                long total = conn.getContentLength();
                InputStream in = conn.getInputStream();

                byte[] head = new byte[4];
                int got = 0;
                while (got < 4) {
                    int n = in.read(head, got, 4 - got);
                    if (n <= 0) break;
                    got += n;
                }
                if (got < 4 || head[0] != 'P' || head[1] != 'K') {
                    in.close();
                    conn.disconnect();
                    lastErr = "镜像返回的内容不是 zip";
                    continue;
                }

                String filename = r.name + "-" + b + ".zip";
                out = openOut(ctx, filename);
                if (out == null) {
                    in.close();
                    conn.disconnect();
                    cb.onError("无法写入文件，请检查存储权限");
                    return;
                }

                OutputStream os = out.stream;
                os.write(head, 0, got);
                long done = got;
                byte[] buf = new byte[64 * 1024];
                int n;
                long lastPost = 0;
                while ((n = in.read(buf)) > 0) {
                    os.write(buf, 0, n);
                    done += n;
                    long now = System.currentTimeMillis();
                    if (now - lastPost > 120) {
                        lastPost = now;
                        cb.onProgress(done, total);
                    }
                }
                os.flush();
                os.close();
                out.stream = null;
                in.close();
                conn.disconnect();
                cb.onProgress(done, total > 0 ? total : done);
                cb.onDone(out.uri, out.filename, done, b);
                return;
            } catch (Exception e) {
                lastErr = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                if (conn != null) conn.disconnect();
                cleanup(ctx, out);
            }
        }
        cb.onError(lastErr);
    }
}
