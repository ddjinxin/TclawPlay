package com.jingxin.jingxinmusic.fragment;

import android.content.Context;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.util.AliyunApi;
import com.jingxin.jingxinmusic.util.NetSourceStore;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.view.DynamicBgView;

import org.json.JSONObject;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 阿里云盘扫码登录页（纯协议，无授权页）：本地渲染二维码（assets 二维码库）
 * → 轮询 passport query.do 扫码状态 → 确认后自动换令牌完成登录。
 * 与天翼/百度登录观感一致。
 */
public class AliyunLoginFragment extends BaseFloatFragment {

    private boolean isNightMode;
    private boolean dynamicBgEnabled = false;
    private float sf = 1f;
    private View rootView;
    private DynamicBgView dynamicBgView;
    private WebView webView;          // 仅作本地二维码画布（assets html）
    private TextView tvStatus;
    private TextView tvHint;
    private Button btnLogout;
    private ExecutorService executor;
    /** 登录流代数：view 重建后旧流程静默终止 */
    private final AtomicBoolean flowAlive = new AtomicBoolean(true);

    private boolean isGone() {
        return getContext() == null || isDetached() || isRemoving();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.fragment_aliyun_login, container, false);
        isNightMode = requireContext().getSharedPreferences("theme", Context.MODE_PRIVATE)
                .getBoolean("isNight", true);
        ThemeColors.init(requireContext());
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);

        dynamicBgView = rootView.findViewById(R.id.dynamic_bg_view);
        webView = rootView.findViewById(R.id.webview_login);
        tvStatus = rootView.findViewById(R.id.tv_status);
        tvHint = rootView.findViewById(R.id.tv_hint);
        btnLogout = rootView.findViewById(R.id.btn_logout);

        applyTheme();
        webView.setBackgroundColor(0xFFFFFFFF);

        ImageView btnBack = rootView.findViewById(R.id.btn_back);
        btnBack.setOnClickListener(v -> {
            if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
        });

        btnLogout.setOnClickListener(v -> {
            AliyunApi.clearSession(requireContext());
            NetSourceStore.getInstance(requireContext()).removeAliyunSource();
            Toast.makeText(requireContext(), "已退出阿里云盘登录", Toast.LENGTH_SHORT).show();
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
    public void onDestroy() {
        super.onDestroy();
    }

    @Override
    protected void onThemeNightChanged(boolean isNight) {
        if (isNightMode == isNight) return;
        isNightMode = isNight;
        applyTheme();
    }

    private int width0, height0;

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

    /** 二维码画布：与天翼/百度统一基准 260dp × sf（布局变化自动重算） */
    private void applyScaling() {
        if (rootView == null) return;
        computeScaleFactor();
        android.widget.LinearLayout topBar = rootView.findViewById(R.id.top_bar);
        android.widget.LinearLayout.LayoutParams tlp =
                (android.widget.LinearLayout.LayoutParams) topBar.getLayoutParams();
        tlp.height = Math.round(48 * getResources().getDisplayMetrics().density * sf);
        topBar.setLayoutParams(tlp);
        float density = getResources().getDisplayMetrics().density;
        int qr = Math.round(260 * density * sf);
        setQrCanvas(qr);
    }

    private void setQrCanvas(int qr) {
        android.widget.LinearLayout.LayoutParams lp =
                (android.widget.LinearLayout.LayoutParams) webView.getLayoutParams();
        lp.width = qr;
        lp.height = qr;
        lp.gravity = android.view.Gravity.CENTER_HORIZONTAL;
        webView.setLayoutParams(lp);
        // 布局落位后按画布实测尺寸绘制
        webView.post(this::drawQrAtCanvasSize);
    }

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
        boolean has = AliyunApi.hasSession(requireContext());
        btnLogout.setVisibility(has ? View.VISIBLE : View.GONE);
        webView.setVisibility(has ? View.GONE : View.VISIBLE);
        if (has) {
            NetSourceStore.getInstance(requireContext()).ensureAliyunSource();
            tvHint.setText("已登录阿里云盘");
            tvStatus.setText("已登录，返回即可在云盘页选择阿里云盘音源");
        } else {
            startQrFlow();
        }
    }

    /** 纯协议扫码流程：申请码 → 本地渲染 → 轮询 → 确认完成登录 */
    private void startQrFlow() {
        flowAlive.set(true);
        tvHint.setText("请用「阿里云盘」App 扫码授权登录");
        tvStatus.setText("正在获取二维码…");
        if (executor == null) executor = Executors.newSingleThreadExecutor();
        executor.execute(() -> {
            try {
                AliyunApi api = new AliyunApi(requireContext());
                AliyunApi.QrSession s = api.beginQrLogin();
                if (!flowAlive.get()) return;
                postUi(() -> renderQr(s.codeContent));
                boolean rescanned = false;
                while (flowAlive.get() && !s.expired()) {
                    Thread.sleep(2500);
                    if (!flowAlive.get()) return;
                    JSONObject data = api.pollQrOnce(s);
                    String st = data.optString("qrCodeStatus", "NEW");
                    switch (st) {
                        case "NEW":
                            if (!rescanned) setStatus("等待扫码…（二维码 3 分钟内有效）");
                            break;
                        case "SCANED":
                            rescanned = true;
                            setStatus("已扫码，请在手机上确认");
                            break;
                        case "CONFIRMED": {
                            setStatus("已确认，正在登录…");
                            boolean ok = api.completeQrLogin(s, data);
                            if (!flowAlive.get()) return;
                            if (ok) {
                                NetSourceStore.getInstance(requireContext()).ensureAliyunSource();
                                postUi(() -> {
                                    if (!flowAlive.get()) return;
                                    tvStatus.setText("登录成功，正在返回…");
                                    webView.setVisibility(View.GONE);
                                    Toast.makeText(requireContext(), "阿里云盘登录成功",
                                            Toast.LENGTH_SHORT).show();
                                    new android.os.Handler().postDelayed(() -> {
                                        if (isGone()) return;
                                        if (getActivity() instanceof HostActivity) {
                                            requireActivity().onBackPressed();
                                        }
                                    }, 1200);
                                });
                            } else {
                                postUi(() -> setStatus("登录数据解析失败，请重试（详情见日志）"));
                            }
                            return;
                        }
                        case "EXPIRED":
                        case "CANCELED":
                            setStatus("二维码已失效，正在重新获取…");
                            if (flowAlive.get()) postUi(this::startQrFlow);
                            return;
                        default:
                            break;
                    }
                }
                if (flowAlive.get()) {
                    setStatus("二维码已过期，正在重新获取…");
                    postUi(this::startQrFlow);
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "未知错误" : e.getMessage();
                postUi(() -> {
                    if (flowAlive.get()) tvStatus.setText("登录失败：" + msg);
                });
            }
        });
    }

    /** 本地二维码画布：assets 二维码库；内容存入页面变量，画布就位后统一按实测尺寸绘制 */
    private void renderQr(String content) {
        if (isGone()) return;
        final String safe = content.replace("'", "\\'");
        android.webkit.WebSettings st = webView.getSettings();
        st.setJavaScriptEnabled(true);     // 本地二维码库需要 JS 执行
        st.setDomStorageEnabled(false);
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                // 仅放行本地画布，拦掉其余一切跳转
                return !"file:///android_asset/bili_qrcode.html".equals(request.getUrl().toString());
            }
        });
        webView.setVisibility(View.VISIBLE);
        applyScaling();   // 画布=260dp×sf（与天翼/百度统一）
        webView.post(() -> {
            if (isGone()) return;
            webView.loadUrl("file:///android_asset/bili_qrcode.html");
            webView.postDelayed(() -> {
                if (isGone()) return;
                webView.evaluateJavascript("window.qrUrl='" + safe + "'", null);
                drawQrAtCanvasSize();
                webView.postDelayed(AliyunLoginFragment.this::drawQrAtCanvasSize, 400);
            }, 300);
        });
        setStatus("等待扫码…（二维码 3 分钟内有效）");
    }

    /** 按画布实测尺寸绘制：码/画布比例对齐天翼（240/260），CSS 像素换算 */
    private void drawQrAtCanvasSize() {
        if (isGone() || webView == null || webView.getVisibility() != View.VISIBLE) return;
        int w = webView.getWidth(), h = webView.getHeight();
        if (w <= 0 || h <= 0) {
            webView.post(this::drawQrAtCanvasSize);
            return;
        }
        float density = getResources().getDisplayMetrics().density;
        // 码占画布 240/260（同天翼比例）；物理→CSS 换算防溢出
        int cssPx = Math.round(Math.min(w, h) * 240f / 260f / density);
        cssPx = Math.max(96, cssPx);
        webView.evaluateJavascript("if(typeof window.qrUrl!=='undefined')"
                + "{document.getElementById('qrcode').innerHTML='';"
                + "generateQRCode(window.qrUrl, " + cssPx + ", '#000000', '#ffffff');}", null);
    }

    private void setStatus(String text) {
        postUi(() -> {
            if (flowAlive.get() && !isGone()) tvStatus.setText(text);
        });
    }

    private void postUi(Runnable r) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(r);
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
