package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.view.MotionEvent;
import android.view.View;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Interactive Codex/GitHub-style token activity chart:
 * - MODE_DAILY: blue-white rounded contribution heatmap grid with month labels and floating tooltip bubble.
 * - MODE_WEEKLY: 12-week rounded bar chart with tap-to-inspect tooltip.
 * - MODE_CUMULATIVE: cumulative area/line growth chart over recent 30 days.
 */
final class TokenHeatmapView extends View {
    static final int MODE_DAILY = 0;
    static final int MODE_WEEKLY = 1;
    static final int MODE_CUMULATIVE = 2;

    interface SelectionListener {
        void onDaySelected(LocalDate date, TokenStats.DayStat stat);
    }

    private final Paint cellPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint strokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubblePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleBorder = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint bubbleText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint areaPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();
    private final Path tmpPath = new Path();

    private TokenStats.Snapshot snapshot;
    private int mode = MODE_DAILY;
    private boolean includeCache = true;
    private SelectionListener listener;

    // Daily heatmap geometry cache
    private int numWeeks = 28;
    private LocalDate gridStart; // Monday of column 0
    private float cellSize;
    private float cellGap;
    private float gridLeft;
    private float gridTop;
    private LocalDate selectedDay;

    // Weekly / cumulative geometry cache
    private final List<WeekBucket> weekBuckets = new ArrayList<>();
    private int selectedWeekIdx = -1;
    private final List<CumPoint> cumPoints = new ArrayList<>();
    private int selectedCumIdx = -1;

    private static final class WeekBucket {
        final LocalDate start;
        final LocalDate end;
        final long tokens;
        final RectF bar = new RectF();

        WeekBucket(LocalDate start, LocalDate end, long tokens) {
            this.start = start;
            this.end = end;
            this.tokens = tokens;
        }
    }

    private static final class CumPoint {
        final LocalDate date;
        final long cumulative;
        final long daily;
        float x, y;

        CumPoint(LocalDate date, long cumulative, long daily) {
            this.date = date;
            this.cumulative = cumulative;
            this.daily = daily;
        }
    }

    TokenHeatmapView(Context c) {
        super(c);
        labelPaint.setTypeface(Ui.sans(c, 400));
        labelPaint.setTextSize(dp(11));

        bubbleText.setTypeface(Ui.sans(c, 500));
        bubbleText.setTextSize(dp(12));

        strokePaint.setStyle(Paint.Style.STROKE);
        strokePaint.setStrokeWidth(dp(1.8f));

        bubbleBorder.setStyle(Paint.Style.STROKE);
        bubbleBorder.setStrokeWidth(dp(1f));

        linePaint.setStyle(Paint.Style.STROKE);
        linePaint.setStrokeWidth(dp(2.2f));
        linePaint.setStrokeCap(Paint.Cap.ROUND);
        linePaint.setStrokeJoin(Paint.Join.ROUND);

        areaPaint.setStyle(Paint.Style.FILL);
    }

    void setSelectionListener(SelectionListener l) {
        this.listener = l;
    }

    void setData(TokenStats.Snapshot snap, boolean includeCache) {
        this.snapshot = snap;
        this.includeCache = includeCache;
        if (snap != null) {
            if (selectedDay == null) {
                // Default to latest active day (or today)
                selectedDay = snap.byDay.isEmpty() ? snap.today : snap.byDay.lastKey();
            }
            rebuildSeries();
        }
        invalidate();
    }

    void setMode(int mode) {
        if (this.mode == mode) return;
        this.mode = mode;
        rebuildSeries();
        invalidate();
    }

    int getMode() {
        return mode;
    }

    void setSelectedDay(LocalDate day) {
        if (day != null) {
            this.selectedDay = day;
            invalidate();
        }
    }

    LocalDate getSelectedDay() {
        return selectedDay;
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private void rebuildSeries() {
        weekBuckets.clear();
        cumPoints.clear();
        if (snapshot == null) return;

        // 12 weeks ending on current week's Sunday
        LocalDate curWeekStart = snapshot.today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        for (int i = 11; i >= 0; i--) {
            LocalDate ws = curWeekStart.minusWeeks(i);
            LocalDate we = ws.plusDays(6);
            long sum = 0;
            for (int d = 0; d < 7; d++) {
                TokenStats.DayStat ds = snapshot.byDay.get(ws.plusDays(d));
                if (ds != null) sum += ds.total(includeCache);
            }
            weekBuckets.add(new WeekBucket(ws, we, sum));
        }
        selectedWeekIdx = weekBuckets.size() - 1;

        // Cumulative curve over last 30 days (including prior total as baseline)
        LocalDate start30 = snapshot.today.minusDays(29);
        long running = 0;
        for (Map.Entry<LocalDate, TokenStats.DayStat> e : snapshot.byDay.entrySet()) {
            if (e.getKey().isBefore(start30)) {
                running += e.getValue().total(includeCache);
            }
        }
        for (int i = 0; i < 30; i++) {
            LocalDate d = start30.plusDays(i);
            TokenStats.DayStat ds = snapshot.byDay.get(d);
            long dv = ds == null ? 0L : ds.total(includeCache);
            running += dv;
            cumPoints.add(new CumPoint(d, running, dv));
        }
        selectedCumIdx = cumPoints.size() - 1;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int w = MeasureSpec.getSize(widthMeasureSpec);
        int desiredH = Math.round(dp(186));
        setMeasuredDimension(w, resolveSize(desiredH, heightMeasureSpec));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (snapshot == null) return;
        int w = getWidth();
        int h = getHeight();
        if (w <= 0 || h <= 0) return;

        if (mode == MODE_DAILY) {
            drawDailyHeatmap(canvas, w, h);
        } else if (mode == MODE_WEEKLY) {
            drawWeeklyBars(canvas, w, h);
        } else {
            drawCumulativeChart(canvas, w, h);
        }
    }

    private void drawDailyHeatmap(Canvas canvas, int w, int h) {
        float padH = dp(4);
        float topArea = dp(10);
        float bottomLabelArea = dp(28);
        float availW = w - padH * 2;
        float availH = h - topArea - bottomLabelArea;

        // 7 rows; compute crisp square cell size from height, then fill available width with weeks
        cellGap = dp(3.5f);
        cellSize = Math.min(dp(17.5f), Math.max(dp(10f), (availH - cellGap * 6) / 7f));
        float step = cellSize + cellGap;
        numWeeks = Math.max(16, Math.min(52, (int) ((availW + cellGap) / step)));

        float totalGridW = numWeeks * cellSize + (numWeeks - 1) * cellGap;
        gridLeft = (w - totalGridW) / 2f;
        gridTop = topArea + (availH - (7 * cellSize + 6 * cellGap)) / 2f;

        LocalDate thisMonday = snapshot.today.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        gridStart = thisMonday.minusWeeks(numWeeks - 1);

        long maxDay = Math.max(1L, snapshot.peakDayTokens(includeCache));
        int[] palette = heatmapPalette();
        float radius = dp(3.5f);

        float selCx = -1, selCy = -1;
        long selVal = 0;

        labelPaint.setColor(Ui.MUTED);
        labelPaint.setTextAlign(Paint.Align.LEFT);
        int lastMonthShown = -1;
        float lastMonthX = -999f;
        float monthY = gridTop + 7 * step + dp(16);

        for (int col = 0; col < numWeeks; col++) {
            LocalDate colMonday = gridStart.plusWeeks(col);
            float x = gridLeft + col * step;

            // Month label on the first column that belongs to a new month (with min spacing)
            int m = colMonday.getMonthValue();
            if (m != lastMonthShown && (x - lastMonthX) >= dp(34)) {
                canvas.drawText(m + "月", x, monthY, labelPaint);
                lastMonthShown = m;
                lastMonthX = x;
            }

            for (int row = 0; row < 7; row++) {
                LocalDate d = colMonday.plusDays(row);
                float y = gridTop + row * step;
                if (d.isAfter(snapshot.today)) {
                    // Subtle future empty cell
                    cellPaint.setColor(Theme.withAlpha(palette[0], Ui.DARK ? 0x70 : 0x80));
                    tmpRect.set(x, y, x + cellSize, y + cellSize);
                    canvas.drawRoundRect(tmpRect, radius, radius, cellPaint);
                    continue;
                }

                TokenStats.DayStat ds = snapshot.byDay.get(d);
                long val = ds == null ? 0L : ds.total(includeCache);
                int level = bucketLevel(val, maxDay);
                cellPaint.setColor(palette[level]);
                tmpRect.set(x, y, x + cellSize, y + cellSize);
                canvas.drawRoundRect(tmpRect, radius, radius, cellPaint);

                if (d.equals(selectedDay)) {
                    strokePaint.setColor(Ui.DARK ? 0xFFFFFFFF : 0xFF1A84FF);
                    canvas.drawRoundRect(tmpRect, radius, radius, strokePaint);
                    selCx = x + cellSize / 2f;
                    selCy = y;
                    selVal = val;
                }
            }
        }

        // Draw Codex-style floating tooltip pill for selected day
        if (selCx >= 0 && selectedDay != null) {
            String tip = selectedDay.getMonthValue() + "月" + selectedDay.getDayOfMonth() + "日 使用了 "
                    + TokenStats.formatCount(selVal) + " 个 Token";
            drawTooltip(canvas, w, selCx, selCy - dp(8), tip);
        }
    }

    private void drawWeeklyBars(Canvas canvas, int w, int h) {
        if (weekBuckets.isEmpty()) return;
        float padL = dp(8), padR = dp(8), padT = dp(42), padB = dp(28);
        float chartW = w - padL - padR;
        float chartH = Math.max(dp(40), h - padT - padB);
        int n = weekBuckets.size();
        float slotW = chartW / n;
        float barW = Math.min(dp(28), slotW * 0.62f);

        long maxVal = 1L;
        for (WeekBucket b : weekBuckets) {
            if (b.tokens > maxVal) maxVal = b.tokens;
        }

        // Subtle baseline
        linePaint.setColor(Ui.LINE);
        linePaint.setStrokeWidth(dp(1f));
        float baseY = padT + chartH;
        canvas.drawLine(padL, baseY, w - padR, baseY, linePaint);

        int barNormal = Ui.DARK ? 0xFF285896 : 0xFF9CD0FF;
        int barEmpty = Ui.DARK ? 0xFF23262E : 0xFFEFF3F8;
        int barActive = Ui.DARK ? 0xFF4DA3FF : 0xFF1A84FF;
        float radius = dp(5f);

        labelPaint.setColor(Ui.MUTED);
        labelPaint.setTextAlign(Paint.Align.CENTER);

        float tipX = -1, tipY = -1;
        String tipText = null;

        for (int i = 0; i < n; i++) {
            WeekBucket b = weekBuckets.get(i);
            float cx = padL + i * slotW + slotW / 2f;
            float frac = b.tokens <= 0 ? 0f : Math.max(0.06f, (float) b.tokens / (float) maxVal);
            float bh = b.tokens <= 0 ? dp(4) : chartH * frac;
            b.bar.set(cx - barW / 2f, baseY - bh, cx + barW / 2f, baseY);

            boolean sel = (i == selectedWeekIdx);
            cellPaint.setColor(sel ? barActive : (b.tokens > 0 ? barNormal : barEmpty));
            canvas.drawRoundRect(b.bar, radius, radius, cellPaint);

            if (i % 2 == 1 || i == n - 1) {
                String lbl = b.start.getMonthValue() + "/" + b.start.getDayOfMonth();
                canvas.drawText(lbl, cx, baseY + dp(16), labelPaint);
            }
            if (sel) {
                tipX = cx;
                tipY = b.bar.top - dp(8);
                tipText = b.start.getMonthValue() + "/" + b.start.getDayOfMonth() + "-"
                        + b.end.getMonthValue() + "/" + b.end.getDayOfMonth()
                        + " 共使用 " + TokenStats.formatCount(b.tokens) + " 个 Token";
            }
        }

        if (tipText != null) {
            drawTooltip(canvas, w, tipX, tipY, tipText);
        }
    }

    private void drawCumulativeChart(Canvas canvas, int w, int h) {
        if (cumPoints.size() < 2) return;
        float padL = dp(12), padR = dp(12), padT = dp(42), padB = dp(28);
        float chartW = w - padL - padR;
        float chartH = Math.max(dp(40), h - padT - padB);
        float baseY = padT + chartH;

        long minV = cumPoints.get(0).cumulative;
        long maxV = cumPoints.get(cumPoints.size() - 1).cumulative;
        long span = Math.max(1L, maxV - minV);
        if (maxV == minV) {
            minV = 0;
            span = Math.max(1L, maxV);
        }

        int n = cumPoints.size();
        for (int i = 0; i < n; i++) {
            CumPoint p = cumPoints.get(i);
            p.x = padL + chartW * i / (n - 1);
            float frac = (float) (p.cumulative - minV) / (float) span;
            p.y = baseY - chartH * (0.08f + 0.88f * frac);
        }

        // Fill area gradient
        int lineColor = Ui.DARK ? 0xFF4DA3FF : 0xFF1A84FF;
        tmpPath.reset();
        tmpPath.moveTo(cumPoints.get(0).x, baseY);
        for (CumPoint p : cumPoints) tmpPath.lineTo(p.x, p.y);
        tmpPath.lineTo(cumPoints.get(n - 1).x, baseY);
        tmpPath.close();
        areaPaint.setShader(new LinearGradient(0, padT, 0, baseY,
                Theme.withAlpha(lineColor, Ui.DARK ? 0x55 : 0x40),
                Theme.withAlpha(lineColor, 0x04),
                Shader.TileMode.CLAMP));
        canvas.drawPath(tmpPath, areaPaint);

        // Stroke line
        tmpPath.reset();
        tmpPath.moveTo(cumPoints.get(0).x, cumPoints.get(0).y);
        for (int i = 1; i < n; i++) tmpPath.lineTo(cumPoints.get(i).x, cumPoints.get(i).y);
        linePaint.setColor(lineColor);
        linePaint.setStrokeWidth(dp(2.2f));
        canvas.drawPath(tmpPath, linePaint);

        // Baseline & x-axis dates
        labelPaint.setColor(Ui.MUTED);
        labelPaint.setTextAlign(Paint.Align.CENTER);
        int[] marks = {0, n / 3, (2 * n) / 3, n - 1};
        for (int idx : marks) {
            CumPoint p = cumPoints.get(idx);
            String lbl = p.date.getMonthValue() + "/" + p.date.getDayOfMonth();
            float tx = Math.max(padL + dp(14), Math.min(w - padR - dp(14), p.x));
            canvas.drawText(lbl, tx, baseY + dp(16), labelPaint);
        }

        // Selected point & tooltip
        if (selectedCumIdx >= 0 && selectedCumIdx < n) {
            CumPoint sp = cumPoints.get(selectedCumIdx);
            cellPaint.setColor(lineColor);
            canvas.drawCircle(sp.x, sp.y, dp(4.5f), cellPaint);
            strokePaint.setColor(Ui.CARD);
            canvas.drawCircle(sp.x, sp.y, dp(4.5f), strokePaint);
            String tip = "截至 " + sp.date.getMonthValue() + "月" + sp.date.getDayOfMonth() + "日 累计 "
                    + TokenStats.formatCount(sp.cumulative) + " 个 Token";
            drawTooltip(canvas, w, sp.x, sp.y - dp(10), tip);
        }
    }

    private void drawTooltip(Canvas canvas, int viewW, float anchorX, float bottomY, String text) {
        float textW = bubbleText.measureText(text);
        float padH = dp(12);
        float boxW = textW + padH * 2;
        float boxH = dp(30);

        float left = anchorX - boxW / 2f;
        float margin = dp(6);
        if (left < margin) left = margin;
        if (left + boxW > viewW - margin) left = viewW - margin - boxW;
        float top = bottomY - boxH;
        if (top < dp(2)) top = dp(2);

        tmpRect.set(left, top, left + boxW, top + boxH);
        // Subtle soft shadow
        bubblePaint.setColor(Ui.DARK ? 0x66000000 : 0x1A000000);
        RectF shadow = new RectF(tmpRect.left, tmpRect.top + dp(2), tmpRect.right, tmpRect.bottom + dp(3));
        canvas.drawRoundRect(shadow, dp(8), dp(8), bubblePaint);

        bubblePaint.setColor(Ui.DARK ? 0xFF282B33 : 0xFFFFFFFF);
        canvas.drawRoundRect(tmpRect, dp(8), dp(8), bubblePaint);
        bubbleBorder.setColor(Ui.DARK ? 0x33FFFFFF : 0x1F000000);
        canvas.drawRoundRect(tmpRect, dp(8), dp(8), bubbleBorder);

        bubbleText.setColor(Ui.TEXT);
        bubbleText.setTextAlign(Paint.Align.CENTER);
        Paint.FontMetrics fm = bubbleText.getFontMetrics();
        float textY = tmpRect.centerY() - (fm.ascent + fm.descent) / 2f;
        canvas.drawText(text, tmpRect.centerX(), textY, bubbleText);
    }

    private int[] heatmapPalette() {
        if (Ui.DARK) {
            return new int[]{0xFF23262E, 0xFF19375C, 0xFF1F5494, 0xFF2B7AD4, 0xFF54A8FF};
        }
        return new int[]{0xFFF2F4F8, 0xFFD6EAFF, 0xFF9CD0FF, 0xFF52A8FF, 0xFF1A84FF};
    }

    private static int bucketLevel(long val, long maxVal) {
        if (val <= 0) return 0;
        double ratio = (double) val / (double) Math.max(1L, maxVal);
        if (ratio >= 0.72) return 4;
        if (ratio >= 0.42) return 3;
        if (ratio >= 0.16) return 2;
        return 1;
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (snapshot == null) return super.onTouchEvent(event);
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_MOVE) {
            handleTouch(event.getX(), event.getY());
            return true;
        }
        return super.onTouchEvent(event);
    }

    private void handleTouch(float x, float y) {
        if (mode == MODE_DAILY && gridStart != null && cellSize > 0) {
            float step = cellSize + cellGap;
            int col = (int) Math.floor((x - gridLeft) / step);
            int row = (int) Math.floor((y - gridTop) / step);
            if (col >= 0 && col < numWeeks && row >= 0 && row < 7) {
                LocalDate d = gridStart.plusWeeks(col).plusDays(row);
                if (!d.isAfter(snapshot.today) && !d.equals(selectedDay)) {
                    selectedDay = d;
                    invalidate();
                    if (listener != null) {
                        listener.onDaySelected(d, snapshot.byDay.get(d));
                    }
                }
            }
        } else if (mode == MODE_WEEKLY && !weekBuckets.isEmpty()) {
            int best = -1;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < weekBuckets.size(); i++) {
                float dist = Math.abs(x - weekBuckets.get(i).bar.centerX());
                if (dist < bestDist) {
                    bestDist = dist;
                    best = i;
                }
            }
            if (best >= 0 && best != selectedWeekIdx) {
                selectedWeekIdx = best;
                invalidate();
            }
        } else if (mode == MODE_CUMULATIVE && !cumPoints.isEmpty()) {
            int best = -1;
            float bestDist = Float.MAX_VALUE;
            for (int i = 0; i < cumPoints.size(); i++) {
                float dist = Math.abs(x - cumPoints.get(i).x);
                if (dist < bestDist) {
                    bestDist = dist;
                    best = i;
                }
            }
            if (best >= 0 && best != selectedCumIdx) {
                selectedCumIdx = best;
                invalidate();
            }
        }
    }
}
