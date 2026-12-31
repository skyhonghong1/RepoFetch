package com.skyler.repofetch.ui;

import android.app.AlertDialog;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.skyler.repofetch.GitHubApi;
import com.skyler.repofetch.R;
import com.skyler.repofetch.core.Repo;

import java.util.ArrayList;
import java.util.List;

final class SearchPage {
    private static final int ALL = 0, STARRED = 1, OWNED = 2;
    final LinearLayout view;
    private final MainActivity a;
    private final EditText input;
    private final Kit.Segmented scopes;
    private final TextView status, footer;
    private final List<Repo> shown = new ArrayList<>(), account = new ArrayList<>();
    private int scope = ALL, nextPage = 1, total;
    /** 递增即作废旧请求。 */
    private volatile int generation;
    private boolean loading, capped;
    private String query = "";
    private Runnable retry;

    SearchPage(MainActivity a) {
        this.a = a;
        view = Kit.col(a);
        int p = Kit.dp(a, 16);
        view.setPadding(p, Kit.dp(a, 8), p, 0);
        view.addView(Kit.topBar(a, "搜索仓库", v -> a.show(MainActivity.HOME)));

        LinearLayout line = Kit.row(a);
        EditText[] e = new EditText[1];
        line.addView(Kit.input(a, "仓库名、关键词…", e), Kit.weight(1));
        input = e[0];
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEARCH);
        input.setOnEditorActionListener((v, id, ev) -> {
            submit();
            return true;
        });
        line.addView(Kit.button(a, "搜索", Kit.FILLED, v -> submit()), Kit.wrap(a, 8));
        view.addView(line, Kit.full(a, 8));

        scopes = new Kit.Segmented(a, new String[]{"全范围", "我 Star 的", "我创建的"}, this::pick);
        scopes.select(ALL);
        view.addView(scopes.view, Kit.full(a, 10));

        LinearLayout info = Kit.row(a);
        status = Kit.text(a, "输入关键词搜索公开仓库", 12, R.color.muted, false);
        info.addView(status, Kit.weight(1));
        info.addView(Kit.button(a, "刷新", Kit.GHOST, v -> refreshResults()));
        view.addView(info, Kit.full(a, 4));

        ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        footer = Kit.button(a, "", Kit.TONAL, v -> { if (retry != null) retry.run(); });
        LinearLayout foot = Kit.col(a);
        foot.addView(footer, Kit.full(a, 8));
        Kit.gap(foot, 32);
        list.addFooterView(foot, null, false);
        footer.setVisibility(View.GONE);
        list.setAdapter(adapter);
        view.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return shown.size(); }
        @Override public Object getItem(int i) { return shown.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View reuse, ViewGroup parent) {
            LinearLayout outer = (LinearLayout) reuse;
            if (outer == null) {
                outer = Kit.col(a);
                outer.setPadding(0, Kit.dp(a, 4), 0, Kit.dp(a, 4));
                LinearLayout c = Kit.card(a);
                c.addView(Kit.oneLine(Kit.text(a, "", 15, R.color.ink, true)));
                TextView d = Kit.text(a, "", 13, R.color.muted, false);
                d.setMaxLines(2);
                c.addView(d, Kit.full(a, 4));
                c.addView(Kit.text(a, "", 12, R.color.primary, true), Kit.full(a, 8));
                outer.addView(c, Kit.full(a, 0));
            }
            LinearLayout c = (LinearLayout) outer.getChildAt(0);
            Repo r = shown.get(i);
            ((TextView) c.getChildAt(0)).setText(r.fullName);
            ((TextView) c.getChildAt(1)).setText(r.description.isEmpty() ? "暂无描述" : r.description);
            ((TextView) c.getChildAt(2)).setText("★ " + r.stars + (r.language.isEmpty() ? "" : "   ● " + r.language));
            c.setOnClickListener(v -> {
                a.hideKeyboard();
                new ReleaseSheet(a, r).show();
            });
            return outer;
        }
    };

    private void cancel() {
        generation++;
        loading = false;
    }

    void destroy() { cancel(); }

    private void footer(String label, Runnable action) {
        retry = action;
        footer.setText(label);
        footer.setVisibility(label == null ? View.GONE : View.VISIBLE);
    }

    private void reset() {
        cancel();
        shown.clear();
        adapter.notifyDataSetChanged();
        footer(null, null);
    }

    private void pick(int which) {
        if (which != ALL && a.app.store.get("login").isEmpty()) {
            a.notices.track(new AlertDialog.Builder(a).setTitle("需要 GitHub Token")
                    .setMessage("读取你的 Star 和仓库需要先在设置中验证 Token。")
                    .setNegativeButton("取消", null)
                    .setPositiveButton("去设置", (d, w) -> a.show(MainActivity.SETTINGS)).show());
            return;
        }
        boolean changed = which != scope;
        scope = which;
        scopes.select(which);
        if (which == ALL) {
            if (changed) {
                reset();
                status.setText("全范围：点击“搜索”查找公开仓库");
            }
        } else {
            loadAccount();
        }
    }

    private void submit() {
        a.hideKeyboard();
        query = input.getText().toString();
        if (scope != ALL) {
            if (a.app.store.get("login").isEmpty()) pick(scope);
            else if (loading) a.notice("仍在读取，完成后自动按关键词过滤");
            else if (account.isEmpty()) loadAccount();
            else filter();
            return;
        }
        if (query.trim().isEmpty()) {
            a.notice("请输入关键词");
            return;
        }
        reset();
        nextPage = 1;
        searchPage();
    }

    private void refreshResults() {
        if (scope != ALL) loadAccount();
        else submit();
    }

    private void searchPage() {
        final int gen = ++generation;
        final String q = query;
        final int page = nextPage;
        loading = true;
        status.setText("搜索中…");
        footer(null, null);
        a.app.io.execute(() -> {
            try {
                GitHubApi.Page r = a.app.api.search(q, page);
                a.app.main.post(() -> {
                    if (gen != generation) return;
                    loading = false;
                    total = r.total;
                    shown.addAll(r.repos);
                    nextPage = page + 1;
                    adapter.notifyDataSetChanged();
                    status.setText(shown.isEmpty() ? "无 · 共 " + total + " 个公开仓库，已加载 0"
                            : "共 " + total + " 个公开仓库，已加载 " + shown.size());
                    // 搜索接口最多返回前 1000 条
                    if (!r.repos.isEmpty() && shown.size() < Math.min(total, 1000)) footer("加载更多", this::searchPage);
                });
            } catch (Exception e) {
                a.app.main.post(() -> {
                    if (gen != generation) return;
                    loading = false;
                    status.setText("搜索失败：" + e.getMessage());
                    footer("重试", this::searchPage);
                });
            }
        });
    }

    private void loadAccount() {
        reset();
        account.clear();
        capped = false;
        final int gen = ++generation;
        final boolean starred = scope == STARRED;
        query = input.getText().toString();
        loading = true;
        status.setText("正在读取…已读取 0 个");
        a.app.io.execute(() -> {
            try {
                int[] raw = new int[1];
                for (int page = 1; page <= 30 && gen == generation; page++) {
                    List<Repo> part = a.app.api.accountPage(starred, page, raw);
                    final boolean cap = page == 30 && raw[0] == 100;
                    a.app.main.post(() -> {
                        if (gen != generation) return;
                        account.addAll(part);
                        capped = cap;
                        status.setText("正在读取…已读取 " + account.size() + " 个");
                    });
                    if (raw[0] < 100) break;
                }
                a.app.main.post(() -> {
                    if (gen != generation) return;
                    loading = false;
                    filter();
                });
            } catch (Exception e) {
                a.app.main.post(() -> {
                    if (gen != generation) return;
                    loading = false;
                    status.setText("读取失败：" + e.getMessage());
                    footer("重试", this::loadAccount);
                });
            }
        });
    }

    private void filter() {
        shown.clear();
        shown.addAll(Repo.rank(account, query));
        adapter.notifyDataSetChanged();
        status.setText((shown.isEmpty() ? "无 · " : "") + "匹配 " + shown.size() + " / 共 " + account.size()
                + " 个公开仓库" + (capped ? " · 仅加载前 3000 个" : ""));
    }
}
