package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.PopupMenu;
import android.widget.TextView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * Modern Codex-Desktop style multi-tab Right Workspace Panel inside ChatActivity.
 * Supports three cohesive tab types matching Buddy's dark/light theme:
 * 1) Side Chat (ephemeral Q&A grounded in main chat without polluting main context)
 * 2) Web Browser (compact address bar + WebView for localhost & websites)
 * 3) Document Preview (PPTX / DOCX / PDF with floating dock & page thumbnails)
 */
final class WorkspacePanel extends LinearLayout {
    interface Callbacks {
        Sessions.Session mainSession();
        void onRequestPickDocument();
        void onRequestNewWebsite();
        void onQuoteToMain(String text);
        void onOpenCodeDialog(String code, String lang);
        void onToggleExpand();
        void onClosePanel();
        void onTabsChanged(int count);
    }

    private enum Kind { SIDE_CHAT, WEB, DOC }

    private static final class Tab {
        final Kind kind;
        final String key;
        String title;
        final View content;

        Tab(Kind kind, String key, String title, View content) {
            this.kind = kind;
            this.key = key;
            this.title = title;
            this.content = content;
        }
    }

    private final Context ctx;
    private final ChatHub hub;
    private final Callbacks cb;
    private final HorizontalScrollView tabScroll;
    private final LinearLayout tabStrip;
    private final ImageButton expandBtn;
    private final FrameLayout contentHost;
    private final List<Tab> tabs = new ArrayList<>();
    private int activeIndex = -1;
    private int sideChatSeq;

    WorkspacePanel(Context ctx, ChatHub hub, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.hub = hub;
        this.cb = cb;

        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        // Top multi-tab bar (44dp)
        LinearLayout topBar = row(ctx);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setBackgroundColor(CARD);
        topBar.setPaddingRelative(dp(ctx, 8), dp(ctx, 5), dp(ctx, 6), dp(ctx, 5));

        tabScroll = new HorizontalScrollView(ctx);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabStrip = row(ctx);
        tabStrip.setGravity(Gravity.CENTER_VERTICAL);
        tabScroll.addView(tabStrip);
        topBar.addView(tabScroll, new LayoutParams(0, dp(ctx, 34), 1));

        ImageButton addBtn = chromeBtn(R.drawable.ms_add, R.string.workspace_new_tab, this::showNewTabMenu);
        topBar.addView(addBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        expandBtn = chromeBtn(R.drawable.preview_expand, R.string.document_expand, v -> cb.onToggleExpand());
        topBar.addView(expandBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        ImageButton closeBtn = chromeBtn(R.drawable.preview_close, R.string.document_close, v -> cb.onClosePanel());
        topBar.addView(closeBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        addView(topBar, new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 44)));

        View div = new View(ctx);
        div.setBackgroundColor(LINE);
        addView(div, new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 1)));

        contentHost = new FrameLayout(ctx);
        addView(contentHost, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
    }

    private ImageButton chromeBtn(int iconRes, int descRes, View.OnClickListener listener) {
        ImageButton b = iconButton(ctx, iconRes, ctx.getString(descRes), TEXT2);
        b.setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7));
        b.setBackgroundResource(ripple(ctx, true));
        b.setOnClickListener(listener);
        return b;
    }

    private void showNewTabMenu(View anchor) {
        PopupMenu menu = new PopupMenu(ctx, anchor);
        menu.getMenu().add(0, 1, 0, ctx.getString(R.string.workspace_new_side_chat));
        menu.getMenu().add(0, 2, 1, ctx.getString(R.string.workspace_new_web));
        menu.getMenu().add(0, 3, 2, ctx.getString(R.string.workspace_new_doc));
        menu.setOnMenuItemClickListener(item -> {
            if (item.getItemId() == 1) openNewSideChat(null);
            else if (item.getItemId() == 2) cb.onRequestNewWebsite();
            else if (item.getItemId() == 3) cb.onRequestPickDocument();
            return true;
        });
        menu.show();
    }

    void setExpanded(boolean expanded) {
        expandBtn.setImageResource(expanded ? R.drawable.preview_split : R.drawable.preview_expand);
        String desc = ctx.getString(expanded ? R.string.document_restore : R.string.document_expand);
        expandBtn.setContentDescription(desc);
        expandBtn.setTooltipText(desc);
    }

    boolean hasTabs() {
        return !tabs.isEmpty();
    }

    int tabCount() {
        return tabs.size();
    }

    void ensureDefaultTab() {
        if (tabs.isEmpty()) openNewSideChat(null);
    }

    void openNewSideChat(String focusSnippet) {
        sideChatSeq++;
        final String key = "side:" + sideChatSeq;
        final SideChatTabView[] holder = new SideChatTabView[1];
        SideChatTabView view = new SideChatTabView(ctx, hub, new SideChatTabView.Host() {
            @Override public Sessions.Session mainSession() { return cb.mainSession(); }
            @Override public String activeDocumentContext() { return WorkspacePanel.this.activeDocumentContext(); }
            @Override public void onQuoteToMain(String text) { cb.onQuoteToMain(text); }
            @Override public void onTitleChanged(String title) { updateTabTitle(key, title); }
            @Override public void onOpenCodeDialog(String code, String lang) { cb.onOpenCodeDialog(code, lang); }
        }, focusSnippet);
        holder[0] = view;
        addAndSelectTab(new Tab(Kind.SIDE_CHAT, key, ctx.getString(R.string.workspace_side_chat), view));
        view.post(view::focusComposer);
    }

    void openOrFocusSideChat(String focusSnippet) {
        if (focusSnippet == null || focusSnippet.trim().isEmpty()) {
            for (int i = 0; i < tabs.size(); i++) {
                if (tabs.get(i).kind == Kind.SIDE_CHAT) {
                    selectTab(i);
                    ((SideChatTabView) tabs.get(i).content).focusComposer();
                    return;
                }
            }
            openNewSideChat(null);
            return;
        }
        // Focus active side chat if it's currently open, else any existing side chat, else create one
        if (activeIndex >= 0 && activeIndex < tabs.size() && tabs.get(activeIndex).kind == Kind.SIDE_CHAT) {
            SideChatTabView v = (SideChatTabView) tabs.get(activeIndex).content;
            v.setFocusSnippet(focusSnippet);
            v.focusComposer();
            return;
        }
        for (int i = 0; i < tabs.size(); i++) {
            if (tabs.get(i).kind == Kind.SIDE_CHAT) {
                selectTab(i);
                SideChatTabView v = (SideChatTabView) tabs.get(i).content;
                v.setFocusSnippet(focusSnippet);
                v.focusComposer();
                return;
            }
        }
        openNewSideChat(focusSnippet);
    }

    void openWebsite(String url) {
        String normalized = url == null ? "" : PreviewAddress.fromInput(url);
        if (normalized != null && !normalized.isEmpty()) {
            for (int i = 0; i < tabs.size(); i++) {
                Tab t = tabs.get(i);
                if (t.kind == Kind.WEB && normalized.equals(((WebTabView) t.content).currentUrl())) {
                    selectTab(i);
                    return;
                }
            }
        }
        final String key = "web:" + System.nanoTime();
        WebTabView view = new WebTabView(ctx, title -> updateTabTitle(key, title), normalized);
        String initialTitle = ctx.getString(R.string.workspace_web_tab);
        if (normalized != null && !normalized.isEmpty()) {
            String host = android.net.Uri.parse(normalized).getHost();
            if (host != null && !host.isEmpty()) initialTitle = host;
        }
        addAndSelectTab(new Tab(Kind.WEB, key, initialTitle, view));
    }

    void openDocument(String sourceKey, File file, String name, String linuxChat, int initialPage, Runnable onExternal) {
        for (int i = 0; i < tabs.size(); i++) {
            Tab t = tabs.get(i);
            if (t.kind == Kind.DOC && sourceKey.equals(t.key)) {
                selectTab(i);
                return;
            }
        }
        DocTabView view = new DocTabView(ctx, text -> cb.onQuoteToMain(text), file, name, linuxChat, initialPage, onExternal);
        String label = name == null || name.isEmpty() ? file.getName() : name;
        addAndSelectTab(new Tab(Kind.DOC, sourceKey, label, view));
    }

    String activeDocumentContext() {
        if (activeIndex >= 0 && activeIndex < tabs.size() && tabs.get(activeIndex).kind == Kind.DOC) {
            return ((DocTabView) tabs.get(activeIndex).content).contextSummary();
        }
        for (int i = tabs.size() - 1; i >= 0; i--) {
            if (tabs.get(i).kind == Kind.DOC) {
                return ((DocTabView) tabs.get(i).content).contextSummary();
            }
        }
        return "";
    }

    boolean goBack() {
        if (activeIndex >= 0 && activeIndex < tabs.size() && tabs.get(activeIndex).kind == Kind.WEB) {
            return ((WebTabView) tabs.get(activeIndex).content).goBack();
        }
        return false;
    }

    private void addAndSelectTab(Tab tab) {
        tabs.add(tab);
        contentHost.addView(tab.content, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        selectTab(tabs.size() - 1);
        cb.onTabsChanged(tabs.size());
    }

    private void selectTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        activeIndex = index;
        for (int i = 0; i < tabs.size(); i++) {
            tabs.get(i).content.setVisibility(i == index ? VISIBLE : GONE);
        }
        renderTabStrip();
    }

    private void closeTab(int index) {
        if (index < 0 || index >= tabs.size()) return;
        Tab removed = tabs.remove(index);
        contentHost.removeView(removed.content);
        destroyTabView(removed.content);
        if (tabs.isEmpty()) {
            activeIndex = -1;
            renderTabStrip();
            cb.onTabsChanged(0);
            cb.onClosePanel();
            return;
        }
        if (activeIndex >= tabs.size()) activeIndex = tabs.size() - 1;
        else if (index < activeIndex) activeIndex--;
        selectTab(activeIndex);
        cb.onTabsChanged(tabs.size());
    }

    private void updateTabTitle(String key, String title) {
        if (title == null || title.trim().isEmpty()) return;
        for (Tab t : tabs) {
            if (key.equals(t.key)) {
                t.title = title.trim();
                renderTabStrip();
                return;
            }
        }
    }

    private void renderTabStrip() {
        tabStrip.removeAllViews();
        for (int i = 0; i < tabs.size(); i++) {
            final int index = i;
            Tab t = tabs.get(i);
            boolean active = i == activeIndex;

            LinearLayout pill = row(ctx);
            pill.setGravity(Gravity.CENTER_VERTICAL);
            pill.setPaddingRelative(dp(ctx, 10), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
            if (active) {
                pill.setBackground(outlined(ctx, CARD2, 10, OUTLINE, 1));
            } else {
                pill.setBackgroundResource(ripple(ctx, false));
            }

            int iconRes = t.kind == Kind.SIDE_CHAT ? R.drawable.ms_chat_bubble
                    : t.kind == Kind.WEB ? R.drawable.ms_language : R.drawable.ms_description;
            pill.addView(icon(ctx, iconRes, active ? ACCENT_TEXT : MUTED, 14));

            TextView label = text(ctx, t.title, 12, active ? TEXT : MUTED);
            label.setTypeface(sans(ctx, active ? 600 : 400));
            label.setSingleLine(true);
            label.setEllipsize(TextUtils.TruncateAt.END);
            label.setMaxWidth(dp(ctx, 124));
            label.setPaddingRelative(dp(ctx, 6), 0, dp(ctx, 4), 0);
            pill.addView(label);

            ImageButton close = iconButton(ctx, R.drawable.ms_close, ctx.getString(R.string.document_close), MUTED);
            close.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
            close.setAlpha(active ? 0.85f : 0.55f);
            close.setBackgroundResource(ripple(ctx, true));
            close.setOnClickListener(v -> closeTab(index));
            pill.addView(close, new LayoutParams(dp(ctx, 22), dp(ctx, 22)));

            pill.setOnClickListener(v -> selectTab(index));
            LayoutParams plp = new LayoutParams(LayoutParams.WRAP_CONTENT, dp(ctx, 30));
            plp.setMarginEnd(dp(ctx, 4));
            tabStrip.addView(pill, plp);
        }
    }

    private static void destroyTabView(View v) {
        if (v instanceof SideChatTabView) ((SideChatTabView) v).destroy();
        else if (v instanceof WebTabView) ((WebTabView) v).destroy();
        else if (v instanceof DocTabView) ((DocTabView) v).destroy();
    }

    void destroy() {
        for (Tab t : tabs) destroyTabView(t.content);
        tabs.clear();
        contentHost.removeAllViews();
        activeIndex = -1;
    }
}
