package org.jmwpower.duojuktv;

import android.content.Context;
import android.view.Surface;
import androidx.media3.common.AudioAttributes;
import androidx.media3.common.C;
import androidx.media3.common.Format;
import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.PlaybackParameters;
import androidx.media3.common.Player;
import androidx.media3.common.TrackGroup;
import androidx.media3.common.TrackSelectionOverride;
import androidx.media3.common.Tracks;
import androidx.media3.common.VideoSize;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import java.util.ArrayList;
import java.util.List;

/**
 * 单轨播放器：Media3 ExoPlayer + FFmpeg 音频解码扩展。
 * MediaCodec 优先，系统不支持的音轨（MP2 / AC3 / EAC3 / DTS / TrueHD 等）
 * 自动回退到随包内置的全解码 FFmpeg 扩展，音画同步由 ExoPlayer 统一保证，
 * 不再需要 IJK + 侧车双轨取流与静音切换。
 */
final class KtvPlayer {
    interface Listener {
        void onPrepared();
        void onVideoSizeChanged(int w, int h);
        void onCompletion();
        void onError(int what, int extra);
        default void onAudioSidecarError(String reason) {}
    }

    static final int SIDECAR_NONE = 0;
    static final int SIDECAR_MPEG = 1;
    static final int SIDECAR_CODEC = 2;

    private Context ctx;
    private ExoPlayer exo;
    private DefaultTrackSelector trackSelector;
    private String pendingSource;
    private boolean pendingPrepare;
    private Surface pendingSurface;
    private Listener listener;
    private int tone;
    private float volume = 1f;
    private int videoW;
    private int videoH;
    private boolean preparedFired;
    private boolean playWhenReady;

    static KtvPlayer create() { return new KtvPlayer(); }
    static KtvPlayer create(boolean systemPlayer) { return new KtvPlayer(); }
    static KtvPlayer createExo(Context ctx) {
        KtvPlayer p = new KtvPlayer();
        p.configure(ctx);
        return p;
    }

    private KtvPlayer() {}

    /** 懒构建：configure(ctx) 或首次使用时按 Context 创建单轨 ExoPlayer。 */
    private synchronized ExoPlayer exo() {
        if (exo != null) return exo;
        Context c = ctx != null ? ctx : Core.ctx();
        if (c == null) return null;
        ctx = c;
        trackSelector = new DefaultTrackSelector(c);
        DefaultRenderersFactory rf = new DefaultRenderersFactory(c)
            // ON：MediaCodec 优先，系统解不了的音轨自动回退 FFmpeg 扩展（含 MP2/AC3/DTS）
            .setExtensionRendererMode(DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON)
            .forceEnableMediaCodecAsynchronousQueueing();
        DefaultHttpDataSource.Factory http = new DefaultHttpDataSource.Factory()
            .setUserAgent("okhttp/3.8.0")
            .setAllowCrossProtocolRedirects(true)
            .setConnectTimeoutMs(15000)
            .setReadTimeoutMs(60000);
        // 同时支持 file:// 本地曲目与 http(s) 在线流；此前只挂 HttpDataSource，
        // 导致本地文件型曲库被当 http 打开报 Malformed URL host=local。
        DefaultDataSource.Factory dsFactory = new DefaultDataSource.Factory(c, http);
        DefaultMediaSourceFactory msFactory = new DefaultMediaSourceFactory(dsFactory);
        DefaultLoadControl loadControl = new DefaultLoadControl.Builder()
            .setBufferDurationsMs(15000, 45000, 1500, 4000)
            .build();
        exo = new ExoPlayer.Builder(c, rf, msFactory)
            .setTrackSelector(trackSelector)
            .setLoadControl(loadControl)
            .setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(C.USAGE_MEDIA)
                .setContentType(C.AUDIO_CONTENT_TYPE_MOVIE)
                .build(), false)
            .setWakeMode(android.os.PowerManager.PARTIAL_WAKE_LOCK)
            .setHandleAudioBecomingNoisy(false)
            .build();
        exo.addListener(new Player.Listener() {
            @Override public void onPlaybackStateChanged(int state) {
                if (state == Player.STATE_READY && !preparedFired) {
                    preparedFired = true;
                    applyTone();
                    if (listener != null) listener.onPrepared();
                } else if (state == Player.STATE_ENDED) {
                    if (listener != null) listener.onCompletion();
                }
            }
            @Override public void onPlayerError(PlaybackException error) {
                if (listener != null) listener.onError(error.errorCode, 0);
            }
            @Override public void onVideoSizeChanged(VideoSize size) {
                videoW = size.width;
                videoH = size.height;
                if (listener != null) listener.onVideoSizeChanged(size.width, size.height);
            }
        });
        exo.setVolume(volume);
        if (pendingSurface != null) exo.setVideoSurface(pendingSurface);
        if (pendingSource != null && !pendingSource.isEmpty()) {
            exo.setMediaItem(new MediaItem.Builder().setUri(pendingSource).build());
            if (pendingPrepare) exo.prepare();
            pendingPrepare = false;
        }
        return exo;
    }

    boolean isIjk() { return false; }
    boolean isExo() { return true; }
    String backendName() { return "exo-ffmpeg"; }
    void setListener(Listener l) { listener = l; }

    boolean hasSidecar() { return false; }
    int sidecarKind() { return SIDECAR_NONE; }
    boolean startSidecar(Context ctx, int ordinal, int kind, boolean playNow) { return false; }
    void stopSidecarAndUnmute() {}
    boolean sidecarStalled() { return false; }

    void configure(Context ctx) {
        if (ctx != null) this.ctx = ctx;
        exo();
    }

    void reset() {
        preparedFired = false;
        videoW = 0;
        videoH = 0;
        playWhenReady = false;
        ExoPlayer e = exo;
        if (e == null) { pendingSource = null; pendingPrepare = false; return; }
        try { e.stop(); } catch (Exception ignored) {}
        try { e.clearMediaItems(); } catch (Exception ignored) {}
    }

    void release() {
        ExoPlayer e = exo;
        exo = null;
        trackSelector = null;
        if (e != null) { try { e.release(); } catch (Exception ignored) {} }
    }

    void setSurface(Surface s) {
        pendingSurface = s;
        ExoPlayer e = exo;
        if (e == null) return;
        if (s == null) e.clearVideoSurface();
        else e.setVideoSurface(s);
    }

    void setDataSource(String source) throws java.io.IOException {
        pendingSource = source == null ? "" : source;
        ExoPlayer e = exo();
        if (e == null) return;
        e.setMediaItem(new MediaItem.Builder().setUri(pendingSource).build());
    }

    void prepareAsync() {
        preparedFired = false;
        pendingPrepare = true;
        ExoPlayer e = exo();
        if (e == null) return;
        e.prepare();
        pendingPrepare = false;
    }

    void start() {
        playWhenReady = true;
        ExoPlayer e = exo();
        if (e != null) e.setPlayWhenReady(true);
    }

    void pause() {
        playWhenReady = false;
        ExoPlayer e = exo();
        if (e != null) e.setPlayWhenReady(false);
    }

    void seekTo(long ms) {
        ExoPlayer e = exo();
        if (e != null) e.seekTo(ms);
    }

    boolean isPlaying() {
        ExoPlayer e = exo;
        return e != null && e.getPlayWhenReady() && e.getPlaybackState() == Player.STATE_READY;
    }

    long getCurrentPosition() {
        ExoPlayer e = exo;
        return e == null ? 0L : Math.max(0L, e.getCurrentPosition());
    }

    long getDuration() {
        ExoPlayer e = exo;
        if (e == null) return -1L;
        long d = e.getDuration();
        return d == C.TIME_UNSET ? -1L : d;
    }

    int getVideoWidth() { return videoW; }
    int getVideoHeight() { return videoH; }

    void setVolume(float left, float right) {
        volume = Math.max(0f, Math.min(1f, (left + right) / 2f));
        ExoPlayer e = exo;
        if (e != null) e.setVolume(volume);
    }

    int getAudioSessionId() {
        ExoPlayer e = exo();
        return e == null ? 0 : e.getAudioSessionId();
    }

    void setTone(int step) {
        tone = step;
        applyTone();
    }

    private void applyTone() {
        // 半音步进：pitch = 2^(tone/12)。ExoPlayer 在 API 23+ 通过 PlaybackParams 变调，
        // 对硬解与 FFmpeg 软解输出的 PCM 均生效，音画不同步由 ExoPlayer 统一处理。
        ExoPlayer e = exo;
        if (e == null) return;
        float pitch = tone == 0 ? 1f : (float) Math.pow(2.0, tone / 12.0);
        try { e.setPlaybackParameters(new PlaybackParameters(1f, pitch)); } catch (Exception ignored) {}
    }

    /** 当前音轨总数（含原唱/伴唱双音轨）。 */
    int audioTrackCount() {
        ExoPlayer e = exo;
        if (e == null) return 0;
        int n = 0;
        Tracks tracks = e.getCurrentTracks();
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() == C.TRACK_TYPE_AUDIO) n += g.length;
        }
        return n;
    }

    /** 音频轨编码描述（日志用）。 */
    String audioCodecInfo() {
        ExoPlayer e = exo;
        if (e == null) return "";
        Tracks tracks = e.getCurrentTracks();
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSelected(i)) {
                    Format f = g.getTrackFormat(i);
                    String codec = f.codecs != null ? f.codecs : f.sampleMimeType;
                    return codec == null ? "?" : codec;
                }
            }
        }
        return "";
    }

    /** 已选中音频轨在全部音轨中的序号。 */
    int selectedAudioTrackIndex() {
        ExoPlayer e = exo;
        if (e == null) return -1;
        int idx = 0;
        Tracks tracks = e.getCurrentTracks();
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() != C.TRACK_TYPE_AUDIO) continue;
            for (int i = 0; i < g.length; i++) {
                if (g.isTrackSelected(i)) return idx;
                idx++;
            }
        }
        return -1;
    }

    /** 选择原唱 / 伴唱音轨。original=true 取第一条音轨，false 取第二条（若存在）。 */
    boolean selectAudioTrack(boolean original) {
        ExoPlayer e = exo;
        if (e == null || trackSelector == null) return false;
        int target = original ? 0 : 1;
        Tracks tracks = e.getCurrentTracks();
        List<Tracks.Group> audioGroups = new ArrayList<>();
        int total = 0;
        for (Tracks.Group g : tracks.getGroups()) {
            if (g.getType() == C.TRACK_TYPE_AUDIO) {
                audioGroups.add(g);
                total += g.length;
            }
        }
        if (total == 0) return false;
        if (target >= total) target = 0;
        int seen = 0;
        for (Tracks.Group g : audioGroups) {
            for (int i = 0; i < g.length; i++) {
                if (seen == target) {
                    TrackGroup tg = g.getMediaTrackGroup();
                    trackSelector.setParameters(trackSelector.buildUponParameters()
                        .setOverrideForType(new TrackSelectionOverride(tg, i)));
                    return true;
                }
                seen++;
            }
        }
        return false;
    }

    long audioCachedBytes() { return -1L; }
    long audioCachedDuration() { return -1L; }
}
