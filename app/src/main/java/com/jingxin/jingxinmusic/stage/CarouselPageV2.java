package com.jingxin.jingxinmusic.stage;

import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.view.CarouselCoverAdapter;
import com.jingxin.jingxinmusic.view.CarouselSlotLayoutManager;
import com.jingxin.jingxinmusic.view.SpectrumView;
import com.jingxin.jingxinmusic.view.LyricView;
import com.jingxin.jingxinmusic.view.SongTitleBar;

import java.util.List;

/**
 * 轮播风格页面 V2（第8风格，完全自持实例）
 *
 * 继承 StandardPageBase（拆基后；染色/背景/订阅/隐藏全复用，基座无风格身份），但骨架 XML 独立（stage_page_carousel_v2）：
 * - 竖屏：卡片层 cv2_carousel 挂页根顶部（cover_area 收起仅保父类绑定）
 * - 横屏：独立骨架（非经典 65/35 分栏）：卡片置顶全宽 + 信息流满宽 + 底部三件全宽
 *   （旧轮播 setLayoutInfoPanelFullWidth 等效）
 * 卡片几何动态值（尺寸/重叠/贴边距/标题位置）仍代码设（依赖屏高百分比）。
 * - 数据通路：播放列表经 Actions 桥取（playerBinder 引用型数据不走 Hub 值语义广播）
 * - 切歌联动：卡片滑动 → 桥 playSongAt(delta)（Fragment 已含全链路刷新）
 * - 歌词模式锁定：竖屏三行↔五行不进全屏；横屏锁双行（旧轮播行为）
 * - 摇摆动画：随播放态启停
 * - 圆形封面隐藏（父类 onCoverArrived 的 CIRCLE 被覆盖为卡片层接管）；
 *   封面 Bitmap 仅作模糊背景（父类已做）
 */
public class CarouselPageV2 extends StandardPageBase {

    // 轮播专属扩展（继承基接口 StagePage.Actions 加列表三方法）
    public interface Actions extends StagePage.Actions {
        List<Song> getPlaylist();
        int getCurrentIndex();
        void playSongAt(int delta); // 相对当前移动（±1 卡片滑动切歌）
    }

    private Actions carouselActions;

    // 卡片层（竖/横两实例，独立自持）：画廊同款轨道容器 + 非等距五槽位布局
    private RecyclerView carousel;
    private RecyclerView carouselL;
    private CarouselCoverAdapter carouselAdapter;
    private CarouselCoverAdapter carouselAdapterL;
    private CarouselSlotLayoutManager carouselLm;
    private CarouselSlotLayoutManager carouselLmL;
    /** 列表长度版本：变化时强制回中，否则平滑滚到当前曲 */
    private int lastLoopVersion = -1;

    public CarouselPageV2(com.jingxin.jingxinmusic.scene.CoverSceneHelper helper) {
        super(helper);
    }

    public void setActions(Actions actions) {
        super.setActions(actions);
        this.carouselActions = actions;
    }

    @Override
    public void install(android.view.LayoutInflater inflater, ViewGroup host) {
        super.install(inflater, host); // inflate 本页 XML + 父类全量绑定
        carousel = portraitRoot.findViewById(R.id.cv2_carousel);
        carouselL = landscapeRoot.findViewById(R.id.cv2_carousel_land);
        carouselLm = new CarouselSlotLayoutManager();
        carouselLmL = new CarouselSlotLayoutManager();
        carouselAdapter = new CarouselCoverAdapter(inflater.getContext(), h.executor);
        carouselAdapterL = new CarouselCoverAdapter(inflater.getContext(), h.executor);
        carouselAdapter.setOnCoverClickListener(pos -> onCoverClick(false, pos));
        carouselAdapterL.setOnCoverClickListener(pos -> onCoverClick(true, pos));
        carouselAdapter.setOnCoverLongClickListener(this::onCarouselLongClick);
        carouselAdapterL.setOnCoverLongClickListener(this::onCarouselLongClick);
        bindCarousel(carousel, carouselLm, carouselAdapter);
        bindCarousel(carouselL, carouselLmL, carouselAdapterL);
        // 卡片两侧溢出可见（镜像旧 rootLayout.setClipChildren(false)，本页私有树一次性设置）
        ((ViewGroup) portraitRoot).setClipChildren(false);
        ((ViewGroup) portraitRoot).setClipToPadding(false);
        ((ViewGroup) landscapeRoot).setClipChildren(false);
        ((ViewGroup) landscapeRoot).setClipToPadding(false);
    }

    /** 轮播独立骨架 XML（结构差异固化进布局；id 与经典版一致复用父类绑定） */
    @Override
    protected int providePortraitLayout() { return R.layout.stage_page_carousel_v2; }

    @Override
    protected int provideLandscapeLayout() { return R.layout.stage_page_carousel_v2_land; }

    private void bindCarousel(RecyclerView rv, CarouselSlotLayoutManager lm, CarouselCoverAdapter adapter) {
        lm.setFrameListener(() -> applyCarouselTransforms(lm));
        lm.setSnapListener(pos -> onCarouselSnapped(adapter, pos));
        rv.setLayoutManager(lm);
        rv.setAdapter(adapter);
        rv.setItemAnimator(null);
        rv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // 中心吸附：滚动停止后最近卡片回到正中（画廊同款 LinearSnapHelper）
        new androidx.recyclerview.widget.LinearSnapHelper().attachToRecyclerView(rv);
        // 每帧滚动后按“中心偏移”刷新分档变换；落定切歌由布局管理器滚动状态回调驱动
        rv.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView r, int dx, int dy) {
                applyCarouselTransforms(lm);
            }
        });
    }

    /** 长按卡片：添加到歌单（与旧轮播一致） */
    private void onCarouselLongClick() {
        if (carouselActions != null) carouselActions.addToPlaylist();
    }

    /** 点卡：中心卡无动作（与旧轮播一致）；侧卡平滑滚到中心，落定后自动切歌（画廊同链路） */
    private void onCoverClick(boolean landscape, int position) {
        CarouselSlotLayoutManager lm = landscape ? carouselLmL : carouselLm;
        if (lm == null) return;
        if (lm.centeredPosition() == position) return;
        lm.smoothTo(position);
    }

    /** 吸附落定：居中项与当前曲不同则按最短环路切歌（支持一次跨两首） */
    private void onCarouselSnapped(CarouselCoverAdapter adapter, int loopPosition) {
        if (carouselActions == null || adapter == null) return;
        int n = adapter.getRealCount();
        if (n <= 0) return;
        int real = adapter.toRealPosition(loopPosition);
        int delta = real - carouselActions.getCurrentIndex();
        delta = ((delta % n) + n) % n;
        if (delta > n / 2) delta -= n;
        if (delta != 0) carouselActions.playSongAt(delta);
    }

    /**
     * 逐帧分档变换（静止态与旧 CoverCarouselView 完全一致）：
     * - 缩放/透明度：|rel|≤1 由 1.0 线性到 0.85，1~2 到 0.70，≥2 恒 0.70；
     * - 层次：连续 3-|rel| 递减（旧版分档 3/2/1），越靠外越压在下层，
     *   消除旧版外两档 Z 持平导致的右外卡盖住右内卡问题；
     * - 进出场：越界卡（2.25~2.75）透明度渐变到 0，拖动中从边缘淡入/淡出，
     *   静止态窗口内恰好只有 5 张卡。
     */
    private void applyCarouselTransforms(CarouselSlotLayoutManager lm) {
        if (lm == null || lm.currentItemWidth() <= 0) return;
        for (int i = 0; i < lm.mountedChildCount(); i++) {
            View c = lm.mountedChildAt(i);
            if (c == null) continue;
            float a = Math.abs(lm.relOf(c));
            float scale;
            if (a <= 1f) scale = 1f - 0.15f * a;
            else if (a <= 2f) scale = 0.85f - 0.15f * (a - 1f);
            else scale = 0.70f;
            float fade = a <= 2.25f ? 1f : (a >= 2.75f ? 0f : 1f - (a - 2.25f) / 0.5f);
            c.setScaleX(scale);
            c.setScaleY(scale);
            c.setAlpha(scale * fade);
            c.setTranslationZ(3f - a);
        }
    }

    /**
     * 精简模式联动：基类已隐藏/恢复顶栏，此处补轮播专属补偿——
     * 卡片 topMargin 与标题占位是按顶栏存在算的固定值，不重算就会把顶栏
     * 释放的空间空着（底栏隐藏是布局流自动回收，顶栏是悬浮层需手动联动）。
     * 布局请求 post 到宿主根；若期间已切风格退出本页（横竖两 root 均 GONE），
     * 迟到的 layout 会命中基类自愈分支把已退出页面复活、盖在当前页之上
     * （经典页被轮播盖住的根因），故先验激活态再重算。
     */
    @Override
    public void applyControlsHidden(boolean hidden) {
        super.applyControlsHidden(hidden);
        if (h.rootLayout.getWidth() > 0 && h.rootLayout.getHeight() > 0) {
            h.rootLayout.post(() -> {
                if (h.rootLayout.getWidth() > 0 && h.rootLayout.getHeight() > 0
                        && isPageActive()) {
                    layout(h.rootLayout.getWidth(), h.rootLayout.getHeight());
                }
            });
        }
    }

    /** 本页是否处于展示态：exit 后横竖两 root 均 GONE；当前页必有一个 VISIBLE */
    private boolean isPageActive() {
        return (portraitRoot != null && portraitRoot.getVisibility() == View.VISIBLE)
                || (landscapeRoot != null && landscapeRoot.getVisibility() == View.VISIBLE);
    }

    @Override
    public void enter() {
        super.enter();
        boolean landscape = h.isLandscapeMode;
        // 圆形封面/封面列退出（XML 默认 GONE，此处防父类路径回置），卡片层接管
        cover.setVisibility(View.GONE);
        coverL.setVisibility(View.GONE);
        coverCol.setVisibility(View.GONE);
        coverArea.setVisibility(View.GONE);
        carousel.setVisibility(landscape ? View.GONE : View.VISIBLE);
        carouselL.setVisibility(landscape ? View.VISIBLE : View.GONE);
        // 歌词模式锁定（旧轮播：竖屏三行↔五行不进全屏；横屏锁双行）
        lockLyricMode(landscape);
        // 列表全量灌入（绑定未完成时为空，服务就绪后的切歌广播会重新拉满自愈）
        syncPlaylistPosition();
        // 摇摆动画随播放态
        if (h.isPlaying) startSwayIfNeeded();
    }

    /**
     * 横屏歌词字号链：歌名×1.2/×0.9 → 乘用户档位（设置页「歌词大小」横屏值）→ 按可用高度压缩。
     * layout 与从设置页返回时都走此方法，保证只有一处公式。
     */
    private void applyLandscapeLyricSizing(int width, int height, int carouselTop) {
        if (lyricL == null) return;
        float nameSize = Math.min(width * 0.65f * 0.048f, height * 0.08f * 0.55f);
        float scale = 1f + LyricView.getLyricScalePercent(lyricL.getContext(), true) / 100f;
        float lyricTopMargin = Math.max(4, (int) (height * 0.015f));
        float usedHeight = carouselTop + height * 0.08f + lyricTopMargin
                + height * 0.08f + height * 0.01f + height * 0.015f + height * 0.03f;
        float lyricAreaHeight = Math.max(40f, height - usedHeight);
        float cur = nameSize * 1.2f * scale;
        float norm = nameSize * 0.9f * scale;
        float spacing = norm;
        float total = cur + norm + spacing;
        if (total > lyricAreaHeight) {
            spacing = Math.max(norm * 0.3f, lyricAreaHeight - cur - norm);
            total = cur + norm + spacing;
        }
        if (total > lyricAreaHeight) {
            float shrink = lyricAreaHeight / total;
            cur *= shrink;
            norm *= shrink;
            spacing = lyricAreaHeight - cur - norm;
        }
        lyricL.setMaxTextSizeForHeight(Float.MAX_VALUE);
        lyricL.setMaxLyricAreaHeight(Float.MAX_VALUE);
        lyricL.setSceneTextSizes(cur, norm, spacing);
    }

    /** 歌词字号档位变化：横屏走本页场景公式，竖屏走 LyricView 内部公式 */
    @Override
    public void refreshLyricSizes() {
        super.refreshLyricSizes();
        if (h.isLandscapeMode && lastWidth > 0 && lastHeight > 0) {
            int carouselTop = h.systemTopInset + Math.max((int) (h.density * 12),
                    (int) (lastHeight * 0.02f));
            applyLandscapeLyricSizing(lastWidth, lastHeight, carouselTop);
        }
    }

    /** 歌词模式锁定（镜像旧 CarouselPage.enter 歌词分支） */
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

    /**
     * 列表全量刷新（enter 进入/Fragment 切歌广播/服务就绪后均走此处）：每次重新拉列表。
     * 首次进入时若绑定未完成 getPlaylist 为 null、adapter 列表留空；
     * 服务恢复完成后必发切歌广播、此处重新拉取即可自愈（切横竖屏“封面才出现”的根因）。
     */
    public void syncPlaylistPosition() {
        if (carouselActions == null) return;
        List<Song> playlist = carouselActions.getPlaylist();
        int idx = carouselActions.getCurrentIndex();
        if (playlist == null || playlist.isEmpty()) return;
        carouselAdapter.update(playlist, idx);
        carouselAdapterL.update(playlist, idx);
        boolean force = carouselAdapter.getLoopVersion() != lastLoopVersion;
        lastLoopVersion = carouselAdapter.getLoopVersion();
        syncRail(carouselLm, carouselAdapter, idx, force);
        syncRail(carouselLmL, carouselAdapterL, idx, force);
        carouselAdapter.refreshSway();
        carouselAdapterL.refreshSway();
    }

    /** 轨道定位：列表变化/未布局→直接居中；否则平滑滚到当前曲（走最近方向） */
    private void syncRail(CarouselSlotLayoutManager lm, CarouselCoverAdapter a, int idx, boolean force) {
        if (lm == null || a == null) return;
        if (force || lm.mountedChildCount() == 0) {
            lm.centerAt(a.toLoopPosition(idx));
            return;
        }
        int cur = lm.centeredPosition();
        int curReal = a.toRealPosition(cur);
        if (curReal == idx) return;
        int n = a.getRealCount();
        int delta = idx - curReal;
        if (n > 0) {
            delta = ((delta % n) + n) % n;
            if (delta > n / 2) delta -= n;
        }
        lm.smoothTo(cur + delta); // 与画廊一致：最短环路平滑滚过去，时长封顶 1200ms
    }

    /**
     * 播放器封面到达（PlayerFragment 封面就绪时回调）：当前曲卡片先直接显示，
     * 不用等磁盘缓存解码；adapter 同时在后台缩一份进内存缓存供后续切歌命中。
     */
    public void offerPlayerCover(Song song, android.graphics.Bitmap bitmap) {
        if (song == null || bitmap == null) return;
        if (carouselAdapter != null) carouselAdapter.offerCover(song, bitmap);
        if (carouselAdapterL != null) carouselAdapterL.offerCover(song, bitmap);
    }

    private void startSwayIfNeeded() {
        if (carouselAdapter != null) carouselAdapter.setSwayEnabled(true);
        if (carouselAdapterL != null) carouselAdapterL.setSwayEnabled(true);
    }

    private void stopSway() {
        if (carouselAdapter != null) carouselAdapter.setSwayEnabled(false);
        if (carouselAdapterL != null) carouselAdapterL.setSwayEnabled(false);
    }

    @Override
    public void layout(int width, int height) {
        super.layout(width, height);
        applyCarouselGeometry(width, height);
    }

    /**
     * 轮播几何覆盖（父类按经典骨架算完后按旧轮播公式重申，逐项镜像旧 CarouselPage.layout）：
     * 竖屏：卡片 25%H+16dp 容器置顶；占位=卡片顶距+容器高+题距 26dp（经典占位公式会让标题压卡片）；
     * 横屏：卡片挂本页根全宽置顶（28%H、顶栏地板线 6%H 含 inset）；标题压卡片下方（字号双限公式）、
     *       艺人距 1%H；歌词锁双行+65%宽居中+场景字号链；频谱 0.08H（父类按经典设了 0.10H）
     */
    private void applyCarouselGeometry(int width, int height) {
        if (h.isLandscapeMode) {
            if (carouselL == null) return;
            // 侧边栏化：顶栏不再占顶部，恒按安全区 + max(12dp, 2%屏高) 呼吸间距置顶
            int carouselTop = h.systemTopInset + Math.max((int) (h.density * 12),
                    (int) (height * 0.02f));
            int coverSize = (int) (height * 0.28f);
            carouselAdapterL.setReflectionRatio(0.20f); // 横屏 20% 倒影
            carouselAdapterL.setRequestSize(coverSize); // 封面按卡片实际像素请求，避免小图放大发虚
            carouselLmL.setItemSize(coverSize, carouselAdapterL.getItemHeight());
            carouselLmL.setOverlapRatio(0.30f);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) carouselL.getLayoutParams();
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
            lp.height = carouselAdapterL.getItemHeight() + (int) (h.density * 16);
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.topMargin = carouselTop; // 顶栏下沿（含 inset）；隐藏态保留呼吸间距
            carouselL.setLayoutParams(lp);
            // 右列/圆形封面强制收起（父类 layoutLandscapeImpl/applyLyricModeEffect 会回置 VISIBLE）
            coverCol.setVisibility(View.GONE);
            coverL.setVisibility(View.GONE);
            // 标题：压到卡片下方（旧占位公式 topBarH+卡片高，题距 1.5%H；字号双限）；乘用户歌名档位（横屏键）
            // 歌名基数：裸值（不乘档位），供下方歌词公式沿用基线；显示时再乘档位
            float nameSize = Math.min(width * 0.65f * 0.048f, height * 0.08f * 0.55f);
            int nameMargin = carouselTop + carouselAdapterL.getItemHeight() + Math.max(4, (int) (height * 0.015f));
            titleL.applyScene(new SongTitleBar.TitleScene(
                    nameSize * SongTitleBar.titleScale(titleL.getContext(), true),
                    0.7f, nameMargin, true));
            LinearLayout.LayoutParams artistLp =
                    (LinearLayout.LayoutParams) titleL.artistView().getLayoutParams();
            artistLp.topMargin = Math.max(2, (int) (height * 0.01f));
            titleL.artistView().setLayoutParams(artistLp);
            // 歌词：锁双行 + 65%宽居中 + 场景字号链（旧公式整段镜像）
            lockLyricMode(true);
            LinearLayout.LayoutParams lyp = (LinearLayout.LayoutParams) lyricL.getLayoutParams();
            lyp.width = (int) (width * 0.65f);
            lyp.gravity = Gravity.CENTER_HORIZONTAL;
            lyp.topMargin = Math.max(4, (int) (height * 0.015f));
            lyricL.setLayoutParams(lyp);
            applyLandscapeLyricSizing(width, height, carouselTop);
            // 频谱：旧横屏 0.08H
            android.view.ViewGroup.LayoutParams sp = spectrumL.getLayoutParams();
            sp.height = (int) (height * 0.08f);
            spectrumL.setLayoutParams(sp);
        } else {
            if (carousel == null) return;
            int coverSize = (int) (height * 0.25f);
            // 侧边栏化：顶栏不再占顶部，恒按安全区 + max(12dp, 2%屏高) 呼吸间距置顶
            int carouselTopMargin = h.systemTopInset + Math.max((int) (h.density * 12),
                    (int) (height * 0.02f));
            carouselAdapter.setReflectionRatio(0.30f); // 竖屏 30% 倒影
            carouselAdapter.setRequestSize(coverSize); // 同上：竖屏卡片像素
            carouselLm.setItemSize(coverSize, carouselAdapter.getItemHeight());
            carouselLm.setOverlapRatio(0.70f);
            int carouselHeight = carouselAdapter.getItemHeight() + (int) (h.density * 16);
            FrameLayout.LayoutParams lp = (FrameLayout.LayoutParams) carousel.getLayoutParams();
            lp.width = FrameLayout.LayoutParams.MATCH_PARENT;
            lp.height = carouselHeight;
            lp.gravity = Gravity.CENTER_HORIZONTAL | Gravity.TOP;
            lp.topMargin = carouselTopMargin;
            carousel.setLayoutParams(lp);
            // 占位/题距按旧轮播公式（父类占位=经典 5.6%H+25%H+1.6%H，标题会压卡片下缘）
            LinearLayout.LayoutParams ph = (LinearLayout.LayoutParams) coverPlaceholder.getLayoutParams();
            ph.height = carouselTopMargin + carouselHeight;
            coverPlaceholder.setLayoutParams(ph);
            title.applyScene(new SongTitleBar.TitleScene(
                    width * 0.048f
                            * SongTitleBar.titleScale(title.getContext(), false),
                    0.7f, (int) (h.density * 26), true));
        }
    }

    @Override
    protected void onCoverArrived(android.graphics.Bitmap bitmap, boolean landscape) {
        // 轮播：封面不进圆形位（卡片由 adapter 自管图）；模糊背景照常（父类逻辑复用）
        // 触发父类模糊背景链：直接用父类实现的模糊部分，但跳过圆形封面设置
        super.onCoverArrived(bitmap, landscape);
        // 全屏歌词时父类会藏 cover——轮播卡片不受影响（卡片层独立）
        cover.setVisibility(View.GONE);
        coverL.setVisibility(View.GONE);
    }

    @Override
    public void onPlayingStateChanged(boolean isPlaying) {
        super.onPlayingStateChanged(isPlaying);
        if (isPlaying) startSwayIfNeeded();
        else stopSway();
    }

    @Override
    public void onServiceResumed(boolean isPlaying) {
        super.onServiceResumed(isPlaying);
        if (isPlaying) startSwayIfNeeded();
        else stopSway();
    }

    /**
     * 轮播歌词联动（覆写父类：轮播无全屏歌词、标题常显、圆形封面任何分支不回归）。
     * 父类版本在"全屏→多行"回退时会回置旋转封面 VISIBLE+经典占位公式（轮播出现旋转封面、
     * 标题上移贴卡片的根因）；歌词点击在父类页面内直调本方法，必须此处拦截。
     */
    @Override
    protected void applyLyricModeEffect(boolean land) {
        lockLyricMode(land); // 竖屏 FULL→MULTI_LINE 回退；横屏锁双行
        title.setTitleVisible(true);
        titleL.setTitleVisible(true);
        cover.setVisibility(View.GONE);
        coverArea.setVisibility(View.GONE);
        if (lastWidth > 0 && lastHeight > 0) {
            applyCarouselGeometry(lastWidth, lastHeight); // 占位/卡片几何按轮播公式重申
        }
    }

    @Override
    public void setCover(android.graphics.Bitmap bitmap) {
        // 轮播：卡片封面由 adapter 从列表自载；此处沿用父类模糊背景链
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
        stopSway();
        carousel.setVisibility(View.GONE);
        carouselL.setVisibility(View.GONE);
    }
}
