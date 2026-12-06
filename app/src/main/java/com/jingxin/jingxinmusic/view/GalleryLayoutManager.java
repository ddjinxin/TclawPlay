package com.jingxin.jingxinmusic.view;

import android.content.Context;
import android.graphics.PointF;
import android.graphics.Rect;
import android.util.AttributeSet;
import android.util.SparseArray;
import android.view.View;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.LinearSmoothScroller;
import androidx.recyclerview.widget.LinearSnapHelper;
import androidx.recyclerview.widget.OrientationHelper;
import androidx.recyclerview.widget.RecyclerView;

/**
 * 3D 封面画廊 LayoutManager —— 逐行移植自 QQ 音乐车机版 qqmusichd.apk 反编译代码
 * （com.tencent.qqmusiccar.v2.fragment.player.view.GalleryLayoutManager）。
 *
 * 与旧版的差别（也是此前“封面不动/不显示”的根因）：
 * 1. 滚动后必须 offsetChildrenHorizontal/Vertical 整体位移已有子项，旧版漏了这一步；
 * 2. 首帧先在容器正中放当前项，再向两侧铺开；滚动中按边界回收/补位；
 * 3. 每帧用“子项中心 - 容器中心”的分数 offset 驱动 ItemTransformer（-1..1 附近）；
 * 4. LinearSnapHelper 内置在 attach() 里，滚动状态回调负责选中项通知。
 *
 * 方向：HORIZONTAL=左右封面墙（横屏），VERTICAL=上下封面流（竖屏），与 QQ 一致。
 */
public class GalleryLayoutManager extends RecyclerView.LayoutManager
        implements RecyclerView.SmoothScroller.ScrollVectorProvider {

    public static final int HORIZONTAL = 0;
    public static final int VERTICAL = 1;

    private final int orientation;

    private OrientationHelper horizontalHelper;
    private OrientationHelper verticalHelper;

    private ItemTransformer itemTransformer;
    private OnItemSelectedListener onItemSelectedListener;

    @Nullable
    private RecyclerView recyclerView;

    /** 初始定位/重新布局的锚点位置 */
    private int pendingScrollPosition = 0;
    /** 最左/最上可见位置 */
    private int firstPosition = 0;
    /** 最右/最下可见位置 */
    private int lastPosition = 0;
    /** 当前选中位置（吸附中心） */
    private int selectedPosition = -1;
    /** 当前选中子项 */
    @Nullable
    private View selectedView;

    private final LinearSnapHelper snapHelper = new LinearSnapHelper();
    private final InnerScrollListener innerScrollListener = new InnerScrollListener();
    /** QQ 原字段 B：惯性中不回调（保持 false，与 QQ 一致） */
    private final boolean callbackInFling = false;

    private GalleryState galleryState;

    /** 强制重新居中（页面尺寸变化/首次挂载时用） */
    private boolean forceLayout = false;

    public interface ItemTransformer {
        /**
         * @param fraction 子项中心相对容器中心的偏移，按子项尺寸归一化：
         *                 0=正中，正=右侧/下方，负=左侧/上方，通常 -1..1。
         */
        void transform(@NonNull GalleryLayoutManager lm, @NonNull View view, float fraction);
    }

    public interface OnItemSelectedListener {
        void onItemSelected(@NonNull RecyclerView recyclerView, @NonNull View view, int position);
    }

    public static class LayoutParams extends RecyclerView.LayoutParams {
        public LayoutParams(Context c, AttributeSet attrs) { super(c, attrs); }
        public LayoutParams(int width, int height) { super(width, height); }
        public LayoutParams(@NonNull ViewGroup.MarginLayoutParams source) { super(source); }
        public LayoutParams(@NonNull ViewGroup.LayoutParams source) { super(source); }
    }

    static class GalleryState {
        final SparseArray<Rect> rects = new SparseArray<>();
        int offset = 0;
    }

    public GalleryLayoutManager(int orientation) {
        this.orientation = orientation;
    }

    // ===================== 对外 API =====================

    public void setItemTransformer(ItemTransformer transformer) {
        this.itemTransformer = transformer;
    }

    public void setOnItemSelectedListener(OnItemSelectedListener listener) {
        this.onItemSelectedListener = listener;
    }

    public int getSelectedPosition() {
        return selectedPosition;
    }

    /** QQ attach(recyclerView, selectedItem)：挂布局管理器 + 吸附 + 滚动监听 */
    public void attach(@NonNull RecyclerView rv, int selectedItem) {
        if (rv == null) {
            throw new IllegalArgumentException("The attach RecycleView must not null!!");
        }
        this.recyclerView = rv;
        this.pendingScrollPosition = Math.max(0, selectedItem);
        rv.setLayoutManager(this);
        snapHelper.attachToRecyclerView(rv);
        rv.setOnFlingListener(null);
        rv.addOnScrollListener(innerScrollListener);
    }

    /** 立即重新居中到指定位置（无动画；页面尺寸变化/数据重建时用） */
    public void centerOn(int position) {
        this.pendingScrollPosition = position;
        this.selectedPosition = -1;
        this.selectedView = null;
        this.forceLayout = true;
        requestLayout();
    }

    @Nullable
    public View findSnapView() {
        return snapHelper.findSnapView(this);
    }

    public int findSnapPosition() {
        View v = findSnapView();
        return v == null ? RecyclerView.NO_POSITION : getPosition(v);
    }

    // ===================== LayoutManager 基本能力 =====================

    @Override
    public boolean canScrollHorizontally() {
        return orientation == HORIZONTAL;
    }

    @Override
    public boolean canScrollVertically() {
        return orientation == VERTICAL;
    }

    @Override
    public RecyclerView.LayoutParams generateDefaultLayoutParams() {
        return orientation == VERTICAL
                ? new LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                : new LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
    }

    @Override
    public RecyclerView.LayoutParams generateLayoutParams(Context c, AttributeSet attrs) {
        return new LayoutParams(c, attrs);
    }

    @Override
    public RecyclerView.LayoutParams generateLayoutParams(ViewGroup.LayoutParams lp) {
        return lp instanceof ViewGroup.MarginLayoutParams
                ? new LayoutParams((ViewGroup.MarginLayoutParams) lp)
                : new LayoutParams(lp);
    }

    @Override
    public boolean checkLayoutParams(RecyclerView.LayoutParams lp) {
        return lp instanceof LayoutParams;
    }

    // ===================== 布局 =====================

    @Override
    public void onLayoutChildren(@NonNull RecyclerView.Recycler recycler, @NonNull RecyclerView.State state) {
        if (getItemCount() == 0) {
            reset();
            removeAndRecycleAllViews(recycler);
            return;
        }
        if (state.isPreLayout()) return;

        if (state.getItemCount() == 0 || state.didStructureChange() || forceLayout) {
            if (getChildCount() == 0 || state.didStructureChange() || forceLayout) {
                reset();
            }
            pendingScrollPosition = Math.min(Math.max(0, pendingScrollPosition), getItemCount() - 1);
            fillCoverOnLayout(recycler, state, 0);
            forceLayout = false;
        }
    }

    /** QQ v2()：清空位置缓存，把锚点落到当前选中项 */
    private void reset() {
        GalleryState s = galleryState();
        s.rects.clear();
        if (selectedPosition != -1) {
            pendingScrollPosition = selectedPosition;
        }
        pendingScrollPosition = Math.min(Math.max(0, pendingScrollPosition), getItemCount() - 1);
        firstPosition = pendingScrollPosition;
        lastPosition = pendingScrollPosition;
        selectedPosition = -1;
        if (selectedView != null) {
            selectedView.setSelected(false);
            selectedView = null;
        }
    }

    /** QQ n2()：首帧铺满 + 应用变换 + 同步选中 */
    private void fillCoverOnLayout(RecyclerView.Recycler recycler, RecyclerView.State state, int scrollOffset) {
        try {
            if (orientation == HORIZONTAL) {
                fillInitialHorizontal(recycler, state);
            } else {
                fillInitialVertical(recycler, state);
            }
        } catch (IndexOutOfBoundsException ignored) {
        }
        applyTransforms(scrollOffset);
        innerScrollListener.onScrolled(recyclerView, 0, 0);
    }

    /** QQ o2()：水平首帧 */
    private void fillInitialHorizontal(RecyclerView.Recycler recycler, RecyclerView.State state) {
        removeAndRecycleAllViews(recycler);
        int start = orientationHelper().getStartAfterPadding();
        int end = orientationHelper().getEndAfterPadding();
        int pos = pendingScrollPosition;
        Rect rect = new Rect();
        int contentHeight = contentHeight();

        View view = recycler.getViewForPosition(pos);
        addView(view);
        measureChildWithMargins(view, 0, 0);
        int w = getDecoratedMeasuredWidth(view);
        int h = getDecoratedMeasuredHeight(view);
        int top = (int) (getPaddingTop() + ((contentHeight - h) / 2.0f));
        int left = (int) (getPaddingLeft() + ((contentWidth() - w) / 2.0f));
        rect.set(left, top, left + w, top + h);
        layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);

        GalleryState s = galleryState();
        Rect stored = s.rects.get(pos);
        if (stored == null) s.rects.put(pos, rect); else { stored.set(rect); rect = stored; }
        lastPosition = pos;
        firstPosition = pos;

        int viewLeft = getDecoratedLeft(view);
        int viewRight = getDecoratedRight(view);
        fillLeft(recycler, pos - 1, viewLeft, start - w);
        fillRight(recycler, pos + 1, viewRight, end + w);
    }

    /** QQ p2()：垂直首帧 */
    private void fillInitialVertical(RecyclerView.Recycler recycler, RecyclerView.State state) {
        removeAndRecycleAllViews(recycler);
        int start = orientationHelper().getStartAfterPadding();
        int end = orientationHelper().getEndAfterPadding();
        int pos = pendingScrollPosition;
        Rect rect = new Rect();
        int contentWidth = contentWidth();

        View view = recycler.getViewForPosition(pos);
        addView(view);
        measureChildWithMargins(view, 0, 0);
        int w = getDecoratedMeasuredWidth(view);
        int h = getDecoratedMeasuredHeight(view);
        int left = (int) (getPaddingLeft() + ((contentWidth - w) / 2.0f));
        int top = (int) (getPaddingTop() + ((contentHeight() - h) / 2.0f));
        rect.set(left, top, left + w, top + h);
        layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);

        GalleryState s = galleryState();
        Rect stored = s.rects.get(pos);
        if (stored == null) s.rects.put(pos, rect); else { stored.set(rect); rect = stored; }
        lastPosition = pos;
        firstPosition = pos;

        int viewTop = getDecoratedTop(view);
        int viewBottom = getDecoratedBottom(view);
        fillUp(recycler, pos - 1, viewTop, start - h);
        fillDown(recycler, pos + 1, viewBottom, end + h);
    }

    /** QQ i2()：水平首帧向左铺 */
    private void fillLeft(RecyclerView.Recycler recycler, int pos, int boundary, int limit) {
        Rect rect = new Rect();
        int contentHeight = contentHeight();
        while (pos >= 0 && boundary > limit) {
            View view = recycler.getViewForPosition(pos);
            addView(view, 0);
            measureChildWithMargins(view, 0, 0);
            int w = getDecoratedMeasuredWidth(view);
            int h = getDecoratedMeasuredHeight(view);
            int top = (int) (getPaddingTop() + ((contentHeight - h) / 2.0f));
            rect.set(boundary - w, top, boundary, top + h);
            layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
            boundary = rect.left;
            firstPosition = pos;
            storeRect(pos, rect);
            rect = new Rect();
            pos--;
        }
    }

    /** QQ j2()：水平首帧向右铺 */
    private void fillRight(RecyclerView.Recycler recycler, int pos, int boundary, int limit) {
        Rect rect = new Rect();
        int contentHeight = contentHeight();
        while (pos < getItemCount() && boundary < limit) {
            View view = recycler.getViewForPosition(pos);
            addView(view);
            measureChildWithMargins(view, 0, 0);
            int w = getDecoratedMeasuredWidth(view);
            int h = getDecoratedMeasuredHeight(view);
            int top = (int) (getPaddingTop() + ((contentHeight - h) / 2.0f));
            rect.set(boundary, top, boundary + w, top + h);
            layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
            boundary = rect.right;
            lastPosition = pos;
            storeRect(pos, rect);
            rect = new Rect();
            pos++;
        }
    }

    /** QQ k2()：垂直首帧向上铺 */
    private void fillUp(RecyclerView.Recycler recycler, int pos, int boundary, int limit) {
        Rect rect = new Rect();
        int contentWidth = contentWidth();
        while (pos >= 0 && boundary > limit) {
            View view = recycler.getViewForPosition(pos);
            addView(view, 0);
            measureChildWithMargins(view, 0, 0);
            int w = getDecoratedMeasuredWidth(view);
            int h = getDecoratedMeasuredHeight(view);
            int left = (int) (getPaddingLeft() + ((contentWidth - w) / 2.0f));
            rect.set(left, boundary - h, left + w, boundary);
            layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
            boundary = rect.top;
            firstPosition = pos;
            storeRect(pos, rect);
            rect = new Rect();
            pos--;
        }
    }

    /** QQ g2()：垂直首帧向下铺 */
    private void fillDown(RecyclerView.Recycler recycler, int pos, int boundary, int limit) {
        Rect rect = new Rect();
        int contentWidth = contentWidth();
        while (pos < getItemCount() && boundary < limit) {
            View view = recycler.getViewForPosition(pos);
            addView(view);
            measureChildWithMargins(view, 0, 0);
            int w = getDecoratedMeasuredWidth(view);
            int h = getDecoratedMeasuredHeight(view);
            int left = (int) (getPaddingLeft() + ((contentWidth - w) / 2.0f));
            rect.set(left, boundary, left + w, boundary + h);
            layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
            boundary = rect.bottom;
            lastPosition = pos;
            storeRect(pos, rect);
            rect = new Rect();
            pos++;
        }
    }

    private void storeRect(int pos, Rect rect) {
        GalleryState s = galleryState();
        Rect stored = s.rects.get(pos);
        if (stored == null) {
            s.rects.put(pos, new Rect(rect));
        } else {
            stored.set(rect);
        }
    }

    // ===================== 滚动 =====================

    @Override
    public int scrollHorizontallyBy(int dx, RecyclerView.Recycler recycler, RecyclerView.State state) {
        if (getChildCount() == 0 || dx == 0) return 0;

        int consumed = -dx; // QQ i3
        int center = (orientationHelper().getEndAfterPadding() - orientationHelper().getStartAfterPadding()) / 2
                + orientationHelper().getStartAfterPadding();
        if (dx > 0) {
            if (getPosition(getChildAt(getChildCount() - 1)) == getItemCount() - 1) {
                View last = getChildAt(getChildCount() - 1);
                int max = Math.max(0, Math.min(dx, ((last.getRight() - last.getLeft()) / 2 + last.getLeft()) - center));
                consumed = -max;
            }
        } else if (firstPosition == 0) {
            View first = getChildAt(0);
            int value = Math.min(0, Math.max(dx, ((first.getRight() - first.getLeft()) / 2 + first.getLeft()) - center));
            consumed = -value;
        }
        int offset = -consumed;
        galleryState().offset = offset;

        fillCover(recycler, state, offset);
        offsetChildrenHorizontal(consumed);
        return offset;
    }

    @Override
    public int scrollVerticallyBy(int dy, RecyclerView.Recycler recycler, RecyclerView.State state) {
        if (getChildCount() == 0 || dy == 0) return 0;

        int consumed = -dy;
        int center = (orientationHelper().getEndAfterPadding() - orientationHelper().getStartAfterPadding()) / 2
                + orientationHelper().getStartAfterPadding();
        if (dy > 0) {
            if (getPosition(getChildAt(getChildCount() - 1)) == getItemCount() - 1) {
                View last = getChildAt(getChildCount() - 1);
                int max = Math.max(0, Math.min(dy, ((last.getBottom() - last.getTop()) / 2 + last.getTop()) - center));
                consumed = -max;
            }
        } else if (firstPosition == 0) {
            View first = getChildAt(0);
            int value = Math.min(0, Math.max(dy, ((first.getBottom() - first.getTop()) / 2 + first.getTop()) - center));
            consumed = -value;
        }
        int offset = -consumed;
        galleryState().offset = offset;

        fillCover(recycler, state, offset);
        offsetChildrenVertical(consumed);
        return offset;
    }

    /** QQ h2()：滚动补位 + 变换 */
    private void fillCover(RecyclerView.Recycler recycler, RecyclerView.State state, int scrollOffset) {
        if (getItemCount() == 0) return;
        try {
            if (orientation == HORIZONTAL) {
                fillWithHorizontal(recycler, state, scrollOffset);
            } else {
                fillWithVertical(recycler, state, scrollOffset);
            }
        } catch (IndexOutOfBoundsException ignored) {
        }
        applyTransforms(scrollOffset);
    }

    /** QQ l2()：水平滚动回收/补位 */
    private void fillWithHorizontal(RecyclerView.Recycler recycler, RecyclerView.State state, int scrollOffset) {
        int start = orientationHelper().getStartAfterPadding();
        int end = orientationHelper().getEndAfterPadding();
        int extra = (end - start) * 2;

        if (getChildCount() > 0) {
            if (scrollOffset < 0) {
                for (int i = getChildCount() - 1; i >= 0; i--) {
                    View child = getChildAt(i);
                    if (getDecoratedLeft(child) - scrollOffset <= end + extra) break;
                    detachAndScrapView(child, recycler);
                    lastPosition--;
                }
            } else {
                int shift = 0;
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i + shift);
                    if (getDecoratedRight(child) - scrollOffset >= start - extra) break;
                    detachAndScrapView(child, recycler);
                    firstPosition++;
                    shift--;
                }
            }
        }

        int pos = firstPosition;
        if (scrollOffset < 0) {
            int boundary;
            if (getChildCount() > 0) {
                View firstChild = getChildAt(0);
                pos = getPosition(firstChild) - 1;
                boundary = getDecoratedLeft(firstChild);
            } else {
                boundary = -1;
            }
            for (int i = pos; i >= 0 && boundary > (start - extra) + scrollOffset; i--) {
                View view = recycler.getViewForPosition(i);
                addView(view, 0);
                measureChildWithMargins(view, 0, 0);
                int w = getDecoratedMeasuredWidth(view);
                int h = getDecoratedMeasuredHeight(view);
                if (w <= 0) return; // 防宽度 0 死循环
                int top = (int) (getPaddingTop() + ((contentHeight() - h) / 2.0f));
                Rect rect = new Rect(boundary - w, top, boundary, top + h);
                layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
                boundary = rect.left;
                firstPosition = i;
                storeRect(i, rect);
            }
            return;
        }

        int startPos;
        int boundary;
        if (getChildCount() != 0) {
            View lastChild = getChildAt(getChildCount() - 1);
            startPos = getPosition(lastChild) + 1;
            boundary = getDecoratedRight(lastChild);
        } else {
            startPos = pos;
            boundary = -1;
        }
        for (int i = startPos; i < getItemCount() && boundary < end + extra + scrollOffset; i++) {
            View view = recycler.getViewForPosition(i);
            addView(view);
            measureChildWithMargins(view, 0, 0);
            int w = getDecoratedMeasuredWidth(view);
            int h = getDecoratedMeasuredHeight(view);
            if (w <= 0) return;
            int top = (int) (getPaddingTop() + ((contentHeight() - h) / 2.0f));
            Rect rect = new Rect();
            if (boundary == -1 && startPos == 0) {
                int left = (int) (getPaddingLeft() + ((contentWidth() - w) / 2.0f));
                rect.set(left, top, left + w, top + h);
            } else {
                rect.set(boundary, top, boundary + w, top + h);
            }
            layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
            boundary = rect.right;
            lastPosition = i;
            storeRect(i, rect);
        }
    }

    /** QQ m2()：垂直滚动回收/补位 */
    private void fillWithVertical(RecyclerView.Recycler recycler, RecyclerView.State state, int scrollOffset) {
        int start = orientationHelper().getStartAfterPadding();
        int end = orientationHelper().getEndAfterPadding();
        int extra = (end - start) * 2;

        if (getChildCount() > 0) {
            if (scrollOffset < 0) {
                for (int i = getChildCount() - 1; i >= 0; i--) {
                    View child = getChildAt(i);
                    if (getDecoratedTop(child) - scrollOffset <= end + extra) break;
                    detachAndScrapView(child, recycler);
                    lastPosition--;
                }
            } else {
                int shift = 0;
                for (int i = 0; i < getChildCount(); i++) {
                    View child = getChildAt(i + shift);
                    if (getDecoratedBottom(child) - scrollOffset >= start - extra) break;
                    detachAndScrapView(child, recycler);
                    firstPosition++;
                    shift--;
                }
            }
        }

        int pos = firstPosition;
        if (scrollOffset < 0) {
            int boundary;
            if (getChildCount() > 0) {
                View firstChild = getChildAt(0);
                pos = getPosition(firstChild) - 1;
                boundary = getDecoratedTop(firstChild);
            } else {
                boundary = -1;
            }
            for (int i = pos; i >= 0 && boundary > (start - extra) + scrollOffset; i--) {
                View view = recycler.getViewForPosition(i);
                addView(view, 0);
                measureChildWithMargins(view, 0, 0);
                int w = getDecoratedMeasuredWidth(view);
                int h = getDecoratedMeasuredHeight(view);
                if (h <= 0) return;
                int left = (int) (getPaddingLeft() + ((contentWidth() - w) / 2.0f));
                Rect rect = new Rect(left, boundary - h, left + w, boundary);
                layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
                boundary = rect.top;
                firstPosition = i;
                storeRect(i, rect);
            }
            return;
        }

        int startPos;
        int boundary;
        if (getChildCount() != 0) {
            View lastChild = getChildAt(getChildCount() - 1);
            startPos = getPosition(lastChild) + 1;
            boundary = getDecoratedBottom(lastChild);
        } else {
            startPos = pos;
            boundary = -1;
        }
        for (int i = startPos; i < getItemCount() && boundary < end + extra + scrollOffset; i++) {
            View view = recycler.getViewForPosition(i);
            addView(view);
            measureChildWithMargins(view, 0, 0);
            int w = getDecoratedMeasuredWidth(view);
            int h = getDecoratedMeasuredHeight(view);
            if (h <= 0) return;
            int left = (int) (getPaddingLeft() + ((contentWidth() - w) / 2.0f));
            Rect rect = new Rect();
            if (boundary == -1 && startPos == 0) {
                int top = (int) (getPaddingTop() + ((contentHeight() - h) / 2.0f));
                rect.set(left, top, left + w, top + h);
            } else {
                rect.set(left, boundary, left + w, boundary + h);
            }
            layoutDecorated(view, rect.left, rect.top, rect.right, rect.bottom);
            boundary = rect.bottom;
            lastPosition = i;
            storeRect(i, rect);
        }
    }

    // ===================== 3D 变换 =====================

    /** QQ d2()：子项中心 - 容器中心（未考虑滚动位移前） */
    private int distanceToCenter(View view, float scrollOffset) {
        OrientationHelper helper = orientationHelper();
        int center = ((helper.getEndAfterPadding() - helper.getStartAfterPadding()) / 2) + helper.getStartAfterPadding();
        return orientation == HORIZONTAL
                ? (int) (((view.getWidth() / 2.0f) - scrollOffset) + view.getLeft()) - center
                : (int) (((view.getHeight() / 2.0f) - scrollOffset) + view.getTop()) - center;
    }

    /** QQ f2()：距离按子项尺寸归一化 */
    private float fractionOf(View view, float scrollOffset) {
        int size = orientation == HORIZONTAL ? view.getWidth() : view.getHeight();
        if (size <= 0) return 0f;
        return distanceToCenter(view, scrollOffset) * 1.0f / size;
    }

    private void applyTransforms(int scrollOffset) {
        if (itemTransformer == null || getChildCount() == 0) return;
        for (int i = 0; i < getChildCount(); i++) {
            View child = getChildAt(i);
            if (child == null || child.getWidth() <= 0 || child.getHeight() <= 0) continue;
            itemTransformer.transform(this, child, fractionOf(child, scrollOffset));
        }
    }

    // ===================== 平滑滚动 =====================

    @Override
    public void smoothScrollToPosition(@NonNull RecyclerView rv, @NonNull RecyclerView.State state, int position) {
        GallerySmoothScroller scroller = new GallerySmoothScroller(rv.getContext());
        scroller.setTargetPosition(position);
        startSmoothScroll(scroller);
    }

    /** 滚动方向（QQ e2()） */
    private int directionOf(int targetPosition) {
        return (getChildCount() != 0 && targetPosition >= firstPosition) ? 1 : -1;
    }

    @Override
    public PointF computeScrollVectorForPosition(int targetPosition) {
        if (getChildCount() == 0) return null;
        int direction = directionOf(targetPosition);
        PointF vector = new PointF();
        if (orientation == HORIZONTAL) {
            vector.x = direction;
            vector.y = 0f;
        } else {
            vector.x = 0f;
            vector.y = direction;
        }
        return vector;
    }

    private class GallerySmoothScroller extends LinearSmoothScroller {
        GallerySmoothScroller(Context context) {
            super(context);
        }

        /** QQ D()：把目标项中心对齐容器中心的 dx */
        @Override
        public int calculateDxToMakeVisible(View view, int snapPreference) {
            RecyclerView.LayoutManager lm = getLayoutManager();
            if (lm == null || !lm.canScrollHorizontally()) return 0;
            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) view.getLayoutParams();
            int left = lm.getDecoratedLeft(view) - lp.leftMargin;
            int right = lm.getDecoratedRight(view) + lp.rightMargin;
            return (int) (((lm.getWidth() - lm.getPaddingRight() - lm.getPaddingLeft()) / 2.0f))
                    - (left + (int) ((right - left) / 2.0f));
        }

        /** QQ E()：把目标项中心对齐容器中心的 dy */
        @Override
        public int calculateDyToMakeVisible(View view, int snapPreference) {
            RecyclerView.LayoutManager lm = getLayoutManager();
            if (lm == null || !lm.canScrollVertically()) return 0;
            RecyclerView.LayoutParams lp = (RecyclerView.LayoutParams) view.getLayoutParams();
            int top = lm.getDecoratedTop(view) - lp.topMargin;
            int bottom = lm.getDecoratedBottom(view) + lp.bottomMargin;
            return (int) (((lm.getHeight() - lm.getPaddingBottom() - lm.getPaddingTop()) / 2.0f))
                    - (top + (int) ((bottom - top) / 2.0f));
        }

        @Override
        public void onTargetFound(View targetView, RecyclerView.State state, Action action) {
            int dx = calculateDxToMakeVisible(targetView, getHorizontalSnapPreference());
            int dy = calculateDyToMakeVisible(targetView, getVerticalSnapPreference());
            int time = calculateTimeForDeceleration((int) Math.sqrt(dx * dx + dy * dy));
            if (time > 0) {
                action.update(-dx, -dy, time, mDecelerateInterpolator);
            }
        }
    }

    // ===================== 滚动监听（选中回调） =====================

    private class InnerScrollListener extends RecyclerView.OnScrollListener {
        int scrollState;
        boolean scrolledSinceIdle;

        @Override
        public void onScrollStateChanged(@NonNull RecyclerView rv, int newState) {
            super.onScrollStateChanged(rv, newState);
            this.scrollState = newState;
            if (newState == RecyclerView.SCROLL_STATE_IDLE) {
                View snap = snapHelper.findSnapView(rv.getLayoutManager());
                if (snap == null) return;
                int pos = rv.getLayoutManager().getPosition(snap);
                if (pos == selectedPosition) {
                    if (callbackInFling || onItemSelectedListener == null || !scrolledSinceIdle) return;
                    scrolledSinceIdle = false;
                    onItemSelectedListener.onItemSelected(rv, snap, selectedPosition);
                } else {
                    if (selectedView != null) selectedView.setSelected(false);
                    selectedView = snap;
                    snap.setSelected(true);
                    selectedPosition = pos;
                    if (onItemSelectedListener != null) {
                        onItemSelectedListener.onItemSelected(rv, snap, selectedPosition);
                    }
                }
            }
        }

        @Override
        public void onScrolled(@NonNull RecyclerView rv, int dx, int dy) {
            super.onScrolled(rv, dx, dy);
            View snap = snapHelper.findSnapView(rv.getLayoutManager());
            if (snap == null) return;
            int pos = rv.getLayoutManager().getPosition(snap);
            if (pos == selectedPosition) return;
            if (selectedView != null) selectedView.setSelected(false);
            selectedView = snap;
            snap.setSelected(true);
            selectedPosition = pos;
            if (!callbackInFling && scrollState != RecyclerView.SCROLL_STATE_IDLE) {
                scrolledSinceIdle = true;
            } else if (onItemSelectedListener != null) {
                onItemSelectedListener.onItemSelected(rv, snap, selectedPosition);
            }
        }
    }

    // ===================== 尺寸辅助 =====================

    private OrientationHelper orientationHelper() {
        if (orientation == HORIZONTAL) {
            if (horizontalHelper == null) horizontalHelper = OrientationHelper.createHorizontalHelper(this);
            return horizontalHelper;
        }
        if (verticalHelper == null) verticalHelper = OrientationHelper.createVerticalHelper(this);
        return verticalHelper;
    }

    private int contentWidth() {
        return (getWidth() - getPaddingRight()) - getPaddingLeft();
    }

    private int contentHeight() {
        return (getHeight() - getPaddingBottom()) - getPaddingTop();
    }

    private GalleryState galleryState() {
        if (galleryState == null) galleryState = new GalleryState();
        return galleryState;
    }
}
