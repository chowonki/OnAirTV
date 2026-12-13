package kr.onair.tv;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.SurfaceTexture;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.view.Surface;
import android.view.TextureView;
import android.widget.FrameLayout;

import androidx.media3.common.C;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.MediaSource;

/** One muted decoder, only while browsing. Never sends a decoded image off the device. */
@UnstableApi
final class FrameGrabber {
    interface Result { void complete(Bitmap frame); }
    private final Context app;
    private final FrameLayout root;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("TV frame decoder");
    private final Handler worker;
    private Shot current;

    FrameGrabber(FrameLayout root) {
        this.root = root;
        app = root.getContext().getApplicationContext();
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void start(String address, Result result) {
        cancel();
        Shot s = new Shot(Playback.parseUri(address), result);
        current = s;
        // The canvas always covers this view. A fresh surface per station prevents
        // a late decoder callback or a retained buffer painting the wrong station.
        main.postDelayed(s.timeout, s.udp ? 5500 : 8500);
        root.addView(s.texture, 0, new FrameLayout.LayoutParams(640, 360));
    }

    void cancel() {
        Shot s = current;
        if (s == null) return;
        current = null;
        s.closed = true;
        main.removeCallbacks(s.timeout);
        main.removeCallbacks(s.read);
        s.texture.setSurfaceTextureListener(null);
        s.texture.setAlpha(0f);
        // Keep the output buffer alive until MediaCodec has stopped writing.
        worker.post(() -> {
            try { s.release(); }
            finally { main.post(() -> root.removeView(s.texture)); }
        });
    }

    void destroy() {
        cancel();
        thread.quitSafely();
    }

    // Tasks share a FIFO with release(). Don't compete with the live player
    // for a single hardware decoder, and don't block the UI waiting for it.
    void afterRelease(Runnable ready) {
        worker.post(() -> main.post(ready));
    }

    private final class Shot implements TextureView.SurfaceTextureListener, Player.Listener {
        final Uri uri;
        final Result result;
        final TextureView texture;
        final boolean udp;
        final Runnable timeout = () -> finish(null);
        final Runnable read = this::snapshot;
        volatile boolean closed;
        int reads;
        // Only accessed by worker.
        ExoPlayer decoder;
        Surface surface;
        WifiManager.MulticastLock lock;

        Shot(Uri uri, Result result) {
            this.uri = uri;
            this.result = result;
            udp = "udp".equals(uri.getScheme());
            texture = new TextureView(root.getContext());
            texture.setFocusable(false);
            texture.setImportantForAccessibility(TextureView.IMPORTANT_FOR_ACCESSIBILITY_NO);
            texture.setSurfaceTextureListener(this);
        }

        @Override public void onSurfaceTextureAvailable(SurfaceTexture buffer, int w, int h) {
            if (closed) return;
            worker.post(() -> decode(buffer));
        }
        @Override public void onSurfaceTextureSizeChanged(SurfaceTexture b, int w, int h) {}
        @Override public void onSurfaceTextureUpdated(SurfaceTexture b) {}
        @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture b) {
            main.post(timeout);
            return true;
        }

        private void decode(SurfaceTexture buffer) {
            if (closed) return;
            try {
                if (!Playback.validUri(uri)) { main.post(timeout); return; }
                surface = new Surface(buffer);
                if (udp) lock = Playback.lockMulticast((WifiManager) app.getApplicationContext().getSystemService(Context.WIFI_SERVICE));
                MediaSource.Factory source = udp ? Playback.udpFactory(1450) : Playback.webFactory(3900, 4300);
                decoder = new ExoPlayer.Builder(app, new DefaultRenderersFactory(app).setEnableDecoderFallback(true))
                        .setLooper(worker.getLooper())
                        .setLoadControl(new DefaultLoadControl.Builder()
                                .setBufferDurationsMs(500, 2800, 150, 300)
                                .setTargetBufferBytes(5 * 1024 * 1024).build())
                        .build();
                decoder.setTrackSelectionParameters(decoder.getTrackSelectionParameters().buildUpon()
                        .setTrackTypeDisabled(C.TRACK_TYPE_AUDIO, true)
                        .setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
                        .setMaxVideoSize(960, 540).setForceLowestBitrate(true).build());
                decoder.setVolume(0);
                decoder.addListener(this);
                decoder.setVideoSurface(surface);
                if (closed) return;
                decoder.setMediaSource(source.createMediaSource(Playback.item(uri)));
                decoder.prepare();
                decoder.play();
            } catch (RuntimeException ex) {
                main.post(timeout);
            }
        }

        @Override public void onPlayerError(PlaybackException error) { main.post(timeout); }
        @Override public void onRenderedFirstFrame() {
            if (!closed) main.postDelayed(read, 165);
        }

        private void snapshot() {
            if (closed || current != this) return;
            Bitmap frame = null;
            try {
                if (texture.isAvailable()) frame = texture.getBitmap(640, 360);
            } catch (RuntimeException ignored) { }
            if (usable(frame)) { finish(frame); return; }
            if (frame != null) frame.recycle();
            if (++reads < 5) main.postDelayed(read, 230);
            else finish(null);
        }

        private void finish(Bitmap frame) {
            if (closed || current != this) return;
            cancel();
            result.complete(frame);
        }

        private void release() {
            try {
                if (decoder != null) {
                    decoder.removeListener(this);
                    decoder.release();
                }
            } finally {
                if (surface != null) surface.release();
                Playback.unlockMulticast(lock);
            }
        }
    }

    /** Ignore empty/flat buffers from startup or a fade to black. */
    private static boolean usable(Bitmap frame) {
        if (frame == null) return false;
        int lo = 255, hi = 0;
        for (int y = 12; y < frame.getHeight(); y += 24)
            for (int x = 10; x < frame.getWidth(); x += 20) {
                int px = frame.getPixel(x, y);
                int v = ((px >> 16 & 255) + 2 * (px >> 8 & 255) + (px & 255)) / 4;
                lo = Math.min(lo, v);
                hi = Math.max(hi, v);
                if (hi - lo >= 13) return true;
            }
        return false;
    }
}
