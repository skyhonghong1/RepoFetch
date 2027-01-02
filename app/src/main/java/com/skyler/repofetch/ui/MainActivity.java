package com.skyler.repofetch.ui;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.DocumentsContract;
import android.view.View;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;

import com.skyler.repofetch.App;
import com.skyler.repofetch.R;
import com.skyler.repofetch.core.LinkParser;

public class MainActivity extends Activity implements App.Ui {
    static final int HOME = 0, SEARCH = 1, SETTINGS = 2;
    private static final int PICK_DIR = 7;

    App app;
    Notices notices;
    private FrameLayout root;
    private HomePage home;
    private SearchPage search;
    private SettingsPage settings;
    private int page = HOME;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        app = (App) getApplication();
        notices = new Notices(this);
        root = new FrameLayout(this);
        root.setBackgroundColor(Kit.color(this, R.color.bg));
        setContentView(root);
        home = new HomePage(this);
        search = new SearchPage(this);
        settings = new SettingsPage(this);
        show(state == null ? HOME : state.getInt("page", HOME));
        if (state != null) home.setInput(state.getString("input", ""));
        else {
            if (!handle(getIntent()) && app.store.dirUri().isEmpty()) askDirectory();
            if (Build.VERSION.SDK_INT >= 33
                    && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
                requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 1);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putInt("page", page);
        out.putString("input", home.input());
    }

    @Override
    protected void onStart() {
        super.onStart();
        app.ui = this;
        refresh();
    }

    @Override
    protected void onStop() {
        if (app.ui == this) app.ui = null;
        notices.clear();
        super.onStop();
    }

    @Override
    protected void onDestroy() {
        search.destroy();
        super.onDestroy();
    }

    void show(int which) {
        hideKeyboard();
        page = which;
        root.removeAllViews();
        root.addView(which == SEARCH ? search.view : which == SETTINGS ? settings.view : home.view);
        if (which == SETTINGS) settings.refresh();
        refresh();
    }

    void hideKeyboard() {
        View f = getCurrentFocus();
        if (f == null) return;
        ((InputMethodManager) getSystemService(INPUT_METHOD_SERVICE)).hideSoftInputFromWindow(f.getWindowToken(), 0);
        f.clearFocus();
    }

    @SuppressWarnings("deprecation")
    @Override
    public void onBackPressed() {
        if (page != HOME) show(HOME);
        else super.onBackPressed();
    }

    @Override public void notice(String m) { notices.toast(m); }

    @Override
    public void refresh() {
        // 设置页不随下载进度重绘，否则会打断点击和拖动
        if (page == HOME) home.refresh();
    }

    // ---- 外部链接：只回填，绝不自动下载 ----
    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handle(intent);
    }

    private boolean handle(Intent i) {
        if (i == null || (i.getFlags() & Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) != 0) return false;
        String text = null;
        if (Intent.ACTION_SEND.equals(i.getAction())) text = String.valueOf(i.getCharSequenceExtra(Intent.EXTRA_TEXT));
        else if (Intent.ACTION_VIEW.equals(i.getAction()) && i.getData() != null) text = i.getData().toString();
        if (text == null) return false;
        fill(text, "链接已填入，请点击“解析并下载”");
        return true;
    }

    private void fill(String text, String okMessage) {
        LinkParser.Result r = LinkParser.parse(text);
        show(HOME);
        if (r.ok()) home.setInput(r.url);
        // 窗口尚未附着时浮层无法显示，延后一帧
        root.post(() -> notice(r.ok() ? okMessage : r.message()));
    }

    void paste() {
        ClipboardManager cm = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        ClipData clip = cm.getPrimaryClip();
        CharSequence s = clip == null || clip.getItemCount() == 0 ? null : clip.getItemAt(0).coerceToText(this);
        if (s == null || s.toString().trim().isEmpty()) notice("剪切板是空的");
        else fill(s.toString(), "已粘贴链接");
    }

    // ---- 创建下载 ----
    void download(LinkParser.Result link) {
        if (app.store.dirUri().isEmpty() || !dirAlive()) {
            app.store.put("pending", link.url);
            app.store.put("pending_meta", link.owner + "\n" + link.repo + "\n" + link.tag);
            notice(app.store.dirUri().isEmpty() ? "请先选择下载文件夹" : "下载目录权限已失效，请重新选择");
            pickDirectory();
            return;
        }
        app.downloads.add(link);
        notices.added();
    }

    private boolean dirAlive() {
        for (android.content.UriPermission p : getContentResolver().getPersistedUriPermissions())
            if (p.getUri().toString().equals(app.store.dirUri()) && p.isWritePermission()) return true;
        return false;
    }

    private void askDirectory() {
        root.post(() -> {
            if (isFinishing()) return;
            new android.app.AlertDialog.Builder(this).setTitle("选择下载位置")
                    .setMessage("RepoFetch 没有默认下载目录。请选择一个文件夹保存下载的文件。\n\n系统不允许选择 Download 根目录时，请先新建子文件夹再选。")
                    .setNegativeButton("稍后", null)
                    .setPositiveButton("选择文件夹", (d, w) -> pickDirectory()).show();
        });
    }

    void pickDirectory() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                            | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION), PICK_DIR);
            notice("若无法选择 Download 或存储根目录，请先新建子文件夹");
        } catch (Exception e) {
            app.store.put("pending", "");
            notice("系统没有可用的文件夹选择器");
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        if (request != PICK_DIR) return;
        String pending = app.store.get("pending");
        String[] meta = app.store.get("pending_meta").split("\n", -1);
        app.store.put("pending", "");
        if (result != RESULT_OK || data == null || data.getData() == null) {
            if (!pending.isEmpty()) root.post(() -> notice("未选择文件夹，已取消本次下载"));
            return;
        }
        Uri tree = data.getData();
        try {
            getContentResolver().takePersistableUriPermission(tree,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        } catch (SecurityException e) {
            root.post(() -> notice("无法获得该目录的读写权限，请换一个文件夹"));
            return;
        }
        // 旧目录的授权不释放：未完成任务和历史记录仍要用
        String id = DocumentsContract.getTreeDocumentId(tree);
        String name = id.startsWith("primary:") ? "内部存储/" + id.substring(8) : id;
        app.store.setDir(tree.toString(), name);
        if (page == SETTINGS) settings.refresh();
        refresh();
        root.post(() -> {
            if (pending.isEmpty()) {
                notice("下载位置已设置");
                return;
            }
            LinkParser.Result r = LinkParser.parse(pending);
            if (!r.ok()) return;
            // 保留从 Release 列表带来的仓库信息（签名直链本身没有）
            app.downloads.add(r);
            if (r.signed && meta.length == 3) {
                app.downloads.tasks.get(0).owner = meta[0];
                app.downloads.tasks.get(0).repo = meta[1];
                app.downloads.tasks.get(0).tag = meta[2];
            }
            notices.added();
        });
    }
}
