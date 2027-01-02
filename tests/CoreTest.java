import com.skyler.repofetch.core.*;
import com.sun.net.httpserver.HttpServer;
import java.io.*;
import java.net.*;
import java.util.*;
import java.util.concurrent.*;

/** 无第三方依赖的核心测试：javac 编译后直接运行。 */
public class CoreTest {
    static int passed, failed;
    static void check(boolean ok, String name) {
        if (ok) passed++; else { failed++; System.out.println("FAIL " + name); }
    }

    static final byte[] DATA = new byte[3 * 1024 * 1024 + 13];
    static volatile String mode = "ok";
    static volatile String etag = "\"v1\"";

    static final java.util.concurrent.atomic.AtomicInteger slowHits = new java.util.concurrent.atomic.AtomicInteger();
    static final java.util.concurrent.atomic.AtomicInteger active = new java.util.concurrent.atomic.AtomicInteger();

    static final java.util.concurrent.atomic.AtomicInteger rejected = new java.util.concurrent.atomic.AtomicInteger();

    static class Mem implements Engine.Part {
        byte[] b; int size;
        public boolean open(Task t) { return b != null; }
        public void create(Task t) { b = new byte[0]; size = 0; }
        public long length() { return size; }
        public synchronized void write(long p, byte[] src, int n) {
            int end = (int) p + n;
            if (end > b.length) b = Arrays.copyOf(b, Math.max(end, b.length * 2));
            System.arraycopy(src, 0, b, (int) p, n);
            size = Math.max(size, end);
        }
        public void truncate(long s) { size = (int) s; }
        public void close() {}
        boolean matches() { return size == DATA.length && Arrays.equals(Arrays.copyOf(b, size), DATA); }
    }

    static final List<String> states = new ArrayList<>();
    static final Engine.Host HOST = new Engine.Host() {
        public Proxy proxy() { return Proxy.NO_PROXY; }
        public synchronized void changed(Task t) { states.add(t.state + ":" + t.retry); }
    };

    static Task task(String base) {
        Task t = new Task(); t.id = "1"; t.url = base + "/redirect"; t.fileName = "a.apk"; return t;
    }

    static boolean run(Task t, Mem m) { return new Engine(t, m, HOST, "RepoFetch/test (Android)", 10).run(); }

    public static void main(String[] args) throws Exception {
        parser();
        new Random(1).nextBytes(DATA);
        HttpServer s = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        s.setExecutor(Executors.newCachedThreadPool());
        s.createContext("/redirect", x -> {
            x.getResponseHeaders().set("Location", "/file");
            x.sendResponseHeaders(302, -1); x.close();
        });
        s.createContext("/file", x -> {
            String range = x.getRequestHeaders().getFirst("Range");
            if (mode.equals("404")) { x.sendResponseHeaders(404, -1); x.close(); return; }
            if (mode.equals("html")) x.getResponseHeaders().set("Content-Type", "text/html");
            x.getResponseHeaders().set("ETag", etag);
            x.getResponseHeaders().set("Content-Disposition", "attachment; filename=real.apk");
            int from = 0, to = DATA.length - 1, code = 200;
            if (range != null && !mode.equals("norange")) {
                String[] p = range.substring(6).split("-");
                from = Integer.parseInt(p[0]); to = Integer.parseInt(p[1]); code = 206;
                x.getResponseHeaders().set("Content-Range", "bytes " + from + "-" + to + "/" + DATA.length);
            }
            boolean probe = to == 0;
            if (mode.equals("limit") && !probe) {
                if (active.incrementAndGet() > 4) { active.decrementAndGet(); rejected.incrementAndGet(); x.sendResponseHeaders(429, -1); x.close(); return; }
                try { Thread.sleep(40); } catch (InterruptedException ignored) {}
            }
            x.sendResponseHeaders(code, to - from + 1);
            int n = to - from + 1;
            if (mode.equals("cut") && n > 1) n /= 2;
            try {
                if (mode.equals("slowOne") && !probe && from > 0 && slowHits.getAndIncrement() == 0) {
                    for (int i = 0; i < n; i += 1024) {
                        x.getResponseBody().write(DATA, from + i, Math.min(1024, n - i));
                        x.getResponseBody().flush();
                        Thread.sleep(100);
                    }
                } else {
                    if (mode.equals("slowOne") && !probe)
                        for (int i = 0; i < n; i += 16384) {
                            x.getResponseBody().write(DATA, from + i, Math.min(16384, n - i));
                            x.getResponseBody().flush();
                            Thread.sleep(8);
                        }
                    else x.getResponseBody().write(DATA, from, n);
                }
                x.getResponseBody().flush();
            } catch (IOException | InterruptedException ignored) {}
            if (mode.equals("limit") && !probe) active.decrementAndGet();
            x.close();
        });
        s.start();
        String base = "http://127.0.0.1:" + s.getAddress().getPort();

        Task t = task(base); Mem m = new Mem();
        check(run(t, m) && m.matches() && t.blocks.length >= 24 && t.fileName.equals("real.apk"), "32 连接下载");

        mode = "norange"; t = task(base); m = new Mem();
        check(run(t, m) && m.matches() && t.blocks.length == 1, "单线程下载");

        mode = "404"; states.clear(); t = task(base); m = new Mem();
        check(!run(t, m) && t.state == Task.FAILED && t.retry == 3 && t.error.contains("404"), "重试 3 次后失败");

        mode = "html"; t = task(base); m = new Mem();
        check(!run(t, m) && m.b == null && t.error.contains("网页"), "HTML 错误页不生成文件");

        mode = "cut"; t = task(base); m = new Mem();
        check(!run(t, m) && t.downloaded > 0 && t.downloaded < DATA.length, "中断后保留进度");
        mode = "ok"; long kept = t.downloaded;
        check(run(t, m) && m.matches(), "从 " + kept + " 续传");

        mode = "cut"; t = task(base); m = new Mem(); run(t, m);
        mode = "norange";
        check(!run(t, m) && t.error.contains("续传"), "不再支持续传时报错");

        mode = "cut"; t = task(base); m = new Mem(); run(t, m);
        mode = "ok"; etag = "\"v2\""; Arrays.fill(m.b, (byte) 0);
        check(run(t, m) && m.matches(), "ETag 变化后从头下载");

        mode = "cut"; t = task(base); m = new Mem(); run(t, m);
        mode = "ok"; m.b = null;
        check(run(t, m) && m.matches(), ".part 丢失后重新下载");

        // 一条连接极慢：应触发分裂与重连，整体仍快速完成
        mode = "slowOne"; slowHits.set(0); t = task(base); m = new Mem();
        Engine.Tuning tune = new Engine.Tuning();
        tune.connections = 8; tune.minSplit = 32 * 1024; tune.slowAfterMillis = 300; tune.tickMillis = 100;
        long began = System.currentTimeMillis();
        check(new Engine(t, m, HOST, "t", 10, tune).run() && m.matches() && t.retry == 0, "慢连接场景内容正确");
        long took = System.currentTimeMillis() - began;
        check(t.blocks.length > 8 && took < 6000, "动态分块与重连 blocks=" + t.blocks.length + " ms=" + took);

        // 分块太小无法分裂时，只能靠重连摆脱慢连接（不重连需约 38 秒）
        slowHits.set(0); t = task(base); m = new Mem();
        tune.minSplit = 200 * 1024;
        began = System.currentTimeMillis();
        check(new Engine(t, m, HOST, "t", 10, tune).run() && m.matches() && t.blocks.length == 8, "慢连接重连内容正确");
        took = System.currentTimeMillis() - began;
        check(took < 8000, "慢连接重连 ms=" + took);

        // 服务器最多接受 4 条并发：应自动降并发而不是失败
        mode = "limit"; t = task(base); m = new Mem();
        rejected.set(0);
        check(run(t, m) && m.matches() && t.retry == 0, "限流时降并发 retry=" + t.retry + " " + t.error);
        check(rejected.get() <= 40, "被拒次数受控 " + rejected.get());

        // 分块进度保存、读回、续传
        mode = "cut"; etag = "\"v3\""; t = task(base); m = new Mem(); run(t, m);
        long[] saved = t.saveBlocks();
        t.loadBlocks(saved);
        mode = "ok";
        check(run(t, m) && m.matches(), "分块读回后续传");

        // 2.0.0 的 8 段进度可继续使用
        Task old = task(base); old.total = DATA.length; old.etag = etag; old.ranged = true; old.sourceHost = "127.0.0.1";
        long[] eight = new long[8]; eight[0] = 1000; eight[7] = 5000;
        old.loadEqualSegments(eight); old.sumProgress();
        m = new Mem(); m.b = DATA.clone(); m.size = DATA.length;
        check(run(old, m) && m.matches(), "旧版分段进度");

        s.stop(0);
        System.out.println("passed=" + passed + " failed=" + failed);
        System.exit(failed == 0 ? 0 : 1);
    }

    static void parser() {
        LinkParser.Result r = LinkParser.parse("看这个 https://www.github.com/a/b.git/releases/download/v1/rel/app.apk。");
        check(r.ok() && r.repo.equals("b") && r.tag.equals("v1/rel") && r.fileName.equals("app.apk"), "tag 带斜杠 + .git + 标点");
        check(r.url.equals("https://github.com/a/b/releases/download/v1/rel/app.apk"), "规范化 URL");
        r = LinkParser.parse("http://github.com/a/b/releases/latest/download/x.zip)");
        check(r.ok() && r.tag.equals("latest") && r.fileName.equals("x.zip"), "latest");
        r = LinkParser.parse("https://release-assets.githubusercontent.com/github-production-release-asset/1/2?sp=r&rscd=attachment%3B+filename%3Dmy.apk&sig=a%2Bb");
        check(r.ok() && r.signed && r.fileName.equals("my.apk"), "签名直链");
        check(LinkParser.parse("https://github.com/a/b/releases/tag/v1").reject == LinkParser.Reject.RELEASE_PAGE, "tag 页");
        for (String u : new String[]{"https://github.com/a/b", "https://github.com/a/b/blob/main/x", "https://github.com/a/b/raw/main/x",
                "https://raw.githubusercontent.com/a/b/main/x", "https://github.com/a/b/releases/download/v1/"})
            check(LinkParser.parse(u).reject == LinkParser.Reject.REPO_OR_SOURCE, u);
        check(LinkParser.parse("https://example.com/a.apk").reject == LinkParser.Reject.NOT_GITHUB, "非 GitHub");
        check(FileNames.sanitize("../a:b\\c\n.apk").equals("_a_b_c.apk"), "清洗");
        check(FileNames.sanitize("...").equals("release-asset.bin"), "空名");
        Mirror dao = new Mirror("", Mirror.DAOCLOUD_PREFIX, false);
        check(dao.apply("https://github.com/x").equals("https://files.m.daocloud.io/github.com/x"), "daocloud");
        check(Mirror.validate("https://shturl.cc/abc", Mirror.defaults()) != null, "短链");
        check(Mirror.validate("ftp://x", Mirror.defaults()) != null, "协议");
        check(Mirror.normalize(new ArrayList<>()).size() == 1, "补直连");
        List<Repo> l = Arrays.asList(new Repo("o", "xx-tool", "", "", 9), new Repo("o", "tool", "", "", 1), new Repo("o", "tool-kit", "", "", 5));
        List<Repo> k = Repo.rank(l, "Tool");
        check(k.get(0).name.equals("tool") && k.get(1).name.equals("tool-kit") && k.get(2).name.equals("xx-tool"), "排序");
    }
}
