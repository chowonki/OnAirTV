package kr.onair.tv;

import android.content.Context;
import android.net.Uri;
import android.net.wifi.WifiManager;
import android.os.Handler;
import android.os.Looper;

import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.common.Tracks;
import androidx.media3.common.util.UnstableApi;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.datasource.UdpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.source.MediaSource;
import androidx.media3.exoplayer.source.ProgressiveMediaSource;
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy;
import androidx.media3.extractor.DefaultExtractorsFactory;
import androidx.media3.extractor.ts.TsExtractor;
import androidx.media3.ui.PlayerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Main-thread live player. Each tune gets a separate listener so a stale timeout
 * or error cannot redirect the user after a channel change. */
@UnstableApi
public final class Playback {
    public interface Listener {
        void onState(String phase, String message, int urlIndex);
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExoPlayer player;
    private final PlayerView view;
    private final Listener listener;
    private final WifiManager wifi;
    private final MediaSource.Factory webSources;
    private final MediaSource.Factory udpSources;
    private WifiManager.MulticastLock multicast;
    private List<String> addresses = Collections.emptyList();
    private Attempt active;
    private boolean released;

    public Playback(Context context, PlayerView view, Listener listener) {
        this.view = view;
        this.listener = listener;
        Context app = context.getApplicationContext();
        wifi = (WifiManager) app.getSystemService(Context.WIFI_SERVICE);
        webSources = webFactory(6000,8000);
        udpSources = udpFactory(5000);
        player = new ExoPlayer.Builder(app, new DefaultRenderersFactory(app).setEnableDecoderFallback(true))
                .setLooper(Looper.getMainLooper())
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
                .setLoadControl(new DefaultLoadControl.Builder()
                        .setBufferDurationsMs(3500, 12000, 750, 1500)
                        .setTargetBufferBytes(24 * 1024 * 1024).build())
                .build();
        view.setUseController(false);
        view.setFocusable(false);
        view.setKeepContentOnPlayerReset(false);
        view.setPlayer(player);
    }

    public void play(List<String> urls, int startIndex) {
        if (released) return;
        stop();
        if (urls == null || urls.isEmpty()) {
            listener.onState("error", "채널 주소가 없습니다.", 0);
            return;
        }
        addresses = new ArrayList<>(urls);
        int first = startIndex >= 0 && startIndex < addresses.size() ? startIndex : 0;
        tune(first, 1);
    }

    static MediaSource.Factory webFactory(int connect, int read) {
        return new DefaultMediaSourceFactory(new DefaultHttpDataSource.Factory()
                .setConnectTimeoutMs(connect).setReadTimeoutMs(read)
                .setUserAgent("OnAirTV/1.3.1 (Android TV)"));
    }

    static MediaSource.Factory udpFactory(int timeout) {
        // Honor the broadcast transport stream's access-unit delimiters.
        DefaultExtractorsFactory ts = new DefaultExtractorsFactory()
                .setTsExtractorMode(TsExtractor.MODE_SINGLE_PMT);
        return new ProgressiveMediaSource.Factory(() -> new UdpDataSource(65536, timeout), ts)
                .setLoadErrorHandlingPolicy(new DefaultLoadErrorHandlingPolicy(0));
    }

    static Uri parseUri(String value) {
        String url = value == null ? "" : value.trim();
        // VLC-style multicast playlists prefix the group with an empty user-info marker.
        if (url.regionMatches(true, 0, "udp://@", 0, 7)) url = "udp://" + url.substring(7);
        return Uri.parse(url).normalizeScheme();
    }

    static boolean validUri(Uri uri) {
        String scheme = uri.getScheme();
        String host = uri.getHost();
        return host != null && !host.isEmpty() && ("udp".equals(scheme)
                ? uri.getPort() >= 1 && uri.getPort() <= 65535
                : "https".equals(scheme) || "http".equals(scheme));
    }

    static MediaItem item(Uri uri) {
        MediaItem.Builder builder = new MediaItem.Builder().setUri(uri);
        if ("udp".equals(uri.getScheme())) builder.setMimeType(MimeTypes.VIDEO_MP2T);
        else if (uri.getPath() != null && uri.getPath().toLowerCase(Locale.ROOT).endsWith(".m3u8"))
            builder.setMimeType(MimeTypes.APPLICATION_M3U8);
        return builder.build();
    }

    private void tune(int index, int ordinal) {
        Uri uri = parseUri(addresses.get(index));
        boolean udp = "udp".equals(uri.getScheme());
        Attempt a = new Attempt(index, ordinal, udp);
        active = a;
        if (!validUri(uri)) {
            a.fail("재생 주소 형식을 확인해 주세요.", true);
            return;
        }
        if (udp) multicast = lockMulticast(wifi);
        view.setKeepScreenOn(true);
        player.addListener(a);
        a.buffering();
        try {
            player.setMediaSource((udp ? udpSources : webSources).createMediaSource(item(uri)));
            player.prepare();
            player.play();
        } catch (SecurityException e) {
            a.fail("네트워크 접근 권한을 확인해 주세요.", true);
        } catch (IllegalArgumentException | IllegalStateException e) {
            a.fail("이 채널의 방송 형식을 지원하지 않습니다.", true);
        }
    }

    private final class Attempt implements Player.Listener {
        final int index, ordinal;
        final boolean udp;
        final Runnable timeout;
        boolean pending, waiting, played;

        Attempt(int index, int ordinal, boolean udp) {
            this.index = index;
            this.ordinal = ordinal;
            this.udp = udp;
            timeout = () -> fail(connectionMessage(), true);
        }

        String connectionMessage() {
            return udp ? "방송 신호가 없습니다. IPTV 회선과 공유기 설정을 확인해 주세요."
                       : "채널에 연결할 수 없습니다. 인터넷 연결과 주소를 확인해 주세요.";
        }

        void buffering() {
            if (active != this || pending || waiting) return;
            waiting = true;
            main.postDelayed(timeout, udp ? 8500 : 16000);
            String status = played ? "방송 다시 연결 중" : "방송 연결 중";
            if (ordinal > 1) status = "대체 주소 연결 중  " + ordinal + "/" + addresses.size();
            listener.onState("loading", status, index);
        }

        @Override public void onPlaybackStateChanged(int state) {
            if (active != this || pending) return;
            if (state == Player.STATE_BUFFERING) {
                buffering();
            } else if (state == Player.STATE_READY) {
                main.removeCallbacks(timeout);
                waiting = false;
                Tracks tracks = player.getCurrentTracks();
                if ((tracks.containsType(C.TRACK_TYPE_VIDEO) && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO))
                        || (!tracks.isTypeSelected(C.TRACK_TYPE_AUDIO)
                        && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO))) {
                    fail("이 기기에서 방송 코덱을 재생할 수 없습니다.", true);
                }
            } else if (state == Player.STATE_ENDED) {
                fail("방송이 종료되었습니다.", true);
            }
        }

        @Override public void onIsPlayingChanged(boolean isPlaying) {
            if (active == this && !pending && isPlaying) {
                played = true;
                listener.onState("playing", "재생 중", index);
            }
        }

        @Override public void onPlayWhenReadyChanged(boolean ready, int reason) {
            if (!ready && reason == Player.PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS) {
                fail("다른 앱에서 소리를 재생하고 있습니다. 잠시 후 다시 시도해 주세요.", false);
            }
        }

        @Override public void onPlayerError(PlaybackException error) {
            int code = error.errorCode;
            if (code == PlaybackException.ERROR_CODE_IO_NO_PERMISSION) {
                fail("네트워크 접근 권한을 확인해 주세요.", true);
            } else if (code >= 3000 && code < 6000) {
                fail("이 기기에서 방송 형식을 재생할 수 없습니다.", true);
            } else {
                fail(connectionMessage(), true);
            }
        }

        void fail(String message, boolean tryAlternate) {
            if (active != this || pending) return;
            pending = true;
            main.removeCallbacks(timeout);
            // Wait for Media3 to finish dispatching the previous attempt's error.
            main.post(() -> {
                if (active != this) return;
                detach();
                if (tryAlternate && ordinal < addresses.size()) {
                    tune((index + 1) % addresses.size(), ordinal + 1);
                } else {
                    listener.onState("error", message, index);
                }
            });
        }
    }

    static WifiManager.MulticastLock lockMulticast(WifiManager wifi) {
        if (wifi == null) return null;
        try {
            WifiManager.MulticastLock multicast = wifi.createMulticastLock("onair:live");
            multicast.setReferenceCounted(false);
            multicast.acquire();
            return multicast;
        } catch (RuntimeException ignored) {
            // Ethernet-only boxes may have a Wi-Fi service with no multicast support.
            return null;
        }
    }

    static void unlockMulticast(WifiManager.MulticastLock lock) {
        try {
            if (lock != null && lock.isHeld()) lock.release();
        } catch (RuntimeException ignored) {
            // The service can disappear when a TV is entering standby.
        }
    }

    private void detach() {
        if (active != null) {
            main.removeCallbacks(active.timeout);
            player.removeListener(active);
            active = null;
        }
        player.stop();
        player.clearMediaItems();
        view.setKeepScreenOn(false);
        unlockMulticast(multicast);
        multicast = null;
    }

    boolean audioOnly() {
        Tracks tracks = player.getCurrentTracks();
        return tracks.isTypeSelected(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSelected(C.TRACK_TYPE_VIDEO);
    }

    boolean unsupportedAudio() {
        Tracks tracks = player.getCurrentTracks();
        return tracks.containsType(C.TRACK_TYPE_AUDIO) && !tracks.isTypeSelected(C.TRACK_TYPE_AUDIO);
    }

    public void stop() {
        if (released) return;
        main.removeCallbacksAndMessages(null);
        detach();
        addresses = Collections.emptyList();
    }

    public void release() {
        if (released) return;
        stop();
        released = true;
        view.setPlayer(null);
        player.release();
    }
}
