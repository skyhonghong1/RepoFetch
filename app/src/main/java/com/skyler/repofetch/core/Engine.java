package com.skyler.repofetch.core;

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.SocketTimeoutException;
import java.net.URL;
import java.net.UnknownHostException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicReference;

/** 一次 run() = 一轮下载（首次 + 最多 3 次自动重试）。永远不换源。 */
public final class Engine {
    public static final int MAX_RETRY = 3;
    private static final long SEGMENT_MIN = 1024 * 1024;
    private static final int BLOCK_RECONNECTS = 2;

    /** 可调参数；默认值用于正式版本，测试会调小。 */
    public static final class Tuning {
        public int connections = Task.DEFAULT_CONNECTIONS;
        /** 分裂后每块至少这么大。 */
        public long minSplit = 128 * 1024;
        /** 连接建立这么久之后才评判快慢。 */
        public long slowAfterMillis = 6000;
        public long tickMillis = 600;
    }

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
    private final Tuning tuning;
    private volatile boolean cancelled;
    private final Set<HttpURLConnection> open = Collections.synchronizedSet(new HashSet<>());

    public Engine(Task task, Part part, Host host, String userAgent, long retryDelay) {
        this(task, part, host, userAgent, retryDelay, new Tuning());
    }

    public Engine(Task task, Part part, Host host, String userAgent, long retryDelay, Tuning tuning) {
        this.tuning = tuning;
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
                done(c);
                if (next == null) throw new Fail("重定向缺少目标地址");
                url = new URL(u, next).toString();
                continue;
            }
            return c;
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
        boolean resume = havePart && task.downloaded > 0 && total > 0 && total == task.total && covers(task.blocks, total);
        if (resume && sourceHost.equals(task.sourceHost))
            resume = etag.equals(task.etag) && modified.equals(task.lastModified);
        if (resume && !ranged) {
            if (task.ranged) throw new Fail("服务器不再支持断点续传；可换回原镜像，或删除任务后重新下载");
            resume = false;
        }
        if (name != null && !resume) task.fileName = FileNames.sanitize(name);
        if (!resume) {
            part.create(task);
            task.blocks = plan(total, ranged);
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

    private Task.Block[] plan(long total, boolean ranged) {
        int n = 1;
        if (ranged && total >= SEGMENT_MIN)
            n = (int) Math.max(1, Math.min(tuning.connections, total / tuning.minSplit));
        Task.Block[] list = new Task.Block[n];
        for (int i = 0; i < n; i++) {
            long start = total > 0 ? total / n * i : 0;
            long end = total < 0 ? -1 : i == n - 1 ? total - 1 : total / n * (i + 1) - 1;
            list[i] = new Task.Block(start, end, 0);
        }
        return list;
    }

    /** 分块必须无缝覆盖整个文件，否则从头下载。 */
    private static boolean covers(Task.Block[] list, long total) {
        Task.Block[] sorted = list.clone();
        Arrays.sort(sorted, (a, b) -> Long.compare(a.start, b.start));
        long next = 0;
        for (Task.Block b : sorted) {
            if (b.start != next || b.end < b.start || b.done < 0 || b.done > b.end - b.start + 1) return false;
            next = b.end + 1;
        }
        return next == total;
    }

    /** 一条连接正在处理的分块。字段由 lock 或 volatile 保护。 */
    private static final class Worker {
        Task.Block block;
        /** 已从网络取走、准备写盘的字节数（>= block.done）。 */
        long claimed;
        volatile HttpURLConnection connection;
        volatile boolean reconnect;
        volatile long received, since;
        long lastReceived;
        double speed = -1;
        Thread thread;
    }

    /** 服务器拒绝了这条连接（限流）。 */
    private static final class Throttled extends IOException {
        final int code;
        Throttled(int code) { this.code = code; }
    }

    private final Object lock = new Object();

    private final class Pool {
        final String url;
        final boolean ranged;
        final AtomicReference<Exception> failure = new AtomicReference<>();
        final List<Worker> workers = new ArrayList<>();
        final Set<Task.Block> busy = new HashSet<>();
        final Map<Task.Block, Integer> reconnects = new HashMap<>();
        int limit;
        /** 最近一次多连接时的中位速度，尾段只剩一两条连接时仍以它为参照。 */
        double typical;

        Pool(String url, boolean ranged) {
            this.url = url;
            this.ranged = ranged;
            this.limit = ranged ? tuning.connections : 1;
        }

        boolean stopping() { return cancelled || failure.get() != null; }

        /** 调用方持有 lock。先领空闲分块，没有就把剩余最多的分块对半分。 */
        Task.Block next() {
            for (Task.Block b : task.blocks) if (!busy.contains(b) && !b.finished()) return b;
            if (!ranged || task.total <= 0) return null;
            Worker victim = null;
            long most = 0;
            for (Worker w : workers) {
                if (w.block == null) continue;
                long left = w.block.end - (w.block.start + w.claimed) + 1;
                if (left > most) {
                    most = left;
                    victim = w;
                }
            }
            if (victim == null || most < tuning.minSplit * 2) return null;
            Task.Block old = victim.block;
            long middle = old.start + victim.claimed + most / 2;
            Task.Block fresh = new Task.Block(middle, old.end, 0);
            synchronized (task) { // 与 saveBlocks 互斥，避免存下有缺口的快照
                old.end = middle - 1;
                Task.Block[] list = Arrays.copyOf(task.blocks, task.blocks.length + 1);
                list[list.length - 1] = fresh;
                task.blocks = list;
            }
            return fresh;
        }

        /** 补足连接数。 */
        void fill() {
            synchronized (lock) {
                while (!stopping() && workers.size() < limit) {
                    Task.Block b = next();
                    if (b == null) return;
                    Worker w = new Worker();
                    take(w, b);
                    workers.add(w);
                    w.thread = new Thread(() -> work(w), "download-block");
                    w.thread.start();
                }
            }
        }

        private void take(Worker w, Task.Block b) {
            busy.add(b);
            w.block = b;
            w.claimed = b.done;
        }

        private void work(Worker w) {
            try {
                while (!stopping()) {
                    try {
                        fetch(this, w);
                    } catch (Throttled e) {
                        synchronized (lock) {
                            // 还有别的连接在工作就降低并发，否则按失败处理
                            if (workers.size() > 1) {
                                busy.remove(w.block);
                                w.block = null;
                                workers.remove(w); // 立即移出，同时被拒的连接才能逐个累减
                                limit = workers.size();
                                return;
                            }
                        }
                        throw new Fail(httpError(e.code));
                    } catch (Fail e) {
                        throw e;
                    } catch (IOException e) {
                        if (stopping()) return;
                        if (!w.reconnect) {
                            synchronized (lock) {
                                int used = reconnects.containsKey(w.block) ? reconnects.get(w.block) : 0;
                                if (!ranged || used >= BLOCK_RECONNECTS || workers.size() < 2) throw e;
                                reconnects.put(w.block, used + 1);
                            }
                        }
                    }
                    synchronized (lock) {
                        w.claimed = w.block.done;
                        if (w.reconnect || !w.block.finished()) {
                            w.reconnect = false;
                            continue; // 同一分块从当前位置重连
                        }
                        busy.remove(w.block);
                        w.block = null;
                        Task.Block b = workers.size() <= limit ? next() : null;
                        if (b == null) return;
                        take(w, b);
                    }
                }
            } catch (Exception e) {
                if (!cancelled) failure.compareAndSet(null, e);
            } finally {
                synchronized (lock) {
                    if (w.block != null) busy.remove(w.block);
                    w.block = null;
                    workers.remove(w);
                }
            }
        }

        /** 找出明显拖后腿的连接，让它在同一线路上重新连接。 */
        void dropSlow(long now, long elapsed) {
            synchronized (lock) {
                List<Double> speeds = new ArrayList<>();
                for (Worker w : workers) {
                    long got = w.received;
                    double sample = (got - w.lastReceived) * 1000.0 / Math.max(1, elapsed);
                    w.speed = w.speed < 0 ? sample : w.speed * 0.6 + sample * 0.4;
                    w.lastReceived = got;
                    speeds.add(w.speed);
                }
                if (!ranged) return;
                if (speeds.size() >= 3) {
                    Collections.sort(speeds);
                    typical = speeds.get(speeds.size() / 2);
                }
                if (typical <= 0) return;
                for (Worker w : workers) {
                    HttpURLConnection c = w.connection;
                    if (c == null || w.block == null || w.reconnect || now - w.since < tuning.slowAfterMillis) continue;
                    long left = w.block.end - (w.block.start + w.claimed) + 1;
                    if (left >= tuning.minSplit && w.speed < typical / 4) {
                        w.reconnect = true;
                        new Thread(c::disconnect, "reconnect").start();
                        return; // 每次只重连一条
                    }
                }
            }
        }
    }

    private void transfer(String url, boolean ranged) throws IOException {
        Pool pool = new Pool(url, ranged);
        pool.fill();
        long lastBytes = task.downloaded, lastTime = System.currentTimeMillis();
        while (true) {
            Thread first;
            synchronized (lock) {
                if (pool.workers.isEmpty()) {
                    pool.fill();
                    if (pool.workers.isEmpty()) break;
                }
                first = pool.workers.get(0).thread;
                task.connections = pool.workers.size();
            }
            try { first.join(Math.min(100, tuning.tickMillis)); }
            catch (InterruptedException e) { Thread.currentThread().interrupt(); }
            if (pool.stopping()) disconnectAll();
            long now = System.currentTimeMillis();
            if (now - lastTime >= tuning.tickMillis) {
                pool.dropSlow(now, now - lastTime);
                pool.fill();
                task.sumProgress();
                task.speed = Math.max(0, (task.downloaded - lastBytes) * 1000 / (now - lastTime));
                lastBytes = task.downloaded;
                lastTime = now;
                host.changed(task);
            }
        }
        task.connections = 0;
        task.sumProgress();
        task.speed = 0;
        host.changed(task);
        Exception e = pool.failure.get();
        if (e != null && !cancelled) {
            if (e instanceof IOException) throw (IOException) e;
            throw new IOException(e);
        }
    }

    private void fetch(Pool pool, Worker w) throws IOException {
        Task.Block block = w.block;
        long total = task.total;
        long from, end;
        synchronized (lock) {
            from = block.start + block.done;
            w.claimed = block.done;
            end = block.end;
        }
        if (block.finished()) return;
        boolean whole = from == 0 && end == total - 1;
        String range = pool.ranged && !whole ? "bytes=" + from + "-" + end : null;
        HttpURLConnection c = connect(pool.url, range);
        try {
            w.since = System.currentTimeMillis();
            w.connection = c;
            int code = c.getResponseCode();
            if (code == 429 || code == 503 || code == 403) throw new Throttled(code);
            if (range != null) {
                if (code != 206) throw new Fail(code >= 400 ? httpError(code) : "服务器未按请求范围返回数据");
                if (!header(c, "Content-Range").equals("bytes " + from + "-" + end + "/" + total))
                    throw new Fail("服务器返回的范围与请求不一致");
            } else if (code != 200) {
                throw new Fail(httpError(code));
            }
            byte[] buf = new byte[64 * 1024];
            try (InputStream in = c.getInputStream()) {
                while (!pool.stopping() && !w.reconnect) {
                    int r = in.read(buf);
                    if (r < 0) break;
                    int take;
                    long position;
                    synchronized (lock) {
                        position = block.start + w.claimed;
                        // block.end 可能已被别的连接分走后半段
                        take = block.end < 0 ? r : (int) Math.max(0, Math.min(r, block.end - position + 1));
                        w.claimed += take;
                    }
                    if (take > 0) {
                        part.write(position, buf, take);
                        block.done += take; // 一个分块同一时刻只有一条连接
                        w.received += take;
                    }
                    if (take < r || block.finished()) break;
                }
            }
            if (total >= 0 && !block.finished() && !pool.stopping() && !w.reconnect)
                throw new Fail("连接中断，数据不完整");
        } finally {
            w.connection = null;
            done(c);
        }
    }
}
