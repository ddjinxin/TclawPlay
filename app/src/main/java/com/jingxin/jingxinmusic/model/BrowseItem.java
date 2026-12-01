package com.jingxin.jingxinmusic.model;

/**
 * 统一浏览项模型
 * 本地目录和WebDAV目录共用，用于卡片网格展示
 * 目录项：isDirectory=true，显示文件夹图标卡片
 * 歌曲项：isDirectory=false，显示封面卡片
 */
public class BrowseItem {

    public String name;           // 显示名称
    public String path;           // 标识路径（本地文件路径 或 WebDAV href路径）
    public String url;            // 完整URL/URI（用于播放或导航）
    public boolean isDirectory;   // 是否目录
    public long size;             // 文件大小
    public long modified;         // 修改时间
    public String contentType;    // MIME类型

    // 歌曲相关（仅非目录项有效）
    public Song song;             // 关联的Song对象（本地歌曲直接引用，WebDAV歌曲由DavItem转换）

    // 来源标记（与 Song.SOURCE_* 值一致）
    public int source = Song.SOURCE_LOCAL;

    // B站收藏夹字段
    public long biliFolderId;      // 收藏夹ID
    public int biliMediaCount;     // 收藏夹视频数量

    // B站视频目录项字段（用于多P展开）
    public String biliBvid;        // BV号
    public String biliVideoTitle;  // 视频原始标题
    public String biliUpperName;   // UP主名称
    public String biliCover;       // 封面URL
    public int biliPageCount;      // 分P数量
    public long biliDuration;      // 视频总时长（秒）

    // 歌单卡片字段（歌单 Tab 专用，source == SOURCE_PLAYLIST）
    public long playlistId;        // Playlist.ID_FAVORITE 表内置收藏歌单
    public int playlistSongCount;  // 曲目数
    /** 歌单内容类型： RADIO=电台歌单（空时卡片用电台图标），其他=音乐歌单（空时用默认耳机图标） */
    public boolean playlistIsRadio;

    // 源卡片字段（云盘 Tab 根层专用，source == SOURCE_NET_LIST）
    public String sourceId;        // NetSource.id
    public String sourceType;      // NetSource.type（webdav/...）
    public String sourceName;      // 显示名

    /** 源列表层专属 source（点卡片=进入该源浏览） */
    public static final int SOURCE_NET_LIST = -2;
    /** 新建源卡片 path（点击进源管理新增页） */
    public static final String NET_LIST_ADD_PATH = "netsource://new";

    /** 源列表层专属 source（与四音源值不冲突） */
    public static final int SOURCE_PLAYLIST = -1;

    /** 新建歌单卡片的特殊 playlistId（path 为 playlist://new） */
    public static final long PLAYLIST_ID_NEW = -100L;

    public BrowseItem() {}

    /**
     * 创建网络音源卡片项（云盘 Tab 根层）
     * @param sourceId NetSource.id
     * @param name 显示名
     * @param type NetSource.type，传 null 表示"新建源"卡片
     */
    public static BrowseItem netSourceCard(String sourceId, String name, String type) {
        BrowseItem item = new BrowseItem();
        item.name = name;
        item.path = type == null ? NET_LIST_ADD_PATH : "netsource://" + sourceId;
        item.url = item.path;
        item.isDirectory = true;
        item.source = SOURCE_NET_LIST;
        item.sourceId = sourceId;
        item.sourceType = type;
        item.sourceName = name;
        return item;
    }

    /**
     * 创建歌单卡片项（歌单Tab列表层）
     * @param name 歌单名（"我的收藏" / 自建名 / "新建歌单"）
     * @param playlistId Playlist.ID_FAVORITE、自建歌单 id，或 PLAYLIST_ID_NEW
     * @param songCount 曲目数
     */
    public static BrowseItem playlistCard(String name, long playlistId, int songCount) {
        BrowseItem item = new BrowseItem();
        item.name = name;
        item.path = "playlist://" + playlistId;
        item.url = item.path;
        item.isDirectory = true;
        item.source = SOURCE_PLAYLIST;
        item.playlistId = playlistId;
        item.playlistSongCount = songCount;
        return item;
    }

    /**
     * 创建带有完整 Song 的 WebDAV 曲目项（歌单详情层用，四源字段齐全可直接播放）
     */
    public static BrowseItem webdavSongFull(Song song) {
        BrowseItem item = new BrowseItem();
        item.name = song.title;
        item.path = song.filePath;
        item.url = song.contentUri != null ? song.contentUri : song.filePath;
        item.isDirectory = false;
        item.source = Song.SOURCE_WEBDAV;
        item.song = song;
        return item;
    }

    /**
     * 创建目录项
     */
    public static BrowseItem directory(String name, String path, String url, int source) {
        BrowseItem item = new BrowseItem();
        item.name = name;
        item.path = path;
        item.url = url;
        item.isDirectory = true;
        item.source = source;
        return item;
    }

    /**
     * 创建本地歌曲项
     */
    public static BrowseItem localSong(Song song) {
        BrowseItem item = new BrowseItem();
        item.name = song.title;
        item.path = song.filePath;
        item.url = song.contentUri != null ? song.contentUri : song.filePath;
        item.isDirectory = false;
        item.source = Song.SOURCE_LOCAL;
        item.song = song;
        item.size = 0;
        return item;
    }

    /**
     * 创建WebDAV歌曲项
     */
    public static BrowseItem webdavSong(String name, String path, String url,
                                         long size, long modified, String contentType) {
        BrowseItem item = new BrowseItem();
        item.name = name;
        item.path = path;
        item.url = url;
        item.isDirectory = false;
        item.source = Song.SOURCE_WEBDAV;
        item.size = size;
        item.modified = modified;
        item.contentType = contentType;
        return item;
    }

    /**
     * 创建B站收藏夹目录项
     */
    public static BrowseItem biliFolder(String name, long folderId, int mediaCount, String cover) {
        BrowseItem item = new BrowseItem();
        item.name = name;
        item.path = "bili://folder/" + folderId;
        item.url = "bili://folder/" + folderId;
        item.isDirectory = true;
        item.source = Song.SOURCE_BILI;
        item.biliFolderId = folderId;
        item.biliMediaCount = mediaCount;
        item.biliCover = cover;
        return item;
    }

    /**
     * 创建B站视频目录项（点击后展开分P列表）
     */
    public static BrowseItem biliVideo(String bvid, String title, String upperName,
                                       String cover, int pageCount, long duration) {
        BrowseItem item = new BrowseItem();
        item.name = title.replaceAll("<[^>]+>", "").trim();
        item.path = "bili://video/" + bvid;
        item.url = "bili://video/" + bvid;
        item.isDirectory = true;
        item.source = Song.SOURCE_BILI;
        item.biliBvid = bvid;
        item.biliVideoTitle = title.replaceAll("<[^>]+>", "").trim();
        item.biliUpperName = upperName;
        item.biliCover = cover;
        item.biliPageCount = pageCount;
        item.biliDuration = duration;
        return item;
    }

    /**
     * 创建B站歌曲项
     */
    public static BrowseItem biliSong(Song song) {
        BrowseItem item = new BrowseItem();
        item.name = song.title;
        item.path = song.filePath;
        item.url = song.filePath;
        item.isDirectory = false;
        item.source = Song.SOURCE_BILI;
        item.song = song;
        return item;
    }

    /**
     * 创建电台分类目录项（点击进入分类台列表）
     * @param tag 分类名（热门/中国/新闻/... 或 RadioBrowserApi.TAG_FAVORITE）
     */
    public static BrowseItem radioCategory(String tag) {
        BrowseItem item = new BrowseItem();
        item.name = tag;
        item.path = "radio://tag/" + tag;
        item.url = "radio://tag/" + tag;
        item.isDirectory = true;
        item.source = Song.SOURCE_RADIO;
        return item;
    }

    /**
     * 创建电台歌曲项（favicon 作为封面）
     */
    public static BrowseItem radioStation(Song song) {
        BrowseItem item = new BrowseItem();
        item.name = song.title;
        item.path = song.filePath;
        item.url = song.audioUrl;
        item.isDirectory = false;
        item.source = Song.SOURCE_RADIO;
        item.song = song;
        return item;
    }

    /**
     * 创建中国区地区目录项（省/其他）
     * 显示名带台数；跳转 tag 走 path（radio://tag/中国/&lt;地区&gt;），点击/长按统一从 path 解析
     */
    public static BrowseItem radioRegionCard(String region, int count) {
        BrowseItem item = new BrowseItem();
        item.name = region + " · " + count + "台";
        item.path = "radio://tag/" + com.jingxin.jingxinmusic.util.RadioBrowserApi.CN_PREFIX + region;
        item.url = item.path;
        item.isDirectory = true;
        item.source = Song.SOURCE_RADIO;
        return item;
    }
}
