package app.buddy.assistant;

import android.animation.TimeInterpolator;
import android.content.Context;
import android.view.MotionEvent;
import android.view.View;
import android.view.animation.DecelerateInterpolator;

import java.util.HashMap;
import java.util.Map;

/**
 * Analytical damped-spring physics engine inspired by RMvdesi/obsidian-prism (motion-engine.js).
 * Computes exact underdamped / critically-damped / overdamped spring curves with cached interpolators,
 * respecting the user's Prism motion tier ("off", "subtle", "standard", "ultra").
 */
final class PrismMotion {
    static final class Preset {
        final float stiffness, damping, mass;

        Preset(float stiffness, float damping, float mass) {
            this.stiffness = stiffness;
            this.damping = damping;
            this.mass = mass;
        }
    }

    static final Preset SNAPPY = new Preset(420f, 30f, 0.9f);
    static final Preset BOUNCY = new Preset(380f, 20f, 1.0f);
    static final Preset DEFAULT = new Preset(380f, 26f, 1.0f);
    static final Preset GENTLE = new Preset(260f, 26f, 1.05f);
    static final Preset MICRO = new Preset(440f, 24f, 0.85f);

    static final class SolvedSpring {
        final TimeInterpolator interpolator;
        final long durationMs;

        SolvedSpring(TimeInterpolator interpolator, long durationMs) {
            this.interpolator = interpolator;
            this.durationMs = durationMs;
        }
    }

    private static final Map<String, SolvedSpring> CACHE = new HashMap<>();

    private PrismMotion() {
    }

    static SolvedSpring solve(Preset preset) {
        String key = preset.stiffness + "|" + preset.damping + "|" + preset.mass;
        synchronized (CACHE) {
            SolvedSpring cached = CACHE.get(key);
            if (cached != null) return cached;
        }

        double k = Math.max(20.0, Math.min(3000.0, preset.stiffness));
        double c = Math.max(1.0, Math.min(400.0, preset.damping));
        double m = Math.max(0.05, Math.min(20.0, preset.mass));
        double w0 = Math.sqrt(k / m);
        double z = c / (2.0 * Math.sqrt(k * m));

        final double wd = z < 1.0 - 1e-5 ? w0 * Math.sqrt(1.0 - z * z) : 0.0;
        final double g = z > 1.0 + 1e-5 ? w0 * Math.sqrt(z * z - 1.0) : 0.0;
        final double r1 = -z * w0 + g;
        final double r2 = -z * w0 - g;
        final double c1 = g > 0 ? r2 / (2.0 * g) : 0.0;
        final double c2 = -1.0 - c1;
        final double bUnder = wd > 0 ? (-z * w0) / wd : 0.0;

        double dt = 1.0 / 240.0;
        double endT = 0.12;
        for (double t = dt; t <= 1.8; t += dt) {
            double p = evalPos(t, w0, z, wd, bUnder, g, r1, r2, c1, c2);
            double v = evalVel(t, w0, z, wd, bUnder, g, r1, r2, c1, c2);
            if (Math.abs(1.0 - p) > 0.0025 || Math.abs(v) > 0.008) endT = t;
        }
        final long durationMs = Math.max(120L, Math.min(900L, Math.round((endT + dt) * 1000.0)));
        final double sec = durationMs / 1000.0;

        final int samples = 48;
        final float[] lut = new float[samples];
        lut[0] = 0f;
        for (int i = 1; i < samples - 1; i++) {
            double t = (i / (double) (samples - 1)) * sec;
            lut[i] = (float) evalPos(t, w0, z, wd, bUnder, g, r1, r2, c1, c2);
        }
        lut[samples - 1] = 1f;

        TimeInterpolator interp = input -> {
            if (input <= 0f) return 0f;
            if (input >= 1f) return 1f;
            float f = input * (samples - 1);
            int idx = Math.min(samples - 2, (int) f);
            float rem = f - idx;
            return lut[idx] + (lut[idx + 1] - lut[idx]) * rem;
        };

        SolvedSpring solved = new SolvedSpring(interp, durationMs);
        synchronized (CACHE) {
            if (CACHE.size() > 32) CACHE.clear();
            CACHE.put(key, solved);
        }
        return solved;
    }

    private static double evalPos(double t, double w0, double z, double wd, double bUnder,
                                  double g, double r1, double r2, double c1, double c2) {
        if (t <= 0) return 0;
        if (z < 1.0 - 1e-5) {
            return 1.0 + Math.exp(-z * w0 * t) * (-Math.cos(wd * t) + bUnder * Math.sin(wd * t));
        }
        if (z > 1.0 + 1e-5) {
            return 1.0 + c1 * Math.exp(r1 * t) + c2 * Math.exp(r2 * t);
        }
        return 1.0 + Math.exp(-w0 * t) * (-1.0 - w0 * t);
    }

    private static double evalVel(double t, double w0, double z, double wd, double bUnder,
                                  double g, double r1, double r2, double c1, double c2) {
        if (t <= 0) return 0;
        if (z < 1.0 - 1e-5) {
            double cv = Math.cos(wd * t), sv = Math.sin(wd * t);
            return Math.exp(-z * w0 * t) * (-z * w0 * (-cv + bUnder * sv) + wd * sv + bUnder * wd * cv);
        }
        if (z > 1.0 + 1e-5) {
            return c1 * r1 * Math.exp(r1 * t) + c2 * r2 * Math.exp(r2 * t);
        }
        return Math.exp(-w0 * t) * (w0 * w0 * t);
    }

    private static SolvedSpring forContext(Context c, Preset standardPreset) {
        if (c == null || !Prefs.prismEnabled(c)) return null;
        String tier = Prefs.prismMotion(c);
        if ("off".equals(tier)) return null;
        if ("subtle".equals(tier)) return new SolvedSpring(new DecelerateInterpolator(1.6f), 130L);
        if ("ultra".equals(tier)) {
            if (standardPreset == MICRO) return solve(BOUNCY);
            return solve(BOUNCY);
        }
        return solve(standardPreset);
    }

    /** Spring-choreographed pop-in for floating cards and sheets. */
    static void popIn(View v) {
        if (v == null) return;
        v.animate().cancel();
        SolvedSpring s = forContext(v.getContext(), SNAPPY);
        if (s == null) {
            v.setAlpha(1f);
            v.setTranslationY(0f);
            v.setScaleX(1f);
            v.setScaleY(1f);
            return;
        }
        v.setAlpha(0f);
        v.setTranslationY(Ui.dp(v.getContext(), 10));
        v.setScaleX(0.94f);
        v.setScaleY(0.94f);
        v.animate()
                .alpha(1f)
                .translationY(0f)
                .scaleX(1f)
                .scaleY(1f)
                .setDuration(s.durationMs)
                .setInterpolator(s.interpolator)
                .start();
    }

    /** Tactile squish-and-spring micro-interaction without consuming click events. */
    static void attachPressSpring(View v) {
        if (v == null) return;
        v.setOnTouchListener((view, ev) -> {
            SolvedSpring s = forContext(view.getContext(), MICRO);
            if (s == null) return false;
            int action = ev.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) {
                view.animate().cancel();
                view.animate()
                        .scaleX(0.955f)
                        .scaleY(0.955f)
                        .setDuration(85L)
                        .setInterpolator(new DecelerateInterpolator())
                        .start();
            } else if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                view.animate().cancel();
                view.animate()
                        .scaleX(1f)
                        .scaleY(1f)
                        .setDuration(s.durationMs)
                        .setInterpolator(s.interpolator)
                        .start();
            }
            return false;
        });
    }

    /** Spring-damped rotation (used for collapsible chevrons). */
    static void rotateSpring(View v, float targetDeg) {
        if (v == null) return;
        v.animate().cancel();
        SolvedSpring s = forContext(v.getContext(), DEFAULT);
        if (s == null) {
            v.setRotation(targetDeg);
            return;
        }
        v.animate()
                .rotation(targetDeg)
                .setDuration(s.durationMs)
                .setInterpolator(s.interpolator)
                .start();
    }
}
