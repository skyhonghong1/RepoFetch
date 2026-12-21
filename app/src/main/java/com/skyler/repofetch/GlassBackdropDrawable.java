package com.skyler.repofetch;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;

/**
 * 柔光玻璃背景：奶油粉紫渐变底色 + 轻盈光晕，让半透明卡片有可折射的色彩层次。
 * 纯原生 Canvas 绘制，不依赖高版本系统模糊 API，Android 7 起即可使用。
 */
public class GlassBackdropDrawable extends Drawable {

    private final int baseTop;
    private final int baseBottom;
    private final int glowPink;
    private final int glowLavender;
    private final int glowPeach;
    private final boolean dark;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private int width;
    private int height;
    private Shader baseShader;
    private Shader pinkGlow;
    private Shader lavenderGlow;
    private Shader peachGlow;
    private Shader pinkBottomGlow;

    public GlassBackdropDrawable(Context context) {
        dark = ThemeUtil.isDark(context);
        baseTop = Util.color(context, R.attr.tGlowBaseTop);
        baseBottom = Util.color(context, R.attr.tGlowBaseBottom);
        glowPink = Util.color(context, R.attr.tGlowPink);
        glowLavender = Util.color(context, R.attr.tGlowLavender);
        glowPeach = Util.color(context, R.attr.tGlowPeach);
        paint.setDither(true);
        bubblePaint.setStyle(Paint.Style.STROKE);
        bubblePaint.setStrokeWidth(dp(context, 1f));
        bubblePaint.setColor(dark ? 0x22FFFFFF : 0x66FFFFFF);
    }

    private static float dp(Context c, float v) {
        return v * c.getResources().getDisplayMetrics().density;
    }

    @Override
    public void draw(Canvas canvas) {
        int w = getBounds().width();
        int h = getBounds().height();
        if (w <= 0 || h <= 0) return;
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        ensureShaders(w, h);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(baseShader);
        canvas.drawRect(0, 0, w, h, paint);

        drawGlow(canvas, w * 0.92f, h * 0.10f, w * 0.86f, pinkGlow);
        drawGlow(canvas, w * 0.02f, h * 0.30f, w * 0.82f, lavenderGlow);
        drawGlow(canvas, w * 0.90f, h * 0.72f, w * 0.92f, peachGlow);
        drawGlow(canvas, w * 0.04f, h * 0.96f, w * 0.74f, pinkBottomGlow);

        // 两枚很淡的玻璃泡泡，给背景一点轻盈的景深。
        canvas.drawCircle(w * 0.82f, h * 0.17f, w * 0.16f, bubblePaint);
        canvas.drawCircle(w * 0.12f, h * 0.46f, w * 0.09f, bubblePaint);
        canvas.restore();
    }

    private void ensureShaders(int w, int h) {
        if (w == width && h == height && baseShader != null) return;
        width = w;
        height = h;
        baseShader = new LinearGradient(0, 0, 0, h, baseTop, baseBottom, Shader.TileMode.CLAMP);
        pinkGlow = radial(w * 0.92f, h * 0.10f, w * 0.86f, glowPink);
        lavenderGlow = radial(w * 0.02f, h * 0.30f, w * 0.82f, glowLavender);
        peachGlow = radial(w * 0.90f, h * 0.72f, w * 0.92f, glowPeach);
        pinkBottomGlow = radial(w * 0.04f, h * 0.96f, w * 0.74f, glowPink);
    }

    private static Shader radial(float cx, float cy, float radius, int color) {
        int clear = color & 0x00FFFFFF;
        return new RadialGradient(cx, cy, Math.max(1f, radius),
                new int[]{color, color, clear},
                new float[]{0f, 0.42f, 1f},
                Shader.TileMode.CLAMP);
    }

    private void drawGlow(Canvas canvas, float cx, float cy, float radius, Shader shader) {
        paint.setShader(shader);
        canvas.drawCircle(cx, cy, Math.max(1f, radius), paint);
    }

    @Override
    public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter colorFilter) {
        paint.setColorFilter(colorFilter);
    }

    @Override
    @SuppressWarnings("deprecation")
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
