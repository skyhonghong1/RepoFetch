package com.skyler.repofetch;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;
import android.view.ViewTreeObserver;
import android.view.animation.PathInterpolator;
import android.widget.RadioGroup;
import android.widget.TextView;

/**
 * GlassTabs：仍然是一个标准 RadioGroup（子项仍是 RadioButton，id 与选中回调完全不变），
 * 额外在选中项后面绘制一枚会在选项之间滑动、带弹簧感与镜面高光的液态玻璃透镜。
 */
public class GlassTabsGroup extends RadioGroup {

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.DITHER_FLAG);
    private final RectF current = new RectF();
    private final RectF animFrom = new RectF();
    private final RectF animTo = new RectF();
    private final RectF tmp = new RectF();
    private final RectF targetRect = new RectF();
    private final float density;

    private final int lensTop;
    private final int lensBottom;
    private final int lensBorder;
    private final int lensShadow;
    private final int sheen;
    private final int textSelected;
    private final int textUnselected;

    private int lastId = Integer.MIN_VALUE;
    private boolean animating;
    private ValueAnimator animator;
    private float shaderHeight = -1f;
    private float shaderTop = -1f;
    private Shader bodyShader;
    private Shader sheenShader;

    private final ViewTreeObserver.OnPreDrawListener preDraw = new ViewTreeObserver.OnPreDrawListener() {
        @Override
        public boolean onPreDraw() {
            syncState();
            return true;
        }
    };

    public GlassTabsGroup(Context context) {
        this(context, null);
    }

    public GlassTabsGroup(Context context, AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public GlassTabsGroup(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs);
        density = context.getResources().getDisplayMetrics().density;
        lensTop = Util.color(context, R.attr.tLensTop);
        lensBottom = Util.color(context, R.attr.tLensBottom);
        lensBorder = Util.color(context, R.attr.tLensBorder);
        lensShadow = Util.color(context, R.attr.tGlassShadow);
        sheen = Util.color(context, R.attr.tBtnSheen);
        textSelected = Util.color(context, R.attr.tText);
        textUnselected = Util.color(context, R.attr.tSub);
        setWillNotDraw(false);
    }

    private float dp(float v) {
        return v * density;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        getViewTreeObserver().addOnPreDrawListener(preDraw);
    }

    @Override
    protected void onDetachedFromWindow() {
        getViewTreeObserver().removeOnPreDrawListener(preDraw);
        if (animator != null) animator.cancel();
        super.onDetachedFromWindow();
    }

    @Override
    public void check(int id) {
        super.check(id);
        syncState();
        invalidate();
    }

    @Override
    public void clearCheck() {
        super.clearCheck();
        syncState();
        invalidate();
    }

    private RectF rectFor(View child) {
        tmp.set(child.getLeft() + dp(1.5f), child.getTop() + dp(1f),
                child.getRight() - dp(1.5f), child.getBottom() - dp(1f));
        return tmp;
    }

    private void syncState() {
        int id = getCheckedRadioButtonId();
        boolean idChanged = id != lastId;
        View targetView = id == -1 ? null : findViewById(id);
        boolean hasTarget = false;
        if (targetView != null && targetView.getWidth() > 0 && targetView.getHeight() > 0) {
            targetRect.set(rectFor(targetView));
            hasTarget = true;
        }
        if (!hasTarget) {
            if (idChanged) {
                lastId = id;
                applyTextColors(id);
            }
            return;
        }
        if (idChanged || current.isEmpty()) {
            if (lastId == Integer.MIN_VALUE || current.isEmpty()) {
                current.set(targetRect);
                animFrom.set(targetRect);
                animTo.set(targetRect);
                animating = false;
            } else {
                animFrom.set(current);
                animTo.set(targetRect);
                startLensAnimation();
            }
            lastId = id;
            applyTextColors(id);
        } else if (!animating && (Math.abs(current.left - targetRect.left) > 0.5f
                || Math.abs(current.top - targetRect.top) > 0.5f
                || Math.abs(current.right - targetRect.right) > 0.5f
                || Math.abs(current.bottom - targetRect.bottom) > 0.5f)) {
            // 旋转屏幕 / 布局尺寸变化：透镜直接吸附到新的选中项
            current.set(targetRect);
            animTo.set(targetRect);
            invalidate();
        }
    }

    private void applyTextColors(int checkedId) {
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (!(child instanceof TextView)) continue;
            boolean checked = child.getId() == checkedId;
            TextView tv = (TextView) child;
            tv.setTextColor(checked ? textSelected : textUnselected);
            tv.setTypeface(Typeface.create("sans-serif-medium", checked ? Typeface.BOLD : Typeface.NORMAL));
        }
    }

    private void startLensAnimation() {
        if (animator != null) animator.cancel();
        animating = true;
        animator = ValueAnimator.ofFloat(0f, 1f);
        animator.setDuration(340L);
        animator.setInterpolator(new PathInterpolator(0.22f, 1f, 0.36f, 1f));
        animator.addUpdateListener(new ValueAnimator.AnimatorUpdateListener() {
            @Override
            public void onAnimationUpdate(ValueAnimator animation) {
                float f = (Float) animation.getAnimatedValue();
                current.left = animFrom.left + (animTo.left - animFrom.left) * f;
                current.top = animFrom.top + (animTo.top - animFrom.top) * f;
                current.right = animFrom.right + (animTo.right - animFrom.right) * f;
                current.bottom = animFrom.bottom + (animTo.bottom - animFrom.bottom) * f;
                invalidate();
            }
        });
        animator.addListener(new android.animation.AnimatorListenerAdapter() {
            @Override
            public void onAnimationEnd(android.animation.Animator animation) {
                current.set(animTo);
                animating = false;
                invalidate();
            }

            @Override
            public void onAnimationCancel(android.animation.Animator animation) {
                animating = false;
            }
        });
        animator.start();
    }

    @Override
    protected void dispatchDraw(Canvas canvas) {
        syncState();
        drawLens(canvas);
        super.dispatchDraw(canvas);
    }

    private void ensureLensShaders(float h, float top) {
        if (bodyShader != null && Math.abs(shaderHeight - h) < 0.5f
                && Math.abs(shaderTop - top) < 0.5f) return;
        shaderHeight = h;
        shaderTop = top;
        bodyShader = new LinearGradient(0, top, 0, top + h, lensTop, lensBottom, Shader.TileMode.CLAMP);
        sheenShader = new LinearGradient(0, top, 0, top + h * 0.58f, sheen,
                sheen & 0x00FFFFFF, Shader.TileMode.CLAMP);
    }

    private void drawLens(Canvas canvas) {
        if (current.isEmpty() || current.width() <= 1f || current.height() <= 1f) return;
        float r = current.height() / 2f;
        float h = current.height();

        paint.setStyle(Paint.Style.FILL);
        paint.setColor(lensShadow);
        canvas.drawRoundRect(current.left, current.top + dp(1.6f), current.right,
                current.bottom + dp(1.6f), r, r, paint);

        ensureLensShaders(h, current.top);
        // setColor(半透明阴影色) 会把 Paint 的 alpha 一并降到阴影透明度；切回 shader 前必须恢复 255，
        // 否则白色玻璃体与镜面高光都会被按阴影透明度再次衰减，浅色主题下透镜看起来仍是轨道粉色。
        paint.setShader(bodyShader);
        paint.setAlpha(255);
        canvas.drawRoundRect(current, r, r, paint);

        paint.setShader(sheenShader);
        paint.setAlpha(255);
        canvas.drawRoundRect(current, r, r, paint);
        paint.setShader(null);

        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(dp(1.2f));
        paint.setColor(lensBorder);
        float inset = dp(0.6f);
        canvas.drawRoundRect(current.left + inset, current.top + inset,
                current.right - inset, current.bottom - inset, r, r, paint);
        paint.setStrokeWidth(dp(0.8f));
        paint.setColor(0x99FFFFFF);
        float inner = dp(2.2f);
        canvas.drawRoundRect(current.left + inner, current.top + inner,
                current.right - inner, current.bottom - inner, r - inner, r - inner, paint);
        paint.setStyle(Paint.Style.FILL);
    }
}