package com.skyler.repofetch;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.widget.FrameLayout;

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

    /**
     * 在内容根布局最底层铺上会缓慢流动的液态玻璃背景（柔光团 + 光弧 + 泡泡），
     * 上层 ScrollView 保持透明，半透明玻璃卡片与按钮便能透出后方流动的色彩。
     */
    public static void installBackdrop(Activity a) {
        if (a == null) return;
        ViewGroup content = (ViewGroup) a.findViewById(android.R.id.content);
        if (content == null) return;
        if (content.getChildCount() > 0 && content.getChildAt(0) instanceof LiquidBackdropView) return;
        LiquidBackdropView backdrop = new LiquidBackdropView(a);
        content.addView(backdrop, 0, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        View scroll = content.getChildCount() > 1 ? content.getChildAt(1) : null;
        if (scroll != null) scroll.setBackgroundColor(0x00000000);
    }
}