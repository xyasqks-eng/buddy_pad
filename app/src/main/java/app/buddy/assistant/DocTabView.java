package app.buddy.assistant;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.drawable.GradientDrawable;
import android.os.Handler;
import android.os.Looper;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.FrameLayout;
import android.widget.HorizontalScrollView;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import static app.buddy.assistant.Ui.*;

/**
 * Modern document preview tab (PPTX / DOCX / PDF) for the right workspace panel:
 * theme-harmonious centered viewport, pinch-to-zoom & swipe page turning,
 * lazy horizontal thumbnail jump strip, and an ergonomic floating bottom pill dock.
 */
final class DocTabView extends FrameLayout {
    interface Host {
        void onQuoteDocument(String text);
    }

    private final Context ctx;
    private final Host host;
    private final String fileName;
    private final File file;
    private final String linuxChat;
    private final Runnable onExternal;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbWorker = Executors.newSingleThreadExecutor();

    private final FrameLayout stage;
    private final ProgressBar loading;
    private final TextView errorView;
    private final HorizontalScrollView thumbBar;
    private final LinearLayout thumbRow;
    private final LinearLayout dock;
    private final ImageButton prevBtn, nextBtn;
    private final TextView pagePill, quoteBtn;
    private final View pageDivider;
    private final ImageButton extBtn;

    private final LruCache<Integer, Bitmap> pageCache = new LruCache<>(6);
    private final LruCache<Integer, Bitmap> thumbCache = new LruCache<>(24);

    private DocumentPages pages;
    private int currentPage;
    private int renderGeneration;
    private boolean thumbsOpen;
    private boolean destroyed;
    private String currentPageText = "";
    private ImageViewerActivity.ZoomImageView activeZoom;
    private float swipeStartX, swipeStartY;

    DocTabView(Context ctx, Host host, File file, String name, String linuxChat,
               int initialPage, Runnable onExternal) {
        super(ctx);
        this.ctx = ctx;
        this.host = host;
        this.file = file;
        this.fileName = name == null ? file.getName() : name;
        this.linuxChat = linuxChat;
        this.currentPage = Math.max(0, initialPage);
        this.onExternal = onExternal;

        setBackgroundColor(BG);

        // Centered stage for ZoomImageView or WebView
        stage = new FrameLayout(ctx);
        stage.setPaddingRelative(dp(ctx, 12), dp(ctx, 12), dp(ctx, 12), dp(ctx, 74));
        addView(stage, new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));

        loading = new ProgressBar(ctx);
        loading.setIndeterminateTintList(ColorStateList.valueOf(ACCENT));
        addView(loading, new LayoutParams(dp(ctx, 32), dp(ctx, 32), Gravity.CENTER));

        errorView = text(ctx, ctx.getString(R.string.document_preview_error), 14, MUTED);
        errorView.setGravity(Gravity.CENTER);
        errorView.setPaddingRelative(dp(ctx, 24), dp(ctx, 24), dp(ctx, 24), dp(ctx, 24));
        errorView.setVisibility(GONE);
        addView(errorView, new LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));

        // Bottom floating stack: optional thumbnail strip + floating pill dock
        LinearLayout bottomCluster = column(ctx);
        bottomCluster.setGravity(Gravity.CENTER_HORIZONTAL);

        thumbBar = new HorizontalScrollView(ctx);
        thumbBar.setHorizontalScrollBarEnabled(false);
        thumbBar.setBackground(outlined(ctx, CARD, 16, OUTLINE, 1));
        thumbBar.setElevation(dp(ctx, 6));
        thumbBar.setPaddingRelative(dp(ctx, 8), dp(ctx, 8), dp(ctx, 8), dp(ctx, 8));
        thumbRow = row(ctx);
        thumbRow.setGravity(Gravity.CENTER_VERTICAL);
        thumbBar.addView(thumbRow);
        thumbBar.setVisibility(GONE);
        LinearLayout.LayoutParams tlp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        tlp.bottomMargin = dp(ctx, 8);
        tlp.leftMargin = tlp.rightMargin = dp(ctx, 12);
        bottomCluster.addView(thumbBar, tlp);

        dock = row(ctx);
        dock.setGravity(Gravity.CENTER_VERTICAL);
        dock.setBackground(outlined(ctx, CARD, 24, OUTLINE, 1));
        dock.setElevation(dp(ctx, 6));
        dock.setPaddingRelative(dp(ctx, 8), dp(ctx, 4), dp(ctx, 8), dp(ctx, 4));
        dock.setVisibility(GONE);

        prevBtn = dockBtn(R.drawable.preview_arrow, R.string.document_prev_page, () -> goToPage(currentPage - 1));
        dock.addView(prevBtn, new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)));

        pagePill = text(ctx, "", 13, TEXT);
        pagePill.setTypeface(mono(ctx, 600));
        pagePill.setPaddingRelative(dp(ctx, 10), dp(ctx, 6), dp(ctx, 10), dp(ctx, 6));
        pagePill.setBackgroundResource(ripple(ctx, false));
        pagePill.setOnClickListener(v -> toggleThumbs());
        dock.addView(pagePill);

        nextBtn = dockBtn(R.drawable.preview_arrow, R.string.document_next_page, () -> goToPage(currentPage + 1));
        nextBtn.setRotation(180f);
        dock.addView(nextBtn, new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34)));

        pageDivider = new View(ctx);
        pageDivider.setBackgroundColor(LINE);
        LinearLayout.LayoutParams pdp = new LinearLayout.LayoutParams(dp(ctx, 1), dp(ctx, 18));
        pdp.setMargins(dp(ctx, 6), 0, dp(ctx, 6), 0);
        dock.addView(pageDivider, pdp);

        quoteBtn = text(ctx, ctx.getString(R.string.document_quote_page), 12, ACCENT_TEXT);
        quoteBtn.setTypeface(sans(ctx, 600));
        quoteBtn.setPaddingRelative(dp(ctx, 11), dp(ctx, 6), dp(ctx, 11), dp(ctx, 6));
        quoteBtn.setBackground(rounded(ctx, ACCENT_SOFT, 16));
        quoteBtn.setOnClickListener(v -> quoteCurrent());
        dock.addView(quoteBtn);

        extBtn = dockBtn(R.drawable.preview_external, R.string.preview_open_external, () -> {
            if (onExternal != null) onExternal.run();
        });
        LinearLayout.LayoutParams ebp = new LinearLayout.LayoutParams(dp(ctx, 34), dp(ctx, 34));
        ebp.setMarginStart(dp(ctx, 4));
        dock.addView(extBtn, ebp);

        LinearLayout.LayoutParams dlp = new LinearLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
        bottomCluster.addView(dock, dlp);

        LayoutParams blp = new LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM);
        blp.bottomMargin = dp(ctx, 12);
        addView(bottomCluster, blp);

        loadDocument();
    }

    private ImageButton dockBtn(int iconRes, int descRes, Runnable onTap) {
        ImageButton b = iconButton(ctx, iconRes, ctx.getString(descRes), TEXT2);
        b.setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7));
        b.setBackgroundResource(ripple(ctx, true));
        b.setOnClickListener(v -> onTap.run());
        return b;
    }

    @Override
    public boolean onInterceptTouchEvent(MotionEvent ev) {
        if (pages == null || pages.count <= 1 || activeZoom == null || !activeZoom.isAtBaseScale()) {
            return super.onInterceptTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                swipeStartX = ev.getX();
                swipeStartY = ev.getY();
                break;
            case MotionEvent.ACTION_UP:
                float dx = ev.getX() - swipeStartX;
                float dy = ev.getY() - swipeStartY;
                if (Math.abs(dx) > dp(ctx, 56) && Math.abs(dx) > Math.abs(dy) * 1.6f) {
                    if (dx < 0 && currentPage + 1 < pages.count) goToPage(currentPage + 1);
                    else if (dx > 0 && currentPage > 0) goToPage(currentPage - 1);
                }
                break;
        }
        return false;
    }

    private void loadDocument() {
        DocumentPages.Format fmt = DocumentPages.Format.of(fileName);
        if (fmt == null) {
            showError();
            return;
        }
        worker.execute(() -> {
            try {
                DocumentPages opened = DocumentPages.open(ctx, file, linuxChat, fmt);
                main.post(() -> {
                    if (destroyed) return;
                    this.pages = opened;
                    if (opened.format == DocumentPages.Format.DOCX) {
                        showWordDocument(opened.html);
                    } else {
                        if (currentPage >= opened.count) currentPage = Math.max(0, opened.count - 1);
                        dock.setVisibility(VISIBLE);
                        renderCurrentPage();
                    }
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (!destroyed) showError();
                });
            }
        });
    }

    private void showError() {
        loading.setVisibility(GONE);
        errorView.setVisibility(VISIBLE);
        dock.setVisibility(GONE);
    }

    private void showWordDocument(String html) {
        loading.setVisibility(GONE);
        stage.removeAllViews();
        stage.setPaddingRelative(dp(ctx, 14), dp(ctx, 14), dp(ctx, 14), dp(ctx, 74));

        FrameLayout card = new FrameLayout(ctx);
        card.setBackground(outlined(ctx, CARD, 16, OUTLINE, 1));
        card.setClipToOutline(true);

        WebView wv = new WebView(ctx);
        wv.setBackgroundColor(0x00000000);
        WebSettings ws = wv.getSettings();
        ws.setJavaScriptEnabled(false);
        ws.setSupportZoom(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        String bodyHtml = html == null ? "" : html;
        String wrapped = "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                + "<style>body{margin:0;padding:18px;background:" + hex(CARD) + ";color:" + hex(TEXT)
                + ";font-family:sans-serif;font-size:15px;line-height:1.55;}"
                + "table{border-collapse:collapse;max-width:100%;margin:10px 0;}td,th{border:1px solid " + hex(MUTED)
                + ";padding:6px 8px;}img{max-width:100%;height:auto;}</style></head><body>" + bodyHtml + "</body></html>";
        wv.loadDataWithBaseURL(null, wrapped, "text/html", "utf-8", null);
        card.addView(wv, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        stage.addView(card, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));

        currentPageText = android.text.Html.fromHtml(bodyHtml, android.text.Html.FROM_HTML_MODE_LEGACY).toString().trim();
        prevBtn.setVisibility(GONE);
        pagePill.setVisibility(GONE);
        nextBtn.setVisibility(GONE);
        pageDivider.setVisibility(GONE);
        quoteBtn.setText(R.string.document_quote_doc);
        dock.setVisibility(VISIBLE);
    }

    private static String hex(int color) {
        return String.format("#%06X", color & 0xFFFFFF);
    }

    private void goToPage(int page) {
        if (pages == null || page < 0 || page >= pages.count || page == currentPage) return;
        currentPage = page;
        renderCurrentPage();
        if (thumbsOpen) highlightActiveThumb();
    }

    private void renderCurrentPage() {
        if (pages == null || destroyed) return;
        final int targetPage = currentPage;
        final int gen = ++renderGeneration;

        prevBtn.setVisibility(pages.count > 1 ? VISIBLE : GONE);
        nextBtn.setVisibility(pages.count > 1 ? VISIBLE : GONE);
        pagePill.setVisibility(VISIBLE);
        pageDivider.setVisibility(VISIBLE);
        prevBtn.setEnabled(targetPage > 0);
        nextBtn.setEnabled(targetPage + 1 < pages.count);
        prevBtn.setAlpha(targetPage > 0 ? 1f : 0.30f);
        nextBtn.setAlpha(targetPage + 1 < pages.count ? 1f : 0.30f);
        pagePill.setText(ctx.getString(R.string.document_page_indicator, targetPage + 1, pages.count));
        quoteBtn.setText(R.string.document_quote_page);

        Bitmap cached = pageCache.get(targetPage);
        if (cached != null && !cached.isRecycled()) {
            displayPageBitmap(cached);
        } else {
            loading.setVisibility(VISIBLE);
        }

        worker.execute(() -> {
            try {
                DocumentPages.Page rendered = pages.render(targetPage, 1600);
                if (rendered.image != null) pageCache.put(targetPage, rendered.image);
                main.post(() -> {
                    if (destroyed || gen != renderGeneration) return;
                    loading.setVisibility(GONE);
                    currentPageText = rendered.text == null ? "" : rendered.text.trim();
                    if (rendered.image != null) displayPageBitmap(rendered.image);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (!destroyed && gen == renderGeneration) {
                        loading.setVisibility(GONE);
                        Toast.makeText(ctx, R.string.document_preview_error, Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void displayPageBitmap(Bitmap bmp) {
        stage.removeAllViews();
        activeZoom = new ImageViewerActivity.ZoomImageView(ctx, bmp, null, true);
        stage.addView(activeZoom, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        loading.setVisibility(GONE);
    }

    private void toggleThumbs() {
        if (pages == null || pages.count <= 1) return;
        thumbsOpen = !thumbsOpen;
        thumbBar.setVisibility(thumbsOpen ? VISIBLE : GONE);
        if (thumbsOpen) buildThumbStrip();
    }

    private void buildThumbStrip() {
        thumbRow.removeAllViews();
        int count = pages.count;
        for (int i = 0; i < count; i++) {
            final int index = i;
            LinearLayout card = column(ctx);
            card.setGravity(Gravity.CENTER_HORIZONTAL);
            card.setPadding(dp(ctx, 4), dp(ctx, 4), dp(ctx, 4), dp(ctx, 4));
            boolean active = index == currentPage;
            card.setBackground(outlined(ctx, active ? ACCENT_SOFT : BG, 10, active ? ACCENT : OUTLINE, active ? 2 : 1));

            ImageView iv = new ImageView(ctx);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setBackgroundColor(CARD2);
            Bitmap cachedThumb = thumbCache.get(index);
            if (cachedThumb != null && !cachedThumb.isRecycled()) {
                iv.setImageBitmap(cachedThumb);
            } else {
                thumbWorker.execute(() -> {
                    try {
                        DocumentPages.Page p = pages.render(index, 200);
                        if (p.image != null) {
                            thumbCache.put(index, p.image);
                            main.post(() -> {
                                if (!destroyed) iv.setImageBitmap(p.image);
                            });
                        }
                    } catch (Exception ignored) {
                    }
                });
            }
            card.addView(iv, new LinearLayout.LayoutParams(dp(ctx, 72), dp(ctx, 50)));

            TextView num = text(ctx, String.valueOf(index + 1), 11, active ? ACCENT_TEXT : MUTED);
            num.setTypeface(mono(ctx, active ? 700 : 500));
            num.setPaddingRelative(0, dp(ctx, 3), 0, 0);
            card.addView(num);

            card.setOnClickListener(v -> goToPage(index));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                    LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT);
            lp.setMarginEnd(dp(ctx, 6));
            thumbRow.addView(card, lp);
        }
        highlightActiveThumb();
    }

    private void highlightActiveThumb() {
        for (int i = 0; i < thumbRow.getChildCount(); i++) {
            View child = thumbRow.getChildAt(i);
            boolean active = i == currentPage;
            child.setBackground(outlined(ctx, active ? ACCENT_SOFT : BG, 10, active ? ACCENT : OUTLINE, active ? 2 : 1));
            if (child instanceof LinearLayout && ((LinearLayout) child).getChildCount() > 1) {
                View label = ((LinearLayout) child).getChildAt(1);
                if (label instanceof TextView) ((TextView) label).setTextColor(active ? ACCENT_TEXT : MUTED);
            }
            if (active) {
                thumbBar.post(() -> {
                    int targetX = Math.max(0, child.getLeft() - (thumbBar.getWidth() - child.getWidth()) / 2);
                    thumbBar.smoothScrollTo(targetX, 0);
                });
            }
        }
    }

    private void quoteCurrent() {
        String header = pages != null && pages.count > 0
                ? ctx.getString(R.string.document_quote_header, fileName, currentPage + 1, pages.count)
                : fileName;
        String body = currentPageText == null ? "" : currentPageText.trim();
        if (body.length() > 1000) body = body.substring(0, 999) + "…";
        String quoted = body.isEmpty() ? header : header + "\n" + body;
        host.onQuoteDocument(quoted);
        Toast.makeText(ctx, R.string.workspace_quoted_toast, Toast.LENGTH_SHORT).show();
    }

    String contextSummary() {
        if (pages == null) return fileName;
        String header = pages.count > 0
                ? ctx.getString(R.string.document_quote_header, fileName, currentPage + 1, pages.count)
                : fileName;
        if (currentPageText == null || currentPageText.isEmpty()) return header;
        return header + "\n" + currentPageText;
    }

    void destroy() {
        if (destroyed) return;
        destroyed = true;
        worker.shutdownNow();
        thumbWorker.shutdownNow();
        pageCache.evictAll();
        thumbCache.evictAll();
    }
}
