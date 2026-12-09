package online.partners.app;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.content.ContentValues;
import android.net.Uri;
import android.provider.MediaStore;
import android.util.Base64;
import android.webkit.PermissionRequest;
import android.widget.Toast;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStream;
import android.os.Build;
import android.os.CancellationSignal;
import androidx.credentials.Credential;
import androidx.credentials.CredentialManager;
import androidx.credentials.CredentialManagerCallback;
import androidx.credentials.CustomCredential;
import androidx.credentials.GetCredentialRequest;
import androidx.credentials.GetCredentialResponse;
import androidx.credentials.exceptions.GetCredentialException;
import com.google.android.libraries.identity.googleid.GetSignInWithGoogleOption;
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential;
import org.json.JSONObject;
import android.os.Bundle;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.webkit.CookieManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;

/**
 * A very light shell around one web page (BuildConfig.START_URL):
 * - FLAG_SECURE blocks screenshots, screen recording and the recent-apps thumbnail;
 * - the page can raise notifications and haptics through the "PartnersNative" bridge;
 * - while a game is on, a small foreground service keeps the process (and the page's polling) alive.
 */
public class MainActivity extends Activity {
    private static final String OFFLINE_URL = "file:///android_asset/offline.html";
    private static final String PREFS = "partners";
    private static final int NOTIFICATION_REQUEST = 7;
    private static final int MICROPHONE_REQUEST = 8;

    /** True while the app is on screen; alerts are skipped then because the page already shows everything. */
    static volatile boolean foreground;

    private WebView web;
    private String siteHost;
    private String lastGoodUrl;
    private boolean gameActive;
    private boolean voiceActive;
    private Updater updater;
    private long lastUpdateCheck;
    private PermissionRequest pendingPermission;

    @Override
    protected void onCreate(Bundle state) {
        // Must be set before any content is shown.
        getWindow().setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE);
        super.onCreate(state);
        if (Build.VERSION.SDK_INT >= 33) setRecentsScreenshotEnabled(false);

        siteHost = getSharedPreferences(PREFS, MODE_PRIVATE).getString("siteHost", null);
        Notifier.ensureChannels(this);
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[] {Manifest.permission.POST_NOTIFICATIONS}, NOTIFICATION_REQUEST);
        }

        FrameLayout root = new FrameLayout(this);
        root.setBackgroundColor(Color.parseColor("#06245C"));
        web = new WebView(this);
        root.addView(web, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        setContentView(root);
        // Targeting Android 15 draws edge to edge, so keep the page clear of the status bar, notch and gesture bar.
        root.setOnApplyWindowInsetsListener((view, insets) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom));
            } else {
                view.setPadding(insets.getSystemWindowInsetLeft(), insets.getSystemWindowInsetTop(),
                        insets.getSystemWindowInsetRight(), insets.getSystemWindowInsetBottom());
            }
            return insets;
        });
        configureWebView();
        updater = new Updater(this);
        updater.showWhatsNew();

        Uri incoming = getIntent() != null ? getIntent().getData() : null;
        web.loadUrl(incoming != null && isInternal(incoming.getHost()) ? incoming.toString() : BuildConfig.START_URL);
    }

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setTextZoom(100);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        // The site reads PartnersBuild to lock out app versions that are too old.
        s.setUserAgentString(s.getUserAgentString() + " PartnersApp/" + BuildConfig.VERSION_NAME + " PartnersBuild/" + BuildConfig.VERSION_CODE);
        web.setBackgroundColor(Color.parseColor("#06245C"));
        web.setOverScrollMode(View.OVER_SCROLL_NEVER);
        web.setLongClickable(false);
        web.setOnLongClickListener(v -> true);
        WebView.setWebContentsDebuggingEnabled(false);

        CookieManager cookies = CookieManager.getInstance();
        cookies.setAcceptCookie(true);
        cookies.setAcceptThirdPartyCookies(web, false);

        web.addJavascriptInterface(new Bridge(), "PartnersNative");
        web.setWebChromeClient(new WebChromeClient() {
            // Voice chat asks the page for the microphone; allow it only for the game's own host, after the Android prompt.
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                boolean ours = isInternal(request.getOrigin().getHost());
                boolean wantsMic = false;
                for (String resource : request.getResources()) if (PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)) wantsMic = true;
                if (!ours || !wantsMic) {
                    request.deny();
                    return;
                }
                if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    request.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                } else {
                    pendingPermission = request;
                    requestPermissions(new String[] {Manifest.permission.RECORD_AUDIO}, MICROPHONE_REQUEST);
                }
            }
        });
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri.getScheme();
                if ("file".equals(scheme) || "about".equals(scheme)) return false;
                String host = uri.getHost();
                // The short link redirects to the real site: remember that host as the app's own.
                if (siteHost == null && request.isForMainFrame() && "https".equals(scheme) && host != null && !host.equals("tinyurl.com")) {
                    rememberSite(host);
                    return false;
                }
                if ("https".equals(scheme) && isInternal(host)) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, uri));
                } catch (RuntimeException ignored) {
                    // No app can open it; stay where we are.
                }
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && url.startsWith("https://")) {
                    lastGoodUrl = url;
                    Uri uri = Uri.parse(url);
                    if (siteHost == null && uri.getHost() != null && !"tinyurl.com".equals(uri.getHost())) rememberSite(uri.getHost());
                }
                CookieManager.getInstance().flush();
                checkForUpdate();
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) view.loadUrl(OFFLINE_URL);
            }
        });
    }

    private void rememberSite(String host) {
        siteHost = host;
        getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString("siteHost", host).apply();
    }

    private boolean isInternal(String host) {
        return host != null && (host.equals("tinyurl.com") || host.equals(siteHost));
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == MICROPHONE_REQUEST && pendingPermission != null) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                pendingPermission.grant(new String[] {PermissionRequest.RESOURCE_AUDIO_CAPTURE});
            } else {
                pendingPermission.deny();
            }
            pendingPermission = null;
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        Uri uri = intent.getData();
        if (uri != null && isInternal(uri.getHost())) web.loadUrl(uri.toString());
    }

    /** Every time the app is opened (or comes back after a while) it looks for a newer version, quietly. */
    private void checkForUpdate() {
        if (siteHost == null || System.currentTimeMillis() - lastUpdateCheck < 10 * 60 * 1000) return;
        lastUpdateCheck = System.currentTimeMillis();
        updater.check(siteHost);
    }

    @Override
    protected void onResume() {
        super.onResume();
        checkForUpdate();
        foreground = true;
        web.onResume();
        web.resumeTimers();
        Notifier.clearAlerts(this);
    }

    @Override
    protected void onPause() {
        foreground = false;
        CookieManager.getInstance().flush();
        // With a game on, keep the page running so it can see your turn arrive; otherwise save battery.
        if (!gameActive) {
            web.onPause();
            web.pauseTimers();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        updater.close();
        if (gameActive) KeepAliveService.stop(this);
        web.destroy();
        super.onDestroy();
    }

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    private void setGameActive(boolean active) {
        if (active == gameActive) return;
        gameActive = active;
        refreshService();
    }

    private void setVoiceActive(boolean active) {
        if (active == voiceActive) return;
        voiceActive = active;
        if (gameActive) refreshService();
    }

    /** One quiet notification keeps the game (and, during voice chat, the microphone) alive in the background. */
    private void refreshService() {
        if (gameActive) KeepAliveService.start(this, voiceActive);
        else KeepAliveService.stop(this);
    }

    /** Puts a picture in the phone's gallery (Pictures/Partners). */
    private boolean savePicture(String name, String base64) {
        try {
            byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues values = new ContentValues();
                values.put(MediaStore.Images.Media.DISPLAY_NAME, safe);
                values.put(MediaStore.Images.Media.MIME_TYPE, "image/png");
                values.put(MediaStore.Images.Media.RELATIVE_PATH, "Pictures/Partners");
                values.put(MediaStore.Images.Media.IS_PENDING, 1);
                Uri uri = getContentResolver().insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
                if (uri == null) return false;
                try (OutputStream out = getContentResolver().openOutputStream(uri)) {
                    out.write(bytes);
                }
                values.clear();
                values.put(MediaStore.Images.Media.IS_PENDING, 0);
                getContentResolver().update(uri, values, null, null);
            } else {
                File dir = getExternalFilesDir(android.os.Environment.DIRECTORY_PICTURES);
                try (OutputStream out = new FileOutputStream(new File(dir, safe))) {
                    out.write(bytes);
                }
            }
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    /** Google sign-in: Credential Manager shows Google's own sheet, then the ID token goes to the page (window.partnersGoogleToken). */
    private void startGoogleSignIn(String webClientId) {
        try {
            GetCredentialRequest request = new GetCredentialRequest.Builder()
                    .addCredentialOption(new GetSignInWithGoogleOption.Builder(webClientId).build())
                    .build();
            CredentialManager.create(this).getCredentialAsync(this, request, new CancellationSignal(), this::runOnUiThread,
                    new CredentialManagerCallback<GetCredentialResponse, GetCredentialException>() {
                        @Override
                        public void onResult(GetCredentialResponse result) {
                            Credential credential = result.getCredential();
                            try {
                                if (credential instanceof CustomCredential
                                        && GoogleIdTokenCredential.TYPE_GOOGLE_ID_TOKEN_CREDENTIAL.equals(credential.getType())) {
                                    deliverGoogleToken(GoogleIdTokenCredential.createFrom(credential.getData()).getIdToken(), null);
                                } else {
                                    deliverGoogleToken(null, "Google sign-in gave an unexpected answer. Try again.");
                                }
                            } catch (Exception e) {
                                deliverGoogleToken(null, "Google sign-in failed. Try again.");
                            }
                        }

                        @Override
                        public void onError(GetCredentialException e) {
                            // Includes the person closing Google's sheet.
                            deliverGoogleToken(null, "Google sign-in was cancelled or failed.");
                        }
                    });
        } catch (Exception e) {
            deliverGoogleToken(null, "Google sign-in is not available on this phone.");
        }
    }

    private void deliverGoogleToken(String token, String error) {
        String script = "window.partnersGoogleToken(" + (token == null ? "null" : JSONObject.quote(token)) + ","
                + (error == null ? "null" : JSONObject.quote(error)) + ")";
        runOnUiThread(() -> web.evaluateJavascript(script, null));
    }

    private void vibrate(String pattern) {
        try {
            String[] parts = pattern.split(",");
            long[] timings = new long[parts.length + 1]; // waveforms start with a pause, the page's patterns do not
            for (int i = 0; i < parts.length; i++) timings[i + 1] = Math.max(0, Math.min(1000, Long.parseLong(parts[i].trim())));
            Vibrator vibrator;
            if (Build.VERSION.SDK_INT >= 31) {
                vibrator = ((VibratorManager) getSystemService(Context.VIBRATOR_MANAGER_SERVICE)).getDefaultVibrator();
            } else {
                vibrator = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (vibrator != null && vibrator.hasVibrator()) vibrator.vibrate(VibrationEffect.createWaveform(timings, -1));
        } catch (RuntimeException ignored) {
            // Haptics are a nicety.
        }
    }

    /** What the page can call. Only pages on the site's own host are ever loaded in this WebView. */
    private final class Bridge {
        @JavascriptInterface
        public boolean isNative() {
            return true;
        }

        @JavascriptInterface
        public void notify(String title, String body, String tag) {
            Notifier.alert(MainActivity.this, title, body, tag);
        }

        @JavascriptInterface
        public void vibrate(String pattern) {
            MainActivity.this.vibrate(pattern);
        }

        @JavascriptInterface
        public void setActive(boolean active) {
            runOnUiThread(() -> setGameActive(active));
        }

        @JavascriptInterface
        public void setVoice(boolean active) {
            runOnUiThread(() -> setVoiceActive(active));
        }

        @JavascriptInterface
        public boolean saveImage(String name, String base64) {
            boolean saved = savePicture(name, base64);
            if (!saved) runOnUiThread(() -> Toast.makeText(MainActivity.this, "Could not save the picture.", Toast.LENGTH_SHORT).show());
            return saved;
        }

        @JavascriptInterface
        public void googleSignIn(String webClientId) {
            // Only the site's own page is ever loaded here, and the id is the public web client id the server checks tokens against.
            runOnUiThread(() -> startGoogleSignIn(webClientId));
        }

        @JavascriptInterface
        public void retry() {
            runOnUiThread(() -> web.loadUrl(lastGoodUrl != null ? lastGoodUrl : BuildConfig.START_URL));
        }
    }
}
