package app.buddy.assistant;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.os.SystemClock;
import android.view.MotionEvent;
import android.view.View;

import java.util.Calendar;

/**
 * Interactive pixel companion & day/night habitat prop bar inspired by RMvdesi/obsidian-prism (dual-mascot-rig.js).
 * - Zero black outlines, integer pixel grid, shadow tone 's', 1x2 vertical eyes 'o'
 * - Supports Clawd (Claude), Mochi Cat (Agy, with 5-tap Rainbow Aurora Cape easter egg), Draco Dragon (Codex), Deepy Whale
 * - Supports "off" / "auto" / "dual" (with tap-to-hop + stacking physics!)
 * - Automatic idle sleep cadence to preserve battery.
 */
final class PrismMascotBar extends View {
    private static final String[] CLAWD_OPEN = {
            "..############..",
            "..############..",
            "..##o######o##..",
            "..##o######o##..",
            "..############..",
            "################",
            "#######ss#######",
            "..############..",
            "...#.#....#.#...",
            "...#.#....#.#..."
    };
    private static final String[] CLAWD_BLINK = {
            "..############..",
            "..############..",
            "..##s######s##..",
            "..##s######s##..",
            "..############..",
            "################",
            "#######ss#######",
            "..############..",
            "...#.#....#.#...",
            "...#.#....#.#..."
    };

    private static final String[] CAT_OPEN = {
            "..##........##..",
            "..###..##..###..",
            "..############..",
            "..##o######o##..",
            "..##o######o##..",
            "..####s##s####..",
            "...##########...",
            "...####ss####.s.",
            "...#.#....#.##s.",
            "...#.#....#.#..."
    };
    private static final String[] CAT_BLINK = {
            "..##........##..",
            "..###..##..###..",
            "..############..",
            "..##s######s##..",
            "..##s######s##..",
            "..####s##s####..",
            "...##########...",
            "...####ss####.s.",
            "...#.#....#.##s.",
            "...#.#....#.#..."
    };

    private static final String[] WHALE_OPEN = {
            ".....######.....",
            "...##########...",
            "..####o##o####..",
            "..####o##o####..",
            "################",
            ".##uuuuuuuuuu##.",
            "..#uuuuuuuuuu#..",
            "...##ssssss##...",
            "....##....##....",
            "................"
    };
    private static final String[] WHALE_BLINK = {
            ".....######.....",
            "...##########...",
            "..####s##s####..",
            "..####s##s####..",
            "################",
            ".##uuuuuuuuuu##.",
            "..#uuuuuuuuuu#..",
            "...##ssssss##...",
            "....##....##....",
            "................"
    };

    private static final String[] DRAGON_OPEN = {
            ".s............s.",
            "..##..####..##..",
            "..###o####o###..",
            "..###o####o###..",
            "..############..",
            "s.####ssss####.s",
            "ss############ss",
            "..############..",
            "...#.#....#.#...",
            "...#.#....#.#..."
    };
    private static final String[] DRAGON_BLINK = {
            ".s............s.",
            "..##..####..##..",
            "..###s####s###..",
            "..###s####s###..",
            "..############..",
            "s.####ssss####.s",
            "ss############ss",
            "..############..",
            "...#.#....#.#...",
            "...#.#....#.#..."
    };

    // Compact 10x10 habitat props
    private static final String[] PROP_LAMP = {
            "...yyyy...",
            "..yyyyyy..",
            ".yyyyyyyy.",
            "....kk....",
            "....kk....",
            "....kk....",
            "....kk....",
            "..kkkkkk..",
            ".kkkkkkkk.",
            ".........."
    };
    private static final String[] PROP_CRYSTAL = {
            "....cc....",
            "...cccc...",
            "..ccbbcc..",
            "..cbbbbc..",
            ".ccbbbbcc.",
            ".cbbbbbbc.",
            "..ccbbcc..",
            "...kkkk...",
            "..kkkkkk..",
            ".........."
    };
    private static final String[] PROP_COFFEE = {
            "..k...k...",
            "...k...k..",
            "..........",
            ".bbbbbbbb.",
            ".bccccccbkk",
            ".bccccccb.k",
            ".bccccccbkk",
            ".bbbbbbbb.",
            "..kkkkkk..",
            ".........."
    };
    private static final String[] PROP_CACTUS = {
            "....gg....",
            ".g..gg..g.",
            ".gg.gg.gg.",
            ".gggggggg.",
            "..gggggg..",
            "....gg....",
            "..kkkkkk..",
            "..kkkkkk..",
            "...kkkk...",
            ".........."
    };

    private static final int[] RAINBOW = {
            0xFFEF4444, 0xFFF59E0B, 0xFF10B981, 0xFF3B82F6, 0xFF8B5CF6, 0xFFEC4899
    };

    private final Paint pxPaint = new Paint();
    private final Paint haloPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint textPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private RadialGradient cachedHalo;
    private float lastHaloCx = -1f, lastHaloCy = -1f, lastHaloR = -1f;
    private int lastHaloCol;

    private String backend = "claude";
    private boolean running;
    private boolean stacked;
    private int catTaps;
    private boolean rainbowCape;
    private float hopOffset;
    private float hopVel;
    private float sparkleAlpha;
    private int tickCount;
    private long lastActivityMs;
    private boolean loopActive;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!loopActive || getVisibility() != VISIBLE) return;
            tickCount++;
            long now = SystemClock.uptimeMillis();
            boolean activeAnim = running || hopOffset > 0.1f || Math.abs(hopVel) > 0.1f || sparkleAlpha > 0.02f;
            boolean sleeping = !activeAnim && (now - lastActivityMs > 12_000L);

            if (hopOffset > 0f || Math.abs(hopVel) > 0.05f) {
                hopVel -= 0.72f;
                hopOffset += hopVel;
                if (hopOffset <= 0f) {
                    hopOffset = 0f;
                    hopVel = 0f;
                }
            }
            if (sparkleAlpha > 0f) {
                sparkleAlpha = Math.max(0f, sparkleAlpha - 0.06f);
            }
            invalidate();
            long delay = activeAnim ? 95L : (sleeping ? 1200L : 420L);
            postDelayed(this, delay);
        }
    };

    PrismMascotBar(Context c) {
        super(c);
        textPaint.setTypeface(Ui.mono(c, 600));
        textPaint.setTextSize(Ui.dp(c, 9));
        lastActivityMs = SystemClock.uptimeMillis();
        setClickable(true);
    }

    void setState(String backend, boolean running) {
        String b = backend == null ? "claude" : backend;
        boolean changed = !b.equals(this.backend) || this.running != running;
        this.backend = b;
        this.running = running;
        if (changed) {
            lastActivityMs = SystemClock.uptimeMillis();
            invalidate();
        }
        syncVisibility();
    }

    private void syncVisibility() {
        boolean show = Prefs.prismEnabled(getContext()) && !"off".equals(Prefs.prismMascot(getContext()));
        setVisibility(show ? VISIBLE : GONE);
        if (show) startLoop();
        else stopLoop();
    }

    private void startLoop() {
        if (loopActive || !isAttachedToWindow() || getVisibility() != VISIBLE) return;
        loopActive = true;
        removeCallbacks(ticker);
        postDelayed(ticker, 120L);
    }

    private void stopLoop() {
        loopActive = false;
        removeCallbacks(ticker);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        syncVisibility();
    }

    @Override
    protected void onDetachedFromWindow() {
        stopLoop();
        super.onDetachedFromWindow();
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int h = Ui.dp(getContext(), stacked ? 44 : 32);
        setMeasuredDimension(getDefaultSize(Ui.dp(getContext(), 220), widthMeasureSpec), resolveSize(h, heightMeasureSpec));
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
            lastActivityMs = SystemClock.uptimeMillis();
            hopVel = 3.4f;
            hopOffset = 0.5f;
            sparkleAlpha = 1f;
            boolean dual = "dual".equals(Prefs.prismMascot(getContext()));
            if (dual) {
                stacked = !stacked;
                requestLayout();
            }
            if ("agy".equals(backend) || dual) {
                catTaps++;
                if (catTaps >= 5 || stacked) rainbowCape = true;
            }
            startLoop();
            invalidate();
            return true;
        }
        return super.onTouchEvent(event);
    }

    @Override
    protected void onDraw(Canvas c) {
        float w = getWidth(), h = getHeight();
        if (w <= 0 || h <= 0) return;

        float d = getResources().getDisplayMetrics().density;
        float px = Math.max(2f, Math.round(d * 2.1f));
        long now = SystemClock.uptimeMillis();
        boolean sleeping = !running && hopOffset <= 0.1f && (now - lastActivityMs > 12_000L);
        boolean blink = sleeping || (tickCount % 23 == 0);
        float bob = running ? ((tickCount % 4 < 2) ? 0f : -px * 0.7f) : 0f;

        // 1. Habitat Prop on the right edge with soft warm/prism ambient halo
        String[] prop = pickPropByHour();
        boolean warmHalo = prop == PROP_LAMP || prop == PROP_COFFEE;
        float propX = w - Ui.dp(getContext(), 34);
        float propY = h - prop.length * px - Ui.dp(getContext(), 2);
        float haloCx = propX + 5f * px, haloCy = propY + 4.5f * px;
        float haloR = Ui.dp(getContext(), 18);
        int hCol = warmHalo ? (Ui.DARK ? 0x44F59E0B : 0x26D97706) : (Ui.DARK ? 0x44669DF6 : 0x287C3AED);
        if (haloR > 0f) {
            if (cachedHalo == null || haloCx != lastHaloCx || haloCy != lastHaloCy
                    || haloR != lastHaloR || hCol != lastHaloCol) {
                lastHaloCx = haloCx;
                lastHaloCy = haloCy;
                lastHaloR = haloR;
                lastHaloCol = hCol;
                cachedHalo = new RadialGradient(haloCx, haloCy, haloR, hCol, 0x00000000, Shader.TileMode.CLAMP);
                haloPaint.setShader(cachedHalo);
            }
            c.drawCircle(haloCx, haloCy, haloR, haloPaint);
        }
        drawSprite(c, prop, propX, propY, px, 0xFF94A3B8, 0xFF64748B, 0xFF141413, false);

        // 2. Primary mascot
        String primaryKind = kindForBackend(backend);
        float baseX = Ui.dp(getContext(), 14);
        float baseY = h - 10f * px - Ui.dp(getContext(), 2) + bob - hopOffset * d;
        drawMascot(c, primaryKind, baseX, baseY, px, blink, "cat".equals(primaryKind) && rainbowCape);

        // 3. Secondary partner mascot in "dual" mode (side-by-side or stacked on primary's head!)
        boolean dual = "dual".equals(Prefs.prismMascot(getContext()));
        if (dual) {
            String partnerKind = "cat".equals(primaryKind) ? "clawd" : "cat";
            float pX = stacked ? baseX : (baseX + 18f * px);
            float pY = stacked ? (baseY - 9f * px) : (h - 10f * px - Ui.dp(getContext(), 2) - (running && tickCount % 4 == 2 ? px * 0.7f : 0f));
            drawMascot(c, partnerKind, pX, pY, px, blink, "cat".equals(partnerKind) && rainbowCape);
        }

        // 4. Water spout on Deepy whale or sparkles on tap, or "zZz" when sleeping
        if (sparkleAlpha > 0.05f) {
            pxPaint.setColor(Ui.ACCENT);
            pxPaint.setAlpha((int) (sparkleAlpha * 230));
            float sx = baseX + 6f * px;
            float sy = Math.max(px, baseY - 3f * px);
            c.drawRect(sx, sy, sx + px, sy + px, pxPaint);
            c.drawRect(sx + 5f * px, sy - px, sx + 6f * px, sy, pxPaint);
            pxPaint.setAlpha(255);
        } else if (sleeping) {
            textPaint.setColor(Theme.withAlpha(Ui.MUTED, (tickCount % 2 == 0) ? 180 : 110));
            float zx = baseX + (dual && !stacked ? 35f * px : 17f * px);
            c.drawText("zZ", zx, Math.max(Ui.dp(getContext(), 11), baseY + 3f * px), textPaint);
        } else if (running) {
            textPaint.setColor(Theme.withAlpha(Ui.ACCENT_TEXT, 200));
            float dx = baseX + (dual && !stacked ? 35f * px : 17f * px);
            String dots = tickCount % 3 == 0 ? "." : (tickCount % 3 == 1 ? ".." : "...");
            c.drawText(dots, dx, baseY + 6f * px, textPaint);
        }
    }

    private String kindForBackend(String b) {
        if ("agy".equals(b)) return "cat";
        if ("codex".equals(b)) return "dragon";
        if ("claude".equals(b)) return "clawd";
        return "whale";
    }

    private void drawMascot(Canvas c, String kind, float x, float y, float px, boolean blink, boolean cape) {
        String[] rows;
        int main, shadow, eye;
        if ("cat".equals(kind)) {
            rows = blink ? CAT_BLINK : CAT_OPEN;
            main = 0xFF947FD6;
            shadow = 0xFF735EB5;
            eye = 0xFF141413;
        } else if ("dragon".equals(kind)) {
            rows = blink ? DRAGON_BLINK : DRAGON_OPEN;
            main = 0xFFD7DFEF;
            shadow = 0xFF95A1C2;
            eye = 0xFF1E1936;
        } else if ("whale".equals(kind)) {
            rows = blink ? WHALE_BLINK : WHALE_OPEN;
            main = 0xFF4E6FFF;
            shadow = 0xFF3450CF;
            eye = 0xFF141413;
        } else {
            rows = blink ? CLAWD_BLINK : CLAWD_OPEN;
            main = 0xFFD97757;
            shadow = 0xFFBF684C;
            eye = 0xFF141413;
        }
        if (cape) {
            int shift = tickCount % RAINBOW.length;
            for (int r = 5; r <= 8; r++) {
                pxPaint.setColor(RAINBOW[(r + shift) % RAINBOW.length]);
                c.drawRect(x + 1f * px, y + r * px, x + 3f * px, y + (r + 1) * px, pxPaint);
                c.drawRect(x + 13f * px, y + r * px, x + 15f * px, y + (r + 1) * px, pxPaint);
            }
        }
        drawSprite(c, rows, x, y, px, main, shadow, eye, true);
    }

    private void drawSprite(Canvas c, String[] rows, float ox, float oy, float px,
                            int main, int shadow, int eye, boolean isMascot) {
        for (int r = 0; r < rows.length; r++) {
            String row = rows[r];
            for (int col = 0; col < row.length(); col++) {
                char ch = row.charAt(col);
                if (ch == '.') continue;
                int color;
                if (ch == '#') color = main;
                else if (ch == 's') color = shadow;
                else if (ch == 'o') color = eye;
                else if (ch == 'u') color = 0xFFE5F0FF;
                else if (ch == 'y') color = 0xFFFBBF24;
                else if (ch == 'b') color = 0xFF60A5FA;
                else if (ch == 'c') color = 0xFFA5F3FC;
                else if (ch == 'g') color = 0xFF34D399;
                else if (ch == 'k') color = 0xFF9C958C;
                else color = main;
                pxPaint.setColor(color);
                float x0 = ox + col * px;
                float y0 = oy + r * px;
                c.drawRect(x0, y0, x0 + px, y0 + px, pxPaint);
            }
        }
    }

    private static String[] pickPropByHour() {
        int h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY);
        if (h >= 6 && h < 11) return PROP_COFFEE;
        if (h >= 11 && h < 17) return PROP_CACTUS;
        if (h >= 17 && h < 21) return PROP_CRYSTAL;
        return PROP_LAMP;
    }
}
