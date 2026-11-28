package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.RippleDrawable;
import android.widget.ImageButton;
import android.widget.ImageView;

import static app.buddy.assistant.Ui.dp;

/** A light surface for reading and previewing regardless of the conversation's theme. */
final class PreviewChrome {
    static final int SURFACE = Color.WHITE;
    static final int WORKSPACE = 0xfff1f3f6;
    static final int FIELD = 0xfff4f6f9;
    static final int BORDER = 0xffdfe5ec;
    static final int TEXT = 0xff222c3c;
    static final int SECONDARY = 0xff58677a;
    static final int DISABLED = 0xffa3adba;
    static final int ACCENT = 0xff305b90;
    static final int ACCENT_BG = 0xffeaf1fa;
    static final int GRIP = 0xffa7b3c2;
    private static final ColorStateList ICON_TINT = new ColorStateList(
            new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
            new int[]{DISABLED, SECONDARY});

    private PreviewChrome() {}

    static ImageButton button(Context context, int icon, int label, Runnable action) {
        String description = context.getString(label);
        ImageButton button = new ImageButton(context);
        button.setScaleType(ImageView.ScaleType.FIT_CENTER);
        button.setImageResource(icon);
        button.setImageTintList(ICON_TINT);
        int padding = dp(context, 9);
        button.setPadding(padding, padding, padding, padding);
        button.setBackground(press(context, Color.TRANSPARENT));
        button.setContentDescription(description);
        button.setTooltipText(description);
        button.setOnClickListener(v -> action.run());
        return button;
    }

    static Drawable press(Context context, int background) {
        return new RippleDrawable(ColorStateList.valueOf(0x1f305b90),
                Ui.rounded(context, background, 9), Ui.rounded(context, Color.WHITE, 9));
    }
}
