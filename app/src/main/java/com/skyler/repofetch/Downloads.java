package com.skyler.repofetch;

import android.content.Intent;
import android.os.Build;
import android.webkit.MimeTypeMap;

import com.skyler.repofetch.core.Engine;
import com.skyler.repofetch.core.LinkParser;
import com.skyler.repofetch.core.Mirror;
import com.skyler.repofetch.core.Task;

import org.json.JSONObject;

import java.net.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/** 任务管理。公开方法只在主线程调用。 */
public final class Downloads {
    public static final String APK_MIME = "application/vnd.android.package-archive";
    private final App app;
    public final List<Task> tasks;
    private final Map<String, Engine> engines = new HashMap<>();
    private final Map<String, Thread> workers = new HashMap<>();

    Downloads(App app) {
        this.app = app;
        tasks = app.store.loadTasks();
        save();
    }

    public boolean active() { return !engines.isEmpty(); }

    public int activeCount() { return engines.size(); }

    private void save() { app.store.saveTasks(tasks); }

    public void add(LinkParser.Result link) {
        add(link, link.owner, link.repo, link.tag);
    }

    /** 允许调用方补充仓库信息（例如 Release 列表里拿到的签名直链没有 owner/repo/tag）。 */
    public void add(LinkParser.Result link, String owner, String repo, String tag) {
        Task t = new Task();
        t.id = UUID.randomUUID().toString();
        t.url = link.url;
        t.fileName = link.fileName;
        t.owner = owner == null ? "" : owner;
        t.repo = repo == null ? "" : repo;
        t.tag = tag == null ? "" : tag;
        t.treeUri = app.store.dirUri();
        t.dirName = app.store.dirName();
        t.useMirror(link.signed ? Mirror.directMirror() : app.store.selected());
        tasks.add(0, t);
        start(t);
    }

    /** 继续：沿用任务原来的线路。 */
    public void resume(Task t) {
        if (!engines.containsKey(t.id)) start(t);
    }

    /** 手动重试：改用当前选中的线路。 */
    public void retry(Task t) {
        if (engines.containsKey(t.id)) return;
        t.useMirror(Mirror.isSigned(t.url) ? Mirror.directMirror() : app.store.selected());
        start(t);
    }

    private void start(Task t) {
        t.state = Task.RUNNING;
        t.error = "";
        t.retry = 0;
        final SafPart part = new SafPart(app.getContentResolver());
        final Engine engine = new Engine(t, part, new Engine.Host() {
            @Override public Proxy proxy() { return app.store.proxy(); }
            @Override public void changed(Task x) {
                app.main.post(() -> {
                    if (!tasks.contains(x)) return;
                    save();
                    app.refresh();
                });
            }
        }, app.userAgent, 1200);
        final Thread previous = workers.get(t.id);
        final Thread[] holder = new Thread[1];
        Thread worker = new Thread(() -> {
            // 等上一轮彻底退出，避免两轮同时写同一个 .part
            if (previous != null) {
                try { previous.join(); } catch (InterruptedException e) { return; }
            }
            if (!engine.cancelled() && engine.run()) complete(t, engine);
            app.main.post(() -> {
                if (engines.get(t.id) == engine) engines.remove(t.id);
                if (workers.get(t.id) == holder[0]) workers.remove(t.id); // 不保留已结束线程
                app.refresh();
            });
        }, "download");
        holder[0] = worker;
        engines.put(t.id, engine);
        workers.put(t.id, worker);
        worker.start();
        save();
        keepAlive();
        app.refresh();
    }

    private void keepAlive() {
        try {
            Intent i = new Intent(app, DownloadService.class);
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i);
            else app.startService(i);
        } catch (RuntimeException e) {
            app.notice("无法启动后台下载服务，请保持应用在前台");
        }
    }

    private void complete(Task t, Engine engine) {
        if (engine.cancelled()) return;
        try {
            String[] done = SafPart.finish(app.getContentResolver(), t);
            // 若改名期间用户暂停/删除任务，后续清理至少要针对改名后的 URI。
            t.partUri = done[0];
            t.partName = done[1];
            app.main.post(() -> {
                if (!tasks.remove(t)) return;
                try {
                    app.store.addRecord(new JSONObject().put("name", done[1]).put("uri", done[0])
                            .put("dirUri", t.treeUri).put("dirName", t.dirName).put("mime", mime(done[1]))
                            .put("owner", t.owner).put("repo", t.repo).put("tag", t.tag)
                            .put("size", t.downloaded).put("time", System.currentTimeMillis()));
                } catch (Exception e) {
                    app.notice("下载完成，但记录保存失败");
                }
                save();
                app.notice("下载完成：" + done[1]);
                app.refresh();
            });
        } catch (Exception e) {
            app.main.post(() -> {
                if (engine.cancelled() || !tasks.contains(t)) return;
                t.state = Task.FAILED;
                t.error = "重命名失败：" + e.getMessage();
                save();
                app.notice(t.error);
                app.refresh();
            });
        }
    }

    static String mime(String name) {
        String ext = name.substring(name.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
        if (ext.equals("apk")) return APK_MIME;
        String m = MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext);
        return m == null ? "application/octet-stream" : m;
    }

    public void pause(Task t) {
        Engine e = engines.remove(t.id);
        if (e != null) e.cancel();
        t.state = Task.PAUSED;
        t.speed = 0;
        save();
        app.refresh();
    }

    public void delete(Task t, boolean withPart) {
        pause(t);
        tasks.remove(t);
        save();
        final Thread worker = workers.remove(t.id);
        if (withPart) app.io.execute(() -> {
            if (worker != null) {
                try { worker.join(); } catch (InterruptedException ignored) { return; }
            }
            if (!SafPart.delete(app.getContentResolver(), t.partUri))
                app.notice("未完成文件删除失败，请到下载文件夹中手动删除");
        });
        app.refresh();
    }
}
