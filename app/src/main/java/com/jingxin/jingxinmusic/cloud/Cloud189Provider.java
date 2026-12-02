package com.jingxin.jingxinmusic.cloud;

import android.content.Context;

import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.Cloud189Api;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 天翼云盘源：目录/播放引用为 cloud189://<folderId|fileId>，
 * 直链短时效，取链时自动续期一次；目录名缓存供路径栏使用。
 */
public class Cloud189Provider implements CloudProvider {

    /** 目录名缓存：cloud189://<folderId> → 目录名（列目录时自动记录） */
    private static final Map<String, String> LABELS = new ConcurrentHashMap<>();

    private final Context context;
    private final NetSource source;

    public Cloud189Provider(Context context, NetSource source) {
        this.context = context.getApplicationContext();
        this.source = source;
    }

    @Override
    public NetSource source() {
        return source;
    }

    @Override
    public String root() {
        String rootId = source != null ? source.c189Root() : Cloud189Api.ROOT_ID;
        return CloudRefs.SCHEME_CLOUD189 + rootId;
    }

    @Override
    public boolean isUnderRoot(String ref) {
        if (ref == null) return false;
        if (ref.equals(root())) return true;
        // URL 本身不携带层级信息，根 id 相等即视为根下
        return true;
    }

    @Override
    public List<CloudItem> listDir(String ref) throws IOException {
        String folderId = folderIdOf(ref);
        Cloud189Api api = new Cloud189Api(context);
        List<Cloud189Api.DavItem> items;
        try {
            items = api.listDir(folderId);
        } catch (IOException e) {
            if ("AUTH_EXPIRED".equals(e.getMessage()) && api.refreshSession()) {
                items = api.listDir(folderId);
            } else {
                throw e;
            }
        }
        List<CloudItem> out = new ArrayList<>();
        if (items == null) return out;
        for (Cloud189Api.DavItem di : items) {
            out.add(new CloudItem(di.name, di.path, di.url, di.isDirectory,
                    di.size, di.modified, di.contentType));
            if (di.isDirectory && di.url != null) LABELS.put(di.url, di.name);
        }
        return out;
    }

    @Override
    public String resolvePlayUrl(String ref) throws IOException {
        if (ref == null) return null;
        return new Cloud189Api(context).resolveUrlWithRefresh(folderIdOf(ref));
    }

    @Override
    public Map<String, String> playHeaders() {
        return Cloud189Api.playHeaders();
    }

    @Override
    public String rootLabel() {
        if (source == null) return "天翼云盘";
        return (source.c189RootName != null && !source.c189RootName.isEmpty())
                ? source.c189RootName : (source.name != null ? source.name : "天翼云盘");
    }

    @Override
    public String nameOf(String ref) {
        return ref != null ? LABELS.get(ref) : null;
    }

    /** 换根/登出时清目录名缓存 */
    public static void clearLabels() {
        LABELS.clear();
    }

    private static String folderIdOf(String ref) {
        if (ref == null || ref.isEmpty()) return Cloud189Api.ROOT_ID;
        return ref.startsWith(CloudRefs.SCHEME_CLOUD189)
                ? ref.substring(CloudRefs.SCHEME_CLOUD189.length()).split("/")[0]
                : ref.split("/")[0];
    }
}
