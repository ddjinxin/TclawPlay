package com.jingxin.jingxinmusic.adapter;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;

import com.jingxin.jingxinmusic.util.BitmapUtil;
import com.jingxin.jingxinmusic.util.CoverLoader;
import com.jingxin.jingxinmusic.fragment.SettingsFragment;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.BrowseItem;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.ui.FolderCoverView;
import com.jingxin.jingxinmusic.ui.SquareImageView;
import com.jingxin.jingxinmusic.util.CoverFetcher;
import com.jingxin.jingxinmusic.util.RadioBrowserApi;
import com.jingxin.jingxinmusic.util.RadioMetricsStore;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.util.WebDavScanner;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 统一浏览卡片适配器
 * 本地目录和WebDAV目录共用
 * 目录：方形文件夹图标卡片
 * 歌曲：方形封面卡片（本地缓存 > 在线获取 > 默认封面）
 */
public class BrowseAdapter extends RecyclerView.Adapter<BrowseAdapter.ViewHolder> {


    private List<BrowseItem> items = new ArrayList<>();
    private OnItemClickListener listener;
    private Context context;
    private boolean isNightMode = true;
    private boolean dynamicBgMode = false;
    // 歌名字号：按屏高比例计算，横竖屏不同比例，下限=12sp等效像素
    private float itemNamePx = 0;
    private boolean itemFontSizeInited = false;

    /** 横竖屏切换时重置，使下次 onBind 重新按当前方向计算字号 */
    public void resetItemFontSize() {
        itemFontSizeInited = false;
    }

    public void setNightMode(boolean night) {
        if (this.isNightMode != night) {
            this.isNightMode = night;
            notifyDataSetChanged();
        }
    }

    public void setDynamicBgMode(boolean dynamic) {
        this.dynamicBgMode = dynamic;
    }

    // 封面加载
    // 4 线程：电台台标/目录卡封面/歌曲封面共用此池，2 线程时电台 50 台下载会堵住其他 Tab 的封面恢复
    private final ExecutorService coverExecutor = Executors.newFixedThreadPool(4);
    /** 天翼目录封面专用单线程串行队列：签名API穿透递归较重，并发会打爆连接线程
     * （实测 118 个 pi.cloud.189.cn 线程卡死 UI）；必须串行 */
    private final ExecutorService cloud189CoverExecutor = Executors.newSingleThreadExecutor();
    /** 天翼目录封面在途去重：同 key 去重防重复穿透 */
    private final Set<String> c189CoverInFlight = new HashSet<>();
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private final Set<String> loadingCovers = new HashSet<>();

    /** 在线取图失败重试：key→已重试次数；达到上限后在下次重绑时重置。
     *  修复失败后永不重拉（耳机图标长期挂住）：失败后延迟重试一轮，两轮皆败才放弃 */
    private final java.util.Map<String, Integer> failedRetries = new java.util.HashMap<>();
    private static final int MAX_ONLINE_RETRY = 2;
    private static final long ONLINE_RETRY_DELAY_MS = 30_000L;
    private static final android.os.Handler retryHandler = new android.os.Handler(Looper.getMainLooper());

    /** 进程级封面内存缓存：重建视图/滚动重绑时秒开封面，避免"默认→异步"闪烁 */
    private static final android.util.LruCache<String, Bitmap> coverCache =
            new android.util.LruCache<String, Bitmap>(32 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getAllocationByteCount();
                }
            };

    /** 目录卡（B站收藏夹/WebDAV文件夹/歌单/本地目录）封面内存缓存：同进程内切 Tab 秒回 */
    private static final android.util.LruCache<String, Bitmap> folderCoverCache =
            new android.util.LruCache<String, Bitmap>(16 * 1024 * 1024) {
                @Override
                protected int sizeOf(String key, Bitmap value) {
                    return value.getAllocationByteCount();
                }
            };

    /** 目录卡封面缓存键（按目录身份）；无稳定标识返回 null（不缓存） */
    private static String folderCoverKey(BrowseItem item) {
        if (item.source == Song.SOURCE_BILI) {
            if (item.biliFolderId > 0) return "bili|" + item.biliFolderId;
            return item.biliBvid != null ? "bili|" + item.biliBvid : null;
        }
        if (item.source == Song.SOURCE_WEBDAV) return item.url != null ? "webdav|" + item.url : null;
        if (item.source == BrowseItem.SOURCE_PLAYLIST)
            return item.playlistId > 0 ? "pl|" + item.playlistId : null;
        return item.path != null ? "local|" + item.path : null;
    }

    public interface OnItemClickListener {
        void onItemClick(BrowseItem item, int position);
    }

    public void setOnItemClickListener(OnItemClickListener listener) {
        this.listener = listener;
    }

    /** 长按监听（歌单卡片重命名/删除、曲目上移/下移/移出用）长按未处理时返回 false 交给系统 */
    public interface OnItemLongClickListener {
        boolean onItemLongClick(BrowseItem item, int position);
    }

    private OnItemLongClickListener longListener;

    public void setOnItemLongClickListener(OnItemLongClickListener listener) {
        this.longListener = listener;
    }

    public void setItems(List<BrowseItem> items) {
        this.items = items != null ? items : new ArrayList<>();
        notifyDataSetChanged();
    }

    public List<BrowseItem> getItems() {
        return new ArrayList<>(items);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        context = parent.getContext();
        attachedRv = (RecyclerView) parent;
        initItemFontSize();
        View view = LayoutInflater.from(context)
                .inflate(R.layout.item_webdav, parent, false);
        return new ViewHolder(view);
    }

    /** 宿主列表引用（轻量刷新遍历可见卡片用） */
    private RecyclerView attachedRv;

    /**
     * 轻量刷新：只更新已显示文件夹卡片的渐变底色（主色变化时），
     * 不重绑不 reset 封面——切歌取色后卡片纹丝不动（原 notifyDataSetChanged
     * 会把每张卡片“清空封面→异步回填”装一遍，目录视觉闪烁）。
     */
    public void refreshFolderGradientColors() {
        RecyclerView rv = attachedRv;
        if (rv == null) return;
        for (int i = 0; i < rv.getChildCount(); i++) {
            View child = rv.getChildAt(i);
            int pos = rv.getChildAdapterPosition(child);
            if (pos < 0 || pos >= items.size()) continue;
            if (!items.get(pos).isDirectory) continue;
            int folderCount = 0;
            for (int j = 0; j < pos; j++) {
                if (items.get(j).isDirectory) folderCount++;
            }
            int[] colors = ThemeColors.folderGradientColors(folderCount, isNightMode);
            ((ViewHolder) rv.getChildViewHolder(child))
                    .ivFolderCover.setGradientColors(colors[0], colors[1]);
        }
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        BrowseItem item = items.get(position);

        // 名称
        if (item.isDirectory) {
            holder.tvName.setText(item.name);
        } else {
            String displayName = item.song != null ? item.song.title :
                    WebDavScanner.nameWithoutExtension(item.name);
            holder.tvName.setText(displayName);
        }

        // 名称文字颜色：动态模式白/黑，非动态模式原逻辑
        holder.tvName.setTextColor(dynamicBgMode
                ? (isNightMode ? 0xFFFFFFFF : 0xFF222222)
                : ThemeColors.themedColor(isNightMode, 0xFF333333, 0xFFDDDDDD));
        // 名称字号：按屏高×2.5%，下限=12sp等效像素
        initItemFontSize();
        holder.tvName.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, itemNamePx);

        // 电台徽标行：音质分档（①）+ 延迟红绿灯（②），非电台卡隐藏
        bindRadioBadges(holder, item);

        // 图片
        if (item.isDirectory) {
            holder.ivCover.setTag(null); // 清位：防目录卡复用后旧 favicon 回调切错控件
            holder.ivCover.setVisibility(View.GONE);
            holder.ivFolderCover.setVisibility(View.VISIBLE);
            holder.ivFolderCover.setNightMode(isNightMode);
            // 中心图标分派：新建歌单卡=加号；电台分类卡/电台歌单卡（空）=radio；其余=耳机
            if (item.source == BrowseItem.SOURCE_PLAYLIST
                    && item.playlistId == BrowseItem.PLAYLIST_ID_NEW) {
                holder.ivFolderCover.setNewPlaylistStyle(true);
            } else {
                holder.ivFolderCover.setNewPlaylistStyle(false);
                holder.ivFolderCover.setRadioStyle(item.source == Song.SOURCE_RADIO
                        || (item.source == BrowseItem.SOURCE_PLAYLIST && item.playlistIsRadio));
            }
            // 计算当前文件夹在列表中是第几个文件夹，用于6色循环
            int folderCount = 0;
            for (int i = 0; i < position; i++) {
                if (items.get(i).isDirectory) folderCount++;
            }
            int[] colors = com.jingxin.jingxinmusic.util.ThemeColors.folderGradientColors(folderCount, isNightMode);
            holder.ivFolderCover.setGradientColors(colors[0], colors[1]);
            // 穿透文件夹查找第一首歌的封面；歌单卡改为取歌单内第一首歌的封面
            holder.ivFolderCover.setCoverBitmap(null); // 先清空
            // 目录卡封面内存缓存：命中直接显示，不重复穿透目录/打网络
            final String folderKey = folderCoverKey(item);
            Bitmap folderCached = folderKey != null ? folderCoverCache.get(folderKey) : null;
            if (folderCached != null) {
                holder.ivFolderCover.setCoverBitmap(folderCached);
            } else if (item.url != null && item.url.startsWith("cloud189://")) {
                // 天翼目录卡：串行队列 + 在途去重（并发穿透会打爆天翼连接线程）
                final String c189Key = item.url;
                if (c189CoverInFlight.add(c189Key)) {
                    final int pos = position;
                    cloud189CoverExecutor.execute(() -> {
                        try {
                            Bitmap cover = findFirstCoverInDirectory(item);
                            if (cover != null) {
                                if (folderKey != null) folderCoverCache.put(folderKey, cover);
                                uiHandler.post(() -> {
                                    if (holder.getAdapterPosition() == pos) {
                                        holder.ivFolderCover.setCoverBitmap(cover);
                                    }
                                });
                            }
                        } finally {
                            c189CoverInFlight.remove(c189Key);
                        }
                    });
                }
            } else {
                coverExecutor.execute(() -> {
                    Bitmap cover = item.source == BrowseItem.SOURCE_PLAYLIST
                            ? findPlaylistFirstSongCover(item.song)
                            : findFirstCoverInDirectory(item);
                    if (cover != null) {
                        if (folderKey != null) folderCoverCache.put(folderKey, cover);
                        uiHandler.post(() -> {
                            if (holder.getAdapterPosition() == position) {
                                holder.ivFolderCover.setCoverBitmap(cover);
                            }
                        });
                        return;
                    }
                    // 歌单卡兜底：本地链路全 miss（首次进入缓存未填充）→ 在线搜索
                    // （同歌曲卡 loadCover 第3步链路；命中后进内存+磁盘缓存，下次直接命中）
                    if (item.source == BrowseItem.SOURCE_PLAYLIST) {
                        fetchPlaylistCoverOnline(holder, position, item.song);
                    }
                });
            }
        } else {
            holder.ivCover.setVisibility(View.VISIBLE);
            holder.ivFolderCover.setVisibility(View.GONE);
            // 电台：favicon 直载（不走"搜歌名"的在线封面链路）
            holder.ivCover.setTag(position);
            if (item.source == Song.SOURCE_RADIO) {
                loadRadioFavicon(holder, position, item);
            } else {
                loadCover(holder, item);
            }
        }

        // 点击
        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
                listener.onItemClick(item, holder.getAdapterPosition());
            }
        });

        // 长按
        holder.itemView.setOnLongClickListener(v -> {
            if (longListener != null) {
                return longListener.onItemLongClick(item, holder.getAdapterPosition());
            }
            return false;
        });
    }

    /**
     * 电台台标封面：本地台标优先再 favicon，LRU 缓存键=台名+URL，失败靠 FolderCoverView 画渐变+radio 图标占位
     */
    private void loadRadioFavicon(ViewHolder holder, int position, BrowseItem item) {
        if (context == null) return;
        String favicon = item.song != null ? item.song.coverUrl : null;
        String name = item.song != null ? item.song.title : "";
        boolean hasUrl = favicon != null && !favicon.isEmpty();
        // 缓存键：台名+URL 联合——本地台标按台名命中，多台共用同一 favicon URL 时不可互串
        String cacheKey = name + "|" + (hasUrl ? favicon : "logo");
        Bitmap cached = coverCache.get(cacheKey);
        if (cached != null) {
            holder.ivCover.setImageBitmap(cached);
            holder.ivCover.setBackground(null);
            holder.ivCover.setColorFilter(0);
            return;
        }
        // 占位：FolderCoverView 代码画渐变+radio 图标（与目录卡同源；不走 setImageResource(inset xml)，
        // 因 inset 百分比在 API ≤23 上 inflate 失败直接空白）
        holder.ivCover.setVisibility(View.GONE);
        holder.ivFolderCover.setVisibility(View.VISIBLE);
        holder.ivFolderCover.setNightMode(isNightMode);
        holder.ivFolderCover.setRadioStyle(true);
        int[] g = ThemeColors.folderGradientColors(position, isNightMode);
        holder.ivFolderCover.setGradientColors(g[0], g[1]);
        holder.ivFolderCover.setCoverBitmap(null);
        // 无 URL 且无台名：纯兜底，不做加载
        if (!hasUrl && name.isEmpty()) return;

        synchronized (loadingCovers) {
            if (loadingCovers.contains(cacheKey)) return;
            loadingCovers.add(cacheKey);
        }
        final ImageView cover = holder.ivCover;
        coverExecutor.execute(() -> {
            Bitmap bmp = null;
            try {
                // 1. 本地台标（Download/jingxinmusic/radio/电台名.png，用户手放的优先）
                bmp = com.jingxin.jingxinmusic.util.RadioBrowserApi.loadLocalLogo(name);
                // 2. URL 落盘缓存（上次会话下载过的，秒回不打网络）
                if (bmp == null && hasUrl) {
                    bmp = com.jingxin.jingxinmusic.util.RadioBrowserApi.loadFavicon(context, favicon);
                }
                // 3. 未命中：网络下载 + 落盘（下次会话直接用）
                if (bmp == null && hasUrl) {
                    bmp = com.jingxin.jingxinmusic.util.HttpUtil.getBitmap(favicon);
                    if (bmp != null) {
                        byte[] data = com.jingxin.jingxinmusic.util.HttpUtil.getBytes(favicon);
                        com.jingxin.jingxinmusic.util.RadioBrowserApi.saveFavicon(context, favicon, data);
                    }
                }
                if (bmp != null && (bmp.getWidth() > 256 || bmp.getHeight() > 256)) {
                    bmp = BitmapUtil.scaleToMaxSize(bmp, 256);
                }
            } catch (Exception e) {
                bmp = null;
            }
            final Bitmap finalBmp = bmp;
            if (finalBmp != null) coverCache.put(cacheKey, finalBmp);
            synchronized (loadingCovers) { loadingCovers.remove(cacheKey); }
            if (finalBmp != null) {
                uiHandler.post(() -> {
                    Object tag = cover.getTag();
                    if (tag instanceof Integer && ((Integer) tag) == position) {
                        holder.ivCover.setVisibility(View.VISIBLE);
                        holder.ivFolderCover.setVisibility(View.GONE);
                        holder.ivCover.setBackground(null);
                        holder.ivCover.setColorFilter(0);
                        holder.ivCover.setImageBitmap(finalBmp);
                    }
                });
            }
        });
    }

    /**
     * 根据屏幕高度计算歌名字号（PX）
     * 纯比例缩放，无下限：竖屏 屏高×2%，横屏 屏高×2.5%
     */
    private void initItemFontSize() {
        if (itemFontSizeInited || context == null) return;
        android.util.DisplayMetrics dm = context.getResources().getDisplayMetrics();
        int screenHeight = dm.heightPixels;
        boolean isLandscape = context.getResources().getConfiguration().orientation
                == android.content.res.Configuration.ORIENTATION_LANDSCAPE;
        float ratio = isLandscape ? 0.025f : 0.02f;
        itemNamePx = screenHeight * ratio;
        itemFontSizeInited = true;
    }

    /**
     * 电台卡徽标行：无损(青)/HQ(绿)/低质(暗红) + 起播延迟灯（绿快/橙中/红慢）。
     * 无任何徽标信息时隐藏行，不占卡片高度；LED 纯色呼应全局视觉。
     */
    private void bindRadioBadges(ViewHolder holder, BrowseItem item) {
        if (!(item.source == Song.SOURCE_RADIO && item.song != null && item.song.filePath != null
                && item.song.filePath.startsWith("radio://"))) {
            holder.tvBadges.setVisibility(View.GONE);
            return;
        }
        SpannableStringBuilder sb = new SpannableStringBuilder();
        // ① 音质徽标：从 album 现成备注（"MP3 128k"）即席解析，零迁移覆盖全数据路径
        int tier = RadioBrowserApi.qualityTierFromLabel(item.song.album);
        if (tier == RadioBrowserApi.TIER_LOSSLESS) appendBadge(sb, "无损", 0xFF00E5FF);
        else if (tier == RadioBrowserApi.TIER_HQ) appendBadge(sb, "HQ", 0xFF00E676);
        else if (tier == RadioBrowserApi.TIER_LOW) appendBadge(sb, "低质", 0xFFFF5252);
        // ② 起播耗时：实测毫秒（未测不显示，播过/探测过才有；不分档，统一单色）
        Integer delay = context != null ? RadioMetricsStore.get(context).getDelay(
                item.song.filePath.substring(7)) : null;
        if (delay != null) {
            float sec = delay / 1000f;
            String txt = sec < 10f ? String.format("%.1fs", sec) : Math.round(sec) + "s";
            if (sb.length() > 0) sb.append(" · ");
            appendBadge(sb, txt, 0xFF8C9BA5);
        }
        if (sb.length() == 0) {
            holder.tvBadges.setVisibility(View.GONE);
            return;
        }
        holder.tvBadges.setVisibility(View.VISIBLE);
        holder.tvBadges.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, itemNamePx * 0.72f);
        holder.tvBadges.setText(sb);
    }

    /** 追加一枚彩色徽标（色值已含 alpha，日夜同色：LED 发光色在两种背景下均可读） */
    private static void appendBadge(SpannableStringBuilder sb, String text, int color) {
        int start = sb.length();
        sb.append(text);
        sb.setSpan(new ForegroundColorSpan(color), start, sb.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void loadCover(ViewHolder holder, BrowseItem item) {
        if (context == null) return;

        String songTitle = item.song != null ? item.song.title :
                WebDavScanner.nameWithoutExtension(item.name);
        String coverKey = songTitle;

        // 命中进程内封面缓存：直接显示，避免重建视图/重绑时"默认→异步"闪烁
        Bitmap cached = coverCache.get(coverKey);
        if (cached != null) {
            holder.ivCover.setImageBitmap(cached);
            holder.ivCover.setBackground(null);
            holder.ivCover.setColorFilter(0);
            return;
        }

        // 在线重试达上限：本轮不再打网络，保持耳机图标（重新进入页面/重启后重置）
        Integer tried = failedRetries.get(coverKey);
        if (tried != null && tried >= MAX_ONLINE_RETRY) {
            holder.ivCover.setImageResource(R.drawable.ic_music_icon);
            holder.ivCover.setBackground(ThemeColors.cardGradient(isNightMode));
            return;
        }

        // 默认封面：耳机图标，背景渐变跟随主题
        holder.ivCover.setImageResource(R.drawable.ic_music_icon);
        holder.ivCover.setBackground(ThemeColors.cardGradient(isNightMode));

        synchronized (loadingCovers) {
            if (loadingCovers.contains(coverKey)) return;
            loadingCovers.add(coverKey);
        }

        final int pos = holder.getAdapterPosition();

        coverExecutor.execute(() -> {
            Bitmap coverBitmap = null;

            boolean preferLocal = SettingsFragment.isLocalCoverPriority(context);

            // 0. 提取音频内嵌封面（开关打开时）
            if (preferLocal && item.song != null && item.song.filePath != null
                    && new File(item.song.filePath).exists()) {
                coverBitmap = CoverFetcher.extractEmbeddedCover(item.song.filePath, 200, 200);
            }

            // 1. 本地封面缓存
            if (coverBitmap == null) {
                try {
                    File coverDir = CoverLoader.getCoverDir(context);
                    if (coverDir != null) {
                        // 优先用 歌名 - 歌手.jpg 匹配
                        String artist = item.song != null ? item.song.artist : "";
                        String coverName = Song.toFileName(songTitle, artist) + ".jpg";
                        File coverFile = new File(coverDir, coverName);
                        if (coverFile.exists() && coverFile.length() > 0) {
                            coverBitmap = BitmapUtil.decodeSampledFromFile(coverFile.getAbsolutePath(), 200, 200);
                        }
                        // 回退：用歌名前缀匹配
                        if (coverBitmap == null) {
                            File[] coverFiles = coverDir.listFiles((dir, name) ->
                                    name.startsWith(songTitle) && name.endsWith(".jpg"));
                            if (coverFiles != null && coverFiles.length > 0) {
                                coverBitmap = BitmapUtil.decodeSampledFromFile(coverFiles[0].getAbsolutePath(), 200, 200);
                            }
                        }
                    }
                } catch (Exception e) {
                }
            }

            // 2. 本地歌曲从MediaStore的albumArt URI加载（降采样防OOM）
            if (coverBitmap == null && item.song != null && item.song.albumArt != null
                    && !item.song.albumArt.isEmpty()) {
                try {
                    coverBitmap = BitmapUtil.scaleToMaxSize(
                            BitmapFactory.decodeStream(
                                    context.getContentResolver().openInputStream(
                                            android.net.Uri.parse(item.song.albumArt))), 300);
                } catch (Exception e) {
                }
            }

            if (coverBitmap != null) {
                Bitmap finalBitmap = coverBitmap;
                coverCache.put(coverKey, finalBitmap);
                synchronized (loadingCovers) { loadingCovers.remove(coverKey); }
                uiHandler.post(() -> {
                    if (holder.getAdapterPosition() == pos) {
                        holder.ivCover.setBackground(null);
                        holder.ivCover.setColorFilter(0);
                        holder.ivCover.setImageBitmap(finalBitmap);
                    }
                });
                return;
            }

            // 3. 在线获取封面（与播放页统一：清洗歌名+歌手搜索，按"歌名 - 歌手"保存，缓存全应用共享）
            String onlineArtist = item.song != null && !"<unknown>".equals(item.song.artist)
                    ? item.song.artist : "";
            String searchTitle = item.song != null
                    ? Song.cleanSongTitle(songTitle, onlineArtist) : songTitle;
            CoverFetcher.fetchCover(searchTitle, onlineArtist, new CoverFetcher.CoverCallback() {
                @Override
                public void onCoverFetched(Bitmap coverBitmap) {
                    try {
                        File coverDir = CoverLoader.getCoverDir(context);
                        if (coverDir != null) {
                            coverDir.mkdirs();
                            String coverName = Song.toFileName(songTitle, onlineArtist) + ".jpg";
                            File coverFile = new File(coverDir, coverName);
                            if (!coverFile.exists()) {
                                java.io.FileOutputStream fos = new java.io.FileOutputStream(coverFile);
                                coverBitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                                fos.close();
                            }
                        }
                    } catch (Exception e) {
                    }
                    synchronized (loadingCovers) { loadingCovers.remove(coverKey); }
                    coverCache.put(coverKey, coverBitmap);
                    uiHandler.post(() -> {
                        if (holder.getAdapterPosition() == pos) {
                            holder.ivCover.setBackground(null);
                            holder.ivCover.setColorFilter(0);
                            holder.ivCover.setImageBitmap(coverBitmap);
                        }
                    });
                }

                @Override
                public void onError(String errorMessage) {
                    synchronized (loadingCovers) { loadingCovers.remove(coverKey); }
                    // 失败重试：30 秒后自动再试一轮（最多 2 轮），避免耳机图标长期挂住；
                    // 成功后直接刷新挂耳机的那个格子（holder/pos 竞态用绑定位置校验防护）
                    Integer roundBox = failedRetries.get(coverKey);
                    int round = roundBox != null ? roundBox : 0;
                    if (round >= MAX_ONLINE_RETRY) return;
                    failedRetries.put(coverKey, round + 1);
                    retryHandler.postDelayed(() -> {
                        // 进程级缓存已命中（其他页面拉到了）就不重试
                        if (coverCache.get(coverKey) != null) {
                            failedRetries.remove(coverKey);
                            return;
                        }
                        // 仍需拉取：直接打在线链，成功则按标准链路入盘/入缓存
                        loadOnlineCoverOnly(songTitle, item, holder, pos);
                    }, ONLINE_RETRY_DELAY_MS);
                }
            });
        });
    }

    /** 失败重试专用：跳过内嵌/磁盘（前轮已确 miss），只补一次在线获取 */
    private void loadOnlineCoverOnly(String songTitle, BrowseItem item, ViewHolder holder, int pos) {
        if (context == null || item == null) return;
        String coverKey = songTitle;
        String onlineArtist = item.song != null && !"<unknown>".equals(item.song.artist)
                ? item.song.artist : "";
        String searchTitle = item.song != null
                ? Song.cleanSongTitle(songTitle, onlineArtist) : songTitle;
        CoverFetcher.fetchCover(searchTitle, onlineArtist, new CoverFetcher.CoverCallback() {
            @Override
            public void onCoverFetched(Bitmap coverBitmap) {
                try {
                    File coverDir = CoverLoader.getCoverDir(context);
                    if (coverDir != null) {
                        coverDir.mkdirs();
                        String coverName = Song.toFileName(songTitle, onlineArtist) + ".jpg";
                        File coverFile = new File(coverDir, coverName);
                        if (!coverFile.exists()) {
                            java.io.FileOutputStream fos = new java.io.FileOutputStream(coverFile);
                            coverBitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                            fos.close();
                        }
                    }
                } catch (Exception e) {
                }
                failedRetries.remove(coverKey);
                coverCache.put(coverKey, coverBitmap);
                uiHandler.post(() -> {
                    // 格子仍展示同一条目才直接换图，否则留给重绑时命中内存缓存
                    if (holder.getAdapterPosition() == pos) {
                        holder.ivCover.setBackground(null);
                        holder.ivCover.setColorFilter(0);
                        holder.ivCover.setImageBitmap(coverBitmap);
                    }
                });
            }

            @Override
            public void onError(String errorMessage) {
                Integer roundBox = failedRetries.get(coverKey);
                int round = roundBox != null ? roundBox : 0;
                if (round < MAX_ONLINE_RETRY) {
                    failedRetries.put(coverKey, round + 1);
                    retryHandler.postDelayed(() -> {
                        if (coverCache.get(coverKey) != null) {
                            failedRetries.remove(coverKey);
                            return;
                        }
                        loadOnlineCoverOnly(songTitle, item, holder, pos);
                    }, ONLINE_RETRY_DELAY_MS);
                }
            }
        });
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    @Override
    public void onViewRecycled(@NonNull ViewHolder holder) {
        super.onViewRecycled(holder);
        holder.ivCover.setImageDrawable(null);
        holder.ivCover.setColorFilter(0);
        holder.ivCover.setBackground(null);
        holder.ivFolderCover.setCoverBitmap(null);
    }

    /**
     * 歌单卡封面：歌单内第一首歌的封面
     * 链路：进程缓存→本地封面缓存（磁盘解码）→内嵌/albumArt→coverUrl 网络直载，
     * 全部未命中保持渐变目录卡。
     * 注意：coverCache 位图被歌曲卡共享，严禁交给 BitmapUtil.scaleToMaxSize
     * （其会回收源图，曾致共享位图被回收后二次访问崩溃），缓存路径只走副本缩放。
     */
    private String playlistCoverKey(Song song) {
        return song.title + "|" + (song.filePath != null ? song.filePath : "")
                + "|" + (song.coverUrl != null ? song.coverUrl : "");
    }

    private Bitmap findPlaylistFirstSongCover(Song song) {
        if (song == null || song.title == null || song.title.isEmpty()) return null;
        final String key = playlistCoverKey(song);
        try {
            Bitmap cached = coverCache.get(key);
            if (cached != null) {
                if (!cached.isRecycled()) return safeScaleCopy(cached, 300);
                coverCache.remove(key); // 污染条目清除
            }
            Bitmap disk = CoverLoader.findCachedCoverByName(context, song.title);
            if (disk != null) {
                coverCache.put(key, disk);
                return disk;
            }
            // 歌单卡首屏即取歌单内首曲的内嵌封面：不依赖「本地优先」开关，
            // 避免首次进歌单卡只能走在线（慢/无网→空白），本地命中即回写内存，二次进入秒出
            if (song.filePath != null && new File(song.filePath).exists()) {
                Bitmap emb = CoverFetcher.extractEmbeddedCover(song.filePath, 200, 200);
                if (emb != null) {
                    coverCache.put(key, emb);
                    return emb;
                }
            }
            if (song.albumArt != null && !song.albumArt.isEmpty()) {
                // 降采样解码：大专辑封面不在低内存设备（车机）上全解 OOM
                Bitmap art = BitmapUtil.decodeSampledFromUri(context, song.albumArt, 300, 300);
                if (art != null) {
                    coverCache.put(key, art);
                    return art;
                }
            }
            // B站视频封面/电台favicon
            if (song.coverUrl != null && !song.coverUrl.isEmpty()) {
                Bitmap net = com.jingxin.jingxinmusic.util.HttpUtil.getBitmap(song.coverUrl);
                if (net != null && !net.isRecycled()) {
                    coverCache.put(key, net);
                    return safeScaleCopy(net, 300);
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /**
     * 歌单卡在线封面兜底：清洗歌名+歌手搜索（与歌曲卡统一链路），命中后存磁盘+内存缓存
     * 并刷卡片；去重用 loadingCovers 防多卡同发。
     */
    private void fetchPlaylistCoverOnline(ViewHolder holder, int position, Song song) {
        if (context == null || song == null || song.title == null || song.title.isEmpty()) return;
        // 去重/缓存键用「歌名+来源」身份，避免同名不同歌互跳（第一张同名卡占用键导致第二张永不请求）
        final String coverKey = playlistCoverKey(song);
        synchronized (loadingCovers) {
            if (loadingCovers.contains(coverKey)) return;
            loadingCovers.add(coverKey);
        }
        String onlineArtist = song.artist != null && !"<unknown>".equals(song.artist)
                ? song.artist : "";
        String searchTitle = Song.cleanSongTitle(song.title, onlineArtist);
        CoverFetcher.fetchCover(searchTitle, onlineArtist, new CoverFetcher.CoverCallback() {
            @Override
            public void onCoverFetched(Bitmap coverBitmap) {
                try {
                    File coverDir = CoverLoader.getCoverDir(context);
                    if (coverDir != null) {
                        coverDir.mkdirs();
                        String coverName = Song.toFileName(song.title, onlineArtist) + ".jpg";
                        File coverFile = new File(coverDir, coverName);
                        if (!coverFile.exists()) {
                            java.io.FileOutputStream fos = new java.io.FileOutputStream(coverFile);
                            coverBitmap.compress(Bitmap.CompressFormat.JPEG, 90, fos);
                            fos.close();
                        }
                    }
                } catch (Exception e) {
                }
                synchronized (loadingCovers) { loadingCovers.remove(coverKey); }
                coverCache.put(coverKey, coverBitmap);
                uiHandler.post(() -> {
                    if (holder.getAdapterPosition() == position) {
                        holder.ivFolderCover.setCoverBitmap(coverBitmap);
                    }
                });
            }

            @Override
            public void onError(String errorMessage) {
                synchronized (loadingCovers) { loadingCovers.remove(coverKey); }
            }
        });
    }

    /**
     * 安全缩放：只造副本不回收源图（区别于 scaleToMaxSize 的回收源图行为），
     * 用于共享位图（coverCache）与来路不明的位图；超限才缩，未超限原样返回
     */
    private static Bitmap safeScaleCopy(Bitmap src, int maxPx) {
        if (src == null || src.isRecycled()) return null;
        int w = src.getWidth();
        int h = src.getHeight();
        if (w <= maxPx && h <= maxPx) return src;
        float scale = Math.min((float) maxPx / w, (float) maxPx / h);
        try {
            return Bitmap.createScaledBitmap(src, Math.max(1, (int) (w * scale)),
                    Math.max(1, (int) (h * scale)), true);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 穿透文件夹查找第一首歌的封面
     * 本地目录：直接扫描文件系统
     * WebDAV目录：远程扫描子目录
     */
    private Bitmap findFirstCoverInDirectory(BrowseItem dirItem) {
        Bitmap result;
        if (dirItem.url != null && dirItem.url.startsWith("cloud189://")) {
            // 天翼目录：同 WebDAV 机制——穿透找第一首歌名 → 用已缓存歌封面 → 目录级落盘
            result = findCloud189Cover(dirItem);
        } else if (dirItem.source == Song.SOURCE_WEBDAV) {
            result = findWebDavCover(dirItem);
        } else if (dirItem.source == Song.SOURCE_BILI) {
            result = findBiliCover(dirItem);
        } else if (dirItem.source == Song.SOURCE_RADIO) {
            // 电台分类目录卡：回退为纯渐变目录卡（不继承下层封面）
            // 曾尝试“分类缓存里第一个台的 favicon”，引入后分类页加载变慢，已整体回退
            result = null;
        } else {
            // 本地目录：直接扫描文件系统
            String dirPath = dirItem.path != null ? dirItem.path : dirItem.url;
            if (dirPath == null) return null;
            result = scanDirectoryForCover(new File(dirPath));
        }
        return BitmapUtil.scaleToMaxSize(result, 300);
    }

    /** B站目录封面：多P视频取首分P封面；收藏夹目录（第一级）从下面第一个视频继承 */
    private Bitmap findBiliCover(BrowseItem dirItem) {
        try {
            com.jingxin.jingxinmusic.util.BiliConfig config =
                    new com.jingxin.jingxinmusic.util.BiliConfig(context);

            // 收藏夹目录：优先用收藏夹列表自带的封面（避免为找封面逐页拉取整个收藏夹）
            if (dirItem.biliBvid == null || dirItem.biliBvid.isEmpty()) {
                if (dirItem.biliCover != null && !dirItem.biliCover.isEmpty()) {
                    Bitmap direct = com.jingxin.jingxinmusic.util.HttpUtil.getBitmap(dirItem.biliCover);
                    if (direct != null) return direct;
                }
                long folderId = dirItem.biliFolderId;
                if (folderId <= 0) return null;
                java.util.List<com.jingxin.jingxinmusic.util.BiliApi.FavoriteItem> items =
                        com.jingxin.jingxinmusic.util.BiliApi.getFavoriteItems(folderId, config);
                if (items == null || items.isEmpty()) return null;
                String cover = items.get(0).cover;
                if (cover != null && !cover.isEmpty()) {
                    return com.jingxin.jingxinmusic.util.HttpUtil.getBitmap(cover);
                }
                return null;
            }

            // 获取分P列表，取第一首的标题
            String bvid = dirItem.biliBvid;
            java.util.List<com.jingxin.jingxinmusic.util.BiliApi.VideoPage> pages =
                    com.jingxin.jingxinmusic.util.BiliApi.getVideoPages(bvid, config);
            if (pages == null || pages.isEmpty()) return null;

            // 用第一首分P标题查找本地封面缓存
            String firstTitle = pages.get(0).part;
            if (firstTitle != null && !firstTitle.isEmpty()) {
                // 去除编号前缀（如001.）
                firstTitle = firstTitle.replaceAll("^\\d{1,3}[.\\s\\-]+", "").trim();
                // 去除HTML标签
                firstTitle = firstTitle.replaceAll("<[^>]+>", "").trim();
            }
            if (firstTitle != null && !firstTitle.isEmpty()) {
                Bitmap cached = CoverLoader.findCachedCoverByName(context, firstTitle);
                if (cached != null) {
                    return cached;
                }
            }

            // 降级：从视频封面URL下载
            String coverUrl = dirItem.biliCover;
            if (coverUrl != null && !coverUrl.isEmpty()) {
                Bitmap cover = com.jingxin.jingxinmusic.util.HttpUtil.getBitmap(coverUrl);
                if (cover != null) {
                    return cover;
                }
            }
        } catch (Exception e) {
        }
        return null;
    }

    /** WebDAV目录：先查本地缓存，未命中则远程扫描 */
    /** 天翼目录封面：目录级缓存 → 穿透找第一首歌名 → 已缓存歌封面落盘目录键 */
    private Bitmap findCloud189Cover(BrowseItem dirItem) {
        try {
            String dirUrl = dirItem.url; // cloud189://<folderId>
            if (dirUrl == null) return null;

            // 第0步：目录级缓存（与 WebDAV 共用缓存目录，键不同协议不撞）
            File cacheDir = getWebDavCacheDir();
            if (cacheDir != null) {
                File cacheFile = new File(cacheDir, webdavUrlToCacheName(dirUrl));
                if (cacheFile.exists() && cacheFile.length() > 0) {
                    Bitmap cached = BitmapUtil.decodeSampledFromFile(cacheFile.getAbsolutePath(), 200, 200);
                    if (cached != null) return cached;
                }
            }

            // 穿透找第一首音乐文件名（天翼签名 API，含会话自动续期）
            String songName = findFirstCloud189SongName(dirUrl, 3);
            if (songName != null) {
                Bitmap cover = CoverLoader.findCachedCoverByName(context, songName);
                if (cover == null) {
                    // 本地歌封面缺失：在线补搜一次（串行队列内，不占 UI），
                    // 命中落盘歌封面缓存（后续该歌在歌曲卡/播放页也直接命中），
                    // 再落目录级缓存 —— 目录封面与歌封面形成闭环
                    cover = fetchCoverBlocking(songName);
                }
                if (cover != null && cacheDir != null) {
                    saveCoverCache(cover, new File(cacheDir, webdavUrlToCacheName(dirUrl)));
                    return cover;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 串行线程内同步在线搜封面（天翼目录封面补搜用） */
    private Bitmap fetchCoverBlocking(String songName) {
        try {
            String clean = com.jingxin.jingxinmusic.util.CoverFetcher.cleanTitleForSearch(songName);
            java.util.concurrent.CountDownLatch latch = new java.util.concurrent.CountDownLatch(1);
            final Bitmap[] out = new Bitmap[1];
            com.jingxin.jingxinmusic.util.CoverFetcher.fetchCover(clean, "", new com.jingxin.jingxinmusic.util.CoverFetcher.CoverCallback() {
                @Override
                public void onCoverFetched(Bitmap coverBitmap) {
                    out[0] = coverBitmap;
                    latch.countDown();
                }
                @Override
                public void onError(String errorMessage) {
                    latch.countDown();
                }
            });
            latch.await(30, java.util.concurrent.TimeUnit.SECONDS);
            return out[0];
        } catch (Exception e) {
            return null;
        }
    }

    /** 递归扫描天翼目录找第一首音乐文件名 */
    private String findFirstCloud189SongName(String dirUrl, int maxDepth) {
        if (maxDepth <= 0) return null;
        try {
            String folderId = dirUrl.startsWith("cloud189://")
                    ? dirUrl.substring("cloud189://".length()) : dirUrl;
            com.jingxin.jingxinmusic.util.Cloud189Api api =
                    new com.jingxin.jingxinmusic.util.Cloud189Api(context);
            java.util.List<com.jingxin.jingxinmusic.util.Cloud189Api.DavItem> items;
            try {
                items = api.listDir(folderId);
            } catch (java.io.IOException e) {
                android.util.Log.w("C189Cover", "listDir IOException: " + e.getMessage());
                if ("AUTH_EXPIRED".equals(e.getMessage()) && api.refreshSession()) {
                    items = api.listDir(folderId);
                } else {
                    return null;
                }
            }
            if (items == null) return null;
            for (com.jingxin.jingxinmusic.util.Cloud189Api.DavItem item : items) {
                // listDir 返回的文件项已在 API 层按音乐扩展名过滤，非目录即歌（name 已去扩展名）
                if (!item.isDirectory) {
                    return item.name;
                }
            }
            for (com.jingxin.jingxinmusic.util.Cloud189Api.DavItem item : items) {
                if (item.isDirectory) {
                    String result = findFirstCloud189SongName(item.url, maxDepth - 1);
                    if (result != null) return result;
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private Bitmap findWebDavCover(BrowseItem dirItem) {

        try {
            String dirUrl = dirItem.url;
            if (dirUrl == null) return null;
            // 确保以/结尾
            if (!dirUrl.endsWith("/")) dirUrl = dirUrl + "/";

            // 第0步：检查本地WebDAV封面缓存
            File webdavCacheDir = getWebDavCacheDir();
            if (webdavCacheDir != null) {
                String cacheFileName = webdavUrlToCacheName(dirUrl);
                File cacheFile = new File(webdavCacheDir, cacheFileName);
                if (cacheFile.exists() && cacheFile.length() > 0) {
                    Bitmap cached = BitmapUtil.decodeSampledFromFile(cacheFile.getAbsolutePath(), 200, 200);
                    if (cached != null) {
                        return cached;
                    }
                }
            }

            // 多源：按 URL 找归属源，找不到按激活源兜底
            com.jingxin.jingxinmusic.model.NetSource src =
                    com.jingxin.jingxinmusic.util.NetSourceStore.getInstance(context).matchByUrl(dirUrl);
            if (src == null) src = com.jingxin.jingxinmusic.util.NetSourceStore.getInstance(context).activeWebDav();
            if (src == null || !src.isConfigured()) return null;

            com.jingxin.jingxinmusic.util.WebDavScanner scanner =
                    new com.jingxin.jingxinmusic.util.WebDavScanner(src);

            // 递归查找第一首音乐文件
            String songName = findFirstSongName(scanner, dirUrl, 3);
            if (songName != null) {
                // 从在线缓存中查找封面
                Bitmap cover = CoverLoader.findCachedCoverByName(context, songName);
                if (cover != null) {
                    // 保存到WebDAV本地缓存
                    saveCoverCache(cover, new File(webdavCacheDir, webdavUrlToCacheName(dirUrl)));
                    return cover;
                }
            }
        } catch (Exception e) {
        }
        return null;
    }

    /** 获取WebDAV封面本地缓存目录 */
    private File getWebDavCacheDir() {
        try {
            File dir = new File(context.getExternalFilesDir(null), "webdav_covers");
            if (!dir.exists()) dir.mkdirs();
            return dir;
        } catch (Exception e) {
            return null;
        }
    }

    /** 将WebDAV URL转换为缓存文件名（MD5摘要避免特殊字符） */
    private static String webdavUrlToCacheName(String url) {
        return md5Hex(url) + ".jpg";
    }

    private void saveCoverCache(Bitmap bitmap, File outputFile) {
        try {
            Bitmap scaled = bitmap;
            if (bitmap.getWidth() > 200 || bitmap.getHeight() > 200) {
                int size = Math.min(bitmap.getWidth(), bitmap.getHeight());
                float scale = 200f / size;
                scaled = Bitmap.createScaledBitmap(bitmap,
                    (int)(bitmap.getWidth() * scale),
                    (int)(bitmap.getHeight() * scale), true);
            }
            FileOutputStream fos = new FileOutputStream(outputFile);
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, fos);
            fos.close();
        } catch (Exception e) {
        }
    }

    /** 递归扫描WebDAV目录找第一首音乐文件名 */
    private String findFirstSongName(com.jingxin.jingxinmusic.util.WebDavScanner scanner,
                                      String dirUrl, int maxDepth) {
        if (maxDepth <= 0) return null;
        try {
            java.util.List<com.jingxin.jingxinmusic.util.WebDavScanner.DavItem> items =
                    scanner.listDirectory(dirUrl);
            if (items == null) return null;

            // 先找当前目录的音乐文件
            for (com.jingxin.jingxinmusic.util.WebDavScanner.DavItem item : items) {
                if (!item.isDirectory && WebDavScanner.isMusicFile(item.name)) {
                    return com.jingxin.jingxinmusic.util.WebDavScanner.nameWithoutExtension(item.name);
                }
            }
            // 穿透子文件夹
            for (com.jingxin.jingxinmusic.util.WebDavScanner.DavItem item : items) {
                if (item.isDirectory) {
                    String result = findFirstSongName(scanner, item.url, maxDepth - 1);
                    if (result != null) return result;
                }
            }
        } catch (Exception e) {
        }
        return null;
    }

    /**
     * 递归扫描目录，找第一首音乐文件的封面
     * 第0步：检查目录下是否有缓存封面 .cover_cache.jpg，有则直接返回
     * 找到封面后保存为 .cover_cache.jpg 加速后续访问
     */
    private static final String COVER_CACHE_NAME = ".cover_cache.jpg";
    private static final String COVER_CACHE_META = ".cover_cache_meta.txt";

    private Bitmap scanDirectoryForCover(File dir) {
        if (dir == null || !dir.isDirectory()) return null;

        // 第0步：检查缓存封面文件（校验目录指纹，目录音乐文件变化则缓存失效）
        File cacheFile = new File(dir, COVER_CACHE_NAME);
        if (cacheFile.exists() && !isDirCoverCacheValid(dir)) {
            cacheFile.delete();
            new File(dir, COVER_CACHE_META).delete();
        }
        if (cacheFile.exists() && cacheFile.length() > 0) {
            Bitmap cached = BitmapUtil.decodeSampledFromFile(cacheFile.getAbsolutePath(), 200, 200);
            if (cached != null) {
                return cached;
            }
        }
        
        File[] files = dir.listFiles();
        if (files == null) return null;

        // 第一轮：尝试内嵌封面和MediaStore albumArt
        for (File f : files) {
            if (f.isFile() && WebDavScanner.isMusicFile(f.getName())) {
                // 1. 内嵌封面
                Bitmap cover = CoverFetcher.extractEmbeddedCover(f.getAbsolutePath(), 200, 200);
                if (cover != null) {
                    saveDirCoverCache(dir, cover);
                    return cover;
                }
                // 2. MediaStore albumArt
                cover = getAlbumArtFromMediaStore(f.getAbsolutePath());
                if (cover != null) {
                    saveDirCoverCache(dir, cover);
                    return cover;
                }
            }
        }
        // 第二轮：尝试在线封面缓存
        for (File f : files) {
            if (f.isFile() && WebDavScanner.isMusicFile(f.getName())) {
                Bitmap cover = CoverLoader.findCachedCoverByFilePath(context, f.getAbsolutePath());
                if (cover != null) {
                    saveDirCoverCache(dir, cover);
                    return cover;
                }
            }
        }
        // 第三轮：穿透子文件夹
        for (File f : files) {
            if (f.isDirectory()) {
                Bitmap cover = scanDirectoryForCover(f);
                if (cover != null) {
                    saveDirCoverCache(dir, cover);
                    return cover;
                }
            }
        }
        return null;
    }

    /** 保存目录封面缓存：写jpg + 写目录指纹meta（目录音乐文件变化时缓存失效） */
    private void saveDirCoverCache(File dir, Bitmap bitmap) {
        saveCoverCache(bitmap, new File(dir, COVER_CACHE_NAME));
        writeTextFile(new File(dir, COVER_CACHE_META), computeDirFingerprint(dir));
    }

    /** 目录封面缓存是否有效：meta指纹与当前目录音乐文件列表一致 */
    private static boolean isDirCoverCacheValid(File dir) {
        File metaFile = new File(dir, COVER_CACHE_META);
        if (!metaFile.exists()) return false;
        String meta = readTextFile(metaFile);
        return meta != null && meta.equals(computeDirFingerprint(dir));
    }

    /** 目录第一层音乐文件指纹（名字+大小 MD5，排序后摘要） */
    private static String computeDirFingerprint(File dir) {
        try {
            File[] files = dir.listFiles();
            if (files == null) return "";
            List<String> names = new ArrayList<>();
            for (File f : files) {
                if (f.isFile() && WebDavScanner.isMusicFile(f.getName())) {
                    names.add(f.getName() + ":" + f.length());
                }
            }
            java.util.Collections.sort(names);
            StringBuilder sb = new StringBuilder();
            for (String n : names) sb.append(n).append('\n');
            return md5Hex(sb.toString());
        } catch (Exception e) {
            return "";
        }
    }

    private static String md5Hex(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(s.getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    private static void writeTextFile(File file, String content) {
        try {
            FileOutputStream fos = new FileOutputStream(file);
            fos.write(content.getBytes("UTF-8"));
            fos.close();
        } catch (Exception e) {
        }
    }

    private static String readTextFile(File file) {
        try {
            java.io.FileInputStream fis = new java.io.FileInputStream(file);
            byte[] buf = new byte[(int) file.length()];
            int read = fis.read(buf);
            fis.close();
            return read > 0 ? new String(buf, 0, read, "UTF-8") : "";
        } catch (Exception e) {
            return null;
        }
    }
    
    /** 从MediaStore获取albumArt */
    private Bitmap getAlbumArtFromMediaStore(String filePath) {
        try {
            android.database.Cursor cursor = context.getContentResolver().query(
                    android.provider.MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    new String[]{android.provider.MediaStore.Audio.Media.ALBUM_ID},
                    android.provider.MediaStore.Audio.Media.DATA + "=?",
                    new String[]{filePath},
                    null);
            if (cursor != null) {
                try {
                    if (cursor.moveToFirst()) {
                        long albumId = cursor.getLong(0);
                        android.net.Uri albumArtUri = android.content.ContentUris.withAppendedId(
                                android.net.Uri.parse("content://media/external/audio/albumart"),
                                albumId);
                        return BitmapUtil.scaleToMaxSize(
                                android.provider.MediaStore.Images.Media.getBitmap(
                                        context.getContentResolver(), albumArtUri), 300);
                    }
                } finally {
                    cursor.close();
                }
            }
        } catch (Exception e) {
            // albumArt不可用，静默处理
        }
        return null;
    }

    static class ViewHolder extends RecyclerView.ViewHolder {
        SquareImageView ivCover;
        FolderCoverView ivFolderCover;
        TextView tvName;
        TextView tvBadges;

        ViewHolder(View view) {
            super(view);
            ivCover = view.findViewById(R.id.iv_cover);
            ivFolderCover = view.findViewById(R.id.iv_folder_cover);
            tvName = view.findViewById(R.id.tv_name);
            tvBadges = view.findViewById(R.id.tv_badges);
        }
    }
}
