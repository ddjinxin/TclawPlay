package com.jingxin.jingxinmusic.cloud;

import android.content.Context;

import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.AliyunApi;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阿里云盘源：目录/播放引用为 aliyun://<driveId>/<fileId>。
 * 音乐通常在资源盘（resource_drive_id），rootDrive 未设置时默认 resource。
 * 直链 4h 时效，取链时自动续期一次；目录名缓存供路径栏使用。
 */
public class AliyunProvider implements CloudProvider {

    /** 目录名缓存：aliyun://<driveId>/<folderId> → 目录名 */
    private static final Map<String, String> LABELS = new ConcurrentHashMap<>();
    /** drive 类型名 */
    private static final String DRIVE_RESOURCE = "resource";
    private static final String DRIVE_DEFAULT = "default";
    private static final String DRIVE_BACKUP = "backup";

    private final Context context;
    private final NetSource source;

    public AliyunProvider(Context context, NetSource source) {
        this.context = context.getApplicationContext();
        this.source = source;
    }

    @Override
    public NetSource source() {
        return source;
    }

    /** 引用里的 driveId（aliyun://<driveId>/<fileId>） */
    private static String driveOf(String ref) {
        if (ref == null) return "";
        String body = ref.startsWith(CloudRefs.SCHEME_ALIYUN)
                ? ref.substring(CloudRefs.SCHEME_ALIYUN.length()) : ref;
        int i = body.indexOf('/');
        return i > 0 ? body.substring(0, i) : body;
    }

    private static String fileIdOf(String ref) {
        if (ref == null) return "root";
        String body = ref.startsWith(CloudRefs.SCHEME_ALIYUN)
                ? ref.substring(CloudRefs.SCHEME_ALIYUN.length()) : ref;
        int i = body.indexOf('/');
        return i >= 0 && i < body.length() - 1 ? body.substring(i + 1) : "root";
    }

    @Override
    public String root() {
        String drive = (source != null && source.aliyunRootDrive != null && !source.aliyunRootDrive.isEmpty())
                ? source.aliyunRootDrive : "";
        String folderId = (source != null && source.aliyunRootId != null && !source.aliyunRootId.isEmpty())
                ? source.aliyunRootId : "root";
        if (drive.isEmpty()) {
            // 未设根：先用已解析的 drive id（存于目录名缓存特殊键），否则用占位（首次浏览时定位资源盘）
            String cached = LABELS.get(SCHEME_ROOT_DRIVE);
            if (cached != null) return CloudRefs.SCHEME_ALIYUN + cached + "/" + folderId;
            return CloudRefs.SCHEME_ALIYUN + "?" + "/" + folderId;
        }
        return CloudRefs.SCHEME_ALIYUN + drive + "/" + folderId;
    }

    private static final String SCHEME_ROOT_DRIVE = "aliyun-root-drive";

    /** 已解析的实际 drive id（login/listDir 后写入） */
    static void rememberRootDrive(String driveId) {
        if (driveId != null && !driveId.isEmpty()) LABELS.put(SCHEME_ROOT_DRIVE, driveId);
    }

    @Override
    public boolean isUnderRoot(String ref) {
        return ref != null;
    }

    @Override
    public List<CloudItem> listDir(String ref) throws IOException {
        AliyunApi api = new AliyunApi(context);
        String driveId = driveOf(ref);
        String folderId = fileIdOf(ref);
        if (driveId.isEmpty() || "?".equals(driveId)) {
            // 未定位过 drive：资源盘优先，无则默认盘
            String[] drives = api.getDrives();
            driveId = !drives[0].isEmpty() ? drives[0] : (!drives[2].isEmpty() ? drives[2] : drives[1]);
            rememberRootDrive(driveId);
        }
        List<AliyunApi.DavItem> items;
        try {
            items = api.listDir(driveId, folderId);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && api.refreshSession()) {
                items = api.listDir(driveId, folderId);
            } else {
                throw e;
            }
        }
        List<CloudItem> out = new ArrayList<>();
        if (items == null) return out;
        for (AliyunApi.DavItem di : items) {
            out.add(new CloudItem(di.name, di.path, di.url, di.isDirectory,
                    di.size, di.modified, di.contentType));
            if (di.isDirectory && di.url != null) LABELS.put(di.url, di.name);
        }
        return out;
    }

    @Override
    public String resolvePlayUrl(String ref) throws IOException {
        if (ref == null) return null;
        return new AliyunApi(context).resolveUrlWithRefresh(driveOf(ref), fileIdOf(ref));
    }

    @Override
    public Map<String, String> playHeaders() {
        return AliyunApi.playHeaders();
    }

    @Override
    public String rootLabel() {
        if (source == null) return "阿里云盘";
        if (source.aliyunRootName != null && !source.aliyunRootName.isEmpty()) return source.aliyunRootName;
        return source.name != null && !source.name.isEmpty() ? source.name : "阿里云盘";
    }

    @Override
    public String nameOf(String ref) {
        return ref != null ? LABELS.get(ref) : null;
    }

    /** 换根/登出时清缓存 */
    public static void clearLabels() {
        LABELS.clear();
    }
}
