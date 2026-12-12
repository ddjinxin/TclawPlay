package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffXfermode;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import androidx.annotation.Nullable;

/**
 * 圆形旋转封面倒影（经典播放页专用，原创实现）
 *
 * 与方卡倒影 CoverReflectionView 的差别：
 * 1) 封面是圆形且持续旋转，倒影按封面实时角度镜像（镜像后旋转方向相反，符合镜面物理）；
 * 2) 倒影从封面正下方「缝隙」处开始，镜像的是封面完整的 centerCrop 正方形，
 *    再由 View 边界截取最上一段，因此倒影内容与封面底缘严格衔接、不跳动；
 * 3) 圆裁路径取镜像后的封面圆，两侧随圆弧自然收窄；alpha 在离屏层内 DST_IN 向下淡出。
 * 全程与封面共用同一张 Bitmap，不额外解码、不复制像素。
 */
public class CircleCoverReflectionView extends View {

    /** 贴近封面处的不透明度（略低于原图，避免倒影抢主体） */
    private static final int FADE_TOP_ALPHA = 0xCC;
    private static final int FADE_MID_ALPHA = 0x40;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect srcRect = new Rect();
    private final RectF coverRect = new RectF();
    private final RectF layerRect = new RectF();
    private final Path clipPath = new Path();

    private Bitmap bitmap;
    private float rotationAngle = 0f;
    private float coverSize = 0f;   // 封面边长 px（0=按自身宽度兜底）
    private float gap = 0f;         // 封面与倒影之间的缝隙 px
    private int fadeHeight = -1;

    public CircleCoverReflectionView(Context context) {
        this(context, null);
    }

    public CircleCoverReflectionView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CircleCoverReflectionView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
        setWillNotDraw(false);
    }

    /** 设置倒影源图（与封面同一个 Bitmap 实例，不复制、不解码） */
    public void setCover(@Nullable Bitmap bitmap) {
        if (this.bitmap == bitmap) return;
        this.bitmap = bitmap;
        invalidate();
    }

    /** 几何：封面边长 + 缝隙（px）。布局尺寸变化时由页面同步 */
    public void setCoverGeometry(int coverSizePx, int gapPx) {
        float size = Math.max(0, coverSizePx);
        float g = Math.max(0, gapPx);
        if (this.coverSize == size && this.gap == g) return;
        this.coverSize = size;
        this.gap = g;
        invalidate();
    }

    /** 与封面同步的当前旋转角度（度） */
    public void setRotationAngle(float angle) {
        if (this.rotationAngle == angle) return;
        this.rotationAngle = angle;
        if (getVisibility() == VISIBLE) invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fadeHeight = -1;
    }

    private void rebuildFade(int h) {
        fadeHeight = h;
        maskPaint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{FADE_TOP_ALPHA << 24 | 0xFFFFFF,
                        FADE_MID_ALPHA << 24 | 0xFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.45f, 1f}, Shader.TileMode.CLAMP));
    }

    /** 与封面 ImageView 的 centerCrop 保持一致：正方形居中裁剪整张封面 */
    private void buildSrcRect(Bitmap bmp, float size) {
        float bw = bmp.getWidth();
        float bh = bmp.getHeight();
        if (bw <= 0 || bh <= 0) {
            srcRect.setEmpty();
            return;
        }
        float scale = Math.max(size / bw, size / bh);
        float crop = size / scale;
        float left = (bw - crop) / 2f;
        float top = (bh - crop) / 2f;
        srcRect.set((int) Math.floor(left), (int) Math.floor(top),
                (int) Math.ceil(left + crop), (int) Math.ceil(top + crop));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Bitmap bmp = bitmap;
        int w = getWidth();
        int h = getHeight();
        if (bmp == null || bmp.isRecycled() || w <= 0 || h <= 0) return;
        if (fadeHeight != h) rebuildFade(h);

        float size = coverSize > 0 ? coverSize : w;
        buildSrcRect(bmp, size);
        if (srcRect.isEmpty()) return;

        // 镜像：封面在接缝上方 [-gap-size, -gap]，镜像后正方形为 [-gap, size-gap]，
        // 圆心落在 y = size/2 - gap（View 顶部即接缝下方 gap 处）
        float cx = w / 2f;
        float mirrorCy = size / 2f - gap;
        // 原封面在「接缝上方」的正方形位置：镜像变换会把它映射到本 View 内
        coverRect.set(cx - size / 2f, -gap - size, cx + size / 2f, -gap);

        layerRect.set(0, 0, w, h);
        int layer = canvas.saveLayer(layerRect, null);
        canvas.save();
        clipPath.reset();
        clipPath.addCircle(cx, mirrorCy, size / 2f, Path.Direction.CW);
        canvas.clipPath(clipPath);
        // 关于接缝 y = -gap 做垂直镜像（scale 先入栈，再绕原封面中心旋转，
        // 即整体变换 = 镜像 ∘ 旋转：镜像后旋转方向自然反转，与真实镜面一致）
        canvas.scale(1f, -1f, 0f, -gap);
        canvas.rotate(rotationAngle, cx, -gap - size / 2f);
        canvas.drawBitmap(bmp, srcRect, coverRect, bitmapPaint);
        canvas.restore();
        // 自上而下淡出（离屏层内与本层像素做 DST_IN，不影响页面其它内容）
        canvas.drawRect(layerRect, maskPaint);
        canvas.restoreToCount(layer);
    }
}
