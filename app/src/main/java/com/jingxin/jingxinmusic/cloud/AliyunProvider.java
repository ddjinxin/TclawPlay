package com.jingxin.jingxinmusic.cloud;

import android.content.Context;
import android.content.SharedPreferences;

import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.AliyunApi;

import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 阿里云盘源：目录/播放引用为 aliyun://<driveId>/<fileId>。
 * 未设自定义根时，根层合并展示 我的云盘/资源库/备份盘 三个空间的全部内容。
 * 直链 4h 时效，取链时自动续期一次；目录名缓存供路径栏使用。
 */
public class AliyunProvider implements CloudProvider {

    /** 目录名缓存：aliyun://<driveId>/<folderId> → 目录名 */
    private static final Map<String, String> LABELS = new ConcurrentHashMap<>();

    /** 目录名持久化（进程被杀后冷启动恢复路径栏用） */
    private static final String LABELS_PREFS = "aliyun_labels";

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
            // 未设根：根层合并三个空间，占位 drive 交给 listDir 识别
            return CloudRefs.SCHEME_ALIYUN + "?" + "/" + folderId;
        }
        return CloudRefs.SCHEME_ALIYUN + drive + "/" + folderId;
    }

    /** 三个空间的显示名，顺序对应 getDrives() 返回值：resource / backup / default */
    private static final String[] SPACE_NAMES = {"资源库", "备份盘", "我的云盘"};

    @Override
    public boolean isUnderRoot(String ref) {
        return ref != null;
    }

    @Override
    public List<CloudItem> listDir(String ref) throws IOException {
        AliyunApi api = new AliyunApi(context);
        String driveId = driveOf(ref);
        String folderId = fileIdOf(ref);
        // 未设自定义根的根层：合并 我的云盘/资源库/备份盘 三个空间的内容
        boolean noCustomRoot = source == null || source.aliyunRootDrive == null
                || source.aliyunRootDrive.isEmpty();
        if (noCustomRoot && "root".equals(folderId)) return listMergedRoot(api);

        if (driveId.isEmpty() || "?".equals(driveId)) {
            // 未定位过 drive（如自定义根缺 driveId）：资源盘优先，无则默认盘
            String[] drives = api.getDrives();
            driveId = !drives[0].isEmpty() ? drives[0] : (!drives[2].isEmpty() ? drives[2] : drives[1]);
        }
        List<AliyunApi.DavItem> items = listWithRefresh(api, driveId, folderId);
        List<CloudItem> out = new ArrayList<>();
        if (items == null) return out;
        for (AliyunApi.DavItem di : items) {
            out.add(new CloudItem(di.name, di.path, di.url, di.isDirectory,
                    di.size, di.modified, di.contentType));
            if (di.isDirectory && di.url != null) {
                LABELS.put(di.url, di.name);
                putLabel(di.url, di.name);
            }
        }
        return out;
    }

    /** 目录名落盘（apply 异步，listDir 后台线程安全） */
    private void putLabel(String ref, String name) {
        context.getSharedPreferences(LABELS_PREFS, Context.MODE_PRIVATE)
                .edit().putString(ref, name).apply();
    }

    /** 根层合并：三个空间各列根目录，同名项追加空间名区分；目录优先、名称排序 */
    private List<CloudItem> listMergedRoot(AliyunApi api) throws IOException {
        String[] drives = api.getDrives();
        List<CloudItem> merged = new ArrayList<>();
        List<String> owners = new ArrayList<>();
        Map<String, Integer> nameCount = new HashMap<>();
        for (int i = 0; i < SPACE_NAMES.length && i < drives.length; i++) {
            if (drives[i] == null || drives[i].isEmpty()) continue;
            List<AliyunApi.DavItem> items;
            try {
                items = listWithRefresh(api, drives[i], "root");
            } catch (IOException e) {
                continue; // 某个空间不可用不影响其他空间
            }
            if (items == null) continue;
            for (AliyunApi.DavItem di : items) {
                merged.add(new CloudItem(di.name, di.path, di.url, di.isDirectory,
                        di.size, di.modified, di.contentType));
                owners.add(SPACE_NAMES[i]);
                Integer c = nameCount.get(di.name);
                nameCount.put(di.name, c == null ? 1 : c + 1);
                if (di.isDirectory && di.url != null) {
                    LABELS.put(di.url, di.name);
                    putLabel(di.url, di.name);
                }
            }
        }
        for (int i = 0; i < merged.size(); i++) {
            CloudItem ci = merged.get(i);
            Integer c = nameCount.get(ci.name);
            if (c != null && c > 1) ci.name = ci.name + " · " + owners.get(i);
        }
        merged.sort((a, b) -> a.isDirectory != b.isDirectory
                ? (a.isDirectory ? -1 : 1)
                : String.CASE_INSENSITIVE_ORDER.compare(a.name, b.name));
        return merged;
    }

    /** 列目录，token 过期自动续期一次 */
    private List<AliyunApi.DavItem> listWithRefresh(AliyunApi api, String driveId, String folderId)
            throws IOException {
        try {
            return api.listDir(driveId, folderId);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && api.refreshSession()) {
                return api.listDir(driveId, folderId);
            }
            throw e;
        }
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

    @Override
    public void restoreLabels() {
        SharedPreferences prefs = context.getSharedPreferences(LABELS_PREFS, Context.MODE_PRIVATE);
        for (Map.Entry<String, ?> e : prefs.getAll().entrySet()) {
            LABELS.putIfAbsent(e.getKey(), (String) e.getValue());
        }
    }

    /** 换根/登出时清缓存（内存 + 持久化） */
    public static void clearLabels(Context ctx) {
        LABELS.clear();
        ctx.getSharedPreferences(LABELS_PREFS, Context.MODE_PRIVATE).edit().clear().apply();
    }
}
