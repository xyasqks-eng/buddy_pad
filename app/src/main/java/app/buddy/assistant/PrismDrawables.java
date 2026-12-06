package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.LinearGradient;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.SweepGradient;
import android.graphics.drawable.Drawable;
import android.view.View;
import android.view.animation.LinearInterpolator;

/**
 * Smoked Obsidian faceted glass surfaces & animated conic Prism Rim inspired by RMvdesi/obsidian-prism.
 * Strict 0fps idle sleep: the conic SweepGradient animator runs ONLY while active AND attached to a window.
 */
final class PrismDrawables {
    private PrismDrawables() {
    }

    static int scaledRadiusDp(Context c, int baseDp) {
        if (c == null || !Prefs.prismEnabled(c)) return baseDp;
        String corners = Prefs.prismCorners(c);
        if ("sharp".equals(corners)) return Math.max(4, Math.round(baseDp * 0.55f));
        if ("soft".equals(corners)) return Math.round(baseDp * 1.25f);
        return baseDp;
    }

    static Drawable card(Context c, int fillColor, int radiusDp, boolean withRimSupport) {
        return glassCard(c, fillColor, radiusDp, false, withRimSupport);
    }

    static Drawable glassCard(Context c, int baseColor, int radiusDp, boolean hasWallpaper, boolean withRimSupport) {
        if (c == null || !Prefs.prismEnabled(c)) {
            return Ui.outlined(c, baseColor, radiusDp, Ui.OUTLINE, 1);
        }
        int fill = baseColor;
        if (hasWallpaper) {
            fill = Theme.withAlpha(baseColor, Ui.DARK ? 0xCC : 0xD8);
        }
        return new FacetedCardDrawable(c, fill, scaledRadiusDp(c, radiusDp), Ui.DARK, withRimSupport);
    }

    static final class FacetedCardDrawable extends Drawable {
        private final Context ctx;
        private final int fillColor;
        private final float radiusPx;
        private final float borderPx;
        private final float rimPx;
        private final boolean dark;
        private final boolean rimSupported;

        private final Paint fillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint sheenPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint topSpecPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint washPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Paint rimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);

        private final RectF outerRect = new RectF();
        private final RectF innerRect = new RectF();
        private final Path clipPath = new Path();
        private final Matrix sweepMatrix = new Matrix();

        private LinearGradient sheenGrad;
        private LinearGradient washGrad;
        private SweepGradient sweepGrad;
        private int lastW = -1, lastH = -1;

        private boolean active;
        private boolean attached = true;
        private float angleDeg;
        private ValueAnimator rimAnim;
        private View attachedView;
        private View.OnAttachStateChangeListener attachListener;

        private static final int[] PRISM_COLORS = {
                0xFF4285F4, 0xFF9B72CB, 0xFFEA4335, 0xFFFBBC04, 0xFF34A853, 0xFF4285F4
        };

        FacetedCardDrawable(Context c, int fillColor, int radiusDp, boolean dark, boolean rimSupported) {
            Context app = c.getApplicationContext();
            this.ctx = app != null ? app : c;
            this.fillColor = fillColor;
            this.radiusPx = Ui.dp(c, radiusDp);
            this.borderPx = Math.max(1f, c.getResources().getDisplayMetrics().density);
            this.rimPx = Math.max(1.5f, 1.5f * c.getResources().getDisplayMetrics().density);
            this.dark = dark;
            this.rimSupported = rimSupported;

            fillPaint.setColor(fillColor);
            fillPaint.setStyle(Paint.Style.FILL);

            topSpecPaint.setStyle(Paint.Style.STROKE);
            topSpecPaint.setStrokeWidth(borderPx);
            topSpecPaint.setColor(dark ? 0x28FFFFFF : 0xE8FFFFFF);

            borderPaint.setStyle(Paint.Style.STROKE);
            borderPaint.setStrokeWidth(borderPx);
            borderPaint.setColor(dark ? 0x24DCE6FF : 0x180F172A);

            rimPaint.setStyle(Paint.Style.STROKE);
            rimPaint.setStrokeWidth(rimPx);
        }

        void attachTo(View v) {
            if (v == null) return;
            detach();
            attachedView = v;
            attached = v.isAttachedToWindow();
            attachListener = new View.OnAttachStateChangeListener() {
                @Override
                public void onViewAttachedToWindow(View view) {
                    attached = true;
                    syncAnimator();
                }

                @Override
                public void onViewDetachedFromWindow(View view) {
                    attached = false;
                    syncAnimator();
                }
            };
            v.addOnAttachStateChangeListener(attachListener);
            syncAnimator();
        }

        void detach() {
            if (rimAnim != null) {
                rimAnim.cancel();
                rimAnim = null;
            }
            if (attachedView != null && attachListener != null) {
                attachedView.removeOnAttachStateChangeListener(attachListener);
            }
            attachedView = null;
            attachListener = null;
            attached = false;
        }

        void setPrismActive(boolean active) {
            if (!rimSupported || this.active == active) return;
            this.active = active;
            syncAnimator();
            invalidateSelf();
        }

        private void syncAnimator() {
            boolean want = rimSupported && active && attached && !"off".equals(Prefs.prismMotion(ctx));
            if (want && rimAnim == null) {
                rimAnim = ValueAnimator.ofFloat(0f, 360f);
                rimAnim.setDuration(3600L);
                rimAnim.setRepeatCount(ValueAnimator.INFINITE);
                rimAnim.setInterpolator(new LinearInterpolator());
                rimAnim.addUpdateListener(a -> {
                    angleDeg = (float) a.getAnimatedValue();
                    invalidateSelf();
                });
                rimAnim.start();
            } else if (!want && rimAnim != null) {
                rimAnim.cancel();
                rimAnim = null;
            }
        }

        @Override
        protected void onBoundsChange(Rect b) {
            super.onBoundsChange(b);
            lastW = -1;
            lastH = -1;
        }

        private void ensureShaders(Rect b) {
            int w = b.width(), h = b.height();
            if (w <= 1 || h <= 1 || (w == lastW && h == lastH)) return;
            lastW = w;
            lastH = h;

            sheenGrad = new LinearGradient(
                    b.left, b.top, b.left, b.bottom,
                    dark ? new int[]{0x14FFFFFF, 0x05A0B9F5, 0x2408090C}
                            : new int[]{0xD8FFFFFF, 0x44FFFFFF, 0x00FFFFFF},
                    new float[]{0f, 0.42f, 1f},
                    Shader.TileMode.CLAMP);
            sheenPaint.setShader(sheenGrad);

            if (rimSupported) {
                washGrad = new LinearGradient(
                        b.left, b.top, b.right, b.top,
                        new int[]{0x1A3186FF, 0x085CC6FC, 0x00000000},
                        new float[]{0f, 0.55f, 1f},
                        Shader.TileMode.CLAMP);
                washPaint.setShader(washGrad);
                sweepGrad = new SweepGradient(b.exactCenterX(), b.exactCenterY(), PRISM_COLORS, null);
                rimPaint.setShader(sweepGrad);
            }
        }

        @Override
        public void draw(Canvas canvas) {
            Rect b = getBounds();
            if (b.width() <= 0 || b.height() <= 0) return;
            ensureShaders(b);

            float halfBorder = borderPx * 0.5f;
            outerRect.set(b.left + halfBorder, b.top + halfBorder, b.right - halfBorder, b.bottom - halfBorder);
            float r = Math.min(radiusPx, Math.min(outerRect.width(), outerRect.height()) * 0.5f);

            canvas.drawRoundRect(outerRect, r, r, fillPaint);

            canvas.save();
            clipPath.reset();
            clipPath.addRoundRect(outerRect, r, r, Path.Direction.CW);
            canvas.clipPath(clipPath);
            canvas.drawRect(outerRect, sheenPaint);
            if (active && rimSupported && washGrad != null) {
                canvas.drawRect(outerRect, washPaint);
            }
            // Crisp top specular edge inside the upper curve
            innerRect.set(outerRect.left + borderPx, outerRect.top + borderPx,
                    outerRect.right - borderPx, outerRect.top + borderPx + Math.max(r * 2f, borderPx * 4f));
            canvas.save();
            canvas.clipRect(outerRect.left, outerRect.top, outerRect.right, outerRect.top + Math.max(r, borderPx * 3f));
            canvas.drawRoundRect(innerRect, Math.max(0f, r - borderPx), Math.max(0f, r - borderPx), topSpecPaint);
            canvas.restore();
            canvas.restore();

            if (active && rimSupported && sweepGrad != null) {
                sweepMatrix.setRotate(angleDeg, b.exactCenterX(), b.exactCenterY());
                sweepGrad.setLocalMatrix(sweepMatrix);
                float halfRim = rimPx * 0.5f;
                innerRect.set(b.left + halfRim, b.top + halfRim, b.right - halfRim, b.bottom - halfRim);
                float rr = Math.min(radiusPx, Math.min(innerRect.width(), innerRect.height()) * 0.5f);
                canvas.drawRoundRect(innerRect, rr, rr, rimPaint);
            } else {
                canvas.drawRoundRect(outerRect, r, r, borderPaint);
            }
        }

        @Override
        public void setAlpha(int alpha) {
            fillPaint.setAlpha(alpha);
            borderPaint.setAlpha(alpha);
            invalidateSelf();
        }

        @Override
        public void setColorFilter(ColorFilter colorFilter) {
            fillPaint.setColorFilter(colorFilter);
            invalidateSelf();
        }

        @Override
        public int getOpacity() {
            return PixelFormat.TRANSLUCENT;
        }
    }
}
