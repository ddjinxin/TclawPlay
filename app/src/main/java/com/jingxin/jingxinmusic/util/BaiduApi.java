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
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;

/**
 * 百度网盘开放平台客户端（官方 OAuth 设备码模式，协议链路参考 BoxPlayer）。
 * 授权：/oauth/2.0/device/code 申请设备码 → 手机浏览器打开验证页输码授权
 *      → /oauth/2.0/token?grant_type=device_token 轮换取 token（30 天）。
 * 列目录：xpan/file?method=list（dir 为路径，start/limit 分页）。
 * 取直链：xpan/multimedia?method=filemetas&fsids=[fsid]&dlink=1（8h 时效），
 *        播放时把 access_token 追加进 dlink 的 query，并固定 UA/Referer。
 * 限速随用户自身会员状态（SVIP 不限速），应用侧不干预。
 * 所有方法同步阻塞，调用方须在子线程执行。
 */
public class BaiduApi {

    private static final String TAG = "BaiduApi";
    private static final String XPAN = "https://pan.baidu.com/rest/2.0/xpan";
    private static final String OAUTH = "https://openapi.baidu.com/oauth/2.0";
    /** 开放平台「公开发布」应用凭据（本人的，用户授权人数不限） */
    private static final String CLIENT_ID = "j7CypaggxxVQI7JzgQzKKYYs5i8KITjA";
    private static final String CLIENT_SECRET = "jJCmJctx4PpybioUeVcNStjFYF55vtFj";
    /** 百度 API 风控要求：UA 必须为该值，浏览器 UA 会被拦 */
    public static final String USER_AGENT = "pan.baidu.com";

    private static final String PREFS = "baidu_session";
    private static final String KEY_ACCESS = "access_token";
    private static final String KEY_REFRESH = "refresh_token";
    private static final String KEY_EXPIRE = "expire_at";

    private static final OkHttpClient HTTP = new OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build();

    private final Context context;

    public BaiduApi(Context context) {
        this.context = context.getApplicationContext();
    }

    // ===== 设备码授权 =====

    public static class DeviceCode {
        public String deviceCode;
        public String userCode;
        public String verificationUrl;
        public String qrcodeUrl;
        public long intervalMs;
        public long expiresAt;
    }

    /** 申请设备码（验证码 5 分钟内有效） */
    public DeviceCode requestDeviceCode() throws IOException {
        String url = OAUTH + "/device/code?response_type=device_code&client_id=" + CLIENT_ID
                + "&scope=" + enc("basic,netdisk");
        JSONObject d = getJson(url, false);
        if (d == null || TextUtils.isEmpty(d.optString("device_code"))) {
            throw new IOException("申请验证码失败");
        }
        DeviceCode dc = new DeviceCode();
        dc.deviceCode = d.optString("device_code");
        dc.userCode = d.optString("user_code");
        dc.verificationUrl = d.optString("verification_url");
        dc.qrcodeUrl = d.optString("qrcode_url");
        dc.intervalMs = Math.max(3, d.optInt("interval", 5)) * 1000L;
        dc.expiresAt = System.currentTimeMillis() + d.optInt("expires_in", 300) * 1000L;
        return dc;
    }

    /**
     * 阻塞轮询设备码直至授权成功/超时（登录页在子线程调用，interrupt 即退出）。
     * 返回 false = 验证码过期需重新申请。
     */
    public boolean loginAndWait(DeviceCode dc) throws IOException {
        while (System.currentTimeMillis() < dc.expiresAt) {
            String[] token = tryExchange(dc.deviceCode);
            if (token != null) {
                saveToken(token[0], token[1], Long.parseLong(token[2]));
                return true;
            }
            try {
                Thread.sleep(dc.intervalMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return false;
    }

    /** 单次换 token：授权未决返回 null；过期/拒绝抛异常 */
    private String[] tryExchange(String deviceCode) throws IOException {
        String url = OAUTH + "/token?grant_type=device_token&code=" + enc(deviceCode)
                + "&client_id=" + CLIENT_ID + "&client_secret=" + enc(CLIENT_SECRET);
        Request req = new Request.Builder().url(url)
                .header("User-Agent", USER_AGENT).get().build();
        try (Response r = HTTP.newCall(req).execute()) {
            String t = r.body() != null ? r.body().string() : "";
            JSONObject d;
            try {
                d = new JSONObject(t);
            } catch (JSONException e) {
                throw new IOException("授权响应无效");
            }
            String access = d.optString("access_token", "");
            if (!TextUtils.isEmpty(access)) {
                return new String[]{access, d.optString("refresh_token", ""),
                        String.valueOf(d.optLong("expires_in", 2592000))};
            }
            String err = d.optString("error", "");
            if ("authorization_pending".equals(err) || "slow_down".equals(err)) return null;
            if ("expired_token".equals(err)) throw new IOException("验证码已过期，请重新获取");
            if ("access_denied".equals(err)) throw new IOException("授权被拒绝");
            throw new IOException("授权失败：" + err);
        }
    }

    private void saveToken(String access, String refresh, long expiresInSeconds) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(KEY_ACCESS, access)
                .putString(KEY_REFRESH, refresh)
                .putLong(KEY_EXPIRE, System.currentTimeMillis()
                        + (expiresInSeconds - 60) * 1000L)
                .apply();
    }

    // ===== 会话 =====

    /** 下载官方二维码 PNG（qrcode_url 即图片本体，非网页），返回 Bitmap；失败返回 null */
    public static android.graphics.Bitmap fetchQrBitmap(String qrcodeUrl) {
        try {
            Request req = new Request.Builder().url(qrcodeUrl)
                    .header("User-Agent", USER_AGENT).get().build();
            try (Response r = HTTP.newCall(req).execute()) {
                if (r.code() != 200 || r.body() == null) return null;
                byte[] png = r.body().bytes();
                return android.graphics.BitmapFactory.decodeByteArray(png, 0, png.length);
            }
        } catch (Exception e) {
            Log.e(TAG, "二维码下载失败: " + e.getMessage());
            return null;
        }
    }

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

    /** refresh_token 续期（10 年有效）；失效时清会话返回 false */
    public boolean refreshSession() {
        try {
            SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            String refresh = p.getString(KEY_REFRESH, "");
            if (TextUtils.isEmpty(refresh)) {
                clearSession(context);
                return false;
            }
            String url = OAUTH + "/token?grant_type=refresh_token&refresh_token=" + enc(refresh)
                    + "&client_id=" + CLIENT_ID + "&client_secret=" + enc(CLIENT_SECRET);
            JSONObject d = getJson(url, false);
            if (d == null) return false;
            String access = d.optString("access_token", "");
            if (TextUtils.isEmpty(access)) {
                String err = d.optString("error", "");
                if ("expired_token".equals(err) || "invalid_grant".equals(err)) {
                    clearSession(context);
                    return false;
                }
                return false;
            }
            saveToken(access, d.optString("refresh_token", refresh),
                    d.optLong("expires_in", 2592000));
            return true;
        } catch (Exception e) {
            Log.e(TAG, "会话刷新异常: " + e.getMessage());
            return false;
        }
    }

    private String accessToken() throws IOException {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        String at = p.getString(KEY_ACCESS, "");
        if (TextUtils.isEmpty(at)) throw new IOException("AUTH_EXPIRED");
        return at;
    }

    // ===== 数据结构 =====

    public static class DavItem {
        public String name;
        public String path;        // 完整路径（目录）/ fsid（文件）
        public String url;         // baidu:// 引用
        public boolean isDirectory;
        public long size;
        public long modified;

        public DavItem(String name, String path, String url, boolean isDirectory,
                       long size, long modified) {
            this.name = name;
            this.path = path;
            this.url = url;
            this.isDirectory = isDirectory;
            this.size = size;
            this.modified = modified;
        }
    }

    // ===== 列目录（dir 为完整路径，如 /音乐） =====

    public List<DavItem> listDir(String dir) throws IOException {
        List<DavItem> out = new ArrayList<>();
        int start = 0;
        while (true) {
            String url = XPAN + "/file?method=list&dir=" + enc(dir)
                    + "&order=name&start=" + start + "&limit=1000&web=1"
                    + "&access_token=" + enc(accessToken());
            JSONObject d = getJson(url, true);
            if (d == null) throw new IOException("列目录失败");
            JSONArray list = d.optJSONArray("list");
            if (list != null) {
                for (int i = 0; i < list.length(); i++) {
                    JSONObject f = list.optJSONObject(i);
                    if (f == null) continue;
                    boolean isDir = f.optInt("isdir", 0) == 1;
                    String name = f.optString("server_filename", "");
                    if (name.isEmpty()) continue;
                    // 文件按音乐扩展名过滤（目录全保留），对齐其他源策略
                    if (!isDir && !WebDavScanner.isMusicFile(name)) continue;
                    long size = f.optLong("size", 0);
                    long modified = f.optLong("server_mtime", f.optLong("server_ctime", 0)) * 1000L;
                    if (isDir) {
                        String childPath = dir.endsWith("/") ? dir + name : dir + "/" + name;
                        out.add(new DavItem(name, childPath,
                                "baidu://d" + enc(childPath), true, size, modified));
                    } else {
                        String fsid = String.valueOf(f.optLong("fs_id", 0));
                        if ("0".equals(fsid)) continue;
                        out.add(new DavItem(name, fsid, "baidu://f" + fsid,
                                false, size, modified));
                    }
                }
            }
            if (d.optInt("has_more", 0) != 1) break;
            start += 1000;
        }
        return out;
    }

    /** 带过期自动续期的列目录 */
    public List<DavItem> listDirWithRefresh(String dir) throws IOException {
        try {
            return listDir(dir);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && refreshSession()) {
                return listDir(dir);
            }
            throw e;
        }
    }

    // ===== 取直链 =====

    /** fsid → 播放直链（dlink 8h 时效，轻缓存 7h） */
    public String resolveUrl(String fsid) throws IOException {
        long now = System.currentTimeMillis();
        if (cachedUrl != null && cachedKey.equals(fsid) && now - cachedAt < 420 * 60_000L) {
            return cachedUrl;
        }
        String url = XPAN + "/multimedia?method=filemetas&fsids="
                + enc("[" + fsid + "]") + "&dlink=1&thumb=0&needmedia=1"
                + "&access_token=" + enc(accessToken());
        JSONObject d = getJson(url, true);
        if (d == null) throw new IOException("获取直链失败");
        JSONArray list = d.optJSONArray("list");
        String dlink = null;
        if (list != null && list.length() > 0) {
            dlink = list.optJSONObject(0).optString("dlink", "");
        }
        if (TextUtils.isEmpty(dlink)) throw new IOException("百度未返回下载直链（检查文件与会员状态）");
        // dlink 需带 access_token 才可下载（剥离旧参数后追加，防重复）
        String sep = dlink.contains("?") ? "&" : "?";
        String full = dlink + sep + "access_token=" + enc(accessToken());
        cachedUrl = full;
        cachedKey = fsid;
        cachedAt = now;
        return full;
    }

    /** 带过期自动续期的直链解析 */
    public String resolveUrlWithRefresh(String fsid) throws IOException {
        try {
            return resolveUrl(fsid);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && refreshSession()) {
                return resolveUrl(fsid);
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

    /** 播放直链所需请求头（百度风控固定 UA/Referer） */
    public static Map<String, String> playHeaders() {
        Map<String, String> h = new HashMap<>();
        h.put("User-Agent", USER_AGENT);
        h.put("Referer", "https://pan.baidu.com/");
        return h;
    }

    // ===== HTTP =====

    /**
     * GET 并解析 JSON。xpan 接口的 token 失效（errno 111/-6）统一抛 AUTH_EXPIRED
     * 交由调用方续期重试。
     */
    private JSONObject getJson(String url, boolean isXpan) throws IOException {
        Request req = new Request.Builder().url(url)
                .header("User-Agent", USER_AGENT)
                .header("Referer", "https://pan.baidu.com/")
                .get().build();
        try (Response r = HTTP.newCall(req).execute()) {
            String t = r.body() != null ? r.body().string() : "";
            if (r.code() == 401) throw new IOException("AUTH_EXPIRED");
            if (r.code() != 200) {
                throw new IOException("HTTP " + r.code() + ": "
                        + t.substring(0, Math.min(120, t.length())));
            }
            JSONObject d;
            try {
                d = new JSONObject(t);
            } catch (JSONException e) {
                return null;
            }
            if (isXpan) {
                int errno = d.optInt("errno", -1);
                // 111: access token 过期；-6: 身份验证失败
                if (errno == 111 || errno == -6) throw new IOException("AUTH_EXPIRED");
                if (errno != 0 && !d.has("list")) {
                    throw new IOException("百度接口错误 errno=" + errno);
                }
            }
            return d;
        }
    }

    private static String enc(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }
}
