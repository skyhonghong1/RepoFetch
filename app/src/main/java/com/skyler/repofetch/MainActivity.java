package com.skyler.repofetch;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private EditText etUrl;
    private Spinner spMirror;
    private TextView tvRepo, tvStatus, tvSpeed, tvDir, tvEmpty, tvMirrorHint;
    private ProgressBar pb;
    private View cardStatus;
    private ListView lv;
    private HistoryAdapter adapter;
    private Button btnImport;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService pool = Executors.newSingleThreadExecutor();
    private final ExecutorService testPool = Executors.newSingleThreadExecutor();
    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();

    private boolean busy;
    private boolean spinnerReady;
    private String lastAutoText;
    private String pendingImport;
    private long startTime;
    private long startBytes;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        etUrl = findViewById(R.id.et_url);
        spMirror = findViewById(R.id.sp_mirror);
        tvRepo = findViewById(R.id.tv_repo);
        tvStatus = findViewById(R.id.tv_status);
        tvSpeed = findViewById(R.id.tv_speed);
        tvDir = findViewById(R.id.tv_dir);
        tvEmpty = findViewById(R.id.tv_empty);
        tvMirrorHint = findViewById(R.id.tv_mirror_hint);
        pb = findViewById(R.id.pb);
        cardStatus = findViewById(R.id.card_status);
        lv = findViewById(R.id.lv);
        btnImport = findViewById(R.id.btn_import);

        adapter = new HistoryAdapter();
        lv.setAdapter(adapter);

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
                toast("文件位置：内部存储 / Download/" + Downloader.DIR_NAME);
            }
        });

        lv.setOnItemClickListener(new AdapterView.OnItemClickListener() {
            public void onItemClick(AdapterView<?> parent, View view, int position, long id) {
                showItemMenu(adapter.getItem(position));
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
        loadMirrors();
        refreshHistory();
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
        ArrayAdapter<String> a = new ArrayAdapter<String>(this,
                android.R.layout.simple_spinner_item, labels);
        a.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        spinnerReady = false;
        spMirror.setAdapter(a);
        spMirror.setSelection(sel);
        spinnerReady = true;
        if (!mirrors.isEmpty()) updateMirrorHint(mirrors.get(sel));
    }

    private void updateMirrorHint(MirrorStore.Mirror m) {
        if (m.prefix.length() == 0) {
            tvMirrorHint.setText("直连 api.github.com / github.com");
        } else {
            tvMirrorHint.setText(m.prefix);
        }
        tvMirrorHint.setVisibility(View.VISIBLE);
    }

    private void quickTest() {
        final MirrorStore.Mirror m = MirrorStore.findSelected(this);
        tvMirrorHint.setVisibility(View.VISIBLE);
        tvMirrorHint.setText("测速中…");
        testPool.execute(new Runnable() {
            public void run() {
                final long ms = Net.latency(MainActivity.this,
                        m.prefix + "https://raw.githubusercontent.com/github/gitignore/main/README.md");
                ui.post(new Runnable() {
                    public void run() {
                        if (ms < 0) {
                            tvMirrorHint.setText("当前镜像不可用：" + m.label());
                        } else {
                            tvMirrorHint.setText("当前镜像 " + ms + " ms · " + m.label());
                        }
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
        if (text.equals(lastAutoText)) return;
        lastAutoText = text;
        etUrl.setText(text);
        startImport(text);
    }

    private void pasteFromClipboard() {
        ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cm == null || !cm.hasPrimaryClip()) {
            toast("剪切板是空的");
            return;
        }
        ClipData clip = cm.getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) {
            toast("剪切板是空的");
            return;
        }
        CharSequence cs = clip.getItemAt(0).coerceToText(this);
        String text = cs == null ? "" : cs.toString().trim();
        if (text.length() == 0) {
            toast("剪切板是空的");
            return;
        }
        etUrl.setText(text);
        etUrl.setSelection(text.length());
        toast("已粘贴");
    }

    private void startImport(String text) {
        if (busy) {
            toast("正在下载中，请稍候");
            return;
        }
        final Repo repo = Repo.parse(text);
        if (repo == null) {
            toast("没识别到 GitHub 仓库，示例：https://github.com/owner/repo");
            return;
        }
        if (Build.VERSION.SDK_INT < 29
                && checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                != PackageManager.PERMISSION_GRANTED) {
            pendingImport = text;
            requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, 7);
            return;
        }

        busy = true;
        btnImport.setEnabled(false);
        cardStatus.setVisibility(View.VISIBLE);
        tvRepo.setText(repo.full());
        pb.setProgress(0);
        tvStatus.setText("准备下载…");
        tvSpeed.setText("");

        startTime = System.currentTimeMillis();
        startBytes = 0;

        final String prefix = MirrorStore.findSelected(this).prefix;
        pool.execute(new Runnable() {
            public void run() {
                Downloader.run(MainActivity.this, repo, prefix, new Downloader.Cb() {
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
                                tvStatus.setText(Repo.prettySize(done)
                                        + (total > 0 ? " / " + Repo.prettySize(total) : ""));
                                long dt = System.currentTimeMillis() - startTime;
                                if (dt > 400) {
                                    double kbps = (done - startBytes) / 1024.0 / (dt / 1000.0);
                                    if (kbps > 0) tvSpeed.setText(String.format("%.0f KB/s", kbps));
                                }
                            }
                        });
                    }

                    public void onDone(final String uri, final String filename, final long size,
                                       final String branch) {
                        ui.post(new Runnable() {
                            public void run() {
                                finishDownload();
                                pb.setProgress(100);
                                tvStatus.setText("完成 · " + filename);
                                tvSpeed.setText(Repo.prettySize(size));
                                HistoryStore.Item it = new HistoryStore.Item();
                                it.filename = filename;
                                it.uri = uri;
                                it.size = size;
                                it.time = System.currentTimeMillis();
                                it.owner = repo.owner;
                                it.repo = repo.name;
                                it.branch = branch;
                                HistoryStore.add(MainActivity.this, it);
                                refreshHistory();
                                toast("已保存到 下载/" + Downloader.DIR_NAME);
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

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == 7) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                String t = pendingImport;
                pendingImport = null;
                if (t != null) startImport(t);
            } else {
                toast("没有存储权限，无法保存文件");
            }
        }
    }

    private void refreshHistory() {
        adapter.setData(HistoryStore.load(this));
        tvEmpty.setVisibility(adapter.getCount() == 0 ? View.VISIBLE : View.GONE);
    }

    private void showItemMenu(final HistoryStore.Item it) {
        final String[] actions = new String[]{"打开", "分享", "复制仓库链接", "删除记录"};
        new AlertDialog.Builder(this)
                .setTitle(it.filename)
                .setItems(actions, new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        if (which == 0) openZip(it);
                        else if (which == 1) shareZip(it);
                        else if (which == 2) {
                            ClipboardManager cm = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                            if (cm != null) {
                                cm.setPrimaryClip(ClipData.newPlainText("repo",
                                        "https://github.com/" + it.owner + "/" + it.repo));
                                toast("已复制仓库链接");
                            }
                        } else {
                            HistoryStore.removeUri(MainActivity.this, it.uri);
                            refreshHistory();
                        }
                    }
                })
                .show();
    }

    private void openZip(HistoryStore.Item it) {
        try {
            Intent i = new Intent(Intent.ACTION_VIEW);
            i.setDataAndType(Uri.parse(it.uri), "application/zip");
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(i);
        } catch (Exception e) {
            toast("没有能打开 zip 的应用，可用文件管理器打开 下载/" + Downloader.DIR_NAME);
        }
    }

    private void shareZip(HistoryStore.Item it) {
        try {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("application/zip");
            i.putExtra(Intent.EXTRA_STREAM, Uri.parse(it.uri));
            i.putExtra(Intent.EXTRA_SUBJECT, it.filename);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "分享压缩包"));
        } catch (Exception e) {
            toast("分享失败");
        }
    }

    private void toast(String msg) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }

    private class HistoryAdapter extends BaseAdapter {
        private final List<HistoryStore.Item> data = new ArrayList<HistoryStore.Item>();
        private final SimpleDateFormat fmt = new SimpleDateFormat("MM-dd HH:mm");

        public void setData(List<HistoryStore.Item> items) {
            data.clear();
            data.addAll(items);
            notifyDataSetChanged();
        }

        public int getCount() {
            return data.size();
        }

        public HistoryStore.Item getItem(int position) {
            return data.get(position);
        }

        public long getItemId(int position) {
            return position;
        }

        public View getView(int position, View convertView, ViewGroup parent) {
            View v = convertView;
            if (v == null) {
                v = LayoutInflater.from(MainActivity.this).inflate(R.layout.item_history, parent, false);
            }
            HistoryStore.Item it = data.get(position);
            TextView name = v.findViewById(R.id.tv_name);
            TextView meta = v.findViewById(R.id.tv_meta);
            name.setText(it.filename);
            String when = it.time > 0 ? fmt.format(new Date(it.time)) : "";
            meta.setText(it.owner + "/" + it.repo + " · " + it.branch + " · "
                    + Repo.prettySize(it.size) + " · " + when);
            return v;
        }
    }
}
