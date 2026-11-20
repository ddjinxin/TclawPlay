package com.jingxin.jingxinmusic.model;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * 歌单元信息模型
 * 曲目直接复用 Song 的序列化，存储见 PlaylistManager
 * 内置「我的收藏」为虚拟歌单（ID_FAVORITE），无实体文件
 */
public class Playlist {

    /** 内置「我的收藏」虚拟歌单 id（数据仍在 favorites.json，由 PlaylistManager 转发） */
    public static final long ID_FAVORITE = -1L;

    public long id;
    public String name;
    public long createdAt;
    public long updatedAt;
    /** 歌单内容类型：true=电台歌单（空歌单卡片用电台图标），false=音乐歌单；首曲添加时定型 */
    public boolean isRadio;

    public Playlist() {}

    public Playlist(long id, String name, long createdAt, long updatedAt) {
        this.id = id;
        this.name = name;
        this.createdAt = createdAt;
        this.updatedAt = updatedAt;
    }

    public JSONObject toJson() {
        JSONObject obj = new JSONObject();
        try {
            obj.put("id", id);
            obj.put("name", name);
            obj.put("createdAt", createdAt);
            obj.put("updatedAt", updatedAt);
            obj.put("isRadio", isRadio);
        } catch (JSONException e) {
            // ignore
        }
        return obj;
    }

    public static Playlist fromJson(JSONObject obj) {
        if (obj == null) return null;
        Playlist p = new Playlist();
        p.id = obj.optLong("id", 0);
        p.name = obj.optString("name", "");
        p.createdAt = obj.optLong("createdAt", 0);
        p.updatedAt = obj.optLong("updatedAt", 0);
        p.isRadio = obj.optBoolean("isRadio", false);
        return p;
    }
}
