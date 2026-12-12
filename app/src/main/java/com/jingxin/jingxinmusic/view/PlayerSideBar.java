package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.content.res.TypedArray;
import android.graphics.PorterDuff;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.util.AttributeSet;
import android.view.Gravity;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.ui.PlaylistPopupUI;

/**
 * 播放页侧边栏（全风格共用：经典/唱机/轮播/沉浸/拼贴/电台 × 横竖屏）
 *
 * 结构（替代原 PlayerTopBar 顶部横栏）：
 * 屏幕左缘常驻竖排 6 键，自上而下：
 * [返回][音效][歌词动效][歌词搜索][频谱][装扮]
 * - 电台态（setRadioMode）仅保留返回+音效两键，面板高度紧凑收纳
 * - 面板视觉复用统一弹窗规格（PlaylistPopupUI.background：昼夜 90% 底 + 封面主色渐变、
 *   左直角右圆角），日夜切换原地换肤
 * - 显示/隐藏规则与旧顶栏完全一致：applyControlsHidden 驱动、点屏呼出、电台长按呼出
 * - 几何：六键以屏高中线对称分布，键框尺寸沿用旧顶栏公式（返回键 1.3 倍）
 * - 日夜染色：夜间原图标（白色），白天染主题深色
 */
public class PlayerSideBar extends LinearLayout {

    /** 按钮事件（页面只管视图，动作全部回调宿主） */
    public interface Listener {
        default void onBack() {}
        default void onEffect(View anchor) {}
        default void onLyricEffect() {}
        default void onLyricSearch(View anchor) {}
        default void onSpectrum(View anchor, boolean longPress) {}
        default void onOutfit() {}
    }

    private final ImageView btnBack = new ImageView(getContext(), null, 0);
    private final ImageView btnEffect = new ImageView(getContext(), null, 0);
    private final ImageView btnLyricFx = new ImageView(getContext(), null, 0);
    private final ImageView btnSearch = new ImageView(getContext(), null, 0);
    private final ImageView btnSpectrum = new ImageView(getContext(), null, 0);
    private final ImageView btnOutfit = new ImageView(getContext(), null, 0);

    private Listener listener;
    /** 电台态：动效/歌词搜索/装扮三键禁用（直播流无歌词/动效，装扮也不切拼贴固定态） */
    private boolean radioMode = false;
    /** 当前日夜态（面板换肤用；初始夜间，调用方 applyTheme 会立即覆盖） */
    private boolean night = true;
    /** 动画目标可见态（动画中真实 visibility 尚未落位，追踪防抖） */
    private int pendingVisibility = View.VISIBLE;

    /** 展开/收缩动画时长 */
    private static final long ANIM_DURATION_MS = 200L;
    /** 展开静置多久后整体淡出（常显态不遮挡内容）与淡出后透明度 */
    private static final long FADE_DELAY_MS = 5000L;
    private static final float FADED_ALPHA = 0.1f;
    private static final long FADE_DURATION_MS = 300L;

    private final Handler fadeHandler = new Handler(Looper.getMainLooper());
    /** 静置淡出：仅当仍为可见目标态时执行（收缩中/已隐藏不淡） */
    private final Runnable fadeRunnable = () -> {
        if (getVisibility() != View.VISIBLE || pendingVisibility != View.VISIBLE) return;
        animate().alpha(FADED_ALPHA).setDuration(FADE_DURATION_MS).start();
    };

    public PlayerSideBar(Context context) { this(context, null); }

    public PlayerSideBar(Context context, AttributeSet attrs) { super(context, attrs); init(); }

    private void init() {
        setOrientation(VERTICAL);
        setGravity(Gravity.CENTER); // 键整体在面板内水平+垂直居中（面板高 80% 页高）

        TypedArray ta = getContext().obtainStyledAttributes(
                new int[]{android.R.attr.selectableItemBackgroundBorderless});
        int rippleBg = ta.getResourceId(0, 0);
        ta.recycle();

        // 竖排：返回/音效/歌词动效/歌词搜索/频谱/装扮
        for (ImageView b : buttons()) {
            addView(b, new LayoutParams(0, 0));
        }

        // 图标与交互规格（同旧顶栏：白色矢量 + 涟漪 + TV 焦点 + 可点）
        for (ImageView b : buttons()) {
            b.setClickable(true);
            b.setFocusable(true);
            // setForeground 是 API 23+ 方法，Android 5.1（API 22）不存在会 NoSuchMethodError；
            // TV 焦点高亮仅大屏 TV 场景需要，低版本跳过
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                b.setForeground(getContext().getDrawable(R.drawable.tv_focus_round));
            }
            if (rippleBg != 0) b.setBackgroundResource(rippleBg);
            b.setScaleType(ImageView.ScaleType.FIT_CENTER);
        }
        btnBack.setImageResource(R.drawable.ic_back);
        btnEffect.setImageResource(R.drawable.ic_effect);
        btnLyricFx.setImageResource(R.drawable.ic_lyric_fx);
        btnSearch.setImageResource(R.drawable.ic_lyric_search);
        btnSpectrum.setImageResource(R.drawable.ic_spectrum);
        btnOutfit.setImageResource(R.drawable.ic_outfit);

        btnBack.setOnClickListener(v -> { if (listener != null) listener.onBack(); });
        btnEffect.setOnClickListener(v -> { if (listener != null) listener.onEffect(btnEffect); });
        btnLyricFx.setOnClickListener(v -> { if (listener != null && !radioMode) listener.onLyricEffect(); });
        btnSearch.setOnClickListener(v -> { if (listener != null && !radioMode) listener.onLyricSearch(btnSearch); });
        btnSpectrum.setOnClickListener(v -> {
            if (listener != null) listener.onSpectrum(btnSpectrum, false);
        });
        btnSpectrum.setOnLongClickListener(v -> {
            if (listener != null) listener.onSpectrum(btnSpectrum, true);
            return true;
        });
        btnOutfit.setOnClickListener(v -> { if (listener != null && !radioMode) listener.onOutfit(); });

        applyPanelBackground();
    }

    private ImageView[] buttons() {
        return new ImageView[]{btnBack, btnEffect, btnLyricFx, btnSearch, btnSpectrum, btnOutfit};
    }

    public void setListener(Listener l) { this.listener = l; }

    /** 电台态：直播流无歌词/频谱/装扮，直接隐藏歌词动效/歌词搜索/频谱/装扮四键，仅留返回+音效 */
    public void setRadioMode(boolean radio) {
        this.radioMode = radio;
        int vis = radio ? View.GONE : View.VISIBLE;
        btnLyricFx.setVisibility(vis);
        btnSearch.setVisibility(vis);
        btnSpectrum.setVisibility(vis);
        btnOutfit.setVisibility(vis);
    }

    /** 面板底：统一弹窗规格（昼夜 90% 底 + 封面主色渐变 60% 渗透，左直角右圆角） */
    private void applyPanelBackground() {
        float density = getResources().getDisplayMetrics().density;
        setBackground(PlaylistPopupUI.background(density, 1f, night));
    }

    /** 日夜染色：夜间清滤镜（白色原图），白天染主题深色；面板底同步换肤 */
    public void applyTheme(boolean night, int dayColor) {
        this.night = night;
        applyPanelBackground();
        for (ImageView b : buttons()) {
            if (night) b.clearColorFilter();
            else b.setColorFilter(dayColor, PorterDuff.Mode.SRC_IN);
        }
    }

    /**
     * 侧栏几何：六键竖排、以屏高中线对称分布，贴屏幕左缘。
     * 键框尺寸沿用旧顶栏公式（返回键 1.3 倍放大保留），面板宽=最大键+内边距，
     * 高=六键总高+间隙+内边距；左直角贴边，右圆角与统一弹窗一致。
     */
    public void applyGeometry(int width, int height, boolean landscape,
                              float density, int systemTopInset) {
        float rBack = (height < 700) ? 0.048f : (height <= 1200) ? 0.055f : 0.060f;
        float rBackTop = landscape ? rBack + 0.005f : rBack;
        float aspectFactor = 1f + Math.max(0f, (width / (float) height - 1.78f) / 3f);
        // 六键统一尺寸 = 返回键尺寸（1.3 倍基准；竖屏在基准上再收 10%，横屏维持原值）
        int size = (int) (height * rBackTop * aspectFactor * 1.3f * (landscape ? 1f : 0.9f));
        int padding = (int) (size / 1.3f * 0.15f);
        // 返回键素材为半透明圆底衬+小箭头，视觉比其它实心图标小：
        // 单独减小其内边距，使圆衬直径与其它图标显示区齐平（键框不变）
        int backPadding = (int) (size * 0.075f);
        int pad = (int) (density * 8);

        // 面板：竖屏普通态高=65% 页高（横屏维持 80%）、六键均布；电台态仅两键紧凑收纳（高度=两键+间隙+内边距，不占满）
        int panelW = size + pad * 2;
        int panelH;
        int gap;
        int visibleCount;
        ImageView lastVisible;
        if (radioMode) {
            visibleCount = 2;
            lastVisible = btnEffect;
            gap = (int) (size * 0.45f);
            panelH = pad * 2 + size * visibleCount + gap * (visibleCount - 1);
        } else {
            visibleCount = 6;
            lastVisible = btnOutfit;
            panelH = (int) (height * (landscape ? 0.8f : 0.65f));
            gap = Math.max(0, (panelH - pad * 2 - size * 6) / 5);
        }

        for (ImageView b : buttons()) {
            LayoutParams p = (LayoutParams) b.getLayoutParams();
            p.width = size;
            p.height = size;
            p.gravity = Gravity.CENTER_HORIZONTAL;
            p.weight = 0;
            p.topMargin = 0;
            // 隐藏键不占位，仅末位可见键无间隙
            p.bottomMargin = (b == lastVisible) ? 0 : gap;
            b.setPadding(b == btnBack ? backPadding : padding,
                    b == btnBack ? backPadding : padding,
                    b == btnBack ? backPadding : padding,
                    b == btnBack ? backPadding : padding);
            b.setLayoutParams(p);
        }

        setPadding(pad, pad, pad, pad);
        FrameLayout.LayoutParams lp = getLayoutParams() instanceof FrameLayout.LayoutParams
                ? (FrameLayout.LayoutParams) getLayoutParams()
                : new FrameLayout.LayoutParams(0, 0);
        lp.width = panelW;
        lp.height = panelH;
        lp.gravity = Gravity.START | Gravity.CENTER_VERTICAL;
        lp.leftMargin = 0;
        lp.topMargin = 0;
        lp.bottomMargin = 0;
        lp.rightMargin = 0;
        setLayoutParams(lp);
    }

    /** 封面主色变化后刷新面板渐变（主色在双色广播同帧更新，调用方 post 到下一帧） */
    public void refreshBackground() {
        applyPanelBackground();
    }

    // ===== 展开动画：从左缘水平展开 / 向左缘水平收缩（覆写 setVisible 全路径生效） =====

    /** 立即隐藏（无收缩动画）：进入播放页默认收起侧栏，避免入场瞬间看到侧栏 */
    public void hideImmediately() {
        fadeHandler.removeCallbacks(fadeRunnable);
        animate().cancel();
        resetTransform();
        pendingVisibility = View.GONE;
        super.setVisibility(View.GONE);
    }

    /** 排定静置淡出计时（展开动画落地后调用） */
    private void scheduleFade() {
        fadeHandler.removeCallbacks(fadeRunnable);
        fadeHandler.postDelayed(fadeRunnable, FADE_DELAY_MS);
    }

    /** 恢复实显并重新计时：点屏/点面板时调用（淡到 10% 后再交互即还原） */
    public void restoreAlpha() {
        fadeHandler.removeCallbacks(fadeRunnable);
        if (getVisibility() != View.VISIBLE) return;
        if (getAlpha() < 1f) {
            animate().cancel();
            resetTransform();
        }
        scheduleFade();
    }

    @Override
    protected void onDetachedFromWindow() {
        fadeHandler.removeCallbacks(fadeRunnable);
        super.onDetachedFromWindow();
    }

    /** 变换复位（动画取消/结束时把属性归位，避免停在半途） */
    private void resetTransform() {
        setScaleX(1f);
        setAlpha(1f);
    }

    @Override
    public void setVisibility(int visibility) {
        // 未挂窗口（XML inflate 初始态等）不做动画直接置位
        if (visibility == View.INVISIBLE || !isAttachedToWindow()) {
            animate().cancel();
            resetTransform();
            pendingVisibility = visibility;
            super.setVisibility(visibility);
            return;
        }
        // 已处于目标态且无进行中的过渡：直接置位（可见态下重申则恢复淡出透明度）
        if (getVisibility() == visibility && pendingVisibility == visibility) {
            if (visibility == View.VISIBLE) restoreAlpha();
            super.setVisibility(visibility);
            return;
        }
        pendingVisibility = visibility;
        animate().cancel();
        resetTransform();
        setPivotX(0f); // 左缘为轴：展开从左边推出，收缩向左边收拢
        if (visibility == View.VISIBLE) {
            // 展开：先可见，从 0 宽+透明滑开到全尺寸
            setScaleX(0f);
            setAlpha(0f);
            super.setVisibility(View.VISIBLE);
            animate().scaleX(1f).alpha(1f).setDuration(ANIM_DURATION_MS)
                    .withEndAction(() -> {
                        resetTransform();
                        scheduleFade(); // 展开后静置 5 秒淡到 10%
                    });
        } else {
            // 收缩：动画到 0 宽+透明后落位 GONE；若本就不可见则直接置位
            fadeHandler.removeCallbacks(fadeRunnable);
            if (getVisibility() != View.VISIBLE) {
                super.setVisibility(visibility);
                return;
            }
            animate().scaleX(0f).alpha(0f).setDuration(ANIM_DURATION_MS)
                    .withEndAction(() -> {
                        resetTransform();
                        // 期间若又请求显示，pendingVisibility 已变，不落位隐藏
                        if (pendingVisibility == visibility) super.setVisibility(visibility);
                    });
        }
    }
}
