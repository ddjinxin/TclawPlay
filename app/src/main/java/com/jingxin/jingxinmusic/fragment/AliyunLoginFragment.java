package com.jingxin.jingxinmusic.fragment;

import android.annotation.SuppressLint;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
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

import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 阿里云盘扫码登录页：内嵌官方 OAuth 授权页（WebView），
 * 用户 App 扫码确认后页面跳转回调 URL，截取 code 换 token。
 */
public class AliyunLoginFragment extends BaseFloatFragment {

    private boolean isNightMode;
    private boolean dynamicBgEnabled = false;
    private float sf = 1f;
    private View rootView;
    private DynamicBgView dynamicBgView;
    private WebView webView;
    private TextView tvStatus;
    private TextView tvHint;
    private Button btnLogout;
    private ExecutorService executor;

    private boolean isGone() {
        return getContext() == null || isDetached() || isRemoving();
    }

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        rootView = inflater.inflate(R.layout.fragment_aliyun_login, container, false);
        isNightMode = requireContext().getSharedPreferences("theme", android.content.Context.MODE_PRIVATE)
                .getBoolean("isNight", true);
        ThemeColors.init(requireContext());
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);

        dynamicBgView = rootView.findViewById(R.id.dynamic_bg_view);
        webView = rootView.findViewById(R.id.webview_login);
        tvStatus = rootView.findViewById(R.id.tv_status);
        tvHint = rootView.findViewById(R.id.tv_hint);
        btnLogout = rootView.findViewById(R.id.btn_logout);

        applyTheme();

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
        android.util.Log.d("AliyunLogin", "onCreateView done");
        return rootView;
    }

    @Override
    public void onDetach() {
        super.onDetach();
        android.util.Log.d("AliyunLogin", "onDetach");
    }
    
    @Override
    public void onDestroy() {
        super.onDestroy();
        android.util.Log.d("AliyunLogin", "onDestroy");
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

    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings st = webView.getSettings();
        st.setJavaScriptEnabled(true);
        st.setDomStorageEnabled(true);
        st.setUserAgentString(AliyunApi.USER_AGENT);
        // 关键：清掉 auth.aliyundrive.com 的登录 cookie，否则授权页用旧会话无感跳回调，
        // 表现为"闪一下就回目录页"，用户无法重新扫码
        webView.setBackgroundColor(0xFFFFFFFF);
        // 清 cookies（异步）：完成后再加载授权页，防止旧登录态导致无感跳回调"秒登"
        webView.clearCache(true);
        webView.clearHistory();
        // 无痕三连清：Cookie + localStorage(DOM存储) + WebView 自身数据
        android.webkit.WebStorage.getInstance().deleteAllData();
        webView.clearFormData();
        android.webkit.CookieManager cm = android.webkit.CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.removeSessionCookies(null);
        String state = UUID.randomUUID().toString();
        String url = AliyunApi.buildAuthorizeUrl(state);
        if (url == null) {
            tvStatus.setText("构造授权链接失败");
            return;
        }
        final String target = url;
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                String u = request.getUrl().toString();
                // 截回调：https://www.aliyundrive.com/sign/callback?code=...
                if (u.startsWith("https://www.aliyundrive.com/sign/callback")) {
                    String code = request.getUrl().getQueryParameter("code");
                    if (code != null && !code.isEmpty()) {
                        exchangeCode(code);
                        return true;
                    }
                }
                return super.shouldOverrideUrlLoading(view, request);
            }
        });
        android.util.Log.d("AliyunLogin", "setupWebView clear-then-load");
        cm.removeAllCookies(value -> {
            cm.removeAllCookies(v2 -> {   // 双保险：有些实现首个回调时机在清理前
                cm.flush();
                if (isGone()) return;
                webView.post(() -> {
                    if (isGone()) return;
                    android.util.Log.d("AliyunLogin", "cookies cleared, loading target");
                    webView.loadUrl(target);
                });
            });
        });
    }

    /** 授权码换 token（后台线程） */
    private void exchangeCode(String code) {
        if (isGone()) return;
        if (executor == null) executor = Executors.newSingleThreadExecutor();
        tvStatus.setText("正在登录…");
        webView.setVisibility(View.GONE);
        executor.execute(() -> {
            try {
                AliyunApi api = new AliyunApi(requireContext());
                api.loginByCode(code);
                if (isGone()) return;
                NetSourceStore.getInstance(requireContext()).ensureAliyunSource();
                android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                h.post(() -> {
                    if (isGone()) return;
                    // 服务端可能有"免确认"授权记忆：无感完成时停留提示，让登录可见
                    tvStatus.setText("登录成功，正在返回…");
                    webView.setVisibility(View.GONE);
                    Toast.makeText(requireContext(), "阿里云盘登录成功", Toast.LENGTH_SHORT).show();
                    new android.os.Handler().postDelayed(() -> {
                        if (isGone()) return;
                        if (getActivity() instanceof HostActivity) requireActivity().onBackPressed();
                    }, 1200);
                });
            } catch (Exception e) {
                final String msg = e.getMessage() == null ? "未知错误" : e.getMessage();
                android.os.Handler h = new android.os.Handler(android.os.Looper.getMainLooper());
                h.post(() -> {
                    if (isGone()) return;
                    tvStatus.setText("登录失败：" + msg);
                    webView.setVisibility(View.VISIBLE);
                    // 重新拉起授权页
                    setupWebView();
                });
            }
        });
    }

    private void refreshLoginState() {
        if (isGone()) return;
        boolean has = AliyunApi.hasSession(requireContext());
        android.util.Log.d("AliyunLogin", "refreshLoginState has=" + has);
        webView.setVisibility(has ? View.GONE : View.VISIBLE);
        btnLogout.setVisibility(has ? View.VISIBLE : View.GONE);
        if (has) {
            // 会话在但源记录可能被删过：自动补回，返回云盘页即可见
            NetSourceStore.getInstance(requireContext()).ensureAliyunSource();
            tvStatus.setText("已登录阿里云盘");
            tvHint.setText("已登录，返回即可在云盘页选择阿里云盘音源");
        } else {
            setupWebView();
        }
    }

    @Override
    public void onDestroyView() {
        android.util.Log.d("AliyunLogin", "onDestroyView");
        super.onDestroyView();
        unregisterThemeReceiver();
        if (executor != null) {
            executor.shutdownNow();
            executor = null;
        }
    }
}
