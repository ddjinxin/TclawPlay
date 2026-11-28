package com.jingxin.jingxinmusic.util;

import android.content.Context;

import com.jingxin.jingxinmusic.fragment.SettingsFragment;

/**
 * 歌词配色单一真值（播放页 LyricView 与独立悬浮窗卡拉OK共用）
 *
 * 高亮色分流与播放页一致：
 *   跟随封面开关开 + 已取到封面副色 → 封面派生高亮色（CoverColorExtractor）
 *   否则 → 主题设置里的自定义歌词高亮色（theme/day_lyric_color、night_lyric_color）
 */
public final class LyricColors {

    private LyricColors() {}

    /** 常规歌词色（非当前行） */
    public static int normal(boolean night) {
        return night ? ThemeColors.nightLyricNormal() : ThemeColors.dayLyricNormal();
    }

    /** 当前行未唱字：白天取深色保证任何背景可见（同播放页 LyricView 规则） */
    public static int currentUnplayed(boolean night) {
        return night ? ThemeColors.nightLyricNormal() : ThemeColors.DAY_LYRIC_CURRENT_UNPLAYED;
    }

    /**
     * 歌词高亮色（已唱字/当前句）
     * @param coverBottom 封面抽取的底部副色，未取到传 0
     */
    public static int highlight(Context ctx, boolean night, int coverBottom) {
        if (coverBottom != 0 && SettingsFragment.isLyricFollowCover(ctx)) {
            return CoverColorExtractor.getLyricHighlightColor(coverBottom, false);
        }
        return ctx.getSharedPreferences("theme", Context.MODE_PRIVATE)
                .getInt(night ? "night_lyric_color" : "day_lyric_color",
                        night ? 0xFFFFEB3B : 0xFFE53935);
    }
}
