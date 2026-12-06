package com.jingxin.jingxinmusic.stage;

import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.recyclerview.widget.RecyclerView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.view.GalleryCoverAdapter;
import com.jingxin.jingxinmusic.view.GalleryLayoutManager;
import com.jingxin.jingxinmusic.view.LyricView;
import com.jingxin.jingxinmusic.view.SongTitleBar;
import com.jingxin.jingxinmusic.view.SpectrumView;

import java.util.List;

/**
 * 画廊风格页面 V2（第10风格，3D 封面画廊）
 *
 * 完全照 QQ 音乐车机版（qqmusichd）的封面墙模式移植：
 * - 横竖屏统一：左右滑动的水平封面墙，两侧封面绕 Y 轴旋转、向中心叠压，中心吸附；
 * - 透视参数逐字照 QQ：角度 min(|offset|×10°, 40°)、缩放 1→0.9、
 *   叠压量 0.42×封面宽、中心 Z 最高、两侧变暗只靠 Z 序不做透明度；
 * - 交互照 QQ：滑动只改变选中，点按中心封面才播放，点按两侧封面先居中；
 *   外部切歌时列表平滑滚到当前曲；当前播放封面中心叠加播放/暂停键。
 * - 竖屏显示歌名/歌手+歌词，横屏只显示歌词；顶栏与底部控制区按设置的秒数自动隐藏。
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

    private boolean attached;
    private boolean attachedL;

    /** 当前播放索引（布局重排时回到这一项） */
    private int currentIndex = 0;
    /** 上一次布局算出的封面尺寸，尺寸变化才重新居中 */
    private int lastPortraitItem = 0;
    private int lastLandscapeItem = 0;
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

        // ===== 竖屏：与横屏同款水平封面墙（绕 Y 轴旋转） =====
        layoutManager = new GalleryLayoutManager(GalleryLayoutManager.HORIZONTAL);
        layoutManager.setItemTransformer((lm, child, fraction) -> applyHorizontalTransform(child, fraction));
        adapter = new GalleryCoverAdapter(inflater.getContext(), h.executor);
        adapter.setOnCoverClickListener(pos -> onCoverClick(false, pos));
        gallery.setAdapter(adapter);
        gallery.setItemAnimator(null);
        gallery.setHasFixedSize(true);

        // ===== 横屏：水平封面墙（QQ 横屏模式） =====
        layoutManagerL = new GalleryLayoutManager(GalleryLayoutManager.HORIZONTAL);
        layoutManagerL.setItemTransformer((lm, child, fraction) -> applyHorizontalTransform(child, fraction));
        adapterL = new GalleryCoverAdapter(inflater.getContext(), h.executor);
        adapterL.setOnCoverClickListener(pos -> onCoverClick(true, pos));
        galleryL.setAdapter(adapterL);
        galleryL.setItemAnimator(null);
        galleryL.setHasFixedSize(true);

        // 3D 变换会向两侧叠压，父容器不裁剪（与 QQ 封面墙一致）
        ((ViewGroup) portraitRoot).setClipChildren(false);
        ((ViewGroup) portraitRoot).setClipToPadding(false);
        ((ViewGroup) landscapeRoot).setClipChildren(false);
        ((ViewGroup) landscapeRoot).setClipToPadding(false);
    }

    // ===================== QQ 透视公式（逐字移植） =====================

    /**
     * 横屏（水平封面墙）：QQ PlayerCoverListFragmentViewWidget 的 landscape 分支。
     * 右侧封面：枢轴在右边缘、绕 Y 轴 -angle，向左位移“旋转损失 + 0.42×宽度”；
     * 左侧镜像。fraction 超出 ±1 的封面上限缩放 0.9。
     */
    private void applyHorizontalTransform(View page, float fraction) {
        int w = page.getWidth();
        int h = page.getHeight();
        if (w <= 0 || h <= 0) return;

        float angle = Math.min(Math.abs(fraction) * 10.0f, 40.0f);
        float cos = (float) Math.cos(Math.toRadians(angle));
        float shift = (w - cos * w) + Math.abs(fraction) * 0.42f * w;

        page.setZ(fraction == 0.0f ? 1.0f : -Math.abs(fraction));
        if (fraction > 0.0f) {
            page.setPivotX(w);
            page.setPivotY(h / 2.0f);
            page.setTranslationX(-shift);
            page.setRotationY(-angle);
            page.setRotationX(0.0f);
            page.setTranslationY(0.0f);
        } else if (fraction < 0.0f) {
            page.setPivotX(0.0f);
            page.setPivotY(h / 2.0f);
            page.setTranslationX(shift);
            page.setRotationY(angle);
            page.setRotationX(0.0f);
            page.setTranslationY(0.0f);
        } else {
            page.setPivotX(w / 2.0f);
            page.setPivotY(h / 2.0f);
            page.setTranslationX(0.0f);
            page.setRotationY(0.0f);
            page.setRotationX(0.0f);
            page.setTranslationY(0.0f);
        }
        applyScale(page, fraction);
    }

    /** QQ 缩放规则：中心 1.0，±1 处 0.9，超出 ±1 固定 0.9 */
    private void applyScale(View page, float fraction) {
        if (fraction > 1.0f || fraction < -1.0f) {
            page.setScaleX(0.9f);
            page.setScaleY(0.9f);
        } else if (fraction < 0.0f) {
            float s = 1.0f + (1.0f - 0.9f) * fraction;
            page.setScaleX(s);
            page.setScaleY(s);
        } else {
            float s = 1.0f - (1.0f - 0.9f) * fraction;
            page.setScaleX(s);
            page.setScaleY(s);
        }
    }

    // ===================== QQ 交互 =====================

    /** 点按封面：中心项播放；两侧项先滚到中心（QQ 点按逻辑）；位置为无限循环位置 */
    private void onCoverClick(boolean landscape, int position) {
        GalleryLayoutManager lm = landscape ? layoutManagerL : layoutManager;
        RecyclerView rv = landscape ? galleryL : gallery;
        GalleryCoverAdapter a = landscape ? adapterL : adapter;
        if (lm == null || rv == null || a == null || galleryActions == null) return;
        // 触摸封面即视为控制区活动：重置自动隐藏计时（隐藏态下同时呼出控制区）
        galleryActions.onV2ControlsTouched();
        if (lm.getSelectedPosition() == position) {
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
        if (!(landscape ? attachedL : attached)) {
            lm.attach(rv, a.toLoopPosition(idx));
            if (landscape) attachedL = true; else attached = true;
            return;
        }
        int selected = lm.getSelectedPosition();
        if (forceCenter || selected < 0) {
            lm.centerOn(a.toLoopPosition(idx));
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
            if (ly.getDisplayMode() != LyricView.DisplayMode.DOUBLE_LINE) {
                ly.setDisplayMode(LyricView.DisplayMode.DOUBLE_LINE);
            }
            ly.setShowPrevLine(false);
        } else {
            ly.setShowPrevLine(true);
            if (ly.getDisplayMode() == LyricView.DisplayMode.FULL) {
                ly.setDisplayMode(LyricView.DisplayMode.MULTI_LINE);
            }
        }
    }

    @Override
    public void applyControlsHidden(boolean hidden) {
        super.applyControlsHidden(hidden);
        if (h.rootLayout != null && h.rootLayout.getWidth() > 0 && h.rootLayout.getHeight() > 0) {
            h.rootLayout.post(() -> {
                if (h.rootLayout.getWidth() > 0 && h.rootLayout.getHeight() > 0) {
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
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) galleryL.getLayoutParams();
            // 封面墙必须横跨整屏：中心封面才是屏幕正中，两侧对称
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
            lp.height = galleryH;
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.topMargin = topBarH;
            galleryL.setLayoutParams(lp);

            // 正方形封面：项尺寸 = 画廊高度
            adapterL.setRequestSize(galleryH);
            if (galleryH != lastLandscapeItem) {
                lastLandscapeItem = galleryH;
                if (attachedL) layoutManagerL.centerOn(adapterL.toLoopPosition(currentIndex));
            }

            coverCol.setVisibility(View.GONE);
            coverL.setVisibility(View.GONE);

            titleL.setTitleVisible(false);
            int lyricTop = topBarH + galleryH + Math.max(4, (int) (height * 0.012f));

            lockLyricMode(true);
            LinearLayout.LayoutParams lyp = (LinearLayout.LayoutParams) lyricL.getLayoutParams();
            lyp.width = (int) (width * 0.65f);
            lyp.gravity = Gravity.CENTER_HORIZONTAL;
            lyp.topMargin = lyricTop;
            lyricL.setLayoutParams(lyp);

            android.view.ViewGroup.LayoutParams sp = spectrumL.getLayoutParams();
            sp.height = (int) (height * 0.08f);
            spectrumL.setLayoutParams(sp);
        } else {
            if (gallery == null) return;
            int topBarH = h.calcTopBarHeight(height, width, false);
            if (controlsHidden) topBarH = h.systemTopInset;
            int topMargin = topBarH + (int) (h.density * 10);

            // 竖屏水平封面墙：封面 40% 屏宽（受屏高约束），画廊高=封面高
            int item = Math.min((int) (width * 0.40f), (int) (height * 0.24f));
            int galleryH = item;
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) gallery.getLayoutParams();
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
            lp.height = galleryH;
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.topMargin = topMargin;
            gallery.setLayoutParams(lp);

            adapter.setRequestSize(item);
            if (item != lastPortraitItem) {
                lastPortraitItem = item;
                if (attached) layoutManager.centerOn(adapter.toLoopPosition(currentIndex));
            }

            LinearLayout.LayoutParams ph = (LinearLayout.LayoutParams) coverPlaceholder.getLayoutParams();
            ph.height = topMargin + galleryH;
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
