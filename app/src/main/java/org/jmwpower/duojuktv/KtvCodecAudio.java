package org.jmwpower.duojuktv;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.SystemClock;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 通用音频侧车：用系统 MediaCodec 解码 IJK 没带解码器的音轨
 * （AC3 / EAC3 / DTS / Opus / Vorbis / PCM / WMA 等，取决于机型自带解码器）。
 * 解不出来就报错，由上层换下一种方式，绝不影响画面播放。
 */
final class KtvCodecAudio implements KtvPlayer.AudioSidecar {
    interface Callback {
        void onReady();
        void onError(String reason);
    }

    private final Context ctx;
    private final String url;
    private final int trackOrdinal;
    private final long startMs;
    private final float initialVolume;
    private final int initialTone;
    private final int sessionId;
    private final Callback callback;

    private volatile boolean running = true;
    private volatile boolean released;
    private volatile boolean playing;
    private volatile boolean readyFired;
    private volatile boolean finished;
    private volatile boolean errorFired;
    private volatile long lastActivityAt;
    private volatile AudioTrack track;
    private volatile int sampleRate;
    private volatile int channels;
    private volatile int pcmEncoding = AudioFormat.ENCODING_PCM_16BIT;
    private Thread thread;
    private String lastReason = "";

    KtvCodecAudio(Context ctx, String url, int trackOrdinal, long startMs, float volume, int tone,
                  int sessionId, Callback callback, long durationMs) {
        this.ctx = ctx;
        this.url = url == null ? "" : url;
        this.trackOrdinal = Math.max(0, trackOrdinal);
        this.startMs = Math.max(0L, startMs);
        this.initialVolume = volume;
        this.initialTone = tone;
        this.callback = callback;
        this.sessionId = sessionId;
        this.lastActivityAt = SystemClock.elapsedRealtime();
    }

    public long idleMs() { return SystemClock.elapsedRealtime() - lastActivityAt; }

    public boolean isFinished() { return finished; }

    public int getAudioSessionId() { return sessionId; }

    public void startBuffering() {
        if (thread != null) return;
        thread = new Thread(this::run, "ktv-codec-audio");
        thread.setDaemon(true);
        thread.start();
    }

    public void play() {
        playing = true;
        AudioTrack t = track;
        if (t != null) {
            try { t.play(); } catch (Throwable ignored) {}
        }
    }

    public void pause() {
        playing = false;
        AudioTrack t = track;
        if (t != null) {
            try { t.pause(); } catch (Throwable ignored) {}
        }
    }

    public void setVolume(float v) {
        AudioTrack t = track;
        if (t != null) {
            try { t.setVolume(v); } catch (Throwable ignored) {}
        }
    }

    public void setTone(int step) {
        AudioTrack t = track;
        if (t != null) applyTone(t, step);
    }

    public void release() {
        running = false;
        released = true;
        AudioTrack t = track;
        track = null;
        if (t != null) {
            try { t.pause(); } catch (Throwable ignored) {}
            try { t.stop(); } catch (Throwable ignored) {}
            try { t.release(); } catch (Throwable ignored) {}
        }
        Thread th = thread;
        if (th != null) th.interrupt();
    }

    private void run() {
        String mime = null;
        List<String> candidates = new ArrayList<>();
        // 1) 系统默认解码器（多数设备是硬件解码器）
        candidates.add(null);
        Throwable last = null;
        boolean ok = false;
        for (int i = 0; i < candidates.size(); i++) {
            if (!running || released) break;
            String name = candidates.get(i);
            try {
                ok = decodeWith(name);
                if (ok) break;
                last = new IOException("解码器没有输出：" + (name == null ? "默认" : name));
            } catch (Throwable t) {
                last = t;
                if (!running || released) break;
                KtvLog.d("codec audio attempt fail " + (name == null ? "default" : name) + " " + t);
                if (readyFired) { ok = true; break; } // 已经出过声，中途失败不再从头再来
            }
            // 默认解码器（硬解）不行：再挑系统的纯软件解码器试一遍
            if (mime == null) {
                mime = detectMime();
                if (mime != null && !mime.toLowerCase(Locale.ROOT).startsWith("audio/mpeg")) {
                    try {
                        for (String n : softwareDecoders(mime)) {
                            if (n != null && !n.isEmpty() && !candidates.contains(n)) candidates.add(n);
                        }
                    } catch (Throwable ignored) {}
                }
                if (candidates.size() > 1) {
                    KtvLog.d("codec audio soft fallback mime=" + mime + " candidates=" + candidates.size());
                }
            }
        }
        finished = true;
        if (!ok && running && !released && !readyFired && !errorFired) {
            errorFired = true;
            lastReason = last == null ? "" : String.valueOf(last);
            if (callback != null) callback.onError("系统解码器解不了这条音轨 " + lastReason);
        }
        AudioTrack t = track;
        track = null;
        released = true;
        if (t != null) {
            try { t.stop(); } catch (Throwable ignored) {}
            try { t.release(); } catch (Throwable ignored) {}
        }
    }

    /** 读出要解的音轨 mime（顺便给软解兜底挑解码器用）。 */
    private String detectMime() {
        MediaExtractor ex = null;
        try {
            ex = new MediaExtractor();
            openDataSource(ex);
            List<Integer> audioTracks = new ArrayList<>();
            for (int i = 0; i < ex.getTrackCount(); i++) {
                try {
                    MediaFormat f = ex.getTrackFormat(i);
                    String mime = f == null ? null : f.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/")) audioTracks.add(i);
                } catch (Throwable ignored) {}
            }
            if (audioTracks.isEmpty()) return null;
            int idx = audioTracks.get(Math.min(trackOrdinal, audioTracks.size() - 1));
            MediaFormat fmt = ex.getTrackFormat(idx);
            return fmt == null ? null : fmt.getString(MediaFormat.KEY_MIME);
        } catch (Throwable t) {
            return null;
        } finally {
            try { if (ex != null) ex.release(); } catch (Throwable ignored) {}
        }
    }

    private void openDataSource(MediaExtractor ex) throws IOException {
        if (url.startsWith("http://") || url.startsWith("https://")) {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", "okhttp/3.8.0");
            ex.setDataSource(ctx, Uri.parse(url), headers);
        } else {
            String path = url.startsWith("file://") ? Uri.parse(url).getPath() : url;
            if (path == null) throw new IOException("空文件路径");
            ex.setDataSource(path);
        }
    }

    /** 列出系统里能解这个 mime 的纯软件解码器。 */
    private static List<String> softwareDecoders(String mime) {
        List<String> out = new ArrayList<>();
        if (mime == null || mime.isEmpty()) return out;
        try {
            android.media.MediaCodecList list = new android.media.MediaCodecList(android.media.MediaCodecList.REGULAR_CODECS);
            android.media.MediaCodecInfo[] infos = list.getCodecInfos();
            if (infos == null) return out;
            for (android.media.MediaCodecInfo ci : infos) {
                if (ci == null || ci.isEncoder()) continue;
                boolean supports = false;
                try {
                    String[] types = ci.getSupportedTypes();
                    if (types != null) {
                        for (String t : types) {
                            if (t != null && t.equalsIgnoreCase(mime)) { supports = true; break; }
                        }
                    }
                } catch (Throwable ignored) {}
                if (!supports) continue;
                String name = null;
                try { name = ci.getName(); } catch (Throwable ignored) {}
                if (name == null || name.isEmpty()) continue;
                boolean alias = false;
                try { alias = ci.isAlias(); } catch (Throwable ignored) {}
                if (alias) continue;
                boolean soft;
                try {
                    soft = ci.isSoftwareOnly();
                } catch (Throwable t) {
                    String n = name.toLowerCase(Locale.ROOT);
                    soft = n.startsWith("c2.android.") || n.startsWith("omx.google.") || n.contains("ffmpeg");
                }
                if (soft) out.add(name);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    /**
     * 用指定解码器（null=系统默认）跑一遍解码。
     * 返回 true 表示正常走完且出过声；抛异常表示这次尝试失败，交给下一种解码器。
     */
    private boolean decodeWith(String codecName) throws Exception {
        MediaExtractor ex = null;
        MediaCodec codec = null;
        boolean anyOutput = false;
        try {
            ex = new MediaExtractor();
            openDataSource(ex);
            List<Integer> audioTracks = new ArrayList<>();
            for (int i = 0; i < ex.getTrackCount(); i++) {
                try {
                    MediaFormat f = ex.getTrackFormat(i);
                    String mime = f == null ? null : f.getString(MediaFormat.KEY_MIME);
                    if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/")) audioTracks.add(i);
                } catch (Throwable ignored) {}
            }
            if (audioTracks.isEmpty()) throw new IOException("没有音轨");
            int idx = audioTracks.get(Math.min(trackOrdinal, audioTracks.size() - 1));
            ex.selectTrack(idx);
            MediaFormat fmt = ex.getTrackFormat(idx);
            String mime = fmt.getString(MediaFormat.KEY_MIME);
            if (mime == null || mime.toLowerCase(Locale.ROOT).startsWith("audio/mpeg")) {
                throw new IOException("不是需要 MediaCodec 的音轨：" + mime);
            }
            codec = codecName == null ? MediaCodec.createDecoderByType(mime) : MediaCodec.createByCodecName(codecName);
            if (codec == null) throw new IOException("设备没有该音频解码器：" + mime);
            codec.configure(fmt, null, null, 0);
            codec.start();
            if (startMs > 0) {
                try { ex.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC); } catch (Throwable ignored) {}
            }
            boolean inputDone = false;
            MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
            while (running && !released) {
                if (!inputDone) {
                    int inIdx = codec.dequeueInputBuffer(8000L);
                    if (inIdx >= 0) {
                        ByteBuffer ib = codec.getInputBuffer(inIdx);
                        int size = ib == null ? -1 : ex.readSampleData(ib, 0);
                        if (size < 0) {
                            codec.queueInputBuffer(inIdx, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
                            inputDone = true;
                        } else {
                            long pts = ex.getSampleTime();
                            codec.queueInputBuffer(inIdx, 0, size, Math.max(0L, pts), 0);
                            try { ex.advance(); } catch (Throwable ignored) {}
                        }
                    }
                }
                int outIdx = codec.dequeueOutputBuffer(info, 8000L);
                if (outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    MediaFormat of = codec.getOutputFormat();
                    sampleRate = of.getInteger(MediaFormat.KEY_SAMPLE_RATE, sampleRate);
                    channels = of.getInteger(MediaFormat.KEY_CHANNEL_COUNT, channels);
                    if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) {
                        pcmEncoding = of.getInteger(MediaFormat.KEY_PCM_ENCODING, pcmEncoding);
                    }
                    continue;
                }
                if (outIdx >= 0) {
                    if (info.size > 0) {
                        ByteBuffer ob = codec.getOutputBuffer(outIdx);
                        if (ob != null) {
                            ob.position(info.offset);
                            ob.limit(info.offset + info.size);
                            if (track == null) ensureTrack();
                            if (track != null) writePcm(ob, info.size);
                            anyOutput = true;
                        }
                    }
                    boolean eos = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    try { codec.releaseOutputBuffer(outIdx, false); } catch (Throwable ignored) {}
                    if (eos) break;
                } else if (outIdx == MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (inputDone && SystemClock.elapsedRealtime() - lastActivityAt > 5000L) break;
                }
                if (!running || released) break;
            }
            return anyOutput || readyFired;
        } finally {
            try { if (codec != null) { codec.stop(); codec.release(); } } catch (Throwable ignored) {}
            try { if (ex != null) ex.release(); } catch (Throwable ignored) {}
        }
    }


    private void ensureTrack() {
        if (sampleRate <= 0) sampleRate = 44100;
        if (channels <= 0) channels = 2;
        AudioTrack at = createTrack(sampleRate, channels, pcmEncoding);
        track = at;
        try { at.setVolume(initialVolume); } catch (Throwable ignored) {}
        applyTone(at, initialTone);
        if (playing) {
            try { at.play(); } catch (Throwable ignored) {}
        }
    }

    private void writePcm(ByteBuffer ob, int size) {
        AudioTrack at = track;
        if (at == null) return;
        try {
            if (pcmEncoding == AudioFormat.ENCODING_PCM_FLOAT) {
                int n = size / 4;
                float[] fb = new float[n];
                ob.order(ByteOrder.nativeOrder()).asFloatBuffer().get(fb, 0, n);
                short[] sb = new short[n];
                for (int i = 0; i < n; i++) {
                    float v = Math.max(-1f, Math.min(1f, fb[i]));
                    sb[i] = (short) (v * 32767f);
                }
                at.write(sb, 0, n, AudioTrack.WRITE_BLOCKING);
            } else {
                int n = size / 2;
                short[] sb = new short[n];
                ob.order(ByteOrder.nativeOrder()).asShortBuffer().get(sb, 0, n);
                at.write(sb, 0, n, AudioTrack.WRITE_BLOCKING);
            }
            lastActivityAt = SystemClock.elapsedRealtime();
            if (!readyFired) {
                readyFired = true;
                if (callback != null) callback.onReady();
            }
        } catch (Throwable t) {
            if (running && !released) {
                lastReason = String.valueOf(t);
                KtvLog.d("codec audio write fail " + t);
            }
        }
    }

    private AudioTrack createTrack(int rate, int ch, int encoding) {
        int mask = ch <= 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int bytesPerSample = encoding == AudioFormat.ENCODING_PCM_FLOAT ? 4 : 2;
        int min = AudioTrack.getMinBufferSize(rate, mask,
            encoding == AudioFormat.ENCODING_PCM_FLOAT ? AudioFormat.ENCODING_PCM_FLOAT : AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, rate * Math.max(1, Math.min(ch, 2)) * bytesPerSample / 2);
        AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();
        AudioFormat fmt = new AudioFormat.Builder()
            .setEncoding(encoding == AudioFormat.ENCODING_PCM_FLOAT
                ? AudioFormat.ENCODING_PCM_FLOAT : AudioFormat.ENCODING_PCM_16BIT)
            .setSampleRate(rate)
            .setChannelMask(mask)
            .build();
        AudioTrack.Builder b = new AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(buf)
            .setTransferMode(AudioTrack.MODE_STREAM);
        if (sessionId != 0) {
            try { b.setSessionId(sessionId); } catch (Throwable ignored) {}
        }
        try {
            return b.build();
        } catch (Throwable first) {
            AudioTrack.Builder b2 = new AudioTrack.Builder()
                .setAudioAttributes(attrs)
                .setAudioFormat(fmt)
                .setBufferSizeInBytes(buf)
                .setTransferMode(AudioTrack.MODE_STREAM);
            return b2.build();
        }
    }

    private void applyTone(AudioTrack at, int step) {
        try {
            PlaybackParams pp = at.getPlaybackParams();
            pp.setSpeed(1f);
            pp.setPitch((float) Math.pow(2.0, step / 12.0));
            at.setPlaybackParams(pp);
        } catch (Throwable ignored) {}
    }
}
