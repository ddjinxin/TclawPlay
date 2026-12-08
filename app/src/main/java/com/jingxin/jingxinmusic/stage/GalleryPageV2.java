package com.jingxin.jingxinmusic.stage;

import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.view.GalleryCoverAdapter;
import com.jingxin.jingxinmusic.view.GalleryLayoutManager;
import com.jingxin.jingxinmusic.view.LyricView;
import com.jingxin.jingxinmusic.view.SongTitleBar;

import java.util.List;

/**
 * 画廊风格页面 V2（第10风格，3D 封面墙）
 *
 * 本页为实现原创的"轨道式封面墙"：
 * - 横竖屏统一：左右滑动的水平圆形轨道，两侧封面绕 Y 轴侧转、向中心叠靠，中心吸附；
 * - 透视效果：侧转角随偏移线性增大（每偏移一个封面宽转 9°，封顶 35°），
 *   缩放从中心 100% 渐变到 0.88，叠靠量含旋转收缩 + 0.4 倍封面宽的推进；
 * - 交互：滑动只改变选中，点按中心封面播放选中曲，点按两侧封面先滚到中心；
 *   外部切歌时封面墙向最近方向滚到当前曲；播放列表首尾循环相接；
 * - 当前播放曲封面持续小幅摇摆作为视觉标记；
 * - 竖屏显示歌名/歌手+歌词，横屏只显示歌词；顶栏与底部控制区按设置自动隐藏。
 */
public class GalleryPageV2 extends StandardPageBase {

    public interface Actions extends StagePage.Actions {
        List<Song> getPlaylist();
        int getCurrentIndex();
        void playSongAt(int delta);
        void playSongAtPosition(int queueIndex);
    }

    private Actions galleryActions;

    private RecyclerView gallery;      // 竖屏：垂直封面流
    private RecyclerView galleryL;     // 横屏：水平封面墙
    private GalleryCoverAdapter adapter;
    private GalleryCoverAdapter adapterL;
    private GalleryLayoutManager layoutManager;
    private GalleryLayoutManager layoutManagerL;

    /** 当前播放索引（布局重排时回到这一项） */
    private int currentIndex = 0;
    /** 上一次布局算出的封面尺寸，尺寸变化才重新居中 */
    private int lastPortraitItem = 0;
    private int lastLandscapeItem = 0;
    /** 横屏歌词高度占倒影高度的比例（单行歌词叠在倒影上） */
    private static final float LYRIC_REFLECTION_RATIO = 0.85f;
    /** 列表长度版本：歌单变化（循环基数变化）时强制定位居中 */
    private int lastLoopVersion = -1;

    public GalleryPageV2(com.jingxin.jingxinmusic.scene.CoverSceneHelper helper) {
        super(helper);
    }

    public void setActions(Actions actions) {
        super.setActions(actions);
        this.galleryActions = actions;
    }

    @Override
    public void install(LayoutInflater inflater, ViewGroup host) {
        super.install(inflater, host);
        gallery = portraitRoot.findViewById(R.id.gv2_gallery);
        galleryL = landscapeRoot.findViewById(R.id.gv2_gallery_land);

        adapter = new GalleryCoverAdapter(gallery.getContext(), h.executor);
        adapter.setOnCoverClickListener(pos -> onCoverClick(false, pos));
        adapterL = new GalleryCoverAdapter(galleryL.getContext(), h.executor);
        adapterL.setOnCoverClickListener(pos -> onCoverClick(true, pos));
        gallery.setAdapter(adapter);
        galleryL.setAdapter(adapterL);
        bindRail(gallery, layoutManager = new GalleryLayoutManager(), adapter);
        bindRail(galleryL, layoutManagerL = new GalleryLayoutManager(), adapterL);

        // 3D 侧转需要向两侧伸展，页面根不裁剪子内容
        ((ViewGroup) portraitRoot).setClipChildren(false);
        ((ViewGroup) portraitRoot).setClipToPadding(false);
        ((ViewGroup) landscapeRoot).setClipChildren(false);
        ((ViewGroup) landscapeRoot).setClipToPadding(false);
    }

    /** 组装一个方向的封面墙：轨道布局 + 3D 变换 + 选中回调 */
    private void bindRail(RecyclerView rv, GalleryLayoutManager lm, GalleryCoverAdapter a) {
        lm.setItemDimension(new GalleryLayoutManager.ItemDimension() {
            @Override public int itemWidth() { return Math.max(1, a.getItemSize()); }
            @Override public int itemHeight() { return Math.max(1, a.getItemHeight()); }
        });
        rv.setLayoutManager(lm);
        rv.setItemAnimator(null);
        // 中心吸附：滚动停止后最近封面回到正中
        new androidx.recyclerview.widget.LinearSnapHelper().attachToRecyclerView(rv);
        // 每帧滚动后按"中心偏移"应用 3D 变换
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                applyRailTransforms(lm);
            }
            @Override public void onScrollStateChanged(@NonNull RecyclerView r, int newState) {
                lm.onScrollStateChangedForSelect(newState);
                if (newState == RecyclerView.SCROLL_STATE_IDLE) applyRailTransforms(lm);
            }
        });
        rv.getViewTreeObserver().addOnGlobalLayoutListener(
                () -> applyRailTransforms(lm)); // 尺寸变化后重刷变换
        // 布局管理器重排/补位完成即刷新变换（不依赖 VTO，见 setRelayoutListener 注释）
        lm.setRelayoutListener(() -> applyRailTransforms(lm));
        // 跨窗口重挂兜底：乐酷悬浮剥离/回挂 fragment_container 时旧窗口 VTO
        // 监听全部失效，回到任一窗口后立即按当前几何重刷一次
        rv.addOnAttachStateChangeListener(new View.OnAttachStateChangeListener() {
            @Override public void onViewAttachedToWindow(View v) {
                v.post(() -> applyRailTransforms(lm));
            }
            @Override public void onViewDetachedFromWindow(View v) {
            }
        });
    }

    /** 对已挂载的每个封面按相对中心偏移应用 3D 变换 */
    private void applyRailTransforms(GalleryLayoutManager lm) {
        int size = lm.currentItemWidth();
        if (size <= 0) return;
        int center = lm.contentCenterX();
        for (int i = 0; i < lm.mountedChildCount(); i++) {
            View c = lm.mountedChildAt(i);
            if (c == null) continue;
            float offset = ((lm.childLeft(c) + lm.childRight(c)) / 2f - center) / size;
            applyRailTransform(c, offset);
        }
    }

    // ===================== 3D 轨道透视（原创参数） =====================

    /**
     * 侧转变换：offset 为子项中心相对内容区中心的偏移、按封面宽归一
     * （单位=一个封面宽；0=正中，+1=右邻位，-1=左邻位）。
     * 参数（自定）：
     *   - 侧转角：每偏移一个封面宽转 9°，封顶 35°；
     *   - 缩放：中心 1.0，线性渐变到 0.88（offset≥1 后恒定）；
     *   - 叠靠：旋转投影收缩量 + 0.40×封面宽的推进，两侧向中心收拢；
     *   - 层次：中心封面置顶，两侧按 |offset| 递减压在下层。
     * 枢轴取内侧边缘（右封面枢轴在右缘），侧转像"翻书页"一样向中心收。
     */
    private void applyRailTransform(View page, float offset) {
        final float SIDE_ANGLE_PER_UNIT = 9.0f;   // 每偏移单位侧转角
        final float SIDE_ANGLE_MAX = 35.0f;       // 侧转角上限
        final float SIDE_SCALE_MIN = 0.88f;       // 两侧最小缩放
        final float SIDE_PUSH_RATIO = 0.40f;      // 叠靠推进比例

        int w = page.getWidth();
        int h = page.getHeight();
        if (w <= 0 || h <= 0) return;
        // 枢轴取封面中心（封面为顶部正方形，倒影不计入旋转/缩放中心）
        float pivotY = w / 2f;

        float abs = Math.abs(offset);
        float clamped = Math.min(abs, 1.0f);
        float angle = Math.min(abs * SIDE_ANGLE_PER_UNIT, SIDE_ANGLE_MAX);
        float cos = (float) Math.cos(Math.toRadians(angle));
        float collapse = (w - cos * w) + abs * SIDE_PUSH_RATIO * w;
        float scale = 1.0f - (1.0f - SIDE_SCALE_MIN) * clamped;

        page.setScaleX(scale);
        page.setScaleY(scale);
        page.setZ(offset == 0f ? 1f : -abs);

        if (offset > 0f) {          // 右侧：枢轴右缘，负角侧转向中心收
            page.setPivotX(w);
            page.setPivotY(pivotY);
            page.setTranslationX(-collapse);
        } else if (offset < 0f) {   // 左侧镜像
            page.setPivotX(0f);
            page.setPivotY(pivotY);
            page.setTranslationX(collapse);
        } else {                    // 中心
            page.setPivotX(w / 2f);
            page.setPivotY(pivotY);
        }
        page.setRotationY(offset >= 0f ? -angle : angle);
        page.setRotationX(0f);
        if (offset == 0f) page.setTranslationX(0f);
    }

    // ===================== 交互 =====================

    /** 点按封面：中心项直接播放；两侧项先滚到中心。位置为循环列表位置 */
    private void onCoverClick(boolean landscape, int position) {
        GalleryLayoutManager lm = landscape ? layoutManagerL : layoutManager;
        RecyclerView rv = landscape ? galleryL : gallery;
        GalleryCoverAdapter a = landscape ? adapterL : adapter;
        if (lm == null || rv == null || a == null || galleryActions == null) return;
        // 触摸封面即视为控制区活动：重置自动隐藏计时（隐藏态下同时呼出控制区）
        galleryActions.onV2ControlsTouched();
        if (lm.nearestCenteredPosition() == position) {
            galleryActions.playSongAtPosition(a.toRealPosition(position));
        } else {
            rv.smoothScrollToPosition(position);
        }
    }

    // ===================== 数据同步 =====================

    /**
     * 列表全量刷新：进入页面 / 切歌广播 / 服务就绪后都走这里。
     * 列表内容不变时只重绑当前项，保留滚动位置；变化时整表刷新并重新居中。
     */
    public void syncPlaylistPosition() {
        if (galleryActions == null) return;
        List<Song> playlist = galleryActions.getPlaylist();
        int idx = galleryActions.getCurrentIndex();
        if (playlist == null || playlist.isEmpty()) return;

        currentIndex = idx;
        adapter.update(playlist, idx);
        adapterL.update(playlist, idx);
        boolean sizeChanged = adapter.getLoopVersion() != lastLoopVersion;
        lastLoopVersion = adapter.getLoopVersion();
        syncGalleryTo(false, idx, sizeChanged);
        syncGalleryTo(true, idx, sizeChanged);
        adapter.refreshSway();
        adapterL.refreshSway();
    }

    private void syncGalleryTo(boolean landscape, int idx, boolean forceCenter) {
        RecyclerView rv = landscape ? galleryL : gallery;
        GalleryLayoutManager lm = landscape ? layoutManagerL : layoutManager;
        GalleryCoverAdapter a = landscape ? adapterL : adapter;
        if (rv == null || lm == null || a == null) return;
        int selected = lm.nearestCenteredPosition();
        if (forceCenter || selected == RecyclerView.NO_POSITION) {
            lm.centerAt(a.toLoopPosition(idx));
            return;
        }
        int selectedReal = a.toRealPosition(selected);
        if (selectedReal != idx) {
            // 外部切歌：在无限列表里找离当前位置最近的同一首歌，平滑滚过去
            int n = a.getRealCount();
            int delta = idx - selectedReal;
            if (n > 0) {
                delta = ((delta % n) + n) % n;
                if (delta > n / 2) delta -= n;
            }
            rv.smoothScrollToPosition(selected + delta);
        }
    }

    public void offerPlayerCover(Song song, android.graphics.Bitmap bitmap) {
        if (song == null || bitmap == null) return;
        if (adapter != null) adapter.offerCover(song, bitmap);
        if (adapterL != null) adapterL.offerCover(song, bitmap);
    }

    // ===================== 布局几何 =====================

    @Override
    protected int providePortraitLayout() { return R.layout.stage_page_gallery_v2; }

    @Override
    protected int provideLandscapeLayout() { return R.layout.stage_page_gallery_v2_land; }

    @Override
    public void enter() {
        super.enter();
        boolean landscape = h.isLandscapeMode;
        cover.setVisibility(View.GONE);
        coverL.setVisibility(View.GONE);
        coverCol.setVisibility(View.GONE);
        coverArea.setVisibility(View.GONE);
        gallery.setVisibility(landscape ? View.GONE : View.VISIBLE);
        galleryL.setVisibility(landscape ? View.VISIBLE : View.GONE);
        // 竖屏显示歌名/歌手，横屏只显示歌词
        title.setTitleVisible(!landscape);
        titleL.setTitleVisible(false);
        lockLyricMode(landscape);
        syncPlaylistPosition();
    }

    private void lockLyricMode(boolean landscape) {
        LyricView ly = landscape ? lyricL : lyric;
        if (ly == null) return;
        if (landscape) {
            // 横屏只显示当前行（单行）：不显示上一行与下一行
            if (ly.getDisplayMode() != LyricView.DisplayMode.DOUBLE_LINE) {
                ly.setDisplayMode(LyricView.DisplayMode.DOUBLE_LINE);
            }
            ly.setShowPrevLine(false);
            ly.setShowNextLine(false);
        } else {
            ly.setShowPrevLine(true);
            ly.setShowNextLine(true);
            if (ly.getDisplayMode() == LyricView.DisplayMode.FULL) {
                ly.setDisplayMode(LyricView.DisplayMode.MULTI_LINE);
            }
        }
    }

    @Override
    public void applyControlsHidden(boolean hidden) {
        super.applyControlsHidden(hidden);
        // 已退出的页不 post（syncPagesControlsHidden 会同步所有页；此处 post 的 layout 是复活路径入口）
        if (!pageActive) return;
        if (h.rootLayout != null && h.rootLayout.getWidth() > 0 && h.rootLayout.getHeight() > 0) {
            h.rootLayout.post(() -> {
                if (pageActive && h.rootLayout.getWidth() > 0 && h.rootLayout.getHeight() > 0) {
                    layout(h.rootLayout.getWidth(), h.rootLayout.getHeight());
                }
            });
        }
    }

    @Override
    public void layout(int width, int height) {
        super.layout(width, height);
        applyGalleryGeometry(width, height);
    }

    private void applyGalleryGeometry(int width, int height) {
        if (h.isLandscapeMode) {
            if (galleryL == null) return;
            int topBarH = Math.max(h.calcTopBarHeight(height, width, true),
                    (int) (height * 0.06f));
            if (controlsHidden) topBarH = h.systemTopInset;

            int galleryH = (int) (height * 0.35f);
            adapterL.setRequestSize(galleryH);
            int itemH = adapterL.getItemHeight();
            int reflH = adapterL.getReflectionHeight();
            // 封面墙整体在页面垂直方向居中（不低于顶栏）
            int galleryTop = Math.max(topBarH, (height - itemH) / 2);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) galleryL.getLayoutParams();
            // 封面墙必须横跨整屏：中心封面才是屏幕正中，两侧对称
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
            lp.height = itemH;
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.topMargin = galleryTop;
            galleryL.setLayoutParams(lp);

            // 正方形封面：项尺寸 = 画廊高度（含下方倒影）
            if (galleryH != lastLandscapeItem) {
                lastLandscapeItem = galleryH;
                if (layoutManagerL != null) {
                    layoutManagerL.centerAt(adapterL.toLoopPosition(currentIndex));
                }
            }

            coverCol.setVisibility(View.GONE);
            coverL.setVisibility(View.GONE);

            titleL.setTitleVisible(false);
            // 歌词：单行浮层，位于顶栏下方、封面墙上方之间的区域（垂直居中）
            int regionTop = topBarH;
            int regionH = Math.max(0, galleryTop - regionTop);
            // 高度上限取倒影比例，同时不超过上方区域高度，避免顶到顶栏/封面
            int lyricH = Math.max(1, Math.min((int) (reflH * LYRIC_REFLECTION_RATIO),
                    Math.max(1, (int) (regionH * 0.9f))));
            int lyricTop = regionTop + Math.max(0, (regionH - lyricH) / 2);

            lockLyricMode(true);
            FrameLayout.LayoutParams lyp = (FrameLayout.LayoutParams) lyricL.getLayoutParams();
            lyp.width = (int) (width * 0.65f);
            lyp.height = lyricH;
            lyp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lyp.topMargin = lyricTop;
            lyp.leftMargin = 0;
            lyp.rightMargin = 0;
            lyricL.setLayoutParams(lyp);

            android.view.ViewGroup.LayoutParams sp = spectrumL.getLayoutParams();
            sp.height = (int) (height * 0.08f);
            spectrumL.setLayoutParams(sp);
        } else {
            if (gallery == null) return;
            // 顶栏显示：顶栏下沿 + 10dp 呼吸间距；
            // 顶栏隐藏：不再直接用 systemTopInset（车机无状态栏时只剩 10dp，视觉贴顶），
            // 保留系统安全区 + 至少 12dp / 2% 屏高的呼吸间距
            int topMargin;
            if (controlsHidden) {
                topMargin = h.systemTopInset + Math.max((int) (h.density * 12),
                        (int) (height * 0.02f));
            } else {
                topMargin = h.calcTopBarHeight(height, width, false) + (int) (h.density * 10);
            }

            // 竖屏水平封面墙：封面 40% 屏宽（受屏高约束），画廊高 = 封面 + 倒影
            int item = Math.min((int) (width * 0.40f), (int) (height * 0.24f));
            adapter.setRequestSize(item);
            int itemH = adapter.getItemHeight();
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) gallery.getLayoutParams();
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
            lp.height = itemH;
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.topMargin = topMargin;
            gallery.setLayoutParams(lp);

            if (item != lastPortraitItem) {
                lastPortraitItem = item;
                if (layoutManager != null) {
                    layoutManager.centerAt(adapter.toLoopPosition(currentIndex));
                }
            }

            LinearLayout.LayoutParams ph = (LinearLayout.LayoutParams) coverPlaceholder.getLayoutParams();
            ph.height = topMargin + itemH;
            coverPlaceholder.setLayoutParams(ph);

            title.setTitleVisible(true);
            title.applyScene(new SongTitleBar.TitleScene(
                    width * 0.048f, 0.7f, (int) (h.density * 26), true));
        }
    }

    @Override
    protected void onCoverArrived(android.graphics.Bitmap bitmap, boolean landscape) {
        super.onCoverArrived(bitmap, landscape);
        cover.setVisibility(View.GONE);
        coverL.setVisibility(View.GONE);
    }

    @Override
    protected void applyLyricModeEffect(boolean land) {
        lockLyricMode(land);
        title.setTitleVisible(!land);
        titleL.setTitleVisible(false);
        cover.setVisibility(View.GONE);
        coverArea.setVisibility(View.GONE);
        if (lastWidth > 0 && lastHeight > 0) {
            applyGalleryGeometry(lastWidth, lastHeight);
        }
    }

    @Override
    public void setCover(android.graphics.Bitmap bitmap) {
        super.setCover(bitmap);
        cover.setVisibility(View.GONE);
        coverL.setVisibility(View.GONE);
    }

    @Override
    public boolean shouldShowSpectrumButton(int spectrumStyle) {
        return !com.jingxin.jingxinmusic.view.SpectrumView.isOverlayStyle(spectrumStyle);
    }

    @Override
    public boolean needsReloadCover() {
        return true;
    }

    @Override
    public float getSpectrumHeightRatio() {
        return h.isLandscapeMode ? 0.08f : 0.10f;
    }

    @Override
    public void exit() {
        super.exit();
        gallery.setVisibility(View.GONE);
        galleryL.setVisibility(View.GONE);
    }
}
