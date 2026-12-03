package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.util.Log;

import androidx.media3.datasource.DataSource;
import androidx.media3.datasource.DataSpec;
import androidx.media3.datasource.ResolvingDataSource;
import androidx.media3.datasource.cache.CacheDataSource;
import androidx.media3.datasource.cache.CacheSpan;
import androidx.media3.datasource.cache.LeastRecentlyUsedCacheEvictor;
import androidx.media3.datasource.cache.SimpleCache;
import androidx.media3.datasource.okhttp.OkHttpDataSource;

import com.jingxin.jingxinmusic.model.NetSource;

import java.io.File;
import java.util.ArrayList;

import okhttp3.OkHttpClient;

/**
 * WebDAV 音乐缓存管理器
 * 使用 Media3 SimpleCache 实现边播放边缓存
 * - 播放时自动缓存到本地
 * - 重复播放优先从缓存读取
 * - LRU淘汰：超出限制时自动删除最久未访问的
 */
public class WebDavCacheManager {

    private static final String TAG = "WebDavCache";
    private static final String CACHE_DIR_NAME = "webdav_music_cache";

    private static WebDavCacheManager instance;

    private SimpleCache cache;
    private File cacheDir;

    private WebDavCacheManager(Context context) {
        cacheDir = new File(context.getCacheDir(), CACHE_DIR_NAME);
        if (!cacheDir.exists()) cacheDir.mkdirs();

        WebDavConfig config = new WebDavConfig(context);
        long maxBytes = getCacheMaxBytes(config);
        LeastRecentlyUsedCacheEvictor evictor = new LeastRecentlyUsedCacheEvictor(maxBytes);

        try {
            cache = new SimpleCache(cacheDir, evictor);
        } catch (Exception e) {
            Log.e(TAG, "缓存初始化失败，清空重试: " + e.getMessage());
            deleteRecursive(cacheDir);
            cacheDir.mkdirs();
            try {
                cache = new SimpleCache(cacheDir, evictor);
            } catch (Exception e2) {
                Log.e(TAG, "缓存重试仍失败: " + e2.getMessage());
                cache = null;
            }
        }
    }

    public static synchronized WebDavCacheManager getInstance(Context context) {
        if (instance == null) {
            instance = new WebDavCacheManager(context.getApplicationContext());
        }
        return instance;
    }

    /**
     * 创建带缓存的HTTP DataSource.Factory（多源版：按 URL 归属源注入认证头）
     * ResolvingDataSource 在每个请求解析时按 URL 找归属源，只给该源的请求加 Basic Auth；
     * 缓存键用稳定化 URL（见 cacheKeyOf），源换端口/账号不影响已缓存内容。
     */
    public DataSource.Factory createCachedHttpDataSourceFactory(OkHttpClient okHttpClient, Context context) {
        if (cache == null) {
            Log.w(TAG, "缓存不可用，降级为无缓存模式");
            return new ResolvingDataSource.Factory(
                    new OkHttpDataSource.Factory(okHttpClient).setUserAgent("JingXinMusic"),
                    dataSpec -> resolveAuth(context, dataSpec));
        }
        DataSource.Factory upstreamFactory = new ResolvingDataSource.Factory(
                new OkHttpDataSource.Factory(okHttpClient).setUserAgent("JingXinMusic"),
                dataSpec -> resolveAuth(context, dataSpec));
        return new CacheDataSource.Factory()
                .setCache(cache)
                .setUpstreamDataSourceFactory(upstreamFactory)
                .setCacheKeyFactory(cacheKeyFactory)
                .setFlags(CacheDataSource.FLAG_BLOCK_ON_CACHE);
    }

    /** 仅注头解析逻辑（天翼等自定义源后续在 NetSourceStore 扩展） */
    private DataSpec resolveAuth(Context context, DataSpec dataSpec) {
        NetSource src = NetSourceStore.getInstance(context).matchByUrl(
                dataSpec.uri.toString());
        if (src == null) return dataSpec; // 非云盘源（B站/电台/在线封面等）原样放行
        String auth = src.authHeader();
        String cleanUrl = NetSource.normalizeRequestUrl(dataSpec.uri.toString());
        if (auth == null && cleanUrl.equals(dataSpec.uri.toString())) return dataSpec;
        androidx.media3.datasource.DataSpec.Builder b = dataSpec.buildUpon();
        if (!cleanUrl.equals(dataSpec.uri.toString())) b.setUri(android.net.Uri.parse(cleanUrl));
        if (auth != null) {
            b.setHttpRequestHeaders(java.util.Collections.singletonMap("Authorization", auth));
        }
        return b.build();
    }

    /** 缓存键工厂：统一走 cacheKeyOf（默认=URL 本身，WebDAV URL 稳定可直接做键） */
    private final androidx.media3.datasource.cache.CacheKeyFactory cacheKeyFactory =
            dataSpec -> cacheKeyOf(dataSpec.uri.toString());

    /**
     * 稳定缓存键：与 URL 解耦，防直链类源（每次 URL 不同）缓存失效。
     * WebDAV：URL 稳定，直接用；天翼（M5）：cloud189://<sourceId>/<fileId> 走 "c:" 前缀。
     */
    public static String cacheKeyOf(String url) {
        if (url == null) return "";
        return url;
    }

    /**
     * 获取缓存已用空间
     */
    public long getCacheSize() {
        if (cache != null) return cache.getCacheSpace();
        return 0;
    }

    /**
     * 检查指定URL是否已完整缓存
     */
    public boolean isFullyCached(String url) {
        if (cache == null || url == null) return false;
        return cache.isCached(cacheKeyOf(url), 0, -1);
    }

    /**
     * 清除所有缓存
     */
    public void clearCache() {
        if (cache != null) {
            try {
                // 逐个移除缓存条目（SimpleCache没有removeAll方法）
                for (String key : new ArrayList<>(cache.getKeys())) {
                    for (CacheSpan span : new ArrayList<>(cache.getCachedSpans(key))) {
                        cache.removeSpan(span);
                    }
                }
            } catch (Exception e) {
                Log.e(TAG, "清除缓存失败: " + e.getMessage());
            }
        }
    }

    /**
     * 获取缓存最大容量（字节）
     */
    private long getCacheMaxBytes(WebDavConfig config) {
        int mb = config.getCacheSizeMb();
        if (mb <= 0) return Long.MAX_VALUE; // 无限制
        return (long) mb * 1024L * 1024L;
    }

    /**
     * 格式化文件大小
     */
    public static String formatSize(long bytes) {
        if (bytes <= 0) return "0B";
        if (bytes == Long.MAX_VALUE) return "无限制";
        if (bytes < 1024) return bytes + "B";
        if (bytes < 1024 * 1024) return String.format("%.1fKB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1fMB", bytes / (1024.0 * 1024));
        return String.format("%.1fGB", bytes / (1024.0 * 1024 * 1024));
    }

    /**
     * 递归删除文件/目录
     */
    private void deleteRecursive(File file) {
        if (file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) {
                for (File child : children) deleteRecursive(child);
            }
        }
        file.delete();
    }
}
