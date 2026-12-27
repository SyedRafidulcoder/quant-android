package app.quant;

import android.app.*;
import android.content.*;
import android.net.Uri;
import java.io.*;
import java.net.*;
import org.json.JSONObject;

/** Says when the repository has a newer version. The browser does the download. */
final class Updater {
    private static final String REPO = "https://github.com/SyedRafidulcoder/quant-android";

    static void check(final Activity app) {
        new Thread() {
            @Override public void run() {
                try {
                    URLConnection c = new URL("https://raw.githubusercontent.com/SyedRafidulcoder/quant-android/main/version.json").openConnection();
                    c.setConnectTimeout(10000);
                    c.setReadTimeout(10000);
                    c.setUseCaches(false);
                    String text;
                    try (BufferedReader in = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"))) {
                        text = in.readLine();
                    }
                    final JSONObject v = new JSONObject(text);
                    if (v.getInt("versionCode") <= app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode) return;
                    app.runOnUiThread(new Runnable() {
                        public void run() {
                            if (app.isFinishing()) return;
                            new AlertDialog.Builder(app).setMessage("QUANT " + v.optString("versionName") + " is available.")
                                .setNegativeButton("Later", null)
                                .setPositiveButton("Download", new DialogInterface.OnClickListener() {
                                    public void onClick(DialogInterface d, int which) {
                                        app.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(REPO + "/raw/main/Quant.apk")));
                                    }
                                }).show();
                        }
                    });
                } catch (Exception e) {
                    // Offline: stay quiet.
                }
            }
        }.start();
    }
}
