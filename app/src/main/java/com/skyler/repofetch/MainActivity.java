package com.skyler.repofetch;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_DIR_IMPORT = 101;
    private static final int REQ_DIR_CHANGE = 102;

    private EditText etUrl;
    private Spinner spMirror;
    private TextView tvRepo, tvStatus, tvSpeed, tvDirName, tvDir, tvEmpty, tvMirrorHint;
    private ProgressBar pb;
    private View cardStatus;
    private LinearLayout llHistory;
    private Button btnImport;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final ExecutorService testPool = Executors.newSingleThreadExecutor();
    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();

    private boolean busy;
    private boolean spinnerReady;
    private boolean appliedDark;
    private LinkTarget pendingTarget;
    private long startTime;
    private long startBytes;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        ThemeUtil.apply(this);
        appliedDark = ThemeUtil.isDark(this);
        setContentView(R.layout.activity_main);

        etUrl = findViewById(R.id.et_url);
        spMirror = findViewById(R.id.sp_mirror);
        tvRepo = findViewById(R.id.tv_repo);
        tvStatus = findViewById(R.id.tv_status);
        tvSpeed = findViewById(R.id.tv_speed);
        tvDirName = findViewById(R.id.tv_dir_name);
        tvDir = findViewById(R.id.tv_dir);
        tvEmpty = findViewById(R.id.tv_empty);
        tvMirrorHint = findViewById(R.id.tv_mirror_hint);
        pb = findViewById(R.id.pb);
        cardStatus = findViewById(R.id.card_status);
        llHistory = findViewById(R.id.ll_history);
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
        // 在设置页切换主题后返回主页，按新主题重建界面
        if (ThemeUtil.isDark(this) != appliedDark) {
            recreate();
            return;
        }
        loadMirrors();
        refreshHistory();
        updateDirLabel();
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
                startDownload(t);
            } else {
                toast("下载位置已保存");
            }
        } else {
            toast("没有选择文件夹");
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

    /** 下拉框选中项：文字 + 最右侧向下箭头。 */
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
                    .inflate(android.R.layout.simple_spinner_dropdown_item, parent, false);
            tv.setText(getItem(position));
            return tv;
        }
    }

    private void updateMirrorHint(MirrorStore.Mirror m) {
        String hint;
        if (m.kind == MirrorStore.KIND_PREFIX && m.prefix.length() == 0) {
            hint = "直连 github.com";
        } else if (m.kind == MirrorStore.KIND_RELEASE) {
            hint = "Release 镜像（仅收录热门项目，未收录自动直连）· " + m.prefix;
        } else if (m.kind == MirrorStore.KIND_DAO) {
            hint = "Release 镜像（未收录自动直连）· " + m.prefix;
        } else {
            hint = m.prefix;
        }
        tvMirrorHint.setText(hint);
        tvMirrorHint.setVisibility(View.VISIBLE);
    }

    private void quickTest() {
        final MirrorStore.Mirror m = MirrorStore.findSelected(this);
        tvMirrorHint.setVisibility(View.VISIBLE);
        tvMirrorHint.setText("测速中…");
        testPool.execute(new Runnable() {
            public void run() {
                final long ms = Net.latency(MainActivity.this, MirrorStore.probeUrl(m));
                ui.post(new Runnable() {
                    public void run() {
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
        // 消费掉这次外部意图，避免界面重建时重复触发
        setIntent(new Intent(Intent.ACTION_MAIN));
        etUrl.setText(text);
        startImport(text);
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
        } else if (text != null && (text.toLowerCase().contains("github.com") || text.toLowerCase().contains("githubusercontent.com"))) {
            toast("只支持 GitHub Release 资源直链，仓库/源码/单文件链接不支持");
        } else {
            toast("没识别到 GitHub Release 资源链接");
        }
    }

    private void startImport(String text) {
        if (busy) {
            toast("正在下载中，请稍候");
            return;
        }
        final LinkTarget target = LinkTarget.parse(text);
        if (target == null) {
            toastReject(text);
            return;
        }
        if (!Prefs.hasDir(this)) {
            pendingTarget = target;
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
            return;
        }
        startDownload(target);
    }

    private void startDownload(final LinkTarget target) {
        busy = true;
        btnImport.setEnabled(false);
        cardStatus.setVisibility(View.VISIBLE);
        tvRepo.setText(target.title());
        pb.setProgress(0);
        tvStatus.setText("准备下载…");
        tvSpeed.setText("");

        startTime = System.currentTimeMillis();
        startBytes = 0;

        final MirrorStore.Mirror mirror = MirrorStore.findSelected(this);
        final String treeUri = Prefs.dirUri(this);

        pool.execute(new Runnable() {
            public void run() {
                Downloader.run(MainActivity.this, target, mirror, treeUri, new Downloader.Cb() {
                    public void onStage(final String msg) {
                        ui.post(new Runnable() {
                            public void run() {
                                tvStatus.setText(msg);
                            }
                        });
                    }

                    public void onProgress(final long done, final long total) {
                        ui.post(new Runnable() {
                            public void run() {
                                if (total > 0) pb.setProgress((int) (done * 100 / total));
                                tvStatus.setText(Util.prettySize(done)
                                        + (total > 0 ? " / " + Util.prettySize(total) : ""));
                                long dt = System.currentTimeMillis() - startTime;
                                if (dt > 400) {
                                    double kbps = (done - startBytes) / 1024.0 / (dt / 1000.0);
                                    if (kbps > 0) tvSpeed.setText(String.format("%.0f KB/s", kbps));
                                }
                            }
                        });
                    }

                    public void onDone(final String docUri, final String filename, final long size,
                                       final String label) {
                        ui.post(new Runnable() {
                            public void run() {
                                finishDownload();
                                pb.setProgress(100);
                                tvStatus.setText("完成 · " + filename);
                                tvSpeed.setText(Util.prettySize(size));
                                HistoryStore.Item it = new HistoryStore.Item();
                                it.filename = filename;
                                it.uri = docUri;
                                it.dirUri = treeUri;
                                it.mime = Util.mimeOf(filename);
                                it.owner = target.owner;
                                it.repo = target.repo;
                                it.branch = label == null ? "" : label;
                                it.size = size;
                                it.time = System.currentTimeMillis();
                                HistoryStore.add(MainActivity.this, it);
                                refreshHistory();
                                toast("已保存到 " + Prefs.dirName(MainActivity.this));
                            }
                        });
                    }

                    public void onError(final String msg) {
                        ui.post(new Runnable() {
                            public void run() {
                                finishDownload();
                                tvStatus.setText("失败：" + msg);
                                tvSpeed.setText("");
                                toast("下载失败：" + msg);
                            }
                        });
                    }
                });
            }
        });
    }

    private void finishDownload() {
        busy = false;
        btnImport.setEnabled(true);
    }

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
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse(it.uri), it.mime);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("没有能打开该文件的应用，可以点「打开文件夹」用它对应的应用打开");
        }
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
        // 不同版本 / 厂商的文件管理器接受的目录 MIME 不一样，逐个尝试
        String[] mimes = new String[]{
                DocumentsContract.Document.MIME_TYPE_DIR, "resource/folder", "inode/directory"};
        for (String mime : mimes) {
            try {
                Intent i = new Intent(Intent.ACTION_VIEW);
                i.setDataAndType(doc, mime);
                i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
                startActivity(i);
                return;
            } catch (Exception ignored) {
            }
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
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}
