package app.buddy.assistant;

import android.app.Activity;
import android.content.Intent;
import android.content.res.ColorStateList;
import android.net.Uri;
import android.text.InputType;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageButton;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import java.util.function.Consumer;

import static app.buddy.assistant.Ui.*;

/** A foreground web preview owned by the open chat. The remote agent's browser stays independent. */
final class WebPreviewPanel extends LinearLayout {
    private final Activity activity;
    private final FrameLayout viewport;
    private final EditText address;
    private final ImageButton back, forward, refresh;
    private final ProgressBar progress;
    private final Consumer<String> onTitle;
    private WebView web;
    private String target;

    WebPreviewPanel(Activity activity, String url, Consumer<String> onTitle) {
        super(activity);
        this.activity = activity;
        this.onTitle = onTitle;
        setOrientation(VERTICAL);
        setBackgroundColor(PreviewChrome.WORKSPACE);

        LinearLayout nav = row(activity);
        nav.setBackgroundColor(PreviewChrome.SURFACE);
        nav.setGravity(Gravity.CENTER_VERTICAL);
        nav.setPaddingRelative(dp(activity, 8), dp(activity, 5), dp(activity, 10), dp(activity, 7));
        back = addControl(nav, R.drawable.preview_arrow, R.string.web_preview_back, this::goBack);
        forward = addControl(nav, R.drawable.preview_arrow, R.string.web_preview_forward, () -> {
            if (web != null && web.canGoForward()) web.goForward();
        });
        forward.setRotation(180);
        refresh = addControl(nav, R.drawable.ms_refresh, R.string.web_preview_reload, () -> {
            if (web == null) navigate(target);
            else web.reload();
        });

        address = new EditText(activity);
        address.setSingleLine(true);
        address.setSelectAllOnFocus(true);
        address.setTextSize(13);
        address.setTextColor(PreviewChrome.TEXT);
        address.setHintTextColor(PreviewChrome.SECONDARY);
        address.setHighlightColor(0xffcfe0f3);
        address.setHint(R.string.web_preview_address);
        address.setContentDescription(activity.getString(R.string.web_preview_address));
        address.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        address.setImeOptions(EditorInfo.IME_FLAG_NO_EXTRACT_UI | EditorInfo.IME_ACTION_GO);
        address.setPaddingRelative(dp(activity, 10), 0, dp(activity, 10), 0);
        address.setBackground(outlined(activity, PreviewChrome.FIELD, 9, PreviewChrome.BORDER, 1));
        address.setOnFocusChangeListener((v, focused) -> address.setBackground(outlined(activity,
                PreviewChrome.FIELD, 9, focused ? PreviewChrome.ACCENT : PreviewChrome.BORDER, 1)));
        android.graphics.drawable.Drawable cursor = address.getTextCursorDrawable();
        if (cursor != null) {
            cursor = cursor.mutate();
            cursor.setTint(PreviewChrome.ACCENT);
            address.setTextCursorDrawable(cursor);
        }
        LayoutParams addressParams = new LayoutParams(0, dp(activity, 36), 1);
        addressParams.setMarginStart(dp(activity, 3));
        nav.addView(address, addressParams);
        address.setOnEditorActionListener((v, action, event) -> {
            if (!goKey(action, event)) return false;
            String entered = PreviewAddress.fromInput(address.getText().toString());
            if (entered == null) {
                address.setError(activity.getString(R.string.web_preview_bad_address));
                return true;
            }
            address.setError(null);
            InputMethodManager keyboard = activity.getSystemService(InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(address.getWindowToken(), 0);
            address.clearFocus();
            navigate(entered);
            return true;
        });
        setFocusableInTouchMode(true);
        addView(nav, full());
        View line = new View(activity);
        line.setBackgroundColor(PreviewChrome.BORDER);
        addView(line, new LayoutParams(LayoutParams.MATCH_PARENT, dp(activity, 1)));

        viewport = new FrameLayout(activity);
        viewport.setBackground(rounded(activity, PreviewChrome.SURFACE, 9));
        viewport.setClipToOutline(true);
        LayoutParams webSpace = new LayoutParams(LayoutParams.MATCH_PARENT, 0, 1);
        int inset = dp(activity, 9);
        webSpace.setMargins(inset, inset, inset, inset);
        addView(viewport, webSpace);
        progress = new ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal);
        progress.setMax(100);
        progress.setProgressTintList(ColorStateList.valueOf(PreviewChrome.ACCENT));
        progress.setVisibility(INVISIBLE);
        requestFocus();
        navigate(url);
    }

    private ImageButton addControl(LinearLayout nav, int icon, int label, Runnable tap) {
        ImageButton button = PreviewChrome.button(activity, icon, label, tap);
        nav.addView(button, new LayoutParams(dp(activity, 36), dp(activity, 38)));
        return button;
    }

    static boolean goKey(int action, KeyEvent event) {
        if (event == null) return action == EditorInfo.IME_ACTION_GO;
        int key = event.getKeyCode();
        return event.getAction() == KeyEvent.ACTION_DOWN
                && (key == KeyEvent.KEYCODE_ENTER || key == KeyEvent.KEYCODE_NUMPAD_ENTER);
    }

    void navigate(String url) {
        if (url == null) return;
        target = url;
        address.setText(url);
        onTitle.accept(host(url));
        try {
            if (web == null) installWebView();
            progress.setVisibility(VISIBLE);
            web.loadUrl(url);
        } catch (RuntimeException ignored) {
            showUnavailable();
        }
        paintNavigation();
    }

    private void installWebView() {
        WebView browser = new WebView(activity);
        web = browser;
        browser.setBackgroundColor(PreviewChrome.SURFACE);
        WebSettings settings = browser.getSettings();
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setJavaScriptEnabled(true); // interactive previews and local development servers
        settings.setDomStorageEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(true);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setSupportMultipleWindows(false);

        browser.setWebViewClient(new WebViewClient() {
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return PreviewAddress.explicit(request.getUrl().toString()) == null;
            }

            @Override public void doUpdateVisitedHistory(WebView view, String url, boolean reload) {
                if (view != web) return;
                if (PreviewAddress.explicit(url) != null) {
                    target = url;
                    if (!address.hasFocus()) address.setText(url);
                }
                paintNavigation();
            }

            @Override public void onPageFinished(WebView view, String url) {
                if (view != web) return;
                progress.setVisibility(INVISIBLE);
                paintNavigation();
            }

            @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
                if (view == web) showUnavailable();
                return true;
            }
        });
        browser.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int percent) {
                if (view != web) return;
                progress.setProgress(percent);
                progress.setVisibility(percent < 100 ? VISIBLE : INVISIBLE);
            }

            @Override public void onReceivedTitle(WebView view, String title) {
                if (view == web) onTitle.accept(title == null || title.trim().isEmpty() ? host(target) : title.trim());
            }
        });
        viewport.removeAllViews();
        viewport.addView(browser, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT));
        viewport.addView(progress, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(activity, 2), Gravity.TOP));
    }

    private String host(String url) {
        String domain = url == null ? null : Uri.parse(url).getHost();
        return domain == null ? activity.getString(R.string.web_preview_open) : domain;
    }

    private void paintNavigation() {
        back.setEnabled(web != null && web.canGoBack());
        forward.setEnabled(web != null && web.canGoForward());
        refresh.setEnabled(target != null);
    }

    private void showUnavailable() {
        destroyWebView();
        progress.setVisibility(INVISIBLE);
        viewport.removeAllViews();
        TextView error = text(activity, activity.getString(R.string.web_preview_unavailable), 14, PreviewChrome.SECONDARY);
        error.setGravity(Gravity.CENTER);
        error.setPadding(dp(activity, 16), 0, dp(activity, 16), 0);
        viewport.addView(error, new FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.CENTER));
        paintNavigation();
    }

    boolean goBack() {
        if (web == null || !web.canGoBack()) return false;
        web.goBack();
        return true;
    }

    String url() {
        return target;
    }

    void openExternally() {
        if (target == null) return;
        try {
            activity.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(target)));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(activity, R.string.ui_no_app_for_link, Toast.LENGTH_SHORT).show();
        }
    }

    void destroy() {
        destroyWebView();
        viewport.removeAllViews();
    }

    private void destroyWebView() {
        WebView browser = web;
        web = null;
        if (browser != null) {
            viewport.removeView(browser);
            browser.destroy();
        }
    }
}
