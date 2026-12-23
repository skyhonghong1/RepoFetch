package com.skyler.repofetch;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.PackageInstaller;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.provider.Settings;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;

import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_DIR_IMPORT = 101;
    private static final int REQ_DIR_CHANGE = 102;
    private static final String ACTION_INSTALL_RESULT = "com.skyler.repofetch.INSTALL_RESULT";


    private EditText etUrl;
    private Spinner spMirror;
    private TextView tvDirName, tvDir, tvEmpty, tvMirrorHint;
    private LinearLayout llHistory, llTasks;
    private View cardTasks;
    private Button btnImport;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService testPool = Executors.newSingleThreadExecutor();
    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();

    private DownloadManager dm;
    private boolean spinnerReady;
    private boolean appliedDark;
    private boolean installing;
    private int quickTestSeq;
    private LinkTarget pendingTarget;

    private final Map<String, TaskRow> taskRows = new HashMap<String, TaskRow>();
    private final Map<String, long[]> speedTrack = new HashMap<String, long[]>();

    private final DownloadManager.Listener taskListener = new DownloadManager.Listener() {
        public void onTasksChanged() {
            if (isFinishing() || isDestroyed()) return;
            renderTasks();
            refreshHistory();
        }

        public void onTaskMessage(String msg) {
            if (isFinishing() || isDestroyed()) return;
            toast(msg);
        }
    };

    private final BroadcastReceiver installReceiver = new BroadcastReceiver() {
        public void onReceive(Context context, Intent intent) {
            installing = false;
            int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS,
                    PackageInstaller.STATUS_FAILURE);
            if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
                Intent prompt = installPrompt(intent);
                if (prompt == null) {
                    toast("无法打开安装界面，请确认系统允许安装未知应用");
                    return;
                }
                prompt.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                try {
                    startActivity(prompt);
                } catch (Exception e) {
                    toast("无法打开安装界面，请确认系统允许安装未知应用");
                }
            } else if (status == PackageInstaller.STATUS_SUCCESS) {
                toast("安装完成");
            } else if (status == PackageInstaller.STATUS_FAILURE_ABORTED) {
                // 用户取消安装，不提示失败
            } else {
                String msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE);
                toast("安装失败" + (msg == null || msg.length() == 0 ? "" : "：" + msg));
            }
        }
    };

    @SuppressWarnings("deprecation")
    private Intent installPrompt(Intent intent) {
        if (Build.VERSION.SDK_INT >= 33) {
            return intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent.class);
        }
        return intent.getParcelableExtra(Intent.EXTRA_INTENT);
    }

    private final Runnable ticker = new Runnable() {
        public void run() {
            updateTaskRows();
            ui.postDelayed(this, 300);
        }
    };

    private static class TaskRow {
        TextView name;
        TextView status;
        TextView speed;
        ProgressBar pb;
        Button main;
        Button delete;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TokenStore.migrateLegacy(this, null);
        ThemeUtil.apply(this);
        appliedDark = ThemeUtil.isDark(this);
        setContentView(R.layout.activity_main);
        ThemeUtil.installBackdrop(this);
        IntentFilter installFilter = new IntentFilter(ACTION_INSTALL_RESULT);
        if (Build.VERSION.SDK_INT >= 33) {
            registerReceiver(installReceiver, installFilter, Context.RECEIVER_NOT_EXPORTED);
        } else {
            registerReceiver(installReceiver, installFilter);
        }
        dm = DownloadManager.get(this);

        etUrl = findViewById(R.id.et_url);
        Util.bindClear(etUrl, findViewById(R.id.btn_clear_url));
        spMirror = findViewById(R.id.sp_mirror);
        spMirror.setPopupBackgroundDrawable(getResources().getDrawable(R.drawable.bg_glass_popup, getTheme()));
        tvDirName = findViewById(R.id.tv_dir_name);
        tvDir = findViewById(R.id.tv_dir);
        tvEmpty = findViewById(R.id.tv_empty);
        tvMirrorHint = findViewById(R.id.tv_mirror_hint);
        llHistory = findViewById(R.id.ll_history);
        llTasks = findViewById(R.id.ll_tasks);
        cardTasks = findViewById(R.id.card_tasks);
        btnImport = findViewById(R.id.btn_import);

        findViewById(R.id.btn_settings).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, SettingsActivity.class));
            }
        });
        findViewById(R.id.btn_paste).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pasteFromClipboard();
            }
        });
        btnImport.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startImport(etUrl.getText().toString());
            }
        });
        findViewById(R.id.btn_test).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                quickTest();
            }
        });
        findViewById(R.id.btn_search_repo).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                startActivity(new Intent(MainActivity.this, RepoSearchActivity.class));
            }
        });
        tvDir.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickDir(REQ_DIR_CHANGE);
            }
        });
        tvDirName.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                pickDir(REQ_DIR_CHANGE);
            }
        });
        spMirror.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                if (!spinnerReady || position < 0 || position >= mirrors.size()) return;
                quickTestSeq++;
                MirrorStore.setSelected(MainActivity.this, mirrors.get(position).prefix);
                updateMirrorHint(mirrors.get(position));
            }

            public void onNothingSelected(AdapterView<?> parent) {
            }
        });

        handleIntent(getIntent());

        if (!Prefs.hasDir(this) && !Prefs.dirPrompted(this)) {
            promptFirstRun();
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        installing = false;
        if (ThemeUtil.isDark(this) != appliedDark) {
            recreate();
            return;
        }
        dm.addListener(taskListener);
        loadMirrors();
        refreshHistory();
        updateDirLabel();
        renderTasks();
        ui.removeCallbacks(ticker);
        ui.post(ticker);
    }

    @Override
    protected void onPause() {
        super.onPause();
        dm.removeListener(taskListener);
        ui.removeCallbacks(ticker);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        try {
            unregisterReceiver(installReceiver);
        } catch (Exception ignored) {
        }
        ui.removeCallbacksAndMessages(null);
        testPool.shutdownNow();
    }

    private void promptFirstRun() {
        Prefs.setDirPrompted(this);
        new AlertDialog.Builder(this)
                .setTitle("先选择下载位置")
                .setMessage("没有默认下载目录，下载前需要你手动指定一个文件夹。选一次之后会一直用它。\n\n如果系统不允许选 Download 或存储根目录（Android 11 起限制），请先新建一个文件夹再选它。")
                .setNegativeButton("稍后", null)
                .setPositiveButton("去选择", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        pickDir(REQ_DIR_CHANGE);
                    }
                })
                .show();
    }

    private void showNeedDirDialog() {
        new AlertDialog.Builder(this)
                .setTitle("还没选择下载位置")
                .setMessage("下载前先选一个文件夹，之后会一直用它。如果选不到 Download 目录，先新建一个文件夹再选。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去选择", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        pickDir(REQ_DIR_IMPORT);
                    }
                })
                .show();
    }

    private void pickDir(int reqCode) {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
        i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
        try {
            startActivityForResult(i, reqCode);
        } catch (Exception e) {
            toast("系统里没有可用的文件选择器");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQ_DIR_IMPORT && requestCode != REQ_DIR_CHANGE) return;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            Prefs.setDir(this, uri.toString(), Util.dirName(uri));
            updateDirLabel();
            if (pendingTarget != null) {
                LinkTarget t = pendingTarget;
                pendingTarget = null;
                startTask(t);
            } else {
                toast("下载位置已保存");
            }
        } else {
            toast("没有选择文件夹");
            pendingTarget = null;
        }
    }

    private void updateDirLabel() {
        if (Prefs.hasDir(this)) {
            String name = Prefs.dirName(this);
            tvDirName.setText("位置：" + (name.length() == 0 ? "已选文件夹" : name));
            tvDirName.setTextColor(Util.color(this, R.attr.tSub));
        } else {
            tvDirName.setText("下载位置：未选择");
            tvDirName.setTextColor(Util.color(this, R.attr.tDanger));
        }
        tvDir.setText(Prefs.hasDir(this) ? "更改位置" : "选择位置");
    }

    private void loadMirrors() {
        mirrors.clear();
        mirrors.addAll(MirrorStore.load(this));
        List<String> labels = new ArrayList<String>();
        int sel = 0;
        String cur = MirrorStore.selected(this);
        for (int i = 0; i < mirrors.size(); i++) {
            MirrorStore.Mirror m = mirrors.get(i);
            labels.add(m.name.length() > 0 ? m.name : m.label());
            if (m.prefix.equals(cur)) sel = i;
        }
        ArrayAdapter<String> a = new MirrorSpinnerAdapter(labels);
        spinnerReady = false;
        spMirror.setAdapter(a);
        spMirror.setSelection(sel);
        spinnerReady = true;
        if (!mirrors.isEmpty()) updateMirrorHint(mirrors.get(sel));
    }

    private class MirrorSpinnerAdapter extends ArrayAdapter<String> {
        MirrorSpinnerAdapter(List<String> labels) {
            super(MainActivity.this, 0, labels);
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null || v.findViewById(R.id.tv_spinner_text) == null) {
                v = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_spinner_selected, parent, false);
            }
            TextView tv = v.findViewById(R.id.tv_spinner_text);
            tv.setText(getItem(position));
            return v;
        }

        @Override
        public View getDropDownView(int position, View convertView, ViewGroup parent) {
            TextView tv = (TextView) LayoutInflater.from(MainActivity.this)
                    .inflate(R.layout.item_spinner_dropdown, parent, false);
            tv.setText(getItem(position));
            return tv;
        }
    }

    private void updateMirrorHint(MirrorStore.Mirror m) {
        String hint;
        if (m.isDirect()) {
            hint = Net.proxyEnabled(this)
                    ? "直连 github.com · 已启用 HTTP 代理（仅直连走代理）"
                    : "直连 github.com";
        } else if (m.kind == MirrorStore.KIND_DAO) {
            hint = "通用镜像（去掉 https:// 拼接）· 下载失败自动重试最多 3 次 · " + m.prefix;
        } else {
            hint = "通用前缀镜像 · 下载失败自动重试最多 3 次 · " + m.prefix;
        }
        tvMirrorHint.setText(hint);
        tvMirrorHint.setVisibility(View.VISIBLE);
    }

    private void quickTest() {
        final MirrorStore.Mirror m = MirrorStore.findSelected(this);
        final Context appCtx = getApplicationContext();
        final int seq = ++quickTestSeq;
        tvMirrorHint.setVisibility(View.VISIBLE);
        tvMirrorHint.setText("测速中…");
        testPool.execute(new Runnable() {
            public void run() {
                final long ms = Net.latencyForMirror(appCtx, m);
                ui.post(new Runnable() {
                    public void run() {
                        if (isFinishing() || isDestroyed() || seq != quickTestSeq) return;
                        String nm = m.name.length() > 0 ? m.name : m.label();
                        tvMirrorHint.setText(ms < 0 ? ("当前镜像不可用：" + nm)
                                : ("当前镜像 " + ms + " ms · " + nm));
                    }
                });
            }
        });
    }

    private void handleIntent(Intent intent) {
        if (intent == null) return;
        String text = null;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            text = intent.getStringExtra(Intent.EXTRA_TEXT);
        } else if (Intent.ACTION_VIEW.equals(intent.getAction()) && intent.getData() != null) {
            text = intent.getData().toString();
        }
        if (text == null || text.trim().length() == 0) return;
        setIntent(new Intent(Intent.ACTION_MAIN));
        // 分享 / 外部打开只回填到首页输入框，不自动下载，必须由用户点击「解析并下载」
        etUrl.setText(text);
        etUrl.setSelection(text.length());
        findViewById(R.id.sv_main).post(new Runnable() {
            public void run() {
                findViewById(R.id.sv_main).scrollTo(0, 0);
            }
        });
        if (LinkTarget.parse(text) != null) {
            toast("已填入 Release 链接，请点「解析并下载」继续");
        } else {
            toastReject(text);
        }
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip() || cm.getPrimaryClip() == null
                || cm.getPrimaryClip().getItemCount() == 0) {
            toast("剪切板是空的");
            return;
        }
        CharSequence cs = cm.getPrimaryClip().getItemAt(0).coerceToText(this);
        String text = cs == null ? "" : cs.toString().trim();
        if (text.length() == 0) {
            toast("剪切板是空的");
            return;
        }
        if (LinkTarget.parse(text) == null) {
            toastReject(text);
            return;
        }
        etUrl.setText(text);
        etUrl.setSelection(text.length());
        toast("已粘贴 Release 链接");
    }

    private void toastReject(String text) {
        if (LinkTarget.isReleasePageLink(text)) {
            toast("这是 Release 页面链接，请复制具体文件的下载直链（…/releases/download/…）");
        } else if (text != null && (text.toLowerCase(Locale.US).contains("github.com")
                || text.toLowerCase(Locale.US).contains("githubusercontent.com"))) {
            toast("只支持 GitHub Release 资源直链，仓库/源码/单文件链接不支持");
        } else {
            toast("没识别到 GitHub Release 资源链接");
        }
    }

    private void startImport(String text) {
        final LinkTarget target = LinkTarget.parse(text);
        if (target == null) {
            toastReject(text);
            return;
        }
        if (!Prefs.hasDir(this)) {
            pendingTarget = target;
            showNeedDirDialog();
            return;
        }
        startTask(target);
    }

    private DownloadManager.Task findTask(List<DownloadManager.Task> list, String id) {
        for (DownloadManager.Task t : list) {
            if (t.id.equals(id)) return t;
        }
        return null;
    }

    private void startTask(LinkTarget target) {
        if (!Prefs.hasDir(this)) {
            pendingTarget = target;
            showNeedDirDialog();
            return;
        }
        MirrorStore.Mirror m = MirrorStore.findSelected(this);
        dm.start(target, m, Prefs.dirUri(this));
        GlassToast.showDownloadAdded(this);
    }

    // ---------------- 下载任务 UI ----------------

    private void renderTasks() {
        List<DownloadManager.Task> list = dm.getTasks();
        taskRows.clear();
        llTasks.removeAllViews();
        cardTasks.setVisibility(list.isEmpty() ? View.GONE : View.VISIBLE);
        LayoutInflater inf = LayoutInflater.from(this);
        Map<String, Boolean> alive = new HashMap<String, Boolean>();
        for (int i = 0; i < list.size(); i++) {
            final DownloadManager.Task t = list.get(i);
            alive.put(t.id, Boolean.TRUE);
            View v = inf.inflate(R.layout.item_task, llTasks, false);
            TaskRow row = new TaskRow();
            row.name = v.findViewById(R.id.tv_task_name);
            row.status = v.findViewById(R.id.tv_task_status);
            row.speed = v.findViewById(R.id.tv_task_speed);
            row.pb = v.findViewById(R.id.pb_task);
            row.main = v.findViewById(R.id.btn_task_main);
            row.delete = v.findViewById(R.id.btn_task_delete);
            row.name.setText(t.fileName);
            final String id = t.id;
            row.main.setOnClickListener(new View.OnClickListener() {
                public void onClick(View w) {
                    onTaskMainClicked(id);
                }
            });
            row.delete.setOnClickListener(new View.OnClickListener() {
                public void onClick(View w) {
                    confirmDeleteTask(id);
                }
            });
            taskRows.put(id, row);
            llTasks.addView(v);
        }
        List<String> stale = new ArrayList<String>();
        for (String id : speedTrack.keySet()) {
            if (!alive.containsKey(id)) stale.add(id);
        }
        for (String id : stale) speedTrack.remove(id);
        updateTaskRows();
    }

    private void updateTaskRows() {
        if (dm == null) return;
        List<DownloadManager.Task> list = dm.getTasks();
        long now = System.currentTimeMillis();
        for (int i = 0; i < list.size(); i++) {
            DownloadManager.Task t = list.get(i);
            TaskRow row = taskRows.get(t.id);
            if (row == null) continue;
            String status = t.status;
            String text;
            if (DownloadManager.RUNNING.equals(status)) {
                if (t.retryPending) {
                    text = "下载失败，正在自动重试（" + t.autoRetries + "/"
                            + DownloadManager.MAX_AUTO_RETRIES + "）…";
                    row.speed.setText("");
                    speedTrack.remove(t.id);
                } else {
                    text = "下载中 · " + Util.prettySize(t.done)
                            + (t.total > 0 ? " / " + Util.prettySize(t.total) : "")
                            + (t.segmented ? " · 8 线程" : " · 单线程")
                            + (t.autoRetries > 0 ? " · 自动重试 " + t.autoRetries + "/"
                            + DownloadManager.MAX_AUTO_RETRIES : "");
                    long[] prev = speedTrack.get(t.id);
                    if (prev != null && now > prev[1] && t.done >= prev[0]) {
                        double bps = (t.done - prev[0]) * 1000.0 / (now - prev[1]);
                        if (bps >= 1) row.speed.setText(Util.prettySize((long) bps) + "/s");
                        else row.speed.setText("");
                    } else {
                        row.speed.setText("");
                    }
                    speedTrack.put(t.id, new long[]{t.done, now});
                }
            } else if (DownloadManager.PAUSED.equals(status)) {
                text = "已暂停 · " + Util.prettySize(t.done)
                        + (t.total > 0 ? " / " + Util.prettySize(t.total) : "")
                        + " · 点「继续」续传";
                row.speed.setText("");
                speedTrack.remove(t.id);
            } else {
                String prefix = t.autoRetries >= DownloadManager.MAX_AUTO_RETRIES
                        ? "已自动重试 " + DownloadManager.MAX_AUTO_RETRIES + " 次仍失败："
                        : "失败：";
                text = prefix + (t.error == null || t.error.length() == 0 ? "未知错误" : t.error);
                if (t.done > 0 || t.total > 0) {
                    text += "\n已下载 " + Util.prettySize(t.done)
                            + (t.total > 0 ? " / " + Util.prettySize(t.total) : "");
                }
                row.speed.setText("");
                speedTrack.remove(t.id);
            }
            row.status.setText(text);
            if (t.total > 0) {
                int p = (int) Math.max(0, Math.min(100, t.done * 100 / t.total));
                row.pb.setProgress(p);
                row.pb.setVisibility(View.VISIBLE);
            } else if (DownloadManager.RUNNING.equals(status)) {
                row.pb.setProgress(0);
                row.pb.setVisibility(View.VISIBLE);
            } else {
                row.pb.setVisibility(View.GONE);
            }
            if (DownloadManager.RUNNING.equals(status)) {
                row.main.setText("暂停");
                row.delete.setVisibility(View.GONE);
            } else if (DownloadManager.PAUSED.equals(status)) {
                row.main.setText("继续");
                row.delete.setVisibility(View.VISIBLE);
            } else {
                row.main.setText("重试");
                row.delete.setVisibility(View.VISIBLE);
            }
        }
    }

    private void onTaskMainClicked(String id) {
        DownloadManager.Task t = findTask(dm.getTasks(), id);
        if (t == null) return;
        if (DownloadManager.RUNNING.equals(t.status)) {
            dm.pause(id);
        } else {
            MirrorStore.Mirror m = MirrorStore.findSelected(this);
            dm.retry(id, m);
        }
    }

    private void confirmDeleteTask(final String id) {
        DownloadManager.Task t = findTask(dm.getTasks(), id);
        if (t == null) return;
        final String name = t.fileName;
        new AlertDialog.Builder(this)
                .setTitle("删除任务 · " + name)
                .setItems(new String[]{"只删除任务（保留未完成文件）", "删除任务和未完成文件"},
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                dm.remove(id, which == 1);
                            }
                        })
                .show();
    }

    // ---------------- 下载记录（保持 1.2 行为） ----------------

    private void refreshHistory() {
        List<HistoryStore.Item> items = HistoryStore.load(this);
        llHistory.removeAllViews();
        tvEmpty.setVisibility(items.isEmpty() ? View.VISIBLE : View.GONE);
        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < items.size(); i++) {
            final HistoryStore.Item it = items.get(i);
            View v = inf.inflate(R.layout.item_history, llHistory, false);
            TextView name = v.findViewById(R.id.tv_name);
            TextView meta = v.findViewById(R.id.tv_meta);
            name.setText(it.filename);
            String metaStr = "";
            if (it.owner != null && it.owner.length() > 0 && it.repo != null && it.repo.length() > 0) {
                metaStr += it.owner + "/" + it.repo + " · ";
            }
            if (it.branch != null && it.branch.length() > 0) metaStr += it.branch + " · ";
            metaStr += Util.prettySize(it.size) + " · " + Util.timeStr(it.time);
            meta.setText(metaStr);
            v.findViewById(R.id.btn_open_file).setOnClickListener(new View.OnClickListener() {
                public void onClick(View w) {
                    openFile(it);
                }
            });
            v.findViewById(R.id.btn_open_dir).setOnClickListener(new View.OnClickListener() {
                public void onClick(View w) {
                    openFolder(it);
                }
            });
            v.findViewById(R.id.btn_delete).setOnClickListener(new View.OnClickListener() {
                public void onClick(View w) {
                    confirmDelete(it);
                }
            });
            llHistory.addView(v);
        }
    }

    private void openFile(HistoryStore.Item it) {
        Uri uri = Uri.parse(it.uri);
        String name = it.filename == null ? "" : it.filename.toLowerCase(Locale.US);
        boolean apk = name.endsWith(".apk")
                || "application/vnd.android.package-archive".equals(it.mime);
        if (!apk) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(uri, it.mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
            } catch (Exception e) {
                toast("没有能打开该文件的应用，可以点「打开文件夹」用它对应的应用打开");
            }
            return;
        }
        if (Build.VERSION.SDK_INT >= 26 && !getPackageManager().canRequestPackageInstalls()) {
            toast("请先允许本应用安装未知应用");
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                try {
                    startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName())));
                } catch (Exception ignored) {
                }
            }
            return;
        }
        if (installing) {
            toast("正在打开安装界面…");
            return;
        }
        installing = true;
        toast("正在打开安装界面…");
        installApk(uri);
    }

    private void installApk(final Uri uri) {
        final Context appCtx = getApplicationContext();
        new Thread(new Runnable() {
            public void run() {
                PackageInstaller.Session session = null;
                InputStream in = null;
                OutputStream out = null;
                try {
                    PackageInstaller installer = appCtx.getPackageManager().getPackageInstaller();
                    PackageInstaller.SessionParams params = new PackageInstaller.SessionParams(
                            PackageInstaller.SessionParams.MODE_FULL_INSTALL);
                    session = installer.openSession(installer.createSession(params));
                    in = appCtx.getContentResolver().openInputStream(uri);
                    if (in == null) throw new Exception("无法读取安装包");
                    out = session.openWrite("base.apk", 0, -1);
                    byte[] buf = new byte[65536];
                    int n;
                    long total = 0;
                    while ((n = in.read(buf)) != -1) {
                        out.write(buf, 0, n);
                        total += n;
                    }
                    if (total == 0) throw new Exception("安装包为空");
                    session.fsync(out);
                    out.close();
                    out = null;
                    in.close();
                    in = null;
                    Intent result = new Intent(ACTION_INSTALL_RESULT).setPackage(appCtx.getPackageName());
                    int flags = PendingIntent.FLAG_UPDATE_CURRENT;
                    if (Build.VERSION.SDK_INT >= 31) flags |= PendingIntent.FLAG_MUTABLE;
                    PendingIntent pending = PendingIntent.getBroadcast(appCtx, 0,
                            result, flags);
                    session.commit(pending.getIntentSender());
                } catch (final Exception e) {
                    if (out != null) try { out.close(); } catch (Exception ignored) {}
                    if (in != null) try { in.close(); } catch (Exception ignored) {}
                    if (session != null) try { session.abandon(); } catch (Exception ignored) {}
                    runOnUiThread(new Runnable() {
                        public void run() {
                            installing = false;
                            String msg = e.getMessage();
                            toast("无法打开安装界面" + (msg == null || msg.length() == 0 ? "" : "：" + msg));
                        }
                    });
                }
            }
        }, "repofetch-install").start();
    }

    private void openFolder(HistoryStore.Item it) {
        String tree = it.dirUri.length() > 0 ? it.dirUri : Prefs.dirUri(this);
        if (tree.length() == 0) {
            toast("还没有选择下载位置");
            return;
        }
        Uri doc = null;
        try {
            Uri treeUri = Uri.parse(tree);
            String docId = DocumentsContract.getTreeDocumentId(treeUri);
            doc = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId);
        } catch (Exception ignored) {
        }
        if (doc == null) {
            toast("打不开文件夹，请用系统文件管理器查看");
            return;
        }
        String[] mimes = new String[]{
                DocumentsContract.Document.MIME_TYPE_DIR, "resource/folder", "inode/directory"};
        for (String mime : mimes) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(doc, mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                if (i.resolveActivity(getPackageManager()) == null) continue;
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
        }
        // 部分系统（如原生 Android 7 的 Files）不支持 VIEW 目录：退回到系统文件选择器，
        // Android 8+ 会把初始目录定位到下载文件夹所在位置。
        try {
            Intent pick = new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE);
            pick.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION
                    | Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION
                    | Intent.FLAG_GRANT_PREFIX_URI_PERMISSION);
            if (Build.VERSION.SDK_INT >= 26) {
                pick.putExtra("android.provider.extra.INITIAL_URI", doc);
            }
            startActivityForResult(pick, REQ_DIR_CHANGE);
            return;
        } catch (Exception ignored) {
        }
        toast("系统文件管理器不支持直接打开文件夹，位置：" + Prefs.dirName(this));
    }

    private void confirmDelete(final HistoryStore.Item it) {
        new AlertDialog.Builder(this)
                .setTitle("删除 · " + it.filename)
                .setItems(new String[]{"只删除记录（文件保留）", "删除记录和文件"},
                        new DialogInterface.OnClickListener() {
                            public void onClick(DialogInterface dialog, int which) {
                                if (which == 1) deleteFile(it);
                                HistoryStore.removeUri(MainActivity.this, it.uri);
                                refreshHistory();
                            }
                        })
                .show();
    }

    private void deleteFile(HistoryStore.Item it) {
        try {
            boolean ok = DocumentsContract.deleteDocument(getContentResolver(), Uri.parse(it.uri));
            if (!ok) toast("文件删除失败，可到文件夹里手动删除");
        } catch (Exception e) {
            toast("文件删除失败，可到文件夹里手动删除");
        }
    }

    private void toast(String msg) {
        GlassToast.show(this, msg);
    }
}