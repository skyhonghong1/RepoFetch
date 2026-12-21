package com.skyler.repofetch;

import android.app.Activity;
import android.content.Context;
import android.content.res.Configuration;
import android.view.Window;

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
}
