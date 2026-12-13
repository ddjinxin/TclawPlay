package com.jingxin.jingxinmusic.scene;

import android.widget.FrameLayout;

import com.jingxin.jingxinmusic.service.MusicPlayerService;
import com.jingxin.jingxinmusic.view.CoverBorderGradientDrawable;
import com.jingxin.jingxinmusic.view.SpectrumView;

import java.util.concurrent.ExecutorService;

/**
 * CoverScene 的上下文，持有跨页/跨模块共享的状态与工具方法
 * V2 页自持全部组件；helper 仅保留仍被跨模块引用的状态。
 */
public class CoverSceneHelper {

    // --- 共享引用 ---
    public final FrameLayout rootLayout;       // V2 页 install 宿主 + 布局基准
    public final SpectrumView spectrumView;    // 频谱真值锚（prefs 同步源/数据泵宿主）

    // --- 可变状态 ---
    public boolean isNightMode;
    public boolean isPlaying;
    public boolean isLandscapeMode;
    public int bgSkinMode = 0; // 0=默认模式, 1=双色光晕
    public static final int COVER_STYLE_CLASSIC = 0;
    public static final int COVER_STYLE_IMMERSIVE = 1;
    public int coverStyle = COVER_STYLE_CLASSIC;
    public MusicPlayerService.MusicPlayerBinder playerBinder;
    public CoverBorderGradientDrawable coverBorderGradient;
    public ExecutorService executor;
    public final float density;

    // 顶部状态栏有效避让高度（已按 StatusBarAvoid 折算：悬浮窗/Android 15+/设置项开启=原始高度，
    // 普通手机窗口系统已把内容垫在状态栏下方=0；PlayerFragment 赋值，车机全屏时也为0）
    public int systemTopInset = 0;

    // 底部系统栏有效避让高度（导航栏 / 底置状态栏，折算规则同 systemTopInset；
    // 普通窗口已被系统垫起时为0）
    public int systemBottomInset = 0;

    public CoverSceneHelper(FrameLayout rootLayout, SpectrumView spectrumView, float density) {
        this.rootLayout = rootLayout;
        this.spectrumView = spectrumView;
        this.density = density;
    }

    /**
     * 纯比例计算顶部按钮栏高度（不依赖 getHeight()，避免横竖屏切换首帧读到旧值）
     * = topMargin(systemTopInset + height×0.2%) + topBtnSize(按三档比例×aspectFactor×1.3)
     */
    public int calcTopBarHeight(int height, int width, boolean isLandscape) {
        int topMargin = systemTopInset + Math.max(4, (int) (height * 0.002f));
        float rBack = (height < 700) ? 0.048f : (height <= 1200) ? 0.055f : 0.060f;
        float rBackTop = isLandscape ? rBack + 0.005f : rBack;
        float aspectFactor = 1f + Math.max(0f, (width / (float) height - 1.78f) / 3f);
        int topBtnSize = (int) (height * rBackTop * aspectFactor * 1.3f);
        return topMargin + topBtnSize;
    }

    /**
     * 获取根 FrameLayout 的实际宽度
     * 回退链：根视图实测宽 → 乐酷悬浮区域宽 → 窗口可见区域宽（WindowMetricsCompat，
     * 分屏/悬浮下不再用 DisplayMetrics——那是整块屏幕，会把竖屏分屏判成横屏）
     */
    public int getLayoutWidth() {
        int pw = rootLayout.getWidth();
        if (pw > 0) return pw;
        int floatW = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth();
        if (floatW > 0) return floatW;
        android.graphics.Rect frame =
                com.jingxin.jingxinmusic.util.WindowMetricsCompat.windowFrame(rootLayout);
        return frame.width() > 0 ? frame.width()
                : rootLayout.getResources().getDisplayMetrics().widthPixels;
    }

    /**
     * 获取根 FrameLayout 的实际可用高度
     * 回退链：根视图实测高 → 乐酷悬浮区域高 → 窗口可见区域高。
     * 注意不再用「DisplayMetrics − 状态栏 − 导航栏」手算：windowFrame 已按
     * WindowMetrics/可见区域天然扣栏，且旧实现的 Math.max(height, 整屏高)
     * 会把扣栏结果整个作废（高度恒为整屏，导致内容整体偏移、方向误判）
     */
    public int getAvailableScreenHeight() {
        int ph = rootLayout.getHeight();
        if (ph > 0) return ph;
        int floatH = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
        if (floatH > 0) return floatH;
        android.graphics.Rect frame =
                com.jingxin.jingxinmusic.util.WindowMetricsCompat.windowFrame(rootLayout);
        if (frame.height() > 0) return frame.height();
        return rootLayout.getResources().getDisplayMetrics().heightPixels;
    }
}