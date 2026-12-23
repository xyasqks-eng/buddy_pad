package app.buddy.assistant;

import android.animation.ValueAnimator;
import android.view.animation.AccelerateInterpolator;
import android.view.animation.DecelerateInterpolator;
import android.view.animation.OvershootInterpolator;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.os.Build;
import android.window.BackEvent;
import android.window.OnBackAnimationCallback;
import android.window.OnBackInvokedCallback;
import android.window.OnBackInvokedDispatcher;

import org.json.JSONArray;
import org.json.JSONObject;

/** The floating Buddy bubble and its mini chat panel, drawn as an accessibility overlay. */
final class Bubble implements ChatHub.Listener {
    interface ConfirmCallback {
        /**
         * change: what the user wants changed first (approved is then false), or null.
         * For a question (ask): change is the answer, and approved says it's one of the buttons (not typed).
         */
        void onAnswer(boolean approved, String change);

        /** A notification rule's countdown ran out: approved without the user. */
        default void onAutoApproved() {
            onAnswer(true, null);
        }
    }


    private final BuddyService svc;
    private final WindowManager wm;
    private final Vibrator vibrator;

    private FrameLayout root;
    private WindowManager.LayoutParams lp;

    // collapsed
    private LinearLayout collapsed;
    private ImageView face;
    private TextView badge, pill;
    private ValueAnimator breathing;
    private RingView ring;
    private boolean noteListening;
    // expanded
    private LinearLayout panel, messages, confirmCard;
    private ScrollView scroll;
    /** The messages' scroll view with its "to the end" arrow over it (Ui.withJumpToEnd): what the panel shows or hides. */
    private View scrollFrame;
    /** The card's scrolling part (text and answers), and the most it may take so the panel fits (see buildPanel). */
    private ScrollView cardScroll;
    private int cardRoom = Integer.MAX_VALUE;
    private TextView header, confirmText, confirmLabel;
    private LinearLayout confirmOptions, confirmRow, countdownRow;
    private android.widget.ProgressBar countdownBar;
    private TextView countdownText;
    /** A card's countdown (a notification rule's): when it ends and how long it is (elapsedRealtime ms), or 0. */
    private long countdownEnd, countdownLength;
    private Button confirmDeny, confirmChange, confirmApprove, confirmOwn;
    /** The header's Open in the app and Close, and the chat heads' buttons below the panel (see placePanel). */
    private android.widget.ImageButton expandIcon, closeIcon;
    private View headButtons;
    /** The card asks a question (the ask tool) rather than for approval; askOptions are its buttons. */
    private boolean asking;
    private java.util.List<String> askOptions;
    private EditText input;

    private boolean expanded, running, passThrough, showingList;
    /** Input activity (keys or IME text edits) vs outside touch timestamps so IME taps never fold the panel. */
    private long lastInputAt, outsideTouchAt;

    private void noteInputActivity() {
        lastInputAt = SystemClock.uptimeMillis();
        if (root != null) root.removeCallbacks(outsideCollapse);
    }
    private int imeTop;
    // Buddy Pad floating overlay: single resizable, draggable translucent glass stack
    private boolean answerVisible = true;
    private FrameLayout padPanelWrap;
    private View padResizeHandle;
    private int dragPadPanelW = -1, dragPadPanelH = -1;
    private boolean reanchorPosted;
    private int lastPadLpW = -1, lastPadLpH = -1, lastPadLpX = -1, lastPadLpY = -1;
    private int lastPadLpGravity = -1, lastPadLpFlags = -1, lastPadLpSoftInput = -1;
    private LinearLayout padBar, pendingStrip, quickRow, recentStrip;
    private boolean overlayModalOpen;
    private long overlayModalAt;
    private FrameLayout attachPopupScrim;
    private View attachPopupCard;
    private ImageButton attachBtn;
    private android.widget.HorizontalScrollView recentBar;
    private FrameLayout padPopupSlot, modelPopupScrim;
    private ModelEffortCard modelPopupCard;
    private PrismDrawables.FacetedCardDrawable padPanelBg, padComposerBg;
    private TextView quotaBadge, answerToggleBtn;
    private ImageButton alphaBtn, shotBtn;
    private int bubbleFilterMode; // 0: all, 1: running, 2: pinned
    private String bubbleFilterQuery = "";
    private String quotaAgent = "";
    private final java.util.List<String> pendingAttachments = new java.util.ArrayList<>();
    private final java.util.Map<String, OverlayDraft> overlayDrafts = new java.util.HashMap<>();
    private String draftChat;
    private boolean restoringDraft;

    private static final class OverlayDraft {
        final String text;
        final java.util.List<String> files;

        OverlayDraft(String text, java.util.List<String> files) {
            this.text = text;
            this.files = files;
        }
    }
    private Runnable paintSendBtn;
    private ValueAnimator glowAnim;
    private long turnStartedAt;
    private ConfirmCallback pendingConfirm;
    /** A card that waits its turn behind the one shown (another chat asked meanwhile). */
    private static final class Card {
        final String text, chat;
        /** For a card from outside Buddy: the session's key (Background.outside) and, from a paired computer, its name. */
        String key, from;
        final java.util.List<String> options;
        final ConfirmCallback cb;
        final boolean open;
        final int countdown;

        Card(String text, java.util.List<String> options, String chat, ConfirmCallback cb, boolean open, int countdown) {
            this.text = text;
            this.options = options;
            this.chat = chat;
            this.cb = cb;
            this.open = open;
            this.countdown = countdown;
        }
    }

    /** Cards waiting behind the shown one, oldest first: each is answered on its own, none is denied unseen. */
    private final java.util.ArrayDeque<Card> queued = new java.util.ArrayDeque<>();
    /** The shown card's label, before "1 of 3". */
    private String cardLabel = "";
    /** The card shown now (null: none). */
    private Card shownCard;
    private ChatHub hub;
    private Sessions sessions;
    private Sessions.Session viewingSes;
    private ScrollView listScroll;
    private LinearLayout sessionList;

    Bubble(BuddyService svc) {
        this.svc = svc;
        this.wm = svc.getSystemService(WindowManager.class);
        this.vibrator = svc.getSystemService(Vibrator.class);
    }

    // ------------------------------------------------------------- layout

    void show() {
        root = new FrameLayout(svc) {
            @Override
            public boolean dispatchKeyEvent(KeyEvent e) {
                noteInputActivity();
                // external keyboard: Backspace on an empty field must never fall through to Back (it closed the panel)
                if (expanded && (e.getKeyCode() == KeyEvent.KEYCODE_DEL || e.getKeyCode() == KeyEvent.KEYCODE_FORWARD_DEL)
                        && input != null && input.hasFocus() && input.length() == 0) {
                    return true;
                }
                if (expanded && (e.getKeyCode() == KeyEvent.KEYCODE_BACK || e.getKeyCode() == KeyEvent.KEYCODE_ESCAPE)) {
                    if (e.getAction() == KeyEvent.ACTION_UP) onBack();
                    return true;
                }
                return super.dispatchKeyEvent(e);
            }
        };
        buildCollapsed();
        buildPanel();
        followKeyboard();
        root.setOnTouchListener((v, e) -> {
            if (e.getAction() == MotionEvent.ACTION_OUTSIDE && expanded && pendingConfirm == null) {
                // An edge swipe for Back or an IME candidate tap also lands outside the panel; wait briefly so Back/IME can cancel this.
                outsideTouchAt = SystemClock.uptimeMillis();
                root.removeCallbacks(outsideCollapse);
                root.postDelayed(outsideCollapse, 350);
            }
            return false;
        });
        lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.WRAP_CONTENT, WindowManager.LayoutParams.WRAP_CONTENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY, 0, PixelFormat.TRANSLUCENT);
        root.addView(collapsed);
        applyCollapsedParams();
        createArcs();
        createDismissTarget();
        wm.addView(root, lp);
        createThumb();
        hub = ChatHub.get(svc);
        radial = new RadialMenu(svc, wm);
        sessions = hub.sessions;
        hub.addListener(this);
        renderCurrent();
        applyEnabled();
    }

    void remove() {
        if (arcs != null) {
            try {
                wm.removeView(arcs);
            } catch (Exception ignored) {
            }
        }
        if (dismissWindow != null) {
            try {
                wm.removeView(dismissWindow);
            } catch (Exception ignored) {
            }
        }
        if (hub != null) hub.removeListener(this);
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        thumbWatching = null;
        backgroundPoll = null;
        if (thumbWindow != null) {
            try {
                wm.removeView(thumbWindow);
            } catch (Exception ignored) {
            }
        }
        if (breathing != null) breathing.cancel();
        stopTalk(); // (the waves have a window of their own)
        if (padPanelBg != null) {
            padPanelBg.detach();
            padPanelBg = null;
        }
        if (padComposerBg != null) {
            padComposerBg.detach();
            padComposerBg = null;
        }
        try {
            wm.removeView(root);
        } catch (Exception ignored) {
        }
    }

    private void buildCollapsed() {
        collapsed = new LinearLayout(svc);
        collapsed.setOrientation(LinearLayout.HORIZONTAL);
        collapsed.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout bubbleFrame = new FrameLayout(svc);
        face = new ImageView(svc);
        face.setScaleType(ImageView.ScaleType.FIT_CENTER);
        face.setBackground(null);
        face.setElevation(dp(5));
        showFace(R.drawable.bubble_face);
        face.setContentDescription("Buddy");
        // room around the face for the working ring
        bubbleFrame.setPaddingRelative(dp(4), dp(4), dp(4), dp(4));
        bubbleFrame.setClipToPadding(false);
        bubbleFrame.setClipChildren(false);
        FrameLayout faceBox = new FrameLayout(svc);
        faceBox.setClipChildren(false);
        ring = new RingView(svc);
        ring.setVisibility(View.GONE);
        faceBox.addView(ring, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        faceBox.addView(face, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        holdRing = new HoldRing(svc);
        faceBox.addView(holdRing, new FrameLayout.LayoutParams(dp(74), dp(74), Gravity.CENTER));
        // 4. screen readers: "double-tap and hold for actions"
        face.setContentDescription(svc.getString(R.string.bubble_face_description));
        face.setLongClickable(true);
        face.setOnLongClickListener(v -> { // TalkBack's double-tap-and-hold (touches go to DragListener)
            openMenu();
            return true;
        });
        face.setAccessibilityDelegate(new View.AccessibilityDelegate() {
            @Override
            public void onInitializeAccessibilityNodeInfo(View host, android.view.accessibility.AccessibilityNodeInfo info) {
                super.onInitializeAccessibilityNodeInfo(host, info);
                info.addAction(new android.view.accessibility.AccessibilityNodeInfo.AccessibilityAction(
                        android.view.accessibility.AccessibilityNodeInfo.ACTION_LONG_CLICK, svc.getString(R.string.bubble_show_actions)));
            }
        });
        LinearLayout column = new LinearLayout(svc);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER_HORIZONTAL);
        column.setClipChildren(false);
        column.addView(faceBox, new LinearLayout.LayoutParams(dp(74), dp(74)));
        // Stop, Add instruction, Stop voice… are in the hold menu (RadialMenu), not chips under the bubble
        bubbleFrame.addView(column);

        badge = new TextView(svc);
        badge.setBackground(circle(0xFF34C17B, 0xFFFFF8F1, 2));
        badge.setVisibility(View.GONE);
        FrameLayout.LayoutParams blp = new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.TOP | Gravity.END);
        bubbleFrame.addView(badge, blp);
        collapsed.addView(bubbleFrame);

        pill = new TextView(svc);
        pill.setTextColor(Ui.TEXT);
        pill.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        pill.setTypeface(Ui.sans(svc, 500));
        pill.setMaxWidth(dp(250));
        pill.setMaxLines(2); // status lines are often longer than one line
        pill.setLineSpacing(0, 1.05f);
        pill.setEllipsize(TextUtils.TruncateAt.END);
        pill.setPaddingRelative(dp(12), dp(8), dp(12), dp(8));
        pill.setBackground(rounded(Ui.BG, 18, Ui.ACCENT, 1));
        pill.setVisibility(View.GONE);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.TOP;
        plp.topMargin = dp(22); // level with the face's centre, not the stop button below it
        plp.setMarginStart(dp(6));
        plp.setMarginEnd(dp(6));
        collapsed.addView(pill, plp);
        // the browser's thumbnail, in its own window under the pill (see updateThumb), follows the pill's size
        pill.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            if (b - t != ob - ot || r - l != or - ol) updateThumb();
        });
        pill.setOnClickListener(v -> { // paused, the pill is the Resume button
            if (svc.paused() && pendingConfirm == null) svc.resume();
            else {
                selectStatusChat();
                expand();
            }
        });

        face.setOnTouchListener(new DragListener());
    }

    private void buildPanel() {
        panel = new LinearLayout(svc) {
            @Override
            protected void onMeasure(int w, int h) {
                cardRoom = Integer.MAX_VALUE;
                super.onMeasure(w, h);
                if (confirmCard == null || confirmCard.getVisibility() != VISIBLE) return;
                // a card taller than the room left (landscape, or with the keyboard up) would push the composer
                // out of the panel: the card's scrolling part gives up the difference instead
                int over = getPaddingTop() + getPaddingBottom() - getMeasuredHeight();
                for (int i = 0; i < getChildCount(); i++) {
                    View v = getChildAt(i);
                    if (v.getVisibility() == GONE) continue;
                    LinearLayout.LayoutParams p = (LinearLayout.LayoutParams) v.getLayoutParams();
                    over += v.getMeasuredHeight() + p.topMargin + p.bottomMargin;
                }
                if (over <= 0) return;
                cardRoom = Math.max(dp(48), cardScroll.getMeasuredHeight() - over);
                confirmCard.forceLayout();
                cardScroll.forceLayout();
                super.onMeasure(w, h);
            }
        };
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPaddingRelative(dp(12), dp(10), dp(12), dp(12));
        panel.setBackground(rounded(Ui.BG, 24, Ui.OUTLINE, 1));
        panel.setElevation(dp(10));

        // header like the chat screen: the chat's title (tap: all chats) and agent · model, then plain icons
        LinearLayout top = new PadDragBar();
        top.setGravity(Gravity.TOP);
        LinearLayout titles = new LinearLayout(svc);
        titles.setOrientation(LinearLayout.VERTICAL);
        titles.setPaddingRelative(dp(4), 0, dp(4), 0);
        titles.setContentDescription(svc.getString(R.string.bubble_quick_switch));
        titles.setOnClickListener(v -> toggleSessionList());
        header = new TextView(svc);
        header.setText("Buddy");
        header.setTextColor(Ui.TEXT);
        header.setTypeface(Ui.sans(svc, 600));
        header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setSingleLine(true);
        header.setEllipsize(TextUtils.TruncateAt.END);
        header.setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ms_expand_more, 0);
        header.setCompoundDrawableTintList(android.content.res.ColorStateList.valueOf(Ui.MUTED));
        header.setCompoundDrawablePadding(dp(2));
        header.setOnClickListener(v -> toggleSessionList());
        titles.addView(header, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(36)));
        // agent · model · effort, as a chip like the chat screen's: tap to change the model or effort. Beside it, while
        // the chat has them, the Linux tools tag (the model chip gives way when there's no room for both, as there)
        LinearLayout chips = new LinearLayout(svc);
        chips.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout chip = Ui.chip(svc, "");
        subtitle = (TextView) chip.getChildAt(0);
        chip.setOnClickListener(v -> showModelPicker());
        modelChip = chip; // (it sits in the message box, by the buttons, as on the chat screen)
        LinearLayout tag = Ui.linuxChip(svc);
        Ui.paintLinuxChip(svc, tag, true);
        tag.setVisibility(View.GONE);
        linuxTag = tag;
        LinearLayout.LayoutParams ltp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chips.addView(tag, ltp);
        // background mode at a glance, as on the chat screen: long-press opens its sheet so casual taps never jump out
        LinearLayout bg = new LinearLayout(svc);
        bg.setGravity(Gravity.CENTER_VERTICAL);
        bg.setPaddingRelative(dp(7), dp(3), dp(7), dp(3));
        bg.addView(Ui.dot(svc, Ui.MUTED, 7));
        LinearLayout.LayoutParams bip = new LinearLayout.LayoutParams(dp(14), dp(14));
        bip.setMarginStart(dp(4));
        bg.addView(Ui.icon(svc, R.drawable.ms_layers, Ui.MUTED, 14), bip);
        bg.setOnClickListener(null);
        bg.setClickable(false);
        bg.setLongClickable(true);
        bg.setOnLongClickListener(v -> {
            backgroundChipTapped();
            return true;
        });
        bg.setVisibility(View.GONE);
        bgChip = bg;
        LinearLayout.LayoutParams bcp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        bcp.setMarginStart(dp(6));
        chips.addView(bg, bcp);
        LinearLayout.LayoutParams chp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        chp.topMargin = dp(2);
        titles.addView(chips, chp);
        top.addView(titles, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        top.addView(toolIcon(R.drawable.ms_add, svc.getString(R.string.bubble_new_chat), Ui.MUTED, v -> showNewChat()));
        alphaBtn = toolIcon(R.drawable.ms_layers, "切换半透明", Ui.MUTED, v -> toggleAnswerAlpha());
        alphaBtn.setVisibility(View.GONE);
        top.addView(alphaBtn);
        expandIcon = toolIcon(R.drawable.ms_open_in_full, svc.getString(R.string.bubble_open_in_app), Ui.MUTED, v -> openInApp(false));
        top.addView(expandIcon);
        closeIcon = toolIcon(R.drawable.ms_close, svc.getString(R.string.bubble_close), Ui.MUTED, v -> {
            if (showingList) closePicker();
            else if (padMode() && answerVisible) setAnswerVisible(false);
            else collapse();
        });
        top.addView(closeIcon);
        panel.addView(top, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        View line = new View(svc);
        line.setBackgroundColor(Ui.OUTLINE);
        LinearLayout.LayoutParams llp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        llp.topMargin = dp(8);
        llp.leftMargin = llp.rightMargin = -dp(12);
        panel.addView(line, llp);

        recentStrip = new LinearLayout(svc);
        recentStrip.setOrientation(LinearLayout.HORIZONTAL);
        recentStrip.setGravity(Gravity.CENTER_VERTICAL);
        recentBar = new android.widget.HorizontalScrollView(svc);
        recentBar.setHorizontalScrollBarEnabled(false);
        recentBar.setOverScrollMode(View.OVER_SCROLL_NEVER);
        recentBar.setPaddingRelative(0, dp(6), 0, dp(2));
        recentBar.addView(recentStrip);
        recentBar.setVisibility(View.GONE);
        panel.addView(recentBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));

        approvals = Ui.approvalsLine(svc);
        approvals.setVisibility(View.GONE);
        LinearLayout.LayoutParams apl = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        apl.leftMargin = apl.rightMargin = -dp(12);
        panel.addView(approvals, apl);

        // running strip, as in the chat screen: what it's doing, and Stop
        strip = new LinearLayout(svc);
        strip.setGravity(Gravity.CENTER_VERTICAL);
        strip.setPaddingRelative(dp(12), dp(6), dp(6), dp(6));
        strip.setBackground(rounded(Ui.CARD, 12, 0, 0));
        strip.addView(Ui.spinner(svc, 16));
        stripText = Ui.single(Ui.monoText(svc, "", 12, Ui.ACCENT_TEXT));
        stripText.setPaddingRelative(dp(10), 0, dp(8), 0);
        strip.addView(stripText, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        Button stopBtn = Ui.button(svc, svc.getString(R.string.bubble_stop), false);
        stopBtn.setTextColor(Ui.ERR);
        stopBtn.setBackground(rounded(Ui.ERR_SOFT, 10, 0, 0));
        stopBtn.setMinHeight(dp(34));
        stopBtn.setMinimumHeight(dp(34));
        stopBtn.setPaddingRelative(dp(14), 0, dp(14), 0);
        stopBtn.setOnClickListener(v -> stop());
        strip.addView(stopBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));
        strip.setVisibility(View.GONE);
        LinearLayout.LayoutParams stp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        stp.topMargin = dp(8);
        panel.addView(strip, stp);

        // Tapping the conversation hides the keyboard, messages included: they take the touch themselves (a
        // listener on the scroll view only saw taps between them), so it's checked before they get it.
        scroll = new ScrollView(svc) {
            @Override
            public boolean dispatchTouchEvent(MotionEvent e) {
                if (e.getActionMasked() == MotionEvent.ACTION_DOWN && keyboardVisible()) hideKeyboard();
                return super.dispatchTouchEvent(e);
            }
        };
        messages = new LinearLayout(svc);
        messages.setOrientation(LinearLayout.VERTICAL);
        messages.setPaddingRelative(0, dp(8), 0, dp(8));
        scroll.addView(messages);
        // the user scrolled up to read: new messages don't pull the chat down meanwhile (issue #73). At the end, it
        // stays there as the chat grows, once laid out (a post before the layout fell short of a long reply)
        scroll.setOnScrollChangeListener((v, x, y, ox, oy) -> {
            if (!expanded || !scroll.isShown() || restoringScroll) return;
            boolean was = pinned;
            pinned = y + scroll.getHeight() >= messages.getHeight() - dp(160);
            // back at the end: what piled up while the user read goes now (kept meanwhile, so the text stayed put)
            if (pinned && !was && messages.getChildCount() > Sessions.PAGE) scroll.post(this::scrollToEnd);
        });
        messages.addOnLayoutChangeListener((v, l, t, r, b, ol, ot, or, ob) -> {
            int n = messages.getChildCount(), last = n > 0 ? messages.getChildAt(n - 1).getHeight() : 0;
            boolean grewAtEnd = n != endSeen[0] || last != endSeen[1]; // (not a log opened further up)
            endSeen[0] = n;
            endSeen[1] = last;
            if (pinned && !restoringScroll && scroll.isShown() && grewAtEnd && b - t != ob - ot) {
                int maxScroll = Math.max(0, (b - t) - scroll.getHeight());
                scroll.scrollTo(0, maxScroll);
            }
        });
        helpersList = new LinearLayout(svc);
        helpersList.setOrientation(LinearLayout.VERTICAL);
        helpersList.setBackground(Ui.rounded(svc, Ui.CARD, 12));
        helpersList.setPaddingRelative(dp(10), dp(4), dp(8), dp(4));
        helpersList.setVisibility(View.GONE);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(8);
        panel.addView(helpersList, hlp);
        scrollFrame = Ui.withJumpToEnd(svc, scroll, this::scrollToEnd);
        panel.addView(scrollFrame, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        listScroll = new ScrollView(svc);
        sessionList = new LinearLayout(svc);
        sessionList.setOrientation(LinearLayout.VERTICAL);
        sessionList.setPaddingRelative(0, dp(8), 0, dp(8));
        listScroll.addView(sessionList);
        listScroll.setVisibility(View.GONE);
        panel.addView(listScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        confirmCard = new LinearLayout(svc);
        confirmCard.setOrientation(LinearLayout.VERTICAL);
        confirmCard.setPaddingRelative(dp(12), dp(10), dp(12), dp(10));
        confirmCard.setBackground(rounded(Ui.CARD, 18, Theme.withAlpha(Ui.ACCENT, 0x73), 1));
        confirmLabel = new TextView(svc);
        confirmLabel.setText(R.string.card_label_approval);
        confirmLabel.setLetterSpacing(0.06f);
        confirmLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        confirmLabel.setTextColor(Ui.ACCENT_TEXT);
        confirmLabel.setTypeface(Ui.sans(svc, 600));
        // a card on its own has no header with the panel's X: its own one hides the panel, the card waits in the pill
        LinearLayout labelRow = new LinearLayout(svc);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        labelRow.addView(confirmLabel, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        cardHide = toolIcon(R.drawable.ms_close, svc.getString(R.string.bubble_close), Ui.MUTED, v -> collapse());
        cardHide.setVisibility(View.GONE);
        labelRow.addView(cardHide, new LinearLayout.LayoutParams(dp(36), dp(36)));
        confirmCard.addView(labelRow);
        confirmText = new TextView(svc);
        confirmText.setTextColor(Ui.TEXT);
        confirmText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        confirmText.setPaddingRelative(0, dp(6), 0, dp(10));
        // long texts and a question's answers scroll inside the card, so the card's buttons and the composer
        // always stay in the panel, landscape included (cardRoom)
        ScrollView cs = new ScrollView(svc) {
            @Override
            protected void onMeasure(int w, int h) {
                // smaller while the user types an answer or change, so the text field stays above the keyboard
                float cap = changing ? 0.12f : 0.5f;
                int most = Math.min((int) (screen().height() * cap), cardRoom);
                super.onMeasure(w, MeasureSpec.makeMeasureSpec(most, MeasureSpec.AT_MOST));
            }
        };
        cardScroll = cs;
        LinearLayout body = new LinearLayout(svc);
        body.setOrientation(LinearLayout.VERTICAL);
        body.addView(confirmText);
        // a question's answers, one button each (filled in by showCard)
        confirmOptions = new LinearLayout(svc);
        confirmOptions.setOrientation(LinearLayout.VERTICAL);
        body.addView(confirmOptions, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        cs.addView(body);
        confirmCard.addView(cs, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        // a notification rule's countdown: the card approves itself when it runs out; a tap stops it
        countdownRow = new LinearLayout(svc);
        countdownRow.setOrientation(LinearLayout.VERTICAL);
        countdownRow.setPaddingRelative(0, 0, 0, dp(10));
        countdownBar = new android.widget.ProgressBar(svc, null, android.R.attr.progressBarStyleHorizontal);
        countdownBar.setMax(1000);
        countdownBar.setProgressTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT));
        countdownBar.setProgressBackgroundTintList(android.content.res.ColorStateList.valueOf(Ui.CARD2));
        countdownRow.addView(countdownBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(6)));
        countdownText = new TextView(svc);
        countdownText.setTextColor(Ui.MUTED);
        countdownText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        countdownText.setTypeface(Ui.sans(svc, 500));
        countdownText.setPaddingRelative(0, dp(6), 0, 0);
        countdownRow.addView(countdownText);
        countdownRow.setOnClickListener(v -> stopCountdown());
        countdownRow.setVisibility(View.GONE);
        confirmCard.addView(countdownRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout row = new FitRow(svc, dp(8)); // (stacked when the buttons don't fit: issue #69)
        confirmRow = row;
        row.setGravity(Gravity.END);
        Button deny = actionButton(svc.getString(R.string.card_deny), Ui.ERR_SOFT);
        confirmDeny = deny;
        deny.setTextColor(Ui.ERR);
        deny.setOnClickListener(v -> answerConfirm(false));
        // Change: the user types or says what to change, and the agent gets that back instead of a yes/no
        Button change = actionButton(svc.getString(R.string.card_change), Ui.CARD);
        confirmChange = change;
        change.setTextColor(Ui.TEXT);
        change.setOnClickListener(v -> startChange());
        Button approve = actionButton(svc.getString(R.string.card_approve), Ui.ACCENT);
        confirmApprove = approve;
        approve.setOnClickListener(v -> answerConfirm(true));
        // a question's "Type my own answer…" shares the bottom row with Skip, so it takes no row of its own
        confirmOwn = optionButton(svc.getString(R.string.card_type_own_answer), true, v -> startChange());
        LinearLayout.LayoutParams ownLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 2);
        ownLp.setMarginEnd(dp(8));
        confirmOwn.setVisibility(View.GONE);
        row.addView(confirmOwn, ownLp);
        // the three share the card's width, as on the chat screen (right-aligned, they left a gap on the left)
        row.addView(deny, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        LinearLayout.LayoutParams changeLp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        changeLp.setMarginStart(dp(8));
        row.addView(change, changeLp);
        LinearLayout.LayoutParams alp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        alp.setMarginStart(dp(8));
        row.addView(approve, alp);
        confirmCard.addView(row, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        confirmCard.setVisibility(View.GONE);
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        clp.bottomMargin = dp(8);
        panel.addView(confirmCard, clp);

        // composer: one pill with the text field, a mic and a round send button (like the chat screen)
        // the message box, as on the chat screen: the text on top, and under it a bar with attach, the model chip, paste,
        // live voice, the mic and send
        LinearLayout box = new LinearLayout(svc);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPaddingRelative(dp(8), dp(6), dp(8), dp(6));
        box.setBackground(rounded(Ui.CARD, 18, Ui.OUTLINE, 1));

        // Codex / Claude Code style minimal top meta line: quota + answer toggle + close (also draggable)
        padBar = new PadDragBar();
        padBar.setGravity(Gravity.CENTER_VERTICAL);
        padBar.setPaddingRelative(dp(4), 0, 0, dp(2));

        quotaBadge = Ui.single(Ui.monoText(svc, "", 11, Ui.TEXT));
        quotaBadge.setBackground(rounded(0x22FFFFFF, 8, 0, 0));
        quotaBadge.setPaddingRelative(dp(7), dp(2), dp(7), dp(2));
        quotaBadge.setOnClickListener(v -> showQuotaPanel());
        FrameLayout quotaWrap = new FrameLayout(svc);
        quotaWrap.addView(quotaBadge, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT,
                Gravity.START | Gravity.CENTER_VERTICAL));
        LinearLayout.LayoutParams qwp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        qwp.setMarginEnd(dp(4));
        padBar.addView(quotaWrap, qwp);

        answerToggleBtn = Ui.single(Ui.text(svc, "对话 ▾", 11, Ui.MUTED));
        answerToggleBtn.setPaddingRelative(dp(6), dp(2), dp(6), dp(2));
        answerToggleBtn.setOnClickListener(v -> setAnswerVisible(!answerVisible));
        padBar.addView(answerToggleBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        ImageButton padClose = Ui.iconButton(svc, R.drawable.ms_close, svc.getString(R.string.bubble_close), Ui.MUTED);
        padClose.setFocusable(false);
        padClose.setFocusableInTouchMode(false);
        padClose.setOnClickListener(v -> collapse());
        LinearLayout.LayoutParams pclp = new LinearLayout.LayoutParams(dp(24), dp(24));
        pclp.setMarginStart(dp(2));
        padBar.addView(padClose, pclp);
        padBar.setVisibility(View.GONE);
        box.addView(padBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Pending attachments strip (screenshots & picked images/files)
        pendingStrip = new LinearLayout(svc);
        pendingStrip.setOrientation(LinearLayout.HORIZONTAL);
        pendingStrip.setGravity(Gravity.CENTER_VERTICAL);
        pendingStrip.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
        pendingStrip.setVisibility(View.GONE);
        android.widget.HorizontalScrollView pendingScroll = new android.widget.HorizontalScrollView(svc);
        pendingScroll.setHorizontalScrollBarEnabled(false);
        pendingScroll.addView(pendingStrip);
        box.addView(pendingScroll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Hidden by default to keep Codex/Claude Code clean minimal composer look
        quickRow = new LinearLayout(svc);
        quickRow.setVisibility(View.GONE);
        box.addView(quickRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout inputRow = new LinearLayout(svc);
        inputRow.setGravity(Gravity.CENTER_VERTICAL);
        inputRow.setMinimumHeight(dp(38));
        // Screenshot button: tap = full-screen capture to attachments, long-press = drag-to-crop region to attachments (never auto-sends)
        shotBtn = new ImageButton(svc);
        shotBtn.setImageResource(R.drawable.ms_photo_camera);
        shotBtn.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.MUTED));
        shotBtn.setContentDescription("短按截全屏，长按框选");
        shotBtn.setScaleType(ImageView.ScaleType.CENTER);
        shotBtn.setBackground(circle(0x18FFFFFF, 0, 0));
        shotBtn.setFocusable(false);
        shotBtn.setOnClickListener(v -> captureScreenToComposer(false, null));
        shotBtn.setOnLongClickListener(v -> {
            startCropScreenshot();
            return true;
        });
        LinearLayout.LayoutParams shotLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        shotLp.setMarginEnd(dp(6));
        inputRow.addView(shotBtn, shotLp);
        // Attach button (+): crisp always-visible circular button opening floating [相册照片 | 选择文件 | 框选截屏] popover
        attachBtn = new ImageButton(svc);
        attachBtn.setImageResource(R.drawable.ms_add);
        attachBtn.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
        attachBtn.setContentDescription(svc.getString(R.string.bubble_attach));
        attachBtn.setScaleType(ImageView.ScaleType.CENTER);
        attachBtn.setBackground(circle(Ui.CARD2, Ui.OUTLINE, 1));
        attachBtn.setFocusable(false);
        attachBtn.setOnClickListener(v -> pickAttachmentsInOverlay());
        LinearLayout.LayoutParams attachLp = new LinearLayout.LayoutParams(dp(32), dp(32));
        attachLp.setMarginEnd(dp(4));
        inputRow.addView(attachBtn, attachLp);
        FrameLayout chipBox = new FrameLayout(svc);
        chipBox.addView(modelChip, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT,
                FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER_VERTICAL | Gravity.START));
        LinearLayout.LayoutParams cbp = new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1);
        cbp.setMarginStart(dp(2));
        cbp.setMarginEnd(dp(4));
        inputRow.addView(chipBox, cbp);
        RichEditText field = new RichEditText(svc);
        field.onImages(this::pasteImages); // from the keyboard's clipboard, say (issue #6)
        field.setEnterSends(true);
        input = field;
        input.setHint(svc.getString(R.string.bubble_input_hint, "Buddy"));
        input.setHintTextColor(Ui.MUTED);
        input.setTextColor(Ui.TEXT);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setTypeface(Ui.sans(svc, 400));
        input.setMaxLines(4);
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE
                | InputType.TYPE_TEXT_FLAG_CAP_SENTENCES | InputType.TYPE_TEXT_FLAG_AUTO_CORRECT);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setOnEditorActionListener((v, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER
                        && event.getAction() == KeyEvent.ACTION_DOWN && !event.isShiftPressed() && !event.isCtrlPressed())) {
                send();
                return true;
            }
            return false;
        });
        input.setPaddingRelative(dp(6), dp(6), dp(6), dp(6));
        input.setBackground(null);
        // Bluetooth keyboard shortcut: Enter sends, Shift+Enter inserts newline
        input.setOnKeyListener((v, keyCode, event) -> {
            noteInputActivity();
            // Backspace (held or released) on an empty field: swallow it so it never becomes Back
            if ((keyCode == KeyEvent.KEYCODE_DEL || keyCode == KeyEvent.KEYCODE_FORWARD_DEL) && input.length() == 0) return true;
            if (keyCode == KeyEvent.KEYCODE_ENTER && !event.isShiftPressed() && !event.isCtrlPressed()) {
                if (event.getAction() == KeyEvent.ACTION_DOWN) send();
                return true;
            }
            return false;
        });
        input.setOnFocusChangeListener((v, has) -> {
            if (has) {
                dismissAttachPopup();
                if (modelPopupCard != null) dismissModelPopup();
                if (padMode() && pickingQuota) closePicker();
            }
            refit();
            updatePaste();
        });
        root.getViewTreeObserver().addOnWindowFocusChangeListener(has -> {
            refit();
            updatePaste();
        });
        LinearLayout.LayoutParams inpLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        inpLp.bottomMargin = dp(4);
        box.addView(input, inpLp);
        View inputDivider = new View(svc);
        inputDivider.setBackgroundColor(Theme.withAlpha(Ui.OUTLINE, 0x88));
        LinearLayout.LayoutParams idLp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1));
        idLp.bottomMargin = dp(4);
        box.addView(inputDivider, idLp);
        // Android shows no Copy/Paste menu in an overlay window: a Paste button shows while something is copied
        paste = Ui.iconButton(svc, R.drawable.ms_content_paste, svc.getString(R.string.bubble_paste), Ui.MUTED);
        paste.setOnClickListener(v -> pasteClip());
        paste.setVisibility(View.GONE);
        inputRow.addView(paste, new LinearLayout.LayoutParams(dp(34), dp(34)));
        svc.getSystemService(ClipboardManager.class).addPrimaryClipChangedListener(() -> input.post(this::updatePaste));
        // holding the field would select a word with handles, which misbehave over the keyboard in an overlay
        input.setLongClickable(false);
        // live voice (Codex chats, see CodexLive): shown by paintLive for the chat on screen
        live = Ui.iconButton(svc, R.drawable.ms_graphic_eq, svc.getString(R.string.live_option), Ui.MUTED);
        live.setOnClickListener(v -> startLive());
        live.setVisibility(View.GONE);
        inputRow.addView(live, new LinearLayout.LayoutParams(dp(34), dp(34)));
        mic = new ImageButton(svc);
        mic.setFocusable(false);
        mic.setImageResource(R.drawable.ms_mic);
        mic.setContentDescription(svc.getString(R.string.bubble_talk));
        mic.setScaleType(ImageView.ScaleType.CENTER);
        mic.setOnClickListener(v -> toggleMic());
        inputRow.addView(mic, new LinearLayout.LayoutParams(dp(34), dp(34)));
        mic.setBackground(null); // idle look; micIdle() needs the current chat, which isn't loaded yet
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.MUTED));
        final ImageButton send = new ImageButton(svc);
        send.setFocusable(false);
        send.setImageResource(R.drawable.ms_arrow_upward);
        send.setContentDescription(svc.getString(R.string.bubble_send));
        send.setScaleType(ImageView.ScaleType.CENTER);
        send.setOnClickListener(v -> send());
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(dp(34), dp(34));
        slp.setMarginStart(dp(4));
        inputRow.addView(send, slp);
        Runnable paintSend = () -> {
            boolean has = input.getText().toString().trim().length() > 0 || !pendingAttachments.isEmpty();
            send.setBackground(circle(has ? Ui.ACCENT : Ui.CARD2, 0, 0));
            send.setImageTintList(android.content.res.ColorStateList.valueOf(has ? Ui.ON_ACCENT : Ui.MUTED));
        };
        paintSendBtn = paintSend;
        paintSend.run();
        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence x, int a, int b, int c) {
                noteInputActivity();
            }

            @Override
            public void onTextChanged(CharSequence x, int a, int b, int c) {
                noteInputActivity();
            }

            @Override
            public void afterTextChanged(android.text.Editable e) {
                noteInputActivity();
                paintSend.run();
                if (!restoringDraft) persistOverlayDraft();
            }
        });
        box.addView(inputRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(box, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        composer = box;
        voiceBar = new VoiceBar(svc, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                Voice.stopListening();
            }

            @Override
            public void send() {
                Voice.finishListening();
            }
        });
        voiceBar.setVisibility(View.GONE);
        panel.addView(voiceBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        liveBar = new VoiceBar(svc, new VoiceBar.Actions() {
            @Override
            public void cancel() {
                CodexLive.end(null);
            }

            @Override
            public void send() {
            }
        }, true);
        liveBar.setVisibility(View.GONE);
        panel.addView(liveBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
        CodexLive.addUi(new CodexLive.Ui() {
            @Override
            public void onLevel(float level) {
                if (CodexLive.on(sessions.current)) liveBar.level(level);
            }

            @Override
            public void onLine(String text) {
                if (CodexLive.on(sessions.current)) liveBar.setHeard(text);
            }

            @Override
            public void onStatus(String status) {
                if (CodexLive.on(sessions.current)) liveBar.setLiveStatus(status);
                else paintLive(); // ended: the composer comes back at once
            }
        });
    }

    private LinearLayout composer;
    private VoiceBar voiceBar;
    /** Live voice: the button in the composer, and the bar in its place during a call in the chat on screen. */
    private ImageButton live;
    private VoiceBar liveBar;
    /** A live voice call was on when the bubble last decided whether it shows. */
    private boolean liveUp;

    /** The live button for Codex chats, and the live bar instead of the composer while this chat has the call. */
    private void paintLive() {
        if (root != null && CodexLive.on() != liveUp) applyEnabled(); // a call began or ended: the bubble stays up for it (see there)
        if (liveBar == null) return;
        Sessions.Session ses = sessions.current;
        live.setVisibility(CodexLive.available(svc, ses) ? View.VISIBLE : View.GONE);
        boolean on = CodexLive.on(ses) && !showingList;
        boolean shown = liveBar.getVisibility() == View.VISIBLE;
        if (on) {
            if (!shown) {
                if (voiceBar.getVisibility() == View.VISIBLE) Voice.stopListening();
                liveBar.begin(null);
                hideKeyboard();
            }
            liveBar.setLiveStatus(CodexLive.statusText());
            liveBar.since(System.currentTimeMillis() - (android.os.SystemClock.elapsedRealtime() - CodexLive.started()));
            liveBar.setVisibility(View.VISIBLE);
            voiceBar.setVisibility(View.GONE);
            composer.setVisibility(View.GONE);
        } else if (shown) {
            liveBar.setVisibility(View.GONE);
            composer.setVisibility((showingList && !padMode()) ? View.GONE : View.VISIBLE);
        }
    }

    /** The live button: talk with this chat's Codex out loud (see CodexLive). */
    private void startLive() {
        if (!Voice.micAllowed(svc)) {
            // only an activity can ask for the microphone permission
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            svc.startActivity(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return;
        }
        String err = CodexLive.start(svc, sessions.current);
        if (err != null) toast(err);
        paintLive();
    }

    private void showVoiceBar(boolean on) {
        if (on) voiceBar.begin(null);
        voiceBar.setVisibility(on ? View.VISIBLE : View.GONE);
        composer.setVisibility(on ? View.GONE : View.VISIBLE);
    }

    private void applyCollapsedParams() {
        Rect screen = screen();
        int[] pos = Prefs.bubblePos(svc);
        boolean right = pos[0] != 0;
        lp.width = WindowManager.LayoutParams.WRAP_CONTENT;
        lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
        // Anchor to the nearest edge so the status pill grows toward the middle of the screen.
        lp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
        collapsed.setLayoutDirection(right ? View.LAYOUT_DIRECTION_RTL : View.LAYOUT_DIRECTION_LTR);
        lp.x = dp(6);
        lp.y = Math.max(dp(40), Math.min(pos[1], screen.height() - dp(120)));
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE
                | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
                | (passThrough ? WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE : 0);
    }

    /** Called when windows change; keeps the expanded panel above the on-screen keyboard. */
    /**
     * Keep the panel above the keyboard frame by frame: the window gets the keyboard's height as it
     * slides (insets animation), so the panel shrinks with it instead of jumping afterwards.
     */
    private void followKeyboard() {
        root.setWindowInsetsAnimationCallback(new android.view.WindowInsetsAnimation.Callback(
                android.view.WindowInsetsAnimation.Callback.DISPATCH_MODE_STOP) {
            @Override
            public android.view.WindowInsets onProgress(android.view.WindowInsets insets,
                                                         java.util.List<android.view.WindowInsetsAnimation> running) {
                if (!padMode()) applyIme(insets); // avoid per-frame WindowManager IPC lag in split Pad mode
                return insets;
            }
        });
        root.setOnApplyWindowInsetsListener((v, insets) -> {
            applyIme(insets);
            return insets;
        });
    }

    /** The keyboard's height as the window last reported it (0: hidden, or not reported). */
    private int insetIme;
    /**
     * How much the keyboard covered the panel when it was last up, per orientation and panel size (0: not seen yet),
     * and until when (uptimeMillis) that much room stays for a keyboard the panel just asked for (issue #7).
     */
    private final int[] lastKeyboard = new int[4];
    private long keyboardDue;
    private final Runnable keyboardLate = this::fitKeyboard;

    private int keyboardSlot() {
        Rect sc = screen();
        return (sc.width() > sc.height() ? 2 : 0) + ("compact".equals(Prefs.panelSize(svc)) ? 1 : 0);
    }

    private void applyIme(android.view.WindowInsets insets) {
        insetIme = insets.getInsets(android.view.WindowInsets.Type.ime()).bottom;
        fitKeyboard();
    }

    /** Where the accessibility service sees the keyboard's top (0: no keyboard). */
    void onKeyboardTop(int top) {
        if (top == imeTop) return;
        imeTop = top;
        fitKeyboard();
        // focus may still be settling (the panel just opened): check again shortly
        root.removeCallbacks(lateFit);
        if (top > 0) root.postDelayed(lateFit, 350);
    }

    private final Runnable lateFit = this::fitKeyboard;

    /**
     * Keep the composer above the keyboard: pad the open panel by the keyboard's height. The window's own
     * insets slide it smoothly, but they come late (or not at all) over some apps, so the keyboard's position
     * on screen counts too (only for Buddy's own text field, not when another app's is focused).
     */
    private boolean padMode() {
        Rect sc = screen();
        return !cardOnly && sc.width() > sc.height() && sc.width() >= dp(640);
    }

    private boolean hasHardwareKeyboard() {
        android.content.res.Configuration cfg = svc.getResources().getConfiguration();
        if (cfg.keyboard != android.content.res.Configuration.KEYBOARD_NOKEYS
                && cfg.hardKeyboardHidden == android.content.res.Configuration.HARDKEYBOARDHIDDEN_NO) return true;
        // Bluetooth / Pad keyboards that HyperOS doesn't report in the configuration
        try {
            for (int id : android.view.InputDevice.getDeviceIds()) {
                android.view.InputDevice d = android.view.InputDevice.getDevice(id);
                if (d == null || d.isVirtual()) continue;
                if (d.getKeyboardType() != android.view.InputDevice.KEYBOARD_TYPE_ALPHABETIC) continue;
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !d.isExternal()) continue;
                return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    private void fitKeyboard() {
        if (!expanded || passThrough) return;
        boolean hwKb = hasHardwareKeyboard();
        int slot = keyboardSlot();
        if (padMode()) {
            // Keep the conversation readable above the soft keyboard; stack.onMeasure clamps its height
            // strictly to the remaining room above the IME so the composer is never pushed off-screen.
            if (root.getPaddingBottom() != 0) root.setPaddingRelative(0, 0, 0, 0);
            syncPadPanelVisibility(answerVisible ? View.VISIBLE : View.GONE);
            if (root != null) root.requestLayout();
            if (pinned && scroll != null && scroll.isShown()) scrollToEnd();
            return;
        }
        int kb = insetIme;
        if (!hwKb && imeTop > 0 && input != null && input.hasFocus() && root.hasWindowFocus()) {
            int[] loc = new int[2];
            root.getLocationOnScreen(loc);
            kb = Math.max(kb, loc[1] + root.getHeight() - imeTop);
        }
        if (!hwKb) {
            if (SystemClock.uptimeMillis() < keyboardDue) kb = Math.max(kb, lastKeyboard[slot]);
            else if (kb > 0) lastKeyboard[slot] = kb;
        }
        // Never allow bottom padding to squish the panel to less than 180dp visible height (fixes BT keyboard vanish bug).
        int maxPad = root.getHeight() > dp(220) ? root.getHeight() - dp(180) : Math.max(0, usable().height() / 2);
        int pad = kb > 0 ? Math.min(maxPad, Math.max(0, kb - (cardOnly ? lp.y : 0)) + dp(8)) : 0;
        if (headButtons != null) headButtons.setVisibility(pad > 0 ? View.GONE : View.VISIBLE);
        if (root.getPaddingBottom() != pad) {
            root.setPaddingRelative(0, 0, 0, pad);
            followEnd();
        }
    }

    /** Buddy's text field or window gained or lost focus: check the composer is above the keyboard. */
    private void refit() {
        root.removeCallbacks(lateFit);
        root.postDelayed(lateFit, 350);
    }

    private int padPanelWidth(Rect usable) {
        int maxW = Math.max(dp(280), usable.width() - dp(24));
        if (dragPadPanelW > 0) return Math.min(maxW, Math.max(dp(280), dragPadPanelW));
        int pct = Prefs.padWidthPct(svc);
        return Math.min(maxW, Math.max(dp(280), usable.width() * pct / 100));
    }

    private int padComposerWidth(Rect usable) {
        int pct = Prefs.padComposerWidthPct(svc);
        int maxW = Math.max(dp(260), usable.width() - dp(24));
        return Math.min(maxW, Math.max(dp(260), usable.width() * pct / 100));
    }

    private int padWindowWidth(Rect usable) {
        int compW = padComposerWidth(usable);
        boolean panelShown = answerVisible || showingList || pendingConfirm != null;
        if (panel != null && panel.getParent() != null && panel.getVisibility() == View.GONE
                && !showingList && pendingConfirm == null) {
            panelShown = false;
        }
        return panelShown ? Math.max(padPanelWidth(usable), compW) : compW;
    }

    private int padCardHeight(Rect usable) {
        int maxH = Math.max(dp(140), usable.height() - dp(32));
        if (dragPadPanelH > 0) return Math.min(maxH, Math.max(dp(140), dragPadPanelH));
        int pct = Prefs.padHeightPct(svc);
        return Math.max(dp(180), usable.height() * pct / 100);
    }

    private int padDefaultX() {
        return dp(18);
    }

    private int padDefaultY() {
        return dp(14);
    }

    private void clampPadLp(Rect usable) {
        int winW = lp.width > 0 ? lp.width : padWindowWidth(usable);
        int winH = root != null && root.getHeight() > 0 ? root.getHeight() : dp(120);
        int maxX = Math.max(dp(6), usable.width() - winW - dp(6));
        int maxY = Math.max(dp(6), usable.height() - winH - dp(6));
        lp.x = Math.max(dp(6), Math.min(maxX, lp.x));
        lp.y = Math.max(dp(6), Math.min(maxY, lp.y));
    }

    private void applyExpandedParams() {
        Rect usable = usable();
        if (padMode()) {
            // Single draggable, resizable translucent glass overlay (NO FLAG_BLUR_BEHIND so screen behind stays crisp).
            lp.width = padWindowWidth(usable);
            lp.height = WindowManager.LayoutParams.WRAP_CONTENT;
            lp.gravity = Gravity.BOTTOM | Gravity.END;
            int savedXdp = Prefs.padOverlayXdp(svc);
            int savedYdp = Prefs.padOverlayYdp(svc);
            lp.x = savedXdp >= 0 ? dp(savedXdp) : padDefaultX();
            lp.y = savedYdp >= 0 ? dp(savedYdp) : padDefaultY();
            clampPadLp(usable);
            lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                    | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                    | ((passThrough || isOverlayModalOpen())
                        ? (WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | (isOverlayModalOpen() ? WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE : 0))
                        : 0);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.setBlurBehindRadius(0);
            lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE;
            return;
        }
        // between the status bar and the navigation bar: an accessibility overlay is drawn above the navigation
        // bar, so a panel reaching into it hid Back, Home and Recents with 3-button navigation (issue #1)
        android.graphics.Insets edges = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsets(android.view.WindowInsets.Type.systemGestures());
        boolean compact = "compact".equals(Prefs.panelSize(svc));
        int side = compact ? Math.max(Math.max(edges.left, edges.right) + dp(8), usable.width() / 8) : 0;
        lp.width = usable.width() - 2 * side;
        lp.height = cardOnly ? WindowManager.LayoutParams.WRAP_CONTENT : Math.max(dp(220), usable.height() - dp(8) - dp(8));
        lp.gravity = Gravity.TOP | Gravity.CENTER_HORIZONTAL;
        lp.x = 0;
        lp.y = dp(8);
        if (cardOnly) {
            lp.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
            lp.y = screen().bottom - usable.bottom + dp(8);
        }
        lp.flags = WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL
                | WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH
                | ((passThrough || isOverlayModalOpen())
                    ? (WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE | (isOverlayModalOpen() ? WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE : 0))
                    : 0)
                | dimFlags();
        lp.dimAmount = 0.45f;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) lp.setBlurBehindRadius(dp(16));
        lp.softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING;
    }

    /**
     * "compact" in portrait looks like a messenger's chat heads: Buddy's face above the panel, Close and Open in the
     * app below it, and the screen behind dimmed. Only the look: the window stays clear of the screen edges, and a
     * touch outside it still reaches the app behind, so side gestures keep working (issue #3).
     */
    private boolean heads() {
        Rect sc = screen();
        return "compact".equals(Prefs.panelSize(svc)) && sc.height() > sc.width();
    }

    /** The open chat heads dim (and, where the phone can, blur) what's behind; never while an agent looks or acts. */
    private int dimFlags() {
        if (!expanded || passThrough || !heads()) return 0;
        int f = WindowManager.LayoutParams.FLAG_DIM_BEHIND;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && wm.isCrossWindowBlurEnabled()) {
            f |= WindowManager.LayoutParams.FLAG_BLUR_BEHIND;
        }
        return f;
    }

    /** The screen behind is dimmed now (an agent's screenshot waits for that to go). */
    boolean dimming() {
        return (lp.flags & WindowManager.LayoutParams.FLAG_DIM_BEHIND) != 0;
    }

    /** Puts the panel in the window: split into two windows in Pad mode, or unified on phones. */
    private void placePanel() {
        boolean pad = padMode();
        boolean heads = !pad && heads();
        dismissModelPopup();
        padPopupSlot = null;
        if (panel.getParent() != null) ((android.view.ViewGroup) panel.getParent()).removeView(panel);
        if (composer.getParent() != null) ((android.view.ViewGroup) composer.getParent()).removeView(composer);
        if (voiceBar.getParent() != null) ((android.view.ViewGroup) voiceBar.getParent()).removeView(voiceBar);
        if (liveBar.getParent() != null) ((android.view.ViewGroup) liveBar.getParent()).removeView(liveBar);
        root.removeAllViews();
        if (padBar != null) padBar.setVisibility(pad ? View.VISIBLE : View.GONE);
        if (quickRow != null) quickRow.setVisibility(View.GONE);
        if (alphaBtn != null) alphaBtn.setVisibility(pad ? View.VISIBLE : View.GONE);
        expandIcon.setVisibility(heads ? View.GONE : View.VISIBLE);
        closeIcon.setVisibility(heads ? View.GONE : View.VISIBLE);
        headButtons = null;
        if (pad) {
            Rect u = usable();
            int panelW = padPanelWidth(u);
            int compW = padComposerWidth(u);
            // Single vertical stack anchored by bottom-right offsets (draggable & corner-resizable):
            // Measures the bottom composer FIRST and strictly clamps the upper card height to the
            // remaining room above the keyboard so the composer can NEVER be pushed off-screen.
            LinearLayout stack = new LinearLayout(svc) {
                @Override
                protected void onMeasure(int w, int h) {
                    Rect uNow = usable();
                    int pW = padPanelWidth(uNow);
                    int cW = padComposerWidth(uNow);
                    int kbSafe = (!hasHardwareKeyboard() && insetIme > dp(80)) ? insetIme : 0;
                    int trueRoom = Math.max(dp(96), uNow.height() - kbSafe - lp.y - dp(16));
                    int maxH = Math.max(dp(96), Math.min(uNow.height() - dp(24), trueRoom));
                    int availH = MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED
                            ? maxH : Math.min(MeasureSpec.getSize(h), maxH);
                    int bottomH = 0;
                    for (int i = 0; i < getChildCount(); i++) {
                        View c = getChildAt(i);
                        if (c == padPanelWrap || c.getVisibility() == GONE) continue;
                        LinearLayout.LayoutParams cp = (LinearLayout.LayoutParams) c.getLayoutParams();
                        cp.width = cW;
                        c.measure(
                                MeasureSpec.makeMeasureSpec(cW, MeasureSpec.EXACTLY),
                                MeasureSpec.makeMeasureSpec(availH, MeasureSpec.AT_MOST));
                        bottomH += c.getMeasuredHeight() + cp.topMargin + cp.bottomMargin;
                    }
                    if (padPanelWrap != null && padPanelWrap.getVisibility() != GONE) {
                        LinearLayout.LayoutParams pp = (LinearLayout.LayoutParams) padPanelWrap.getLayoutParams();
                        pp.width = pW;
                        int wantH = padCardHeight(uNow);
                        int room = availH - bottomH - dp(8);
                        int clamped = room < dp(88) ? 0 : Math.min(wantH, room);
                        pp.height = clamped;
                        pp.bottomMargin = clamped > 0 ? dp(8) : 0;
                    }
                    super.onMeasure(w, h);
                }
            };
            stack.setOrientation(LinearLayout.VERTICAL);
            stack.setGravity(Gravity.END);

            int cardH = padCardHeight(u);
            // Translucent dark glass cards with crisp hairline border (no full-screen blur)
            if (padPanelBg != null) {
                padPanelBg.detach();
                padPanelBg = null;
            }
            if (padComposerBg != null) {
                padComposerBg.detach();
                padComposerBg = null;
            }
            if (Prefs.prismEnabled(svc)) {
                padPanelBg = new PrismDrawables.FacetedCardDrawable(svc, 0xDE11141D, 22, true, false);
                padPanelBg.attachTo(panel);
                panel.setBackground(padPanelBg);
                padComposerBg = new PrismDrawables.FacetedCardDrawable(svc, 0xE6141824, 24, true, true);
                padComposerBg.attachTo(composer);
                padComposerBg.setPrismActive(sessions.current != null && sessions.current.running);
                composer.setBackground(padComposerBg);
            } else {
                panel.setBackground(rounded(0xDE12151E, 22, 0x38FFFFFF, 1));
                composer.setBackground(rounded(0xE6141824, 24, 0x40FFFFFF, 1));
            }
            panel.setAlpha(1f);
            composer.setMinimumHeight(dp(92));

            padPanelWrap = new FrameLayout(svc);
            padPanelWrap.addView(panel, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            padResizeHandle = buildPadResizeHandle();
            padPanelWrap.addView(padResizeHandle, new FrameLayout.LayoutParams(
                    dp(28), dp(28), Gravity.TOP | Gravity.START));

            LinearLayout.LayoutParams cardLp = new LinearLayout.LayoutParams(panelW, cardH);
            cardLp.gravity = Gravity.END;
            cardLp.bottomMargin = dp(8);
            stack.addView(padPanelWrap, cardLp);

            padPopupSlot = new FrameLayout(svc);
            padPopupSlot.setVisibility(View.GONE);
            LinearLayout.LayoutParams pslp = new LinearLayout.LayoutParams(
                    compW, LinearLayout.LayoutParams.WRAP_CONTENT);
            pslp.gravity = Gravity.END;
            pslp.bottomMargin = dp(8);
            stack.addView(padPopupSlot, pslp);

            LinearLayout.LayoutParams compLp = new LinearLayout.LayoutParams(compW, LinearLayout.LayoutParams.WRAP_CONTENT);
            compLp.gravity = Gravity.END;
            stack.addView(composer, compLp);
            LinearLayout.LayoutParams voiceLp = new LinearLayout.LayoutParams(compW, LinearLayout.LayoutParams.WRAP_CONTENT);
            voiceLp.gravity = Gravity.END;
            stack.addView(voiceBar, voiceLp);
            LinearLayout.LayoutParams liveLp = new LinearLayout.LayoutParams(compW, LinearLayout.LayoutParams.WRAP_CONTENT);
            liveLp.gravity = Gravity.END;
            stack.addView(liveBar, liveLp);
            root.addView(stack, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));

            applyPadOpacity();
            updateAlphaButton();
            setAnswerVisible(answerVisible);
            updateQuotaBadge();
            return;
        }
        padPanelWrap = null;
        padResizeHandle = null;
        if (panel != null) panel.setAlpha(1f);
        if (composer != null) composer.setAlpha(1f);
        panel.addView(composer, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(voiceBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        panel.addView(liveBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        if (!heads) {
            root.addView(panel, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                    FrameLayout.LayoutParams.MATCH_PARENT));
            return;
        }
        LinearLayout col = new LinearLayout(svc);
        col.setOrientation(LinearLayout.VERTICAL);
        ImageView head = new ImageView(svc);
        Face.set(head, R.drawable.bubble_face);
        head.setContentDescription(svc.getString(R.string.bubble_close));
        head.setOnClickListener(v -> collapse());
        LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(dp(52), dp(52));
        hp.gravity = Gravity.CENTER_HORIZONTAL;
        hp.bottomMargin = dp(10);
        col.addView(head, hp);
        col.addView(panel, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));
        LinearLayout buttons = new LinearLayout(svc);
        buttons.addView(headButton(svc.getString(R.string.bubble_close), v -> collapse()));
        buttons.addView(new View(svc), new LinearLayout.LayoutParams(0, 1, 1));
        buttons.addView(headButton(svc.getString(R.string.bubble_open_in_app), v -> openInApp(false)));
        LinearLayout.LayoutParams bp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        bp.topMargin = dp(12);
        col.addView(buttons, bp);
        headButtons = buttons;
        root.addView(col);
    }

    private Button headButton(String label, View.OnClickListener l) {
        Button b = actionButton(label, Ui.CARD2);
        b.setBackground(rounded(Ui.CARD2, 24, Ui.OUTLINE, 1));
        b.setPaddingRelative(dp(20), dp(10), dp(20), dp(10));
        b.setOnClickListener(l);
        return b;
    }

    /**
     * Where the system puts the panel's window differs by phone and orientation (in landscape it can start at the
     * top of the screen instead of under the status bar, leaving a gap at the bottom): once it's placed, a full-height
     * panel is made to end just above the navigation bar.
     */
    private void fitPanelHeight() {
        if (padMode()) return;
        root.getViewTreeObserver().addOnGlobalLayoutListener(new android.view.ViewTreeObserver.OnGlobalLayoutListener() {
            @Override
            public void onGlobalLayout() {
                root.getViewTreeObserver().removeOnGlobalLayoutListener(this);
                if (!expanded || cardOnly) return; // a card on its own takes the room it needs
                int[] loc = new int[2];
                root.getLocationOnScreen(loc);
                int h = Math.max(dp(220), usable().bottom - dp(8) - loc[1]);
                if (Math.abs(h - lp.height) <= 1) return;
                lp.height = h;
                wm.updateViewLayout(root, lp);
            }
        });
    }

    /** Panel size settings changed in Settings: apply immediately if the panel is open. */
    void applyPanelSize() {
        if (!expanded) return;
        placePanel();
        applyExpandedParams();
        try {
            wm.updateViewLayout(root, lp);
        } catch (Exception ignored) {
        }
        fitPanelHeight();
        scrollToEnd();
    }

    /** The screen rotated: size the panel (or place the bubble) for the new orientation. */
    void onRotated() {
        layoutOptions();
        if (expanded) {
            placePanel(); // compact's chat heads are for portrait only
            applyExpandedParams();
        } else {
            applyCollapsedParams();
        }
        wm.updateViewLayout(root, lp);
        updateThumb();
        if (expanded) {
            fitPanelHeight();
            scrollToEnd();
        }
    }

    /**
     * The status line is one chat's step or reply: a tap on it or on the face opens that chat, not the one that was
     * open last (a waiting card picks its own chat, see showCard).
     */
    private void selectStatusChat() {
        if (pendingConfirm != null || noteListening || pill.getVisibility() != View.VISIBLE) return;
        if (!input.getText().toString().trim().isEmpty()) return; // a message begun in the open chat stays with it
        Sessions.Session s;
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        if (!svc.paused() && fresh && (controlling ? !activityBrowser : activityBrowser)) { // the line is a tool's step
            s = activityChat == null ? null : sessions.find(activityChat); // (see refreshStatus), null: not a chat's
            Sessions.Session parent = s == null || s.parent.isEmpty() ? null : sessions.find(s.parent);
            if (parent != null) s = parent; // a sub-agent works for its chat
        } else {
            s = hub.pillChat();
        }
        if (s == null || (s == sessions.current && !showingList)) return;
        showingList = false;
        if (s != sessions.current) hub.select(s);
        else renderCurrent();
    }

    void expand() {
        if (expanded) return;
        Sessions.Session call = CodexLive.session(); // during a live call the bubble opens its chat (unless a chat
        if (call != null && call != sessions.current && pendingConfirm == null) hub.select(call); // asks for an OK)
        expanded = true;
        svc.marks().setPanelOpen(true);
        root.setVisibility(View.VISIBLE);
        badge.setVisibility(View.GONE);
        updateThumb();
        placePanel();
        if (sessions.current != null && input.length() == 0 && pendingAttachments.isEmpty()) {
            syncOverlayDraftFromDisk(sessions.current.id);
        }
        // with Back/Home/Recents buttons the keyboard would cover them (it's layered above Buddy's overlay, so
        // above the navigation bar): open it only when the text field is tapped
        boolean keyboard = !padMode() && pendingConfirm == null && !sessions.current.running && !showingList && !navButtons();
        int room = (keyboard && !hasHardwareKeyboard() && !padMode()) ? lastKeyboard[keyboardSlot()] : 0;
        if (room > 0) {
            // room for the keyboard before it slides in, as much as it took last time: it can be slow to say where it
            // is, and the composer would sit under it until then (issue #7)
            keyboardDue = SystemClock.uptimeMillis() + 1200;
            root.setPaddingRelative(0, 0, 0, room + dp(8));
            root.removeCallbacks(keyboardLate);
            root.postDelayed(keyboardLate, 1250); // it didn't come after all: the room goes
        }
        applyExpandedParams();
        Voice.prepare(svc); // so the mic is quick
        wm.updateViewLayout(root, lp);
        recordPadLp();
        fitPanelHeight();
        boolean pad = padMode();
        boolean right = Prefs.bubblePos(svc)[0] != 0;
        View animTarget = (pad && padPanelWrap != null) ? padPanelWrap : panel;
        float targetAlpha = pad ? padOpacityAlpha() : 1f;
        panel.setAlpha(1f);
        animTarget.setPivotX(pad ? lp.width : headButtons != null ? lp.width / 2f : right ? lp.width : 0);
        animTarget.setPivotY(pad ? Math.max(animTarget.getHeight(), dp(120)) : 0);
        animTarget.setScaleX(pad ? 0.94f : 0.85f);
        animTarget.setScaleY(pad ? 0.94f : 0.85f);
        animTarget.setAlpha(0f);
        animTarget.animate().scaleX(1f).scaleY(1f).alpha(targetAlpha)
                .setInterpolator(new OvershootInterpolator(pad ? 0.6f : 0.9f)).setDuration(pad ? 200 : 260).start();
        if (pad) applyPadOpacity();
        resumeReadingPosition();
        root.post(this::registerBack);
        updateViewing();
        if (keyboard) {
            input.requestFocus();
            input.postDelayed(() -> {
                InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
                imm.showSoftInput(input, 0);
            }, 150);
        }
    }

    void collapse() {
        if (!expanded) return;
        rememberReadingPosition();
        persistOverlayDraft();
        dismissModelPopup();
        if (Voice.listening()) Voice.stopListening();
        expanded = false;
        showingList = false;
        picking = false;
        pickingModel = false;
        pickingQuota = false;
        showListMode();
        svc.marks().setPanelOpen(false);
        updateViewing();
        if (sessions.current != null && hub.isDisposableEmpty(sessions.current)) {
            hub.pruneEmptyExcept(null);
        }
        unregisterBack();
        hideKeyboard();
        dismissAttachPopup();
        keyboardDue = 0;
        root.removeCallbacks(keyboardLate);
        dragPadPanelW = -1;
        dragPadPanelH = -1;
        resetPadLpRecord();
        if (padPanelBg != null) padPanelBg.setPrismActive(false);
        if (padComposerBg != null) padComposerBg.setPrismActive(false);
        padPanelWrap = null;
        padResizeHandle = null;
        root.removeAllViews();
        root.setPaddingRelative(0, 0, 0, 0);
        root.addView(collapsed);
        applyCollapsedParams();
        wm.updateViewLayout(root, lp);
        applyEnabled();
        popIn();
        if (themeDirty) restyle();
    }

    private boolean themeDirty;

    /** Appearance changed: rebuild the panel now, or on the next collapse if it's open. */
    void applyTheme() {
        themeDirty = true;
        if (!expanded) restyle();
    }

    private void restyle() {
        themeDirty = false;
        if (expanded) rememberReadingPosition();
        if (Voice.listening()) Voice.stopListening();
        CharSequence draft = input.getText();
        buildPanel();
        input.setText(draft);
        pill.setTextColor(Ui.TEXT);
        pill.setTypeface(Ui.sans(svc, 500));
        pill.setBackground(rounded(Ui.BG, 18, Ui.ACCENT, 1));
        thumb.restyle();
        renderedFor = null;
        if (showingList) renderSessionList();
        renderCurrent();
    }

    /** Recents or Home opened (the launcher came to the front): fold the panel back into the bubble. */
    void onLauncherShown() {
        if (expanded && pendingConfirm == null && !isOverlayModalOpen() && SystemClock.uptimeMillis() - lastInputAt > 2000) collapse();
    }

    /** The bubble can be turned off in the app; it then only appears for approval cards. */
    void applyEnabled() {
        if (locked && expanded && pendingConfirm == null) collapse();
        // paused, it stays up (its pill resumes), unless the user dragged it onto ✕ during this pause (issue #72): then
        // the hidden-bubble notification has Resume and brings it back; left alone, the pause times out and the task stops
        // in Buddy's own screens it keeps out of the way (issue #73, "Hide while Buddy is open"). That takes away only
        // the two reasons that are about no one waiting: the bubble being switched on, and an agent operating the phone.
        // The second on purpose: Buddy is in front then, its chat shows each step, the "using your phone" notification
        // keeps its Stop, and touches inside Buddy never pause a task anyway (BuddyService.onScreenTouched), so nothing
        // of the pause flow hangs on the bubble there; the moment the agent opens another app it is back. A card or a
        // question, the open panel, a pause and listening bring or keep it up in Buddy as anywhere else. Not before
        // Buddy's first reply either: until then the setup card and the guide tell the user to tap the bubble. And not
        // during a live voice call, which only its own chat's screen can end otherwise.
        liveUp = CodexLive.on();
        boolean inBuddy = Screen.anyOpen() && Prefs.bubbleHideInApp(svc) && Prefs.hadReply(svc) && !noteListening && !liveUp;
        // a chat's card while Buddy lists it (the chat list's Waiting rows, or its own chat's inline card): it's there,
        // so no bubble over it (issue #73). A card from outside Buddy has no chat to show it in: the bubble does
        boolean cardListed = pendingConfirm != null && cardChat != null && inBuddy && (MainActivity.shown || hub.onScreen(cardChat));
        boolean show = !locked && (((Prefs.bubbleEnabled(svc) || controlling) && !inBuddy) || expanded
                || (pendingConfirm != null && !cardListed)
                || (svc.paused() && !hiddenInPause) || talkListening); // (it listens: it stays till that's done)
        boolean wasHidden = root.getVisibility() != View.VISIBLE;
        if (isOverlayModalOpen()) {
            root.setVisibility(show ? View.INVISIBLE : View.GONE);
        } else {
            root.setVisibility(show ? View.VISIBLE : View.GONE);
            if (show && wasHidden && !expanded) popIn();
        }
        if (!show) {
            showDismissTarget(false);
            if (locked) stopTalk(); // locked while listening: its waves stayed on screen (issue #71)
        }
        updateThumb();
    }

    private boolean locked, controlling;
    /** Dragged onto ✕ while paused: it stays hidden until this pause ends (see applyEnabled). */
    private boolean hiddenInPause;

    /** An agent is operating the phone: show the bubble (even if hidden) in its "in control" state. */
    void setControlling(boolean on) {
        if (controlling == on) return;
        controlling = on;
        applyEnabled();
        refreshStatus();
    }

    /**
     * Paused or resumed (the hold menu, the pill, or on its own when the user took the phone): the pill and face say
     * so, and the bubble stays up while paused.
     */
    void onPauseChanged() {
        if (!svc.paused()) hiddenInPause = false; // a new pause shows it again
        applyEnabled();
        refreshStatus();
    }

    /** Hide everything on the lock screen; the service calls this on screen off / unlock. */
    void setLocked(boolean on) {
        if (locked == on) return;
        locked = on;
        applyEnabled();
    }

    // ------------------------------------------------- drag-down to dismiss

    // A roomy window (so the grow animation never clips) holding a circle with a drawn ✕.
    // It is added before the bubble's window, so the bubble always stays on top of it.
    private FrameLayout dismissWindow;
    private ImageView dismissCircle;
    private boolean overTarget;

    // Full-screen, untouchable layer behind the target and bubble for the Tesla-coil effect.
    private ArcView arcs;

    private void createArcs() {
        arcs = new ArcView(svc);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        arcs.setVisibility(View.GONE);
        wm.addView(arcs, p);
    }

    private void feedArcs() {
        if (arcs == null || dismissCircle == null) return;
        arcs.setVisibility(View.VISIBLE);
        int[] t = targetCenter();
        arcs.update(lp.x + faceOffX, lp.y + lpToScreenY + faceOffY, t[0], t[1], overTarget);
    }

    /** Let the arcs die down, then hide the layer. */
    private void endArcs(boolean explode) {
        if (arcs == null) return;
        if (explode) arcs.explode();
        else arcs.stop();
        arcs.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (arcs.idle()) arcs.setVisibility(View.GONE);
                else arcs.postDelayed(this, 300);
            }
        }, 300);
    }

    /** The dismiss target drawn as an electrode: dark core and cyan rim; white-blue when Buddy is on it. */
    private GradientDrawable electrode(boolean hot) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setGradientType(GradientDrawable.RADIAL_GRADIENT);
        d.setGradientRadius(dp(hot ? 34 : 32));
        d.setColors(hot ? new int[]{0xFFFFFFFF, 0xFFBDF4FF, 0xFF4F8BFF}
                : new int[]{0xFF0B1424, 0xFF13284A, 0xFF2F7DD1});
        d.setStroke(dp(hot ? 2 : 1), hot ? 0xFFE8FBFF : 0xCC7DF9FF);
        return d;
    }

    private void createDismissTarget() {
        dismissWindow = new FrameLayout(svc);
        dismissCircle = new ImageView(svc);
        dismissCircle.setImageResource(R.drawable.ic_dismiss);
        dismissCircle.setScaleType(ImageView.ScaleType.CENTER);
        dismissCircle.setBackground(electrode(false));
        dismissCircle.setElevation(dp(4));
        dismissWindow.addView(dismissCircle, new FrameLayout.LayoutParams(dp(60), dp(60), Gravity.CENTER));
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(dp(110), dp(110),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL;
        p.y = dp(40);
        dismissWindow.setVisibility(View.GONE);
        wm.addView(dismissWindow, p);
    }

    private void showDismissTarget(boolean show) {
        if (dismissWindow == null) return;
        if (show && dismissWindow.getVisibility() == View.VISIBLE) return;
        if (show) {
            overTarget = false;
            dismissCircle.setScaleX(1f);
            dismissCircle.setScaleY(1f);
            dismissWindow.setAlpha(0f);
            dismissWindow.setVisibility(View.VISIBLE);
            dismissWindow.animate().alpha(1f).setDuration(120).start();
            dismissCircle.setBackground(electrode(false));
            dismissCircle.setColorFilter(0xFFFFFFFF);
            dismissCircle.setTranslationY(dp(70));
            dismissCircle.setScaleX(0.6f);
            dismissCircle.setScaleY(0.6f);
            dismissCircle.animate().translationY(0f).scaleX(1f).scaleY(1f)
                    .setInterpolator(new OvershootInterpolator(2.2f)).setDuration(320).start();
        } else {
            dismissWindow.animate().cancel();
            dismissCircle.animate().cancel();
            dismissWindow.setAlpha(0f);
            dismissWindow.setVisibility(View.GONE);
            dismissCircle.setTranslationY(0f);
        }
        updateThumb(); // out of the way while the bubble moves
    }

    /** Centre of the target, measured on screen (accounts for nav bar and insets). */
    private int[] targetCenter() {
        int[] loc = new int[2];
        dismissCircle.getLocationOnScreen(loc);
        return new int[]{loc[0] + dismissCircle.getWidth() / 2, loc[1] + dismissCircle.getHeight() / 2};
    }

    /** Offset from the window position (lp.x, lp.y) to the face's centre on screen, measured at drag start. */
    private int faceOffX, faceOffY, lpToScreenY;

    /** Is the bubble's top-left (x,y) near the target? Highlights it and returns true when close. */
    private boolean overDismiss(int x, int y) {
        if (dismissWindow == null || dismissWindow.getVisibility() != View.VISIBLE) return false;
        int[] t = targetCenter();
        boolean over = Math.hypot(x + faceOffX - t[0], y + lpToScreenY + faceOffY - t[1]) < dp(90);
        if (over != overTarget) {
            overTarget = over;
            dismissCircle.animate().scaleX(over ? 1.28f : 1f).scaleY(over ? 1.28f : 1f)
                    .setInterpolator(new OvershootInterpolator(3f)).setDuration(220).start();
            dismissCircle.setBackground(electrode(over));
            dismissCircle.setColorFilter(over ? 0xFF16305C : 0xFFFFFFFF); // dark ✕ on white-blue, light ✕ on the electrode
            showFace(over ? R.drawable.bubble_face_brace : R.drawable.bubble_face_fired);
            if (over) vibrate(15);
        }
        return over;
    }

    private void dismissToNotification() {
        vibrate(40);
        stopTalk(); // dragged away while listening: that ends it (issue #71)
        final View head = (View) face.getParent();
        // spin and shrink into the target, which pops and drops away
        head.animate().scaleX(0f).scaleY(0f).rotation(180f).alpha(0f)
                .setInterpolator(new AccelerateInterpolator(1.6f)).setDuration(240)
                .withEndAction(() -> {
                    Prefs.setBubbleEnabled(svc, false);
                    if (svc.paused()) hiddenInPause = true;
                    HiddenNotice.show(svc, svc.paused()); // (with Resume while paused: no pill shows it now)
                    applyCollapsedParams();
                    wm.updateViewLayout(root, lp);
                    applyEnabled();
                    head.setScaleX(1f);
                    head.setScaleY(1f);
                    head.setRotation(0f);
                    head.setAlpha(1f);
                    setWorking(!svc.paused() && (running || controlling), true);
                }).start();
        dismissCircle.animate().scaleX(1.45f).scaleY(1.45f).setDuration(110)
                .setInterpolator(new DecelerateInterpolator())
                .withEndAction(() -> dismissCircle.animate().scaleX(0f).scaleY(0f).translationY(dp(60))
                        .setInterpolator(new AccelerateInterpolator(1.8f)).setDuration(200)
                        .withEndAction(() -> showDismissTarget(false)).start())
                .start();
    }

    // ------------------------------------------------------------ motion

    private ValueAnimator windowAnim;

    /** Animate the bubble window to (x, y) in window coordinates. */
    private void animateWindowTo(int x, int y, long ms, android.animation.TimeInterpolator in, Runnable end) {
        if (windowAnim != null) windowAnim.cancel();
        final int x0 = lp.x, y0 = lp.y;
        windowAnim = ValueAnimator.ofFloat(0f, 1f);
        windowAnim.setDuration(ms);
        windowAnim.setInterpolator(in);
        windowAnim.addUpdateListener(a -> {
            float f = (float) a.getAnimatedValue();
            lp.x = Math.round(x0 + (x - x0) * f);
            lp.y = Math.round(y0 + (y - y0) * f);
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
            followWaves();
        });
        windowAnim.addListener(new android.animation.AnimatorListenerAdapter() {
            boolean cancelled;

            @Override
            public void onAnimationCancel(android.animation.Animator a) {
                cancelled = true;
            }

            @Override
            public void onAnimationEnd(android.animation.Animator a) {
                if (!cancelled && end != null) end.run();
            }
        });
        windowAnim.start();
    }

    /** Pop the bubble in from nothing (after unhiding, or closing the panel). */
    private void popIn() {
        View head = (View) face.getParent();
        head.setScaleX(0.2f);
        head.setScaleY(0.2f);
        head.setAlpha(0f);
        head.animate().scaleX(1f).scaleY(1f).alpha(1f).rotation(0f)
                .setInterpolator(new OvershootInterpolator(2.6f)).setDuration(380).start();
    }

    /*
     * Android 16 (targetSdk 36) delivers Back through OnBackInvokedDispatcher instead of
     * KEYCODE_BACK, so the panel registers a callback while it is open. Back first closes
     * the keyboard, then ends a "Change" answer, then collapses the panel. It never answers a
     * waiting card: like the panel's ✕, it only puts the panel away, and the card goes on
     * waiting (the bubble's label says so). Only Deny denies.
     */
    private final Runnable outsideCollapse = () -> {
        if (expanded && pendingConfirm == null && !isOverlayModalOpen() && lastInputAt < outsideTouchAt - 80) collapse();
    };
    private OnBackInvokedCallback backCallback;
    private OnBackInvokedDispatcher backDispatcher;

    private void registerBack() {
        // Android 13+ only; older versions deliver KEYCODE_BACK to dispatchKeyEvent.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return;
        if (!expanded || backDispatcher != null) return;
        if (backCallback == null) {
            backCallback = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                    ? new OnBackAnimationCallback() {
                        @Override
                        public void onBackStarted(BackEvent e) {
                            root.removeCallbacks(outsideCollapse); // it's a back gesture, not a tap outside
                        }

                        @Override
                        public void onBackInvoked() {
                            onBack();
                        }
                    }
                    : (OnBackInvokedCallback) this::onBack;
        }
        backDispatcher = root.findOnBackInvokedDispatcher();
        if (backDispatcher != null)
            // Overlay priority so Buddy sees every Back (including gesture start) and closes the keyboard itself.
            backDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_OVERLAY, backCallback);
    }

    private void unregisterBack() {
        if (backDispatcher != null) backDispatcher.unregisterOnBackInvokedCallback(backCallback);
        backDispatcher = null;
    }

    private boolean keyboardVisible() {
        if (imeTop > 0) return true;
        WindowInsets insets = root.getRootWindowInsets();
        return insets != null && insets.isVisible(WindowInsets.Type.ime());
    }

    private void onBack() {
        root.removeCallbacks(outsideCollapse);
        if (attachPopupCard != null || attachPopupScrim != null) {
            dismissAttachPopup();
            return;
        }
        if (modelPopupCard != null) dismissModelPopup();
        else if (keyboardVisible()) hideKeyboard();
        else if (changing) endChange();
        else if (showingList) closePicker();
        else collapse();
    }

    private void hideKeyboard() {
        InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
        imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
        input.clearFocus();
    }

    /** Make the overlay invisible and untouchable while a gesture or screenshot runs. */
    void setPassThrough(boolean on) {
        if (passThrough == on) return;
        passThrough = on;
        applyOverlayVisibilityFlags();
    }

    private void applyOverlayVisibilityFlags() {
        boolean modal = isOverlayModalOpen();
        boolean hidden = passThrough || modal;
        root.setAlpha(hidden ? 0f : 1f);
        if (expanded) root.setVisibility(modal ? View.INVISIBLE : View.VISIBLE);
        if (hidden) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        else lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE;
        if (modal) lp.flags |= WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        else if (expanded) lp.flags &= ~WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE;
        lp.flags = (lp.flags & ~(WindowManager.LayoutParams.FLAG_DIM_BEHIND | WindowManager.LayoutParams.FLAG_BLUR_BEHIND))
                | dimFlags();
        try {
            wm.updateViewLayout(root, lp);
        } catch (Exception ignored) {
        }
        recordPadLp();
    }

    // ------------------------------------------------------------ Buddy Pad overlay controls

    private float padOpacityAlpha() {
        return Prefs.padOpacityPct(svc) / 100f;
    }

    private void applyPadOpacity() {
        if (!padMode()) return;
        float a = padOpacityAlpha();
        if (padPanelWrap != null) {
            padPanelWrap.setAlpha(a);
            if (panel != null) panel.setAlpha(1f);
        } else if (panel != null) {
            panel.setAlpha(a);
        }
        if (composer != null) composer.setAlpha(a);
    }

    private void updateAlphaButton() {
        if (alphaBtn == null) return;
        int pct = Prefs.padOpacityPct(svc);
        boolean translucent = pct < 100;
        alphaBtn.setImageTintList(android.content.res.ColorStateList.valueOf(translucent ? Ui.ACCENT : Ui.MUTED));
        alphaBtn.setBackground(translucent ? rounded(Theme.withAlpha(Ui.ACCENT, 0x26), 10, 0, 0) : null);
        alphaBtn.setContentDescription("透明度 " + pct + "%（点击切换）");
    }

    private void syncPadPanelVisibility(int vis) {
        if (padPanelWrap != null) {
            if (padPanelWrap.getVisibility() != vis) padPanelWrap.setVisibility(vis);
            if (panel != null && panel.getVisibility() != View.VISIBLE) panel.setVisibility(View.VISIBLE);
        } else if (panel != null && panel.getVisibility() != vis) {
            panel.setVisibility(vis);
        }
    }

    private void recordPadLp() {
        if (lp == null) return;
        lastPadLpW = lp.width;
        lastPadLpH = lp.height;
        lastPadLpX = lp.x;
        lastPadLpY = lp.y;
        lastPadLpGravity = lp.gravity;
        lastPadLpFlags = lp.flags;
        lastPadLpSoftInput = lp.softInputMode;
    }

    private void resetPadLpRecord() {
        lastPadLpW = lastPadLpH = lastPadLpX = lastPadLpY = -1;
        lastPadLpGravity = lastPadLpFlags = lastPadLpSoftInput = -1;
    }

    private boolean padLpChanged() {
        if (lp == null) return false;
        return lp.width != lastPadLpW || lp.height != lastPadLpH
                || lp.x != lastPadLpX || lp.y != lastPadLpY
                || lp.gravity != lastPadLpGravity
                || lp.flags != lastPadLpFlags
                || lp.softInputMode != lastPadLpSoftInput;
    }

    private void reanchorPadWindow() {
        if (!expanded || !padMode() || root == null || lp == null) return;
        applyExpandedParams();
        if (padLpChanged()) {
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
            recordPadLp();
        }
        root.requestLayout();
        if (reanchorPosted) return;
        reanchorPosted = true;
        root.post(() -> {
            reanchorPosted = false;
            if (!expanded || !padMode() || root == null || lp == null) return;
            applyExpandedParams();
            if (padLpChanged()) {
                try {
                    wm.updateViewLayout(root, lp);
                } catch (Exception ignored) {
                }
                recordPadLp();
            }
        });
    }

    private void setAnswerVisible(boolean show) {
        dismissAttachPopup();
        if (modelPopupCard != null) dismissModelPopup();
        boolean changed = answerVisible != show;
        if (changed && !show) rememberReadingPosition();
        answerVisible = show;
        if (padMode() && panel != null) {
            View target = padPanelWrap != null ? padPanelWrap : panel;
            target.animate().cancel();
            target.setScaleX(1f);
            target.setScaleY(1f);
            panel.setAlpha(1f);
            syncPadPanelVisibility(show ? View.VISIBLE : View.GONE);
            applyPadOpacity();
            reanchorPadWindow();
        }
        if (answerToggleBtn != null) answerToggleBtn.setText(show ? "最小化 ▾" : "展开对话 ▴");
        if (changed && show) resumeReadingPosition();
    }

    private void toggleAnswerAlpha() {
        int cur = Prefs.padOpacityPct(svc);
        int next = cur >= 90 ? 78 : cur >= 66 ? 55 : 100;
        Prefs.setPadOpacityPct(svc, next);
        applyPadOpacity();
        updateAlphaButton();
        vibrate(10);
    }

    private void resetPadOverlayPosition() {
        Prefs.resetPadOverlayPos(svc);
        vibrate(18);
        reanchorPadWindow();
    }

    /** Draggable bar for Pad floating overlay (works on header title and composer meta bar; double-tap blank resets). */
    private final class PadDragBar extends LinearLayout {
        private final int slop = ViewConfiguration.get(svc).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean dragging;
        private long lastTapAt;

        PadDragBar() {
            super(svc);
        }

        @Override
        public boolean onInterceptTouchEvent(MotionEvent e) {
            if (!padMode() || !expanded || lp == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    return false;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && Math.hypot(dx, dy) > slop) {
                        dragging = true;
                        return true;
                    }
                    return dragging;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    return false;
            }
            return false;
        }

        @Override
        public boolean onTouchEvent(MotionEvent e) {
            if (!padMode() || !expanded || lp == null) return false;
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    long now = SystemClock.uptimeMillis();
                    if (now - lastTapAt < 280) {
                        lastTapAt = 0;
                        resetPadOverlayPosition();
                        return true;
                    }
                    lastTapAt = now;
                    return true;
                case MotionEvent.ACTION_MOVE:
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (!dragging && Math.hypot(dx, dy) > slop) {
                        dragging = true;
                        lastTapAt = 0;
                    }
                    if (dragging) {
                        Rect u = usable();
                        // Gravity.BOTTOM | Gravity.END: dragging left increases x, dragging up increases y.
                        lp.x = startX - Math.round(dx);
                        lp.y = startY - Math.round(dy);
                        clampPadLp(u);
                        try {
                            wm.updateViewLayout(root, lp);
                        } catch (Exception ignored) {
                        }
                        recordPadLp();
                        return true;
                    }
                    return true;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    if (dragging) {
                        dragging = false;
                        float d = svc.getResources().getDisplayMetrics().density;
                        Prefs.setPadOverlayPosDp(svc, Math.round(lp.x / d), Math.round(lp.y / d));
                        return true;
                    }
                    return true;
            }
            return false;
        }
    }

    /** Top-left corner grip on the Pad floating panel to drag-resize width & height directly. */
    private View buildPadResizeHandle() {
        final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeWidth(dp(2));
        final boolean[] active = new boolean[1];
        final View grip = new View(svc) {
            @Override
            protected void onDraw(Canvas c) {
                super.onDraw(c);
                paint.setColor(active[0] ? Ui.ACCENT : Theme.withAlpha(Ui.MUTED, 0xB8));
                float pad = dp(6);
                float len = dp(10);
                // Crisp outer L-corner bracket
                c.drawLine(pad, pad + len, pad, pad + dp(4), paint);
                c.drawArc(pad, pad, pad + dp(8), pad + dp(8), 180, 90, false, paint);
                c.drawLine(pad + dp(4), pad, pad + len, pad, paint);
            }
        };
        grip.setContentDescription("拖拽调整悬浮窗大小");
        final int slop = ViewConfiguration.get(svc).getScaledTouchSlop();
        grip.setOnTouchListener(new View.OnTouchListener() {
            float downX, downY;
            int startW, startH;
            boolean resizing;

            @Override
            public boolean onTouch(View v, MotionEvent e) {
                if (!padMode() || !expanded || lp == null || padPanelWrap == null) return false;
                switch (e.getActionMasked()) {
                    case MotionEvent.ACTION_DOWN:
                        downX = e.getRawX();
                        downY = e.getRawY();
                        Rect u0 = usable();
                        startW = padPanelWrap.getWidth() > 0 ? padPanelWrap.getWidth() : padPanelWidth(u0);
                        startH = padPanelWrap.getHeight() > 0 ? padPanelWrap.getHeight() : padCardHeight(u0);
                        resizing = false;
                        active[0] = true;
                        grip.invalidate();
                        if (grip.getParent() != null) grip.getParent().requestDisallowInterceptTouchEvent(true);
                        return true;
                    case MotionEvent.ACTION_MOVE:
                        float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                        if (!resizing && Math.hypot(dx, dy) > slop) resizing = true;
                        if (resizing) {
                            Rect u = usable();
                            int minW = Math.max(dp(280), u.width() * 30 / 100);
                            int maxW = Math.min(Math.max(minW, u.width() - lp.x - dp(6)), u.width() * 90 / 100);
                            int minH = Math.max(dp(180), u.height() * 30 / 100);
                            int compH = composer != null && composer.getHeight() > 0 ? composer.getHeight() : dp(96);
                            int maxH = Math.min(Math.max(minH, u.height() - lp.y - compH - dp(24)), u.height() * 88 / 100);
                            dragPadPanelW = Math.max(minW, Math.min(maxW, startW - Math.round(dx)));
                            dragPadPanelH = Math.max(minH, Math.min(maxH, startH - Math.round(dy)));
                            lp.width = padWindowWidth(u);
                            clampPadLp(u);
                            try {
                                wm.updateViewLayout(root, lp);
                            } catch (Exception ignored) {
                            }
                            recordPadLp();
                            padPanelWrap.requestLayout();
                        }
                        return true;
                    case MotionEvent.ACTION_UP:
                    case MotionEvent.ACTION_CANCEL:
                        active[0] = false;
                        grip.invalidate();
                        if (resizing && dragPadPanelW > 0 && dragPadPanelH > 0) {
                            Rect u = usable();
                            int wPct = Math.round(dragPadPanelW * 100f / Math.max(1, u.width()));
                            int hPct = Math.round(dragPadPanelH * 100f / Math.max(1, u.height()));
                            Prefs.setPadWidthPct(svc, wPct);
                            Prefs.setPadHeightPct(svc, hPct);
                        }
                        resizing = false;
                        dragPadPanelW = -1;
                        dragPadPanelH = -1;
                        reanchorPadWindow();
                        return true;
                }
                return false;
            }
        });
        return grip;
    }

    private boolean isOverlayModalOpen() {
        if (overlayModalOpen && SystemClock.uptimeMillis() - overlayModalAt > 180_000L) {
            overlayModalOpen = false;
            applyOverlayVisibilityFlags();
        }
        return overlayModalOpen;
    }

    private void beginOverlayModal() {
        dismissAttachPopup();
        dismissModelPopup();
        hideKeyboard();
        overlayModalOpen = true;
        overlayModalAt = SystemClock.uptimeMillis();
        if (root != null) root.removeCallbacks(outsideCollapse);
        applyOverlayVisibilityFlags();
    }

    private void endOverlayModal() {
        overlayModalOpen = false;
        lastInputAt = SystemClock.uptimeMillis();
        if (root != null) root.removeCallbacks(outsideCollapse);
        applyOverlayVisibilityFlags();
    }

    private LinearLayout attachPopupRow(int iconRes, String label, View.OnClickListener onClick) {
        LinearLayout row = new LinearLayout(svc);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(dp(12), dp(10), dp(16), dp(10));
        row.setBackground(rounded(Ui.CARD2, 12, Color.TRANSPARENT, 0));
        row.addView(Ui.icon(svc, iconRes, Ui.ACCENT_TEXT, 18), new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView tv = Ui.single(Ui.text(svc, label, 13, Ui.TEXT));
        tv.setPaddingRelative(dp(10), 0, 0, 0);
        row.addView(tv);
        row.setOnClickListener(onClick);
        return row;
    }

    private void dismissAttachPopup() {
        boolean had = attachPopupCard != null || attachPopupScrim != null;
        if (attachPopupScrim != null && root != null) {
            root.removeView(attachPopupScrim);
        }
        attachPopupScrim = null;
        attachPopupCard = null;
        if (padPopupSlot != null && modelPopupCard == null && padPopupSlot.getChildCount() > 0) {
            padPopupSlot.removeAllViews();
            padPopupSlot.setVisibility(View.GONE);
            if (had) reanchorPadWindow();
        }
        if (attachBtn != null) {
            attachBtn.setImageResource(R.drawable.ms_add);
            attachBtn.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.TEXT));
            attachBtn.setBackground(circle(Ui.CARD2, Ui.OUTLINE, 1));
        }
    }

    private void pickAttachmentsInOverlay() {
        if (attachPopupCard != null) {
            dismissAttachPopup();
            return;
        }
        dismissModelPopup();
        if (root == null) {
            launchOverlayPicker(OverlayPickerActivity.MODE_FILE);
            return;
        }
        LinearLayout card = new LinearLayout(svc);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(8), dp(8), dp(8), dp(8));
        card.setBackground(rounded(0xF5181C28, 16, 0x44FFFFFF, 1));
        card.setElevation(dp(12));
        card.addView(attachPopupRow(R.drawable.ms_image, "相册照片", v -> {
            dismissAttachPopup();
            launchOverlayPicker(OverlayPickerActivity.MODE_PHOTO);
        }), new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = dp(6);
        card.addView(attachPopupRow(R.drawable.ms_attach_file, "选择文件", v -> {
            dismissAttachPopup();
            launchOverlayPicker(OverlayPickerActivity.MODE_FILE);
        }), rowLp);
        card.addView(attachPopupRow(R.drawable.ms_photo_camera, "框选截屏", v -> {
            dismissAttachPopup();
            startCropScreenshot();
        }), rowLp);
        card.setMinimumWidth(dp(142));
        attachPopupCard = card;

        if (attachBtn != null) {
            attachBtn.setImageResource(R.drawable.ms_close);
            attachBtn.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT_TEXT));
            attachBtn.setBackground(circle(Ui.ACCENT_SOFT, Ui.ACCENT, 1));
        }

        boolean pad = padMode();
        if (pad && !answerVisible && padPopupSlot != null) {
            padPopupSlot.removeAllViews();
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.START);
            padPopupSlot.addView(card, slp);
            padPopupSlot.setVisibility(View.VISIBLE);
            reanchorPadWindow();
        } else {
            FrameLayout scrim = new FrameLayout(svc);
            scrim.setClickable(true);
            scrim.setOnClickListener(v -> dismissAttachPopup());
            int compH = composer != null && composer.getHeight() > 0 ? composer.getHeight() : dp(96);
            int[] rLoc = new int[2], aLoc = new int[2];
            root.getLocationOnScreen(rLoc);
            if (attachBtn != null) attachBtn.getLocationOnScreen(aLoc);
            int leftMargin = attachBtn != null && aLoc[0] > rLoc[0] ? Math.max(dp(8), aLoc[0] - rLoc[0] - dp(8)) : dp(12);
            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            clp.leftMargin = leftMargin;
            clp.bottomMargin = compH + dp(pad ? 8 : 12);
            scrim.addView(card, clp);
            root.addView(scrim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            attachPopupScrim = scrim;
        }
        card.setAlpha(0f);
        card.setTranslationY(dp(8));
        card.animate().alpha(1f).translationY(0f).setDuration(150).start();
    }

    private void launchOverlayPicker(int mode) {
        beginOverlayModal();
        OverlayPickerActivity.launch(svc, mode, ids -> {
            addPendingAttachments(ids);
            if (!expanded) expand();
            toast(ids.size() == 1 ? "已添加到输入框" : "已添加 " + ids.size() + " 个附件");
        }, this::endOverlayModal);
    }

    private void addPendingAttachments(java.util.List<String> ids) {
        if (ids == null || ids.isEmpty()) return;
        pendingAttachments.addAll(ids);
        renderPendingStrip();
    }

    private android.graphics.Bitmap decodeAttachmentThumb(String id, int targetPx) {
        try {
            java.io.File f = Attachments.file(svc, id);
            if (f == null || !f.isFile()) return null;
            android.graphics.BitmapFactory.Options opts = new android.graphics.BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
            int sample = 1;
            int maxDim = Math.max(opts.outWidth, opts.outHeight);
            while (maxDim / sample > targetPx * 2) sample *= 2;
            opts.inJustDecodeBounds = false;
            opts.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), opts);
        } catch (Exception ignored) {
            return null;
        }
    }

    private void renderPendingStrip() {
        if (pendingStrip == null) return;
        pendingStrip.removeAllViews();
        if (pendingAttachments.isEmpty()) {
            pendingStrip.setVisibility(View.GONE);
            if (paintSendBtn != null) paintSendBtn.run();
            if (!restoringDraft) persistOverlayDraft();
            return;
        }
        pendingStrip.setVisibility(View.VISIBLE);
        for (int i = 0; i < pendingAttachments.size(); i++) {
            final String id = pendingAttachments.get(i);
            LinearLayout.LayoutParams lpChip = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lpChip.setMarginEnd(dp(6));
            android.graphics.Bitmap thumbBmp = Attachments.isImage(id) ? decodeAttachmentThumb(id, dp(40)) : null;
            if (thumbBmp != null) {
                FrameLayout frame = new FrameLayout(svc);
                ImageView iv = new ImageView(svc);
                iv.setImageBitmap(thumbBmp);
                iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
                iv.setBackground(rounded(Ui.CARD2, 8, Ui.OUTLINE, 1));
                iv.setClipToOutline(true);
                frame.addView(iv, new FrameLayout.LayoutParams(dp(40), dp(40)));
                TextView close = new TextView(svc);
                close.setText("×");
                close.setTextColor(Color.WHITE);
                close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
                close.setGravity(Gravity.CENTER);
                close.setBackground(circle(0xCC000000, 0, 0));
                FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(dp(16), dp(16), Gravity.TOP | Gravity.END);
                clp.setMargins(0, dp(2), dp(2), 0);
                frame.addView(close, clp);
                frame.setOnClickListener(v -> {
                    pendingAttachments.remove(id);
                    renderPendingStrip();
                });
                pendingStrip.addView(frame, lpChip);
            } else {
                String label = Attachments.name(id);
                if (label.length() > 16) label = label.substring(0, 14) + "…";
                TextView chip = Ui.single(Ui.text(svc, "📎 " + label + " ×", 11, Ui.TEXT));
                chip.setBackground(rounded(Ui.CARD2, 10, Ui.ACCENT, 1));
                chip.setPaddingRelative(dp(8), dp(4), dp(8), dp(4));
                chip.setOnClickListener(v -> {
                    pendingAttachments.remove(id);
                    renderPendingStrip();
                });
                pendingStrip.addView(chip, lpChip);
            }
        }
        if (paintSendBtn != null) paintSendBtn.run();
        if (!restoringDraft) persistOverlayDraft();
    }

    private void updateGlow(boolean thinking) {
        // Keep composer border calm and static (no animated glow).
    }

    private void startCropScreenshot() {
        setPassThrough(true);
        new CropOverlay(svc, wm, (rect, cancelled) -> {
            if (cancelled) {
                setPassThrough(false);
                return;
            }
            captureScreenToComposer(false, rect);
        }).show();
    }

    private void captureScreenToComposer(boolean sendNow, Rect cropRect) {
        setPassThrough(true);
        root.postDelayed(() -> {
            svc.takeScreenshot(android.view.Display.DEFAULT_DISPLAY, svc.getMainExecutor(),
                    new android.accessibilityservice.AccessibilityService.TakeScreenshotCallback() {
                        @Override
                        public void onSuccess(android.accessibilityservice.AccessibilityService.ScreenshotResult r) {
                            android.graphics.Bitmap copy = null;
                            try {
                                android.graphics.Bitmap hw = android.graphics.Bitmap.wrapHardwareBuffer(
                                        r.getHardwareBuffer(), r.getColorSpace());
                                if (hw != null) copy = hw.copy(android.graphics.Bitmap.Config.ARGB_8888, false);
                                r.getHardwareBuffer().close();
                            } catch (Exception ignored) {
                            }
                            setPassThrough(false);
                            if (copy == null) {
                                toast("截屏失败");
                                return;
                            }
                            android.graphics.Bitmap finalBmp = copy;
                            if (cropRect != null) {
                                int x = Math.max(0, Math.min(copy.getWidth() - 1, cropRect.left));
                                int y = Math.max(0, Math.min(copy.getHeight() - 1, cropRect.top));
                                int w = Math.max(1, Math.min(copy.getWidth() - x, cropRect.width()));
                                int h = Math.max(1, Math.min(copy.getHeight() - y, cropRect.height()));
                                try {
                                    finalBmp = android.graphics.Bitmap.createBitmap(copy, x, y, w, h);
                                    if (finalBmp != copy) copy.recycle();
                                } catch (Exception ignored) {
                                    finalBmp = copy;
                                }
                            }
                            final android.graphics.Bitmap bmp = finalBmp;
                            new Thread(() -> {
                                try {
                                    String id = Attachments.importBitmap(svc, bmp, "screen.jpg");
                                    bmp.recycle();
                                    root.post(() -> {
                                        pendingAttachments.add(id);
                                        renderPendingStrip();
                                        if (sendNow) {
                                            if (input.getText().toString().trim().isEmpty()) {
                                                input.setText("请结合这张屏幕截图帮我讲解一下");
                                            }
                                            send();
                                        } else {
                                            toast(cropRect != null ? "已框选截屏到输入框" : "已捕获屏幕到输入框");
                                        }
                                    });
                                } catch (Exception e) {
                                    bmp.recycle();
                                    root.post(() -> toast("保存截屏失败: " + e.getMessage()));
                                }
                            }, "pad-screenshot").start();
                        }

                        @Override
                        public void onFailure(int code) {
                            setPassThrough(false);
                            toast(code == android.accessibilityservice.AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERVAL_TIME_SHORT
                                    ? "截屏太频繁，请 1 秒后再试" : "截屏失败 (" + code + ")");
                        }
                    });
        }, 160);
    }

    private void quickSend(String prompt) {
        if (sessions == null || sessions.current == null) return;
        if (padMode() && !answerVisible) setAnswerVisible(true);
        sentAt = SystemClock.uptimeMillis();
        String err = hub.send(sessions.current, prompt);
        if (err != null) toast(err);
    }

    private void updateQuotaBadge() {
        if (quotaBadge == null || sessions == null || sessions.current == null) return;
        String b = Usage.padBadge(svc, sessions.current.backend);
        if (b == null && (Usage.reports(sessions.current.backend)
                || SetupState.signedIn(svc, "agy") || SetupState.signedIn(svc, "codex"))) {
            b = "额度 ↻";
        }
        if (b == null) {
            quotaBadge.setVisibility(View.GONE);
        } else {
            quotaBadge.setText(b);
            quotaBadge.setVisibility(View.VISIBLE);
        }
    }

    // ------------------------------------------------------------ actions

    private void send() {
        String text = input.getText().toString().trim();
        if (text.isEmpty() && pendingAttachments.isEmpty()) return;
        if ((changing || asking) && pendingConfirm != null) { // typing while a question waits answers it
            input.setText("");
            answerChange(text);
            return;
        }
        sentAt = SystemClock.uptimeMillis(); // (its message shows, wherever the user was reading)
        turnStartedAt = sentAt;
        String err = pendingAttachments.isEmpty()
                ? hub.send(sessions.current, text)
                : hub.send(sessions.current, text, new java.util.ArrayList<>(pendingAttachments), new java.util.ArrayList<>());
        if (err != null) {
            toast(err);
            return;
        }
        restoringDraft = true;
        try {
            input.setText("");
            if (!pendingAttachments.isEmpty()) {
                pendingAttachments.clear();
                renderPendingStrip();
            }
        } finally {
            restoringDraft = false;
        }
        if (sessions.current != null) Drafts.clear(svc, sessions.current.id);
        if (padMode()) {
            if (!hasHardwareKeyboard()) hideKeyboard();
            setAnswerVisible(true);
            scrollToEnd();
        } else {
            collapse();
        }
    }

    private ImageButton mic;
    private RadialMenu radial;
    private HoldRing holdRing;
    private boolean wasWorking;

    /** 2. A ring that fills while the bubble is held: the menu opens when it's full. */
    private final class HoldRing extends View {
        private final android.graphics.Paint p = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        private float progress;
        private ValueAnimator anim;

        HoldRing(android.content.Context c) {
            super(c);
            p.setStyle(android.graphics.Paint.Style.STROKE);
            p.setStrokeCap(android.graphics.Paint.Cap.ROUND);
            p.setStrokeWidth(dp(4));
        }

        void begin(long ms) {
            cancel();
            anim = ValueAnimator.ofFloat(0f, 1f);
            anim.setStartDelay(90); // a quick tap shows nothing
            anim.setDuration(ms - 90);
            anim.addUpdateListener(a -> {
                progress = (float) a.getAnimatedValue();
                invalidate();
            });
            anim.start();
        }

        void cancel() {
            if (anim != null) anim.cancel();
            progress = 0;
            invalidate();
        }

        @Override
        protected void onDraw(android.graphics.Canvas c) {
            if (progress <= 0) return;
            float in = dp(3);
            android.graphics.RectF r = new android.graphics.RectF(in, in, getWidth() - in, getHeight() - in);
            p.setColor(Theme.withAlpha(Ui.ACCENT, 0x40));
            c.drawArc(r, 0, 360, false, p);
            p.setColor(Ui.ACCENT);
            c.drawArc(r, -90, 360 * progress, false, p);
        }
    }

    /** 1. The first few times a task starts: the hold menu peeks out ("Hold me") and slides back. */
    private void maybePeek() {
        if (expanded || Prefs.menuHinted(svc) || Prefs.peekCount(svc) >= 3 || radial.isOpen() || root.getVisibility() != View.VISIBLE) return;
        Prefs.addPeek(svc);
        face.postDelayed(() -> {
            if (expanded || radial.isOpen()) return;
            int[] loc = new int[2];
            face.getLocationOnScreen(loc);
            int cx = loc[0] + face.getWidth() / 2, cy = loc[1] + face.getHeight() / 2;
            java.util.List<RadialMenu.Action> acts = new java.util.ArrayList<>();
            acts.add(new RadialMenu.Action(R.drawable.ic_stop, svc.getString(R.string.menu_peek_stop), true, () -> { }));
            acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.menu_peek_add), false, () -> { }));
            acts.add(new RadialMenu.Action(R.drawable.ms_volume_off, svc.getString(R.string.menu_peek_voice), false, () -> { }));
            radial.peek(cx, cy, cx > screen().width() / 2, acts);
        }, 900);
    }

    /** 3. Tapped (not held) while it talks or works: say, a few times, that holding gives Stop. */
    private void maybeTip() {
        if (Prefs.menuHinted(svc) || Prefs.tipCount(svc) >= 3) return;
        boolean speaking = Voice.isSpeaking(), working = running || controlling;
        if (!speaking && !working) return;
        Prefs.addTip(svc);
        toast(svc.getString(speaking ? R.string.bubble_tip_stop_voice : R.string.bubble_tip_hold_menu));
    }

    /** Hold the bubble: what can be done right now, fanned out around it. */
    private void openMenu() {
        vibrate(30);
        Prefs.setMenuHinted(svc);
        java.util.List<RadialMenu.Action> acts = new java.util.ArrayList<>();
        boolean paused = svc.paused(), working = running || controlling || paused;
        if (working) acts.add(new RadialMenu.Action(R.drawable.ic_stop, svc.getString(R.string.menu_stop_task), true, () -> {
            if (controlling || paused) svc.takeBackControl();
            else {
                hub.stopAll();
                toast(svc.getString(R.string.bubble_stopping));
            }
        }));
        if (paused) acts.add(new RadialMenu.Action(R.drawable.ic_play, svc.getString(R.string.menu_resume), false, svc::resume));
        else if (working) acts.add(new RadialMenu.Action(R.drawable.ic_pause, svc.getString(R.string.menu_pause), false, svc::pause));
        if (hub.runningCount() > 0) acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.menu_add_instruction), false, this::dictateNote));
        if (Voice.isSpeaking()) acts.add(new RadialMenu.Action(R.drawable.ms_volume_off, svc.getString(R.string.menu_stop_voice), false, Voice::stopSpeaking));
        // listens with the chat closed, like Tap the bubble to talk (opening the chat first lost the mic)
        if (hub.runningCount() == 0 && !CodexLive.on()) acts.add(new RadialMenu.Action(R.drawable.ms_mic, svc.getString(R.string.bubble_talk), false, this::talk));
        // the spoken conversation (CodexLive) next to Talk's one request; ended from here too
        if (CodexLive.on()) acts.add(new RadialMenu.Action(R.drawable.ms_graphic_eq, svc.getString(R.string.menu_end_live), true, () -> CodexLive.end(null)));
        else if (hub.runningCount() == 0 && liveReady()) acts.add(new RadialMenu.Action(R.drawable.ms_graphic_eq, svc.getString(R.string.live_option), false, this::goLive));
        acts.add(new RadialMenu.Action(R.drawable.ms_forum, svc.getString(R.string.menu_open_chat), false, this::expand));
        acts.add(new RadialMenu.Action(R.drawable.ms_close, svc.getString(R.string.menu_hide), false, this::dismissToNotification));
        int[] loc = new int[2];
        face.getLocationOnScreen(loc);
        int cx = loc[0] + face.getWidth() / 2, cy = loc[1] + face.getHeight() / 2;
        ((View) face.getParent()).animate().scaleX(1.12f).scaleY(1.12f).setDuration(160).start();
        radial.open(cx, cy, cx > screen().width() / 2, acts,
                () -> ((View) face.getParent()).animate().scaleX(1f).scaleY(1f).setDuration(160).start());
    }

    /** The bubble's 🎙 while a task runs: say something, it goes to the working agent (ChatHub.addNote). */
    private void dictateNote() {
        if (noteListening) {
            Voice.finishListening();
            return;
        }
        final Sessions.Session ses = hub.latestRunning();
        if (ses == null) {
            toast(svc.getString(R.string.bubble_nothing_running));
            return;
        }
        if (!Voice.micAllowed(svc)) {
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            svc.startActivity(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            return;
        }
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                if (!text.isEmpty()) noteStatus(svc.getString(R.string.bubble_heard, text));
            }

            @Override
            public void onFinal(String text) {
                noteDone();
                String e = hub.addNote(ses, text);
                toast(e != null ? e : svc.getString(R.string.bubble_note_added, ses.brainName()));
            }

            @Override
            public void onEnd(String message) {
                noteDone();
                if (message != null) toast(message);
            }

            @Override
            public void onStatus(String status) {
                noteStatus(status == null ? svc.getString(R.string.bubble_listening_tap_done) : status);
            }
        });
        if (err != null) {
            toast(err);
            return;
        }
        noteListening = true;
        noteStatus(svc.getString(R.string.bubble_listening_tap_done));
    }

    // ------------------------------------------------- tap to talk, with the chat closed

    private boolean talkListening;
    private VoiceWaves waves;

    /** Buddy as the phone's assistant (AssistActivity): listen now, or show what's waiting or running. */
    void assist() {
        if (pendingConfirm != null || hub.runningCount() > 0 || CodexLive.on()) expand();
        else if ("live".equals(Prefs.assistMode(svc)) && liveReady()) goLive();
        else if (expanded || !Prefs.bubbleEnabled(svc)) { // panel open, or the bubble switched off (dragged onto ✕):
            expand();                                       // the chat's own mic listens. (Only hidden because one of
            // Buddy's screens is open, it listens beside the bubble as anywhere: talk() brings it up for that)
            if (!Voice.listening()) toggleMic();
        } else if (!talkListening) talk();
    }

    /** Live voice can start: it goes through Codex, which must be signed in (see CodexLive.available). */
    private boolean liveReady() {
        return SetupState.planSignedIn(svc, "codex");
    }

    /**
     * Live voice from the hold menu or the assistant, with its agent (Settings → Voice → Live voice uses), not
     * whichever chat was last open (maybe another agent, or a slow local model): its latest chat when the user chose
     * to continue, otherwise a new one. Its bar shows.
     */
    private void goLive() {
        String agent = Prefs.liveAgent(svc);
        if (agent.isEmpty()) agent = Prefs.backend(svc);
        Sessions.Session last = null;
        if (Prefs.liveContinue(svc)) {
            for (Sessions.Session s : new java.util.ArrayList<>(sessions.all)) { // most recent first
                if (s.backend.equals(agent) && !s.archived && s.parent.isEmpty() && !s.incognito && !s.running && !s.title.startsWith("⚡ ")) {
                    last = s; // not a notification rule's chat (⚡), nor one at work
                    break;
                }
            }
        }
        if (last != null) hub.select(last);
        else hub.create(agent); // and selected
        expand();
        startLive();
    }

    /** Listen without opening the chat: waves under the bubble, the words beside it, sent when you pause. */
    private void talk() {
        if (!Voice.micAllowed(svc)) {
            toast(svc.getString(R.string.bubble_allow_mic_tap_bubble));
            svc.startActivity(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            return;
        }
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                if (!text.isEmpty()) noteStatus(svc.getString(R.string.bubble_heard, text));
            }

            @Override
            public void onFinal(String text) {
                talkDone();
                Sessions.Session ses = sessions.current;
                if (ses == null) {
                    ses = hub.create(Prefs.backend(svc));
                    hub.select(ses);
                }
                sentAt = SystemClock.uptimeMillis();
                String e = hub.send(ses, text);
                if (e != null) toast(e);
            }

            @Override
            public void onEnd(String message) {
                talkDone();
                if (message != null) toast(message);
            }

            @Override
            public void onLevel(float level) {
                if (waves != null) waves.level(level);
            }

            @Override
            public void onStatus(String status) {
                if (waves != null) waves.setLive(status == null);
                noteStatus(status == null ? svc.getString(R.string.bubble_listening) : status);
            }
        });
        if (err != null) {
            toast(err);
            return;
        }
        talkListening = true;
        noteListening = true; // the pill shows what's heard
        applyEnabled(); // (kept out of Buddy's own screens until now: it's up while it listens)
        noteStatus(svc.getString(R.string.bubble_listening));
        showWaves(true);
    }

    private void talkDone() {
        talkListening = false;
        showWaves(false);
        noteDone();
        applyEnabled(); // (kept up only while it listened, it may go now)
    }

    /** Talk mode ends now: the bubble went away (hidden, dragged onto ✕, the screen locked) while it listened. */
    private void stopTalk() {
        if (talkListening) Voice.stopListening(); // (its listener's onEnd ends talk mode)
        if (talkListening || waves != null) talkDone();
    }

    /**
     * The waves show only while the bubble really listens: the recognizer can end without a word to its listener
     * (taken by another app, an error), and then they stayed on screen (issue #71). Checked once a second.
     */
    private final Runnable wavesWatch = new Runnable() {
        @Override
        public void run() {
            if (waves == null) return;
            if (!Voice.listening()) {
                talkDone();
                return;
            }
            root.postDelayed(this, 1000);
        }
    };

    /** The waves' own small window, centred under the bubble's face; touches go through it. */
    private void showWaves(boolean on) {
        if (!on) {
            if (waves != null) {
                waves.setVisibility(View.GONE);
                try {
                    wm.removeView(waves);
                } catch (Exception ignored) {
                }
                waves = null;
            }
            return;
        }
        showWaves(false);
        waves = new VoiceWaves(svc);
        waves.setLive(true);
        int w = dp(150), h = dp(44);
        int[] loc = new int[2];
        face.getLocationOnScreen(loc);
        WindowManager.LayoutParams p = new WindowManager.LayoutParams(w, h,
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE
                        | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS | WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                PixelFormat.TRANSLUCENT);
        p.gravity = Gravity.TOP | Gravity.START;
        p.x = Math.max(0, Math.min(screen().width() - w, loc[0] + face.getWidth() / 2 - w / 2));
        p.y = loc[1] + face.getHeight() + dp(8);
        wm.addView(waves, p);
        root.removeCallbacks(wavesWatch);
        root.postDelayed(wavesWatch, 1500); // (the recognizer gets a moment to start)
    }

    /** Moves the waves along when the bubble is dragged or snaps to an edge while listening. */
    private void followWaves() {
        if (waves == null) return;
        face.postOnAnimation(() -> {
            if (waves == null) return;
            WindowManager.LayoutParams p = (WindowManager.LayoutParams) waves.getLayoutParams();
            int[] loc = new int[2];
            face.getLocationOnScreen(loc);
            p.x = Math.max(0, Math.min(screen().width() - p.width, loc[0] + face.getWidth() / 2 - p.width / 2));
            p.y = loc[1] + face.getHeight() + dp(8);
            try {
                wm.updateViewLayout(waves, p);
            } catch (Exception ignored) {
            }
        });
    }

    private void noteStatus(String s) {
        pill.setText(s);
        pill.setVisibility(View.VISIBLE);
    }

    private void noteDone() {
        noteListening = false;
        refreshStatus();
        applyEnabled(); // (dictated over one of Buddy's screens: it stayed up for that)
    }

    /** Talk in the bubble: tap, speak, it sends when you stop. Tap again to send right away. */
    private void toggleMic() {
        if (Voice.listening()) {
            Voice.finishListening();
            return;
        }
        if (!Voice.micAllowed(svc)) {
            // only an activity can ask for the microphone permission
            toast(svc.getString(R.string.bubble_allow_mic_tap_mic));
            svc.startActivity(new android.content.Intent(svc, MainActivity.class)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK).putExtra("askMic", true));
            collapse();
            return;
        }
        final String before = input.getText().toString().trim();
        hideKeyboard();
        showVoiceBar(true);
        String err = Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
                voiceBar.setHeard(text);
            }

            @Override
            public void onFinal(String text) {
                input.setText(before.isEmpty() ? text : before + " " + text);
                micIdle();
                send();
            }

            @Override
            public void onEnd(String message) {
                micIdle();
                if (message != null) toast(message);
            }

            @Override
            public void onLevel(float level) {
                voiceBar.level(level);
            }

            @Override
            public void onStatus(String status) {
                voiceBar.setState(status);
            }
        });
        if (err != null) {
            showVoiceBar(false);
            toast(err);
        }
    }

    private void micIdle() {
        if (voiceBar != null) showVoiceBar(false);
        mic.setBackground(null);
        mic.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.MUTED));
        input.setHint(changing ? svc.getString(R.string.card_change_hint)
                : svc.getString(R.string.bubble_input_hint, sessions.current.brainName()));
    }

    private void stop() {
        if (!sessions.current.running) toast(svc.getString(R.string.bubble_nothing_running_chat));
        else hub.stop(sessions.current);
    }

    private void newChat(String backend) {
        hub.create(backend, true, pickDev);
        showingList = false;
        renderCurrent();
    }

    private void deleteChat(Sessions.Session ses) {
        if (ses != null) {
            readingPositions.remove(ses.id);
            if (ses.id.equals(lastChatId)) lastChatId = null;
        }
        hub.delete(ses);
        renderCurrent();
        if (showingList) renderSessionList();
    }

    /** The chats list or the new-chat picker is showing: no composer on phones; Pad mode keeps the bottom composer anchored. */
    private void showListMode() {
        listScroll.setVisibility(showingList ? View.VISIBLE : View.GONE);
        scrollFrame.setVisibility(showingList ? View.GONE : View.VISIBLE);
        if (composer != null && voiceBar != null && voiceBar.getVisibility() != View.VISIBLE) {
            composer.setVisibility((showingList && !padMode()) ? View.GONE : View.VISIBLE);
        }
        paintLive();
        reanchorPadWindow();
    }

    /** "+": pick the agent for a new chat, as in the app's New chat sheet. */
    private boolean picking;

    /** The picker's Linux tools switch: the Settings default each time it opens. */
    private boolean pickDev;

    /** The chip: pick this chat's model and effort (the next message uses them). */
    private boolean pickingModel;
    /** The quota badge: show visual 5h / weekly quota progress bars. */
    private boolean pickingQuota;

    private void showQuotaPanel() {
        dismissModelPopup();
        hideKeyboard();
        if (pickingQuota && showingList) {
            closePicker();
            return;
        }
        showingList = true;
        picking = false;
        pickingModel = false;
        pickingQuota = true;
        if (sessions != null && sessions.current != null && "agy".equals(sessions.current.backend)) {
            Usage.refreshAgyAsync(svc, () -> {
                updateQuotaBadge();
                if (pickingQuota && showingList) renderSessionList();
            });
        }
        if (padMode()) setAnswerVisible(true);
        renderSessionList();
        showListMode();
        updateViewing();
        updateHeader();
    }

    private void showModelPicker() {
        hideKeyboard();
        dismissAttachPopup();
        if (modelPopupCard != null) {
            dismissModelPopup();
            return;
        }
        if (sessions == null || sessions.current == null || root == null) return;
        final Sessions.Session ses = sessions.current;
        boolean pad = padMode();
        Rect u = usable();
        int hostW = root.getWidth() > 0 ? root.getWidth() : (pad ? padWindowWidth(u) : u.width());
        int cardW = Math.min(dp(316), Math.max(dp(236), hostW - dp(20)));
        int maxListH = Math.min(dp(340), Math.max(dp(180), u.height() * 48 / 100));

        ModelEffortCard card = new ModelEffortCard(svc, hub, ses, false, pad, maxListH, new ModelEffortCard.Host() {
            @Override
            public void onStateChanged() {
                updateHeader();
            }

            @Override
            public void onDismiss() {
                dismissModelPopup();
            }
        });
        modelPopupCard = card;

        if (pad && !answerVisible && padPopupSlot != null) {
            // Answer card is collapsed: place popup in dedicated slot above composer so WRAP_CONTENT window expands cleanly
            padPopupSlot.removeAllViews();
            FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                    cardW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.END);
            padPopupSlot.addView(card, slp);
            padPopupSlot.setVisibility(View.VISIBLE);
            reanchorPadWindow();
        } else {
            // Overlay scrim on top of root so chat messages remain visible behind the floating card
            FrameLayout scrim = new FrameLayout(svc);
            scrim.setClickable(true);
            scrim.setOnClickListener(v -> dismissModelPopup());

            int compH = composer != null && composer.getHeight() > 0 ? composer.getHeight() : dp(96);
            int[] rLoc = new int[2], cLoc = new int[2];
            root.getLocationOnScreen(rLoc);
            if (modelChip != null) modelChip.getLocationOnScreen(cLoc);
            int desiredLeft = modelChip != null ? (cLoc[0] - rLoc[0]) : dp(10);
            int startX = Math.max(dp(10), Math.min(hostW - cardW - dp(10), desiredLeft));

            FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                    cardW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
            clp.leftMargin = startX;
            clp.bottomMargin = compH + dp(pad ? 8 : 14);
            scrim.addView(card, clp);

            root.addView(scrim, new FrameLayout.LayoutParams(
                    FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
            modelPopupScrim = scrim;
        }
        updateHeader();
        card.setAlpha(0f);
        card.setTranslationY(dp(10));
        card.animate().alpha(1f).translationY(0f).setDuration(150).start();
    }

    private void dismissModelPopup() {
        boolean had = modelPopupCard != null || modelPopupScrim != null
                || (attachPopupCard == null && padPopupSlot != null && padPopupSlot.getVisibility() == View.VISIBLE);
        if (modelPopupScrim != null && root != null) {
            root.removeView(modelPopupScrim);
        }
        modelPopupScrim = null;
        modelPopupCard = null;
        if (attachPopupCard == null && padPopupSlot != null) {
            padPopupSlot.removeAllViews();
            padPopupSlot.setVisibility(View.GONE);
        }
        if (had) {
            updateHeader();
            reanchorPadWindow();
        }
    }

    private void closePicker() {
        pickingModel = false;
        pickingQuota = false;
        showingList = false;
        if (padMode()) resizeAnswerForPicker(false);
        renderCurrent();
        updateHeader();
        reanchorPadWindow();
    }

    private void resizeAnswerForPicker(boolean compactPicker) {
        reanchorPadWindow();
    }

    private void renderQuotaPanel() {
        final Sessions.Session ses = sessions.current;
        if (quotaAgent.isEmpty()) {
            quotaAgent = Usage.reports(ses.backend) ? ses.backend : "agy";
        }
        if ("codex".equals(quotaAgent) && Usage.bars(svc, "codex").isEmpty()) {
            new Thread(() -> {
                TokenStats.loadAll(svc);
                root.post(() -> {
                    updateQuotaBadge();
                    if (pickingQuota && showingList) renderSessionList();
                });
            }, "codex-quota-sync").start();
        }
        LinearLayout topBar = new LinearLayout(svc);
        topBar.setGravity(Gravity.CENTER_VERTICAL);
        topBar.setPaddingRelative(dp(6), dp(2), dp(6), dp(8));
        boolean loading = "agy".equals(quotaAgent) && Usage.isAgyRefreshing();
        TextView hint = Ui.text(svc, loading ? "正在同步最新额度…" : "剩余额度与重置时间", 12, Ui.MUTED);
        topBar.addView(hint, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView refreshBtn = Ui.single(Ui.text(svc, loading ? "刷新中…" : "刷新 ↻", 12, Ui.ACCENT_TEXT));
        refreshBtn.setBackground(rounded(Ui.CARD2, 12, Ui.OUTLINE, 1));
        refreshBtn.setPaddingRelative(dp(10), dp(4), dp(10), dp(4));
        refreshBtn.setOnClickListener(v -> {
            refreshBtn.setText("刷新中…");
            if ("agy".equals(quotaAgent)) {
                Usage.refreshAgyAsync(svc, () -> {
                    updateQuotaBadge();
                    if (pickingQuota && showingList) renderSessionList();
                });
            } else {
                new Thread(() -> {
                    TokenStats.loadAll(svc);
                    root.post(() -> {
                        updateQuotaBadge();
                        if (pickingQuota && showingList) renderSessionList();
                    });
                }, "quota-refresh").start();
            }
        });
        topBar.addView(refreshBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView doneBtn = Ui.single(Ui.text(svc, "返回", 12, Ui.MUTED));
        doneBtn.setPaddingRelative(dp(10), dp(4), dp(4), dp(4));
        doneBtn.setOnClickListener(v -> closePicker());
        topBar.addView(doneBtn, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        sessionList.addView(topBar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        // Agent tabs for Quota (Antigravity / Codex / Claude)
        java.util.List<String> qAgents = new java.util.ArrayList<>();
        for (String a : new String[]{"agy", "codex", "claude"}) {
            if (SetupState.signedIn(svc, a) || !Usage.bars(svc, a).isEmpty()) qAgents.add(a);
        }
        if (qAgents.size() > 1) {
            LinearLayout tabRow = new LinearLayout(svc);
            tabRow.setOrientation(LinearLayout.HORIZONTAL);
            tabRow.setPaddingRelative(dp(6), 0, dp(6), dp(8));
            for (final String qa : qAgents) {
                boolean active = qa.equals(quotaAgent);
                TextView pill = Ui.single(Ui.text(svc, Account.nameOf(qa), 12, active ? Ui.ACCENT_TEXT : Ui.MUTED));
                pill.setTypeface(Ui.sans(svc, active ? 600 : 400));
                pill.setPaddingRelative(dp(10), dp(4), dp(10), dp(4));
                pill.setBackground(rounded(active ? Ui.ACCENT_SOFT : Ui.CARD, 14, active ? Ui.ACCENT : Ui.OUTLINE, 1));
                pill.setOnClickListener(v -> {
                    quotaAgent = qa;
                    renderSessionList();
                });
                LinearLayout.LayoutParams qlp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                qlp.setMarginEnd(dp(6));
                tabRow.addView(pill, qlp);
            }
            sessionList.addView(tabRow, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }

        java.util.List<String[]> rows = Usage.bars(svc, quotaAgent);
        if (rows.isEmpty()) {
            String emptyMsg;
            if ("agy".equals(quotaAgent)) {
                emptyMsg = loading ? "正在拉取反重力 5h / 周额度，请稍候…" : "暂未获取到额度数据，请点击右上角「刷新 ↻」重试";
            } else {
                emptyMsg = "暂无 " + Account.nameOf(quotaAgent) + " 额度记录（发送一条消息或点刷新同步）";
            }
            TextView empty = Ui.text(svc, emptyMsg, 13, Ui.MUTED);
            empty.setPaddingRelative(dp(10), dp(18), dp(10), dp(18));
            sessionList.addView(empty);
            return;
        }
        String lastGroup = null;
        LinearLayout card = null;
        for (String[] row : rows) {
            String grp = row[0], label = row[1], reset = row[3];
            int pct = 0;
            try { pct = Integer.parseInt(row[2]); } catch (Exception ignored) {}
            if (!grp.equals(lastGroup)) {
                lastGroup = grp;
                card = new LinearLayout(svc);
                card.setOrientation(LinearLayout.VERTICAL);
                card.setBackground(rounded(0xFF22242B, 16, 0x28FFFFFF, 1));
                card.setPaddingRelative(dp(12), dp(10), dp(12), dp(10));
                TextView gh = Ui.title(svc, grp, 13);
                gh.setTextColor(Ui.MUTED);
                gh.setPaddingRelative(0, 0, 0, dp(6));
                card.addView(gh);
                LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                clp.setMargins(dp(4), dp(4), dp(4), dp(8));
                sessionList.addView(card, clp);
            }
            LinearLayout meta = new LinearLayout(svc);
            meta.setGravity(Gravity.CENTER_VERTICAL);
            TextView ltv = Ui.text(svc, label, 13, Ui.TEXT);
            TextView rtv = Ui.monoText(svc, pct + "%" + (reset.isEmpty() ? "" : " · " + reset), 11, Ui.MUTED);
            meta.addView(ltv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            meta.addView(rtv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            card.addView(meta, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

            // Visual horizontal progress bar
            FrameLayout track = new FrameLayout(svc);
            track.setBackground(rounded(0xFF333640, 5, 0, 0));
            final int barColor = pct >= 50 ? 0xFF34C759 : (pct >= 20 ? 0xFFFF9F0A : 0xFFFF453A);
            final int clamped = Math.max(0, Math.min(100, pct));
            View fill = new View(svc);
            fill.setBackground(rounded(barColor, 5, 0, 0));
            LinearLayout barRow = new LinearLayout(svc);
            barRow.setOrientation(LinearLayout.HORIZONTAL);
            if (clamped > 0) barRow.addView(fill, new LinearLayout.LayoutParams(0, dp(8), clamped));
            if (clamped < 100) barRow.addView(new View(svc), new LinearLayout.LayoutParams(0, dp(8), 100 - clamped));
            track.addView(barRow, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, dp(8)));
            LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(8));
            tlp.topMargin = dp(5);
            tlp.bottomMargin = dp(10);
            card.addView(track, tlp);
        }
    }

    private void showNewChat() {
        if (!showingList) rememberReadingPosition();
        dismissModelPopup();
        hideKeyboard();
        showingList = true;
        pickingModel = false;
        pickingQuota = false;
        picking = true;
        pickDev = Prefs.devMode(svc);
        renderSessionList();
        showListMode();
        updateViewing();
        updateHeader();
    }

    // ------------------------------------------------------------ sessions

    private void quickNewBubbleChat() {
        dismissModelPopup();
        String def = Prefs.backend(svc);
        if (!SetupState.signedIn(svc, def)) {
            for (Account acc : Account.ALL) {
                if (SetupState.signedIn(svc, acc.agent)) {
                    def = acc.agent;
                    break;
                }
            }
        }
        hub.create(def, true, Prefs.devMode(svc));
        showingList = false;
        picking = false;
        pickingModel = false;
        pickingQuota = false;
        renderCurrent();
        updateHeader();
    }

    private void renderRecentStrip() {
        if (recentBar == null || recentStrip == null) return;
        if (showingList) {
            recentBar.setVisibility(View.GONE);
            return;
        }
        java.util.List<Sessions.Session> items = new java.util.ArrayList<>();
        for (Sessions.Session s : sessions.all) {
            if (!s.parent.isEmpty() || s.sideChat || s.archived || (s.messages.isEmpty() && !s.running)) continue;
            if (s.running || s == sessions.current) items.add(s);
        }
        for (Sessions.Session s : sessions.all) {
            if (items.size() >= 6) break;
            if (!s.parent.isEmpty() || s.sideChat || s.archived || (s.messages.isEmpty() && !s.running) || items.contains(s)) continue;
            items.add(s);
        }
        if (items.size() < 2) {
            recentBar.setVisibility(View.GONE);
            return;
        }
        recentStrip.removeAllViews();
        recentBar.setVisibility(View.VISIBLE);
        for (final Sessions.Session s : items) {
            boolean cur = s == sessions.current;
            LinearLayout pillBtn = new LinearLayout(svc);
            pillBtn.setOrientation(LinearLayout.HORIZONTAL);
            pillBtn.setGravity(Gravity.CENTER_VERTICAL);
            pillBtn.setPaddingRelative(dp(9), dp(4), dp(9), dp(4));
            pillBtn.setBackground(rounded(cur ? Ui.ACCENT_SOFT : Ui.CARD, 14, cur ? Ui.ACCENT : Ui.OUTLINE, 1));
            if (s.running) {
                View dot = Ui.dot(svc, Ui.ACCENT, 6);
                LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(dp(6), dp(6));
                dlp.setMarginEnd(dp(5));
                pillBtn.addView(dot, dlp);
            }
            TextView tv = Ui.single(Ui.text(svc, s.label(), 11, cur ? Ui.ACCENT_TEXT : Ui.TEXT2));
            tv.setTypeface(Ui.sans(svc, cur ? 600 : 400));
            tv.setMaxWidth(dp(120));
            pillBtn.addView(tv);
            pillBtn.setOnClickListener(v -> {
                if (s != sessions.current) {
                    rememberReadingPosition();
                    hub.select(s);
                    showingList = false;
                    picking = false;
                    pickingModel = false;
                    pickingQuota = false;
                    renderCurrent();
                    updateHeader();
                }
            });
            LinearLayout.LayoutParams lpPill = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            lpPill.setMarginEnd(dp(6));
            recentStrip.addView(pillBtn, lpPill);
        }
    }

    private void toggleSessionList() {
        dismissModelPopup();
        boolean wasList = showingList;
        showingList = !showingList || picking || pickingModel || pickingQuota;
        picking = false;
        pickingModel = false;
        pickingQuota = false;
        if (showingList && !wasList) rememberReadingPosition();
        if (showingList) {
            hideKeyboard();
            renderSessionList();
        }
        showListMode();
        updateViewing();
        updateHeader();
        if (!showingList && wasList) {
            if (renderedFor != sessions.current) renderCurrent();
            else resumeReadingPosition();
        }
    }

    private void renderSessionList() {
        sessionList.removeAllViews();
        if (pickingQuota) {
            renderQuotaPanel();
            return;
        }
        if (picking) {
            renderNewChat();
            return;
        }
        // Top controls: filter chips + quick "+ 新建" + search field (kept outside rowsContainer so typing keeps focus)
        LinearLayout bar = new LinearLayout(svc);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(dp(8), dp(4), dp(8), dp(6));

        final LinearLayout rowsContainer = new LinearLayout(svc);
        rowsContainer.setOrientation(LinearLayout.VERTICAL);

        final Runnable[] rebuildRows = new Runnable[1];
        final LinearLayout chipsRow = new LinearLayout(svc);
        chipsRow.setOrientation(LinearLayout.HORIZONTAL);
        chipsRow.setGravity(Gravity.CENTER_VERTICAL);

        final Runnable refreshChips = () -> {
            chipsRow.removeAllViews();
            String[] labels = {
                    svc.getString(R.string.bubble_filter_all),
                    svc.getString(R.string.bubble_filter_running),
                    svc.getString(R.string.bubble_filter_pinned)
            };
            for (int i = 0; i < labels.length; i++) {
                final int mode = i;
                boolean on = bubbleFilterMode == mode;
                TextView ch = Ui.single(Ui.text(svc, labels[i], 12, on ? Ui.ACCENT_TEXT : Ui.MUTED));
                ch.setTypeface(Ui.sans(svc, on ? 600 : 400));
                ch.setPaddingRelative(dp(10), dp(4), dp(10), dp(4));
                ch.setBackground(rounded(on ? Ui.ACCENT_SOFT : Ui.CARD, 14, on ? Ui.ACCENT : Ui.OUTLINE, 1));
                ch.setOnClickListener(v -> {
                    bubbleFilterMode = mode;
                    rebuildRows[0].run();
                });
                LinearLayout.LayoutParams lpCh = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lpCh.setMarginEnd(dp(6));
                chipsRow.addView(ch, lpCh);
            }
        };

        bar.addView(chipsRow, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        TextView newBtn = Ui.single(Ui.text(svc, svc.getString(R.string.bubble_quick_new_btn), 12, Ui.ACCENT_TEXT));
        newBtn.setTypeface(Ui.sans(svc, 600));
        newBtn.setPaddingRelative(dp(10), dp(4), dp(10), dp(4));
        newBtn.setBackground(rounded(Ui.ACCENT_SOFT, 14, 0, 0));
        newBtn.setOnClickListener(v -> quickNewBubbleChat());
        newBtn.setOnLongClickListener(v -> {
            showNewChat();
            return true;
        });
        bar.addView(newBtn);
        sessionList.addView(bar, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        EditText search = new EditText(svc);
        search.setHint(svc.getString(R.string.bubble_search_chats_hint));
        search.setHintTextColor(Ui.MUTED);
        search.setTextColor(Ui.TEXT);
        search.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        search.setSingleLine(true);
        search.setText(bubbleFilterQuery);
        search.setPaddingRelative(dp(12), dp(7), dp(12), dp(7));
        search.setBackground(rounded(Ui.CARD, 12, Ui.OUTLINE, 1));
        LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        slp.setMargins(dp(8), 0, dp(8), dp(6));
        sessionList.addView(search, slp);
        sessionList.addView(rowsContainer, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        rebuildRows[0] = () -> {
            refreshChips.run();
            rowsContainer.removeAllViews();
            String q = bubbleFilterQuery == null ? "" : bubbleFilterQuery.trim().toLowerCase(java.util.Locale.ROOT);
            java.util.List<Sessions.Session> waiting = new java.util.ArrayList<>();
            java.util.List<Sessions.Session> pinnedChats = new java.util.ArrayList<>();
            java.util.List<Sessions.Session> recent = new java.util.ArrayList<>();
            int ordinary = 0;
            for (Sessions.Session s : sessions.all) {
                if (!s.parent.isEmpty() || s.sideChat) continue;
                if (s.messages.isEmpty() && !s.running && !waitingIn(s)) continue;
                if (bubbleFilterMode == 1 && !s.running) continue;
                if (bubbleFilterMode == 2 && !s.pinned) continue;
                if (!q.isEmpty() && !matchesBubbleQuery(s, q)) continue;
                if (waitingIn(s)) waiting.add(s);
                else if (s.archived) continue;
                else if (s.pinned) pinnedChats.add(s);
                else if (s.running || !q.isEmpty() || bubbleFilterMode != 0 || ordinary++ < 30) recent.add(s);
            }
            addSessionSectionTo(rowsContainer, R.string.bubble_waiting_chats, waiting);
            addSessionSectionTo(rowsContainer, R.string.sidebar_pinned, pinnedChats);
            addSessionSectionTo(rowsContainer, R.string.sidebar_recent, recent);
            if (waiting.isEmpty() && pinnedChats.isEmpty() && recent.isEmpty()) {
                TextView empty = Ui.text(svc, svc.getString(R.string.bubble_no_matching_chats), 13, Ui.MUTED);
                empty.setPaddingRelative(dp(12), dp(16), dp(12), dp(16));
                rowsContainer.addView(empty);
            }
        };
        search.addTextChangedListener(new android.text.TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {
            }

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
            }

            @Override
            public void afterTextChanged(android.text.Editable s) {
                noteInputActivity();
                bubbleFilterQuery = s.toString();
                rebuildRows[0].run();
            }
        });
        rebuildRows[0].run();
    }

    private static boolean matchesBubbleQuery(Sessions.Session s, String q) {
        if (s.label().toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        if (Account.nameOf(s.backend).toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        for (int i = s.messages.size() - 1; i >= 0 && i >= s.messages.size() - 8; i--) {
            if (s.messages.get(i).text.toLowerCase(java.util.Locale.ROOT).contains(q)) return true;
        }
        return false;
    }

    private void addSessionSectionTo(LinearLayout target, int title, java.util.List<Sessions.Session> chats) {
        if (chats.isEmpty()) return;
        TextView section = Ui.text(svc, svc.getString(title), 12, Ui.MUTED);
        section.setPaddingRelative(dp(8), dp(8), dp(8), dp(4));
        target.addView(section, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        for (final Sessions.Session ses : chats) {
            target.addView(chatRow(ses), new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    /** A chat, laid out like the app's Chats tab: agent tile, title and time, agent · model, last message. */
    private View chatRow(final Sessions.Session ses) {
        LinearLayout r = Ui.listRow(svc);
        r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
        r.addView(Ui.agentTile(svc, ses.backend));
        LinearLayout col = new LinearLayout(svc);
        col.setOrientation(LinearLayout.VERTICAL);
        col.setPaddingRelative(dp(14), 0, 0, 0);
        LinearLayout first = new LinearLayout(svc);
        first.setGravity(Gravity.CENTER_VERTICAL);
        first.addView(Ui.single(Ui.title(svc, ses.label(), 15)), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        if (ses.collab) {
            TextView cTag = Ui.monoText(svc, svc.getString(R.string.collab_chip_off), 10, Ui.ACCENT_TEXT);
            cTag.setPaddingRelative(dp(5), dp(1), dp(5), dp(1));
            cTag.setBackground(rounded(Ui.ACCENT_SOFT, 6, 0, 0));
            LinearLayout.LayoutParams ctp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            ctp.setMarginStart(dp(6));
            first.addView(cTag, ctp);
        }
        if (ses.schedule != null) { // a scheduled task
            ImageView clock = Ui.icon(svc, R.drawable.ms_schedule, Ui.MUTED, 14);
            clock.setContentDescription(svc.getString(R.string.schedule_marker));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(dp(14), dp(14));
            cp.setMarginStart(dp(8));
            first.addView(clock, cp);
        }
        TextView time = Ui.monoText(svc, MainActivity.ago(ses.updated), 12, Ui.MUTED);
        time.setPaddingRelative(dp(8), 0, 0, 0);
        first.addView(time);
        if (ses == sessions.current) {
            ImageView current = Ui.icon(svc, R.drawable.ms_check, Ui.ACCENT_TEXT, 15);
            LinearLayout.LayoutParams status = new LinearLayout.LayoutParams(dp(15), dp(15));
            status.setMarginStart(dp(6));
            first.addView(current, status);
        }
        if (ses.unread) {
            View d = Ui.dot(svc, Ui.OK, 8);
            ((LinearLayout.LayoutParams) d.getLayoutParams()).setMarginStart(dp(6));
            first.addView(d);
        }
        col.addView(first);
        col.addView(Ui.single(Ui.monoText(svc, Account.cliOf(ses.backend) + " · "
                + Models.shownModel(ses).toLowerCase(Ui.locale(svc)), 12, Ui.MUTED)));
        if (ses.running) {
            TextView st = Ui.single(Ui.monoText(svc, ses.status.isEmpty() ? svc.getString(R.string.bubble_chat_row_working) : ses.status, 12, Ui.ACCENT_TEXT));
            st.setPaddingRelative(0, dp(4), 0, dp(6));
            col.addView(st);
            col.addView(Ui.thinBar(svc));
        } else {
            String last = "";
            for (int i = ses.messages.size() - 1; i >= 0; i--) {
                Sessions.Msg m = ses.messages.get(i);
                if ((m.kind == Kind.BUDDY || m.kind == Kind.USER) && !m.preview().isEmpty()) {
                    String t = Ui.linkText(m.preview()).replace('\n', ' ');
                    last = m.kind == Kind.USER ? svc.getString(R.string.bubble_chat_row_you, t) : t;
                    break;
                }
            }
            if (!last.isEmpty()) {
                TextView l = Ui.text(svc, last, 14, Ui.MUTED);
                l.setMaxLines(2);
                l.setEllipsize(TextUtils.TruncateAt.END);
                l.setPaddingRelative(0, dp(4), 0, 0);
                col.addView(l);
            }
        }
        r.addView(col, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
        r.setOnClickListener(v -> {
            rememberReadingPosition();
            hub.select(ses);
            showingList = false;
            picking = false;
            pickingModel = false;
            pickingQuota = false;
            renderCurrent();
            updateHeader();
        });
        // long-press to delete, as in the app (asked right in the row: the bubble can't show a dialog)
        r.setOnLongClickListener(v -> {
            vibrate(20);
            r.removeAllViews();
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.addView(Ui.text(svc, svc.getString(R.string.bubble_delete_chat), 15, Ui.TEXT), new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            Button cancel = actionButton(svc.getString(android.R.string.cancel), Ui.CARD);
            cancel.setOnClickListener(x -> renderSessionList());
            r.addView(cancel);
            Button del = actionButton(svc.getString(R.string.bubble_delete), Ui.ERR_SOFT);
            del.setTextColor(Ui.ERR);
            del.setOnClickListener(x -> deleteChat(ses));
            LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            dlp.setMarginStart(dp(8));
            r.addView(del, dlp);
            r.setOnClickListener(null);
            r.setOnLongClickListener(null);
            return true;
        });
        return r;
    }

    /** The agents for a new chat, like the app's New chat sheet (the ones not set up open their setup). */
    private void renderNewChat() {
        TextView h = Ui.title(svc, svc.getString(R.string.bubble_new_chat), 18);
        h.setPaddingRelative(dp(8), dp(8), 0, dp(8));
        sessionList.addView(h);
        LinearLayout sw = Ui.switchRow(svc, svc.getString(R.string.chat_linux_tools),
                svc.getString(R.string.chat_linux_tools_info), pickDev, on -> pickDev = on);
        sw.setPaddingRelative(dp(8), dp(4), dp(8), dp(12));
        sessionList.addView(sw, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        String def = Prefs.backend(svc);
        for (Account acc : Account.ALL) {
            boolean ready = SetupState.signedIn(svc, acc.agent);
            LinearLayout r = Ui.listRow(svc);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(8), dp(12), dp(8), dp(12));
            if (!ready) r.setAlpha(0.45f);
            r.addView(Ui.agentTile(svc, acc.agent));
            LinearLayout t = new LinearLayout(svc);
            t.setOrientation(LinearLayout.VERTICAL);
            t.setPaddingRelative(dp(14), 0, 0, 0);
            LinearLayout tr = new LinearLayout(svc);
            tr.setGravity(Gravity.CENTER_VERTICAL);
            tr.addView(Ui.title(svc, acc.name(), 15));
            if (acc.agent.equals(def)) {
                TextView tag = Ui.monoText(svc, svc.getString(R.string.bubble_agent_default), 11, Ui.ACCENT_TEXT);
                tag.setPaddingRelative(dp(6), dp(1), dp(6), dp(1));
                tag.setBackground(rounded(Ui.ACCENT_SOFT, 6, 0, 0));
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tp.setMarginStart(dp(8));
                tr.addView(tag, tp);
            }
            if (acc.freeTier()) {
                LinearLayout.LayoutParams tp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                tp.setMarginStart(dp(8));
                tr.addView(Ui.freeTag(svc), tp);
            }
            t.addView(tr);
            t.addView(Ui.text(svc, ready ? acc.tagline() : svc.getString(SetupState.installed(svc, acc.agent)
                    ? R.string.bubble_agent_not_signed_in : R.string.bubble_agent_not_installed), 13, Ui.MUTED));
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            r.addView(Ui.icon(svc, R.drawable.ms_chevron_right, Ui.MUTED, 22));
            r.setOnClickListener(v -> {
                picking = false;
                if (ready) {
                    newChat(acc.agent);
                } else {
                    collapse();
                    svc.startActivity(new android.content.Intent(svc, SignInActivity.class).putExtra("agent", acc.agent)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                }
            });
            sessionList.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
    }

    /** Show the current chat's history in the panel. */
    private void renderCurrent() {
        Sessions.Session ses = sessions.current;
        if (renderedFor != null && renderedFor != ses && !showingList) {
            rememberReadingPosition();
        }
        if (!showingList) picking = pickingModel = pickingQuota = false;
        showListMode();
        scrollToken++;
        restoringScroll = true;
        messages.removeAllViews();
        endSeen[0] = 0;
        endSeen[1] = 0;
        scroll.scrollTo(0, 0);
        log = null;
        renderedFor = ses;
        if (ses == null) {
            restoringScroll = false;
            return;
        }
        lastChatId = ses.id;
        switchOverlayDraft(ses.id);
        if (ses.messages.isEmpty()) {
            TextView hint = Ui.text(svc, svc.getString(R.string.bubble_empty_chat, ses.brainName()), 14, Ui.MUTED);
            hint.setGravity(Gravity.CENTER);
            hint.setPaddingRelative(dp(24), dp(32), dp(24), 0);
            hint.setTag("hint"); // removed by the first message
            messages.addView(hint, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        // the panel is the quick view: a long chat's latest part (all of it is in the app, a page at a time)
        int from = Math.max(0, ses.messages.size() - Sessions.PAGE);
        bulkRendering = true;
        try {
            for (Sessions.Msg m : new java.util.ArrayList<>(ses.messages.subList(from, ses.messages.size()))) showMessage(m);
        } finally {
            bulkRendering = false;
        }
        if (log != null && !ses.running) log.finish();
        if (padComposerBg != null) padComposerBg.setPrismActive(ses.running);
        input.setHint(svc.getString(R.string.bubble_input_hint, ses.brainName()));
        updateViewing();
        refreshStatus();
        restoreOrScrollToEnd(ses);
    }

    private void persistOverlayDraft() {
        if (restoringDraft || sessions == null || sessions.current == null || input == null) return;
        String id = sessions.current.id;
        Drafts.Entry cur = Drafts.load(svc, id);
        Drafts.save(svc, id, input.getText().toString(), pendingAttachments, cur.linux, cur.quote);
    }

    private void syncOverlayDraftFromDisk(String chat) {
        if (chat == null || input == null) return;
        Drafts.Entry saved = Drafts.load(svc, chat);
        if (saved.text.isEmpty() && saved.files.isEmpty()) return;
        restoringDraft = true;
        try {
            pendingAttachments.clear();
            pendingAttachments.addAll(saved.files);
            input.setText(saved.text);
            input.setSelection(input.length());
            renderPendingStrip();
        } finally {
            restoringDraft = false;
        }
    }

    private void switchOverlayDraft(String chat) {
        if (chat == null || chat.equals(draftChat)) return;
        if (draftChat != null && sessions.find(draftChat) != null) {
            Drafts.Entry prev = Drafts.load(svc, draftChat);
            Drafts.save(svc, draftChat, input.getText().toString(), pendingAttachments, prev.linux, prev.quote);
        }
        overlayDrafts.clear();
        draftChat = chat;
        restoringDraft = true;
        try {
            Drafts.Entry saved = Drafts.load(svc, chat);
            pendingAttachments.clear();
            pendingAttachments.addAll(saved.files);
            input.setText(saved.text);
            input.setSelection(input.length());
            renderPendingStrip();
        } finally {
            restoringDraft = false;
        }
    }

    private Sessions.Session renderedFor;

    /** Tell the hub which chat the open panel is showing, so its replies aren't marked unread. */
    private void updateViewing() {
        Sessions.Session now = expanded && !showingList ? sessions.current : null;
        if (now == viewingSes) return;
        if (viewingSes != null) hub.setViewing(viewingSes, false);
        viewingSes = now;
        if (now != null) hub.setViewing(now, true);
    }

    private void updateHeader() {
        Sessions.Session ses = sessions.current;
        header.setText(pickingQuota ? "额度监控"
                : pickingModel ? svc.getString(R.string.bubble_model_effort_title)
                : picking ? svc.getString(R.string.bubble_new_chat)
                : showingList ? svc.getString(R.string.bubble_chats_title) : ses.label());
        renderRecentStrip();
        subtitle.setText(modelPopupCard != null && modelPopupCard.isShowingEffort()
                ? svc.getString(R.string.picker_select_effort) : Models.chip(ses));
        modelChip.setVisibility((showingList && !padMode()) ? View.GONE : View.VISIBLE);
        updateQuotaBadge();
        renderHelpers(showingList ? null : ses);
        linuxTag.setVisibility(!showingList && ses.dev ? View.VISIBLE : View.GONE);
        bgChip.setVisibility(!showingList && Linux.installed(svc) ? View.VISIBLE : View.GONE);
        approvals.setVisibility(View.GONE);
        paintBackgroundChip();
        checkBackground(false);
        boolean working = !showingList && (ses.running || controlling);
        strip.setVisibility(working ? View.VISIBLE : View.GONE);
        stripText.setText(!ses.status.isEmpty() ? ses.status
                : svc.getString(ses.running ? R.string.bubble_working : R.string.bubble_using_phone));
        if (log != null) log.setLive(ses.running);
        updateGlow(ses.running || controlling);
    }

    /** Open this chat in the app (with what's typed so far); attach: straight to the attachment sheet. */
    private void openInApp(boolean attach) {
        openInApp(attach, null);
    }

    /** files: attachments already in Buddy's storage (pasted images), to go with the draft. */
    private void openInApp(boolean attach, java.util.ArrayList<String> files) {
        if (sessions.current == null) return;
        String id = sessions.current.id;
        String draft = input.getText().toString();
        java.util.ArrayList<String> allFiles = new java.util.ArrayList<>(pendingAttachments);
        if (files != null) {
            for (String f : files) if (!allFiles.contains(f)) allFiles.add(f);
        }
        Drafts.Entry existing = Drafts.load(svc, id);
        Drafts.save(svc, id, draft, allFiles, existing.linux, existing.quote);

        android.content.Intent i = new android.content.Intent(svc, ChatActivity.class)
                .putExtra("id", id)
                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP);
        if (!draft.trim().isEmpty()) i.putExtra("draft", draft);
        if (attach) i.putExtra("attach", true);
        if (!allFiles.isEmpty()) i.putStringArrayListExtra("files", allFiles);
        restoringDraft = true;
        try {
            input.setText("");
            pendingAttachments.clear();
            renderPendingStrip();
            collapse();
        } finally {
            restoringDraft = false;
        }
        svc.startActivity(i);
    }

    // ------------------------------------------------------- hub listener

    @Override
    public void onChatsChanged() {
        if (sessions.current != null && renderedFor != sessions.current && !showingList) {
            renderCurrent();
            return;
        }
        paintLive();
        refreshStatus();
        if (showingList) renderSessionList();
        else if (expanded && renderedFor != null && sessions.find(renderedFor.id) != null) restoreUnsent(renderedFor);
    }

    /** Notes the user added before pressing Stop go back into the message box, to send or delete. */
    private void restoreUnsent(Sessions.Session ses) {
        if (ses.running) return;
        String text = hub.takeUnsent(ses);
        if (text == null) return;
        String now = input.getText().toString();
        input.setText(now.trim().isEmpty() ? text : now + "\n" + text);
        input.setSelection(input.length());
    }

    /** The chat's earlier messages changed (an edit cut them, issue #44): drawn anew on the next change, not added to. */
    void redrawLater(Sessions.Session ses) {
        if (renderedFor == ses) renderedFor = null;
    }

    @Override
    public void onMessage(Sessions.Session ses, Sessions.Msg msg) {
        if (ses == sessions.current && renderedFor == ses) showMessage(msg);
        if (msg.kind == Kind.BUDDY && !(expanded && ses == sessions.current && !showingList)) vibrate(30);
    }

    /** The approval being asked right now (shown inline in the chat screen too), or null. */
    String pendingConfirmText() {
        return pendingConfirm == null ? null : confirmText.getText().toString();
    }

    /** The answers of the question being asked right now, or null when it's an approval (or nothing). */
    java.util.List<String> pendingOptions() {
        return pendingConfirm != null && asking ? askOptions : null;
    }

    /** An answer picked on the chat screen's inline question card. */
    void pickFromApp(String option) {
        if (pendingConfirm != null && asking) answerOption(option);
    }

    /** Answer from the chat screen's inline approval card. */
    void answerFromApp(boolean approved) {
        if (pendingConfirm != null) answerConfirm(approved);
    }

    /** "Change" from the chat screen's inline approval card. */
    void changeFromApp(String change) {
        if (pendingConfirm != null) answerChange(change);
    }

    /** The user tapped Change: the composer (typing or the mic) now answers the card with what to change. */
    private boolean changing;

    private void startChange() {
        if (pendingConfirm == null) return;
        stopCountdown();
        changing = true;
        // the answer buttons make the card too tall to leave the text field above the keyboard
        confirmOptions.setVisibility(View.GONE);
        confirmOwn.setVisibility(View.GONE);
        confirmCard.requestLayout();
        // a card on its own has no message box showing: the answer is typed there, so it comes back under the card
        if (cardOnly && composer != null) composer.setVisibility(View.VISIBLE);
        input.setHint(svc.getString(asking ? R.string.card_answer_hint : R.string.card_change_hint));
        input.requestFocus();
        input.postDelayed(() -> {
            InputMethodManager imm = svc.getSystemService(InputMethodManager.class);
            imm.showSoftInput(input, 0);
        }, 150);
    }

    private void endChange() {
        changing = false;
        if (cardOnly && composer != null) composer.setVisibility(View.GONE);
        input.setHint(svc.getString(R.string.bubble_input_hint, sessions.current.brainName()));
        hideKeyboard();
        if (asking) {
            confirmOptions.setVisibility(View.VISIBLE);
            confirmOwn.setVisibility(View.VISIBLE);
        }
        confirmCard.requestLayout();
    }

    private void answerChange(String change) {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        // OpenCode chats show the answer on the approval step itself (it arrives after the answer)
        if (cardChat != null && !"opencode".equals(cardChat.backend)) {
            hub.note(cardChat, Kind.STEP, svc.getString(asking ? R.string.card_note_answered : R.string.card_note_change_requested,
                    clip(change, 80)));
        }
        if (cb != null) cb.onAnswer(false, change);
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    /**
     * countdown: seconds after which the card approves itself unless the user stops it (0: it waits for the user);
     * key, from: see Card.
     */
    void askConfirm(String summary, String chat, int countdown, ConfirmCallback cb, String key, String from) {
        Card c = new Card(summary, null, chat, cb, true, countdown);
        showFrom(c, key, from);
    }

    /** A card's label when it comes from outside Buddy: from the computer it names, or from another session. */
    private String otherLabel(String label) {
        String from = shownCard == null ? null : shownCard.from;
        return from != null ? svc.getString(R.string.card_label_from, label, from.toUpperCase(java.util.Locale.ROOT))
                : svc.getString(R.string.card_label_other_session, label);
    }

    /** A card from a session (key: an outside one, or null; from: the computer that asks), unless it was just stopped. */
    private void showFrom(Card c, String key, String from) {
        c.key = key;
        c.from = from;
        if (key != null && Background.outsideStopped(key) != null) { // stopped while this card was on its way
            c.cb.onAnswer(false, null);
            return;
        }
        showCard(c);
    }

    /** The user stopped this outside session: its cards, shown or queued, are answered no. */
    void denyFrom(String key) {
        for (Card c : new java.util.ArrayList<>(queued)) {
            if (!key.equals(c.key)) continue;
            queued.remove(c);
            c.cb.onAnswer(false, null);
        }
        paintCardLabel();
        if (shownCard != null && key.equals(shownCard.key) && pendingConfirm == shownCard.cb) {
            ConfirmCallback cb = shownCard.cb;
            cancelConfirm(cb);
            cb.onAnswer(false, null);
        }
        hub.changed();
    }

    // ------------------------------------------------------------ countdown

    private final Runnable countdownTick = new Runnable() {
        @Override
        public void run() {
            if (pendingConfirm == null || countdownEnd == 0) return;
            long left = countdownEnd - SystemClock.elapsedRealtime();
            if (left <= 0) {
                autoApprove();
                return;
            }
            countdownBar.setProgress((int) (1000 * left / countdownLength));
            countdownText.setText(svc.getString(R.string.card_countdown, (int) ((left + 999) / 1000)));
            // a handler, not an animator: animations turned off in the phone's settings would end it at once
            root.postDelayed(this, 50);
        }
    };

    private void startCountdown(int seconds) {
        countdownLength = seconds * 1000L;
        countdownEnd = SystemClock.elapsedRealtime() + countdownLength;
        setCardLabel(svc.getString(R.string.card_label_countdown));
        countdownRow.setVisibility(View.VISIBLE);
        root.removeCallbacks(countdownTick);
        countdownTick.run();
        hub.changed(); // the chat screen's card shows it too
    }

    /** The user stopped the countdown (a tap on it, or Change): the card now waits for them like any other. */
    void stopCountdown() {
        if (countdownEnd == 0) return;
        endCountdown();
        setCardLabel(cardChat == null ? otherLabel(svc.getString(R.string.card_label_approval))
                : svc.getString(R.string.card_label_approval));
        if (cardChat != null) hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_countdown_stopped));
        hub.changed();
    }

    private void endCountdown() {
        countdownEnd = 0;
        root.removeCallbacks(countdownTick);
        countdownRow.setVisibility(View.GONE);
    }

    /** When the card's countdown ends (elapsedRealtime ms) and its length, or {0, 0} without one (for the chat screen). */
    long[] countdown() {
        return pendingConfirm == null || countdownEnd == 0 ? new long[]{0, 0} : new long[]{countdownEnd, countdownLength};
    }

    private void autoApprove() {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cardChat != null && !"opencode".equals(cardChat.backend)) {
            hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_auto_approved, confirmText.getText().toString().trim()));
        }
        if (cb != null) cb.onAutoApproved();
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    /**
     * The ask tool: the same card, with a button per answer and one to type an answer instead. handsOn: the user has a
     * step to do on the screen first (marks show where), so the card waits by the bubble, the question in its pill,
     * and opens when they tap it. key, from: see Card.
     */
    void askQuestion(String question, java.util.List<String> options, String chat, boolean handsOn, ConfirmCallback cb,
                     String key, String from) {
        Card c = new Card(question, options, chat, cb, !handsOn, 0);
        showFrom(c, key, from);
    }

    /** The waiting card has a step for the user to do on the screen first (see askQuestion). */
    private boolean handsOn;

    /** The Buddy chat the waiting card belongs to, or null when it comes from another session (a terminal…). */
    private Sessions.Session cardChat;

    /** The chat the waiting card belongs to (null: none, or another session). */
    Sessions.Session pendingChat() {
        return pendingConfirm == null ? null : cardChat;
    }

    /** The panel shows the waiting card alone (one from another session): no chat, list, header or message box. */
    private boolean cardOnly;
    private View cardHide;
    private final java.util.Map<View, Integer> beforeCardOnly = new java.util.HashMap<>();

    private void cardOnly(boolean on) {
        if (on == cardOnly) return;
        cardOnly = on;
        if (cardHide != null) cardHide.setVisibility(on ? View.VISIBLE : View.GONE);
        for (int i = 0; i < panel.getChildCount(); i++) {
            View v = panel.getChildAt(i);
            if (v == confirmCard) continue;
            if (on) {
                beforeCardOnly.put(v, v.getVisibility());
                v.setVisibility(View.GONE);
            } else {
                Integer was = beforeCardOnly.get(v);
                if (was != null) v.setVisibility(was);
            }
        }
        if (!on) {
            beforeCardOnly.clear();
            showListMode(); // the chat or the list, as it is now
        }
        if (expanded) {
            applyExpandedParams();
            wm.updateViewLayout(root, lp);
            if (!on) fitPanelHeight();
        }
    }

    /** Shows the card, or queues it while another one waits for the user. */
    private void showCard(Card card) {
        if (pendingConfirm != null) {
            queued.add(card);
            paintCardLabel();
            hub.changed();
            return;
        }
        shownCard = card;
        String text = card.text, chat = card.chat;
        java.util.List<String> options = card.options;
        boolean open = card.open;
        endCountdown();
        if (changing) endChange();
        pendingConfirm = card.cb;
        handsOn = !open;
        cardChat = chat == null ? null : sessions.find(chat);
        if (cardChat != null && cardChat != sessions.current) { // show the chat that's asking
            sessions.select(cardChat);
            showingList = false;
        }
        // a card from another session (a terminal, Remote Control) belongs to no chat: it shows on its own, not under
        // the messages of whichever chat was open last, where it read as that chat's
        cardOnly(chat == null && open);
        asking = options != null;
        askOptions = options;
        String label = svc.getString(asking ? R.string.card_label_question : R.string.card_label_approval);
        setCardLabel(cardChat == null ? otherLabel(label) : label);
        confirmOptions.removeAllViews();
        if (asking) for (String o : options) confirmOptions.addView(optionButton(o, false, v -> answerOption(o)));
        layoutOptions();
        confirmOptions.setVisibility(asking ? View.VISIBLE : View.GONE);
        confirmOwn.setVisibility(asking ? View.VISIBLE : View.GONE);
        // a question only needs Skip in the bottom row
        confirmDeny.setText(asking ? R.string.card_skip : R.string.card_deny);
        confirmDeny.setTextColor(asking ? Ui.TEXT : Ui.ERR);
        confirmDeny.setBackground(rounded(asking ? Ui.CARD : Ui.ERR_SOFT, 16, 0, 0));
        confirmChange.setVisibility(asking ? View.GONE : View.VISIBLE);
        confirmApprove.setVisibility(asking ? View.GONE : View.VISIBLE);
        if (asking) confirmRow.setPaddingRelative(0, dp(8), 0, 0);
        else confirmRow.setPaddingRelative(0, 0, 0, 0);
        confirmText.setText(text);
        confirmCard.setVisibility(View.VISIBLE);
        refreshStatus();
        vibrate(60);
        if (!open) collapse(); // the screen stays free for the step; the pill asks
        // in the chat's own screen the card shows there, with the same buttons: no panel popping up over it (#41)
        else if (!hub.onScreen(cardChat) && !(MainActivity.shown && cardChat != null && Prefs.bubbleHideInApp(svc)
                && Prefs.hadReply(svc))) expand(); // (the chat list shows it too: issue #73)
        // on the lock screen the card waits out of sight (a notification says so): approving needs the phone unlocked
        applyEnabled();
        if (card.countdown > 0) startCountdown(card.countdown);
        hub.changed();
        speakCard(card);
    }

    // ------------------------------------------------------------ cards by voice (issue #27)

    /**
     * With "Read replies aloud" on, a card is read aloud too (someone using the phone without looking at it would
     * not know the agent is waiting). With "Answer cards by voice" on as well, Buddy then listens for the answer:
     * "approve" or "deny" for an approval, an option or the user's own words for a question. Not while the phone is
     * locked: there an approval takes the fingerprint.
     */
    private void speakCard(final Card card) {
        if (!Prefs.speakReplies(svc) || CodexLive.on()) return;
        String said = card.options == null ? svc.getString(R.string.voice_card_approval, card.text)
                : svc.getString(R.string.voice_card_question, card.text, android.text.TextUtils.join(", ", card.options));
        final boolean answer = Prefs.voiceCards(svc);
        if (answer && card.options == null) said += " " + svc.getString(R.string.voice_card_hint);
        Voice.speak(svc, said);
        if (!answer) return;
        final ConfirmCallback cb = card.cb;
        final long from = SystemClock.elapsedRealtime();
        root.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (pendingConfirm != cb) return; // answered by hand meanwhile
                long waited = SystemClock.elapsedRealtime() - from;
                if ((Voice.isSpeaking() || waited < 2500) && waited < 120_000) { // until it's read out
                    root.postDelayed(this, 300);
                    return;
                }
                listenForCard(card, 0);
            }
        }, 1200);
    }

    private void listenForCard(final Card card, final int tries) {
        final ConfirmCallback cb = card.cb;
        if (pendingConfirm != cb || Triggers.locked(svc) || changing) return;
        Voice.listen(svc, new Voice.Listener() {
            @Override
            public void onPartial(String text) {
            }

            @Override
            public void onFinal(String text) {
                if (pendingConfirm != cb || Triggers.locked(svc)) return;
                String heard = " " + text.toLowerCase(Ui.locale(svc)).replaceAll("[\\p{Punct}¿¡。、，！？]+", " ").replaceAll("\\s+", " ").trim() + " ";
                if (card.options != null) { // an option by its words, or what was said as the user's own answer
                    for (String o : card.options) {
                        String opt = " " + o.toLowerCase(Ui.locale(svc)).replaceAll("[\\p{Punct}]+", " ").replaceAll("\\s+", " ").trim() + " ";
                        if (opt.trim().length() > 0 && heard.contains(opt)) {
                            answerOption(o);
                            return;
                        }
                    }
                    answerOption(text.trim());
                    return;
                }
                boolean yes = heardOne(heard, R.string.voice_card_yes), no = heardOne(heard, R.string.voice_card_no);
                if (yes != no) answerConfirm(yes);
                else if (tries < 2) { // neither, or both: asked once more, never guessed
                    Voice.speak(svc, svc.getString(R.string.voice_card_hint));
                    root.postDelayed(new Runnable() {
                        @Override
                        public void run() {
                            if (pendingConfirm != cb) return;
                            if (Voice.isSpeaking()) root.postDelayed(this, 300);
                            else listenForCard(card, tries + 1);
                        }
                    }, 1500);
                }
            }

            @Override
            public void onEnd(String message) { // silence: the card goes on waiting, as without voice
            }
        });
    }

    /** Is one of the words or phrases of that list (comma-separated, in the app's language) in what was heard? */
    private boolean heardOne(String heard, int list) {
        for (String w : svc.getString(list).split(",")) {
            String x = w.trim().toLowerCase(Ui.locale(svc));
            if (!x.isEmpty() && heard.contains(" " + x + " ")) return true;
        }
        return false;
    }

    /** The card was answered or taken down: the next waiting one, if any, shows (a deleted chat's is denied). */
    private void showNext() {
        while (pendingConfirm == null && !queued.isEmpty()) {
            Card next = queued.poll();
            if (next.chat != null && sessions.find(next.chat) == null) next.cb.onAnswer(false, null);
            else showCard(next);
        }
        paintCardLabel();
        applyEnabled(); // no card left: a bubble that was up only for it goes again (answered while it was folded)
    }

    private void setCardLabel(String label) {
        cardLabel = label;
        paintCardLabel();
    }

    /** "Approval · 1 of 3" while more cards wait behind this one. */
    private void paintCardLabel() {
        confirmLabel.setText(queued.isEmpty() ? cardLabel
                : svc.getString(R.string.card_label_queue, cardLabel, queued.size() + 1));
    }

    /**
     * Every card waiting for the user, the shown one first: {chat id (null: another session), text, "ask" or "", the
     * paired computer that asks or null}.
     */
    java.util.List<String[]> openCards() {
        java.util.List<String[]> out = new java.util.ArrayList<>();
        if (pendingConfirm == null) return out;
        if (shownCard != null) out.add(new String[]{shownCard.chat, shownCard.text, shownCard.options != null ? "ask" : "", shownCard.from});
        for (Card c : queued) out.add(new String[]{c.chat, c.text, c.options != null ? "ask" : "", c.from});
        return out;
    }

    /** A card waits for the user in this chat (shown or queued). */
    boolean waitingIn(Sessions.Session s) {
        if (pendingConfirm == null || s == null) return false;
        if (shownCard != null && s.id.equals(shownCard.chat)) return true;
        for (Card c : queued) if (s.id.equals(c.chat)) return true;
        return false;
    }

    /**
     * The user opened this card from "Waiting for you" (chat null: from another session, which has no chat; several
     * of those are told apart by their text): queued, it shows now, and the shown one waits its turn again (not one
     * with a countdown running or a change being typed: that stays).
     */
    void bringForward(String chat, String text) {
        if (pendingConfirm == null || shownCard == null || countdownEnd != 0 || changing) return;
        if (java.util.Objects.equals(chat, shownCard.chat) && text.equals(shownCard.text)) return;
        Card next = null;
        for (Card c : queued) if (java.util.Objects.equals(chat, c.chat) && text.equals(c.text)) {
            next = c;
            break;
        }
        if (next == null) return;
        queued.remove(next);
        queued.addFirst(shownCard);
        pendingConfirm = null;
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        showCard(next);
    }

    /** How many cards wait for the user, the shown one included. */
    int cardCount() {
        return pendingConfirm == null ? 0 : queued.size() + 1;
    }

    /** An approval card is waiting for the user (the agent must not tap anything meanwhile). */
    boolean confirming() {
        return pendingConfirm != null;
    }

    /** The chat panel is open (the user is talking to Buddy). */
    boolean expanded() {
        return expanded;
    }

    /** The agent stopped waiting for this card (timed out, stopped or stale): take it down, or out of the queue. */
    void cancelConfirm(ConfirmCallback cb) {
        if (pendingConfirm != cb) {
            queued.removeIf(c -> c.cb == cb);
            paintCardLabel();
            hub.changed();
            return;
        }
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        refreshStatus();
        hub.changed();
        showNext();
    }

    private Button optionButton(String label, boolean muted, View.OnClickListener onClick) {
        Button b = actionButton(label, muted ? Ui.CARD : Ui.CARD2);
        b.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        b.setTextColor(muted ? Ui.MUTED : Ui.TEXT);
        if (!muted) b.setBackground(rounded(Ui.CARD2, 16, Theme.withAlpha(Ui.ACCENT, 0x40), 1));
        b.setOnClickListener(onClick);
        return b;
    }

    /** A question's answers: one under the other, or side by side in landscape, where the panel is short. */
    private void layoutOptions() {
        Rect sc = screen();
        boolean side = sc.width() > sc.height();
        confirmOptions.setOrientation(side ? LinearLayout.HORIZONTAL : LinearLayout.VERTICAL);
        for (int i = 0; i < confirmOptions.getChildCount(); i++) {
            LinearLayout.LayoutParams p = side
                    ? new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1)
                    : new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            p.topMargin = dp(6);
            if (side && i > 0) p.setMarginStart(dp(6));
            confirmOptions.getChildAt(i).setLayoutParams(p);
        }
    }

    private void answerOption(String option) {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cardChat != null && !"opencode".equals(cardChat.backend)) {
            hub.note(cardChat, Kind.STEP, svc.getString(R.string.card_note_answered, clip(option, 80)));
        }
        if (cb != null) cb.onAnswer(true, option);
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    /**
     * An answer from the card's notification (the lock screen): Approve or Deny, or one of a question's options. It
     * answers only the card it was made for: the one showing now, of that chat and with that text.
     */
    void answerFromNotice(String chat, String text, boolean approved, String option) {
        if (pendingConfirm == null || shownCard == null || text == null) return;
        if (!java.util.Objects.equals(shownCard.chat, chat) || !shownCard.text.equals(text)) return;
        if (option != null) {
            if (asking && askOptions != null && askOptions.contains(option)) answerOption(option);
        } else if (!asking) {
            answerConfirm(approved);
        }
    }

    /** The screen went dark with a card waiting: it gets its notification (see Triggers.approvalShown). */
    void noticeWaitingCard() {
        if (pendingConfirm == null || shownCard == null) return;
        Triggers.approvalShown(svc, shownCard.chat, shownCard.text, 0, !asking && shownCard.open,
                asking && shownCard.open ? askOptions : null, shownCard.from); // (the main thread: no caller here)
    }

    private void answerConfirm(boolean approved) {
        ConfirmCallback cb = pendingConfirm;
        pendingConfirm = null;
        endCountdown();
        if (changing) endChange();
        confirmCard.setVisibility(View.GONE);
        cardOnly(false);
        if (cardChat != null && !"opencode".equals(cardChat.backend)) {
            hub.note(cardChat, Kind.STEP, asking ? svc.getString(R.string.card_note_skipped)
                    : approved ? svc.getString(R.string.card_note_approved, confirmText.getText().toString().trim())
                    : svc.getString(R.string.card_note_denied));
        }
        if (cb != null) cb.onAnswer(approved, null);
        refreshStatus();
        collapse();
        hub.changed();
        showNext();
    }

    // ------------------------------------------------------ claude events

    void onToolActivity(String tool) {
        hub.onToolActivity();
    }

    // --------------------------------------------------------------- views

    enum Kind { USER, BUDDY, STEP, ERROR, NOTE }

    /** What a tool is doing right now (see setActivity), shown in the pill for a few seconds. */
    private String activity;
    private boolean activityBrowser;
    /** The browser tab of that step (see Browser.key), for the thumbnail. */
    private String activityTab;
    /** The chat whose agent took that step (null: an agent outside Buddy's chats). */
    private String activityChat;
    private long activityAt;
    private static final long ACTIVITY_MS = 8_000;
    private final Runnable activityExpired = this::refreshStatus;

    /**
     * A tool's step ("Tapping “Send”"); browserTab: the background browser's tab it's in (it isn't using the phone), or
     * null; chat: whose agent it is (null: one outside Buddy's chats).
     */
    void setActivity(String text, String browserTab, String chat) {
        activity = text;
        activityChat = chat;
        activityBrowser = browserTab != null;
        activityTab = browserTab;
        activityAt = android.os.SystemClock.elapsedRealtime();
        if (browserTab != null) screenSeen.put(browserTab, activityAt);
        svc.mainHandler().removeCallbacks(activityExpired);
        svc.mainHandler().postDelayed(activityExpired, ACTIVITY_MS + 100);
        refreshStatus();
    }

    /** External status (the notify tool): shown on the current chat until its next step. */
    void setStatus(String text) {
        if (text != null && !text.isEmpty()) sessions.current.status = text;
        refreshStatus();
    }

    /** Pill, face, badge and header from the hub's state. */
    private void refreshStatus() {
        running = hub.runningCount() > 0;
        boolean working = running || controlling;
        if (working && !wasWorking) maybePeek();
        wasWorking = working;
        boolean paused = svc.paused();
        String text = pendingConfirm == null ? hub.pillText()
                : handsOn ? svc.getString(R.string.bubble_pill_hands_on, clip(confirmText.getText().toString(), 90))
                : svc.getString(asking ? R.string.bubble_pill_waiting_answer : R.string.bubble_pill_waiting_approval);
        boolean fresh = activity != null && android.os.SystemClock.elapsedRealtime() - activityAt < ACTIVITY_MS;
        boolean browsing = fresh && activityBrowser && !controlling; // only the background browser: the phone is free
        if (paused && pendingConfirm == null) {
            text = svc.getString(R.string.bubble_pill_paused);
        } else if (controlling && pendingConfirm == null) {
            // each step shows for a few seconds, then the pill goes until the next one (issue #73: a long phone command
            // kept it on the screen the whole time); the working ring and the screen's edge still say it's at work
            String step = fresh && !activityBrowser ? activity : null;
            text = step == null || step.isEmpty() ? null : svc.getString(R.string.bubble_using_phone_status, step);
        } else if (browsing && pendingConfirm == null) {
            text = activity;
        }
        // Whose screen the picture shows. With several agents at work their steps alternate, and following the latest
        // one made the picture jump between them and close on every step that had no screen. So it stays on the
        // screen it shows (or the one the user paged to) for as long as that agent works there, and only then moves
        // on: to the latest step's screen, or the first there is.
        String want = null;
        if (!paused && pendingConfirm == null && !controlling) {
            java.util.List<String> keys = thumbKeys();
            if (thumbPick != null && !keys.contains(thumbPick)) thumbPick = null;
            if (thumbPick != null) want = thumbPick;
            else if (thumbTab != null && keys.contains(thumbTab) && screenFresh(thumbTab)) want = thumbTab;
            // the latest step's screen, unless its agent is done (its screen shows nothing any more); an agent
            // outside Buddy's chats has no chat to be done
            else if (browsing && activityTab != null && (keys.contains(activityTab) || thumbName(activityTab).isEmpty())) want = activityTab;
            else { // the screen that last had a step, if one did lately: an agent that only thinks shows nothing
                long best = 0;
                for (String k : keys) {
                    Long t = screenSeen.get(k);
                    if (t != null && t > best && screenFresh(k)) {
                        best = t;
                        want = k;
                    }
                }
            }
        }
        thumbTab = want;
        // working, but not on the screen (the background browser, Linux tools, thinking): the phone is the user's, so
        // the pill says so above the status and the ring is calm; on the screen (ControlIndicator) the look stays loud
        boolean background = !paused && !controlling && (running || browsing) && pendingConfirm == null;
        if (!paused && (controlling || browsing || hub.runningCount() > 0) && pendingConfirm == null && !Prefs.menuHinted(svc)) {
            text = text == null ? svc.getString(R.string.bubble_pill_hold_hint)
                    : svc.getString(R.string.bubble_pill_status_hold_hint, text);
        }
        if (!noteListening) { // while dictating a note the pill shows what's heard
            CharSequence shown = text;
            if (background && text != null) {
                android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(
                        svc.getString(R.string.bubble_pill_background));
                sb.setSpan(new android.text.style.RelativeSizeSpan(0.85f), 0, sb.length(), 0);
                sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.MUTED), 0, sb.length(), 0);
                shown = sb.append('\n').append(text);
            }
            pill.setMaxLines(background ? 3 : 2); // the note's line, then the status's two
            pill.setText(shown == null ? "" : shown);
            pill.setVisibility(text == null ? View.GONE : View.VISIBLE);
        }
        ring.setCalm(background);
        // in control: a solid accent pill, so it's clear not to touch the phone
        pill.setTextColor(controlling ? Ui.ON_ACCENT : Ui.TEXT);
        pill.setBackground(rounded(controlling ? Ui.ACCENT : Ui.BG, 18, Ui.ACCENT, 1));
        badge.setVisibility(!expanded && hub.anyUnread() ? View.VISIBLE : View.GONE);
        updateThumb();
        setWorking(!paused && (running || controlling || browsing));
        if (padComposerBg != null) {
            padComposerBg.setPrismActive(expanded && sessions != null && sessions.current != null && sessions.current.running);
        }
        updateHeader();
        if (cardOnly) { // whatever the refresh showed again stays out of the way of the card on its own
            for (int i = 0; i < panel.getChildCount(); i++) {
                View v = panel.getChildAt(i);
                if (v != confirmCard && !(changing && v == composer) && v.getVisibility() != View.GONE) {
                    if (!beforeCardOnly.containsKey(v)) beforeCardOnly.put(v, v.getVisibility());
                    v.setVisibility(View.GONE);
                }
            }
        }
        if (!expanded) {
            try {
                wm.updateViewLayout(root, lp);
            } catch (Exception ignored) {
            }
        }
    }

    // ------------------------------------------------------ browser thumbnail

    private FrameLayout thumbWindow;
    private WindowManager.LayoutParams thumbLp;
    private BrowserThumb thumb;
    /** The tab the pill says an agent browses now, the one being watched, and the one the user swiped away (when). */
    private String thumbTab, thumbWatching;
    /**
     * Made tiny by the user (dragged off a side): the picture sits inside the pill, next to its text, until a tap on
     * it brings it back. Kept (Prefs.thumbMini), so it starts the way the user last left it.
     */
    private boolean thumbMini;

    /**
     * A window of its own (in the bubble's, the space under the face beside it would take the app's touches), added
     * after the bubble's so it's above it.
     */
    private void createThumb() {
        thumbWindow = new FrameLayout(svc);
        thumb = new BrowserThumb(svc, new BrowserThumb.Actions() {
            @Override
            public void open() {
                if (thumbTab == null) return;
                if (thumbTab.startsWith(Background.KEY)) { // a background chat's screen: its chat has the bigger picture
                    String id = thumbTab.substring(Background.KEY.length());
                    if (Background.outside(id)) { // a session outside Buddy's: the Sessions tab shows it, with Stop
                        svc.startActivity(new android.content.Intent(svc, MonitorActivity.class)
                                .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                        return;
                    }
                    if (sessions.find(id) == null) return;
                    svc.startActivity(new android.content.Intent(svc, ChatActivity.class).putExtra("id", id)
                            .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                    return;
                }
                svc.startActivity(new android.content.Intent(svc, BrowserActivity.class).putExtra("key", thumbTab)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
            }

            @Override
            public void dismiss() { // not gone: tiny, in the pill
                thumbMini = true;
                Prefs.setThumbMini(svc, true);
                updateThumb();
            }

            @Override
            public void page(int by) { // the next agent's screen, round and round
                java.util.List<String> keys = thumbKeys();
                if (keys.size() < 2) return;
                int at = keys.indexOf(thumbTab);
                thumbPick = keys.get(at < 0 ? 0 : (at + by + keys.size()) % keys.size());
                thumbTab = thumbPick;
                updateThumb();
            }

            @Override
            public void restore() {
                thumbMini = false;
                Prefs.setThumbMini(svc, false);
                updateThumb();
            }

            @Override
            public void drag(float dx, float dy) {
                if (!thumbDragging) { // taken from where it is now, wherever that was counted from
                    int[] at = new int[2];
                    thumbWindow.getLocationOnScreen(at);
                    thumbDragX = at[0];
                    thumbDragY = thumbLp.y;
                    thumbDragging = true;
                }
                thumbLp.gravity = Gravity.TOP | Gravity.START;
                thumbLp.x = Math.round(thumbDragX + dx);
                thumbLp.y = Math.round(thumbDragY + dy);
                try {
                    wm.updateViewLayout(thumbWindow, thumbLp);
                } catch (Exception ignored) {
                }
            }

            @Override
            public void drop(float dx, float dy, boolean cancelled) {
                if (!thumbDragging) return;
                thumbDragging = false;
                Rect all = wm.getCurrentWindowMetrics().getBounds();
                int x = Math.round(thumbDragX + dx), y = Math.round(thumbDragY + dy), mid = x + thumbLp.width / 2;
                if (!cancelled && (mid < all.left || mid > all.right)) { // dragged off a side: hidden for this run
                    dismiss();
                    return;
                }
                int[] home = thumbHome(thumbLp.width);
                if (home != null && Math.abs(x - home[0]) < dp(28) && Math.abs(y - home[1]) < dp(28)) {
                    thumbX = thumbY = -1; // let go at its place under the pill: it goes with the bubble again
                } else {
                    thumbX = x / (float) Math.max(1, all.width());
                    thumbY = y / (float) Math.max(1, all.height());
                }
                Prefs.setThumbPlace(svc, thumbX, thumbY);
                updateThumb();
            }

            @Override
            public void resize(int width) {
                int full = usable().width();
                if (full <= 0) return;
                float scale = Math.max(THUMB_MIN, Math.min(THUMB_MAX, width / (float) full));
                if (Math.abs(scale - thumbScale) < 0.004f) return;
                thumbScale = scale;
                placeThumb();
                root.removeCallbacks(saveThumbScale); // kept once the finger rests
                root.postDelayed(saveThumbScale, 400);
            }
        });
        thumbScale = Prefs.thumbScale(svc);
        thumbMini = Prefs.thumbMini(svc);
        float[] place = Prefs.thumbPlace(svc);
        thumbX = place[0];
        thumbY = place[1];
        thumbWindow.addView(thumb, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT));
        thumbWindow.setVisibility(View.GONE);
        // the bubble's own flags, so its position counts from the same place (see placeThumb)
        thumbLp = new WindowManager.LayoutParams(dp(160), dp(328),
                WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT);
        thumbLp.gravity = Gravity.TOP | Gravity.START;
        wm.addView(thumbWindow, thumbLp);
    }

    /**
     * The live thumbnail shows while the pill says an agent browses, unless swiped away or that tab is open full screen,
     * and only while the bubble shows and stays still: it watches the tab's frames (Browser.watch, the screencast the
     * live views use) only then.
     */
    private void updateThumb() {
        if (thumbWindow == null) return;
        boolean moving = faceDragging() || (windowAnim != null && windowAnim.isRunning());
        boolean on = thumbTab != null && !thumbTab.equals(BrowserActivity.front)
                && !expanded && !locked && !moving && root.getVisibility() == View.VISIBLE
                && pill.getVisibility() == View.VISIBLE
                && (thumbTab.startsWith(Background.KEY) || Browser.available(svc));
        if (on) on = placeThumb();
        if (on) { // several agents with a screen: the picture says which one it shows, and pages through them
            java.util.List<String> keys = thumbKeys();
            int at = keys.indexOf(thumbTab);
            thumb.setPager(at + 1, at < 0 ? 0 : keys.size(), thumbName(thumbTab)); // (a screen not in the list: no pager)
        }
        if (!on || !thumbMini) pillRoom(0, false);
        thumbWindow.setVisibility(on ? View.VISIBLE : View.GONE);
        String want = on ? thumbTab : null;
        if (java.util.Objects.equals(want, thumbWatching)) return;
        if (thumbWatching != null) Browser.unwatch(thumbWatching, thumb);
        backgroundPoll = null;
        thumbWatching = want;
        if (want == null) return;
        thumb.clear();
        if (want.startsWith(Background.KEY)) watchBackground(want.substring(Background.KEY.length()));
        else Browser.watch(svc, want, thumb);
    }

    /** The poll that feeds the thumbnail a background chat's screen; another one, or null, ends it. */
    private Runnable backgroundPoll;

    private void watchBackground(final String chat) {
        backgroundPoll = new Runnable() {
            @Override
            public void run() {
                if (backgroundPoll != this) return;
                final Runnable me = this;
                new Thread(() -> {
                    byte[] jpg = Background.frame(svc, chat, 480, 70);
                    android.graphics.Bitmap b = jpg == null ? null : android.graphics.BitmapFactory.decodeByteArray(jpg, 0, jpg.length);
                    if (b != null && backgroundPoll == me) thumb.onFrame(b, b.getWidth(), b.getHeight());
                }).start();
                root.postDelayed(this, 700);
            }
        };
        root.post(backgroundPoll);
    }

    /**
     * Under the pill, on the bubble's side like the pill: about 40% of the screen's width at the page's shape, smaller
     * if it would run off the bottom. False: no room.
     */
    /** The picture's width as a share of the screen's: the user's own (Prefs.thumbScale), within these. */
    private static final float THUMB_MIN = 0.16f, THUMB_MAX = 0.62f;
    private float thumbScale = 0.4f;
    private final Runnable saveThumbScale = new Runnable() {
        @Override
        public void run() {
            Prefs.setThumbScale(svc, thumbScale);
        }
    };

    /** The user's own place for the picture (shares of the screen; x < 0: under the pill, with the bubble). */
    private float thumbX = -1, thumbY = -1;
    private boolean thumbDragging;
    private float thumbDragX, thumbDragY;

    /** Where the picture sits under the pill, as left and top from the screen's corner; null before the pill's layout. */
    private int[] thumbHome(int w) {
        if (pill.getHeight() == 0) return null;
        boolean right = (lp.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END;
        int fromEdge = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft());
        int width = wm.getCurrentWindowMetrics().getBounds().width();
        return new int[]{right ? width - fromEdge - w : fromEdge, lp.y + pill.getBottom() + dp(6)};
    }

    /** When each screen (a key as thumbTab's) last had a step: the picture stays on one only while it is in use. */
    private final java.util.Map<String, Long> screenSeen = new java.util.HashMap<>();
    private static final long SCREEN_FRESH_MS = 20_000;

    private boolean screenFresh(String key) {
        Long t = screenSeen.get(key);
        return t != null && SystemClock.elapsedRealtime() - t < SCREEN_FRESH_MS;
    }

    /** The screen the user paged the picture to (a key as thumbTab's), or null: the latest step's. */
    private String thumbPick;

    /** Every screen there is to show now: working chats' and sub-agents' hidden screens and browser tabs. */
    private java.util.List<String> thumbKeys() {
        java.util.List<Sessions.Session> l = new java.util.ArrayList<>();
        for (Sessions.Session s : sessions.all) if (s.running) l.add(s); // only these have a screen worth watching
        // a fixed order (the chat list's own changes with every message): a chat, then its sub-agents as started
        java.util.Collections.sort(l, (x, y) -> {
            int c = (x.parent.isEmpty() ? x.id : x.parent).compareTo(y.parent.isEmpty() ? y.id : y.parent);
            if (c != 0) return c;
            if (x.parent.isEmpty() != y.parent.isEmpty()) return x.parent.isEmpty() ? -1 : 1;
            return Integer.compare(x.slot, y.slot);
        });
        java.util.List<String> keys = new java.util.ArrayList<>();
        for (Sessions.Session s : l) {
            if (!s.running) continue; // a finished agent's screen rests until it closes: nothing to watch
            if (Background.displayOf(s.id) != android.view.Display.DEFAULT_DISPLAY) keys.add(Background.KEY + s.id);
            else if (Browser.running() && Browser.hasTab(Browser.key(s.id))) keys.add(Browser.key(s.id));
        }
        // sessions from outside Buddy working on a hidden screen of their own (a paired computer, Termux)
        java.util.List<String> outside = Background.outsideActive();
        java.util.Collections.sort(outside); // a fixed order, as the chats': taking turns doesn't move the pager
        for (String k : outside) if (Background.outsideHidden(k)) keys.add(Background.KEY + k);
        return keys;
    }

    /** Whose screen a key is: the chat's or sub-agent's name. */
    private String thumbName(String key) {
        if (key == null) return "";
        for (Sessions.Session s : sessions.all)
            if (key.equals(Background.KEY + s.id) || key.equals(Browser.key(s.id))) return s.label();
        if (key.startsWith(Background.KEY) && Background.outside(key.substring(Background.KEY.length())))
            return Background.outsideName(svc, key.substring(Background.KEY.length()));
        return "";
    }

    private LinearLayout helpersList;
    private String helpersShown = "";

    /** The open chat's sub-agents as rows above its messages (dot, name, state); a tap opens one in the app. */
    private void renderHelpers(Sessions.Session ses) {
        if (helpersList == null) return;
        java.util.List<Sessions.Session> l = ses == null || !ses.parent.isEmpty() ? new java.util.ArrayList<>() : Helpers.of(hub, ses.id);
        StringBuilder sig = new StringBuilder();
        for (Sessions.Session h : l) sig.append(h.id).append(h.running).append(h.outcome).append(h.status).append('|');
        if (sig.toString().equals(helpersShown)) return;
        helpersShown = sig.toString();
        helpersList.removeAllViews();
        helpersList.setVisibility(l.isEmpty() ? View.GONE : View.VISIBLE);
        if (l.isEmpty()) return;
        LinearLayout rows = new LinearLayout(svc);
        rows.setOrientation(LinearLayout.VERTICAL);
        for (final Sessions.Session h : l) {
            boolean failed = "failed".equals(h.outcome), stopped = "stopped".equals(h.outcome);
            LinearLayout r = new LinearLayout(svc);
            r.setGravity(Gravity.CENTER_VERTICAL);
            r.setPaddingRelative(dp(2), dp(7), dp(2), dp(7));
            r.addView(Ui.dot(svc, h.running ? Ui.ACCENT : failed ? Ui.ERR : stopped ? Ui.MUTED : Ui.OK, 8));
            TextView n = Ui.single(Ui.text(svc, h.title, 13, Ui.TEXT));
            n.setPaddingRelative(dp(8), 0, dp(8), 0);
            r.addView(n, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            TextView st = Ui.single(Ui.text(svc, h.running ? (h.status.isEmpty() ? svc.getString(R.string.helper_working) : h.status)
                    : svc.getString(failed ? R.string.helper_failed : stopped ? R.string.helper_stopped : R.string.helper_done), 11, Ui.MUTED));
            st.setMaxWidth(dp(150));
            r.addView(st);
            r.addView(Ui.icon(svc, R.drawable.ms_chevron_right, Ui.MUTED, 16));
            r.setOnClickListener(v -> {
                svc.startActivity(new android.content.Intent(svc, ChatActivity.class).putExtra("id", h.id)
                        .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
                collapse();
            });
            rows.addView(r, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));
        }
        if (l.size() > 4) { // many: they scroll, the messages keep their room
            ScrollView down = new ScrollView(svc);
            down.setOverScrollMode(View.OVER_SCROLL_NEVER);
            down.addView(rows);
            helpersList.addView(down, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(4 * 34 + 14)));
        } else helpersList.addView(rows);
    }

    private int pillRoomPx;
    private boolean pillRoomRight;

    /** Room inside the pill, at one end, for the tiny picture (0: none): its text moves over. */
    private void pillRoom(int px, boolean right) {
        if (px == pillRoomPx && (px == 0 || right == pillRoomRight)) return;
        pillRoomPx = px;
        pillRoomRight = right;
        pill.setMinHeight(px > 0 ? dp(48) : 0);
        pill.setGravity(Gravity.CENTER_VERTICAL);
        pill.setPadding(dp(12) + (right ? 0 : px), dp(8), dp(12) + (right ? px : 0), dp(8));
    }

    private boolean placeThumb() {
        if (thumbDragging) return true; // it follows the finger meanwhile
        if (pill.getHeight() == 0) return false; // not laid out yet: its layout listener comes back here
        Rect usable = usable();
        boolean right = (lp.gravity & Gravity.HORIZONTAL_GRAVITY_MASK) == Gravity.END;
        thumb.setMini(thumbMini);
        if (thumbMini) { // tiny, inside the pill at the end the full picture hangs from
            int mh = dp(40), mw = mh * Browser.WIDTH / Browser.HEIGHT;
            pillRoom(mw + dp(6), right);
            thumbLp.width = mw;
            thumbLp.height = mh;
            thumbLp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
            thumbLp.x = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft()) + dp(6);
            thumbLp.y = lp.y + pill.getTop() + Math.max(dp(3), (pill.getHeight() - mh) / 2);
            try {
                wm.updateViewLayout(thumbWindow, thumbLp);
            } catch (Exception ignored) {
            }
            return true;
        }
        boolean free = thumbX >= 0;
        int[] loc = new int[2];
        root.getLocationOnScreen(loc);
        int below = pill.getBottom() + dp(6);
        int room = free ? usable.height() - dp(12) : usable.bottom - loc[1] - below - dp(12);
        int w = Math.min(Math.round(usable.width() * thumbScale), room * Browser.WIDTH / Browser.HEIGHT);
        if (w < dp(56)) return false;
        int h = w * Browser.HEIGHT / Browser.WIDTH;
        thumbLp.width = w;
        thumbLp.height = h;
        if (free) { // where the user put it, kept on the screen
            Rect all = wm.getCurrentWindowMetrics().getBounds();
            thumbLp.gravity = Gravity.TOP | Gravity.START;
            thumbLp.x = Math.max(usable.left, Math.min(usable.right - w, Math.round(thumbX * all.width())));
            thumbLp.y = Math.max(0, Math.min(usable.bottom - usable.top - h, Math.round(thumbY * all.height())));
            thumb.setGripLeft(false);
        } else {
            thumb.setGripLeft(right);
            thumbLp.gravity = Gravity.TOP | (right ? Gravity.END : Gravity.START);
            // the pill's edge by the face: from the window's right edge when the bubble is on the right
            thumbLp.x = lp.x + (right ? root.getWidth() - pill.getRight() : pill.getLeft());
            thumbLp.y = lp.y + below;
        }
        try {
            wm.updateViewLayout(thumbWindow, thumbLp);
        } catch (Exception ignored) {
        }
        return true;
    }

    /** The full-screen browser came to the front or went away: no thumbnail over its own tab. */
    void onBrowserScreen() {
        updateThumb();
    }

    /** Thinking face plus a gentle pulse while Claude is working; smiling face when idle. */
    private void setWorking(boolean on) {
        setWorking(on, false);
    }

    private boolean faceDragging() {
        return dismissWindow != null && dismissWindow.getVisibility() == View.VISIBLE;
    }

    /** The drawing on the floating face now (thinking, paused, fired up…). */
    private int faceRes;

    // the drawn face's shadow follows its rounded speech-bubble body (drawable spans 2..54 of 56 units wide, 3..42 tall)
    private static final android.view.ViewOutlineProvider BODY = new android.view.ViewOutlineProvider() {
        @Override
        public void getOutline(View v, android.graphics.Outline o) {
            float u = v.getWidth() / 56f;
            o.setRoundRect(Math.round(2 * u), Math.round(3 * u), Math.round(54 * u), Math.round(42 * u), 13 * u);
        }
    };

    /** Shows the drawing for this state, or the user's picture (issue #10) in every state, with its own shadow. */
    private void showFace(int res) {
        faceRes = res;
        android.graphics.drawable.Drawable own = Face.bubble(svc);
        if (own == null) face.setImageResource(res);
        else if (face.getDrawable() != own) {
            face.setImageDrawable(own);
            // an animated picture (issue #68) plays as it comes on: once, or for good (Settings)
            if (own instanceof android.graphics.drawable.Animatable) ((android.graphics.drawable.Animatable) own).start();
        }
        android.view.ViewOutlineProvider outline = own != null ? null : BODY;
        if (face.getOutlineProvider() != outline) face.setOutlineProvider(outline);
    }

    /** An animated picture on the bubble plays again from its start: the phone was just unlocked (issue #68). */
    void replayFace() {
        if (face.getDrawable() instanceof android.graphics.drawable.Animatable) {
            android.graphics.drawable.Animatable a = (android.graphics.drawable.Animatable) face.getDrawable();
            a.stop();
            a.start();
        }
    }

    /** Buddy's look changed in Settings: the new face now, and in the chat panel's replies. */
    void applyFace() {
        showFace(faceRes);
        replayFace(); // (a new picture, or how it plays: from its start)
        if (!expanded && !showingList) renderCurrent();
    }

    private void setWorking(boolean on, boolean force) {
        ring.setSpinning(on);
        // keep the fired-up / bracing face while the bubble is being dragged
        if (force || !faceDragging()) showFace(on ? R.drawable.bubble_face_thinking
                : svc.paused() ? R.drawable.bubble_face_paused : R.drawable.bubble_face);
        if (on && breathing == null) {
            breathing = ValueAnimator.ofFloat(1f, 0.9f);
            breathing.setDuration(750);
            breathing.setRepeatMode(ValueAnimator.REVERSE);
            breathing.setRepeatCount(ValueAnimator.INFINITE);
            breathing.addUpdateListener(a -> {
                float s = (float) a.getAnimatedValue();
                face.setScaleX(s);
                face.setScaleY(s);
            });
            breathing.start();
        } else if (!on && breathing != null) {
            breathing.cancel();
            breathing = null;
            face.setScaleX(1f);
            face.setScaleY(1f);
        }
    }

    /** The open run of tool steps (grouped like the chat screen's log), or null. */
    private StepLog log;

    /**
     * A message with its files, as in the chat screen: under a reply, above what the user wrote. Pictures show, other
     * files are chips that open them (a PDF an agent saved to Downloads, say).
     */
    private void showMessage(Sessions.Msg m) {
        boolean sent = !bulkRendering && m.kind == Kind.USER && SystemClock.uptimeMillis() - sentAt < 3000; // (not a rule's or a schedule's)
        if (m.files.isEmpty()) {
            showMessage(m.kind, m.text);
            if (!bulkRendering) {
                if (sent) scrollToEnd();
                else followEnd();
            }
            return;
        }
        boolean user = m.kind == Kind.USER;
        if (!user && !m.text.isEmpty()) showMessage(m.kind, m.text);
        for (String id : m.files) {
            if (Attachments.isImage(id)) showPicture(id, user);
            else showFileChip(id, user);
        }
        if (user && !m.text.isEmpty()) showMessage(m.kind, m.text);
        if (!bulkRendering) {
            if (sent) scrollToEnd(); // what the user just sent shows, wherever they were reading
            else followEnd();
        }
    }

    private void showPicture(final String id, boolean user) {
        if (log != null) {
            log.finish();
            log = null;
        }
        View hint = messages.findViewWithTag("hint");
        if (hint != null) messages.removeView(hint);
        ImageView iv = new ImageView(svc);
        int side = dp(160);
        android.graphics.Bitmap b = Attachments.thumb(svc, id, side);
        if (b == null) return;
        iv.setImageBitmap(b);
        Attachments.playGif(svc, id, iv, b);
        iv.setScaleType(ImageView.ScaleType.CENTER_CROP);
        iv.setClipToOutline(true);
        iv.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View view, android.graphics.Outline o) {
                o.setRoundRect(0, 0, view.getWidth(), view.getHeight(), dp(16));
            }
        });
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(side,
                b.getWidth() > 0 ? Math.min(dp(220), side * b.getHeight() / b.getWidth()) : side);
        p.topMargin = dp(6);
        if (user) p.gravity = Gravity.END;
        else p.setMarginStart(dp(4)); // in line with the reply's text (no avatar since Buddy 3)
        iv.setOnClickListener(x -> openPicture(id));
        messages.addView(iv, p);
    }

    /** A file that isn't a picture: its name on a chip, a tap opens it in another app. */
    private void showFileChip(final String id, boolean user) {
        if (log != null) {
            log.finish();
            log = null;
        }
        View hint = messages.findViewWithTag("hint");
        if (hint != null) messages.removeView(hint);
        LinearLayout chip = new LinearLayout(svc);
        chip.setOrientation(LinearLayout.HORIZONTAL);
        chip.setGravity(Gravity.CENTER_VERTICAL);
        chip.setPaddingRelative(dp(10), dp(8), dp(12), dp(8));
        chip.setBackground(Ui.outlined(svc, Ui.CARD, 14, Ui.OUTLINE, 1));
        chip.addView(Ui.icon(svc, R.drawable.ms_description, Ui.ACCENT_TEXT, 20));
        TextView t = Ui.single(Ui.text(svc, Attachments.name(id), 14, Ui.TEXT));
        t.setMaxWidth(dp(200));
        t.setPaddingRelative(dp(8), 0, 0, 0);
        chip.addView(t);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(6);
        if (user) p.gravity = Gravity.END;
        else p.setMarginStart(dp(4));
        chip.setOnClickListener(x -> openPicture(id)); // (opens any attachment in the app for its type)
        messages.addView(chip, p);
    }

    private void openPicture(String id) {
        if (Attachments.isImage(id)) {
            ImageViewerActivity.open(svc, id);
            return;
        }
        collapse();
        android.net.Uri u = FilesProvider.attachmentUri(id);
        try {
            svc.startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW)
                    .setDataAndType(u, svc.getContentResolver().getType(u))
                    .addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION | android.content.Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(svc, svc.getString(R.string.chat_no_app_for_file, Attachments.name(id)), Toast.LENGTH_SHORT).show();
        }
    }

    private void showMessage(Kind kind, String text) {
        if (text == null) return;
        View hint = messages.findViewWithTag("hint");
        if (hint != null) messages.removeView(hint);
        if (kind == Kind.STEP) {
            if (log == null) {
                log = new StepLog();
                LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                lp.topMargin = dp(10);
                messages.addView(log.view, lp);
            }
            log.add(text);
            log.setLive(sessions.current.running);
            followEnd();
            return;
        }
        if (log != null) {
            log.finish();
            log = null;
        }
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.topMargin = dp(10);
        View v;
        switch (kind) {
            case USER: {
                TextView tv = Ui.text(svc, text, 15, Ui.TEXT);
                tv.setText(Ui.markdown(text, this::collapse)); // the user's own Markdown, as in the app's chat
                tv.setBackground(Ui.corners(svc, Ui.USER, 20, 20, 6, 20));
                tv.setPaddingRelative(dp(14), dp(10), dp(14), dp(10));
                Ui.linkifyForService(tv, this::collapse);
                p.gravity = Gravity.END;
                p.setMarginStart(dp(40));
                v = tv;
                break;
            }
            case BUDDY: { // Buddy 3: replies read as plain text in the panel, as in the app's chat
                java.util.List<String[]> parts = Ui.tableParts(text);
                if (parts.size() == 1 && "text".equals(parts.get(0)[0])) {
                    v = replyText(text);
                    copyOnLongPress(v, text);
                } else { // a reply with code blocks and/or tables, one under the other
                    LinearLayout col = new LinearLayout(svc);
                    col.setOrientation(LinearLayout.VERTICAL);
                    for (String[] part : parts) {
                        boolean table = "table".equals(part[0]);
                        boolean code = "code".equals(part[0]);
                        View pv;
                        if (code) {
                            String lang = part.length > 2 ? part[2] : "";
                            pv = Ui.codeBlockView(svc, part[1], lang, false, padMode(), null);
                        } else if (table) {
                            pv = Ui.tableView(svc, part[1], this::collapse, cell -> {
                                Ui.linkifyForService(cell, this::collapse);
                                copyOnLongPress(cell, text);
                            });
                        } else {
                            pv = replyText(part[1]);
                            copyOnLongPress(pv, text);
                        }
                        LinearLayout.LayoutParams pp = new LinearLayout.LayoutParams(table
                                ? LinearLayout.LayoutParams.WRAP_CONTENT : LinearLayout.LayoutParams.MATCH_PARENT,
                                LinearLayout.LayoutParams.WRAP_CONTENT);
                        if (col.getChildCount() > 0) pp.topMargin = dp(10);
                        if (table) pp.setMarginStart(dp(4));
                        col.addView(pv, pp);
                    }
                    v = col;
                }
                // Crisp always-visible reply actions: one-tap copy (with inline ✓ feedback) + native partial select
                LinearLayout whole = new LinearLayout(svc);
                whole.setOrientation(LinearLayout.VERTICAL);
                whole.addView(v, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT));
                LinearLayout actions = new LinearLayout(svc);
                actions.setOrientation(LinearLayout.HORIZONTAL);
                actions.setGravity(Gravity.CENTER_VERTICAL);
                final LinearLayout copyBtn = new LinearLayout(svc);
                copyBtn.setOrientation(LinearLayout.HORIZONTAL);
                copyBtn.setGravity(Gravity.CENTER_VERTICAL);
                copyBtn.setPaddingRelative(dp(8), dp(4), dp(10), dp(4));
                copyBtn.setBackground(rounded(Ui.CARD, 10, Ui.OUTLINE, 1));
                final ImageView copyIcon = Ui.icon(svc, R.drawable.ms_content_copy, Ui.MUTED, 14);
                final TextView copyLabel = Ui.text(svc, "复制", 11, Ui.MUTED);
                copyLabel.setPaddingRelative(dp(4), 0, 0, 0);
                copyBtn.addView(copyIcon, new LinearLayout.LayoutParams(dp(14), dp(14)));
                copyBtn.addView(copyLabel);
                final Runnable resetCopy = () -> {
                    copyIcon.setImageResource(R.drawable.ms_content_copy);
                    copyIcon.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.MUTED));
                    copyLabel.setText("复制");
                    copyLabel.setTextColor(Ui.MUTED);
                    copyBtn.setBackground(rounded(Ui.CARD, 10, Ui.OUTLINE, 1));
                };
                copyBtn.setOnClickListener(x -> {
                    svc.getSystemService(ClipboardManager.class).setPrimaryClip(ClipData.newPlainText("Buddy", text));
                    vibrate(10);
                    copyIcon.setImageResource(R.drawable.ms_check);
                    copyIcon.setImageTintList(android.content.res.ColorStateList.valueOf(Ui.ACCENT_TEXT));
                    copyLabel.setText("已复制");
                    copyLabel.setTextColor(Ui.ACCENT_TEXT);
                    copyBtn.setBackground(rounded(Ui.ACCENT_SOFT, 10, Ui.ACCENT, 1));
                    copyBtn.removeCallbacks(resetCopy);
                    copyBtn.postDelayed(resetCopy, 1600);
                    toast(svc.getString(R.string.bubble_copied));
                });
                actions.addView(copyBtn, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));

                LinearLayout selectBtn = new LinearLayout(svc);
                selectBtn.setOrientation(LinearLayout.HORIZONTAL);
                selectBtn.setGravity(Gravity.CENTER_VERTICAL);
                selectBtn.setPaddingRelative(dp(8), dp(4), dp(10), dp(4));
                selectBtn.setBackground(rounded(Ui.CARD, 10, Ui.OUTLINE, 1));
                ImageView selIcon = Ui.icon(svc, R.drawable.ms_edit, Ui.MUTED, 14);
                TextView selLabel = Ui.text(svc, "划选", 11, Ui.MUTED);
                selLabel.setPaddingRelative(dp(4), 0, 0, 0);
                selectBtn.addView(selIcon, new LinearLayout.LayoutParams(dp(14), dp(14)));
                selectBtn.addView(selLabel);
                selectBtn.setOnClickListener(x -> {
                    beginOverlayModal();
                    OverlayCopyActivity.launch(svc, text, this::endOverlayModal);
                });
                LinearLayout.LayoutParams slp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                slp.setMarginStart(dp(6));
                actions.addView(selectBtn, slp);

                LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
                cp.topMargin = dp(6);
                cp.setMarginStart(dp(2));
                whole.addView(actions, cp);
                v = whole;
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                p.topMargin = dp(14);
                break;
            }
            case NOTE: { // something that changed in the chat itself (its agent), not a step of a run
                TextView tv = Ui.text(svc, text, 12, Ui.MUTED);
                tv.setGravity(Gravity.CENTER);
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = tv;
                break;
            }
            default: { // ERROR
                LinearLayout r = new LinearLayout(svc);
                r.setGravity(Gravity.TOP);
                r.addView(Ui.icon(svc, R.drawable.ms_error, Ui.ERR, 18));
                TextView tv = Ui.text(svc, text, 13, Ui.ERR);
                tv.setPaddingRelative(dp(8), 0, 0, 0);
                r.addView(tv, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
                p.width = LinearLayout.LayoutParams.MATCH_PARENT;
                v = r;
            }
        }
        if (kind != Kind.BUDDY) copyOnLongPress(v, text);
        messages.addView(v, p);
        if (kind == Kind.BUDDY && turnStartedAt > 0) {
            long ms = SystemClock.uptimeMillis() - turnStartedAt;
            if (ms > 100 && ms < 600_000) {
                TextView dur = Ui.monoText(svc, String.format(java.util.Locale.ROOT, "⏱ %.1fs", ms / 1000.0), 11, Ui.MUTED);
                dur.setPaddingRelative(dp(6), dp(2), 0, 0);
                messages.addView(dur, new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            }
            turnStartedAt = 0;
        }
        followEnd(); // (the oldest ones go then: removed above a reader, they moved the text being read)
    }

    /** A reply's text (or the text between its tables): Markdown (or KaTeX when LaTeX math is present), links tappable, a long press copies it. */
    private View replyText(String text) {
        if (MathView.hasMath(text)) {
            return MathView.create(svc, text, () -> {
                ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
                cm.setPrimaryClip(ClipData.newPlainText("Buddy", text));
                vibrate(12);
                Toast.makeText(svc, R.string.bubble_copied, Toast.LENGTH_SHORT).show();
            });
        }
        TextView tv = Ui.text(svc, text, 15, Ui.TEXT);
        CharSequence md = Ui.markdown(text, this::collapse); // **bold**, lists, `code`, [text](url) as a link…
        tv.setText(md);
        tv.setLineSpacing(0, 1.25f);
        tv.setPaddingRelative(dp(4), dp(2), dp(4), dp(2));
        Ui.linkifyForService(tv, this::collapse);
        copyOnLongPress(tv, Ui.linkCopy(md, 0, md.length())); // as shown, links as "text (address)"
        return tv;
    }

    private ImageButton paste;

    /** Show Paste while the field is focused and text is copied (the clipboard is only readable then). */
    private void updatePaste() {
        ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
        android.content.ClipDescription d = input.hasFocus() ? cm.getPrimaryClipDescription() : null;
        boolean can = d != null && (d.hasMimeType("text/*") || d.hasMimeType("text/uri-list") || d.hasMimeType("image/*"));
        paste.setVisibility(can ? View.VISIBLE : View.GONE);
    }

    private void pasteClip() {
        ClipData clip = svc.getSystemService(ClipboardManager.class).getPrimaryClip();
        if (clip == null || clip.getItemCount() == 0) return;
        // a copied screenshot or photo is attached, not pasted as its address
        java.util.List<android.net.Uri> images = new java.util.ArrayList<>();
        for (int i = 0; i < clip.getItemCount(); i++) {
            android.net.Uri u = clip.getItemAt(i).getUri();
            if (u != null && RichEditText.isImage(svc, u, clip.getDescription())) images.add(u);
        }
        if (!images.isEmpty()) {
            pasteImages(images, () -> { });
            return;
        }
        CharSequence t = clip.getItemAt(0).coerceToText(svc);
        if (t == null || t.length() == 0) return;
        int a = Math.max(0, Math.min(input.getSelectionStart(), input.getSelectionEnd()));
        int b = Math.max(0, Math.max(input.getSelectionStart(), input.getSelectionEnd()));
        input.getText().replace(a, b, t);
        input.setSelection(a + t.length());
    }

    /**
     * Images pasted here, or picked in the keyboard's clipboard: copied into Buddy's storage, then the chat opens in
     * the app with them attached and the draft kept, to check or remove them before sending (issue #6).
     */
    private void pasteImages(java.util.List<android.net.Uri> uris, Runnable done) {
        toast(uris.size() == 1 ? svc.getString(R.string.chat_adding)
                : svc.getResources().getQuantityString(R.plurals.chat_adding_files, uris.size(), uris.size()));
        new Thread(() -> {
            java.util.ArrayList<String> ids = new java.util.ArrayList<>();
            String err = null;
            for (android.net.Uri u : uris) {
                try {
                    ids.add(Attachments.importUri(svc, u));
                } catch (Exception e) {
                    err = e.getMessage();
                }
            }
            final String error = err;
            input.post(() -> {
                done.run();
                if (error != null) toast(error);
                if (!ids.isEmpty()) {
                    addPendingAttachments(ids);
                    if (!expanded) expand();
                    toast(ids.size() == 1 ? "已粘贴图片到输入框" : "已粘贴 " + ids.size() + " 张图片");
                }
            });
        }).start();
    }

    private void copyOnLongPress(View v, String text) {
        v.setOnLongClickListener(x -> {
            ClipboardManager cm = svc.getSystemService(ClipboardManager.class);
            cm.setPrimaryClip(ClipData.newPlainText("Buddy", text));
            vibrate(12);
            toast(svc.getString(R.string.bubble_copied));
            return true;
        });
    }

    /** Consecutive tool steps in one collapsible card ("3 tool calls"), as in the chat screen. */
    private final class StepLog {
        final LinearLayout view = new LinearLayout(svc), rows = new LinearLayout(svc);
        final TextView count;
        final ImageView chevron;
        int n;
        boolean open, live, userToggled;
        FrameLayout lastMark;
        /** The header's mark: a spinner while the run works, a check once it's done (as each step's). */
        final FrameLayout headMark = new FrameLayout(svc);

        StepLog() {
            view.setOrientation(LinearLayout.VERTICAL);
            rows.setOrientation(LinearLayout.VERTICAL);
            view.setBackground(rounded(Ui.CARD, 16, Ui.CARD, 0)); // Buddy 3: a filled card, as in the app
            view.setClipToOutline(true);
            LinearLayout head = new LinearLayout(svc);
            head.setGravity(Gravity.CENTER_VERTICAL);
            head.setPaddingRelative(dp(14), dp(10), dp(10), dp(10));
            head.addView(headMark, new LinearLayout.LayoutParams(dp(16), dp(16)));
            mark(headMark, false);
            count = Ui.text(svc, "", 13, Ui.MUTED);
            count.setPaddingRelative(dp(8), 0, 0, 0);
            head.addView(count, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            chevron = Ui.icon(svc, R.drawable.ms_expand_more, Ui.MUTED, 18);
            head.addView(chevron);
            head.setOnClickListener(v -> {
                userToggled = true;
                setOpen(!open);
            });
            view.addView(head);
            rows.setPaddingRelative(dp(14), 0, dp(14), dp(12));
            view.addView(rows);
            setOpen(false);
        }

        void add(String step) {
            n++;
            count.setText(svc.getResources().getQuantityString(R.plurals.bubble_tool_calls, n, n));
            if (lastMark != null) mark(lastMark, false);
            String s = step.trim();
            if (s.startsWith("✓ ")) s = s.substring(2); // the row gets its own check mark
            int cut = -1;
            for (int i = 0; i < s.length(); i++) {
                char ch = s.charAt(i);
                if (ch == ' ' || ch == ':' || ch == '(') {
                    cut = i;
                    break;
                }
            }
            String name = cut > 0 ? s.substring(0, cut) : s, arg = cut > 0 ? s.substring(cut) : "";
            LinearLayout r = new LinearLayout(svc);
            r.setGravity(Gravity.TOP);
            r.setPaddingRelative(0, dp(3), 0, dp(3));
            FrameLayout m = new FrameLayout(svc);
            r.addView(m, new LinearLayout.LayoutParams(dp(16), dp(16)));
            TextView t = Ui.monoText(svc, "", 12, Ui.MUTED);
            android.text.SpannableStringBuilder sb = new android.text.SpannableStringBuilder(name);
            sb.setSpan(new android.text.style.ForegroundColorSpan(Ui.TEXT), 0, name.length(), 0);
            sb.append(arg);
            t.setText(sb);
            t.setMaxLines(3); // the panel is small: a tap on a longer step shows all of it
            t.setEllipsize(TextUtils.TruncateAt.END);
            r.setOnClickListener(v -> t.setMaxLines(t.getMaxLines() == 3 ? Integer.MAX_VALUE : 3));
            t.setPaddingRelative(dp(8), 0, 0, 0);
            r.addView(t, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));
            copyOnLongPress(r, step);
            rows.addView(r);
            lastMark = m;
            mark(m, live);
        }

        private void mark(FrameLayout f, boolean spinning) {
            f.removeAllViews();
            if (spinning) f.addView(Ui.spinner(svc, 14), new FrameLayout.LayoutParams(dp(14), dp(14), Gravity.CENTER));
            else f.addView(Ui.icon(svc, R.drawable.ms_check, Ui.OK, 16), new FrameLayout.LayoutParams(dp(16), dp(16)));
        }

        void setLive(boolean on) {
            if (live == on) return;
            live = on;
            if (lastMark != null) mark(lastMark, on);
            mark(headMark, on);
            if (!userToggled) setOpen(on);
        }

        void finish() {
            setLive(false);
            if (!userToggled) setOpen(false);
        }

        void setOpen(boolean o) {
            open = o;
            rows.setVisibility(o ? View.VISIBLE : View.GONE);
            chevron.setImageResource(o ? R.drawable.ms_expand_less : R.drawable.ms_expand_more);
        }
    }

    /** At (about) the end of the chat, where new messages show: set as the user scrolls. */
    private boolean pinned = true;
    private boolean restoringScroll, bulkRendering;
    private int scrollToken;
    private final int[] endSeen = new int[2]; // {children, the last one's height} at the last layout
    /** When the user last sent a message from the bubble: that one shows, wherever they were reading. */
    private long sentAt;
    private String lastChatId;

    private static final class ReadingPosition {
        final String chatId;
        final boolean atEnd;
        final int fromEndIndex;
        final int offset;
        final int scrollY;

        ReadingPosition(String chatId, boolean atEnd, int fromEndIndex, int offset, int scrollY) {
            this.chatId = chatId;
            this.atEnd = atEnd;
            this.fromEndIndex = fromEndIndex;
            this.offset = offset;
            this.scrollY = scrollY;
        }
    }

    private final java.util.Map<String, ReadingPosition> readingPositions = new java.util.HashMap<>();

    private void rememberReadingPosition() {
        if (!expanded || showingList || cardOnly || renderedFor == null
                || scroll == null || !scroll.isShown() || scroll.getHeight() == 0 || restoringScroll) return;
        String id = renderedFor.id;
        lastChatId = id;
        int count = messages.getChildCount();
        int y = scroll.getScrollY();
        int totalH = messages.getHeight();
        boolean atEnd = pinned || count == 0 || y + scroll.getHeight() >= totalH - dp(160);
        if (atEnd) {
            readingPositions.put(id, new ReadingPosition(id, true, 0, 0, totalH));
            return;
        }
        int firstIdx = -1;
        int offset = 0;
        for (int i = 0; i < count; i++) {
            View child = messages.getChildAt(i);
            if (child.getBottom() > y) {
                firstIdx = i;
                offset = y - child.getTop();
                break;
            }
        }
        int fromEnd = firstIdx >= 0 ? count - firstIdx : 0;
        readingPositions.put(id, new ReadingPosition(id, false, fromEnd, offset, y));
    }

    private void reopenLastConversation() {
        if (lastChatId != null && !CodexLive.on()) {
            Sessions.Session previous = sessions.find(lastChatId);
            if (previous == null) {
                readingPositions.remove(lastChatId);
                lastChatId = null;
            } else if (previous != sessions.current) {
                hub.select(previous);
            }
        }
        expand();
    }

    private void restoreOrScrollToEnd(Sessions.Session ses) {
        if (ses == null) {
            restoringScroll = false;
            return;
        }
        ReadingPosition saved = readingPositions.get(ses.id);
        if (saved == null || saved.atEnd) {
            pinned = true;
            restoringScroll = false;
            scrollToEnd();
        } else {
            pinned = false;
            applySavedReadingPosition(saved);
        }
    }

    private void resumeReadingPosition() {
        if (!expanded || showingList || cardOnly || scroll == null || renderedFor == null) return;
        restoreOrScrollToEnd(renderedFor);
    }

    private void applySavedReadingPosition(final ReadingPosition saved) {
        final ScrollView target = scroll;
        final int token = ++scrollToken;
        restoringScroll = true;
        pinned = false;
        final boolean[] settled = new boolean[1];
        final Runnable apply = () -> {
            if (settled[0] || scroll != target || token != scrollToken || !expanded || showingList || cardOnly
                    || renderedFor == null || !saved.chatId.equals(renderedFor.id)) {
                if (token == scrollToken) restoringScroll = false;
                return;
            }
            if (target.getHeight() == 0 || messages.getHeight() == 0) return;
            settled[0] = true;
            int count = messages.getChildCount();
            int y = saved.scrollY;
            if (saved.fromEndIndex > 0 && count > 0) {
                int idx = Math.max(0, Math.min(count - 1, count - saved.fromEndIndex));
                y = messages.getChildAt(idx).getTop() + saved.offset;
            }
            int maxScroll = Math.max(0, messages.getHeight() - target.getHeight());
            y = Math.max(0, Math.min(maxScroll, y));
            target.scrollTo(0, y);
            pinned = target.getScrollY() + target.getHeight() >= messages.getHeight() - dp(160);
            restoringScroll = false;
        };
        if (target.isShown()) {
            target.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    target.getViewTreeObserver().removeOnPreDrawListener(this);
                    apply.run();
                    return true;
                }
            });
            target.post(apply);
        } else {
            target.post(apply);
        }
    }

    /** A new message or step: the chat follows it only while the user is at its end. */
    private void followEnd() {
        if (pinned) scrollToEnd();
    }

    private void scrollToEnd() {
        pinned = true;
        if (renderedFor != null) {
            readingPositions.put(renderedFor.id, new ReadingPosition(renderedFor.id, true, 0, 0, 0));
        }
        while (messages.getChildCount() > Sessions.PAGE) messages.removeViewAt(0); // the oldest go: none is being read
        final ScrollView target = scroll;
        final int token = ++scrollToken;
        restoringScroll = false;
        // Jump (not smoothScroll): intermediate frames otherwise read as "scrolled up" and unpin the chat.
        final Runnable jump = () -> {
            if (target != scroll || token != scrollToken || !pinned || showingList || cardOnly) return;
            int maxScroll = Math.max(0, messages.getHeight() - target.getHeight());
            target.scrollTo(0, maxScroll);
        };
        target.post(jump);
        if (target.isShown()) {
            target.getViewTreeObserver().addOnPreDrawListener(new android.view.ViewTreeObserver.OnPreDrawListener() {
                @Override
                public boolean onPreDraw() {
                    target.getViewTreeObserver().removeOnPreDrawListener(this);
                    jump.run();
                    return true;
                }
            });
        }
    }

    private TextView subtitle, stripText;
    private View modelChip;
    /** The Linux tools tag beside the model chip, while the chat has them (switched in the app's chat screen). */
    private View linuxTag;
    private LinearLayout bgChip;
    private LinearLayout approvals;
    /** -1 not asked yet, 0 not set up, 1 paired but its helper isn't running, 2 connected (as in ChatActivity). */
    private volatile int bgState = -1;
    private long bgCheckedAt;

    private void checkBackground(boolean now) {
        long t = SystemClock.elapsedRealtime();
        if (!now && t - bgCheckedAt < 4000) return;
        bgCheckedAt = t;
        new Thread(() -> {
            int st = !Background.setUp(svc) ? 0 : Background.alive(svc) ? 2 : 1;
            svc.runOnMain(() -> {
                bgState = st;
                paintBackgroundChip();
            });
        }).start();
    }

    private void paintBackgroundChip() {
        if (bgChip == null) return;
        Sessions.Session ses = sessions.current;
        boolean on = ses != null && ses.background && bgState != 0;
        bgChip.getChildAt(0).setBackground(Ui.oval(bgState == 2 ? Ui.OK : bgState == 1 ? Ui.ERR : Ui.MUTED));
        ((ImageView) bgChip.getChildAt(1)).setImageTintList(android.content.res.ColorStateList.valueOf(on ? Ui.ACCENT_TEXT : Ui.MUTED));
        bgChip.setBackground(Ui.rounded(svc, on ? Ui.ACCENT_SOFT : Ui.CARD, 14));
        bgChip.setContentDescription(svc.getString(R.string.background_title) + ": " + svc.getString(
                bgState == 2 ? R.string.chat_bg_connected : bgState == 1 ? R.string.chat_bg_disconnected
                        : bgState == 0 ? R.string.chat_bg_not_set_up : R.string.chat_bg_checking));
    }

    /**
     * Opens the chat with its Background mode sheet, which connects by itself when the helper isn't running (connecting
     * may walk Settings, which can't happen under the open bubble).
     */
    private void backgroundChipTapped() {
        openBackgroundSheet();
    }

    private void openBackgroundSheet() {
        openChatSheet("background");
    }

    /** The chat's own screen, with one of its sheets open (ChatActivity reads the extra): "background", "approvals". */
    private void openChatSheet(String sheet) {
        if (sessions.current == null) return;
        svc.startActivity(new android.content.Intent(svc, ChatActivity.class).putExtra("id", sessions.current.id)
                .putExtra(sheet, true).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK
                        | android.content.Intent.FLAG_ACTIVITY_CLEAR_TOP
                        | android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP));
        collapse();
    }

    private LinearLayout strip;

    /** A small header icon (20dp glyph in a 36dp target), in the app's muted style. */
    private android.widget.ImageButton toolIcon(int icon, String description, int tint, View.OnClickListener l) {
        android.widget.ImageButton b = Ui.iconButton(svc, icon, description, tint);
        b.setFocusable(false);
        b.setFocusableInTouchMode(false);
        b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        b.setPaddingRelative(dp(8), dp(8), dp(8), dp(8));
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(36), dp(36)));
        b.setOnClickListener(l);
        return b;
    }

    private android.widget.ImageButton panelIcon(int icon, String description, View.OnClickListener l) {
        android.widget.ImageButton b = Ui.iconButton(svc, icon, description, Ui.MUTED);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(40)));
        b.setOnClickListener(l);
        return b;
    }

    private Button smallButton(String label, View.OnClickListener l) {
        Button b = new Button(svc);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Ui.MUTED);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPaddingRelative(dp(10), dp(6), dp(10), dp(6));
        b.setBackground(rounded(Ui.CARD, 12, 0, 0));
        b.setOnClickListener(l);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.setMarginStart(dp(6));
        b.setLayoutParams(p);
        return b;
    }

    private Button actionButton(String label, int color) {
        Button b = new Button(svc);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextColor(Ui.TEXT);
        b.setTypeface(Ui.sans(svc, 600));
        b.setMinHeight(0);
        b.setMinimumHeight(0);
        b.setPaddingRelative(dp(16), dp(10), dp(16), dp(10));
        b.setBackground(rounded(color, 16, 0, 0));
        return b;
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private GradientDrawable circle(int fill, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setShape(GradientDrawable.OVAL);
        d.setColor(fill);
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    private Rect screen() {
        return wm.getCurrentWindowMetrics().getBounds();
    }

    /** Navigation with Back/Home/Recents buttons (3- or 2-button), not gestures: the bar is a full button row. */
    private boolean navButtons() {
        android.graphics.Insets nav = wm.getCurrentWindowMetrics().getWindowInsets()
                .getInsetsIgnoringVisibility(android.view.WindowInsets.Type.navigationBars());
        return Math.max(nav.bottom, Math.max(nav.left, nav.right)) >= dp(40);
    }

    /** The screen without the status bar (or camera cutout) and the navigation bar, wherever they are. */
    private Rect usable() {
        android.view.WindowMetrics m = wm.getCurrentWindowMetrics();
        android.graphics.Insets in = m.getWindowInsets().getInsetsIgnoringVisibility(
                android.view.WindowInsets.Type.systemBars() | android.view.WindowInsets.Type.displayCutout());
        Rect r = new Rect(m.getBounds());
        r.left += in.left;
        r.top += in.top;
        r.right -= in.right;
        r.bottom -= in.bottom;
        return r;
    }

    private int dp(int v) {
        return Math.round(v * svc.getResources().getDisplayMetrics().density);
    }

    private static String clip(String s, int n) {
        s = s.replace('\n', ' ');
        return s.length() > n ? s.substring(0, n - 1) + "…" : s;
    }

    private void vibrate(long ms) {
        try {
            if (vibrator != null) vibrator.vibrate(VibrationEffect.createOneShot(ms, VibrationEffect.DEFAULT_AMPLITUDE));
        } catch (Exception ignored) {
        }
    }

    private void toast(String s) {
        Toast.makeText(svc, s, Toast.LENGTH_SHORT).show();
    }

    /** Drags the collapsed bubble; a tap without movement expands it. */
    private final class DragListener implements View.OnTouchListener {
        private final int slop = ViewConfiguration.get(svc).getScaledTouchSlop();
        private float downX, downY;
        private int startX, startY;
        private boolean dragging, menu;
        private final Runnable hold = () -> {
            menu = true;
            holdRing.cancel();
            openMenu();
        };

        @Override
        public boolean onTouch(View v, MotionEvent e) {
            switch (e.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    downX = e.getRawX();
                    downY = e.getRawY();
                    startX = lp.x;
                    startY = lp.y;
                    dragging = false;
                    menu = false;
                    if (radial.isOpen()) radial.close(true);
                    face.postDelayed(hold, ViewConfiguration.getLongPressTimeout());
                    holdRing.begin(ViewConfiguration.getLongPressTimeout());
                    return true;
                case MotionEvent.ACTION_MOVE: {
                    float dx = e.getRawX() - downX, dy = e.getRawY() - downY;
                    if (menu) { // held: slide onto an action
                        radial.hover(e.getRawX(), e.getRawY());
                        return true;
                    }
                    if (!dragging && Math.hypot(dx, dy) > slop) {
                        face.removeCallbacks(hold);
                        holdRing.cancel();
                        dragging = true;
                        // Switch to left-anchored coordinates for free dragging. On the right the bubble is laid out
                        // mirrored (face at the window's right end, the status line to its left); unmirrored, the face
                        // sits at the left end. The window is placed so the face stays under the finger: with the
                        // status line showing, it used to jump left by that line's width.
                        int[] loc = new int[2];
                        face.getLocationOnScreen(loc);
                        int[] rootLoc = new int[2];
                        root.getLocationOnScreen(rootLoc);
                        boolean mirrored = collapsed.getLayoutDirection() == View.LAYOUT_DIRECTION_RTL;
                        int faceLeft = loc[0] - rootLoc[0];
                        if (mirrored) faceLeft = Math.max(0, root.getWidth() - faceLeft - face.getWidth());
                        lp.gravity = Gravity.TOP | Gravity.START;
                        collapsed.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
                        // where the face's centre is relative to the window position, in screen pixels
                        faceOffX = faceLeft + face.getWidth() / 2;
                        faceOffY = loc[1] - rootLoc[1] + face.getHeight() / 2;
                        startX = loc[0] - faceLeft;
                        lpToScreenY = rootLoc[1] - startY; // window y vs screen y (status bar, insets)
                        if (windowAnim != null) windowAnim.cancel();
                        showFace(R.drawable.bubble_face_fired);
                        ((View) face.getParent()).animate().scaleX(1.14f).scaleY(1.14f)
                                .setInterpolator(new OvershootInterpolator(3f)).setDuration(220).start();
                    }
                    if (dragging) {
                        int x = startX + (int) dx, y = startY + (int) dy;
                        showDismissTarget(true);
                        boolean wasOver = overTarget;
                        if (overDismiss(x, y)) {
                            // elastic snap onto the target, like chat heads
                            if (!wasOver) {
                                int[] t = targetCenter();
                                animateWindowTo(t[0] - faceOffX, t[1] - faceOffY - lpToScreenY, 200,
                                        new OvershootInterpolator(2.4f), null);
                            }
                            feedArcs();
                            return true;
                        }
                        if (wasOver && windowAnim != null) windowAnim.cancel();
                        lp.x = x;
                        lp.y = y;
                        wm.updateViewLayout(root, lp);
                        followWaves();
                        feedArcs();
                    }
                    return true;
                }
                case MotionEvent.ACTION_UP:
                    face.removeCallbacks(hold);
                    holdRing.cancel();
                    if (menu) {
                        radial.release();
                        return true;
                    }
                    if ((noteListening || talkListening) && !dragging) { // dictating: a tap ends it
                        Voice.finishListening();
                        return true;
                    }
                    if (dragging) {
                        ((View) face.getParent()).animate().scaleX(1f).scaleY(1f).setDuration(160).start();
                        if (overTarget) {
                            endArcs(true);
                            dismissToNotification();
                            return true;
                        }
                        endArcs(false);
                        showDismissTarget(false);
                        setWorking(!svc.paused() && (running || controlling), true);
                        // fling to the nearest edge with a little bounce
                        final boolean right = lp.x + faceOffX > screen().width() / 2;
                        // on the right it is mirrored again at the end: the window goes where the face will be then,
                        // whatever else (the status line) makes it wider than the face
                        int edgeX = right ? screen().width() - dp(6) - 2 * faceOffX : dp(6);
                        final int y = Math.max(dp(40), Math.min(lp.y, screen().height() - dp(160)));
                        animateWindowTo(edgeX, y, 340, new OvershootInterpolator(1.4f), () -> {
                            Prefs.saveBubblePos(svc, right ? 1 : 0, lp.y);
                            applyCollapsedParams();
                            wm.updateViewLayout(root, lp);
                            followWaves();
                            updateThumb();
                        });
                    } else {
                        maybeTip();
                        // the user's choice: talk (listen with the chat closed, waves under the bubble, then send),
                        // the chat in the app, or the panel; a waiting card always opens the panel
                        String action = Prefs.tapAction(svc);
                        if (pendingConfirm != null) expand();
                        else if ("talk".equals(action) && hub.runningCount() == 0 && !CodexLive.on()) talk();
                        else {
                            if ("app".equals(action)) openInApp(false);
                            else reopenLastConversation();
                        }
                    }
                    return true;
                case MotionEvent.ACTION_CANCEL:
                    face.removeCallbacks(hold);
                    holdRing.cancel();
                    if (menu) return true;
                    endArcs(false);
                    showDismissTarget(false);
                    setWorking(!svc.paused() && (running || controlling), true);
                    return true;
                default:
                    return false;
            }
        }
    }
}
