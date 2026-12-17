package ua.flr.svitlo;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.NotificationManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import org.json.JSONObject;

import java.io.ByteArrayInputStream;
import java.io.IOException;

public class MainActivity extends Activity {
    private static final String HOST = "appassets.androidplatform.net";
    private WebView web;

    @SuppressLint("SetJavaScriptEnabled")
    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        web = new WebView(this);
        web.setBackgroundColor(0xff12110e);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true);
        web.getSettings().setAllowFileAccess(false);
        web.setWebViewClient(new WebViewClient() {
            @Override public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                if (!HOST.equals(r.getUrl().getHost())) return null;
                try {
                    if ("/index.html".equals(r.getUrl().getPath()))
                        return new WebResourceResponse("text/html", "utf-8", getAssets().open("index.html"));
                } catch (IOException ignored) { }
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found", null, new ByteArrayInputStream(new byte[0]));
            }
            @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                if (HOST.equals(r.getUrl().getHost())) return false;
                open(new Intent(Intent.ACTION_VIEW, r.getUrl()));
                return true;
            }
        });
        web.addJavascriptInterface(new Bridge(), "SvitloApp");
        setContentView(web);
        web.loadUrl("https://" + HOST + "/index.html");
    }

    @Override protected void onResume() {
        super.onResume();
        work();
        web.evaluateJavascript("window.appStatus&&appStatus()", null);
    }

    @Override public void onRequestPermissionsResult(int q, String[] p, int[] r) {
        web.evaluateJavascript("window.appStatus&&appStatus()", null);
    }

    @Override protected void onDestroy() { web.destroy(); super.onDestroy(); }

    private void work() {
        Context c = getApplicationContext();
        new Thread(() -> {
            Engine.run(c, true);
            runOnUiThread(() -> { if (!isDestroyed()) web.evaluateJavascript("window.appStatus&&appStatus()", null); });
        }).start();
    }

    private void open(Intent i) {
        try { startActivity(i); } catch (Exception ignored) { }
    }

    /** Те, що може викликати сторінка. Інші сайти в цьому вікні не відкриваються. */
    private final class Bridge {
        @JavascriptInterface public String get() {
            try {
                Context c = MainActivity.this;
                Core.Cfg g = Engine.cfg(c);
                return new JSONObject().put("settings", Engine.settings(c))
                        .put("notif", getSystemService(NotificationManager.class).areNotificationsEnabled())
                        .put("battery", getSystemService(PowerManager.class).isIgnoringBatteryOptimizations(getPackageName()))
                        .put("exact", Engine.exact(c))
                        .put("next", g.group.isEmpty() ? 0 : Engine.prefs(c).getLong("next", 0))
                        .put("version", getPackageManager().getPackageInfo(getPackageName(), 0).versionName).toString();
            } catch (Exception e) { return "{}"; }
        }

        @JavascriptInterface public void set(String json) {
            try { Engine.prefs(MainActivity.this).edit().putString("settings", new JSONObject(json).toString()).commit(); }
            catch (Exception e) { return; }
            work();
        }

        @JavascriptInterface public String alerts() { return Engine.prefs(MainActivity.this).getString("alerts", "{}"); }

        @JavascriptInterface public String log() { return Engine.prefs(MainActivity.this).getString("log", "[]"); }

        @JavascriptInterface public String days() { return Engine.prefs(MainActivity.this).getString("chan", "{}"); }

        @JavascriptInterface public void test() { Engine.test(getApplicationContext()); }

        @JavascriptInterface public void notif() {
            runOnUiThread(() -> {
                boolean ask = Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                        && (!Engine.prefs(MainActivity.this).getBoolean("asked", false)
                            || shouldShowRequestPermissionRationale(Manifest.permission.POST_NOTIFICATIONS));
                if (ask) {
                    Engine.prefs(MainActivity.this).edit().putBoolean("asked", true).apply();
                    requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 1);
                } else open(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
            });
        }

        @JavascriptInterface public void battery() {
            runOnUiThread(() -> open(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:" + getPackageName()))));
        }
    }
}
