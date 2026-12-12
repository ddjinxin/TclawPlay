package com.jingxin.jingxinmusic.stage;

import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.player.PlayerStateHub;
import com.jingxin.jingxinmusic.view.SpectrumView;
import com.jingxin.jingxinmusic.view.collage.CollageWallView;

import java.util.List;

/**
 * 拼贴风格页 V2（第9风格，自研织块墙引擎，全屏墙形态）
 */
public class CollagePageV2 extends StandardPageBase {

    private CarouselPageV2.Actions collageActions;

    private CollageWallView wall;
    private CollageWallView wallL;

    // 父类私有视图的自持引用（infoFlow/topBar 为 private，此处自行绑定同 id）
    private View infoFlowV, infoFlowLV, topBarV, topBarLV;
    // 真 SpectrumView 实例（与其他风格同源同款渲染源）：盖到展开卡频谱带上
    private SpectrumView cardSpectrum;
    private SpectrumView cardSpectrumL;
    // 卡内歌名/歌手文字层（z=20，频谱 z=15 之上：频谱是独立 View，墙 canvas 后绘压不过它，
    // 文字必须是更高 z 的独立 View 才能真正在频谱上面）
    private android.widget.LinearLayout cardTextLayer;
    private android.widget.TextView cardTitleTv, cardArtistTv;
    private String lastTitleSet, lastArtistSet;
    /** 最近一次灌入的队列（文字层取展开卡歌名用） */
    private List<Song> lastPlaylist;
    // 封面双色（同步给墙做进度线色；与频谱实例同源）
    private int tintTop, tintBottom;
    /** 长按当前大卡收藏的脉冲心形（由小变大+渐隐；收藏实心/取消空心） */
    private android.widget.ImageView favPulse;

    // Hub 自有订阅（基类订阅喂歌词/进度条，本页歌词/进度条全隐，自建喂墙）
    private PlayerStateHub.ProgressObserver progressObserver;
    private PlayerStateHub.Observer stateObserver;
    private PlayerStateHub.CoverColorObserver coverColorObserver;

    // 临时顶栏：空点呼出 + 3.5s 自动隐藏
    private static final long TOPBAR_AUTOHIDE_MS = 3500L;
    private final Handler topBarHandler = new Handler(Looper.getMainLooper());
    private final Runnable topBarHider = new Runnable() {
        @Override public void run() { hideTopBars(); }
    };

    // 空队列延迟确认：enter 时队列常在异步装填（扫描/冷启动恢复/绑定中）。
    // 服务就绪与切歌广播会重推墙，此重试只兜“就绪推墙时本页尚未建”的窗口；
    // 300ms×8 次≈2.4s，与墙空态宽限 2s 对齐
    private static final long QUEUE_RETRY_MS = 300;
    private static final int QUEUE_RETRY_MAX = 8;
    private int queueRetry;
    private final Runnable queueRetryTask = new Runnable() {
        @Override public void run() { syncQueueData(); }
    };

    public CollagePageV2(com.jingxin.jingxinmusic.scene.CoverSceneHelper helper) {
        super(helper);
    }

    public void setActions(CarouselPageV2.Actions actions) {
        super.setActions(actions);
        this.collageActions = actions;
    }

    @Override
    public void install(LayoutInflater inflater, ViewGroup host) {
        super.install(inflater, host);
        wall = portraitRoot.findViewById(R.id.clg_wall);
        wallL = landscapeRoot.findViewById(R.id.clg_wall_land);
        infoFlowV = portraitRoot.findViewById(R.id.v2_info_flow);
        infoFlowLV = landscapeRoot.findViewById(R.id.v2_info_flow_land);
        topBarV = portraitRoot.findViewById(R.id.v2_top_bar);
        topBarLV = landscapeRoot.findViewById(R.id.v2_top_bar_land);
        cardSpectrum = portraitRoot.findViewById(R.id.v2_spectrum);
        cardSpectrumL = landscapeRoot.findViewById(R.id.v2_spectrum_land);
        CollageWallView.OnTileAction tile = new CollageWallView.OnTileAction() {
            @Override public void onPlaySongAt(int queueIndex) {
                // 绝对定位播放：queueIndex 是队列真实索引（墙环绕索引已换算），
                // 不走 delta（delta=墙索引-当前索引 在环绕/远副本下无意义）
                if (collageActions != null) collageActions.playSongAtPosition(queueIndex);
            }
            @Override public void onTogglePlayPause() {
                if (collageActions != null) collageActions.togglePlayPause();
            }
            @Override public void onPlayPrevious() {
                if (collageActions != null) collageActions.playPrevious();
            }
            @Override public void onPlayNext() {
                if (collageActions != null) collageActions.playNext();
            }
        };
        CollageWallView.OnEmptyTapListener emptyTap = this::revealTopBar;
        CollageWallView.OnLongPressListener longPress = (sx, sy) -> revealTopBar();
        // 长按当前展开大卡：收藏音乐/电台（toggleFavorite 自动分流电台/歌曲收藏夹）
        CollageWallView.OnCurrentCardLongPressListener cardLongPress = (sx, sy) -> {
            if (collageActions == null) return;
            collageActions.toggleFavorite();
            showFavoritePulse(collageActions.isFavorite(), sx, sy);
        };
CollageWallView.OnExpandedCoverTapListener coverTap = () -> {
    // 电台直播流无歌词动效：点击当前卡不进动效页（传输带播放控制仍走墙内处理）
    List<Song> list = collageActions != null ? collageActions.getPlaylist() : null;
    int idx = collageActions != null ? collageActions.getCurrentIndex() : -1;
    if (list != null && idx >= 0 && idx < list.size()
            && list.get(idx).sourceType == Song.SOURCE_RADIO) return;
    if (collageActions != null) collageActions.openLyricEffectRemembered();
};
        for (CollageWallView w : new CollageWallView[]{wall, wallL}) {
            if (w == null) continue;
            // 封面加载池已内置于 CollageCoverCache（4路共享，与播放页主单线程池解耦）
            w.setOnTileAction(tile);
            w.setOnEmptyTapListener(emptyTap);
            w.setOnLongPressListener(longPress);
            w.setOnCurrentCardLongPressListener(cardLongPress);
            w.setOnExpandedCoverTapListener(coverTap);
            // 频谱带同步回调：带变化时把真 SpectrumView 实例盖上去
            w.setSpectrumBandUpdater(this::syncCardSpectrumPosition);
        }
        // 真 SpectrumView 从 info_flow（已 GONE）中拎出来抬到页根，避免被 info_flow 连带隐藏
        liftSpectrumFromInfoFlow();
        setUpCardTextLayer();
    }

    /** 拼贴独立骨架 XML（父类绑定 id 全保留复用） */
    @Override
    protected int providePortraitLayout() { return R.layout.stage_page_collage_v2; }

    @Override
    protected int provideLandscapeLayout() { return R.layout.stage_page_collage_v2_land; }

    /** 拼贴墙区域交互自成一套：不挂整页长按 */
    @Override
    protected boolean enablePageLongPress() { return false; }

    @Override
    public void enter() {
        super.enter();
        boolean landscape = h.isLandscapeMode;
        // 全屏墙接管：父类可能在 enter 中回置的传统元素全部压回 GONE
        setGone(infoFlowV, infoFlowLV);
        cover.setVisibility(View.GONE);
        coverL.setVisibility(View.GONE);
        coverArea.setVisibility(View.GONE);
        if (coverCol != null) coverCol.setVisibility(View.GONE);
        hideTopBars();
        activeWall(landscape).setVisibility(View.VISIBLE);
        // 队列灌入（绑定未完成为空，服务就绪后切歌广播重新拉满自愈）
        syncQueueData();
        applyNightToWall();
        subscribeWallObservers();
        pushSpectrumStyle();
        // 同款竞态兑底：切回页面时墙刚从 GONE 恢复，展开动画/矩形可能晚一步就绪，
        // 补帧重试防文字层卡死 GONE（歌名消失）
        topBarHandler.post(syncRetry);
        topBarHandler.postDelayed(syncRetry, 400);
    }

    @Override
    public void exit() {
        super.exit();
        unsubscribeWallObservers();
        topBarHandler.removeCallbacks(topBarHider);
        topBarHandler.removeCallbacks(queueRetryTask);
        topBarHandler.removeCallbacks(syncRetry);
        queueRetry = 0;
        hideTopBars();
        if (wall != null) wall.setVisibility(View.GONE);
        if (wallL != null) wallL.setVisibility(View.GONE);
        if (cardSpectrum != null) cardSpectrum.setVisibility(View.GONE);
        if (cardSpectrumL != null) cardSpectrumL.setVisibility(View.GONE);
        if (cardTextLayer != null) cardTextLayer.setVisibility(View.GONE);
    }

    @Override
    public void layout(int width, int height) {
        super.layout(width, height);
        // 横竖切换后保持压制 + 重灌数据
        // 封面族必压：父类横屏布局结尾硬编码 coverL/coverCol VISIBLE（旧横屏 FULL 歌词行为），
        // layout 晚于 enter 调用，会把圆形封面重新盖到墙上
        setGone(infoFlowV, infoFlowLV, cover, coverL, coverArea, coverCol);
        hideTopBars();
        syncQueueData();
        applyNightToWall();
        // 卡内频谱/文字层必须重灌位置：super.layout 的 layoutPortraitImpl/layoutLandscapeImpl
        // 无条件把频谱实例高度写成 10% 屏高（它以为是 info_flow 底部频谱，实为我们拎出的
        // 卡内实例）；而墙的带矩形未变不触发回调，循环回拼贴时破坏值会一直留着
        pushSpectrumStyle();
    }

    // ===== 旁路父类的传统元素机制 =====

    /** 精简模式旁路：进度/控制条全隐时代价太高，触摸拦截层绝不能拦墙 */
    @Override
    public void applyControlsHidden(boolean hidden) {
        // no-op：墙自己管理 chrome
    }

    @Override
    public void setControlsHiddenFromHost(boolean hidden) {
        // no-op：同上
    }

    /** 歌词模式变化不再动封面/占位（全隐）；仅保持锁多行 */@Override
    protected void applyLyricModeEffect(boolean land) {
        // no-op：无歌词元素
    }

    @Override
    public void onLyricModeChanged(boolean isFullScreen) {
        if (lyric != null && lyric.getDisplayMode() == com.jingxin.jingxinmusic.view.LyricView.DisplayMode.FULL) {
            lyric.setDisplayMode(com.jingxin.jingxinmusic.view.LyricView.DisplayMode.MULTI_LINE);
        }
        if (lyricL != null && lyricL.getDisplayMode() == com.jingxin.jingxinmusic.view.LyricView.DisplayMode.FULL) {
            lyricL.setDisplayMode(com.jingxin.jingxinmusic.view.LyricView.DisplayMode.MULTI_LINE);
        }
    }

    /** 封面链截断：墙自持双档缓存，父类封面/模糊链不做（墙全屏遮蔽，白省 CPU） */
    @Override
    protected void onCoverArrived(android.graphics.Bitmap bitmap, boolean landscape) {
        // no-op
    }

    // ===== 顶栏呼出/隐藏 =====

    /** 呼出顶栏：拼贴墙恒深底，顶栏恒夜间态（清滤镜白色），不随系统日夜切换 */

private void revealTopBar() {
        topBarHandler.removeCallbacks(topBarHider);
        // 电台直播态：顶栏动效/歌词搜索/装扮三键禁用
        boolean radio = isRadioPlaying();
        if (topBarV != null) {
            forceTopBarNightTheme(topBarV);
            if (topBarV instanceof com.jingxin.jingxinmusic.view.PlayerSideBar) {
                ((com.jingxin.jingxinmusic.view.PlayerSideBar) topBarV).setRadioMode(radio);
            }
            topBarV.setVisibility(View.VISIBLE);
        }
        if (topBarLV != null) {
            forceTopBarNightTheme(topBarLV);
            if (topBarLV instanceof com.jingxin.jingxinmusic.view.PlayerSideBar) {
                ((com.jingxin.jingxinmusic.view.PlayerSideBar) topBarLV).setRadioMode(radio);
            }
            topBarLV.setVisibility(View.VISIBLE);
        }
        topBarHandler.postDelayed(topBarHider, TOPBAR_AUTOHIDE_MS);
    }

    /** 当前播放是否电台直播（顶栏按钮禁用判断用） */
    private boolean isRadioPlaying() {
        if (collageActions == null) return false;
        List<Song> list = collageActions.getPlaylist();
        int idx = collageActions.getCurrentIndex();
        return list != null && idx >= 0 && idx < list.size()
                && list.get(idx).sourceType == Song.SOURCE_RADIO;
    }

    /** 侧栏主题：与其他模式同源——跟随系统日夜 + 封面主色渐变（底色面板自持，不再恒夜间） */
    private void forceTopBarNightTheme(View topBarView) {
        if (topBarView instanceof com.jingxin.jingxinmusic.view.PlayerSideBar) {
            boolean night = PlayerStateHub.get().isNightMode();
            ((com.jingxin.jingxinmusic.view.PlayerSideBar) topBarView)
                    .applyTheme(night, com.jingxin.jingxinmusic.util.ThemeColors.dayTextPrimary());
        }
    }

    private void hideTopBars() {
        topBarHandler.removeCallbacks(topBarHider);
        if (topBarV != null) topBarV.setVisibility(View.GONE);
        if (topBarLV != null) topBarLV.setVisibility(View.GONE);
    }

    /** 精简模式（自动隐藏控制键）联动：隐藏时顶栏一并隐藏（清 3.5s 自隐藏计时）；
     *  恢复时不强制显示——拼贴顶栏保持"空点呼出"原规则 */
    @Override
    protected void applyTopBarHidden(boolean hidden) {
        if (hidden) hideTopBars();
    }

    /** 点屏唤出侧栏：拼贴页自带空点呼出+3.5s 自隐藏，关闭基类点屏唤出，避免两套机制并存 */
    @Override
    protected boolean enableTapRevealSideBar() { return false; }

    private static void setGone(View... views) {
        for (View v : views) { if (v != null) v.setVisibility(View.GONE); }
    }

    // ===== 墙数据/观察者 =====

    /** 动效页占用/释放（Fragment 进/退动效页时调：动效页全屏沉浸，卡内频谱与文字隐藏） */
    public void setEffectPageActive(boolean active) {
        effectPageActive = active;
        // 页面可见性收敛链（enter/layout/样式广播 → applySpectrumVisibility）不知道动效页，
        // 必须同步抑制标志，否则乐酷返回触发布局链会把卡内频谱重新 VISIBLE 盖到动效页上
        spectrumSuppressed = active;
        if (active) {
            if (cardSpectrum != null) cardSpectrum.setVisibility(View.GONE);
            if (cardSpectrumL != null) cardSpectrumL.setVisibility(View.GONE);
            if (cardTextLayer != null) cardTextLayer.setVisibility(View.GONE);
        } else {
            // 恢复点防竞态：墙 GONE 期间动画冻结，切回帧回调恢复时 dt 异常可能使
            // 展开/飞行一步到位瞬移；若本次同步跑在瞬移前（t 低→GONE），瞬移后几何
            // 静止回调不再来，文字层将卡死 GONE（歌名消失）。补帧+短延迟重试兑底
            syncCardSpectrumPosition();
            topBarHandler.post(syncRetry);
            topBarHandler.postDelayed(syncRetry, 120);
            topBarHandler.postDelayed(syncRetry, 400);
        }
    }

    private boolean effectPageActive = false;
    /** 恢复点补帧重试（同一实例便于 exit 精确清除） */
    private final Runnable syncRetry = this::syncCardSpectrumPosition;

    /** 列表全量刷新（enter/切歌广播/服务就绪/横竖切换均走此处） */
    public void syncQueueData() {
        if (collageActions == null) return;
        List<Song> playlist = collageActions.getPlaylist();
        int idx = collageActions.getCurrentIndex();
        if (playlist == null || playlist.isEmpty()) {
            // 可能仍在异步装填：短间隔重查，队列到达即灌墙（墙侧宽限期内示“加载中…”）
            if (queueRetry < QUEUE_RETRY_MAX) {
                queueRetry++;
                topBarHandler.removeCallbacks(queueRetryTask);
                topBarHandler.postDelayed(queueRetryTask, QUEUE_RETRY_MS);
            }
            return;
        }
        queueRetry = 0;
        topBarHandler.removeCallbacks(queueRetryTask);
        lastPlaylist = playlist;
        // 两实例都灌（横竖切换即得数据）
        if (wall != null) wall.setQueueData(playlist, idx);
        if (wallL != null) wallL.setQueueData(playlist, idx);
        // 切歌/重灌与墙的展开目标、绘制集存在一帧时差，矩形回调链在窗口内可能不触发
        //（日志实锤：切歌后12s零回调、文字层停留旧状态）：补帧强制文字层/频谱对齐墙最新状态
        topBarHandler.removeCallbacks(syncRetry);
        topBarHandler.post(syncRetry);
        topBarHandler.postDelayed(syncRetry, 120);
        topBarHandler.postDelayed(syncRetry, 400);
    }

    // ===== 频谱链：真 SpectrumView 实例盖到展开卡频谱带（与其他风格同源同款） =====

    /** 频谱样式同步到卡内实例（Fragment 切样式时调；环类由调用前拦截，无需特殊处理） */
    @Override
    public void applySpectrumStyle(int style) {
        super.applySpectrumStyle(style);
        if (cardSpectrum != null) cardSpectrum.setStyleSilent(style);
        if (cardSpectrumL != null) cardSpectrumL.setStyleSilent(style);
        syncCardSpectrumPosition();
    }

    /** 频谱数据分发到卡内实例（与其他风格同数据源同渲染），闲置那只不喂数 */
    @Override
    public void feedSpectrumData(float[] magnitudes, float maxMag) {
        SpectrumView sp = h.isLandscapeMode ? cardSpectrumL : cardSpectrum;
        if (sp != null && sp.getVisibility() == View.VISIBLE) {
            sp.updateDTFMagnitudes(magnitudes, maxMag);
        }
    }

    /** 订阅后初始化卡内频谱（样式/夜间/取色同步真实例） */
    private void pushSpectrumStyle() {
        if (h.spectrumView == null) return;
        int style = h.spectrumView.getCurrentStyle();
        PlayerStateHub hb = hubRef();
        for (SpectrumView sp : new SpectrumView[]{cardSpectrum, cardSpectrumL}) {
            if (sp == null) continue;
            sp.setStyleSilent(style);
            sp.setNightMode(h.isNightMode);
            sp.setPlaying(hb.isPlaying());
            if (hb.hasCoverColors()) {
                sp.setTint(hb.getCoverColorTop(), hb.getCoverColorBottom());
            }
        }
        syncCardSpectrumPosition();
    }

    private void subscribeWallObservers() {
        unsubscribeWallObservers();
        PlayerStateHub hb = hubRef();
        progressObserver = (positionMs, durationMs) -> {
            if (wall != null) wall.setProgress(positionMs, durationMs);
            if (wallL != null) wallL.setProgress(positionMs, durationMs);
        };
        hb.addProgressObserver(progressObserver);
        stateObserver = state -> {
            boolean playing = state.playing;
            boolean night = state.nightMode;
            if (wall != null) { wall.setPlaying(playing); wall.setNight(night); }
            if (wallL != null) { wallL.setPlaying(playing); wallL.setNight(night); }
            // 频谱实例同步播态（暂停态画静态形不跑动画，同其他风格）
            if (cardSpectrum != null) cardSpectrum.setPlaying(playing);
            if (cardSpectrumL != null) cardSpectrumL.setPlaying(playing);
        };
        hb.addObserver(stateObserver);
        // 频谱颜色：与 StandardPageBase.onColorsArrived 同逻辑——封面双色到达即注入 tint
        // （"频谱恒双色 tint 与开关无关"，不判光晕模式；切歌自动变色）
        coverColorObserver = (top, bottom) -> {
            if (cardSpectrum != null) cardSpectrum.setTint(top, bottom);
            if (cardSpectrumL != null) cardSpectrumL.setTint(top, bottom);
            tintTop = top; tintBottom = bottom;
        };
        hb.addCoverColorObserver(coverColorObserver);
        if (hb.hasCoverColors()) {
            coverColorObserver.onCoverColorsChanged(hb.getCoverColorTop(), hb.getCoverColorBottom());
        } else {
            // 无双色（无封面/提取失败）：清 tint 回落默认色，防残留上首歌颜色
            if (cardSpectrum != null) cardSpectrum.clearTint();
            if (cardSpectrumL != null) cardSpectrumL.clearTint();
        }
        pushSpectrumStyle();
        // 立即灌当前快照
        stateObserver.onStateChanged(hb.getState());
        progressObserver.onProgress(hb.getPositionMs(), hb.getDurationMs());
    }

    private void unsubscribeWallObservers() {
        PlayerStateHub hb = hubRef();
        if (progressObserver != null) { hb.removeProgressObserver(progressObserver); progressObserver = null; }
        if (stateObserver != null) { hb.removeObserver(stateObserver); stateObserver = null; }
        if (coverColorObserver != null) { hb.removeCoverColorObserver(coverColorObserver); coverColorObserver = null; }
    }

    private CollageWallView activeWall(boolean landscape) {
        CollageWallView active = landscape ? wallL : wall;
        return active != null ? active : (wall != null ? wall : wallL);
    }

    /**
     * 把真 SpectrumView 实例从 info_flow（本页已 GONE）拎到宿主容器：
     * info_flow 隐藏会连带隐藏子实例，卡内频谱须独立挂 rootLayout（与墙同层）。
     */
    private void liftSpectrumFromInfoFlow() {
        for (SpectrumView sp : new SpectrumView[]{cardSpectrum, cardSpectrumL}) {
            if (sp == null) continue;
            ViewGroup parent = (ViewGroup) sp.getParent();
            if (parent != null && parent != h.rootLayout) {
                parent.removeView(sp);
                h.rootLayout.addView(sp, new android.widget.FrameLayout.LayoutParams(0, 0));
                sp.setZ(15f); // 墙之上（墙z=0），顶栏之下；抬顶栏时其自身置前
                sp.setVisibility(View.GONE);
            }
        }
    }

    /** 把活跃 SpectrumView 实例平移缩放到墙算出的频谱带上（带无效/环类/动效页占用=隐藏） */
    private void syncCardSpectrumPosition() {
        if (effectPageActive) return; // 动效页期间不恢复
        CollageWallView active = activeWall(h.isLandscapeMode);
        // 文字层与频谱同步走（同一回调链：卡矩形/带矩形变化均触发）
        syncCardText(active);
        SpectrumView sp = h.isLandscapeMode ? cardSpectrumL : cardSpectrum;
        SpectrumView idle = h.isLandscapeMode ? cardSpectrum : cardSpectrumL;
        if (idle != null) idle.setVisibility(View.GONE);
        if (sp == null || active == null) return;
        float[] band = active.getSpectrumBand();
        if (band == null) {
            sp.setVisibility(View.GONE);
            return;
        }
        // 环类样式拦截（页面侧双保险，与墙侧判定一致）
        int style = h.spectrumView != null ? h.spectrumView.getCurrentStyle() : sp.getCurrentStyle();
        if (SpectrumView.isOverlayStyle(style)) {
            sp.setVisibility(View.GONE);
            return;
        }
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) sp.getLayoutParams();
        lp.leftMargin = (int) band[0];
        lp.topMargin = (int) band[1];
        lp.width = (int) (band[2] - band[0]);
        lp.height = (int) (band[3] - band[1]);
        sp.setLayoutParams(lp);
        sp.setVisibility(View.VISIBLE);
        // 样式/夜间与真值实例同步（切风格期间改过样式时到达即对齐）
        if (h.spectrumView != null) {
            if (sp.getCurrentStyle() != h.spectrumView.getCurrentStyle()) {
                sp.setStyleSilent(h.spectrumView.getCurrentStyle());
            }
            sp.setNightMode(h.isNightMode);
        }
    }

    /**
     * 卡内文字层（歌名+歌手，底部对齐贴进度线上方）。z=20 高于频谱 z=15——
     * 频谱是独立 View，墙 canvas 后绘无法覆盖它，文字必须同为 View 且更高 z。
     */
    private void setUpCardTextLayer() {
        if (cardTextLayer != null || h.rootLayout == null) return;
        android.content.Context ctx = h.rootLayout.getContext();
        cardTextLayer = new android.widget.LinearLayout(ctx);
        cardTextLayer.setOrientation(android.widget.LinearLayout.VERTICAL);
        cardTextLayer.setGravity(android.view.Gravity.BOTTOM | android.view.Gravity.CENTER_HORIZONTAL);
        cardTitleTv = new android.widget.TextView(ctx);
        cardArtistTv = new android.widget.TextView(ctx);
        for (android.widget.TextView tv : new android.widget.TextView[]{cardTitleTv, cardArtistTv}) {
            tv.setTypeface(android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL));
            tv.setSingleLine(true);
            tv.setEllipsize(android.text.TextUtils.TruncateAt.END);
            tv.setGravity(android.view.Gravity.CENTER);
            tv.setClickable(false);
            tv.setFocusable(false);
        }
        cardTextLayer.addView(cardTitleTv);
        cardTextLayer.addView(cardArtistTv);
        cardTextLayer.setLayoutParams(new android.widget.FrameLayout.LayoutParams(0, 0));
        h.rootLayout.addView(cardTextLayer);
        cardTextLayer.setZ(20f); // 频谱(15)之上，墙 canvas 之上
        cardTextLayer.setVisibility(View.GONE);
    }

    /**
     * 文字层随展开卡同步：位置/字号/透明度/内容（卡矩形回调链每帧触发）。
     * 与频谱同域重叠——文字在上层（z 序），频谱铺在文字后方作为底纹。
     */
    private void syncCardText(CollageWallView active) {
        if (cardTextLayer == null || active == null) return;
        float[] r = active.getExpandedCardRect();
        float t = active.getExpandProgress();
        // 内容先行刷新（墙在切歌后已强制同步，此处把歌名/歌手按新队列索引写入，
        // 即使此刻展开卡还没进绘制集、矩形为 null，也先存对新字防残留旧歌名）
        int qi = active.getExpandedQueueIndex();
        if (lastPlaylist != null && qi >= 0 && qi < lastPlaylist.size()) {
            Song s = lastPlaylist.get(qi);
            String title = s.title != null ? s.title : "";
            String artist = Song.displayArtist(s.artist);
            if (!title.equals(lastTitleSet)) { cardTitleTv.setText(title); lastTitleSet = title; }
            if (!artist.equals(lastArtistSet)) { cardArtistTv.setText(artist); lastArtistSet = artist; }
        }
        if (r == null || t <= 0.55f) {
            cardTextLayer.setVisibility(View.GONE);
            return;
        }
        float cardX = r[0], cardY = r[1];
        float cardW = r[2] - r[0], cardH = r[3] - r[1];
        // 进度线与频谱同色：tint 变化注入墙（无 tint 传 0 回落默认色）
        if (active == wall || active == wallL) {
            active.setSpectrumTint(tintTop, tintBottom);
        }
        // 字号/颜色（歌名=卡宽0.06）
        float titleSize = Math.max(14f, Math.min(30f, cardW * 0.06f));
        cardTitleTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, titleSize);
        cardTitleTv.setTextColor(0xFFFFFFFF);
        cardArtistTv.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, titleSize * 0.62f);
        cardArtistTv.setTextColor(0xB3FFFFFF);
        // 位置：与展开卡同矩形，底部内边距=进度线+间距
        // 底部内边距：让出底部频谱带（12%卡高，无底缝），文字坐在频谱上方
        float bandH = cardH * 0.12f;
        cardTextLayer.setPadding((int) (cardW * 0.05f), 0, (int) (cardW * 0.05f),
                (int) (bandH + cardH * 0.008f));
        android.widget.LinearLayout.LayoutParams alp =
                (android.widget.LinearLayout.LayoutParams) cardArtistTv.getLayoutParams();
        int artistGap = (int) (cardH * 0.012f);
        if (alp.topMargin != artistGap) {
            alp.topMargin = artistGap;
            cardArtistTv.setLayoutParams(alp);
        }
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) cardTextLayer.getLayoutParams();
        lp.leftMargin = (int) cardX;
        lp.topMargin = (int) cardY;
        lp.width = (int) cardW;
        lp.height = (int) cardH;
        cardTextLayer.setLayoutParams(lp);
        // 淡入随展开进度
        cardTextLayer.setAlpha(Math.min(1f, (t - 0.55f) / 0.35f));
        cardTextLayer.setVisibility(View.VISIBLE);
    }

    // ===== 长按收藏脉冲（心形由小变大+渐隐；收藏实心/取消空心）=====

    private void ensureFavoritePulse() {
        if (favPulse != null || h.rootLayout == null) return;
        favPulse = new android.widget.ImageView(h.rootLayout.getContext());
        favPulse.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        favPulse.setLayoutParams(new android.widget.FrameLayout.LayoutParams(0, 0));
        h.rootLayout.addView(favPulse);
        favPulse.setZ(25f); // 文字(20)/频谱(15)/墙之上
        favPulse.setVisibility(View.GONE);
    }

    /** 长按当前大卡收藏后：触摸点为中心，心形由小变大至3倍并渐隐（filled=实心红色，否则空心白） */
    private void showFavoritePulse(boolean filled, float sx, float sy) {
        ensureFavoritePulse();
        if (favPulse == null) return;
        CollageWallView active = activeWall(h.isLandscapeMode);
        float[] r = active != null ? active.getExpandedCardRect() : null;
        int size = r != null ? Math.max(40, Math.round((r[2] - r[0]) * 0.16f)) : 72;
        android.widget.FrameLayout.LayoutParams lp =
                (android.widget.FrameLayout.LayoutParams) favPulse.getLayoutParams();
        lp.width = size;
        lp.height = size;
        favPulse.setLayoutParams(lp);
        favPulse.setTranslationX(sx - size / 2f);
        favPulse.setTranslationY(sy - size / 2f);
        favPulse.setImageResource(filled ? R.drawable.ic_favorite_filled : R.drawable.ic_favorite);
        favPulse.setColorFilter(filled ? 0xFFFF3B30 : 0xFFFFFFFF,
                android.graphics.PorterDuff.Mode.SRC_IN); // 实心红 / 空心白描边
        favPulse.animate().cancel();
        favPulse.setVisibility(View.GONE);
        favPulse.setAlpha(1f);
        favPulse.setScaleX(0.2f);
        favPulse.setScaleY(0.2f);
        favPulse.setVisibility(View.VISIBLE);
        favPulse.animate().scaleX(3f).scaleY(3f).alpha(0f)
                .setDuration(420)
                .setInterpolator(new android.view.animation.DecelerateInterpolator())
                .withEndAction(() -> favPulse.setVisibility(View.GONE))
                .start();
    }

    private void applyNightToWall() {
        boolean n = h.isNightMode;
        if (wall != null) wall.setNight(n);
        if (wallL != null) wallL.setNight(n);
    }

    // ===== 能力接口 =====

    @Override
    public boolean shouldShowSpectrumButton(int spectrumStyle) {
        return !com.jingxin.jingxinmusic.view.SpectrumView.isOverlayStyle(spectrumStyle); // 环类不可用
    }

    @Override
    public boolean shouldRotateCover() { return false; }

    @Override
    public boolean needsReloadCover() { return true; }

    @Override
    public float getSpectrumHeightRatio() {
        return h.isLandscapeMode ? 0.08f : 0.10f;
    }
}
