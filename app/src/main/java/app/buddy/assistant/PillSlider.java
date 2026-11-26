package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

/**
 * Thick rounded pill slider with step dots and a crisp white thumb knob,
 * matching the sleek effort-level selector style.
 */
final class PillSlider extends View {
    interface OnChange {
        void onChanged(int index);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();

    private int steps = 4;
    private int index = 1;
    private float dragFrac = -1f;
    private OnChange listener;

    PillSlider(Context c) {
        super(c);
        trackPaint.setColor(0xFF2A2B2F);
        borderPaint.setStyle(Paint.Style.STROKE);
        borderPaint.setColor(0x44FFFFFF);
        borderPaint.setStrokeWidth(Ui.dp(c, 1));
        fillPaint.setColor(0xFFFF7A59);
        thumbPaint.setColor(Color.WHITE);
    }

    void setup(int count, int currentIndex, OnChange onChange) {
        this.steps = Math.max(2, count);
        this.index = Math.max(0, Math.min(this.steps - 1, currentIndex));
        this.listener = onChange;
        invalidate();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int h = Ui.dp(getContext(), 48);
        setMeasuredDimension(getDefaultSize(Ui.dp(getContext(), 260), wSpec), h);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float pad = Ui.dp(getContext(), 2);
        float innerPad = Ui.dp(getContext(), 5);
        float r = (h - 2 * pad) / 2f;

        // Outer pill track
        trackRect.set(pad, pad, w - pad, h - pad);
        c.drawRoundRect(trackRect, r, r, trackPaint);
        c.drawRoundRect(trackRect, r, r, borderPaint);

        float frac = dragFrac >= 0f ? dragFrac : (float) index / (steps - 1);
        float thumbR = (h - 2 * innerPad) / 2f - Ui.dp(getContext(), 2);
        float leftCenter = innerPad + thumbR + Ui.dp(getContext(), 2);
        float rightCenter = w - innerPad - thumbR - Ui.dp(getContext(), 2);
        float span = Math.max(1f, rightCenter - leftCenter);
        float thumbX = leftCenter + span * frac;

        // Active colored pill fill
        float fillR = (h - 2 * innerPad) / 2f;
        fillRect.set(innerPad, innerPad, Math.max(innerPad + 2 * fillR, thumbX + fillR), h - innerPad);
        c.drawRoundRect(fillRect, fillR, fillR, fillPaint);

        // Step dots
        float dotR = Ui.dp(getContext(), 3.2f);
        for (int i = 0; i < steps; i++) {
            float dx = leftCenter + span * ((float) i / (steps - 1));
            if (Math.abs(dx - thumbX) < thumbR * 0.9f) continue;
            dotPaint.setColor(dx < thumbX ? 0x66FFFFFF : 0x669CA3AF);
            c.drawCircle(dx, h / 2f, dotR, dotPaint);
        }

        // Crisp white circular thumb
        c.drawCircle(thumbX, h / 2f, thumbR, thumbPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float w = getWidth(), h = getHeight();
        if (w <= 0) return false;
        float innerPad = Ui.dp(getContext(), 5);
        float thumbR = (h - 2 * innerPad) / 2f - Ui.dp(getContext(), 2);
        float leftCenter = innerPad + thumbR + Ui.dp(getContext(), 2);
        float rightCenter = w - innerPad - thumbR - Ui.dp(getContext(), 2);
        float frac = Math.max(0f, Math.min(1f, (e.getX() - leftCenter) / Math.max(1f, rightCenter - leftCenter)));
        int nearest = Math.round(frac * (steps - 1));

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                getParent().requestDisallowInterceptTouchEvent(true);
                dragFrac = frac;
                if (nearest != index) {
                    index = nearest;
                    if (listener != null) listener.onChanged(index);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                dragFrac = frac;
                if (nearest != index) {
                    index = nearest;
                    if (listener != null) listener.onChanged(index);
                }
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragFrac = -1f;
                if (nearest != index) {
                    index = nearest;
                    if (listener != null) listener.onChanged(index);
                }
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
