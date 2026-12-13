package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.text.Layout;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.StaticLayout;
import android.text.TextPaint;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.view.View;

import com.jingxin.jingxinmusic.util.ColorUtil;
import com.jingxin.jingxinmusic.util.KrcParser;
import com.jingxin.jingxinmusic.util.ThemeColors;

import java.util.ArrayList;
import java.util.List;

/**
 * 歌词显示视图
 * 支持逐字颜色填充效果（毫秒级精度）
 * 支持自动折行（长歌词不再被截断）
 * 支持多种歌词显示模式
 */
public class LyricView extends View {
    
    
    // 歌词显示模式
    public enum DisplayMode {
        DOUBLE_LINE,    // 三行模式（上一行 + 当前行 + 下一行）
        MULTI_LINE,     // 五行模式（上二行 + 当前行 + 下二行）
        FULL,           // 多行模式（全部歌词滚动，隐藏封面）
        KARAOKE         // 卡拉OK模式（当前行 + 下一行，两行）
    }
    
    private DisplayMode currentMode = DisplayMode.DOUBLE_LINE;
    private boolean hideEmptyHint = false; // 电台模式：空歌词时不画"暂无歌词"提示
    private boolean isWideScreen = false;

    // 模式切换回调
    public interface OnModeChangeListener {
        void onModeChanged(DisplayMode newMode);
    }
    private OnModeChangeListener modeChangeListener;
    
    // 主题模式
    public enum ThemeMode {
        NIGHT,  // 夜间模式（黑色背景）
        DAY     // 白天模式（白色背景）
    }
    
    private ThemeMode currentTheme = ThemeMode.NIGHT;
    
    // 当前行未播放字颜色：白天模式下用比灰色更深的颜色，避免在深色背景上看不见
    private static final int TEXT_COLOR_UNPLAYED_CURRENT_DAY = ThemeColors.DAY_LYRIC_CURRENT_UNPLAYED;
    
    // 当前使用的颜色（根据主题切换）
    private int textColorNormal = ThemeColors.nightLyricNormal();
    private int textColorPlayed = 0xFFFFEB3B;
    private int textColorCurrent = 0xFFFFEB3B;
    
    // 字体大小配置（动态计算）
    private float textSizeNormal = 36f;
    private float textSizeCurrent = 48f;
    private float textSizeKaraoke = 60f;
    private float maxTextSizeForHeight = Float.MAX_VALUE;  // 高度约束上限（横屏低高度时由 Scene 设置）
    /** 页面告知的方向（true=横屏）；未告知时回退到自身宽高比判断 */
    private boolean landscapeKnown = false;
    private boolean landscapeFlag = false;
    private float maxLyricAreaHeight = Float.MAX_VALUE;   // 歌词区域可用像素高度（横屏低高度时由 Scene 设置）
    private boolean sceneSizingActive = false;            // Scene 直接控制字号时为 true，跳过内部计算
    private int horizontalMarginPx = 0;                    // 左右 margin 之和（像素），竖屏字号基数需加回与歌名对齐

    /** 渲染区域方向判断（与 PlayerFragment.detectAndApplyLandscapeMode 同源）：
     *  悬浮模式下优先用乐酷悬浮区域尺寸；否则用本视图实际渲染区域；
     *  判定规则统一：宽 > 高 × 1.1 为横屏。
     *  注意不能用系统 Configuration：乐酷悬浮是覆盖窗口，系统方向恒为整屏方向，与悬浮区域方向无关 */
    private boolean isPortraitScreen() {
        int w = viewWidth;
        int h = viewHeight;
        // 悬浮模式：优先取乐酷下发的悬浮区域尺寸
        int floatW = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth();
        int floatH = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
        if (floatW > 0 && floatH > 0) {
            w = floatW;
            h = floatH;
        }
        if (w > 0 && h > 0) {
            return w <= h * 1.1f;
        }
        // 兜底：WindowMetricsCompat 窗口可见区域（悬浮/detached 实例走乐酷悬浮区域，
        // 普通窗口走本窗口度量）。不能用系统 Configuration：分屏/悬浮覆盖窗口下
        // 报告的是整屏方向，竖屏分屏会被误判为横屏
        android.graphics.Rect frame =
                com.jingxin.jingxinmusic.util.WindowMetricsCompat.windowFrame(this);
        if (frame.width() > 0 && frame.height() > 0) {
            return frame.width() <= frame.height() * 1.1f;
        }
        return true;
    }

    /** 竖屏字号基数：viewWidth 加回水平 margin，与歌名（全屏宽）同基数；横屏仍用 viewWidth */
    private float baseWidthForSize() {
        return isPortraitScreen() ? (viewWidth + horizontalMarginPx) : viewWidth;
    }

    /** 获取当前行歌词字体大小（像素），供外部动态调整歌名字号 */
    public float getTextSizeCurrent() { return textSizeCurrent; }
    /** 设置高度约束上限（仅横屏低高度时使用，竖屏不调用此方法） */
    public void setMaxTextSizeForHeight(float maxPx) { this.maxTextSizeForHeight = maxPx; }
    /** 设置歌词区域可用像素高度，字号和行距将按此约束，确保双行歌词+行距不超出 */
    public void setMaxLyricAreaHeight(float px) { this.maxLyricAreaHeight = px; }
    /** Scene 直接设定字号和行距，跳过内部基于 viewWidth 的计算 */
    public void setSceneTextSizes(float currentSize, float normalSize, float spacing) {
        this.sceneSizingActive = true;
        this.textSizeCurrent = currentSize;
        this.textSizeNormal = normalSize;
        this.textSizeKaraoke = currentSize * 1.25f;
        this.lineSpacing = spacing;
        paintHint.setTextSize(textSizeCurrent);
        invalidate();
    }
    /** 清除 Scene 字号控制，恢复内部计算 */
    public void clearSceneTextSizes() {
        this.sceneSizingActive = false;
        updateTextSize();
        invalidate();
    }

    /**
     * 外部主动触发字号重算并重绘。
     * 用于布局变化后 coverScene.layout() 已设置新 LayoutParams、
     * 但 onSizeChanged 和 invalidate 时序不确定时做兜底刷新。
     */
    public void refreshTextSize() {
        if (viewWidth <= 0) return;
        updateTextSize();
        invalidate();
    }
    private float lineSpacing = 60f;     // 歌词行之间的间距（不同时间戳的行之间）
    
    // 字体大小计算比例
    private static final float TEXT_SIZE_NORMAL_RATIO = 0.036f;
    private static final float TEXT_SIZE_CURRENT_RATIO = 0.048f;
    private static final float TEXT_SIZE_KARAOKE_RATIO = 0.06f;

    // ===== 用户字号档位（设置页「歌词大小」：横竖屏各自一个，5% 步进，±50% 封顶） =====
    public static final String PREF_LYRIC_SCALE_LANDSCAPE = "lyric_scale_landscape";
    public static final String PREF_LYRIC_SCALE_PORTRAIT = "lyric_scale_portrait";

    /** 读取字号档位百分比（-50..50）：按方向取对应键，悬浮窗按悬浮区方向判 */
    public static int getLyricScalePercent(Context ctx, boolean landscape) {
        return ctx.getSharedPreferences("theme", Context.MODE_PRIVATE)
                .getInt(landscape ? PREF_LYRIC_SCALE_LANDSCAPE : PREF_LYRIC_SCALE_PORTRAIT, 0);
    }

    /** 当前方向字号系数（1.0 = 未调整）：优先用页面告知的方向，未告知时才按自身宽高比猜 */
    private float sizeScale() {
        boolean landscape = landscapeKnown ? landscapeFlag : !isPortraitScreen();
        return 1f + getLyricScalePercent(getContext(), landscape) / 100f;
    }

    /** 页面告知当前方向（歌词区是扁宽条，自身宽高比不可靠，必须由页面给） */
    public void setLandscapeMode(boolean landscape) {
        this.landscapeFlag = landscape;
        this.landscapeKnown = true;
    }
    
    
    // 文本折行相关
    private int textAreaWidth;               // 文本可用宽度
    private static final int TEXT_PADDING_DP = 4; // 文本两侧内边距(dp)
    private int textPadding;                 // 像素内边距
    private static final float WRAP_SPACING_ADD_RATIO = 0.3f; // 折行时行间距 = textSize * 此比例
    
    // 歌词数据
    private KrcParser.LyricData lyricData;
    private List<KrcParser.LyricLine> lines = new ArrayList<>();
    private int currentLineIndex = -1;
    private long currentPosition = 0;
    
    // 画笔（仅用于"暂无歌词"等提示文字）
    private Paint paintHint;
    
    private int viewWidth;
    private int viewHeight;
    
    // ===== 构造函数 =====
    
    public LyricView(Context context) {
        super(context);
        init();
    }
    
    public LyricView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }
    
    public LyricView(Context context, AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        init();
    }
    
    private void init() {
        paintHint = new Paint();
        paintHint.setColor(textColorNormal);
        paintHint.setTextSize(textSizeCurrent);
        paintHint.setAntiAlias(true);
        paintHint.setTextAlign(Paint.Align.CENTER);
    }
    
    // ===== 公共方法 =====
    
    public void setLyricData(KrcParser.LyricData data) {
        this.lyricData = data;
        if (data != null && data.lines != null) {
            this.lines = data.lines;
        } else {
            this.lines.clear();
        }
        currentLineIndex = -1;
        invalidate();
    }
    
    public void clearLyric() {
        lyricData = null;
        lines.clear();
        currentLineIndex = -1;
        currentPosition = 0;
        invalidate();
    }

    /** 电台模式开关：直播流本就无歌词，开启后空歌词时不再画"暂无歌词"提示（纯空白） */
    public void setHideEmptyHint(boolean hide) {
        if (hideEmptyHint == hide) return;
        hideEmptyHint = hide;
        invalidate();
    }
    
    public void setOnModeChangeListener(OnModeChangeListener listener) {
        this.modeChangeListener = listener;
    }

    public void setWideScreen(boolean wideScreen) {
        this.isWideScreen = wideScreen;
    }
    
    /**
     * 获取当前歌词显示模式
     */
    public DisplayMode getDisplayMode() {
        return currentMode;
    }

    /**
     * 直接设置歌词显示模式（用于沉浸模式下跳过全屏歌词）
     */
    public void setDisplayMode(DisplayMode mode) {
        this.currentMode = mode;
        invalidate();
        if (modeChangeListener != null) {
            modeChangeListener.onModeChanged(mode);
        }
    }

    /**
     * 切换歌词显示模式
     * 三行 -> 五行 -> 多行 -> 三行
     */
    public DisplayMode toggleMode() {
        switch (currentMode) {
            case DOUBLE_LINE: currentMode = DisplayMode.MULTI_LINE; break;
            case MULTI_LINE: currentMode = DisplayMode.FULL; break;
            case FULL: currentMode = DisplayMode.DOUBLE_LINE; break;
            case KARAOKE: currentMode = DisplayMode.DOUBLE_LINE; break;
            default: currentMode = DisplayMode.DOUBLE_LINE;
        }
        invalidate();
        if (modeChangeListener != null) {
            modeChangeListener.onModeChanged(currentMode);
        }
        return currentMode;
    }
    
    public void setThemeMode(ThemeMode theme) {
        this.currentTheme = theme;
        
        // 读取自定义歌词高亮颜色，fallback 到默认值
        SharedPreferences prefs = getContext().getSharedPreferences("theme", Context.MODE_PRIVATE);
        int customDayColor = prefs.getInt("day_lyric_color", 0xFFE53935);
        int customNightColor = prefs.getInt("night_lyric_color", 0xFFFFEB3B);
        
        if (theme == ThemeMode.NIGHT) {
            textColorNormal = ThemeColors.nightLyricNormal();
            textColorPlayed = customNightColor;
            textColorCurrent = customNightColor;
        } else {
            textColorNormal = ThemeColors.dayLyricNormal();
            textColorPlayed = customDayColor;
            textColorCurrent = customDayColor;
        }
        
        paintHint.setColor(textColorNormal);
        invalidate();
    }

    /** 双色光晕皮肤专用：按封面色相动态设置歌词高亮色（覆盖 setThemeMode 的自定义色） */
    public void setHighlightColor(int color) {
        textColorPlayed = color;
        textColorCurrent = color;
        invalidate();
    }

    /** 双色光晕皮肤专用：恢复为 setThemeMode 的自定义高亮色（切回默认皮肤时调用） */
    public void restoreHighlightColor() {
        setThemeMode(currentTheme);
    }

    /** 当前生效的高亮歌词色（跨组件共享真值：歌词效果页等取此色保持一致） */
    public int getCurrentHighlightColor() {
        return textColorCurrent;
    }
    
    public void updatePosition(long positionMs) {
        this.currentPosition = positionMs;
        findCurrentLine();
        invalidate();
    }
    
    // ===== 颜色工具方法 =====
    
    private int getFadedTextColor() {
        if (currentTheme == ThemeMode.NIGHT) {
            return ThemeColors.nightLyricFaded();
        } else {
            return ThemeColors.dayLyricFaded();
        }
    }
    
    // ===== 查找当前行 =====
    
    private void findCurrentLine() {
        if (lines.isEmpty()) return;
        
        for (int i = 0; i < lines.size(); i++) {
            KrcParser.LyricLine line = lines.get(i);
            KrcParser.LyricLine nextLine = (i + 1 < lines.size()) ? lines.get(i + 1) : null;
            
            if (currentPosition >= line.startTime && (nextLine == null || currentPosition < nextLine.startTime)) {
                if (currentLineIndex != i) {
                    currentLineIndex = i;
                }
                break;
            }
        }
    }
    
    // ===== 尺寸变化 =====
    
    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        viewWidth = w;
        viewHeight = h;
        // 记录左右水平 margin 之和，供竖屏字号基数对齐歌名（全屏宽）使用
        android.view.ViewGroup.MarginLayoutParams mp =
                (android.view.ViewGroup.MarginLayoutParams) getLayoutParams();
        horizontalMarginPx = (mp != null) ? mp.leftMargin + mp.rightMargin : 0;
        textPadding = (int) (TEXT_PADDING_DP * getResources().getDisplayMetrics().density);
        textAreaWidth = viewWidth - 2 * textPadding;
        if (textAreaWidth < 100) textAreaWidth = viewWidth; // 安全下限
        updateTextSize();
        // 字号已重算但 updateTextSize 内部不触发重绘，必须显式 invalidate
        // 否则新字号要等下一次 updatePosition()（每秒一次）才刷新到屏幕
        invalidate();
    }
    
    private void updateTextSize() {
        if (viewWidth <= 0) return;
        // Scene 直接控制字号时，跳过内部计算
        if (sceneSizingActive) return;
        
        float baseWidth = baseWidthForSize();
        boolean portrait = isPortraitScreen();
        float currentRatio = portrait ? 0.06f : TEXT_SIZE_CURRENT_RATIO;
        float normalRatio = portrait ? 0.045f : TEXT_SIZE_NORMAL_RATIO;
        // 用户字号档位：在基准比例上整体乘系数（高度约束压缩以放大后字号为基准）
        float scale = sizeScale();
        textSizeNormal = baseWidth * normalRatio * scale;
        textSizeCurrent = baseWidth * currentRatio * scale;
        textSizeKaraoke = baseWidth * TEXT_SIZE_KARAOKE_RATIO * scale;
        
        // 高度约束：横屏低高度时由 Scene 设置上限，竖屏不设（MAX_VALUE）
        if (maxTextSizeForHeight < Float.MAX_VALUE) {
            textSizeCurrent = Math.min(textSizeCurrent, maxTextSizeForHeight * scale);
            textSizeNormal = Math.min(textSizeNormal, maxTextSizeForHeight * (normalRatio / currentRatio) * scale);
            textSizeKaraoke = Math.min(textSizeKaraoke, maxTextSizeForHeight * 1.25f * scale);
        }
        
        // 歌词行间距：不同时间戳行之间的间隔
        // 默认行距 = 字号的 1.0 倍；有区域高度约束时，按可用高度缩放
        if (maxLyricAreaHeight < Float.MAX_VALUE) {
            // 双行歌词 + 行距 ≤ maxLyricAreaHeight
            // 即 textSizeCurrent + textSizeNormal + lineSpacing ≤ maxLyricAreaHeight
            // lineSpacing 默认 = textSizeNormal，所以先按默认算总高，超了就压缩行距
            float totalDefault = textSizeCurrent + textSizeNormal + textSizeNormal;
            if (totalDefault > maxLyricAreaHeight) {
                // 优先压缩行距，最低保留字号 0.3 倍
                lineSpacing = Math.max(textSizeNormal * 0.3f, maxLyricAreaHeight - textSizeCurrent - textSizeNormal);
            } else {
                lineSpacing = textSizeNormal * 1.0f;
            }
        } else {
            lineSpacing = textSizeNormal * 1.0f;
        }
        
        paintHint.setTextSize(textSizeCurrent);
    }

    // ===== StaticLayout 构建 =====
    
    /**
     * 获取歌词文本折行后的实际高度
     */
    private float getWrappedHeight(String text, float textSize) {
        if (text == null || text.isEmpty() || textAreaWidth <= 0) {
            return textSize * 1.3f;
        }
        TextPaint p = new TextPaint();
        p.setTextSize(textSize);
        p.setAntiAlias(true);
        float spacingAdd = textSize * WRAP_SPACING_ADD_RATIO;
        StaticLayout layout = new StaticLayout(text, p, textAreaWidth,
                Layout.Alignment.ALIGN_CENTER, 1.0f, spacingAdd, false);
        return layout.getHeight();
    }
    
    /**
     * 构建当前行的 StaticLayout（带逐字颜色渐变）
     * @param unplayedColor 未播放文字的颜色
     * 注意：白天模式下当前行未播放字应该比普通行更深，避免在深色背景上不可见
     */
    private StaticLayout buildCurrentLineLayout(KrcParser.LyricLine line, float textSize, int unplayedColor) {
        TextPaint paint = new TextPaint();
        paint.setTextSize(textSize);
        paint.setAntiAlias(true);
        paint.setFakeBoldText(true);
        
        String text = (line.text != null) ? line.text : "";
        if (text.isEmpty()) text = " ";
        
        float spacingAdd = textSize * WRAP_SPACING_ADD_RATIO;
        
        // 白天模式下，当前行未播放字用更深的颜色，确保在任何背景上可见
        int effectiveUnplayedColor = unplayedColor;
        if (currentTheme == ThemeMode.DAY && unplayedColor == ThemeColors.dayLyricNormal()) {
            effectiveUnplayedColor = TEXT_COLOR_UNPLAYED_CURRENT_DAY;
        }
        
        if (line.words != null && !line.words.isEmpty()) {
            SpannableStringBuilder ssb = new SpannableStringBuilder(text);
            int start = 0;
            for (KrcParser.LyricWord word : line.words) {
                int end = start + word.text.length();
                if (end > text.length()) end = text.length();
                if (start >= text.length()) break;
                
                int color;
                boolean wordPlayed = (currentPosition >= word.startTime + word.duration);
                boolean wordPlaying = (currentPosition >= word.startTime && currentPosition < word.startTime + word.duration);
                if (wordPlayed) {
                    color = textColorPlayed;
                } else if (wordPlaying) {
                    float progress = (currentPosition - word.startTime) / (float) word.duration;
                    color = com.jingxin.jingxinmusic.util.ColorUtil.blendColor(textColorPlayed, effectiveUnplayedColor, progress);
                } else {
                    color = effectiveUnplayedColor;
                }
                ssb.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                start = end;
            }
            return new StaticLayout(ssb, paint, textAreaWidth,
                    Layout.Alignment.ALIGN_CENTER, 1.0f, spacingAdd, false);
        }
        
        // 无逐字数据，整行使用当前行颜色
        paint.setColor(textColorCurrent);
        return new StaticLayout(text, paint, textAreaWidth,
                Layout.Alignment.ALIGN_CENTER, 1.0f, spacingAdd, false);
    }
    
    /**
     * 构建非当前行的 StaticLayout（单色）
     */
    private StaticLayout buildSimpleLayout(KrcParser.LyricLine line, float textSize, int color) {
        TextPaint paint = new TextPaint();
        paint.setTextSize(textSize);
        paint.setColor(color);
        paint.setAntiAlias(true);
        paint.setFakeBoldText(true);
        
        String text = (line.text != null) ? line.text : "";
        if (text.isEmpty()) text = " ";
        
        float spacingAdd = textSize * WRAP_SPACING_ADD_RATIO;
        return new StaticLayout(text, paint, textAreaWidth,
                Layout.Alignment.ALIGN_CENTER, 1.0f, spacingAdd, false);
    }
    
    /**
     * 在指定 Y 位置绘制 StaticLayout
     */
    private void drawLayoutAt(Canvas canvas, StaticLayout layout, float y) {
        canvas.save();
        canvas.translate(textPadding, y);
        layout.draw(canvas);
        canvas.restore();
    }
    
    // ===== 绘制入口 =====
    
    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        
        if (lines.isEmpty()) {
            if (!hideEmptyHint) {
                paintHint.setTextSize(textSizeCurrent);
                canvas.drawText("暂无歌词", viewWidth / 2f, viewHeight / 2f, paintHint);
            }
            return;
        }
        
        switch (currentMode) {
            case KARAOKE:
                drawKaraokeMode(canvas);
                break;
            case MULTI_LINE:
                drawMultiLineMode(canvas);
                break;
            case FULL:
                drawFullMode(canvas);
                break;
            case DOUBLE_LINE:
                drawDoubleLineMode(canvas);
                break;
        }
    }
    
    // ===== 双行/三行模式（根据 showPrevLine 决定是否显示上一行）=====
    
    private boolean showPrevLine = true;

    public void setShowPrevLine(boolean show) {
        this.showPrevLine = show;
        invalidate();
    }

    public boolean isShowPrevLine() {
        return showPrevLine;
    }

    /** 下一行（当前行下方）是否显示：关掉即只显示当前行 */
    private boolean showNextLine = true;

    public void setShowNextLine(boolean show) {
        this.showNextLine = show;
        invalidate();
    }

    public boolean isShowNextLine() {
        return showNextLine;
    }

    private void drawDoubleLineMode(Canvas canvas) {
        
        if (currentLineIndex < 0 || currentLineIndex >= lines.size()) {
            // 还没有当前行，显示前两行
            if (!lines.isEmpty()) {
                float firstH = getWrappedHeight(lines.get(0).text, textSizeCurrent);
                StaticLayout firstLayout = buildCurrentLineLayout(lines.get(0), textSizeCurrent, textColorNormal);
                
                float secondH = 0;
                StaticLayout secondLayout = null;
                if (showNextLine && lines.size() > 1) {
                    secondLayout = buildSimpleLayout(
                            lines.get(1), textSizeNormal, ColorUtil.adjustAlpha(getFadedTextColor(), 0.6f));
                    secondH = getWrappedHeight(lines.get(1).text, textSizeNormal);
                }
                
                float totalH = firstH + (secondH > 0 ? lineSpacing + secondH : 0);
                float startY = (viewHeight - totalH) / 2f;
                drawLayoutAt(canvas, firstLayout, startY);
                if (secondLayout != null) {
                    drawLayoutAt(canvas, secondLayout, startY + firstH + lineSpacing);
                }
            }
            return;
        }
        
        // 当前行高度
        float currentH = getWrappedHeight(lines.get(currentLineIndex).text, textSizeCurrent);
        
        // 计算所有可见行的总高度，确定当前行起始Y
        float totalContentH;
        float prevH = 0;
        float nextH = 0;
        
        if (showPrevLine && currentLineIndex > 0) {
            prevH = getWrappedHeight(lines.get(currentLineIndex - 1).text, textSizeNormal);
        }
        if (showNextLine && currentLineIndex + 1 < lines.size()) {
            nextH = getWrappedHeight(lines.get(currentLineIndex + 1).text, textSizeNormal);
        }
        
        // 总内容高度
        if (prevH > 0) {
            totalContentH = prevH + lineSpacing + currentH;
        } else {
            totalContentH = currentH;
        }
        if (nextH > 0) {
            totalContentH += lineSpacing + nextH;
        }
        
        // showPrevLine=false 时真正垂直居中，否则用原来的 0.45 偏上位置
        float contentStartY;
        if (!showPrevLine) {
            // 真正垂直居中：上下留白相等
            contentStartY = (viewHeight - totalContentH) / 2f;
        } else {
            // 原始偏上布局：当前行中心在 45% 处
            float centerY = viewHeight * 0.45f;
            float currentTop = centerY - currentH / 2;
            contentStartY = prevH > 0 ? currentTop - lineSpacing - prevH : currentTop;
        }
        
        // 上一行（仅 showPrevLine=true 时显示）
        if (showPrevLine && currentLineIndex > 0) {
            KrcParser.LyricLine prevLine = lines.get(currentLineIndex - 1);
            StaticLayout prevLayout = buildSimpleLayout(prevLine, textSizeNormal, ColorUtil.adjustAlpha(getFadedTextColor(), 0.6f));
            drawLayoutAt(canvas, prevLayout, contentStartY);
        }
        
        // 当前行的Y
        float currentTop;
        if (showPrevLine && prevH > 0) {
            currentTop = contentStartY + prevH + lineSpacing;
        } else {
            currentTop = contentStartY;
        }
        float currentBottom = currentTop + currentH;
        
        // 当前行（逐字颜色）
        StaticLayout currentLayout = buildCurrentLineLayout(lines.get(currentLineIndex), textSizeCurrent, textColorNormal);
        drawLayoutAt(canvas, currentLayout, currentTop);
        
        // 下一行
        if (showNextLine && currentLineIndex + 1 < lines.size()) {
            KrcParser.LyricLine nextLine = lines.get(currentLineIndex + 1);
            float nextTop = currentBottom + lineSpacing;
            StaticLayout nextLayout = buildSimpleLayout(nextLine, textSizeNormal, ColorUtil.adjustAlpha(getFadedTextColor(), 0.6f));
            drawLayoutAt(canvas, nextLayout, nextTop);
        }
    }
    
    // ===== 五行模式（上2行 + 当前行 + 下2行）=====
    
    private void drawMultiLineMode(Canvas canvas) {
        if (lines.isEmpty()) return;
        
        // 当前行未确定时，降级为显示前几行歌词，第一行作为当前行高亮
        if (currentLineIndex < 0 || currentLineIndex >= lines.size()) {
            float centerY = viewHeight / 2f;
            // 第一行用当前行样式（黄色高亮）
            float firstH = getWrappedHeight(lines.get(0).text, textSizeCurrent);
            StaticLayout firstLayout = buildCurrentLineLayout(lines.get(0), textSizeCurrent, textColorNormal);
            float y = centerY - firstH / 2;
            drawLayoutAt(canvas, firstLayout, y);
            y += firstH + lineSpacing;
            // 后续行用普通样式
            for (int i = 1; i < Math.min(5, lines.size()); i++) {
                float h = getWrappedHeight(lines.get(i).text, textSizeNormal);
                float alpha = 1.0f - i * 0.2f;
                StaticLayout layout = buildSimpleLayout(lines.get(i), textSizeNormal,
                        ColorUtil.adjustAlpha(getFadedTextColor(), alpha));
                drawLayoutAt(canvas, layout, y);
                y += h + lineSpacing;
            }
            return;
        }
        
        float currentH = getWrappedHeight(lines.get(currentLineIndex).text, textSizeCurrent);
        float centerY = viewHeight / 2f;
        float currentTop = centerY - currentH / 2;
        float currentBottom = centerY + currentH / 2;
        
        // 上2行（从紧贴当前行上方往上排列）
        float y = currentTop - lineSpacing;
        for (int offset = -1; offset >= -2; offset--) {
            int idx = currentLineIndex + offset;
            if (idx < 0) break;
            KrcParser.LyricLine line = lines.get(idx);
            float h = getWrappedHeight(line.text, textSizeNormal);
            y -= h; // y 指向该行顶部
            float alpha = 1.0f - Math.abs(offset) * 0.2f; // 0.8, 0.6
            StaticLayout layout = buildSimpleLayout(line, textSizeNormal, ColorUtil.adjustAlpha(getFadedTextColor(), alpha));
            drawLayoutAt(canvas, layout, y);
            y -= lineSpacing;
        }
        
        // 当前行（逐字颜色）
        StaticLayout currentLayout = buildCurrentLineLayout(lines.get(currentLineIndex), textSizeCurrent, textColorNormal);
        drawLayoutAt(canvas, currentLayout, currentTop);
        
        // 下2行
        y = currentBottom + lineSpacing;
        for (int offset = 1; offset <= 2; offset++) {
            int idx = currentLineIndex + offset;
            if (idx >= lines.size()) break;
            KrcParser.LyricLine line = lines.get(idx);
            float alpha = 1.0f - Math.abs(offset) * 0.2f; // 0.8, 0.6
            StaticLayout layout = buildSimpleLayout(line, textSizeNormal, ColorUtil.adjustAlpha(getFadedTextColor(), alpha));
            drawLayoutAt(canvas, layout, y);
            y += getWrappedHeight(line.text, textSizeNormal) + lineSpacing;
        }
    }
    
    // ===== 多行全屏模式（全部歌词滚动）=====
    
    private void drawFullMode(Canvas canvas) {
        if (lines.isEmpty()) return;
        
        // 竖屏全屏：当前行 6%、其他行 5%（基数含 margin，与歌名对齐）；横屏全屏与非全屏一致
        boolean portrait = isPortraitScreen();
        float sizeBase = baseWidthForSize();
        float scale = sizeScale();
        float currentSize = portrait ? sizeBase * 0.06f * scale : textSizeCurrent;
        float otherSize = portrait ? sizeBase * 0.05f * scale : textSizeNormal;
        
        // 当前行未确定时，降级为从顶部开始显示歌词，第一行作为当前行高亮
        if (currentLineIndex < 0) {
            float y = viewHeight * 0.3f;
            for (int i = 0; i < lines.size(); i++) {
                float h = getWrappedHeight(lines.get(i).text, i == 0 ? currentSize : otherSize);
                if (y + h > -50 && y < viewHeight + 50) {
                    if (i == 0) {
                        // 第一行用当前行样式（黄色高亮）
                        StaticLayout layout = buildCurrentLineLayout(lines.get(i), currentSize, textColorNormal);
                        drawLayoutAt(canvas, layout, y);
                    } else {
                        float alpha = Math.max(0.15f, 1.0f - i * 0.1f);
                        StaticLayout layout = buildSimpleLayout(lines.get(i), otherSize,
                                ColorUtil.adjustAlpha(getFadedTextColor(), alpha));
                        drawLayoutAt(canvas, layout, y);
                    }
                }
                y += h + lineSpacing;
                if (y > viewHeight + 200) break;
            }
            return;
        }
        
        // 计算当前行之前所有行的累积高度（按其他行字号）
        float contentBeforeCurrent = 0;
        for (int i = 0; i < currentLineIndex; i++) {
            contentBeforeCurrent += getWrappedHeight(lines.get(i).text, otherSize) + lineSpacing;
        }
        
        float currentH = getWrappedHeight(lines.get(currentLineIndex).text, currentSize);
        float currentCenter = contentBeforeCurrent + currentH / 2;
        
        // 偏移量：让当前行居中于视图
        float offsetY = viewHeight / 2f - currentCenter;
        
        // 绘制可见行
        float y = offsetY;
        for (int i = 0; i < lines.size(); i++) {
            boolean isCurrent = (i == currentLineIndex);
            float size = isCurrent ? currentSize : otherSize;
            float h = getWrappedHeight(lines.get(i).text, size);
            
            // 只绘制在视图范围内（含少量余量）的行
            if (y + h > -50 && y < viewHeight + 50) {
                if (isCurrent) {
                    StaticLayout layout = buildCurrentLineLayout(lines.get(i), currentSize, textColorNormal);
                    drawLayoutAt(canvas, layout, y);
                } else {
                    int dist = Math.abs(i - currentLineIndex);
                    float alpha = Math.max(0.15f, 1.0f - dist * 0.18f);
                    int color = ColorUtil.adjustAlpha(getFadedTextColor(), alpha);
                    StaticLayout layout = buildSimpleLayout(lines.get(i), otherSize, color);
                    drawLayoutAt(canvas, layout, y);
                }
            }
            
            y += h + lineSpacing;
            
            // 已经完全超出视图底部，提前退出
            if (y > viewHeight + 200) break;
        }
    }
    
    // ===== 卡拉OK模式（当前行 + 下一行）=====
    
    private void drawKaraokeMode(Canvas canvas) {
        float centerY = viewHeight * 0.45f;
        
        if (currentLineIndex < 0 || currentLineIndex >= lines.size()) {
            if (!lines.isEmpty()) {
                float firstH = getWrappedHeight(lines.get(0).text, textSizeKaraoke);
                StaticLayout firstLayout = buildCurrentLineLayout(lines.get(0), textSizeKaraoke, ColorUtil.adjustAlpha(getFadedTextColor(), 0.6f));
                drawLayoutAt(canvas, firstLayout, centerY - firstH / 2);
            }
            return;
        }
        
        // 当前行（大字，逐字颜色，未播放字为淡色）
        KrcParser.LyricLine currentLine = lines.get(currentLineIndex);
        float currentH = getWrappedHeight(currentLine.text, textSizeKaraoke);
        float currentTop = centerY - currentH / 2;
        float currentBottom = centerY + currentH / 2;
        
        StaticLayout currentLayout = buildCurrentLineLayout(currentLine, textSizeKaraoke, ColorUtil.adjustAlpha(getFadedTextColor(), 0.6f));
        drawLayoutAt(canvas, currentLayout, currentTop);
        
        // 下一行（半透明预览）
        if (currentLineIndex + 1 < lines.size()) {
            KrcParser.LyricLine nextLine = lines.get(currentLineIndex + 1);
            float nextTop = currentBottom + lineSpacing;
            StaticLayout nextLayout = buildSimpleLayout(nextLine, textSizeKaraoke, ColorUtil.adjustAlpha(getFadedTextColor(), 0.6f));
            drawLayoutAt(canvas, nextLayout, nextTop);
        }
    }
}
