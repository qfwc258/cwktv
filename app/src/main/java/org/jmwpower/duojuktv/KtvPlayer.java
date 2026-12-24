package org.jmwpower.duojuktv;

import android.content.Context;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.os.PowerManager;
import android.view.Surface;
import com.fongmi.vodplus.module.NativeLibraries;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import tv.danmaku.ijk.media.player.IjkMediaPlayer;
import tv.danmaku.ijk.media.player.misc.IMediaFormat;
import tv.danmaku.ijk.media.player.misc.ITrackInfo;

final class KtvPlayer {
    interface Listener {
        void onPrepared();
        void onVideoSizeChanged(int w, int h);
        void onCompletion();
        void onError(int what, int extra);
        default void onAudioSidecarError(String reason) {}
    }

    /** 音频侧车（主播放器解不了的音轨，交给它软解并单独输出）。 */
    interface AudioSidecar {
        void startBuffering();
        void play();
        void pause();
        void setVolume(float v);
        void setTone(int step);
        void release();
        long idleMs();
        boolean isFinished();
        int getAudioSessionId();
    }

    static final int SIDECAR_NONE = 0;
    static final int SIDECAR_MPEG = 1;
    static final int SIDECAR_CODEC = 2;

    private static final int FFP_PROP_FLOAT_PLAYBACK_PITCH = 10008;
    private static Method pitchMethod;

    private final MediaPlayer mp;
    private final IjkMediaPlayer ijk;
    private final KtvExo exo;
    private Listener listener;
    private int tone;
    private boolean mpAlternateTrack;
    private final android.os.Handler audioMain = new android.os.Handler(android.os.Looper.getMainLooper());
    private Context sidecarContext;
    private AudioSidecar sidecar;
    private int sidecarKind = SIDECAR_NONE;
    private int sidecarOrdinal;
    private String sidecarSource = "";
    private int sidecarSessionId;
    private int sidecarSeq;
    private boolean sidecarReady;
    private boolean sidecarWantPlay;
    private Runnable sidecarWatch;
    private int sidecarWatchSeq;
    private Runnable pendingSidecarSeek;
    private long lastSeekAt;
    private float volume = 1f;
    private static final long SIDECAR_READY_TIMEOUT_MS = 4500L;
    private static final long SIDECAR_STALL_MS = 5000L;

    static KtvPlayer create() {
        return create(false);
    }

    static KtvPlayer create(boolean systemPlayer) {
        if (systemPlayer) return new KtvPlayer(new MediaPlayer());
        try {
            IjkMediaPlayer p = new IjkMediaPlayer(KtvPlayer::loadNative);
            return new KtvPlayer(p);
        } catch (Throwable ignored) {
            return new KtvPlayer(new MediaPlayer());
        }
    }

    static KtvPlayer createExo(Context ctx) {
        try {
            KtvExo e = KtvExo.open(ctx);
            if (e == null) {
                KtvLog.d("createExo null");
                return null;
            }
            return new KtvPlayer(e);
        } catch (Throwable t) {
            KtvLog.d("createExo fail " + t);
            return null;
        }
    }

    private static void loadNative(String name) {
        try {
            NativeLibraries.loadLibrary(name);
        } catch (Throwable t) {
            java.io.File dir = Core.env == null ? null : Core.env.nativeDirectory();
            java.io.File f = dir == null ? null : new java.io.File(dir, System.mapLibraryName(name));
            if (f != null && f.isFile()) {
                System.load(f.getAbsolutePath());
            } else {
                UnsatisfiedLinkError e = new UnsatisfiedLinkError("无法加载原生库 " + name + "：" + t.getMessage());
                e.initCause(t);
                throw e;
            }
        }
    }

    private KtvPlayer(IjkMediaPlayer p) {
        ijk = p;
        mp = null;
        exo = null;
        setupIjk();
    }

    private KtvPlayer(MediaPlayer p) {
        ijk = null;
        mp = p;
        exo = null;
        setupMp();
    }

    private KtvPlayer(KtvExo e) {
        ijk = null;
        mp = null;
        exo = e;
        exo.callback = new KtvExo.Callback() {
            public void onPrepared() { if (listener != null) listener.onPrepared(); }
            public void onCompletion() { if (listener != null) listener.onCompletion(); }
            public void onError(int what, int extra) { if (listener != null) listener.onError(what, extra); }
            public void onVideoSizeChanged(int w, int h) { if (listener != null) listener.onVideoSizeChanged(w, h); }
        };
    }

    boolean isIjk() { return ijk != null; }

    boolean isExo() { return exo != null; }

    boolean isMpBackend() { return mp != null; }

    String backendName() {
        return exo != null ? "exo" : (ijk != null ? "ijk" : "media");
    }

    void setListener(Listener l) { listener = l; }

    boolean hasSidecar() { return sidecarKind != SIDECAR_NONE; }

    int sidecarKind() { return sidecarKind; }

    /**
     * 启动音频侧车：主播放器立刻静音，侧车就绪后由侧车出声；
     * 侧车失败时自动恢复主播放器音量，绝不影响画面。
     */
    boolean startSidecar(Context ctx, int ordinal, int kind, boolean playNow) {
        if ((ijk == null && mp == null) || (kind != SIDECAR_MPEG && kind != SIDECAR_CODEC)) return false;
        if (ctx != null) sidecarContext = ctx;
        if (sidecarContext == null) return false;
        long pos = Math.max(0L, getCurrentPosition());
        cancelSidecarWatch();
        releaseSidecar();
        sidecarKind = kind;
        sidecarOrdinal = Math.max(0, ordinal);
        sidecarWantPlay = playNow;
        ensureSidecarSession();
        muteMain();
        final int seq = ++sidecarSeq;
        long dur = getDuration();
        if (kind == SIDECAR_MPEG) {
            KtvMp2Audio a = new KtvMp2Audio(sidecarContext, sidecarSource, sidecarOrdinal, pos, volume, tone,
                sidecarSessionId, new KtvMp2Audio.Callback() {
                    public void onReady() { onSidecarReady(seq); }
                    public void onError(String reason) { onSidecarError(seq, reason); }
                }, dur);
            sidecar = a;
        } else {
            KtvCodecAudio a = new KtvCodecAudio(sidecarContext, sidecarSource, sidecarOrdinal, pos, volume, tone,
                sidecarSessionId, new KtvCodecAudio.Callback() {
                    public void onReady() { onSidecarReady(seq); }
                    public void onError(String reason) { onSidecarError(seq, reason); }
                }, dur);
            sidecar = a;
        }
        sidecarReady = false;
        sidecar.startBuffering();
        armSidecarWatch();
        KtvLog.d("sidecar start kind=" + kind + " ord=" + sidecarOrdinal + " pos=" + pos + " play=" + playNow);
        return true;
    }

    private void onSidecarReady(final int seq) {
        audioMain.post(() -> {
            if (seq != sidecarSeq || sidecar == null) return;
            sidecarReady = true;
            cancelSidecarWatch();
            if (sidecarWantPlay) {
                try { sidecar.play(); } catch (Throwable ignored) {}
            }
            KtvLog.d("sidecar ready kind=" + sidecarKind + " ord=" + sidecarOrdinal);
        });
    }

    private void onSidecarError(final int seq, final String reason) {
        audioMain.post(() -> {
            if (seq != sidecarSeq) return;
            KtvLog.d("sidecar error " + reason);
            failSidecar(reason);
        });
    }

    private void armSidecarWatch() {
        cancelSidecarWatch();
        final int seq = ++sidecarWatchSeq;
        sidecarWatch = () -> {
            if (seq != sidecarWatchSeq) return;
            if (sidecarKind != SIDECAR_NONE && !sidecarReady) {
                KtvLog.d("sidecar ready timeout kind=" + sidecarKind);
                failSidecar("音频解码启动超时");
            }
        };
        audioMain.postDelayed(sidecarWatch, SIDECAR_READY_TIMEOUT_MS);
    }

    private void cancelSidecarWatch() {
        if (sidecarWatch != null) audioMain.removeCallbacks(sidecarWatch);
        sidecarWatch = null;
        sidecarWatchSeq++;
    }

    private void releaseSidecar() {
        sidecarSeq++;
        sidecarReady = false;
        AudioSidecar s = sidecar;
        sidecar = null;
        if (s != null) {
            try { s.release(); } catch (Throwable ignored) {}
        }
    }

    private void failSidecar(String reason) {
        cancelSidecarWatch();
        releaseSidecar();
        sidecarKind = SIDECAR_NONE;
        sidecarWantPlay = false;
        unmuteMain();
        if (listener != null) listener.onAudioSidecarError(reason);
    }

    /** 放弃侧车并恢复主播放器音量（画面继续，不再折腾）。 */
    void stopSidecarAndUnmute() {
        cancelSidecarWatch();
        if (pendingSidecarSeek != null) { audioMain.removeCallbacks(pendingSidecarSeek); pendingSidecarSeek = null; }
        releaseSidecar();
        sidecarKind = SIDECAR_NONE;
        sidecarWantPlay = false;
        unmuteMain();
    }

    private void muteMain() {
        try {
            if (ijk != null) ijk.setVolume(0f, 0f);
            else if (mp != null) mp.setVolume(0f, 0f);
        } catch (Throwable ignored) {}
    }

    private void unmuteMain() {
        try {
            if (ijk != null) ijk.setVolume(volume, volume);
            else if (mp != null) mp.setVolume(volume, volume);
        } catch (Throwable ignored) {}
    }

    private void ensureSidecarSession() {
        if (sidecarSessionId != 0 || sidecarContext == null) return;
        try {
            android.media.AudioManager am = (android.media.AudioManager) sidecarContext.getSystemService(Context.AUDIO_SERVICE);
            if (am != null) sidecarSessionId = am.generateAudioSessionId();
        } catch (Throwable ignored) {}
    }

    /** 侧车播放中是否已经很久没有任何解码输出（卡死）。 */
    boolean sidecarStalled() {
        if (sidecarKind == SIDECAR_NONE || sidecar == null || !sidecarWantPlay || !sidecarReady) return false;
        if (sidecar.isFinished()) return false;
        return sidecar.idleMs() > SIDECAR_STALL_MS;
    }

    private void setupIjk() {
        ijk.setOnPreparedListener(p -> { if (listener != null) listener.onPrepared(); });
        ijk.setOnCompletionListener(p -> { if (listener != null) listener.onCompletion(); });
        ijk.setOnErrorListener((p, what, extra) -> {
            if (listener != null) listener.onError(what, extra);
            return true;
        });
        ijk.setOnVideoSizeChangedListener((p, w, h, sarNum, sarDen) -> {
            if (listener != null) listener.onVideoSizeChanged(w, h);
        });
    }

    private void setupMp() {
        mp.setOnPreparedListener(p -> { if (listener != null) listener.onPrepared(); });
        mp.setOnCompletionListener(p -> { if (listener != null) listener.onCompletion(); });
        mp.setOnErrorListener((p, what, extra) -> {
            if (listener != null) listener.onError(what, extra);
            return true;
        });
        mp.setOnVideoSizeChangedListener((p, w, h) -> {
            if (listener != null) listener.onVideoSizeChanged(w, h);
        });
    }

    void configure(Context ctx) {
        if (exo != null) { exo.configure(ctx); return; }
        if (ijk != null) {
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "start-on-prepared", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_CODEC, "skip_loop_filter", 48L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "sync-type", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "framedrop", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "opensles", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "soundtouch", 1L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "overlay-format", IjkMediaPlayer.SDL_FCC_RV16);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "packet-buffering", 1L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "max-buffer-size", 6291456L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "http-detect-range-support", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "analyzemaxduration", 100L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_FORMAT, "probesize", 1048576L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-all-videos", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-auto-rotate", 0L);
            ijk.setOption(IjkMediaPlayer.OPT_CATEGORY_PLAYER, "mediacodec-handle-resolution-change", 0L);
            try { ijk.setAudioStreamType(android.media.AudioManager.STREAM_MUSIC); } catch (Throwable ignored) {}
            try { ijk.setScreenOnWhilePlaying(true); } catch (Throwable ignored) {}
            applyIjkTone();
        } else {
            try {
                mp.setAudioAttributes(new android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                    .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MOVIE).build());
            } catch (Throwable ignored) {}
            try { mp.setWakeMode(ctx, PowerManager.PARTIAL_WAKE_LOCK); } catch (Throwable ignored) {}
        }
    }

    void reset() {
        stopSidecarAndUnmute();
        sidecarContext = null;
        sidecarSource = "";
        sidecarOrdinal = 0;
        sidecarSessionId = 0;
        if (exo != null) { exo.reset(); return; }
        if (ijk != null) {
            try { ijk.reset(); } catch (Throwable ignored) {}
        } else {
            try { mp.reset(); } catch (Throwable ignored) {}
        }
        mpAlternateTrack = false;
    }

    void release() {
        stopSidecarAndUnmute();
        if (exo != null) { exo.release(); return; }
        if (ijk != null) {
            try { ijk.reset(); } catch (Throwable ignored) {}
            try { ijk.release(); } catch (Throwable ignored) {}
        } else {
            try { mp.reset(); } catch (Throwable ignored) {}
            try { mp.release(); } catch (Throwable ignored) {}
        }
    }

    void setSurface(Surface s) {
        if (exo != null) { exo.setSurface(s); return; }
        if (ijk != null) {
            try { ijk.setSurface(s); } catch (Throwable ignored) {}
        } else {
            try { mp.setSurface(s); } catch (Throwable ignored) {}
        }
    }

    void setDataSource(String source) throws java.io.IOException {
        sidecarSource = source == null ? "" : source;
        if (exo != null) { exo.setDataSource(source); return; }
        if (ijk != null) {
            ijk.setDataSource(source);
        } else {
            mp.setDataSource(source);
        }
    }

    void prepareAsync() {
        if (exo != null) {
            try {
                exo.prepareAsync();
            } catch (Exception e) {
                throw new IllegalStateException(e.getMessage(), e);
            }
            return;
        }
        if (ijk != null) ijk.prepareAsync(); else mp.prepareAsync();
    }

    void start() {
        if (exo != null) { exo.start(); return; }
        if (sidecarKind != SIDECAR_NONE) {
            sidecarWantPlay = true;
            if (sidecarReady && sidecar != null) {
                try { sidecar.play(); } catch (Throwable ignored) {}
            }
            // 画面立刻开始，不等音频侧车
            if (ijk != null) ijk.start(); else if (mp != null) mp.start();
            return;
        }
        if (ijk != null) ijk.start(); else mp.start();
    }

    void pause() {
        if (exo != null) { exo.pause(); return; }
        if (sidecarKind != SIDECAR_NONE) {
            sidecarWantPlay = false;
            if (sidecar != null) {
                try { sidecar.pause(); } catch (Throwable ignored) {}
            }
            if (ijk != null) ijk.pause(); else if (mp != null) mp.pause();
            return;
        }
        if (ijk != null) ijk.pause(); else mp.pause();
    }

    void seekTo(long ms) {
        if (exo != null) { exo.seekTo(ms); return; }
        if (ijk != null) ijk.seekTo(ms); else if (mp != null) mp.seekTo((int) Math.max(0L, Math.min(Integer.MAX_VALUE, ms)));
        if (sidecarKind != SIDECAR_NONE) {
            // 拖进度条会连续触发 seek，这里防抖：停手 350ms 后才重开侧车，避免疯狂建连接
            lastSeekAt = android.os.SystemClock.uptimeMillis();
            if (pendingSidecarSeek != null) audioMain.removeCallbacks(pendingSidecarSeek);
            pendingSidecarSeek = () -> {
                pendingSidecarSeek = null;
                if (sidecarKind == SIDECAR_NONE) return;
                if (android.os.SystemClock.uptimeMillis() - lastSeekAt < 300) return;
                startSidecar(sidecarContext, sidecarOrdinal, sidecarKind, sidecarWantPlay || isPlaying());
            };
            audioMain.postDelayed(pendingSidecarSeek, 350);
        }
    }

    boolean isPlaying() {
        try {
            if (exo != null) return exo.isPlaying();
            if (ijk != null) return ijk.isPlaying();
            return mp.isPlaying();
        } catch (Throwable t) {
            return false;
        }
    }

    long getCurrentPosition() {
        try {
            if (exo != null) return exo.getCurrentPosition();
            if (ijk != null) return Math.max(0L, ijk.getCurrentPosition());
            return Math.max(0L, mp.getCurrentPosition());
        } catch (Throwable t) {
            return 0L;
        }
    }

    long getDuration() {
        try {
            if (exo != null) return exo.getDuration();
            if (ijk != null) return Math.max(0L, ijk.getDuration());
            long d = mp.getDuration();
            return d > 0 ? d : 0L;
        } catch (Throwable t) {
            return 0L;
        }
    }

    int getVideoWidth() {
        try {
            if (exo != null) return exo.getVideoWidth();
            if (ijk != null) return ijk.getVideoWidth();
            return mp.getVideoWidth();
        } catch (Throwable t) {
            return 0;
        }
    }

    int getVideoHeight() {
        try {
            if (exo != null) return exo.getVideoHeight();
            if (ijk != null) return ijk.getVideoHeight();
            return mp.getVideoHeight();
        } catch (Throwable t) {
            return 0;
        }
    }

    void setVolume(float left, float right) {
        volume = (left + right) / 2f;
        try {
            if (exo != null) { exo.setVolume(left, right); return; }
            if (sidecarKind != SIDECAR_NONE) {
                if (sidecar != null) sidecar.setVolume(volume);
                if (ijk != null) ijk.setVolume(0f, 0f);
                if (mp != null) mp.setVolume(0f, 0f);
            } else if (ijk != null) {
                ijk.setVolume(left, right);
            } else {
                mp.setVolume(left, right);
            }
        } catch (Throwable ignored) {}
    }

    int getAudioSessionId() {
        try {
            if (sidecarKind != SIDECAR_NONE) return sidecarSessionId;
            if (exo != null) return exo.getAudioSessionId();
            if (ijk != null) return ijk.getAudioSessionId();
            return mp.getAudioSessionId();
        } catch (Throwable t) {
            return 0;
        }
    }

    void setTone(int step) {
        tone = step;
        if (sidecar != null) sidecar.setTone(step);
        if (exo != null) { exo.setTone(step); return; }
        if (ijk != null) {
            applyIjkTone();
            return;
        }
        if (mp == null) return;
        try {
            float pitch = (float) Math.pow(2.0, step / 12.0);
            PlaybackParams pp = mp.getPlaybackParams();
            pp.setSpeed(1f);
            pp.setPitch(pitch);
            mp.setPlaybackParams(pp);
        } catch (Throwable ignored) {}
    }

    private void applyIjkTone() {
        if (ijk == null) return;
        try {
            if (pitchMethod == null) {
                Method m = IjkMediaPlayer.class.getDeclaredMethod("_setPropertyFloat", int.class, float.class);
                m.setAccessible(true);
                pitchMethod = m;
            }
            float pitch = (float) Math.pow(2.0, tone / 12.0);
            pitchMethod.invoke(ijk, FFP_PROP_FLOAT_PLAYBACK_PITCH, pitch);
        } catch (Throwable ignored) {}
    }

    private int[] audioIndices() {
        List<Integer> out = new ArrayList<>();
        try {
            if (ijk != null) {
                ITrackInfo[] infos = ijk.getTrackInfo();
                if (infos != null) for (int i = 0; i < infos.length; i++) {
                    ITrackInfo info = infos[i];
                    if (info == null) continue;
                    boolean audio = info.getTrackType() == ITrackInfo.MEDIA_TRACK_TYPE_AUDIO;
                    if (!audio) {
                        try {
                            IMediaFormat format = info.getFormat();
                            String mime = format == null ? null : format.getString(IMediaFormat.KEY_MIME);
                            audio = mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/");
                        } catch (Throwable ignored) {}
                    }
                    if (audio) out.add(i);
                }
            } else {
                MediaPlayer.TrackInfo[] infos = mp.getTrackInfo();
                if (infos != null) for (int i = 0; i < infos.length; i++) {
                    MediaPlayer.TrackInfo info = infos[i];
                    if (info == null) continue;
                    boolean audio = info.getTrackType() == MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO;
                    if (!audio) {
                        try {
                            android.media.MediaFormat format = info.getFormat();
                            String mime = format == null ? null : format.getString(android.media.MediaFormat.KEY_MIME);
                            audio = mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/");
                        } catch (Throwable ignored) {}
                    }
                    if (audio) out.add(i);
                }
            }
        } catch (Throwable ignored) {}
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
        return arr;
    }

    int audioTrackCount() {
        if (exo != null) return exo.audioTrackCount();
        return audioIndices().length;
    }

    String audioCodecInfo() {
        if (exo != null) return "exo";
        if (ijk == null) return "?";
        try {
            Method m = IjkMediaPlayer.class.getDeclaredMethod("_getAudioCodecInfo");
            m.setAccessible(true);
            Object v = m.invoke(ijk);
            return v == null ? "" : String.valueOf(v);
        } catch (Throwable t) {
            return "?";
        }
    }

    long audioCachedBytes() {
        try {
            return ijk != null ? ijk.getAudioCachedBytes() : -1L;
        } catch (Throwable t) {
            return -1L;
        }
    }

    long audioCachedDuration() {
        try {
            return ijk != null ? ijk.getAudioCachedDuration() : -1L;
        } catch (Throwable t) {
            return -1L;
        }
    }

    int selectedAudioTrackIndex() {
        try {
            if (ijk != null) return ijk.getSelectedTrack(ITrackInfo.MEDIA_TRACK_TYPE_AUDIO);
            return mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO);
        } catch (Throwable t) {
            return -2;
        }
    }

    boolean selectAudioTrack(boolean original) {
        if (exo != null) return exo.selectAudioTrack(original);
        if (ijk == null && mp == null) return false;
        int n = audioTrackCount();
        int wantOrdinal = original ? 0 : 1;
        if (sidecarKind != SIDECAR_NONE) {
            if (n > 0) wantOrdinal = Math.max(0, Math.min(wantOrdinal, n - 1));
            if (wantOrdinal != sidecarOrdinal && sidecarContext != null) {
                startSidecar(sidecarContext, wantOrdinal, sidecarKind, sidecarWantPlay || isPlaying());
            }
            return true;
        }
        int[] audio = audioIndices();
        if (audio.length == 0) return false;
        int target = audio[Math.min(wantOrdinal, audio.length - 1)];
        try {
            if (selectedAudioTrackIndex() != target) {
                if (ijk != null) ijk.selectTrack(target);
                else mp.selectTrack(target);
            }
            mpAlternateTrack = mp != null && !original && audio.length > 1;
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
