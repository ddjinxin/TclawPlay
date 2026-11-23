package com.jingxin.jingxinmusic.util;

import android.os.Build;

/**
 * 文字辉光半径封顶：API 23 的 hwui 用 RenderScript 实现硬件加速文字阴影（setShadowLayer），
 * 半径硬上限 25px，超限 Allocation 创建失败并 native 崩溃（SIGSEGV RenderThread）。
 * API ≤23 统一夹到 25；24+（hwui 已换实现）不受影响。
 */
public final class GlowCap {

    private static final boolean LIMITED = Build.VERSION.SDK_INT <= 23;

    public static float cap(float radius) {
        return LIMITED && radius > 25f ? 25f : radius;
    }

    private GlowCap() {}
}
