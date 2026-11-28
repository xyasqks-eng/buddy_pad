package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.view.inputmethod.EditorInfo;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.LinkedHashSet;
import java.util.Set;

import static app.buddy.assistant.Ui.*;

/**
 * Collapsible sidebar with workspace shortcuts, chat groups, live filtering and selection.
 */
final class ChatSidebar extends LinearLayout {
    interface Callbacks {
        void onSelectChat(Sessions.Session ses);
        void onChatMenu(Sessions.Session ses, View anchor);
        void onQuickNewChat();
        void onPickAgentNewChat();
        void onSearch();
        void onFiles();
        void onSchedules();
        void onRules();
        void onSettings();
        void onNewGroup();
        void onManageGroup(Sessions.Group group);
        void onBatchArchive(List<Sessions.Session> chats, boolean archive);
        void onBatchDelete(List<Sessions.Session> chats);
    }

    private final Context ctx;
    private final ChatHub hub;
    private final Callbacks cb;
    private final LinearLayout chatList;
    private final ImageView avatarBtn;
    private String activeChatId = "";
    private boolean showArchived, recentCollapsed;
    private boolean selecting;
    private final Set<String> marked = new LinkedHashSet<>();
    private final EditText filter;
    private final ImageButton selectButton;
    private final LinearLayout normalBar, batchBar;
    private final TextView batchCount;
    private final ImageButton batchArchive, batchDelete;

    ChatSidebar(Context ctx, ChatHub hub, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.hub = hub;
        this.cb = cb;

        setOrientation(VERTICAL);
        setBackgroundColor(CARD);
        setClickable(true);

        LinearLayout top = row(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(ctx, 16), dp(ctx, 9), dp(ctx, 10), dp(ctx, 2));
        TextView brand = title(ctx, "Buddy", 17);
        brand.setTypeface(sans(ctx, 650));
        top.addView(brand, weight1());
        top.addView(action(R.drawable.ms_search, R.string.search_title, cb::onSearch),
                new LayoutParams(dp(ctx, 38), dp(ctx, 38)));
        addView(top, full());

        LinearLayout start = shortcutRow(R.drawable.ms_edit, ctx.getString(R.string.sidebar_new_chat), cb::onQuickNewChat);
        start.setOnLongClickListener(v -> {
            cb.onPickAgentNewChat();
            return true;
        });
        LayoutParams startLp = full();
        startLp.setMargins(dp(ctx, 7), 0, dp(ctx, 7), dp(ctx, 4));
        addView(start, startLp);

        LinearLayout searchRow = row(ctx);
        searchRow.setGravity(Gravity.CENTER_VERTICAL);
        searchRow.setPaddingRelative(dp(ctx, 12), 0, dp(ctx, 9), dp(ctx, 6));
        filter = new EditText(ctx);
        filter.setSingleLine(true);
        filter.setTextColor(TEXT);
        filter.setHintTextColor(MUTED);
        filter.setTextSize(13);
        filter.setHint(R.string.sidebar_filter_chats);
        filter.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        filter.setPaddingRelative(dp(ctx, 10), 0, dp(ctx, 8), 0);
        filter.setBackground(rounded(ctx, BG, 9));
        searchRow.addView(filter, new LayoutParams(0, dp(ctx, 34), 1));
        selectButton = action(R.drawable.ms_checklist, R.string.sidebar_select, this::toggleSelection);
        LayoutParams selectLp = new LayoutParams(dp(ctx, 36), dp(ctx, 36));
        selectLp.setMarginStart(dp(ctx, 4));
        searchRow.addView(selectButton, selectLp);
        addView(searchRow, full());
        setFocusableInTouchMode(true);
        requestFocus();

        ScrollView scroll = new ScrollView(ctx);
        scroll.setVerticalScrollBarEnabled(false);
        chatList = column(ctx);
        chatList.setPaddingRelative(0, dp(ctx, 2), 0, dp(ctx, 10));
        scroll.addView(chatList);
        addView(scroll, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));

        View footerLine = new View(ctx);
        footerLine.setBackgroundColor(LINE);
        addView(footerLine, new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 1)));
        normalBar = row(ctx);
        normalBar.setGravity(Gravity.CENTER_VERTICAL);
        normalBar.setPaddingRelative(dp(ctx, 12), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6));
        FrameLayout avatarWrap = new FrameLayout(ctx);
        avatarWrap.setBackground(rounded(ctx, CARD2, 18));
        avatarWrap.setClipToOutline(true);
        avatarWrap.setContentDescription(ctx.getString(R.string.sidebar_settings));
        avatarWrap.setTooltipText(ctx.getString(R.string.sidebar_settings));
        avatarBtn = new ImageView(ctx);
        avatarBtn.setScaleType(ImageView.ScaleType.CENTER_CROP);
        Face.set(avatarBtn, R.drawable.bubble_face);
        avatarWrap.addView(avatarBtn, new FrameLayout.LayoutParams(-1, -1));
        avatarWrap.setOnClickListener(v -> cb.onSettings());
        normalBar.addView(avatarWrap, new LayoutParams(dp(ctx, 34), dp(ctx, 34)));
        normalBar.addView(new View(ctx), new LayoutParams(0, 1, 1));
        normalBar.addView(action(R.drawable.ms_folder, R.string.sidebar_files, cb::onFiles),
                new LayoutParams(dp(ctx, 36), dp(ctx, 36)));
        normalBar.addView(action(R.drawable.ms_schedule, R.string.sidebar_schedules, cb::onSchedules),
                new LayoutParams(dp(ctx, 36), dp(ctx, 36)));
        normalBar.addView(action(R.drawable.ms_notifications, R.string.sidebar_rules, cb::onRules),
                new LayoutParams(dp(ctx, 36), dp(ctx, 36)));
        addView(normalBar, full());

        batchBar = row(ctx);
        batchBar.setGravity(Gravity.CENTER_VERTICAL);
        batchBar.setPaddingRelative(dp(ctx, 12), dp(ctx, 10), dp(ctx, 12), dp(ctx, 14));
        batchCount = text(ctx, "", 13, TEXT);
        batchBar.addView(batchCount, weight1());
        batchArchive = action(R.drawable.ms_archive, R.string.chat_menu_archive, () -> {
            List<Sessions.Session> items = selectedChats();
            if (items.isEmpty()) return;
            cb.onBatchArchive(items, !showArchived);
        });
        batchBar.addView(batchArchive, new LayoutParams(dp(ctx, 42), dp(ctx, 44)));
        batchDelete = action(R.drawable.ms_delete, R.string.main_delete_action, () -> {
            List<Sessions.Session> items = selectedChats();
            if (!items.isEmpty()) cb.onBatchDelete(items);
        });
        batchBar.addView(batchDelete, new LayoutParams(dp(ctx, 42), dp(ctx, 44)));
        batchBar.setVisibility(GONE);
        addView(batchBar, full());

        filter.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render(); }
            @Override public void afterTextChanged(Editable s) {}
        });
    }

    private ImageButton action(int drawable, int label, Runnable tap) {
        String description = ctx.getString(label);
        ImageButton button = iconButton(ctx, drawable, description, MUTED);
        button.setTooltipText(description);
        button.setOnClickListener(v -> tap.run());
        return button;
    }

    void finishFiltering() {
        if (!filter.hasFocus()) return;
        android.view.inputmethod.InputMethodManager keyboard = ctx.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (keyboard != null) keyboard.hideSoftInputFromWindow(filter.getWindowToken(), 0);
        filter.clearFocus();
    }

    private void toggleSelection() {
        selecting = !selecting;
        if (!selecting) marked.clear();
        render();
    }

    boolean endSelection() {
        if (!selecting) return false;
        selecting = false;
        marked.clear();
        render();
        return true;
    }

    private List<Sessions.Session> selectedChats() {
        List<Sessions.Session> selected = new ArrayList<>();
        for (Sessions.Session chat : hub.sessions.all) {
            if (marked.contains(chat.id) && chat.archived == showArchived && chat.parent.isEmpty()) selected.add(chat);
        }
        return selected;
    }

    private void updateSelection() {
        int count = selectedChats().size();
        normalBar.setVisibility(selecting ? GONE : VISIBLE);
        batchBar.setVisibility(selecting ? VISIBLE : GONE);
        selectButton.setImageResource(selecting ? R.drawable.ms_close : R.drawable.ms_checklist);
        String selectLabel = ctx.getString(selecting ? R.string.sidebar_done_selecting : R.string.sidebar_select);
        selectButton.setContentDescription(selectLabel);
        selectButton.setTooltipText(selectLabel);
        batchCount.setText(ctx.getString(R.string.sidebar_selected_count, count));
        String archiveLabel = ctx.getString(showArchived ? R.string.chat_menu_unarchive : R.string.chat_menu_archive);
        batchArchive.setContentDescription(archiveLabel);
        batchArchive.setTooltipText(archiveLabel);
        batchArchive.setEnabled(count > 0);
        batchDelete.setEnabled(count > 0);
        batchArchive.setAlpha(count > 0 ? 1f : .35f);
        batchDelete.setAlpha(count > 0 ? 1f : .35f);
    }

    private void select(Sessions.Session chat) {
        if (!marked.add(chat.id)) marked.remove(chat.id);
        render();
    }

    private LinearLayout groupHeader(Sessions.Group group, int count, boolean open) {
        LinearLayout item = shortcutRow(R.drawable.ms_folder, group.name, () -> {
            hub.sessions.changeGroup(group, group.name, open);
            render();
        });
        item.setOnLongClickListener(v -> {
            cb.onManageGroup(group);
            return true;
        });
        if (count > 0) item.addView(text(ctx, Integer.toString(count), 11, MUTED));
        ImageView caret = icon(ctx, open ? R.drawable.ms_expand_more : R.drawable.ms_chevron_right, MUTED, 14);
        LayoutParams caretLp = new LayoutParams(dp(ctx, 14), dp(ctx, 14));
        caretLp.setMarginStart(dp(ctx, 4));
        item.addView(caret, caretLp);
        ImageButton menu = action(R.drawable.ms_more_vert, R.string.sidebar_manage_group, () -> cb.onManageGroup(group));
        item.addView(menu, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));
        return item;
    }

    private LinearLayout shortcutRow(int iconRes, String label, Runnable onTap) {
        LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, 9), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        r.setMinimumHeight(dp(ctx, 34));
        r.setBackgroundResource(ripple(ctx, false));
        r.addView(icon(ctx, iconRes, TEXT2, 18));
        TextView tv = text(ctx, label, 14, TEXT);
        tv.setTypeface(sans(ctx, 500));
        tv.setPaddingRelative(dp(ctx, 12), 0, 0, 0);
        tv.setSingleLine(true);
        r.addView(tv, weight1());
        r.setOnClickListener(v -> onTap.run());
        LayoutParams lp = full();
        lp.leftMargin = lp.rightMargin = dp(ctx, 6);
        r.setLayoutParams(lp);
        return r;
    }

    void setActiveChat(String chatId) {
        this.activeChatId = chatId == null ? "" : chatId;
        render();
    }

    boolean isShowingArchived() {
        return showArchived;
    }

    void setShowArchived(boolean show) {
        if (showArchived != show) {
            showArchived = show;
            marked.clear();
            render();
        }
    }

    void render() {
        Face.set(avatarBtn, R.drawable.bubble_face);
        chatList.removeAllViews();

        String query = filter.getText().toString().trim();
        boolean filtering = !query.isEmpty();
        List<Sessions.Session> pinned = new ArrayList<>();
        List<Sessions.Session> recent = new ArrayList<>();
        List<Sessions.Session> archived = new ArrayList<>();
        java.util.Map<Sessions.Group, List<Sessions.Session>> grouped = new java.util.LinkedHashMap<>();
        for (Sessions.Group group : hub.sessions.groups) grouped.put(group, new ArrayList<>());
        int archiveCount = 0;
        for (Sessions.Session chat : hub.sessions.all) {
            if (!chat.parent.isEmpty()) continue;
            Sessions.Group group = hub.sessions.group(chat.groupId);
            if (chat.archived) archiveCount++;
            if (filtering && !ChatOrganization.matches(query, chat.label(), group == null ? "" : group.name)) continue;
            if (chat.archived) {
                archived.add(chat);
            } else {
                if (chat.pinned) pinned.add(chat);
                if (group != null) grouped.get(group).add(chat);
                else if (!chat.pinned) recent.add(chat);
            }
        }
        java.util.Comparator<Sessions.Session> order = (a, b) -> Long.compare(b.updated, a.updated);
        Collections.sort(pinned, order);
        Collections.sort(recent, order);
        Collections.sort(archived, order);
        if (showArchived && archiveCount == 0) {
            showArchived = false;
            marked.clear();
        }
        updateSelection();

        if (showArchived) {
            chatList.addView(shortcutRow(R.drawable.ms_arrow_back, ctx.getString(R.string.main_archived_back),
                    () -> setShowArchived(false)), full());
            for (Sessions.Session chat : archived) chatList.addView(chatRow(chat));
            if (archived.isEmpty()) chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_no_matches)), full());
            return;
        }

        if (!pinned.isEmpty()) {
            chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_pinned)), full());
            for (Sessions.Session chat : pinned) chatList.addView(chatRow(chat));
        }

        if (filtering) grouped.entrySet().removeIf(entry -> entry.getValue().isEmpty()
                && !ChatOrganization.matches(query, entry.getKey().name));
        if (!grouped.isEmpty() || !filtering && !selecting) {
            LinearLayout heading = row(ctx);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.addView(sectionHeader(ctx.getString(R.string.sidebar_groups)), weight1());
            if (!filtering && !selecting) {
                ImageButton add = action(R.drawable.ms_add, R.string.sidebar_new_group, cb::onNewGroup);
                LayoutParams addLp = new LayoutParams(dp(ctx, 32), dp(ctx, 30));
                addLp.setMarginEnd(dp(ctx, 9));
                heading.addView(add, addLp);
            }
            chatList.addView(heading, full());
        }
        for (java.util.Map.Entry<Sessions.Group, List<Sessions.Session>> entry : grouped.entrySet()) {
            Sessions.Group group = entry.getKey();
            List<Sessions.Session> chats = entry.getValue();
            boolean open = !group.collapsed || filtering;
            chatList.addView(groupHeader(group, chats.size(), open), full());
            if (open) {
                Collections.sort(chats, order);
                for (Sessions.Session chat : chats) chatList.addView(chatRow(chat));
            }
        }
        if (!recent.isEmpty()) {
            LinearLayout heading = row(ctx);
            heading.setGravity(Gravity.CENTER_VERTICAL);
            heading.setBackgroundResource(ripple(ctx, false));
            heading.addView(sectionHeader(ctx.getString(R.string.sidebar_recent)));
            boolean open = filtering || !recentCollapsed;
            heading.addView(icon(ctx, open ? R.drawable.ms_expand_more : R.drawable.ms_chevron_right, MUTED, 14));
            heading.setOnClickListener(v -> {
                if (filtering) return;
                recentCollapsed = !recentCollapsed;
                render();
            });
            chatList.addView(heading, full());
            if (open) for (Sessions.Session chat : recent) chatList.addView(chatRow(chat));
        }
        if (filtering && pinned.isEmpty() && recent.isEmpty() && grouped.isEmpty() && archived.isEmpty()) {
            chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_no_matches)), full());
        }
        if ((!filtering && archiveCount > 0) || !archived.isEmpty()) {
            View sep = new View(ctx);
            sep.setBackgroundColor(LINE);
            LayoutParams sp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 1));
            sp.setMargins(dp(ctx, 16), dp(ctx, 8), dp(ctx, 16), dp(ctx, 6));
            chatList.addView(sep, sp);

            LinearLayout arch = row(ctx);
            arch.setGravity(Gravity.CENTER_VERTICAL);
            arch.setPaddingRelative(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
            arch.setBackgroundResource(ripple(ctx, false));
            arch.addView(icon(ctx, R.drawable.ms_archive, MUTED, 17));
            TextView archLabel = text(ctx, ctx.getString(R.string.main_section_archived, filtering ? archived.size() : archiveCount), 14, TEXT2);
            archLabel.setSingleLine(true);
            archLabel.setPaddingRelative(dp(ctx, 12), 0, dp(ctx, 6), 0);
            arch.addView(archLabel, weight1());
            arch.addView(icon(ctx, R.drawable.ms_chevron_right, MUTED, 18));
            arch.setOnClickListener(v -> {
                setShowArchived(true);
            });
            LayoutParams alp = full();
            alp.leftMargin = alp.rightMargin = dp(ctx, 6);
            chatList.addView(arch, alp);
        }
    }

    private TextView sectionHeader(String label) {
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(sans(ctx, 500));
        tv.setPaddingRelative(dp(ctx, 16), dp(ctx, 9), dp(ctx, 5), dp(ctx, 5));
        return tv;
    }

    private View chatRow(final Sessions.Session s) {
        boolean active = selecting ? marked.contains(s.id) : s.id.equals(activeChatId);
        final LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, 9), dp(ctx, 1), dp(ctx, 4), dp(ctx, 1));
        r.setMinimumHeight(dp(ctx, 36));
        if (active) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(DARK ? 0x1BFFFFFF : 0x0F000000);
            bg.setCornerRadius(dp(ctx, 8));
            r.setBackground(bg);
        } else {
            r.setBackgroundResource(ripple(ctx, false));
        }

        int leadIcon = s.archived ? R.drawable.ms_archive
                : (s.pinned ? R.drawable.ms_push_pin : R.drawable.ms_chat_bubble);
        int leadColor = (s.pinned && !s.archived) ? ACCENT_TEXT : (active ? TEXT : MUTED);
        if (selecting) {
            android.widget.CheckBox check = new android.widget.CheckBox(ctx);
            check.setClickable(false);
            check.setFocusable(false);
            check.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
            check.setButtonTintList(ColorStateList.valueOf(active ? ACCENT_TEXT : MUTED));
            check.setChecked(active);
            r.setSelected(active);
            r.addView(check, new LayoutParams(dp(ctx, 27), dp(ctx, 30)));
        } else r.addView(icon(ctx, leadIcon, leadColor, 15));

        TextView tv = new TextView(ctx);
        tv.setText(s.label());
        tv.setTextColor(active ? TEXT : TEXT2);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13.5f);
        tv.setTypeface(sans(ctx, active ? 600 : 400));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPaddingRelative(dp(ctx, 8), 0, dp(ctx, 4), 0);
        r.addView(tv, weight1());

        if (s.running || s.unread) {
            View d = dot(ctx, ACCENT, 7);
            LayoutParams dlp = new LayoutParams(dp(ctx, 7), dp(ctx, 7));
            dlp.setMarginEnd(dp(ctx, 4));
            r.addView(d, dlp);
        }

        ImageButton more = new ImageButton(ctx);
        more.setImageResource(R.drawable.ms_more_vert);
        more.setImageTintList(ColorStateList.valueOf(active ? TEXT2 : MUTED));
        more.setAlpha(active ? 0.9f : 0.45f);
        more.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        more.setPaddingRelative(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        more.setBackgroundResource(ripple(ctx, true));
        more.setContentDescription(ctx.getString(R.string.chat_menu_more));
        more.setOnClickListener(v -> cb.onChatMenu(s, r));
        if (!selecting) r.addView(more, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        r.setOnClickListener(v -> {
            if (selecting) select(s);
            else cb.onSelectChat(s);
        });
        r.setOnLongClickListener(v -> {
            if (selecting) select(s);
            else cb.onChatMenu(s, r);
            return true;
        });

        LayoutParams lp = full();
        lp.leftMargin = lp.rightMargin = dp(ctx, 8);
        lp.bottomMargin = dp(ctx, 1);
        r.setLayoutParams(lp);
        return r;
    }
}
