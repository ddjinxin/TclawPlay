package com.jingxin.jingxinmusic.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.Map;

/**
 * HTTP 工具类
 * 统一 User-Agent、超时设置和错误处理
 * 提取自 LyricFetcher.httpGet / CoverFetcher.httpRequest / CoverFetcher.downloadImage
 */
public class HttpUtil {

    private static final String TAG = "HttpUtil";
    private static final String USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36";
    private static final String BILI_USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36";
    private static final int TIMEOUT = 10000;
    private static final int BILI_TIMEOUT = 15000;

    private static String executeRequest(String apiUrl, String method, String userAgent,
                                          int timeout, Map<String, String> headers,
                                          String body, String contentType) {
        try {
            URL url = new URL(apiUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod(method);
            conn.setConnectTimeout(timeout);
            conn.setReadTimeout(timeout);
            conn.setRequestProperty("User-Agent", userAgent);
            if (contentType != null) {
                conn.setRequestProperty("Content-Type", contentType);
            }
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    conn.setRequestProperty(entry.getKey(), entry.getValue());
                }
            }

            if (body != null && !body.isEmpty()) {
                conn.setDoOutput(true);
                OutputStream os = conn.getOutputStream();
                os.write(body.getBytes("UTF-8"));
                os.flush();
                os.close();
            }

            int code = conn.getResponseCode();
            if (code != 200) {
                Log.e(TAG, "HTTP 失败: " + code + " URL: " + apiUrl);
                return null;
            }

            BufferedReader reader = new BufferedReader(
                    new InputStreamReader(conn.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            reader.close();
            conn.disconnect();
            return sb.toString();
        } catch (Exception e) {
            Log.e(TAG, "HTTP " + method + " 失败: " + e.getMessage());
            return null;
        }
    }

    public static String get(String apiUrl) {
        return executeRequest(apiUrl, "GET", USER_AGENT, TIMEOUT, null, null, null);
    }

    public static String getWithHeaders(String apiUrl, Map<String, String> headers) {
        return executeRequest(apiUrl, "GET", BILI_USER_AGENT, BILI_TIMEOUT, headers, null, null);
    }


    public static String postWithHeaders(String apiUrl, String body, Map<String, String> headers) {
        return executeRequest(apiUrl, "POST", BILI_USER_AGENT, BILI_TIMEOUT, headers, body, "application/x-www-form-urlencoded");
    }


    /**
     * HTTP GET 下载原始字节（favicon 等小文件落盘缓存用）
     * @return 字节数组，失败返回 null
     */
    public static byte[] getBytes(String url) {
        HttpURLConnection conn = null;
        try {
            URL u = new URL(url);
            conn = (HttpURLConnection) u.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT);
            conn.setReadTimeout(TIMEOUT);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            if (conn.getResponseCode() != 200) return null;
            java.io.ByteArrayOutputStream bos = new java.io.ByteArrayOutputStream();
            InputStream is = conn.getInputStream();
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) != -1) bos.write(buf, 0, n);
            is.close();
            return bos.toByteArray();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    /**
     * HTTP GET 请求，下载图片并返回 Bitmap（默认上限 600px，列表封面用）
     * @param imageUrl 图片 URL
     * @return Bitmap，失败返回 null
     */
    public static Bitmap getBitmap(String imageUrl) {
        return getBitmap(imageUrl, 600);
    }

    /**
     * HTTP GET 请求，下载图片并返回 Bitmap（指定最大边长）
     * @param imageUrl 图片 URL
     * @param maxPx 最大边长像素（播放页封面 1080，列表缩略图 600）
     * @return Bitmap，失败返回 null
     */
    public static Bitmap getBitmap(String imageUrl, int maxPx) {
        try {
            URL url = new URL(imageUrl);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(TIMEOUT);
            conn.setReadTimeout(TIMEOUT);
            conn.setRequestProperty("User-Agent", USER_AGENT);

            int code = conn.getResponseCode();
            if (code != 200) {
                Log.e(TAG, "下载图片响应码: " + code);
                return null;
            }

            InputStream is = conn.getInputStream();
            Bitmap bitmap = BitmapFactory.decodeStream(is);
            is.close();
            conn.disconnect();
            // 限制最大尺寸防止低内存设备 OOM
            return com.jingxin.jingxinmusic.util.BitmapUtil.scaleToMaxSize(bitmap, maxPx);
        } catch (Exception e) {
            Log.e(TAG, "下载图片失败: " + e.getMessage(), e);
            return null;
        }
    }
}
