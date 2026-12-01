package com.jingxin.jingxinmusic.fragment;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.util.Cloud189Api;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.view.DynamicBgView;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 天翼云盘扫码登录页。
 * 流程：生成二维码（约 2 分钟时效，自动换码）→ 轮询扫码（2 秒/次）→
 * 确认即换会话并提示完成；已有会话时展示账号 + 退出登录。
 */
public class Cloud189LoginFragment extends BaseFloatFragment {

    private static final long QR_LIFETIME_MS = 110_000L; // 预估 2 分钟，提前换
    private static final long POLL_INTERVAL_MS = 2000L;

    private boolean isNightMode;
    private boolean dynamicBgEnabled = false;
    private float sf = 1f;
    private View rootView;
    private com.jingxin.jingxinmusic.view.DynamicBgView dynamicBgView;
    private WebView webviewQr;
    private TextView tvStatus;
    private TextView tvHint;
    private ProgressBarWrap progress;
    private Button btnLogout;

    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private ExecutorService executor;
    /** 一次完整的“生成码→轮询→过期再生成”循环都在后台串行执行 */
    private volatile boolean running;
    private Cloud189Api.QrSession currentQr;

    /** ProgressBar 快捷包装 */
    private static class ProgressBarWrap {
        final android.widget.ProgressBar bar;
        ProgressBarWrap(android.widget.ProgressBar bar) { this.bar = bar; }
        void show(boolean on) { bar.setVisibility(on ? View.VISIBLE : View.GONE); }
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.fragment_cloud189_login, container, false);
        isNightMode = requireContext().getSharedPreferences("theme", android.content.Context.MODE_PRIVATE)
                .getBoolean("isNight", true);
        ThemeColors.init(requireContext());
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);

        dynamicBgView = rootView.findViewById(R.id.dynamic_bg_view);
        webviewQr = rootView.findViewById(R.id.webview_qr);
        tvStatus = rootView.findViewById(R.id.tv_status);
        tvHint = rootView.findViewById(R.id.tv_hint);
        progress = new ProgressBarWrap(rootView.findViewById(R.id.progress));
        btnLogout = rootView.findViewById(R.id.btn_logout);

        applyTheme();

        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
        });

        btnLogout.setOnClickListener(v -> {
            Cloud189Api.clearSession(requireContext());
            Cloud189Api.invalidateUrlCache();
            Toast.makeText(requireContext(), "已退出天翼登录", Toast.LENGTH_SHORT).show();
            refreshLoginState();
        });

        setupWebView();
        refreshLoginState();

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

    private void applyScaling() {
        if (rootView == null) return;
        computeScaleFactor();
        android.widget.LinearLayout topBar = rootView.findViewById(R.id.top_bar);
        android.widget.LinearLayout.LayoutParams tlp =
                (android.widget.LinearLayout.LayoutParams) topBar.getLayoutParams();
        tlp.height = Math.round(48 * getResources().getDisplayMetrics().density * sf);
        topBar.setLayoutParams(tlp);
        android.widget.FrameLayout qrBox = (android.widget.FrameLayout) webviewQr.getParent();
        android.widget.FrameLayout.LayoutParams qlp =
                (android.widget.FrameLayout.LayoutParams) webviewQr.getLayoutParams();
        qlp.width = qlp.height = Math.round(260 * getResources().getDisplayMetrics().density * sf);
        webviewQr.setLayoutParams(qlp);
    }

    private void applyTheme() {
        if (rootView == null) return;
        int textColor = isNightMode ? ThemeColors.nightTextPrimary() : ThemeColors.dayTextPrimary();
        int subTextColor = isNightMode ? ThemeColors.nightTextSecondary() : ThemeColors.dayTextSecondary();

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
        tvHint.setTextColor(textColor);
        tvStatus.setTextColor(subTextColor);
        ((TextView) rootView.findViewById(R.id.tv_notice)).setTextColor(subTextColor);
        rootView.findViewById(R.id.divider_top)
                .setBackgroundColor(isNightMode ? ThemeColors.nightDivider() : ThemeColors.dayDivider());
        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        if (isNightMode) {
            btnBack.clearColorFilter();
        } else {
            btnBack.setColorFilter(textColor, android.graphics.PorterDuff.Mode.SRC_IN);
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        webviewQr.getSettings().setJavaScriptEnabled(true);
        webviewQr.setBackgroundColor(0xFFFFFFFF);
        webviewQr.loadUrl("file:///android_asset/bili_qrcode.html");
    }

    @Override
    public void onResume() {
        super.onResume();
        refreshLoginState();
    }

    @Override
    public void onPause() {
        super.onPause();
        stopLoginLoop();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        unregisterThemeReceiver();
        stopLoginLoop();
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }

    private boolean isGone() {
        return getContext() == null || isDetached() || isRemoving();
    }

    /** 有会话：显示账号+退出；无会话：启动扫码循环 */
    private void refreshLoginState() {
        if (isGone()) return;
        boolean has = Cloud189Api.hasSession(requireContext());
        webviewQr.setVisibility(has ? View.GONE : View.VISIBLE);
        btnLogout.setVisibility(has ? View.VISIBLE : View.GONE);
        if (has) {
            stopLoginLoop();
            String user = Cloud189Api.getUserId(requireContext());
            tvStatus.setText("已登录" + (user.isEmpty() ? "" : "：" + mask(user)));
            tvHint.setText("已登录天翼云盘，二维码仅在会话失效后重新出现");
        } else {
            startLoginLoop();
        }
    }

    private static String mask(String s) {
        if (s == null || s.length() <= 6) return s;
        return s.substring(0, 3) + "****" + s.substring(s.length() - 4);
    }

    private synchronized void startLoginLoop() {
        if (running) return;
        running = true;
        if (executor == null) executor = Executors.newSingleThreadExecutor();
        final Cloud189Api api = new Cloud189Api(requireContext());
        final int[] roundNo = {0};
        tvStatus.setText("正在生成二维码…");
        progress.show(true);

        executor.execute(() -> {
            while (running && !isGone()) {
                roundNo[0]++;
                // 1) 生成新码
                final Cloud189Api.QrSession qr;
                try {
                    qr = api.beginQrLogin();
                } catch (Exception e) {
                    postStatus("生成二维码失败，5 秒后重试…", false);
                    sleepQuiet(5000);
                    continue;
                }
                if (qr == null || isGone() || !running) break;
                currentQr = qr;
                final String uuid = qr.uuid;
                final int round = roundNo[0];
                uiHandler.post(() -> {
                    if (isGone()) return;
                    progress.show(true);
                    tvStatus.setText("等待扫码…（二维码 " + round + "，约 2 分钟后自动刷新）");
                    // 2) WebView 渲染二维码（官方 PC 登录链接，天翼 App 可扫）
                    webviewQr.evaluateJavascript(
                            "generateQRCode(" + org.json.JSONObject.quote(uuid) + ", 240)", null);
                });
                // 3) 轮询直到确认/过期
                boolean confirmed = pollLoop(api, qr);
                if (confirmed) {
                    uiHandler.post(() -> {
                        if (isGone()) return;
                        progress.show(false);
                        Toast.makeText(requireContext(), "天翼云盘登录成功", Toast.LENGTH_SHORT).show();
                    });
                    refreshLoginStateOnUi();
                    break;
                }
                // 过期/失败：外层 while 换新码重试
            }
        });
    }

    /** 轮询当前二维码直到确认（true）或过期（false）；异常按正常间隔重试不换码 */
    private boolean pollLoop(Cloud189Api api, Cloud189Api.QrSession qr) {
        while (running && !isGone()
                && System.currentTimeMillis() - qr.bornAt < QR_LIFETIME_MS) {
            Cloud189Api.QrStatus st = api.pollQr(qr);
            if (st.state == Cloud189Api.QrStatus.WAITING) {
                sleepQuiet(POLL_INTERVAL_MS);
                continue;
            }
            if (st.state == Cloud189Api.QrStatus.CONFIRMED) {
                return true;
            }
            if (st.state == Cloud189Api.QrStatus.EXPIRED) {
                postStatus("二维码已过期，正在刷新…", true);
                return false;
            }
            // ERROR：会话可能已被服务端确认（扫过码），先探测会话是否已建立
            if (Cloud189Api.hasSession(requireContext())) {
                return true;
            }
            // 连续异常满时效才换码，避免"闪码"
            postStatus((st.message != null ? st.message : "网络波动") + "，重试中…", true);
            sleepQuiet(POLL_INTERVAL_MS * 2);
        }
        return false;
    }

    private void postStatus(String text, boolean keepQr) {
        uiHandler.post(() -> {
            if (isGone()) return;
            if (!keepQr) progress.show(false);
            tvStatus.setText(text);
        });
    }

    private void refreshLoginStateOnUi() {
        uiHandler.post(() -> {
            if (isGone()) return;
            // 登录成功：确保天翼源存在（幂等），返回云盘 tab 即见
            if (Cloud189Api.hasSession(requireContext())) {
                com.jingxin.jingxinmusic.util.NetSourceStore
                        .getInstance(requireContext()).ensureCloud189Source(null);
            }
            refreshLoginState();
        });
    }

    private synchronized void stopLoginLoop() {
        running = false;
    }

    private void sleepQuiet(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull android.content.res.Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        // 旋转后 WebView 白屏修复：重载 + 重绘当前二维码（不清会话，扫码无需重来）
        setupWebView();
        if (!Cloud189Api.hasSession(requireContext()) && currentQr != null) {
            final String uuid = currentQr.uuid;
            webviewQr.postDelayed(() -> {
                if (isGone()) return;
                webviewQr.evaluateJavascript(
                        "generateQRCode(" + org.json.JSONObject.quote(uuid) + ", 240)", null);
            }, 300);
        }
    }
}
