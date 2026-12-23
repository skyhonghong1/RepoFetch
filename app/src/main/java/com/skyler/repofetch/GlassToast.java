package com.skyler.repofetch;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Typeface;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * GlassToaster：替代系统 Toast 的液态玻璃通知胶囊。
 * 浮在页面（或弹窗）底部，带小圆点、玻璃高光与轻柔的弹入/淡出，不拦截触摸。
 */
public final class GlassToast {

    private static final String TAG = "repofetch_glass_toast";
    private static final long SHOW_MS = 2000L;

    private GlassToast() {
    }

    public static void show(final Activity activity, final String message) {
        if (activity == null || message == null || message.length() == 0) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            activity.runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    showActivityInternal(activity, message);
                }
            });
        } else {
            showActivityInternal(activity, message);
        }
    }

    /** 在自定义 Release 弹窗的上层窗口内展示，避免提示被弹窗遮住。 */
    public static void show(final Dialog dialog, final String message) {
        if (dialog == null || message == null || message.length() == 0) return;
        if (Looper.myLooper() != Looper.getMainLooper()) {
            new Handler(Looper.getMainLooper()).post(new Runnable() {
                @Override
                public void run() {
                    showDialogInternal(dialog, message);
                }
            });
        } else {
            showDialogInternal(dialog, message);
        }
    }

    private static void showActivityInternal(Activity activity, String message) {
        if (activity.isFinishing()) return;
        if (android.os.Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;
        View root = activity.findViewById(android.R.id.content);
        if (!(root instanceof FrameLayout)) return;
        addCapsule(activity, (FrameLayout) root, message, 34);
    }

    private static void showDialogInternal(Dialog dialog, String message) {
        if (!dialog.isShowing()) return;
        Window w = dialog.getWindow();
        if (w == null) return;
        View decor = w.getDecorView();
        if (!(decor instanceof FrameLayout)) return;
        Context ctx = dialog.getContext();
        addCapsule(ctx, (FrameLayout) decor, message, 26);
    }

    private static void addCapsule(Context ctx, FrameLayout container, String message, int bottomDp) {
        final float density = ctx.getResources().getDisplayMetrics().density;
        int dp16 = Math.round(16 * density);
        int dp24 = Math.round(24 * density);

        View old = container.findViewWithTag(TAG);
        if (old != null) container.removeView(old);

        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setBackgroundResource(R.drawable.bg_glass_toast);
        box.setPadding(dp16 + Math.round(2 * density), Math.round(11 * density),
                dp16 + Math.round(2 * density), Math.round(11 * density));
        box.setElevation(10 * density);
        box.setClickable(false);
        box.setFocusable(false);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.setTag(TAG);

        View dot = new View(ctx);
        dot.setBackgroundResource(R.drawable.bg_toast_dot);
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(Math.round(8 * density),
                Math.round(8 * density));
        dotLp.rightMargin = Math.round(10 * density);
        box.addView(dot, dotLp);

        TextView tv = new TextView(ctx);
        tv.setText(message);
        tv.setTextColor(Util.color(ctx, R.attr.tText));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        tv.setLineSpacing(0f, 1.12f);
        tv.setMaxLines(4);
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        tv.setMaxWidth(Math.max(dp24 * 4, screenW - Math.round(76 * density)));
        box.addView(tv);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = Math.round(bottomDp * density);
        lp.leftMargin = dp24;
        lp.rightMargin = dp24;
        container.addView(box, lp);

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
                if (box.getParent() == null || !box.isAttachedToWindow()) return;
                box.animate().alpha(0f).translationY(dp16)
                        .scaleX(0.96f).scaleY(0.96f)
                        .setDuration(180L).setInterpolator(new AccelerateInterpolator()).start();
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (box.getParent() != null) {
                            ((ViewGroup) box.getParent()).removeView(box);
                        }
                    }
                }, 200L);
            }
        }, SHOW_MS);
    }
}