package app.buddy.assistant;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.os.Bundle;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.Toast;

import java.io.File;

/**
 * Full-screen pinch-to-zoom image viewer inside Buddy Pad so screenshots & generated diagrams
 * can be zoomed up to 5x right over lectures without switching to an external gallery app.
 */
public final class ImageViewerActivity extends Activity {
    private static final String EXTRA_ID = "id";

    static void open(Context c, String attachmentId) {
        Intent i = new Intent(c, ImageViewerActivity.class);
        i.putExtra(EXTRA_ID, attachmentId);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        c.startActivity(i);
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        String id = getIntent().getStringExtra(EXTRA_ID);
        File f = id == null ? null : Attachments.file(this, id);
        if (f == null || !f.isFile()) {
            finish();
            return;
        }
        Bitmap bmp = BitmapFactory.decodeFile(f.getAbsolutePath());
        if (bmp == null) {
            finish();
            return;
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(0xEB090B10);

        ZoomImageView ziv = new ZoomImageView(this, bmp, this::finish);
        root.addView(ziv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        int pad = Ui.dp(this, 16);
        ImageButton close = Ui.iconButton(this, R.drawable.ms_close, "关闭", Color.WHITE);
        close.setBackground(Ui.oval(0x881C1E26));
        close.setOnClickListener(v -> finish());
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.TOP | Gravity.END);
        clp.setMargins(pad, pad + Ui.dp(this, 24), pad, pad);
        root.addView(close, clp);

        ImageButton share = Ui.iconButton(this, R.drawable.ms_share, "分享/保存", Color.WHITE);
        share.setBackground(Ui.oval(0x881C1E26));
        share.setOnClickListener(v -> {
            try {
                android.net.Uri u = FilesProvider.attachmentUri(id);
                Intent s = new Intent(Intent.ACTION_SEND);
                s.setType("image/*");
                s.putExtra(Intent.EXTRA_STREAM, u);
                s.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(s, null));
            } catch (Exception e) {
                Toast.makeText(this, String.valueOf(e.getMessage()), Toast.LENGTH_SHORT).show();
            }
        });
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(Ui.dp(this, 44), Ui.dp(this, 44), Gravity.TOP | Gravity.END);
        slp.setMargins(pad, pad + Ui.dp(this, 24), pad + Ui.dp(this, 56), pad);
        root.addView(share, slp);

        setContentView(root);
    }

    static final class ZoomImageView extends ImageView {
        private final Matrix matrix = new Matrix();
        private final float[] vals = new float[9];
        private final ScaleGestureDetector scaleDet;
        private final GestureDetector gestDet;
        private final Bitmap bmp;
        private final boolean framePaper;
        private final android.graphics.Paint paper = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private final android.graphics.RectF paperBounds = new android.graphics.RectF();
        private float baseScale = 1f, minScale = 1f, maxScale = 5f;
        private float lastX, lastY;
        private boolean dragging;

        ZoomImageView(Context c, Bitmap bmp, Runnable onSingleTap) {
            this(c, bmp, onSingleTap, false);
        }

        ZoomImageView(Context c, Bitmap bmp, Runnable onSingleTap, boolean framePaper) {
            super(c);
            this.bmp = bmp;
            this.framePaper = framePaper;
            setScaleType(ScaleType.MATRIX);
            setImageBitmap(bmp);
            scaleDet = new ScaleGestureDetector(c, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector d) {
                    float cur = currentScale();
                    float target = Math.max(minScale, Math.min(maxScale, cur * d.getScaleFactor()));
                    float factor = target / cur;
                    matrix.postScale(factor, factor, d.getFocusX(), d.getFocusY());
                    fixBounds();
                    setImageMatrix(matrix);
                    return true;
                }
            });
            gestDet = new GestureDetector(c, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onSingleTapConfirmed(MotionEvent e) {
                    if (currentScale() <= minScale * 1.05f && onSingleTap != null) onSingleTap.run();
                    return true;
                }

                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    float cur = currentScale();
                    float target = cur > minScale * 1.3f ? minScale : minScale * 2.6f;
                    float factor = target / cur;
                    matrix.postScale(factor, factor, e.getX(), e.getY());
                    fixBounds();
                    setImageMatrix(matrix);
                    return true;
                }
            });
        }

        private float currentScale() {
            matrix.getValues(vals);
            return vals[Matrix.MSCALE_X];
        }

        boolean isAtBaseScale() {
            return currentScale() <= minScale * 1.05f;
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
            super.onSizeChanged(w, h, oldWidth, oldHeight);
            if (w > 0 && h > 0 && bmp != null && bmp.getWidth() > 0 && bmp.getHeight() > 0) {
                float sx = (float) w / bmp.getWidth();
                float sy = (float) h / bmp.getHeight();
                baseScale = Math.min(sx, sy);
                minScale = baseScale;
                maxScale = baseScale * 5f;
                matrix.reset();
                matrix.postScale(baseScale, baseScale);
                float dx = (w - bmp.getWidth() * baseScale) / 2f;
                float dy = (h - bmp.getHeight() * baseScale) / 2f;
                matrix.postTranslate(dx, dy);
                setImageMatrix(matrix);
            }
        }

        @Override
        protected void onDraw(android.graphics.Canvas canvas) {
            if (framePaper && bmp != null) {
                paperBounds.set(0, 0, bmp.getWidth(), bmp.getHeight());
                matrix.mapRect(paperBounds);
                float shadow = Ui.dp(getContext(), 2);
                paperBounds.offset(0, shadow);
                paper.setColor(Ui.DARK ? 0x33000000 : 0x1828384d);
                canvas.drawRect(paperBounds, paper);
            }
            super.onDraw(canvas);
        }

        private void fixBounds() {
            matrix.getValues(vals);
            float tx = vals[Matrix.MTRANS_X], ty = vals[Matrix.MTRANS_Y];
            float sw = bmp.getWidth() * vals[Matrix.MSCALE_X];
            float sh = bmp.getHeight() * vals[Matrix.MSCALE_Y];
            float dx = 0, dy = 0;
            if (sw <= getWidth()) dx = (getWidth() - sw) / 2f - tx;
            else if (tx > 0) dx = -tx;
            else if (tx + sw < getWidth()) dx = getWidth() - (tx + sw);

            if (sh <= getHeight()) dy = (getHeight() - sh) / 2f - ty;
            else if (ty > 0) dy = -ty;
            else if (ty + sh < getHeight()) dy = getHeight() - (ty + sh);
            matrix.postTranslate(dx, dy);
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            scaleDet.onTouchEvent(e);
            gestDet.onTouchEvent(e);
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    lastX = e.getX();
                    lastY = e.getY();
                    dragging = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging && !scaleDet.isInProgress() && e.getPointerCount() == 1 && currentScale() > minScale * 1.02f) {
                        matrix.postTranslate(e.getX() - lastX, e.getY() - lastY);
                        fixBounds();
                        setImageMatrix(matrix);
                    }
                    lastX = e.getX();
                    lastY = e.getY();
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
            }
            return true;
        }
    }
}
