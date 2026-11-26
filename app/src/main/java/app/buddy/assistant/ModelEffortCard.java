package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Shared two-stage floating card for selecting reasoning effort (PillSlider with Ultra starry tier)
 * and switching models (clean checkmark list), used by both Bubble and ChatActivity.
 */
final class ModelEffortCard extends FrameLayout {
    interface Host {
        void onStateChanged();
        void onDismiss();
    }

    private final Context ctx;
    private final ChatHub hub;
    private final Sessions.Session ses;
    private final Host host;
    private final boolean showExtras;
    private final boolean dark;
    private final int maxListHeightPx;

    private boolean showingModels;
    private LinearLayout card;

    ModelEffortCard(Context ctx, ChatHub hub, Sessions.Session ses, boolean showExtras, boolean forceDark, int maxListHeightPx, Host host) {
        super(ctx);
        this.ctx = ctx;
        this.hub = hub;
        this.ses = ses;
        this.showExtras = showExtras;
        this.dark = forceDark || Ui.DARK;
        this.maxListHeightPx = maxListHeightPx;
        this.host = host;

        String[][] efforts = Models.efforts(ses);
        this.showingModels = (efforts == null || efforts.length <= 1);
        setClipChildren(false);
        setClipToPadding(false);
        render();
        Models.refresh(ctx, () -> post(() -> {
            if (isAttachedToWindow()) render();
        }));
    }

    boolean isShowingEffort() {
        return !showingModels;
    }

    private int dp(int v) {
        return Ui.dp(ctx, v);
    }

    private GradientDrawable cardBg() {
        GradientDrawable d = new GradientDrawable();
        d.setColor(dark ? 0xF526272B : 0xFCFFFFFF);
        d.setCornerRadius(dp(20));
        d.setStroke(dp(1), dark ? 0x26FFFFFF : 0x1F000000);
        return d;
    }

    private int textPrimary() {
        return dark ? 0xFFF3F4F6 : Ui.TEXT;
    }

    private int textMuted() {
        return dark ? 0xFF9EA2AE : Ui.MUTED;
    }

    private void render() {
        removeAllViews();
        card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(cardBg());
        card.setElevation(dp(12));
        card.setClickable(true); // swallow touches so scrim behind doesn't dismiss

        if (showingModels) {
            buildModelList(card);
        } else {
            buildEffortCard(card);
        }
        addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        if (host != null) host.onStateChanged();
    }

    private void buildEffortCard(LinearLayout root) {
        final String[][] efforts = Models.efforts(ses);
        if (efforts == null || efforts.length <= 1) {
            showingModels = true;
            buildModelList(root);
            return;
        }
        root.setPaddingRelative(dp(14), dp(12), dp(14), dp(14));

        int curIdx = 0;
        for (int i = 0; i < efforts.length; i++) {
            if (efforts[i][0].equals(ses.effort)) {
                curIdx = i;
                break;
            }
        }
        final boolean ultraTier = isUltraEffort(efforts[efforts.length - 1][0], efforts.length);

        // Top row: [⚡]   [Effort Title / Model >]   [↻]
        LinearLayout top = new LinearLayout(ctx);
        top.setOrientation(LinearLayout.HORIZONTAL);
        top.setGravity(Gravity.CENTER_VERTICAL);

        ImageButton bolt = iconAction(R.drawable.ms_bolt, ctx.getString(R.string.effort_quick_low));
        top.addView(bolt, new LinearLayout.LayoutParams(dp(34), dp(34)));

        LinearLayout center = new LinearLayout(ctx);
        center.setOrientation(LinearLayout.VERTICAL);
        center.setGravity(Gravity.CENTER_HORIZONTAL);
        center.setPaddingRelative(dp(8), dp(2), dp(8), dp(2));
        center.setBackgroundResource(Ui.ripple(ctx, false));

        final TextView levelTv = new TextView(ctx);
        levelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        levelTv.setTypeface(Ui.sans(ctx, 700));
        levelTv.setGravity(Gravity.CENTER);
        levelTv.setSingleLine(true);

        final TextView modelTv = new TextView(ctx);
        modelTv.setText(Models.shownModel(ses) + "  ›");
        modelTv.setTextColor(textMuted());
        modelTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        modelTv.setTypeface(Ui.sans(ctx, 500));
        modelTv.setGravity(Gravity.CENTER);
        modelTv.setSingleLine(true);
        modelTv.setEllipsize(TextUtils.TruncateAt.END);
        modelTv.setPaddingRelative(0, dp(2), 0, 0);

        center.addView(levelTv);
        center.addView(modelTv);
        center.setOnClickListener(v -> {
            showingModels = true;
            render();
        });
        top.addView(center, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        ImageButton reset = iconAction(R.drawable.ms_restart_alt, ctx.getString(R.string.effort_reset));
        top.addView(reset, new LinearLayout.LayoutParams(dp(34), dp(34)));

        root.addView(top, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final PillSlider slider = new PillSlider(ctx);
        slider.setForceDark(dark);
        final Runnable[] paintHeader = new Runnable[1];
        final int[] current = {curIdx};
        paintHeader[0] = () -> {
            int idx = current[0];
            String code = efforts[idx][0];
            String label = effortDisplayTitle(code, efforts[idx][1], ultraTier && idx == efforts.length - 1);
            boolean onUltra = ultraTier && idx == efforts.length - 1;
            levelTv.setText(label);
            levelTv.setTextColor(onUltra ? 0xFF9F6BFF : (idx == 0 ? textPrimary() : 0xFFE58A65));
            bolt.setImageTintList(ColorStateList.valueOf(onUltra ? 0xFF9F6BFF : textMuted()));
        };
        paintHeader[0].run();

        slider.setup(efforts.length, curIdx, ultraTier, (idx, ultra) -> {
            current[0] = idx;
            hub.setEffort(ses, efforts[idx][0]);
            paintHeader[0].run();
            if (host != null) host.onStateChanged();
        });

        bolt.setOnClickListener(v -> {
            // Quick-toggle between lowest non-auto effort (index 1) and highest effort
            int target = current[0] == efforts.length - 1 ? Math.min(1, efforts.length - 1) : efforts.length - 1;
            current[0] = target;
            slider.setIndex(target);
            hub.setEffort(ses, efforts[target][0]);
            paintHeader[0].run();
            if (host != null) host.onStateChanged();
        });

        reset.setOnClickListener(v -> {
            current[0] = 0;
            slider.setIndex(0);
            hub.setEffort(ses, efforts[0][0]);
            paintHeader[0].run();
            if (host != null) host.onStateChanged();
        });

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        slp.topMargin = dp(12);
        root.addView(slider, slp);
    }

    private void buildModelList(LinearLayout root) {
        root.setPaddingRelative(dp(6), dp(10), dp(6), dp(8));

        // Top bar: "选择模型" + optional "‹ 推理强度" back action
        LinearLayout headerRow = new LinearLayout(ctx);
        headerRow.setOrientation(LinearLayout.HORIZONTAL);
        headerRow.setGravity(Gravity.CENTER_VERTICAL);
        headerRow.setPaddingRelative(dp(12), dp(2), dp(10), dp(6));

        TextView head = new TextView(ctx);
        head.setText(ctx.getString(R.string.picker_select_model));
        head.setTextColor(textMuted());
        head.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        head.setTypeface(Ui.sans(ctx, 500));
        headerRow.addView(head, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        String[][] efforts = Models.efforts(ses);
        if (efforts != null && efforts.length > 1) {
            TextView backBtn = new TextView(ctx);
            backBtn.setText("‹ " + ctx.getString(R.string.chat_effort));
            backBtn.setTextColor(dark ? 0xFFE58A65 : Ui.ACCENT_TEXT);
            backBtn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            backBtn.setTypeface(Ui.sans(ctx, 600));
            backBtn.setPaddingRelative(dp(8), dp(4), dp(6), dp(4));
            backBtn.setBackgroundResource(Ui.ripple(ctx, false));
            backBtn.setOnClickListener(v -> {
                showingModels = false;
                render();
            });
            headerRow.addView(backBtn);
        }
        root.addView(headerRow, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        java.util.List<String[]> options = Models.options(ses.backend, true);
        java.util.List<Object[]> found = new java.util.ArrayList<>();
        if (options.size() > Ui.SEARCH_FROM) {
            EditText search = Ui.listFilter(ctx, ctx.getString(R.string.chat_model_search), found);
            LinearLayout.LayoutParams qp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            qp.setMargins(dp(8), dp(2), dp(8), dp(6));
            root.addView(search, qp);
        }

        ScrollView sv = new ScrollView(ctx) {
            @Override
            protected void onMeasure(int wSpec, int hSpec) {
                super.onMeasure(wSpec, MeasureSpec.makeMeasureSpec(maxListHeightPx, MeasureSpec.AT_MOST));
            }
        };
        sv.setVerticalScrollBarEnabled(true);
        sv.setScrollbarFadingEnabled(false);

        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPaddingRelative(0, 0, dp(2), dp(4));

        boolean known = false;
        boolean addedOwnGroupHeader = false;
        View heading = null;

        for (final String[] o : options) {
            if (o[0] == null) {
                TextView sl = groupLabel(o[1]);
                list.addView(sl);
                heading = sl;
                addedOwnGroupHeader = true;
                continue;
            }
            // Insert "推荐模型集" right after Default before the agent's own models, matching reference layout
            if (!o[0].isEmpty() && !addedOwnGroupHeader) {
                TextView sl = groupLabel(ctx.getString(R.string.picker_recommended_models));
                list.addView(sl);
                heading = sl;
                addedOwnGroupHeader = true;
            }
            boolean on = o[0].equals(ses.model);
            known |= on;

            LinearLayout row = new LinearLayout(ctx);
            row.setOrientation(LinearLayout.HORIZONTAL);
            row.setGravity(Gravity.CENTER_VERTICAL);
            row.setPaddingRelative(dp(12), dp(10), dp(12), dp(10));
            if (on) {
                GradientDrawable selBg = new GradientDrawable();
                selBg.setColor(dark ? 0x18FFFFFF : 0x10000000);
                selBg.setCornerRadius(dp(12));
                row.setBackground(selBg);
            } else {
                row.setBackgroundResource(Ui.ripple(ctx, false));
            }

            LinearLayout col = new LinearLayout(ctx);
            col.setOrientation(LinearLayout.VERTICAL);

            TextView nameTv = new TextView(ctx);
            nameTv.setText(o[1]);
            nameTv.setTextColor(on ? (dark ? Color.WHITE : Ui.TEXT) : textPrimary());
            nameTv.setTextSize(TypedValue.COMPLEX_UNIT_SP, o[0].isEmpty() ? 15 : 14.5f);
            nameTv.setTypeface(Ui.sans(ctx, (o[0].isEmpty() || on) ? 600 : 400));
            nameTv.setSingleLine(true);
            nameTv.setEllipsize(TextUtils.TruncateAt.END);
            col.addView(nameTv);

            if (o[0].isEmpty()) {
                String hint = Models.defaultHint(ses);
                if (hint != null && !hint.isEmpty()) {
                    TextView sub = new TextView(ctx);
                    sub.setText(hint);
                    sub.setTextColor(textMuted());
                    sub.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
                    sub.setSingleLine(true);
                    sub.setEllipsize(TextUtils.TruncateAt.END);
                    col.addView(sub);
                }
            }
            row.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            if (on) {
                ImageView chk = Ui.icon(ctx, R.drawable.ms_check, dark ? Color.WHITE : Ui.ACCENT, 18);
                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(18), dp(18));
                cp.setMarginStart(dp(8));
                row.addView(chk, cp);
            }

            row.setOnClickListener(v -> {
                if (!o[0].equals(ses.model)) hub.setModel(ses, o[0]);
                if (host != null) {
                    host.onStateChanged();
                    host.onDismiss();
                }
            });
            list.addView(row, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            found.add(new Object[]{row, Ui.modelKey(o), heading});
        }

        if (showExtras) {
            appendExtras(list, known);
        }

        sv.addView(list);
        root.addView(sv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void appendExtras(LinearLayout list, boolean known) {
        int ctxPct = Models.contextPercent(ses);
        if (ctxPct >= 0) {
            View sep = new View(ctx);
            sep.setBackgroundColor(dark ? 0x1FFFFFFF : Ui.OUTLINE);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
            sp.setMargins(dp(12), dp(8), dp(12), dp(8));
            list.addView(sep, sp);

            LinearLayout ctxRow = new LinearLayout(ctx);
            ctxRow.setOrientation(LinearLayout.HORIZONTAL);
            ctxRow.setGravity(Gravity.CENTER_VERTICAL);
            ctxRow.setPaddingRelative(dp(12), dp(4), dp(12), dp(4));

            TextView cu = new TextView(ctx);
            cu.setText(ctx.getString(R.string.chat_context_used,
                    Models.tokens(ses.ctxUsed), Models.tokens(ses.ctxWindow), ctxPct));
            cu.setTextColor(textMuted());
            cu.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
            ctxRow.addView(cu, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

            if ("claude".equals(ses.backend) && !ses.running) {
                TextView compact = new TextView(ctx);
                compact.setText(ctx.getString(R.string.chat_context_compact));
                compact.setTextColor(dark ? 0xFFE58A65 : Ui.ACCENT_TEXT);
                compact.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                compact.setTypeface(Ui.sans(ctx, 600));
                compact.setPaddingRelative(dp(8), dp(4), dp(4), dp(4));
                compact.setOnClickListener(v -> {
                    if (host != null) host.onDismiss();
                    String err = hub.send(ses, "/compact");
                    if (err != null) Toast.makeText(ctx, err, Toast.LENGTH_LONG).show();
                });
                ctxRow.addView(compact);
            }
            list.addView(ctxRow, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        // Custom model ID row (kept compact at the bottom)
        LinearLayout other = new LinearLayout(ctx);
        other.setOrientation(LinearLayout.HORIZONTAL);
        other.setGravity(Gravity.CENTER_VERTICAL);
        other.setPaddingRelative(dp(10), dp(8), dp(10), dp(4));

        final EditText et = new EditText(ctx);
        et.setHint(ctx.getString(R.string.chat_model_other_hint, Models.example(ses.backend)));
        et.setHintTextColor(textMuted());
        et.setTextColor(textPrimary());
        et.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        et.setTypeface(Ui.mono(ctx, 400));
        et.setSingleLine(true);
        if (!known) et.setText(ses.model);
        et.setPaddingRelative(dp(10), dp(7), dp(10), dp(7));
        GradientDrawable etBg = new GradientDrawable();
        etBg.setColor(dark ? 0xFF1D1E22 : Ui.BG);
        etBg.setCornerRadius(dp(10));
        etBg.setStroke(dp(1), dark ? 0x24FFFFFF : Ui.OUTLINE);
        et.setBackground(etBg);
        other.addView(et, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        Button use = Ui.button(ctx, ctx.getString(R.string.chat_model_use), true);
        use.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        use.setPaddingRelative(dp(12), 0, dp(12), 0);
        use.setMinWidth(0);
        use.setMinimumWidth(0);
        LinearLayout.LayoutParams up = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        up.setMarginStart(dp(6));
        use.setOnClickListener(v -> {
            hub.setModel(ses, et.getText().toString().trim());
            if (host != null) {
                host.onStateChanged();
                host.onDismiss();
            }
        });
        other.addView(use, up);
        list.addView(other, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private TextView groupLabel(String label) {
        TextView sl = new TextView(ctx);
        sl.setText(label);
        sl.setTextColor(textMuted());
        sl.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        sl.setTypeface(Ui.sans(ctx, 500));
        sl.setPaddingRelative(dp(12), dp(8), dp(12), dp(4));
        return sl;
    }

    private ImageButton iconAction(int drawableRes, String desc) {
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(drawableRes);
        b.setImageTintList(ColorStateList.valueOf(textMuted()));
        b.setBackgroundResource(Ui.ripple(ctx, true));
        b.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        b.setPaddingRelative(dp(6), dp(6), dp(6), dp(6));
        b.setContentDescription(desc);
        b.setFocusable(false);
        return b;
    }

    private static boolean isUltraEffort(String lastCode, int count) {
        if (count < 2 || lastCode == null) return false;
        String c = lastCode.toLowerCase(java.util.Locale.ROOT);
        return "max".equals(c) || "xhigh".equals(c) || "ultra".equals(c) || count >= 4;
    }

    private static String effortDisplayTitle(String code, String fallbackLabel, boolean ultra) {
        if (ultra && ("xhigh".equalsIgnoreCase(code) || "max".equalsIgnoreCase(code) || "ultra".equalsIgnoreCase(code))) {
            return "Ultra";
        }
        return fallbackLabel;
    }
}
