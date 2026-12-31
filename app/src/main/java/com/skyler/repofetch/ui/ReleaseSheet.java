package com.skyler.repofetch.ui;

import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import com.skyler.repofetch.R;
import com.skyler.repofetch.core.Fmt;
import com.skyler.repofetch.core.LinkParser;
import com.skyler.repofetch.core.Repo;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** 底部弹出的 Release 时间线。 */
final class ReleaseSheet {
    private static final class Row {
        JSONObject release, asset;
    }

    private final MainActivity a;
    private final Repo repo;
    private final Dialog dialog;
    private final TextView status, retry;
    private final List<Row> rows = new ArrayList<>();

    ReleaseSheet(MainActivity a, Repo repo) {
        this.a = a;
        this.repo = repo;
        dialog = new Dialog(a);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout sheet = Kit.col(a);
        sheet.setBackground(Kit.round(Kit.color(a, R.color.bg), Kit.dp(a, 28)));
        int p = Kit.dp(a, 16);
        sheet.setPadding(p, p, p, 0);
        LinearLayout head = Kit.row(a);
        head.addView(Kit.oneLine(Kit.text(a, repo.fullName, 18, R.color.ink, true)), Kit.weight(1));
        head.addView(Kit.icon(a, R.drawable.ic_close, R.color.muted, "关闭", v -> dialog.dismiss()));
        sheet.addView(head);
        status = Kit.text(a, "", 13, R.color.muted, false);
        sheet.addView(status);
        retry = Kit.button(a, "重试", Kit.TONAL, v -> load());
        sheet.addView(retry, Kit.full(a, 8));
        ListView list = new ListView(a);
        list.setDivider(null);
        list.setSelector(android.R.color.transparent);
        list.setAdapter(adapter);
        sheet.addView(list, new LinearLayout.LayoutParams(-1, 0, 1));
        dialog.setContentView(sheet);
    }

    void show() {
        a.notices.track(dialog);
        dialog.show();
        Window w = dialog.getWindow();
        w.setBackgroundDrawableResource(android.R.color.transparent);
        w.setGravity(Gravity.BOTTOM);
        w.setLayout(-1, (int) (a.getResources().getDisplayMetrics().heightPixels * 0.86f));
        load();
    }

    private void load() {
        status.setText("正在读取 Release…");
        retry.setVisibility(View.GONE);
        a.app.io.execute(() -> {
            try {
                List<JSONObject> releases = a.app.api.releases(repo.owner, repo.name);
                List<Row> built = new ArrayList<>();
                for (JSONObject r : releases) {
                    Row header = new Row();
                    header.release = r;
                    built.add(header);
                    JSONArray assets = r.optJSONArray("assets");
                    int apks = 0;
                    for (int i = 0; assets != null && i < assets.length(); i++) {
                        JSONObject x = assets.optJSONObject(i);
                        if (x != null && x.optString("name").toLowerCase(Locale.ROOT).endsWith(".apk")) {
                            Row row = new Row();
                            row.release = r;
                            row.asset = x;
                            built.add(row);
                            apks++;
                        }
                    }
                    if (apks == 0) {
                        Row none = new Row();
                        built.add(none);
                    }
                }
                a.app.main.post(() -> {
                    rows.clear();
                    rows.addAll(built);
                    adapter.notifyDataSetChanged();
                    status.setText(releases.isEmpty() ? "该仓库没有 Release" : "共 " + releases.size() + " 个版本 · 仅显示 APK");
                });
            } catch (Exception e) {
                a.app.main.post(() -> {
                    status.setText("Release 读取失败：" + e.getMessage());
                    retry.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private final BaseAdapter adapter = new BaseAdapter() {
        @Override public int getCount() { return rows.size(); }
        @Override public Object getItem(int i) { return rows.get(i); }
        @Override public long getItemId(int i) { return i; }

        @Override public View getView(int i, View reuse, ViewGroup parent) {
            Row row = rows.get(i);
            LinearLayout box = Kit.col(a);
            box.setPadding(0, Kit.dp(a, 4), 0, Kit.dp(a, 4));
            if (row.release == null) {
                box.addView(Kit.text(a, "该版本没有 APK 文件", 13, R.color.muted, false));
            } else if (row.asset == null) {
                JSONObject r = row.release;
                String tag = r.optString("tag_name", r.optString("name"));
                String date = r.optString("published_at");
                box.setPadding(0, Kit.dp(a, 18), 0, Kit.dp(a, 4));
                box.addView(Kit.text(a, tag + (r.optBoolean("prerelease") ? "  · 预发布" : ""), 20, R.color.ink, true));
                String name = r.isNull("name") ? "" : r.optString("name");
                box.addView(Kit.text(a, (date.length() >= 10 ? date.substring(0, 10) : "") + "  " + name,
                        12, R.color.muted, false));
            } else {
                LinearLayout c = Kit.row(a);
                c.setPadding(Kit.dp(a, 14), Kit.dp(a, 12), Kit.dp(a, 12), Kit.dp(a, 12));
                c.setBackground(Kit.ripple(a, Kit.round(Kit.color(a, R.color.surface), Kit.dp(a, 16))));
                LinearLayout info = Kit.col(a);
                info.addView(Kit.text(a, row.asset.optString("name"), 14, R.color.ink, true));
                info.addView(Kit.text(a, Fmt.size(row.asset.optLong("size")), 12, R.color.muted, false));
                c.addView(info, Kit.weight(1));
                c.addView(Kit.icon(a, R.drawable.ic_download, R.color.primary, "下载", null));
                c.setOnClickListener(v -> pick(row));
                box.addView(c, Kit.full(a, 0));
            }
            return box;
        }
    };

    private void pick(Row row) {
        LinkParser.Result link = LinkParser.parse(row.asset.optString("browser_download_url"));
        if (!link.ok()) {
            link = LinkParser.parse("https://github.com/" + repo.owner + "/" + repo.name + "/releases/download/"
                    + row.release.optString("tag_name") + "/"
                    + android.net.Uri.encode(row.asset.optString("name")));
        }
        if (!link.ok()) {
            a.notice("无法识别这个 APK 的下载链接");
            return;
        }
        if (a.app.store.dirUri().isEmpty()) dialog.dismiss();
        a.download(link);
    }
}
