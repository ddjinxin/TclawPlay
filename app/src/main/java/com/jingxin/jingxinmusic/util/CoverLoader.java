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
     * 同步读取磁盘缓存（不触网、不解内嵌、不落盘）：命中即返回按请求尺寸解码的位图。
     * 供轮播等首帧场景先上真实封面，避免"默认封面闪一下才换成正常封面"；
     * 未命中返回 null，由调用方决定是否贴占位图。
     */
    public static Bitmap loadFromDiskCache(Context context, Song song, int reqWidth, int reqHeight) {
        if (context == null || song == null || song.title == null) return null;
        if (song.sourceType == Song.SOURCE_RADIO) return null; // 电台走台标分支
        try {
            File coverDir = context.getExternalFilesDir("covers");
            if (coverDir == null) return null;
            File f = new File(coverDir, Song.toFileName(song.title, song.artist) + ".jpg");
            if (!f.exists() || f.length() == 0) return null;
            Bitmap bmp = (reqWidth > 0 && reqHeight > 0)
                    ? BitmapUtil.decodeSampledFromFile(f.getAbsolutePath(), reqWidth, reqHeight)
                    : android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
            return fitToRequest(bmp, reqWidth, reqHeight);
        } catch (Throwable e) {
            return null;
        }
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
            // 低分缓存升级：短边 < 600 的旧缓存（当年酷狗 400px）先立即回填，同时重走②③，
            // 取到更大的图就覆盖缓存再回填一次；≥600 的缓存直接用，不做无谓重取。
            final String cacheName = Song.toFileName(song.title, song.artist) + ".jpg";
            File fallbackFile = null;   // 低分缓存文件（重取失败/无更好图时的兑底）
            int fallbackShort = 0;

            if (useLocal) {
                // ① 磁盘缓存优先
                File coverDir = context.getExternalFilesDir("covers");
                if (coverDir != null) {
                    File coverFile = new File(coverDir, cacheName);
                    if (coverFile.exists() && coverFile.length() > 0) {
                        int cachedShort = reqWidth > 0 ? shortSideOf(coverFile) : 0;
                        // 只有缓存明显小于本次请求（要更大图）且低于全局下限时才升级重取；
                        // 请求本身比缓存小（轮播/迷你栏）直接命中，避免"缓存够用还每次重拉"
                        boolean low = reqWidth > 0 && cachedShort > 0
                                && cachedShort < MIN_CACHE_SHORT_SIDE
                                && cachedShort < reqWidth;
                        if (!low) {
                            Bitmap bmp = (reqWidth > 0 && reqHeight > 0)
                                    ? BitmapUtil.decodeSampledFromFile(coverFile.getAbsolutePath(), reqWidth, reqHeight)
                                    : android.graphics.BitmapFactory.decodeFile(coverFile.getAbsolutePath());
                            if (bmp != null) {
                                // 2 的幂采样可能解出超目标大图（如 2000px 原图），再收敛到请求尺寸控内存
                                final Bitmap out = fitToRequest(bmp, reqWidth, reqHeight);
                                uiHandler.post(() -> callback.onCoverLoaded(out));
                                return;
                            }
                        } else {
                            // 低分缓存：先秒回填（不等在线慢源），升级结果稍后覆盖
                            fallbackFile = coverFile;
                            fallbackShort = cachedShort;
                            Bitmap cached = BitmapUtil.decodeSampledFromFile(
                                    coverFile.getAbsolutePath(), reqWidth, reqHeight);
                            if (cached != null) {
                                final Bitmap out = fitToRequest(cached, reqWidth, reqHeight);
                                uiHandler.post(() -> callback.onCoverLoaded(out));
                            }
                        }
                    }
                }
                // ② 磁盘缺失或低分：解音频内嵌封面。
                //    WebDAV/B站/http 流：filePath 若是 http(s) URL，MediaMetadataRetriever 打开
                //    需认证的 WebDAV 必 401，内部 ~3s×10 次重试后放弃，阻塞单线程 executor 30~60s，
                //    后续恢复队列任务全排队（用户"目录点歌延迟 61 秒 + 旧实例迟到抢播"的根因）。
                //    HTTP URL 本就没有可靠的"内嵌封面"通道，直接跳过走在线。
                if (song.filePath != null && !song.filePath.startsWith("http://")
                        && !song.filePath.startsWith("https://")
                        && !com.jingxin.jingxinmusic.cloud.CloudRefs.isCloudRef(song.filePath)) {
                    // 解码尺寸与落盘尺寸解耦：回调用请求尺寸，落盘用 ≥600 的高清版。
                    // 否则轮播/迷你栏等小尺寸请求会把共享磁盘缓存写成低分图，
                    // 之后每次加载都判低分重走内嵌/在线（“每切一首歌都重新拉封面”的根因）。
                    final int cacheW = cacheSide(reqWidth);
                    final int cacheH = cacheSide(reqHeight);
                    Bitmap embedded = CoverFetcher.extractEmbeddedCover(song.filePath, cacheW, cacheH);
                    if (embedded != null) {
                        int embeddedShort = Math.min(embedded.getWidth(), embedded.getHeight());
                        if (fallbackFile == null || embeddedShort > fallbackShort) {
                            // 先落盘（压缩在缩放前完成，避免两份大图同时常驻内存）
                            if (saveCache) saveCoverToCache(context, cacheName, embedded, true);
                            // 同上：内嵌原图 2000+ 时不得把全尺寸位图带进播放页
                            final Bitmap fitted = fitToRequest(embedded, reqWidth, reqHeight);
                            uiHandler.post(() -> callback.onCoverLoaded(fitted));
                        } else {
                            // 不比低分缓存好：释放解码结果（fit 前回收，保留已回填的缓存图，不降级）
                            embedded.recycle();
                        }
                        return;
                    }
                }
            }

            // ③ 在线获取
            final File lowCache = fallbackFile;
            final int lowShort = fallbackShort;
            String title = Song.cleanSongTitle(song.title, song.artist);
            String artist = "<unknown>".equals(song.artist) ? "" : song.artist;
            CoverFetcher.fetchCover(title, artist, new CoverFetcher.CoverCallback() {
                @Override
                public void onCoverFetched(Bitmap coverBitmap) {
                    if (lowCache != null
                            && Math.min(coverBitmap.getWidth(), coverBitmap.getHeight()) <= lowShort) {
                        return; // 在线源不比低分缓存好：已回填过缓存图，不降级
                    }
                    if (saveCache) saveCoverToCache(context, cacheName, coverBitmap, lowCache != null);
                    uiHandler.post(() -> callback.onCoverLoaded(coverBitmap));
                }

                @Override
                public void onError(String errorMessage) {
                    if (lowCache != null) return; // 已回填低分缓存，不算失败
                    uiHandler.post(() -> callback.onCoverFailed());
                }
            });
        });
    }

    /**
     * 把解码结果收敛到请求尺寸上限：BitmapFactory 采样按 2 的幂，目标 1080 可能解出 1500~2000 大图
     */
    private static Bitmap fitToRequest(Bitmap bmp, int reqWidth, int reqHeight) {
        if (bmp == null || reqWidth <= 0 || reqHeight <= 0) return bmp;
        return BitmapUtil.scaleToMaxSize(bmp, Math.max(reqWidth, reqHeight));
    }

    /** 缓存短边低于此值视为低分图，重走内嵌/在线升级（600=改版前的全局限额，≥600 不折腾） */
    private static final int MIN_CACHE_SHORT_SIDE = 600;

    /** 落盘尺寸：请求尺寸小于下限时抬到下限，保证共享磁盘缓存不被小图污染 */
    private static int cacheSide(int req) {
        return req > 0 ? Math.max(req, MIN_CACHE_SHORT_SIDE) : 0;
    }

    /** 读封面文件短边（只解边界不占内存）；读不到返回 0 */
    private static int shortSideOf(File f) {
        try {
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            return Math.min(o.outWidth, o.outHeight);
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 将封面 Bitmap 保存到应用私有缓存目录
     */
    private static void saveCoverToCache(Context context, String coverName, Bitmap bitmap) {
        saveCoverToCache(context, coverName, bitmap, false);
    }

    /**
     * 保存封面到私有缓存目录
     * @param overwrite true=低分缓存升级时覆盖（先写 .tmp 再 rename，POSIX 下原子替换，旧文件不丢）
     */
    private static void saveCoverToCache(Context context, String coverName, Bitmap bitmap, boolean overwrite) {
        File cacheDir = getCoverDir(context);
        if (cacheDir == null) return;
        File f = new File(cacheDir, coverName);
        if (f.exists() && !overwrite) return;
        if (!overwrite) {
            try {
                java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
                bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                fos.close();
            } catch (Exception e) {
                Log.e(TAG, "保存缓存封面失败: " + e.getMessage());
            }
            return;
        }
        File tmp = new File(cacheDir, coverName + ".tmp");
        try {
            java.io.FileOutputStream fos = new java.io.FileOutputStream(tmp);
            bitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
            fos.close();
            if (!tmp.renameTo(f)) { // 替换失败：丢弃临时文件，旧缓存保持可用
                Log.e(TAG, "升级缓存封面失败: rename 返回 false");
                //noinspection ResultOfMethodCallIgnored
                tmp.delete();
            }
        } catch (Exception e) {
            Log.e(TAG, "升级缓存封面失败: " + e.getMessage());
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
        }
    }
}
