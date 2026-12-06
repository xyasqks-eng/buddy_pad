package app.buddy.assistant;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.content.Intent;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * In-app live quota badge and bottom-sheet panel shared by MainActivity and ChatActivity,
 * matching the floating bubble's Antigravity / Codex / Claude quota dashboard.
 */
final class QuotaSheet {
    private static final String[] AGENTS = {"agy", "codex", "claude"};

    private QuotaSheet() {
    }

    static String badgeText(Context c, String preferredBackend) {
        if (Usage.reports(preferredBackend)) {
            String b = Usage.padBadge(c, preferredBackend);
            if (b != null) return b;
        }
        for (String a : AGENTS) {
            String b = Usage.padBadge(c, a);
            if (b != null) return b;
        }
        if (Usage.reports(preferredBackend)) return c.getString(R.string.quota_badge_fallback);
        for (String a : AGENTS) {
            if (SetupState.signedIn(c, a)) return c.getString(R.string.quota_badge_fallback);
        }
        return null;
    }

    static TextView makeBadge(Activity act) {
        TextView tv = Ui.single(Ui.monoText(act, "", 11, Ui.TEXT));
        tv.setBackground(Ui.outlined(act, Ui.CARD2, 12, Ui.OUTLINE, 1));
        tv.setPaddingRelative(Ui.dp(act, 9), Ui.dp(act, 4), Ui.dp(act, 9), Ui.dp(act, 4));
        tv.setFocusable(true);
        tv.setClickable(true);
        return tv;
    }

    static void show(final Activity act, String initialAgent, final Runnable onUpdated) {
        if (act == null || act.isFinishing() || act.isDestroyed()) return;

        final List<String> qAgents = new ArrayList<>();
        for (String a : AGENTS) {
            if (SetupState.signedIn(act, a) || !Usage.bars(act, a).isEmpty()) qAgents.add(a);
        }
        if (qAgents.isEmpty()) qAgents.add("agy");

        String start = Usage.reports(initialAgent)
                && (SetupState.signedIn(act, initialAgent) || !Usage.bars(act, initialAgent).isEmpty())
                ? initialAgent : qAgents.get(0);
        final String[] activeAgent = {start};
        final Set<String> autoRequested = new HashSet<>();

        LinearLayout sheetRoot = Ui.column(act);
        ScrollView scroll = new ScrollView(act);
        scroll.setVerticalScrollBarEnabled(false);
        final LinearLayout body = Ui.column(act);
        scroll.addView(body, Ui.full());
        sheetRoot.addView(scroll, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final Dialog[] dlg = new Dialog[1];
        final Runnable[] render = new Runnable[1];

        final Runnable triggerRefresh = () -> {
            String agent = activeAgent[0];
            if ("agy".equals(agent)) {
                Usage.refreshAgyAsync(act, () -> {
                    if (onUpdated != null) onUpdated.run();
                    if (!act.isFinishing() && !act.isDestroyed() && dlg[0] != null && dlg[0].isShowing()) {
                        render[0].run();
                    }
                });
            } else {
                new Thread(() -> {
                    TokenStats.loadAll(act);
                    act.runOnUiThread(() -> {
                        if (onUpdated != null) onUpdated.run();
                        if (!act.isFinishing() && !act.isDestroyed() && dlg[0] != null && dlg[0].isShowing()) {
                            render[0].run();
                        }
                    });
                }, "quota-sheet-sync").start();
            }
        };

        render[0] = () -> {
            body.removeAllViews();
            final String curAgent = activeAgent[0];
            boolean loading = "agy".equals(curAgent) && Usage.isAgyRefreshing();
            boolean prismOn = Prefs.prismEnabled(act);

            LinearLayout headerRow = Ui.row(act);
            headerRow.setGravity(Gravity.CENTER_VERTICAL);
            if (prismOn) {
                PrismVialView heroVial = new PrismVialView(act, true);
                heroVial.setPercent(Usage.tightestRemaining(act, curAgent));
                heroVial.setStreaming(loading);
                LinearLayout.LayoutParams vlp = Ui.wrap();
                vlp.setMarginEnd(Ui.dp(act, 12));
                headerRow.addView(heroVial, vlp);
            }
            LinearLayout titleCol = Ui.column(act);
            titleCol.addView(Ui.title(act, act.getString(R.string.quota_sheet_title), 18));
            TextView sub = Ui.text(act, act.getString(loading ? R.string.quota_sheet_syncing : R.string.quota_sheet_sub),
                    12, Ui.MUTED);
            titleCol.addView(sub);
            headerRow.addView(titleCol, Ui.weight1());

            final TextView refreshBtn = Ui.single(Ui.text(act,
                    act.getString(loading ? R.string.quota_refreshing_btn : R.string.quota_refresh_btn),
                    12, Ui.ACCENT_TEXT));
            refreshBtn.setBackground(Ui.outlined(act, Ui.CARD2, 12, Ui.OUTLINE, 1));
            refreshBtn.setPaddingRelative(Ui.dp(act, 10), Ui.dp(act, 5), Ui.dp(act, 10), Ui.dp(act, 5));
            refreshBtn.setOnClickListener(v -> {
                refreshBtn.setText(R.string.quota_refreshing_btn);
                triggerRefresh.run();
            });
            LinearLayout.LayoutParams rbp = Ui.wrap();
            rbp.setMarginEnd(Ui.dp(act, 6));
            headerRow.addView(refreshBtn, rbp);

            TextView statsBtn = Ui.single(Ui.text(act, act.getString(R.string.quota_open_stats_btn), 12, Ui.TEXT));
            statsBtn.setBackground(Ui.outlined(act, Ui.CARD, 12, Ui.OUTLINE, 1));
            statsBtn.setPaddingRelative(Ui.dp(act, 10), Ui.dp(act, 5), Ui.dp(act, 10), Ui.dp(act, 5));
            statsBtn.setOnClickListener(v -> {
                if (dlg[0] != null) dlg[0].dismiss();
                act.startActivity(new Intent(act, TokenUsageActivity.class));
            });
            headerRow.addView(statsBtn, Ui.wrap());
            body.addView(headerRow, Ui.full());

            if (qAgents.size() > 1) {
                LinearLayout tabRow = Ui.row(act);
                LinearLayout.LayoutParams trp = Ui.full();
                trp.topMargin = Ui.dp(act, 12);
                for (final String qa : qAgents) {
                    boolean active = qa.equals(curAgent);
                    TextView pill = Ui.single(Ui.text(act, Account.nameOf(qa), 12, active ? Ui.ACCENT_TEXT : Ui.MUTED));
                    pill.setTypeface(Ui.sans(act, active ? 600 : 400));
                    pill.setPaddingRelative(Ui.dp(act, 11), Ui.dp(act, 5), Ui.dp(act, 11), Ui.dp(act, 5));
                    pill.setBackground(Ui.outlined(act, active ? Ui.ACCENT_SOFT : Ui.CARD, 14,
                            active ? Ui.ACCENT : Ui.OUTLINE, 1));
                    pill.setOnClickListener(v -> {
                        activeAgent[0] = qa;
                        render[0].run();
                    });
                    LinearLayout.LayoutParams qlp = Ui.wrap();
                    qlp.setMarginEnd(Ui.dp(act, 6));
                    tabRow.addView(pill, qlp);
                }
                body.addView(tabRow, trp);
            }

            List<String[]> rows = Usage.bars(act, curAgent);
            if (rows.isEmpty() && !autoRequested.contains(curAgent)) {
                autoRequested.add(curAgent);
                if (!("agy".equals(curAgent) && Usage.isAgyRefreshing())) {
                    triggerRefresh.run();
                }
            }

            if (rows.isEmpty()) {
                String msg = "agy".equals(curAgent)
                        ? act.getString(loading ? R.string.quota_empty_agy_loading : R.string.quota_empty_agy)
                        : act.getString(R.string.quota_empty_other, Account.nameOf(curAgent));
                TextView empty = Ui.text(act, msg, 13, Ui.MUTED);
                empty.setPaddingRelative(Ui.dp(act, 4), Ui.dp(act, 18), Ui.dp(act, 4), Ui.dp(act, 10));
                body.addView(empty, Ui.full());
                return;
            }

            String lastGroup = null;
            LinearLayout card = null;
            for (String[] row : rows) {
                String grp = row[0], label = row[1], reset = row[3];
                int pct = 0;
                try {
                    pct = Integer.parseInt(row[2]);
                } catch (Exception ignored) {
                }
                if (!grp.equals(lastGroup)) {
                    lastGroup = grp;
                    card = Ui.column(act);
                    card.setBackground(prismOn
                            ? PrismDrawables.card(act, Ui.CARD, 16, false)
                            : Ui.outlined(act, Ui.CARD, 16, Ui.OUTLINE, 1));
                    card.setPaddingRelative(Ui.dp(act, 14), Ui.dp(act, 12), Ui.dp(act, 14), Ui.dp(act, 6));
                    TextView gh = Ui.title(act, grp, 13);
                    gh.setTextColor(Ui.MUTED);
                    gh.setPaddingRelative(0, 0, 0, Ui.dp(act, 8));
                    card.addView(gh, Ui.full());
                    LinearLayout.LayoutParams clp = Ui.full();
                    clp.topMargin = Ui.dp(act, 10);
                    body.addView(card, clp);
                }

                LinearLayout meta = Ui.row(act);
                meta.setGravity(Gravity.CENTER_VERTICAL);
                TextView ltv = Ui.text(act, label, 13, Ui.TEXT);
                TextView rtv = Ui.monoText(act, pct + "%" + (reset.isEmpty() ? "" : " · " + reset), 11, Ui.MUTED);
                meta.addView(ltv, Ui.weight1());
                meta.addView(rtv, Ui.wrap());
                card.addView(meta, Ui.full());

                FrameLayout track = new FrameLayout(act);
                track.setBackground(Ui.rounded(act, Ui.CARD2, 5));
                int barColor = pct >= 50 ? 0xFF34C759 : (pct >= 20 ? 0xFFFF9F0A : 0xFFFF453A);
                int clamped = Math.max(0, Math.min(100, pct));
                View fill = new View(act);
                fill.setBackground(Ui.rounded(act, barColor, 5));
                LinearLayout barRow = Ui.row(act);
                int bh = Ui.dp(act, 8);
                if (clamped > 0) {
                    barRow.addView(fill, new LinearLayout.LayoutParams(0, bh, clamped));
                    if (prismOn && !"off".equals(Prefs.prismMotion(act))) {
                        fill.setPivotX(0f);
                        fill.setScaleX(0.05f);
                        PrismMotion.SolvedSpring s = PrismMotion.solve(PrismMotion.GENTLE);
                        fill.animate().scaleX(1f).setDuration(s.durationMs).setInterpolator(s.interpolator).start();
                    }
                }
                if (clamped < 100) barRow.addView(new View(act), new LinearLayout.LayoutParams(0, bh, 100 - clamped));
                track.addView(barRow, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, bh));
                LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, bh);
                tlp.topMargin = Ui.dp(act, 5);
                tlp.bottomMargin = Ui.dp(act, 10);
                card.addView(track, tlp);
            }
        };

        render[0].run();
        dlg[0] = Ui.bottomSheet(act, sheetRoot);
        dlg[0].show();
    }
}
