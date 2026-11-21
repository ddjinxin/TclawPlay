package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.media.audiofx.Visualizer;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.SystemClock;
import android.util.Log;

import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;

/**
 * 电台质量指标本地存储（单一事实源）
 *
 * 主键 = Radio Browser stationuuid（Song.filePath 去掉 "radio://" 前缀）
 * 每台记录：{d=起播延迟ms, dn=延迟样本数, l=响度dB, ln=响度样本数}
 *
 * 数据来源两条：
 * - 被动：Service 在 STATE_READY 时记 prepare→READY 耗时（真实体验值，优先级最高）
 * - 主动：startLoudnessSampling 临时 Visualizer 采 8×~1s 窗口中位 RMS
 *
 * 写盘：HandlerThread 异步 + 500ms 防抖合并；读：内存直读（构造时同步加载一次小文件）
 */
public class RadioMetricsStore {

    private static final String TAG = "RadioMetricsStore";
    private static final String FILE_NAME = "radio_metrics.json";
    private static final long SAVE_DEBOUNCE_MS = 500;

    // ===== 响度采样参数（临时 Visualizer，与频谱引擎互不干扰）=====
    private static final int LOUD_WARMUP_MS = 3000;   // 跳过起播缓冲/淡入段
    private static final int LOUD_WINDOWS = 8;        // 采 8 个 ~1s 窗口取中位
    private static final int LOUD_FRAMES_PER_WINDOW = 50; // 近似 1s（默认捕获率 ~50fps）
    private static final float LOUD_SILENCE_RMS = 2.5f;   // 静音/静默窗口判定（8bit 域）
    private static final float LOUD_FULL_SCALE = 128f;    // 8bit 满摆幅参照

    /** 采样期间的"仍是这台在播"校验（Service 提供，防切台后写脏数据） */
    public interface CurrentChecker { boolean isCurrent(); }

    private static volatile RadioMetricsStore sInstance;

    private final File file;
    private final JSONObject data = new JSONObject();
    private final Handler ioHandler;
    private final Runnable saveTask = this::saveNow;
    private final Object samplerLock = new Object();
    private volatile Visualizer sampler;
    private volatile int samplerGen = 0;

    private RadioMetricsStore(Context ctx) {
        file = new File(ctx.getFilesDir(), FILE_NAME);
        HandlerThread t = new HandlerThread("radio_metrics");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        t.start();
        ioHandler = new Handler(t.getLooper());
        loadSync();
    }

    public static RadioMetricsStore get(Context ctx) {
        if (sInstance == null) {
            synchronized (RadioMetricsStore.class) {
                if (sInstance == null) sInstance = new RadioMetricsStore(ctx.getApplicationContext());
            }
        }
        return sInstance;
    }

    // ========== 读写指标 ==========

    /** 记一次起播延迟（指数平滑 d=(d*3+x)/4，样本数自增）；探测为 4 路并发，全入口同步 */
    public synchronized void recordDelay(String uuid, int ms) {
        if (uuid == null || uuid.isEmpty() || ms <= 0 || ms > 60_000) return;
        JSONObject o = entry(uuid);
        int d = o.optInt("d", -1), dn = o.optInt("dn", 0);
        int nd = d > 0 ? (d * 3 + ms) / 4 : ms;
        put(o, "d", nd); put(o, "dn", dn + 1);
        scheduleSave();
    }

    /** 已记录的起播延迟；未测返回 null */
    public synchronized Integer getDelay(String uuid) {
        if (uuid == null) return null;
        JSONObject o = entryReadOnly(uuid);
        return o != null && o.optInt("dn", 0) > 0 && o.optInt("d", 0) > 0 ? o.optInt("d") : null;
    }

    /** 记一台响度（dB，8bit 满摆幅参照的中位窗值） */
    public synchronized void recordLoud(String uuid, float db) {
        if (uuid == null || uuid.isEmpty() || Float.isNaN(db) || db < -90f || db > 0f) return;
        JSONObject o = entry(uuid);
        put(o, "l", (double) db); put(o, "ln", o.optInt("ln", 0) + 1);
        scheduleSave();
    }

    /** 已记录响度；未测返回 null */
    public synchronized Float getLoud(String uuid) {
        if (uuid == null) return null;
        JSONObject o = entryReadOnly(uuid);
        if (o == null) return null;
        double v = o.optDouble("l", Double.NaN);
        return Double.isNaN(v) ? null : (float) v;
    }

    /** 全库响度中位数（均衡目标）；样本 <3 台返回 null（不足不启用） */
    public synchronized Float medianTargetLoudDb() {
        List<Float> vals = new ArrayList<>();
        Iterator<String> it = data.keys();
        while (it.hasNext()) {
            JSONObject e = data.optJSONObject(it.next());
            double v = e != null ? e.optDouble("l", Double.NaN) : Double.NaN;
            if (!Double.isNaN(v)) vals.add((float) v);
        }
        if (vals.size() < 3) return null;
        Collections.sort(vals);
        return vals.get(vals.size() / 2);
    }

    // ========== 响度采样（临时 Visualizer，独立于频谱开关）==========

    /**
     * 对当前电台启动响度采样：预热 3s 后按窗口收 RMS 中位，凑 8 个有效窗口
     * 取中位写库后自动停止。构造失败（RECORD_AUDIO 未授/被占）静默放弃。
     * @param sessionId ExoPlayer 当前音频会话
     * @param uuid 电台主键
     * @param checker 切台守卫；不满足时立即放弃不写库
     */
    public void startLoudnessSampling(int sessionId, String uuid, CurrentChecker checker) {
        if (sessionId <= 0 || checker == null) return;
        stopLoudnessSampling();
        final int gen = ++samplerGen;
        final Visualizer v;
        try {
            v = new Visualizer(sessionId);
            v.setCaptureSize(1024);
        } catch (Throwable t) {
            Log.w(TAG, "响度采样器构造失败（权限或占用）: " + t.getMessage());
            return;
        }
        sampler = v;
        final long startAt = SystemClock.elapsedRealtime();
        final List<Double> winFrames = new ArrayList<>();   // 当前窗口帧 RMS
        final List<Double> winMedians = new ArrayList<>();  // 已收窗口中位
        v.setDataCaptureListener(new Visualizer.OnDataCaptureListener() {
            @Override public void onWaveFormDataCapture(Visualizer vv, byte[] w, int rate) {
                if (gen != samplerGen) return; // 已被新请求顶替
                if (!checker.isCurrent()) { stopLoudnessSampling(gen); return; }
                long t = SystemClock.elapsedRealtime();
                if (t - startAt < LOUD_WARMUP_MS) return;
                double rms = 0;
                for (byte b : w) rms += (double) b * b;
                rms = Math.sqrt(rms / w.length);
                synchronized (winFrames) { winFrames.add(rms); }
                int frames;
                synchronized (winFrames) { frames = winFrames.size(); }
                if (frames >= LOUD_FRAMES_PER_WINDOW) {
                    double med = median(winFrames);
                    synchronized (winFrames) { winFrames.clear(); }
                    if (med > LOUD_SILENCE_RMS) winMedians.add(med);
                    if (winMedians.size() >= LOUD_WINDOWS) {
                        final float db = (float) (20d * Math.log10(median(winMedians) / LOUD_FULL_SCALE));
                        // 写库与释放在 IO 线程做，避免占捕获线程
                        ioHandler.post(() -> {
                            if (gen == samplerGen) {
                                stopLoudnessSampling(gen);
                                recordLoud(uuid, db);
                            }
                        });
                    }
                }
            }
            @Override public void onFftDataCapture(Visualizer vv, byte[] fft, int rate) {}
        }, Visualizer.getMaxCaptureRate(), true, false);
        try {
            v.setEnabled(true);
        } catch (Throwable t) {
            Log.w(TAG, "响度采样启动失败: " + t.getMessage());
            stopLoudnessSampling(gen);
        }
    }

    /** 停止当前采样（代际不匹配时忽略） */
    public void stopLoudnessSampling() { stopLoudnessSampling(samplerGen); }

    private void stopLoudnessSampling(int gen) {
        synchronized (samplerLock) {
            if (gen != samplerGen) return;
            Visualizer v = sampler;
            sampler = null;
            if (v != null) {
                try { v.setEnabled(false); } catch (Throwable ignored) {}
                try { v.release(); } catch (Throwable ignored) {}
            }
        }
    }

    private static double median(List<Double> list) {
        if (list.isEmpty()) return 0;
        List<Double> c = new ArrayList<>(list);
        Collections.sort(c);
        return c.get(c.size() / 2);
    }

    // ========== 内部存取与落盘 ==========

    private JSONObject entry(String uuid) {
        JSONObject o = data.optJSONObject(uuid);
        if (o == null) { o = new JSONObject(); put(data, uuid, o); }
        return o;
    }

    private JSONObject entryReadOnly(String uuid) { return data.optJSONObject(uuid); }

    private void put(JSONObject o, String k, Object v) {
        try { o.put(k, v); } catch (Exception ignored) {}
    }

    private void scheduleSave() {
        ioHandler.removeCallbacks(saveTask);
        ioHandler.postDelayed(saveTask, SAVE_DEBOUNCE_MS);
    }

    private void saveNow() {
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(data.toString().getBytes("UTF-8"));
        } catch (Exception e) {
            Log.w(TAG, "指标写盘失败: " + e.getMessage());
        }
    }

    private void loadSync() {
        if (!file.exists()) return;
        try (FileInputStream fis = new FileInputStream(file)) {
            byte[] buf = new byte[(int) file.length()];
            int n = fis.read(buf);
            if (n > 0) {
                JSONObject o = new JSONObject(new String(buf, 0, n, "UTF-8"));
                Iterator<String> it = o.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    JSONObject e = o.optJSONObject(k);
                    if (e != null) data.put(k, e);
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "指标读取失败（忽略旧文件）: " + e.getMessage());
        }
    }
}
