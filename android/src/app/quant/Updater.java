package app.quant;

import android.app.*;
import android.content.*;
import android.content.pm.PackageInstaller;
import android.widget.Toast;
import java.io.*;
import java.net.*;
import java.security.MessageDigest;
import org.json.JSONObject;

/** Installs a newer Quant.apk from the repository. Android asks the user to confirm. */
final class Updater {
    private static final String BASE = "https://raw.githubusercontent.com/SyedRafidulcoder/quant-android/main/";
    static final String STATUS = "app.quant.INSTALL_STATUS";

    static void check(final Activity app) {
        new Thread() {
            @Override public void run() {
                try {
                    final JSONObject v = new JSONObject(new String(get("version.json"), "UTF-8"));
                    int have = app.getPackageManager().getPackageInfo(app.getPackageName(), 0).versionCode;
                    if (v.getInt("versionCode") > have) ask(app, v);
                } catch (Exception e) {
                    // Offline or nothing published yet: stay quiet.
                }
            }
        }.start();
    }

    private static void ask(final Activity app, final JSONObject v) {
        app.runOnUiThread(new Runnable() {
            public void run() {
                if (app.isFinishing()) return;
                new AlertDialog.Builder(app).setTitle("Update available")
                    .setMessage("QUANT " + v.optString("versionName"))
                    .setNegativeButton("Later", null)
                    .setPositiveButton("Update", new DialogInterface.OnClickListener() {
                        public void onClick(DialogInterface d, int w) { install(app, v.optString("sha256")); }
                    }).show();
            }
        });
    }

    private static void install(final Activity app, final String sha256) {
        toast(app, "Downloading update\u2026");
        new Thread() {
            @Override public void run() {
                try {
                    byte[] apk = get("Quant.apk");
                    StringBuilder hex = new StringBuilder();
                    for (byte b : MessageDigest.getInstance("SHA-256").digest(apk)) hex.append(String.format("%02x", b & 255));
                    if (!hex.toString().equals(sha256)) throw new IOException("checksum");
                    PackageInstaller installer = app.getPackageManager().getPackageInstaller();
                    int id = installer.createSession(new PackageInstaller.SessionParams(
                        PackageInstaller.SessionParams.MODE_FULL_INSTALL));
                    try (PackageInstaller.Session session = installer.openSession(id)) {
                        try (OutputStream out = session.openWrite("quant", 0, apk.length)) {
                            out.write(apk);
                            session.fsync(out);
                        }
                        Intent status = new Intent(app, MainActivity.class).setAction(STATUS);
                        // 0x02000000 is FLAG_MUTABLE: the installer adds its result to the intent.
                        session.commit(PendingIntent.getActivity(app, id, status,
                            PendingIntent.FLAG_UPDATE_CURRENT | 0x02000000).getIntentSender());
                    }
                } catch (Exception e) {
                    toast(app, "Update failed, try again later");
                }
            }
        }.start();
    }

    static void onStatus(Activity app, Intent intent) {
        int status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE);
        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION)
            app.startActivity((Intent) intent.getParcelableExtra(Intent.EXTRA_INTENT));
        else if (status != PackageInstaller.STATUS_SUCCESS)
            toast(app, "Update not installed: " + intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE));
    }

    private static void toast(final Activity app, final String text) {
        app.runOnUiThread(new Runnable() {
            public void run() { Toast.makeText(app, text, Toast.LENGTH_LONG).show(); }
        });
    }

    private static byte[] get(String file) throws IOException {
        HttpURLConnection c = (HttpURLConnection) new URL(BASE + file).openConnection();
        c.setConnectTimeout(10000);
        c.setReadTimeout(20000);
        c.setUseCaches(false);
        try (InputStream in = c.getInputStream()) {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
            return out.toByteArray();
        } finally {
            c.disconnect();
        }
    }
}
