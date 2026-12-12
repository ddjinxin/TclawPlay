package com.jingxin.jingxinmusic.ui;

import android.content.Context;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.os.Handler;
import android.os.Looper;
import android.text.Editable;
import android.text.TextUtils;
import android.text.TextWatcher;
import android.util.DisplayMetrics;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupWindow;
import android.widget.ScrollView;
import android.widget.TextView;

import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.Playlist;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.util.CompatUtil;
import com.jingxin.jingxinmusic.util.PlaylistManager;
import com.jingxin.jingxinmusic.util.ThemeColors;

import java.util.ArrayList;
import java.util.List;

/**
 * 「添加到歌单」公共弹窗构件（播放页长按页面区域触发）
 *
 * 视觉规格与首页歌单弹窗一致：双层背景（昼 90% 浅白 / 夜 90% 黑 + 封面主色动态渐变 60% 渗透）、
 * 左直角右圆角、标题与选中 Tab 同色、等宽圆角选项；已含该歌 / 电台↔音乐类型不符的歌单隐藏，
 * 末尾「新建歌单并加入」。弹窗显示中日夜切换由 {@link Panel#refreshTheme(boolean)} 原地换肤。
 */
public final class PlaylistPopupUI {

    private PlaylistPopupUI() {}

    /** 已展示的弹窗句柄：持有容器引用，供日夜切换原地刷新（不重建视图） */
    public static final class Panel {
        public final PopupWindow popup;
        private final LinearLayout container;
        private final float sf;
        private final float density;
        private boolean night;

        Panel(PopupWindow popup, LinearLayout container, float sf, float density, boolean night) {
            this.popup = popup;
            this.container = container;
            this.sf = sf;
            this.density = density;
            this.night = night;
        }

        public boolean isShowing() {
            return popup.isShowing();
        }

        public void dismiss() {
            popup.dismiss();
        }

        /** 日夜切换：容器底/标题/选项/输入框原地换色（与首页同套刷新逻辑） */
        public void refreshTheme(boolean night) {
            if (night == this.night) return;
            this.night = night;
            container.setBackground(background(density, sf, night));
            refreshChildren(container, night);
        }

        private void refreshChildren(ViewGroup group, boolean night) {
            for (int i = 0; i < group.getChildCount(); i++) {
                View c = group.getChildAt(i);
                if (c instanceof EditText) {
                    EditText et = (EditText) c;
                    et.setTextColor(night ? 0xFFFFFFFF : 0xFF303030);
                    et.setHintTextColor(night ? 0x80FFFFFF : 0x80303030);
                } else if (c instanceof OptionItem) {
                    refreshOption((OptionItem) c, night);
                } else if (c instanceof TitleView) {
                    ((TextView) c).setTextColor(titleColor(night));
                } else if (c instanceof ViewGroup) {
                    refreshRows((ViewGroup) c, night); // 列表 / 输入卡按钮行 / Tab 行
                } else if (c instanceof TextView) {
                    ((TextView) c).setTextColor(normalTextColor(night)); // 加载/空态/按钮等普通文本
                }
            }
        }

        private void refreshRows(ViewGroup row, boolean night) {
            for (int i = 0; i < row.getChildCount(); i++) {
                View c = row.getChildAt(i);
                if (c instanceof OptionItem) {
                    refreshOption((OptionItem) c, night);
                } else if (c instanceof TabView) {
                    styleTab((TabView) c, night, titleColor(night));
                } else if (c instanceof ViewGroup) {
                    refreshRows((ViewGroup) c, night);
                } else if (c instanceof TextView) {
                    ((TextView) c).setTextColor(normalTextColor(night));
                }
            }
        }

        private void refreshOption(OptionItem item, boolean night) {
            styleItem(item, density, sf, night, item.state, titleColor(night));
        }
    }

    /** 标题视图：换肤只刷这一类，避免误刷列表内普通文本 */
    static final class TitleView extends TextView {
        TitleView(Context ctx) { super(ctx); }
    }

    /** 选项视图：记录三态，供换肤按态重绘 */
    static final class OptionItem extends TextView {
        int state;
        OptionItem(Context ctx) { super(ctx); }
    }

    /** 顶部 Tab 视图：代替标题，记录选中态与底部指示条，供换肤重绘 */
    static final class TabView extends TextView {
        boolean selected;
        View line;
        TabView(Context ctx) { super(ctx); }
    }

    /** Tab 点击回调 */
    public interface TabListener { void onSelect(int index); }

    /** 选项三态：普通 / 选中（与标题同色） / 禁用 */
    public static final int STATE_NORMAL = 0;
    public static final int STATE_SELECTED = 1;
    public static final int STATE_DISABLED = 2;

    /** 普通文本色（选项/加载/空态） */
    public static int normalTextColor(boolean night) {
        return night ? 0xFFE8E8E8 : 0xFF303030;
    }

    /** 选项三态样式：普通灰底 / 选中=标题同色文字+描边 / 禁用暗灰 */
    static void styleItem(TextView item, float density, float sf, boolean night, int state, int accent) {
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(10 * density * sf);
        if (state == STATE_DISABLED) {
            bg.setColor(night ? 0x402A2A2A : 0x40FFFFFF);
            item.setTextColor(night ? 0x66FFFFFF : 0x66303030);
        } else if (state == STATE_SELECTED) {
            bg.setColor(Color.argb(0x30, Color.red(accent), Color.green(accent), Color.blue(accent)));
            bg.setStroke((int) Math.max(1f, 1.5f * density * sf),
                    Color.argb(0xB4, Color.red(accent), Color.green(accent), Color.blue(accent)));
            item.setTextColor(accent);
        } else {
            bg.setColor(night ? 0x99323232 : 0x99FFFFFF);
            item.setTextColor(normalTextColor(night));
        }
        item.setBackground(bg);
    }

    /** Tab 样式：选中=标题同色文字+底部指示条，未选=普通文本色（随日夜重绘） */
    static void styleTab(TabView tab, boolean night, int accent) {
        tab.setTextColor(tab.selected ? accent : normalTextColor(night));
        if (tab.line != null) {
            GradientDrawable lg = new GradientDrawable();
            lg.setCornerRadius(tab.line.getLayoutParams().height / 2f);
            lg.setColor(tab.selected ? accent : Color.TRANSPARENT);
            tab.line.setBackground(lg);
        }
    }

    /**
     * 顶部 Tab 行（代替弹窗标题）：双页签，选中态沿用标题色 + 底部指示条，点击回调切页
     */
    public static LinearLayout tabBar(Context ctx, String[] labels, int selected, float sf, boolean night,
                                      TabListener listener) {
        float density = ctx.getResources().getDisplayMetrics().density;
        int accent = titleColor(night);
        LinearLayout row = new LinearLayout(ctx);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for (int i = 0; i < labels.length; i++) {
            TabView tab = new TabView(ctx);
            tab.selected = i == selected;
            tab.setText(labels[i]);
            tab.setSingleLine(true);
            tab.setGravity(Gravity.CENTER);
            tab.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18 * density * sf);
            tab.setPadding((int) (20 * density * sf), (int) (2 * density * sf),
                    (int) (20 * density * sf), (int) (8 * density * sf));
            tab.setFocusable(true);
            CompatUtil.setForegroundCompat(tab, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));

            LinearLayout column = new LinearLayout(ctx);
            column.setOrientation(LinearLayout.VERTICAL);
            column.setGravity(Gravity.CENTER_HORIZONTAL);
            column.addView(tab, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT));
            View line = new View(ctx);
            tab.line = line;
            column.addView(line, new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, Math.max(2, (int) (2 * density * sf))));
            styleTab(tab, night, accent);

            final int pick = i;
            tab.setOnClickListener(v -> { if (listener != null) listener.onSelect(pick); });

            LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
            colLp.setMargins((int) (4 * density * sf), 0, (int) (4 * density * sf), (int) (10 * density * sf));
            row.addView(column, colLp);
        }
        return row;
    }

    // ==================== 对外入口 ====================

    /**
     * 展示「添加到歌单」弹窗（贴左垂直居中）
     * @param onCreateNew 点「新建歌单并加入」回调（弹窗已先关闭）
     */
    public static Panel showAdd(Context ctx, View anchor, Song song, boolean night, Runnable onCreateNew) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final boolean songIsRadio = song.sourceType == Song.SOURCE_RADIO;

        List<Playlist> visible = new ArrayList<>();
        for (Playlist pl : PlaylistManager.loadAll(ctx)) {
            boolean contains = false;
            boolean typeMismatch = false;
            for (Song s : PlaylistManager.loadSongs(ctx, pl.id)) {
                if (song.songKey().equals(s.songKey())) contains = true;
                if ((s.sourceType == Song.SOURCE_RADIO) != songIsRadio) typeMismatch = true;
            }
            if (typeMismatch || contains) continue; // 已含/类型不符直接隐藏
            visible.add(pl);
        }

        float sf = scale(ctx);
        int titleColor = titleColor(night);
        LinearLayout container = container(ctx, "添加到歌单", sf, night, titleColor);
        LinearLayout list = new LinearLayout(ctx);
        list.setOrientation(LinearLayout.VERTICAL);

        final PopupWindow popup = new PopupWindow();
        for (final Playlist pl : visible) {
            list.addView(item(ctx, pl.name, sf, night, v -> {
                popup.dismiss();
                boolean ok = PlaylistManager.addSong(ctx, pl.id, song);
                android.widget.Toast.makeText(ctx,
                        ok ? "已添加到《" + pl.name + "》" : "已在《" + pl.name + "》中",
                        android.widget.Toast.LENGTH_SHORT).show();
            }));
        }
        list.addView(item(ctx, "新建歌单并加入", sf, night, v -> {
            popup.dismiss();
            if (onCreateNew != null) onCreateNew.run();
        }));
        equalize(list);

        return showListPanel(ctx, anchor, popup, container, list, sf, night,
                (int) (dm.heightPixels * 0.80f));
    }

    /** 展示「新建歌单」输入卡（含初始歌曲则创建后直接加入）；弹窗规格同首页输入卡 */
    public static Panel showCreate(Context ctx, View anchor, Song initialSong, boolean night,
                                   Runnable onCreated) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        float density = dm.density;
        final PopupWindow popup = new PopupWindow();
        final EditText input = new EditText(ctx);
        LinearLayout card = inputCard(ctx, "新建歌单", "歌单名称", null, input,
                "取消", popup::dismiss, "创建", () -> {
                    popup.dismiss();
                    String name = input.getText().toString().trim();
                    Playlist pl = PlaylistManager.create(ctx, name);
                    if (pl == null) {
                        android.widget.Toast.makeText(ctx, "名称不能为空",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (initialSong != null) {
                        PlaylistManager.addSong(ctx, pl.id, initialSong);
                        android.widget.Toast.makeText(ctx,
                                "已创建《" + pl.name + "》并加入「" + initialSong.title + "」",
                                android.widget.Toast.LENGTH_SHORT).show();
                    } else {
                        android.widget.Toast.makeText(ctx, "已创建《" + pl.name + "》",
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                    if (onCreated != null) onCreated.run();
                }, night, titleColor(night));

        int minEdge = Math.min(dm.widthPixels, dm.heightPixels);
        int width = Math.max((int) (minEdge * 0.42f), (int) (280 * density));
        int fw = floatWidthPx();
        if (fw > 0) width = Math.min(width, fw - (int) (32 * density));
        popup.setContentView(card);
        popup.setWidth(width);
        popup.setHeight(LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setFocusable(true);
        popup.setOutsideTouchable(true);
        if (android.os.Build.VERSION.SDK_INT <= 22) {
            popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        if (anchor != null) {
            showPopupSafe(popup, anchor, Gravity.START | Gravity.CENTER_VERTICAL, 0, 0);
        }
        return new Panel(popup, card, 1f, density, night);
    }

    /** 通用单列弹窗：列表装入限高 ScrollView → 贴左垂直居中展示；返回句柄供日夜换肤 */
    public static Panel showListPanel(Context ctx, View anchor, PopupWindow popup, LinearLayout container,
                                      LinearLayout list, float sf, boolean night, int maxListH) {
        // 乐酷悬浮态：限高按悬浮窗算（弹窗是子窗口，超高会溢出到桌面）
        int fh = floatHeightPx();
        if (fh > 0) maxListH = Math.min(maxListH, (int) (fh * 0.85f));
        int width = attachList(ctx, container, list, sf, maxListH);
        float density = ctx.getResources().getDisplayMetrics().density;
        configure(popup, container, width, density, sf);
        if (anchor != null) {
            showPopupSafe(popup, anchor, Gravity.START | Gravity.CENTER_VERTICAL, 0, 0);
        }
        return new Panel(popup, container, sf, density, night);
    }

    // ==================== 回收式列表（大列表专用，行复用防主线程卡顿） ====================

    /** 行数据：文本 + 三态 + 点击回调（当前播放/播放历史等长列表用） */
    public static final class RowSpec {
        public final String text;
        public final int state;
        public final View.OnClickListener onClick;

        public RowSpec(String text, int state, View.OnClickListener onClick) {
            this.text = text;
            this.state = state;
            this.onClick = onClick;
        }
    }

    /**
     * 回收式列表弹窗：大列表走 ListView 行复用，打开成本 O(可见行数) 而非 O(全队列)。
     * 宽度由全部行文本的 Paint 纯测量取最大（微秒级/行）——避免 ListView wrap_content
     * 触发全量 measure 的大型弹窗老坑；限高用行高估算，超限固定限高、不满则按估算高。
     */
    public static Panel showRecyclerList(Context ctx, View anchor, PopupWindow popup, LinearLayout container,
                                         final List<RowSpec> rows, final float sf, final boolean night,
                                         int maxListH) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        final float density = dm.density;
        int fh = floatHeightPx();
        if (fh > 0) maxListH = Math.min(maxListH, (int) (fh * 0.85f));

        // 行宽 = 最长文本 + 左右 padding（与 item 同规格），封顶 maxItemWidth
        Paint paint = new Paint();
        paint.setTextSize(16 * density * sf);
        int textW = 0;
        for (RowSpec r : rows) {
            textW = Math.max(textW, (int) Math.ceil(paint.measureText(r.text)));
        }
        int avail = maxItemWidth(ctx, sf);
        int rowW = Math.min(textW + (int) (40 * density * sf), avail);
        int width = Math.min(Math.max(container.getMinimumWidth(),
                rowW + (int) (20 * density * sf)), maxWidth(ctx));

        final ListView lv = new ListView(ctx);
        lv.setDivider(new ColorDrawable(Color.TRANSPARENT));
        lv.setDividerHeight((int) (6 * density * sf)); // 模拟原选项 4+4 垂直 margin 间隔
        lv.setOverScrollMode(View.OVER_SCROLL_NEVER);
        lv.setAdapter(new BaseAdapter() {
            @Override public int getCount() { return rows.size(); }
            @Override public Object getItem(int position) { return rows.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override public View getView(int position, View convertView, ViewGroup parent) {
                return rowView(ctx, convertView instanceof OptionItem
                        ? (OptionItem) convertView : null, rows.get(position), sf, night);
            }
        });

        // 行高估算（文本 1.4 倍 + 上下 padding）× 行数：ListView 不能给 wrap_content（会全量测所有行）
        int rowH = (int) Math.ceil(16 * density * sf * 1.4f) + (int) (28 * density * sf) + lv.getDividerHeight();
        int est = rowH * rows.size();
        int maxScrollH = maxListH - (int) ((18 * 1.6f + 12 + 20) * density * sf);
        container.addView(lv, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, Math.min(est, Math.max(1, maxScrollH))));

        configure(popup, container, width, density, sf);
        if (anchor != null) {
            showPopupSafe(popup, anchor, Gravity.START | Gravity.CENTER_VERTICAL, 0, 0);
        }
        return new Panel(popup, container, sf, density, night);
    }

    /** 回收行视图：复用实例只改文本/态/监听；换肤走 Panel 对可见行的原地重绘 + 复用时的全量重设 */
    static View rowView(Context ctx, OptionItem row, RowSpec spec, float sf, boolean night) {
        if (row == null) {
            row = new OptionItem(ctx);
            float density = ctx.getResources().getDisplayMetrics().density;
            row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
            row.setSingleLine(true);
            row.setEllipsize(TextUtils.TruncateAt.END);
            row.setPadding((int) (20 * density * sf), (int) (14 * density * sf),
                    (int) (20 * density * sf), (int) (14 * density * sf));
            row.setFocusable(true);
            CompatUtil.setForegroundCompat(row, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));
        }
        row.state = spec.state;
        row.setText(spec.text);
        row.setTextSize(TypedValue.COMPLEX_UNIT_PX,
                16 * ctx.getResources().getDisplayMetrics().density * sf);
        styleItem(row, ctx.getResources().getDisplayMetrics().density, sf, night, spec.state, titleColor(night));
        row.setOnClickListener(spec.state != STATE_DISABLED ? spec.onClick : null);
        return row;
    }

    // ==================== 乐酷悬浮态适配（安全出口 + 尺寸基准） ====================

    /** 主线程调度器：悬浮过渡期锚点未就绪时按帧重试 */
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    /** 弹窗显示代次：新请求作废旧重试（过渡期连续开面板后开者胜，防叠双窗） */
    private static int showGen = 0;

    /** 乐酷悬浮窗口宽（px）；未悬浮返回 0 */
    public static int floatWidthPx() {
        return com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().isFloating()
                ? com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth()
                : 0;
    }

    /** 乐酷悬浮窗口高（px）；未悬浮返回 0 */
    public static int floatHeightPx() {
        return com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().isFloating()
                ? com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight()
                : 0;
    }

    /**
     * 弹窗安全出口。
     * 乐酷悬浮过渡期（fragment_container 被 removeView→重新 addView、Activity 重建重挂），
     * anchor 的 windowToken 短暂为 null——PopupWindow 拿不到 token 会退化为整屏坐标系，
     * 弹窗从桌面左缘起排（用户反馈的遮挡问题）。这里悬浮态优先锚到悬浮窗宿主
     * （覆盖窗口本身，token 恒有效，定位/居中均在悬浮区坐标系）；宿主未就绪则按帧重试，
     * 由代次号作废过期重试。普通模式锚 anchor 本身，行为与旧 showAtLocation 完全一致。
     */
    public static void showPopupSafe(PopupWindow popup, View anchor, int gravity, int x, int y) {
        final int gen = ++showGen;
        showImpl(popup, anchor, gravity, x, y, gen, 10);
    }

    private static void showImpl(final PopupWindow popup, final View anchor,
                                 final int gravity, final int x, final int y, final int gen,
                                 final int retries) {
        View target = bestAnchor(anchor);
        if (target != null) {
            popup.showAtLocation(target, gravity, x, y);
            return;
        }
        if (retries <= 0) {
            // 兑底退回旧行为：普通模式理论走不到这；悬浮异常态放弃本次，用户重点一次即可
            if (!com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().isFloating()
                    && anchor != null) {
                popup.showAtLocation(anchor, gravity, x, y);
            }
            return;
        }
        MAIN.postDelayed(new Runnable() {
            @Override
            public void run() {
                if (gen != showGen || popup.isShowing()) return; // 已被更新请求取代/已关
                showImpl(popup, anchor, gravity, x, y, gen, retries - 1);
            }
        }, 50);
    }

    /** 选取可靠锚点：悬浮态锚悬浮窗宿主（fragment 视图过渡期不可信）；普通态锚 anchor */
    private static View bestAnchor(View anchor) {
        com.jingxin.jingxinmusic.floatwindow.LecoFloatManager fm =
                com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance();
        if (fm.isFloating()) {
            return fm.getFloatHostView(); // 未挂载时 null：等下一轮
        }
        return (anchor != null && anchor.isAttachedToWindow()) ? anchor : null;
    }

    /** 把已有内容视图包成可换肤句柄（自定义结构弹窗用） */
    public static Panel panel(PopupWindow popup, LinearLayout container, float sf, float density, boolean night) {
        return new Panel(popup, container, sf, density, night);
    }

    // ==================== 视觉构件（与首页同规格） ====================

    /** 缩放系数：竖屏 0.0188 / 横屏 0.03 屏高锚点，基准 16sp；所有弹窗共用同一字号（超高内容交给列表滚动）。
     *  乐酷悬浮态按悬浮窗高度计算，弹窗尺寸不超出悬浮区（下限 1 保证可读） */
    public static float scale(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int viewH = dm.heightPixels;
        int fh = floatHeightPx();
        if (fh > 0) viewH = fh;
        float basePx = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, 16, dm);
        boolean landscape = dm.widthPixels > dm.heightPixels * 1.2f;
        return Math.max(1f, viewH * (landscape ? 0.03f : 0.0188f) / basePx);
    }

    /** 标题色：与首页选中 Tab 同算法（动态主色查表 / 动态无主色 / 静态主题） */
    public static int titleColor(boolean night) {
        boolean dynamic = ThemeColors.getStyleIndex() == 0;
        if (dynamic && ThemeColors.getRawDominantColor() != -1) {
            return com.jingxin.jingxinmusic.util.MagicColor.mapColor(
                    ThemeColors.getRawDominantColor(), night);
        }
        if (dynamic) return night ? 0xFFFFFFFF : 0xFF222222;
        return night ? ThemeColors.nightTabActive() : ThemeColors.dayTabActive();
    }

    /** 双层背景：底层昼 90% 浅白 / 夜 90% 黑，顶层封面主色渐变 60% 渗透 */
    public static LayerDrawable background(float density, float sf, boolean night) {
        float r = 16 * density * sf;
        GradientDrawable base = new GradientDrawable();
        base.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        base.setColor(night ? 0xE6101010 : 0xE6F2F2F0);
        int dominant = ThemeColors.getDominantColor();
        GradientDrawable grad = (dominant != -1)
                ? ThemeColors.bgGradientDynamic(night, dominant)
                : ThemeColors.bgGradient(night);
        grad.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        grad.setAlpha(153);
        return new LayerDrawable(new android.graphics.drawable.Drawable[]{base, grad});
    }

    /** 面板容器：左直角右圆角、pad10、标题钉顶；最小宽度保证标题完整显示 */
    public static LinearLayout container(Context ctx, String titleText, float sf, boolean night,
                                         int titleColor) {
        float density = ctx.getResources().getDisplayMetrics().density;
        TitleView title = new TitleView(ctx);
        title.setText(titleText);
        title.setTextColor(titleColor);
        title.setTextSize(TypedValue.COMPLEX_UNIT_PX, 18 * density * sf);
        title.setGravity(Gravity.CENTER);
        title.setSingleLine(true);
        title.setPadding(0, 0, 0, (int) (12 * density * sf));
        return containerWithHeader(ctx, title, sf, night);
    }

    /** 面板容器（自定义头部：标题或顶部 Tab 行）：左直角右圆角、pad10、头部钉顶 */
    public static LinearLayout containerWithHeader(Context ctx, View header, float sf, boolean night) {
        float density = ctx.getResources().getDisplayMetrics().density;
        LinearLayout container = new LinearLayout(ctx);
        container.setOrientation(LinearLayout.VERTICAL);
        container.setPadding(
                (int) (10 * density * sf), (int) (10 * density * sf),
                (int) (10 * density * sf), (int) (10 * density * sf));
        container.setBackground(background(density, sf, night));
        container.addView(header, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        header.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        container.setMinimumWidth(header.getMeasuredWidth() + (int) (20 * density * sf));
        return container;
    }

    /** 单列选项（普通态）：自适应文字宽度、等宽对齐、单行不折行 */
    public static TextView item(Context ctx, String text, float sf, boolean night,
                                View.OnClickListener onClick) {
        return item(ctx, text, sf, night, STATE_NORMAL, titleColor(night), onClick);
    }

    /**
     * 单列选项（三态）：选中=与标题同色描边高亮，禁用=暗灰不可点；
     * 文本超可用宽时自动缩小字号单行适配（不折行不省略）
     */
    public static TextView item(Context ctx, String text, float sf, boolean night, int state,
                                int accent, View.OnClickListener onClick) {
        TextView it = itemBase(ctx, text, sf, night, state, accent, onClick);
        // 自适应：字号按 最大可用宽/自然全宽 收缩（下限 0.6，过小不再压）；Tag 保持 int 供 equalize 使用
        int natural = (Integer) it.getTag();
        int avail = maxItemWidth(ctx, sf);
        if (natural > avail && natural > 0) {
            float ratio = Math.max(0.6f, avail / (float) natural);
            float basePx = 16 * ctx.getResources().getDisplayMetrics().density * sf;
            it.setTextSize(TypedValue.COMPLEX_UNIT_PX, basePx * ratio);
            // 缩放后重测，确认单行可容纳（Tag 存实际量宽）
            it.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            it.setTag(Math.min(avail, it.getMeasuredWidth()));
        }
        return equalized(it, maxItemWidth(ctx, sf));
    }

    static TextView itemBase(Context ctx, String text, float sf, boolean night, int state,
                             int accent, View.OnClickListener onClick) {
        float density = ctx.getResources().getDisplayMetrics().density;
        OptionItem item = new OptionItem(ctx);
        item.state = state;
        item.setText(text);
        item.setTextSize(TypedValue.COMPLEX_UNIT_PX, 16 * density * sf);
        item.setGravity(Gravity.START | Gravity.CENTER_VERTICAL); // 列表条目文字居左
        item.setSingleLine(true);
        item.setPadding(
                (int) (20 * density * sf), (int) (14 * density * sf),
                (int) (20 * density * sf), (int) (14 * density * sf));
        item.setFocusable(true);
        CompatUtil.setForegroundCompat(item, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));
        styleItem(item, density, sf, night, state, accent);

        item.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        item.setTag(item.getMeasuredWidth());
        int natural = item.getMeasuredWidth() > 0 ? item.getMeasuredWidth() : (int) (140 * density * sf);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                natural, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (6 * density * sf), (int) (4 * density * sf),
                (int) (6 * density * sf), (int) (4 * density * sf));
        item.setLayoutParams(lp);
        if (state != STATE_DISABLED) item.setOnClickListener(onClick);
        return item;
    }

    /** 单个选项按可用宽重设宽（供显式设定宽度的调用方；文本已随 item() 自适应） */
    static TextView equalized(TextView item, int maxW) {
        int target = Math.min((Integer) item.getTag(), maxW);
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) item.getLayoutParams();
        lp.width = target;
        item.setLayoutParams(lp);
        return item;
    }
    /** 全部选项拉齐为最宽项（上限=统一最大宽：横 1/3、竖 1/2） */
    public static void equalize(LinearLayout list) { equalize(list, 0); }

    /** 等宽对齐；maxWidth>0 时限制最大项宽（超长文本由 item() 字号自适应兼容） */
    public static void equalize(LinearLayout list, int maxWidth) {
        int max = 0;
        for (int i = 0; i < list.getChildCount(); i++) {
            Object tag = list.getChildAt(i).getTag();
            if (tag instanceof Integer) max = Math.max(max, (Integer) tag);
        }
        if (max <= 0) return;
        if (maxWidth > 0 && max > maxWidth) max = maxWidth;
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            if (!(c.getTag() instanceof Integer)) continue;
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) c.getLayoutParams();
            lp.width = max;
            c.setLayoutParams(lp);
        }
    }

    /** 弹窗宽度=标题宽与列表自然宽取大（随内容变化）；上限：横屏 1/3 页宽、竖屏 1/2 页宽 */
    public static int panelWidth(Context ctx, LinearLayout container, LinearLayout list, float sf) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int pad = (int) (20 * dm.density * sf);
        int need = container.getMinimumWidth();
        if (list != null) {
            list.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            need = Math.max(need, list.getMeasuredWidth() + pad);
        }
        return Math.min(need, maxWidth(ctx));
    }

    /** 弹窗最大宽：横屏（宽>1.2×高）= 1/3 屏宽；竖屏 = 1/2 屏宽。
     *  乐酷悬浮态以悬浮窗宽为基准，弹窗不得宽过悬浮区（子窗口溢出会画到桌面上） */
    public static int maxWidth(Context ctx) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        int base = dm.widthPixels;
        int fw = floatWidthPx();
        if (fw > 0) base = fw;
        return dm.widthPixels > dm.heightPixels * 1.2f
                ? base / 3 : base / 2;
    }

    /** 选项可用最大宽（=弹窗最大宽 - 容器左右 padding - 项左右 margin），供 equalize 限宽 */
    public static int maxItemWidth(Context ctx, float sf) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        return maxWidth(ctx) - (int) (20 * dm.density * sf)
                - (int) (12 * dm.density * sf);
    }

    /**
     * 列表装入限高 ScrollView，并返回显式弹窗宽度：
     * 弹窗宽度确定后，填充型/等分按钮才能拿到真实可用宽度（wrap 弹窗里 MATCH_PARENT 会退化为自然宽）
     */
    public static int attachList(Context ctx, LinearLayout container, LinearLayout list, float sf, int maxListH) {
        DisplayMetrics dm = ctx.getResources().getDisplayMetrics();
        float density = dm.density;
        int contentH;
        list.setGravity(Gravity.CENTER_HORIZONTAL);
        list.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        contentH = list.getMeasuredHeight();
        int width = panelWidth(ctx, container, list, sf);

        ScrollView scroller = new ScrollView(ctx);
        scroller.setFillViewport(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroller.addView(list, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT));
        container.addView(scroller, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        int maxScrollH = maxListH - (int) ((18 * 1.6f + 12 + 20) * density * sf);
        if (contentH > maxScrollH) {
            LinearLayout.LayoutParams sLp = (LinearLayout.LayoutParams) scroller.getLayoutParams();
            sLp.height = Math.max(1, maxScrollH);
            scroller.setLayoutParams(sLp);
        }
        return width;
    }

    /** 居中输入卡片：标题 + 胶囊输入框 + 取消/主按钮行；空输入时主按钮禁用灰 */
    public static LinearLayout inputCard(Context ctx, String titleText, String hint, String presetText,
                                         EditText input, String negativeText, Runnable negativeAction,
                                         String positiveText, Runnable positiveAction,
                                         boolean night, int titleColor) {
        float density = ctx.getResources().getDisplayMetrics().density;
        LinearLayout card = new LinearLayout(ctx);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding((int) (16 * density), (int) (14 * density),
                (int) (16 * density), (int) (12 * density));
        card.setBackground(background(density, 1f, night));
        if (android.os.Build.VERSION.SDK_INT >= 21) card.setElevation(10 * density);

        TitleView title = new TitleView(ctx);
        title.setText(titleText);
        title.setTextColor(titleColor); // 与选中 Tab 同色
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setGravity(Gravity.CENTER);
        title.setPadding(0, 0, 0, (int) (12 * density));
        card.addView(title);

        input.setHint(hint);
        if (presetText != null) {
            input.setText(presetText);
            input.setSelection(presetText.length());
        }
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        input.setSingleLine(true);
        input.setTextColor(night ? 0xFFFFFFFF : 0xFF303030);
        input.setHintTextColor(night ? 0x80FFFFFF : 0x80303030);
        GradientDrawable inputBg = new GradientDrawable();
        inputBg.setCornerRadius(10 * density);
        inputBg.setColor(0x59FFFFFF);
        input.setBackground(inputBg);
        input.setPadding((int) (14 * density), (int) (10 * density),
                (int) (14 * density), (int) (10 * density));
        card.addView(input, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(ctx);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.END);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) (14 * density);
        btnRow.setLayoutParams(rowLp);

        TextView btnNegative = button(ctx, negativeText, density, v -> {
            if (negativeAction != null) negativeAction.run();
        });
        final TextView btnPositive = button(ctx, positiveText, density, v -> {
            if (input.getText().toString().trim().isEmpty()) return;
            if (positiveAction != null) positiveAction.run();
        });
        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                boolean empty = s.toString().trim().isEmpty();
                btnPositive.setAlpha(empty ? 0.4f : 1f);
                btnPositive.setEnabled(!empty);
            }
        });
        btnRow.addView(btnNegative);
        LinearLayout.LayoutParams posLp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        posLp.leftMargin = (int) (10 * density);
        btnRow.addView(btnPositive, posLp);
        card.addView(btnRow);

        if (presetText == null) {
            btnPositive.setAlpha(0.4f);
            btnPositive.setEnabled(false);
        }
        return card;
    }

    /** 胶囊按钮：灰底浅字（与首页歌单弹窗按钮一致） */
    private static TextView button(Context ctx, String text, float density,
                                   View.OnClickListener onClick) {
        TextView btn = new TextView(ctx);
        btn.setText(text);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setGravity(Gravity.CENTER);
        btn.setPadding((int) (18 * density), (int) (8 * density),
                (int) (18 * density), (int) (8 * density));
        btn.setFocusable(true);
        CompatUtil.setForegroundCompat(btn, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));
        GradientDrawable bg = new GradientDrawable();
        bg.setCornerRadius(16 * density);
        btn.setTextColor(ThemeColors.SPECTRUM_POPUP_NORMAL_TEXT);
        bg.setColor(Color.argb(153, 68, 68, 68));
        btn.setBackground(bg);
        btn.setOnClickListener(onClick);
        return btn;
    }

    private static void configure(PopupWindow popup, LinearLayout container, int width,
                                  float density, float sf) {
        popup.setContentView(container);
        popup.setWidth(width);
        popup.setHeight(LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setFocusable(true);
        popup.setOutsideTouchable(true);
        if (android.os.Build.VERSION.SDK_INT <= 22) {
            popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(Color.TRANSPARENT));
        }
        popup.setElevation(8 * density * sf);
    }
}
