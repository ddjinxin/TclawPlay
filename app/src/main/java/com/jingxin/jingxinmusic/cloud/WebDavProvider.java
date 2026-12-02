package com.jingxin.jingxinmusic.cloud;

import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.WebDavScanner;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/** WebDAV 源：URL 即直链，无需解析 */
public class WebDavProvider implements CloudProvider {

    private final NetSource source;

    public WebDavProvider(NetSource source) {
        this.source = source;
    }

    @Override
    public NetSource source() {
        return source;
    }

    @Override
    public String root() {
        return source != null ? source.rootUrl() : null;
    }

    @Override
    public boolean isUnderRoot(String ref) {
        String root = root();
        return ref != null && root != null && !root.isEmpty() && ref.startsWith(root);
    }

    @Override
    public List<CloudItem> listDir(String ref) {
        List<CloudItem> out = new ArrayList<>();
        if (source == null) return out;
        String url = ref != null ? ref : root();
        for (WebDavScanner.DavItem di : new WebDavScanner(source).listDirectory(url)) {
            out.add(new CloudItem(di.name, di.path, di.url, di.isDirectory,
                    di.size, di.modified, di.contentType));
        }
        return out;
    }

    @Override
    public String resolvePlayUrl(String ref) {
        return ref;
    }

    @Override
    public Map<String, String> playHeaders() {
        return Collections.emptyMap();
    }

    @Override
    public String rootLabel() {
        return source != null ? source.name : "";
    }

    @Override
    public String nameOf(String ref) {
        return null;
    }
}
