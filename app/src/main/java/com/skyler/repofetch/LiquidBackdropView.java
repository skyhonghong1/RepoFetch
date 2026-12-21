package com.skyler.repofetch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.provider.Settings;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * 液态玻璃的“可弯折背景”：蜜桃粉雾 / 夜莓玻璃底色上，多枚高饱和柔光团、
 * 折射光弧与玻璃泡泡缓慢漂浮。卡片与按钮的半透明玻璃叠在它上面，
 * 背景移动时能明显看到色彩从玻璃后方流过。
 */
public class LiquidBackdropView extends View {

    private static final float TAU = (float) (Math.PI * 2);

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Paint arcPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final RectF arcRect = new RectF();
    private final float density;
    private final boolean dark;

    private final int baseTop;
    private final int baseBottom;
    private final int colorPink;
    private final int colorLavender;
    private final int colorPeach;
    private final int colorAqua;

    private Shader baseShader;
    private final Shader[] blobShaders = new Shader[4];
    private final float[] blobRadii = new float[4];
    private final Shader[] bubbleFills = new Shader[5];
    private final float[] bubbleRadii = new float[5];
    private final float bubbleStrokeWidth;
    private final int bubbleStrokeColor;
    private final int bubbleFillColor;
    private final int arcColor;
    private int shaderW;
    private int shaderH;
    private float phase;
    private ValueAnimator animator;

    public LiquidBackdropView(Context context) {
        super(context);
        density = context.getResources().getDisplayMetrics().density;
        dark = ThemeUtil.isDark(context);
        baseTop = Util.color(context, R.attr.tGlowBaseTop);
        baseBottom = Util.color(context, R.attr.tGlowBaseBottom);
        colorPink = Util.color(context, R.attr.tGlowPink);
        colorLavender = Util.color(context, R.attr.tGlowLavender);
        colorPeach = Util.color(context, R.attr.tGlowPeach);
        colorAqua = Util.color(context, R.attr.tGlowAqua);
        bubbleFillColor = dark ? 0x59FFFFFF : 0x80FFFFFF;
        bubbleStrokeColor = dark ? 0x40FFFFFF : 0x99FFFFFF;
        arcColor = dark ? 0x1FFFFFFF : 0x66FFFFFF;
        bubbleStrokeWidth = dp(1.2f);
        float[] radiiDp = {13f, 22f, 34f, 10f, 17f};
        for (int i = 0; i < 5; i++) bubbleRadii[i] = dp(radiiDp[i]);
        arcPaint.setStyle(Paint.Style.STROKE);
        arcPaint.setStrokeCap(Paint.Cap.ROUND);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
    }

    private float dp(float v) {
        return v * density;
    }

    private boolean reducedMotion() {
        try {
            float scale = Settings.Global.getFloat(getContext().getContentResolver(),
                    Settings.Global.ANIMATOR_DURATION_SCALE, 1f);
            return scale == 0f;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void startAnim() {
        if (getVisibility() != VISIBLE) return;
        if (reducedMotion()) {
            phase = 0.14f;
            invalidate();
            return;
        }
        if (animator == null) {
            animator = ValueAnimator.ofFloat(0f, 1f);
            animator.setDuration(22000L);
            animator.setRepeatCount(ValueAnimator.INFINITE);
            animator.setInterpolator(new LinearInterpolator());
            animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
                @Override
                public void onAnimationUpdate(ValueAnimator animation) {
                    phase = (Float) animation.getAnimatedValue();
                    invalidate();
                }
            });
        }
        if (!animator.isRunning()) animator.start();
    }

    private void stopAnim() {
        if (animator != null && animator.isRunning()) animator.cancel();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAnim();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onWindowVisibilityChanged(int visibility) {
        super.onWindowVisibilityChanged(visibility);
        if (visibility == VISIBLE) startAnim();
        else stopAnim();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        if (w <= 0 || h <= 0) return;
        shaderW = w;
        shaderH = h;
        baseShader = new LinearGradient(0, 0, 0, h, baseTop, baseBottom, Shader.TileMode.CLAMP);
        blobRadii[0] = w * 0.86f;
        blobRadii[1] = w * 0.92f;
        blobRadii[2] = w * 0.95f;
        blobRadii[3] = w * 0.78f;
        blobShaders[0] = blob(blobRadii[0], colorPink);
        blobShaders[1] = blob(blobRadii[1], colorLavender);
        blobShaders[2] = blob(blobRadii[2], colorPeach);
        blobShaders[3] = blob(blobRadii[3], colorAqua);
        for (int i = 0; i < 5; i++) {
            float r = Math.max(1f, bubbleRadii[i]);
            bubbleFills[i] = new RadialGradient(0, 0, r,
                    new int[]{bubbleFillColor, withAlpha(bubbleFillColor, 0.32f), 0x00FFFFFF},
                    new float[]{0f, 0.58f, 1f}, Shader.TileMode.CLAMP);
        }
    }

    private static Shader blob(float radius, int color) {
        int mid = withAlpha(color, 0.55f);
        return new RadialGradient(0, 0, Math.max(1f, radius),
                new int[]{color, mid, color & 0x00FFFFFF},
                new float[]{0f, 0.48f, 1f}, Shader.TileMode.CLAMP);
    }

    private static int withAlpha(int color, float factor) {
        int a = Math.round(Color.alpha(color) * factor);
        return (a << 24) | (color & 0x00FFFFFF);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;
        if (baseShader == null || shaderW != w || shaderH != h) onSizeChanged(w, h, 0, 0);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(baseShader);
        canvas.drawRect(0, 0, w, h, paint);
        paint.setShader(null);

        float p = phase;
        float a = TAU * p;

        // 1) 四枚缓慢漂移的柔光团，让玻璃后面的颜色真的在流动
        drawBlob(canvas, 0, w * (0.92f + 0.07f * (float) Math.cos(a)),
                h * (0.09f + 0.04f * (float) Math.sin(a * 1.0f + 0.4f)));
        drawBlob(canvas, 1, w * (0.04f + 0.07f * (float) Math.cos(a + 1.7f)),
                h * (0.31f + 0.05f * (float) Math.sin(a * 0.9f + 2.1f)));
        drawBlob(canvas, 2, w * (0.90f + 0.06f * (float) Math.sin(a + 0.8f)),
                h * (0.67f + 0.05f * (float) Math.cos(a * 1.1f)));
        drawBlob(canvas, 3, w * (0.10f + 0.07f * (float) Math.sin(a * 1.2f)),
                h * (0.86f + 0.04f * (float) Math.cos(a + 1.1f)));

        // 2) 两条缓慢旋转的巨大折射光弧，像液态玻璃边缘弯曲后的高光
        arcPaint.setColor(arcColor);
        arcPaint.setStrokeWidth(dp(20f));
        float ringR = w * 0.78f;
        arcRect.set(w * 0.55f - ringR, h * 0.24f - ringR, w * 0.55f + ringR, h * 0.24f + ringR);
        canvas.drawArc(arcRect, 118f + p * 24f, 118f, false, arcPaint);
        arcPaint.setStrokeWidth(dp(9f));
        arcPaint.setColor(dark ? 0x14FFFFFF : 0x40FFFFFF);
        arcRect.set(w * 0.44f - ringR, h * 0.82f - ringR, w * 0.44f + ringR, h * 0.82f + ringR);
        canvas.drawArc(arcRect, 292f + p * 18f, 96f, false, arcPaint);

        // 3) 低透明度玻璃泡泡：上浮、轻摆，带镜面轮廓
        drawBubble(canvas, 0.81f, 0.17f, 0.085f, 0.04f, 0, w, h, a);
        drawBubble(canvas, 0.13f, 0.44f, 0.045f, 0.05f, 1, w, h, a);
        drawBubble(canvas, 0.72f, 0.77f, 0.06f, 0.03f, 2, w, h, a);
        drawBubble(canvas, 0.23f, 0.14f, 0.032f, 0.035f, 3, w, h, a);
        drawBubble(canvas, 0.28f, 0.68f, 0.05f, 0.04f, 4, w, h, a);
    }

    private void drawBlob(Canvas canvas, int index, float cx, float cy) {
        Shader shader = blobShaders[index];
        if (shader == null) return;
        paint.setShader(shader);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.drawCircle(0, 0, blobRadii[index], paint);
        canvas.restore();
        paint.setShader(null);
    }

    private void drawBubble(Canvas canvas, float nx, float ny, float ly, float amp,
                            int idx, int w, int h, float a) {
        float cx = w * (nx + (float) Math.sin(a * 1.2f + idx * 1.3f) * amp);
        float cy = h * (ny + (float) Math.cos(a * 0.9f + idx * 1.7f) * ly);
        float r = bubbleRadii[idx];
        paint.setShader(bubbleFills[idx]);
        canvas.save();
        canvas.translate(cx, cy);
        canvas.drawCircle(0, 0, r, paint);
        canvas.restore();
        paint.setShader(null);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(bubbleStrokeWidth);
        paint.setColor(bubbleStrokeColor);
        canvas.drawCircle(cx, cy, r, paint);
        paint.setStyle(Paint.Style.FILL);
        // 左上角一小段镜面高光
        arcPaint.setColor(dark ? 0x66FFFFFF : 0xB3FFFFFF);
        arcPaint.setStrokeWidth(dp(1.6f));
        arcRect.set(cx - r * 0.72f, cy - r * 0.72f, cx + r * 0.72f, cy + r * 0.72f);
        canvas.drawArc(arcRect, 198f, 52f, false, arcPaint);
    }
}