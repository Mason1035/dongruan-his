package cn.dongruan.his.patient;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Insets;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebMessage;
import android.webkit.WebMessagePort;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

public final class PatientActivity extends Activity {
    private FrameLayout root;
    private WebView web;
    private WebMessagePort channel;
    private boolean secondary;
    private boolean ready;
    private final PatientFiles files = new PatientFiles(this);
    private final Runnable startupTimeout = () -> {
        if (!ready && !isFinishing() && !isDestroyed()) showFailure();
    };

    @Override protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Do not restore a previous patient's form fields or a WebView back stack.
        root = new FrameLayout(this);
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 33) {
            setRecentsScreenshotEnabled(false);
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::back);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setNavigationBarContrastEnforced(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                Insets edge = insets.getInsets(WindowInsets.Type.systemBars()
                    | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
                view.setPadding(edge.left, edge.top, edge.right, edge.bottom);
                return WindowInsets.CONSUMED;
            });
            root.requestApplyInsets();
        }
        appearance(false);
        secondary = getPreferences(MODE_PRIVATE).getBoolean("secondary", false);
        startPage();
    }

    @SuppressWarnings("deprecation")
    private void appearance(boolean dark) {
        Window window = getWindow();
        int color = dark ? Color.rgb(17, 30, 41) : Color.WHITE;
        root.setBackgroundColor(color);
        if (Build.VERSION.SDK_INT >= 30) {
            int light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
            WindowInsetsController controller = window.getInsetsController();
            if (controller != null) controller.setSystemBarsAppearance(dark ? 0 : light, light);
        } else {
            window.getDecorView().setSystemUiVisibility(dark ? 0 :
                View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        }
        if (Build.VERSION.SDK_INT < 35) {
            window.setNavigationBarColor(color);
            window.setStatusBarColor(color);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    @SuppressWarnings("deprecation")
    private void startPage() {
        releasePage();
        appearance(false);
        root.removeAllViews();
        final EndpointPolicy policy = new EndpointPolicy(secondary);
        try {
            WebView.setWebContentsDebuggingEnabled(false);
            final WebView view = new WebView(this);
            web = view;
            view.setSaveEnabled(false);
            view.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO_EXCLUDE_DESCENDANTS);
            WebSettings options = view.getSettings();
            options.setJavaScriptEnabled(true);
            options.setDomStorageEnabled(true);
            options.setAllowFileAccess(false);
            options.setAllowContentAccess(false);
            options.setAllowFileAccessFromFileURLs(false);
            options.setAllowUniversalAccessFromFileURLs(false);
            options.setJavaScriptCanOpenWindowsAutomatically(false);
            options.setSupportMultipleWindows(false);
            options.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
            options.setGeolocationEnabled(false);
            options.setCacheMode(WebSettings.LOAD_NO_CACHE);
            options.setUserAgentString(options.getUserAgentString() + " DongruanPatient/1.0");
            view.setWebViewClient(new PatientWebClient(policy));
            root.addView(view, new FrameLayout.LayoutParams(-1, -1));
            root.postDelayed(startupTimeout, 14000);
            CookieManager cookies = CookieManager.getInstance();
            cookies.setAcceptCookie(true);
            cookies.setAcceptThirdPartyCookies(view, false);
            // No persistent login between cold starts, including a line switch.
            cookies.removeAllCookies(removed -> {
                if (web == view) view.loadUrl(policy.origin + EndpointPolicy.ENTRY + "#/patient");
            });
        } catch (RuntimeException unavailable) {
            showFailure();
        }
    }

    private void showFailure() {
        releasePage();
        root.removeAllViews();
        appearance(false);
        LinearLayout layout = new LinearLayout(this);
        layout.setOrientation(LinearLayout.VERTICAL);
        layout.setGravity(Gravity.CENTER);
        layout.setPadding(48, 32, 48, 32);
        TextView title = new TextView(this);
        title.setText("东软云医院");
        title.setTextSize(23);
        title.setTextColor(Color.rgb(0, 106, 94));
        TextView prompt = new TextView(this);
        prompt.setText("患者页面未能启动，请更新 Android 系统 WebView 后重试。");
        prompt.setGravity(Gravity.CENTER);
        prompt.setTextSize(16);
        prompt.setPadding(0, 40, 0, 40);
        Button retry = new Button(this);
        retry.setText("重新打开");
        retry.setOnClickListener(v -> startPage());
        layout.addView(title);
        layout.addView(prompt);
        layout.addView(retry);
        root.addView(layout, new FrameLayout.LayoutParams(-1, -1));
    }

    private final class PatientWebClient extends WebViewClient {
        private final EndpointPolicy policy;
        PatientWebClient(EndpointPolicy policy) { this.policy = policy; }

        @Override public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
            String target = req.getUrl().toString();
            if (web != view || !req.isForMainFrame()) return true;
            if (req.hasGesture() && target.matches("tel:\\+?[0-9-]{3,21}")) {
                try {
                    startActivity(new Intent(Intent.ACTION_DIAL, Uri.parse(target)));
                } catch (RuntimeException missing) {
                    tip("此设备无法打开拨号应用。");
                }
                return true;
            }
            return policy.classify(target, req.getMethod(), true, null) != EndpointPolicy.Kind.PAGE;
        }

        @Override public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest req) {
            String portal = null;
            for (Map.Entry<String, String> pair : req.getRequestHeaders().entrySet()) {
                if ("X-Portal".equalsIgnoreCase(pair.getKey())) portal = pair.getValue();
            }
            EndpointPolicy.Kind kind = policy.classify(req.getUrl().toString(), req.getMethod(),
                req.isForMainFrame(), portal);
            switch (kind) {
                case PAGE: return asset("index.html");
                case ASSET: return asset(req.getUrl().getEncodedPath().substring(1));
                case SERVICE: return null; // The system HTTPS stack owns cookies, POST bodies and TLS.
                default: return blocked();
            }
        }

        @Override public void onPageStarted(WebView view, String url, android.graphics.Bitmap icon) {
            if (view != web) return;
            ready = false;
            if (channel != null) { channel.close(); channel = null; }
            root.removeCallbacks(startupTimeout);
            root.postDelayed(startupTimeout, 14000);
        }

        @Override public void onPageFinished(WebView view, String url) {
            if (web != view || ready || policy.classify(url, "GET", true, null) != EndpointPolicy.Kind.PAGE) return;
            attachWhenReady(view);
        }

        private void attachWhenReady(WebView view) {
            if (web != view || ready ||
                policy.classify(view.getUrl(), "GET", true, null) != EndpointPolicy.Kind.PAGE) return;
            view.evaluateJavascript("typeof window.patientBack === 'function'", ok -> {
                if (web != view || ready) return;
                if (!"true".equals(ok)) {
                    // Page load can precede Vue's first route on a slow WebView.
                    root.postDelayed(() -> attachWhenReady(view), 150);
                    return;
                }
                ready = true;
                root.removeCallbacks(startupTimeout);
                WebMessagePort[] ports = view.createWebMessageChannel();
                channel = ports[0];
                channel.setWebMessageCallback(new WebMessagePort.WebMessageCallback() {
                    @Override public void onMessage(WebMessagePort sender, WebMessage message) {
                        if (sender == channel && web == view && message.getData() != null)
                            receive(message.getData());
                    }
                });
                view.postWebMessage(new WebMessage("dr-patient-v1", new WebMessagePort[]{ports[1]}),
                    Uri.parse(policy.origin));
            });
        }

        @Override public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            if (web == view) showFailure();
            return true;
        }
    }

    private WebResourceResponse asset(String name) {
        String type;
        if (name.equals("index.html")) type = "text/html";
        else if (name.endsWith(".js")) type = "text/javascript";
        else if (name.endsWith(".css")) type = "text/css";
        else if (name.endsWith(".svg")) type = "image/svg+xml";
        else if (name.endsWith(".jpg")) type = "image/jpeg";
        else if (name.endsWith(".png")) type = "image/png";
        else if (name.endsWith(".woff2")) type = "font/woff2";
        else return blocked();
        try {
            InputStream stream = getAssets().open(name);
            Map<String, String> headers = new HashMap<>();
            headers.put("Cache-Control", "no-store");
            headers.put("X-Content-Type-Options", "nosniff");
            headers.put("Referrer-Policy", "no-referrer");
            return new WebResourceResponse(type, type.startsWith("text/") ? "UTF-8" : null,
                200, "OK", headers, stream);
        } catch (IOException missing) {
            return blocked();
        }
    }

    private static WebResourceResponse blocked() {
        return new WebResourceResponse("text/plain", "UTF-8", 403, "Forbidden", null,
            new ByteArrayInputStream(new byte[0]));
    }

    private void receive(String data) {
        switch (data) {
            case "dark": appearance(true); break;
            case "light": appearance(false); break;
            case "switch":
                secondary = !secondary;
                getPreferences(MODE_PRIVATE).edit().putBoolean("secondary", secondary).apply();
                startPage();
                break;
            default: if (data.startsWith("file:")) files.chooseDestination(data);
        }
    }

    @Override protected void onActivityResult(int request, int result, Intent response) {
        super.onActivityResult(request, result, response);
        files.result(request, result, response);
    }

    private void tip(String text) {
        Toast.makeText(this, text, Toast.LENGTH_SHORT).show();
    }

    private void back() {
        final WebView view = web;
        if (!ready || view == null) { moveTaskToBack(true); return; }
        // The patient page owns nested dialogs and form state. Never restore a prior user's web history.
        view.evaluateJavascript("window.patientBack && window.patientBack()", handled -> {
            if (web == view && !"true".equals(handled)) moveTaskToBack(true);
        });
    }

    @SuppressWarnings("deprecation")
    @Override public void onBackPressed() { back(); }

    @Override protected void onPause() {
        if (web != null) web.onPause();
        super.onPause();
    }

    @Override protected void onResume() {
        super.onResume();
        if (web != null) web.onResume();
    }

    private void releasePage() {
        ready = false;
        root.removeCallbacks(startupTimeout);
        if (channel != null) { channel.close(); channel = null; }
        if (web != null) {
            WebView old = web;
            web = null;
            root.removeView(old);
            old.destroy();
        }
    }

    @Override protected void onDestroy() {
        files.dispose();
        releasePage();
        super.onDestroy();
    }
}
