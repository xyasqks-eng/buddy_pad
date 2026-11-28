package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static app.buddy.assistant.Ui.*;

/**
 * ChatGPT-Pad style collapsible sidebar inside ChatActivity:
 * Brand header + search circle, compact workspace shortcuts, Pinned & Recent chats with instant switching,
 * coral "New chat" pill button (tap: instant new chat, long-press: choose agent) and round avatar/settings button.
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
    }

    private final Context ctx;
    private final ChatHub hub;
    private final Callbacks cb;
    private final LinearLayout chatList;
    private final ImageView avatarBtn;
    private String activeChatId = "";
    private boolean showArchived = false;

    ChatSidebar(Context ctx, ChatHub hub, Callbacks cb) {
        super(ctx);
        this.ctx = ctx;
        this.hub = hub;
        this.cb = cb;

        setOrientation(VERTICAL);
        setBackgroundColor(CARD);
        setClickable(true);

        // Top bar: Buddy title + round search button
        LinearLayout top = row(ctx);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(ctx, 18), dp(ctx, 14), dp(ctx, 14), dp(ctx, 10));

        TextView brand = title(ctx, "Buddy", 20);
        brand.setTypeface(sans(ctx, 700));
        top.addView(brand, weight1());

        ImageButton search = new ImageButton(ctx);
        search.setImageResource(R.drawable.ms_search);
        search.setImageTintList(ColorStateList.valueOf(TEXT));
        search.setScaleType(ImageView.ScaleType.CENTER_INSIDE);
        search.setPaddingRelative(dp(ctx, 9), dp(ctx, 9), dp(ctx, 9), dp(ctx, 9));
        search.setBackground(circleButtonBg());
        search.setContentDescription(ctx.getString(R.string.search_title));
        search.setOnClickListener(v -> cb.onSearch());
        top.addView(search, new LayoutParams(dp(ctx, 38), dp(ctx, 38)));
        addView(top, full());

        // Scrollable area: compact shortcuts + Pinned + Recent chats
        ScrollView sv = new ScrollView(ctx);
        sv.setVerticalScrollBarEnabled(false);

        LinearLayout content = column(ctx);
        content.setPaddingRelative(0, dp(ctx, 2), 0, dp(ctx, 12));

        // Compact shortcuts (matching clean reference nav list)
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

        // Bottom bar: coral "New chat" pill (left) + round avatar/settings button (right)
        LinearLayout bottom = row(ctx);
        bottom.setGravity(Gravity.CENTER_VERTICAL);
        bottom.setPaddingRelative(dp(ctx, 14), dp(ctx, 10), dp(ctx, 14), dp(ctx, 14));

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
        bottom.addView(newBtn, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(ctx, 44)));

        bottom.addView(new View(ctx), new LayoutParams(0, 1, 1));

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
        bottom.addView(avatarWrap, new LayoutParams(dp(ctx, 42), dp(ctx, 42)));

        addView(bottom, full());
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
            render();
        }
    }

    void render() {
        Face.set(avatarBtn, R.drawable.bubble_face);
        chatList.removeAllViews();

        List<Sessions.Session> pinned = new ArrayList<>();
        List<Sessions.Session> recent = new ArrayList<>();
        List<Sessions.Session> archived = new ArrayList<>();
        for (Sessions.Session s : hub.sessions.all) {
            if (!s.parent.isEmpty()) continue;
            if (s.archived) {
                archived.add(s);
            } else if (s.pinned) {
                pinned.add(s);
            } else {
                recent.add(s);
            }
        }
        Collections.sort(pinned, (a, b) -> Long.compare(b.updated, a.updated));
        Collections.sort(recent, (a, b) -> Long.compare(b.updated, a.updated));
        Collections.sort(archived, (a, b) -> Long.compare(b.updated, a.updated));

        if (showArchived && archived.isEmpty()) {
            showArchived = false;
        }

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
                render();
            });
            LayoutParams blp = full();
            blp.leftMargin = blp.rightMargin = dp(ctx, 6);
            chatList.addView(back, blp);

            chatList.addView(sectionHeader(ctx.getString(R.string.main_section_archived, archived.size())), full());
            for (Sessions.Session s : archived) chatList.addView(chatRow(s));
            return;
        }

        if (!pinned.isEmpty()) {
            chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_pinned)), full());
            for (Sessions.Session s : pinned) chatList.addView(chatRow(s));
        }
        if (!recent.isEmpty()) {
            chatList.addView(sectionHeader(ctx.getString(R.string.sidebar_recent)), full());
            for (Sessions.Session s : recent) chatList.addView(chatRow(s));
        }
        if (!archived.isEmpty()) {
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
            TextView archLabel = text(ctx, ctx.getString(R.string.main_section_archived, archived.size()), 14, TEXT2);
            archLabel.setSingleLine(true);
            archLabel.setPaddingRelative(dp(ctx, 12), 0, dp(ctx, 6), 0);
            arch.addView(archLabel, weight1());
            arch.addView(icon(ctx, R.drawable.ms_chevron_right, MUTED, 18));
            arch.setOnClickListener(v -> {
                showArchived = true;
                render();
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
        tv.setPaddingRelative(dp(ctx, 18), dp(ctx, 10), dp(ctx, 14), dp(ctx, 6));
        return tv;
    }

    private View chatRow(final Sessions.Session s) {
        boolean active = s.id.equals(activeChatId);
        final LinearLayout r = row(ctx);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPaddingRelative(dp(ctx, 12), dp(ctx, 10), dp(ctx, 4), dp(ctx, 10));
        if (active) {
            GradientDrawable bg = new GradientDrawable();
            bg.setColor(DARK ? 0x1EFFFFFF : 0x12000000);
            bg.setCornerRadius(dp(ctx, 12));
            r.setBackground(bg);
        } else {
            r.setBackgroundResource(ripple(ctx, false));
        }

        int leadIcon = s.archived ? R.drawable.ms_archive
                : (s.pinned ? R.drawable.ms_push_pin : R.drawable.ms_chat_bubble);
        int leadColor = (s.pinned && !s.archived) ? ACCENT_TEXT : (active ? TEXT : MUTED);
        r.addView(icon(ctx, leadIcon, leadColor, 15));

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

        r.setOnClickListener(v -> cb.onSelectChat(s));
        r.setOnLongClickListener(v -> {
            cb.onChatMenu(s, r);
            return true;
        });

        LayoutParams lp = full();
        lp.leftMargin = lp.rightMargin = dp(ctx, 8);
        lp.bottomMargin = dp(ctx, 2);
        r.setLayoutParams(lp);
        return r;
    }
}
