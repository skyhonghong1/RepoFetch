package com.skyler.repofetch.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.Collections;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** 一次 run() = 一轮下载（首次 + 最多 3 次自动重试）。永远不换源。 */
public final class Engine {
    public static final int MAX_RETRY = 3;
    private static final long SEGMENT_MIN = 1024 * 1024;

    /** .part 文件抽象。 */
    public interface Part {
        /** 打开已有的 .part；不存在或打不开返回 false。 */
        boolean open(Task t);
        /** 新建空的 .part（替换旧的）。 */
        void create(Task t) throws IOException;
        long length() throws IOException;
        void write(long position, byte[] buffer, int count) throws IOException;
        void truncate(long size) throws IOException;
        void close();
    }

    public interface Host {
        /** 返回当前应使用的代理；仅在直连时被调用。 */
        Proxy proxy();
        /** 状态/进度变化，需要持久化与刷新。 */
        void changed(Task t);
    }

    private final Task task;
    private final Part part;
    private final Host host;
    private final String userAgent;
    private final long retryDelay;
    private volatile boolean cancelled;
    private final Set<HttpURLConnection> open = Collections.synchronizedSet(new HashSet<>());

    public Engine(Task task, Part part, Host host, String userAgent, long retryDelay) {
        this.task = task; this.part = part; this.host = host;
        this.userAgent = userAgent; this.retryDelay = retryDelay;
    }

    public synchronized void cancel() {
        cancelled = true;
        // Android 上关闭 TLS 连接属于网络操作，不能放在主线程
        new Thread(this::disconnectAll, "cancel").start();
    }

    private void disconnectAll() {
        synchronized (open) { for (HttpURLConnection c : open) c.disconnect(); }
    }

    /** 取消后不再改状态，避免覆盖“已暂停”。 */
    private synchronized void state(int s) {
        if (!cancelled) task.state = s;
    }

    public boolean cancelled() { return cancelled; }

    /** @return true 表示文件已完整写入 .part；false 表示已取消或失败（看 task.state）。 */
    public boolean run() {
        task.retry = 0; task.error = "";
        while (!cancelled) {
            state(Task.RUNNING);
            host.changed(task);
            try {
                attempt();
                return !cancelled;
            } catch (Exception e) {
                if (cancelled) break;
                task.error = explain(e);
                task.speed = 0;
                if (task.retry >= MAX_RETRY) {
                    state(Task.FAILED);
                    host.changed(task);
                    return false;
                }
                task.retry++;
                state(Task.RETRYING);
                host.changed(task);
                long until = System.currentTimeMillis() + retryDelay;
                while (!cancelled && System.currentTimeMillis() < until) sleep(50);
            } finally {
                part.close();
            }
        }
        return false;
    }

    private static void sleep(long ms) {
        try { Thread.sleep(ms); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
    }

    public static final class Fail extends IOException {
        public Fail(String m) { super(m); }
    }

    public static String httpError(int code) {
        switch (code) {
            case 401: return "需要登录（HTTP 401）";
            case 403: return "无权限或镜像拒绝访问（HTTP 403）";
            case 404: return "文件不存在或链接已失效（HTTP 404）";
            case 429: return "请求过于频繁，请稍后再试（HTTP 429）";
            default: return (code >= 500 ? "服务器错误" : "请求失败") + "（HTTP " + code + "）";
        }
    }

    public static String explain(Throwable e) {
        if (e instanceof Fail) return e.getMessage();
        if (e instanceof UnknownHostException) return "无法解析服务器地址，请检查网络";
        if (e instanceof SocketTimeoutException) return "网络超时";
        if (e instanceof SecurityException) return "目录权限已失效，请重新选择下载位置";
        String m = String.valueOf(e.getMessage());
        if (m.contains("ENOSPC")) return "存储空间不足";
        return "网络或文件读写异常：" + m;
    }

    private HttpURLConnection connect(String url, String range) throws IOException {
        Proxy proxy = task.mirrorPrefix.isEmpty() || Mirror.isSigned(task.url) ? host.proxy() : Proxy.NO_PROXY;
        for (int hop = 0; hop < 8; hop++) {
            URL u = new URL(url);
            HttpURLConnection c = (HttpURLConnection) u.openConnection(proxy);
            boolean keep = false;
            try {
                open.add(c);
                if (cancelled) throw new Fail("已取消");
                c.setInstanceFollowRedirects(false);
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", userAgent);
                c.setRequestProperty("Accept-Encoding", "identity");
                if (range != null) c.setRequestProperty("Range", range);
                int code = c.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String next = c.getHeaderField("Location");
                    if (next == null) throw new Fail("重定向缺少目标地址");
                    url = new URL(u, next).toString();
                    continue;
                }
                keep = true;
                return c;
            } finally {
                // getResponseCode 抛异常、取消或重定向时都必须关闭连接，避免连接泄漏。
                if (!keep) done(c);
            }
        }
        throw new Fail("重定向次数过多");
    }

    private void done(HttpURLConnection c) { open.remove(c); c.disconnect(); }

    private static long number(String s) {
        try { return s == null ? -1 : Long.parseLong(s.trim()); } catch (NumberFormatException e) { return -1; }
    }

    private static String header(HttpURLConnection c, String k) {
        String v = c.getHeaderField(k);
        return v == null ? "" : v;
    }

    private void attempt() throws IOException {
        String url = task.mirror().apply(task.url);
        String sourceHost = new URL(url).getHost().toLowerCase(Locale.ROOT);
        HttpURLConnection c = connect(url, "bytes=0-0");
        long total;
        boolean ranged;
        String etag, modified, name;
        try {
            int code = c.getResponseCode();
            if (code != 200 && code != 206) throw new Fail(httpError(code));
            name = FileNames.fromDisposition(c.getHeaderField("Content-Disposition"));
            String file = (name != null ? name : task.fileName).toLowerCase(Locale.ROOT);
            if (header(c, "Content-Type").toLowerCase(Locale.ROOT).startsWith("text/html")
                    && !file.endsWith(".html") && !file.endsWith(".htm"))
                throw new Fail("服务器返回了网页而不是文件（链接失效或镜像异常）");
            String cr = header(c, "Content-Range");
            ranged = code == 206 && cr.startsWith("bytes 0-0/");
            if (code == 206 && !ranged) throw new Fail("服务器返回的范围错误");
            total = ranged ? number(cr.substring(10)) : number(c.getHeaderField("Content-Length"));
            etag = header(c, "ETag");
            modified = header(c, "Last-Modified");
        } finally {
            done(c);
        }

        boolean havePart = part.open(task);
        boolean basicResume = havePart && task.downloaded > 0 && total > 0 && total == task.total;
        if (basicResume && !ranged && task.ranged)
            throw new Fail("服务器不再支持断点续传；可换回原镜像，或删除任务后重新下载");
        boolean resume = basicResume && ranged && validProgress(task, total, ranged);
        if (resume) {
            try {
                if (part.length() < task.downloaded) resume = false;
            } catch (IOException e) {
                resume = false;
            }
        }
        if (resume && sourceHost.equals(task.sourceHost))
            resume = etag.equals(task.etag) && modified.equals(task.lastModified);
        if (name != null && !resume) task.fileName = FileNames.sanitize(name);
        if (!resume) {
            part.create(task);
            task.segDone = new long[ranged && total >= SEGMENT_MIN ? Task.PARTS : 1];
            task.downloaded = 0;
        }
        task.total = total;
        task.ranged = ranged;
        task.etag = etag;
        task.lastModified = modified;
        task.sourceHost = sourceHost;
        host.changed(task);

        transfer(url, ranged);
        if (cancelled) return;

        long len = part.length();
        if (total >= 0) {
            if (task.downloaded != total || len < total) throw new Fail("下载不完整，分段数据缺失");
            if (len > total) part.truncate(total);
        }
    }

    /** 校验持久化的分段进度，避免损坏/旧版不兼容的 segDone 造成越界写入或静默数据损坏。 */
    private static boolean validProgress(Task task, long total, boolean ranged) {
        long[] s = task.segDone;
        if (s == null || s.length == 0) return false;
        long sum = 0;
        if (s.length == 1) {
            if (s[0] < 0 || s[0] > total) return false;
            sum = s[0];
        } else if (s.length == Task.PARTS) {
            if (!ranged || !task.ranged || total < SEGMENT_MIN) return false;
            for (int i = 0; i < s.length; i++) {
                long len = task.segEnd(i) - task.segStart(i) + 1;
                if (s[i] < 0 || s[i] > len) return false;
                sum += s[i];
            }
        } else {
            return false;
        }
        return sum == task.downloaded;
    }

    private void transfer(String url, boolean ranged) throws IOException {
        final int n = task.segDone.length;
        final AtomicReference<Exception> failure = new AtomicReference<>();
        Thread[] threads = new Thread[n];
        for (int i = 0; i < n; i++) {
            final int index = i;
            threads[i] = new Thread(() -> {
                try {
                    segment(url, index, ranged, failure);
                } catch (Exception e) {
                    failure.compareAndSet(null, e);
                }
            }, "segment-" + i);
            threads[i].start();
        }
        long lastBytes = task.downloaded, lastTime = System.currentTimeMillis();
        boolean alive = true;
        while (alive) {
            alive = false;
            for (Thread t : threads) {
                try { t.join(100); } catch (InterruptedException e) { Thread.currentThread().interrupt(); }
                if (t.isAlive()) { alive = true; break; }
            }
            if (failure.get() != null || cancelled) {
                disconnectAll();
            }
            long now = System.currentTimeMillis();
            if (alive && now - lastTime >= 600) {
                task.sumProgress();
                task.speed = Math.max(0, (task.downloaded - lastBytes) * 1000 / (now - lastTime));
                lastBytes = task.downloaded;
                lastTime = now;
                host.changed(task);
            }
        }
        task.sumProgress();
        task.speed = 0;
        host.changed(task);
        Exception e = failure.get();
        if (e != null && !cancelled) {
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e);
        }
    }

    private void segment(String url, int i, boolean ranged, AtomicReference<Exception> failure) throws IOException {
        long total = task.total;
        long done = task.segDone[i];
        long start = total > 0 ? task.segStart(i) : 0;
        long end = total > 0 ? task.segEnd(i) : -1;
        if (total > 0 && done >= end - start + 1) return;
        long from = start + done;
        String range = ranged && (task.segDone.length > 1 || done > 0) ? "bytes=" + from + "-" + end : null;
        HttpURLConnection c = connect(url, range);
        try {
            int code = c.getResponseCode();
            if (range != null) {
                if (code != 206) throw new Fail(code >= 400 ? httpError(code) : "服务器未按请求范围返回数据");
                if (!header(c, "Content-Range").equals("bytes " + from + "-" + end + "/" + total))
                    throw new Fail("服务器返回的范围与请求不一致");
            } else if (code != 200) {
                throw new Fail(httpError(code));
            }
            long left = total >= 0 ? end - from + 1 : Long.MAX_VALUE;
            byte[] buf = new byte[64 * 1024];
            try (InputStream in = c.getInputStream()) {
                while (left > 0 && !cancelled && failure.get() == null) {
                    int r = in.read(buf, 0, (int) Math.min(buf.length, left));
                    if (r < 0) break;
                    part.write(start + task.segDone[i], buf, r);
                    task.segDone[i] += r; // 每个下标只有一个线程写
                    left -= r;
                }
            }
            if (total >= 0 && left > 0 && !cancelled && failure.get() == null) throw new Fail("连接中断，数据不完整");
        } finally {
            done(c);
        }
    }
}
