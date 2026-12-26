package org.jmwpower.duojuktv;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioTrack;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.PlaybackParams;
import android.net.Uri;
import android.os.SystemClock;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

/**
 * MPEG 音频（MP1/MP2/MP3）软解侧车：JLayer 解码 + AudioTrack 输出。
 *
 * 取数据两条路：
 *  1) 系统 MediaExtractor 能认出音轨就直接取包（快，MP3/MKV 常见）；
 *  2) 认不出来（很多机型不认识 MKV 里的 MP2）就用 KtvMpegStream 自己扫帧，
 *     不依赖系统解封装器，MP2 一定能出声音。
 */
final class KtvMp2Audio implements KtvPlayer.AudioSidecar {
    interface Callback {
        void onReady();
        void onError(String reason);
    }

    private final Context ctx;
    private final String url;
    private final int trackOrdinal;
    private final long startMs;
    private final long durationMs;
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
    private MediaExtractor extractor;
    private volatile KtvMpegStream rawStream;
    private Thread thread;
    private String lastReason = "";

    KtvMp2Audio(Context ctx, String url, int trackOrdinal, long startMs, float volume, int tone,
                int sessionId, Callback callback, long durationMs) {
        this.ctx = ctx;
        this.url = url == null ? "" : url;
        this.trackOrdinal = Math.max(0, trackOrdinal);
        this.startMs = Math.max(0L, startMs);
        this.durationMs = Math.max(0L, durationMs);
        this.initialVolume = volume;
        this.initialTone = tone;
        this.callback = callback;
        this.sessionId = sessionId;
        this.lastActivityAt = SystemClock.elapsedRealtime();
    }

    public long idleMs() {
        return SystemClock.elapsedRealtime() - lastActivityAt;
    }

    public boolean isFinished() { return finished; }

    public int getAudioSessionId() { return sessionId; }

    public void startBuffering() {
        if (thread != null) return;
        thread = new Thread(this::run, "ktv-mpeg-audio");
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
        KtvMpegStream rs = rawStream;
        rawStream = null;
        if (rs != null) {
            try { rs.close(); } catch (Throwable ignored) {}
        }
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
        boolean decoded = false;
        try {
            decoded = decodeFromExtractor();
        } catch (Throwable t) {
            if (running && !released) KtvLog.d("mpeg extractor path fail " + t);
        }
        if (!decoded && running && !released && !readyFired) {
            KtvLog.d("mpeg extractor no frame, fallback raw scan");
            AudioTrack old = track;
            track = null;
            if (old != null) {
                try { old.stop(); } catch (Throwable ignored) {}
                try { old.release(); } catch (Throwable ignored) {}
            }
            try {
                decodeFromRaw();
            } catch (Throwable t) {
                if (running && !released) {
                    KtvLog.d("mpeg raw path fail " + t);
                    lastReason = String.valueOf(t);
                }
            }
        }
        finished = true;
        if (running && !released && !readyFired && !errorFired) {
            errorFired = true;
            KtvLog.d("mpeg audio ended without any decoded frame " + lastReason);
            if (callback != null) callback.onError("音频轨无法解码（没有可解码的 MPEG 音频帧）");
        }
        AudioTrack t = track;
        track = null;
        released = true;
        if (t != null) {
            try { t.stop(); } catch (Throwable ignored) {}
            try { t.release(); } catch (Throwable ignored) {}
        }
    }

    private boolean decodeFromExtractor() throws Exception {
        MediaExtractor ex = new MediaExtractor();
        extractor = ex;
        if (url.startsWith("http://") || url.startsWith("https://")) {
            Map<String, String> headers = new HashMap<>();
            headers.put("User-Agent", "okhttp/3.8.0");
            ex.setDataSource(ctx, Uri.parse(url), headers);
        } else {
            String path = url.startsWith("file://") ? Uri.parse(url).getPath() : url;
            if (path == null) throw new IOException("空文件路径");
            ex.setDataSource(path);
        }
        List<Integer> audioTracks = new ArrayList<>();
        for (int i = 0; i < ex.getTrackCount(); i++) {
            try {
                MediaFormat f = ex.getTrackFormat(i);
                String mime = f == null ? null : f.getString(MediaFormat.KEY_MIME);
                if (mime != null && mime.toLowerCase(Locale.ROOT).startsWith("audio/")) audioTracks.add(i);
            } catch (Throwable ignored) {}
        }
        if (audioTracks.isEmpty()) throw new IOException("没有音轨");
        int selected = audioTracks.get(Math.min(trackOrdinal, audioTracks.size() - 1));
        ex.selectTrack(selected);
        if (startMs > 0) {
            try { ex.seekTo(startMs * 1000L, MediaExtractor.SEEK_TO_CLOSEST_SYNC); } catch (Throwable ignored) {}
        }
        ExtractorInputStream in = new ExtractorInputStream(ex, selected);
        boolean ok = decodeStream(in);
        try { ex.release(); } catch (Throwable ignored) {}
        extractor = null;
        return ok;
    }

    private void decodeFromRaw() throws Exception {
        KtvMpegStream st = new KtvMpegStream(ctx, url);
        rawStream = st;
        long total = st.totalBytes();
        if (startMs > 0 && durationMs > 0 && total > 0) {
            long offset = (long) (total * (double) startMs / durationMs);
            if (offset > total - 4096) offset = Math.max(0, total - 4096);
            if (offset > 0) st.seekTo(offset);
        }
        decodeStream(st);
        try { st.close(); } catch (Throwable ignored) {}
    }

    /** 用 JLayer 解一段 MPEG 字节流；返回是否真的解出了 PCM。 */
    private boolean decodeStream(InputStream rawIn) {
        Bitstream bs = null;
        try {
            bs = new Bitstream(new BufferedInputStream(rawIn, 64 * 1024));
            Decoder dec = new Decoder();
            boolean gotAny = false;
            while (running && !released) {
                Header header;
                try {
                    header = bs.readFrame();
                } catch (Throwable t) {
                    KtvLog.d("mpeg read frame fail " + t);
                    break;
                }
                if (header == null) break;
                lastActivityAt = SystemClock.elapsedRealtime();
                SampleBuffer sb;
                try {
                    sb = (SampleBuffer) dec.decodeFrame(header, bs);
                } catch (Throwable t) {
                    try { bs.closeFrame(); } catch (Throwable ignored) {}
                    continue;
                }
                if (sb == null) {
                    try { bs.closeFrame(); } catch (Throwable ignored) {}
                    continue;
                }
                if (track == null) {
                    if (!running || released) break;
                    int rate = sb.getSampleFrequency();
                    int ch = sb.getChannelCount();
                    if (rate <= 0 || ch <= 0) {
                        try { bs.closeFrame(); } catch (Throwable ignored) {}
                        continue;
                    }
                    sampleRate = rate;
                    channels = ch;
                    AudioTrack at = createTrack(rate, ch);
                    track = at;
                    lastActivityAt = SystemClock.elapsedRealtime();
                    try { at.setVolume(initialVolume); } catch (Throwable ignored) {}
                    applyTone(at, initialTone);
                    if (playing) {
                        try { at.play(); } catch (Throwable ignored) {}
                    }
                }
                int len = sb.getBufferLength();
                if (len > 0) {
                    short[] pcm = sb.getBuffer();
                    try {
                        track.write(pcm, 0, len, AudioTrack.WRITE_BLOCKING);
                        lastActivityAt = SystemClock.elapsedRealtime();
                    } catch (Throwable t) {
                        if (!running) break;
                        lastReason = String.valueOf(t);
                        break;
                    }
                    gotAny = true;
                    if (!readyFired) {
                        readyFired = true;
                        if (callback != null) callback.onReady();
                    }
                }
                try { bs.closeFrame(); } catch (Throwable ignored) {}
            }
            return gotAny;
        } finally {
            try { if (bs != null) bs.close(); } catch (Throwable ignored) {}
        }
    }

    private AudioTrack createTrack(int rate, int ch) {
        int mask = ch <= 1 ? AudioFormat.CHANNEL_OUT_MONO : AudioFormat.CHANNEL_OUT_STEREO;
        int min = AudioTrack.getMinBufferSize(rate, mask, AudioFormat.ENCODING_PCM_16BIT);
        int buf = Math.max(min, rate * Math.max(1, Math.min(ch, 2))); // 约 0.5 秒
        AudioAttributes attrs = new AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build();
        AudioFormat fmt = new AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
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
            KtvLog.d("mpeg createTrack retry without session " + first);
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

    long positionMs() {
        AudioTrack t = track;
        int rate = sampleRate;
        if (t == null || rate <= 0) return startMs;
        try {
            return startMs + t.getPlaybackHeadPosition() * 1000L / rate;
        } catch (Throwable ignored) {
            return startMs;
        }
    }

    private static final class ExtractorInputStream extends InputStream {
        private final MediaExtractor ex;
        private final int trackIndex;
        private final ByteBuffer buf = ByteBuffer.allocate(1 << 16);
        private int pos;
        private int len;
        private boolean eof;

        ExtractorInputStream(MediaExtractor ex, int trackIndex) {
            this.ex = ex;
            this.trackIndex = trackIndex;
        }

        @Override
        public int read() throws IOException {
            if (!more()) return -1;
            return buf.get(pos++) & 0xff;
        }

        @Override
        public int read(byte[] b, int off, int length) throws IOException {
            if (b == null) throw new NullPointerException();
            if (off < 0 || length < 0 || off + length > b.length) throw new IndexOutOfBoundsException();
            if (length == 0) return 0;
            int total = 0;
            while (total < length) {
                if (!more()) break;
                int n = Math.min(length - total, len - pos);
                buf.position(pos);
                buf.get(b, off + total, n);
                pos += n;
                total += n;
            }
            return total > 0 ? total : -1;
        }

        private boolean more() throws IOException {
            while (pos >= len) {
                if (eof) return false;
                buf.clear();
                int size = ex.readSampleData(buf, 0);
                int track = ex.getSampleTrackIndex();
                long time = ex.getSampleTime();
                try { ex.advance(); } catch (Throwable ignored) {}
                if (size > 0 && (track == trackIndex || track < 0)) {
                    len = size;
                    pos = 0;
                    buf.limit(size);
                    return true;
                }
                if (size < 0 && time < 0) {
                    eof = true;
                    return false;
                }
            }
            return true;
        }
    }
}
