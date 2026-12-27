package app.quant;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.webkit.*;
import android.widget.Toast;
import java.io.OutputStream;

public class MainActivity extends Activity {
    private ValueCallback<Uri[]> picker;
    private byte[] pending;
    private WebView web;
    private PermissionRequest mic;
    private static android.view.View tint;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true); // keeps favorites
        web.addJavascriptInterface(this, "Android");
        web.setWebChromeClient(new WebChromeClient() {
            @Override public void onPermissionRequest(PermissionRequest request) {
                for (String r : request.getResources())
                    if (!PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r)) { request.deny(); return; }
                mic = request;
                if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == 0) allowMic(true);
                else requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 3);
            }
            @Override public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams p) {
                if (picker != null) picker.onReceiveValue(null);
                picker = cb;
                Intent pick = p.createIntent();
                // createIntent only keeps the first accept type, so audio tools would hide videos.
                String[] types = p.getAcceptTypes();
                if (types.length > 1 || (types.length == 1 && types[0].contains(",")))
                    pick.setType("*/*").putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"audio/*", "video/*"});
                startActivityForResult(pick, 1);
                return true;
            }
        });
        web.loadUrl("file:///android_asset/quant.html");
        setContentView(web);
        if (state == null) Updater.check(this);
    }

    private void allowMic(boolean yes) {
        if (mic == null) return;
        if (yes) mic.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE}); else mic.deny();
        mic = null;
    }

    @Override public void onRequestPermissionsResult(int request, String[] names, int[] results) {
        if (request == 3) allowMic(results.length > 0 && results[0] == 0);
        if (request == 5 && results.length > 0 && results[0] == 0) record(true);
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
    }

    @JavascriptInterface public boolean isRecording() { return RecService.running; }

    @JavascriptInterface public void stopRecord() { stopService(new Intent(this, RecService.class)); }

    @JavascriptInterface public void recordScreen(boolean withMic) {
        clipSeconds = 0;
        record(withMic);
    }

    private void record(final boolean withMic) {
        runOnUiThread(new Runnable() {
            public void run() {
                if (withMic && checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != 0) {
                    requestPermissions(new String[]{android.Manifest.permission.RECORD_AUDIO}, 5);
                    return;
                }
                recordMic = withMic;
                if (android.os.Build.VERSION.SDK_INT >= 33
                        && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != 0)
                    requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, 6);
                startActivityForResult(((android.media.projection.MediaProjectionManager)
                    getSystemService(MEDIA_PROJECTION_SERVICE)).createScreenCaptureIntent(), 4);
            }
        });
    }

    @JavascriptInterface public boolean isClipping() { return ClipService.running; }

    @JavascriptInterface public void saveClip() { startService(new Intent(this, ClipService.class).setAction("save")); }

    @JavascriptInterface public void stopClip() { stopService(new Intent(this, ClipService.class)); }

    @JavascriptInterface public void clip(int seconds) {
        clipSeconds = seconds;
        record(false);
    }

    private int clipSeconds;

    @JavascriptInterface public void volume(int stream, int percent) {
        android.media.AudioManager a = (android.media.AudioManager) getSystemService(AUDIO_SERVICE);
        try {
            a.setStreamVolume(stream, Math.round(a.getStreamMaxVolume(stream) * Math.min(percent, 100) / 100f), 1);
        } catch (SecurityException e) {
            say("Turn off Do Not Disturb first");
        }
    }

    /** A see-through colour over every app. Alpha stays at 0.8 or less so touches pass through. */
    @JavascriptInterface public void filter(final String mode, final int percent) {
        runOnUiThread(new Runnable() {
            public void run() {
                android.view.WindowManager w = (android.view.WindowManager)
                    getApplicationContext().getSystemService(WINDOW_SERVICE);
                if (tint != null) { w.removeView(tint); tint = null; }
                if (mode.equals("Off")) return;
                if (android.os.Build.VERSION.SDK_INT >= 23 && !android.provider.Settings.canDrawOverlays(MainActivity.this)) {
                    say("Allow QUANT to display over other apps, then run again");
                    startActivity(new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                        Uri.parse("package:" + getPackageName())));
                    return;
                }
                int rgb = mode.equals("Warm") ? 0xff8c00 : mode.equals("Red") ? 0xff0000 : 0;
                android.view.View v = new android.view.View(getApplicationContext());
                v.setBackgroundColor(Math.round(Math.min(percent, 80) * 2.55f) << 24 | rgb);
                android.view.WindowManager.LayoutParams p = new android.view.WindowManager.LayoutParams(-1, -1,
                    android.os.Build.VERSION.SDK_INT >= 26 ? 2038 : 2006,
                    8 | 16 | 256, android.graphics.PixelFormat.TRANSLUCENT);
                p.alpha = 0.8f;
                w.addView(v, p);
                tint = v;
            }
        });
    }

    private boolean recordMic;

    private void say(final String text) {
        runOnUiThread(new Runnable() {
            public void run() { Toast.makeText(MainActivity.this, text, Toast.LENGTH_LONG).show(); }
        });
    }

    @JavascriptInterface public void share(final String text) {
        runOnUiThread(new Runnable() {
            public void run() {
                startActivity(Intent.createChooser(new Intent(Intent.ACTION_SEND)
                    .setType("text/plain").putExtra(Intent.EXTRA_TEXT, text), "Share"));
            }
        });
    }

    @JavascriptInterface public void save(String data, final String name, final String mime) {
        pending = Base64.decode(data, Base64.DEFAULT);
        runOnUiThread(new Runnable() {
            public void run() {
                startActivityForResult(new Intent(Intent.ACTION_CREATE_DOCUMENT)
                    .addCategory(Intent.CATEGORY_OPENABLE).setType(mime).putExtra(Intent.EXTRA_TITLE, name), 2);
            }
        });
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        if (request == 4 && result == RESULT_OK && data != null) {
            // Only one screen capture runs at a time.
            stopService(new Intent(this, RecService.class));
            stopService(new Intent(this, ClipService.class));
            Intent s = new Intent(this, clipSeconds > 0 ? ClipService.class : RecService.class)
                .putExtra("code", result).putExtra("data", data).putExtra("mic", recordMic).putExtra("seconds", clipSeconds);
            if (android.os.Build.VERSION.SDK_INT >= 26) startForegroundService(s); else startService(s);
        } else if (request == 1 && picker != null) {
            picker.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(result, data));
            picker = null;
        } else if (request == 2 && result == RESULT_OK && data != null && pending != null) {
            try (OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                out.write(pending);
                Toast.makeText(this, "Saved", Toast.LENGTH_SHORT).show();
            } catch (Exception e) {
                Toast.makeText(this, "Could not save", Toast.LENGTH_SHORT).show();
            }
        }
    }
}
