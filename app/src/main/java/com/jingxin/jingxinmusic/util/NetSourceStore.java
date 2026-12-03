package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Log;

import com.jingxin.jingxinmusic.model.NetSource;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * 多网络音源存储：源列表（JSON 数组）+ 当前激活源。
 * 取代 WebDavConfig 的"单账号"模型；旧 webdav_config 首次读取时自动迁移为一个源。
 * WebDAV 缓存上限等全局设置沿用旧 prefs 键，避免用户重设。
 */
public class NetSourceStore {
    private static final String TAG = "NetSourceStore";
    private static final String PREFS = "net_sources";
    private static final String KEY_SOURCES = "sources";
    private static final String KEY_ACTIVE = "active_source_id";
    private static final String KEY_MIGRATED = "migrated_from_webdav";

    private static volatile NetSourceStore instance;
    private final SharedPreferences prefs;

    private NetSourceStore(Context context) {
        prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        migrateIfNeeded(context.getApplicationContext());
    }

    public static synchronized NetSourceStore getInstance(Context context) {
        if (instance == null) instance = new NetSourceStore(context);
        return instance;
    }

    // ===== 源列表 CRUD =====

    public List<NetSource> list() {
        List<NetSource> result = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_SOURCES, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                NetSource s = NetSource.fromJson(arr.optJSONObject(i));
                if (s != null && s.id != null && !s.id.isEmpty()) result.add(s);
            }
        } catch (JSONException e) {
            Log.e(TAG, "源列表解析失败: " + e.getMessage());
        }
        return result;
    }

    public List<NetSource> listEnabled() {
        List<NetSource> result = new ArrayList<>();
        for (NetSource s : list()) if (s.enabled) result.add(s);
        return result;
    }

    public NetSource get(String id) {
        if (id == null) return null;
        for (NetSource s : list()) if (id.equals(s.id)) return s;
        return null;
    }

    public void upsert(NetSource source) {
        if (source == null || source.id == null || source.id.isEmpty()) return;
        List<NetSource> all = list();
        boolean found = false;
        for (int i = 0; i < all.size(); i++) {
            if (source.id.equals(all.get(i).id)) {
                all.set(i, source);
                found = true;
                break;
            }
        }
        if (!found) all.add(source);
        save(all);
        // 激活源被删除或第一个源创建时，修正激活指向
        String activeId = prefs.getString(KEY_ACTIVE, null);
        if (activeId == null || get(activeId) == null) {
            if (!all.isEmpty()) prefs.edit().putString(KEY_ACTIVE, all.get(0).id).apply();
        }
    }

    public void delete(String id) {
        if (id == null) return;
        List<NetSource> all = list();
        for (int i = 0; i < all.size(); i++) {
            if (id.equals(all.get(i).id)) {
                all.remove(i);
                break;
            }
        }
        save(all);
        String activeId = prefs.getString(KEY_ACTIVE, null);
        if (id.equals(activeId)) {
            prefs.edit().putString(KEY_ACTIVE, all.isEmpty() ? null : all.get(0).id).apply();
        }
    }

    // ===== 激活源 =====

    public String getActiveId() {
        String id = prefs.getString(KEY_ACTIVE, null);
        if (id != null && get(id) != null) return id;
        List<NetSource> all = list();
        return all.isEmpty() ? null : all.get(0).id;
    }

    /** 确保存在 cloud189 源（登录成功后调用；已存在则幂等返回） */
    public void ensureCloud189Source(String userId) {
        for (NetSource s : list()) {
            if (s.isCloud189()) return;
        }
        NetSource s = new NetSource();
        s.id = "cloud189";
        s.name = "天翼云盘";
        s.type = NetSource.TYPE_CLOUD189;
        s.enabled = true;
        upsert(s);
    }

    /** 删除天翼源（退出登录时调用） */
    public void removeCloud189Source() {
        delete("cloud189");
    }

    public void ensureAliyunSource() {
        for (NetSource s : list()) {
            if (s.isAliyun()) return;
        }
        NetSource s = new NetSource();
        s.id = "aliyun";
        s.name = "阿里云盘";
        s.type = NetSource.TYPE_ALIYUN;
        s.enabled = true;
        upsert(s);
    }

    /** 删除阿里源（退出登录时调用） */
    public void removeAliyunSource() {
        delete("aliyun");
    }

    public void ensureBaiduSource() {
        for (NetSource s : list()) {
            if (s.isBaidu()) return;
        }
        NetSource s = new NetSource();
        s.id = "baidu";
        s.name = "百度网盘";
        s.type = NetSource.TYPE_BAIDU;
        s.enabled = true;
        upsert(s);
    }

    /** 删除百度源（退出登录时调用） */
    public void removeBaiduSource() {
        delete("baidu");
    }

    public void setActiveId(String id) {
        if (id != null && get(id) != null) {
            prefs.edit().putString(KEY_ACTIVE, id).apply();
        }
    }

    /** 按类型找源（云盘类按类型唯一），找不到返回 null */
    public NetSource findByType(String type) {
        if (type == null) return null;
        for (NetSource s : list()) {
            if (type.equals(s.type)) return s;
        }
        return null;
    }

    /** 当前激活的 WebDAV 源（天翼源激活时返回 null） */
    public NetSource activeWebDav() {
        NetSource s = get(getActiveId());
        return (s != null && s.isWebDav()) ? s : null;
    }

    /** 按 URL 找归属源（最长前缀优先），找不到返回 null */
    public NetSource matchByUrl(String url) {
        if (url == null) return null;
        NetSource best = null;
        int bestLen = -1;
        for (NetSource s : listEnabled()) {
            if (s.matches(url)) {
                String root = s.rootUrl();
                if (root != null && root.length() > bestLen) {
                    best = s;
                    bestLen = root.length();
                }
            }
        }
        return best;
    }

    // ===== 持久化 =====

    private void save(List<NetSource> all) {
        JSONArray arr = new JSONArray();
        for (NetSource s : all) arr.put(s.toJson());
        prefs.edit().putString(KEY_SOURCES, arr.toString()).apply();
    }

    public String exportJson() {
        JSONObject root = new JSONObject();
        try {
            root.put("version", 2);
            JSONArray arr = new JSONArray();
            for (NetSource s : list()) arr.put(s.toJson());
            root.put("sources", arr);
        } catch (JSONException ignored) {
        }
        return root.toString();
    }

    /**
     * 恢复备份：以备份内容为准覆盖当前源列表（恢复语义，非追加）。
     * v1 单对象备份按一个源恢复；返回恢复后的源数量。
     */
    public int importJson(String json) {
        try {
            JSONObject root = new JSONObject(json);
            JSONArray arr;
            if (root.has("sources")) {
                arr = root.optJSONArray("sources");
            } else {
                // v1（旧 WebDavConfig 导出）单对象
                arr = new JSONArray();
                NetSource s = NetSource.fromJson(root);
                if (s != null && s.isConfigured()) arr.put(s.toJson());
            }
            if (arr == null) return 0;
            List<NetSource> restored = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                NetSource s = NetSource.fromJson(arr.optJSONObject(i));
                if (s == null || !s.isConfigured()) continue;
                if (s.id == null || s.id.isEmpty()) {
                    s.id = "n" + System.currentTimeMillis() + i;
                }
                // 同 id 在备份内重复：保第一个
                boolean dup = false;
                for (NetSource e : restored) {
                    if (e.id.equals(s.id)) { dup = true; break; }
                }
                if (!dup) restored.add(s);
            }
            save(restored);
            String activeId = getActiveId();
            if (activeId == null || get(activeId) == null) {
                prefs.edit().putString(KEY_ACTIVE,
                        restored.isEmpty() ? null : restored.get(0).id).apply();
            }
            return restored.size();
        } catch (JSONException e) {
            Log.e(TAG, "导入失败: " + e.getMessage());
            return 0;
        }
    }

    // ===== 旧配置迁移 =====

    /**
     * 旧 WebDavConfig（单账号）→ 一个 "legacy" 源。
     * 只在首次执行；不删旧 key，可回滚。全局缓存上限沿用旧键。
     */
    private void migrateIfNeeded(Context ctx) {
        if (prefs.getBoolean(KEY_MIGRATED, false)) return;
        prefs.edit().putBoolean(KEY_MIGRATED, true).apply();
        try {
            WebDavConfig old = new WebDavConfig(ctx);
            if (!old.isConfigured()) return;
            NetSource s = new NetSource();
            s.id = "legacy";
            s.name = "我的 WebDAV";
            s.type = NetSource.TYPE_WEBDAV;
            s.serverUrl = old.getServerUrl();
            s.rootPath = old.getMusicPath();
            s.username = old.getUsername();
            s.password = old.getPassword();
            s.enabled = old.isEnabled();
            List<NetSource> all = new ArrayList<>();
            all.add(s);
            save(all);
            prefs.edit().putString(KEY_ACTIVE, s.id).apply();
            Log.i(TAG, "旧 WebDAV 配置已迁移为源 legacy");
        } catch (Exception e) {
            Log.e(TAG, "迁移旧配置失败: " + e.getMessage());
        }
    }
}
