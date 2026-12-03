package com.jingxin.jingxinmusic.fragment;

import android.graphics.drawable.GradientDrawable;
import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.ConfigBackupHelper;
import com.jingxin.jingxinmusic.util.NetSourceStore;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.view.DynamicBgView;

import org.json.JSONObject;

import java.util.List;

/**
 * 网络音源管理页：源列表（编辑/删除/停用）+ 新增 + 备份导入导出（v2）
 */
public class NetSourceManageFragment extends BaseFloatFragment {

    private static final String BACKUP_FILE = "jingxin_net_sources.json";

    private boolean isNightMode;
    private boolean dynamicBgEnabled = false;
    private float sf = 1f; // 比例缩放（悬浮/分屏/横竖屏）
    private View rootView;
    private LinearLayout layoutList;
    private TextView tvEmpty;
    private DynamicBgView dynamicBgView;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.fragment_net_source_manage, container, false);
        isNightMode = requireContext().getSharedPreferences("theme", android.content.Context.MODE_PRIVATE)
                .getBoolean("isNight", true);
        ThemeColors.init(requireContext());
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);

        dynamicBgView = rootView.findViewById(R.id.dynamic_bg_view);
        layoutList = rootView.findViewById(R.id.layout_source_list);
        tvEmpty = rootView.findViewById(R.id.tv_empty);

        applyTheme();
        applyScaling(); // 先按当前尺寸应用一轮（视图未布局时 sf 回退满屏基准）

        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
        });

        Button btnAdd = rootView.findViewById(R.id.btn_add_source);
        btnAdd.setOnClickListener(v -> {
            // 悬浮态弹窗要锚定悬浮窗宿主：直接默认进 WebDAV 表单
            // （天翼源在登录页/云盘根层还有入口，不损失可达性）
            if (com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().isFloating()) {
                if (getActivity() instanceof HostActivity) {
                    ((HostActivity) requireActivity()).navigateTo(new NetSourceSettingsFragment(), true);
                }
                return;
            }
            // 统一左侧弹窗（PlaylistPopupUI）：与云盘页「添加源」同款
            final Context ctx = requireContext();
            final boolean night = isNightMode;
            final android.widget.PopupWindow popup = new android.widget.PopupWindow();
            float sf = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.scale(ctx);
            android.widget.LinearLayout panel = com.jingxin.jingxinmusic.ui.PlaylistPopupUI
                    .container(ctx, "添加网络音源", sf, night,
                            com.jingxin.jingxinmusic.ui.PlaylistPopupUI.titleColor(night));
            android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
            list.setOrientation(LinearLayout.VERTICAL);
            Runnable[] picks = {
                    () -> ((HostActivity) requireActivity()).navigateTo(new NetSourceSettingsFragment(), true),
                    () -> ((HostActivity) requireActivity()).navigateTo(new Cloud189LoginFragment(), true),
                    () -> ((HostActivity) requireActivity()).navigateTo(new AliyunLoginFragment(), true),
                    () -> ((HostActivity) requireActivity()).navigateTo(new BaiduLoginFragment(), true)
            };
            String[] labels = {"WebDAV · 群晖/坚果云/AList", "天翼云盘 · 扫码登录",
                    "阿里云盘 · 扫码登录", "百度网盘 · 扫码登录"};
            for (int i = 0; i < labels.length; i++) {
                final int idx = i;
                list.addView(com.jingxin.jingxinmusic.ui.PlaylistPopupUI.item(ctx, labels[i], sf, night,
                        v2 -> {
                            popup.dismiss();
                            if (getActivity() instanceof HostActivity) picks[idx].run();
                        }));
            }
            list.addView(com.jingxin.jingxinmusic.ui.PlaylistPopupUI.item(ctx, "取消", sf, night,
                    v2 -> popup.dismiss()));
            com.jingxin.jingxinmusic.ui.PlaylistPopupUI.equalize(list);
            com.jingxin.jingxinmusic.ui.PlaylistPopupUI.showListPanel(ctx, rootView, popup,
                    panel, list, sf, night,
                    (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.80f));
        });

        Button btnExport = rootView.findViewById(R.id.btn_export);
        btnExport.setOnClickListener(v -> exportBackup());

        Button btnImport = rootView.findViewById(R.id.btn_import);
        btnImport.setOnClickListener(v -> importBackup());

        // 比例缩放：布局完成后应用，尺寸变化（悬浮窗/分屏）时重应用（对齐 B 站设置页）
        rootView.post(() -> { if (isAdded()) applyScaling(); });
        rootView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int newW = right - left, newH = bottom - top, oldW = oldRight - oldLeft, oldH = oldBottom - oldTop;
            if (newW > 0 && (oldW <= 0 || newW != oldW || newH != oldH)) {
                v.post(() -> { if (isAdded()) applyScaling(); });
            }
        });

        registerThemeReceiver();
        rebuildList();
        return rootView;
    }

    @Override
    protected void onThemeNightChanged(boolean isNight) {
        if (isNightMode == isNight) return;
        isNightMode = isNight;
        applyTheme();
        rebuildList(); // 行卡片配色重刷
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        unregisterThemeReceiver();
    }

    @Override
    public void onResume() {
        super.onResume();
        rebuildList(); // 从编辑页返回时刷新
    }

    private void applyTheme() {
        if (rootView == null) return;
        int textColor = isNightMode ? ThemeColors.nightTextPrimary() : ThemeColors.dayTextPrimary();
        int subTextColor = isNightMode ? ThemeColors.nightTextSecondary() : ThemeColors.dayTextSecondary();
        int dividerColor = isNightMode ? ThemeColors.nightDivider() : ThemeColors.dayDivider();

        if (dynamicBgEnabled) {
            // 春意风格：动态背景+封面主色（同 B 站设置页）
            dynamicBgView.setVisibility(View.VISIBLE);
            dynamicBgView.setNightMode(isNightMode);
            dynamicBgView.setGradientEnabled(false);
            dynamicBgView.setTintColor(ThemeColors.getDominantColor());
            rootView.findViewById(R.id.root_scroll).setBackgroundColor(0x00000000);
        } else {
            dynamicBgView.setVisibility(View.GONE);
            rootView.findViewById(R.id.root_scroll).setBackgroundColor(
                    isNightMode ? ThemeColors.nightBg() : ThemeColors.dayBg());
        }

        ((TextView) rootView.findViewById(R.id.tv_title)).setTextColor(textColor);
        tvEmpty.setTextColor(subTextColor);
        rootView.findViewById(R.id.divider_top).setBackgroundColor(dividerColor);
        ((Button) rootView.findViewById(R.id.btn_add_source)).setTextColor(0xFFFFFFFF);

        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        if (isNightMode) {
            btnBack.clearColorFilter();
        } else {
            btnBack.setColorFilter(textColor, android.graphics.PorterDuff.Mode.SRC_IN);
        }
    }

    private void rebuildList() {
        layoutList.removeAllViews();
        List<NetSource> sources = NetSourceStore.getInstance(requireContext()).list();
        tvEmpty.setVisibility(sources.isEmpty() ? View.VISIBLE : View.GONE);

        for (NetSource s : sources) {
            layoutList.addView(buildRow(s));
        }
    }

    private View buildRow(NetSource s) {
        applyScalingIfNeeded();
        int textPrimary = isNightMode ? ThemeColors.nightTextPrimary() : ThemeColors.dayTextPrimary();
        int textSecondary = isNightMode ? ThemeColors.nightTextSecondary() : ThemeColors.dayTextSecondary();
        int itemBg = isNightMode ? ThemeColors.nightItemBg() : ThemeColors.dayItemBg();

        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.VERTICAL);
        int pad = dp(12);
        row.setPadding(pad, pad, pad, dp(8));
        GradientDrawable card = new GradientDrawable();
        card.setColor(itemBg);
        card.setCornerRadius(dp(10));
        row.setBackground(card);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(10);
        row.setLayoutParams(lp);

        // 第一行：名称 + 右侧操作（编辑/重新扫码、删除）
        LinearLayout head = new LinearLayout(requireContext());
        head.setOrientation(LinearLayout.HORIZONTAL);
        head.setGravity(android.view.Gravity.CENTER_VERTICAL);

        TextView tvName = new TextView(requireContext());
        tvName.setText(s.name != null ? s.name : "");
        tvName.setTextSize(17);
        tvName.setTextColor(textPrimary);
        tvName.setTypeface(android.graphics.Typeface.DEFAULT_BOLD);
        tvName.setSingleLine(true);
        tvName.setEllipsize(android.text.TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams nameLp = new LinearLayout.LayoutParams(0,
                LinearLayout.LayoutParams.WRAP_CONTENT, 1f);
        tvName.setLayoutParams(nameLp);
        head.addView(tvName);

        LinearLayout ops = new LinearLayout(requireContext());
        ops.setOrientation(LinearLayout.HORIZONTAL);
        ops.setGravity(android.view.Gravity.CENTER_VERTICAL);

        // 云盘源无 WebDAV 表单字段可编辑（会话由扫码管理），不显示编辑按钮
        if (s.isWebDav()) {
            Button btnEdit = mkOp("编辑", null, 0xFF2196F3);
            btnEdit.setOnClickListener(v -> {
                if (getActivity() instanceof HostActivity) {
                    NetSourceSettingsFragment f = new NetSourceSettingsFragment();
                    Bundle args = new Bundle();
                    args.putString(NetSourceSettingsFragment.ARG_SOURCE_ID, s.id);
                    f.setArguments(args);
                    ((HostActivity) requireActivity()).navigateTo(f, true);
                }
            });
            ops.addView(btnEdit);
        } else {
            // 云盘源：右击"编辑"位置改为"重新扫码"——先清旧会话强制走完整扫码流程
            Button btnRelogin = mkOp("重新扫码", null, 0xFF2196F3);
            btnRelogin.setOnClickListener(v -> {
                if (s.isAliyun()) {
                    com.jingxin.jingxinmusic.util.AliyunApi.clearSession(requireContext());
                } else if (s.isCloud189()) {
                    com.jingxin.jingxinmusic.util.Cloud189Api.clearSession(requireContext());
                    com.jingxin.jingxinmusic.util.Cloud189Api.invalidateUrlCache();
                } else if (s.isBaidu()) {
                    com.jingxin.jingxinmusic.util.BaiduApi.clearSession(requireContext());
                }
                if (getActivity() instanceof HostActivity) {
                    ((HostActivity) requireActivity()).navigateTo(
                            s.isAliyun() ? new AliyunLoginFragment()
                                    : (s.isBaidu() ? new BaiduLoginFragment()
                                    : new Cloud189LoginFragment()), true);
                }
            });
            ops.addView(btnRelogin);
        }

        Button btnDelete = mkOp("删除", null, 0xFFFF5252);
        btnDelete.setOnClickListener(v -> confirmDelete(s));
        ops.addView(btnDelete);

        head.addView(ops);
        row.addView(head);

        // 第二行：地址摘要（WebDAV 显示根地址）
        TextView tvUrl = new TextView(requireContext());
        String url = s.isWebDav() ? s.rootUrl() : "";
        tvUrl.setTextSize(13);
        tvUrl.setTextColor(textSecondary);
        tvUrl.setSingleLine(true);
        tvUrl.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        tvUrl.setText(url);
        if (url == null || url.isEmpty()) tvUrl.setVisibility(View.GONE);
        row.addView(tvUrl);
        return row;
    }

    private void applyScalingIfNeeded() { /* sf 已由 applyScaling 维护 */ }

    private Button mkOp(String text, String unused, int color) {
        Button b = new Button(requireContext(), null, 0);
        b.setText(text);
        b.setTextSize(13);
        b.setTextColor(color);
        b.setBackground(null);
        b.setPadding(dp(10), dp(4), dp(10), dp(4));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        b.setLayoutParams(lp);
        return b;
    }

    private void confirmDelete(NetSource s) {
        // 悬浮态 AlertDialog 不可见（主 Activity stopped）：悬浮下禁删，回全屏操作
        if (com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().isFloating()) {
            Toast.makeText(requireContext(), "悬浮模式下暂不支持删除，请回全屏操作", Toast.LENGTH_SHORT).show();
            return;
        }
        new android.app.AlertDialog.Builder(requireContext())
                .setTitle("删除源")
                .setMessage("删除「" + s.name + "」？已缓存内容与歌单引用不受影响。")
                .setPositiveButton("删除", (d, w) -> {
                    // 云盘源删除时连登录会话一起清（否则重扫码会命中残留 token）
                    if (s.isCloud189()) {
                        com.jingxin.jingxinmusic.util.Cloud189Api.clearSession(requireContext());
                        com.jingxin.jingxinmusic.util.Cloud189Api.invalidateUrlCache();
                    } else if (s.isAliyun()) {
                        com.jingxin.jingxinmusic.util.AliyunApi.clearSession(requireContext());
                    } else if (s.isBaidu()) {
                        com.jingxin.jingxinmusic.util.BaiduApi.clearSession(requireContext());
                    }
                    NetSourceStore.getInstance(requireContext()).delete(s.id);
                    rebuildList();
                    Toast.makeText(requireContext(), "已删除", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ===== 备份 v2 =====

    private void exportBackup() {
        try {
            JSONObject json = new JSONObject(NetSourceStore.getInstance(requireContext()).exportJson());
            boolean ok = ConfigBackupHelper.exportToDownload(requireContext(), BACKUP_FILE, json, "网络音源");
            Toast.makeText(requireContext(), ok ? "已导出到 Download/" + BACKUP_FILE : "导出失败",
                    Toast.LENGTH_SHORT).show();
        } catch (Exception e) {
            Toast.makeText(requireContext(), "导出失败: " + e.getMessage(), Toast.LENGTH_SHORT).show();
        }
    }

    private void importBackup() {
        String content = ConfigBackupHelper.readBackupContent(requireContext(), BACKUP_FILE);
        if (content == null) {
            Toast.makeText(requireContext(), "未找到备份文件", Toast.LENGTH_SHORT).show();
            return;
        }
        final String json = content;
        // 恢复=覆盖现列表（破坏性），须确认
        new android.app.AlertDialog.Builder(requireContext())
                .setTitle("恢复备份")
                .setMessage("将以备份内容替换当前全部音源（现有 " 
                        + NetSourceStore.getInstance(requireContext()).list().size()
                        + " 个源）。继续？")
                .setPositiveButton("恢复", (d, w) -> {
                    int n = NetSourceStore.getInstance(requireContext()).importJson(json);
                    rebuildList();
                    Toast.makeText(requireContext(), n > 0 ? "已恢复 " + n + " 个源"
                            : "备份里没有可用的源", Toast.LENGTH_SHORT).show();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    // ==================== 比例缩放（同 B 站设置页：悬浮/分屏/横竖屏自适应） ====================

    private void computeScaleFactor() {
        sf = 1f;
        int width = 0, height = 0;
        if (rootView != null && rootView.getWidth() > 0 && rootView.getHeight() > 0) {
            width = rootView.getWidth();
            height = rootView.getHeight();
        }
        if (width <= 0 || height <= 0) {
            width = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth();
            height = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
        }
        if (width <= 0 || height <= 0) {
            width = getResources().getDisplayMetrics().widthPixels;
            height = getResources().getDisplayMetrics().heightPixels;
        }
        if (width <= 0 || height <= 0) return;
        float basePx = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, 16, getResources().getDisplayMetrics());
        float ratio = (width > height * 1.1f) ? 0.03f : 0.0188f;
        sf = Math.max(1f, height * ratio / basePx);
    }

    private float spScaled(float spValue) {
        return android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, spValue, getResources().getDisplayMetrics()) * sf;
    }

    private int dpScaled(float dpValue) {
        return Math.round(dpValue * getResources().getDisplayMetrics().density * sf);
    }

    private void applyScaling() {
        if (rootView == null) return;
        computeScaleFactor();
        LinearLayout topBar = rootView.findViewById(R.id.top_bar);
        LinearLayout.LayoutParams tlp = (LinearLayout.LayoutParams) topBar.getLayoutParams();
        tlp.height = dpScaled(48);
        topBar.setLayoutParams(tlp);
        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        LinearLayout.LayoutParams blp = (LinearLayout.LayoutParams) btnBack.getLayoutParams();
        blp.width = blp.height = dpScaled(36);
        btnBack.setLayoutParams(blp);
        int pad6 = dpScaled(6);
        btnBack.setPadding(pad6, pad6, pad6, pad6);
        TextView tvTitle = rootView.findViewById(R.id.tv_title);
        tvTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spScaled(20));
        // 操作行按钮高度
        for (int id : new int[]{R.id.btn_add_source, R.id.btn_export, R.id.btn_import}) {
            Button b = rootView.findViewById(id);
            LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) b.getLayoutParams();
            lp.height = dpScaled(44);
            b.setLayoutParams(lp);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spScaled(14));
        }
        tvEmpty.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spScaled(14));
    }

}
