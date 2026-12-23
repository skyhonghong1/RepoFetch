package com.skyler.repofetch;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.provider.DocumentsContract;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * 下载任务管理器：
 * - 多个未完成任务可同时下载，每个任务独立 8 线程分段（不满足条件时单线程）
 * - 暂停/继续/失败重试；继续和重试都按持久化的分段进度从 .part 续传
 * - 一次下载失败后最多自动重试 3 次；3 次仍失败才进入失败态，等待用户手动点重试
 * - 镜像失败不回退直连、不自动换源
 * - 临时文件缺失/被删/移动或远端内容变化时从头重新下载
 * - 未完成任务数量不设上限，全部持久化保存
 */
public class DownloadManager {

    public static final String RUNNING = "running";
    public static final String PAUSED = "paused";
    public static final String FAILED = "failed";

    private static final long SEGMENT_MIN = 1024L * 1024L;
    private static final int SEGMENTS = 8;
    public static final int MAX_AUTO_RETRIES = 3;
    private static final long AUTO_RETRY_DELAY_MS = 1200L;

    public interface Listener {
        void onTasksChanged();

        void onTaskMessage(String msg);
    }

    public static class Task {
        public String id = "";
        public String url = "";
        public String owner = "";
        public String repo = "";
        public String branch = "";
        public String fileName = "";
        public String treeUri = "";
        public String dirName = "";
        public String partUri = "";
        public volatile String status = PAUSED;
        public volatile String error = "";
        /** 当前这轮下载已经用掉的自动重试次数（0..MAX_AUTO_RETRIES）。 */
        public volatile int autoRetries = 0;
        /** 已失败，正在等待下一次自动重试的短暂倒计时。 */
        public volatile boolean retryPending = false;
        public volatile long total = -1;
        public volatile long done = 0;
        public volatile long createdAt = 0;
        public volatile String etag = "";
        public volatile String lastModified = "";
        public volatile String sourceHost = "";
        public volatile boolean rangeSupported = false;
        public volatile boolean segmented = false;
        public volatile int threadCount = 1;
        public long[] segStart = new long[SEGMENTS];
        public long[] segEnd = new long[SEGMENTS];
        public long[] segDone = new long[SEGMENTS];

        public volatile int generation = 0;
        public transient volatile long lastCheckpointAt = 0;

        public Task() {
            for (int i = 0; i < SEGMENTS; i++) {
                segStart[i] = -1;
                segEnd[i] = -1;
                segDone[i] = -1;
            }
            segStart[0] = 0;
            segDone[0] = 0;
        }

        public void addProgress(int index, long bytes) {
            synchronized (this) {
                if (index >= 0 && index < SEGMENTS && segDone[index] >= 0) {
                    segDone[index] += bytes;
                }
                done += bytes;
            }
        }
    }

    private static class ProbeInfo {
        long total = -1;
        boolean rangeSupported = false;
        String etag = "";
        String lastModified = "";
        String fileNameFromServer = "";
    }

    private static class PartHandle {
        final ParcelFileDescriptor pfd;
        final FileOutputStream fos;
        final FileChannel ch;

        PartHandle(ParcelFileDescriptor pfd, FileOutputStream fos, FileChannel ch) {
            this.pfd = pfd;
            this.fos = fos;
            this.ch = ch;
        }

        void close() {
            try {
                ch.close();
            } catch (Exception ignored) {
            }
            try {
                fos.close();
            } catch (Exception ignored) {
            }
            try {
                pfd.close();
            } catch (Exception ignored) {
            }
        }
    }

    private static class StopException extends Exception {
        StopException() {
            super("stopped");
        }
    }

    private class Runtime {
        final String taskId;
        final int gen;
        final Proxy proxy;
        final AtomicBoolean stop = new AtomicBoolean(false);
        final AtomicReference<String> error = new AtomicReference<String>();
        final List<Thread> threads = Collections.synchronizedList(new ArrayList<Thread>());
        final List<HttpURLConnection> conns = Collections.synchronizedList(new ArrayList<HttpURLConnection>());

        Runtime(String taskId, int gen, Proxy proxy) {
            this.taskId = taskId;
            this.gen = gen;
            this.proxy = proxy;
        }

        boolean shouldStop() {
            return stop.get();
        }

        void register(HttpURLConnection c) throws Exception {
            synchronized (conns) {
                if (stop.get()) {
                    try {
                        c.disconnect();
                    } catch (Exception ignored) {
                    }
                    throw new StopException();
                }
                conns.add(c);
            }
        }

        void closeConn(HttpURLConnection c) {
            if (c == null) return;
            synchronized (conns) {
                conns.remove(c);
            }
            try {
                c.disconnect();
            } catch (Exception ignored) {
            }
        }

        void stopNow() {
            stop.set(true);
            List<HttpURLConnection> copy;
            synchronized (conns) {
                copy = new ArrayList<HttpURLConnection>(conns);
            }
            for (HttpURLConnection c : copy) {
                try {
                    c.disconnect();
                } catch (Exception ignored) {
                }
            }
        }

        void fail(String msg) {
            error.compareAndSet(null, msg == null || msg.length() == 0 ? "下载失败" : msg);
            stopNow();
        }

        void fail(Throwable e) {
            fail(msgOf(e));
        }

        /** 打开下载请求，手动跟随重定向，确保 Range 头在重定向后仍然保留。 */
        HttpURLConnection openGet(String url, String range) throws Exception {
            String cur = url;
            for (int i = 0; i < 8; i++) {
                HttpURLConnection c = Net.open(cur, proxy, 30000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("Accept-Encoding", "identity");
                if (range != null && range.length() > 0) c.setRequestProperty("Range", range);
                register(c);
                int code;
                try {
                    code = c.getResponseCode();
                } catch (Exception e) {
                    closeConn(c);
                    throw e;
                }
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = c.getHeaderField("Location");
                    closeConn(c);
                    if (loc == null || loc.length() == 0) throw new IOException("HTTP " + code + "（缺少跳转地址）");
                    cur = new URL(new URL(cur), loc).toString();
                    if (stop.get()) throw new StopException();
                    continue;
                }
                return c;
            }
            throw new IOException("重定向次数过多");
        }

        void launch(Runnable r, String name) {
            Thread th = new Thread(r, name);
            th.setDaemon(true);
            threads.add(th);
            th.start();
        }

        void awaitAll() {
            List<Thread> copy;
            synchronized (threads) {
                copy = new ArrayList<Thread>(threads);
            }
            for (Thread th : copy) {
                while (th.isAlive()) {
                    try {
                        th.join();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        return;
                    }
                }
            }
        }
    }

    private static DownloadManager instance;

    private final Context app;
    private final Object lock = new Object();
    private final List<Task> tasks = new ArrayList<Task>();
    private final Map<String, Runtime> runtimes = new HashMap<String, Runtime>();
    private final List<Listener> listeners = new CopyOnWriteArrayList<Listener>();
    private final ExecutorService launcher = Executors.newCachedThreadPool();
    private final Handler main = new Handler(Looper.getMainLooper());

    private DownloadManager(Context c) {
        app = c.getApplicationContext();
        List<Task> loaded = TaskStore.load(app);
        tasks.addAll(loaded);
        saveAll();
    }

    public static synchronized DownloadManager get(Context c) {
        if (instance == null) instance = new DownloadManager(c);
        return instance;
    }

    public void addListener(Listener l) {
        if (l != null && !listeners.contains(l)) listeners.add(l);
    }

    public void removeListener(Listener l) {
        listeners.remove(l);
    }

    public List<Task> getTasks() {
        synchronized (lock) {
            return new ArrayList<Task>(tasks);
        }
    }

    private Task findLocked(String id) {
        for (Task t : tasks) {
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    private void notifyChanged() {
        main.post(new Runnable() {
            public void run() {
                for (Listener l : listeners) l.onTasksChanged();
            }
        });
    }

    private void notifyMessage(final String msg) {
        main.post(new Runnable() {
            public void run() {
                for (Listener l : listeners) l.onTaskMessage(msg);
            }
        });
    }

    private void saveAll() {
        // 锁内快照并写入，避免不同线程的旧快照后落盘覆盖新状态
        synchronized (lock) {
            TaskStore.save(app, tasks);
        }
    }

    /** 新发起一个下载任务；不限制同时进行的任务数。 */
    public String start(LinkTarget target, MirrorStore.Mirror mirror, String treeUri) {
        if (target == null || target.assetUrl == null || target.assetUrl.length() == 0) return null;
        Task t = new Task();
        t.id = UUID.randomUUID().toString();
        t.url = target.assetUrl;
        t.owner = target.owner == null ? "" : target.owner;
        t.repo = target.repo == null ? "" : target.repo;
        t.branch = target.branch == null ? "" : target.branch;
        t.fileName = target.fileName == null || target.fileName.length() == 0
                ? "release-asset.bin" : target.fileName;
        t.treeUri = treeUri == null ? "" : treeUri;
        if (t.treeUri.equals(Prefs.dirUri(app))) t.dirName = Prefs.dirName(app);
        else t.dirName = Util.dirName(Uri.parse(t.treeUri));
        t.status = PAUSED;
        t.createdAt = System.currentTimeMillis();
        synchronized (lock) {
            tasks.add(0, t);
        }
        saveAll();
        notifyChanged();
        resumeInternal(t.id, mirror);
        return t.id;
    }

    public void pause(String id) {
        Runtime rt;
        boolean changed = false;
        synchronized (lock) {
            Task t = findLocked(id);
            if (t == null || !RUNNING.equals(t.status)) return;
            t.generation++;
            t.status = PAUSED;
            t.error = "";
            t.retryPending = false;
            rt = runtimes.get(id);
            changed = true;
        }
        if (rt != null) rt.stopNow();
        if (changed) {
            saveAll();
            notifyChanged();
        }
    }

    public void resume(String id, MirrorStore.Mirror mirror) {
        resumeInternal(id, mirror);
    }

    public void retry(String id, MirrorStore.Mirror mirror) {
        resumeInternal(id, mirror);
    }

    private void resumeInternal(final String id, final MirrorStore.Mirror mirror) {
        final int myGen;
        final Runtime old;
        boolean changed = false;
        synchronized (lock) {
            final Task t = findLocked(id);
            if (t == null || RUNNING.equals(t.status)) return;
            t.status = RUNNING;
            t.error = "";
            t.autoRetries = 0;
            t.retryPending = false;
            t.generation++;
            myGen = t.generation;
            old = runtimes.get(id);
            changed = true;
        }
        if (!changed) return;
        saveAll();
        notifyChanged();

        launcher.execute(new Runnable() {
            public void run() {
                if (old != null) old.awaitAll();
                synchronized (lock) {
                    Task tt = findLocked(id);
                    if (tt == null || tt.generation != myGen || !RUNNING.equals(tt.status)) return;
                }
                runTask(id, myGen, mirror);
            }
        });
    }

    /** 删除任务；deletePart=true 时同时删除未完成的 .part 文件。 */
    public void remove(final String id, final boolean deletePart) {
        final Task t;
        Runtime rt = null;
        String part = "";
        synchronized (lock) {
            t = findLocked(id);
            if (t == null) return;
            tasks.remove(t);
            t.generation++;
            rt = runtimes.get(id);
            part = t.partUri == null ? "" : t.partUri;
        }
        if (rt != null) rt.stopNow();
        saveAll();
        notifyChanged();
        if (deletePart && part.length() > 0) {
            final String p = part;
            launcher.execute(new Runnable() {
                public void run() {
                    boolean ok = false;
                    try {
                        ok = DocumentsContract.deleteDocument(app.getContentResolver(), Uri.parse(p));
                    } catch (Exception ignored) {
                    }
                    if (!ok) notifyMessage("未完成文件删除失败，可到文件夹里手动删除");
                }
            });
        }
    }

    private boolean isCurrent(Task t, int gen) {
        synchronized (lock) {
            return tasks.contains(t) && t.generation == gen && RUNNING.equals(t.status);
        }
    }

    private void runTask(String id, int gen, MirrorStore.Mirror mirror) {
        final Task t;
        synchronized (lock) {
            t = findLocked(id);
            if (t == null || t.generation != gen || !RUNNING.equals(t.status)) return;
        }
        final String downloadUrl = MirrorStore.apply(mirror, t.url);
        // HTTP 代理只绑定直连：选中「直连 GitHub」或签名直链时走代理；任何镜像前缀源都不走代理。
        final boolean direct = mirror == null || mirror.isDirect() || downloadUrl.equals(t.url);
        final Runtime rt = new Runtime(id, gen, direct ? Net.proxy(app) : Proxy.NO_PROXY);
        synchronized (lock) {
            if (t.generation != gen || !RUNNING.equals(t.status)) return;
            runtimes.put(id, rt);
        }
        PartHandle handle = null;
        try {
            ProbeInfo p = probe(t, rt, downloadUrl);
            if (rt.shouldStop() || !isCurrent(t, gen)) return;

            boolean existing = t.partUri != null && t.partUri.length() > 0 && canOpenRw(t.partUri);
            String srcHost = Uri.parse(downloadUrl).getHost();
            if (srcHost == null) srcHost = "";
            // 同一来源校验 ETag/Last-Modified 防止远端换文件；换镜像重试只比大小，继续用未下完的内容
            boolean same = existing && p.total > 0
                    && (!srcHost.equals(t.sourceHost) || validatorsMatch(t, p));
            boolean canSegment = p.total >= SEGMENT_MIN && p.rangeSupported;
            boolean keep = false;
            if (same && p.rangeSupported && t.done > 0) {
                if (t.segmented && canSegment && validSegments(t, p.total)) keep = true;
                else if (!t.segmented && t.segEnd[0] == p.total - 1
                        && t.segStart[0] == 0 && t.segDone[0] >= 0
                        && t.segDone[0] <= p.total && t.segDone[0] == t.done) keep = true;
            }

            synchronized (t) {
                t.total = p.total;
                t.etag = p.etag == null ? "" : p.etag;
                t.lastModified = p.lastModified == null ? "" : p.lastModified;
                t.sourceHost = srcHost;
                t.rangeSupported = p.rangeSupported;
                if ((t.fileName.length() == 0 || "release-asset.bin".equals(t.fileName))
                        && p.fileNameFromServer.length() > 0) {
                    t.fileName = p.fileNameFromServer;
                }
            }
            if (keep) {
                synchronized (t) {
                    t.segmented = t.segmented && canSegment;
                    t.threadCount = t.segmented ? SEGMENTS : 1;
                    t.done = sumDone(t);
                }
            } else {
                initFreshSegments(t, p.total, canSegment);
            }

            if (!existing) {
                Uri doc = createPartDoc(t);
                if (doc == null) throw new IOException("无法在所选文件夹创建文件，请重新选择下载位置");
                synchronized (t) {
                    t.partUri = doc.toString();
                    t.done = 0;
                }
                initFreshSegments(t, p.total, canSegment);
            }

            t.lastCheckpointAt = 0;
            saveAll();
            notifyChanged();
            if (rt.shouldStop() || !isCurrent(t, gen)) return;

            handle = openPart(t.partUri);
            if (handle == null) {
                // .part 刚好被删除/移动：重新创建并按新文件从头开始
                Uri doc = createPartDoc(t);
                if (doc == null) throw new IOException("无法写入所选文件夹，请重新选择下载位置");
                synchronized (t) {
                    t.partUri = doc.toString();
                }
                initFreshSegments(t, p.total, canSegment);
                handle = openPart(t.partUri);
                if (handle == null) throw new IOException("无法写入所选文件夹，请重新选择下载位置");
                saveAll();
                notifyChanged();
            }
            if (!keep) {
                handle.ch.truncate(0);
            }

            final long doneBefore = sumDone(t);
            if (!(p.total > 0 && doneBefore >= p.total)) {
                final FileChannel ch = handle.ch;
                if (t.segmented) {
                    for (int i = 0; i < SEGMENTS; i++) {
                        final int idx = i;
                        rt.launch(new Runnable() {
                            public void run() {
                                downloadSegment(t, rt, downloadUrl, ch, idx);
                            }
                        }, "rf-" + t.id.substring(0, Math.min(8, t.id.length())) + "-seg" + i);
                    }
                } else {
                    rt.launch(new Runnable() {
                        public void run() {
                            downloadSingle(t, rt, downloadUrl, ch);
                        }
                    }, "rf-" + t.id.substring(0, Math.min(8, t.id.length())) + "-single");
                }
                rt.awaitAll();
            }

            if (rt.error.get() != null) {
                if (isCurrent(t, gen)) handleFailure(t, gen, mirror, rt.error.get());
                return;
            }
            if (rt.shouldStop() || !isCurrent(t, gen)) {
                saveAll();
                return;
            }

            long written = sumDone(t);
            if (t.total > 0) {
                if (written != t.total) {
                    throw new IOException("下载不完整（" + written + " / " + t.total + " 字节）");
                }
                long fsize = handle.ch.size();
                if (fsize < t.total) {
                    throw new IOException("文件写入不完整（" + fsize + " / " + t.total + " 字节）");
                }
                if (fsize > t.total) handle.ch.truncate(t.total);
            } else {
                synchronized (t) {
                    t.total = written;
                    t.segEnd[0] = written > 0 ? written - 1 : -1;
                }
            }
            handle.close();
            handle = null;
            finishTask(t, gen);
        } catch (Exception e) {
            if (!rt.shouldStop() && isCurrent(t, gen)) {
                handleFailure(t, gen, mirror, msgOf(e));
            }
        } finally {
            if (handle != null) handle.close();
            synchronized (lock) {
                if (runtimes.get(id) == rt) runtimes.remove(id);
            }
            saveAll();
        }
    }

    private void maybeCheckpoint(Task t) {
        long now = System.currentTimeMillis();
        if (now - t.lastCheckpointAt < 600) return;
        synchronized (t) {
            if (now - t.lastCheckpointAt < 600) return;
            t.lastCheckpointAt = now;
        }
        saveAll();
    }

    private void downloadSegment(Task t, Runtime rt, String url, FileChannel ch, int idx) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            long start;
            long end;
            long done;
            synchronized (t) {
                start = t.segStart[idx];
                end = t.segEnd[idx];
                done = t.segDone[idx];
            }
            if (start < 0 || end < start || done < 0) return;
            long segLen = end - start + 1;
            if (done >= segLen) return;
            long pos = start + done;
            conn = rt.openGet(url, "bytes=" + pos + "-" + end);
            if (rt.shouldStop()) return;
            int code = conn.getResponseCode();
            if (code != 206) {
                throw new IOException("当前镜像未按分段返回（HTTP " + code + "），无法继续分段续传");
            }
            String cr = conn.getHeaderField("Content-Range");
            if (cr == null || !cr.startsWith("bytes " + pos + "-")) {
                throw new IOException("服务器返回的分段范围不对");
            }
            in = conn.getInputStream();
            byte[] buf = new byte[64 * 1024];
            while (!rt.shouldStop()) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n == 0) continue;
                long remain = end + 1 - pos;
                if (remain <= 0) break;
                if (n > remain) n = (int) remain;
                writeAt(ch, buf, n, pos);
                pos += n;
                t.addProgress(idx, n);
                maybeCheckpoint(t);
                if (pos > end) break;
            }
            if (rt.shouldStop()) return;
            if (pos != end + 1) {
                throw new IOException("连接提前结束（分段 " + (idx + 1) + " 未下完）");
            }
        } catch (Exception e) {
            if (!rt.shouldStop()) rt.fail(e);
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            rt.closeConn(conn);
        }
    }

    private void downloadSingle(Task t, Runtime rt, String url, FileChannel ch) {
        HttpURLConnection conn = null;
        InputStream in = null;
        try {
            long pos;
            long total;
            boolean rangeOk;
            synchronized (t) {
                pos = t.segDone[0];
                total = t.total;
                rangeOk = t.rangeSupported;
            }
            if (pos < 0) pos = 0;
            String range = (rangeOk && pos > 0) ? ("bytes=" + pos + "-") : null;
            conn = rt.openGet(url, range);
            if (rt.shouldStop()) return;
            int code = conn.getResponseCode();
            if (range != null) {
                if (code != 206) {
                    throw new IOException("当前镜像没有按断点续传（HTTP " + code + "），请切回原镜像或删除未完成文件后重试");
                }
                String cr = conn.getHeaderField("Content-Range");
                if (cr == null || !cr.startsWith("bytes " + pos + "-")) {
                    throw new IOException("服务器返回的续传范围不对");
                }
            } else if (code != 200 && code != 206) {
                throw new IOException(friendlyHttp(code));
            }
            in = conn.getInputStream();
            byte[] buf = new byte[64 * 1024];
            while (!rt.shouldStop()) {
                int n = in.read(buf);
                if (n < 0) break;
                if (n == 0) continue;
                if (total > 0) {
                    long remain = total - pos;
                    if (remain <= 0) break;
                    if (n > remain) n = (int) remain;
                }
                writeAt(ch, buf, n, pos);
                pos += n;
                t.addProgress(0, n);
                maybeCheckpoint(t);
                if (total > 0 && pos >= total) break;
            }
            if (rt.shouldStop()) return;
            if (total > 0 && pos < total) {
                throw new IOException("连接提前结束（已下载 " + pos + " / " + total + " 字节）");
            }
        } catch (Exception e) {
            if (!rt.shouldStop()) rt.fail(e);
        } finally {
            try {
                if (in != null) in.close();
            } catch (Exception ignored) {
            }
            rt.closeConn(conn);
        }
    }

    private void writeAt(FileChannel ch, byte[] buf, int len, long pos) throws IOException {
        ByteBuffer bb = ByteBuffer.wrap(buf, 0, len);
        long p = pos;
        while (bb.hasRemaining()) {
            int w = ch.write(bb, p);
            if (w <= 0) throw new IOException("写入文件失败");
            p += w;
        }
    }

    private ProbeInfo probe(Task t, Runtime rt, String url) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = rt.openGet(url, "bytes=0-0");
            if (rt.shouldStop()) throw new StopException();
            int code = conn.getResponseCode();
            if (code != 200 && code != 206) throw new IOException(friendlyHttp(code));
            ProbeInfo p = new ProbeInfo();
            String ct = conn.getContentType();
            String lower = ct == null ? "" : ct.toLowerCase(Locale.US);
            String fn = t.fileName == null ? "" : t.fileName.toLowerCase(Locale.US);
            boolean isHtml = fn.endsWith(".html") || fn.endsWith(".htm");
            if (lower.startsWith("text/html") && !isHtml) {
                throw new IOException("服务器返回的是网页，不是文件（链接可能已失效或镜像不可用）");
            }
            String cr = conn.getHeaderField("Content-Range");
            long total = -1;
            if (cr != null) {
                int slash = cr.lastIndexOf('/');
                if (slash >= 0) {
                    String ts = cr.substring(slash + 1).trim();
                    if (!"*".equals(ts)) {
                        try {
                            total = Long.parseLong(ts);
                        } catch (Exception ignored) {
                        }
                    }
                }
            }
            if (code == 206) {
                p.rangeSupported = total > 0 && cr != null && cr.startsWith("bytes 0-0/");
            } else {
                total = conn.getContentLengthLong();
                p.rangeSupported = false;
            }
            if (total <= 0) total = conn.getContentLengthLong();
            p.total = total;
            p.etag = norm(conn.getHeaderField("ETag"));
            p.lastModified = nn(conn.getHeaderField("Last-Modified"));
            p.fileNameFromServer = Util.filenameFromDisposition(conn.getHeaderField("Content-Disposition"));
            return p;
        } finally {
            rt.closeConn(conn);
        }
    }

    private void initFreshSegments(Task t, long total, boolean canSegment) {
        synchronized (t) {
            for (int i = 0; i < SEGMENTS; i++) {
                t.segStart[i] = -1;
                t.segEnd[i] = -1;
                t.segDone[i] = -1;
            }
            t.total = total;
            t.done = 0;
            if (canSegment && total >= SEGMENT_MIN) {
                t.segmented = true;
                t.threadCount = SEGMENTS;
                for (int i = 0; i < SEGMENTS; i++) {
                    long s = total * i / SEGMENTS;
                    long e = total * (i + 1) / SEGMENTS - 1;
                    t.segStart[i] = s;
                    t.segEnd[i] = e;
                    t.segDone[i] = 0;
                }
            } else {
                t.segmented = false;
                t.threadCount = 1;
                t.segStart[0] = 0;
                t.segEnd[0] = total > 0 ? total - 1 : -1;
                t.segDone[0] = 0;
            }
        }
    }

    private boolean validSegments(Task t, long total) {
        synchronized (t) {
            if (!t.segmented) return false;
            long expectStart = 0;
            long sum = 0;
            for (int i = 0; i < SEGMENTS; i++) {
                long s = t.segStart[i];
                long e = t.segEnd[i];
                long d = t.segDone[i];
                if (s != expectStart || e < s || d < 0 || d > (e - s + 1)) return false;
                sum += d;
                expectStart = e + 1;
            }
            return expectStart == total && sum == t.done;
        }
    }

    private long sumDone(Task t) {
        synchronized (t) {
            long s = 0;
            for (int i = 0; i < SEGMENTS; i++) {
                if (t.segStart[i] >= 0 && t.segDone[i] > 0) s += t.segDone[i];
            }
            return s;
        }
    }

    private boolean validatorsMatch(Task t, ProbeInfo p) {
        if (t.total != p.total) return false;
        String a = norm(t.etag);
        String b = norm(p.etag);
        if (a.length() > 0 && b.length() > 0 && !a.equals(b)) return false;
        String l1 = nn(t.lastModified);
        String l2 = nn(p.lastModified);
        if (l1.length() > 0 && l2.length() > 0 && !l1.equals(l2)) return false;
        return true;
    }

    /**
     * 下载失败处理：保留 .part 与分段进度，最多自动重试 MAX_AUTO_RETRIES 次；
     * 只有自动重试用尽后才进入 FAILED，界面这时才显示手动「重试」。
     */
    private void handleFailure(final Task t, final int gen, final MirrorStore.Mirror mirror, String msg) {
        final String err = msg == null || msg.length() == 0 ? "下载失败" : msg;
        final int nextGen;
        final int retryNo;
        final boolean scheduled;
        synchronized (lock) {
            if (t.generation != gen || !RUNNING.equals(t.status) || !tasks.contains(t)) return;
            t.error = err;
            if (t.autoRetries < MAX_AUTO_RETRIES) {
                t.autoRetries++;
                retryNo = t.autoRetries;
                t.retryPending = true;
                t.generation++;
                nextGen = t.generation;
                scheduled = true;
            } else {
                t.retryPending = false;
                t.status = FAILED;
                retryNo = t.autoRetries;
                nextGen = t.generation;
                scheduled = false;
            }
        }
        saveAll();
        notifyChanged();
        if (scheduled) {
            notifyMessage("下载失败，正在自动重试（" + retryNo + "/" + MAX_AUTO_RETRIES + "）：" + t.fileName);
            main.postDelayed(new Runnable() {
                @Override
                public void run() {
                    synchronized (lock) {
                        Task tt = findLocked(t.id);
                        if (tt == null || tt.generation != nextGen || !RUNNING.equals(tt.status)) return;
                        tt.retryPending = false;
                        tt.error = "";
                    }
                    saveAll();
                    notifyChanged();
                    launcher.execute(new Runnable() {
                        @Override
                        public void run() {
                            runTask(t.id, nextGen, mirror);
                        }
                    });
                }
            }, AUTO_RETRY_DELAY_MS);
        } else {
            notifyMessage("下载失败（已自动重试 " + MAX_AUTO_RETRIES + " 次）：" + t.fileName + " · " + err);
        }
    }

    private void finishTask(Task t, int gen) throws Exception {
        String savedName;
        synchronized (lock) {
            if (t.generation != gen || !RUNNING.equals(t.status) || !tasks.contains(t)) return;
            String finalName = safeName(t.fileName);
            Uri fin = null;
            String err = null;
            try {
                fin = DocumentsContract.renameDocument(app.getContentResolver(),
                        Uri.parse(t.partUri), finalName);
            } catch (Exception e) {
                err = e.getMessage();
            }
            if (fin == null) {
                throw new IOException("无法改名为 " + finalName + "（目标文件夹可能已有同名文件）"
                        + (err == null || err.length() == 0 ? "" : "：" + err));
            }
            String actual = displayName(app.getContentResolver(), fin);
            if (actual == null || actual.length() == 0) actual = finalName;
            HistoryStore.Item it = new HistoryStore.Item();
            it.filename = actual;
            it.uri = fin.toString();
            it.dirUri = t.treeUri;
            it.mime = Util.mimeOf(actual);
            it.owner = t.owner == null ? "" : t.owner;
            it.repo = t.repo == null ? "" : t.repo;
            it.branch = t.branch == null ? "" : t.branch;
            it.size = t.total > 0 ? t.total : t.done;
            it.time = System.currentTimeMillis();
            HistoryStore.add(app, it);
            tasks.remove(t);
            t.generation++;
            savedName = actual;
        }
        saveAll();
        notifyChanged();
        notifyMessage("下载完成：" + savedName);
    }

    private PartHandle openPart(String uri) {
        ParcelFileDescriptor pfd = null;
        try {
            pfd = app.getContentResolver().openFileDescriptor(Uri.parse(uri), "rw");
            if (pfd == null) return null;
            FileOutputStream fos = new FileOutputStream(pfd.getFileDescriptor());
            FileChannel ch = fos.getChannel();
            return new PartHandle(pfd, fos, ch);
        } catch (Exception e) {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
            return null;
        }
    }

    private boolean canOpenRw(String uri) {
        ParcelFileDescriptor pfd = null;
        try {
            pfd = app.getContentResolver().openFileDescriptor(Uri.parse(uri), "rw");
            return pfd != null;
        } catch (Exception e) {
            return false;
        } finally {
            if (pfd != null) {
                try {
                    pfd.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private Uri createPartDoc(Task t) throws Exception {
        if (t.treeUri == null || t.treeUri.length() == 0) return null;
        Uri tree = Uri.parse(t.treeUri);
        String docId = DocumentsContract.getTreeDocumentId(tree);
        Uri parent = DocumentsContract.buildDocumentUriUsingTree(tree, docId);
        String partName = safeName(t.fileName) + ".part";
        Uri doc = DocumentsContract.createDocument(app.getContentResolver(), parent,
                "application/octet-stream", partName);
        if (doc == null) return null;
        return ensureExactName(app.getContentResolver(), doc, partName);
    }

    private static Uri ensureExactName(ContentResolver resolver, Uri doc, String expected) {
        String cur = displayName(resolver, doc);
        if (cur == null || cur.equals(expected)) return doc;
        try {
            Uri renamed = DocumentsContract.renameDocument(resolver, doc, expected);
            if (renamed != null) return renamed;
        } catch (Exception ignored) {
        }
        return doc;
    }

    private static String displayName(ContentResolver resolver, Uri doc) {
        Cursor c = null;
        try {
            c = resolver.query(doc, new String[]{DocumentsContract.Document.COLUMN_DISPLAY_NAME},
                    null, null, null);
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
        } finally {
            if (c != null) c.close();
        }
        return null;
    }

    private static String safeName(String name) {
        if (name == null || name.length() == 0) return "release-asset.bin";
        String n = name.replace('/', '_').replace('\\', '_').replace(':', '_')
                .replace("\n", "").replace("\r", "");
        while (n.startsWith(".") && n.length() > 1) n = n.substring(1);
        return n.trim().length() == 0 ? "release-asset.bin" : n.trim();
    }

    private static String norm(String s) {
        String r = nn(s).trim();
        if (r.length() >= 2 && r.startsWith("\"") && r.endsWith("\"")) {
            r = r.substring(1, r.length() - 1);
        }
        return r;
    }

    private static String nn(String s) {
        return s == null ? "" : s;
    }

    private static String friendlyHttp(int code) {
        if (code == 404) return "文件不存在或链接已失效（HTTP 404）";
        if (code == 403) return "无权限、链接已过期或被镜像站拒绝（HTTP 403）";
        if (code == 401) return "需要登录或无权限（HTTP 401）";
        if (code == 429) return "请求过于频繁（HTTP 429）";
        return "HTTP " + code;
    }

    private static String msgOf(Throwable e) {
        if (e == null) return "未知错误";
        String m = e.getMessage();
        return m == null || m.length() == 0 ? e.getClass().getSimpleName() : m;
    }
}