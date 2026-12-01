package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.text.TextUtils;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.net.URLEncoder;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

import okhttp3.FormBody;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 天翼云盘 PC 端接口客户端（移植自验证过的独立验证程序，协议实现参考 BoxPlayer，GPL-3.0）。
 * 链路：扫码登录(unifyLoginForPC→getUUID→qrcodeLoginState→getSessionForPC)
 *      → HMAC-SHA1 签名请求(listFiles / getFileDownloadUrl)
 * 直链约 5 分钟时效：resolveUrl 内做时效判定的轻缓存，过期自动重取。
 * 所有方法同步阻塞，调用方须在子线程执行。
 */
public class Cloud189Api {

    private static final String TAG = "Cloud189Api";
    private static final String WEB = "https://cloud.189.cn";
    private static final String AUTH = "https://open.e.189.cn";
    private static final String API = "https://api.cloud.189.cn";
    private static final String RETURN_URL = "https://m.cloud.189.cn/zhuanti/2020/loginErrorPc/index.html";
    private static final String APP_ID = "8025431004";
    private static final String CLIENT_TYPE = "10020";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
            + "(KHTML, like Gecko) Chrome/122.0.0.0 Safari/537.36";
    /** 个人云根目录 */
    public static final String ROOT_ID = "-11";

    private static final String PREFS = "cloud189_session";
    private static final String KEY_KEY = "session_key";
    private static final String KEY_SECRET = "session_secret";
    private static final String KEY_REFRESH = "refresh_token";
    private static final String KEY_USER = "user_id";
    private static final String KEY_EXPIRE = "expire_at";

    // ===== 数据结构 =====

    /** 目录/文件项（与 WebDavScanner.DavItem 同型，MainFragment 统一消费） */
    public static class DavItem {
        public String name;
        public String path;        // fileId（目录导航/文件解析都用它）
        public String url;         // cloud189://<fileId> 播放占位 URI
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

    /** 扫码会话 */
    public static class QrSession {
        public String lt;
        public String reqId;
        public String paramId;
        public String uuid;
        public String encryuuid;
        public long bornAt = System.currentTimeMillis();
    }

    /** 扫码状态 */
    public static class QrStatus {
        public static final int WAITING = 0;   // 待扫码
        public static final int EXPIRED = 1;   // 过期（需换码）
        public static final int CONFIRMED = 2; // 已确认（完成）
        public static final int ERROR = 3;
        public int state = ERROR;
        public String message;
    }

    // ===== HTTP =====

    /** 全局共享 OkHttpClient：每实例独立连接池会随实例数爆炸（连接线程洪水），必须单例 */
    private static final OkHttpClient SHARED_CLIENT = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .followRedirects(false)
            .build();

    private final OkHttpClient client;
    private final Context context;
    /** 登录过程 Cookie（跨 open.e.189.cn 域累积）；注意：实例间不共享（登录态独立） */
    private final Map<String, String> loginCookies = new HashMap<>();

    public Cloud189Api(Context context) {
        this.context = context.getApplicationContext();
        this.client = SHARED_CLIENT;
    }

    private Response http(String method, String url, Map<String, String> headers,
                          FormBody body) throws IOException {
        return http(method, url, headers, body, false);
    }

    /**
     * @param followRedirects true=手动跟随 301/302/303/307/308（累计 Cookie，最多 6 跳），
     *                        供登录链路使用；签名 API 用 false 保持单跳
     */
    private Response http(String method, String url, Map<String, String> headers,
                          FormBody body, boolean followRedirects) throws IOException {
        String m = method;
        String u = url;
        FormBody b = body;
        for (int hop = 0; hop <= 6; hop++) {
            Request.Builder rb = new Request.Builder().url(u);
            rb.header("User-Agent", USER_AGENT);
            if (headers != null) {
                for (Map.Entry<String, String> e : headers.entrySet()) {
                    rb.header(e.getKey(), e.getValue());
                }
            }
            // 换 URL 后重挂 Cookie（登录域累积）
            String ck = cookieHeader();
            if (ck != null) rb.header("Cookie", ck);
            if ("POST".equals(m)) {
                rb.post(b != null ? b : new FormBody.Builder().build());
            }
            Response r = client.newCall(rb.build()).execute();
            if (followRedirects && hop < 6) {
                int code = r.code();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = r.header("Location");
                    absorbCookies(r);
                    r.close();
                    if (loc == null || loc.isEmpty()) return null;
                    if (loc.startsWith("http")) {
                        u = loc;
                    } else {
                        String base = getBaseUrlOf(u);
                        u = base + (loc.startsWith("/") ? loc.substring(1) : loc);
                    }
                    if (code == 303) {
                        m = "GET";
                        b = null;
                    }
                    continue;
                }
            }
            return r;
        }
        throw new IOException("重定向次数过多");
    }

    private static String getBaseUrlOf(String url) {
        int idx = url.indexOf("://");
        if (idx < 0) return url;
        int slash = url.indexOf('/', idx + 3);
        return slash > 0 ? url.substring(0, slash + 1) : url + "/";
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    // ===== 登录（步骤均同步；两分钟二维码由 UI 层计时换码） =====

    /** 生成新的二维码会话 */
    public QrSession beginQrLogin() throws IOException {
        // 每轮新码从干净 Cookie 状态开始（失败轮次的残留会导致登录页返回空）
        loginCookies.clear();
        // 1) 登录页参数
        String u1 = WEB + "/api/portal/unifyLoginForPC.action?appId=" + APP_ID
                + "&clientType=" + CLIENT_TYPE + "&returnURL=" + enc(RETURN_URL)
                + "&timeStamp=" + System.currentTimeMillis();
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "text/html,*/*");
        h.put("Referer", WEB);
        try (Response r = http("GET", u1, h, null, true)) {
            absorbCookies(r);
            String page = r.body() != null ? r.body().string() : "";
            QrSession s = new QrSession();
            s.lt = grab(page, "lt\\s*=\\s*\"(.+?)\"");
            s.reqId = grab(page, "reqId\\s*=\\s*\"(.+?)\"");
            s.paramId = grab(page, "paramId\\s*=\\s*\"(.+?)\"");
            if (TextUtils.isEmpty(s.lt) || TextUtils.isEmpty(s.reqId) || TextUtils.isEmpty(s.paramId)) {
                Log.e(TAG, "登录页参数解析失败 lt=" + s.lt + " reqId=" + s.reqId
                        + " HTTP=" + r.code() + " body=" + page.substring(0, Math.min(150, page.length())));
                return null;
            }
            // 2) 二维码 UUID
            Map<String, String> h2 = new HashMap<>();
            h2.put("Accept", "application/json;charset=UTF-8");
            h2.put("Referer", AUTH);
            try (Response r2 = http("POST", AUTH + "/api/logbox/oauth2/getUUID.do", h2,
                    new FormBody.Builder().add("appId", APP_ID).build())) {
                absorbCookies(r2);
                String t = r2.body() != null ? r2.body().string() : "";
                JSONObject d = parse(t);
                if (d == null) return null;
                s.uuid = d.optString("uuid");
                s.encryuuid = d.optString("encryuuid");
                if (TextUtils.isEmpty(s.uuid) || TextUtils.isEmpty(s.encryuuid)) {
                    Log.e(TAG, "getUUID 失败: " + t.substring(0, Math.min(200, t.length())));
                    return null;
                }
                return s;
            }
        }
    }

    private void absorbCookies(Response r) {
        List<String> cookies = r.headers("Set-Cookie");
        for (String raw : cookies) {
            String name, rest;
            int eq = raw.indexOf('=');
            if (eq <= 0) continue;
            name = raw.substring(0, eq).trim();
            rest = raw.substring(eq + 1);
            String val = rest.split(";", 2)[0].trim();
            if (!val.isEmpty() && !"deleted".equalsIgnoreCase(val)) {
                loginCookies.put(name, val);
            }
        }
    }

    private String cookieHeader() {
        if (loginCookies.isEmpty()) return null;
        StringBuilder sb = new StringBuilder();
        for (Map.Entry<String, String> e : loginCookies.entrySet()) {
            if (sb.length() > 0) sb.append("; ");
            sb.append(e.getKey()).append("=").append(e.getValue());
        }
        return sb.toString();
    }

    /**
     * 原始 Socket 宽容 POST：响应头允许含非 ASCII 非法值（天翼确认页 "lt: 二维码登录成功"）。
     * 仅用于 qrcodeLoginState.do；返回响应体字符串（截到 64KB）。失败返回 null。
     */
    private String rawPost(String urlStr, Cloud189Api.QrSession qr, FormBody body) {
        java.net.URL url = null;
        try {
            url = new java.net.URL(urlStr);
        } catch (Exception e) {
            return null;
        }
        boolean https = "https".equals(url.getProtocol());
        int port = url.getPort() > 0 ? url.getPort() : (https ? 443 : 80);
        java.net.Socket raw = null;
        try {
            javax.net.SocketFactory factory = https
                    ? javax.net.ssl.HttpsURLConnection.getDefaultSSLSocketFactory()
                    : javax.net.SocketFactory.getDefault();
            raw = factory.createSocket();
            raw.connect(new java.net.InetSocketAddress(url.getHost(), port), 15000);
            raw.setSoTimeout(15000);
            // 拼 Cookie
            String ck = cookieHeader();
            StringBuilder req = new StringBuilder();
            req.append("POST ").append(url.getPath())
                    .append(url.getQuery() != null ? "?" + url.getQuery() : "")
                    .append(" HTTP/1.1\r\n");
            req.append("Host: ").append(url.getHost()).append("\r\n");
            req.append("User-Agent: ").append(USER_AGENT).append("\r\n");
            req.append("Accept: application/json;charset=UTF-8\r\n");
            req.append("Referer: ").append(AUTH).append("\r\n");
            req.append("Reqid: ").append(qr.reqId).append("\r\n");
            req.append("lt: ").append(qr.lt).append("\r\n");
            if (ck != null) req.append("Cookie: ").append(ck).append("\r\n");
            // body 转回 urlencoded
            StringBuilder form = new StringBuilder();
            for (int i = 0; i < body.size(); i++) {
                if (form.length() > 0) form.append('&');
                form.append(enc(body.name(i))).append('=').append(enc(body.value(i)));
            }
            byte[] payload = form.toString().getBytes("UTF-8");
            req.append("Content-Type: application/x-www-form-urlencoded\r\n");
            req.append("Content-Length: ").append(payload.length).append("\r\n");
            req.append("Connection: close\r\n\r\n");
            java.io.OutputStream os = raw.getOutputStream();
            os.write(req.toString().getBytes("UTF-8"));
            os.write(payload);
            os.flush();
            // 读全响应（Connection: close，读到 EOF）
            java.io.ByteArrayOutputStream buf = new java.io.ByteArrayOutputStream();
            java.io.InputStream is = raw.getInputStream();
            byte[] b = new byte[8192];
            int n;
            while ((n = is.read(b)) > 0 && buf.size() < 256 * 1024) {
                buf.write(b, 0, n);
            }
            byte[] all = buf.toByteArray();
            // 头体分离：找 \r\n\r\n
            int sep = indexOfBytes(all, new byte[]{'\r', '\n', '\r', '\n'});
            if (sep < 0) return null;
            // 从头里抽 Set-Cookie 累积（保持会话）
            String head = new String(all, 0, sep, "UTF-8");
            String[] lines = head.split("\r\n");
            for (String line : lines) {
                if (line.regionMatches(true, 0, "Set-Cookie:", 0, 11)) {
                    String kv = line.substring(11).trim();
                    int eq = kv.indexOf('=');
                    if (eq > 0) {
                        String name = kv.substring(0, eq).trim();
                        String val = kv.substring(eq + 1).split(";", 2)[0].trim();
                        if (!val.isEmpty() && !"deleted".equalsIgnoreCase(val)) {
                            loginCookies.put(name, val);
                        }
                    }
                }
            }
            byte[] bodyBytes = java.util.Arrays.copyOfRange(all, sep + 4, all.length);
            // gzip 解压
            if (head.toLowerCase(java.util.Locale.US).contains("content-encoding: gzip")) {
                java.util.zip.GZIPInputStream gz = new java.util.zip.GZIPInputStream(
                        new java.io.ByteArrayInputStream(bodyBytes));
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] g = new byte[8192];
                int gn;
                while ((gn = gz.read(g)) > 0) out.write(g, 0, gn);
                bodyBytes = out.toByteArray();
            }
            // chunked 解码（天翼确认页前的轮询响应是 chunked：块长度行hex + 数据 + 0 结束块）
            if (head.toLowerCase(java.util.Locale.US).contains("transfer-encoding: chunked")) {
                bodyBytes = decodeChunked(bodyBytes);
            }
            return new String(bodyBytes, "UTF-8");
        } catch (Exception e) {
            Log.e(TAG, "rawPost 失败: " + e.getMessage());
            return null;
        } finally {
            if (raw != null) {
                try { raw.close(); } catch (Exception ignored) {}
            }
        }
    }

    /** chunked 解码；解析失败原样返回（上层再走 JSON 失败日志） */
    private static byte[] decodeChunked(byte[] data) {
        try {
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            int pos = 0;
            while (pos < data.length) {
                // 找块长度行（hex）
                int lineEnd = indexOfBytesAt(data, pos, new byte[]{'\r', '\n'});
                if (lineEnd < 0) break;
                String sizeStr = new String(data, pos, lineEnd - pos, "UTF-8").trim();
                int semi = sizeStr.indexOf(';');
                if (semi >= 0) sizeStr = sizeStr.substring(0, semi);
                int size;
                try {
                    size = Integer.parseInt(sizeStr, 16);
                } catch (NumberFormatException e) {
                    break;
                }
                if (size == 0) break;
                pos = lineEnd + 2;
                if (pos + size > data.length) size = data.length - pos;
                out.write(data, pos, size);
                pos += size + 2; // 数据 + CRLF
            }
            return out.toByteArray();
        } catch (Exception e) {
            return data;
        }
    }

    /** 从 from 起找 pattern 首次出现位置 */
    private static int indexOfBytesAt(byte[] data, int from, byte[] pattern) {
        outer:
        for (int i = from; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static int indexOfBytes(byte[] data, byte[] pattern) {
        outer:
        for (int i = 0; i <= data.length - pattern.length; i++) {
            for (int j = 0; j < pattern.length; j++) {
                if (data[i + j] != pattern[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    private static String grab(String html, String pattern) {
        if (html == null) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile(pattern).matcher(html);
        return m.find() ? m.group(1) : null;
    }

    /** 轮询扫码状态（返回后由调用方决定是否继续轮询/换码/换会话） */
    public QrStatus pollQr(QrSession qr) {
        QrStatus st = new QrStatus();
        try {
            String date = new java.text.SimpleDateFormat("yyyy-MM-ddHH:mm:ss.SSS",
                    java.util.Locale.US).format(new java.util.Date());
            FormBody body = new FormBody.Builder()
                    .add("appId", APP_ID).add("clientType", CLIENT_TYPE)
                    .add("returnUrl", RETURN_URL)
                    .add("paramId", qr.paramId).add("uuid", qr.uuid)
                    .add("encryuuid", qr.encryuuid)
                    .add("date", date)
                    .add("timeStamp", String.valueOf(System.currentTimeMillis()))
                    .add("cb_SaveName", "0").add("isOauth2", "true").add("state", "")
                    .build();
            // 宽容收包：确认扫码后响应头带非法值 "lt: 二维码登录成功"（中文），
            // OkHttp/HttpURLConnection 均拒收。用原始 Socket 自行解析头与体。
            String t = rawPost(AUTH + "/api/logbox/oauth2/qrcodeLoginState.do", qr, body);
            if (t == null) {
                st.state = QrStatus.ERROR;
                st.message = "扫码状态响应异常(空)";
                return st;
            }
            JSONObject d = parse(t);
            if (d == null || !d.has("status")) {
                Log.e(TAG, "poll响应非JSON: " + t.substring(0, Math.min(200, t.length())));
                st.state = QrStatus.ERROR;
                st.message = "扫码状态响应异常";
                return st;
            }

            int status = d.optInt("status", -999);
            if (status == -106 || status == -11002) {
                st.state = QrStatus.WAITING;
                return st;
            }
            if (status == -11001) {
                st.state = QrStatus.EXPIRED;
                return st;
            }
            if (status != 0) {
                st.state = QrStatus.ERROR;
                st.message = "扫码失败 status=" + status;
                return st;
            }
            // 已确认：换会话
            String redirect = d.optString("redirectUrl");
            if (TextUtils.isEmpty(redirect)) {
                st.state = QrStatus.ERROR;
                st.message = "缺少跳转地址";
                return st;
            }
            if (exchangeSession(redirect)) {
                st.state = QrStatus.CONFIRMED;
                return st;
            }
            st.state = QrStatus.ERROR;
            st.message = "会话交换失败";
            return st;
        } catch (Exception e) {
            Log.w(TAG, "轮询扫码异常: " + (e.getMessage() != null ? e.getMessage() : ""));
            st.state = QrStatus.ERROR;
            st.message = e.getMessage();
            return st;
        }
    }

    /**
     * 备用会话交换：扫码确认后非法头响应拿不到 redirectUrl，
     * 天翼 PC 端此场景支持带 SSO Cookie 直接调 getSessionForPC（redirectURL 传空）。
     */
    private boolean exchangeSessionByCookie() throws IOException {
        FormBody body = new FormBody.Builder()
                .add("clientType", "TELEPC").add("version", "6.2")
                .add("channelId", "web_cloud.189.cn")
                .add("rand", rand())
                .add("redirectURL", "")
                .build();
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/json;charset=UTF-8");
        h.put("Referer", WEB);
        String ck = cookieHeader();
        if (ck != null) h.put("Cookie", ck);
        try (Response r = http("POST", API + "/getSessionForPC.action", h, body, true)) {
            absorbCookies(r);
            String t = r.body() != null ? r.body().string() : "";
            JSONObject d = parse(t);
            if (d == null) {
                Log.e(TAG, "备用交换非JSON HTTP=" + r.code() + " body=" 
                        + t.substring(0, Math.min(200, t.length())));
                return false;
            }
            String key = d.optString("sessionKey");
            String secret = d.optString("sessionSecret");
            if (TextUtils.isEmpty(key) || TextUtils.isEmpty(secret)) {
                Log.e(TAG, "备用交换缺会话字段: " + t.substring(0, Math.min(200, t.length())));
                return false;
            }
            long expiresIn = d.optLong("expiresIn", 0);
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_KEY, key)
                    .putString(KEY_SECRET, secret)
                    .putString(KEY_REFRESH, d.optString("refreshToken"))
                    .putString(KEY_USER, !TextUtils.isEmpty(d.optString("userId"))
                            ? d.optString("userId") : d.optString("loginName"))
                    .putLong(KEY_EXPIRE, expiresIn > 0
                            ? System.currentTimeMillis() + expiresIn * 1000L : 0)
                    .apply();
            loginCookies.clear();
            return true;
        }
    }

    /** redirectUrl → getSessionForPC → sessionKey/Secret/refreshToken，落盘 */
    private boolean exchangeSession(String redirectUrl) throws IOException {
        FormBody body = new FormBody.Builder()
                .add("clientType", "TELEPC").add("version", "6.2")
                .add("channelId", "web_cloud.189.cn")
                .add("rand", rand())
                .add("redirectURL", redirectUrl)
                .build();
        Map<String, String> h = new HashMap<>();
        h.put("Accept", "application/json;charset=UTF-8");
        h.put("Referer", WEB);
        String ck = cookieHeader();
        if (ck != null) h.put("Cookie", ck);
        try (Response r = http("POST", API + "/getSessionForPC.action", h, body)) {
            absorbCookies(r);
            String t = r.body() != null ? r.body().string() : "";
            JSONObject d = parse(t);
            if (d == null) {
                Log.e(TAG, "getSessionForPC 非 JSON: " + t.substring(0, Math.min(200, t.length())));
                return false;
            }
            String resCode = d.optString("res_code", "");
            if (!resCode.isEmpty() && !"0".equals(resCode)) {
                Log.e(TAG, "会话交换失败 res_code=" + resCode + " " + d.optString("res_message"));
                return false;
            }
            String key = d.optString("sessionKey");
            String secret = d.optString("sessionSecret");
            if (TextUtils.isEmpty(key) || TextUtils.isEmpty(secret)) return false;
            long expiresIn = d.optLong("expiresIn", 0);
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            prefs.edit()
                    .putString(KEY_KEY, key)
                    .putString(KEY_SECRET, secret)
                    .putString(KEY_REFRESH, d.optString("refreshToken"))
                    .putString(KEY_USER, !TextUtils.isEmpty(d.optString("userId"))
                            ? d.optString("userId") : d.optString("loginName"))
                    .putLong(KEY_EXPIRE, expiresIn > 0
                            ? System.currentTimeMillis() + expiresIn * 1000L : 0)
                    .apply();
            loginCookies.clear();
            return true;
        }
    }

    // ===== 会话存取 / 刷新 =====

    public static boolean hasSession(Context context) {
        SharedPreferences p = context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = p.getString(KEY_KEY, "");
        String secret = p.getString(KEY_SECRET, "");
        boolean fresh = p.getLong(KEY_EXPIRE, 0) == 0
                || p.getLong(KEY_EXPIRE, 0) > System.currentTimeMillis() + 60_000L;
        return !TextUtils.isEmpty(key) && !TextUtils.isEmpty(secret) && fresh;
    }

    public static String getUserId(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_USER, "");
    }

    public static void clearSession(Context context) {
        context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }

    /** 会话过期时用 refreshToken 续期；成功返回 true（写回 prefs）。
     *  refreshToken 也失效时顺带清空会话（让 hasSession 变 false，浏览层引导重新扫码） */
    public boolean refreshSession() {
        try {
            SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String refresh = prefs.getString(KEY_REFRESH, "");
            if (TextUtils.isEmpty(refresh)) {
                clearSession(context);
                return false;
            }
            // 1) refreshToken.do
            Map<String, String> h = new HashMap<>();
            h.put("Accept", "application/json;charset=UTF-8");
            FormBody body = new FormBody.Builder()
                    .add("clientId", APP_ID)
                    .add("refreshToken", refresh)
                    .add("grantType", "refresh_token")
                    .add("format", "json")
                    .build();
            try (Response r = http("POST", AUTH + "/api/oauth2/refreshToken.do", h, body)) {
                String t = r.body() != null ? r.body().string() : "";
                JSONObject d = parse(t);
                if (d == null || TextUtils.isEmpty(d.optString("accessToken"))) {
                    Log.e(TAG, "token 刷新失败: " + t.substring(0, Math.min(150, t.length())));
                    // refreshToken 无效（非网络抖动）：会话已死，清空引导重扫
                    String msg = d != null ? d.optString("res_message", "") : "";
                    if (t.contains("InvalidToken") || msg.contains("无效") || msg.contains("过期")) {
                        clearSession(context);
                    }
                    return false;
                }
                String accessToken = d.optString("accessToken");
                String newRefresh = d.optString("refreshToken", refresh);
                // 2) getSessionForPC by accessToken
                String u = API + "/getSessionForPC.action?clientType=TELEPC&version=6.2"
                        + "&channelId=" + enc("web_cloud.189.cn") + "&rand=" + enc(rand())
                        + "&appId=" + APP_ID + "&accessToken=" + enc(accessToken);
                Map<String, String> h2 = new HashMap<>();
                h2.put("Accept", "application/json;charset=UTF-8");
                try (Response r2 = http("GET", u, h2, null)) {
                    String t2 = r2.body() != null ? r2.body().string() : "";
                    JSONObject d2 = parse(t2);
                    if (d2 == null) return false;
                    String key = d2.optString("sessionKey");
                    String secret = d2.optString("sessionSecret");
                    if (TextUtils.isEmpty(key) || TextUtils.isEmpty(secret)) return false;
                    long expiresIn = d2.optLong("expiresIn", 0);
                    prefs.edit()
                            .putString(KEY_KEY, key)
                            .putString(KEY_SECRET, secret)
                            .putString(KEY_REFRESH, newRefresh)
                            .putLong(KEY_EXPIRE, expiresIn > 0
                                    ? System.currentTimeMillis() + expiresIn * 1000L : 0)
                            .apply();
                    return true;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "会话刷新异常: " + e.getMessage());
            return false;
        }
    }

    // ===== 签名 API =====

    private static String rand() {
        return (int) (Math.random() * 100000) + "_" + (long) (Math.random() * 1e10);
    }

    /** HMAC-SHA1 签名头（SessionKey/Date/X-Request-ID/Signature） */
    private Map<String, String> signedHeaders(String method, String path) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String key = prefs.getString(KEY_KEY, "");
        String secret = prefs.getString(KEY_SECRET, "");
        // 必须英文 Locale 生成 RFC1123（中文系统 DateFormat 会输出“周日, 02 12月”，非法头）
        String date = new java.text.SimpleDateFormat(
                "EEE, dd MMM yyyy HH:mm:ss 'GMT'", java.util.Locale.US)
                .format(new java.util.Date());
        String text = "SessionKey=" + key + "&Operate=" + method.toUpperCase()
                + "&RequestURI=" + path + "&Date=" + date;
        String signature;
        try {
            Mac mac = Mac.getInstance("HmacSHA1");
            mac.init(new SecretKeySpec(secret.getBytes("UTF-8"), "HmacSHA1"));
            signature = bytesToHex(mac.doFinal(text.getBytes("UTF-8"))).toUpperCase();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
        Map<String, String> h = new HashMap<>();
        h.put("Date", date);
        h.put("SessionKey", key);
        h.put("X-Request-ID", UUID.randomUUID().toString());
        h.put("Signature", signature);
        h.put("Accept", "application/json;charset=UTF-8");
        h.put("Referer", WEB);
        return h;
    }

    private static String bytesToHex(byte[] bytes) {
        StringBuilder sb = new StringBuilder();
        for (byte b : bytes) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** 签名 GET 请求（自动带 clientType/version/channelId/rand） */
    private JSONObject apiGet(String action, Map<String, String> params) throws IOException {
        StringBuilder url = new StringBuilder(API).append("/").append(action)
                .append("?clientType=TELEPC&version=6.2")
                .append("&channelId=").append(enc("web_cloud.189.cn"))
                .append("&rand=").append(enc(rand()));
        for (Map.Entry<String, String> e : params.entrySet()) {
            url.append("&").append(enc(e.getKey())).append("=").append(enc(e.getValue()));
        }
        Map<String, String> h = signedHeaders("GET", "/" + action);
        try (Response r = http("GET", url.toString(), h, null)) {
            if (r.code() == 401) {
                throw new IOException("AUTH_EXPIRED");
            }
            String t = r.body() != null ? r.body().string() : "";
            JSONObject d = parse(t);
            if (d == null) throw new IOException("响应非 JSON: HTTP " + r.code());
            String resCode = d.optString("res_code", "");
            if (!resCode.isEmpty() && !"0".equals(resCode)) {
                throw new IOException(d.optString("res_message", "接口失败 res_code=" + resCode));
            }
            return d;
        }
    }

    // ===== 业务：列目录 =====

    private static final String[] MUSIC_EXTENSIONS = {
            ".mp3", ".flac", ".wav", ".aac", ".ogg", ".m4a", ".wma", ".ape",
            ".opus", ".alac", ".dts", ".dsf", ".dff", ".ac3"
    };

    public static boolean isMusicFile(String name) {
        if (name == null) return false;
        String lower = name.toLowerCase();
        for (String ext : MUSIC_EXTENSIONS) {
            if (lower.endsWith(ext)) return true;
        }
        return false;
    }

    /** 列目录（自动翻页拼全；无目录时返回空列表而非 null） */
    public List<DavItem> listDir(String folderId) throws IOException {
        List<DavItem> result = new ArrayList<>();
        int page = 1;
        while (true) {
            Map<String, String> params = new HashMap<>();
            params.put("folderId", folderId == null || folderId.isEmpty() ? ROOT_ID : folderId);
            params.put("fileType", "0");
            params.put("mediaAttr", "0");
            params.put("iconOption", "5");
            params.put("pageNum", String.valueOf(page));
            params.put("pageSize", "100");
            params.put("recursive", "0");
            params.put("orderBy", "filename");
            params.put("descending", "false");
            JSONObject d = apiGet("listFiles.action", params);
            JSONObject ao = d.optJSONObject("fileListAO");
            if (ao == null) ao = d.optJSONObject("data") != null
                    && d.optJSONObject("data").optJSONObject("fileListAO") != null
                    ? d.optJSONObject("data").optJSONObject("fileListAO") : d;
            JSONArray folders = ao.optJSONArray("folderList");
            if (folders != null && page == 1) {
                for (int i = 0; i < folders.length(); i++) {
                    JSONObject f = folders.optJSONObject(i);
                    if (f == null) continue;
                    String id = f.optString("id", f.optString("folderId"));
                    // name/folderName 都试（optString 默认值机制在键存在但空串时不会取 fallback，需显式判空）
                    String name = f.optString("name", "");
                    if (TextUtils.isEmpty(name)) name = f.optString("folderName", "");
                    name = decodeName(name.trim());
                    if (!TextUtils.isEmpty(id) && !TextUtils.isEmpty(name)) {
                        result.add(new DavItem(name, id, "cloud189://" + id, true, 0,
                                parseTime(f.optString("lastOpTime")), null));
                    }
                }
            }
            JSONArray files = ao.optJSONArray("fileList");
            if (files != null) {
                for (int i = 0; i < files.length(); i++) {
                    JSONObject f = files.optJSONObject(i);
                    if (f == null) continue;
                    String id = f.optString("id", f.optString("fileId"));
                    String name = f.optString("name", "");
                    if (TextUtils.isEmpty(name)) name = f.optString("fileName", "");
                    name = decodeName(name.trim());
                    if (!TextUtils.isEmpty(id) && !TextUtils.isEmpty(name)) {
                        if (isMusicFile(name)) {
                            result.add(new DavItem(
                                    stripExt(name), id, "cloud189://" + id, false,
                                    f.optLong("size", 0), parseTime(f.optString("lastOpTime")),
                                    null));
                        }
                    }
                }
                if (files.length() >= 100) {
                    page++;
                    if (page > 30) break; // 防御性上限 3000 条
                    continue;
                }
            }
            break;
        }
        return result;
    }

    private static String decodeName(String s) {
        if (s == null) return "";
        return android.net.Uri.decode(s);
    }

    private static String stripExt(String name) {
        if (name == null) return "";
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    private static long parseTime(String s) {
        if (s == null || s.isEmpty()) return 0;
        try {
            String[] fmts = {"yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss.SSSZ"};
            for (String f : fmts) {
                try {
                    java.text.SimpleDateFormat sdf = new java.text.SimpleDateFormat(f, java.util.Locale.US);
                    sdf.setTimeZone(java.util.TimeZone.getTimeZone("GMT+8"));
                    return sdf.parse(s).getTime();
                } catch (Exception ignored) {
                }
            }
        } catch (Exception ignored) {
        }
        return 0;
    }

    // ===== 业务：直链解析（5 分钟轻缓存） =====

    private static String cachedUrl;
    private static String cachedFileId;
    private static long cachedAt;

    /**
     * fileId → 播放直链。直链约 5 分钟时效：缓存 4 分钟后过期自动重取。
     * 会话过期抛 AUTH_EXPIRED 异常，由调用方触发 refreshSession 后重试。
     */
    public String resolveUrl(String fileId) throws IOException {
        if (fileId == null || fileId.isEmpty()) return null;
        long now = System.currentTimeMillis();
        if (cachedUrl != null && fileId.equals(cachedFileId)
                && now - cachedAt < 4 * 60_000L) {
            return cachedUrl;
        }
        Map<String, String> params = new HashMap<>();
        params.put("fileId", fileId);
        params.put("dt", "3");
        params.put("flag", "1");
        JSONObject d = apiGet("getFileDownloadUrl.action", params);
        String url = d.optString("fileDownloadUrl", d.optString("downloadUrl", d.optString("url")));
        if (TextUtils.isEmpty(url)) return null;
        url = url.replace("&amp;", "&").replaceFirst("^http://", "https://");
        cachedUrl = url;
        cachedFileId = fileId;
        cachedAt = now;
        return url;
    }

    /** 带刷新重试的解析（AUTH 过期自动 refresh 一次） */
    public String resolveUrlWithRefresh(String fileId) throws IOException {
        try {
            return resolveUrl(fileId);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && refreshSession()) {
                return resolveUrl(fileId);
            }
            throw e;
        }
    }

    /** 清直链缓存（换源/登出时调） */
    public static void invalidateUrlCache() {
        cachedUrl = null;
        cachedFileId = null;
        cachedAt = 0;
    }

    private static JSONObject parse(String t) {
        if (t == null || t.isEmpty()) return null;
        try {
            return new JSONObject(t);
        } catch (JSONException e) {
            return null;
        }
    }

    /** 播放直链所需请求头（UA + Referer） */
    public static Map<String, String> playHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", USER_AGENT);
        h.put("Referer", WEB);
        return h;
    }
}
