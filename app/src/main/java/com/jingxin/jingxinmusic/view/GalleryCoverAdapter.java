package com.jingxin.jingxinmusic.view;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.util.CoverLoader;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;

/**
 * 画廊封面 Adapter
 *
 * 管理播放列表中所有歌曲的封面加载：
 * - 封面异步加载（CoverLoader），内存缓存命中即直接显示
 * - 当前播放封面中心叠加播放/暂停键
 * - 点击封面 → 回调切歌（绝对索引）
 * - 预加载相邻封面，顺序播放时下一张已命中
 */
public class GalleryCoverAdapter extends RecyclerView.Adapter<GalleryCoverAdapter.GalleryHolder> {

    public interface OnCoverClickListener {
        void onCoverClick(int position);
    }

    private final Context context;
    private final ExecutorService executor;
    private RecyclerView recyclerView;

    /** 无限循环位置基数：真实位置向右平移一个大数并取整到列表长度的倍数 */
    private static final int LOOP_BASE = 100000;
    private int loopBase = LOOP_BASE;
    private int loopVersion = 0;
    private List<Song> playlist = new ArrayList<>();
    private int currentIndex = -1;
    private OnCoverClickListener clickListener;
    private ObjectAnimator swayAnimator;
    private View swayView;

    /** 子项挂载/卸载监听：挂载时若命中当前曲就开摇，卸载摇摆视图则停 */
    private final RecyclerView.OnChildAttachStateChangeListener swayAttachListener =
            new RecyclerView.OnChildAttachStateChangeListener() {
                @Override
                public void onChildViewAttachedToWindow(@NonNull View view) {
                    RecyclerView rv = recyclerView;
                    if (rv == null) return;
                    int pos = rv.getChildAdapterPosition(view);
                    if (pos != RecyclerView.NO_POSITION && toRealPosition(pos) == currentIndex) {
                        startSway(view);
                    }
                }

                @Override
                public void onChildViewDetachedFromWindow(@NonNull View view) {
                    if (swayView == view) stopSway();
                }
            };

    /** 滚动停止时兜底：保证当前曲可见副本一定在摇（bind/缓存复用都可能有漏） */
    private final RecyclerView.OnScrollListener swayScrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) rv.post(GalleryCoverAdapter.this::ensureSway);
        }
    };

    /** 封面项布局尺寸（px），由画廊几何决定 */
    private int itemSize = 0;
    /** 整个封面项的布局高度：封面 + 缝隙 + 倒影 */
    private int itemHeight = 0;
    /** 倒影绘制高度 */
    private int reflectionHeight = 0;
    /** 倒影相对封面高度的比例 */
    private static final float REFLECTION_RATIO = 0.30f;
    /** 封面与倒影之间的缝隙（dp） */
    private static final int REFLECTION_GAP_DP = 2;
    /** 封面解码请求尺寸（px），不小于 400 保证清晰度 */
    private int reqSize = 400;

    /** 内存封面缓存 */
    private final Map<String, Bitmap> coverCache =
            new LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                    return size() > 24;
                }
            };

    /** 在途请求合并 */
    private final Map<String, List<CoverLoader.CoverCallback>> inFlight = new HashMap<>();

    /** 播放器侧最近一次封面（切歌瞬间先显示） */
    private String playerCoverKey;
    private Bitmap playerCover;

    public GalleryCoverAdapter(Context context, ExecutorService executor) {
        this.context = context;
        this.executor = executor;
    }

    public void setOnCoverClickListener(OnCoverClickListener listener) {
        this.clickListener = listener;
    }

    /** 当前播放曲的封面持续摇摆（始终生效，作为当前曲的视觉标记） */
    public void refreshSway() {
        ensureSway();
    }

    /**
     * 兜底保证摇摆：扫描已挂载子项，找到当前曲的真实可见副本就开摇；
     * 若摇摆视图已挂到别的歌上则停掉。不依赖 onBindViewHolder 的调用时机。
     */
    public void ensureSway() {
        RecyclerView rv = recyclerView;
        if (rv == null || playlist.isEmpty() || currentIndex < 0) return;
        View found = null;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View child = rv.getChildAt(i);
            int pos = rv.getChildAdapterPosition(child);
            if (pos != RecyclerView.NO_POSITION && toRealPosition(pos) == currentIndex) {
                found = child;
                break;
            }
        }
        if (found != null) {
            startSway(found);
        } else if (swayView != null) {
            int p = rv.getChildAdapterPosition(swayView);
            if (p != RecyclerView.NO_POSITION && toRealPosition(p) != currentIndex) stopSway();
        }
    }

    // ===== 首尾循环 =====

    public int getRealCount() {
        return playlist.size();
    }

    /** 列表长度变化版本号：页面据此重新居中 */
    public int getLoopVersion() {
        return loopVersion;
    }

    /** 真实索引 → 无限列表位置（同一首歌每隔 size 个位置出现一次） */
    public int toLoopPosition(int realIndex) {
        int n = playlist.size();
        if (n <= 0) return Math.max(0, realIndex);
        int r = ((realIndex % n) + n) % n;
        return loopBase + r;
    }

    /** 无限列表位置 → 真实索引 */
    public int toRealPosition(int loopPosition) {
        int n = playlist.size();
        if (n <= 0) return 0;
        int r = (loopPosition - loopBase) % n;
        return r < 0 ? r + n : r;
    }

    private void alignLoopBase(int size) {
        if (size <= 0) return;
        if (loopBase % size != 0) loopBase = (LOOP_BASE / size) * size;
    }

    /** 只重绑当前可见的、指定真实索引对应的封面（循环列表里可能有多个位置） */
    private void notifyRealIndex(int realIndex) {
        RecyclerView rv = recyclerView;
        if (rv == null || realIndex < 0) return;
        for (int i = 0; i < rv.getChildCount(); i++) {
            int pos = rv.getChildAdapterPosition(rv.getChildAt(i));
            if (pos != RecyclerView.NO_POSITION && toRealPosition(pos) == realIndex) {
                notifyItemChanged(pos);
            }
        }
    }

    @Override
    public void onViewRecycled(@NonNull GalleryHolder holder) {
        super.onViewRecycled(holder);
        if (swayView == holder.itemView) stopSway();
    }

    /** 当前播放封面视图（不在可见范围时返回 null） */
    private View findCoverView(int position) {
        if (position < 0) return null;
        RecyclerView rv = recyclerView;
        if (rv == null) return null;
        RecyclerView.ViewHolder vh = rv.findViewHolderForAdapterPosition(position);
        return vh == null ? null : vh.itemView;
    }

    /** 持续摇摆：±2°、3 秒一轮（与轮播页封面摇摆参数一致） */
    private void startSway(View view) {
        if (view == null) return;
        if (swayView == view && swayAnimator != null && swayAnimator.isRunning()) return;
        stopSway();
        swayView = view;
        swayAnimator = ObjectAnimator.ofFloat(view, "rotation", -2f, 2f, -2f);
        swayAnimator.setDuration(3000);
        swayAnimator.setRepeatCount(ValueAnimator.INFINITE);
        swayAnimator.setRepeatMode(ValueAnimator.RESTART);
        swayAnimator.start();
    }

    private void stopSway() {
        if (swayAnimator != null) {
            swayAnimator.cancel();
            swayAnimator = null;
        }
        if (swayView != null) {
            swayView.setRotation(0f);
            swayView = null;
        }
    }

    /** 当前封面项布局宽度（px），供轨道布局询问 */
    public int getItemSize() {
        return itemSize > 0 ? itemSize : reqSize;
    }

    /** 当前封面项布局高度：封面 + 缝隙 + 倒影，供轨道布局询问 */
    public int getItemHeight() {
        if (itemHeight > 0) return itemHeight;
        int size = getItemSize();
        return size + gapPx() + Math.round(size * REFLECTION_RATIO);
    }

    /** 倒影绘制高度（px），不含缝隙 */
    public int getReflectionHeight() {
        return reflectionHeight > 0 ? reflectionHeight : Math.round(getItemSize() * REFLECTION_RATIO);
    }

    private int gapPx() {
        return Math.round(REFLECTION_GAP_DP * context.getResources().getDisplayMetrics().density);
    }

    /** 设置封面项布局尺寸（px）；解码请求尺寸同步取 max(400, itemSize) */
    public void setRequestSize(int px) {
        int size = Math.max(1, px);
        int refl = Math.round(size * REFLECTION_RATIO);
        int total = size + gapPx() + refl;
        if (size == itemSize && total == itemHeight) return;
        itemSize = size;
        reflectionHeight = refl;
        itemHeight = total;
        reqSize = Math.max(400, size);
        notifyDataSetChanged();
    }

    /** 更新播放列表和当前索引：列表未变只重绑新旧当前项，保留画廊滚动位置 */
    public void update(List<Song> playlist, int currentIndex) {
        List<Song> next = playlist != null ? playlist : new ArrayList<>();
        int oldSize = this.playlist.size();
        boolean same = sameList(this.playlist, next);
        int oldIndex = this.currentIndex;
        this.playlist = next;
        this.currentIndex = Math.max(0, Math.min(currentIndex, next.size() - 1));
        alignLoopBase(next.size());
        if (next.size() != oldSize) {
            loopVersion++;
            notifyDataSetChanged();
        } else if (!same) {
            notifyDataSetChanged();
        } else if (oldIndex != this.currentIndex) {
            notifyRealIndex(oldIndex);
            notifyRealIndex(this.currentIndex);
        }
        RecyclerView rv = recyclerView;
        if (rv != null) rv.post(this::ensureSway);
    }

    /** 只更新当前索引 */
    public void updatePosition(int currentIndex) {
        int oldIndex = this.currentIndex;
        this.currentIndex = Math.max(0, Math.min(currentIndex, playlist.size() - 1));
        if (oldIndex != this.currentIndex) {
            notifyRealIndex(oldIndex);
            notifyRealIndex(this.currentIndex);
        }
    }

    private static boolean sameList(List<Song> a, List<Song> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Song x = a.get(i);
            Song y = b.get(i);
            if (x == null || y == null || !x.songKey().equals(y.songKey())) return false;
        }
        return true;
    }

    /** 播放器封面到达：当前项先直接显示 */
    public void offerCover(Song song, Bitmap bitmap) {
        if (song == null || bitmap == null) return;
        final String key = keyOf(song);
        playerCoverKey = key;
        playerCover = bitmap;
        if (currentIndex >= 0 && currentIndex < playlist.size()
                && playlist.get(currentIndex) == song) {
            notifyRealIndex(currentIndex);
        }
        if (executor != null) {
            executor.execute(() -> {
                try {
                    Bitmap copy = bitmap.copy(
                            bitmap.hasAlpha() ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565, false);
                    if (copy != null) {
                        coverCache.put(key, copy);
                    }
                } catch (Throwable ignored) {
                }
            });
        }
    }

    @Override
    public void onAttachedToRecyclerView(@NonNull RecyclerView rv) {
        super.onAttachedToRecyclerView(rv);
        recyclerView = rv;
        rv.addOnChildAttachStateChangeListener(swayAttachListener);
        rv.addOnScrollListener(swayScrollListener);
    }

    @Override
    public void onDetachedFromRecyclerView(@NonNull RecyclerView rv) {
        super.onDetachedFromRecyclerView(rv);
        stopSway();
        rv.removeOnChildAttachStateChangeListener(swayAttachListener);
        rv.removeOnScrollListener(swayScrollListener);
        recyclerView = null;
    }

    @NonNull
    @Override
    public GalleryHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_gallery_cover, parent, false);
        GalleryHolder holder = new GalleryHolder(view);
        holder.applyMetrics(getItemSize(), getItemHeight(), getReflectionHeight(), cornerPx());
        return holder;
    }

    @Override
    public void onBindViewHolder(@NonNull GalleryHolder holder, int position) {
        if (playlist.isEmpty()) return;
        holder.applyMetrics(getItemSize(), getItemHeight(), getReflectionHeight(), cornerPx());
        int real = toRealPosition(position);
        Song song = playlist.get(real);
        holder.bind(song, real == currentIndex, position);
    }

    /** 无限循环：返回超大数量，首尾自然相接 */
    @Override
    public int getItemCount() {
        return playlist.isEmpty() ? 0 : Integer.MAX_VALUE;
    }

    private void loadCover(GalleryHolder holder, Song song, boolean isCurrent, int position) {
        final String key = keyOf(song);
        // 记录该 holder 当前绑定的封面 key：异步回调以此判断能否上屏。
        // 不能用 getAdapterPosition()==position 做守卫——乐酷悬浮窗尺寸过渡期
        // setRequestSize/notifyItemChanged 会高频重绑 holder（同一 holder 被复用到
        // 别的循环位置、或处于 scrap 瞬态），位置守卫一落空 bitmap 就被丢弃且
        // 永不重试，槽位停在占位空卡（滑动/重进页面触发重绑才恢复）。
        holder.boundCoverKey = key;
        Bitmap cached = coverCache.get(key);
        if (cached == null && key.equals(playerCoverKey)) cached = playerCover;
        if (cached == null) {
            cached = CoverLoader.loadFromDiskCache(context, song, reqSize, reqSize);
            if (cached != null) coverCache.put(key, cached);
        }
        if (cached != null) {
            holder.coverView.setImageBitmap(cached);
            holder.reflectionView.setCover(cached);
            return;
        }
        // 未命中：先设占位，异步加载（倒影同步清空，避免显示上一首的残影）
        holder.coverView.setImageResource(R.drawable.ic_music_icon);
        holder.reflectionView.setCover(null);
        requestCover(song, key, new CoverLoader.CoverCallback() {
            @Override
            public void onCoverLoaded(Bitmap bitmap) {
                // key 守卫：holder 仍显示同一首歌（含循环列表里其他副本、或处于
                // scrap 瞬态）即可安全上屏；已绑到别的歌则跳过，下轮 bind 命中缓存
                if (key.equals(holder.boundCoverKey)) {
                    holder.coverView.setImageBitmap(bitmap);
                    holder.reflectionView.setCover(bitmap);
                }
            }

            @Override
            public void onCoverFailed() {
            }
        });
    }

    private void requestCover(Song song, String key, CoverLoader.CoverCallback callback) {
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
                        coverCache.put(key, bitmap);
                        List<CoverLoader.CoverCallback> waiters;
                        synchronized (inFlight) {
                            waiters = inFlight.remove(key);
                        }
                        if (waiters != null) {
                            for (CoverLoader.CoverCallback c : waiters) c.onCoverLoaded(bitmap);
                        }
                    }

                    @Override
                    public void onCoverFailed() {
                        List<CoverLoader.CoverCallback> waiters;
                        synchronized (inFlight) {
                            waiters = inFlight.remove(key);
                        }
                        if (waiters != null) {
                            for (CoverLoader.CoverCallback c : waiters) c.onCoverFailed();
                        }
                    }
                });
    }

    private static String keyOf(Song song) {
        return Song.toFileName(song.title, song.artist);
    }

    /** 封面圆角半径（与 bg_gallery_cover 的 10dp 一致） */
    private float cornerPx() {
        return 10f * context.getResources().getDisplayMetrics().density;
    }

    static class GalleryHolder extends RecyclerView.ViewHolder {
        final ImageView coverView;
        final CoverReflectionView reflectionView;
        /** 当前绑定歌曲的封面 key（异步回调守卫用，见 loadCover） */
        String boundCoverKey;

        GalleryHolder(@NonNull View itemView) {
            super(itemView);
            coverView = itemView.findViewById(R.id.gallery_cover);
            reflectionView = itemView.findViewById(R.id.gallery_cover_reflection);
            // android:clipToOutline 是 API 31 才有的 XML 属性，低版本（如车机 8.1）会被忽略；
            // 这里用 API 21 起就有的方法开启，圆角轮廓由背景 shape 提供
            coverView.setClipToOutline(true);
            reflectionView.setCornerRadius(10f * itemView.getResources().getDisplayMetrics().density);
            itemView.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos != RecyclerView.NO_POSITION) {
                    GalleryCoverAdapter adapter = (GalleryCoverAdapter) getBindingAdapter();
                    if (adapter != null && adapter.clickListener != null) {
                        adapter.clickListener.onCoverClick(pos);
                    }
                }
            });
        }

        /** 应用封面宽、项总高、倒影高与圆角：封面占顶部正方形，倒影贴底 */
        void applyMetrics(int width, int totalHeight, int reflectionH, float corner) {
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp != null && (lp.width != width || lp.height != totalHeight)) {
                lp.width = width;
                lp.height = totalHeight;
                itemView.setLayoutParams(lp);
            }
            ViewGroup.LayoutParams clp = coverView.getLayoutParams();
            if (clp != null && (clp.width != width || clp.height != width)) {
                clp.width = width;
                clp.height = width;
                coverView.setLayoutParams(clp);
            }
            ViewGroup.LayoutParams rlp = reflectionView.getLayoutParams();
            if (rlp != null && (rlp.width != width || rlp.height != reflectionH)) {
                rlp.width = width;
                rlp.height = reflectionH;
                reflectionView.setLayoutParams(rlp);
            }
            reflectionView.setCornerRadius(corner);
        }

        void bind(Song song, boolean isCurrent, int position) {
            // 封面异步加载（holder 有 song 引用即可）
            GalleryCoverAdapter adapter = (GalleryCoverAdapter) getBindingAdapter();
            if (adapter != null) {
                adapter.loadCover(this, song, isCurrent, position);
                // 当前播放曲封面始终连续摇摆；滑出/切歌后自动停
                if (isCurrent) {
                    adapter.startSway(itemView);
                } else if (adapter.swayView == itemView) {
                    adapter.stopSway();
                }
            }
        }
    }
}
