package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.graphics.PointF;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 轮播槽位轨道布局管理器（画廊同款机制）。
 *
 * 与画廊 GalleryLayoutManager 同源的做法：
 * - 连续锚点 anchorPos 记录居中项的浮点位置，槽位中心距由 slotOffset(rel) 解析求出；
 * - 惯性与程序滚动都走 RecyclerView 的 SmoothScroller（LinearSmoothScroller，
 *   中心对齐 + 减速曲线 + 1200ms 封顶），滚动路径逐帧过 scrollHorizontallyBy，
 *   边缘补位/修剪每帧进行（进出场的卡连续增删，不突现）；
 * - 惯性归位由页面挂的 LinearSnapHelper 负责（与画廊相同）；
 * - 滚动停止在整数位（吸附落定）后回调 SnapListener，页面据此切歌；
 *   跨整数位的程序定位（外部切歌）走同一条平滑滚动链，与画廊完全一致。
 *
 * 槽位几何与旧 CoverCarouselView.layoutCards 完全一致（非等距）：
 *   d1 = 0.5W + 0.85W(0.5 - overlap)     // 中心 → 侧一
 *   d2 = d1 + 0.425W + 0.70W(0.5 - overlap) // 中心 → 外二
 * 静止在整数锚点时恰好挂载 5 张卡，画面与旧实现一致。
 */
public class CarouselSlotLayoutManager extends RecyclerView.LayoutManager
        implements RecyclerView.SmoothScroller.ScrollVectorProvider {

    /** 居中项变化回调（滚动停止、吸附落定到新整数位后触发，页面据此切歌） */
    public interface SnapListener {
        void onSnapped(int position);
    }

    /** 挂载窗口：|rel| ≤ 2.75（静止态整数锚点只挂 -2..+2 共 5 张，与旧轮播一致） */
    private static final float MOUNT_REL_MAX = 2.75f;

    private int itemWidth = 0;
    /** 整个封面项的布局高度：封面 + 缝隙 + 倒影（含倒影后的总高） */
    private int itemHeight = 0;
    private float overlap = 0.70f;

    /** 注入整个项的高度（含倒影）；封面尺寸单独注入，用于槽位间距计算 */
    public void setItemSize(int size, int totalItemHeight) {
        if (size <= 0) return;
        boolean changed = size != itemWidth || totalItemHeight != itemHeight;
        if (!changed) return;
        itemWidth = size;
        itemHeight = totalItemHeight;
        requestLayout();
    }

    /** 连续锚点：居中项所处的浮点位置（单位=格） */
    private double anchorPos = 0d;
    private double pendingCenter = Double.NaN;

    /** 平滑滚动目标位置（挂载窗口临时外扩以让 Scroller 找到目标） */
    private int smoothTarget = RecyclerView.NO_POSITION;

    private SnapListener snapListener;
    private Runnable frameListener;

    /** 本轮滚动后是否尚未通知落定（同一位置只通知一次，重新滚动再允许） */
    private boolean scrolledSinceNotify = false;

    private RecyclerView attachedRecyclerView;

    @Override
    public RecyclerView.LayoutParams generateDefaultLayoutParams() {
        return new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    public RecyclerView.LayoutParams generateLayoutParams(ViewGroup.LayoutParams lp) {
        if (lp instanceof RecyclerView.LayoutParams) return new RecyclerView.LayoutParams(lp);
        if (lp instanceof ViewGroup.MarginLayoutParams) {
            return new RecyclerView.LayoutParams((ViewGroup.MarginLayoutParams) lp);
        }
        return new RecyclerView.LayoutParams(lp);
    }

    // ===== 对外 API =====


    public void setOverlapRatio(float ratio) {
        float r = Math.max(0f, Math.min(0.8f, ratio));
        if (Math.abs(r - overlap) < 0.0001f) return;
        overlap = r;
        requestLayout();
    }

    public void setSnapListener(@Nullable SnapListener l) {
        this.snapListener = l;
    }

    /** 每次重排完挂载项后回调（页面据此刷新分档缩放/透明度/层次） */
    public void setFrameListener(@Nullable Runnable l) {
        this.frameListener = l;
    }

    public double getAnchor() {
        return anchorPos;
    }

    /** 当前应居中的项位置（取整） */
    public int centeredPosition() {
        return (int) Math.round(anchorPos);
    }

    /** 无动画定位（首帧/几何变化/歌单变更/远距目标的程序定位） */
    public void centerAt(double position) {
        pendingCenter = position;
        requestLayout();
    }

    /**
     * 平滑滚到某项（与画廊同一条链：LinearSmoothScroller 中心对齐 + 减速曲线）。
     * 不限距离：随机播放跳多远都滚过去（时长封顶 1200ms，越远速度越快），
     * 落定后由滚动状态回调自动触发 SnapListener（位置未变则不通知）。
     */
    public void smoothTo(int position) {
        RecyclerView rv = attachedRecyclerView;
        if (rv == null) return;
        smoothTarget = position;
        ContentCenterScroller scroller = new ContentCenterScroller(rv.getContext());
        scroller.setTargetPosition(position);
        startSmoothScroll(scroller);
    }

    /** 子项相对锚点的连续偏移（页面变换用） */
    public float relOf(@NonNull View child) {
        return (float) (getPosition(child) - anchorPos);
    }

    public int mountedChildCount() {
        return getChildCount();
    }

    public View mountedChildAt(int index) {
        return getChildAt(index);
    }

    // ===== 槽位几何 =====

    /** 中心 → 侧一 的中心距（同时是滚动一格的基准步长） */
    public float sideStep() {
        return 0.5f * itemWidth + 0.85f * itemWidth * (0.5f - overlap);
    }

    /** 中心 → 外二 的中心距 */
    public float farStep() {
        return sideStep() + 0.425f * itemWidth + 0.70f * itemWidth * (0.5f - overlap);
    }

    private float slotOffset(float rel) {
        float a = Math.abs(rel);
        float d1 = sideStep();
        float d2 = farStep();
        float x;
        if (a <= 1f) x = d1 * a;
        else if (a <= 2f) x = d1 + (d2 - d1) * (a - 1f);
        else x = d2 + (d2 - d1) * (a - 2f);
        return rel < 0f ? -x : x;
    }

        // ===== 布局 =====

    @Override
    public void onLayoutChildren(@NonNull RecyclerView.Recycler recycler, @NonNull RecyclerView.State state) {
        if (getItemCount() == 0 || itemWidth <= 0 || getWidth() <= 0 || getHeight() <= 0) {
            removeAndRecycleAllViews(recycler);
            return;
        }
        if (!Double.isNaN(pendingCenter)) {
            anchorPos = pendingCenter;
            pendingCenter = Double.NaN;
            scrolledSinceNotify = false;
        }
        // 锚点已保存连续状态，重铺不会丢失位置（滚动路径由 scrollHorizontallyBy 自行重排）
        detachAndScrapAttachedViews(recycler);
        fillFromAnchor(recycler);
        dispatchFrame();
    }

    private void fillFromAnchor(@NonNull RecyclerView.Recycler recycler) {
        int lo = Math.max(0, (int) Math.floor(anchorPos) - 2);
        int hi = Math.min(getItemCount() - 1, (int) Math.ceil(anchorPos) + 2);
        if (smoothTarget != RecyclerView.NO_POSITION) {
            lo = Math.min(lo, smoothTarget);
            hi = Math.max(hi, smoothTarget);
        }
        for (int pos = lo; pos <= hi; pos++) {
            if (pos != smoothTarget && Math.abs(pos - anchorPos) > MOUNT_REL_MAX) continue;
            View v = recycler.getViewForPosition(pos);
            addView(v);
            measureChildWithMargins(v, 0, 0);
            layoutAt(v, pos);
        }
    }

    private int layoutTop() {
        // 项含倒影：封面在上、整体在可用高度内垂直居中（与画廊一致）
        int h = getHeight() - getPaddingTop() - getPaddingBottom();
        return getPaddingTop() + Math.max(0, (h - itemHeight) / 2);
    }

    private void layoutAt(@NonNull View child, int pos) {
        int cx = contentCenterX();
        float x = cx + slotOffset((float) (pos - anchorPos));
        int left = Math.round(x - itemWidth / 2f);
        int top = layoutTop();
        layoutDecorated(child, left, top, left + itemWidth, top + itemHeight);
    }

    @Override
    public boolean canScrollHorizontally() {
        return true;
    }

    @Override
    public int scrollHorizontallyBy(int dx, @NonNull RecyclerView.Recycler recycler,
                                    @NonNull RecyclerView.State state) {
        if (dx == 0 || itemWidth <= 0 || getChildCount() == 0) return 0;
        float step = sideStep();
        if (step <= 0f) return 0;
        anchorPos += dx / (double) step;
        if (dx != 0) scrolledSinceNotify = true;
        relayoutMounted();
        fillEdges(recycler);
        dispatchFrame();
        return dx;
    }

    /** 不增删，仅按新锚点重排已挂载项 */
    private void relayoutMounted() {
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            layoutAt(c, getPosition(c));
        }
    }

    /** 边缘修剪与补位：保持挂载窗口覆盖 |rel| ≤ MOUNT_REL_MAX（平滑目标额外保留） */
    private void fillEdges(@NonNull RecyclerView.Recycler recycler) {
        int lo = Math.max(0, (int) Math.floor(anchorPos) - 2);
        int hi = Math.min(getItemCount() - 1, (int) Math.ceil(anchorPos) + 2);
        if (smoothTarget != RecyclerView.NO_POSITION) {
            lo = Math.min(lo, smoothTarget);
            hi = Math.max(hi, smoothTarget);
        }
        for (int i = getChildCount() - 1; i >= 0; i--) {
            View c = getChildAt(i);
            int p = getPosition(c);
            if (p < lo || p > hi || (p != smoothTarget && Math.abs(p - anchorPos) > MOUNT_REL_MAX)) {
                removeAndRecycleView(c, recycler);
            }
        }
        for (int pos = lo; pos <= hi; pos++) {
            if (pos != smoothTarget && Math.abs(pos - anchorPos) > MOUNT_REL_MAX) continue;
            if (findChildAt(pos) != null) continue;
            View v = recycler.getViewForPosition(pos);
            addView(v);
            measureChildWithMargins(v, 0, 0);
            layoutAt(v, pos);
        }
    }

    @Nullable
    private View findChildAt(int pos) {
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            if (getPosition(c) == pos) return c;
        }
        return null;
    }

    private void dispatchFrame() {
        if (frameListener != null) frameListener.run();
    }

    // ===== 落定通知（滚动停止在整数位 → 页面切歌） =====

    @Override
    public void onScrollStateChanged(int state) {
        if (state == RecyclerView.SCROLL_STATE_IDLE) notifySettled();
    }

    /** 吸附/滚动停止且恰好停在整数位（或微差内）时通知一次；再次滚动后重新允许 */
    private void notifySettled() {
        if (!scrolledSinceNotify) return;
        double target = Math.round(anchorPos);
        if (Math.abs(anchorPos - target) > 0.02d) return;
        scrolledSinceNotify = false;
        if (snapListener != null) snapListener.onSnapped((int) target);
    }

    // ===== 平滑滚动（画廊同款） =====

    @Override
    public void smoothScrollToPosition(@NonNull RecyclerView recyclerView,
                                       @NonNull RecyclerView.State state, int position) {
        smoothTo(position);
    }

    @Override
    public PointF computeScrollVectorForPosition(int targetPosition) {
        if (getChildCount() == 0) return null;
        int current = centeredPosition();
        // 只按位置大小取符号：无限循环列表（MAX_VALUE）下换算"最近路径"必然得到
        // 反向符号导致 fling 方向翻转（画廊同坑同解）；需要最近路径的调用方自行取近侧目标
        return new PointF(targetPosition >= current ? 1f : -1f, 0f);
    }

    /** 目标项滚到内容区中心的平滑滚动器（与画廊 ContentCenterScroller 同规格） */
    private class ContentCenterScroller extends LinearSmoothScroller {
        ContentCenterScroller(Context context) {
            super(context);
        }

        @Override
        public int calculateDtToFit(int viewStart, int viewEnd, int boxStart, int boxEnd, int snapPreference) {
            return boxStart + (boxEnd - boxStart) / 2 - (viewStart + (viewEnd - viewStart) / 2);
        }

        @Override
        protected int calculateTimeForDeceleration(int dx) {
            return Math.min(1200, super.calculateTimeForDeceleration(dx));
        }

        @Override
        protected void onStop() {
            smoothTarget = RecyclerView.NO_POSITION;
            super.onStop();
        }
    }

    @Override
    public void onAttachedToWindow(@NonNull RecyclerView view) {
        super.onAttachedToWindow(view);
        attachedRecyclerView = view;
    }

    @Override
    public void onDetachedFromWindow(@NonNull RecyclerView view) {
        super.onDetachedFromWindow(view);
        attachedRecyclerView = null;
        smoothTarget = RecyclerView.NO_POSITION;
        scrolledSinceNotify = false;
    }

    // ===== 几何辅助 =====

    public int contentCenterX() {
        return (getPaddingLeft() + (getWidth() - getPaddingRight())) / 2;
    }

    public int currentItemWidth() {
        return itemWidth;
    }
}
