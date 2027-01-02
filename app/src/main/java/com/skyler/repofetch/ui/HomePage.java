package com.skyler.repofetch.ui;

import android.app.AlertDialog;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.skyler.repofetch.FileActions;
import com.skyler.repofetch.R;
import com.skyler.repofetch.core.Fmt;
import com.skyler.repofetch.core.LinkParser;
import com.skyler.repofetch.core.Mirror;
import com.skyler.repofetch.core.Task;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

final class HomePage {
    final ScrollView view;
    private final MainActivity a;
    private final EditText input;
    private final TextView mirror, folder;
    private final LinearLayout list;
    private final Kit.Segmented tabs;
    private final Map<String, TaskCard> cards = new HashMap<>();
    private int tab;
    private String listKey = "";

    HomePage(MainActivity a) {
        this.a = a;
        view = new ScrollView(a);
        view.setFillViewport(true);
        LinearLayout page = Kit.col(a);
        int p = Kit.dp(a, 16);
        page.setPadding(p, p, p, Kit.dp(a, 40));
        view.addView(page);

        LinearLayout head = Kit.row(a);
        LinearLayout title = Kit.col(a);
        title.addView(Kit.text(a, "RepoFetch", 28, R.color.ink, true));
        title.addView(Kit.text(a, "安卓GitHub下载", 13, R.color.muted, false));
        head.addView(title, Kit.weight(1));
        head.addView(Kit.icon(a, R.drawable.ic_search, R.color.ink, "搜索仓库", v -> a.show(MainActivity.SEARCH)));
        head.addView(Kit.icon(a, R.drawable.ic_settings, R.color.ink, "设置", v -> a.show(MainActivity.SETTINGS)));
        page.addView(head);

        LinearLayout hero = Kit.col(a);
        GradientDrawable bg = new GradientDrawable(GradientDrawable.Orientation.TL_BR,
                new int[]{Kit.color(a, R.color.hero_start), Kit.color(a, R.color.hero_end)});
        bg.setCornerRadius(Kit.dp(a, 28));
        hero.setBackground(bg);
        int hp = Kit.dp(a, 20);
        hero.setPadding(hp, hp, hp, hp);
        hero.addView(Kit.text(a, "粘贴直链，\n多线并取。", 24, R.color.hero_text, true));
        EditText[] e = new EditText[1];
        LinearLayout box = Kit.input(a, "Release 资源下载链接", e);
        input = e[0];
        input.setMaxLines(4);
        hero.addView(box, Kit.full(a, 14));
        LinearLayout actions = Kit.row(a);
        TextView paste = Kit.button(a, "粘贴", Kit.GHOST, v -> a.paste());
        paste.setTextColor(Kit.color(a, R.color.hero_text));
        actions.addView(paste);
        LinearLayout.LayoutParams go = Kit.weight(1);
        go.leftMargin = Kit.dp(a, 10);
        actions.addView(Kit.button(a, "解析并下载", Kit.ACCENT, v -> submit()), go);
        hero.addView(actions, Kit.full(a, 12));
        mirror = Kit.oneLine(Kit.text(a, "", 12, R.color.hero_muted, false));
        mirror.setPadding(0, Kit.dp(a, 10), 0, Kit.dp(a, 4));
        mirror.setOnClickListener(v -> a.show(MainActivity.SETTINGS));
        hero.addView(mirror, Kit.full(a, 6));
        page.addView(hero, Kit.full(a, 12));

        folder = Kit.text(a, "", 13, R.color.ink, false);
        folder.setPadding(p, Kit.dp(a, 14), p, Kit.dp(a, 14));
        folder.setOnClickListener(v -> a.pickDirectory());
        page.addView(folder, Kit.full(a, 12));

        tabs = new Kit.Segmented(a, new String[]{"任务", "记录"}, i -> {
            tab = i;
            listKey = "";
            refresh();
        });
        page.addView(tabs.view, Kit.full(a, 20));
        list = Kit.col(a);
        page.addView(list, Kit.full(a, 2));
    }

    String input() { return input.getText().toString(); }

    void setInput(String s) {
        input.setText(s);
        input.setSelection(input.length());
    }

    private void submit() {
        a.hideKeyboard();
        LinkParser.Result r = LinkParser.parse(input());
        if (r.ok()) a.download(r);
        else a.notice(r.message());
    }

    void refresh() {
        Mirror m = a.app.store.selected();
        mirror.setText("● 当前线路：" + m.name + (m.direct() && a.app.store.proxyOn() ? " · 经 HTTP 代理" : "") + "   切换 ›");
        boolean none = a.app.store.dirUri().isEmpty();
        folder.setText(none ? "尚未选择下载文件夹，点此选择 ›" : "保存到  " + a.app.store.dirName() + "   更改 ›");
        folder.setBackground(Kit.ripple(a, Kit.round(Kit.color(a, none ? R.color.warning_soft : R.color.surface), Kit.dp(a, 16))));
        JSONArray records = a.app.store.records();
        tabs.select(tab);
        tabs.label(0, "任务  " + a.app.downloads.tasks.size());
        tabs.label(1, "记录  " + records.length());
        if (tab == 0) showTasks();
        else showRecords(records);
    }

    private void showTasks() {
        StringBuilder key = new StringBuilder("t");
        for (Task t : a.app.downloads.tasks) key.append(t.id).append(t.state).append(',');
        // 只有任务增删或状态切换时才重建，进度原地更新
        if (!key.toString().equals(listKey)) {
            listKey = key.toString();
            list.removeAllViews();
            cards.clear();
            if (a.app.downloads.tasks.isEmpty()) empty("还没有下载任务", "粘贴链接，或搜索仓库挑一个 APK");
            for (Task t : a.app.downloads.tasks) {
                TaskCard c = new TaskCard(t);
                cards.put(t.id, c);
                list.addView(c.view, Kit.full(a, 10));
            }
        }
        for (Task t : a.app.downloads.tasks) cards.get(t.id).update(t);
    }

    private void empty(String title, String hint) {
        LinearLayout c = Kit.col(a);
        c.setGravity(android.view.Gravity.CENTER);
        c.setPadding(0, Kit.dp(a, 40), 0, Kit.dp(a, 40));
        TextView t = Kit.text(a, title, 16, R.color.ink, true);
        TextView h = Kit.text(a, hint, 13, R.color.muted, false);
        t.setGravity(android.view.Gravity.CENTER);
        h.setGravity(android.view.Gravity.CENTER);
        c.addView(t);
        c.addView(h);
        list.addView(c, Kit.full(a, 0));
    }

    private final class TaskCard {
        final LinearLayout view;
        private final TextView name, meta, status, percent;
        private final SegmentBar bar;

        TaskCard(Task t) {
            view = Kit.card(a);
            LinearLayout top = Kit.row(a);
            name = Kit.oneLine(Kit.text(a, t.fileName, 15, R.color.ink, true));
            top.addView(name, Kit.weight(1));
            percent = Kit.text(a, "", 18, R.color.primary, true);
            top.addView(percent, Kit.wrap(a, 10));
            view.addView(top);
            meta = Kit.oneLine(Kit.text(a, "", 12, R.color.muted, false));
            view.addView(meta);
            bar = new SegmentBar(a);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(-1, Kit.dp(a, 8));
            bp.topMargin = Kit.dp(a, 12);
            view.addView(bar, bp);
            status = Kit.text(a, "", 12, t.state == Task.FAILED ? R.color.danger : R.color.muted, false);
            view.addView(status, Kit.full(a, 8));
            LinearLayout actions = Kit.row(a);
            actions.setGravity(android.view.Gravity.END);
            actions.addView(Kit.button(a, "删除", Kit.GHOST, v -> askDelete(t)));
            if (t.state == Task.PAUSED)
                actions.addView(Kit.button(a, "继续", Kit.FILLED, v -> a.app.downloads.resume(t)), Kit.wrap(a, 8));
            else if (t.state == Task.FAILED)
                actions.addView(Kit.button(a, "重试", Kit.FILLED, v -> a.app.downloads.retry(t)), Kit.wrap(a, 8));
            else
                actions.addView(Kit.button(a, "暂停", Kit.TONAL, v -> a.app.downloads.pause(t)), Kit.wrap(a, 8));
            view.addView(actions, Kit.full(a, 6));
        }

        void update(Task t) {
            name.setText(t.fileName);
            meta.setText((t.repo.isEmpty() ? "临时签名直链" : t.owner + "/" + t.repo + " · " + t.tag) + " · " + t.dirName);
            percent.setText(t.total > 0 ? (t.downloaded * 100 / t.total) + "%" : "");
            bar.set(t);
            String size = Fmt.size(t.downloaded) + " / " + Fmt.size(t.total);
            String mode = t.blocks.length == 0 || t.connections == 0 ? "连接中"
                    : t.blocks.length > 1 ? t.connections + " 线程" : "单线程";
            String s;
            if (t.state == Task.PAUSED) s = "已暂停 · " + size;
            else if (t.state == Task.FAILED)
                s = (t.retry >= 3 ? "已自动重试 3 次仍失败：" : "失败：") + t.error + "\n已下载 " + size;
            else if (t.state == Task.RETRYING) s = "下载失败，正在自动重试（" + t.retry + "/3）…\n" + t.error;
            else s = "下载中 · " + size + " · " + mode + " · " + Fmt.size(t.speed) + "/s"
                    + (t.retry > 0 ? " · 自动重试 " + t.retry + "/3" : "");
            status.setText(s);
        }
    }

    private void askDelete(Task t) {
        a.notices.track(new AlertDialog.Builder(a).setTitle("删除任务")
                .setItems(new String[]{"只删除任务（保留未完成文件）", "删除任务和未完成文件"},
                        (d, w) -> a.app.downloads.delete(t, w == 1))
                .setNegativeButton("取消", null).show());
    }

    private void showRecords(JSONArray records) {
        String key = "r" + records.toString().hashCode();
        if (key.equals(listKey)) return;
        listKey = key;
        list.removeAllViews();
        cards.clear();
        if (records.length() == 0) empty("暂无下载记录", "完成的下载会出现在这里");
        SimpleDateFormat date = new SimpleDateFormat("MM-dd HH:mm", Locale.getDefault());
        for (int i = 0; i < records.length(); i++) {
            final JSONObject r = records.optJSONObject(i);
            if (r == null) continue;
            LinearLayout c = Kit.card(a);
            c.addView(Kit.oneLine(Kit.text(a, r.optString("name"), 15, R.color.ink, true)));
            String repo = r.optString("repo").isEmpty() ? "" : r.optString("owner") + "/" + r.optString("repo")
                    + " · " + r.optString("tag") + "\n";
            c.addView(Kit.text(a, repo + Fmt.size(r.optLong("size")) + " · " + date.format(new Date(r.optLong("time")))
                    + " · " + r.optString("dirName"), 12, R.color.muted, false), Kit.full(a, 2));
            LinearLayout actions = Kit.row(a);
            actions.addView(Kit.button(a, "打开文件", Kit.FILLED, v -> FileActions.openFile(a, r)), Kit.weight(1));
            LinearLayout.LayoutParams fp = Kit.weight(1);
            fp.leftMargin = Kit.dp(a, 8);
            actions.addView(Kit.button(a, "打开文件夹", Kit.TONAL, v -> FileActions.openFolder(a, r)), fp);
            actions.addView(Kit.button(a, "删除", Kit.GHOST, v -> askDeleteRecord(r)), Kit.wrap(a, 4));
            c.addView(actions, Kit.full(a, 10));
            list.addView(c, Kit.full(a, 10));
        }
    }

    private void askDeleteRecord(JSONObject r) {
        a.notices.track(new AlertDialog.Builder(a).setTitle("删除记录")
                .setItems(new String[]{"只删除记录（文件保留）", "删除记录和文件"}, (d, w) -> {
                    if (w == 1 && !FileActions.delete(a, r)) a.notice("文件删除失败或已不存在，请到文件夹中手动处理");
                    a.app.store.removeRecord(r.optString("uri"), r.optLong("time"));
                    listKey = "";
                    refresh();
                })
                .setNegativeButton("取消", null).show());
    }
}
