package org.jmwpower.duojuktv;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.PowerManager;
import android.view.Surface;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 系统 MediaPlayer 单轨播放器：由系统 MediaCodec 统一解码音频（MP2 / MP3 / AAC / FLAC /
 * AC3 / DTS 等，取决于机型支持），音画同步由系统保证，不再需要 IJK + 音频侧车双轨。
 */
final class KtvPlayer {
    interface Listener {
        void onPrepared();
        void onVideoSizeChanged(int w, int h);
        void onCompletion();
        void onError(int what, int extra);
    }

    private final MediaPlayer mp;
    private Listener listener;
    private int tone;
    private Context ctx;
    private float volume = 1f;

    static KtvPlayer create() {
        return new KtvPlayer(new MediaPlayer());
    }

    static KtvPlayer create(boolean systemPlayer) {
        return new KtvPlayer(new MediaPlayer());
    }

    private KtvPlayer(MediaPlayer p) {
        mp = p;
        setupMp();
    }

    boolean isIjk() { return false; }

    String backendName() { return "media"; }

    void setListener(Listener l) { listener = l; }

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

    void configure(Context context) {
        ctx = context;
        try {
            mp.setAudioAttributes(new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC).build());
        } catch (Throwable ignored) {}
        try { mp.setWakeMode(context, PowerManager.PARTIAL_WAKE_LOCK); } catch (Throwable ignored) {}
        applyMpTone();
    }

    void reset() {
        try { mp.reset(); } catch (Throwable ignored) {}
    }

    void release() {
        try { mp.reset(); } catch (Throwable ignored) {}
        try { mp.release(); } catch (Throwable ignored) {}
    }

    void setSurface(Surface s) {
        try { mp.setSurface(s); } catch (Throwable ignored) {}
    }

    void setDataSource(String source) throws java.io.IOException {
        if (source == null || source.isEmpty()) throw new java.io.IOException("空播放地址");
        if (source.startsWith("http://") || source.startsWith("https://")) {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", "okhttp/3.8.0");
            if (ctx != null) {
                try {
                    mp.setDataSource(ctx, Uri.parse(source), headers);
                    return;
                } catch (Throwable t) {
                    // 部分 URI 形式不支持带 header 的重载，退回普通地址
                }
            }
        }
        mp.setDataSource(source);
    }

    void prepareAsync() {
        mp.prepareAsync();
    }

    void start() {
        mp.start();
    }

    void pause() {
        mp.pause();
    }

    void seekTo(long ms) {
        mp.seekTo((int) Math.max(0L, Math.min(Integer.MAX_VALUE, ms)));
    }

    boolean isPlaying() {
        try { return mp.isPlaying(); } catch (Throwable t) { return false; }
    }

    long getCurrentPosition() {
        try { return Math.max(0L, mp.getCurrentPosition()); } catch (Throwable t) { return 0L; }
    }

    long getDuration() {
        try {
            long d = mp.getDuration();
            return d > 0 ? d : 0L;
        } catch (Throwable t) { return 0L; }
    }

    int getVideoWidth() {
        try { return mp.getVideoWidth(); } catch (Throwable t) { return 0; }
    }

    int getVideoHeight() {
        try { return mp.getVideoHeight(); } catch (Throwable t) { return 0; }
    }

    void setVolume(float left, float right) {
        volume = (left + right) / 2f;
        try { mp.setVolume(left, right); } catch (Throwable ignored) {}
    }

    int getAudioSessionId() {
        try { return mp.getAudioSessionId(); } catch (Throwable t) { return 0; }
    }

    void setTone(int step) {
        tone = step;
        applyMpTone();
    }

    private void applyMpTone() {
        try {
            PlaybackParams pp;
            try { pp = mp.getPlaybackParams(); } catch (Throwable t) { pp = null; }
            if (pp == null) pp = new PlaybackParams();
            pp.setSpeed(1f);
            pp.setPitch((float) Math.pow(2.0, tone / 12.0));
            mp.setPlaybackParams(pp);
        } catch (Throwable ignored) {}
    }

    private int[] audioIndices() {
        List<Integer> out = new ArrayList<>();
        try {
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
        } catch (Throwable ignored) {}
        int[] arr = new int[out.size()];
        for (int i = 0; i < arr.length; i++) arr[i] = out.get(i);
        return arr;
    }

    int audioTrackCount() {
        return audioIndices().length;
    }

    String audioCodecInfo() {
        return "media";
    }

    int selectedAudioTrackIndex() {
        try { return mp.getSelectedTrack(MediaPlayer.TrackInfo.MEDIA_TRACK_TYPE_AUDIO); }
        catch (Throwable t) { return -2; }
    }

    boolean selectAudioTrack(boolean original) {
        int[] audio = audioIndices();
        if (audio.length == 0) return false;
        int wantOrdinal = original ? 0 : 1;
        int target = audio[Math.min(wantOrdinal, audio.length - 1)];
        try {
            if (selectedAudioTrackIndex() != target) mp.selectTrack(target);
            return true;
        } catch (Throwable t) {
            return false;
        }
    }
}
