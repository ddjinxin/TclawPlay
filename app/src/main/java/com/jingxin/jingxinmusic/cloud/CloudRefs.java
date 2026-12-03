package com.jingxin.jingxinmusic.cloud;

import com.jingxin.jingxinmusic.model.Song;

/**
 * 云盘引用协议约定：浏览/播放引用统一为 "scheme://id"，按前缀分发到对应 Provider。
 * 新云盘接入时在此登记 scheme 与 Song.sourceType。
 */
public final class CloudRefs {

    public static final String SCHEME_CLOUD189 = "cloud189://";
    public static final String SCHEME_ALIYUN = "aliyun://";
    public static final String SCHEME_BAIDU = "baidu://";

    private CloudRefs() {
    }

    /** 是否为云盘引用（需要异步解析直链的源） */
    public static boolean isCloudRef(String ref) {
        return ref != null && (ref.startsWith(SCHEME_CLOUD189) || ref.startsWith(SCHEME_ALIYUN)
                || ref.startsWith(SCHEME_BAIDU));
    }

    /** 引用对应的 Song 来源类型；未知返回 -1 */
    public static int sourceTypeOf(String ref) {
        if (ref == null) return -1;
        if (ref.startsWith(SCHEME_CLOUD189)) return Song.SOURCE_CLOUD189;
        if (ref.startsWith(SCHEME_ALIYUN)) return Song.SOURCE_ALIYUN;
        if (ref.startsWith(SCHEME_BAIDU)) return Song.SOURCE_BAIDU;
        return -1;
    }
}
