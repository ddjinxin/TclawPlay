package com.jingxin.jingxinmusic.cloud;

import android.content.Context;

import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.BaiduApi;

import java.io.IOException;
import java.net.URLDecoder;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 百度网盘源：目录引用 baidu://d<编码路径>，文件引用 baidu://f<fsid>。
 * 列目录按路径（xpan list），取直链按 fsid（filemetas dlink，8h 时效）。
 * 自定义根目录复用 NetSource.rootPath（webdav 同字段），空 = 整个网盘 "/"。
 */
public class BaiduProvider implements CloudProvider {

    /** 目录名缓存：baidu://d<编码路径> → 目录名（路径栏显示用） */
    private static final Map<String, String> LABELS = new ConcurrentHashMap<>();

    private final Context context;
    private final NetSource source;

    public BaiduProvider(Context context, NetSource source) {
        this.context = context.getApplicationContext();
        this.source = source;
    }

    @Override
    public NetSource source() {
        return source;
    }

    /** 目录引用 → 路径（设根等外部解析用）；非目录引用返回 null */
    public static String dirPathOfRef(String ref) {
        if (ref == null || !ref.startsWith(CloudRefs.SCHEME_BAIDU + "d")) return null;
        String enc = ref.substring((CloudRefs.SCHEME_BAIDU + "d").length());
        try {
            return URLDecoder.decode(enc, "UTF-8");
        } catch (Exception e) {
            return "/";
        }
    }

    /** 文件引用 → fsid；非文件引用返回 null */
    private static String fsidOf(String ref) {
        if (ref == null || !ref.startsWith(CloudRefs.SCHEME_BAIDU + "f")) return null;
        return ref.substring((CloudRefs.SCHEME_BAIDU + "f").length());
    }

    static String dirRef(String path) {
        try {
            return CloudRefs.SCHEME_BAIDU + "d"
                    + java.net.URLEncoder.encode(path, "UTF-8");
        } catch (Exception e) {
            return CloudRefs.SCHEME_BAIDU + "d%2F";
        }
    }

    @Override
    public String root() {
        String rootPath = (source != null && source.rootPath != null && !source.rootPath.isEmpty())
                ? source.rootPath : "/";
        return dirRef(rootPath);
    }

    @Override
    public boolean isUnderRoot(String ref) {
        return ref != null;
    }

    @Override
    public List<CloudItem> listDir(String ref) throws IOException {
        String dir = dirPathOfRef(ref);
        if (dir == null) throw new IOException("不是百度网盘目录");
        BaiduApi api = new BaiduApi(context);
        // filemetas 与 list 均不受 /apps 沙箱限制（探针实测），全盘可见可播
        List<BaiduApi.DavItem> items = api.listDirWithRefresh(dir);
        List<CloudItem> out = new ArrayList<>();
        for (BaiduApi.DavItem di : items) {
            out.add(new CloudItem(di.name, di.path, di.url, di.isDirectory,
                    di.size, di.modified, ""));
            if (di.isDirectory && di.url != null) LABELS.put(di.url, di.name);
        }
        return out;
    }

    @Override
    public String resolvePlayUrl(String ref) throws IOException {
        String fsid = fsidOf(ref);
        if (fsid == null) throw new IOException("不是百度网盘文件");
        return new BaiduApi(context).resolveUrlWithRefresh(fsid);
    }

    @Override
    public Map<String, String> playHeaders() {
        return BaiduApi.playHeaders();
    }

    @Override
    public String rootLabel() {
        if (source == null) return "百度网盘";
        return source.name != null && !source.name.isEmpty() ? source.name : "百度网盘";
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
