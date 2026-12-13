package com.jingxin.jingxinmusic.util;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.provider.MediaStore;
import android.util.Log;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;

/**
 * 封面公共目录工具：把应用私有缓存里的封面再复制一份到
 * /sdcard/Download/jingxinmusic/covers/，供乐酷桌面等第三方按文件路径直接读取。
 * Android 10+ 通过 MediaStore.Downloads 写入，9 以下直接 File API。
 */
public class CoverPublicUtil {

    private static final String TAG = "CoverPublicUtil";
    public static final String PUBLIC_SUB_DIR = "jingxinmusic/covers";

    /** 设置项所在 SP 文件（与 SettingsFragment.PREFS_NAME 一致） */
    public static final String PREFS_SETTINGS = "app_settings";
    /** 开关 Key：把播放队列与封面共享给乐酷桌面等外部应用 */
    public static final String KEY_GALLERY_SHARE = "gallery_share";
    /** 默认关闭：对外共享涉及公共目录写文件与跨应用广播，默认保守，需要乐酷联动的用户在设置里手动开启 */
    public static final boolean GALLERY_SHARE_DEFAULT = false;

    /** 是否允许对外共享队列与封面（关闭后既不广播，也不导出封面） */
    public static boolean isShareEnabled(Context context) {
        if (context == null) return GALLERY_SHARE_DEFAULT;
        try {
            return context.getSharedPreferences(PREFS_SETTINGS, Context.MODE_PRIVATE)
                    .getBoolean(KEY_GALLERY_SHARE, GALLERY_SHARE_DEFAULT);
        } catch (Throwable t) {
            return GALLERY_SHARE_DEFAULT;
        }
    }

    /** 公共封面目录（按路径拼接，MediaStore 写入后文件即在此） */
    public static File publicDir() {
        return new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS),
                PUBLIC_SUB_DIR);
    }

    public static String publicPath(String fileName) {
        return new File(publicDir(), fileName).getAbsolutePath();
    }

    /**
     * 复制封面到公共目录（同名覆盖，幂等）
     */
    public static boolean copyToPublicDir(Context context, File srcFile) {
        if (context == null || srcFile == null || !srcFile.exists()) return false;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                return copyViaMediaStore(context, srcFile);
            }
            return copyViaFileApi(srcFile);
        } catch (Exception e) {
            Log.e(TAG, "复制封面到公共目录失败: " + e.getMessage());
            return false;
        }
    }

    private static boolean copyViaMediaStore(Context context, File srcFile) {
        ContentResolver resolver = context.getContentResolver();
        String fileName = srcFile.getName();
        String relativePath = Environment.DIRECTORY_DOWNLOADS + "/" + PUBLIC_SUB_DIR;
        Uri downloadsUri = MediaStore.Downloads.EXTERNAL_CONTENT_URI;

        Uri targetUri = null;
        String[] projection = {MediaStore.Downloads._ID, MediaStore.Downloads.RELATIVE_PATH};
        String selection = MediaStore.Downloads.DISPLAY_NAME + " = ?";
        try (android.database.Cursor cursor = resolver.query(
                downloadsUri, projection, selection, new String[]{fileName}, null)) {
            if (cursor != null) {
                while (cursor.moveToNext()) {
                    if (pathMatch(cursor.getString(1), relativePath)) {
                        targetUri = android.content.ContentUris.withAppendedId(downloadsUri, cursor.getLong(0));
                        break;
                    }
                }
            }
        }

        boolean created = false;
        if (targetUri == null) {
            ContentValues values = new ContentValues();
            values.put(MediaStore.Downloads.DISPLAY_NAME, fileName);
            values.put(MediaStore.Downloads.MIME_TYPE, "image/jpeg");
            values.put(MediaStore.Downloads.RELATIVE_PATH, relativePath);
            targetUri = resolver.insert(downloadsUri, values);
            if (targetUri == null) {
                Log.e(TAG, "MediaStore insert 失败: " + fileName);
                return false;
            }
            created = true;
        }

        try (InputStream is = new FileInputStream(srcFile);
             OutputStream os = resolver.openOutputStream(targetUri, "w")) {
            if (os == null) return false;
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) > 0) {
                os.write(buffer, 0, len);
            }
            return true;
        } catch (Exception e) {
            Log.e(TAG, "写入公共封面失败: " + e.getMessage());
            if (created) {
                resolver.delete(targetUri, null, null);
            }
            return false;
        }
    }

    private static boolean copyViaFileApi(File srcFile) {
        File dir = publicDir();
        if (!dir.exists() && !dir.mkdirs()) {
            Log.e(TAG, "创建公共封面目录失败: " + dir.getAbsolutePath());
            return false;
        }
        File destFile = new File(dir, srcFile.getName());
        try (FileInputStream is = new FileInputStream(srcFile);
             FileOutputStream os = new FileOutputStream(destFile)) {
            byte[] buffer = new byte[8192];
            int len;
            while ((len = is.read(buffer)) > 0) {
                os.write(buffer, 0, len);
            }
            return true;
        } catch (Exception e) {
            Log.e(TAG, "File API 复制封面失败: " + e.getMessage());
            return false;
        }
    }

    private static boolean pathMatch(String actual, String expected) {
        if (actual == null || expected == null) return false;
        String a = actual.endsWith("/") ? actual.substring(0, actual.length() - 1) : actual;
        String e = expected.endsWith("/") ? expected.substring(0, expected.length() - 1) : expected;
        return a.equalsIgnoreCase(e);
    }
}
