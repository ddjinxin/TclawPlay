package com.jingxin.jingxinmusic.model;

import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * 网络音源统一模型：WebDAV / 天翼云盘等多源抽象。
 * 一个源 = 一套地址+凭据；浏览与播放按源分发。
 */
public class NetSource {
    public static final String TYPE_WEBDAV = "webdav";
    public static final String TYPE_CLOUD189 = "cloud189";
    public static final String TYPE_ALIYUN = "aliyun";

    public String id;         // 稳定主键（"n"+时间戳；迁移源固定 "legacy"）
    public String name;       // 显示名（"群晖"、"天翼云盘"）
    public String type;       // TYPE_WEBDAV / TYPE_CLOUD189
    public String serverUrl;  // webdav: http://nas:5006
    public String rootPath;   // webdav: /music/（可空=服务器根）
    public String username;   // webdav 账号
    public String password;   // webdav 密码
    // 天翼：自定义根目录（folderId+名字；空 = 整个云盘 -11）
    public String c189RootId;
    // 阿里：根（"盘名:fileId"，如 "resource:root"/"resource:音乐"；空 = 资源盘根）
    public String aliyunRootDrive;
    public String aliyunRootId;
    public String aliyunRootName;
    public String c189RootName;
    public boolean enabled = true;

    public NetSource() {
        this.type = TYPE_WEBDAV;
    }

    public boolean isWebDav() {
        return TYPE_WEBDAV.equals(type);
    }

    public boolean isCloud189() {
        return TYPE_CLOUD189.equals(type);
    }

    public boolean isAliyun() {
        return TYPE_ALIYUN.equals(type);
    }

    /** 是否云盘类源（非 WebDAV；后续阿里云盘等直接复用此判断） */
    public boolean isCloudDrive() {
        return !isWebDav();
    }

    public boolean isConfigured() {
        if (isWebDav()) {
            return serverUrl != null && !serverUrl.isEmpty() && serverUrl.startsWith("http");
        }
        // 云盘：会话有效性由各自 Provider 管理，这里恒可用（未登录时由浏览流程引导）
        return isCloudDrive();
    }

    /** 天翼：有效根 folderId（未设置为全局根 -11） */
    public String c189Root() {
        return (c189RootId != null && !c189RootId.isEmpty()) ? c189RootId : "-11";
    }

    /** 天翼：根显示名（未设置为"整个云盘"） */
    public String c189RootLabel() {
        return (c189RootName != null && !c189RootName.isEmpty()) ? c189RootName : "整个云盘";
    }

    /** webdav: 规范化的根目录 URL（末尾带 /） */
    public String rootUrl() {
        if (!isWebDav()) return null;
        String base = serverUrl == null ? "" : serverUrl.trim();
        if (base.isEmpty()) return "";
        while (base.endsWith("/")) base = base.substring(0, base.length() - 1);
        String path = rootPath == null ? "" : rootPath.trim();
        if (!path.isEmpty()) {
            if (!path.startsWith("/")) path = "/" + path;
            while (path.endsWith("/") && path.length() > 1) path = path.substring(0, path.length() - 1);
            if (!path.equals("/")) base += path;
        }
        return base + "/";
    }

    /** webdav: Basic Auth 头；无账号返回 null */
    public String authHeader() {
        if (!isWebDav() || username == null || username.isEmpty()) return null;
        String credentials = username + ":" + (password != null ? password : "");
        return "Basic " + Base64.encodeToString(credentials.getBytes(), Base64.NO_WRAP);
    }

    /** 该 URL 是否属于本源（webdav 按根前缀匹配） */
    public boolean matches(String url) {
        if (url == null) return false;
        if (isWebDav()) {
            String root = rootUrl();
            return !root.isEmpty() && url.startsWith(root);
        }
        return false;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", name);
            o.put("type", type);
            o.put("serverUrl", serverUrl == null ? "" : serverUrl);
            o.put("rootPath", rootPath == null ? "" : rootPath);
            o.put("username", username == null ? "" : username);
            o.put("password", password == null ? "" : password);
            o.put("aliyunRootDrive", aliyunRootDrive == null ? "" : aliyunRootDrive);
            o.put("aliyunRootId", aliyunRootId == null ? "" : aliyunRootId);
            o.put("aliyunRootName", aliyunRootName == null ? "" : aliyunRootName);
            o.put("c189RootId", c189RootId == null ? "" : c189RootId);
            o.put("c189RootName", c189RootName == null ? "" : c189RootName);
            o.put("enabled", enabled);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static NetSource fromJson(JSONObject o) {
        if (o == null) return null;
        NetSource s = new NetSource();
        s.id = o.optString("id", "");
        s.name = o.optString("name", "");
        s.type = o.optString("type", TYPE_WEBDAV);
        s.serverUrl = o.optString("serverUrl", "");
        s.rootPath = o.optString("rootPath", "");
        s.username = o.optString("username", "");
        s.password = o.optString("password", "");
        s.aliyunRootDrive = o.optString("aliyunRootDrive", "");
        s.aliyunRootId = o.optString("aliyunRootId", "");
        s.aliyunRootName = o.optString("aliyunRootName", "");
        s.c189RootId = o.optString("c189RootId", "");
        s.c189RootName = o.optString("c189RootName", "");
        s.enabled = o.optBoolean("enabled", true);
        return s;
    }
}
