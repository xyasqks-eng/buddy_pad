package app.buddy.assistant;

import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

import static app.buddy.assistant.Ui.*;

/**
 * Settings → Usage & Tokens:
 * Codex-inspired clean dashboard showing daily & total Antigravity token usage,
 * interactive blue-white activity heatmap (Daily / Weekly / Cumulative),
 * activity insights, model distribution, live official quota bars, and recent daily breakdown.
 */
public class TokenUsageActivity extends Screen {
    private static final int[] MODEL_COLORS = {
            0xFF1A84FF, 0xFF7B61FF, 0xFF28B485, 0xFFF59E0B, 0xFFEC4899, 0xFF06B6D4
    };

    private LinearLayout content;
    private TokenStats.Snapshot snapshot;
    private boolean loading = true;
    private boolean includeCache = true;
    private int chartMode = TokenHeatmapView.MODE_DAILY;
    private LocalDate selectedDay;
    private TextView selectedDayLine;
    private ImageButton refreshBtn;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        snapshot = TokenStats.cached();
        loading = (snapshot == null);
        buildShell();
        render();
        reloadData(true);
    }

    private void buildShell() {
        LinearLayout root = column(this);
        root.setBackgroundColor(BG);
        root.setFitsSystemWindows(true);

        // Top app bar: back + title + refresh
        LinearLayout top = row(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(this, 6), dp(this, 6), dp(this, 10), dp(this, 6));

        ImageButton back = iconButton(this, R.drawable.ms_arrow_back, getString(R.string.perms_back));
        back.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        back.setOnClickListener(v -> finish());
        top.addView(back);

        TextView t = title(this, getString(R.string.settings_usage), 18);
        t.setPaddingRelative(dp(this, 6), 0, 0, 0);
        top.addView(t, weight1());

        refreshBtn = iconButton(this, R.drawable.ms_restart_alt, "刷新", MUTED);
        refreshBtn.setLayoutParams(new LinearLayout.LayoutParams(dp(this, 44), dp(this, 44)));
        refreshBtn.setOnClickListener(v -> reloadData(true));
        top.addView(refreshBtn);

        root.addView(top, full());

        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);

        FrameLayout centerWrap = new FrameLayout(this);
        content = column(this);
        content.setPaddingRelative(dp(this, 20), dp(this, 8), dp(this, 20), dp(this, 36));
        int maxW = dp(this, 920);
        int screenW = getResources().getDisplayMetrics().widthPixels;
        int targetW = Math.min(screenW, maxW);
        FrameLayout.LayoutParams cp = new FrameLayout.LayoutParams(targetW, FrameLayout.LayoutParams.WRAP_CONTENT);
        cp.gravity = Gravity.CENTER_HORIZONTAL;
        centerWrap.addView(content, cp);

        scroll.addView(centerWrap, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        setContentView(root);
    }

    private void reloadData(boolean refreshQuota) {
        loading = true;
        if (refreshBtn != null) refreshBtn.setAlpha(0.45f);
        new Thread(() -> {
            TokenStats.Snapshot snap = TokenStats.load(getApplicationContext());
            runOnUiThread(() -> {
                if (isFinishing() || isDestroyed()) return;
                snapshot = snap;
                loading = false;
                if (selectedDay == null || (snap != null && !snap.byDay.containsKey(selectedDay))) {
                    selectedDay = (snap != null && !snap.byDay.isEmpty()) ? snap.byDay.lastKey() : (snap != null ? snap.today : null);
                }
                if (refreshBtn != null) refreshBtn.setAlpha(1f);
                render();
            });
        }, "token-stats").start();

        if (refreshQuota) {
            Usage.refreshAgyAsync(this, () -> {
                if (!isFinishing() && !isDestroyed()) render();
            });
        }
    }

    private void render() {
        if (content == null || isFinishing() || isDestroyed()) return;
        content.removeAllViews();

        boolean wide = getResources().getDisplayMetrics().widthPixels >= dp(this, 680);

        // 1. Minimal centered profile header (Codex style)
        content.addView(buildProfileHeader(), marginBottom(18));

        if (snapshot == null) {
            TextView msg = text(this, loading ? "正在统计本地 Antigravity 日志…" : "暂无本地 Token 使用记录", 14, MUTED);
            msg.setGravity(Gravity.CENTER);
            msg.setPadding(0, dp(this, 48), 0, dp(this, 48));
            content.addView(msg, full());
            return;
        }

        // 2. Top 5 KPI metric row
        content.addView(buildKpiCard(wide), marginBottom(16));

        // 3. Token Activity heatmap / weekly / cumulative card
        content.addView(buildActivityCard(), marginBottom(16));

        // 4. Two-column Insights & Quota/Models section (responsive)
        if (wide) {
            LinearLayout twoCol = row(this);
            twoCol.setGravity(Gravity.TOP);
            LinearLayout leftCard = buildInsightsCard();
            LinearLayout.LayoutParams lpL = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lpL.setMarginEnd(dp(this, 10));
            twoCol.addView(leftCard, lpL);

            LinearLayout rightCol = column(this);
            rightCol.addView(buildQuotaCard(), marginBottom(14));
            rightCol.addView(buildModelsCard(), full());
            LinearLayout.LayoutParams lpR = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
            lpR.setMarginStart(dp(this, 10));
            twoCol.addView(rightCol, lpR);

            content.addView(twoCol, marginBottom(16));
        } else {
            content.addView(buildInsightsCard(), marginBottom(14));
            content.addView(buildQuotaCard(), marginBottom(14));
            content.addView(buildModelsCard(), marginBottom(14));
        }

        // 5. Recent daily breakdown card
        content.addView(buildDailyListCard(), marginBottom(8));
    }

    private View buildProfileHeader() {
        LinearLayout header = column(this);
        header.setGravity(Gravity.CENTER_HORIZONTAL);
        header.setPadding(0, dp(this, 8), 0, dp(this, 4));

        FrameLayout avatar = new FrameLayout(this);
        int blueSoft = DARK ? 0x2E4DA3FF : 0x1F1A84FF;
        int blueIcon = DARK ? 0xFF63B3FF : 0xFF1A84FF;
        avatar.setBackground(oval(blueSoft));
        avatar.addView(icon(this, R.drawable.ms_auto_awesome, blueIcon, 26),
                new FrameLayout.LayoutParams(dp(this, 26), dp(this, 26), Gravity.CENTER));
        header.addView(avatar, new LinearLayout.LayoutParams(dp(this, 54), dp(this, 54)));

        String email = Account.AGY.email != null ? Account.AGY.email.trim() : "";
        String displayTitle = email.contains("@") ? email.substring(0, email.indexOf('@')) : "Antigravity";
        TextView nameTv = title(this, displayTitle, 22);
        nameTv.setTypeface(sans(this, 700));
        nameTv.setPadding(0, dp(this, 10), 0, 0);
        header.addView(nameTv, wrap());

        String plan = Account.AGY.plan != null && !Account.AGY.plan.trim().isEmpty()
                ? Account.AGY.plan.trim() : "Antigravity";
        String subStr = email.isEmpty() ? ("本地会话统计 · " + plan) : (email + " · " + plan);
        TextView subTv = text(this, subStr, 13, MUTED);
        subTv.setPadding(0, dp(this, 3), 0, 0);
        header.addView(subTv, wrap());

        return header;
    }

    private View buildKpiCard(boolean wide) {
        LinearLayout card = panelCard();
        card.setPadding(dp(this, 12), dp(this, 18), dp(this, 12), dp(this, 18));

        TokenStats.DayStat todayStat = snapshot.todayStat();
        String[][] items = {
                {TokenStats.formatCount(snapshot.totalTokens(includeCache)), "累计 Token 数"},
                {TokenStats.formatCount(todayStat.total(includeCache)), "今日 Token 数"},
                {TokenStats.formatCount(snapshot.peakDayTokens(includeCache)), "单日峰值 Token"},
                {snapshot.currentStreakDays + " 天", "当前连续天数"},
                {snapshot.longestStreakDays + " 天", "最长连续天数"},
        };

        if (wide) {
            LinearLayout r = row(this);
            for (String[] item : items) {
                r.addView(metricCell(item[0], item[1]), weight1());
            }
            card.addView(r, full());
        } else {
            LinearLayout r1 = row(this);
            for (int i = 0; i < 3; i++) r1.addView(metricCell(items[i][0], items[i][1]), weight1());
            card.addView(r1, marginBottom(14));
            LinearLayout r2 = row(this);
            for (int i = 3; i < 5; i++) r2.addView(metricCell(items[i][0], items[i][1]), weight1());
            card.addView(r2, full());
        }
        return card;
    }

    private View metricCell(String big, String label) {
        LinearLayout col = column(this);
        col.setGravity(Gravity.CENTER_HORIZONTAL);
        col.setPadding(dp(this, 4), 0, dp(this, 4), 0);

        TextView v = text(this, big, 21, TEXT);
        v.setTypeface(sans(this, 700));
        v.setSingleLine(true);
        v.setEllipsize(TextUtils.TruncateAt.END);
        col.addView(v, wrap());

        TextView l = text(this, label, 12, MUTED);
        l.setPadding(0, dp(this, 4), 0, 0);
        l.setSingleLine(true);
        col.addView(l, wrap());
        return col;
    }

    private View buildActivityCard() {
        LinearLayout card = panelCard();
        card.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 14));

        // Header row: "Token 活动" on left, "每日 / 每周 / 累计" tabs on right
        LinearLayout top = row(this);
        TextView heading = title(this, "Token 活动", 16);
        top.addView(heading, weight1());

        LinearLayout tabs = row(this);
        String[] tabLabels = {"每日", "每周", "累计"};
        for (int i = 0; i < tabLabels.length; i++) {
            final int idx = i;
            boolean active = (chartMode == idx);
            TextView tab = text(this, tabLabels[i], 13, active ? TEXT : MUTED);
            tab.setTypeface(sans(this, active ? 600 : 400));
            tab.setPaddingRelative(dp(this, 10), dp(this, 5), dp(this, 10), dp(this, 5));
            if (active) {
                tab.setBackground(rounded(this, CARD2, 8));
            } else {
                tab.setBackgroundResource(ripple(this, false));
            }
            tab.setOnClickListener(v -> {
                if (chartMode != idx) {
                    chartMode = idx;
                    render();
                }
            });
            LinearLayout.LayoutParams tp = wrap();
            if (i > 0) tp.setMarginStart(dp(this, 4));
            tabs.addView(tab, tp);
        }
        top.addView(tabs, wrap());
        card.addView(top, marginBottom(6));

        // Interactive heatmap / bar / area chart
        TokenHeatmapView chart = new TokenHeatmapView(this);
        chart.setMode(chartMode);
        chart.setSelectedDay(selectedDay);
        chart.setData(snapshot, includeCache);
        chart.setSelectionListener((date, stat) -> {
            selectedDay = date;
            updateSelectedDayLine();
        });
        card.addView(chart, full());

        // Bottom strip: selected day breakdown + cache toggle pill
        View sep = new View(this);
        sep.setBackgroundColor(LINE);
        LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1);
        sp.topMargin = dp(this, 6);
        sp.bottomMargin = dp(this, 10);
        card.addView(sep, sp);

        LinearLayout footer = row(this);
        selectedDayLine = text(this, "", 12, TEXT2);
        selectedDayLine.setSingleLine(true);
        selectedDayLine.setEllipsize(TextUtils.TruncateAt.END);
        updateSelectedDayLine();
        footer.addView(selectedDayLine, weight1());

        TextView toggle = text(this, includeCache ? "口径：含缓存" : "口径：仅输入+输出", 12, ACCENT_TEXT);
        toggle.setTypeface(sans(this, 500));
        toggle.setPaddingRelative(dp(this, 10), dp(this, 4), dp(this, 10), dp(this, 4));
        toggle.setBackground(outlined(this, CARD2, 10, OUTLINE, 1));
        toggle.setOnClickListener(v -> {
            includeCache = !includeCache;
            render();
        });
        LinearLayout.LayoutParams tlp = wrap();
        tlp.setMarginStart(dp(this, 8));
        footer.addView(toggle, tlp);

        card.addView(footer, full());
        return card;
    }

    private void updateSelectedDayLine() {
        if (selectedDayLine == null || snapshot == null) return;
        LocalDate d = selectedDay != null ? selectedDay : snapshot.today;
        TokenStats.DayStat ds = snapshot.byDay.get(d);
        String prefix = d.equals(snapshot.today)
                ? (d.getMonthValue() + "月" + d.getDayOfMonth() + "日(今天)")
                : (d.getMonthValue() + "月" + d.getDayOfMonth() + "日");
        if (ds == null || ds.calls == 0) {
            selectedDayLine.setText(prefix + " · 当日无使用记录");
        } else {
            selectedDayLine.setText(prefix + " · 输入 " + TokenStats.formatCount(ds.input)
                    + " · 缓存 " + TokenStats.formatCount(ds.cacheRead)
                    + " · 输出 " + TokenStats.formatCount(ds.output)
                    + " · " + ds.calls + " 次调用");
        }
    }

    private LinearLayout buildInsightsCard() {
        LinearLayout card = panelCard();
        card.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 14));

        TextView h = title(this, "活动洞察", 15);
        card.addView(h, marginBottom(10));

        TokenStats.DayStat td = snapshot.todayStat();
        String effortVal = snapshot.topEffortPct > 0
                ? (snapshot.topEffortLabel + " · " + snapshot.topEffortPct + "%")
                : "-";

        addKvRow(card, "今日新输入 / 输出",
                TokenStats.formatCount(td.input) + " / " + TokenStats.formatCount(td.output));
        addKvRow(card, "累计新输入", TokenStats.formatCount(snapshot.totalInput));
        addKvRow(card, "累计缓存读取", TokenStats.formatCount(snapshot.totalCacheRead));
        addKvRow(card, "累计输出", TokenStats.formatCount(snapshot.totalOutput));
        addKvRow(card, "缓存命中率", snapshot.cacheHitPct() + "%");
        addKvRow(card, "最常用的推理强度", effortVal);
        addKvRow(card, "最长任务时长", TokenStats.formatDuration(snapshot.longestSessionMs));
        addKvRow(card, "本地会话总数", String.format(Locale.CHINA, "%,d", snapshot.sessionCount));
        addKvRow(card, "模型调用总次数", String.format(Locale.CHINA, "%,d", snapshot.totalCalls));

        return card;
    }

    private void addKvRow(LinearLayout parent, String key, String val) {
        LinearLayout r = row(this);
        r.setPadding(0, dp(this, 7), 0, dp(this, 7));
        TextView k = text(this, key, 13, TEXT2);
        r.addView(k, weight1());
        TextView v = text(this, val, 13, TEXT);
        v.setTypeface(sans(this, 500));
        r.addView(v, wrap());
        parent.addView(r, full());
    }

    private LinearLayout buildQuotaCard() {
        LinearLayout card = panelCard();
        card.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 14));

        LinearLayout hdr = row(this);
        hdr.addView(title(this, "Antigravity 实时额度", 15), weight1());
        TextView status = text(this, Usage.isAgyRefreshing() ? "刷新中…" : "点击刷新", 12, ACCENT_TEXT);
        status.setPaddingRelative(dp(this, 6), dp(this, 2), dp(this, 2), dp(this, 2));
        status.setOnClickListener(v -> reloadData(true));
        hdr.addView(status, wrap());
        card.addView(hdr, marginBottom(10));

        List<String[]> bars = Usage.bars(this, "agy");
        if (bars.isEmpty()) {
            TextView empty = text(this, Usage.isAgyRefreshing()
                    ? "正在向 Antigravity 查询 5 小时与周额度…"
                    : "暂未获取到额度数据，点右上角刷新重试", 13, MUTED);
            empty.setPadding(0, dp(this, 6), 0, dp(this, 6));
            card.addView(empty, full());
            return card;
        }

        for (int i = 0; i < bars.size(); i++) {
            String[] b = bars.get(i);
            String label = b[0] + " · " + b[1];
            String pctStr = b[2];
            String resetStr = b.length > 3 ? b[3] : "";
            int pct = 0;
            try {
                pct = Integer.parseInt(pctStr.replace("%", "").trim());
            } catch (Exception ignored) {
            }
            card.addView(quotaBarRow(label, pct, resetStr), i < bars.size() - 1 ? marginBottom(10) : full());
        }
        return card;
    }

    private View quotaBarRow(String label, int remainingPct, String resetText) {
        LinearLayout col = column(this);
        LinearLayout top = row(this);
        TextView l = text(this, label, 12, TEXT2);
        top.addView(l, weight1());
        String right = remainingPct + "%" + (resetText != null && !resetText.isEmpty() ? (" · " + resetText) : "");
        TextView r = monoText(this, right, 11, TEXT);
        top.addView(r, wrap());
        col.addView(top, marginBottom(5));

        FrameLayout track = new FrameLayout(this);
        track.setBackground(rounded(this, CARD2, 4));
        int fillColor = remainingPct >= 50 ? (DARK ? 0xFF4DA3FF : 0xFF1A84FF)
                : (remainingPct >= 20 ? 0xFFF59E0B : ERR);
        View fill = new View(this);
        fill.setBackground(rounded(this, fillColor, 4));
        LinearLayout barHolder = row(this);
        float wFill = Math.max(0.02f, Math.min(1f, remainingPct / 100f));
        barHolder.addView(fill, new LinearLayout.LayoutParams(0, dp(this, 6), wFill));
        if (wFill < 1f) {
            barHolder.addView(new View(this), new LinearLayout.LayoutParams(0, dp(this, 6), 1f - wFill));
        }
        track.addView(barHolder, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, dp(this, 6)));
        col.addView(track, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(this, 6)));
        return col;
    }

    private LinearLayout buildModelsCard() {
        LinearLayout card = panelCard();
        card.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 14));

        card.addView(title(this, "最常用的模型", 15), marginBottom(10));

        if (snapshot.topModels.isEmpty()) {
            card.addView(text(this, "暂无模型调用记录", 13, MUTED), full());
            return card;
        }

        int limit = Math.min(6, snapshot.topModels.size());
        for (int i = 0; i < limit; i++) {
            TokenStats.ModelStat ms = snapshot.topModels.get(i);
            LinearLayout r = row(this);
            r.setPadding(0, dp(this, 7), 0, dp(this, 7));

            // Colorful rounded badge (inspired by Codex plugin list)
            View badge = new View(this);
            GradientDrawable gd = new GradientDrawable();
            gd.setShape(GradientDrawable.OVAL);
            gd.setColor(MODEL_COLORS[i % MODEL_COLORS.length]);
            badge.setBackground(gd);
            LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(dp(this, 10), dp(this, 10));
            bp.setMarginEnd(dp(this, 10));
            r.addView(badge, bp);

            LinearLayout mid = column(this);
            TextView name = text(this, ms.displayName, 13, TEXT);
            name.setTypeface(sans(this, 500));
            name.setSingleLine(true);
            name.setEllipsize(TextUtils.TruncateAt.END);
            mid.addView(name, wrap());

            long tok = includeCache ? ms.totalTokens : ms.nonCacheTokens;
            TextView sub = text(this, TokenStats.formatCount(tok) + " tokens", 11, MUTED);
            mid.addView(sub, wrap());
            r.addView(mid, weight1());

            TextView cnt = text(this, String.format(Locale.CHINA, "%,d 次调用", ms.calls), 13, TEXT2);
            r.addView(cnt, wrap());

            card.addView(r, full());
        }
        return card;
    }

    private LinearLayout buildDailyListCard() {
        LinearLayout card = panelCard();
        card.setPadding(dp(this, 18), dp(this, 16), dp(this, 18), dp(this, 14));

        LinearLayout hdr = row(this);
        hdr.addView(title(this, "每日明细", 15), weight1());
        hdr.addView(text(this, "近 " + Math.min(14, snapshot.byDay.size()) + " 个活跃日", 12, MUTED), wrap());
        card.addView(hdr, marginBottom(8));

        if (snapshot.byDay.isEmpty()) {
            card.addView(text(this, "暂无每日记录", 13, MUTED), full());
            return card;
        }

        List<LocalDate> dates = new ArrayList<>(snapshot.byDay.keySet());
        Collections.reverse(dates);
        int limit = Math.min(14, dates.size());
        for (int i = 0; i < limit; i++) {
            LocalDate d = dates.get(i);
            TokenStats.DayStat ds = snapshot.byDay.get(d);
            if (ds == null) continue;
            if (i > 0) {
                View div = new View(this);
                div.setBackgroundColor(LINE);
                card.addView(div, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 1));
            }
            LinearLayout r = row(this);
            r.setPadding(0, dp(this, 9), 0, dp(this, 9));

            LinearLayout left = column(this);
            String dayLabel = d.getMonthValue() + "月" + d.getDayOfMonth() + "日"
                    + (d.equals(snapshot.today) ? "  今天" : "");
            TextView dt = text(this, dayLabel, 13, TEXT);
            dt.setTypeface(sans(this, d.equals(snapshot.today) ? 600 : 500));
            left.addView(dt, wrap());

            String detail = "输入 " + TokenStats.formatCount(ds.input)
                    + " · 缓存 " + TokenStats.formatCount(ds.cacheRead)
                    + " · 输出 " + TokenStats.formatCount(ds.output)
                    + " · " + ds.calls + " 次";
            TextView sub = text(this, detail, 11, MUTED);
            sub.setPadding(0, dp(this, 2), 0, 0);
            left.addView(sub, wrap());
            r.addView(left, weight1());

            TextView tot = text(this, TokenStats.formatCount(ds.total(includeCache)), 14, TEXT);
            tot.setTypeface(sans(this, 600));
            tot.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
            r.addView(tot, wrap());

            card.addView(r, full());
        }
        return card;
    }

    private LinearLayout panelCard() {
        LinearLayout c = column(this);
        c.setBackground(outlined(this, CARD, 18, LINE, 1));
        c.setClipToOutline(true);
        return c;
    }

    private LinearLayout.LayoutParams marginBottom(int dpVal) {
        LinearLayout.LayoutParams lp = full();
        lp.bottomMargin = dp(this, dpVal);
        return lp;
    }
}
