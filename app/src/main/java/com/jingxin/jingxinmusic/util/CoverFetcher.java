package com.jingxin.jingxinmusic.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.media.MediaMetadataRetriever;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 封面获取工具类
 * 主来源：在线音乐封面搜索 API
 * 备用来源：备用在线封面源
 */
public class CoverFetcher {
    private static final String TAG = "CoverFetcher";

    /** 在线取图小池：网格/轮播预载/播放页并发请求需同时消化；单线程时一首歌
     *  最多 6 次尝试×超时+间隔独占队列一分钟以上，后到格子长期挂耳机图标 */
    private static final ExecutorService executor = Executors.newFixedThreadPool(3);

    /** 在线源单次失败后的重试间隔：原 3 秒在列表密集请求时把队列堵死 */
    private static final long RETRY_DELAY_MS = 1000;
    
    /**
     * 封面获取回调接口
     */
    public interface CoverCallback {
        void onCoverFetched(Bitmap coverBitmap);
        void onError(String errorMessage);
    }
    
    /**
     * 搜索并获取歌曲封面
     * 主来源：酷狗（重试3次）
     * 备用来源：网易云
     */
    public static void fetchCover(String songTitle, String artistName, CoverCallback callback) {
        executor.execute(() -> {
            // 转存资源名清洗：论坛水印/编号前缀/格式注记等杂质会毒化搜索词
            String cleanTitle = cleanTitleForSearch(songTitle);
            // 1. 酷狗搜索（重试3次，只用歌名搜索以扩大匹配范围）
            Bitmap bitmap = fetchFromKugou(cleanTitle, cleanTitle, 3);
            if (bitmap != null) {
                callback.onCoverFetched(bitmap);
                return;
            }
            
            // 2. 网易云备用
            bitmap = fetchFromNetease(songTitle, artistName);
            if (bitmap != null) {
                callback.onCoverFetched(bitmap);
                return;
            }
            
            callback.onError("所有封面源均失败");
        });
    }
    
    /**
     * 网络转存音乐文件名的搜索清洗：
     * - 【xxx】全角/半角[xxx]注记（论坛水印、品质、年份）
     * - (xxx)格式/码率注记（如 (Flac)(320kbps)）
     * - 前导编号 "01." "01 -" "Track 01"
     * - 尾随 ".flac"/".mp3" 等中缀
     * 清洗后为空则回退原标题（搜不到总比搜错好）
     */
    public static String cleanTitleForSearch(String title) {
        if (title == null) return null;
        try {
            String t = title.trim();
            // 扩展名出现在名字任意位置（"xx.(Flac).flac"）
            t = EXT_PATTERN.matcher(t).replaceAll(" ");
            // 全/半角方括号注记（论坛水印等）
            t = BRACKET_PATTERN.matcher(t).replaceAll(" ");
            // 圆括号内的品质/格式注记
            t = QUALITY_PATTERN.matcher(t).replaceAll(" ");
            // 前导编号 "01." "01 -" "Track 03-"
            t = LEADING_NUM_PATTERN.matcher(t).replaceFirst("");
            // 多余空白
            t = WHITESPACE_PATTERN.matcher(t).replaceAll(" ").trim();
            return t.isEmpty() ? title : t;
        } catch (Exception e) {
            // 正则任何意外都不能影响播放链路（曾因 (?U) 标志在 Android ICU 上抛错崩溃）
            return title;
        }
    }

    private static final java.util.regex.Pattern EXT_PATTERN = java.util.regex.Pattern.compile(
            "(?i)\\.(mp3|flac|wav|ape|m4a|aac|ogg|opus|wma|alac|dts)\\b");
    private static final java.util.regex.Pattern BRACKET_PATTERN = java.util.regex.Pattern.compile(
            "【[^】]*】|\\[[^\\]]*\\]");
    private static final java.util.regex.Pattern QUALITY_PATTERN = java.util.regex.Pattern.compile(
            "(?i)\\((?:flac|ape|wav|mp3|320kbps|192kbps|sq|hq|24bit|16bit|44\\.1khz|48khz|96khz)\\)");
    private static final java.util.regex.Pattern LEADING_NUM_PATTERN = java.util.regex.Pattern.compile(
            "^\\s*(?:track\\s*)?\\d{1,3}\\s*[-—.·]\\s*");
    private static final java.util.regex.Pattern WHITESPACE_PATTERN = java.util.regex.Pattern.compile(
            "\\s+");

    /**
     * 从酷狗获取封面（支持重试）
     */
    private static Bitmap fetchWithRetry(Callable<String> urlSupplier, String sourceName, int maxRetries) {
        for (int retry = 0; retry < maxRetries; retry++) {
            try {
                String coverUrl = urlSupplier.call();
                if (coverUrl == null || coverUrl.isEmpty()) {
                    Log.e(TAG, sourceName + "未找到封面 URL（第" + (retry + 1) + "次）");
                    if (retry < maxRetries - 1) Thread.sleep(RETRY_DELAY_MS);
                    continue;
                }

                Bitmap coverBitmap = HttpUtil.getBitmap(coverUrl, 1080); // 播放页封面上限；列表封面仍走默认 600
                if (coverBitmap == null) {
                    Log.e(TAG, sourceName + "下载封面失败（第" + (retry + 1) + "次）");
                    if (retry < maxRetries - 1) Thread.sleep(RETRY_DELAY_MS);
                    continue;
                }

                return coverBitmap;
            } catch (Exception e) {
                Log.e(TAG, sourceName + "封面获取异常（第" + (retry + 1) + "次）: " + e.getMessage());
                try { Thread.sleep(RETRY_DELAY_MS); } catch (InterruptedException ignored) {}
            }
        }
        return null;
    }

    private static Bitmap fetchFromKugou(String searchKeyword, String songTitle, int maxRetries) {
        return fetchWithRetry(() -> searchKugouAndGetCoverUrl(searchKeyword, songTitle), "酷狗", maxRetries);
    }

    private static Bitmap fetchFromNetease(String songTitle, String artistName) {
        return fetchWithRetry(() -> searchNeteaseAndGetCoverUrl(songTitle, artistName), "网易云", 3);
    }
    
    /**
     * 酷狗搜索：获取封面 URL
     */
    private static String searchKugouAndGetCoverUrl(String keyword, String songTitle) {
        JSONArray info = MusicApiUtil.searchKugou(keyword, 20);
        if (info == null) return null;

        JSONObject match = MusicApiUtil.findKugouMatch(info, songTitle);
        if (match != null) {
            String url = extractKugouCoverUrl(match);
            if (url != null) return url;
        }

        // 未精确匹配，尝试遍历所有结果
        for (int i = 0; i < info.length(); i++) {
            try {
                String url = extractKugouCoverUrl(info.getJSONObject(i));
                if (url != null) return url;
            } catch (Exception ignored) {}
        }

        Log.e(TAG, "未找到封面 URL");
        return null;
    }

    /**
     * 从酷狗搜索结果中提取封面 URL
     */
    private static String extractKugouCoverUrl(JSONObject song) {
        try {
            if (song.has("trans_param")) {
                JSONObject transParam = song.getJSONObject("trans_param");
                if (transParam.has("union_cover")) {
                    String coverUrl = transParam.getString("union_cover");
                    // 源端尺寸 400→800：播放页横屏封面≈屏高，400px 要放大 2.7 倍
                    coverUrl = coverUrl.replace("{size}", "800");
                    return coverUrl;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "提取酷狗封面URL失败: " + e.getMessage());
        }
        return null;
    }
    
    /**
     * 网易云搜索：获取封面 URL（HTTPS，无需白名单）
     */
    private static String searchNeteaseAndGetCoverUrl(String songTitle, String artistName) {
        JSONArray songs = MusicApiUtil.searchNetease(songTitle);
        if (songs == null) return null;

        JSONObject match = MusicApiUtil.findNeteaseMatch(songs, songTitle);
        if (match != null) {
            String url = extractNeteaseCoverUrl(match);
            if (url != null) return url;
        }

        // 未精确匹配，尝试遍历所有结果
        for (int i = 0; i < songs.length(); i++) {
            try {
                String url = extractNeteaseCoverUrl(songs.getJSONObject(i));
                if (url != null) return url;
            } catch (Exception ignored) {}
        }

        return null;
    }

    /**
     * 从网易云搜索结果中提取封面 URL
     */
    private static String extractNeteaseCoverUrl(JSONObject song) {
        try {
            JSONObject album = song.optJSONObject("album");
            if (album != null) {
                String coverUrl = album.optString("picUrl", "");
                if (!coverUrl.isEmpty()) return coverUrl;
            }
        } catch (Exception e) {
            Log.e(TAG, "提取网易云封面URL失败: " + e.getMessage());
        }
        return null;
    }
    
    /**
     * 从音频文件中提取内嵌封面（全尺寸解码，低内存设备慎用）
     * @param filePath 音频文件路径（绝对路径）
     * @return 封面 Bitmap，无内嵌封面则返回 null
     */
    public static Bitmap extractEmbeddedCover(String filePath) {
        return extractEmbeddedCover(filePath, 0, 0);
    }

    /**
     * 从音频文件中提取内嵌封面，按 reqWidth/reqHeight 降采样解码。
     * reqWidth/reqHeight <= 0 时回退到全尺寸解码（保持原行为）。
     * 低内存设备（5.1车机 ~64MB堆）必须传显示尺寸，避免大封面 OOM。
     */
    public static Bitmap extractEmbeddedCover(String filePath, int reqWidth, int reqHeight) {
        if (filePath == null || filePath.isEmpty()) return null;
        MediaMetadataRetriever retriever = new MediaMetadataRetriever();
        try {
            retriever.setDataSource(filePath);
            byte[] data = retriever.getEmbeddedPicture();
            if (data != null && data.length > 0) {
                if (reqWidth > 0 && reqHeight > 0) {
                    return com.jingxin.jingxinmusic.util.BitmapUtil.decodeSampledFromBytes(data, reqWidth, reqHeight);
                }
                return BitmapFactory.decodeByteArray(data, 0, data.length);
            }
        } catch (Exception e) {
        } finally {
            try { retriever.release(); } catch (Exception ignored) {}
        }
        return null;
    }

}