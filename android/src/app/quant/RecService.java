package app.quant;

import android.app.*;
import android.content.*;
import android.content.pm.ServiceInfo;
import android.hardware.display.VirtualDisplay;
import android.media.MediaRecorder;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.File;

/** Records the screen while a notification is showing. */
public class RecService extends Service {
    static volatile boolean running;
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaRecorder recorder;
    private ParcelFileDescriptor file;
    private Uri uri;

    @Override public IBinder onBind(Intent i) { return null; }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        if (in == null || "stop".equals(in.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if (running) return START_NOT_STICKY;
        boolean mic = in.getBooleanExtra("mic", false);
        try {
            Notification.Builder n;
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("rec", "Recording", NotificationManager.IMPORTANCE_LOW));
                n = new Notification.Builder(this, "rec");
            } else n = new Notification.Builder(this);
            PendingIntent stop = PendingIntent.getService(this, 0,
                new Intent(this, RecService.class).setAction("stop"), 0x04000000);
            Notification note = n.setSmallIcon(R.drawable.icon).setContentTitle("QUANT is recording")
                .setContentText("Tap to stop").setContentIntent(stop).setOngoing(true).build();
            if (Build.VERSION.SDK_INT >= 29)
                startForeground(1, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    | (mic && Build.VERSION.SDK_INT >= 30 ? ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE : 0));
            else startForeground(1, note);

            projection = ((MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE))
                .getMediaProjection(in.getIntExtra("code", 0), (Intent) in.getParcelableExtra("data"));
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, new Handler(Looper.getMainLooper()));

            DisplayMetrics m = new DisplayMetrics();
            ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
            float k = Math.min(1f, 720f / Math.min(m.widthPixels, m.heightPixels));
            int w = Math.round(m.widthPixels * k / 16) * 16, h = Math.round(m.heightPixels * k / 16) * 16;

            recorder = new MediaRecorder();
            if (mic) recorder.setAudioSource(MediaRecorder.AudioSource.MIC);
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE);
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4);
            String name = "QUANT-" + System.currentTimeMillis() + ".mp4";
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/QUANT");
                uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                file = getContentResolver().openFileDescriptor(uri, "w");
                recorder.setOutputFile(file.getFileDescriptor());
            } else recorder.setOutputFile(new File(getExternalFilesDir(null), name).getPath());
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264);
            if (mic) recorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC);
            recorder.setVideoSize(w, h);
            recorder.setVideoFrameRate(30);
            recorder.setVideoEncodingBitRate(6000000);
            recorder.prepare();
            display = projection.createVirtualDisplay("quant", w, h, m.densityDpi, 16, recorder.getSurface(), null, null);
            recorder.start();
            running = true;
            toast("Recording. Stop from QUANT or the notification.");
        } catch (Exception e) {
            toast("Could not record the screen");
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    @Override public void onDestroy() {
        boolean saved = false;
        if (running) try { recorder.stop(); saved = true; } catch (Exception e) { /* too short */ }
        running = false;
        if (recorder != null) recorder.release();
        if (display != null) display.release();
        if (projection != null) projection.stop();
        try { if (file != null) file.close(); } catch (Exception e) { /* closed */ }
        if (saved) toast(Build.VERSION.SDK_INT >= 29 ? "Saved to Movies/QUANT" : "Saved in QUANT's app folder");
        else if (uri != null) getContentResolver().delete(uri, null, null);
    }

    private void toast(String t) { Toast.makeText(this, t, Toast.LENGTH_LONG).show(); }
}
