package com.skyler.repofetch;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * GlassToaster：替代系统 Toast 的通知胶囊，不拦截触摸。
 * - 普通提示：页面/弹窗底部居中玻璃胶囊，2 秒后淡出；
 * - 添加下载提示：屏幕顶部居中，浅色主题用深色胶囊、深色主题用浅色胶囊，字号略大，1 秒后淡出。
 *   有弹窗（如 Release 列表弹窗）时使用独立的透明顶层提示窗口，确保显示在弹窗之上且位于屏幕顶部。
 */
public final class GlassToast {

    private static final String TAG = "repofetch_glass_toast";
    private static final long SHOW_MS = 2000L;
    private static final long DOWNLOAD_SHOW_MS = 1000L;
    public static final String MSG_DOWNLOAD_ADDED = "已添加下载";

    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());
    private static Dialog sTopToastDialog;

    private GlassToast() {
    }

    public static void show(final Activity activity, final String message) {
        if (activity == null || message == null || message.length() == 0) return;
        runOnMain(new Runnable() {
            @Override
            public void run() {
                showActivityInternal(activity, message, false);
            }
        });
    }

    /** 在自定义 Release 弹窗的上层窗口内展示普通玻璃胶囊（底部）。 */
    public static void show(final Dialog dialog, final String message) {
        if (dialog == null || message == null || message.length() == 0) return;
        runOnMain(new Runnable() {
            @Override
            public void run() {
                showDialogInternal(dialog, message);
            }
        });
    }

    /** 添加下载提示：屏幕顶部、反色纯色胶囊、略大、1 秒消失（Activity）。 */
    public static void showDownloadAdded(final Activity activity) {
        if (activity == null) return;
        runOnMain(new Runnable() {
            @Override
            public void run() {
                showActivityInternal(activity, MSG_DOWNLOAD_ADDED, true);
            }
        });
    }

    /** 添加下载提示：屏幕顶部，通过透明顶层窗口显示在 Release 弹窗之上且不遮挡弹窗标题。 */
    public static void showDownloadAdded(final Dialog dialog) {
        if (dialog == null || !dialog.isShowing()) return;
        runOnMain(new Runnable() {
            @Override
            public void run() {
                Context ctx = dialog.getContext();
                if (ctx instanceof Activity) {
                    Activity a = (Activity) ctx;
                    if (a.isFinishing()) return;
                    if (android.os.Build.VERSION.SDK_INT >= 17 && a.isDestroyed()) return;
                }
                showTopOverlay(ctx);
            }
        });
    }

    private static void runOnMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            MAIN_HANDLER.post(r);
        }
    }

    private static void showActivityInternal(Activity activity, String message, boolean downloadStyle) {
        if (activity.isFinishing()) return;
        if (android.os.Build.VERSION.SDK_INT >= 17 && activity.isDestroyed()) return;
        View root = activity.findViewById(android.R.id.content);
        if (!(root instanceof FrameLayout)) return;
        addCapsule(activity, (FrameLayout) root, message, downloadStyle,
                downloadStyle ? Gravity.TOP : Gravity.BOTTOM, 20, null);
    }

    private static void showDialogInternal(Dialog dialog, String message) {
        if (!dialog.isShowing()) return;
        Window w = dialog.getWindow();
        if (w == null) return;
        View decor = w.getDecorView();
        if (!(decor instanceof FrameLayout)) return;
        addCapsule(dialog.getContext(), (FrameLayout) decor, message, false,
                Gravity.BOTTOM, 16, null);
    }

    /** 独立透明全屏提示窗口：位于所有应用弹窗之上，不拦截触摸、不压暗下方弹窗。 */
    private static void showTopOverlay(Context ctx) {
        dismissTopOverlay();
        final Dialog overlay = new Dialog(ctx);
        try {
            overlay.requestWindowFeature(Window.FEATURE_NO_TITLE);
            FrameLayout root = new FrameLayout(ctx);
            overlay.setContentView(root);
            Window w = overlay.getWindow();
            if (w == null) return;
            w.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            w.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            w.addFlags(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                    | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL);
            w.setWindowAnimations(0);
            WindowManager.LayoutParams lp = w.getAttributes();
            // 只占据顶部一条区域：不覆盖系统状态栏/导航栏，避免全屏透明弹窗把系统栏背景刷成黑色。
            lp.width = WindowManager.LayoutParams.MATCH_PARENT;
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
            lp.dimAmount = 0f;
            w.setAttributes(lp);
            addCapsule(ctx, root, MSG_DOWNLOAD_ADDED, true, Gravity.TOP, 20, new Runnable() {
                @Override
                public void run() {
                    if (sTopToastDialog == overlay) sTopToastDialog = null;
                    try {
                        overlay.dismiss();
                    } catch (Exception ignored) {
                    }
                }
            });
            sTopToastDialog = overlay;
            overlay.show();
        } catch (Exception e) {
            if (sTopToastDialog == overlay) sTopToastDialog = null;
            try {
                overlay.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private static void dismissTopOverlay() {
        Dialog old = sTopToastDialog;
        sTopToastDialog = null;
        if (old != null) {
            try {
                old.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private static void addCapsule(Context ctx, FrameLayout container, String message,
                                   boolean downloadStyle, int gravity, int edgeMarginDp,
                                   final Runnable onDone) {
        final float density = ctx.getResources().getDisplayMetrics().density;
        final int dp1 = Math.max(1, Math.round(1 * density));
        final int dp16 = Math.round(16 * density);
        final int dp24 = Math.round(24 * density);
        final boolean darkTheme = ThemeUtil.isDark(ctx);
        final int verticalGravity = (gravity & Gravity.VERTICAL_GRAVITY_MASK) == Gravity.TOP
                ? Gravity.TOP : Gravity.BOTTOM;

        View old = container.findViewWithTag(TAG);
        if (old != null) container.removeView(old);

        final LinearLayout box = new LinearLayout(ctx);
        box.setOrientation(LinearLayout.HORIZONTAL);
        box.setGravity(Gravity.CENTER_VERTICAL);
        box.setElevation((downloadStyle ? 12 : 10) * density);
        box.setClickable(false);
        box.setFocusable(false);
        box.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        box.setTag(TAG);

        if (downloadStyle) {
            box.setBackground(makeDownloadToastBackground(ctx, darkTheme));
            box.setPadding(Math.round(24 * density), Math.round(14 * density),
                    Math.round(24 * density), Math.round(14 * density));
        } else {
            box.setBackgroundResource(R.drawable.bg_glass_toast);
            box.setPadding(dp16 + Math.round(2 * density), Math.round(11 * density),
                    dp16 + Math.round(2 * density), Math.round(11 * density));
        }

        View dot = new View(ctx);
        if (downloadStyle) {
            GradientDrawable dotBg = new GradientDrawable();
            dotBg.setShape(GradientDrawable.OVAL);
            dotBg.setColor(darkTheme ? 0xFFD22C82 : 0xFFFF9BC8);
            dotBg.setStroke(dp1, darkTheme ? 0x33D22C82 : 0x66FFFFFF);
            dot.setBackground(dotBg);
        } else {
            dot.setBackgroundResource(R.drawable.bg_toast_dot);
        }
        LinearLayout.LayoutParams dotLp = new LinearLayout.LayoutParams(
                Math.round((downloadStyle ? 9 : 8) * density),
                Math.round((downloadStyle ? 9 : 8) * density));
        dotLp.rightMargin = Math.round((downloadStyle ? 12 : 10) * density);
        box.addView(dot, dotLp);

        TextView tv = new TextView(ctx);
        tv.setText(message);
        if (downloadStyle) {
            tv.setTextColor(darkTheme ? 0xFF3A1B31 : 0xFFFFFFFF);
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16.5f);
            tv.setTypeface(Typeface.create("sans-serif", Typeface.BOLD));
            tv.setMaxLines(2);
        } else {
            tv.setTextColor(Util.color(ctx, R.attr.tText));
            tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
            tv.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
            tv.setMaxLines(4);
        }
        tv.setLineSpacing(0f, 1.12f);
        int screenW = ctx.getResources().getDisplayMetrics().widthPixels;
        tv.setMaxWidth(Math.max(dp24 * 4, screenW - Math.round((downloadStyle ? 92 : 76) * density)));
        box.addView(tv);

        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT,
                verticalGravity | Gravity.CENTER_HORIZONTAL);
        if (verticalGravity == Gravity.TOP) {
            lp.topMargin = Math.round(edgeMarginDp * density);
        } else {
            lp.bottomMargin = Math.round(edgeMarginDp * density);
        }
        lp.leftMargin = dp24;
        lp.rightMargin = dp24;
        container.addView(box, lp);

        final int offset = dp16;
        final float enterOffset = verticalGravity == Gravity.TOP ? -offset : offset;
        box.setAlpha(0f);
        box.setTranslationY(enterOffset);
        box.setScaleX(0.88f);
        box.setScaleY(0.88f);
        box.animate().alpha(1f).translationY(0f).scaleX(1f).scaleY(1f)
                .setDuration(downloadStyle ? 240L : 280L)
                .setInterpolator(new OvershootInterpolator(0.65f)).start();

        final Handler handler = MAIN_HANDLER;
        handler.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (box.getParent() == null || !box.isAttachedToWindow()) {
                    if (onDone != null) onDone.run();
                    return;
                }
                box.animate().alpha(0f).translationY(enterOffset)
                        .scaleX(0.96f).scaleY(0.96f)
                        .setDuration(downloadStyle ? 160L : 180L)
                        .setInterpolator(new AccelerateInterpolator()).start();
                handler.postDelayed(new Runnable() {
                    @Override
                    public void run() {
                        if (box.getParent() != null) {
                            ((ViewGroup) box.getParent()).removeView(box);
                        }
                        if (onDone != null) onDone.run();
                    }
                }, downloadStyle ? 170L : 200L);
            }
        }, downloadStyle ? DOWNLOAD_SHOW_MS : SHOW_MS);
    }

    /** 添加下载提示的反色背景：浅色主题→深梅紫，深色主题→纯白。 */
    private static GradientDrawable makeDownloadToastBackground(Context ctx, boolean darkTheme) {
        float density = ctx.getResources().getDisplayMetrics().density;
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setCornerRadius(999f * density);
        if (darkTheme) {
            bg.setColors(new int[]{0xFFFFFFFF, 0xFFFFF7FB});
            bg.setStroke(Math.max(1, Math.round(density)), 0x33A83C76);
        } else {
            bg.setColors(new int[]{0xFF37213F, 0xFF231528});
            bg.setStroke(Math.max(1, Math.round(density)), 0x80FFD6EA);
        }
        return bg;
    }
}