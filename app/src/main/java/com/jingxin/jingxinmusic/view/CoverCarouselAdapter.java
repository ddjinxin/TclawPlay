package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.widget.ImageView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.util.BitmapUtil;
import com.jingxin.jingxinmusic.util.CoverLoader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * 轮播封面数据管理器
 *
 * 管理当前播放列表中5首歌曲的封面加载：
 * - 索引0=上上一曲, 1=上一曲, 2=当前曲, 3=下一曲, 4=下下一曲
 * - 数据来源：播放列表（playlist），不是全部本地歌曲
 * - 切歌时调用 update() 重新加载5张封面
 *
 * 缓存策略（切歌不复拉的保证）：
 * - 内存缓存 key 与磁盘缓存同源（歌名-艺人），命中即直接设图，不走异步链路
 * - 可见 5 张之外预载 ±3/±4，顺序播放时下一张永远已命中，切歌零等待
 * - 同曲在途请求合并（可见卡片与预载共用一次加载，后到的回调补发）
 * - 请求尺寸按卡片实际像素（页面 layout 时 setRequestSize），不再固定 300 被放大
 * - 占位统一用首页目录页同款耳机矢量封面（ic_music_icon），任意放大不糊
 */
public class CoverCarouselAdapter {

    private final Context context;
    private final ExecutorService executor;
    private List<Song> playlist;
    private int currentIndex;  // 当前播放歌曲在 playlist 中的索引

    /** 卡片请求尺寸（px）：页面按卡片实际占用像素传入，兜底 400 防低端屏 */
    private int reqSize = 400;

    // 5个歌曲引用，方便封面加载时比对
    private final Song[] visibleSongs = new Song[5];
    // 每张卡片当前绑定的缓存键：同键不重复 setImageBitmap（防重复重绘闪烁）
    private final String[] boundKeys = new String[5];

    // 内存封面缓存（key=歌曲名+艺人），切歌时命中即直接显示，避免默认封面闪烁
    private static final int MAX_CACHE = 12;
    private final Map<String, Bitmap> coverCache =
            new LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                    return size() > MAX_CACHE;
                }
            };

    // 在途请求：同曲合并（key → 等待回调），避免可见卡片与预载重复触发下载
    private final Map<String, List<CoverLoader.CoverCallback>> inFlight = new HashMap<>();

    // 播放器侧最近一次封面（不进 LRU）：切歌瞬间卡片先显示它，不等磁盘解码
    private String playerCoverKey;
    private Bitmap playerCover;

    public CoverCarouselAdapter(Context context, ExecutorService executor) {
        this.context = context;
        this.executor = executor;
    }

    /** 卡片实际像素尺寸（页面 layout 后调用；低于 400 按 400 请求，兼顾低端屏内存） */
    public void setRequestSize(int px) {
        reqSize = Math.max(400, px);
    }

    /**
     * 设置播放列表和当前歌曲索引，加载5张封面到对应的ImageView
     *
     * @param playlist     当前播放列表
     * @param currentIndex 当前歌曲在列表中的索引
     * @param cards        CoverCarouselView 的5个 ImageView（0=左二, 1=左一, 2=中间, 3=右一, 4=右二）
     */
    public void update(List<Song> playlist, int currentIndex, ImageView[] cards) {
        this.playlist = playlist;
        this.currentIndex = currentIndex;
        loadCovers(cards);
    }

    /**
     * 只更新当前索引并重新加载（列表不变时用）
     */
    public void updatePosition(int currentIndex, ImageView[] cards) {
        this.currentIndex = currentIndex;
        loadCovers(cards);
    }

    /**
     * 播放器封面到达：当前曲卡片先直接显示（切歌零等待），后台再缩一份进内存缓存。
     * 卡片墙尚未刷到该曲时只留作兜底，下次 update 直接复用。
     */
    public void offerCover(Song song, ImageView[] cards, Bitmap bitmap) {
        if (song == null || bitmap == null) return;
        final String key = keyOf(song);
        playerCoverKey = key;
        playerCover = bitmap;
        if (cards != null && cards.length >= 5 && visibleSongs[2] == song) {
            cards[2].setImageBitmap(bitmap);
            cards[2].setAlpha(1f);
            boundKeys[2] = key;
        }
        if (executor == null) return;
        executor.execute(() -> {
            try {
                // copy 后缩放：播放器位图归宿主页面所有，不能回收；带透明通道的图保留 ARGB
                Bitmap copy = bitmap.copy(
                        bitmap.hasAlpha() ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565, false);
                if (copy == null) return;
                cachePut(key, BitmapUtil.scaleToMaxSize(copy, reqSize));
            } catch (Throwable ignored) {
            }
        });
    }

    private void loadCovers(ImageView[] cards) {
        if (cards == null || cards.length < 5) return;

        // 计算5张卡片对应的歌曲索引（列表首尾循环：最后一首的右侧接第一首，第一首的左侧接最后一首）
        // cards[0]=左二=currentIndex-2, cards[1]=左一=currentIndex-1,
        // cards[2]=中间=currentIndex, cards[3]=右一=currentIndex+1,
        // cards[4]=右二=currentIndex+2
        int[] offsets = {-2, -1, 0, 1, 2};
        int size = playlist == null ? 0 : playlist.size();

        for (int i = 0; i < 5; i++) {
            int songIndex = wrapIndex(currentIndex + offsets[i], size);
            ImageView iv = cards[i];

            if (songIndex >= 0) {
                Song song = playlist.get(songIndex);
                visibleSongs[i] = song;
                loadCoverForCard(iv, song, i);
            } else {
                // 列表为空，显示空封面
                visibleSongs[i] = null;
                boundKeys[i] = null;
                iv.setImageResource(R.drawable.ic_music_icon);
                iv.setAlpha(alphaOf(i));
            }
        }
        preloadAround();
    }

    /** 列表索引循环取模；size<=0 返回 -1（无歌可显示） */
    private static int wrapIndex(int index, int size) {
        if (size <= 0) return -1;
        return ((index % size) + size) % size;
    }

    private void loadCoverForCard(ImageView iv, final Song song, final int cardIndex) {
        final String key = keyOf(song);
        // 已绑定同一首歌：保持现图，不重复解码（切歌时卡片错位以外的刷新直接跳过）
        if (key.equals(boundKeys[cardIndex]) && iv.getDrawable() != null) {
            iv.setAlpha(alphaOf(cardIndex));
            return;
        }
        Bitmap cached = cacheGet(key);
        // 内存缓存未命中时用播放器刚推来的同曲封面兜底（通常比磁盘解码更早到达）
        if (cached == null && key.equals(playerCoverKey)) cached = playerCover;
        // 内存仍未命中：同步读磁盘缓存首帧。封面已存在就直接上屏，
        // 只有连磁盘都没有（确实还没有封面）才贴默认图——默认图只代表"取不到封面"
        if (cached == null) {
            cached = CoverLoader.loadFromDiskCache(context, song, reqSize, reqSize);
            if (cached != null) cachePut(key, cached);
        }
        // 命中缓存/磁盘：直接显示正确封面，不经过默认图，消除闪烁
        if (cached != null) {
            iv.setImageBitmap(cached);
            boundKeys[cardIndex] = key;
            iv.setAlpha(alphaOf(cardIndex));
            return;
        }
        // 未命中：先设矢量占位（任意放大不糊），异步加载完成后替换
        iv.setImageResource(R.drawable.ic_music_icon);
        boundKeys[cardIndex] = null;
        iv.setAlpha(alphaOf(cardIndex));
        requestCover(song, key, new CoverLoader.CoverCallback() {
            @Override
            public void onCoverLoaded(Bitmap bitmap) {
                // 卡片仍对应同一首歌才替换（切歌竞态防护）
                if (visibleSongs[cardIndex] != song) return;
                iv.setImageBitmap(bitmap);
                boundKeys[cardIndex] = key;
            }

            @Override
            public void onCoverFailed() {
                // 保持占位图
            }
        });
    }

    /** 预载相邻卡片（±3/±4，同样首尾循环）：只入内存缓存不绑视图，顺序播放时下一张直接命中 */
    private void preloadAround() {
        if (playlist == null) return;
        int size = playlist.size();
        if (size <= 0) return;
        int[] extra = {-4, -3, 3, 4};
        for (int off : extra) {
            int idx = wrapIndex(currentIndex + off, size);
            if (idx < 0) continue;
            Song song = playlist.get(idx);
            if (song == null) continue;
            String key = keyOf(song);
            if (cacheGet(key) != null || key.equals(playerCoverKey)) continue;
            requestCover(song, key, null);
        }
    }

    /** 统一取图：同曲在途合并，加载结果入内存缓存后分发给所有等待者 */
    private void requestCover(final Song song, final String key, CoverLoader.CoverCallback callback) {
        if (executor == null) return;
        synchronized (inFlight) {
            List<CoverLoader.CoverCallback> waiters = inFlight.get(key);
            if (waiters != null) {
                if (callback != null) waiters.add(callback);
                return;
            }
            waiters = new ArrayList<>(2);
            if (callback != null) waiters.add(callback);
            inFlight.put(key, waiters);
        }
        boolean preferLocal = com.jingxin.jingxinmusic.fragment.SettingsFragment.isLocalCoverPriority(context);
        CoverLoader.load(context, song, reqSize, reqSize, true, preferLocal, executor,
                new CoverLoader.CoverCallback() {
                    @Override
                    public void onCoverLoaded(Bitmap bitmap) {
                        cachePut(key, bitmap);
                        List<CoverLoader.CoverCallback> waiters;
                        synchronized (inFlight) {
                            waiters = inFlight.remove(key);
                        }
                        if (waiters == null) return;
                        for (CoverLoader.CoverCallback c : waiters) c.onCoverLoaded(bitmap);
                    }

                    @Override
                    public void onCoverFailed() {
                        List<CoverLoader.CoverCallback> waiters;
                        synchronized (inFlight) {
                            waiters = inFlight.remove(key);
                        }
                        if (waiters == null) return;
                        for (CoverLoader.CoverCallback c : waiters) c.onCoverFailed();
                    }
                });
    }

    private static String keyOf(Song song) {
        // 封面缓存 key 与工程既有缓存命名同源（歌曲名+艺人）
        return Song.toFileName(song.title, song.artist);
    }

    /** 中间卡片不透明，侧边卡片半透明 */
    private static float alphaOf(int cardIndex) {
        if (cardIndex == 2) return 1.0f;
        return (cardIndex == 1 || cardIndex == 3) ? 0.85f : 0.7f;
    }

    private Bitmap cacheGet(String key) {
        synchronized (coverCache) {
            return coverCache.get(key);
        }
    }

    private void cachePut(String key, Bitmap bitmap) {
        if (bitmap == null) return;
        synchronized (coverCache) {
            coverCache.put(key, bitmap);
        }
    }
}
