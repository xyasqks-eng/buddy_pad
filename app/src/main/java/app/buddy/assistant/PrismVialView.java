package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.os.SystemClock;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

import java.util.ArrayList;

/**
 * Living shallow-water quota & activity vial ported from RMvdesi/obsidian-prism (vial-core.js).
 * Fixed-timestep 120Hz shallow-water wave simulation + damped tilt pendulum + rising bubbles,
 * automatically sleeping at 0fps when settled and idle.
 */
final class PrismVialView extends View {
    private static final int WAVE_NODES = 24;
    private static final float FIXED_DT = 1f / 120f;
    private static final int MAX_SUBSTEPS = 6;

    private static final class Bubble {
        float x, y, vx, vy, r, phase, alpha;
        boolean gentle;
    }

    private final boolean heroMode;
    private final float[] waveH = new float[WAVE_NODES];
    private final float[] waveV = new float[WAVE_NODES];
    private final ArrayList<Bubble> bubbles = new ArrayList<>();
    private final ArrayList<Bubble> pool = new ArrayList<>();

    private float fill = 0.50f;
    private float targetFill = 0.50f;
    private int remainingPct = -1;
    private boolean streaming;
    private boolean critBoost;

    private float tiltAngle;
    private float tiltVel;
    private float tiltAcc;
    private float streamClock;
    private float dustCooldown = 0.35f;
    private float accumulator;
    private long lastTickMs;
    private boolean runningLoop;

    private final Paint wellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint liquidPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint meniscusPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint specPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final RectF outerRect = new RectF();
    private final RectF innerRect = new RectF();
    private final Path capsulePath = new Path();
    private final Path liquidPath = new Path();
    private final Path meniscusPath = new Path();
    private final Path specPath = new Path();

    private int lastColorTier = -99;
    private float lastGradTop = -1f, lastGradBot = -1f;

    private final Runnable tickRunnable = new Runnable() {
        @Override
        public void run() {
            if (!runningLoop) return;
            long now = SystemClock.uptimeMillis();
            float dt = lastTickMs > 0 ? Math.min(0.05f, Math.max(0.001f, (now - lastTickMs) / 1000f)) : 0.016f;
            lastTickMs = now;
            step(dt);
            invalidate();
            if (shouldSleep()) {
                runningLoop = false;
                lastTickMs = 0L;
            } else {
                postOnAnimation(this);
            }
        }
    };

    PrismVialView(Context c) {
        this(c, false);
    }

    PrismVialView(Context c, boolean heroMode) {
        super(c);
        this.heroMode = heroMode;

        meniscusPaint.setStyle(Paint.Style.STROKE);
        meniscusPaint.setStrokeCap(Paint.Cap.ROUND);
        meniscusPaint.setStrokeWidth(Math.max(1.2f, c.getResources().getDisplayMetrics().density * (heroMode ? 1.8f : 1.1f)));

        specPaint.setStyle(Paint.Style.STROKE);
        specPaint.setStrokeCap(Paint.Cap.ROUND);

        rimPaint.setStyle(Paint.Style.STROKE);
        rimPaint.setStrokeWidth(Math.max(1f, c.getResources().getDisplayMetrics().density * (heroMode ? 1.3f : 1.0f)));

        textPaint.setTypeface(Ui.mono(c, 700));
        textPaint.setTextAlign(Paint.Align.CENTER);
        textPaint.setTextSize(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, heroMode ? 11f : 7f,
                c.getResources().getDisplayMetrics()));
        textPaint.setShadowLayer(2f, 0f, 1f, 0x88000000);

        setClickable(true);
        setFocusable(true);
    }

    void setPercent(int remainingPct) {
        int clamped = remainingPct < 0 ? -1 : Math.max(0, Math.min(100, remainingPct));
        boolean changed = this.remainingPct != clamped;
        this.remainingPct = clamped;
        this.targetFill = clamped < 0 ? 0.50f : (0.10f + 0.84f * (clamped / 100f));
        this.critBoost = clamped >= 0 && clamped <= 20;
        if (changed) {
            injectSlosh(0.75f);
        }
        wake();
        invalidate();
    }

    void setStreaming(boolean on) {
        if (this.streaming == on) return;
        this.streaming = on;
        if (on) {
            injectSlosh(0.55f);
            wake();
        }
        invalidate();
    }

    void slosh(float impulse) {
        injectSlosh(impulse);
        wake();
        invalidate();
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            float nx = getWidth() > 0 ? ((event.getX() / getWidth()) * 2f - 1f) : 0.6f;
            slosh(nx >= 0 ? 1.8f : -1.8f);
        }
        return super.onTouchEvent(event);
    }

    private void wake() {
        if (!isAttachedToWindow()) return;
        if ("off".equals(Prefs.prismMotion(getContext()))) {
            fill = targetFill;
            return;
        }
        if (!runningLoop) {
            runningLoop = true;
            lastTickMs = SystemClock.uptimeMillis();
            postOnAnimation(tickRunnable);
        }
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (!shouldSleep()) wake();
    }

    @Override
    protected void onDetachedFromWindow() {
        runningLoop = false;
        removeCallbacks(tickRunnable);
        lastTickMs = 0L;
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = Ui.dp(getContext(), heroMode ? 46 : 22);
        int h = Ui.dp(getContext(), heroMode ? 72 : 30);
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    private void injectSlosh(float impulse) {
        float s = Math.max(-3.8f, Math.min(3.8f, impulse));
        tiltVel += s * 1.85f;
        for (int i = 0; i < WAVE_NODES; i++) {
            float nm = (i / (float) (WAVE_NODES - 1)) * 2f - 1f;
            waveV[i] += nm * s * 16.0f + (float) Math.sin(nm * 4.2) * Math.abs(s) * 4.0f;
        }
        if (Math.abs(s) > 0.75f) spawnBubble(s > 0 ? 0.25f : -0.25f, 2, false);
    }

    private void injectWave(float centerNorm, float widthNodes, float velAmp) {
        float idxF = Math.max(0f, Math.min(WAVE_NODES - 1, ((centerNorm + 1f) * 0.5f) * (WAVE_NODES - 1)));
        for (int i = 0; i < WAVE_NODES; i++) {
            float d = Math.abs(i - idxF);
            if (d <= widthNodes) {
                float w = 0.5f * (1f + (float) Math.cos((d / Math.max(1f, widthNodes)) * Math.PI));
                waveV[i] = Math.max(-65f, Math.min(65f, waveV[i] + velAmp * w));
            }
        }
    }

    private void spawnBubble(float normX, int count, boolean gentle) {
        for (int i = 0; i < count; i++) {
            if (bubbles.size() >= 8) pool.add(bubbles.remove(0));
            Bubble b = pool.isEmpty() ? new Bubble() : pool.remove(pool.size() - 1);
            b.x = Math.max(-0.75f, Math.min(0.75f, normX + ((float) Math.random() - 0.5f) * 0.45f));
            b.y = gentle ? (0.12f + (float) Math.random() * 0.3f) : (0.25f + (float) Math.random() * 0.35f);
            b.r = gentle ? (critBoost ? 1.5f : 1.15f) : (1.5f + (float) Math.random() * 1.1f);
            b.vx = ((float) Math.random() - 0.5f) * (gentle ? 0.2f : 0.45f);
            b.vy = (gentle ? 0.28f : 0.52f) * (critBoost ? 1.55f : 1.0f);
            b.phase = (float) (Math.random() * Math.PI * 2.0);
            b.alpha = gentle ? (critBoost ? 0.85f : 0.68f) : 0.90f;
            b.gentle = gentle;
            bubbles.add(b);
        }
    }

    private void step(float dtRaw) {
        accumulator += Math.max(0.001f, Math.min(0.05f, dtRaw));
        int n = 0;
        while (accumulator >= FIXED_DT && n < MAX_SUBSTEPS) {
            subStep(FIXED_DT);
            accumulator -= FIXED_DT;
            n++;
        }
        if (n >= MAX_SUBSTEPS) accumulator = 0f;
    }

    private void subStep(float dt) {
        fill += (targetFill - fill) * Math.min(1f, dt * 6f);
        float omegaT = 7.2f, zetaT = 0.28f;
        float streamTorque = 0f;
        if (streaming || critBoost) {
            streamClock += dt;
            streamTorque = ((float) Math.sin(streamClock * 1.55) * 0.22f
                    + (float) Math.sin(streamClock * 2.7 + 1.1) * 0.09f) * (streaming ? 1.0f : 0.48f);
        }
        float accT = -2f * zetaT * omegaT * tiltVel - omegaT * omegaT * tiltAngle + streamTorque;
        tiltAcc = accT;
        tiltVel += accT * dt;
        tiltAngle = Math.max(-0.45f, Math.min(0.45f, tiltAngle + tiltVel * dt));
        if (!streaming && !critBoost && Math.abs(tiltAngle) < 0.0004f && Math.abs(tiltVel) < 0.0015f) {
            tiltAngle = tiltVel = tiltAcc = 0f;
        }

        float c2 = 380f, damp = 2.65f, restore = 26f, tiltPump = -tiltAcc * 0.28f;
        for (int i = 0; i < WAVE_NODES; i++) {
            float hL = i > 0 ? waveH[i - 1] : waveH[0];
            float hR = i < WAVE_NODES - 1 ? waveH[i + 1] : waveH[WAVE_NODES - 1];
            float nm = (i / (float) (WAVE_NODES - 1)) * 2f - 1f;
            waveV[i] += (c2 * (hL + hR - 2f * waveH[i]) - damp * waveV[i] - restore * waveH[i] + tiltPump * nm) * dt;
        }
        float sumH = 0f;
        for (int i = 0; i < WAVE_NODES; i++) {
            waveH[i] = Math.max(-10f, Math.min(10f, waveH[i] + waveV[i] * dt));
            sumH += waveH[i];
        }
        float meanFix = (sumH / WAVE_NODES) * 0.025f;
        float restEnergy = 0f;
        for (int i = 0; i < WAVE_NODES; i++) {
            waveH[i] -= meanFix;
            restEnergy += Math.abs(waveH[i]) + Math.abs(waveV[i]) * 0.05f;
        }
        if (!streaming && !critBoost && tiltAngle == 0f && tiltVel == 0f && restEnergy < 0.05f) {
            for (int i = 0; i < WAVE_NODES; i++) {
                waveH[i] = 0f;
                waveV[i] = 0f;
            }
        }

        if ((streaming || critBoost) && fill > 0.14f) {
            dustCooldown -= dt;
            if (dustCooldown <= 0f && bubbles.size() < (critBoost ? 8 : 4)) {
                dustCooldown = critBoost ? (0.18f + (float) Math.random() * 0.16f) : (0.60f + (float) Math.random() * 0.45f);
                spawnBubble(((float) Math.random() - 0.5f) * 1.15f, 1, true);
            }
        }
        for (int i = bubbles.size() - 1; i >= 0; i--) {
            Bubble b = bubbles.get(i);
            b.phase += dt * (b.gentle ? 3.8f : 5.6f);
            b.y += b.vy * dt;
            b.x = Math.max(-0.85f, Math.min(0.85f, b.x + (b.vx + (float) Math.sin(b.phase) * 0.25f) * dt));
            if (b.y >= fill) {
                injectWave(b.x, 2.0f, b.gentle ? (critBoost ? -1.4f : -0.6f) : -4.2f);
                pool.add(b);
                bubbles.remove(i);
            }
        }
    }

    private float waveEnergy() {
        float e = 0f;
        for (int i = 0; i < WAVE_NODES; i++) e += Math.abs(waveH[i]) + Math.abs(waveV[i]) * 0.04f;
        return e;
    }

    private boolean shouldSleep() {
        return !streaming && !critBoost && bubbles.isEmpty()
                && Math.abs(targetFill - fill) < 0.002f
                && Math.abs(tiltAngle) < 0.004f
                && Math.abs(tiltVel) < 0.012f
                && waveEnergy() < 0.20f;
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float pad = Math.max(1.5f, rimPaint.getStrokeWidth());
        outerRect.set(pad, pad, w - pad, h - pad);
        float outerR = outerRect.width() * 0.5f;

        float inset = pad * 1.4f;
        innerRect.set(outerRect.left + inset, outerRect.top + inset,
                outerRect.right - inset, outerRect.bottom - inset);
        if (innerRect.width() <= 2f || innerRect.height() <= 2f) return;
        float innerR = innerRect.width() * 0.5f;

        boolean dark = Ui.DARK;
        wellPaint.setColor(dark ? 0xCC0C1018 : 0xD8E6EEF8);
        c.drawRoundRect(outerRect, outerR, outerR, wellPaint);

        // Clip liquid & bubbles inside inner glass capsule
        capsulePath.reset();
        capsulePath.addRoundRect(innerRect, innerR, innerR, Path.Direction.CW);
        c.save();
        c.clipPath(capsulePath);

        int tier = remainingPct < 0 ? -1 : (remainingPct >= 50 ? 2 : (remainingPct >= 20 ? 1 : 0));
        if (tier != lastColorTier || Math.abs(lastGradTop - innerRect.top) > 1f || Math.abs(lastGradBot - innerRect.bottom) > 1f) {
            lastColorTier = tier;
            lastGradTop = innerRect.top;
            lastGradBot = innerRect.bottom;
            int[] cols;
            if (tier == 2) cols = new int[]{0xFF5CC6FC, 0xFF3186FF, 0xFF1D4ED8};
            else if (tier == 1) cols = new int[]{0xFFFDE68A, 0xFFF59E0B, 0xFFD97706};
            else if (tier == 0) cols = new int[]{0xFFFCA5A5, 0xFFEF4444, 0xFFB91C1C};
            else cols = new int[]{0xFFA58AF8, 0xFF6366F1, 0xFF4338CA};
            liquidPaint.setShader(new LinearGradient(
                    innerRect.left, innerRect.top, innerRect.left, innerRect.bottom,
                    cols, new float[]{0f, 0.52f, 1f}, Shader.TileMode.CLAMP));
        }

        float baseSurfaceY = innerRect.bottom - fill * innerRect.height();
        float halfW = innerRect.width() * 0.5f;
        float tanTilt = (float) Math.tan(tiltAngle);
        float waveScale = heroMode ? 1.25f : 0.75f;

        liquidPath.reset();
        meniscusPath.reset();
        for (int i = 0; i < WAVE_NODES; i++) {
            float frac = i / (float) (WAVE_NODES - 1);
            float x = innerRect.left + frac * innerRect.width();
            float dx = (frac * 2f - 1f) * halfW;
            float y = baseSurfaceY + tanTilt * dx * 0.45f + waveH[i] * waveScale;
            if (i == 0) {
                liquidPath.moveTo(x, y);
                meniscusPath.moveTo(x, y);
            } else {
                liquidPath.lineTo(x, y);
                meniscusPath.lineTo(x, y);
            }
        }
        liquidPath.lineTo(innerRect.right, innerRect.bottom + 4f);
        liquidPath.lineTo(innerRect.left, innerRect.bottom + 4f);
        liquidPath.close();
        c.drawPath(liquidPath, liquidPaint);

        meniscusPaint.setColor(tier == 0 ? 0xCCFECACA : (tier == 1 ? 0xCCFEF3C7 : 0xCCE0F2FE));
        c.drawPath(meniscusPath, meniscusPaint);

        // Bubbles rising inside the liquid
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < bubbles.size(); i++) {
            Bubble b = bubbles.get(i);
            float bx = innerRect.centerX() + b.x * halfW * 0.85f;
            float by = innerRect.bottom - b.y * innerRect.height();
            bubblePaint.setColor(Color.WHITE);
            bubblePaint.setAlpha((int) (b.alpha * 190));
            c.drawCircle(bx, by, b.r * density * (heroMode ? 1.15f : 0.7f), bubblePaint);
        }

        // Left vertical glass specular highlight streak
        float specX = innerRect.left + innerRect.width() * 0.22f;
        specPath.reset();
        specPath.moveTo(specX, innerRect.top + innerR * 0.65f);
        specPath.lineTo(specX, innerRect.bottom - innerR * 0.65f);
        specPaint.setStrokeWidth(Math.max(1f, innerRect.width() * (heroMode ? 0.08f : 0.12f)));
        specPaint.setColor(dark ? 0x38FFFFFF : 0x80FFFFFF);
        c.drawPath(specPath, specPaint);

        c.restore();

        // Outer glass rim
        rimPaint.setColor(dark ? 0x44DCE6FF : 0x330F172A);
        c.drawRoundRect(outerRect, outerR, outerR, rimPaint);

        if (heroMode && remainingPct >= 0) {
            textPaint.setColor(Color.WHITE);
            Paint.FontMetrics fm = textPaint.getFontMetrics();
            float cy = outerRect.centerY() - (fm.ascent + fm.descent) * 0.5f;
            c.drawText(remainingPct + "%", outerRect.centerX(), cy, textPaint);
        }
    }
}
