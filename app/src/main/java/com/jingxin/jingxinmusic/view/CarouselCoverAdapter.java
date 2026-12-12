package com.jingxin.jingxinmusic.view;

import android.animation.ObjectAnimator;
import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Outline;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.ViewOutlineProvider;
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
 * 轮播封面 Adapter（画廊做法的轮播版）
 *
 * 与 GalleryCoverAdapter 同源：无限循环位置 + 内存缓存 + 在途合并 + 预载相邻，
 * 差异只在 item 外观——轮播卡片是纯方形封面（14dp 圆角、无倒影、无播放键），
 * 与旧 CoverCarouselView 的卡片逐像素一致。
 */
public class CarouselCoverAdapter extends RecyclerView.Adapter<CarouselCoverAdapter.Holder> {

    public interface OnCoverClickListener {
        void onCoverClick(int position);
    }

    /** 卡片长按（页面用于添加到歌单，与旧轮播一致） */
    public interface OnCoverLongClickListener {
        void onCoverLongClick();
    }

    private final Context context;
    private final ExecutorService executor;
    private RecyclerView recyclerView;

    private static final int LOOP_BASE = 100000;
    private int loopBase = LOOP_BASE;
    private int loopVersion = 0;
    private List<Song> playlist = new ArrayList<>();
    private int currentIndex = -1;
    private OnCoverClickListener clickListener;
    private OnCoverLongClickListener longClickListener;

    private ObjectAnimator swayAnimator;
    private View swayView;
    /** 播放态开关：暂停时停止摇摆（与旧轮播"随播放态启停"一致） */
    private boolean swayEnabled = true;

    /** 封面与倒影之间的缝隙（dp，与画廊一致） */
    private static final int REFLECTION_GAP_DP = 2;
    /** 倒影相对封面高度的比例（竖屏 30% / 横屏 20%，页面注入） */
    private float reflectionRatio = 0.30f;
    /** 倒影绘制高度（px） */
    private int reflectionHeight = 0;

    private static final float CORNER_RADIUS_DP = 14f;

    /** 封面尺寸（px；未注入时用解码请求尺寸兜底） */
    public int getItemSize() {
        return itemSize > 0 ? itemSize : reqSize;
    }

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

    private final RecyclerView.OnScrollListener swayScrollListener = new RecyclerView.OnScrollListener() {
        @Override
        public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
            if (newState == RecyclerView.SCROLL_STATE_IDLE) rv.post(CarouselCoverAdapter.this::ensureSway);
        }
    };

    /** 内存封面缓存（与旧轮播 12 张一致，滑动预载够用） */
    private final Map<String, Bitmap> coverCache =
            new LinkedHashMap<String, Bitmap>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<String, Bitmap> eldest) {
                    return size() > 12;
                }
            };

    private final Map<String, List<CoverLoader.CoverCallback>> inFlight = new HashMap<>();

    private String playerCoverKey;
    private Bitmap playerCover;

    public CarouselCoverAdapter(Context context, ExecutorService executor) {
        this.context = context;
        this.executor = executor;
    }

    public void setOnCoverClickListener(OnCoverClickListener l) {
        this.clickListener = l;
    }

    public void setOnCoverLongClickListener(OnCoverLongClickListener l) {
        this.longClickListener = l;
    }

    /** 封面尺寸（px），由页面按卡片实际像素注入 */
    private int itemSize = 0;
    private int reqSize = 400;

    /** 整个封面项的布局高度：封面 + 缝隙 + 倒影（供页面设容器高度） */
    public int getItemHeight() {
        int size = getItemSize();
        return size + gapPx() + Math.round(size * reflectionRatio);
    }

    /** 倒影绘制高度（px），不含缝隙 */
    public int getReflectionHeight() {
        return reflectionHeight > 0 ? reflectionHeight
                : Math.round(getItemSize() * reflectionRatio);
    }

    /** 倒影相对封面高度的比例（竖屏 0.30 / 横屏 0.20） */
    public void setReflectionRatio(float ratio) {
        float r = Math.max(0f, Math.min(1f, ratio));
        if (Math.abs(r - reflectionRatio) < 0.0001f) return;
        reflectionRatio = r;
        refreshDerived();
    }

    private int gapPx() {
        return Math.round(REFLECTION_GAP_DP * context.getResources().getDisplayMetrics().density);
    }

    /** 尺寸/比例变化后重算倒影高度并重绑（itemView 高度变化需 notifyDataSetChanged） */
    private void refreshDerived() {
        int size = getItemSize();
        int refl = Math.round(size * reflectionRatio);
        if (refl == reflectionHeight && size == itemSize) return;
        itemSize = size;
        reflectionHeight = refl;
        reqSize = Math.max(400, size);
        notifyDataSetChanged();
    }

    /** 卡片封面尺寸（px）：仅设封面（不含倒影）的解码/布局尺寸；倒影高度同步重算 */
    public void setRequestSize(int px) {
        int size = Math.max(1, px);
        if (size == itemSize) return;
        itemSize = size;
        reflectionHeight = Math.round(size * reflectionRatio);
        reqSize = Math.max(400, size);
        notifyDataSetChanged();
    }

    public int getRealCount() {
        return playlist.size();
    }

    public int getLoopVersion() {
        return loopVersion;
    }

    public int toLoopPosition(int realIndex) {
        int n = playlist.size();
        if (n <= 0) return Math.max(0, realIndex);
        int r = ((realIndex % n) + n) % n;
        return loopBase + r;
    }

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

    // ===== 摇摆（与旧轮播一致：±2° / 3 秒，跟随当前曲） =====

    public void refreshSway() {
        ensureSway();
    }

    /** 播放态联动：暂停即停摇，播放即恢复（居中项） */
    public void setSwayEnabled(boolean enabled) {
        if (swayEnabled == enabled) return;
        swayEnabled = enabled;
        if (!enabled) stopSway();
        else ensureSway();
    }

    public void ensureSway() {
        RecyclerView rv = recyclerView;
        if (!swayEnabled) return;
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

    // ===== 数据 =====

    public void update(List<Song> playlist, int currentIndex) {
        List<Song> next = playlist != null ? playlist : new ArrayList<>();
        boolean same = sameList(this.playlist, next);
        int oldIndex = this.currentIndex;
        this.playlist = next;
        this.currentIndex = next.isEmpty() ? -1
                : Math.max(0, Math.min(currentIndex, next.size() - 1));
        alignLoopBase(next.size());
        if (!same) {
            loopVersion++;
            notifyDataSetChanged();
        } else if (oldIndex != this.currentIndex) {
            notifyRealIndex(oldIndex);
            notifyRealIndex(this.currentIndex);
        }
        RecyclerView rv = recyclerView;
        if (rv != null) rv.post(this::ensureSway);
    }

    public void updatePosition(int currentIndex) {
        int oldIndex = this.currentIndex;
        this.currentIndex = playlist.isEmpty() ? -1
                : Math.max(0, Math.min(currentIndex, playlist.size() - 1));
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

    public void offerCover(Song song, Bitmap bitmap) {
        if (song == null || bitmap == null) return;
        final String key = keyOf(song);
        playerCoverKey = key;
        playerCover = bitmap;
        if (currentIndex >= 0 && currentIndex < playlist.size()
                && playlist.get(currentIndex) == song) {
            notifyRealIndex(currentIndex);
        }
        if (executor == null) return;
        executor.execute(() -> {
            try {
                Bitmap copy = bitmap.copy(
                        bitmap.hasAlpha() ? Bitmap.Config.ARGB_8888 : Bitmap.Config.RGB_565, false);
                if (copy != null) coverCache.put(key, copy);
            } catch (Throwable ignored) {
            }
        });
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

    // ===== 绑定 =====

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(context).inflate(R.layout.item_carousel_cover, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        if (playlist.isEmpty()) return;
        holder.applyMetrics(getItemSize(), getItemHeight(), getReflectionHeight());
        int real = toRealPosition(position);
        Song song = playlist.get(real);
        loadCover(holder, song);
        if (real == currentIndex) startSway(holder.itemView);
        else if (swayView == holder.itemView) stopSway();
    }

    @Override
    public int getItemCount() {
        return playlist.isEmpty() ? 0 : Integer.MAX_VALUE;
    }

    private void loadCover(Holder holder, Song song) {
        final String key = keyOf(song);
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
        holder.coverView.setImageResource(R.drawable.ic_music_icon);
        holder.reflectionView.setCover(null); // 清残影，避免显示上一首的倒影
        requestCover(song, key, new CoverLoader.CoverCallback() {
            @Override
            public void onCoverLoaded(Bitmap bitmap) {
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
        return Song.toFileName(song.title, song.artist);
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView coverView;
        final CoverReflectionView reflectionView;
        String boundCoverKey;

        Holder(@NonNull View itemView) {
            super(itemView);
            coverView = itemView.findViewById(R.id.carousel_cover);
            reflectionView = itemView.findViewById(R.id.carousel_cover_reflection);
            // 圆角轮廓与旧轮播卡片一致：14dp（倒影同圆角）
            final float cornerPx = CORNER_RADIUS_DP * itemView.getResources().getDisplayMetrics().density;
            coverView.setOutlineProvider(new ViewOutlineProvider() {
                @Override
                public void getOutline(View view, Outline outline) {
                    outline.setRoundRect(0, 0, view.getWidth(), view.getHeight(), cornerPx);
                }
            });
            coverView.setClipToOutline(true);
            reflectionView.setCornerRadius(cornerPx);
            // 与旧轮播卡片一致的抬升量（层次由页面逐帧 translationZ 叠加）
            itemView.setElevation(6f * itemView.getResources().getDisplayMetrics().density);
            itemView.setOnLongClickListener(v -> {
                CarouselCoverAdapter adapter = (CarouselCoverAdapter) getBindingAdapter();
                if (adapter != null && adapter.longClickListener != null) {
                    adapter.longClickListener.onCoverLongClick();
                    return true;
                }
                return false;
            });
            itemView.setOnClickListener(v -> {
                int pos = getAdapterPosition();
                if (pos == RecyclerView.NO_POSITION) return;
                CarouselCoverAdapter adapter = (CarouselCoverAdapter) getBindingAdapter();
                if (adapter != null && adapter.clickListener != null) {
                    adapter.clickListener.onCoverClick(pos);
                }
            });
        }

        void applyMetrics(int size, int totalHeight, int reflectionH) {
            ViewGroup.LayoutParams lp = itemView.getLayoutParams();
            if (lp != null && (lp.width != size || lp.height != totalHeight)) {
                lp.width = size;
                lp.height = totalHeight;
                itemView.setLayoutParams(lp);
            }
            ViewGroup.LayoutParams clp = coverView.getLayoutParams();
            if (clp != null && (clp.width != size || clp.height != size)) {
                clp.width = size;
                clp.height = size;
                coverView.setLayoutParams(clp);
            }
            ViewGroup.LayoutParams rlp = reflectionView.getLayoutParams();
            if (rlp != null && (rlp.width != size || rlp.height != reflectionH)) {
                rlp.width = size;
                rlp.height = reflectionH;
                reflectionView.setLayoutParams(rlp);
            }
        }
    }
}
