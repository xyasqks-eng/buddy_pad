package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Full-screen drag-to-crop overlay so the user can select just a single math formula or question
 * from a Bilibili lecture / PDF instead of sending the whole screen.
 */
final class CropOverlay {
    interface Callback {
        /** rect in screen pixels (null = full screen), cancelled = true if user aborted. */
        void onResult(Rect cropRect, boolean cancelled);
    }

    private final Context c;
    private final WindowManager wm;
    private final Callback cb;
    private FrameLayout root;
    private RectF sel;

    CropOverlay(Context c, WindowManager wm, Callback cb) {
        this.c = c;
        this.wm = wm;
        this.cb = cb;
    }

    void show() {
        root = new FrameLayout(c);
        final Paint dim = new Paint();
        dim.setColor(0x88000000);
        final Paint border = new Paint(Paint.ANTI_ALIAS_FLAG);
        border.setStyle(Paint.Style.STROKE);
        border.setStrokeWidth(Ui.dp(c, 2));
        border.setColor(0xFF60A5FA);

        final View canvasView = new View(c) {
            float sx, sy;

            @Override
            protected void onDraw(Canvas canvas) {
                int w = getWidth(), h = getHeight();
                if (sel == null) {
                    canvas.drawRect(0, 0, w, h, dim);
                    return;
                }
                // Draw 4 dim bands around selection so the selected region stays crystal clear
                canvas.drawRect(0, 0, w, sel.top, dim);
                canvas.drawRect(0, sel.bottom, w, h, dim);
                canvas.drawRect(0, sel.top, sel.left, sel.bottom, dim);
                canvas.drawRect(sel.right, sel.top, w, sel.bottom, dim);
                canvas.drawRect(sel, border);
            }

            @Override
            public boolean onTouchEvent(MotionEvent e) {
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        sx = e.getRawX();
                        sy = e.getRawY();
                        sel = new RectF(sx, sy, sx, sy);
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        sel = new RectF(Math.min(sx, e.getRawX()), Math.min(sy, e.getRawY()),
                                Math.max(sx, e.getRawX()), Math.max(sy, e.getRawY()));
                        invalidate();
                        return true;
                    case MotionEvent.ACTION_UP:
                        if (sel != null && sel.width() > Ui.dp(c, 36) && sel.height() > Ui.dp(c, 36)) {
                            finish(new Rect((int) sel.left, (int) sel.top, (int) sel.right, (int) sel.bottom), false);
                        }
                        return true;
                }
                return true;
            }
        };
        root.addView(canvasView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        LinearLayout bar = new LinearLayout(c);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setBackground(Ui.rounded(c, 0xDD151923, 24));
        bar.setPaddingRelative(Ui.dp(c, 14), Ui.dp(c, 8), Ui.dp(c, 10), Ui.dp(c, 8));

        TextView tip = Ui.text(c, "拖动框选题目区域", 13, Color.WHITE);
        bar.addView(tip);

        Button full = makeBtn("截全屏", 0xFF3B82F6, v -> finish(null, false));
        LinearLayout.LayoutParams flp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 32));
        flp.setMarginStart(Ui.dp(c, 12));
        bar.addView(full, flp);

        Button cancel = makeBtn("取消", 0xFF374151, v -> finish(null, true));
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, Ui.dp(c, 32));
        clp.setMarginStart(Ui.dp(c, 8));
        bar.addView(cancel, clp);

        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.TOP | Gravity.CENTER_HORIZONTAL);
        blp.topMargin = Ui.dp(c, 42);
        root.addView(bar, blp);

        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN | WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                PixelFormat.TRANSLUCENT);
        try {
            wm.addView(root, lp);
        } catch (Exception e) {
            cb.onResult(null, true);
        }
    }

    private Button makeBtn(String label, int bg, View.OnClickListener l) {
        Button b = new Button(c);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Color.WHITE);
        b.setTextSize(12);
        b.setPaddingRelative(Ui.dp(c, 12), 0, Ui.dp(c, 12), 0);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setBackground(Ui.rounded(c, bg, 14));
        b.setOnClickListener(l);
        return b;
    }

    private void finish(Rect rect, boolean cancelled) {
        if (root != null) {
            try {
                wm.removeView(root);
            } catch (Exception ignored) {
            }
            root = null;
        }
        cb.onResult(rect, cancelled);
    }
}
