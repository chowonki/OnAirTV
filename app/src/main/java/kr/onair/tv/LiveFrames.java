package kr.onair.tv;

import android.graphics.Bitmap;
import android.os.SystemClock;
import android.util.LruCache;
import android.widget.FrameLayout;

import java.util.ArrayList;
import java.util.List;

/** All state here belongs to the main thread. The key is the channel instance
 * in a particular playlist, never the card position or a possibly reused number. */
@androidx.annotation.OptIn(markerClass = androidx.media3.common.util.UnstableApi.class)
final class LiveFrames {
    static final class Frame {
        final Bitmap bitmap;
        final long wall, elapsed;
        final long start;
        Frame(Bitmap bitmap, Guide.Program show) {
            this.bitmap = bitmap;
            wall = System.currentTimeMillis();
            elapsed = SystemClock.elapsedRealtime();
            start = show == null ? -1 : show.start;
        }
    }
    private static final class Station {
        int address, failures;
        long retryAfter;
    }
    private static final long FOCUS_MS = 25000, CARD_MS = 55000, EXPIRY_MS = 85000;
    private final MainActivity a;
    private final FrameGrabber grabber;
    private final LruCache<Channel,Frame> frames = new LruCache<>(10);
    private final LruCache<Channel,Station> stations = new LruCache<>(64);
    private final List<Channel> visible = new ArrayList<>();
    private final Runnable tick = this::next;
    private Channel pending;
    private boolean stopped;
    private int lastMode = -1;

    LiveFrames(MainActivity activity, FrameLayout root) {
        a = activity;
        grabber = new FrameGrabber(root);
    }

    Frame get(Channel ch, long now) {
        if (ch == null || !a.thumbnails || ch.radio) return null;
        Frame f = frames.get(ch);
        if (f != null) {
            Guide.Program current = a.guide.current(ch, now);
            if ((current == null ? -1 : current.start) != f.start ||
                    now < f.wall - 1000 || now - f.wall >= EXPIRY_MS ||
                    SystemClock.elapsedRealtime() - f.elapsed >= EXPIRY_MS) {
                frames.remove(ch);
                return null;
            }
        }
        return f;
    }

    private boolean browsing() {
        return !stopped && a.thumbnails && a.active && !a.loading && !a.videoActive &&
                (a.mode == MainActivity.HOME && a.homeLevel != 3 ||
                 a.mode == MainActivity.LIST && a.cursor <= System.currentTimeMillis());
    }

    void sync() {
        if (!browsing()) { pause(); return; }
        Channel focus = a.mode == MainActivity.HOME ? a.featured() : a.selected();
        if (focus == null) { pause(); return; }
        // Switching between the grid and home can keep the same focus while
        // changing the set of stations to load from one to an entire row.
        if (a.mode == lastMode && !visible.isEmpty() && visible.get(0) == focus) return;
        lastMode = a.mode;
        visible.clear();
        visible.add(focus);
        if (a.mode == MainActivity.HOME) {
            int first = a.homeFirst();
            for (int k = first; k < Math.min(first + 6, a.homeChannels.size()); k++) {
                Channel ch = a.homeChannels.get(k);
                if (ch != focus) visible.add(ch);
            }
        }
        if (pending != null && (!visible.contains(pending) ||
                pending != focus && get(focus, System.currentTimeMillis()) == null)) {
            grabber.cancel();
            pending = null;
        }
        if (pending == null) wake(320);
    }

    private void wake(long ms) {
        a.ui.removeCallbacks(tick);
        if (browsing()) a.ui.postDelayed(tick, ms);
    }

    private void next() {
        if (!browsing() || pending != null || visible.isEmpty()) return;
        long now = System.currentTimeMillis(), elapsed = SystemClock.elapsedRealtime();
        long delay = FOCUS_MS;
        // Request only stations on screen. The selected station is always first.
        for (Channel c : visible) {
            if (c.radio || c.urls.isEmpty()) continue;
            Station s = stations.get(c);
            if (s == null) { s = new Station(); stations.put(c, s); }
            Frame f = get(c, now);
            long interval = c == visible.get(0) ? FOCUS_MS : CARD_MS;
            long due = Math.max(s.retryAfter, f == null ? 0 : f.elapsed + interval);
            if (due <= elapsed) {
                pending = c;
                if (s.failures == 0) s.address = a.preferredAddress(c);
                request(c, s);
                return;
            }
            delay = Math.min(delay, due - elapsed);
            if (f != null) delay = Math.min(delay, f.elapsed + EXPIRY_MS - elapsed);
            Guide.Program show = a.guide.current(c, now);
            if (show != null) delay = Math.min(delay, show.end - now);
        }
        a.screen.invalidate();
        wake(Math.max(delay, 250));
    }

    private void request(Channel c, Station s) {
        int version = a.loadVersion;
        Guide.Program before = a.guide.current(c, System.currentTimeMillis());
        grabber.start(c.urls.get(s.address), frame -> {
            if (pending != c || !browsing() || version != a.loadVersion) return;
            if (frame != null) {
                s.failures = 0;
                a.goodAddress.put(c, s.address);
                Guide.Program current = a.guide.current(c, System.currentTimeMillis());
                if ((before == null ? -1 : before.start) == (current == null ? -1 : current.start)) {
                    frames.put(c, new Frame(frame, current));
                    s.retryAfter = 0;
                }
            } else {
                s.address = (s.address + 1) % c.urls.size();
                s.failures++;
                if (s.failures < c.urls.size()) {
                    // Try one immediate alternative, then let other visible
                    // channels load before returning to later alternatives.
                    if ((s.failures & 1) != 0) { request(c, s); return; }
                    s.retryAfter = SystemClock.elapsedRealtime() + 1500;
                } else {
                    s.failures = 0;
                    s.retryAfter = SystemClock.elapsedRealtime() + 45000;
                }
            }
            pending = null;
            a.screen.invalidate();
            wake(200);
        });
    }

    void pause() {
        a.ui.removeCallbacks(tick);
        visible.clear();
        pending = null;
        grabber.cancel();
    }
    void preparePlayback(Runnable ready) {
        pause();
        grabber.afterRelease(ready);
    }
    void clear() {
        pause();
        frames.evictAll();
        stations.evictAll();
    }
    void destroy() {
        stopped = true;
        clear();
        grabber.destroy();
    }
}
