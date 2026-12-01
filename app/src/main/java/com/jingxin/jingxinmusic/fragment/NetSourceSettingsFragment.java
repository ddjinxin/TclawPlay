package com.jingxin.jingxinmusic.fragment;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.NetSourceStore;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.util.WebDavScanner;
import com.jingxin.jingxinmusic.view.DynamicBgView;

/**
 * 网络音源 新增/编辑 页（M1：WebDAV 类型）
 * 保存到 NetSourceStore 多源列表；编辑模式经 Args 传源 id
 */
public class NetSourceSettingsFragment extends BaseFloatFragment {

    public static final String ARG_SOURCE_ID = "source_id";

    private String editingId; // null = 新建
    private boolean isNightMode;
    private boolean dynamicBgEnabled = false;
    private float sf = 1f; // 比例缩放（悬浮/分屏/横竖屏）
    private View rootView;

    private ScrollView rootScroll;
    private DynamicBgView dynamicBgView;
    private EditText etSourceName;
    private EditText etServerUrl;
    private EditText etUsername;
    private EditText etPassword;
    private EditText etMusicPath;
    private Button btnTest;
    private Button btnSave;
    private TextView tvTitle;
    private TextView tvHint;
    private View dividerTop, dividerName, dividerServer, dividerUsername, dividerPassword, dividerPath;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getArguments() != null) {
            editingId = getArguments().getString(ARG_SOURCE_ID);
        }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.fragment_net_source_settings, container, false);
        isNightMode = requireContext().getSharedPreferences("theme", android.content.Context.MODE_PRIVATE)
                .getBoolean("isNight", true);
        ThemeColors.init(requireContext());
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);

        rootScroll = rootView.findViewById(R.id.root_scroll);
        dynamicBgView = rootView.findViewById(R.id.dynamic_bg_view);
        etSourceName = rootView.findViewById(R.id.et_source_name);
        etServerUrl = rootView.findViewById(R.id.et_server_url);
        etUsername = rootView.findViewById(R.id.et_username);
        etPassword = rootView.findViewById(R.id.et_password);
        etMusicPath = rootView.findViewById(R.id.et_music_path);
        btnTest = rootView.findViewById(R.id.btn_test_connection);
        btnSave = rootView.findViewById(R.id.btn_save);
        tvTitle = rootView.findViewById(R.id.tv_title);
        tvHint = rootView.findViewById(R.id.tv_hint);
        dividerTop = rootView.findViewById(R.id.divider_top);
        dividerName = rootView.findViewById(R.id.divider_name);
        dividerServer = rootView.findViewById(R.id.divider_server);
        dividerUsername = rootView.findViewById(R.id.divider_username);
        dividerPassword = rootView.findViewById(R.id.divider_password);
        dividerPath = rootView.findViewById(R.id.divider_path);

        applyTheme();

        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
        });

        if (editingId != null) {
            NetSource s = NetSourceStore.getInstance(requireContext()).get(editingId);
            if (s != null && s.isWebDav()) {
                tvTitle.setText("编辑网络源");
                etSourceName.setText(s.name);
                etServerUrl.setText(s.serverUrl);
                etUsername.setText(s.username);
                etPassword.setText(s.password);
                etMusicPath.setText(s.rootPath);
            } else {
                editingId = null;
            }
        }

        tvHint.setVisibility(editingId != null ? View.GONE : View.VISIBLE);

        btnTest.setOnClickListener(v -> testConnection());
        btnSave.setOnClickListener(v -> saveAndBack());

        // 比例缩放（对齐 B 站设置页）
        rootView.post(() -> { if (isAdded()) applyScaling(); });
        rootView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int newW = right - left, newH = bottom - top, oldW = oldRight - oldLeft, oldH = oldBottom - oldTop;
            if (newW > 0 && (oldW <= 0 || newW != oldW || newH != oldH)) {
                v.post(() -> { if (isAdded()) applyScaling(); });
            }
        });
        registerThemeReceiver();
        return rootView;
    }

    @Override
    protected void onThemeNightChanged(boolean isNight) {
        if (isNightMode == isNight) return;
        isNightMode = isNight;
        applyTheme();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        unregisterThemeReceiver();
    }

    // ==================== 比例缩放（同 B 站设置页） ====================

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
        android.widget.LinearLayout topBar = rootView.findViewById(R.id.top_bar);
        android.widget.LinearLayout.LayoutParams tlp =
                (android.widget.LinearLayout.LayoutParams) topBar.getLayoutParams();
        tlp.height = dpScaled(48);
        topBar.setLayoutParams(tlp);
        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        android.widget.LinearLayout.LayoutParams blp =
                (android.widget.LinearLayout.LayoutParams) btnBack.getLayoutParams();
        blp.width = blp.height = dpScaled(36);
        btnBack.setLayoutParams(blp);
        int pad6 = dpScaled(6);
        btnBack.setPadding(pad6, pad6, pad6, pad6);
        tvTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spScaled(20));
        for (int id : new int[]{R.id.btn_test_connection, R.id.btn_save}) {
            Button b = rootView.findViewById(id);
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams) b.getLayoutParams();
            lp.height = dpScaled(48);
            b.setLayoutParams(lp);
            b.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, spScaled(16));
        }
    }

    private void applyTheme() {
        if (dynamicBgEnabled) {
            dynamicBgView.setVisibility(View.VISIBLE);
            dynamicBgView.setNightMode(isNightMode);
            dynamicBgView.setGradientEnabled(false);
            dynamicBgView.setTintColor(ThemeColors.getDominantColor());
            rootScroll.setBackgroundColor(0x00000000);
        } else {
            dynamicBgView.setVisibility(View.GONE);
            rootScroll.setBackgroundColor(isNightMode ? ThemeColors.nightBg() : ThemeColors.dayBg());
        }
        int textPrimary = isNightMode ? ThemeColors.nightTextPrimary() : ThemeColors.dayTextPrimary();
        int textSecondary = isNightMode ? ThemeColors.nightTextSecondary() : ThemeColors.dayTextSecondary();
        int dividerColor = isNightMode ? ThemeColors.nightDivider() : ThemeColors.dayDivider();

        int bg = isNightMode ? ThemeColors.nightBg() : ThemeColors.dayBg();
        rootScroll.setBackgroundColor(bg);
        tvTitle.setTextColor(textPrimary);
        tvHint.setTextColor(textSecondary);
        etSourceName.setTextColor(textPrimary);
        etServerUrl.setTextColor(textPrimary);
        etUsername.setTextColor(textPrimary);
        etPassword.setTextColor(textPrimary);
        etMusicPath.setTextColor(textPrimary);
        for (int id : new int[]{R.id.tv_label_name, R.id.tv_label_server, R.id.tv_label_username,
                R.id.tv_label_password, R.id.tv_label_path}) {
            ((TextView) rootView.findViewById(id)).setTextColor(textSecondary);
        }
        for (View d : new View[]{dividerTop, dividerName, dividerServer,
                dividerUsername, dividerPassword, dividerPath}) {
            d.setBackgroundColor(dividerColor);
        }
        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        if (isNightMode) {
            btnBack.clearColorFilter();
        } else {
            btnBack.setColorFilter(textPrimary, android.graphics.PorterDuff.Mode.SRC_IN);
        }
    }

    private NetSource buildFromInput() {
        NetSource s = editingId != null
                ? NetSourceStore.getInstance(requireContext()).get(editingId)
                : new NetSource();
        if (s == null) s = new NetSource();
        if (s.id == null || s.id.isEmpty()) s.id = "n" + System.currentTimeMillis();
        String name = etSourceName.getText().toString().trim();
        s.name = name.isEmpty() ? "WebDAV" : name;
        s.type = NetSource.TYPE_WEBDAV;
        s.serverUrl = etServerUrl.getText().toString().trim();
        s.username = etUsername.getText().toString().trim();
        s.password = etPassword.getText().toString();
        s.rootPath = etMusicPath.getText().toString().trim();
        s.enabled = true;
        return s;
    }

    private void testConnection() {
        NetSource s = buildFromInput();
        if (!s.isConfigured()) {
            Toast.makeText(requireContext(), "请填写服务器地址", Toast.LENGTH_SHORT).show();
            return;
        }
        btnTest.setEnabled(false);
        btnTest.setText("测试中...");
        new Thread(() -> {
            String error = new WebDavScanner(s).testConnection();
            uiHandler.post(() -> {
                if (getActivity() == null || isDetached() || isRemoving()) return;
                btnTest.setEnabled(true);
                btnTest.setText("测试");
                if (error == null) {
                    Toast.makeText(requireContext(), "连接成功", Toast.LENGTH_SHORT).show();
                    btnTest.setBackgroundColor(0xFF4CAF50);
                } else {
                    Toast.makeText(requireContext(), error, Toast.LENGTH_LONG).show();
                    btnTest.setBackgroundColor(0xFFFF5252);
                }
            });
        }).start();
    }

    private void saveAndBack() {
        NetSource s = buildFromInput();
        if (!s.isConfigured()) {
            Toast.makeText(requireContext(), "请填写服务器地址", Toast.LENGTH_SHORT).show();
            return;
        }
        NetSourceStore.getInstance(requireContext()).upsert(s);
        Toast.makeText(requireContext(), "已保存", Toast.LENGTH_SHORT).show();
        if (getActivity() instanceof HostActivity) {
            ((HostActivity) requireActivity()).pendingTab = 1;
            requireActivity().onBackPressed();
        }
    }

}
