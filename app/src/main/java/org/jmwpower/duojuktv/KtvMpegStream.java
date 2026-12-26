package org.jmwpower.duojuktv;

import android.content.Context;
import android.net.Uri;
import java.io.BufferedInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/**
 * 从任意容器（MKV/MP4/MPEG-PS/裸流）里按帧同步挑出 MPEG 音频（MP1/MP2/MP3）帧。
 *
 * 系统 MediaExtractor 在很多机型上不认识 MKV 里的 MP2 音轨（A_MPEG/L2），
 * 直接喂原始字节又会被视频数据淹没，所以这里自己按帧头同步 + 帧长校验挑帧，
 * 只把校验通过的音频帧交给 JLayer 解码。
 */
final class KtvMpegStream extends InputStream {
    private static final int WIN_SIZE = 192 * 1024;
    private static final int[] BR_L1_V1 = {0, 32, 64, 96, 128, 160, 192, 224, 256, 288, 320, 352, 384, 416, 448};
    private static final int[] BR_L2_V1 = {0, 32, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320, 384};
    private static final int[] BR_L3_V1 = {0, 32, 40, 48, 56, 64, 80, 96, 112, 128, 160, 192, 224, 256, 320};
    private static final int[] BR_L1_V2 = {0, 32, 48, 56, 64, 80, 96, 112, 128, 144, 160, 176, 192, 224, 256};
    private static final int[] BR_L23_V2 = {0, 8, 16, 24, 32, 40, 48, 56, 64, 80, 96, 112, 128, 144, 160};
    private static final int[] SR_V1 = {44100, 48000, 32000};
    private static final int[] SR_V2 = {22050, 24000, 16000};
    private static final int[] SR_V25 = {11025, 12000, 8000};

    private final Context ctx;
    private final String url;
    private InputStream in;
    private HttpURLConnection conn;
    private long totalBytes = -1;
    private long basePos;
    private final byte[] win = new byte[WIN_SIZE];
    private int winLen;
    private int winStart;
    private int scan;
    private boolean eof;
    private final byte[] frame = new byte[8192];
    private int frameLen;
    private int framePos;
    private int sampleRate;
    private int channels;
    private int layer;
    private int version;
    private int bitrate;

    KtvMpegStream(Context ctx, String url) throws IOException {
        this(ctx, url, 0L);
    }

    KtvMpegStream(Context ctx, String url, long startByte) throws IOException {
        this.ctx = ctx;
        this.url = url == null ? "" : url;
        open(startByte);
    }

    long totalBytes() { return totalBytes; }
    int sampleRate() { return sampleRate; }
    int channels() { return channels; }
    int layer() { return layer; }
    int bitrateKbps() { return bitrate; }

    /** 已经扫描到下一个音频帧之前的绝对字节位置。 */
    long position() { return basePos + winStart; }

    /** 底层原始流已经扫描过的字节数（用于限制探测范围，避免无音频文件被整段读完）。 */
    long scannedBytes() { return basePos + scan; }

    private void open(long offset) throws IOException {
        closeQuietly();
        winLen = winStart = scan = 0;
        eof = false;
        if (url.startsWith("http://") || url.startsWith("https://")) {
            HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
            c.setConnectTimeout(15000);
            c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", "okhttp/3.8.0");
            c.setRequestProperty("Accept-Encoding", "identity");
            c.setInstanceFollowRedirects(true);
            if (offset > 0) c.setRequestProperty("Range", "bytes=" + offset + "-");
            int code = c.getResponseCode();
            if (code != HttpURLConnection.HTTP_OK && code != 206) {
                c.disconnect();
                throw new IOException("HTTP " + code);
            }
            long len = c.getContentLengthLong();
            if (code == 206) {
                totalBytes = len > 0 ? offset + len : -1;
                basePos = offset;
            } else {
                totalBytes = len;
                basePos = 0;
            }
            conn = c;
            in = new BufferedInputStream(c.getInputStream(), 64 * 1024);
            if (code == 200 && offset > 0) skipFully(offset);
        } else {
            String path = url.startsWith("file://") ? Uri.parse(url).getPath() : url;
            if (path == null || path.isEmpty()) throw new IOException("空文件路径");
            File f = new File(path);
            totalBytes = f.length();
            FileInputStream fis = new FileInputStream(f);
            basePos = 0;
            in = new BufferedInputStream(fis, 64 * 1024);
            if (offset > 0) skipFully(offset);
        }
    }

    /** 按字节位置重新定位（用于拖动进度/侧车重启）。 */
    void seekTo(long bytePos) throws IOException {
        if (bytePos < 0) bytePos = 0;
        open(bytePos);
    }

    private void skipFully(long n) throws IOException {
        long left = n;
        while (left > 0) {
            long skipped = in.skip(left);
            if (skipped <= 0) {
                if (in.read() < 0) return;
                skipped = 1;
            }
            left -= skipped;
        }
        basePos += n;
    }

    private void closeQuietly() {
        try { if (in != null) in.close(); } catch (Throwable ignored) {}
        in = null;
        try { if (conn != null) conn.disconnect(); } catch (Throwable ignored) {}
        conn = null;
    }

    @Override
    public void close() {
        closeQuietly();
    }

    @Override
    public int read() throws IOException {
        if (!ensureFrame()) return -1;
        return frame[framePos++] & 0xff;
    }

    @Override
    public int read(byte[] b, int off, int len) throws IOException {
        if (b == null) throw new NullPointerException();
        if (off < 0 || len < 0 || off + len > b.length) throw new IndexOutOfBoundsException();
        if (len == 0) return 0;
        int total = 0;
        while (total < len) {
            if (!ensureFrame()) break;
            int n = Math.min(len - total, frameLen - framePos);
            System.arraycopy(frame, framePos, b, off + total, n);
            framePos += n;
            total += n;
        }
        return total > 0 ? total : -1;
    }

    private boolean ensureFrame() throws IOException {
        if (framePos < frameLen) return true;
        framePos = frameLen = 0;
        while (running() && nextFrame()) {
            if (frameLen > 0) return true;
        }
        return false;
    }

    private boolean running() { return true; }

    /** 在窗口里找一帧通过校验的 MPEG 音频帧，放进 frame[]。 */
    private boolean nextFrame() throws IOException {
        while (true) {
            if (winLen - scan < 4) {
                if (!fillMore()) {
                    // 到结尾：把剩余能凑成一帧的也放出去
                    if (winLen - scan >= 24) {
                        int[] info = new int[6];
                        int len = parseHeader(win, scan, info);
                        if (len > 0 && scan + len <= winLen) {
                            emit(len);
                            return true;
                        }
                    }
                    return false;
                }
                continue;
            }
            int[] info = new int[6];
            int len = parseHeader(win, scan, info);
            if (len < 0) { scan++; continue; }
            if (winLen - scan < len + 4) {
                if (!fillMore()) {
                    if (winLen - scan >= len) { emit(len); return true; }
                    scan++;
                    continue;
                }
                continue;
            }
            int nextLen = parseHeader(win, scan + len, new int[6]);
            if (nextLen < 0 || nextLen > 8192) { scan++; continue; }
            sampleRate = info[0];
            channels = info[1];
            layer = info[2];
            version = info[3];
            bitrate = info[4];
            emit(len);
            return true;
        }
    }

    private void emit(int len) {
        System.arraycopy(win, scan, frame, 0, len);
        frameLen = len;
        framePos = 0;
        scan += len;
        winStart = scan;
    }

    /** 读更多数据；窗口满了就把已扫描过的部分丢掉。返回是否读到了新数据。 */
    private boolean fillMore() throws IOException {
        if (eof) return false;
        if (winStart > 0) {
            int keep = winLen - winStart;
            System.arraycopy(win, winStart, win, 0, keep);
            winLen = keep;
            scan -= winStart;
            if (scan < 0) scan = 0;
            winStart = 0;
        }
        if (winLen >= WIN_SIZE) {
            // 保留尾部 8KB 供跨块帧继续校验
            int keep = 8192;
            int from = Math.max(0, winLen - keep);
            System.arraycopy(win, from, win, 0, winLen - from);
            winLen -= from;
            scan = Math.max(0, scan - from);
            if (winLen >= WIN_SIZE) { scan++; return true; }
        }
        int n = 0;
        for (int tries = 0; tries < 3 && n == 0; tries++) {
            n = in.read(win, winLen, WIN_SIZE - winLen);
        }
        if (n <= 0) {
            eof = true;
            return false;
        }
        winLen += n;
        return true;
    }

    /**
     * 解析 MPEG 音频帧头。
     * out: [0]=采样率 [1]=声道数 [2]=层号(1/2/3) [3]=版本(1/2/25) [4]=码率kbps
     * 返回帧字节长度，非法返回 -1。
     */
    static int parseHeader(byte[] b, int i, int[] out) {
        if (i < 0 || i + 3 >= b.length) return -1;
        int b0 = b[i] & 0xff;
        int b1 = b[i + 1] & 0xff;
        int b2 = b[i + 2] & 0xff;
        int b3 = b[i + 3] & 0xff;
        if (b0 != 0xff || (b1 & 0xe0) != 0xe0) return -1;
        int verBits = (b1 >> 3) & 3;
        if (verBits == 1) return -1;
        int layerBits = (b1 >> 1) & 3;
        if (layerBits == 0) return -1;
        int layerNum = 4 - layerBits;
        int brIdx = (b2 >> 4) & 0x0f;
        if (brIdx == 0 || brIdx == 15) return -1;
        int srIdx = (b2 >> 2) & 3;
        if (srIdx == 3) return -1;
        int padding = (b2 >> 1) & 1;
        int versionNum = verBits == 3 ? 1 : (verBits == 2 ? 2 : 25);
        int br;
        if (versionNum == 1) {
            br = layerNum == 1 ? BR_L1_V1[brIdx] : (layerNum == 2 ? BR_L2_V1[brIdx] : BR_L3_V1[brIdx]);
        } else {
            br = layerNum == 1 ? BR_L1_V2[brIdx] : BR_L23_V2[brIdx];
        }
        int sr = versionNum == 1 ? SR_V1[srIdx] : (versionNum == 2 ? SR_V2[srIdx] : SR_V25[srIdx]);
        if (br <= 0 || sr <= 0) return -1;
        int len;
        if (layerNum == 1) {
            len = (12 * br * 1000 / sr + padding) * 4;
        } else if (layerNum == 3 && versionNum != 1) {
            len = 72 * br * 1000 / sr + padding;
        } else {
            len = 144 * br * 1000 / sr + padding;
        }
        if (len < 24 || len > 4096) return -1;
        if (out != null && out.length >= 5) {
            out[0] = sr;
            out[1] = ((b3 >> 6) & 3) == 3 ? 1 : 2;
            out[2] = layerNum;
            out[3] = versionNum;
            out[4] = br;
        }
        return len;
    }
}
