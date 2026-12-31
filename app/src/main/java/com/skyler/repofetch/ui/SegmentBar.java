package com.skyler.repofetch.ui;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

import com.skyler.repofetch.R;
import com.skyler.repofetch.core.Task;

/** 签名元素：每个线程一格，各自填充。 */
final class SegmentBar extends View {
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private float[] parts = new float[1];
    private int fill;

    SegmentBar(Context c) { super(c); }

    void set(Task t) {
        int n = Math.max(1, t.segDone.length);
        float[] p = new float[n];
        if (t.total > 0 && t.segDone.length > 0) {
            for (int i = 0; i < n; i++) {
                long len = t.segEnd(i) - t.segStart(i) + 1;
                p[i] = Math.min(1f, (float) t.segDone[i] / len);
            }
        }
        parts = p;
        fill = Kit.color(getContext(), t.state == Task.FAILED ? R.color.danger
                : t.state == Task.PAUSED ? R.color.muted
                : t.state == Task.RETRYING ? R.color.warning : R.color.progress);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float gap = Kit.dp(getContext(), 3), h = getHeight(), r = h / 2;
        float w = (getWidth() - gap * (parts.length - 1)) / parts.length;
        for (int i = 0; i < parts.length; i++) {
            float x = i * (w + gap);
            rect.set(x, 0, x + w, h);
            paint.setColor(Kit.color(getContext(), R.color.track));
            canvas.drawRoundRect(rect, r, r, paint);
            if (parts[i] > 0) {
                rect.right = x + Math.max(h, w * parts[i]);
                paint.setColor(fill);
                canvas.drawRoundRect(rect, r, r, paint);
            }
        }
    }
}
