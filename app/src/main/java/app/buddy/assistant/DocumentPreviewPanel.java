package app.buddy.assistant;

import android.app.Activity;
import android.app.AlertDialog;
import android.graphics.Bitmap;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.BaseAdapter;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.ProgressBar;
import android.widget.TextView;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.function.BiConsumer;

import static app.buddy.assistant.Ui.*;

final class DocumentPreviewPanel extends LinearLayout {
    private final Activity activity;
    private final FrameLayout content;
    private final LinearLayout pagination;
    private final TextView title, pageNumber;
    private final ImageView sourceIcon;
    private WebPreviewPanel webPreview;
    private final ImageButton expand, external, previous, next;
    private final TextView quote;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final ExecutorService thumbnails = Executors.newSingleThreadExecutor();
    private BiConsumer<String, String> onQuote;
    private Runnable onExternal;
    private Future<?> pending;
    private WebView wordView;
    private DocumentPages document;
    private String fileName, visibleText;
    private Bitmap visiblePage;
    private int pageIndex;
    private long loading;
    private AlertDialog pagePicker;
    private int thumbnailGeneration;

    DocumentPreviewPanel(Activity activity, Runnable toggleFull, Runnable close) {
        super(activity);
        this.activity = activity;
        setOrientation(VERTICAL);
        setBackgroundColor(PreviewChrome.SURFACE);

        LinearLayout top = row(activity);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPaddingRelative(dp(activity, 12), 0, dp(activity, 7), 0);
        sourceIcon = icon(activity, R.drawable.ms_description, PreviewChrome.ACCENT, 16);
        FrameLayout chip = new FrameLayout(activity);
        chip.setBackground(rounded(activity, PreviewChrome.ACCENT_BG, 9));
        chip.addView(sourceIcon, new FrameLayout.LayoutParams(dp(activity, 16), dp(activity, 16), Gravity.CENTER));
        top.addView(chip, new LayoutParams(dp(activity, 28), dp(activity, 28)));
        title = single(title(activity, "", 13));
        title.setTextColor(PreviewChrome.TEXT);
        title.setPaddingRelative(dp(activity, 8), 0, 0, 0);
        top.addView(title, new LayoutParams(0, LayoutParams.WRAP_CONTENT, 1));
        external = PreviewChrome.button(activity, R.drawable.preview_external, R.string.document_preview_external, () -> {
            if (onExternal != null) onExternal.run();
        });
        top.addView(external, toolSize());
        expand = PreviewChrome.button(activity, R.drawable.preview_expand, R.string.document_preview_expand, toggleFull);
        top.addView(expand, toolSize());
        top.addView(PreviewChrome.button(activity, R.drawable.preview_close, R.string.document_preview_close, close), toolSize());
        addView(top, new LayoutParams(LayoutParams.MATCH_PARENT, dp(activity, 48)));

        content = new FrameLayout(activity);
        content.setBackgroundColor(PreviewChrome.WORKSPACE);

        pagination = row(activity);
        pagination.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        pagination.setPaddingRelative(dp(activity, 9), 0, dp(activity, 12), dp(activity, 7));
        previous = PreviewChrome.button(activity, R.drawable.preview_arrow,
                R.string.document_preview_previous, () -> showPage(pageIndex - 1));
        pagination.addView(previous, toolSize());
        pageNumber = text(activity, "", 13, PreviewChrome.TEXT);
        pageNumber.setGravity(Gravity.CENTER);
        pageNumber.setBackground(PreviewChrome.press(activity, PreviewChrome.FIELD));
        pageNumber.setOnClickListener(v -> pickPage());
        pagination.addView(pageNumber, new LayoutParams(dp(activity, 76), dp(activity, 32)));
        next = PreviewChrome.button(activity, R.drawable.preview_arrow,
                R.string.document_preview_next, () -> showPage(pageIndex + 1));
        next.setRotation(180f);
        pagination.addView(next, toolSize());
        pagination.addView(new View(activity), new LayoutParams(0, 1, 1));
        quote = text(activity, activity.getString(R.string.document_preview_quote_short), 12, PreviewChrome.ACCENT);
        quote.setGravity(Gravity.CENTER);
        quote.setTooltipText(activity.getString(R.string.document_preview_quote));
        quote.setPaddingRelative(dp(activity, 9), 0, dp(activity, 9), 0);
        quote.setBackground(PreviewChrome.press(activity, PreviewChrome.ACCENT_BG));
        quote.setOnClickListener(v -> quotePage());
        quote.setTextColor(new android.content.res.ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{PreviewChrome.DISABLED, PreviewChrome.ACCENT}));
        pagination.addView(quote, new LayoutParams(LayoutParams.WRAP_CONTENT, dp(activity, 32)));
        pagination.setVisibility(GONE);
        addView(pagination, new LayoutParams(LayoutParams.MATCH_PARENT, dp(activity, 42)));
        View line = new View(activity);
        line.setBackgroundColor(PreviewChrome.BORDER);
        addView(line, new LayoutParams(LayoutParams.MATCH_PARENT, dp(activity, 1)));
        addView(content, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));
    }

    private LayoutParams toolSize() {
        return new LayoutParams(dp(activity, 36), dp(activity, 38));
    }

    void setViewMode(boolean canSplit, boolean full) {
        expand.setVisibility(canSplit ? VISIBLE : GONE);
        String label = activity.getString(full ? R.string.document_preview_split : R.string.document_preview_expand);
        expand.setContentDescription(label);
        expand.setTooltipText(label);
        expand.setImageResource(full ? R.drawable.preview_split : R.drawable.preview_expand);
    }

    void open(File file, String name, String linuxChat, int index, Runnable externalOpen, BiConsumer<String, String> quotePage) {
        reset();
        sourceIcon.setImageResource(R.drawable.ms_description);
        fileName = name;
        pageIndex = Math.max(0, index);
        onExternal = externalOpen;
        external.setVisibility(externalOpen == null ? GONE : VISIBLE);
        onQuote = quotePage;
        title.setText(name);
        title.setTooltipText(name);
        showLoading();
        long request = ++loading;
        pending = worker.submit(() -> {
            try {
                DocumentPages loaded = DocumentPages.open(activity.getApplicationContext(), file, linuxChat, DocumentPages.Format.of(file.getName()));
                activity.runOnUiThread(() -> {
                    if (request != loading) return;
                    document = loaded;
                    if (loaded.format == DocumentPages.Format.DOCX) showWord(loaded.html);
                    else showPage(Math.min(pageIndex, loaded.count - 1));
                });
            } catch (Exception | StackOverflowError error) {
                activity.runOnUiThread(() -> {
                    if (request == loading) showError();
                });
            }
        });
    }

    void openWebsite(String url) {
        if (webPreview != null) {
            webPreview.navigate(url);
            return;
        }
        reset();
        sourceIcon.setImageResource(R.drawable.ms_language);
        external.setVisibility(VISIBLE);
        webPreview = new WebPreviewPanel(activity, url, label -> {
            title.setText(label);
            title.setTooltipText(label);
        });
        onExternal = webPreview::openExternally;
        content.addView(webPreview, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
    }

    String website() {
        return webPreview == null ? null : webPreview.url();
    }

    boolean goBackOnWebsite() {
        return webPreview != null && webPreview.goBack();
    }

    int page() {
        return pageIndex;
    }

    private void showPage(int index) {
        if (document == null || index < 0 || index >= document.count) return;
        if (pending != null) pending.cancel(true);
        pageIndex = index;
        visibleText = null;
        visiblePage = null;
        previous.setEnabled(index > 0);
        next.setEnabled(index < document.count - 1);

        pageNumber.setText((index + 1) + " / " + document.count);
        pageNumber.setContentDescription(activity.getString(R.string.document_preview_choose_page, index + 1, document.count));
        pagination.setVisibility(VISIBLE);
        quote.setVisibility(onQuote == null ? GONE : VISIBLE);
        quote.setEnabled(false);
        showLoading();
        DocumentPages source = document;
        long request = ++loading;
        pending = worker.submit(() -> {
            try {
                DocumentPages.Page rendered = source.render(index, 1800);
                activity.runOnUiThread(() -> {
                    if (request != loading) {
                        rendered.image.recycle();
                        return;
                    }
                    content.removeAllViews();
                    ImageViewerActivity.ZoomImageView image = new ImageViewerActivity.ZoomImageView(activity, rendered.image, null, true);
                    image.setContentDescription(activity.getString(R.string.document_preview_page, index + 1));
                    FrameLayout.LayoutParams page = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
                    int inset = dp(activity, 16);
                    page.setMargins(inset, inset, inset, inset);
                    content.addView(image, page);
                    visiblePage = rendered.image;
                    visibleText = rendered.text;
                    quote.setEnabled(true);
                });
            } catch (Exception | StackOverflowError error) {
                activity.runOnUiThread(() -> {
                    if (request == loading) showError();
                });
            }
        });
    }

    private void quotePage() {
        if (onQuote == null || visiblePage == null) return;
        String reference = activity.getString(R.string.document_preview_reference, fileName, pageIndex + 1);
        if (visibleText != null && !visibleText.isEmpty()) reference += "\n" + visibleText;
        final String text = reference;
        final Bitmap image = visiblePage;
        final int index = pageIndex;
        final DocumentPages source = document;
        quote.setEnabled(false);
        worker.submit(() -> {
            String saved;
            try {
                saved = Attachments.importBitmap(activity, image, "page-" + (index + 1) + ".jpg");
            } catch (Exception e) {
                saved = null;
            }
            final String id = saved;
            activity.runOnUiThread(() -> {
                if (source == document && onQuote != null) {
                    if (visiblePage == image) quote.setEnabled(true);
                    onQuote.accept(text, id);
                }
            });
        });
    }

    private void showLoading() {
        content.removeAllViews();
        int size = dp(activity, 36);
        ProgressBar progress = new ProgressBar(activity);
        progress.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(PreviewChrome.ACCENT));
        content.addView(progress, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
    }

    private void showError() {
        content.removeAllViews();
        TextView message = text(activity, activity.getString(R.string.document_preview_error), 14, PreviewChrome.SECONDARY);
        message.setGravity(Gravity.CENTER);
        message.setPadding(dp(activity, 18), 0, dp(activity, 18), 0);
        content.addView(message, new FrameLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
    }

    private void showWord(String body) {
        try {
            WebView web = new WebView(activity);
            web.setBackgroundColor(PreviewChrome.SURFACE);
            web.getSettings().setAllowFileAccess(false);
            web.getSettings().setAllowContentAccess(false);
            web.getSettings().setBuiltInZoomControls(true);
            web.getSettings().setDisplayZoomControls(false);
            web.setVerticalScrollBarEnabled(true);
            String origin = "https://appassets.androidplatform.net/buddy-preview/document";
            String head = "<!doctype html><html><head><meta charset='utf-8'>"
                    + "<meta name='viewport' content='width=device-width,initial-scale=1'>"
                    + "<meta http-equiv='Content-Security-Policy' content=\"default-src 'none'; img-src data:; style-src 'unsafe-inline'\">"
                    + "<style>body{margin:0 auto;padding:18px;max-width:760px;color:#22252b;background:#ffffff;"
                    + "font:16px/1.6 sans-serif;overflow-wrap:anywhere}p{margin:0 0 .85em;white-space:pre-wrap}"
                    + "h1,h2,h3,h4,h5,h6{line-height:1.25;margin:1.1em 0 .5em}h1:first-child{margin-top:0}"
                    + "img{max-width:100%;height:auto}table{max-width:100%;border-collapse:collapse;margin:0 0 1em}"
                    + "td{border:1px solid #d7d6d2;padding:6px;vertical-align:top}td p:last-child{margin:0}</style></head><body>";
            web.setWebViewClient(new WebViewClient() {
                @Override
                public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                    String url = request.getUrl().toString();
                    if (url.startsWith("data:image/")) return null;
                    byte[] data = (origin.equals(url) ? head + body + "</body></html>" : "").getBytes(StandardCharsets.UTF_8);
                    return new WebResourceResponse("text/html", "UTF-8", new ByteArrayInputStream(data));
                }

                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return !origin.equals(request.getUrl().toString());
                }
            });
            content.removeAllViews();
            wordView = web;
            web.setBackground(rounded(activity, PreviewChrome.SURFACE, 8));
            web.setClipToOutline(true);
            FrameLayout.LayoutParams page = new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT);
            int inset = dp(activity, 12);
            page.setMargins(inset, inset, inset, inset);
            content.addView(web, page);
            web.loadUrl(origin);
        } catch (RuntimeException error) {
            showError();
        }
    }

    private void pickPage() {
        if (document == null || document.count == 0 || pagePicker != null) return;
        final DocumentPages source = document;
        ListView list = new ListView(activity);
        list.setDivider(new android.graphics.drawable.ColorDrawable(PreviewChrome.BORDER));
        list.setDividerHeight(dp(activity, 1));
        list.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return source.count; }
            @Override public Object getItem(int position) { return position; }
            @Override public long getItemId(int position) { return position; }

            @Override public View getView(int position, View recycled, ViewGroup parent) {
                Thumbnail row = recycled instanceof Thumbnail ? (Thumbnail) recycled : new Thumbnail();
                row.bind(source, position);
                return row;
            }
        });
        list.setSelection(pageIndex);
        pagePicker = new AlertDialog.Builder(activity, android.R.style.Theme_Material_Light_Dialog_Alert).setTitle(R.string.document_preview_thumbnails)
                .setView(list).setNegativeButton(R.string.document_preview_close, null).create();
        pagePicker.setOnDismissListener(dialog -> {
            if (pagePicker == dialog) {
                pagePicker = null;
                ++thumbnailGeneration;
            }
        });
        list.setOnItemClickListener((parent, view, position, id) -> {
            if (pagePicker != null) pagePicker.dismiss();
            if (document == source) showPage(position);
        });
        pagePicker.show();
    }

    private final class Thumbnail extends LinearLayout {
        private final ImageView image;
        private final TextView label;
        private Future<?> task;
        private long binding;

        Thumbnail() {
            super(activity);
            setGravity(Gravity.CENTER_VERTICAL);
            setPaddingRelative(dp(activity, 16), dp(activity, 6), dp(activity, 16), dp(activity, 6));
            image = new ImageView(activity);
            image.setScaleType(ImageView.ScaleType.FIT_CENTER);
            image.setBackgroundColor(PreviewChrome.FIELD);
            addView(image, new LayoutParams(dp(activity, 108), dp(activity, 68)));
            label = text(activity, "", 15, PreviewChrome.TEXT);
            label.setPaddingRelative(dp(activity, 12), 0, 0, 0);
            addView(label);
        }

        void bind(DocumentPages source, int index) {
            if (task != null) task.cancel(true);
            long request = ++binding;
            int generation = thumbnailGeneration;
            image.setImageDrawable(null);
            label.setText(activity.getString(R.string.document_preview_page, index + 1));
            label.setTextColor(index == pageIndex ? PreviewChrome.ACCENT : PreviewChrome.TEXT);
            task = thumbnails.submit(() -> {
                try {
                    Bitmap preview = source.render(index, 240).image;
                    activity.runOnUiThread(() -> {
                        if (request == binding && generation == thumbnailGeneration && pagePicker != null && source == document) image.setImageBitmap(preview);
                        else preview.recycle();
                    });
                } catch (Exception | StackOverflowError ignored) {
                    // The numeric entry remains useful if this thumbnail cannot be rendered.
                }
            });
        }

        @Override protected void onDetachedFromWindow() {
            super.onDetachedFromWindow();
            ++binding;
            if (task != null) task.cancel(true);
        }
    }

    void reset() {
        ++loading;
        if (pending != null) pending.cancel(true);
        pending = null;
        if (pagePicker != null) pagePicker.dismiss();
        if (webPreview != null) {
            webPreview.destroy();
            webPreview = null;
        }
        if (wordView != null) {
            content.removeView(wordView);
            wordView.destroy();
            wordView = null;
        }
        document = null;
        onQuote = null;
        onExternal = null;
        visibleText = null;
        visiblePage = null;
        content.removeAllViews();
        pagination.setVisibility(GONE);
    }

    void destroy() {
        reset();
        worker.shutdownNow();
        thumbnails.shutdownNow();
    }
}
