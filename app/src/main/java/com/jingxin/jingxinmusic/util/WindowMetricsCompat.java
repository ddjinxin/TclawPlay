package com.jingxin.jingxinmusic.util;

import android.app.Activity;
import android.content.Context;
import android.graphics.Rect;
import android.os.Build;
import android.view.View;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.util.DisplayMetrics;

/**
 * 窗口几何单一真源：任何地方取"本窗口实际可用区域"都必须经此。
 *
 * 背景：车机分屏 / 乐酷悬浮覆盖窗口下，getResources().getDisplayMetrics() 与
 * Configuration.orientation 报告的是整块屏幕（恒横屏），据此判方向会产生
 * "竖屏分屏里按横屏布局、内容缩在中间"的错版。取值优先级：
 * 1. 乐酷悬浮区域（覆盖窗口里 View 的 context 度量不可信）
 * 2. Activity 窗口 WindowMetrics（API 30+，天然就是本窗口而非整屏）
 * 3. DecorView 的 getWindowVisibleDisplayFrame（API 21-29 可用的窗口区域）
 * 4. DisplayMetrics 兜底（普通全屏手机窗口，此时三者等价）
 */
public final class WindowMetricsCompat {

    private WindowMetricsCompat() {}

    /** 窗口可见区域（不含状态栏/导航栏）。ctx 为 null 或全部途径失败时返回空 Rect。 */
    public static Rect windowFrame(Context ctx) {
        Rect r = new Rect();
        // 1. 乐酷悬浮：以下发区域为准
        int fw = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth();
        int fh = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
        if (fw > 0 && fh > 0) {
            r.set(0, 0, fw, fh);
            return r;
        }
        if (ctx instanceof Activity) {
            Activity act = (Activity) ctx;
            // 2. API 30+：窗口级度量
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                try {
                    WindowManager wm = act.getWindowManager();
                    if (wm != null) {
                        Rect b = wm.getCurrentWindowMetrics().getBounds();
                        WindowInsets wi = wm.getCurrentWindowMetrics().getWindowInsets();
                        int top = wi.getInsets(WindowInsets.Type.systemBars()).top;
                        int bot = wi.getInsets(WindowInsets.Type.systemBars()).bottom;
                        r.set(b.left, b.top + top, b.right, b.bottom - bot);
                        if (r.width() > 0 && r.height() > 0) return r;
                    }
                } catch (Exception ignored) {}
            }
            // 3. API 21-29：DecorView 可见区域
            try {
                View decor = act.getWindow().getDecorView();
                if (decor != null) {
                    decor.getWindowVisibleDisplayFrame(r);
                    if (r.width() > 0 && r.height() > 0) return r;
                }
            } catch (Exception ignored) {}
        }
        // 4. 兜底：全屏窗口下与窗口度量等价
        if (ctx != null) {
            DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
            r.set(0, 0, dm.widthPixels, dm.heightPixels);
        }
        return r;
    }

    /** View 锚点版：用视图的 context 取窗口区域 */
    public static Rect windowFrame(View anchor) {
        if (anchor == null) return new Rect();
        return windowFrame(anchor.getContext());
    }

    /** 当前窗口是否横屏（与播放页判定同源规则：宽 > 高 × 1.1） */
    public static boolean isLandscapeFrame(Context ctx) {
        Rect r = windowFrame(ctx);
        return r.width() > 0 && r.height() > 0 && r.width() > r.height() * 1.1f;
    }
}
