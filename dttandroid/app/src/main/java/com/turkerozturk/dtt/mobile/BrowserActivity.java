package com.turkerozturk.dtt.mobile;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.widget.LinearLayout;
import android.widget.ProgressBar;

import java.io.ByteArrayInputStream;

/** A separate web login. No API token, JavaScript interface, certificate override or local file access. */
public final class BrowserActivity extends Screen {
    private WebView web;
    private ValueCallback<Uri[]> upload;
    private String origin;

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        String id = Journal.active(vault);
        if (id.isEmpty()) { finish(); return; }
        var server = new Journal(vault, id).config();
        origin = Endpoint.normalize(server.optString("url"), server.optBoolean("http"));
        var link = new GoalLink(getIntent().getStringExtra("goalDay"),
                getIntent().getBooleanExtra("periodGoals", false));
        String initial = origin + link.path;
        LinearLayout bar = row();
        grow(bar, button(getString(R.string.web_back), DEEP, PAPER, this::finish));
        grow(bar, button(getString(R.string.tab_today), DEEP, PAPER, () -> web.loadUrl(origin + "/entry-filter/upcoming")));
        grow(bar, button(getString(R.string.refresh), DEEP, PAPER, () -> web.reload()));
        root.addView(bar);
        root.addView(text("   " + origin, 13, origin.startsWith("https:") ? PAPER : AMBER, true));
        ProgressBar progress = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        root.addView(progress, -1, dp(4));
        web = new WebView(this);
        web.setContentDescription(getString(R.string.web_title));
        grow(root, web);
        WebSettings settings = web.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);
        settings.setBuiltInZoomControls(true);
        settings.setDisplayZoomControls(false);
        WebView.setWebContentsDebuggingEnabled(false);
        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptThirdPartyCookies(web, false);
        web.setWebViewClient(new WebViewClient() {
            @Override public void onPageFinished(WebView view, String url) {
                if (url != null && Endpoint.sameOrigin(origin, url)
                        && link.resumeAfterLogin(Uri.parse(url).getPath())) view.loadUrl(initial);
            }
            @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                if (Endpoint.sameOrigin(origin, request.getUrl().toString())) return false;
                toast(getString(R.string.web_outside));
                return true;
            }
            @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
                String url = request.getUrl().toString();
                if (Endpoint.sameOrigin(origin, url) || url.startsWith("data:") || url.startsWith("blob:")) return null;
                return new WebResourceResponse("text/plain", "UTF-8", new ByteArrayInputStream(new byte[0]));
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onProgressChanged(WebView view, int value) { progress.setProgress(value); }
            @Override public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> next, FileChooserParams params) {
                if (upload != null) upload.onReceiveValue(null);
                upload = next;
                Intent open = new Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*").addCategory(Intent.CATEGORY_OPENABLE);
                open.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, params.getMode() == FileChooserParams.MODE_OPEN_MULTIPLE);
                startActivityForResult(open, 31);
                return true;
            }
        });
        // Cookie hosts do not distinguish TCP ports. Clear the previous login before switching profiles.
        String key = id + "|" + origin;
        if (!key.equals(vault.get("browser").optString("last"))) {
            web.clearCache(true);
            WebStorage.getInstance().deleteAllData();
            cookies.removeAllCookies(ignored -> {
                if (isFinishing() || isDestroyed()) return;
                vault.put("browser", Json.obj("last", key));
                web.loadUrl(initial);
            });
        } else web.loadUrl(initial);
    }

    @Override protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != 31 || upload == null) return;
        Uri[] selected = null;
        if (result == RESULT_OK && data != null) {
            if (data.getClipData() != null) {
                selected = new Uri[data.getClipData().getItemCount()];
                for (int i = 0; i < selected.length; i++) selected[i] = data.getClipData().getItemAt(i).getUri();
            } else if (data.getData() != null) selected = new Uri[]{data.getData()};
        }
        if (selected != null) for (Uri uri : selected) {
            if (uri == null || !"content".equals(uri.getScheme())) { selected = null; break; }
        }
        upload.onReceiveValue(selected);
        upload = null;
    }

    @Override public void onBackPressed() {
        if (web != null && web.canGoBack()) web.goBack();
        else finish();
    }

    @Override protected void onDestroy() {
        if (upload != null) upload.onReceiveValue(null);
        if (web != null) { root.removeView(web); web.destroy(); }
        super.onDestroy();
    }
}
