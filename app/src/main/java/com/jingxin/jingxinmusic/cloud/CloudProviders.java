package com.jingxin.jingxinmusic.cloud;

import android.content.Context;

import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.NetSourceStore;


/**
 * Provider 工厂：上层只按源或引用取能力，新云盘在此登记一处。
 */
public final class CloudProviders {

    private CloudProviders() {
    }

    /** 按源取 Provider；不支持的源返回 null */
    public static CloudProvider of(Context context, NetSource source) {
        if (source == null) return null;
        if (source.isCloud189()) return new Cloud189Provider(context, source);
        if (source.isAliyun()) return new AliyunProvider(context, source);
        if (source.isBaidu()) return new BaiduProvider(context, source);
        if (source.isWebDav()) return new WebDavProvider(source);
        return null;
    }

    /** 按云端引用取 Provider（播放路径无源上下文时用） */
    public static CloudProvider forRef(Context context, String ref) {
        if (ref == null) return null;
        if (ref.startsWith(CloudRefs.SCHEME_CLOUD189)) {
            NetSource src = NetSourceStore.getInstance(context).findByType(NetSource.TYPE_CLOUD189);
            if (src == null) {
                // 历史/缓存里的歌曲可能早于源记录，兜底一个临时源保证仍可解析直链
                src = new NetSource();
                src.id = "cloud189";
                src.type = NetSource.TYPE_CLOUD189;
                src.name = "天翼云盘";
            }
            return new Cloud189Provider(context, src);
        }
        if (ref.startsWith(CloudRefs.SCHEME_ALIYUN)) {
            NetSource src = NetSourceStore.getInstance(context).findByType(NetSource.TYPE_ALIYUN);
            if (src == null) {
                src = new NetSource();
                src.id = "aliyun";
                src.type = NetSource.TYPE_ALIYUN;
                src.name = "阿里云盘";
            }
            return new AliyunProvider(context, src);
        }
        if (ref.startsWith(CloudRefs.SCHEME_BAIDU)) {
            NetSource src = NetSourceStore.getInstance(context).findByType(NetSource.TYPE_BAIDU);
            if (src == null) {
                src = new NetSource();
                src.id = "baidu";
                src.type = NetSource.TYPE_BAIDU;
                src.name = "百度网盘";
            }
            return new BaiduProvider(context, src);
        }
        return null;
    }
}
