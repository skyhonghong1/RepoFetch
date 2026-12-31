package com.skyler.repofetch.core;

import java.util.Locale;

public final class Fmt {
    private Fmt() {}

    public static String size(long b) {
        if (b < 0) return "未知大小";
        if (b < 1024) return b + " B";
        double v = b / 1024.0;
        if (v < 1024) return String.format(Locale.ROOT, "%.1f KB", v);
        v /= 1024;
        if (v < 1024) return String.format(Locale.ROOT, "%.1f MB", v);
        return String.format(Locale.ROOT, "%.2f GB", v / 1024);
    }
}
