package com.skyler.repofetch;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.DocumentsContract;
import android.text.Editable;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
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
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {

    private static final int REQ_DIR_IMPORT = 101;
    private static final int REQ_DIR_CHANGE = 102;

    private static final int MODE_NONE = 0;
    private static final int MODE_SEARCH = 1;
    private static final int MODE_STARRED = 2;
    private static final int MODE_OWNED = 3;

    private EditText etUrl, etSearch;
    private Spinner spMirror;
    private TextView tvDirName, tvDir, tvEmpty, tvMirrorHint, tvSearchStatus, tvSearchRefresh;
    private LinearLayout llHistory, llTasks, llRepoResults;
    private View cardTasks, rowSearchStatus;
    private Button btnImport, btnRepoMore, btnRepoRetry;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService apiPool = Executors.newCachedThreadPool();
    private final ExecutorService testPool = Executors.newSingleThreadExecutor();
    private final List<MirrorStore.Mirror> mirrors = new ArrayList<MirrorStore.Mirror>();

    private DownloadManager dm;
    private boolean spinnerReady;
    private boolean appliedDark;
    private LinkTarget pendingTarget;

    private int repoMode = MODE_NONE;
    private String repoQuery = "";
    private int repoPage = 0;
    private int repoTotal = -1;
    private int repoLoaded = 0;
    private int repoReqSeq = 0;
    private boolean repoLoading = false;

    private Dialog releaseDialog;
    private int releaseDialogSeq = 0;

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
        ThemeUtil.apply(this);
        appliedDark = ThemeUtil.isDark(this);
        setContentView(R.layout.activity_main);
        dm = DownloadManager.get(this);

        etUrl = findViewById(R.id.et_url);
        etSearch = findViewById(R.id.et_search);
        spMirror = findViewById(R.id.sp_mirror);
        tvDirName = findViewById(R.id.tv_dir_name);
        tvDir = findViewById(R.id.tv_dir);
        tvEmpty = findViewById(R.id.tv_empty);
        tvMirrorHint = findViewById(R.id.tv_mirror_hint);
        tvSearchStatus = findViewById(R.id.tv_search_status);
        tvSearchRefresh = findViewById(R.id.tv_search_refresh);
        llHistory = findViewById(R.id.ll_history);
        llTasks = findViewById(R.id.ll_tasks);
        llRepoResults = findViewById(R.id.ll_repo_results);
        cardTasks = findViewById(R.id.card_tasks);
        rowSearchStatus = findViewById(R.id.row_search_status);
        btnImport = findViewById(R.id.btn_import);
        btnRepoMore = findViewById(R.id.btn_repo_more);
        btnRepoRetry = findViewById(R.id.btn_repo_retry);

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
        findViewById(R.id.btn_starred).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openTokenList(MODE_STARRED);
            }
        });
        findViewById(R.id.btn_owned).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                openTokenList(MODE_OWNED);
            }
        });
        findViewById(R.id.btn_search).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                doSearch();
            }
        });
        etSearch.setOnEditorActionListener(new TextView.OnEditorActionListener() {
            public boolean onEditorAction(TextView v, int actionId, KeyEvent event) {
                if (actionId == EditorInfo.IME_ACTION_SEARCH || actionId == EditorInfo.IME_ACTION_DONE
                        || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN)) {
                    doSearch();
                    return true;
                }
                return false;
            }
        });
        tvSearchRefresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                refreshRepos();
            }
        });
        btnRepoMore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!repoLoading && repoMode != MODE_NONE) {
                    loadRepos(repoMode, repoQuery, repoPage + 1, true);
                }
            }
        });
        btnRepoRetry.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                refreshRepos();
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
        if (releaseDialog != null) {
            try {
                releaseDialog.dismiss();
            } catch (Exception ignored) {
            }
            releaseDialog = null;
        }
        ui.removeCallbacksAndMessages(null);
        apiPool.shutdownNow();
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
                    .inflate(android.R.layout.simple_spinner_dropdown_item, parent, false);
            tv.setText(getItem(position));
            return tv;
        }
    }

    private void updateMirrorHint(MirrorStore.Mirror m) {
        String hint;
        if (m.prefix.length() == 0) {
            hint = "直连 github.com";
        } else if (m.kind == MirrorStore.KIND_DAO) {
            hint = "通用镜像（去掉 https:// 拼接）· 失败后不会自动切换，需手动换源后点重试 · " + m.prefix;
        } else {
            hint = "通用前缀镜像 · 失败后不会自动切换，需手动换源后点重试 · " + m.prefix;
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
                        if (isFinishing() || isDestroyed()) return;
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
        toast("已开始下载：" + target.title());
    }

    // ---------------- 仓库搜索 / 我 Star 的 / 我创建的 ----------------

    private void doSearch() {
        String q = etSearch.getText() == null ? "" : etSearch.getText().toString().trim();
        if (q.length() == 0) {
            toast("请输入搜索关键词");
            return;
        }
        repoQuery = q;
        loadRepos(MODE_SEARCH, q, 1, false);
    }

    private void openTokenList(final int mode) {
        if (!TokenStore.hasToken(this) || TokenStore.getLogin(this).length() == 0) {
            new AlertDialog.Builder(this)
                    .setTitle("需要先验证 GitHub Token")
                    .setMessage("「我 Star 的」和「我创建的」要用 GitHub Token 读取账号。\n\n请到设置里粘贴 Classic Token（所有权限都不勾即可），点「验证并保存」。\n\n只搜索公开仓库不需要 Token，直接在输入框输入关键词搜索即可。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface dialog, int which) {
                            startActivity(new Intent(MainActivity.this, SettingsActivity.class));
                        }
                    })
                    .show();
            return;
        }
        loadRepos(mode, "", 1, false);
    }

    private void refreshRepos() {
        if (repoMode == MODE_NONE || repoLoading) return;
        if (repoMode == MODE_SEARCH) {
            String q = etSearch.getText() == null ? "" : etSearch.getText().toString().trim();
            if (q.length() == 0) return;
            repoQuery = q;
            loadRepos(MODE_SEARCH, q, 1, false);
        } else {
            loadRepos(repoMode, "", 1, false);
        }
    }

    private void loadRepos(final int mode, final String query, final int page, final boolean append) {
        final int seq = ++repoReqSeq;
        repoLoading = true;
        rowSearchStatus.setVisibility(View.VISIBLE);
        if (!append) {
            llRepoResults.removeAllViews();
            repoLoaded = 0;
            repoPage = 0;
            repoTotal = -1;
            btnRepoMore.setVisibility(View.GONE);
            btnRepoRetry.setVisibility(View.GONE);
            tvSearchRefresh.setVisibility(View.GONE);
            tvSearchStatus.setText(mode == MODE_SEARCH ? "正在搜索…"
                    : (mode == MODE_STARRED ? "正在读取我 Star 的仓库…" : "正在读取我创建的仓库…"));
        } else {
            btnRepoMore.setEnabled(false);
            btnRepoMore.setText("加载中…");
            btnRepoRetry.setVisibility(View.GONE);
        }
        final String login = TokenStore.getLogin(this);
        final Context appCtx = getApplicationContext();
        apiPool.execute(new Runnable() {
            public void run() {
                try {
                    List<GitHubApi.Repo> list;
                    int total = -1;
                    if (mode == MODE_SEARCH) {
                        GitHubApi.SearchResult sr = GitHubApi.searchRepos(appCtx, query, page);
                        list = sr.repos;
                        total = sr.totalCount;
                    } else if (mode == MODE_STARRED) {
                        list = GitHubApi.listStarred(appCtx, login, page);
                    } else {
                        list = GitHubApi.listOwned(appCtx, login, page);
                    }
                    final List<GitHubApi.Repo> flist = list;
                    final int ftotal = total;
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || seq != repoReqSeq) return;
                            repoLoading = false;
                            repoMode = mode;
                            repoQuery = query;
                            repoPage = page;
                            rowSearchStatus.setVisibility(View.VISIBLE);
                            tvSearchRefresh.setVisibility(View.VISIBLE);
                            if (!append) {
                                llRepoResults.removeAllViews();
                                repoLoaded = 0;
                            }
                            repoLoaded += flist.size();
                            if (ftotal >= 0) repoTotal = ftotal;
                            renderRepoList(flist, append);

                            int pageSize = mode == MODE_SEARCH ? 30 : 100;
                            if (mode == MODE_SEARCH) {
                                if (repoLoaded == 0 && flist.isEmpty()) {
                                    tvSearchStatus.setText("无");
                                    btnRepoMore.setVisibility(View.GONE);
                                } else {
                                    tvSearchStatus.setText("搜索结果：共 " + repoTotal
                                            + " 个仓库（已加载 " + repoLoaded + " 个）");
                                    btnRepoMore.setVisibility(flist.size() == pageSize ? View.VISIBLE : View.GONE);
                                }
                            } else {
                                String title = mode == MODE_STARRED ? "我 Star 的" : "我创建的";
                                if (repoLoaded == 0 && flist.isEmpty()) {
                                    tvSearchStatus.setText("无");
                                    btnRepoMore.setVisibility(View.GONE);
                                } else {
                                    tvSearchStatus.setText(title + " · 已加载 " + repoLoaded + " 个公开仓库");
                                    btnRepoMore.setVisibility(flist.size() == pageSize ? View.VISIBLE : View.GONE);
                                }
                            }
                            btnRepoMore.setEnabled(true);
                            btnRepoMore.setText("加载更多");
                            btnRepoRetry.setVisibility(View.GONE);
                        }
                    });
                } catch (final Exception e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || seq != repoReqSeq) return;
                            repoLoading = false;
                            if (append) {
                                btnRepoMore.setEnabled(true);
                                btnRepoMore.setText("加载更多");
                                btnRepoMore.setVisibility(View.VISIBLE);
                                toast("加载失败：" + msg);
                            } else {
                                rowSearchStatus.setVisibility(View.VISIBLE);
                                tvSearchStatus.setText((mode == MODE_SEARCH ? "搜索失败：" : "加载失败：") + msg);
                                tvSearchRefresh.setVisibility(View.VISIBLE);
                                btnRepoMore.setVisibility(View.GONE);
                                btnRepoRetry.setVisibility(View.VISIBLE);
                            }
                        }
                    });
                }
            }
        });
    }

    private void renderRepoList(List<GitHubApi.Repo> list, boolean append) {
        LayoutInflater inf = LayoutInflater.from(this);
        for (int i = 0; i < list.size(); i++) {
            final GitHubApi.Repo r = list.get(i);
            View v = inf.inflate(R.layout.item_repo, llRepoResults, false);
            TextView name = v.findViewById(R.id.tv_repo_name);
            TextView desc = v.findViewById(R.id.tv_repo_desc);
            TextView meta = v.findViewById(R.id.tv_repo_meta);
            name.setText(r.fullName);
            if (r.description != null && r.description.trim().length() > 0) {
                desc.setText(r.description.trim());
                desc.setVisibility(View.VISIBLE);
            } else {
                desc.setVisibility(View.GONE);
            }
            StringBuilder sb = new StringBuilder();
            if (r.fork) sb.append("Fork · ");
            sb.append("★ ").append(Util.countStr(r.stars));
            if (r.language != null && r.language.length() > 0) sb.append(" · ").append(r.language);
            String date = Util.shortDate(r.updatedAt);
            if (date.length() > 0) sb.append(" · 更新 ").append(date);
            sb.append(" · 点开看 APK");
            meta.setText(sb.toString());
            v.setOnClickListener(new View.OnClickListener() {
                public void onClick(View w) {
                    showReleaseDialog(r);
                }
            });
            llRepoResults.addView(v);
        }
    }

    // ---------------- Release 弹窗（只显示 APK） ----------------

    private void showReleaseDialog(final GitHubApi.Repo repo) {
        if (releaseDialog != null) {
            try {
                releaseDialog.dismiss();
            } catch (Exception ignored) {
            }
            releaseDialog = null;
        }
        final int seq = ++releaseDialogSeq;
        final boolean[] alive = {true};
        View view = LayoutInflater.from(this).inflate(R.layout.dialog_releases, null, false);
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        d.setContentView(view);
        d.setOnDismissListener(new DialogInterface.OnDismissListener() {
            public void onDismiss(DialogInterface dialog) {
                alive[0] = false;
                if (releaseDialog == d) releaseDialog = null;
            }
        });
        TextView title = view.findViewById(R.id.tv_dialog_title);
        final TextView summary = view.findViewById(R.id.tv_dialog_summary);
        final TextView status = view.findViewById(R.id.tv_dialog_status);
        final ProgressBar pb = view.findViewById(R.id.pb_dialog);
        final View scroll = view.findViewById(R.id.sv_dialog);
        final LinearLayout ll = view.findViewById(R.id.ll_dialog_releases);
        final Button retry = view.findViewById(R.id.btn_dialog_retry);
        title.setText(repo.fullName);
        summary.setText("只显示 APK 文件（其他类型不显示）");
        view.findViewById(R.id.tv_dialog_close).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                d.dismiss();
            }
        });
        releaseDialog = d;
        d.show();
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            WindowManager.LayoutParams lp = w.getAttributes();
            lp.width = (int) (getResources().getDisplayMetrics().widthPixels * 0.94);
            lp.height = (int) (getResources().getDisplayMetrics().heightPixels * 0.86);
            w.setAttributes(lp);
        }

        retry.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                loadReleasesForDialog(d, summary, status, pb, scroll, ll, retry, repo, seq, alive);
            }
        });
        loadReleasesForDialog(d, summary, status, pb, scroll, ll, retry, repo, seq, alive);
    }

    private void loadReleasesForDialog(final Dialog d, final TextView summary, final TextView status,
                                       final ProgressBar pb, final View scroll, final LinearLayout ll,
                                       final Button retry, final GitHubApi.Repo repo, final int seq,
                                       final boolean[] alive) {
        pb.setVisibility(View.VISIBLE);
        scroll.setVisibility(View.GONE);
        retry.setVisibility(View.GONE);
        ll.removeAllViews();
        status.setVisibility(View.VISIBLE);
        status.setText("正在读取 Release（只显示 APK）…");
        summary.setText("只显示 APK 文件（其他类型不显示）");
        final Context appCtx = getApplicationContext();
        apiPool.execute(new Runnable() {
            public void run() {
                try {
                    final List<GitHubApi.Release> releases =
                            GitHubApi.listAllReleases(appCtx, repo.owner, repo.name);
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || !alive[0] || seq != releaseDialogSeq) return;
                            pb.setVisibility(View.GONE);
                            if (releases.isEmpty()) {
                                status.setVisibility(View.VISIBLE);
                                status.setText("该仓库没有 Release");
                                summary.setText("只显示 APK 文件（其他类型不显示）");
                                scroll.setVisibility(View.GONE);
                                retry.setVisibility(View.GONE);
                                return;
                            }
                            int apkCount = renderReleasesDialog(ll, d, repo, releases);
                            summary.setText("共 " + releases.size() + " 个版本 · " + apkCount
                                    + " 个 APK 文件（最新版本在最前）");
                            status.setVisibility(View.GONE);
                            pb.setVisibility(View.GONE);
                            scroll.setVisibility(View.VISIBLE);
                            retry.setVisibility(View.GONE);
                        }
                    });
                } catch (final Exception e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || !alive[0] || seq != releaseDialogSeq) return;
                            pb.setVisibility(View.GONE);
                            scroll.setVisibility(View.GONE);
                            status.setVisibility(View.VISIBLE);
                            status.setText("Release 读取失败：" + msg);
                            retry.setVisibility(View.VISIBLE);
                        }
                    });
                }
            }
        });
    }

    private int renderReleasesDialog(LinearLayout ll, final Dialog dialog, final GitHubApi.Repo repo,
                                     List<GitHubApi.Release> releases) {
        LayoutInflater inf = LayoutInflater.from(this);
        int totalApk = 0;
        for (int i = 0; i < releases.size(); i++) {
            final GitHubApi.Release rel = releases.get(i);
            View rv = inf.inflate(R.layout.item_release, ll, false);
            TextView title = rv.findViewById(R.id.tv_release_title);
            TextView meta = rv.findViewById(R.id.tv_release_meta);
            LinearLayout llAssets = rv.findViewById(R.id.ll_assets);

            String tag = rel.tagName == null ? "" : rel.tagName.trim();
            String nm = rel.name == null ? "" : rel.name.trim();
            String version = tag.length() > 0 ? tag : (nm.length() > 0 ? nm : "未命名版本");
            title.setText(version);

            List<GitHubApi.Asset> apkAssets = new ArrayList<GitHubApi.Asset>();
            for (int j = 0; j < rel.assets.size(); j++) {
                GitHubApi.Asset a = rel.assets.get(j);
                if (a.name != null && a.name.toLowerCase(Locale.US).endsWith(".apk")) {
                    apkAssets.add(a);
                }
            }
            totalApk += apkAssets.size();

            StringBuilder sb = new StringBuilder();
            if (nm.length() > 0 && !nm.equals(tag)) sb.append(nm).append(" · ");
            String date = Util.shortDate(rel.publishedAt);
            if (date.length() > 0) sb.append(date).append(" · ");
            if (rel.prerelease) sb.append("预发布 · ");
            sb.append(apkAssets.size()).append(" 个 APK");
            meta.setText(sb.toString());

            if (apkAssets.isEmpty()) {
                TextView none = new TextView(this);
                none.setText("该版本没有 APK 文件");
                none.setTextColor(Util.color(this, R.attr.tSub));
                none.setTextSize(11);
                none.setPadding(0, dp(6), 0, 0);
                llAssets.addView(none);
            } else {
                for (int j = 0; j < apkAssets.size(); j++) {
                    final GitHubApi.Asset a = apkAssets.get(j);
                    View av = inf.inflate(R.layout.item_asset, llAssets, false);
                    TextView an = av.findViewById(R.id.tv_asset_name);
                    TextView as = av.findViewById(R.id.tv_asset_size);
                    an.setText(a.name);
                    as.setText(Util.prettySize(a.size));
                    av.setOnClickListener(new View.OnClickListener() {
                        public void onClick(View w) {
                            startAssetDownload(dialog, repo, rel, a);
                        }
                    });
                    llAssets.addView(av);
                }
            }
            ll.addView(rv);
        }
        return totalApk;
    }

    private void startAssetDownload(Dialog dialog, GitHubApi.Repo repo, GitHubApi.Release rel, GitHubApi.Asset a) {
        String url = a.downloadUrl;
        LinkTarget t = LinkTarget.parse(url);
        if (t == null) {
            String fallback = "https://github.com/" + repo.owner + "/" + repo.name
                    + "/releases/download/" + Uri.encode(rel.tagName == null ? "" : rel.tagName, "/")
                    + "/" + Uri.encode(a.name);
            t = LinkTarget.parse(fallback);
        }
        if (t == null) {
            toast("无法识别这个 APK 的下载链接");
            return;
        }
        if (!Prefs.hasDir(this)) {
            if (dialog != null) dialog.dismiss();
            pendingTarget = t;
            showNeedDirDialog();
            return;
        }
        startTask(t);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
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
                text = "下载中 · " + Util.prettySize(t.done)
                        + (t.total > 0 ? " / " + Util.prettySize(t.total) : "")
                        + (t.segmented ? " · 8 线程" : " · 单线程");
                long[] prev = speedTrack.get(t.id);
                if (prev != null && now > prev[1] && t.done >= prev[0]) {
                    double bps = (t.done - prev[0]) * 1000.0 / (now - prev[1]);
                    if (bps >= 1) row.speed.setText(Util.prettySize((long) bps) + "/s");
                    else row.speed.setText("");
                } else {
                    row.speed.setText("");
                }
                speedTrack.put(t.id, new long[]{t.done, now});
            } else if (DownloadManager.PAUSED.equals(status)) {
                text = "已暂停 · " + Util.prettySize(t.done)
                        + (t.total > 0 ? " / " + Util.prettySize(t.total) : "")
                        + " · 点「继续」续传";
                row.speed.setText("");
                speedTrack.remove(t.id);
            } else {
                text = "失败：" + (t.error == null || t.error.length() == 0 ? "未知错误" : t.error);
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
                    | Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION);
            if (android.os.Build.VERSION.SDK_INT >= 26) {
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
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show();
    }
}