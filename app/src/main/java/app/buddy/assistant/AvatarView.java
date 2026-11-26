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
    static final int STYLE_RING = 1;
    static final int STYLE_COUNT = 2;

    private static final String[] NAMES = {"默认/自定义图", "极简光环"};

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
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
        int s = sp.getInt("avatar_style", STYLE_DEFAULT);
        return (s >= 0 && s < STYLE_COUNT) ? s : STYLE_DEFAULT;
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

        paint.setShader(null);
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(0xCC141824);
        c.drawCircle(cx, cy, r, paint);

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
