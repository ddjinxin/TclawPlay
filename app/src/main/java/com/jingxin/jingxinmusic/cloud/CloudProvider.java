package com.jingxin.jingxinmusic.cloud;

import com.jingxin.jingxinmusic.model.NetSource;

import java.io.IOException;
import java.util.List;
import java.util.Map;

/**
 * 网络音源能力接口：目录浏览 / 直链解析 / 播放请求头 / 导航文案。
 * 接入新云盘 = 新增一个实现 + 在 CloudProviders 注册，不再散落 if-else。
 */
public interface CloudProvider {

    NetSource source();

    /** 浏览根引用（webdav: 根 URL；天翼: cloud189://<根folderId>） */
    String root();

    /** 引用是否在当前根之下 */
    boolean isUnderRoot(String ref);

    /** 列目录；ref 为空表示根 */
    List<CloudItem> listDir(String ref) throws IOException;

    /**
     * 播放引用 → 可播直链。
     * webdav 的 url 本身就是稳定直链，原样返回；
     * 云盘类源在此解析短时效直链（内部负责会话续期）。
     */
    String resolvePlayUrl(String ref) throws IOException;

    /** 播放所需请求头（webdav 为空） */
    Map<String, String> playHeaders();

    /** 根显示名 */
    String rootLabel();

    /** 引用对应的目录名；未知返回 null */
    String nameOf(String ref);

    /**
     * 恢复持久化的目录名缓存（冷启动后路径栏名称可用）。
     * 云盘源实现为从 SharedPreferences 灌回内存；webdav 名字可从 URL 解析，无需实现。
     */
    default void restoreLabels() {}
}
