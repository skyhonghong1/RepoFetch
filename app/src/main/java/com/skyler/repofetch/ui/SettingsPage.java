package com.skyler.repofetch.ui;

import android.app.AlertDialog;
import android.text.InputType;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.skyler.repofetch.R;
import com.skyler.repofetch.core.Mirror;

import java.net.HttpURLConnection;
import java.net.Proxy;
import java.net.URL;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

final class SettingsPage {
    /** 测速探针：一个很小的真实 Release 文件。 */
    private static final String PROBE =
            "https://github.com/cli/cli/releases/download/v2.40.0/gh_2.40.0_checksums.txt";

    final ScrollView view;
    private final MainActivity a;
    private final TextView folder, summary, testButton, proxyState, proxyButton, account, clearToken;
    private final LinearLayout mirrorList;
    private final EditText host, port, token;
    /** prefix -> 毫秒；-1 连接失败；-2 测试中 */
    private final Map<String, Long> latency = new HashMap<>();
    private boolean testing, dragging;

    SettingsPage(MainActivity a) {
        this.a = a;
        view = new ScrollView(a);
        LinearLayout page = Kit.col(a);
        int p = Kit.dp(a, 16);
        page.setPadding(p, Kit.dp(a, 8), p, Kit.dp(a, 48));
        view.addView(page);
        page.addView(Kit.topBar(a, "设置", v -> a.show(MainActivity.HOME)));

        LinearLayout c = section(page, "下载位置");
        folder = Kit.text(a, "", 14, R.color.ink, false);
        c.addView(folder, Kit.full(a, 6));
        c.addView(Kit.button(a, "选择文件夹", Kit.TONAL, v -> a.pickDirectory()), Kit.full(a, 10));

        c = section(page, "下载线程数");
        c.addView(Kit.text(a, "对新开始或继续的任务生效。镜像拒绝过多连接时会自动减少。", 12, R.color.muted, false));
        final int[] choices = {8, 16, 32};
        final Kit.Segmented[] threads = new Kit.Segmented[1];
        threads[0] = new Kit.Segmented(a, new String[]{"8", "16", "32"}, i -> {
            a.app.store.setConnections(choices[i]);
            threads[0].select(i);
        });
        int current = a.app.store.connections();
        threads[0].select(current == 8 ? 0 : current == 16 ? 1 : 2);
        c.addView(threads[0].view, Kit.full(a, 8));

        c = section(page, "下载线路");
        c.addView(Kit.text(a, "点按选用 · 长按拖动排序", 12, R.color.muted, false));
        mirrorList = Kit.col(a);
        c.addView(mirrorList, Kit.full(a, 6));
        summary = Kit.text(a, "", 13, R.color.primary, true);
        c.addView(summary, Kit.full(a, 8));
        testButton = Kit.button(a, "同时测试全部延迟", Kit.FILLED, v -> testAll());
        c.addView(testButton, Kit.full(a, 8));
        EditText[] e = new EditText[1];
        c.addView(Kit.text(a, "添加镜像", 14, R.color.ink, true), Kit.full(a, 18));
        c.addView(Kit.input(a, "名称（可留空）", e), Kit.full(a, 8));
        final EditText name = e[0];
        name.setSingleLine(true);
        c.addView(Kit.input(a, "前缀 https://…（留空为直连）", e), Kit.full(a, 8));
        final EditText prefix = e[0];
        prefix.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        c.addView(Kit.button(a, "添加", Kit.TONAL, v -> {
            List<Mirror> list = a.app.store.mirrors();
            String error = Mirror.validate(prefix.getText().toString(), list);
            if (error != null) {
                a.notice(error);
                return;
            }
            int directAt = 0;
            while (!list.get(directAt).direct()) directAt++;
            list.add(directAt, new Mirror(name.getText().toString(), prefix.getText().toString(), false));
            a.app.store.setMirrors(list);
            name.setText("");
            prefix.setText("");
            a.hideKeyboard();
            a.notice("镜像已添加");
            renderMirrors();
        }), Kit.full(a, 8));

        c = section(page, "HTTP 代理");
        LinearLayout line = Kit.row(a);
        line.addView(Kit.input(a, "地址", e), Kit.weight(2));
        host = e[0];
        host.setSingleLine(true);
        LinearLayout.LayoutParams pp = Kit.weight(1);
        pp.leftMargin = Kit.dp(a, 8);
        line.addView(Kit.input(a, "端口", e), pp);
        port = e[0];
        port.setInputType(InputType.TYPE_CLASS_NUMBER);
        host.setText(a.app.store.proxyHost());
        port.setText(String.valueOf(a.app.store.proxyPort()));
        c.addView(line, Kit.full(a, 8));
        proxyState = Kit.text(a, "", 13, R.color.muted, true);
        c.addView(proxyState, Kit.full(a, 8));
        proxyButton = Kit.button(a, "", Kit.FILLED, v -> toggleProxy());
        c.addView(proxyButton, Kit.full(a, 8));

        c = section(page, "GitHub Token");
        account = Kit.text(a, "", 13, R.color.ink, false);
        c.addView(account, Kit.full(a, 6));
        c.addView(Kit.input(a, "粘贴 Token（建议不勾选任何权限）", e), Kit.full(a, 10));
        token = e[0];
        token.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        c.addView(Kit.button(a, "验证并保存", Kit.FILLED, this::verify), Kit.full(a, 8));
        clearToken = Kit.button(a, "清除 Token", Kit.DANGER, v -> Kit.confirm(a, "清除 Token",
                "清除后需重新验证才能读取 Star 和自建仓库。", "清除", () -> {
                    a.app.vault.clear();
                    a.notice("Token 已清除");
                    refresh();
                }));
        c.addView(clearToken, Kit.full(a, 8));
        page.addView(Kit.text(a, a.app.userAgent, 11, R.color.muted, false), Kit.full(a, 20));
    }

    private LinearLayout section(LinearLayout page, String title) {
        LinearLayout c = Kit.card(a);
        c.addView(Kit.text(a, title, 17, R.color.ink, true));
        page.addView(c, Kit.full(a, 12));
        return c;
    }

    void refresh() {
        folder.setText(a.app.store.dirUri().isEmpty() ? "尚未选择" : a.app.store.dirName());
        boolean on = a.app.store.proxyOn();
        proxyState.setText(on ? "● 代理已开启（仅作用于直连 GitHub）" : "○ 代理已关闭");
        proxyState.setTextColor(Kit.color(a, on ? R.color.primary : R.color.muted));
        proxyButton.setText(on ? "关闭代理" : "保存并开启代理");
        proxyButton.setBackground(Kit.ripple(a, Kit.round(Kit.color(a, on ? R.color.danger_soft : R.color.primary), Kit.dp(a, 14))));
        proxyButton.setTextColor(Kit.color(a, on ? R.color.danger : R.color.on_primary));

        String login = a.app.store.get("login"), t = a.app.vault.load();
        clearToken.setVisibility(t.isEmpty() && login.isEmpty() ? View.GONE : View.VISIBLE);
        if (login.isEmpty() || t.isEmpty()) {
            account.setText("未验证。无需 Token 也能搜索和下载。");
        } else {
            String scopes = a.app.store.get("scopes");
            String masked = t.length() > 8 ? t.substring(0, 4) + "••••••" + t.substring(t.length() - 4) : "••••";
            String low = scopes.toLowerCase(Locale.ROOT);
            boolean risky = low.matches(".*(repo|admin:|write:|delete).*");
            account.setText("已验证：" + login + "\n" + masked + "\n权限：" + (scopes.isEmpty() ? "无（或细粒度 Token，无法读取）" : scopes)
                    + (risky ? "\n⚠ 权限过大，建议改用不勾任何权限的 Classic Token。应用只展示公开仓库。" : ""));
        }
        if (!dragging) renderMirrors();
    }

    private void toggleProxy() {
        if (a.app.store.proxyOn()) {
            a.app.store.setProxy(false, a.app.store.proxyHost(), a.app.store.proxyPort());
            a.notice("已关闭并断开 HTTP 代理");
        } else {
            String h = host.getText().toString().trim();
            int n;
            try { n = Integer.parseInt(port.getText().toString().trim()); }
            catch (NumberFormatException e) { n = 0; }
            if (h.isEmpty() || n < 1 || n > 65535) {
                a.notice("请填写正确的代理地址与端口");
                return;
            }
            a.app.store.setProxy(true, h, n);
            a.hideKeyboard();
            a.notice("已保存并开启 HTTP 代理");
        }
        refresh();
    }

    private void verify(View button) {
        String t = token.getText().toString().trim();
        if (t.isEmpty()) {
            a.notice("请先输入 Token");
            return;
        }
        button.setEnabled(false);
        a.notice("正在验证…");
        a.app.io.execute(() -> {
            String result;
            boolean ok = false;
            try {
                a.app.api.verifyAndSave(t);
                result = "验证成功，已保存";
                ok = true;
            } catch (Exception e) {
                result = "验证失败：" + e.getMessage();
            }
            final String message = result;
            final boolean saved = ok;
            a.app.main.post(() -> {
                button.setEnabled(true);
                if (saved) token.setText("");
                a.app.notice(message);
                refresh();
            });
        });
    }

    private void renderMirrors() {
        mirrorList.removeAllViews();
        Mirror selected = a.app.store.selected();
        for (Mirror m : a.app.store.mirrors()) {
            boolean on = m.prefix.equals(selected.prefix);
            LinearLayout row = Kit.row(a);
            row.setTag(m);
            row.setMinimumHeight(Kit.dp(a, 60));
            row.setPadding(Kit.dp(a, 12), Kit.dp(a, 6), Kit.dp(a, 2), Kit.dp(a, 6));
            row.setBackground(Kit.ripple(a, Kit.round(Kit.color(a, on ? R.color.tonal : R.color.surface), Kit.dp(a, 16))));
            row.addView(Kit.text(a, on ? "◉" : "○", 18, on ? R.color.primary : R.color.muted, false));
            LinearLayout info = Kit.col(a);
            info.addView(Kit.oneLine(Kit.text(a, m.name, 14, R.color.ink, true)));
            info.addView(Kit.oneLine(Kit.text(a, m.direct() ? "官方源 · 可走代理" : m.prefix, 11, R.color.muted, false)));
            LinearLayout.LayoutParams ip = Kit.weight(1);
            ip.leftMargin = Kit.dp(a, 10);
            row.addView(info, ip);
            Long ms = latency.get(m.prefix);
            if (ms != null) row.addView(Kit.text(a, ms == -2 ? "测试中" : ms < 0 ? "连接失败" : ms + " ms", 12,
                    ms == -1 ? R.color.danger : R.color.primary, true), Kit.wrap(a, 6));
            View delete = Kit.icon(a, R.drawable.ic_close, R.color.muted, "删除镜像", v -> Kit.confirm(a, "删除镜像",
                    "确定删除“" + m.name + "”？", "删除", () -> remove(m)));
            delete.setVisibility(m.direct() ? View.INVISIBLE : View.VISIBLE);
            row.addView(delete);
            row.setOnClickListener(v -> {
                a.app.store.select(m);
                renderMirrors();
            });
            draggable(row);
            mirrorList.addView(row, Kit.full(a, 4));
        }
    }

    private void remove(Mirror m) {
        boolean wasSelected = a.app.store.selected().prefix.equals(m.prefix);
        List<Mirror> list = a.app.store.mirrors();
        for (int i = list.size() - 1; i >= 0; i--)
            if (!list.get(i).direct() && list.get(i).prefix.equals(m.prefix)) list.remove(i);
        a.app.store.setMirrors(list);
        if (wasSelected) a.app.store.select(a.app.store.mirrors().get(0));
        renderMirrors();
    }

    /** 长按后跟随手指换位，松手落盘。 */
    private void draggable(View row) {
        final boolean[] active = {false};
        row.setOnLongClickListener(v -> {
            if (testing) {
                a.notice("测速进行中，暂不能调整顺序");
                return true;
            }
            active[0] = dragging = true;
            v.getParent().requestDisallowInterceptTouchEvent(true);
            v.setElevation(Kit.dp(a, 10));
            v.setAlpha(0.85f);
            return true;
        });
        row.setOnTouchListener((v, ev) -> {
            if (!active[0]) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_MOVE) {
                int[] loc = new int[2];
                mirrorList.getLocationOnScreen(loc);
                float y = ev.getRawY() - loc[1];
                int from = mirrorList.indexOfChild(v), to = from;
                for (int i = 0; i < mirrorList.getChildCount(); i++) {
                    View o = mirrorList.getChildAt(i);
                    if (y >= o.getTop() && y <= o.getBottom()) to = i;
                }
                if (to != from) {
                    // 移动其它行，被拖动的行不离开父容器，手势不会中断
                    View other = mirrorList.getChildAt(to);
                    mirrorList.removeViewAt(to);
                    mirrorList.addView(other, from);
                }
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                active[0] = dragging = false;
                List<Mirror> order = new ArrayList<>();
                for (int i = 0; i < mirrorList.getChildCount(); i++) order.add((Mirror) mirrorList.getChildAt(i).getTag());
                a.app.store.setMirrors(order);
                renderMirrors();
            }
            return true;
        });
    }

    private void testAll() {
        if (testing) {
            a.notice("正在测速，请稍候");
            return;
        }
        testing = true;
        testButton.setText("测速中…");
        final List<Mirror> list = a.app.store.mirrors();
        final Proxy proxy = a.app.store.proxy();
        latency.clear();
        for (Mirror m : list) latency.put(m.prefix, -2L);
        summary.setText("正在同时测试 " + list.size() + " 个线路…");
        renderMirrors();
        final int[] left = {list.size()};
        for (Mirror m : Collections.unmodifiableList(list)) {
            a.app.io.execute(() -> {
                long ms = probe(m.apply(PROBE), m.direct() ? proxy : Proxy.NO_PROXY);
                a.app.main.post(() -> {
                    latency.put(m.prefix, ms);
                    if (--left[0] == 0) finishTest(list);
                    if (!dragging) renderMirrors();
                });
            });
        }
    }

    private void finishTest(List<Mirror> list) {
        testing = false;
        testButton.setText("同时测试全部延迟");
        Mirror best = null;
        long bestMs = Long.MAX_VALUE;
        int ok = 0;
        for (Mirror m : list) {
            long ms = latency.get(m.prefix);
            if (ms < 0) continue;
            ok++;
            if (ms < bestMs) {
                bestMs = ms;
                best = m;
            }
        }
        summary.setText(best == null ? "全部连接失败 · 可用 0/" + list.size()
                : "最快：" + best.name + " · " + bestMs + " ms · 可用 " + ok + "/" + list.size());
    }

    /** 2xx/3xx 可用；整体 8 秒超时。 */
    private long probe(String url, Proxy proxy) {
        long start = System.currentTimeMillis();
        HttpURLConnection c = null;
        try {
            c = (HttpURLConnection) new URL(url).openConnection(proxy);
            final HttpURLConnection conn = c;
            final Runnable deadline = () -> a.app.io.execute(conn::disconnect);
            a.app.main.postDelayed(deadline, 8000);
            try {
                c.setConnectTimeout(8000);
                c.setReadTimeout(8000);
                c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", a.app.userAgent);
                c.setRequestProperty("Range", "bytes=0-0");
                int code = c.getResponseCode();
                long ms = System.currentTimeMillis() - start;
                return code >= 200 && code < 400 && ms <= 8000 ? ms : -1;
            } finally {
                a.app.main.removeCallbacks(deadline);
            }
        } catch (Exception e) {
            return -1;
        } finally {
            if (c != null) c.disconnect();
        }
    }
}
