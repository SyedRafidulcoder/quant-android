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

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        web = new WebView(this);
        web.getSettings().setJavaScriptEnabled(true);
        web.getSettings().setDomStorageEnabled(true); // keeps favorites
        web.addJavascriptInterface(this, "Android");
        web.setWebChromeClient(new WebChromeClient() {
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

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (Updater.STATUS.equals(intent.getAction())) Updater.onStatus(this, intent);
    }

    @Override public void onBackPressed() {
        if (web.canGoBack()) web.goBack(); else super.onBackPressed();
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
        if (request == 1 && picker != null) {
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
