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
    private float[] spans = new float[0];
    private int fill;

    SegmentBar(Context c) { super(c); }

    /** 按各分块在文件中的实际位置绘制已完成部分。 */
    void set(Task t) {
        Task.Block[] blocks = t.blocks;
        float[] s = new float[t.total > 0 ? blocks.length * 2 : 0];
        for (int i = 0; i * 2 < s.length; i++) {
            s[i * 2] = (float) blocks[i].start / t.total;
            s[i * 2 + 1] = (float) blocks[i].done / t.total;
        }
        spans = s;
        fill = Kit.color(getContext(), t.state == Task.FAILED ? R.color.danger
                : t.state == Task.PAUSED ? R.color.muted
                : t.state == Task.RETRYING ? R.color.warning : R.color.progress);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        float w = getWidth(), h = getHeight(), gap = Kit.dp(getContext(), 1);
        rect.set(0, 0, w, h);
        paint.setColor(Kit.color(getContext(), R.color.track));
        canvas.drawRoundRect(rect, h / 2, h / 2, paint);
        paint.setColor(fill);
        for (int i = 0; i + 1 < spans.length; i += 2) {
            if (spans[i + 1] <= 0) continue;
            float x = spans[i] * w;
            rect.set(x, 0, x + Math.max(gap, spans[i + 1] * w - gap), h);
            canvas.drawRoundRect(rect, gap, gap, paint);
        }
    }
}
