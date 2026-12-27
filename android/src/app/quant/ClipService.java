package app.quant;

import android.app.*;
import android.content.*;
import android.hardware.display.VirtualDisplay;
import android.media.*;
import android.media.projection.*;
import android.net.Uri;
import android.os.*;
import android.provider.MediaStore;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.WindowManager;
import android.widget.Toast;
import java.io.File;
import java.nio.ByteBuffer;
import java.util.ArrayDeque;

/** Keeps the last seconds of the screen in memory and saves them on request. */
public class ClipService extends Service {
    static volatile boolean running;
    private static class Frame { byte[] data; MediaCodec.BufferInfo info; }
    private final ArrayDeque<Frame> frames = new ArrayDeque<Frame>();
    private HandlerThread thread;
    private Handler handler;
    private MediaProjection projection;
    private VirtualDisplay display;
    private MediaCodec codec;
    private MediaFormat format;
    private long keep = 30000000L;

    @Override public IBinder onBind(Intent i) { return null; }

    private PendingIntent action(String name, int id) {
        return PendingIntent.getService(this, id, new Intent(this, ClipService.class).setAction(name), 0x04000000);
    }

    @Override public int onStartCommand(Intent in, int flags, int id) {
        if (in == null || "stop".equals(in.getAction())) { stopSelf(); return START_NOT_STICKY; }
        if ("save".equals(in.getAction())) {
            if (running) handler.post(new Runnable() { public void run() { save(); } });
            return START_NOT_STICKY;
        }
        if (running) return START_NOT_STICKY;
        keep = in.getIntExtra("seconds", 30) * 1000000L;
        try {
            Notification.Builder n;
            if (Build.VERSION.SDK_INT >= 26) {
                getSystemService(NotificationManager.class).createNotificationChannel(
                    new NotificationChannel("clip", "Clipping", NotificationManager.IMPORTANCE_LOW));
                n = new Notification.Builder(this, "clip");
            } else n = new Notification.Builder(this);
            Notification note = n.setSmallIcon(R.drawable.icon).setContentTitle("Clipping is on")
                .setContentText("Tap to save a clip").setContentIntent(action("save", 1)).setOngoing(true)
                .addAction(R.drawable.icon, "Save clip", action("save", 1))
                .addAction(R.drawable.icon, "Stop", action("stop", 2)).build();
            if (Build.VERSION.SDK_INT >= 29) startForeground(2, note, 32); // media projection
            else startForeground(2, note);
            projection = ((MediaProjectionManager) getSystemService(MEDIA_PROJECTION_SERVICE))
                .getMediaProjection(in.getIntExtra("code", 0), (Intent) in.getParcelableExtra("data"));
            thread = new HandlerThread("clip");
            thread.start();
            handler = new Handler(thread.getLooper());
            projection.registerCallback(new MediaProjection.Callback() {
                @Override public void onStop() { stopSelf(); }
            }, new Handler(Looper.getMainLooper()));

            DisplayMetrics m = new DisplayMetrics();
            ((WindowManager) getSystemService(WINDOW_SERVICE)).getDefaultDisplay().getRealMetrics(m);
            float k = Math.min(1f, 720f / Math.min(m.widthPixels, m.heightPixels));
            int w = Math.round(m.widthPixels * k / 16) * 16, h = Math.round(m.heightPixels * k / 16) * 16;
            MediaFormat f = MediaFormat.createVideoFormat("video/avc", w, h);
            f.setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface);
            f.setInteger(MediaFormat.KEY_BIT_RATE, 4000000);
            f.setInteger(MediaFormat.KEY_FRAME_RATE, 30);
            f.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1);
            f.setLong("repeat-previous-frame-after", 100000);
            codec = MediaCodec.createEncoderByType("video/avc");
            codec.setCallback(new MediaCodec.Callback() {
                @Override public void onInputBufferAvailable(MediaCodec c, int i) { }
                @Override public void onError(MediaCodec c, MediaCodec.CodecException e) { stopSelf(); }
                @Override public void onOutputFormatChanged(MediaCodec c, MediaFormat changed) { format = changed; }
                @Override public void onOutputBufferAvailable(MediaCodec c, int i, MediaCodec.BufferInfo info) {
                    if (!running) return;
                    if (info.size > 0 && (info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0) {
                        ByteBuffer b = c.getOutputBuffer(i);
                        b.position(info.offset);
                        Frame frame = new Frame();
                        frame.data = new byte[info.size];
                        b.get(frame.data);
                        frame.info = info;
                        frames.add(frame);
                        while (info.presentationTimeUs - frames.peek().info.presentationTimeUs > keep + 2000000) frames.poll();
                    }
                    c.releaseOutputBuffer(i, false);
                }
            }, handler);
            codec.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
            Surface surface = codec.createInputSurface();
            running = true;
            codec.start();
            display = projection.createVirtualDisplay("clip", w, h, m.densityDpi, 16, surface, null, null);
            toast("Clipping is on");
        } catch (Exception e) {
            toast("Could not start clipping");
            stopSelf();
        }
        return START_NOT_STICKY;
    }

    /** Writes from the first key frame inside the window. Runs on the encoder thread. */
    private void save() {
        if (format == null || frames.isEmpty()) { toast("Nothing to save yet"); return; }
        long from = frames.peekLast().info.presentationTimeUs - keep, first = -1;
        String name = "QUANT-clip-" + System.currentTimeMillis() + ".mp4";
        MediaMuxer muxer = null;
        ParcelFileDescriptor file = null;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, "Movies/QUANT");
                Uri uri = getContentResolver().insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, v);
                file = getContentResolver().openFileDescriptor(uri, "rw");
                muxer = new MediaMuxer(file.getFileDescriptor(), 0);
            } else muxer = new MediaMuxer(new File(getExternalFilesDir(null), name).getPath(), 0);
            int track = muxer.addTrack(format);
            muxer.start();
            for (Frame f : frames) {
                long t = f.info.presentationTimeUs;
                if (first < 0 && (t < from || (f.info.flags & MediaCodec.BUFFER_FLAG_KEY_FRAME) == 0)) continue;
                if (first < 0) first = t;
                MediaCodec.BufferInfo i = new MediaCodec.BufferInfo();
                i.set(0, f.data.length, t - first, f.info.flags);
                muxer.writeSampleData(track, ByteBuffer.wrap(f.data), i);
            }
            muxer.stop();
            toast("Clip saved");
        } catch (Exception e) {
            toast("Could not save the clip");
        } finally {
            if (muxer != null) muxer.release();
            try { if (file != null) file.close(); } catch (Exception e) { /* closed */ }
        }
    }

    @Override public void onDestroy() {
        running = false;
        if (display != null) display.release();
        if (codec != null) codec.release();
        if (projection != null) projection.stop();
        if (thread != null) thread.quitSafely();
    }

    private void toast(final String t) {
        new Handler(Looper.getMainLooper()).post(new Runnable() {
            public void run() { Toast.makeText(getApplicationContext(), t, Toast.LENGTH_LONG).show(); }
        });
    }
}
