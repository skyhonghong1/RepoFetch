package com.skyler.repofetch;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;
import android.widget.ImageView;

public class ThemeUtil {

    public static boolean isDark(Context c) {
        String mode = Prefs.theme(c);
        if (Prefs.THEME_DARK.equals(mode)) return true;
        if (Prefs.THEME_LIGHT.equals(mode)) return false;
        int ui = c.getResources().getConfiguration().uiMode & Configuration.UI_MODE_NIGHT_MASK;
        return ui == Configuration.UI_MODE_NIGHT_YES;
    }

    public static void apply(Activity a) {
        a.setTheme(isDark(a) ? R.style.AppTheme_Dark : R.style.AppTheme_Light);
        Window w = a.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new GlassBackdropDrawable(a));
        }
    }

    private static final String TAG_STATIC_BACKDROP = "repofetch_static_backdrop";

    /**
     * 在内容根布局最底层铺上静态液态玻璃背景图片（浅色/深色各一张，居中裁切），
     * 不使用任何动画或动态绘制；上层 ScrollView 保持透明，半透明玻璃卡片能透出背景图的柔光与玻璃质感。
     */
    public static void installBackdrop(Activity a) {
        if (a == null) return;
        ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
        if (content == null) return;
        if (content.getChildCount() > 0) {
            View first = content.getChildAt(0);
            if (first != null && TAG_STATIC_BACKDROP.equals(first.getTag())) return;
        }
        ImageView backdrop = new ImageView(a);
        backdrop.setTag(TAG_STATIC_BACKDROP);
        backdrop.setScaleType(ImageView.ScaleType.CENTER_CROP);
        backdrop.setImageResource(isDark(a) ? R.drawable.bg_static_dark : R.drawable.bg_static_light);
        backdrop.setContentDescription(null);
        backdrop.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        backdrop.setClickable(false);
        backdrop.setFocusable(false);
        content.addView(backdrop, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View scroll = content.getChildCount() > 1 ? content.getChildAt(1) : null;
        if (scroll != null) scroll.setBackgroundColor(0x00000000);
    }
}