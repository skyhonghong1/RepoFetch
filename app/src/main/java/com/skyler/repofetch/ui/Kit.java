package com.skyler.repofetch.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Context;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.content.res.ColorStateList;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.skyler.repofetch.R;

/** 设计系统：圆角、色彩、字号的唯一来源。 */
final class Kit {
    private Kit() {}

    static final int FILLED = 0, TONAL = 1, GHOST = 2, DANGER = 3, ACCENT = 4;

    static int dp(Context c, float v) { return Math.round(v * c.getResources().getDisplayMetrics().density); }

    @SuppressWarnings("deprecation")
    static int color(Context c, int id) { return c.getResources().getColor(id); }

    static GradientDrawable round(int color, float radiusPx) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(radiusPx);
        return d;
    }

    static TextView text(Context c, CharSequence s, float sp, int colorId, boolean bold) {
        TextView t = new TextView(c);
        t.setText(s);
        t.setTextSize(sp);
        t.setTextColor(color(c, colorId));
        if (bold) t.setTypeface(Typeface.create("sans-serif-medium", Typeface.BOLD));
        t.setLineSpacing(0, 1.15f);
        return t;
    }

    static TextView oneLine(TextView t) {
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        return t;
    }

    static TextView button(Context c, String label, int style, View.OnClickListener l) {
        int bg, fg;
        switch (style) {
            case FILLED: bg = R.color.primary; fg = R.color.on_primary; break;
            case TONAL: bg = R.color.tonal; fg = R.color.primary; break;
            case DANGER: bg = R.color.danger_soft; fg = R.color.danger; break;
            case ACCENT: bg = R.color.accent; fg = R.color.on_accent; break;
            default: bg = android.R.color.transparent; fg = R.color.muted;
        }
        TextView t = text(c, label, 14, fg, true);
        t.setGravity(Gravity.CENTER);
        t.setMinHeight(dp(c, 44));
        t.setPadding(dp(c, 16), dp(c, 8), dp(c, 16), dp(c, 8));
        t.setBackground(ripple(c, round(color(c, bg), dp(c, 14))));
        t.setOnClickListener(l);
        return t;
    }

    static RippleDrawable ripple(Context c, GradientDrawable content) {
        return new RippleDrawable(ColorStateList.valueOf(color(c, R.color.ripple)), content, round(0xFFFFFFFF, dp(c, 14)));
    }

    static ImageView icon(Context c, int drawable, int colorId, String description, View.OnClickListener l) {
        ImageView v = new ImageView(c);
        v.setImageResource(drawable);
        v.setColorFilter(color(c, colorId));
        v.setScaleType(ImageView.ScaleType.CENTER);
        v.setContentDescription(description);
        v.setMinimumWidth(dp(c, 44));
        v.setMinimumHeight(dp(c, 44));
        if (l != null) {
            v.setBackground(ripple(c, round(0, dp(c, 14))));
            v.setOnClickListener(l);
        }
        return v;
    }

    static LinearLayout col(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setOrientation(LinearLayout.VERTICAL);
        return l;
    }

    static LinearLayout row(Context c) {
        LinearLayout l = new LinearLayout(c);
        l.setGravity(Gravity.CENTER_VERTICAL);
        return l;
    }

    static LinearLayout card(Context c) {
        LinearLayout l = col(c);
        int p = dp(c, 16);
        l.setPadding(p, p, p, p);
        l.setBackground(round(color(c, R.color.surface), dp(c, 22)));
        return l;
    }

    /** 宽度铺满、带上间距。 */
    static LinearLayout.LayoutParams full(Context c, int topDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2);
        p.topMargin = dp(c, topDp);
        return p;
    }

    static LinearLayout.LayoutParams weight(float w) { return new LinearLayout.LayoutParams(0, -2, w); }

    static LinearLayout.LayoutParams wrap(Context c, int leftDp) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-2, -2);
        p.leftMargin = dp(c, leftDp);
        return p;
    }

    /** 带一键清空的输入框。返回容器，EditText 通过 out[0] 取出。 */
    static LinearLayout input(Context c, String hint, EditText[] out) {
        LinearLayout box = row(c);
        box.setBackground(round(color(c, R.color.field), dp(c, 14)));
        final EditText e = new EditText(c);
        e.setHint(hint);
        e.setTextSize(14);
        e.setTextColor(color(c, R.color.ink));
        e.setHintTextColor(color(c, R.color.muted));
        e.setBackground(null);
        e.setPadding(dp(c, 14), dp(c, 12), dp(c, 4), dp(c, 12));
        box.addView(e, weight(1));
        final ImageView clear = icon(c, R.drawable.ic_close, R.color.muted, "清空", v -> e.setText(""));
        clear.setVisibility(View.INVISIBLE);
        box.addView(clear);
        e.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void onTextChanged(CharSequence s, int a, int b, int d) { }
            @Override public void afterTextChanged(Editable s) {
                clear.setVisibility(s.length() == 0 ? View.INVISIBLE : View.VISIBLE);
            }
        });
        out[0] = e;
        return box;
    }

    static LinearLayout topBar(Context c, String title, View.OnClickListener back) {
        LinearLayout bar = row(c);
        bar.addView(icon(c, R.drawable.ic_back, R.color.ink, "返回", back));
        bar.addView(text(c, title, 20, R.color.ink, true), wrap(c, 4));
        return bar;
    }

    /** 分段选择器。 */
    static final class Segmented {
        final LinearLayout view;
        private final TextView[] items;

        Segmented(Context c, String[] labels, java.util.function.IntConsumer pick) {
            view = row(c);
            view.setPadding(dp(c, 4), dp(c, 4), dp(c, 4), dp(c, 4));
            view.setBackground(round(color(c, R.color.tonal), dp(c, 18)));
            items = new TextView[labels.length];
            for (int i = 0; i < labels.length; i++) {
                final int index = i;
                items[i] = text(c, labels[i], 13, R.color.muted, true);
                items[i].setGravity(Gravity.CENTER);
                items[i].setMinHeight(dp(c, 40));
                items[i].setOnClickListener(v -> pick.accept(index));
                view.addView(items[i], weight(1));
            }
        }

        void select(int n) {
            Context c = view.getContext();
            for (int i = 0; i < items.length; i++) {
                items[i].setSelected(i == n);
                items[i].setTextColor(color(c, i == n ? R.color.on_primary : R.color.muted));
                items[i].setBackground(i == n ? round(color(c, R.color.primary), dp(c, 14)) : null);
            }
        }

        void label(int i, String s) { items[i].setText(s); }
    }

    static void confirm(Activity a, String title, String message, String action, Runnable yes) {
        new AlertDialog.Builder(a).setTitle(title).setMessage(message)
                .setNegativeButton("取消", null).setPositiveButton(action, (d, w) -> yes.run()).show();
    }

    static void gap(ViewGroup parent, int dp) {
        parent.addView(new View(parent.getContext()), new ViewGroup.LayoutParams(-1, Kit.dp(parent.getContext(), dp)));
    }
}
