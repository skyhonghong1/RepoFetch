package com.skyler.repofetch.ui;

import android.app.Activity;
import android.app.Dialog;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.PopupWindow;
import android.widget.TextView;

import com.skyler.repofetch.R;

import java.util.ArrayList;
import java.util.List;

/** 不拦截触摸、不压暗背景的浮层提示；总是挂在最上层窗口。 */
final class Notices {
    private final Activity activity;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Dialog> dialogs = new ArrayList<>();
    private PopupWindow badge, toast;

    Notices(Activity a) { activity = a; }

    void track(Dialog d) {
        dialogs.add(d);
        d.setOnDismissListener(x -> dialogs.remove(d));
    }

    private View top() {
        for (int i = dialogs.size() - 1; i >= 0; i--)
            if (dialogs.get(i).isShowing()) return dialogs.get(i).getWindow().getDecorView();
        return activity.getWindow().getDecorView();
    }

    void added() {
        dismiss(badge);
        TextView t = Kit.text(activity, "✓  已添加下载", 18, R.color.on_accent, true);
        t.setPadding(Kit.dp(activity, 28), Kit.dp(activity, 18), Kit.dp(activity, 28), Kit.dp(activity, 18));
        t.setBackground(Kit.round(Kit.color(activity, R.color.accent), Kit.dp(activity, 40)));
        // 设计稿约定：胶囊上缘位于屏幕高度 45%，不遮挡底部操作区。
        int top = Math.round(activity.getResources().getDisplayMetrics().heightPixels * 0.45f);
        badge = show(t, Gravity.TOP | Gravity.CENTER_HORIZONTAL, top, 1000);
    }

    void toast(String s) {
        dismiss(toast);
        TextView t = Kit.text(activity, s, 14, R.color.toast_text, false);
        t.setPadding(Kit.dp(activity, 18), Kit.dp(activity, 12), Kit.dp(activity, 18), Kit.dp(activity, 12));
        t.setBackground(Kit.round(Kit.color(activity, R.color.toast_bg), Kit.dp(activity, 16)));
        t.setMaxWidth(activity.getResources().getDisplayMetrics().widthPixels - Kit.dp(activity, 48));
        toast = show(t, Gravity.BOTTOM, Kit.dp(activity, 72), 2000);
    }

    private PopupWindow show(View v, int gravity, int y, long ms) {
        PopupWindow p = new PopupWindow(v, -2, -2, false);
        p.setTouchable(false);
        p.setOutsideTouchable(false);
        p.setElevation(Kit.dp(activity, 8));
        View anchor = top();
        if (activity.isFinishing() || anchor.getWindowToken() == null) return null;
        p.showAtLocation(anchor, gravity, 0, y);
        handler.postDelayed(() -> dismiss(p), ms);
        return p;
    }

    private static void dismiss(PopupWindow p) {
        if (p == null) return;
        try { p.dismiss(); } catch (IllegalArgumentException ignored) { /* 窗口已销毁 */ }
    }

    void clear() {
        handler.removeCallbacksAndMessages(null);
        dismiss(badge);
        dismiss(toast);
    }
}
