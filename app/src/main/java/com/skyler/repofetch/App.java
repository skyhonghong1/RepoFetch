package com.skyler.repofetch;

import android.app.Application;
import android.os.Handler;
import android.os.Looper;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class App extends Application {
    public interface Ui {
        void notice(String message);
        void refresh();
    }

    public final Handler main = new Handler(Looper.getMainLooper());
    public final ExecutorService io = Executors.newCachedThreadPool();
    public Store store;
    public TokenVault vault;
    public Downloads downloads;
    public GitHubApi api;
    public Ui ui;
    public String userAgent;

    @Override
    public void onCreate() {
        super.onCreate();
        String version = "unknown";
        try { version = getPackageManager().getPackageInfo(getPackageName(), 0).versionName; }
        catch (Exception ignored) { /* 读取自身版本几乎不会失败 */ }
        userAgent = "RepoFetch/" + version + " (Android)";
        store = new Store(this);
        vault = new TokenVault(this, store);
        LegacyMigration.migrate(this, store);
        LegacyMigration.migrateTokenStore(this, store, vault);
        api = new GitHubApi(this);
        downloads = new Downloads(this);
        migrateLegacyToken();
    }

    private void migrateLegacyToken() {
        final String old = store.legacyToken();
        if (old.isEmpty()) return;
        io.execute(() -> {
            try {
                api.verifyAndSave(old);
                store.removeLegacyToken();
                notice("旧版 Token 已验证并加密保留");
            } catch (Exception e) {
                notice("旧版 Token 验证失败：" + e.getMessage());
            }
        });
    }

    public void notice(String m) { main.post(() -> {
        if (ui != null) ui.notice(m);
        else android.widget.Toast.makeText(this, m, android.widget.Toast.LENGTH_SHORT).show();
    }); }

    public void refresh() { main.post(() -> { if (ui != null) ui.refresh(); }); }
}
