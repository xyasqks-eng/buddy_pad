package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.HapticFeedbackConstants;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Sleek rounded pill slider with step dots, oversized white thumb knob, warm coral fill for standard
 * effort levels, and an animated blue-violet starry gradient when dragged to the highest Ultra tier.
 */
final class PillSlider extends View {
    interface OnChange {
        void onChanged(int index, boolean ultra);
    }

    private final Paint trackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dotPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint starPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint thumbPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint prismFacetPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint prismRimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF trackRect = new RectF();
    private final RectF fillRect = new RectF();
    private final Path clipPath = new Path();
    private final Path starPath = new Path();
    private final Path facetPath = new Path();

    // Deterministic star layout inside the Ultra pill: {xFrac, yFrac, radiusDp, phase, fourPoint}
    private static final float[][] STARS = {
            {0.07f, 0.34f, 1.3f, 0.0f, 0f},
            {0.12f, 0.68f, 1.0f, 1.1f, 0f},
            {0.18f, 0.28f, 1.7f, 2.2f, 1f},
            {0.23f, 0.62f, 1.1f, 0.7f, 0f},
            {0.29f, 0.42f, 0.9f, 3.4f, 0f},
            {0.34f, 0.72f, 1.3f, 1.9f, 0f},
            {0.40f, 0.30f, 1.1f, 4.1f, 0f},
            {0.45f, 0.56f, 2.1f, 0.4f, 1f},
            {0.50f, 0.26f, 1.0f, 2.8f, 0f},
            {0.54f, 0.74f, 1.2f, 5.0f, 0f},
            {0.60f, 0.44f, 1.4f, 1.5f, 0f},
            {0.66f, 0.66f, 0.9f, 3.8f, 0f},
            {0.71f, 0.30f, 2.0f, 2.5f, 1f},
            {0.76f, 0.58f, 1.1f, 0.9f, 0f},
            {0.81f, 0.70f, 1.3f, 4.7f, 0f},
            {0.85f, 0.36f, 1.0f, 1.7f, 0f},
            {0.90f, 0.54f, 1.6f, 3.1f, 1f},
    };

    private int steps = 4;
    private int index = 1;
    private boolean ultraOnLast = true;
    private boolean forceDark = false;
    private float dragFrac = -1f;
    private float shimmerPhase = 0f;
    private ValueAnimator shimmerAnim;
    private OnChange listener;
    private LinearGradient ultraShader;
    private float ultraShaderW = -1f;

    PillSlider(Context c) {
        super(c);
        setLayerType(LAYER_TYPE_SOFTWARE, null); // needed for subtle thumb drop shadow
        trackPaint.setColor(0xFF47484D);
        fillPaint.setColor(0xFFD97E5B);
        starPaint.setColor(Color.WHITE);
        thumbPaint.setColor(Color.WHITE);
        thumbPaint.setShadowLayer(Ui.dp(c, 3), 0, Ui.dp(c, 1), 0x44000000);
    }

    void setForceDark(boolean forceDark) {
        this.forceDark = forceDark;
        invalidate();
    }

    void setup(int count, int currentIndex, boolean ultraOnLast, OnChange onChange) {
        this.steps = Math.max(2, count);
        this.index = Math.max(0, Math.min(this.steps - 1, currentIndex));
        this.ultraOnLast = ultraOnLast;
        this.listener = onChange;
        syncShimmer();
        invalidate();
    }

    void setIndex(int newIndex) {
        int clamped = Math.max(0, Math.min(this.steps - 1, newIndex));
        this.index = clamped;
        this.dragFrac = -1f;
        syncShimmer();
        invalidate();
    }

    boolean isUltra() {
        if (!ultraOnLast || steps < 2) return false;
        if (dragFrac >= 0f) return dragFrac >= 1f - (0.35f / (steps - 1));
        return index == steps - 1;
    }

    private void syncShimmer() {
        boolean want = isUltra() && isAttachedToWindow();
        if (want && shimmerAnim == null) {
            shimmerAnim = ValueAnimator.ofFloat(0f, (float) (Math.PI * 2.0));
            shimmerAnim.setDuration(2600);
            shimmerAnim.setRepeatCount(ValueAnimator.INFINITE);
            shimmerAnim.setInterpolator(new LinearInterpolator());
            shimmerAnim.addUpdateListener(a -> {
                shimmerPhase = (float) a.getAnimatedValue();
                invalidate();
            });
            shimmerAnim.start();
        } else if (!want && shimmerAnim != null) {
            shimmerAnim.cancel();
            shimmerAnim = null;
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncShimmer();
    }

    @Override
    protected void onDetachedFromWindow() {
        if (shimmerAnim != null) {
            shimmerAnim.cancel();
            shimmerAnim = null;
        }
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int wSpec, int hSpec) {
        int h = Ui.dp(getContext(), 42);
        setMeasuredDimension(getDefaultSize(Ui.dp(getContext(), 260), wSpec), h);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float trackH = Ui.dp(getContext(), 32);
        float trackTop = (h - trackH) / 2f;
        float trackBottom = trackTop + trackH;
        float trackR = trackH / 2f;
        float hPad = Ui.dp(getContext(), 4);

        // Background pill track
        boolean dark = forceDark || Ui.DARK;
        trackRect.set(hPad, trackTop, w - hPad, trackBottom);
        trackPaint.setColor(dark ? 0xFF47484D : 0xFFE3E4EA);
        c.drawRoundRect(trackRect, trackR, trackR, trackPaint);

        float frac = dragFrac >= 0f ? dragFrac : (float) index / (steps - 1);
        float thumbR = Ui.dp(getContext(), 18); // slightly taller than 32dp track, matching reference
        float leftCenter = hPad + trackR;
        float rightCenter = w - hPad - trackR;
        float span = Math.max(1f, rightCenter - leftCenter);
        float thumbX = leftCenter + span * frac;

        boolean ultra = isUltra();

        // Active fill bar
        float fillRight = Math.min(w - hPad, Math.max(hPad + trackH, thumbX + trackR * 0.4f));
        fillRect.set(hPad, trackTop, fillRight, trackBottom);
        if (ultra) {
            float fullW = w - 2 * hPad;
            if (ultraShader == null || Math.abs(ultraShaderW - fullW) > 1f) {
                ultraShaderW = fullW;
                ultraShader = new LinearGradient(
                        hPad, trackTop, w - hPad, trackBottom,
                        new int[]{0xFF2962FF, 0xFF7B4DFF, 0xFFA855F7},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP);
            }
            fillPaint.setShader(ultraShader);
        } else {
            fillPaint.setShader(null);
            fillPaint.setColor(0xFFD97E5B);
        }
        c.drawRoundRect(fillRect, trackR, trackR, fillPaint);

        boolean prismOn = Prefs.prismEnabled(getContext());

        // Starry sparkle + cut-crystal facets overlay when on Ultra
        if (ultra) {
            c.save();
            clipPath.reset();
            clipPath.addRoundRect(fillRect, trackR, trackR, Path.Direction.CW);
            c.clipPath(clipPath);
            float fillW = Math.max(1f, fillRect.width() - thumbR * 0.6f);
            if (prismOn) {
                // Cut-crystal prism facets + animated diagonal caustic light sweep
                float sweepFrac = (float) ((shimmerPhase / (Math.PI * 2.0)) % 1.0);
                float sweepX = fillRect.left + sweepFrac * (fillW + trackH * 1.4f) - trackH * 0.7f;
                int[] facetColors = {0x1EFFFFFF, 0x1A60A5FA, 0x1AC084FC};
                for (int i = 0; i < 3; i++) {
                    float fx = fillRect.left + fillW * (0.14f + i * 0.28f);
                    facetPath.reset();
                    facetPath.moveTo(fx, fillRect.top);
                    facetPath.lineTo(fx + trackH * 0.65f, fillRect.top);
                    facetPath.lineTo(fx + trackH * 0.15f, fillRect.bottom);
                    facetPath.lineTo(fx - trackH * 0.35f, fillRect.bottom);
                    facetPath.close();
                    prismFacetPaint.setStyle(Paint.Style.FILL);
                    prismFacetPaint.setColor(facetColors[i]);
                    c.drawPath(facetPath, prismFacetPaint);
                }
                facetPath.reset();
                facetPath.moveTo(sweepX, fillRect.top);
                facetPath.lineTo(sweepX + trackH * 0.45f, fillRect.top);
                facetPath.lineTo(sweepX + trackH * 0.05f, fillRect.bottom);
                facetPath.lineTo(sweepX - trackH * 0.40f, fillRect.bottom);
                facetPath.close();
                prismFacetPaint.setColor(0x2EFFFFFF);
                c.drawPath(facetPath, prismFacetPaint);
            }
            float density = getResources().getDisplayMetrics().density;
            for (float[] s : STARS) {
                float sx = fillRect.left + s[0] * fillW;
                float sy = fillRect.top + s[1] * trackH;
                if (sx > thumbX - thumbR * 0.7f) continue;
                float twinkle = 0.45f + 0.55f * (float) (0.5 + 0.5 * Math.sin(shimmerPhase + s[3]));
                starPaint.setAlpha((int) (twinkle * 235));
                float r = s[2] * density;
                if (s[4] > 0.5f) {
                    drawFourPointStar(c, sx, sy, r * 1.45f, starPaint);
                } else {
                    c.drawCircle(sx, sy, r, starPaint);
                }
            }
            if (prismOn) {
                prismRimPaint.setStyle(Paint.Style.STROKE);
                prismRimPaint.setStrokeWidth(Math.max(1f, density));
                prismRimPaint.setColor(0x44FFFFFF);
                c.drawRoundRect(fillRect, trackR, trackR, prismRimPaint);
            }
            c.restore();
        } else {
            if (prismOn) {
                c.save();
                clipPath.reset();
                clipPath.addRoundRect(fillRect, trackR, trackR, Path.Direction.CW);
                c.clipPath(clipPath);
                prismFacetPaint.setStyle(Paint.Style.FILL);
                prismFacetPaint.setColor(0x22FFFFFF);
                c.drawRect(fillRect.left, fillRect.top, fillRect.right, fillRect.top + trackH * 0.38f, prismFacetPaint);
                prismRimPaint.setStyle(Paint.Style.STROKE);
                prismRimPaint.setStrokeWidth(Math.max(1f, getResources().getDisplayMetrics().density));
                prismRimPaint.setColor(0x33FFFFFF);
                c.drawRoundRect(fillRect, trackR, trackR, prismRimPaint);
                c.restore();
            }
            // Subtle step dots on track for standard levels
            float dotR = Ui.dp(getContext(), 2);
            for (int i = 0; i < steps; i++) {
                float dx = leftCenter + span * ((float) i / (steps - 1));
                if (Math.abs(dx - thumbX) < thumbR * 0.95f) continue;
                boolean filled = dx < thumbX;
                if (dark) {
                    dotPaint.setColor(filled ? 0x66FFF4EC : 0x669A9CA6);
                } else {
                    dotPaint.setColor(filled ? 0x77FFFFFF : 0x55666B7A);
                }
                c.drawCircle(dx, h / 2f, dotR, dotPaint);
            }
        }

        // Crisp oversized white circular thumb
        c.drawCircle(thumbX, h / 2f, thumbR, thumbPaint);
    }

    private void drawFourPointStar(Canvas c, float cx, float cy, float r, Paint p) {
        float inner = r * 0.28f;
        starPath.reset();
        starPath.moveTo(cx, cy - r);
        starPath.lineTo(cx + inner, cy - inner);
        starPath.lineTo(cx + r, cy);
        starPath.lineTo(cx + inner, cy + inner);
        starPath.lineTo(cx, cy + r);
        starPath.lineTo(cx - inner, cy + inner);
        starPath.lineTo(cx - r, cy);
        starPath.lineTo(cx - inner, cy - inner);
        starPath.close();
        c.drawPath(starPath, p);
    }

    @Override
    public boolean onTouchEvent(MotionEvent e) {
        float w = getWidth();
        if (w <= 0) return false;
        float trackH = Ui.dp(getContext(), 32);
        float trackR = trackH / 2f;
        float hPad = Ui.dp(getContext(), 4);
        float leftCenter = hPad + trackR;
        float rightCenter = w - hPad - trackR;
        float frac = Math.max(0f, Math.min(1f, (e.getX() - leftCenter) / Math.max(1f, rightCenter - leftCenter)));
        int nearest = Math.round(frac * (steps - 1));

        switch (e.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                if (getParent() != null) getParent().requestDisallowInterceptTouchEvent(true);
                dragFrac = frac;
                if (nearest != index) {
                    index = nearest;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (listener != null) listener.onChanged(index, isUltra());
                }
                syncShimmer();
                invalidate();
                return true;
            case MotionEvent.ACTION_MOVE:
                dragFrac = frac;
                if (nearest != index) {
                    index = nearest;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (listener != null) listener.onChanged(index, isUltra());
                }
                syncShimmer();
                invalidate();
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                dragFrac = -1f;
                if (nearest != index) {
                    index = nearest;
                    performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK);
                    if (listener != null) listener.onChanged(index, isUltra());
                }
                syncShimmer();
                invalidate();
                return true;
        }
        return super.onTouchEvent(e);
    }
}
