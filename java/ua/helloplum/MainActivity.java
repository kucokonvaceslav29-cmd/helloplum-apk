package ua.helloplum;

import android.Manifest;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.ComponentName;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Color;
import android.graphics.Insets;
import android.media.Ringtone;
import android.media.RingtoneManager;
import android.net.Uri;
import android.os.Bundle;
import android.provider.Settings;
import android.service.notification.NotificationListenerService;
import android.view.Gravity;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.FrameLayout;
import java.io.ByteArrayInputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.function.Consumer;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

public final class MainActivity extends Activity {
    private static final String HOST = "plum.local", HOME = "https://plum.local/index.html";
    private static final String[] PERMISSIONS = {Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
    private static final int PICK_SOUND = 2;
    private final Consumer<String> screen = this::emit;
    private Catalog catalog;
    private Hub hub;
    private WebView web;
    private FrameLayout frame;
    private View top;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        catalog = new Catalog(getApplicationContext());
        hub = Hub.get(this);
        hub.attach(screen);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.getSettings().setAllowContentAccess(false);
        web.addJavascriptInterface(new Bridge(), "PlumNative");
        web.setWebViewClient(new Client());
        frame = new FrameLayout(this);
        FrameLayout body = new FrameLayout(this);
        body.addView(web);
        frame.addView(body);
        top = new View(this);
        frame.addView(top, new FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, 0, Gravity.TOP));
        frame.setOnApplyWindowInsetsListener((v, all) -> {
            Insets i = all.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout() | WindowInsets.Type.ime());
            body.setPadding(i.left, i.top, i.right, i.bottom);
            top.getLayoutParams().height = i.top;
            top.requestLayout();
            return WindowInsets.CONSUMED;
        });
        setContentView(frame);
        web.loadUrl(HOME);
    }

    @Override
    protected void onStart() {
        super.onStart();
        hub.visible(true);
        emit("WAKE");
    }
    @Override
    protected void onStop() {
        hub.visible(false);
        super.onStop();
    }
    @Override
    protected void onActivityResult(int code, int result, Intent data) {
        super.onActivityResult(code, result, data);
        if (code != PICK_SOUND || result != RESULT_OK || data == null) return;
        Uri u = data.getParcelableExtra(RingtoneManager.EXTRA_RINGTONE_PICKED_URI, Uri.class);
        hub.prefs.soundUri(u == null || RingtoneManager.isDefault(u) ? "" : u.toString());
        emit("SOUND " + soundName());
    }
    private String soundName() {
        String s = hub.prefs.soundUri();
        if (s.isEmpty()) return "Звук сповіщень телефона";
        Ringtone r = RingtoneManager.getRingtone(this, Uri.parse(s));
        return r == null ? "Звук сповіщень телефона" : r.getTitle(this);
    }
    @Override
    protected void onResume() {
        super.onResume();
        if (access() && !hub.listening()) {
            NotificationListenerService.requestRebind(listener());
            web.postDelayed(this::restartListener, 4000);
        }
        emit("ACCESS " + access());
    }
    @Override
    protected void onDestroy() {
        hub.detach(screen);
        web.destroy();
        super.onDestroy();
    }
    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
        emit("NIGHT " + c.isNightModeActive());
    }

    private void emit(String line) {
        if (!isDestroyed()) web.evaluateJavascript("window.plumEvent&&plumEvent(" + JSONObject.quote(line) + ")", null);
    }
    /** Деякі прошивки не запускають служби після надання доступу чи оновлення; перемикання компонента змушує систему під'єднати її. */
    private void restartListener() {
        if (isDestroyed() || !access() || hub.listening()) return;
        PackageManager pm = getPackageManager();
        pm.setComponentEnabledSetting(listener(), PackageManager.COMPONENT_ENABLED_STATE_DISABLED, PackageManager.DONT_KILL_APP);
        pm.setComponentEnabledSetting(listener(), PackageManager.COMPONENT_ENABLED_STATE_ENABLED, PackageManager.DONT_KILL_APP);
    }
    private ComponentName listener() { return new ComponentName(this, NotifyService.class); }
    private boolean access() { return getSystemService(NotificationManager.class).isNotificationListenerAccessGranted(listener()); }
    private boolean permitted() {
        for (String p : PERMISSIONS) if (checkSelfPermission(p) != PackageManager.PERMISSION_GRANTED) return false;
        return true;
    }

    @Override
    public void onRequestPermissionsResult(int code, String[] names, int[] results) {
        if (permitted()) hub.open(); else emit("FAIL perm");
    }

    private final class Bridge {
        @JavascriptInterface public void open() {
            runOnUiThread(() -> { if (permitted()) hub.open(); else requestPermissions(PERMISSIONS, 1); });
        }
        @JavascriptInterface public void close() { runOnUiThread(hub::close); }
        @JavascriptInterface public boolean write(String line) { return line != null && hub.write(line); }
        @JavascriptInterface public boolean permitted() { return MainActivity.this.permitted(); }
        @JavascriptInterface public boolean ready() { return hub.ready(); }
        @JavascriptInterface public boolean night() { return getResources().getConfiguration().isNightModeActive(); }

        @JavascriptInterface public String prefs() { return hub.prefs.json(); }
        @JavascriptInterface public boolean savePrefs(String json) {
            try { hub.prefs.save(json); } catch (JSONException e) { return false; }
            runOnUiThread(hub::refresh);
            return true;
        }
        @JavascriptInterface public String messengers() throws JSONException {
            JSONArray out = new JSONArray();
            for (Map.Entry<String, Messengers.App> e : Messengers.ALL.entrySet()) {
                try { getPackageManager().getPackageInfo(e.getKey(), 0); } catch (PackageManager.NameNotFoundException x) { continue; }
                out.put(new JSONObject().put("id", e.getKey()).put("name", e.getValue().name()));
            }
            return out.toString();
        }
        @JavascriptInterface public boolean access() { return MainActivity.this.access(); }
        @JavascriptInterface public String soundName() { return MainActivity.this.soundName(); }
        @JavascriptInterface public void pickSound() {
            String s = hub.prefs.soundUri();
            Uri base = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
            runOnUiThread(() -> startActivityForResult(new Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_NOTIFICATION)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_DEFAULT_URI, base)
                .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, s.isEmpty() ? base : Uri.parse(s)), PICK_SOUND));
        }
        @JavascriptInterface public void sync() {
            runOnUiThread(() -> { emit("LISTEN " + hub.listening()); emit("JOURNAL " + hub.journal()); });
        }
        @JavascriptInterface public void askAccess() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_NOTIFICATION_LISTENER_DETAIL_SETTINGS)
                .putExtra(Settings.EXTRA_NOTIFICATION_LISTENER_COMPONENT_NAME, listener().flattenToString())));
        }
        @JavascriptInterface public void appInfo() {
            runOnUiThread(() -> startActivity(new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", getPackageName(), null))));
        }
        @JavascriptInterface public void test() { runOnUiThread(() -> emit("TEST " + hub.test())); }

        /** Кольори смуг угорі й унизу екрана — під тему сторінки. */
        @JavascriptInterface public void look(String head, String page, boolean light, boolean awake) {
            int h = Color.parseColor(head), p = Color.parseColor(page);
            runOnUiThread(() -> {
                top.setBackgroundColor(h);
                frame.setBackgroundColor(p);
                int nav = WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                getWindow().getInsetsController().setSystemBarsAppearance(light ? nav : 0, nav | WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS);
                if (awake) getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
                else getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            });
        }
    }

    private final class Client extends WebViewClient {
        @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) { return !HOST.equals(r.getUrl().getHost()); }
        @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
            String path = r.getUrl().getPath();
            if (!HOST.equals(r.getUrl().getHost()) || path == null) return reply(403, "text/plain", new byte[0]);
            try {
                if (path.matches("/faces/[0-9a-f]{16}\\.png")) {
                    byte[] pic = catalog.picture(path.substring(7, 23));
                    return pic == null ? reply(404, "text/plain", new byte[0]) : reply(200, "image/png", pic);
                }
                if (path.equals("/catalog")) return reply(200, "application/json", catalog.list());
                if (path.matches("/catalog/[0-9a-f]{16}\\.d[ie]")) return reply(200, "application/octet-stream", catalog.file(path.substring(9)));
                if (path.matches("/(index\\.html|app\\.js|settings\\.js|protocol\\.js|demo\\.js)")) {
                    try (InputStream in = getAssets().open(path.substring(1))) {
                        return reply(200, path.endsWith(".js") ? "text/javascript" : "text/html", in.readAllBytes());
                    }
                }
                return reply(404, "text/plain", new byte[0]);
            } catch (Exception e) {
                return reply(502, "text/plain", String.valueOf(e.getMessage()).getBytes(StandardCharsets.UTF_8));
            }
        }
        private WebResourceResponse reply(int code, String type, byte[] body) {
            return new WebResourceResponse(type, "utf-8", code, code == 200 ? "OK" : "Error", Map.of("Cache-Control", "no-store"), new ByteArrayInputStream(body));
        }
    }
}
