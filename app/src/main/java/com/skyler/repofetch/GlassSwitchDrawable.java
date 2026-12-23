package com.skyler.repofetch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.drawable.Drawable;
import android.view.animation.OvershootInterpolator;

/**
 * Liquid Glass Switch：CheckBox 的自定义 button drawable，行为仍是标准 CheckBox，
 * 但外观是玻璃轨道 + 白色磨砂玻璃圆钮，并在切换时带轻微果冻回弹。
 */
public class GlassSwitchDrawable extends Drawable {

    private final Context context;
    private final float density;
    private final int widthPx;
    private final int heightPx;
    private final float knobSize;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final RectF rect = new RectF();
    private final RectF knobRect = new RectF();

    private final Shader trackOn;
    private final Shader trackOff;
    private final Shader knobShader;
    private final Shader knobHighlight;
    private final int colorTrack;
    private final int colorBorder;
    private final int colorOutline;
    private final int colorKnobBorder;
    private final int colorShadow;
    private final int colorSheen;

    private boolean lastChecked;
    private float fraction;
    private ValueAnimator animator;

    public GlassSwitchDrawable(Context context) {
        this.context = context;
        density = context.getResources().getDisplayMetrics().density;
        widthPx = Math.round(dp(48));
        heightPx = Math.round(dp(28));
        knobSize = dp(22);
        colorTrack = Util.color(context, R.attr.tTrack);
        colorBorder = Util.color(context, R.attr.tLensBorder);
        colorOutline = Util.color(context, R.attr.tGlassOutline);
        colorKnobBorder = Util.color(context, R.attr.tBtnStroke);
        colorShadow = Util.color(context, R.attr.tGlassShadow);
        colorSheen = Util.color(context, R.attr.tBtnSheen);
        int start = Util.color(context, R.attr.tAccentGradStart);
        int end = Util.color(context, R.attr.tAccentGradEnd);
        trackOn = new LinearGradient(0, 0, widthPx, 0, start, end, Shader.TileMode.CLAMP);
        trackOff = new LinearGradient(0, 0, 0, heightPx,
                Util.color(context, R.attr.tBtnGlassTop), Util.color(context, R.attr.tBtnGlassBottom),
                Shader.TileMode.CLAMP);
        knobShader = new LinearGradient(0, 0, 0, knobSize,
                Util.color(context, R.attr.tLensTop), Util.color(context, R.attr.tLensBottom),
                Shader.TileMode.CLAMP);
        knobHighlight = new RadialGradient(knobSize * 0.34f, knobSize * 0.24f, knobSize * 0.62f,
                new int[]{0xCCFFFFFF, 0x00FFFFFF}, new float[]{0f, 1f}, Shader.TileMode.CLAMP);
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    public int getIntrinsicWidth() {
        return widthPx;
    }

    @Override
    public int getIntrinsicHeight() {
        return heightPx;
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
        animator.setDuration(240L);
        animator.setInterpolator(new OvershootInterpolator(0.55f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                fraction = Math.max(0f, Math.min(1.03f, (Float) animation.getAnimatedValue()));
                invalidateSelf();
            }
        });
        animator.start();
    }

    /** 当前圆钮进度（0 = 关，1 = 开），供手势拖动读取。 */
    public float getFraction() {
        return fraction;
    }

    /** 手指按住左右滑动时直接驱动圆钮，不播放回弹动画。 */
    public void setDragFraction(float value) {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        fraction = Math.max(0f, Math.min(1f, value));
        invalidateSelf();
    }

    /** 松手后回弹到最终状态；不改 CheckBox 自身状态，只负责视觉收尾。 */
    public void settleTo(boolean checked) {
        lastChecked = checked;
        animateTo(checked ? 1f : 0f);
    }

    /** 页面初始化时直接同步到真实状态，避免首帧出现多余的开关动画。 */
    public void syncTo(boolean checked) {
        if (animator != null) {
            animator.cancel();
            animator = null;
        }
        lastChecked = checked;
        fraction = checked ? 1f : 0f;
        invalidateSelf();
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
        float w = widthPx;
        float h = heightPx;
        float r = h / 2f;

        // 轨道柔影
        rect.set(0, dp(1.5f), w, h + dp(1f));
        paint.setStyle(Paint.Style.FILL);
        paint.setShader(null);
        paint.setColor(colorShadow);
        canvas.drawRoundRect(rect, r, r, paint);

        rect.set(0, dp(1f), w, h - dp(1f));
        float tr = rect.height() / 2f;

        // 关闭轨道：透明玻璃
        paint.setShader(trackOff);
        canvas.drawRoundRect(rect, tr, tr, paint);

        // 开启轨道：粉紫渐变，按动画进度淡入
        if (fraction > 0f) {
            paint.setShader(trackOn);
            paint.setAlpha(Math.min(255, Math.round(255 * fraction)));
            canvas.drawRoundRect(rect, tr, tr, paint);
            paint.setAlpha(255);
        }
        paint.setShader(null);

        // 轨道顶部镜面与描边
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.1f));
        paint.setColor(colorBorder);
        canvas.drawRoundRect(rect, tr, tr, paint);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(colorSheen);
        RectF inner = new RectF(rect.left + dp(2f), rect.top + dp(2f),
                rect.right - dp(2f), rect.bottom - dp(2f));
        canvas.drawRoundRect(inner, inner.height() / 2f, inner.height() / 2f, paint);

        // 磨砂玻璃圆钮
        float travel = w - dp(6f) - knobSize;
        float kx = dp(3f) + travel * Math.max(0f, Math.min(1.03f, fraction));
        float ky = (h - knobSize) / 2f;
        knobRect.set(kx, ky, kx + knobSize, ky + knobSize);

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(colorShadow);
        canvas.drawCircle(knobRect.centerX(), knobRect.centerY() + dp(1.5f), knobSize / 2f + dp(0.5f), paint);

        paint.setShader(knobShader);
        canvas.drawCircle(knobRect.centerX(), knobRect.centerY(), knobSize / 2f, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1f));
        paint.setColor(colorKnobBorder);
        canvas.drawCircle(knobRect.centerX(), knobRect.centerY(), knobSize / 2f - dp(0.5f), paint);
        paint.setStyle(Paint.Style.FILL);

        canvas.save();
        canvas.translate(knobRect.left, knobRect.top);
        paint.setShader(knobHighlight);
        canvas.drawCircle(knobSize / 2f, knobSize / 2f, knobSize / 2f - dp(1f), paint);
        canvas.restore();
        paint.setShader(null);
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