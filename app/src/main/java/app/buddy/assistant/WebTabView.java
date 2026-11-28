package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.net.Uri;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import static app.buddy.assistant.Ui.*;

/**
 * Clean, modern web browser tab for the right workspace panel:
 * compact pill address bar (back / forward / refresh / URL / open external) + thin progress bar + WebView.
 */
final class WebTabView extends LinearLayout {
    interface Host {
        void onTitleChanged(String title);
    }

    private final Context ctx;
    private final Host host;
    private final ImageButton backBtn, fwdBtn, reloadBtn, extBtn;
    private final EditText address;
    private final ProgressBar progress;
    private final WebView webView;
    private String currentUrl = "";
    private boolean destroyed;

    WebTabView(Context ctx, Host host, String initialUrl) {
        super(ctx);
        this.ctx = ctx;
        this.host = host;
        setOrientation(VERTICAL);
        setBackgroundColor(BG);

        // Sleek address bar
        LinearLayout bar = row(ctx);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPaddingRelative(dp(ctx, 8), dp(ctx, 6), dp(ctx, 8), dp(ctx, 6));
        bar.setBackgroundColor(BG);

        backBtn = barBtn(R.drawable.preview_arrow, R.string.preview_back, this::goBack);
        bar.addView(backBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        fwdBtn = barBtn(R.drawable.preview_arrow, R.string.preview_forward, this::goForward);
        fwdBtn.setRotation(180f);
        bar.addView(fwdBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        reloadBtn = barBtn(R.drawable.ms_refresh, R.string.preview_reload, this::reloadPage);
        bar.addView(reloadBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));

        address = new EditText(ctx);
        address.setSingleLine(true);
        address.setTextColor(TEXT);
        address.setHintTextColor(MUTED);
        address.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        address.setHint(R.string.preview_website_hint);
        address.setBackground(outlined(ctx, CARD, 17, OUTLINE, 1));
        address.setPaddingRelative(dp(ctx, 12), 0, dp(ctx, 12), 0);
        address.setImeOptions(EditorInfo.IME_ACTION_GO | EditorInfo.IME_FLAG_NO_EXTRACT_UI);
        address.setOnEditorActionListener((v, actionId, event) -> {
            boolean go = actionId == EditorInfo.IME_ACTION_GO || actionId == EditorInfo.IME_ACTION_DONE
                    || (event != null && event.getAction() == KeyEvent.ACTION_DOWN
                    && (event.getKeyCode() == KeyEvent.KEYCODE_ENTER || event.getKeyCode() == KeyEvent.KEYCODE_NUMPAD_ENTER));
            if (!go) return false;
            navigateTo(address.getText().toString());
            return true;
        });
        LayoutParams alp = new LayoutParams(0, dp(ctx, 34), 1);
        alp.setMarginStart(dp(ctx, 4));
        alp.setMarginEnd(dp(ctx, 4));
        bar.addView(address, alp);

        extBtn = barBtn(R.drawable.preview_external, R.string.preview_open_external, this::openExternal);
        bar.addView(extBtn, new LayoutParams(dp(ctx, 32), dp(ctx, 32)));
        addView(bar, full());

        // Thin divider + progress bar
        progress = new ProgressBar(ctx, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(ACCENT));
        progress.setProgressBackgroundTintList(ColorStateList.valueOf(LINE));
        progress.setVisibility(GONE);
        addView(progress, new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 2)));

        View line = new View(ctx);
        line.setBackgroundColor(LINE);
        addView(line, new LayoutParams(LayoutParams.MATCH_PARENT, dp(ctx, 1)));

        // WebView
        webView = new WebView(ctx);
        webView.setBackgroundColor(BG);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                String checked = PreviewAddress.explicit(url);
                if (checked != null) return false;
                try {
                    ctx.startActivity(new Intent(Intent.ACTION_VIEW, request.getUrl())
                            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
                } catch (Exception ignored) {
                }
                return true;
            }

            @Override
            public void onPageStarted(WebView view, String url, Bitmap favicon) {
                currentUrl = url == null ? "" : url;
                if (!address.hasFocus()) address.setText(currentUrl);
                updateNav();
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                currentUrl = url == null ? "" : url;
                if (!address.hasFocus()) address.setText(currentUrl);
                updateNav();
                String title = view.getTitle();
                if (title != null && !title.trim().isEmpty()) {
                    host.onTitleChanged(title.trim());
                } else {
                    Uri u = Uri.parse(currentUrl);
                    if (u.getHost() != null) host.onTitleChanged(u.getHost());
                }
            }
        });
        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progress.setProgress(newProgress);
                progress.setVisibility(newProgress >= 100 ? GONE : VISIBLE);
            }

            @Override
            public void onReceivedTitle(WebView view, String title) {
                if (title != null && !title.trim().isEmpty()) host.onTitleChanged(title.trim());
            }
        });
        addView(webView, new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1));

        updateNav();
        if (initialUrl != null && !initialUrl.trim().isEmpty()) {
            navigateTo(initialUrl);
        } else {
            address.post(address::requestFocus);
        }
    }

    private ImageButton barBtn(int iconRes, int descRes, Runnable onTap) {
        ImageButton b = iconButton(ctx, iconRes, ctx.getString(descRes), TEXT2);
        b.setPadding(dp(ctx, 7), dp(ctx, 7), dp(ctx, 7), dp(ctx, 7));
        b.setBackgroundResource(ripple(ctx, true));
        b.setOnClickListener(v -> onTap.run());
        return b;
    }

    void navigateTo(String raw) {
        String resolved = PreviewAddress.fromInput(raw);
        if (resolved == null) {
            Toast.makeText(ctx, R.string.preview_invalid_url, Toast.LENGTH_SHORT).show();
            return;
        }
        currentUrl = resolved;
        address.setText(resolved);
        address.clearFocus();
        android.view.inputmethod.InputMethodManager imm = ctx.getSystemService(android.view.inputmethod.InputMethodManager.class);
        if (imm != null) imm.hideSoftInputFromWindow(address.getWindowToken(), 0);
        webView.loadUrl(resolved);
        Uri u = Uri.parse(resolved);
        if (u.getHost() != null) host.onTitleChanged(u.getHost());
        updateNav();
    }

    String currentUrl() {
        return currentUrl;
    }

    boolean goBack() {
        if (!destroyed && webView.canGoBack()) {
            webView.goBack();
            return true;
        }
        return false;
    }

    private void goForward() {
        if (!destroyed && webView.canGoForward()) webView.goForward();
    }

    private void reloadPage() {
        if (!destroyed) webView.reload();
    }

    private void openExternal() {
        String url = currentUrl.isEmpty() ? PreviewAddress.fromInput(address.getText().toString()) : currentUrl;
        if (url == null || url.isEmpty()) return;
        try {
            ctx.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK));
        } catch (Exception e) {
            Toast.makeText(ctx, R.string.ui_no_app_for_link, Toast.LENGTH_SHORT).show();
        }
    }

    private void updateNav() {
        boolean canBack = !destroyed && webView.canGoBack();
        boolean canFwd = !destroyed && webView.canGoForward();
        backBtn.setEnabled(canBack);
        fwdBtn.setEnabled(canFwd);
        backBtn.setAlpha(canBack ? 1f : 0.30f);
        fwdBtn.setAlpha(canFwd ? 1f : 0.30f);
    }

    void destroy() {
        if (destroyed) return;
        destroyed = true;
        webView.stopLoading();
        webView.destroy();
    }
}
