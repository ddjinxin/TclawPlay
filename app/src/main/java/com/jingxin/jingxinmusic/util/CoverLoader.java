package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import com.jingxin.jingxinmusic.model.Song;

import java.io.File;
import java.util.concurrent.ExecutorService;

/**
 * 封面三层加载器：内嵌封面 → 本地缓存 → 在线获取
 * 统一 PlayerActivity、MiniFloatService、BrowseAdapter 的封面加载逻辑
 */
public class CoverLoader {

    private static final String TAG = "CoverLoader";

    /** 在线封面缓存降采样默认尺寸 */
    public static final int COVER_DECODE_SIZE = 200;

    /**
     * 封面加载回调
     */
    public interface CoverCallback {
        /** 封面加载成功（在主线程回调） */
        void onCoverLoaded(Bitmap bitmap);
        /** 所有来源均失败（在主线程回调） */
        void onCoverFailed();
    }

    /**
     * 获取封面缓存目录
     */
    public static File getCoverDir(Context context) {
        File dir = context.getExternalFilesDir("covers");
        if (dir != null && !dir.exists()) dir.mkdirs();
        return dir;
    }

    /**
     * 按歌曲名前缀匹配查找缓存封面（BrowseAdapter 目录封面使用）
     * @param songName 歌曲名
     * @return 匹配的封面 Bitmap，未找到返回 null
     */
    public static Bitmap findCachedCoverByName(Context context, String songName) {
        if (songName == null) return null;
        try {
            File coversDir = getCoverDir(context);
            if (coversDir != null && coversDir.isDirectory()) {
                File[] coverFiles = coversDir.listFiles();
                if (coverFiles != null) {
                    String lowerName = songName.toLowerCase();
                    for (File cf : coverFiles) {
                        String cfName = cf.getName().replace(".jpg", "").toLowerCase();
                        if (cfName.startsWith(lowerName) || lowerName.startsWith(cfName)) {
                            Bitmap bmp = BitmapUtil.decodeSampledFromFile(cf.getAbsolutePath(), COVER_DECODE_SIZE, COVER_DECODE_SIZE);
                            if (bmp != null) return bmp;
                        }
                    }
                }
            }
        } catch (Exception e) {
        }
        return null;
    }

    /**
     * 从文件路径推导歌曲名，再按前缀匹配查找缓存封面
     * @param filePath 音频文件路径
     * @return 匹配的封面 Bitmap，未找到返回 null
     */
    public static Bitmap findCachedCoverByFilePath(Context context, String filePath) {
        if (filePath == null) return null;
        String fileName = filePath.substring(filePath.lastIndexOf('/') + 1);
        String songName = fileName;
        int dotIdx = fileName.lastIndexOf('.');
        if (dotIdx > 0) songName = fileName.substring(0, dotIdx);
        return findCachedCoverByName(context, songName);
    }

    /**
     * 异步加载封面：内嵌 → 缓存 → 在线
     *
     * @param context     Context
     * @param song        歌曲
     * @param reqWidth    目标宽度（降采样用，0=不降采样）
     * @param reqHeight   目标高度（降采样用，0=不降采样）
     * @param saveCache   内嵌封面是否保存到缓存+公共目录
     * @param executor    线程池
     * @param callback    回调（主线程）
     */
    public static void load(Context context, Song song, int reqWidth, int reqHeight,
                            boolean saveCache, ExecutorService executor, CoverCallback callback) {
        load(context, song, reqWidth, reqHeight, saveCache, true, executor, callback);
    }

    /**
     * 异步加载封面（可控制是否优先本地）
     *
     * @param preferLocal true=内嵌封面→缓存→在线；false=跳过内嵌和缓存，直接在线获取
     */
public static void load(Context context, Song song, int reqWidth, int reqHeight,
                             boolean saveCache, boolean preferLocal,
                             ExecutorService executor, CoverCallback callback) {
        if (song == null || song.title == null) {
            callback.onCoverFailed();
            return;
        }

        // 电台：封面优先本地台标（Download/jingxinmusic/radio/电台名.png），
        // 无则 URL 落盘缓存 → 网络下载+落盘（与台卡网格共用 radio_favicons）
        if (song.sourceType == Song.SOURCE_RADIO) {
            String favicon = song.coverUrl;
            String stName = song.title;
            boolean hasUrl = favicon != null && !favicon.isEmpty();
            if (!hasUrl && (stName == null || stName.isEmpty())) {
                callback.onCoverFailed();
                return;
            }
            Handler uiHandler = new Handler(Looper.getMainLooper());
            executor.execute(() -> {
                Bitmap result = null;
                try {
                    result = RadioBrowserApi.loadLocalLogo(stName);
                    if (result == null && hasUrl) {
                        result = RadioBrowserApi.loadFavicon(context, favicon);
                        if (result == null) {
                            result = HttpUtil.getBitmap(favicon);
                            if (result != null) {
                                RadioBrowserApi.saveFavicon(context, favicon, HttpUtil.getBytes(favicon));
                            }
                        }
                    }
                    if (result != null && reqWidth > 0) {
                        result = BitmapUtil.scaleToMaxSize(result, Math.max(reqWidth, reqHeight));
                    }
                } catch (Exception e) {
                    result = null;
                }
                final Bitmap fb = result;
                if (fb != null) {
                    uiHandler.post(() -> callback.onCoverLoaded(fb));
                } else {
                    uiHandler.post(() -> callback.onCoverFailed());
                }
            });
            return;
        }

        // preferLocal=false（跳过本地封面）只对本地音乐生效
        if (!preferLocal && (song.filePath == null || !new File(song.filePath).exists())) {
            preferLocal = true;
        }
        final boolean useLocal = preferLocal;

        Handler uiHandler = new Handler(Looper.getMainLooper());

        executor.execute(() -> {
            // 本地封面取用顺序（缓存优先原则：写进 covers/ 的封面必须复用）：
            // ① 磁盘缓存 covers/<标题>-<歌手>.jpg（跨会话持久，命中即回，不再重解内嵌）
            // ② 内嵌封面（useLocal=false 或 http 流跳过）：命中即存盘，供下次①直接命中
            // ③ 在线获取
            if (useLocal) {
                // ① 磁盘缓存优先
                File coverDir = context.getExternalFilesDir("covers");
                if (coverDir != null) {
                    String coverName = Song.toFileName(song.title, song.artist) + ".jpg";
                    File coverFile = new File(coverDir, coverName);
                    if (coverFile.exists() && coverFile.length() > 0) {
                        Bitmap bmp;
                        if (reqWidth > 0 && reqHeight > 0) {
                            bmp = BitmapUtil.decodeSampledFromFile(coverFile.getAbsolutePath(), reqWidth, reqHeight);
                        } else {
                            bmp = android.graphics.BitmapFactory.decodeFile(coverFile.getAbsolutePath());
                        }
                        if (bmp != null) {
                            uiHandler.post(() -> callback.onCoverLoaded(bmp));
                            return;
                        }
                    }
                }
                // ② 磁盘缺失：解音频内嵌封面。
                //    WebDAV/B站/http 流：filePath 若是 http(s) URL，MediaMetadataRetriever 打开
                //    需认证的 WebDAV 必 401，内部 ~3s×10 次重试后放弃，阻塞单线程 executor 30~60s，
                //    后续恢复队列任务全排队（用户"目录点歌延迟 61 秒 + 旧实例迟到抢播"的根因）。
                //    HTTP URL 本就没有可靠的"内嵌封面"通道，直接跳过走在线。
                if (song.filePath != null && !song.filePath.startsWith("http://")
                        && !song.filePath.startsWith("https://")) {
                    Bitmap embedded = CoverFetcher.extractEmbeddedCover(song.filePath, reqWidth, reqHeight);
                    if (embedded != null) {
                        if (saveCache) {
                            String coverName = Song.toFileName(song.title, song.artist) + ".jpg";
                            saveCoverToCache(context, coverName, embedded);
                        }
                        Bitmap finalBitmap = embedded;
                        uiHandler.post(() -> callback.onCoverLoaded(finalBitmap));
                        return;
                    }
                }
            }

            // 3. 在线获取
            String title = Song.cleanSongTitle(song.title, song.artist);
            String artist = "<unknown>".equals(song.artist) ? "" : song.artist;
            CoverFetcher.fetchCover(title, artist, new CoverFetcher.CoverCallback() {
                @Override
                public void onCoverFetched(Bitmap coverBitmap) {
                    if (saveCache) {
                        String coverName = Song.toFileName(song.title, song.artist) + ".jpg";
                        saveCoverToCache(context, coverName, coverBitmap);
                    }
                    uiHandler.post(() -> callback.onCoverLoaded(coverBitmap));
                }

                @Override
                public void onError(String errorMessage) {
                    uiHandler.post(() -> callback.onCoverFailed());
                }
            });
        });
    }

    /**
     * 将封面 Bitmap 保存到应用私有缓存目录
     */
    private static void saveCoverToCache(Context context, String coverName, Bitmap bitmap) {
        File cacheDir = getCoverDir(context);
        if (cacheDir == null) return;
        File f = new File(cacheDir, coverName);
        if (f.exists()) return;
        try {
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
            fos.close();
        } catch (Exception e) {
            Log.e(TAG, "保存缓存封面失败: " + e.getMessage());
        }
    }
}
