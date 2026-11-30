package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static app.buddy.assistant.Ui.*;

/**
 * Collapsible sidebar inside ChatActivity built on pad23's clean aesthetic:
 * Brand header + filter & batch-select circles, collapsible live filter pill (with global search shortcut),
 * workspace shortcuts, Pinned / Groups / Recent / Archived sections, coral "New chat" pill + avatar settings.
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
    private final LinearLayout filterBar;
    private final EditText filterInput;
    private final ImageButton filterToggleBtn, selectToggleBtn;
    private final LinearLayout normalBottom, batchBottom;
    private final TextView batchCount;
    private final ImageButton batchArchiveBtn, batchDeleteBtn;

    private String activeChatId = "";
    private boolean showArchived;
    private boolean filterOpen;
    private boolean pinnedCollapsed;
    private boolean recentCollapsed;
    private boolean selecting;
    private final Set<String> marked = new LinkedHashSet<>();

    ChatSidebar(Context ctx, ChatHub hub, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.hub = hub;
        this.cb = cb;

        setOrientation(VERTICAL);
        setBackgroundColor(CARD);
        setClickable(true);

        // Top bar: Buddy title + filter toggle + batch select toggle
        LinearLayout top = row(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(ctx, 18), dp(ctx, 14), dp(ctx, 12), dp(ctx, 8));

        TextView brand = title(ctx, "Buddy", 20);
        brand.setTypeface(sans(ctx, 700));
        top.addView(brand, weight1());

        filterToggleBtn = circleIconBtn(R.drawable.ms_search, ctx.getString(R.string.sidebar_filter_chats), this::toggleFilterBar);
        LayoutParams flp = new LayoutParams(dp(ctx, 36), dp(ctx, 36));
        flp.setMarginEnd(dp(ctx, 6));
        top.addView(filterToggleBtn, flp);

        selectToggleBtn = circleIconBtn(R.drawable.ms_checklist, ctx.getString(R.string.sidebar_select), this::toggleSelection);
        top.addView(selectToggleBtn, new LayoutParams(dp(ctx, 36), dp(ctx, 36)));
        addView(top, full());

        // Collapsible pill filter bar + global full-text search chip
        filterBar = row(ctx);
        filterBar.setGravity(Gravity.CENTER_VERTICAL);
        filterBar.setBackground(outlined(ctx, CARD2, 18, OUTLINE, 1));
        filterBar.setPaddingRelative(dp(ctx, 12), dp(ctx, 2), dp(ctx, 6), dp(ctx, 2));
        filterBar.addView(icon(ctx, R.drawable.ms_search, MUTED, 15));

        filterInput = new EditText(ctx);
        filterInput.setSingleLine(true);
        filterInput.setBackground(null);
        filterInput.setTextColor(TEXT);
        filterInput.setHintTextColor(MUTED);
        filterInput.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        filterInput.setHint(R.string.sidebar_filter_chats);
        filterInput.setImeOptions(EditorInfo.IME_ACTION_DONE | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        filterInput.setPaddingRelative(dp(ctx, 8), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        filterInput.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { render(); }
            @Override public void afterTextChanged(Editable s) {}
        });
        filterBar.addView(filterInput, weight1());

        TextView globalBtn = text(ctx, ctx.getString(R.string.sidebar_global_search), 11, ACCENT_TEXT);
        globalBtn.setTypeface(sans(ctx, 500));
        globalBtn.setPaddingRelative(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        globalBtn.setBackground(rounded(ctx, ACCENT_SOFT, 12));
        globalBtn.setOnClickListener(v -> {
            finishFiltering();
            cb.onSearch();
        });
        filterBar.addView(globalBtn, wrap());

        ImageButton clearFilter = new ImageButton(ctx);
        clearFilter.setImageResource(R.drawable.ms_close);
        clearFilter.setImageTintList(ColorStateList.valueOf(MUTED));
        clearFilter.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        clearFilter.setPadding(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
        clearFilter.setBackgroundResource(ripple(ctx, true));
        clearFilter.setContentDescription(ctx.getString(android.R.string.cancel));
        clearFilter.setOnClickListener(v -> {
            filterInput.setText("");
            setFilterOpen(false);
        });
        filterBar.addView(clearFilter, new LayoutParams(dp(ctx, 28), dp(ctx, 28)));

        filterBar.setVisibility(GONE);
        LayoutParams fbp = full();
        fbp.setMargins(dp(ctx, 14), 0, dp(ctx, 14), dp(ctx, 8));
        addView(filterBar, fbp);

        // Scrollable area: compact shortcuts + Pinned + Groups + Recent + Archived
        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout content = column(ctx);
        content.setPaddingRelative(0, dp(ctx, 2), 0, dp(ctx, 12));

        content.addView(shortcutRow(R.drawable.ms_folder, ctx.getString(R.string.sidebar_files), cb::onFiles), full());
        content.addView(shortcutRow(R.drawable.ms_schedule, ctx.getString(R.string.sidebar_schedules), cb::onSchedules), full());
        content.addView(shortcutRow(R.drawable.ms_notifications, ctx.getString(R.string.sidebar_rules), cb::onRules), full());

        View sep = new View(ctx);
        sep.setBackgroundColor(LINE);
        LayoutParams sp = new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 1));
        sp.setMargins(dp(ctx, 16), dp(ctx, 10), dp(ctx, 16), dp(ctx, 6));
        content.addView(sep, sp);

        chatList = column(ctx);
        content.addView(chatList, full());

        sv.addView(content);
        addView(sv, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));

        // Normal bottom bar: coral "New chat" pill (left) + round avatar/settings button (right)
        normalBottom = row(ctx);
        normalBottom.setGravity(Gravity.CENTER_VERTICAL);
        normalBottom.setPaddingRelative(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 14));

        LinearLayout newBtn = row(ctx);
        newBtn.setGravity(Gravity.CENTER_VERTICAL);
        newBtn.setPaddingRelative(dp(ctx, 16), 0, dp(ctx, 20), 0);
        GradientDrawable pillBg = new GradientDrawable();
        pillBg.setColor(ACCENT);
        pillBg.setCornerRadius(dp(ctx, 22));
        newBtn.setBackground(pillBg);
        newBtn.setElevation(dp(ctx, 3));
        newBtn.addView(icon(ctx, R.drawable.ms_edit, ON_ACCENT, 18));
        TextView newTxt = title(ctx, ctx.getString(R.string.sidebar_new_chat), 14);
        newTxt.setTextColor(ON_ACCENT);
        newTxt.setPaddingRelative(dp(ctx, 8), 0, 0, 0);
        newBtn.addView(newTxt);
        newBtn.setOnClickListener(v -> cb.onQuickNewChat());
        newBtn.setOnLongClickListener(v -> {
            cb.onPickAgentNewChat();
            return true;
        });
        normalBottom.addView(newBtn, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(ctx, 44)));

        normalBottom.addView(new View(ctx), new LayoutParams(0, 1, 1));

        FrameLayout avatarWrap = new FrameLayout(ctx);
        avatarWrap.setBackground(circleButtonBg());
        avatarWrap.setClipToOutline(true);
        avatarBtn = new ImageView(ctx);
        avatarBtn.setScaleType(ImageView.ScaleType.CENTER_CROP);
        avatarBtn.setContentDescription(ctx.getString(R.string.sidebar_settings));
        Face.set(avatarBtn, R.drawable.bubble_face);
        avatarWrap.addView(avatarBtn, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        avatarWrap.setOnClickListener(v -> cb.onSettings());
        normalBottom.addView(avatarWrap, new LayoutParams(dp(ctx, 42), dp(ctx, 42)));
        addView(normalBottom, full());

        // Batch bottom bar: count + archive + delete + done
        batchBottom = row(ctx);
        batchBottom.setGravity(Gravity.CENTER_VERTICAL);
        batchBottom.setPaddingRelative(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 14));
        batchBottom.setBackgroundColor(CARD2);
        batchCount = text(ctx, "", 13, TEXT);
        batchCount.setTypeface(sans(ctx, 600));
        batchBottom.addView(batchCount, weight1());

        batchArchiveBtn = iconButton(ctx, R.drawable.ms_archive, ctx.getString(R.string.chat_menu_archive), TEXT2);
        batchArchiveBtn.setBackgroundResource(ripple(ctx, true));
        batchArchiveBtn.setOnClickListener(v -> {
            List<Sessions.Session> items = selectedChats();
            if (!items.isEmpty()) cb.onBatchArchive(items, !showArchived);
        });
        batchBottom.addView(batchArchiveBtn, new LayoutParams(dp(ctx, 38), dp(ctx, 38)));

        batchDeleteBtn = iconButton(ctx, R.drawable.ms_delete, ctx.getString(R.string.main_delete_action), ERR);
        batchDeleteBtn.setBackgroundResource(ripple(ctx, true));
        batchDeleteBtn.setOnClickListener(v -> {
            List<Sessions.Session> items = selectedChats();
            if (!items.isEmpty()) cb.onBatchDelete(items);
        });
        batchBottom.addView(batchDeleteBtn, new LayoutParams(dp(ctx, 38), dp(ctx, 38)));

        TextView doneBtn = text(ctx, ctx.getString(R.string.sidebar_done_selecting), 13, ACCENT_TEXT);
        doneBtn.setTypeface(sans(ctx, 600));
        doneBtn.setPaddingRelative(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        doneBtn.setBackground(rounded(ctx, ACCENT_SOFT, 14));
        doneBtn.setOnClickListener(v -> endSelection());
        LayoutParams dbp = wrap();
        dbp.setMarginStart(dp(ctx, 6));
        batchBottom.addView(doneBtn, dbp);
        batchBottom.setVisibility(GONE);
        addView(batchBottom, full());
    }

    private ImageButton circleIconBtn(int drawable, String desc, Runnable onTap) {
        ImageButton btn = new ImageButton(ctx);
        btn.setImageResource(drawable);
        btn.setImageTintList(ColorStateList.valueOf(TEXT));
        btn.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        btn.setPaddingRelative(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        btn.setBackground(circleButtonBg());
        btn.setContentDescription(desc);
        btn.setTooltipText(desc);
        btn.setOnClickListener(v -> onTap.run());
        return btn;
    }

    private GradientDrawable circleButtonBg() {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(CARD2);
        d.setStroke(dp(ctx, 1), OUTLINE);
        return d;
    }

    private LinearLayout shortcutRow(int iconRes, String label, Runnable onTap) {
        LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, 14), dp(ctx, 9), dp(ctx, 14), dp(ctx, 9));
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

    private void toggleFilterBar() {
        if (filterOpen && filterInput.getText().length() == 0) {
            setFilterOpen(false);
        } else if (!filterOpen) {
            setFilterOpen(true);
        } else {
            filterInput.setText("");
            setFilterOpen(false);
        }
    }

    private void setFilterOpen(boolean open) {
        filterOpen = open;
        filterBar.setVisibility(open ? VISIBLE : GONE);
        filterToggleBtn.setImageTintList(ColorStateList.valueOf(open ? ACCENT_TEXT : TEXT));
        if (open) {
            filterInput.requestFocus();
        } else {
            finishFiltering();
        }
        render();
    }

    void finishFiltering() {
        if (!filterInput.hasFocus()) return;
        android.view.inputmethod.InputMethodManager kb = ctx.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (kb != null) kb.hideSoftInputFromWindow(filterInput.getWindowToken(), 0);
        filterInput.clearFocus();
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
            if (!chat.parent.isEmpty() || chat.sideChat || (chat.messages.isEmpty() && !chat.running)) continue;
            if (marked.contains(chat.id) && chat.archived == showArchived) selected.add(chat);
        }
        return selected;
    }

    private void updateSelectionBar() {
        int count = selectedChats().size();
        normalBottom.setVisibility(selecting ? GONE : VISIBLE);
        batchBottom.setVisibility(selecting ? VISIBLE : GONE);
        selectToggleBtn.setImageResource(selecting ? R.drawable.ms_close : R.drawable.ms_checklist);
        selectToggleBtn.setImageTintList(ColorStateList.valueOf(selecting ? ACCENT_TEXT : TEXT));
        String tip = ctx.getString(selecting ? R.string.sidebar_done_selecting : R.string.sidebar_select);
        selectToggleBtn.setContentDescription(tip);
        selectToggleBtn.setTooltipText(tip);
        batchCount.setText(ctx.getString(R.string.sidebar_selected_count, count));
        String archLabel = ctx.getString(showArchived ? R.string.chat_menu_unarchive : R.string.chat_menu_archive);
        batchArchiveBtn.setContentDescription(archLabel);
        batchArchiveBtn.setTooltipText(archLabel);
        batchArchiveBtn.setEnabled(count > 0);
        batchDeleteBtn.setEnabled(count > 0);
        batchArchiveBtn.setAlpha(count > 0 ? 1f : 0.35f);
        batchDeleteBtn.setAlpha(count > 0 ? 1f : 0.35f);
    }

    private void toggleMark(Sessions.Session chat) {
        if (!marked.add(chat.id)) marked.remove(chat.id);
        render();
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

        String query = filterInput.getText().toString().trim();
        boolean filtering = !query.isEmpty();

        List<Sessions.Session> pinned = new ArrayList<>();
        List<Sessions.Session> recent = new ArrayList<>();
        List<Sessions.Session> archived = new ArrayList<>();
        Map<Sessions.Group, List<Sessions.Session>> grouped = new LinkedHashMap<>();
        for (Sessions.Group g : hub.sessions.groups) grouped.put(g, new ArrayList<>());

        int totalArchived = 0;
        for (Sessions.Session s : hub.sessions.all) {
            if (!s.parent.isEmpty() || s.sideChat) continue;
            if (s.messages.isEmpty() && !s.running) continue;
            Sessions.Group g = hub.sessions.group(s.groupId);
            if (s.archived) totalArchived++;
            if (filtering && !ChatOrganization.matches(query, s.label(), g == null ? "" : g.name)) continue;
            if (s.archived) {
                archived.add(s);
            } else if (s.pinned) {
                pinned.add(s);
            } else if (g != null) {
                grouped.get(g).add(s);
            } else {
                recent.add(s);
            }
        }
        Collections.sort(pinned, (a, b) -> Long.compare(b.updated, a.updated));
        Collections.sort(recent, (a, b) -> Long.compare(b.updated, a.updated));
        Collections.sort(archived, (a, b) -> Long.compare(b.updated, a.updated));
        for (List<Sessions.Session> list : grouped.values()) {
            Collections.sort(list, (a, b) -> Long.compare(b.updated, a.updated));
        }

        if (showArchived && totalArchived == 0) {
            showArchived = false;
            marked.clear();
        }
        updateSelectionBar();

        if (showArchived) {
            LinearLayout back = row(ctx);
            back.setGravity(Gravity.CENTER_VERTICAL);
            back.setPaddingRelative(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 10));
            back.setBackgroundResource(ripple(ctx, false));
            back.addView(icon(ctx, R.drawable.ms_arrow_back, TEXT2, 18));
            TextView backLabel = text(ctx, ctx.getString(R.string.main_archived_back), 14, TEXT);
            backLabel.setTypeface(sans(ctx, 500));
            backLabel.setPaddingRelative(dp(ctx, 10), 0, dp(ctx, 8), 0);
            back.addView(backLabel, weight1());
            back.addView(text(ctx, String.valueOf(archived.size()), 12, MUTED));
            back.setOnClickListener(v -> {
                showArchived = false;
                marked.clear();
                render();
            });
            LayoutParams blp = full();
            blp.leftMargin = blp.rightMargin = dp(ctx, 6);
            chatList.addView(back, blp);

            chatList.addView(sectionHeader(ctx.getString(R.string.main_section_archived, archived.size()), false, null, null), full());
            for (Sessions.Session s : archived) chatList.addView(chatRow(s, false));
            if (archived.isEmpty() && filtering) emptyFilterHint(query);
            return;
        }

        if (!pinned.isEmpty()) {
            chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_pinned),
                    !filtering && pinnedCollapsed,
                    filtering ? null : () -> {
                        pinnedCollapsed = !pinnedCollapsed;
                        render();
                    }, null), full());
            if (filtering || !pinnedCollapsed) {
                for (Sessions.Session s : pinned) chatList.addView(chatRow(s, false));
            }
        }

        // Groups ("项目 / 分组") section with "+" button
        LinearLayout groupsHead = row(ctx);
        groupsHead.setGravity(Gravity.CENTER_VERTICAL);
        groupsHead.setPaddingRelative(dp(ctx, 18), dp(ctx, 10), dp(ctx, 10), dp(ctx, 4));
        TextView gTitle = text(ctx, ctx.getString(R.string.sidebar_groups), 12, MUTED);
        gTitle.setTypeface(sans(ctx, 500));
        groupsHead.addView(gTitle, weight1());
        ImageButton addGroupBtn = iconButton(ctx, R.drawable.ms_add, ctx.getString(R.string.sidebar_new_group), MUTED);
        addGroupBtn.setBackgroundResource(ripple(ctx, true));
        addGroupBtn.setPadding(dp(ctx, 5), dp(ctx, 5), dp(ctx, 5), dp(ctx, 5));
        addGroupBtn.setOnClickListener(v -> cb.onNewGroup());
        groupsHead.addView(addGroupBtn, new LayoutParams(dp(ctx, 28), dp(ctx, 28)));
        chatList.addView(groupsHead, full());

        for (Map.Entry<Sessions.Group, List<Sessions.Session>> entry : grouped.entrySet()) {
            Sessions.Group g = entry.getKey();
            List<Sessions.Session> items = entry.getValue();
            if (filtering && items.isEmpty() && !ChatOrganization.matches(query, g.name)) continue;
            boolean open = filtering || !g.collapsed;
            chatList.addView(groupRow(g, items.size(), open), full());
            if (open) {
                for (Sessions.Session s : items) chatList.addView(chatRow(s, true));
            }
        }

        if (!recent.isEmpty()) {
            chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_recent),
                    !filtering && recentCollapsed,
                    filtering ? null : () -> {
                        recentCollapsed = !recentCollapsed;
                        render();
                    }, null), full());
            if (filtering || !recentCollapsed) {
                for (Sessions.Session s : recent) chatList.addView(chatRow(s, false));
            }
        }

        if (filtering && pinned.isEmpty() && recent.isEmpty() && chatList.getChildCount() <= 1) {
            emptyFilterHint(query);
        }

        if (totalArchived > 0 && !filtering) {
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
            TextView archLabel = text(ctx, ctx.getString(R.string.main_section_archived, totalArchived), 14, TEXT2);
            archLabel.setSingleLine(true);
            archLabel.setPaddingRelative(dp(ctx, 12), 0, dp(ctx, 6), 0);
            arch.addView(archLabel, weight1());
            arch.addView(icon(ctx, R.drawable.ms_chevron_right, MUTED, 18));
            arch.setOnClickListener(v -> {
                showArchived = true;
                marked.clear();
                render();
            });
            LayoutParams alp = full();
            alp.leftMargin = alp.rightMargin = dp(ctx, 6);
            chatList.addView(arch, alp);
        }
    }

    private void emptyFilterHint(String query) {
        TextView tv = text(ctx, ctx.getString(R.string.search_none, query), 13, MUTED);
        tv.setGravity(Gravity.CENTER);
        tv.setPaddingRelative(dp(ctx, 16), dp(ctx, 18), dp(ctx, 16), dp(ctx, 18));
        chatList.addView(tv, full());
    }

    private LinearLayout sectionHeader(String label, boolean collapsed, Runnable onToggle, View trailing) {
        LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, 18), dp(ctx, 10), dp(ctx, 14), dp(ctx, 6));
        TextView tv = new TextView(ctx);
        tv.setText(label);
        tv.setTextColor(MUTED);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        tv.setTypeface(sans(ctx, 500));
        r.addView(tv, weight1());
        if (onToggle != null) {
            r.addView(icon(ctx, collapsed ? R.drawable.ms_chevron_right : R.drawable.ms_expand_more, MUTED, 16));
            r.setBackgroundResource(ripple(ctx, false));
            r.setOnClickListener(v -> onToggle.run());
        }
        if (trailing != null) r.addView(trailing);
        return r;
    }

    private LinearLayout groupRow(Sessions.Group group, int count, boolean open) {
        LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, 12), dp(ctx, 7), dp(ctx, 6), dp(ctx, 7));
        r.setBackgroundResource(ripple(ctx, false));
        r.addView(icon(ctx, R.drawable.ms_folder, TEXT2, 16));
        TextView tv = text(ctx, group.name, 14, TEXT);
        tv.setTypeface(sans(ctx, 500));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPaddingRelative(dp(ctx, 10), 0, dp(ctx, 6), 0);
        r.addView(tv, weight1());
        if (count > 0) {
            TextView cnt = text(ctx, String.valueOf(count), 11, MUTED);
            cnt.setPaddingRelative(0, 0, dp(ctx, 4), 0);
            r.addView(cnt);
        }
        r.addView(icon(ctx, open ? R.drawable.ms_expand_more : R.drawable.ms_chevron_right, MUTED, 16));
        ImageButton more = iconButton(ctx, R.drawable.ms_more_vert, ctx.getString(R.string.sidebar_manage_group), MUTED);
        more.setAlpha(0.6f);
        more.setPadding(dp(ctx, 5), dp(ctx, 5), dp(ctx, 5), dp(ctx, 5));
        more.setBackgroundResource(ripple(ctx, true));
        more.setOnClickListener(v -> cb.onManageGroup(group));
        r.addView(more, new LayoutParams(dp(ctx, 28), dp(ctx, 28)));
        r.setOnClickListener(v -> {
            hub.sessions.changeGroup(group, group.name, open);
            render();
        });
        r.setOnLongClickListener(v -> {
            cb.onManageGroup(group);
            return true;
        });
        LayoutParams lp = full();
        lp.leftMargin = lp.rightMargin = dp(ctx, 8);
        r.setLayoutParams(lp);
        return r;
    }

    private View chatRow(final Sessions.Session s, boolean indented) {
        boolean active = s.id.equals(activeChatId);
        boolean checked = marked.contains(s.id);
        final LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, indented ? 22 : 12), dp(ctx, 9), dp(ctx, 4), dp(ctx, 9));
        if (selecting && checked) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(ACCENT_SOFT);
            bg.setCornerRadius(dp(ctx, 12));
            r.setBackground(bg);
        } else if (active && !selecting) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(DARK ? 0x1EFFFFFF : 0x12000000);
            bg.setCornerRadius(dp(ctx, 12));
            r.setBackground(bg);
        } else {
            r.setBackgroundResource(ripple(ctx, false));
        }

        if (selecting) {
            FrameLayout box = new FrameLayout(ctx);
            GradientDrawable boxBg = new GradientDrawable();
            boxBg.setCornerRadius(dp(ctx, 6));
            if (checked) {
                boxBg.setColor(ACCENT);
            } else {
                boxBg.setColor(0x00000000);
                boxBg.setStroke(dp(ctx, 1), MUTED);
            }
            box.setBackground(boxBg);
            if (checked) {
                box.addView(icon(ctx, R.drawable.ms_check, ON_ACCENT, 13),
                        new FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.CENTER));
            }
            r.addView(box, new LayoutParams(dp(ctx, 18), dp(ctx, 18)));
        } else {
            int leadIcon = s.archived ? R.drawable.ms_archive
                    : (s.pinned ? R.drawable.ms_push_pin : R.drawable.ms_chat_bubble);
            int leadColor = (s.pinned && !s.archived) ? ACCENT_TEXT : (active ? TEXT : MUTED);
            r.addView(icon(ctx, leadIcon, leadColor, 15));
        }

        TextView tv = new TextView(ctx);
        tv.setText(s.label());
        tv.setTextColor(active ? TEXT : TEXT2);
        tv.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        tv.setTypeface(sans(ctx, active ? 600 : 400));
        tv.setSingleLine(true);
        tv.setEllipsize(TextUtils.TruncateAt.END);
        tv.setPaddingRelative(dp(ctx, 10), 0, dp(ctx, 4), 0);
        r.addView(tv, weight1());

        if (s.running || s.unread) {
            View d = dot(ctx, ACCENT, 7);
            LayoutParams dlp = new LayoutParams(dp(ctx, 7), dp(ctx, 7));
            dlp.setMarginEnd(dp(ctx, 4));
            r.addView(d, dlp);
        }

        if (!selecting) {
            ImageButton more = new ImageButton(ctx);
            more.setImageResource(R.drawable.ms_more_vert);
            more.setImageTintList(ColorStateList.valueOf(active ? TEXT2 : MUTED));
            more.setAlpha(active ? 0.9f : 0.45f);
            more.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
            more.setPaddingRelative(dp(ctx, 6), dp(ctx, 6), dp(ctx, 6), dp(ctx, 6));
            more.setBackgroundResource(ripple(ctx, true));
            more.setContentDescription(ctx.getString(R.string.chat_menu_more));
            more.setOnClickListener(v -> cb.onChatMenu(s, r));
            r.addView(more, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));
        }

        r.setOnClickListener(v -> {
            if (selecting) toggleMark(s);
            else cb.onSelectChat(s);
        });
        r.setOnLongClickListener(v -> {
            if (selecting) toggleMark(s);
            else cb.onChatMenu(s, r);
            return true;
        });

        LayoutParams lp = full();
        lp.leftMargin = lp.rightMargin = dp(ctx, 8);
        lp.bottomMargin = dp(ctx, 2);
        r.setLayoutParams(lp);
        return r;
    }
}
