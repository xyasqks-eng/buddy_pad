package app.buddy.assistant;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Window;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

/**
 * Lightweight translucent dialog Activity for partial word/sentence selection and copying over any app.
 * Accessibility overlays cannot display Android's native text-selection ActionMode toolbar, so this isolated
 * Activity lets the user drag selection handles natively without opening Buddy's full-screen main app.
 */
public final class OverlayCopyActivity extends Activity {
    private static volatile String pendingText;
    private static volatile Runnable pendingDone;
    private boolean doneNotified;

    static void launch(Context c, String text, Runnable onDone) {
        pendingText = text == null ? "" : text;
        pendingDone = onDone;
        Intent i = new Intent(c, OverlayCopyActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK
                | Intent.FLAG_ACTIVITY_MULTIPLE_TASK
                | Intent.FLAG_ACTIVITY_NO_ANIMATION);
        c.startActivity(i);
    }

    private void notifyDone() {
        if (doneNotified) return;
        doneNotified = true;
        final Runnable done = pendingDone;
        pendingDone = null;
        if (done != null) new Handler(Looper.getMainLooper()).post(done);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int fill, int radiusDp, int stroke, int strokeDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(fill);
        d.setCornerRadius(dp(radiusDp));
        if (strokeDp > 0) d.setStroke(dp(strokeDp), stroke);
        return d;
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        super.onCreate(savedInstanceState);
        Theme.load(this);
        final String text = pendingText != null ? pendingText : "";
        pendingText = null;

        FrameLayout scrim = new FrameLayout(this);
        scrim.setBackgroundColor(0x66000000);
        scrim.setOnClickListener(v -> finish());

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(rounded(Ui.BG, 20, Ui.OUTLINE, 1));
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        card.setClickable(true);

        LinearLayout head = new LinearLayout(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = new TextView(this);
        title.setText("划选复制");
        title.setTextColor(Ui.TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Ui.sans(this, 600));
        head.addView(title, new LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1));

        Button copyAll = new Button(this);
        copyAll.setAllCaps(false);
        copyAll.setText("全部复制");
        copyAll.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        copyAll.setTextColor(Ui.ACCENT_TEXT);
        copyAll.setBackground(rounded(Ui.ACCENT_SOFT, 12, Ui.ACCENT, 1));
        copyAll.setMinimumHeight(dp(34));
        copyAll.setMinHeight(dp(34));
        copyAll.setPadding(dp(12), 0, dp(12), 0);
        copyAll.setOnClickListener(v -> {
            ClipboardManager cm = getSystemService(ClipboardManager.class);
            if (cm != null) cm.setPrimaryClip(ClipData.newPlainText("Buddy", text));
            Toast.makeText(this, R.string.bubble_copied, Toast.LENGTH_SHORT).show();
            finish();
        });
        head.addView(copyAll, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34)));

        Button close = new Button(this);
        close.setAllCaps(false);
        close.setText("关闭");
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        close.setTextColor(Ui.MUTED);
        close.setBackground(rounded(Ui.CARD, 12, Ui.OUTLINE, 1));
        close.setMinimumHeight(dp(34));
        close.setMinHeight(dp(34));
        close.setPadding(dp(12), 0, dp(12), 0);
        close.setOnClickListener(v -> finish());
        LinearLayout.LayoutParams clp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, dp(34));
        clp.setMarginStart(dp(8));
        head.addView(close, clp);

        card.addView(head, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        TextView hint = new TextView(this);
        hint.setText("长按下方文字即可自由拖动选区复制");
        hint.setTextColor(Ui.MUTED);
        hint.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        LinearLayout.LayoutParams hlp = new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        hlp.topMargin = dp(6);
        hlp.bottomMargin = dp(8);
        card.addView(hint, hlp);

        ScrollView sv = new ScrollView(this);
        TextView body = new TextView(this);
        body.setText(text);
        body.setTextColor(Ui.TEXT);
        body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        body.setLineSpacing(0, 1.3f);
        body.setTextIsSelectable(true);
        body.setPadding(dp(10), dp(10), dp(10), dp(10));
        body.setBackground(rounded(Ui.CARD, 12, Color.TRANSPARENT, 0));
        sv.addView(body);
        card.addView(sv, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1));

        int w = Math.min(dp(540), getResources().getDisplayMetrics().widthPixels - dp(36));
        int h = Math.min(dp(460), getResources().getDisplayMetrics().heightPixels * 62 / 100);
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(w, h, Gravity.CENTER);
        scrim.addView(card, lp);
        setContentView(scrim);
    }

    @Override
    public void finish() {
        super.finish();
        overridePendingTransition(0, 0);
        notifyDone();
    }

    @Override
    protected void onDestroy() {
        notifyDone();
        super.onDestroy();
    }
}
