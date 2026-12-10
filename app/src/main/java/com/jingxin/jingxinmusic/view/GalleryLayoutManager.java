package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.graphics.PointF;
import android.view.View;
import android.view.ViewGroup;
import android.view.animation.DecelerateInterpolator;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.RecyclerView;

/**
 * CoverRailLayoutManager —— 自研的"轨道式"封面布局管理器。
 *
 * 设计思路（本项目原创实现）：
 * 把封面墙看作一条一维轨道，任何一个时刻只需要记住一个"轨道原点"：
 *   originPosition：原点对应的数据项位置
 *   originOffset  ：原点项左边缘相对内容区左边缘的像素偏移（随滚动连续变化）
 * 任意子项的位置都可由"它相对原点的索引差 × 项宽 + originOffset"直接算出，
 * 布局与滚动共用同一套解析公式，滚动时先更新 originOffset 再整体平移已挂载
 * 视图，然后只对"进出内容区两侧"的项做少量增删。这带来了几个好处：
 *   1. 没有递归/试探填充循环，无死循环风险；
 *   2. 滚动量与位置天然线性，配合取模数据源可实现首尾无缝循环；
 *   3. 换算只依赖 LayoutParams 尺寸，不依赖 child 测量后的宽高。
 *
 * 循环数据源：配合 GalleryCoverAdapter 的虚拟无限位置（getItemCount 返回
 * Integer.MAX_VALUE），本类不对索引做边界钳制，任意方向滚到多远都能布局。
 *
 * 选中态：ContentCenterScroller 吸附结束后回调 SelectListener。
 */
public class GalleryLayoutManager extends RecyclerView.LayoutManager
        implements RecyclerView.SmoothScroller.ScrollVectorProvider {

    /** 常规项宽高 */
    public interface ItemDimension {
        int itemWidth();
        int itemHeight();
    }

    /** 居中吸附结束（或初始定位）后回调，view 为居中项 */
    public interface SelectListener {
        void onSelected(@NonNull View view, int position);
    }

    // ---- 状态 ----
    /** 轨道原点：当前挂载序列里最小位置对应的数据项 */
    private int originPosition = 0;
    /** 原点项左边缘相对内容区（padding 内）的 x 偏移，向右滚动递减 */
    private int originOffset = 0;

    private int itemWidth = 0;
    private int itemHeight = 0;

    private ItemDimension dimension;
    private SelectListener selectListener;
    private Runnable relayoutListener;

    /** 初始定位请求（首次布局后消费一次） */
    private int pendingCenter = RecyclerView.NO_POSITION;

    @Override
    public RecyclerView.LayoutParams generateDefaultLayoutParams() {
        return new RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
    }

    @Override
    public RecyclerView.LayoutParams generateLayoutParams(ViewGroup.LayoutParams lp) {
        if (lp instanceof RecyclerView.LayoutParams) return new RecyclerView.LayoutParams(lp);
        if (lp instanceof ViewGroup.MarginLayoutParams) return new RecyclerView.LayoutParams((ViewGroup.MarginLayoutParams) lp);
        return new RecyclerView.LayoutParams(lp);
    }

    // ---- 对外 API ----

    /** 注入项尺寸（布局前设置）；未注入时按子项 LayoutParams 兜底 */
    public void setItemDimension(@Nullable ItemDimension dimension) {
        this.dimension = dimension;
    }

    public void setSelectListener(@Nullable SelectListener listener) {
        this.selectListener = listener;
    }

    /**
     * 每次"依据原点重排完子项"后的回调（页面挂 3D 变换用）。
     * 不依赖 ViewTreeObserver 的全局布局监听：乐酷悬浮会把整棵视图树
     * 换窗口重挂，旧窗口上的全局布局监听全部失效，变换会停留在最后
     * 一次滚动时的旧值，子项被旧位移推离槽位导致封面空缺；改为布局
     * 管理器在重排/补位结束时直接回调，窗口怎么搬都能拿到新几何。
     */
    public void setRelayoutListener(@Nullable Runnable listener) {
        this.relayoutListener = listener;
    }

    /** 请求把 position 居中（无动画，立即重排） */
    public void centerAt(int position) {
        pendingCenter = position;
        requestLayout();
    }

    /** 当前应居中的位置（按内容区中心换算） */
    public int centerPosition() {
        int center = contentCenterX();
        int rel = (center - originOffset) / itemWidth;
        return firstAdapterPositionSafe() + rel;
    }

    /** 挂载序列里离内容区中心最近的位置（供点击判断用） */
    public int nearestCenteredPosition() {
        RecyclerView rv = recyclerViewOrNull();
        if (rv == null || getChildCount() == 0) return RecyclerView.NO_POSITION;
        int center = contentCenterX();
        int best = RecyclerView.NO_POSITION;
        int bestDistance = Integer.MAX_VALUE;
        for (int i = 0; i < getChildCount(); i++) {
            View c = getChildAt(i);
            int mid = (getDecoratedLeft(c) + getDecoratedRight(c)) / 2;
            int d = Math.abs(mid - center);
            if (d < bestDistance) {
                bestDistance = d;
                best = getPosition(c);
            }
        }
        return best;
    }

    public int findPositionOf(@NonNull View view) {
        return getPosition(view);
    }

    /** 挂载子项访问（变换遍历用） */
    public View mountedChildAt(int index) {
        return getChildAt(index);
    }

    public int mountedChildCount() {
        return getChildCount();
    }

    /** 子项装饰边界访问（变换遍历用） */
    public int childLeft(View child) {
        return getDecoratedLeft(child);
    }

    public int childRight(View child) {
        return getDecoratedRight(child);
    }

    // ---- 布局 ----

    @Override
    public void onLayoutChildren(@NonNull RecyclerView.Recycler recycler, @NonNull RecyclerView.State state) {
        if (getItemCount() == 0) {
            removeAndRecycleAllViews(recycler);
            resetOrigin();
            return;
        }
        resolveItemSize();
        if (itemWidth <= 0 || contentWidth() <= 0 || contentHeight() <= 0) return;

        if (getChildCount() == 0 && pendingCenter == RecyclerView.NO_POSITION) {
            // 首帧无定位请求：第 0 项居中
            pendingCenter = 0;
        }
        boolean hasPending = pendingCenter != RecyclerView.NO_POSITION;
        if (hasPending) {
            int anchor = pendingCenter;
            // 居中定位：原点取锚点左侧半屏项数，原点偏移使锚点正中
            int half = (contentWidth() / itemWidth) / 2 + 2;
            originPosition = Math.max(0, anchor - half);
            // originOffset 记相对值（不含 contentLeft），布局时统一加回
            originOffset = (contentWidth() - itemWidth) / 2
                    - (anchor - originPosition) * itemWidth;
            pendingCenter = RecyclerView.NO_POSITION;
        }
        relayoutFromOrigin(recycler);
        notifySelectedIfCentered();
    }

    /**
     * 重排锚点：离内容区中心最近的子项位置。
     * relayoutFromOrigin 会用"居中公式"按锚点重新铺开，因此这里只需给位置，
     * 不需要反推 originOffset（旧偏移在 pendingCenter==NO_POSITION 且非首frame 的
     * 场景下由布局公式重算，滚动连续性由 scrollHorizontallyBy 的增量路径保证）。
     */
    private int anchorFromChildren() {
        return nearestCenteredPosition();
    }

    /**
     * 依据 originPosition/originOffset 重排全部子项：
     * 先全部 detach，再按位置从原点向两侧增删。位置计算纯解析：
     *   left = originOffset + (pos - originPosition) * itemWidth
     */
    private void relayoutFromOrigin(RecyclerView.Recycler recycler) {
        detachAndScrapAttachedViews(recycler);
        int left = contentLeft();
        int right = contentRight();
        int top = getPaddingTop() + Math.max(0, (contentHeight() - itemHeight) / 2);

        // 原点项的屏幕 x（originOffset 含 contentLeft 基准，见 centerAt/onLayoutChildren）
        int originX = originOffset + contentLeft();
        // 3D 变换会把边缘封面往中心收拢数百像素，铺开范围必须外扩两个槽位，
        // 否则视觉上两侧留白（槽位铺满 ≠ 画面铺满）
        int extend = 2 * itemWidth;
        int firstRel = (int) Math.floor((double) (left - extend - originX) / itemWidth) - 1;
        int lastRel = (int) Math.ceil((double) (right + extend - originX) / itemWidth) + 1;

        int limit = mountLimit();
        int mounted = 0;
        for (int rel = firstRel; rel <= lastRel && mounted < limit; rel++) {
            int pos = originPosition + rel;
            // 循环数据源：位置恒有效；普通数据源：钳制范围内
            if (pos < 0 || pos >= getItemCount()) continue;
            int x = originX + rel * itemWidth;
            if (x + itemWidth <= left - extend) continue;
            if (x > right + extend) break; // 有序递增，后面更远
            View v = recycler.getViewForPosition(pos);
            addView(v);
            measureChildWithMargins(v, 0, 0);
            // 项尺寸由本类统一管理，直接落到目标（ItemDimension 注入时覆盖测量值）
            layoutDecorated(v, x, top, x + itemWidth, top + itemHeight);
            mounted++;
        }
        if (relayoutListener != null) relayoutListener.run();
    }

    private void resetOrigin() {
        originPosition = 0;
        originOffset = 0;
    }

    // ---- 滚动 ----

    @Override
    public boolean canScrollHorizontally() {
        return true;
    }

    @Override
    public int scrollHorizontallyBy(int dx, @NonNull RecyclerView.Recycler recycler,
                                    @NonNull RecyclerView.State state) {
        if (getChildCount() == 0 || dx == 0 || itemWidth <= 0) return 0;
        resolveItemSize();
        if (contentWidth() <= 0) return 0;
        // 守护：单帧滚动量超过两屏视为异常（回绕/数据集突变），直接拒绝防跳变
        if (Math.abs(dx) > contentWidth() * 2) {
            trimAndExtend(recycler);
            return 0;
        }

        int consumed = dx;
        // 普通数据源的端点约束（循环数据源 getItemCount 为 MAX_VALUE，天然不触发）
        if (!isCyclic()) {
            consumed = clampEdgeScroll(dx);
        }
        if (consumed == 0) return 0;

        originOffset -= consumed;
        // 平移 + 增删
        offsetChildrenHorizontal(-consumed);
        trimAndExtend(recycler);
        notifySelectedIfCentered();
        return consumed;
    }

    /** 普通列表：首项左缘不能超出内容左缘、末项右缘不能低于内容右缘（居中留白除外） */
    private int clampEdgeScroll(int dx) {
        RecyclerView rv = recyclerViewOrNull();
        if (rv == null || getChildCount() == 0) return dx;
        View first = getChildAt(0);
        View last = getChildAt(getChildCount() - 1);
        if (dx > 0 && getPosition(first) == 0) {
            // 向右滚（内容左移）：首项中心不得越过内容中心
            int firstCenter = (getDecoratedLeft(first) + getDecoratedRight(first)) / 2;
            int maxDx = Math.max(0, firstCenter - contentCenterX());
            return Math.min(dx, maxDx);
        }
        if (dx < 0 && getPosition(last) == getItemCount() - 1) {
            int lastCenter = (getDecoratedLeft(last) + getDecoratedRight(last)) / 2;
            int minDx = Math.min(0, lastCenter - contentCenterX());
            return Math.max(dx, minDx);
        }
        return dx;
    }

    /** 两侧备用槽位宽度：2 个槽（抵消 3D 变换拉拢 + 滚动时提前备好） */
    private int keepMargin() {
        return 2 * itemWidth;
    }

    /** 安全上限：挂载子项数绝不超过 屏宽/项宽+8（循环数据源下防失控增删） */
    private int mountLimit() {
        int w = contentWidth();
        if (w <= 0 || itemWidth <= 0) return 24; // 未就绪几何兜底
        return w / itemWidth + 8;
    }

    /** 滚动后修剪两端并补位（少量操作，不做全量重排） */
    private void trimAndExtend(RecyclerView.Recycler recycler) {
        int left = contentLeft();
        int right = contentRight();
        int top = getPaddingTop() + Math.max(0, (contentHeight() - itemHeight) / 2);
        int limit = mountLimit();

        // 序列两端裁剪：只动序列头部/尾部，不碰中间；阈值与补位对称（±2 槽）
        // 不变量：x(pos) = originOffset + contentLeft + (pos-originPosition)*itemWidth
        // 头部推进时 originPosition 右移，originOffset 必须同步加上位移量
        while (getChildCount() > 0) {
            View c = getChildAt(0);
            if (getDecoratedRight(c) >= left - keepMargin()) break;
            int next = getPosition(c) + 1;
            originOffset += (next - originPosition) * itemWidth;
            originPosition = next;
            removeAndRecycleView(c, recycler);
        }
        while (getChildCount() > 0) {
            View c = getChildAt(getChildCount() - 1);
            if (getDecoratedLeft(c) <= right + keepMargin()) break;
            removeAndRecycleView(c, recycler);
        }

        // 头部补位：左侧保有 2 个备用槽（offset>2 拉拢后仍能盖满左缘）
        int guard = limit;
        while (guard-- > 0 && getChildCount() < limit * 2) {
            View head = getChildCount() > 0 ? getChildAt(0) : null;
            if (head == null) {
                // 空序列：把原点放中间，只补一个
                if (originPosition < 0 || originPosition >= getItemCount()) break;
                int x = contentCenterX() - itemWidth / 2;
                View v = recycler.getViewForPosition(originPosition);
                addView(v, 0);
                measureChildWithMargins(v, 0, 0);
                layoutDecorated(v, x, top, x + itemWidth, top + itemHeight);
                break;
            }
            int headLeft = getDecoratedLeft(head);
            if (headLeft <= left - keepMargin()) break; // 备用已足
            int needLeft = headLeft - itemWidth;
            int pos = getPosition(head) - 1;
            if (pos < 0 || pos >= getItemCount()) break;
            View v = recycler.getViewForPosition(pos);
            addView(v, 0);
            measureChildWithMargins(v, 0, 0);
            layoutDecorated(v, needLeft, top, needLeft + itemWidth, top + itemHeight);
            // 原点左移一项，originOffset 同步减一项宽（保不变量）
            originOffset -= itemWidth;
            originPosition = pos;
        }

        // 尾部补位：右侧保有 2 个备用槽
        guard = limit;
        while (guard-- > 0 && getChildCount() < limit * 2) {
            View tail = getChildCount() > 0 ? getChildAt(getChildCount() - 1) : null;
            if (tail == null) break; // 头部已补原点
            int tailRight = getDecoratedRight(tail);
            if (tailRight >= right + keepMargin()) break; // 备用已足
            int pos = getPosition(tail) + 1;
            if (pos < 0 || pos >= getItemCount()) break;
            View v = recycler.getViewForPosition(pos);
            addView(v);
            measureChildWithMargins(v, 0, 0);
            layoutDecorated(v, tailRight, top, tailRight + itemWidth, top + itemHeight);
        }
        if (relayoutListener != null) relayoutListener.run();
    }

    private boolean isCyclic() {
        return getItemCount() > 100000;
    }

    // ---- 选中回调 ----

    private Integer lastNotified = null;

    /** 吸附静止时通知选中（同一位置只通知一次，重新滚动后再允许） */
    private void notifySelectedIfCentered() {
        RecyclerView rv = recyclerViewOrNull();
        if (rv == null || selectListener == null) return;
        if (rv.getScrollState() != RecyclerView.SCROLL_STATE_IDLE) return;
        int pos = nearestCenteredPosition();
        if (pos == RecyclerView.NO_POSITION) return;
        if (lastNotified != null && lastNotified == pos) return;
        lastNotified = pos;
        View v = rv.findViewHolderForAdapterPosition(pos) == null
                ? null : rv.findViewHolderForAdapterPosition(pos).itemView;
        if (v != null) selectListener.onSelected(v, pos);
    }

    /** 滚动状态变化时重置"已通知"标记（由页面注入的滚动监听调用） */
    public void onScrollStateChangedForSelect(int newState) {
        if (newState == RecyclerView.SCROLL_STATE_IDLE) {
            notifySelectedIfCentered();
        }
    }

    // ---- 平滑滚动 ----

    @Override
    public void smoothScrollToPosition(@NonNull RecyclerView recyclerView, @NonNull RecyclerView.State state, int position) {
        ContentCenterScroller scroller = new ContentCenterScroller(recyclerView.getContext());
        scroller.setTargetPosition(position);
        startSmoothScroll(scroller);
    }

    @Override
    public PointF computeScrollVectorForPosition(int targetPosition) {
        if (getChildCount() == 0) return null;
        int current = nearestCenteredPosition();
        if (current == RecyclerView.NO_POSITION) return null;
        // 只按位置大小取符号，绝不按循环数据源做"最近路径"换算。
        // LinearSnapHelper 会用 itemCount-1 调这里判断"数据终点方向"，
        // 无限循环列表（MAX_VALUE）下换算必然得到反向符号，导致 fling 方向被翻转。
        // 需要最近路径的调用方（点按两侧、外部切歌）已在页面层自行取近侧目标。
        return new PointF(targetPosition >= current ? 1f : -1f, 0f);
    }

    /** 目标项滚到内容区中心的平滑滚动器 */
    private static class ContentCenterScroller extends LinearSmoothScroller {
        ContentCenterScroller(Context context) {
            super(context);
        }

        @Override
        public int calculateDtToFit(int viewStart, int viewEnd, int boxStart, int boxEnd, int snapPreference) {
            // 目标：view 中心对齐 box 中心
            return boxStart + (boxEnd - boxStart) / 2 - (viewStart + (viewEnd - viewStart) / 2);
        }

        @Override
        protected int calculateTimeForDeceleration(int dx) {
            return Math.min(1200, super.calculateTimeForDeceleration(dx));
        }
    }

    // ---- 吸附辅助（页面侧 LinearSnapHelper 也复用） ----

    public int contentLeft() {
        return getPaddingLeft();
    }

    public int contentRight() {
        return getWidth() - getPaddingRight();
    }

    public int contentCenterX() {
        return (contentLeft() + contentRight()) / 2;
    }

    public int contentWidth() {
        return contentRight() - contentLeft();
    }

    public int contentHeight() {
        return getHeight() - getPaddingTop() - getPaddingBottom();
    }

    public int currentItemWidth() {
        return itemWidth;
    }

    public int currentItemHeight() {
        return itemHeight;
    }

    // ---- 尺寸解析 ----

    private void resolveItemSize() {
        if (dimension != null) {
            itemWidth = Math.max(1, dimension.itemWidth());
            itemHeight = Math.max(1, dimension.itemHeight());
            return;
        }
        // 兜底：取第一个子项的测量尺寸
        if (getChildCount() > 0) {
            View c = getChildAt(0);
            itemWidth = Math.max(1, getDecoratedMeasuredWidth(c));
            itemHeight = Math.max(1, getDecoratedMeasuredHeight(c));
        }
    }

    @Nullable
    private RecyclerView recyclerViewOrNull() {
        return getChildCount() > 0 ? (RecyclerView) getChildAt(0).getParent() : attachedRecyclerView;
    }

    private RecyclerView attachedRecyclerView;

    @Override
    public void onAttachedToWindow(@NonNull RecyclerView view) {
        super.onAttachedToWindow(view);
        attachedRecyclerView = view;
    }

    @Override
    public void onDetachedFromWindow(@NonNull RecyclerView view) {
        super.onDetachedFromWindow(view);
        attachedRecyclerView = null;
        lastNotified = null;
    }

    private int firstAdapterPositionSafe() {
        if (getChildCount() == 0) return originPosition;
        int p = getPosition(getChildAt(0));
        return p;
    }
}
