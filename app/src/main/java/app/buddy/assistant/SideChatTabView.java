package app.buddy.assistant;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;

import static app.buddy.assistant.Ui.*;

/**
 * Ephemeral side chat inside the right workspace panel:
 * lets the user ask follow-up questions grounded in the main chat (and open document)
 * without polluting the main conversation context.
 */
final class SideChatTabView extends LinearLayout implements ChatHub.Listener {
    interface Host {
        Sessions.Session mainSession();
        String activeDocumentContext();
        void onQuoteToMain(String text);
        void onTitleChanged(String title);
        void onOpenCodeDialog(String code, String lang);
    }

    private final Context ctx;
    private final ChatHub hub;
    private final Host host;
    private final Sessions.Session sideSes;
    private final ScrollView scroll;
    private final LinearLayout messages;
    private final LinearLayout emptyView;
    private final LinearLayout runningStrip;
    private final TextView runningText;
    private final LinearLayout focusBanner;
    private final TextView focusText;
    private final EditText input;
    private final ImageButton sendBtn;

    private String focusSnippet = "";
    private int renderedCount = -1;
    private boolean destroyed;

    SideChatTabView(Context ctx, ChatHub hub, Host host, String initialFocus) {
        super(ctx);
        this.ctx = ctx;
        this.hub = hub;
        this.host = host;
        this.sideSes = hub.createSideChat(host.mainSession());
        if (initialFocus != null) this.focusSnippet = initialFocus.trim();

        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        // Running strip
        runningStrip = row(ctx);
        runningStrip.setGravity(Gravity.CENTER_VERTICAL);
        runningStrip.setPaddingRelative(dp(ctx, 12), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6));
        runningStrip.setBackground(rounded(ctx, CARD, 12));
        runningStrip.addView(spinner(ctx, 14));
        runningText = single(monoText(ctx, "", 12, ACCENT_TEXT));
        runningText.setPaddingRelative(dp(ctx, 8), 0, dp(ctx, 8), 0);
        runningStrip.addView(runningText, weight1());
        TextView stopPill = text(ctx, ctx.getString(R.string.chat_stop), 12, ERR);
        stopPill.setTypeface(sans(ctx, 600));
        stopPill.setPaddingRelative(dp(ctx, 10), dp(ctx, 4), dp(ctx, 10), dp(ctx, 4));
        stopPill.setBackground(rounded(ctx, ERR_SOFT, 10));
        stopPill.setOnClickListener(v -> hub.stop(sideSes));
        runningStrip.addView(stopPill);
        runningStrip.setVisibility(GONE);
        LayoutParams rlp = full();
        rlp.setMargins(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), 0);
        addView(runningStrip, rlp);

        // Messages area + centered empty state
        FrameLayout body = new FrameLayout(ctx);
        scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        messages = column(ctx);
        messages.setPaddingRelative(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12));
        scroll.addView(messages);
        body.addView(scroll, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        emptyView = column(ctx);
        emptyView.setGravity(Gravity.CENTER);
        emptyView.setPaddingRelative(dp(ctx, 24), dp(ctx, 24), dp(ctx, 24), dp(ctx, 24));

        FrameLayout badge = new FrameLayout(ctx);
        GradientDrawable badgeBg = new GradientDrawable();
        badgeBg.setShape(GradientDrawable.OVAL);
        badgeBg.setColor(CARD2);
        badgeBg.setStroke(dp(ctx, 1), OUTLINE);
        badge.setBackground(badgeBg);
        badge.addView(icon(ctx, R.drawable.ms_chat_bubble, ACCENT_TEXT, 20),
                new FrameLayout.LayoutParams(dp(ctx, 20), dp(ctx, 20), Gravity.CENTER));
        emptyView.addView(badge, new LayoutParams(dp(ctx, 44), dp(ctx, 44)));

        TextView emptyTitle = title(ctx, ctx.getString(R.string.workspace_side_chat), 16);
        emptyTitle.setPaddingRelative(0, dp(ctx, 12), 0, dp(ctx, 4));
        emptyView.addView(emptyTitle);

        TextView emptyHint = text(ctx, ctx.getString(R.string.workspace_side_chat_hint), 13, MUTED);
        emptyHint.setGravity(Gravity.CENTER);
        emptyHint.setLineSpacing(0, 1.25f);
        emptyView.addView(emptyHint);

        LinearLayout chips = row(ctx);
        chips.setGravity(Gravity.CENTER);
        chips.setPaddingRelative(0, dp(ctx, 14), 0, 0);
        chips.addView(quickChip(ctx.getString(R.string.workspace_side_prompt_explain)));
        View gap = new View(ctx);
        chips.addView(gap, new LayoutParams(dp(ctx, 8), 1));
        chips.addView(quickChip(ctx.getString(R.string.workspace_side_prompt_summary)));
        emptyView.addView(chips, wrap());

        body.addView(emptyView, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        addView(body, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));

        // Optional focused reply banner
        focusBanner = row(ctx);
        focusBanner.setGravity(Gravity.CENTER_VERTICAL);
        focusBanner.setBackground(outlined(ctx, CARD, 12, OUTLINE, 1));
        focusBanner.setPaddingRelative(dp(ctx, 10), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        focusBanner.addView(icon(ctx, R.drawable.ms_format_quote, ACCENT_TEXT, 15));
        focusText = single(text(ctx, "", 12, TEXT2));
        focusText.setPaddingRelative(dp(ctx, 8), 0, dp(ctx, 6), 0);
        focusBanner.addView(focusText, weight1());
        ImageButton clearFocus = iconButton(ctx, R.drawable.ms_close, ctx.getString(android.R.string.cancel), MUTED);
        clearFocus.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
        clearFocus.setBackgroundResource(ripple(ctx, true));
        clearFocus.setOnClickListener(v -> setFocusSnippet(""));
        focusBanner.addView(clearFocus, new LayoutParams(dp(ctx, 26), dp(ctx, 26)));
        LayoutParams fbp = full();
        fbp.setMargins(dp(ctx, 12), dp(ctx, 4), dp(ctx, 12), 0);
        addView(focusBanner, fbp);
        updateFocusBanner();

        // Modern rounded pill composer
        LinearLayout composer = column(ctx);
        composer.setBackground(outlined(ctx, CARD, 18, OUTLINE, 1));
        composer.setPaddingRelative(dp(ctx, 12), dp(ctx, 6), dp(ctx, 8), dp(ctx, 8));

        input = new EditText(ctx);
        input.setBackground(null);
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setHint(R.string.workspace_side_chat_input);
        input.setMaxLines(4);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        input.setPaddingRelative(dp(ctx, 2), dp(ctx, 4), dp(ctx, 2), dp(ctx, 4));
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND) {
                sendCurrent();
                return true;
            }
            return false;
        });
        input.setOnKeyListener((v, keyCode, event) -> {
            if (event.getAction() == KeyEvent.ACTION_DOWN
                    && (keyCode == KeyEvent.KEYCODE_ENTER || keyCode == KeyEvent.KEYCODE_NUMPAD_ENTER)
                    && !event.isShiftPressed()) {
                sendCurrent();
                return true;
            }
            return false;
        });
        composer.addView(input, full());

        LinearLayout bottomRow = row(ctx);
        bottomRow.setGravity(Gravity.CENTER_VERTICAL);
        bottomRow.setPaddingRelative(dp(ctx, 2), dp(ctx, 2), 0, 0);
        TextView modelPill = single(text(ctx, sideSes.brainName() + " · " + ctx.getString(R.string.workspace_side_ephemeral), 11, MUTED));
        bottomRow.addView(modelPill, weight1());

        sendBtn = new ImageButton(ctx);
        sendBtn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        sendBtn.setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7));
        sendBtn.setOnClickListener(v -> {
            if (sideSes.running) hub.stop(sideSes);
            else sendCurrent();
        });
        bottomRow.addView(sendBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));
        composer.addView(bottomRow, full());

        LayoutParams clp = full();
        clp.setMargins(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 12));
        addView(composer, clp);

        hub.addListener(this);
        render();
    }

    private TextView quickChip(String label) {
        TextView chip = text(ctx, label, 12, TEXT2);
        chip.setTypeface(sans(ctx, 500));
        chip.setPaddingRelative(dp(ctx, 12), dp(ctx, 7), dp(ctx, 12), dp(ctx, 7));
        chip.setBackground(outlined(ctx, CARD, 16, OUTLINE, 1));
        chip.setOnClickListener(v -> sendText(label));
        return chip;
    }

    void setFocusSnippet(String snippet) {
        this.focusSnippet = snippet == null ? "" : snippet.trim();
        updateFocusBanner();
    }

    void focusComposer() {
        input.requestFocus();
    }

    private void updateFocusBanner() {
        if (focusSnippet.isEmpty()) {
            focusBanner.setVisibility(GONE);
        } else {
            focusBanner.setVisibility(VISIBLE);
            focusText.setText(ChatOrganization.snippet(focusSnippet, ""));
        }
    }

    private void sendCurrent() {
        String text = input.getText().toString().trim();
        if (text.isEmpty()) return;
        if (sendText(text)) {
            input.setText("");
            setFocusSnippet("");
        }
    }

    private boolean sendText(String question) {
        if (destroyed || sideSes.running) return false;
        String prompt = buildPrompt(question);
        String err = hub.sendSideChat(sideSes, question, prompt, null);
        if (err != null) {
            Toast.makeText(ctx, err, Toast.LENGTH_LONG).show();
            return false;
        }
        String tabTitle = question.length() > 16 ? question.substring(0, 15) + "…" : question;
        host.onTitleChanged(tabTitle);
        return true;
    }

    private String buildPrompt(String question) {
        Sessions.Session main = host.mainSession();
        StringBuilder sb = new StringBuilder();
        sb.append("[侧边临时对话 — 只读主对话上下文，不要修改主对话或执行多余动作]\n");
        if (main != null) {
            sb.append("主对话标题: ").append(main.label()).append('\n');
            int start = Math.max(0, main.messages.size() - 14);
            StringBuilder history = new StringBuilder();
            for (int i = start; i < main.messages.size(); i++) {
                Sessions.Msg m = main.messages.get(i);
                if (m.kind != Bubble.Kind.USER && m.kind != Bubble.Kind.BUDDY) continue;
                String body = m.text == null ? "" : m.text.trim();
                if (body.isEmpty()) continue;
                if (body.length() > 900) body = body.substring(0, 899) + "…";
                history.append(m.kind == Bubble.Kind.USER ? "用户: " : "助手: ").append(body).append("\n\n");
            }
            if (history.length() > 6000) {
                history.delete(0, history.length() - 6000);
            }
            if (history.length() > 0) {
                sb.append("\n--- 主对话最近记录 ---\n").append(history);
            }
        }
        if (!focusSnippet.isEmpty()) {
            String snippet = focusSnippet.length() > 1600 ? focusSnippet.substring(0, 1599) + "…" : focusSnippet;
            sb.append("--- 用户指定追问的那条回复 ---\n").append(snippet).append("\n\n");
        }
        String docCtx = host.activeDocumentContext();
        if (docCtx != null && !docCtx.trim().isEmpty()) {
            String docTrim = docCtx.length() > 1600 ? docCtx.substring(0, 1599) + "…" : docCtx;
            sb.append("--- 右侧当前打开文档内容 ---\n").append(docTrim).append("\n\n");
        }
        sb.append("--- 用户本次侧边问题 ---\n").append(question);
        return sb.toString();
    }

    private void render() {
        if (destroyed) return;
        runningStrip.setVisibility(sideSes.running ? VISIBLE : GONE);
        if (sideSes.running) {
            runningText.setText(sideSes.status.isEmpty() ? ctx.getString(R.string.chat_working) : sideSes.status);
        }
        paintSendButton();

        boolean empty = sideSes.messages.isEmpty();
        emptyView.setVisibility(empty ? VISIBLE : GONE);
        scroll.setVisibility(empty ? GONE : VISIBLE);

        if (renderedCount == sideSes.messages.size()) return;
        renderedCount = sideSes.messages.size();
        messages.removeAllViews();
        for (Sessions.Msg m : new java.util.ArrayList<>(sideSes.messages)) {
            View row = buildMessageView(m);
            if (row != null) messages.addView(row);
        }
        scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
    }

    private void paintSendButton() {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(sideSes.running ? ERR_SOFT : ACCENT);
        sendBtn.setBackground(bg);
        sendBtn.setImageResource(sideSes.running ? R.drawable.ic_stop : R.drawable.ms_arrow_upward);
        sendBtn.setImageTintList(ColorStateList.valueOf(sideSes.running ? ERR : ON_ACCENT));
        sendBtn.setContentDescription(ctx.getString(sideSes.running ? R.string.chat_stop : R.string.chat_send));
    }

    private View buildMessageView(Sessions.Msg m) {
        if (m.kind == Bubble.Kind.STEP) return null;
        if (m.kind == Bubble.Kind.USER) {
            LinearLayout wrap = row(ctx);
            wrap.setGravity(Gravity.END);
            TextView tv = text(ctx, m.text, 14, TEXT);
            tv.setTextIsSelectable(true);
            tv.setBackground(rounded(ctx, USER, 16));
            tv.setPaddingRelative(dp(ctx, 13), dp(ctx, 9), dp(ctx, 13), dp(ctx, 9));
            wrap.addView(tv, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT));
            LayoutParams lp = full();
            lp.topMargin = dp(ctx, 8);
            lp.leftMargin = dp(ctx, 28);
            wrap.setLayoutParams(lp);
            return wrap;
        }
        if (m.kind == Bubble.Kind.ERROR) {
            LinearLayout r = row(ctx);
            r.setGravity(Gravity.TOP);
            r.addView(icon(ctx, R.drawable.ms_error, ERR, 16));
            TextView tv = text(ctx, m.text, 13, ERR);
            tv.setPaddingRelative(dp(ctx, 8), 0, 0, 0);
            r.addView(tv, weight1());
            LayoutParams lp = full();
            lp.topMargin = dp(ctx, 8);
            r.setLayoutParams(lp);
            return r;
        }
        if (m.kind != Bubble.Kind.BUDDY) return null;

        LinearLayout block = column(ctx);
        List<String[]> parts = Ui.tableParts(m.text);
        if (parts.size() == 1 && "text".equals(parts.get(0)[0])) {
            block.addView(renderTextPart(m.text), full());
        } else {
            for (String[] part : parts) {
                boolean table = "table".equals(part[0]);
                boolean code = "code".equals(part[0]);
                View pv;
                if (code) {
                    final String codeStr = part[1];
                    final String lang = part.length > 2 ? part[2] : "";
                    pv = Ui.codeBlockView(ctx, codeStr, lang, true, false, () -> host.onOpenCodeDialog(codeStr, lang));
                } else if (table) {
                    pv = Ui.tableView(ctx, part[1], null, cell -> {});
                } else {
                    pv = renderTextPart(part[1]);
                }
                LayoutParams pp = table ? wrap() : full();
                if (block.getChildCount() > 0) pp.topMargin = dp(ctx, 8);
                block.addView(pv, pp);
            }
        }

        LinearLayout acts = row(ctx);
        acts.setPaddingRelative(0, dp(ctx, 4), 0, 0);
        ImageButton copyBtn = miniAction(R.drawable.ms_content_copy, R.string.chat_copy_whole_reply, () -> {
            ctx.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", m.text));
            Toast.makeText(ctx, R.string.chat_copied, Toast.LENGTH_SHORT).show();
        });
        acts.addView(copyBtn, new LayoutParams(dp(ctx, 30), dp(ctx, 30)));

        ImageButton quoteBtn = miniAction(R.drawable.ms_format_quote, R.string.workspace_quote_to_main,
                () -> host.onQuoteToMain(m.text));
        acts.addView(quoteBtn, new LayoutParams(dp(ctx, 30), dp(ctx, 30)));
        block.addView(acts, wrap());

        LayoutParams lp = full();
        lp.topMargin = dp(ctx, 10);
        block.setLayoutParams(lp);
        return block;
    }

    private View renderTextPart(String text) {
        if (MathView.hasMath(text)) {
            return MathView.create(ctx, text, () -> {
                ctx.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", text));
                Toast.makeText(ctx, R.string.bubble_copied, Toast.LENGTH_SHORT).show();
            });
        }
        TextView tv = text(ctx, text, 14, TEXT);
        tv.setTextIsSelectable(true);
        tv.setText(Ui.markdown(text, null));
        tv.setLinkTextColor(ACCENT_TEXT);
        tv.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
        Ui.copyWithLinks(tv);
        tv.setLineSpacing(0, 1.28f);
        return tv;
    }

    private ImageButton miniAction(int iconRes, int descRes, Runnable onTap) {
        ImageButton b = new ImageButton(ctx);
        b.setImageResource(iconRes);
        b.setImageTintList(ColorStateList.valueOf(MUTED));
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7));
        b.setBackgroundResource(ripple(ctx, true));
        String d = ctx.getString(descRes);
        b.setContentDescription(d);
        b.setTooltipText(d);
        b.setOnClickListener(v -> onTap.run());
        return b;
    }

    void destroy() {
        if (destroyed) return;
        destroyed = true;
        hub.removeListener(this);
        if (sideSes.running) hub.stop(sideSes);
        hub.delete(sideSes);
    }

    @Override
    public void onChatsChanged() {
        if (!destroyed) render();
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        if (!destroyed && ses == sideSes) {
            renderedCount = -1;
            render();
        }
    }
}
