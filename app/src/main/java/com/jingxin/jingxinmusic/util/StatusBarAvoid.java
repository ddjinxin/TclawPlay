package com.jingxin.jingxinmusic.util;

import android.util.DisplayMetrics;
import android.view.Display;
import android.view.View;

import com.jingxin.jingxinmusic.floatwindow.LecoFloatManager;

/**
 * 系统栏避让（单一事实源，MainFragment / PlayerFragment 共用）
 *
 * 只补偿窗口"真实伸入系统栏区域"的重叠量，系统已垫下的设备测得 0，绝不双重避让：
 * - 悬浮窗覆盖窗口：用原始 insets（overlay insets 相对悬浮区域自身，相交才有值，天然即重叠量）
 * - 普通窗口：max(0, insets − 窗口该侧被垫下的距离)
 *   · Android 15+ 边到边（窗口从 0 铺满）→ 自动避让整条系统栏
 *   · 系统已把窗口垫在系统栏内 → 0
 *   · 半沉浸 ROM（窗口伸入一部分）→ 只补偿实际重叠的那段
 * 顶部只处理状态栏；底部处理导航栏 / 底置状态栏（车机、横屏平板可能把状态栏放底部）。
 */
public final class StatusBarAvoid {

    private StatusBarAvoid() {}

    /**
     * @param rootView 根布局（getLocationOnScreen 量窗口实际被垫下多少）
     * @param rawTopInset insets 回调给出的顶部原始值
     * @return 应额外下移的像素值
     */
    public static int effectiveTopInset(View rootView, int rawTopInset) {
        if (rawTopInset == 0) return 0;
        if (LecoFloatManager.getInstance().isFloating()) return rawTopInset;
        int rootTopOnScreen = 0;
        if (rootView != null && rootView.isAttachedToWindow()) {
            int[] loc = new int[2];
            rootView.getLocationOnScreen(loc);
            rootTopOnScreen = Math.max(0, loc[1]);
        }
        return Math.max(0, rawTopInset - rootTopOnScreen);
    }

    /**
     * @param rootView 根布局（量窗口底边距屏幕底有多少，即系统已垫下的量）
     * @param rawBottomInset insets 回调给出的底部原始值（导航栏/底置状态栏）
     * @return 应额外上移的像素值
     */
    public static int effectiveBottomInset(View rootView, int rawBottomInset) {
        if (rawBottomInset == 0) return 0;
        if (LecoFloatManager.getInstance().isFloating()) return rawBottomInset;
        if (rootView == null || !rootView.isAttachedToWindow()) return rawBottomInset;
        int screenHeight = realScreenHeight(rootView);
        if (screenHeight <= 0) return rawBottomInset;
        int[] loc = new int[2];
        rootView.getLocationOnScreen(loc);
        int gapBelow = Math.max(0, screenHeight - (loc[1] + rootView.getHeight()));
        return Math.max(0, rawBottomInset - gapBelow);
    }

    /** 屏幕真实高度（含系统栏；浮窗/分屏时仍取所在显示器的物理尺寸） */
    private static int realScreenHeight(View v) {
        try {
            Display display = v.getDisplay();
            if (display == null) return 0;
            DisplayMetrics dm = new DisplayMetrics();
            display.getRealMetrics(dm);
            return dm.heightPixels;
        } catch (Exception e) {
            return 0;
        }
    }
}
