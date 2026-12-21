package com.skyler.repofetch;

import android.content.Context;
import android.content.SharedPreferences;

/** 通用偏好：主题、下载目录。 */
public class Prefs {

    public static final String THEME_SYSTEM = "system";
    public static final String THEME_DARK = "dark";
    public static final String THEME_LIGHT = "light";

    public static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("cfg", Context.MODE_PRIVATE);
    }

    public static String theme(Context c) {
        return sp(c).getString("theme", THEME_SYSTEM);
    }

    public static void setTheme(Context c, String theme) {
        sp(c).edit().putString("theme", theme).apply();
    }

    public static String dirUri(Context c) {
        return sp(c).getString("dir_uri", "");
    }

    public static String dirName(Context c) {
        return sp(c).getString("dir_name", "");
    }

    public static boolean hasDir(Context c) {
        return dirUri(c).length() > 0;
    }

    public static void setDir(Context c, String uri, String name) {
        sp(c).edit().putString("dir_uri", uri).putString("dir_name", name).apply();
    }

    public static boolean dirPrompted(Context c) {
        return sp(c).getBoolean("dir_prompted", false);
    }

    public static void setDirPrompted(Context c) {
        sp(c).edit().putBoolean("dir_prompted", true).apply();
    }
}
