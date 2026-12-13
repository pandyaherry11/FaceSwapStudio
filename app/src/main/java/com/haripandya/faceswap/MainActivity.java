package com.haripandya.faceswap;

import android.app.Activity;
import android.app.DownloadManager;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.view.Gravity;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

public class MainActivity extends Activity {

    private static final String LIVE_JSON_URL =
            "https://pandyaherry11.github.io/haripandya/assets/faceswap-live.json";
    private static final String SITE_PAGE_URL =
            "https://pandyaherry11.github.io/haripandya/faceswap.html";
    private static final String PREFS = "faceswap_prefs";
    private static final String KEY_LAST_URL = "last_live_url";
    private static final int FILE_REQUEST = 1001;

    private WebView webView;
    private ProgressBar progressBar;
    private ValueCallback<Uri[]> fileCallback;
    private boolean errorPageShowing = false;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());

    private class JsBridge {
        @JavascriptInterface
        public void retry() {
            mainHandler.post(() -> loadStart());
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        webView = new WebView(this);
        webView.setBackgroundColor(0xFF0A0A0D);
        webView.addJavascriptInterface(new JsBridge(), "FaceSwapApp");

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setVisibility(View.VISIBLE);

        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setDatabaseEnabled(true);
        settings.setLoadWithOverviewMode(true);
        settings.setUseWideViewPort(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_DEFAULT);

        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return false;
            }

            @Override
            public void onPageStarted(WebView view, String url, android.graphics.Bitmap favicon) {
                errorPageShowing = false;
            }

            @Override
            public void onReceivedError(
                    WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) {
                    showErrorPage();
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setProgress(newProgress);
                progressBar.setVisibility(newProgress >= 100 ? View.GONE : View.VISIBLE);
            }

            @Override
            public boolean onShowFileChooser(
                    WebView view,
                    ValueCallback<Uri[]> callback,
                    FileChooserParams params) {
                if (fileCallback != null) {
                    fileCallback.onReceiveValue(null);
                }
                fileCallback = callback;
                try {
                    Intent intent = params.createIntent();
                    startActivityForResult(intent, FILE_REQUEST);
                    return true;
                } catch (ActivityNotFoundException e) {
                    fileCallback = null;
                    Toast.makeText(MainActivity.this,
                            "No file picker available on this phone.", Toast.LENGTH_LONG).show();
                    return false;
                }
            }

            @Override
            public boolean onCreateWindow(
                    WebView view, boolean isDialog, boolean isUserGesture, Message resultMsg) {
                WebView.WebViewTransport transport =
                        (WebView.WebViewTransport) resultMsg.obj;
                transport.setWebView(webView);
                resultMsg.sendToTarget();
                return true;
            }
        });

        webView.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(
                    String url,
                    String userAgent,
                    String contentDisposition,
                    String mimeType,
                    long contentLength) {
                DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                String fileName = android.webkit.URLUtil.guessFileName(url, contentDisposition, mimeType);
                request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                request.setTitle(fileName);
                DownloadManager manager =
                        (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (manager != null) {
                    manager.enqueue(request);
                    Toast.makeText(MainActivity.this, "Download started: " + fileName,
                            Toast.LENGTH_LONG).show();
                }
            }
        });

        FrameLayout layout = new FrameLayout(this);
        layout.addView(webView);
        FrameLayout.LayoutParams params =
                new FrameLayout.LayoutParams(
                        FrameLayout.LayoutParams.MATCH_PARENT,
                        (int) (3 * getResources().getDisplayMetrics().density));
        params.gravity = Gravity.TOP;
        layout.addView(progressBar, params);

        setContentView(layout);
        loadStart();
    }

    /** Resolve the current live tunnel URL, then open the app directly. */
    private void loadStart() {
        errorPageShowing = false;
        progressBar.setProgress(10);
        progressBar.setVisibility(View.VISIBLE);
        new Thread(() -> {
            String url = fetchLiveUrl();
            String target;
            if (url != null && !url.isEmpty()) {
                getSharedPreferences(PREFS, MODE_PRIVATE)
                        .edit().putString(KEY_LAST_URL, url).apply();
                target = url;
            } else {
                target = getSharedPreferences(PREFS, MODE_PRIVATE)
                        .getString(KEY_LAST_URL, null);
                if (target == null || target.isEmpty()) {
                    target = SITE_PAGE_URL;
                }
            }
            final String finalTarget = target;
            mainHandler.post(() -> webView.loadUrl(finalTarget));
        }).start();
    }

    private String fetchLiveUrl() {
        HttpURLConnection connection = null;
        try {
            URL endpoint = new URL(LIVE_JSON_URL);
            connection = (HttpURLConnection) endpoint.openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(8000);
            connection.setRequestProperty("Cache-Control", "no-store");
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                return null;
            }
            StringBuilder body = new StringBuilder();
            try (BufferedReader reader = new BufferedReader(
                    new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) {
                    body.append(line);
                }
            }
            JSONObject json = new JSONObject(body.toString());
            String url = json.optString("url", "");
            return url.startsWith("https://") ? url : null;
        } catch (Exception e) {
            return null;
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private void showErrorPage() {
        if (errorPageShowing) {
            return;
        }
        errorPageShowing = true;
        progressBar.setVisibility(View.GONE);
        String html =
                "<!doctype html><html><head><meta charset='utf-8'>"
                        + "<meta name='viewport' content='width=device-width, initial-scale=1'>"
                        + "<style>"
                        + "body{margin:0;min-height:100vh;display:grid;place-items:center;"
                        + "background:#0a0a0d;color:#ece8e1;font-family:system-ui,sans-serif;"
                        + "text-align:center;padding:24px}"
                        + "h1{font-size:1.3rem;margin:0 0 10px}"
                        + "p{color:#9a958c;line-height:1.6;margin:0 0 18px}"
                        + "button{padding:12px 24px;border:0;border-radius:999px;"
                        + "background:#ff9c5a;color:#14100c;font-weight:700;font-size:1rem}"
                        + "</style></head><body><div>"
                        + "<h1>FaceSwap Studio</h1>"
                        + "<p>App abhi nahi khul raha. Mac on aur online hona chahiye.<br>"
                        + "Mac chalu karke Retry dabao.</p>"
                        + "<button onclick='FaceSwapApp.retry()'>Retry</button>"
                        + "</div></body></html>";
        webView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == FILE_REQUEST) {
            Uri[] results = null;
            if (fileCallback != null) {
                results = WebChromeClient.FileChooserParams.parseResult(resultCode, data);
            }
            if (fileCallback != null) {
                fileCallback.onReceiveValue(results);
                fileCallback = null;
            }
        }
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
        }
        super.onDestroy();
    }
}
