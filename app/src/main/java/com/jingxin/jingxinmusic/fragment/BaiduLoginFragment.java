package com.jingxin.jingxinmusic.fragment;

import android.content.Context;
import android.graphics.Bitmap;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.util.BaiduApi;
import com.jingxin.jingxinmusic.util.NetSourceStore;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.view.DynamicBgView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 百度网盘扫码登录页（官方 OAuth 设备码模式）：
 * 直接展示官方二维码 PNG → 手机「百度」App 扫码确认 → 轮询换 token。
 */
public class BaiduLoginFragment extends BaseFloatFragment {

    private boolean isNightMode;
    private boolean dynamicBgEnabled = false;
    private float sf = 1f;
    private View rootView;
    private DynamicBgView dynamicBgView;
    private ImageView ivQr;
    private TextView tvStatus;
    private TextView tvHint;
    private Button btnLogout;
    private ExecutorService executor;
    /** 登录流代数：view 重建后旧流程结果不再回写 UI */
    private final AtomicBoolean flowAlive = new AtomicBoolean(true);

    private boolean isGone() {
        return getContext() == null || isDetached() || isRemoving();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.fragment_baidu_login, container, false);
        isNightMode = requireContext().getSharedPreferences("theme", Context.MODE_PRIVATE)
                .getBoolean("isNight", true);
        ThemeColors.init(requireContext());
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);

        dynamicBgView = rootView.findViewById(R.id.dynamic_bg_view);
        ivQr = rootView.findViewById(R.id.iv_qr);
        tvStatus = rootView.findViewById(R.id.tv_status);
        tvHint = rootView.findViewById(R.id.tv_hint);
        btnLogout = rootView.findViewById(R.id.btn_logout);

        applyTheme();

        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
        });

        btnLogout.setOnClickListener(v -> {
            BaiduApi.clearSession(requireContext());
            NetSourceStore.getInstance(requireContext()).removeBaiduSource();
            Toast.makeText(requireContext(), "已退出百度网盘登录", Toast.LENGTH_SHORT).show();
            refreshLoginState();
        });

        rootView.post(() -> { if (isAdded()) applyScaling(); });
        rootView.addOnLayoutChangeListener((v, left, top, right, bottom, oldLeft, oldTop, oldRight, oldBottom) -> {
            int newW = right - left, newH = bottom - top, oldW = oldRight - oldLeft, oldH = oldBottom - oldTop;
            if (newW > 0 && (oldW <= 0 || newW != oldW || newH != oldH)) {
                v.post(() -> { if (isAdded()) applyScaling(); });
            }
        });
        registerThemeReceiver();
        refreshLoginState();
        return rootView;
    }

    @Override
    protected void onThemeNightChanged(boolean isNight) {
        if (isNightMode == isNight) return;
        isNightMode = isNight;
        applyTheme();
    }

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
        width0 = width;
        height0 = height;
        float basePx = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, 16, getResources().getDisplayMetrics());
        float ratio = (width > height * 1.1f) ? 0.03f : 0.0188f;
        sf = Math.max(1f, height * ratio / basePx);
    }

    private void applyScaling() {
        if (rootView == null) return;
        computeScaleFactor();
        android.widget.LinearLayout topBar = rootView.findViewById(R.id.top_bar);
        android.widget.LinearLayout.LayoutParams tlp =
                (android.widget.LinearLayout.LayoutParams) topBar.getLayoutParams();
        tlp.height = Math.round(48 * getResources().getDisplayMetrics().density * sf);
        topBar.setLayoutParams(tlp);
        // 二维码基准与天翼/阿里统一：260dp × sf
        android.widget.LinearLayout.LayoutParams qlp =
                (android.widget.LinearLayout.LayoutParams) ivQr.getLayoutParams();
        int qrSize = Math.round(260 * getResources().getDisplayMetrics().density * sf);
        qlp.width = qrSize;
        qlp.height = qrSize;
        ivQr.setLayoutParams(qlp);
    }

    private int width0, height0;

    private void applyTheme() {
        if (rootView == null) return;
        int textColor = isNightMode ? ThemeColors.nightTextPrimary() : ThemeColors.dayTextPrimary();
        int subTextColor = isNightMode ? ThemeColors.nightTextSecondary() : ThemeColors.dayTextSecondary();

        if (dynamicBgEnabled) {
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
        ((TextView) rootView.findViewById(R.id.tv_notice)).setTextColor(subTextColor);
        tvHint.setTextColor(textColor);
        tvStatus.setTextColor(subTextColor);
        rootView.findViewById(R.id.divider_top)
                .setBackgroundColor(isNightMode ? ThemeColors.nightDivider() : ThemeColors.dayDivider());
        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        if (isNightMode) {
            btnBack.clearColorFilter();
        } else {
            btnBack.setColorFilter(textColor, android.graphics.PorterDuff.Mode.SRC_IN);
        }
        btnLogout.setTextColor(isNightMode ? 0xFFE57373 : 0xFFE53935);
    }

    private void refreshLoginState() {
        if (isGone()) return;
        boolean has = BaiduApi.hasSession(requireContext());
        btnLogout.setVisibility(has ? View.VISIBLE : View.GONE);
        ivQr.setVisibility(has ? View.GONE : View.VISIBLE);
        if (has) {
            NetSourceStore.getInstance(requireContext()).ensureBaiduSource();
            tvHint.setText("已登录百度网盘");
            tvStatus.setText("已登录，返回即可在云盘页选择百度网盘音源");
        } else {
            startDeviceFlow();
        }
    }

    /** 设备码登录流：申请码 → 下载官方二维码 PNG 展示 → 轮询换 token */
    private void startDeviceFlow() {
        flowAlive.set(true);
        tvHint.setText("请用「百度」App 扫码授权登录");
        tvStatus.setText("正在获取二维码…");
        if (executor == null) executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                BaiduApi api = new BaiduApi(requireContext());
                BaiduApi.DeviceCode dc = api.requestDeviceCode();
                Bitmap qr = BaiduApi.fetchQrBitmap(dc.qrcodeUrl);
                if (qr == null) throw new java.io.IOException("二维码下载失败，请重试");
                if (!flowAlive.get()) return;
                postUi(() -> {
                    if (!flowAlive.get()) return;
                    ivQr.setImageBitmap(qr);
                    ivQr.setVisibility(View.VISIBLE);
                    tvStatus.setText("等待扫码确认…（二维码 5 分钟内有效）");
                });
                boolean ok = api.loginAndWait(dc);
                if (!flowAlive.get()) return;
                if (ok) {
                    NetSourceStore.getInstance(requireContext()).ensureBaiduSource();
                    postUi(() -> {
                        if (!flowAlive.get()) return;
                        tvStatus.setText("登录成功，正在返回…");
                        ivQr.setVisibility(View.GONE);
                        Toast.makeText(requireContext(), "百度网盘登录成功", Toast.LENGTH_SHORT).show();
                        new android.os.Handler().postDelayed(() -> {
                            if (isGone()) return;
                            if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
                        }, 1200);
                    });
                } else {
                    postUi(() -> {
                        if (!flowAlive.get()) return;
                        tvStatus.setText("二维码已过期，正在重新获取…");
                        startDeviceFlow();
                    });
                }
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "未知错误" : e.getMessage();
                postUi(() -> {
                    if (!flowAlive.get()) return;
                    tvStatus.setText("登录失败：" + msg);
                });
            }
        });
    }

    private void postUi(Runnable r) {
        android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
        h.post(r);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        flowAlive.set(false);
        unregisterThemeReceiver();
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }
}
