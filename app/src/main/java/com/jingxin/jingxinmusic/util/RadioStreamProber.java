package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

import android.util.Log;

import com.jingxin.jingxinmusic.model.Song;

/**
 * 电台流首包探测器（主动测速）
 *
 * 对列表电台并发 GET 流地址，connect+首字节到达计为起播延迟近似值；读到 2KB 即断。
 * 原则：并发≤4、失败不重试、HLS(.m3u8) 跳过（首包只是 m3u8 文本，不代表真实起播）。
 * 流量：每台约 2-4KB。
 */
public final class RadioStreamProber {

    private static final String TAG = "RadioStreamProber";
    private static final int MAX_CONCURRENT = 4;
    private static final int CONNECT_TIMEOUT = 4000;
    private static final int READ_TIMEOUT = 5000;
    public static final long MS_SKIP_HLS = -2L;   // 非渐进流，跳过
    public static final long MS_FAILED = -1L;     // 连不上/超时

    /** 全部探测完成后回调（探测线程）；results: uuid → 首包ms / -1 / -2 */
    public interface Callback { void onProbesDone(Map<String, Long> results); }

    private RadioStreamProber() {}

    /**
     * 批量探测：对 stations 逐台 probeOnce，结果写 metrics store，完成后回调
     * @param stations 待测电台（取 Song.filePath 的 uuid 段与 audioUrl）
     */
    public static void probeAll(Context ctx, List<Song> stations, Callback cb) {
        if (stations == null || stations.isEmpty()) { cb.onProbesDone(new HashMap<>()); return; }
        RadioMetricsStore store = RadioMetricsStore.get(ctx);
        ExecutorService pool = Executors.newFixedThreadPool(MAX_CONCURRENT);
        AtomicInteger remain = new AtomicInteger(stations.size());
        Map<String, Long> results = new HashMap<>();
        for (Song s : stations) {
            final String uuid = uuidOf(s);
            final String url = s.audioUrl;
            if (uuid.isEmpty() || url == null || url.isEmpty()) {
                if (remain.decrementAndGet() == 0) done(pool, results, cb);
                continue;
            }
            pool.execute(() -> {
                long ms = probeOnce(url);
                synchronized (results) {
                    if (ms > 0) { store.recordDelay(uuid, (int) ms); results.put(uuid, ms); }
                    else if (ms == MS_FAILED) results.put(uuid, MS_FAILED);
                    // HLS 跳过不入库（探测值没有意义，等真实播放来测）
                }
                if (remain.decrementAndGet() == 0) done(pool, results, cb);
            });
        }
    }

    private static void done(ExecutorService pool, Map<String, Long> results, Callback cb) {
        pool.shutdown();
        try { cb.onProbesDone(results); } catch (Exception e) { Log.w(TAG, "探测回调异常: " + e.getMessage()); }
    }

    /** 单台首包探测；>0=成功ms，-1=失败，-2=HLS跳过 */
    public static long probeOnce(String url) {
        if (url == null || url.isEmpty()) return MS_FAILED;
        String lower = url.toLowerCase();
        int q = lower.indexOf('?');
        String pathOnly = q > 0 ? lower.substring(0, q) : lower;
        if (pathOnly.contains(".m3u8")) return MS_SKIP_HLS;
        long t0 = android.os.SystemClock.elapsedRealtime();
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT);
            conn.setReadTimeout(READ_TIMEOUT);
            conn.setInstanceFollowRedirects(true);
            conn.setRequestProperty("User-Agent",
                    "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/120.0 Safari/537.36");
            InputStream in = conn.getInputStream();
            byte[] buf = new byte[2048];
            int total = 0, n;
            while (total < buf.length && (n = in.read(buf, total, buf.length - total)) > 0) {
                total += n;
                if (total > 0) break; // 首字节已到，读第一个返回块即可断
            }
            if (total <= 0) return MS_FAILED;
            long ms = android.os.SystemClock.elapsedRealtime() - t0;
            return ms > 60_000 ? MS_FAILED : ms;
        } catch (Exception e) {
            return MS_FAILED;
        } finally {
            if (conn != null) try { conn.disconnect(); } catch (Exception ignored) {}
        }
    }

    /** 当前网络为 WiFi（流量计费网络不自动探测） */
    public static boolean isWifi(Context ctx) {
        try {
            ConnectivityManager cm = (ConnectivityManager) ctx.getSystemService(Context.CONNECTIVITY_SERVICE);
            Network n = cm.getActiveNetwork();
            if (n == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(n);
            return caps != null && caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI);
        } catch (Exception e) {
            return false;
        }
    }

    private static String uuidOf(Song s) {
        String fp = s != null ? s.filePath : null;
        return fp != null && fp.startsWith("radio://") ? fp.substring(7) : "";
    }
}
