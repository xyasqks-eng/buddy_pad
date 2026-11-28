package app.buddy.assistant;

import android.content.Context;
import android.graphics.Color;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.LinearLayout;
import org.json.JSONObject;
import java.util.regex.Pattern;

/**
 * Offline KaTeX formula + Markdown renderer for messages containing LaTeX ($...$, $$...$$, \(...\), \[...\]).
 * Plain messages without LaTeX continue using Buddy's native TextView for zero overhead.
 */
final class MathView {
    private static final Pattern MATH_PAT = Pattern.compile(
            "\\$\\$[\\s\\S]+?\\$\\$|\\\\\\[[\\s\\S]+?\\\\\\]|\\\\\\([\\s\\S]+?\\\\\\)|(?<![\\\\$])\\$(?!\\s)(?:[^$\\n\\\\]|\\\\.)+(?<!\\s)\\$(?!\\d)"
    );

    private MathView() {
    }

    static boolean hasMath(String text) {
        if (text == null || text.length() < 3) return false;
        if (text.indexOf('$') < 0 && text.indexOf("\\(") < 0 && text.indexOf("\\[") < 0) return false;
        return MATH_PAT.matcher(text).find();
    }

    private static String hex(int color) {
        return String.format("#%06X", color & 0xFFFFFF);
    }

    static View create(Context c, String text, Runnable onLongPress) {
        WebView wv = new WebView(c);
        wv.setBackgroundColor(Color.TRANSPARENT);
        wv.setVerticalScrollBarEnabled(false);
        wv.setHorizontalScrollBarEnabled(false);
        WebSettings s = wv.getSettings();
        s.setJavaScriptEnabled(true);
        s.setAllowFileAccess(true);
        s.setDomStorageEnabled(false);
        s.setLoadWithOverviewMode(false);
        s.setUseWideViewPort(false);
        wv.setWebViewClient(new android.webkit.WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, android.webkit.WebResourceRequest request) {
                if (!request.isForMainFrame() || !request.hasGesture()) return true;
                String url = request.getUrl().toString();
                if (PreviewAddress.explicit(url) == null) return true;
                new Ui.LinkSpan(url, null).onClick(view);
                return true;
            }
        });
        if (onLongPress != null) {
            wv.setOnLongClickListener(v -> {
                onLongPress.run();
                return true;
            });
        }
        String textColor = hex(Ui.TEXT);
        String mutedColor = hex(Ui.MUTED);
        String accentColor = hex(Ui.ACCENT);
        String codeBg = hex(Ui.CARD2);
        String jsonText = JSONObject.quote(text);

        String html = "<!doctype html><html><head><meta charset='utf-8'>"
                + "<meta name='viewport' content='width=device-width,initial-scale=1,maximum-scale=1'>"
                + "<link rel='stylesheet' href='katex.min.css'>"
                + "<script src='katex.min.js'></script>"
                + "<script src='auto-render.min.js'></script>"
                + "<style>"
                + "html,body{margin:0;padding:2px 4px;background:transparent;color:" + textColor + ";"
                + "font-family:sans-serif;font-size:15px;line-height:1.45;word-wrap:break-word;}"
                + "p{margin:0 0 8px 0;}p:last-child{margin-bottom:0;}"
                + "h1,h2,h3,h4{margin:10px 0 6px 0;font-size:16px;font-weight:700;}"
                + "ul,ol{margin:4px 0 8px 0;padding-left:20px;}li{margin:2px 0;}"
                + "code{background:" + codeBg + ";padding:1px 5px;border-radius:5px;font-family:monospace;font-size:13px;}"
                + "pre{background:" + codeBg + ";padding:10px;border-radius:10px;overflow-x:auto;margin:6px 0;}"
                + "pre code{background:transparent;padding:0;}"
                + "blockquote{border-left:3px solid " + accentColor + ";margin:6px 0;padding:2px 10px;color:" + mutedColor + ";}"
                + "a{color:" + accentColor + ";text-decoration:none;}"
                + ".katex-display{overflow-x:auto;overflow-y:hidden;padding:4px 0;margin:6px 0;}"
                + ".katex{font-size:1.06em;}"
                + "</style></head><body><div id='c'></div><script>"
                + "const raw=" + jsonText + ";"
                + "const maths=[];"
                + "function stash(m){maths.push(m);return '\\u0002M'+(maths.length-1)+'\\u0003';}"
                + "let src=raw"
                + ".replace(/\\$\\$[\\s\\S]+?\\$\\$/g,stash)"
                + ".replace(/\\\\\\[[\\s\\S]+?\\\\\\]/g,stash)"
                + ".replace(/\\\\\\([\\s\\S]+?\\\\\\)/g,stash)"
                + ".replace(/(^|[^\\\\$])(\\$(?!\\s)(?:[^$\\n\\\\]|\\\\.)+(?<!\\s)\\$)(?!\\d)/g,(_,p,m)=>p+stash(m));"
                + "const codes=[];"
                + "src=src.replace(/```[a-zA-Z0-9_-]*\\n([\\s\\S]*?)```/g,(_,b)=>{codes.push(b);return '\\u0002C'+(codes.length-1)+'\\u0003';});"
                + "function esc(x){return x.replace(/&/g,'&amp;').replace(/</g,'&lt;').replace(/>/g,'&gt;');}"
                + "let out=esc(src)"
                + ".replace(/`([^`\\n]+)`/g,'<code>$1</code>')"
                + ".replace(/\\*\\*([^\\n]+?)\\*\\*/g,'<strong>$1</strong>')"
                + ".replace(/\\[([^\\]]+)\\]\\((https?:\\/\\/[^)]+)\\)/g,'<a href=\"$2\">$1</a>')"
                + ".replace(/^###\\s+(.+)$/gm,'<h3>$1</h3>')"
                + ".replace(/^##\\s+(.+)$/gm,'<h2>$1</h2>')"
                + ".replace(/^#\\s+(.+)$/gm,'<h1>$1</h1>')"
                + ".replace(/^&gt;\\s?(.*)$/gm,'<blockquote>$1</blockquote>')"
                + ".replace(/\\n/g,'<br>');"
                + "out=out.replace(/\\u0002C(\\d+)\\u0003/g,(_,i)=>'<pre><code>'+esc(codes[+i])+'</code></pre>');"
                + "out=out.replace(/\\u0002M(\\d+)\\u0003/g,(_,i)=>esc(maths[+i]));"
                + "const el=document.getElementById('c');el.innerHTML=out;"
                + "if(window.renderMathInElement){renderMathInElement(el,{delimiters:["
                + "{left:'$$',right:'$$',display:true},"
                + "{left:'\\\\[',right:'\\\\]',display:true},"
                + "{left:'\\\\(',right:'\\\\)',display:false},"
                + "{left:'$',right:'$',display:false}"
                + "],throwOnError:false});}"
                + "</script></body></html>";

        wv.setLayoutParams(new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        wv.loadDataWithBaseURL("file:///android_asset/katex/", html, "text/html", "UTF-8", null);
        return wv;
    }
}
