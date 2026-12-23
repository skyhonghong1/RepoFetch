package com.skyler.repofetch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.animation.DecelerateInterpolator;

/**
 * Liquid Glass Checkbox / Radio：镜像单选的 RadioButton 自定义 button drawable。
 * 仍由标准 RadioButton 管理选中状态，只把外观换成带折射描边的玻璃圆片。
 */
public class GlassRadioDrawable extends Drawable {

    private final float density;
    private final float sizePx;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final Shader baseShader;
    private final Shader onShader;
    private final Shader glowShader;
    private final int colorBorder;
    private final int colorOnBorder;
    private final int colorShadow;
    private final int colorSheen;

    private boolean lastChecked;
    private float fraction;
    private ValueAnimator animator;

    public GlassRadioDrawable(Context context) {
        density = context.getResources().getDisplayMetrics().density;
        sizePx = dp(24f);
        colorBorder = Util.color(context, R.attr.tBtnStroke);
        colorOnBorder = Util.color(context, R.attr.tLensBorder);
        colorShadow = Util.color(context, R.attr.tGlassShadow);
        colorSheen = Util.color(context, R.attr.tBtnSheen);
        baseShader = new LinearGradient(0, 0, 0, sizePx,
                Util.color(context, R.attr.tBtnGlassTop), Util.color(context, R.attr.tBtnGlassBottom),
                Shader.TileMode.CLAMP);
        int start = Util.color(context, R.attr.tAccentGradStart);
        int end = Util.color(context, R.attr.tAccentGradEnd);
        onShader = new RadialGradient(sizePx * 0.36f, sizePx * 0.30f, sizePx * 0.62f,
                new int[]{start, end}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
        glowShader = new RadialGradient(sizePx * 0.5f, sizePx * 0.5f, sizePx * 0.45f,
                new int[]{0xCCFFFFFF, 0x00FFFFFF}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    public int getIntrinsicWidth() {
        return Math.round(sizePx);
    }

    @Override
    public int getIntrinsicHeight() {
        return Math.round(sizePx);
    }

    @Override
    public boolean isStateful() {
        return true;
    }

    @Override
    protected boolean onStateChange(int[] state) {
        boolean checked = false;
        for (int s : state) {
            if (s == android.R.attr.state_checked) {
                checked = true;
                break;
            }
        }
        if (checked != lastChecked) {
            lastChecked = checked;
            animateTo(checked ? 1f : 0f);
        }
        return true;
    }

    private void animateTo(float target) {
        if (animator != null) animator.cancel();
        animator = ValueAnimator.ofFloat(fraction, target);
        animator.setDuration(200L);
        animator.setInterpolator(new DecelerateInterpolator(1.4f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                fraction = (Float) animation.getAnimatedValue();
                invalidateSelf();
            }
        });
        animator.start();
    }

    @Override
    public void jumpToCurrentState() {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        fraction = lastChecked ? 1f : 0f;
        invalidateSelf();
    }

    @Override
    public void draw(Canvas canvas) {
        float c = sizePx / 2f;
        float outerR = sizePx / 2f - dp(2f);

        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(colorShadow);
        canvas.drawCircle(c, c + dp(1f), outerR + dp(0.5f), paint);

        paint.setShader(baseShader);
        paint.setAlpha(255);
        canvas.drawCircle(c, c, outerR, paint);
        paint.setShader(null);

        if (fraction > 0f) {
            paint.setShader(onShader);
            paint.setAlpha(Math.min(255, Math.round(255 * fraction)));
            canvas.drawCircle(c, c, outerR - dp(1.8f), paint);
            paint.setAlpha(255);
            paint.setShader(null);

            // 中心白色果冻圆点
            paint.setColor(0xFFFFFFFF);
            float dotR = dp(4.2f) * Math.min(1f, fraction);
            canvas.drawCircle(c, c, dotR, paint);
            if (fraction > 0.5f) {
                paint.setShader(glowShader);
                paint.setAlpha(Math.min(255, Math.round((fraction - 0.5f) * 2f * 200f)));
                canvas.drawCircle(c, c, outerR, paint);
                paint.setAlpha(255);
                paint.setShader(null);
            }
        }

        // 玻璃边缘描边
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(fraction > 0.5f ? colorOnBorder : colorBorder);
        canvas.drawCircle(c, c, outerR, paint);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(colorSheen);
        canvas.drawArc(c - outerR + dp(2.5f), c - outerR + dp(2.5f),
                c + outerR - dp(2.5f), c + outerR - dp(2.5f), 198f, 72f, false, paint);
        paint.setStyle(Paint.Style.FILL);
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