package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.interfaces.ECPrivateKey;
import java.security.interfaces.ECPublicKey;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.ECPoint;
import java.security.spec.PKCS8EncodedKeySpec;
import java.security.spec.X509EncodedKeySpec;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

/**
 * 阿里云盘网页协议客户端（协议实现参考 BoxPlayer，GPL-3.0）。
 * 链路：网页 OAuth 扫码授权(WebView 截 code) → token/get 换 token
 *      → secp256k1 设备签名请求(adrive/v3/file/list / v2/file/get_download_url)
 *      → auth.aliyundrive.com/v2/account/token 续期
 * access_token 2h 时效；直链 4h 时效。
 * drive_id 必须以字符串形式进 JSON（数字会 400）。
 * 所有方法同步阻塞，调用方须在子线程执行。
 */
public class AliyunApi {

    private static final String TAG = "AliyunApi";
    public static final String API = "https://api.aliyundrive.com";
    public static final String AUTH = "https://auth.aliyundrive.com/v2/oauth/authorize";
    public static final String TOKEN_REFRESH = "https://auth.aliyundrive.com/v2/account/token";
    private static final String USER_API = "https://user.aliyundrive.com/v2/user/get";
    /** 网页端公开 client_id */
    private static final String CLIENT_ID = "25dzX3vbYqktVxyX";
    private static final String REDIRECT_URI = "https://www.aliyundrive.com/sign/callback";
    private static final String WEB_ORIGIN = "https://www.aliyundrive.com";
    public static final String USER_AGENT = "Mozilla/5.0 (Macintosh; Intel Mac OS X 10_15_7) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";

    private static final String PREFS = "aliyun_session";
    private static final String KEY_ACCESS = "access_token";
    private static final String KEY_REFRESH = "refresh_token";
    private static final String KEY_USER = "user_id";
    private static final String KEY_DEVICE = "device_id";
    private static final String KEY_PRIV = "device_priv";   // hex
    private static final String KEY_PUB = "device_pub";     // hex(未压缩65字节)
    private static final String KEY_EXPIRE = "expire_at";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    /** 手动跟随重定向用（跳转链里截 /sign/callback?code） */
    private static final OkHttpClient HTTP_NO_FOLLOW = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(false)
            .followSslRedirects(false)
            .build();

    /** 吸收 Set-Cookie 到内存会话（扫码会话专用，不落盘） */
    private static void absorbSetCookies(Response r, Map<String, String> store) {
        for (String s : r.headers("Set-Cookie")) {
            int i = s.indexOf(';');
            String nv = i > 0 ? s.substring(0, i) : s;
            int eq = nv.indexOf('=');
            if (eq > 0) store.put(nv.substring(0, eq).trim(), nv.substring(eq + 1).trim());
        }
    }

    private static String cookieHeader(Map<String, String> store) {
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : store.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append('=').append(e.getValue());
        }
        return sb.toString();
    }

    /** 取 URL query 参数；没有返回 null */
    private static String extractQueryParam(String url, String key) {
        if (url == null) return null;
        int q = url.indexOf('?');
        if (q < 0) return null;
        for (String pair : url.substring(q + 1).split("&")) {
            int eq = pair.indexOf('=');
            if (eq > 0 && key.equals(pair.substring(0, eq))) {
                return pair.substring(eq + 1);
            }
        }
        return null;
    }

    private static String firstNonEmpty(String a, String b) {
        return a != null && !a.isEmpty() ? a : b;
    }

    private final Context context;

    public AliyunApi(Context context) {
        this.context = context.getApplicationContext();
    }

    // ===== 登录 URL（WebView 打开，扫码后 302 到 REDIRECT_URI?code=...） =====

    public static String buildAuthorizeUrl(String state) {
        try {
            JSONObject st = new JSONObject();
            st.put("origin", WEB_ORIGIN + "/");
            st.put("boxplayerState", state);
            return AUTH
                    + "?login_type=custom&response_type=code"
                    + "&redirect_uri=" + java.net.URLEncoder.encode(REDIRECT_URI, "UTF-8")
                    + "&client_id=" + CLIENT_ID
                    + "&state=" + java.net.URLEncoder.encode(st.toString(), "UTF-8");
        } catch (Exception e) {
            return null;
        }
    }

    // ===== 数据结构 =====

    public static class DavItem {
        public String name;
        public String path;        // fileId
        public String url;         // aliyun://<driveId>/<fileId>
        public boolean isDirectory;
        public long size;
        public long modified;
        public String contentType;

        public DavItem(String name, String path, String url, boolean isDirectory,
                       long size, long modified, String contentType) {
            this.name = name;
            this.path = path;
            this.url = url;
            this.isDirectory = isDirectory;
            this.size = size;
            this.modified = modified;
            this.contentType = contentType;
        }
    }

    // ===== 纯协议扫码登录（passport havana，无授权页）=====

    /** 扫码会话：generate 与 query 须同 Cookie */
    public static class QrSession {
        public String t;
        public String ck;
        public String codeContent;   // 二维码内容（qrcodeCheck.htm?lgToken=...）
        public final Map<String, String> cookies = new HashMap<>();
        public final long bornAt = System.currentTimeMillis();
        /** 码有效期保守 3 分钟，到期自动换码 */
        public boolean expired() {
            return System.currentTimeMillis() - bornAt > 180_000L;
        }
    }

    /**
     * 申请扫码会话：
     * POST passport.aliyundrive.com/newlogin/qrcode/generate.do（appName=aliyun_drive&fromSite=52）
     * 返回 t/ck/codeContent，并种下会话 Cookie（query 轮询必须带回）。
     */
    public QrSession beginQrLogin() throws IOException {
        QrSession s = new QrSession();
        Request req = new Request.Builder()
                .url("https://passport.aliyundrive.com/newlogin/qrcode/generate.do"
                        + "?appName=aliyun_drive&fromSite=52")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://www.aliyundrive.com/")
                .header("Origin", "https://www.aliyundrive.com")
                .post(RequestBody.create("appName=aliyun_drive&fromSite=52",
                        MediaType.parse("application/x-www-form-urlencoded")))
                .build();
        try (Response r = HTTP.newCall(req).execute()) {
            String body = r.body() != null ? r.body().string() : "";
            absorbSetCookies(r, s.cookies);
            if (r.code() != 200) throw new IOException("HTTP " + r.code());
            JSONObject d = new JSONObject(body);
            JSONObject data = d.optJSONObject("content") != null
                    && d.optJSONObject("content").optJSONObject("data") != null
                    ? d.optJSONObject("content").optJSONObject("data") : d;
            s.t = data.optString("t", "");
            s.ck = data.optString("ck", "");
            s.codeContent = data.optString("codeContent", "");
            if (s.t.isEmpty() || s.codeContent.isEmpty()) {
                throw new IOException("二维码生成失败（" + body.substring(0,
                        Math.min(120, body.length())) + "）");
            }
            return s;
        } catch (JSONException e) {
            throw new IOException("二维码响应无效");
        }
    }

    /**
     * 轮询一次扫码状态。返回 content.data（含 qrCodeStatus：
     * NEW 待扫 / SCANED 已扫待确认 / CONFIRMED 已确认 / EXPIRED 过期 / CANCELED 取消）。
     */
    public JSONObject pollQrOnce(QrSession s) throws IOException {
        Request req = new Request.Builder()
                .url("https://passport.aliyundrive.com/newlogin/qrcode/query.do"
                        + "?appName=aliyun_drive&fromSite=52")
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://www.aliyundrive.com/")
                .header("Origin", "https://www.aliyundrive.com")
                .header("Cookie", cookieHeader(s.cookies))
                .post(RequestBody.create("t=" + s.t + "&ck=" + s.ck,
                        MediaType.parse("application/x-www-form-urlencoded")))
                .build();
        try (Response r = HTTP.newCall(req).execute()) {
            String body = r.body() != null ? r.body().string() : "";
            absorbSetCookies(r, s.cookies);
            if (r.code() != 200) throw new IOException("HTTP " + r.code());
            JSONObject d = new JSONObject(body);
            JSONObject content = d.optJSONObject("content");
            JSONObject data = content != null ? content.optJSONObject("data") : null;
            return data != null ? data : new JSONObject();
        } catch (JSONException e) {
            throw new IOException("轮询响应无效");
        }
    }

    /**
     * 扫码确认后完成登录。confirmedData = query.do 的 content.data：
     * 优先级 1) redirectUrl/iframeRedirectUrl 等跳转链里的 OAuth code → 走既有 loginByCode；
     * 2) 直接携带 accessToken/refreshToken → 落会话；
     * 3) bizExt（base64 JSON，老协议）内藏令牌 → 递归搜索后落会话。
     * 全部失败返回 false（调用方提示重试；完整响应已记日志供迭代）。
     */
    public boolean completeQrLogin(QrSession s, JSONObject confirmedData) {
        try {
            // 1) 跳转 URL 里的 code
            String[] urlKeys = {"iframeRedirectUrl", "redirectUrl", "parentRedirectUrl",
                    "replaceUrl", "redirect"};
            for (String key : urlKeys) {
                String u = confirmedData.optString(key, "");
                if (u.isEmpty()) continue;
                String code = extractQueryParam(u, "code");
                if (code != null && !code.isEmpty()) {
                    loginByCode(code);
                    return true;
                }
                // 跳转链：跟随重定向直到 /sign/callback?code=（带 passport 会话 Cookie）
                code = followForCode(u, s);
                if (code != null) {
                    loginByCode(code);
                    return true;
                }
            }
            // 2) 直接令牌
            String at = firstNonEmpty(confirmedData.optString("accessToken", ""),
                    confirmedData.optString("access_token", ""));
            String rt = firstNonEmpty(confirmedData.optString("refreshToken", ""),
                    confirmedData.optString("refresh_token", ""));
            if (!at.isEmpty() || !rt.isEmpty()) {
                saveTokensAndKeys(at, rt, confirmedData.optString("userId",
                        confirmedData.optString("user_id", "")));
                return true;
            }
            // 3) bizExt 递归搜索（老 listen 协议：base64 JSON）
            String biz = confirmedData.optString("bizExt", "");
            if (!biz.isEmpty()) {
                JSONObject found = new JSONObject();
                if (deepSearchTokens(new JSONObject(new String(
                        android.util.Base64.decode(biz, android.util.Base64.DEFAULT),
                        StandardCharsets.UTF_8)), found, 0)) {
                    if (found.length() > 0) {
                        saveTokensAndKeys(found.optString("at", ""), found.optString("rt", ""),
                                found.optString("uid", ""));
                        return true;
                    }
                }
            }
            Log.e(TAG, "扫码确认但未识别登录数据: " + confirmedData);
            return false;
        } catch (Exception e) {
            Log.e(TAG, "扫码登录完成失败: " + e.getMessage());
            return false;
        }
    }

    /** 跟随重定向链（≤6 跳）找 /sign/callback?code= */
    private String followForCode(String startUrl, QrSession s) {
        String u = startUrl;
        for (int i = 0; i < 6 && u != null; i++) {
            Request.Builder rb = new Request.Builder().url(u)
                    .header("User-Agent", USER_AGENT)
                    .header("Referer", "https://auth.aliyundrive.com/");
            if (u.contains("passport.aliyundrive.com") && !s.cookies.isEmpty()) {
                rb.header("Cookie", cookieHeader(s.cookies));
            }
            try (Response r = HTTP_NO_FOLLOW.newCall(rb.get().build()).execute()) {
                String loc = r.header("Location");
                if (loc != null && !loc.isEmpty()) {
                    u = loc.startsWith("http") ? loc
                            : android.net.Uri.parse(u).buildUpon().path(loc).build().toString();
                    String code = extractQueryParam(u, "code");
                    if (code != null && !code.isEmpty() && u.contains("/sign/callback")) {
                        return code;
                    }
                    continue;
                }
                String code = extractQueryParam(u, "code");
                if (code != null && !code.isEmpty() && u.contains("/sign/callback")) return code;
                return null;
            } catch (Exception e) {
                return null;
            }
        }
        String code = u != null ? extractQueryParam(u, "code") : null;
        return (code != null && !code.isEmpty() && u != null && u.contains("/sign/callback"))
                ? code : null;
    }

    /** bizExt 深度搜索：JSON 内任意层级里找 accessToken/refreshToken/userId */
    private static boolean deepSearchTokens(Object node, JSONObject out, int depth)
            throws JSONException {
        if (depth > 5 || out.length() >= 3) return out.length() >= 2;
        if (node instanceof JSONObject) {
            JSONObject o = (JSONObject) node;
            java.util.Iterator<String> kit = o.keys();
            while (kit.hasNext()) {
                String k = kit.next();
                Object v = o.opt(k);
                if (v instanceof String) {
                    String lk = k.toLowerCase();
                    if ((lk.contains("accesstoken") || lk.equals("at")) && out.optString("at").isEmpty()) {
                        out.put("at", (String) v);
                    } else if (lk.contains("refresh") && ((String) v).length() > 20
                            && out.optString("rt").isEmpty()) {
                        out.put("rt", (String) v);
                    } else if ((lk.equals("userid") || lk.equals("uid") || lk.equals("uk"))
                            && out.optString("uid").isEmpty()) {
                        out.put("uid", (String) v);
                    } else if (((String) v).trim().startsWith("{")) {
                        try {
                            deepSearchTokens(new JSONObject((String) v), out, depth + 1);
                        } catch (JSONException ignored) {
                        }
                    }
                } else if (v instanceof org.json.JSONArray) {
                    org.json.JSONArray a = (org.json.JSONArray) v;
                    for (int i = 0; i < a.length(); i++) deepSearchTokens(a.opt(i), out, depth + 1);
                } else if (v instanceof JSONObject) {
                    deepSearchTokens(v, out, depth + 1);
                }
            }
        }
        return out.length() >= 1;
    }

    /** 令牌直接落会话（与 loginByCode 同规格：设备密钥缺失时生成） */
    private void saveTokensAndKeys(String access, String refresh, String userId) throws IOException {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (TextUtils.isEmpty(p.getString(KEY_PRIV, ""))) {
            String[] device = genDeviceKeys();
            if (device == null) throw new IOException("设备密钥生成失败，请重试");
            p.edit().putString(KEY_DEVICE, device[0])
                    .putString(KEY_PRIV, device[1])
                    .putString(KEY_PUB, device[2]).apply();
        }
        if (TextUtils.isEmpty(refresh) && TextUtils.isEmpty(access)) {
            throw new IOException("缺少登录令牌");
        }
        // 有 refresh 无 access：立即续期取 access
        if (TextUtils.isEmpty(access)) {
            if (!refreshSession()) throw new IOException("令牌刷新失败");
            return;
        }
        p.edit()
                .putString(KEY_ACCESS, access)
                .putString(KEY_REFRESH, refresh)
                .putString(KEY_USER, userId == null ? "" : userId)
                .putLong(KEY_EXPIRE, System.currentTimeMillis() + 7200_000L)
                .apply();
    }

    // ===== 会话存取 =====

    public static boolean hasSession(Context context) {
        SharedPreferences p = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String at = p.getString(KEY_ACCESS, "");
        boolean fresh = p.getLong(KEY_EXPIRE, 0) > System.currentTimeMillis() + 60_000L;
        return !TextUtils.isEmpty(at) && !TextUtils.isEmpty(p.getString(KEY_REFRESH, "")) && fresh;
    }

    public static void clearSession(Context context) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        invalidateUrlCache();
    }

    /** 授权码换 token 并生成设备签名密钥（登录页截到 code 后调用） */
    public boolean loginByCode(String code) throws IOException {
        JSONObject body = new JSONObject();
        try {
            body.put("code", code);
        } catch (JSONException ignored) {
        }
        JSONObject d = postJson(API + "/token/get", body, emptyHeaders());
        if (d == null) throw new IOException("授权码换 token 失败");
        JSONObject info = d.optJSONObject("token_info");
        if (info == null) info = d.optJSONObject("tokenInfo");
        if (info == null) info = d;
        String access = info.optString("access_token", info.optString("accessToken"));
        String refresh = info.optString("refresh_token", info.optString("refreshToken"));
        String userId = info.optString("user_id", info.optString("userId", ""));
        long expiresIn = info.optLong("expires_in", info.optLong("expiresIn", 7200));
        if (TextUtils.isEmpty(access) || TextUtils.isEmpty(refresh)) {
            throw new IOException("登录响应缺少令牌");
        }
        // 设备密钥（首登生成，永久保存绑定设备身份；生成失败视为登录失败，不落半套状态）
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        if (TextUtils.isEmpty(p.getString(KEY_PRIV, ""))) {
            String[] device = genDeviceKeys();
            if (device == null) {
                throw new IOException("设备密钥生成失败，请重试");
            }
            p.edit().putString(KEY_DEVICE, device[0])
                    .putString(KEY_PRIV, device[1])
                    .putString(KEY_PUB, device[2]).apply();
        }
        p.edit()
                .putString(KEY_ACCESS, access)
                .putString(KEY_REFRESH, refresh)
                .putString(KEY_USER, userId)
                .putLong(KEY_EXPIRE, System.currentTimeMillis() + (expiresIn - 60) * 1000L)
                .apply();
        return true;
    }

    /** secp256k1 域参数（Android KeyFactory 不认该曲线名，手工构造 AlgorithmParameterSpec） */
    private static java.security.spec.ECParameterSpec secp256k1Spec() {
        BigInteger p = new BigInteger("fffffffffffffffffffffffffffffffffffffffffffffffffffffffefffffc2f", 16);
        BigInteger a = BigInteger.ZERO;
        BigInteger b = new BigInteger("7", 16);
        BigInteger gx = new BigInteger("79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", 16);
        BigInteger gy = new BigInteger("483ada7726a3c4655da4fbfc0e1108a8fd17b448a68554199c47d08ffb10d4b8", 16);
        BigInteger n = new BigInteger("fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", 16);
        java.security.spec.EllipticCurve curve = new java.security.spec.EllipticCurve(
                new java.security.spec.ECFieldFp(p), a, b);
        java.security.spec.ECPoint g = new java.security.spec.ECPoint(gx, gy);
        return new java.security.spec.ECParameterSpec(curve, g, n, 1);
    }

    /** 生成设备密钥对：[deviceId, privHex, pubHex65]，secp256k1 */
    private static String[] genDeviceKeys() {
        try {
            KeyPairGenerator kpg = KeyPairGenerator.getInstance("EC");
            kpg.initialize(secp256k1Spec(), new SecureRandom());
            KeyPair kp = kpg.generateKeyPair();
            String privHex = fixHex32(toHex(((ECPrivateKey) kp.getPrivate()).getS().toByteArray()));
            ECPoint w = ((ECPublicKey) kp.getPublic()).getW();
            String pubHex = "04" + fixHex32(toHex(w.getAffineX().toByteArray())) + fixHex32(toHex(w.getAffineY().toByteArray()));
            return new String[]{UUID.randomUUID().toString(), privHex, pubHex};
        } catch (Exception e) {
            Log.e(TAG, "设备密钥生成失败: " + e.getMessage());
            return null;
        }
    }

    /** refreshToken 续期；失效时清会话返回 false（浏览层引导重扫） */
    public boolean refreshSession() {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String refresh = p.getString(KEY_REFRESH, "");
            if (TextUtils.isEmpty(refresh)) {
                clearSession(context);
                return false;
            }
            JSONObject body = new JSONObject();
            body.put("grant_type", "refresh_token");
            body.put("refresh_token", refresh);
            JSONObject d = postJson(TOKEN_REFRESH, body, emptyHeaders());
            if (d == null) return false;
            JSONObject info = d.optJSONObject("token_info");
            if (info == null) info = d;
            String access = info.optString("access_token");
            String newRefresh = info.optString("refresh_token", refresh);
            if (TextUtils.isEmpty(access)) {
                clearSession(context);
                return false;
            }
            long expiresIn = info.optLong("expires_in", 7200);
            p.edit()
                    .putString(KEY_ACCESS, access)
                    .putString(KEY_REFRESH, newRefresh)
                    .putLong(KEY_EXPIRE, System.currentTimeMillis() + (expiresIn - 60) * 1000L)
                    .apply();
            return true;
        } catch (Exception e) {
            Log.e(TAG, "会话刷新异常: " + e.getMessage());
            return false;
        }
    }

    // ===== 签名请求头 =====

    private Map<String, String> apiHeaders() throws IOException {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String access = p.getString(KEY_ACCESS, "");
        if (TextUtils.isEmpty(access)) throw new IOException("AUTH_EXPIRED");
        // 会话数据不完整（历史损坏记录）：按未登录处理，引导重扫
        if (TextUtils.isEmpty(p.getString(KEY_PRIV, ""))) {
            clearSession(context);
            throw new IOException("AUTH_EXPIRED");
        }
        String userId = p.getString(KEY_USER, "");
        String deviceId = p.getString(KEY_DEVICE, "");
        String privHex = p.getString(KEY_PRIV, "");
        String signature = deviceSign(privHex, userId, deviceId);
        Map<String, String> h = new HashMap<>();
        h.put("Authorization", "Bearer " + access);
        h.put("Content-Type", "application/json");
        h.put("x-device-id", deviceId);
        h.put("x-signature", signature + "01");
        h.put("x-request-id", UUID.randomUUID().toString());
        h.put("Origin", WEB_ORIGIN);
        h.put("Referer", WEB_ORIGIN + "/");
        h.put("User-Agent", USER_AGENT);
        return h;
    }

    /** secp256k1 对 SHA256(":{deviceId}:{userId}:0") 签名，返回 hex（r||s 各 32 字节，RFC6979 确定性）。
     *  纯 Java 实现：Android 各提供方对 secp256k1/预哈希签名支持残缺（Conscrypt 抛
     *  Unknown BoringSSL error、BC 被剥离 JCE），JCA 路线全部放弃。 */
    private static String deviceSign(String privHex, String userId, String deviceId) throws IOException {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(
                    (":" + deviceId + ":" + userId + ":0").getBytes(StandardCharsets.UTF_8));
            BigInteger d = new BigInteger(1, hexToBytes(fixHex32(privHex)));
            BigInteger z = new BigInteger(1, digest);
            if (d.signum() <= 0 || d.compareTo(N) >= 0) throw new IOException("私钥越界");
            BigInteger[] rs = ecdsaSign(d, z);
            byte[] out = new byte[64];
            byte[] rb = fix32(rs[0].toByteArray());
            byte[] sb = fix32(rs[1].toByteArray());
            System.arraycopy(rb, 0, out, 0, 32);
            System.arraycopy(sb, 0, out, 32, 32);
            return toHex(out);
        } catch (IOException e) {
            throw e;
        } catch (Exception e) {
            throw new IOException("设备签名失败: " + e.getMessage());
        }
    }

    // ===== 纯 Java secp256k1 ECDSA（RFC6979 确定性 k）=====

    private static final BigInteger P = new BigInteger(
            "fffffffffffffffffffffffffffffffffffffffffffffffffffffffefffffc2f", 16);
    private static final BigInteger N = new BigInteger(
            "fffffffffffffffffffffffffffffffebaaedce6af48a03bbfd25e8cd0364141", 16);
    private static final BigInteger G_X = new BigInteger(
            "79be667ef9dcbbac55a06295ce870b07029bfcdb2dce28d959f2815b16f81798", 16);
    private static final BigInteger G_Y = new BigInteger(
            "483ada7726a3c4655da4fbfc0e1108a8fd17b448a68554199c47d08ffb10d4b8", 16);

    /** 点（仿射坐标；无穷远点用 null 表示） */
    private static BigInteger[] pointAdd(BigInteger[] a, BigInteger[] b) {
        if (a == null) return b;
        if (b == null) return a;
        if (a[0].equals(b[0])) {
            if (a[1].equals(b[1])) return pointDouble(a);
            return null;
        }
        BigInteger l = b[1].subtract(a[1]).multiply(b[0].subtract(a[0]).modInverse(P)).mod(P);
        BigInteger x = l.multiply(l).subtract(a[0]).subtract(b[0]).mod(P);
        BigInteger y = l.multiply(a[0].subtract(x)).subtract(a[1]).mod(P);
        return new BigInteger[]{x, y};
    }

    private static BigInteger[] pointDouble(BigInteger[] a) {
        if (a == null || a[1].signum() == 0) return null;
        // λ = 3x² / (2y)
        BigInteger l = a[0].multiply(a[0]).multiply(java.math.BigInteger.valueOf(3))
                .multiply(a[1].multiply(java.math.BigInteger.valueOf(2)).modInverse(P)).mod(P);
        BigInteger x = l.multiply(l).subtract(a[0].multiply(java.math.BigInteger.valueOf(2))).mod(P);
        BigInteger y = l.multiply(a[0].subtract(x)).subtract(a[1]).mod(P);
        return new BigInteger[]{x, y};
    }

    /** 标量乘 k·G */
    private static BigInteger[] pointMul(BigInteger k) {
        BigInteger[] r = null;
        BigInteger[] add = {G_X, G_Y};
        while (k.signum() > 0) {
            if (k.testBit(0)) r = pointAdd(r, add);
            add = pointDouble(add);
            k = k.shiftRight(1);
        }
        return r;
    }

    private static byte[] fix32(byte[] b) {
        byte[] out = new byte[32];
        if (b.length >= 32) {
            System.arraycopy(b, b.length - 32, out, 0, 32);
        } else {
            System.arraycopy(b, 0, out, 32 - b.length, b.length);
        }
        return out;
    }


    private static BigInteger[] ecdsaSign(BigInteger d, BigInteger z) throws IOException {
        try {
            // RFC6979 3.2：h1 = bits2octets(z)；bx = int2octets(d) || h1（两者都要拼！）
            byte[] dBytes = fix32(d.toByteArray());
            byte[] zOctets = fix32(N.add(z).mod(N).toByteArray()); // bits2octets：z mod n 再取 32 字节
            byte[] bx = join(dBytes, zOctets);

            byte[] V = new byte[32];
            java.util.Arrays.fill(V, (byte) 1);                        // b) V = 0x01...
            byte[] K = new byte[32];                                   // c) K = 0x00...
            javax.crypto.Mac mac = javax.crypto.Mac.getInstance("HmacSHA256");
            mac.init(new javax.crypto.spec.SecretKeySpec(K, "HmacSHA256"));
            K = mac.doFinal(join(V, new byte[]{0}, bx));              // d) K = HMAC(K, V||0x00||bx)
            mac.init(new javax.crypto.spec.SecretKeySpec(K, "HmacSHA256"));
            V = mac.doFinal(V);                                       // e) V = HMAC(K,V)
            K = mac.doFinal(join(V, new byte[]{1}, bx));              // f) K = HMAC(K, V||0x01||bx)
            mac.init(new javax.crypto.spec.SecretKeySpec(K, "HmacSHA256"));
            V = mac.doFinal(V);                                       // g) V = HMAC(K,V)
            while (true) {
                V = mac.doFinal(V);                                   // h2) t = V
                BigInteger k = new BigInteger(1, V);
                if (k.signum() > 0 && k.compareTo(N) < 0) {
                    BigInteger[] R = pointMul(k);
                    if (R != null) {
                        BigInteger r = R[0].mod(N);
                        if (r.signum() != 0) {
                            BigInteger s = k.modInverse(N)
                                    .multiply(z.add(r.multiply(d)).mod(N)).mod(N);
                            // 低 s 规范化（k256 签名输出即低 s）
                            if (s.compareTo(N.shiftRight(1)) > 0) s = N.subtract(s);
                            if (s.signum() != 0) return new BigInteger[]{r, s};
                        }
                    }
                }
                V = mac.doFinal(join(V, new byte[]{0}));              // 重置：K = HMAC(K, V||0x00)
                K = mac.doFinal(V);
                mac.init(new javax.crypto.spec.SecretKeySpec(K, "HmacSHA256"));
                V = mac.doFinal(V);
            }
        } catch (Exception e) {
            throw new IOException("ECDSA 计算失败: " + e.getMessage());
        }
    }

    private static byte[] join(byte[]... parts) {
        int n = 0;
        for (byte[] p : parts) n += p.length;
        byte[] out = new byte[n];
        int i = 0;
        for (byte[] p : parts) {
            System.arraycopy(p, 0, out, i, p.length);
            i += p.length;
        }
        return out;
    }



    // ===== 业务 API =====

    /** 拿三个云空间 drive id：[resource, backup, default] */
    public String[] getDrives() throws IOException {
        JSONObject d = postJson(USER_API, new JSONObject(), apiHeaders());
        if (d == null) throw new IOException("获取云空间信息失败");
        return new String[]{
                d.optString("resource_drive_id"),
                d.optString("backup_drive_id"),
                d.optString("default_drive_id")};
    }

    /**
     * 列目录。dirUrl 形如 aliyun://<driveId>/<fileId>；fileId 为 root 表示根。
     * 音乐通常在资源盘（resource_drive_id）。
     */
    public List<DavItem> listDir(String driveId, String folderId) throws IOException {
        if (driveId == null || folderId == null) throw new IOException("目录参数缺失");
        JSONObject body = new JSONObject();
        try {
            body.put("drive_id", driveId);          // 必须字符串
            body.put("parent_file_id", "root".equals(folderId) ? "root" : folderId);
            body.put("limit", 200);
            body.put("order_by", "name");
            body.put("order_direction", "ASC");
        } catch (JSONException e) {
            throw new IOException(e);
        }
        List<DavItem> out = new ArrayList<>();
        String marker = "";
        while (true) {
            try {
                if (!marker.isEmpty()) body.put("marker", marker);
            } catch (JSONException ignored) {
            }
            JSONObject d = postJson(API + "/adrive/v3/file/list", body, apiHeaders());
            if (d == null) throw new IOException("列目录失败");
            JSONArray items = d.optJSONArray("items");
            if (items != null) {
                for (int i = 0; i < items.length(); i++) {
                    JSONObject f = items.optJSONObject(i);
                    if (f == null) continue;
                    boolean dir = "folder".equals(f.optString("type"));
                    String name = f.optString("name", "");
                    String fileId = f.optString("file_id", "");
                    if (name.isEmpty() || fileId.isEmpty()) continue;
                    // 文件按音乐扩展名过滤（目录全保留），对齐 WebDavScanner 策略
                    if (!dir && !WebDavScanner.isMusicFile(name)) continue;
                    long size = f.optLong("size", 0);
                    long modified = parseTime(f.optString("updated_at"));
                    String ct = f.optString("mime_type", "");
                    out.add(new DavItem(name, fileId,
                            "aliyun://" + driveId + "/" + fileId,
                            dir, size, modified, ct));
                }
            }
            marker = d.optString("next_marker", "");
            if (marker.isEmpty()) break;
        }
        return out;
    }

    /** fileId → 播放直链（4h 时效，轻缓存 3.5h） */
    public String resolveUrl(String driveId, String fileId) throws IOException {
        if (driveId == null || fileId == null) return null;
        long now = System.currentTimeMillis();
        if (cachedUrl != null && cachedKey.equals(driveId + "/" + fileId)
                && now - cachedAt < 210 * 60_000L) {
            return cachedUrl;
        }
        JSONObject body = new JSONObject();
        try {
            body.put("drive_id", driveId);
            body.put("file_id", fileId);
            body.put("expire_sec", 14400);
        } catch (JSONException e) {
            throw new IOException(e);
        }
        JSONObject d = postJson(API + "/v2/file/get_download_url", body, apiHeaders());
        if (d == null) throw new IOException("获取直链失败");
        String url = d.optString("url", d.optString("download_url"));
        if (TextUtils.isEmpty(url)) throw new IOException("阿里未返回下载直链");
        cachedUrl = url;
        cachedKey = driveId + "/" + fileId;
        cachedAt = now;
        return url;
    }

    /** 带过期自动续期的直链解析 */
    public String resolveUrlWithRefresh(String driveId, String fileId) throws IOException {
        try {
            return resolveUrl(driveId, fileId);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && refreshSession()) {
                return resolveUrl(driveId, fileId);
            }
            throw e;
        }
    }

    private static String cachedUrl;
    private static String cachedKey = "";
    private static long cachedAt;

    public static void invalidateUrlCache() {
        cachedUrl = null;
        cachedKey = "";
        cachedAt = 0;
    }

    /** 播放直链所需请求头 */
    public static Map<String, String> playHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", USER_AGENT);
        h.put("Referer", WEB_ORIGIN + "/");
        return h;
    }

    // ===== HTTP 与工具 =====

    private static Map<String, String> emptyHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("Content-Type", "application/json");
        return h;
    }

    private JSONObject postJson(String url, JSONObject body, Map<String, String> headers)
            throws IOException {
        Request.Builder rb = new Request.Builder().url(url)
                .post(RequestBody.create(body.toString(),
                        MediaType.parse("application/json; charset=utf-8")));
        for (Map.Entry<String, String> e : headers.entrySet()) {
            rb.header(e.getKey(), e.getValue());
        }
        try (Response r = HTTP.newCall(rb.build()).execute()) {
            String t = r.body() != null ? r.body().string() : "";
            if (r.code() == 401) throw new IOException("AUTH_EXPIRED");
            if (r.code() != 200) {
                // 400 时看响应体里阿里自己的 code
                if (r.code() == 400) {
                    try {
                        JSONObject e = new JSONObject(t);
                        String code = e.optString("code", "");
                        if (code.contains("AccessToken") || code.contains("NotFound.Login")) {
                            throw new IOException("AUTH_EXPIRED");
                        }
                    } catch (JSONException ignored) {
                    }
                }
                throw new IOException("HTTP " + r.code() + ": "
                        + t.substring(0, Math.min(120, t.length())));
            }
            try {
                return new JSONObject(t);
            } catch (JSONException e) {
                return null;
            }
        }
    }

    private static long parseTime(String iso) {
        if (iso == null || iso.isEmpty()) return 0;
        try {
            String s = iso.replace("Z", "+0000").replace("T", " ");
            java.text.SimpleDateFormat[] fmts = {
                    new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ssSSS"),
                    new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm:ssZ"),
            };
            for (java.text.SimpleDateFormat f : fmts) {
                try {
                    return f.parse(s).getTime();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    private static String toHex(byte[] b) {
        StringBuilder sb = new StringBuilder();
        for (byte x : b) sb.append(String.format("%02x", x));
        return sb.toString();
    }

    private static byte[] hexToBytes(String hex) {
        int len = hex.length();
        byte[] out = new byte[len / 2];
        for (int i = 0; i < len; i += 2) {
            out[i / 2] = (byte) ((Character.digit(hex.charAt(i), 16) << 4)
                    + Character.digit(hex.charAt(i + 1), 16));
        }
        return out;
    }

    /** BigInteger.toHexString 可能带前导零/符号位，规整为 64 hex */
    private static String fixHex32(String hex) {
        if (hex.length() % 2 != 0) hex = "0" + hex;
        // 去前导 00
        int i = 0;
        while (i < hex.length() - 2 && hex.charAt(i) == '0' && hex.charAt(i + 1) == '0') i += 2;
        hex = hex.substring(i);
        if (hex.length() < 64) {
            StringBuilder sb = new StringBuilder(64);
            for (int j = 0; j < 64 - hex.length(); j++) sb.append('0');
            hex = sb.append(hex).toString();
        } else if (hex.length() > 64) {
            hex = hex.substring(hex.length() - 64);
        }
        return hex;
    }
}
