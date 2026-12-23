package com.skyler.repofetch;

import android.app.Activity;
import android.app.AlertDialog;
import android.app.Dialog;
import android.content.Context;
import android.content.DialogInterface;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 独立的 GitHub 仓库搜索页：
 * - 搜索范围：全范围（GitHub 搜索 API）/ 我 Star 的（读取全部公开仓库）/ 我创建的（读取全部公开仓库）
 * - 点仓库弹 Release 弹窗，只显示 APK，点 APK 直接下载
 */
public class RepoSearchActivity extends Activity {

    private static final int SCOPE_ALL = 0;
    private static final int SCOPE_STARRED = 1;
    private static final int SCOPE_OWNED = 2;
    private static final int REQ_DIR_IMPORT = 103;
    private static final int MAX_SCOPE_PAGES = 30;

    private EditText etSearch;
    private Button btnScopeStarred, btnScopeOwned, btnScopeAll, btnSearch, btnRefresh, btnMore, btnRetry;
    private TextView tvStatus;
    private LinearLayout llResults;
    private ProgressBar pbSearch;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private final ExecutorService apiPool = Executors.newCachedThreadPool();
    private DownloadManager dm;

    private int scope = SCOPE_ALL;
    private volatile int reqSeq = 0;
    private boolean loading = false;

    private final List<GitHubApi.Repo> scopeRepos = new ArrayList<GitHubApi.Repo>();
    private boolean scopeLoaded = false;
    private boolean scopeTruncated = false;

    private int repoPage = 0;
    private int repoTotal = -1;
    private int repoLoaded = 0;
    private String repoQuery = "";

    private Dialog releaseDialog;
    private int releaseDialogSeq = 0;

    private boolean appliedDark;
    private LinkTarget pendingTarget;

    private static class Ranked {
        GitHubApi.Repo repo;
        int score;
        int index;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TokenStore.migrateLegacy(this, null);
        ThemeUtil.apply(this);
        appliedDark = ThemeUtil.isDark(this);
        setContentView(R.layout.activity_repo_search);
        ThemeUtil.installBackdrop(this);
        dm = DownloadManager.get(this);

        etSearch = findViewById(R.id.et_search);
        Util.bindClear(etSearch, findViewById(R.id.btn_clear_search));
        btnScopeStarred = findViewById(R.id.btn_scope_starred);
        btnScopeOwned = findViewById(R.id.btn_scope_owned);
        btnScopeAll = findViewById(R.id.btn_scope_all);
        btnSearch = findViewById(R.id.btn_search);
        btnRefresh = findViewById(R.id.btn_search_refresh);
        btnMore = findViewById(R.id.btn_repo_more);
        btnRetry = findViewById(R.id.btn_repo_retry);
        tvStatus = findViewById(R.id.tv_search_status);
        llResults = findViewById(R.id.ll_repo_results);
        pbSearch = findViewById(R.id.pb_search);

        findViewById(R.id.btn_search_back).setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                finish();
            }
        });
        btnScopeStarred.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onScopeClicked(SCOPE_STARRED);
            }
        });
        btnScopeOwned.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onScopeClicked(SCOPE_OWNED);
            }
        });
        btnScopeAll.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                onScopeClicked(SCOPE_ALL);
            }
        });
        btnSearch.setOnClickListener(new View.OnClickListener() {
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
        btnRefresh.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (loading) return;
                if (scope == SCOPE_ALL) {
                    String q = currentQuery();
                    if (q.length() == 0) {
                        toast("请输入搜索关键词");
                        return;
                    }
                    loadGlobal(q, 1, false);
                } else {
                    loadScope(scope);
                }
            }
        });
        btnMore.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (!loading && scope == SCOPE_ALL && repoQuery.length() > 0) {
                    loadGlobal(repoQuery, repoPage + 1, true);
                }
            }
        });
        btnRetry.setOnClickListener(new View.OnClickListener() {
            public void onClick(View v) {
                if (loading) return;
                if (scope == SCOPE_ALL) {
                    String q = currentQuery();
                    if (q.length() == 0) {
                        toast("请输入搜索关键词");
                        return;
                    }
                    loadGlobal(q, 1, false);
                } else {
                    loadScope(scope);
                }
            }
        });

        updateScopeButtons();
        setStatus("当前范围：全部 GitHub 公开仓库（输入关键词后点「搜索」）",
                Util.color(this, R.attr.tSub), false);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (ThemeUtil.isDark(this) != appliedDark) {
            recreate();
        }
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        reqSeq++;
        if (releaseDialog != null) {
            try {
                releaseDialog.dismiss();
            } catch (Exception ignored) {
            }
            releaseDialog = null;
        }
        ui.removeCallbacksAndMessages(null);
        apiPool.shutdownNow();
    }

    private String currentQuery() {
        return etSearch.getText() == null ? "" : etSearch.getText().toString().trim();
    }

    private void styleScope(Button b, boolean selected) {
        b.setBackgroundResource(selected ? R.drawable.bg_glass_lens_ripple : R.drawable.bg_glass_tab_item);
        b.setTextColor(Util.color(this, selected ? R.attr.tText : R.attr.tSub));
        b.setTypeface(Typeface.create("sans-serif-medium", selected ? Typeface.BOLD : Typeface.NORMAL));
    }

    private void updateScopeButtons() {
        styleScope(btnScopeStarred, scope == SCOPE_STARRED);
        styleScope(btnScopeOwned, scope == SCOPE_OWNED);
        styleScope(btnScopeAll, scope == SCOPE_ALL);
    }

    private void onScopeClicked(int newScope) {
        if (newScope == SCOPE_ALL) {
            reqSeq++;
            loading = false;
            scope = SCOPE_ALL;
            scopeLoaded = false;
            scopeTruncated = false;
            scopeRepos.clear();
            llResults.removeAllViews();
            btnMore.setVisibility(View.GONE);
            btnRetry.setVisibility(View.GONE);
            btnRefresh.setVisibility(View.GONE);
            updateScopeButtons();
            // 点「全范围」不发起读取，只切换搜索范围
            setStatus("当前范围：全部 GitHub 公开仓库（输入关键词后点「搜索」）",
                    Util.color(this, R.attr.tSub), false);
            return;
        }
        if (!TokenStore.hasToken(this) || TokenStore.getLogin(this).length() == 0) {
            showTokenNeeded();
            return;
        }
        if (scope == newScope && loading) {
            toast("正在读取列表，请稍候…");
            return;
        }
        scope = newScope;
        updateScopeButtons();
        loadScope(newScope);
    }

    private void showTokenNeeded() {
        new AlertDialog.Builder(this)
                .setTitle("需要先验证 GitHub Token")
                .setMessage("「我 Star 的」和「我创建的」要用 GitHub Token 读取账号。\n\n请到设置里粘贴 Classic Token（所有权限都不勾即可），点「验证并保存」。\n\n只搜索公开仓库不需要 Token，直接点「全范围」输入关键词搜索即可。")
                .setNegativeButton("取消", null)
                .setPositiveButton("去设置", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        startActivity(new Intent(RepoSearchActivity.this, SettingsActivity.class));
                    }
                })
                .show();
    }

    private void loadScope(final int targetScope) {
        if (!TokenStore.hasToken(this) || TokenStore.getLogin(this).length() == 0) {
            showTokenNeeded();
            return;
        }
        final String login = TokenStore.getLogin(this);
        final int seq = ++reqSeq;
        scope = targetScope;
        updateScopeButtons();
        loading = true;
        scopeLoaded = false;
        scopeTruncated = false;
        scopeRepos.clear();
        llResults.removeAllViews();
        btnMore.setVisibility(View.GONE);
        btnRetry.setVisibility(View.GONE);
        btnRefresh.setVisibility(View.GONE);
        final String prefix = targetScope == SCOPE_STARRED ? "正在读取我 Star 的仓库" : "正在读取我创建的仓库";
        showLoading(prefix + "…");
        final Context appCtx = getApplicationContext();
        apiPool.execute(new Runnable() {
            public void run() {
                try {
                    final List<GitHubApi.Repo> all = new ArrayList<GitHubApi.Repo>();
                    boolean truncated = false;
                    for (int p = 1; p <= MAX_SCOPE_PAGES; p++) {
                        if (seq != reqSeq) return;
                        GitHubApi.RepoPage page = targetScope == SCOPE_STARRED
                                ? GitHubApi.listStarred(appCtx, login, p)
                                : GitHubApi.listOwned(appCtx, login, p);
                        if (page != null) all.addAll(page.repos);
                        final int count = all.size();
                        if (seq == reqSeq) {
                            ui.post(new Runnable() {
                                public void run() {
                                    if (!isFinishing() && !isDestroyed() && seq == reqSeq) {
                                        showLoading(prefix + "（已读取 " + count + " 个）…");
                                    }
                                }
                            });
                        }
                        if (page == null || page.rawCount < 100) break;
                        if (p == MAX_SCOPE_PAGES) truncated = true;
                    }
                    final boolean ftrunc = truncated;
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || seq != reqSeq) return;
                            loading = false;
                            scopeRepos.clear();
                            scopeRepos.addAll(all);
                            scopeLoaded = true;
                            scopeTruncated = ftrunc;
                            btnRefresh.setVisibility(View.VISIBLE);
                            btnRetry.setVisibility(View.GONE);
                            btnMore.setVisibility(View.GONE);
                            String q = currentQuery();
                            if (q.length() > 0) {
                                applyScopeFilter(q);
                            } else {
                                renderScopeAll();
                            }
                        }
                    });
                } catch (final Exception e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || seq != reqSeq) return;
                            loading = false;
                            scopeLoaded = false;
                            setStatus((targetScope == SCOPE_STARRED ? "读取我 Star 的失败：" : "读取我创建的失败：") + msg,
                                    Util.color(RepoSearchActivity.this, R.attr.tDanger), true);
                            btnRefresh.setVisibility(View.VISIBLE);
                            btnRetry.setVisibility(View.VISIBLE);
                            btnMore.setVisibility(View.GONE);
                        }
                    });
                }
            }
        });
    }

    private void renderScopeAll() {
        llResults.removeAllViews();
        String label = scope == SCOPE_STARRED ? "我 Star 的" : "我创建的";
        btnRefresh.setVisibility(View.VISIBLE);
        btnRetry.setVisibility(View.GONE);
        btnMore.setVisibility(View.GONE);
        if (scopeRepos.isEmpty()) {
            setStatus("无", Util.color(this, R.attr.tSub), false);
            return;
        }
        renderRepoList(scopeRepos, false);
        String extra = scopeTruncated ? "（仅加载前 " + (MAX_SCOPE_PAGES * 100) + " 个）" : "";
        setStatus(label + " · 共 " + scopeRepos.size() + " 个公开仓库" + extra,
                Util.color(this, R.attr.tSub), false);
    }

    private void applyScopeFilter(String query) {
        if (!scopeLoaded) return;
        llResults.removeAllViews();
        String q = query == null ? "" : query.trim();
        if (q.length() == 0) {
            renderScopeAll();
            return;
        }
        String key = q.toLowerCase(Locale.US);
        List<Ranked> ranked = new ArrayList<Ranked>();
        for (int i = 0; i < scopeRepos.size(); i++) {
            GitHubApi.Repo r = scopeRepos.get(i);
            int score = scoreRepo(r, key);
            if (score >= 0) {
                Ranked x = new Ranked();
                x.repo = r;
                x.score = score;
                x.index = i;
                ranked.add(x);
            }
        }
        Collections.sort(ranked, new Comparator<Ranked>() {
            public int compare(Ranked a, Ranked b) {
                if (a.score != b.score) return b.score - a.score;
                if (a.repo.stars != b.repo.stars) return b.repo.stars - a.repo.stars;
                return a.index - b.index;
            }
        });
        btnRefresh.setVisibility(View.VISIBLE);
        btnRetry.setVisibility(View.GONE);
        btnMore.setVisibility(View.GONE);
        String label = scope == SCOPE_STARRED ? "我 Star 的" : "我创建的";
        if (ranked.isEmpty()) {
            setStatus("无", Util.color(this, R.attr.tSub), false);
            return;
        }
        List<GitHubApi.Repo> hits = new ArrayList<GitHubApi.Repo>();
        for (int i = 0; i < ranked.size(); i++) hits.add(ranked.get(i).repo);
        renderRepoList(hits, false);
        setStatus(label + " · 匹配 " + hits.size() + " / 共 " + scopeRepos.size() + " 个公开仓库",
                Util.color(this, R.attr.tSub), false);
    }

    private int scoreRepo(GitHubApi.Repo r, String key) {
        String full = r.fullName == null ? "" : r.fullName.toLowerCase(Locale.US);
        String name = r.name == null ? "" : r.name.toLowerCase(Locale.US);
        String desc = r.description == null ? "" : r.description.toLowerCase(Locale.US);
        String lang = r.language == null ? "" : r.language.toLowerCase(Locale.US);
        if (full.equals(key) || name.equals(key)) return 100;
        if (full.startsWith(key) || name.startsWith(key)) return 90;
        int idxName = name.indexOf(key);
        if (idxName >= 0) return 82 - Math.min(idxName, 20);
        int idxFull = full.indexOf(key);
        if (idxFull >= 0) return 72 - Math.min(idxFull, 20);
        if (desc.contains(key)) return 48;
        if (lang.contains(key)) return 36;
        return -1;
    }

    private void doSearch() {
        String q = currentQuery();
        if (q.length() == 0) {
            toast("请输入搜索关键词");
            return;
        }
        if (scope == SCOPE_ALL) {
            loadGlobal(q, 1, false);
            return;
        }
        if (!TokenStore.hasToken(this) || TokenStore.getLogin(this).length() == 0) {
            showTokenNeeded();
            return;
        }
        if (!scopeLoaded) {
            if (loading) {
                toast("正在读取列表，请稍候…");
                return;
            }
            loadScope(scope);
            return;
        }
        applyScopeFilter(q);
    }

    private void loadGlobal(final String query, final int pageNum, final boolean append) {
        final int seq = ++reqSeq;
        loading = true;
        repoQuery = query;
        if (!append) {
            llResults.removeAllViews();
            repoLoaded = 0;
            repoPage = 0;
            repoTotal = -1;
            btnMore.setVisibility(View.GONE);
            btnRetry.setVisibility(View.GONE);
            btnRefresh.setVisibility(View.GONE);
        } else {
            btnMore.setEnabled(false);
            btnMore.setText("加载中…");
            btnRetry.setVisibility(View.GONE);
        }
        showLoading(append ? "正在加载更多…" : "正在搜索 GitHub 公开仓库…");
        final Context appCtx = getApplicationContext();
        apiPool.execute(new Runnable() {
            public void run() {
                try {
                    final GitHubApi.SearchResult sr = GitHubApi.searchRepos(appCtx, query, pageNum);
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || seq != reqSeq) return;
                            loading = false;
                            repoPage = pageNum;
                            repoTotal = sr.totalCount;
                            repoLoaded += sr.repos.size();
                            renderRepoList(sr.repos, append);
                            btnRefresh.setVisibility(View.VISIBLE);
                            btnRetry.setVisibility(View.GONE);
                            btnMore.setEnabled(true);
                            btnMore.setText("加载更多");
                            if (repoLoaded == 0 && sr.repos.isEmpty()) {
                                setStatus("无", Util.color(RepoSearchActivity.this, R.attr.tSub), false);
                                btnMore.setVisibility(View.GONE);
                            } else {
                                setStatus("搜索结果：共 " + repoTotal + " 个公开仓库（已加载 " + repoLoaded + " 个）",
                                        Util.color(RepoSearchActivity.this, R.attr.tSub), false);
                                btnMore.setVisibility(sr.rawCount == 30 ? View.VISIBLE : View.GONE);
                            }
                        }
                    });
                } catch (final Exception e) {
                    final String msg = e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
                    ui.post(new Runnable() {
                        public void run() {
                            if (isFinishing() || isDestroyed() || seq != reqSeq) return;
                            loading = false;
                            btnRefresh.setVisibility(View.VISIBLE);
                            if (append) {
                                btnMore.setEnabled(true);
                                btnMore.setText("加载更多");
                                btnMore.setVisibility(View.VISIBLE);
                                setStatus("加载更多失败：" + msg,
                                        Util.color(RepoSearchActivity.this, R.attr.tDanger), true);
                            } else {
                                setStatus("搜索失败：" + msg,
                                        Util.color(RepoSearchActivity.this, R.attr.tDanger), true);
                                btnMore.setVisibility(View.GONE);
                                btnRetry.setVisibility(View.VISIBLE);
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
            View v = inf.inflate(R.layout.item_repo, llResults, false);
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
            llResults.addView(v);
        }
    }

    private void setStatus(String text, int color, boolean bold) {
        if (pbSearch != null) pbSearch.setVisibility(View.GONE);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvStatus.setText(text);
        tvStatus.setTextColor(color);
        tvStatus.setTypeface(null, bold ? Typeface.BOLD : Typeface.NORMAL);
    }

    private void showLoading(String text) {
        pbSearch.setVisibility(View.VISIBLE);
        tvStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tvStatus.setText(text);
        tvStatus.setTextColor(Util.color(this, R.attr.tAccent));
        tvStatus.setTypeface(null, Typeface.BOLD);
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
        startTask(t, dialog);
    }

    private void showNeedDirDialog() {
        new AlertDialog.Builder(this)
                .setTitle("还没选择下载位置")
                .setMessage("下载前先选一个文件夹，之后会一直用它。如果选不到 Download 目录，先新建一个文件夹再选。")
                .setNegativeButton("取消", new DialogInterface.OnClickListener() {
                    public void onClick(DialogInterface dialog, int which) {
                        pendingTarget = null;
                    }
                })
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
        if (requestCode != REQ_DIR_IMPORT) return;
        if (resultCode == RESULT_OK && data != null && data.getData() != null) {
            Uri uri = data.getData();
            try {
                getContentResolver().takePersistableUriPermission(uri,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            Prefs.setDir(this, uri.toString(), Util.dirName(uri));
            toast("下载位置已保存");
            if (pendingTarget != null) {
                LinkTarget t = pendingTarget;
                pendingTarget = null;
                startTask(t);
            }
        } else {
            toast("没有选择文件夹");
            pendingTarget = null;
        }
    }

    private void startTask(LinkTarget target) {
        startTask(target, null);
    }

    private void startTask(LinkTarget target, Dialog dialog) {
        if (!Prefs.hasDir(this)) {
            pendingTarget = target;
            showNeedDirDialog();
            return;
        }
        MirrorStore.Mirror m = MirrorStore.findSelected(this);
        dm.start(target, m, Prefs.dirUri(this));
        String msg = "已添加下载 · " + target.title();
        if (dialog != null && dialog.isShowing()) GlassToast.show(dialog, msg);
        else toast(msg);
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density + 0.5f);
    }

    private void toast(String msg) {
        GlassToast.show(this, msg);
    }
}
