package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Custom animated vector avatar for the Buddy Pad floating bubble:
 * 0 = Default Buddy face (handled by ImageView)
 * 1 = Gemini animated 4-point sparkle with flowing gradient
 * 2 = DeepSeek-style cute blue whale with rising bubbles when thinking
 * 3 = Minimal translucent breathing ring
 */
final class AvatarView extends View {
    static final int STYLE_DEFAULT = 0;
    static final int STYLE_GEMINI = 1;
    static final int STYLE_WHALE = 2;
    static final int STYLE_RING = 3;
    static final int STYLE_COUNT = 4;

    private static final String[] NAMES = {"默认笑脸", "Gemini 流光星", "小鲸鱼", "极简光环"};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF oval = new RectF();
    private int style;
    private boolean thinking;
    private float phase;
    private ValueAnimator anim;

    AvatarView(Context c) {
        super(c);
        this.style = loadStyle(c);
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
    }

    static int loadStyle(Context c) {
        SharedPreferences sp = c.getSharedPreferences("buddy_pad_ui", Context.MODE_PRIVATE);
        return sp.getInt("avatar_style", STYLE_GEMINI);
    }

    static String styleName(int s) {
        return NAMES[Math.abs(s) % STYLE_COUNT];
    }

    static int cycleStyle(Context c) {
        int next = (loadStyle(c) + 1) % STYLE_COUNT;
        c.getSharedPreferences("buddy_pad_ui", Context.MODE_PRIVATE)
                .edit().putInt("avatar_style", next).apply();
        return next;
    }

    void setStyle(int s) {
        this.style = Math.abs(s) % STYLE_COUNT;
        updateAnim();
        invalidate();
    }

    int getStyle() {
        return style;
    }

    void setThinking(boolean on) {
        if (thinking == on) return;
        thinking = on;
        updateAnim();
        invalidate();
    }

    private void updateAnim() {
        if (style == STYLE_DEFAULT || getVisibility() != VISIBLE) {
            stopAnim();
            return;
        }
        if (anim == null) {
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setRepeatCount(ValueAnimator.INFINITE);
            anim.setInterpolator(new LinearInterpolator());
            anim.addUpdateListener(a -> {
                phase = (float) a.getAnimatedValue();
                invalidate();
            });
        }
        long dur = thinking ? 1800L : 5200L;
        if (anim.getDuration() != dur) anim.setDuration(dur);
        if (!anim.isStarted()) anim.start();
    }

    void stopAnim() {
        if (anim != null && anim.isStarted()) anim.cancel();
    }

    @Override
    protected void onVisibilityChanged(View changedView, int visibility) {
        super.onVisibilityChanged(changedView, visibility);
        if (visibility == VISIBLE) updateAnim();
        else stopAnim();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopAnim();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onDraw(Canvas c) {
        if (style == STYLE_DEFAULT) return;
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;
        float cx = w / 2f, cy = h / 2f;
        float r = Math.min(w, h) * 0.44f;
        float pulse = (float) (0.5 + 0.5 * Math.sin(phase * Math.PI * 2));

        // Frosted dark circular glass backing
        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xDD141824);
        c.drawCircle(cx, cy, r, paint);

        if (style == STYLE_GEMINI) {
            // Flowing sweep border
            stroke.setStrokeWidth(r * (thinking ? 0.11f : 0.07f));
            stroke.setShader(new SweepGradient(cx, cy,
                    new int[]{0xFF4E8CFF, 0xFF9B6BFF, 0xFFE86CA8, 0xFF4FD1C5, 0xFF4E8CFF}, null));
            c.save();
            c.rotate(phase * 360f, cx, cy);
            c.drawCircle(cx, cy, r - stroke.getStrokeWidth() / 2f, stroke);
            c.restore();

            // 4-point Gemini star
            float sr = r * (0.54f + (thinking ? 0.08f * pulse : 0.03f * pulse));
            float inner = sr * 0.24f;
            path.reset();
            path.moveTo(cx, cy - sr);
            path.quadTo(cx + inner * 0.35f, cy - inner * 0.35f, cx + sr, cy);
            path.quadTo(cx + inner * 0.35f, cy + inner * 0.35f, cx, cy + sr);
            path.quadTo(cx - inner * 0.35f, cy + inner * 0.35f, cx - sr, cy);
            path.quadTo(cx - inner * 0.35f, cy - inner * 0.35f, cx, cy - sr);
            path.close();

            paint.setShader(new LinearGradient(cx - sr, cy - sr, cx + sr, cy + sr,
                    new int[]{0xFF60A5FA, 0xFFA78BFA, 0xFFF472B6}, null, Shader.TileMode.CLAMP));
            c.save();
            c.rotate(thinking ? phase * 180f : (float) Math.sin(phase * Math.PI * 2) * 10f, cx, cy);
            c.drawPath(path, paint);
            c.restore();
            paint.setShader(null);
        } else if (style == STYLE_WHALE) {
            // Subtle ocean border
            stroke.setShader(null);
            stroke.setStrokeWidth(r * 0.07f);
            stroke.setColor(thinking ? 0xFF38BDF8 : 0x6638BDF8);
            c.drawCircle(cx, cy, r - stroke.getStrokeWidth() / 2f, stroke);

            float bob = (float) Math.sin(phase * Math.PI * 2) * r * (thinking ? 0.09f : 0.04f);
            c.save();
            c.translate(0, bob);

            // Whale body
            paint.setShader(new LinearGradient(cx - r * 0.5f, cy - r * 0.4f, cx + r * 0.5f, cy + r * 0.4f,
                    0xFF38BDF8, 0xFF2563EB, Shader.TileMode.CLAMP));
            oval.set(cx - r * 0.50f, cy - r * 0.32f, cx + r * 0.34f, cy + r * 0.38f);
            c.drawOval(oval, paint);

            // Tail fin
            path.reset();
            path.moveTo(cx + r * 0.25f, cy + r * 0.05f);
            path.quadTo(cx + r * 0.55f, cy - r * 0.25f, cx + r * 0.58f, cy - r * 0.30f);
            path.quadTo(cx + r * 0.48f, cy + r * 0.02f, cx + r * 0.58f, cy + r * 0.22f);
            path.quadTo(cx + r * 0.36f, cy + r * 0.18f, cx + r * 0.25f, cy + r * 0.12f);
            path.close();
            c.drawPath(path, paint);

            // Cute white belly
            paint.setShader(null);
            paint.setColor(0xFFE0F2FE);
            oval.set(cx - r * 0.42f, cy + r * 0.08f, cx + r * 0.16f, cy + r * 0.36f);
            c.drawOval(oval, paint);

            // Eye
            paint.setColor(0xFF0F172A);
            c.drawCircle(cx - r * 0.24f, cy - r * 0.02f, r * 0.065f, paint);
            paint.setColor(Color.WHITE);
            c.drawCircle(cx - r * 0.26f, cy - r * 0.04f, r * 0.024f, paint);

            // Water bubbles when thinking
            if (thinking) {
                paint.setColor(0xCC7DD3FC);
                float b1 = ((phase) % 1f);
                float b2 = ((phase + 0.5f) % 1f);
                c.drawCircle(cx - r * 0.12f, cy - r * 0.38f - b1 * r * 0.32f, r * 0.07f * (1f - b1 * 0.4f), paint);
                c.drawCircle(cx - r * 0.22f, cy - r * 0.36f - b2 * r * 0.28f, r * 0.055f * (1f - b2 * 0.4f), paint);
            }
            c.restore();
        } else {
            // Minimal translucent breathing ring
            paint.setShader(new RadialGradient(cx, cy, r,
                    new int[]{0x4460A5FA, 0x0060A5FA}, null, Shader.TileMode.CLAMP));
            c.drawCircle(cx, cy, r * (0.75f + 0.18f * pulse), paint);
            paint.setShader(null);
            stroke.setShader(null);
            stroke.setStrokeWidth(r * 0.10f);
            stroke.setColor(thinking ? 0xFF60A5FA : 0xAA94A3B8);
            c.drawCircle(cx, cy, r * 0.58f, stroke);
        }
    }
}
