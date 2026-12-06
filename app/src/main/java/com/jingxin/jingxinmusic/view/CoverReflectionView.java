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
 * 封面倒影 View（原创实现）
 *
 * 取封面 centerCrop 显示区域底部的一段，垂直镜像绘制在自身区域，再用自上而下的
 * alpha 渐变做淡出。整个绘制在离屏图层内以 DST_IN 完成，与原封面共享同一张
 * Bitmap，不复制像素，也不额外占用解码内存。
 */
public class CoverReflectionView extends View {

    /** 顶部不透明度（贴近封面处接近原图，向下快速淡出） */
    private static final int FADE_TOP_ALPHA = 0xE6;
    private static final int FADE_MID_ALPHA = 0x5A;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint maskPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Rect srcRect = new Rect();
    private final RectF dstRect = new RectF();
    private final RectF clipRect = new RectF();
    private final Path clipPath = new Path();

    private Bitmap bitmap;
    private float cornerRadius;
    private boolean fadeDirty = true;

    public CoverReflectionView(Context context) {
        this(context, null);
    }

    public CoverReflectionView(Context context, @Nullable AttributeSet attrs) {
        this(context, attrs, 0);
    }

    public CoverReflectionView(Context context, @Nullable AttributeSet attrs, int defStyleAttr) {
        super(context, attrs, defStyleAttr);
        maskPaint.setXfermode(new PorterDuffXfermode(PorterDuff.Mode.DST_IN));
    }

    /** 设置倒影源图（与封面同一个 Bitmap） */
    public void setCover(@Nullable Bitmap bitmap) {
        if (this.bitmap == bitmap) return;
        this.bitmap = bitmap;
        invalidate();
    }

    /** 圆角半径 px，与封面圆角保持一致 */
    public void setCornerRadius(float px) {
        if (cornerRadius == px) return;
        cornerRadius = Math.max(0f, px);
        fadeDirty = true;
        invalidate();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        fadeDirty = true;
    }

    private void rebuildFade(int w, int h) {
        fadeDirty = false;
        clipRect.set(0, 0, w, h);
        clipPath.reset();
        if (cornerRadius > 0) {
            clipPath.addRoundRect(clipRect, cornerRadius, cornerRadius, Path.Direction.CW);
        } else {
            clipPath.addRect(clipRect, Path.Direction.CW);
        }
        if (h <= 0) {
            maskPaint.setShader(null);
            return;
        }
        maskPaint.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{FADE_TOP_ALPHA << 24 | 0xFFFFFF, FADE_MID_ALPHA << 24 | 0xFFFFFF, 0x00FFFFFF},
                new float[]{0f, 0.4f, 1f}, Shader.TileMode.CLAMP));
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        Bitmap bmp = bitmap;
        int w = getWidth();
        int h = getHeight();
        if (bmp == null || bmp.isRecycled() || w <= 0 || h <= 0) return;
        if (fadeDirty || clipRect.width() != w || clipRect.height() != h) rebuildFade(w, h);

        float bw = bmp.getWidth();
        float bh = bmp.getHeight();
        if (bw <= 0 || bh <= 0) return;

        // 与封面 ImageView 的 centerCrop 保持一致：按正方形显示区居中裁剪，
        // 倒影只取该显示区底部 h/w 的部分（即紧贴封面下缘的那一段）
        float scale = Math.max(w / bw, w / bh);
        float crop = w / scale;
        float left = (bw - crop) / 2f;
        float ratio = Math.min(1f, (float) h / w);
        float top = (bh - crop) / 2f + crop * (1f - ratio);
        srcRect.set((int) Math.floor(left), (int) Math.floor(top),
                (int) Math.ceil(left + crop), (int) Math.ceil(top + crop * ratio));
        if (srcRect.isEmpty()) return;
        dstRect.set(0, 0, w, h);

        int save = canvas.save();
        canvas.clipPath(clipPath);
        int layer = canvas.saveLayer(dstRect, null);
        // 垂直镜像：y' = h - y
        int flip = canvas.save();
        canvas.scale(1f, -1f, 0f, h / 2f);
        canvas.drawBitmap(bmp, srcRect, dstRect, bitmapPaint);
        canvas.restoreToCount(flip);
        // alpha 渐变遮罩：与图层内已有像素做 DST_IN，得到向下淡出的倒影
        canvas.drawRect(dstRect, maskPaint);
        canvas.restoreToCount(layer);
        canvas.restoreToCount(save);
    }
}
