package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONObject;

import com.jingxin.jingxinmusic.model.Playlist;
import com.jingxin.jingxinmusic.model.Song;

import java.io.File;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * 歌单管理器
 * 存储：getExternalFilesDir("playlists")/playlists.json（元信息）+ playlist_<id>.json（曲目）
 * 内置「我的收藏」为虚拟歌单（ID_FAVORITE），数据仍在 favorites.json，增删转发 FavoriteManager
 * 所有写操作使用 tmp + rename 原子写，避免中断写坏 JSON
 */
public class PlaylistManager {

    private static final String TAG = "PlaylistManager";
    private static final String FILE_META = "playlists.json";

    private PlaylistManager() {}

    /** 歌单根目录（外部私有，与收藏同级；外部不可用退回内部） */
    public static File getPlaylistDir(Context ctx) {
        File dir = ctx.getExternalFilesDir("playlists");
        if (dir == null) dir = new File(ctx.getFilesDir(), "playlists");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    // ==================== 元信息 ====================

    /**
     * 加载全部自建歌单元信息（不含内置收藏，UI 置顶渲染收藏）
     * @param ctx 上下文
     * @return 按 updatedAt 倒序的列表
     */
    public static List<Playlist> loadAll(Context ctx) {
        List<Playlist> list = new ArrayList<>();
        File file = new File(getPlaylistDir(ctx), FILE_META);
        if (!file.exists()) return list;
        try {
            JSONArray array = new JSONArray(FileUtil.readFile(file));
            for (int i = 0; i < array.length(); i++) {
                Playlist p = Playlist.fromJson(array.getJSONObject(i));
                if (p != null && p.name != null && !p.name.isEmpty() && p.id > 0) {
                    list.add(p);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "加载歌单元信息失败: " + e.getMessage());
            return new ArrayList<>();
        }
        Collections.sort(list, new Comparator<Playlist>() {
            @Override
            public int compare(Playlist a, Playlist b) {
                return Long.compare(b.updatedAt, a.updatedAt); // 倒序：最近更新在前
            }
        });
        return list;
    }

    /**
     * 新建歌单
     * @return 创建成功的歌单，名称为空或失败返回 null
     */
    public static Playlist create(Context ctx, String name) {
        if (name == null || name.trim().isEmpty()) return null;
        List<Playlist> list = loadAll(ctx);
        long id = System.currentTimeMillis();
        for (Playlist p : list) {
            if (p.id >= id) id = p.id + 1;
        }
        Playlist pl = new Playlist(id, name.trim(), System.currentTimeMillis(), System.currentTimeMillis());
        list.add(pl);
        saveMeta(ctx, list);
        return pl;
    }

    /** 删除歌单（内置收藏不可删，返回 false） */
    public static boolean delete(Context ctx, long id) {
        if (id == Playlist.ID_FAVORITE || id <= 0) return false;
        List<Playlist> list = loadAll(ctx);
        boolean removed = false;
        for (int i = list.size() - 1; i >= 0; i--) {
            if (list.get(i).id == id) {
                list.remove(i);
                removed = true;
            }
        }
        if (removed) {
            saveMeta(ctx, list);
            File f = songFile(ctx, id);
            if (f.exists() && !f.delete()) {
                Log.w(TAG, "歌单曲目文件删除失败: " + f.getName());
            }
        }
        return removed;
    }

    /** 重命名歌单（内置收藏不可改名，返回 false） */
    public static boolean rename(Context ctx, long id, String name) {
        if (id == Playlist.ID_FAVORITE || id <= 0
                || name == null || name.trim().isEmpty()) return false;
        List<Playlist> list = loadAll(ctx);
        for (Playlist p : list) {
            if (p.id == id) {
                p.name = name.trim();
                p.updatedAt = System.currentTimeMillis();
                saveMeta(ctx, list);
                return true;
            }
        }
        return false;
    }

    // ==================== 曲目 ====================

    /** 加载歌单曲目（内置收藏转发 FavoriteManager） */
    public static List<Song> loadSongs(Context ctx, long id) {
        if (id == Playlist.ID_FAVORITE) {
            return FavoriteManager.loadFavorites(FavoriteManager.getFavoriteDir(ctx));
        }
        File file = songFile(ctx, id);
        List<Song> list = new ArrayList<>();
        if (!file.exists()) return list;
        try {
            JSONArray array = new JSONArray(FileUtil.readFile(file));
            for (int i = 0; i < array.length(); i++) {
                Song song = Song.fromJson(array.getJSONObject(i));
                if (song != null && song.title != null && !song.title.isEmpty()) {
                    list.add(song);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "加载歌单曲目失败: " + e.getMessage());
            return new ArrayList<>();
        }
        return list;
    }

    /** 添加歌曲（songKey 去重），已存在返回 false；电台与非电台互斥（电台歌单只收电台，音乐歌单不收电台） */
    public static boolean addSong(Context ctx, long id, Song song) {
        if (song == null) return false;
        if (id == Playlist.ID_FAVORITE) {
            if (FavoriteManager.isFavorite(FavoriteManager.getFavoriteDir(ctx), song)) return false;
            FavoriteManager.addFavorite(FavoriteManager.getFavoriteDir(ctx), song);
            return true;
        }
        List<Song> songs = loadSongs(ctx, id);
        String key = song.songKey();
        for (Song s : songs) {
            if (key.equals(s.songKey())) return false;
        }
        // 电台隔离：已有非电台曲目则拒收电台，已有电台则拒收非电台
        for (Song s : songs) {
            if (s.sourceType == Song.SOURCE_RADIO != (song.sourceType == Song.SOURCE_RADIO)) {
                return false;
            }
        }
        songs.add(song);
        if (saveSongs(ctx, id, songs)) {
            touch(ctx, id);
            // 首曲定型：空歌单加第一首时持久化 isRadio（空电台歌单卡片据此用电台图标）
            if (songs.size() == 1) {
                List<Playlist> metas = loadAll(ctx);
                for (Playlist p : metas) {
                    if (p.id == id) {
                        p.isRadio = song.sourceType == Song.SOURCE_RADIO;
                        break;
                    }
                }
                saveMeta(ctx, metas);
            }
            return true;
        }
        return false;
    }

    /** 移除歌曲（songKey 判等），未找到返回 false */
    public static boolean removeSong(Context ctx, long id, Song song) {
        if (song == null) return false;
        if (id == Playlist.ID_FAVORITE) {
            if (!FavoriteManager.isFavorite(FavoriteManager.getFavoriteDir(ctx), song)) return false;
            FavoriteManager.removeFavorite(FavoriteManager.getFavoriteDir(ctx), song);
            return true;
        }
        List<Song> songs = loadSongs(ctx, id);
        String key = song.songKey();
        boolean removed = false;
        for (int i = songs.size() - 1; i >= 0; i--) {
            if (key.equals(songs.get(i).songKey())) {
                songs.remove(i);
                removed = true;
            }
        }
        if (removed) {
            if (saveSongs(ctx, id, songs)) {
                touch(ctx, id);
                return true;
            }
            return false;
        }
        return false;
    }

    /** 手动排序：把 from 位置曲目移动到 to 位置（内置收藏固定时间倒序，不支持） */
    public static boolean moveSong(Context ctx, long id, int from, int to) {
        if (id == Playlist.ID_FAVORITE) return false;
        List<Song> songs = loadSongs(ctx, id);
        if (from < 0 || from >= songs.size() || to < 0 || to >= songs.size() || from == to) {
            return false;
        }
        Song song = songs.remove(from);
        songs.add(to, song);
        if (saveSongs(ctx, id, songs)) {
            touch(ctx, id);
            return true;
        }
        return false;
    }

    /** 查询歌曲是否已在歌单中 */
    public static boolean containsSong(Context ctx, long id, Song song) {
        if (song == null) return false;
        if (id == Playlist.ID_FAVORITE) {
            return FavoriteManager.isFavorite(FavoriteManager.getFavoriteDir(ctx), song);
        }
        String key = song.songKey();
        for (Song s : loadSongs(ctx, id)) {
            if (key.equals(s.songKey())) return true;
        }
        return false;
    }

    // ==================== 内部实现 ====================

    private static File songFile(Context ctx, long id) {
        return new File(getPlaylistDir(ctx), "playlist_" + id + ".json");
    }

    /** 曲目增删后更新元信息时间戳 */
    private static void touch(Context ctx, long id) {
        List<Playlist> list = loadAll(ctx);
        for (Playlist p : list) {
            if (p.id == id) {
                p.updatedAt = System.currentTimeMillis();
                break;
            }
        }
        saveMeta(ctx, list);
    }

    private static void saveMeta(Context ctx, List<Playlist> list) {
        try {
            JSONArray array = new JSONArray();
            for (Playlist p : list) {
                array.put(p.toJson());
            }
            atomicWrite(new File(getPlaylistDir(ctx), FILE_META), array.toString());
        } catch (Exception e) {
            Log.e(TAG, "保存歌单元信息失败: " + e.getMessage());
        }
    }

    private static boolean saveSongs(Context ctx, long id, List<Song> songs) {
        try {
            JSONArray array = new JSONArray();
            for (Song song : songs) {
                array.put(song.toJson());
            }
            atomicWrite(songFile(ctx, id), array.toString());
            return true;
        } catch (Exception e) {
            Log.e(TAG, "保存歌单曲目失败: " + e.getMessage());
            return false;
        }
    }

    /** 原子写：先写 .tmp 再 rename 覆盖，中断不会写坏原文件 */
    private static void atomicWrite(File file, String content) throws Exception {
        File tmp = new File(file.getParentFile(), file.getName() + ".tmp");
        FileOutputStream fos = new FileOutputStream(tmp);
        try {
            fos.write(content.getBytes("UTF-8"));
            fos.getFD().sync();
        } finally {
            fos.close();
        }
        if (!tmp.renameTo(file)) {
            // rename 失败（跨设备/被占用）退回直接写
            FileUtil.writeFile(file, content);
            tmp.delete();
        }
    }
}
