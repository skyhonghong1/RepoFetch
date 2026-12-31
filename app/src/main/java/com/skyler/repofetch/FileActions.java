package com.skyler.repofetch;

import android.app.Activity;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.provider.DocumentsContract;
import android.provider.Settings;

import org.json.JSONObject;

import java.io.InputStream;
import java.io.OutputStream;

/** 打开文件、打开文件夹、安装 APK。 */
public final class FileActions extends BroadcastReceiver {
    private static volatile long installingSince;

    private static boolean installing() { return System.currentTimeMillis() - installingSince < 120000; }

    public static void openFile(Activity a, JSONObject record) {
        App app = (App) a.getApplication();
        Uri uri = Uri.parse(record.optString("uri"));
        if (SafPart.displayName(a.getContentResolver(), uri) == null) {
            app.notice("打开失败：文件已被删除或移动，或目录权限失效");
            return;
        }
        String mime = record.optString("mime");
        if (record.optString("name").toLowerCase(java.util.Locale.ROOT).endsWith(".apk") || mime.equals(Downloads.APK_MIME)) {
            install(a, app, uri);
            return;
        }
        try {
            a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (Exception e) {
            app.notice("没有可打开此文件的应用，请使用“打开文件夹”");
        }
    }

    private static void install(Activity a, App app, Uri uri) {
        if (Build.VERSION.SDK_INT >= 26 && !a.getPackageManager().canRequestPackageInstalls()) {
            app.notice("请先允许本应用安装未知应用，然后再次点击“打开文件”");
            try {
                a.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + a.getPackageName())));
            } catch (Exception e) {
                app.notice("无法打开设置页，请在系统设置中手动开启");
            }
            return;
        }
        if (installing()) {
            app.notice("正在安装中，请稍候");
            return;
        }
        installingSince = System.currentTimeMillis();
        app.notice("正在准备安装…");
        app.io.execute(() -> {
            PackageInstaller installer = app.getPackageManager().getPackageInstaller();
            int id = -1;
            try {
                id = installer.createSession(new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                try (PackageInstaller.Session session = installer.openSession(id)) {
                    try (InputStream in = app.getContentResolver().openInputStream(uri);
                         OutputStream out = session.openWrite("base.apk", 0, -1)) {
                        byte[] b = new byte[65536];
                        for (int n; (n = in.read(b)) > 0; ) out.write(b, 0, n);
                        session.fsync(out);
                    }
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT
                            | (Build.VERSION.SDK_INT >= 31 ? PendingIntent.FLAG_MUTABLE : 0);
                    session.commit(PendingIntent.getBroadcast(app, id, new Intent(app, FileActions.class), flags)
                            .getIntentSender());
                }
            } catch (Exception e) {
                installingSince = 0;
                if (id >= 0) {
                    try { installer.abandonSession(id); } catch (Exception ignored) { }
                }
                app.notice("安装失败：" + e.getMessage());
            }
        });
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onReceive(Context context, Intent intent) {
        App app = (App) context.getApplicationContext();
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            Intent confirm = intent.getParcelableExtra(Intent.EXTRA_INTENT);
            try {
                context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
            } catch (Exception e) {
                installingSince = 0;
                app.notice("安装失败：无法打开系统安装确认页");
            }
            return;
        }
        installingSince = 0;
        app.notice(status == PackageInstaller.STATUS_SUCCESS ? "安装完成"
                : "安装失败：" + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    }

    public static void openFolder(Activity a, JSONObject record) {
        App app = (App) a.getApplication();
        String name = record.optString("dirName");
        try {
            Uri tree = Uri.parse(record.optString("dirUri"));
            Uri dir = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree));
            for (String type : new String[]{"resource/folder", "inode/directory", DocumentsContract.Document.MIME_TYPE_DIR}) {
                try {
                    a.startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(dir, type)
                            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
                    return;
                } catch (Exception ignored) { /* 尝试下一种类型 */ }
            }
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            if (Build.VERSION.SDK_INT >= 26) pick.putExtra(DocumentsContract.EXTRA_INITIAL_URI, dir);
            a.startActivity(pick);
        } catch (Exception e) {
            app.notice("无法打开文件夹，文件位于：" + name);
        }
    }

    public static boolean delete(Context c, JSONObject record) {
        Uri uri = Uri.parse(record.optString("uri"));
        if (SafPart.displayName(c.getContentResolver(), uri) == null) return false;
        return SafPart.delete(c.getContentResolver(), uri.toString());
    }
}
