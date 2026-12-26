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
import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.DefaultDataSource;
import androidx.media3.datasource.HttpDataSource;
import androidx.media3.datasource.okhttp.OkHttpDataSource;
import androidx.media3.datasource.TransferListener;
import androidx.media3.exoplayer.DefaultLoadControl;
import androidx.media3.exoplayer.DefaultRenderersFactory;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.exoplayer.trackselection.DefaultTrackSelector;
import androidx.media3.exoplayer.trackselection.MappingTrackSelector;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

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

    /** HTTP 403/404（鉴权过期）时由上层刷新播放地址。 */
    interface UrlRefresher {
        String refresh(String oldUrl) throws Exception;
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
    private String currentSource = "";
    private int ioRetry;
    private int runtimeRetry;
    private boolean ffmpegDisabled;
    private UrlRefresher urlRefresher;
    private final android.os.Handler ui = new android.os.Handler(android.os.Looper.getMainLooper());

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
            // 降级时切 OFF，仅用系统 MediaCodec（规避个别扩展解码器初始化抛 IllegalStateException）
            .setExtensionRendererMode(ffmpegDisabled
                ? DefaultRenderersFactory.EXTENSION_RENDERER_MODE_OFF
                : DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON);
        // OkHttp 网络栈：多路 DNS / 连接池 / 连接失败自动换路重试，比 Android HttpURLConnection 更稳
        okhttp3.OkHttpClient okClient = new okhttp3.OkHttpClient.Builder()
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(60, java.util.concurrent.TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build();
        HttpDataSource.Factory http = new OkHttpDataSource.Factory(okClient)
            .setUserAgent("okhttp/3.8.0");
        // DefaultDataSource 同时支持 file:// / content:// 本地文件与 http(s) 网络流：
        // 本地文件曲库走 FileDataSource，网络流走 OkHttp+重试。v0.3.5 曾只挂 HttpDataSource，
        // 导致所有 file:// 本地歌曲被当作 http 打开而报 Malformed URL / 1004。
        DefaultDataSource.Factory dsFactory = new DefaultDataSource.Factory(c, new RetryHttpDataSourceFactory(http));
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
                int code = error.errorCode;
                Throwable cause = error.getCause();
                String causeDesc = causeChain(cause);
                KtvLog.d("player error code=" + code + " msg=" + error.getMessage()
                    + " cause=" + causeDesc + " host=" + hostOf(currentSource)
                    + " ioRetry=" + ioRetry + " runtimeRetry=" + runtimeRetry
                    + " ffmpegDisabled=" + ffmpegDisabled);
                boolean ioErr = code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED
                    || code == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT
                    || code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                    || code == PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE;
                if (ioErr && ioRetry < 3) {
                    ioRetry++;
                    final boolean needRefresh = code == PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS
                        && urlRefresher != null;
                    if (needRefresh) {
                        final String oldUrl = currentSource;
                        new Thread(() -> {
                            String fresh = null;
                            try { fresh = urlRefresher.refresh(oldUrl); } catch (Throwable t) {
                                KtvLog.d("refresh play url failed: " + t);
                            }
                            final String u = fresh;
                            ui.post(() -> retryWithSource(u));
                        }).start();
                    } else {
                        ui.post(() -> retryWithSource(null));
                    }
                    return;
                }
                // 1004 FAILED_RUNTIME_CHECK 及解码器类错误：先重建实例，再降级关闭 FFmpeg 扩展
                boolean decoderErr = code == PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK
                    || (code >= PlaybackException.ERROR_CODE_DECODER_INIT_FAILED
                        && code <= PlaybackException.ERROR_CODE_DECODING_FAILED);
                if (decoderErr && runtimeRetry < 2) {
                    runtimeRetry++;
                    if (runtimeRetry == 2) ffmpegDisabled = true;
                    KtvLog.d("recover decoder/runtime error: rebuild #" + runtimeRetry
                        + " ffmpegDisabled=" + ffmpegDisabled);
                    ui.post(KtvPlayer.this::rebuildAndRetry);
                    return;
                }
                if (listener != null) listener.onError(code, ffmpegDisabled ? 1 : 0);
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
    String backendName() { return ffmpegDisabled ? "exo-system" : "exo-ffmpeg"; }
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
        currentSource = pendingSource;
        ioRetry = 0;
        runtimeRetry = 0;
        ffmpegDisabled = false;
        ExoPlayer e = exo();
        if (e == null) return;
        e.setMediaItem(new MediaItem.Builder().setUri(pendingSource).build());
    }

    /** 1004/解码器异常分级恢复：销毁旧实例重建，第二次降级关闭 FFmpeg 扩展仅用系统 MediaCodec。 */
    private synchronized void rebuildAndRetry() {
        ExoPlayer old = exo;
        exo = null;
        trackSelector = null;
        if (old != null) { try { old.release(); } catch (Throwable ignored) {} }
        preparedFired = false;
        videoW = 0;
        videoH = 0;
        pendingSource = currentSource;
        pendingPrepare = true;
        ExoPlayer e = exo();
        if (e == null) {
            if (listener != null) listener.onError(PlaybackException.ERROR_CODE_FAILED_RUNTIME_CHECK, ffmpegDisabled ? 1 : 0);
            return;
        }
        try { e.setPlayWhenReady(playWhenReady); } catch (Throwable ignored) {}
        KtvLog.d("rebuild exo ok backend=" + backendName() + " host=" + hostOf(currentSource));
    }

    private static String causeChain(Throwable t) {
        if (t == null) return "";
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        for (Throwable cur = t; cur != null && depth < 5; cur = cur.getCause(), depth++) {
            if (depth > 0) sb.append(" <- ");
            sb.append(cur.getClass().getSimpleName());
            if (cur.getMessage() != null) sb.append(":").append(cur.getMessage());
        }
        return sb.toString();
    }

    void setUrlRefresher(UrlRefresher r) { urlRefresher = r; }

    /** 网络抖动自动重试：复用同一播放器，不触发 KtvPage 的失败切歌。 */
    private void retryWithSource(String freshUrl) {
        ExoPlayer e = exo;
        if (e == null) return;
        if (freshUrl != null && !freshUrl.isEmpty()) {
            currentSource = freshUrl;
            pendingSource = freshUrl;
        }
        if (currentSource.isEmpty()) return;
        KtvLog.d("retry playback #" + ioRetry + " host=" + hostOf(currentSource));
        preparedFired = false;
        try { e.stop(); } catch (Throwable ignored) {}
        try { e.clearMediaItems(); } catch (Throwable ignored) {}
        try {
            e.setMediaItem(new MediaItem.Builder().setUri(currentSource).build());
            e.prepare();
            if (playWhenReady) e.setPlayWhenReady(true);
        } catch (Throwable t) {
            KtvLog.d("retry playback failed: " + t);
            if (listener != null) listener.onError(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, 0);
        }
    }

    private static String hostOf(String url) {
        if (url == null || url.isEmpty()) return "";
        try { return new java.net.URL(url).getHost(); } catch (Throwable t) { return "local"; }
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
        try {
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
                        // 轨道归属校验：TrackGroup 必须属于当前 selector 的 mapped track info，
                        // 否则 setOverrideForType 会抛 IllegalArgumentException（触发 1004）。
                        if (!isTrackGroupSupported(g, i)) return false;
                        trackSelector.setParameters(trackSelector.buildUponParameters()
                            .setOverrideForType(new TrackSelectionOverride(tg, i)));
                        return true;
                    }
                    seen++;
                }
            }
        } catch (Throwable t) {
            KtvLog.d("selectAudioTrack failed: " + t);
        }
        return false;
    }

    private boolean isTrackGroupSupported(Tracks.Group g, int trackIndex) {
        MappingTrackSelector.MappedTrackInfo mti = trackSelector.getCurrentMappedTrackInfo();
        if (mti == null) return false;
        TrackGroup target = g.getMediaTrackGroup();
        for (int r = 0; r < mti.getRendererCount(); r++) {
            if (mti.getRendererType(r) != C.TRACK_TYPE_AUDIO) continue;
            androidx.media3.exoplayer.source.TrackGroupArray groups = mti.getTrackGroups(r);
            int gi = groups.indexOf(target);
            if (gi >= 0) {
                int support = mti.getTrackSupport(r, gi, trackIndex);
                return support >= MappingTrackSelector.MappedTrackInfo.RENDERER_SUPPORT_EXCEEDS_CAPABILITIES_TRACKS;
            }
        }
        return false;
    }

    long audioCachedBytes() { return -1L; }
    long audioCachedDuration() { return -1L; }

    /** 网络层重试数据源：CDN 连接抖动时自动重建连接重试，避免单次 IOException 直接判定播放失败。 */
    private static final class RetryHttpDataSourceFactory implements DataSource.Factory {
        private final HttpDataSource.Factory base;
        RetryHttpDataSourceFactory(HttpDataSource.Factory base) { this.base = base; }
        @Override public DataSource createDataSource() { return new RetryHttpDataSource(base); }
    }

    private static final class RetryHttpDataSource implements HttpDataSource {
        private final HttpDataSource.Factory base;
        private final Map<String, String> props = new java.util.HashMap<>();
        private final List<TransferListener> listeners = new ArrayList<>();
        private HttpDataSource delegate;

        RetryHttpDataSource(HttpDataSource.Factory base) { this.base = base; }

        @Override public long open(DataSpec dataSpec) throws HttpDataSourceException {
            HttpDataSourceException last = null;
            for (int i = 0; i < 3; i++) {
                try {
                    delegate = base.createDataSource();
                    for (TransferListener l : listeners) delegate.addTransferListener(l);
                    for (Map.Entry<String, String> e : props.entrySet()) delegate.setRequestProperty(e.getKey(), e.getValue());
                    return delegate.open(dataSpec);
                } catch (HttpDataSourceException e) {
                    last = e;
                    if (e instanceof HttpDataSource.InvalidResponseCodeException) throw e;
                    KtvLog.d("http open fail #" + (i + 1)
                        + " msg=" + e.getMessage() + " host=" + hostOf(dataSpec.uri.toString()));
                    if (i < 2) sleepQuiet(250L * (i + 1));
                }
            }
            throw last != null ? last : new HttpDataSourceException(
                "network open failed", dataSpec, PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED);
        }

        @Override public int read(byte[] buffer, int offset, int length) throws HttpDataSourceException {
            return delegate.read(buffer, offset, length);
        }

        @Override public void close() throws HttpDataSourceException {
            if (delegate != null) delegate.close();
        }

        @Override public android.net.Uri getUri() { return delegate == null ? null : delegate.getUri(); }
        @Override public int getResponseCode() { return delegate == null ? 0 : delegate.getResponseCode(); }
        @Override public Map<String, List<String>> getResponseHeaders() {
            return delegate == null ? java.util.Collections.emptyMap() : delegate.getResponseHeaders();
        }
        @Override public void setRequestProperty(String name, String value) {
            props.put(name, value);
            if (delegate != null) delegate.setRequestProperty(name, value);
        }
        @Override public void clearRequestProperty(String name) {
            props.remove(name);
            if (delegate != null) delegate.clearRequestProperty(name);
        }
        @Override public void clearAllRequestProperties() {
            props.clear();
            if (delegate != null) delegate.clearAllRequestProperties();
        }
        @Override public void addTransferListener(TransferListener transferListener) {
            listeners.add(transferListener);
            if (delegate != null) delegate.addTransferListener(transferListener);
        }

        private static void sleepQuiet(long ms) {
            try { Thread.sleep(ms); } catch (InterruptedException ignored) {}
        }
    }
}
