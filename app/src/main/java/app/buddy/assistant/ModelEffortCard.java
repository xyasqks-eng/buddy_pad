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
 * and switching models (clean collapsed checkmark list), used by both Bubble and ChatActivity.
 * Supports both native agent efforts (Claude/Codex) and suffix-grouped variant models (Antigravity).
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

        this.showingModels = !hasSlider();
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

    private boolean hasSlider() {
        String[][] nativeEfforts = Models.efforts(ses);
        if (nativeEfforts != null && nativeEfforts.length > 1) return true;
        Models.VariantGroup vg = Models.variantGroupFor(ses);
        return vg != null && vg.levels.size() > 1;
    }

    private int dp(int v) {
        return Ui.dp(ctx, v);
    }

    private android.graphics.drawable.Drawable cardBg() {
        if (Prefs.prismEnabled(ctx)) {
            return PrismDrawables.card(ctx, dark ? 0xF5151822 : 0xF8FFFFFF, 20, false);
        }
        GradientDrawable d = new GradientDrawable();
        d.setColor(dark ? 0xFC242529 : 0xFDFFFFFF);
        d.setCornerRadius(dp(20));
        d.setStroke(dp(1), dark ? 0x2BFFFFFF : 0x1F000000);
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
        card.setElevation(dp(14));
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
        final String[][] nativeEfforts = Models.efforts(ses);
        final boolean useNative = nativeEfforts != null && nativeEfforts.length > 1;
        final Models.VariantGroup vg = useNative ? null : Models.variantGroupFor(ses);

        if (!useNative && (vg == null || vg.levels.size() <= 1)) {
            showingModels = true;
            buildModelList(root);
            return;
        }
        root.setPaddingRelative(dp(14), dp(12), dp(14), dp(14));

        // Normalize both modes into a single array: {actionValue, effortCode, effortLabel}
        final int count = useNative ? nativeEfforts.length : vg.levels.size();
        final String[][] steps = new String[count][3];
        int curIdx = 0;
        final int resetIdx;
        if (useNative) {
            resetIdx = 0;
            for (int i = 0; i < count; i++) {
                steps[i][0] = nativeEfforts[i][0];
                steps[i][1] = nativeEfforts[i][0];
                steps[i][2] = nativeEfforts[i][1];
                if (nativeEfforts[i][0].equals(ses.effort)) curIdx = i;
            }
        } else {
            resetIdx = vg.defaultIndex;
            curIdx = vg.currentIndex;
            for (int i = 0; i < count; i++) {
                String[] lv = vg.levels.get(i);
                steps[i][0] = lv[0]; // real variant model ID
                steps[i][1] = lv[1]; // effort code ("low", "medium", "high", "xhigh")
                steps[i][2] = lv[2]; // localized label
            }
        }

        final boolean ultraTier = isUltraEffort(steps[count - 1][1], count);

        // Clean centered header: Effort title + "Model ›" (tap to switch model)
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
        modelTv.setText((useNative ? Models.shownModel(ses) : vg.baseName) + "  ›");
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
        root.addView(center, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        final PillSlider slider = new PillSlider(ctx);
        slider.setForceDark(dark);
        final int[] current = {curIdx};

        final Runnable paintHeader = () -> {
            int idx = current[0];
            String code = steps[idx][1];
            boolean onUltra = ultraTier && idx == count - 1;
            String label = effortDisplayTitle(code, steps[idx][2], onUltra);
            levelTv.setText(label);
            levelTv.setTextColor(onUltra ? 0xFF9F6BFF : (code.isEmpty() ? textPrimary() : 0xFFE58A65));
        };
        paintHeader.run();

        final java.util.function.IntConsumer applyIndex = idx -> {
            current[0] = idx;
            if (useNative) {
                hub.setEffort(ses, steps[idx][0]);
            } else {
                if (!steps[idx][0].equals(ses.model)) hub.setModel(ses, steps[idx][0]);
            }
            paintHeader.run();
            if (host != null) host.onStateChanged();
        };

        slider.setup(count, curIdx, ultraTier, (idx, ultra) -> applyIndex.accept(idx));

        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, dp(42));
        slp.topMargin = dp(12);
        root.addView(slider, slp);

        if (showExtras && ses.parent.isEmpty() && !ses.sideChat) {
            View row = makeDefaultRow();
            LinearLayout.LayoutParams rlp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            rlp.topMargin = dp(8);
            root.addView(row, rlp);
        }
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

        if (hasSlider()) {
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

        java.util.List<String[]> options = Models.collapsedOptions(ses.backend, true);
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
            if (!o[0].isEmpty() && !addedOwnGroupHeader) {
                TextView sl = groupLabel(ctx.getString(R.string.picker_recommended_models));
                list.addView(sl);
                heading = sl;
                addedOwnGroupHeader = true;
            }
            boolean on = Models.optionSelected(ses, o);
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
                String targetId;
                if (o.length > 2 && "__variant__".equals(o[2])) {
                    String prefer = Models.currentEffortCode(ses);
                    targetId = Models.pickVariantId(ses.backend, o[1], prefer, o[0]);
                } else {
                    targetId = o[0];
                }
                if (!targetId.equals(ses.model)) hub.setModel(ses, targetId);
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

        if (ses.parent.isEmpty() && !ses.sideChat) {
            View sep = new View(ctx);
            sep.setBackgroundColor(dark ? 0x1FFFFFFF : Ui.OUTLINE);
            LinearLayout.LayoutParams sp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
            sp.setMargins(dp(12), dp(8), dp(12), dp(4));
            list.addView(sep, sp);
            list.addView(makeDefaultRow(), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    private boolean isCurrentDefault() {
        if (!ses.backend.equals(Prefs.backend(ctx))) return false;
        String curModel = ses.model.isEmpty() ? Prefs.agentDefault(ctx, ses.backend) : ses.model;
        if (!curModel.equals(Prefs.agentDefault(ctx, ses.backend))) return false;
        return ses.effort.equals(Prefs.agentDefaultEffort(ctx, ses.backend));
    }

    private View makeDefaultRow() {
        boolean isDef = isCurrentDefault();
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(12), dp(8), dp(12), dp(6));
        if (!isDef) row.setBackgroundResource(Ui.ripple(ctx, false));

        ImageView ic = Ui.icon(ctx, isDef ? R.drawable.ms_check : R.drawable.ms_star,
                isDef ? textMuted() : (dark ? 0xFFE58A65 : Ui.ACCENT_TEXT), 16);
        LinearLayout.LayoutParams ip = new LinearLayout.LayoutParams(dp(16), dp(16));
        ip.setMarginEnd(dp(8));
        row.addView(ic, ip);

        TextView tv = new TextView(ctx);
        tv.setText(ctx.getString(isDef ? R.string.picker_is_default : R.string.picker_set_default));
        tv.setTextColor(isDef ? textMuted() : (dark ? 0xFFE58A65 : Ui.ACCENT_TEXT));
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f);
        tv.setTypeface(Ui.sans(ctx, isDef ? 400 : 600));
        row.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        if (!isDef) {
            row.setOnClickListener(v -> {
                Prefs.setBackend(ctx, ses.backend);
                String saveModel = ses.model.isEmpty() ? Prefs.agentDefault(ctx, ses.backend) : ses.model;
                Prefs.setAgentDefault(ctx, ses.backend, saveModel);
                Prefs.setAgentDefaultEffort(ctx, ses.backend, ses.effort);
                hub.changed();
                Toast.makeText(ctx, ctx.getString(R.string.picker_default_saved,
                        Account.nameOf(ses.backend), Models.shownModel(ses)), Toast.LENGTH_SHORT).show();
                render();
            });
        }
        return row;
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
        return "max".equals(c) || "xhigh".equals(c) || "ultra".equals(c);
    }

    private static String effortDisplayTitle(String code, String fallbackLabel, boolean ultra) {
        if (ultra && ("xhigh".equalsIgnoreCase(code) || "max".equalsIgnoreCase(code) || "ultra".equalsIgnoreCase(code))) {
            return "Ultra";
        }
        return fallbackLabel;
    }
}
