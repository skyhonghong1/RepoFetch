package com.skyler.repofetch;

import android.app.Activity;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * GlassToaster：替代系统 Toast 的液态玻璃通知胶囊。
 * 浮在页面底部，带小圆点、玻璃高光与轻柔的弹入/淡出，不拦截触摸。
 */
public final class GlassToast {

    private static final String TAG = "repofetch_glass_toast";
    private static final long SHOW_MS = 1900L;

    private GlassToast() {
    }

    public static void show(final Activity activity, final String message) {
        if (activity == null || message == null || message.length() == 0) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showInternal(activity, message);
                }
            });
        } else {
            showInternal(activity, message);
        }
    }

    private static void showInternal(Activity activity, String message) {
        if (activity.isFinishing()) return;
        if (activity instanceof android.app.Activity && android.os.Build.VERSION.SDK_INT >= 17
                && activity.isDestroyed()) return;
        final FrameLayout content = activity.findViewById(android.R.id.content);
        if (content == null) return;
        float density = activity.getResources().getDisplayMetrics().density;
        int dp16 = Math.round(16 * density);
        int dp24 = Math.round(24 * density);

        View old = content.findViewWithTag(TAG);
        if (old != null) content.removeView(old);

        final LinearLayout box = new LinearLayout(activity);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackgroundResource(R.drawable.bg_glass_toast);
        box.setPadding(dp16 + Math.round(2 * density), Math.round(11 * density),
                dp16 + Math.round(2 * density), Math.round(11 * density));
        box.setElevation(10 * density);
        box.setTag(TAG);

        View dot = new View(activity);
        dot.setBackgroundResource(R.drawable.bg_toast_dot);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Math.round(7 * density),
                Math.round(7 * density));
        dotLp.rightMargin = Math.round(10 * density);
        box.addView(dot, dotLp);

        TextView tv = new TextView(activity);
        tv.setText(message);
        tv.setTextColor(Util.color(activity, R.attr.tText));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setLineSpacing(0f, 1.12f);
        tv.setMaxLines(4);
        int screenW = activity.getResources().getDisplayMetrics().widthPixels;
        tv.setMaxWidth(Math.max(dp24 * 4, screenW - Math.round(76 * density)));
        box.addView(tv);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Math.round(34 * density);
        lp.leftMargin = dp24;
        lp.rightMargin = dp24;
        content.addView(box, lp);

        box.setAlpha(0f);
        box.setTranslationY(dp16);
        box.setScaleX(0.88f);
        box.setScaleY(0.88f);
        box.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(280L).setInterpolator(new OvershootInterpolator(0.65f)).start();

        final Handler handler = new Handler(Looper.getMainLooper());
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (box.getParent() == null) return;
                box.animate().alpha(0f).translationY(dp16)
                        .scaleX(0.96f).scaleY(0.96f)
                        .setDuration(180L).setInterpolator(new AccelerateInterpolator()).start();
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (box.getParent() != null) content.removeView(box);
                    }
                }, 200L);
            }
        }, SHOW_MS);
    }
}