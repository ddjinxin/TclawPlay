package com.jingxin.jingxinmusic.util;

import android.content.Context;
import android.graphics.Bitmap;
import android.util.Log;

import com.jingxin.jingxinmusic.model.Song;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Radio Browser 电台目录 API
 * 零第三方依赖，纯 HttpURLConnection（HttpUtil）+ org.json 实现
 * 全球社区电台目录，免费无需 key；镜像轮询 + 离线缓存
 */
public class RadioBrowserApi {

    private static final String TAG = "RadioBrowserApi";
    // 全球镜像（DE/NL/FR/US 各一个主镜像，按序轮询）
    private static final String[] MIRRORS = {
            "https://de1.api.radio-browser.info",
            "https://nl1.api.radio-browser.info",
            "https://fr1.api.radio-browser.info",
            "https://at1.api.radio-browser.info"
    };
    /** UA 必须自定义（官方要求区分客户端做统计） */
    private static final String UA = "JingxinMusic/1.0 (Android)";
    private static int mirrorIndex = 0;

    // 常用标签（电台页横滑分类；港澳台/中国内地为一级目录，港澳台只取 countrycode TOP 50）
    public static final String[] TAGS = {
            "热门", "中国内地", "港澳台", "新闻", "古典", "爵士", "摇滚", "电子", "轻音乐", "乡村", "流行"
    };
    public static final String TAG_HOT = "热门";
    public static final String TAG_FAVORITE = "收藏";

    private RadioBrowserApi() {}

    /**
     * 获取热门电台（votes 社区投票排序，质量过滤）
     */
    public static List<Song> fetchHot(int limit) {
        return query("/json/stations/search?limit=" + limit
                + "&hidebroken=true&order=votes&reverse=true");
    }

    /**
     * 按国家获取电台（返回可播直链 url_resolved）
     */
    public static List<Song> fetchByCountry(String country, int limit) {
        return query("/json/stations/bycountry/" + urlEncode(country)
                + "?limit=" + limit + "&hidebroken=true&order=votes&reverse=true");
    }

    /**
     * 一级目录名：港澳台（配额 香港30/台湾15/澳门5，各取票数头部）、中国内地（按省分组）。
     * 社区库按 countrycode=HK/MO/TW 分列收录（bycountry/China 查不到），见 fetchHktwTop。
     * 旧名（中国/香港/港澳/台湾）仅保留用于导航标签迁移与自定义分类重名规避。
     */
    public static final String TAG_HKTW = "港澳台";
    public static final String TAG_CN = "中国内地";
    public static final String TAG_HK = "香港";
    public static final String TAG_TW = "台湾";
    public static final String TAG_CN_LEGACY = "中国";

    /**
     * 按标签获取电台
     * 界面显示中文分类名，库内标签为英文（国际社区库，中文标签几乎无收录）——查询前映射
     */
    public static List<Song> fetchByTag(String tag, int limit) {
        return query("/json/stations/bytag/" + urlEncode(queryTag(tag))
                + "?limit=" + limit + "&hidebroken=true&order=votes&reverse=true");
    }

    /** 界面中文分类名 → 库内英文标签；未映射的原样透传（收藏等本地分类不走这里） */
    private static String queryTag(String display) {
        switch (display) {
            case "新闻":   return "news";
            case "古典":   return "classical";
            case "爵士":   return "jazz";
            case "摇滚":   return "rock";
            case "电子":   return "electronic";
            case "轻音乐": return "chillout";
            case "乡村":   return "country";
            case "流行":   return "pop";
            default:       return display;
        }
    }

    /**
     * 关键词搜索
     */
    public static List<Song> search(String keyword, int limit) {
        return query("/json/stations/search?name=" + urlEncode(keyword)
                + "&limit=" + limit + "&hidebroken=true&order=votes&reverse=true");
    }

    private static String urlEncode(String s) {
        try {
            return java.net.URLEncoder.encode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    // ========== 镜像轮询请求 ==========

    /**
     * 顺序轮询 4 个镜像直到成功；失败切下一个。
     * （最初版本的简单逻辑——熔断版曾引入加载变慢问题，回退保持简单；
     *   坏镜像会各烧一次超时，属可接受：目录层有缓存/种子兜底）
     */
    private static String requestWithFailover(String path) {
        for (int attempt = 0; attempt < MIRRORS.length; attempt++) {
            String base = MIRRORS[mirrorIndex];
            String url = base + path;
            try {
                String json = HttpUtil.getWithHeaders(url, headers());
                if (json != null) {
                    return json;
                }
                Log.w(TAG, "镜像无响应: " + base);
            } catch (Exception e) {
                Log.w(TAG, "镜像请求异常: " + base + " " + e.getMessage());
            }
            // 切下一个镜像
            mirrorIndex = (mirrorIndex + 1) % MIRRORS.length;
        }
        return null;
    }

    private static java.util.Map<String, String> headers() {
        java.util.Map<String, String> h = new java.util.HashMap<>();
        h.put("User-Agent", UA);
        return h;
    }

    /**
     * 执行查询并解析为 Song 列表（sourceType=SOURCE_RADIO）
     */
    private static List<Song> query(String path) {
        String json = requestWithFailover(path);
        if (json == null) {
            Log.e(TAG, "电台目录请求全部镜像失败");
            return null;
        }
        List<Song> list = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String uuid = o.optString("stationuuid", "");
                String name = o.optString("name", "");
                // url_resolved 才是真实可播流（url 可能是网页）
                String stream = o.optString("url_resolved", o.optString("url", ""));
                if (uuid.isEmpty() || name.isEmpty() || stream.isEmpty()) continue;
                String favicon = o.optString("favicon", "");
                String codec = o.optString("codec", "");
                int bitrate = o.optInt("bitrate", 0);
                String codecBr = codecBr(codec, bitrate);
                list.add(Song.fromRadio(uuid, name, stream, favicon, codecBr));
            }
        } catch (Exception e) {
            Log.e(TAG, "电台目录解析失败: " + e.getMessage());
            return null;
        }
        return list;
    }

    /**
     * 组装 "MP3 128k" 备注串；未知 codec/bitrate 时返回空
     */
    public static String codecBr(String codec, int bitrate) {
        if (codec == null || codec.isEmpty() || "UNKNOWN".equalsIgnoreCase(codec)) {
            return bitrate > 0 ? (bitrate + "k") : "";
        }
        String c = codec;
        if (c.startsWith("audio/")) c = c.substring("audio/".length());
        String br = bitrate > 0 ? (" " + bitrate + "k") : "";
        return c + br;
    }

    // ========== 音质分档（①品质徽标：无损/HQ/低质）==========

    public static final int TIER_UNKNOWN = 0, TIER_LOW = 1, TIER_STANDARD = 2,
            TIER_HQ = 3, TIER_LOSSLESS = 4;
    private static final String[] VIDEO_CODEC_HINTS = {
            "H.264", "H264", "AVC", "HEVC", "FLV", "WEBM", "VP9", "AV1", "MP4", "WMA", "3GP"};

    /**
     * 音质分档（口径对标 globalbreezeradio server/station_quality.py）：
     * FLAC/WAV/ALAC→无损 4；AAC/OPUS≥192 或任意≥320→HQ 3；≥128→标准 2；更低→低质 1；
     * 视频/未知编码→0 不标注。bitrate 缺失时不猜（宁缺勿错）。
     */
    public static int qualityTier(String codec, int bitrate) {
        String c = codec == null ? "" : codec.toUpperCase();
        if (c.isEmpty() || "UNKNOWN".equals(c)) return bitrate > 0 ? tierByBitrate(bitrate) : TIER_UNKNOWN;
        if (c.contains("FLAC") || c.contains("WAV") || c.contains("ALAC")) return TIER_LOSSLESS;
        for (String v : VIDEO_CODEC_HINTS) if (c.contains(v)) return TIER_UNKNOWN;
        if (bitrate <= 0) return TIER_UNKNOWN;
        if (bitrate >= 320 || ((c.contains("AAC") || c.contains("OPUS")) && bitrate >= 192)) return TIER_HQ;
        return tierByBitrate(bitrate);
    }

    private static int tierByBitrate(int bitrate) {
        if (bitrate >= 320) return TIER_HQ;
        if (bitrate >= 128) return TIER_STANDARD;
        return bitrate > 0 ? TIER_LOW : TIER_UNKNOWN;
    }

    /**
     * 从卡片备注串解析分档（"MP3 128k"/"AAC 320k"/"48k"/"网络电台"）。
     * 走 album 即席解析的好处：网络/缓存/自定义清单/收藏/歌单全路径零迁移自动覆盖。
     */
    public static int qualityTierFromLabel(String label) {
        if (label == null || label.isEmpty() || "网络电台".equals(label)) return TIER_UNKNOWN;
        String[] parts = label.trim().split("\\s+");
        int bitrate = 0;
        String codec = "";
        String last = parts[parts.length - 1];
        if (last.endsWith("k") && last.length() > 1) {
            try { bitrate = Integer.parseInt(last.substring(0, last.length() - 1)); } catch (Exception ignored) {}
            if (parts.length == 1) return tierByBitrate(bitrate); // "48k" 无 codec
            codec = parts[0];
        } else {
            codec = parts[0]; // "MP3"/"AAC" 无码率
        }
        return qualityTier(codec, bitrate);
    }

    /**
     * 解析缓存的台列表 JSON（stationuuid/name/url_resolved/favicon/codec/bitrate）
     * 供 MainFragment 电台 Tab 读缓存兜底用
     */
    public static List<Song> parseStationJson(String json) {
        List<Song> list = new ArrayList<>();
        if (json == null) return list;
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String uuid = o.optString("stationuuid", "");
                String name = o.optString("name", "");
                String stream = o.optString("url_resolved", o.optString("url", ""));
                if (uuid.isEmpty() || name.isEmpty() || stream.isEmpty()) continue;
                String codec = codecBr(o.optString("codec", ""), o.optInt("bitrate", 0));
                list.add(Song.fromRadio(uuid, name, stream, o.optString("favicon", ""), codec));
            }
        } catch (Exception ignored) {}
        return list;
    }

    // ========== 中国内地区：投票前 100 台按地区（省/其他）分组；港澳台独立一级目录 ==========

    /** 地区目录 tag 前缀：目录卡 path = "radio://tag/中国内地/<地区>" */
    public static final String CN_PREFIX = "中国内地/";
    /** 旧前缀（仅用于历史导航标签迁移） */
    public static final String CN_PREFIX_LEGACY = "中国/";
    /** 中国区拉取上限（投票数降序前 100） */
    private static final int CN_TOP_LIMIT = 100;
    private static final String CN_CACHE_KEY = "cn_top100";
    private static final long CN_CACHE_TTL = 24 * 60 * 60 * 1000L;

    /** 无法识别 state 的台归入“其他” */
    public static final String REGION_OTHER = "其他";
    public static final String REGION_HKMO = "港澳";
    public static final String REGION_TW = "台湾";

    /** 进程内分组缓存（executor 写、主线程读，方法级同步） */
    private static volatile LinkedHashMap<String, List<Song>> cnRegionsMem = null;

    /**
     * 地区别名表（全部转小写精确匹配优先，再做包含匹配）：
     * 社区数据 state 混用威妥玛拼音（Kwangtung/Honan）、现代拼音（Guangdong）、中文（安徽/上海）
     * 与城市名（Dalian/安丘市），统一收敛到标准地区名。
     * 中国香港/中国澳门归“港澳”、中国台湾归“台湾”——仅用于从中国内地区目录中识别并剔除，
     * 港澳台已独立为一级目录（countrycode=HK/MO/TW，见 fetchHktwTop）。
     */
    private static final Map<String, String> REGION_ALIAS = new HashMap<>();
    static {
        // —— 省级（威妥玛 / 现代拼音 / 中文）——
        putAlias("广东", "Kwangtung", "Kuangtung", "Guangdong", "广东", "Canton");
        putAlias("广西", "Kwangsi", "Guangxi", "广西");
        putAlias("江苏", "Kiangsu", "Jiangsu", "江苏");
        putAlias("浙江", "Chekiang", "Zhejiang", "浙江");
        putAlias("安徽", "Anhwei", "Anhui", "安徽");
        putAlias("福建", "Fukien", "Fujian", "福建");
        putAlias("江西", "Kiangsi", "Jiangxi", "江西");
        putAlias("四川", "Szechuan", "Sichuan", "四川");
        putAlias("云南", "Yunnan", "云南");
        putAlias("贵州", "Kweichow", "Guizhou", "贵州");
        putAlias("陕西", "Shensi", "Shaanxi", "陕西");
        putAlias("山西", "Shansi", "Shanxi", "山西");
        putAlias("甘肃", "Kansu", "Gansu", "甘肃");
        putAlias("青海", "Chinghai", "Qinghai", "青海");
        putAlias("宁夏", "Ningsia", "Ningxia", "宁夏");
        putAlias("新疆", "Sinkiang", "Xinjiang", "新疆");
        putAlias("西藏", "Tibet", "Xizang", "西藏");
        putAlias("内蒙古", "Inner Mongolia", "InnerMongolia", "Nei Mongol", "内蒙古");
        putAlias("黑龙江", "Heilungkiang", "Heilongjiang", "Amur River", "黑龙江");
        putAlias("吉林", "Kirin", "Jilin", "吉林");
        putAlias("辽宁", "Liaoning", "辽宁");
        putAlias("河北", "Hopei", "Hebei", "河北");
        putAlias("山东", "Shantung", "Shandong", "山东");
        putAlias("河南", "Honan", "Henan", "河南");
        putAlias("湖北", "Hupei", "Hubei", "湖北");
        putAlias("湖南", "Hunan", "湖南");
        putAlias("海南", "Hainan", "海南");
        putAlias("北京", "Peking", "Beijing", "北京");
        putAlias("上海", "Shanghai", "上海");
        putAlias("天津", "Tientsin", "Tianjin", "天津");
        putAlias("重庆", "Chungking", "Chongking", "Chongqing", "重庆");
        // —— 中国香港/中国澳门 → 港澳 ——
        putAlias(REGION_HKMO, "Hong Kong", "HongKong", "香港", "Macau", "Macao", "澳門", "澳门");
        // —— 中国台湾 → 台湾 ——
        putAlias(REGION_TW, "Taiwan", "台湾", "臺灣", "Taipei", "台北", "Taichung", "台中",
                "Kaohsiung", "高雄", "Tainan", "台南", "Pingtung", "屏東", "屏东", "Hsinchu", "新竹");
        // —— 城市名 → 所属省 ——
        putAlias("辽宁", "Dalian", "大连", "Shenyang", "沈阳");
        putAlias("山东", "Qingdao", "青岛", "Jinan", "济南", "安丘市", "安丘");
        putAlias("广东", "Shenzhen", "深圳", "Guangzhou", "广州");
        putAlias("福建", "Xiamen", "厦门", "Fuzhou", "福州");
        putAlias("浙江", "Hangzhou", "杭州", "Ningbo", "宁波");
        putAlias("江苏", "Nanjing", "南京", "Suzhou", "苏州");
        putAlias("四川", "Chengdu", "成都");
        putAlias("湖北", "Wuhan", "武汉");
        putAlias("陕西", "Xi'an", "Xian", "西安");
        putAlias("黑龙江", "Harbin", "哈尔滨");
        putAlias("云南", "Kunming", "昆明");
        putAlias("湖南", "Changsha", "长沙");
        putAlias("河南", "Zhengzhou", "郑州");
        putAlias("安徽", "Hefei", "合肥");
        putAlias("江西", "Nanchang", "南昌");
        putAlias("广西", "Nanning", "南宁");
        putAlias("贵州", "Guiyang", "贵阳");
        putAlias("甘肃", "Lanzhou", "兰州");
        putAlias("新疆", "Urumqi", "乌鲁木齐");
        putAlias("西藏", "Lhasa", "拉萨");
        putAlias("内蒙古", "Hohhot", "呼和浩特");
        putAlias("山西", "Taiyuan", "太原");
        putAlias("河北", "Shijiazhuang", "石家庄");
        putAlias("吉林", "Changchun", "长春");
        putAlias("青海", "Xining", "西宁");
        putAlias("宁夏", "Yinchuan", "银川");
    }

    /** 别名按长度降序的关键字列表（包含匹配用，防短词误命中） */
    private static final List<String> REGION_KEYS;

    static {
        List<String> keys = new ArrayList<>(REGION_ALIAS.keySet());
        Collections.sort(keys, (a, b) -> b.length() - a.length());
        REGION_KEYS = keys;
    }

    private static void putAlias(String region, String... aliases) {
        for (String a : aliases) if (a != null && !a.isEmpty()) REGION_ALIAS.put(a.toLowerCase(), region);
    }

    /** state → 标准地区名；空/无法识别 → “其他” */
    public static String regionOf(String state) {
        if (state == null) return REGION_OTHER;
        String s = state.trim().toLowerCase();
        if (s.isEmpty()) return REGION_OTHER;
        String exact = REGION_ALIAS.get(s);
        if (exact != null) return exact;
        for (String k : REGION_KEYS) {
            if (s.contains(k)) return REGION_ALIAS.get(k);
        }
        return REGION_OTHER;
    }

    /**
     * 台名兜底推断（state 缺失时用）：台名含省市名称则归类。
     * 只做包含匹配，命中即止；国家级台（CNR/CRI/中国之声等）仍归“其他”。
     */
    public static String regionOfName(String name) {
        if (name == null || name.isEmpty()) return REGION_OTHER;
        String s = name.toLowerCase();
        for (String k : REGION_KEYS) {
            if (k.length() < 2) continue;
            if (s.contains(k)) return REGION_ALIAS.get(k);
        }
        return REGION_OTHER;
    }

    /**
     * 中国内地投票前 100 台按地区分组（内存 → 24h 磁盘缓存 → 网络 → 过期缓存）；
     * 港澳台为独立一级目录，不在此处出现。全空返回空表（调用方兜底旧逻辑）。
     */
    public static LinkedHashMap<String, List<Song>> fetchChinaRegions(Context ctx) {
        LinkedHashMap<String, List<Song>> mem = cnRegionsMem;
        if (mem != null && !mem.isEmpty()) return mem;
        synchronized (RadioBrowserApi.class) {
            if (cnRegionsMem != null && !cnRegionsMem.isEmpty()) return cnRegionsMem;
            String cached = readCache(ctx, CN_CACHE_KEY, CN_CACHE_TTL);
            if (cached != null) {
                LinkedHashMap<String, List<Song>> g = groupChinaByRegion(cached);
                if (!g.isEmpty()) { cnRegionsMem = g; return g; }
            }
            String json = requestWithFailover("/json/stations/bycountry/China?limit=" + CN_TOP_LIMIT
                    + "&hidebroken=true&order=votes&reverse=true");
            if (json != null) {
                saveCache(ctx, CN_CACHE_KEY, json);
                LinkedHashMap<String, List<Song>> g = groupChinaByRegion(json);
                if (!g.isEmpty()) { cnRegionsMem = g; return g; }
            }
            // 兜底：过期缓存也接受（离线可用）
            String stale = readCache(ctx, CN_CACHE_KEY, Long.MAX_VALUE);
            if (stale != null) {
                LinkedHashMap<String, List<Song>> g = groupChinaByRegion(stale);
                if (!g.isEmpty()) { cnRegionsMem = g; return g; }
            }
            return new LinkedHashMap<>();
        }
    }

    /** 取某地区的台列表（内部走 fetchChinaRegions 的缓存链；地区不存在返回空表） */
    public static List<Song> chinaRegionSongs(Context ctx, String region) {
        LinkedHashMap<String, List<Song>> g = fetchChinaRegions(ctx);
        List<Song> list = g.get(region);
        return list != null ? list : new ArrayList<>();
    }

    /** 地区分组：解析 JSON，按 regionOf(state) 归组，组内保持 votes 序（组排序见 sortRegionGroups） */
    private static LinkedHashMap<String, List<Song>> groupChinaByRegion(String json) {
        if (json == null) return new LinkedHashMap<>();
        Map<String, List<Song>> map = new HashMap<>();
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String uuid = o.optString("stationuuid", "");
                String name = o.optString("name", "");
                String stream = o.optString("url_resolved", o.optString("url", ""));
                if (uuid.isEmpty() || name.isEmpty() || stream.isEmpty()) continue;
                String region = regionOf(o.optString("state", ""));
                // state 缺失/无法识别时用台名兜底（“江苏新闻广播”→江苏）
                if (REGION_OTHER.equals(region)) region = regionOfName(name);
                Song s = Song.fromRadio(uuid, name, stream, o.optString("favicon", ""),
                        codecBr(o.optString("codec", ""), o.optInt("bitrate", 0)));
                List<Song> l = map.get(region);
                if (l == null) { l = new ArrayList<>(); map.put(region, l); }
                l.add(s);
            }
        } catch (Exception e) {
            Log.w(TAG, "中国区解析失败: " + e.getMessage());
        }
        // 港澳/台湾已独立为一级目录，不再出现在中国区地区目录中
        map.remove(REGION_HKMO);
        map.remove(REGION_TW);
        return sortRegionGroups(map);
    }

    /** 组按台数降序，“其他”固定排在最后 */
    private static LinkedHashMap<String, List<Song>> sortRegionGroups(Map<String, List<Song>> map) {
        LinkedHashMap<String, List<Song>> grouped = new LinkedHashMap<>();
        List<Map.Entry<String, List<Song>>> entries = new ArrayList<>(map.entrySet());
        Collections.sort(entries, new Comparator<Map.Entry<String, List<Song>>>() {
            @Override public int compare(Map.Entry<String, List<Song>> a, Map.Entry<String, List<Song>> b) {
                boolean ao = REGION_OTHER.equals(a.getKey()), bo = REGION_OTHER.equals(b.getKey());
                if (ao != bo) return ao ? 1 : -1;
                return Integer.compare(b.getValue().size(), a.getValue().size());
            }
        });
        for (Map.Entry<String, List<Song>> e : entries) grouped.put(e.getKey(), e.getValue());
        return grouped;
    }

    // ========== 一级“港澳台”目录：按地区配额取各region票数头部台 ==========

    /** 港澳台配额：香港 30 / 台湾 15 / 澳门 5 */
    private static final int QUOTA_HK = 30, QUOTA_TW = 15, QUOTA_MO = 5;

    /** 一级“港澳台”目录：香港 30 + 台湾 15 + 澳门 5，各自按票数排名取头部 */
    public static List<Song> fetchHktwTop(Context ctx) {
        List<Song> out = new ArrayList<>();
        appendQuota(out, fetchCountryCodeStations(ctx, "HK", QUOTA_HK), QUOTA_HK);
        appendQuota(out, fetchCountryCodeStations(ctx, "TW", QUOTA_TW), QUOTA_TW);
        appendQuota(out, fetchCountryCodeStations(ctx, "MO", QUOTA_MO), QUOTA_MO);
        return out;
    }

    /** 按配额追加（查询已票数降序），uuid 去重防御 */
    private static void appendQuota(List<Song> out, List<Song> list, int quota) {
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        int added = 0;
        for (Song s : list) {
            if (added >= quota) break;
            if (seen.add(s.filePath)) { out.add(s); added++; }
        }
    }

    /**
     * countrycode 精查台列表（票数降序）；网络成功落盘缓存，镜像全挂读旧缓存兜底。
     */
    private static List<Song> fetchCountryCodeStations(Context ctx, String cc, int limit) {
        String cacheKey = cc.toLowerCase();
        String json = requestWithFailover("/json/stations/bycountrycodeexact/" + cc
                + "?limit=" + limit + "&hidebroken=true&order=votes&reverse=true");
        if (json != null) saveCache(ctx, cacheKey, json);
        else json = readCache(ctx, cacheKey, Long.MAX_VALUE);
        return parseStationJson(json);
    }

    // ========== favicon 落盘缓存（台卡/播放页显示时按需读写，跨进程持久） ==========

    /** 缓存目录：filesDir/radio_favicons/<md5(url)>.img */
    private static File faviconDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "radio_favicons");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String faviconCacheName(String url) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(url.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString() + ".img";
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode()) + ".img";
        }
    }

    /**
     * 读落盘缓存的 favicon（不打网络）
     * @return Bitmap 或 null（无缓存/解码失败）
     */
    public static Bitmap loadFavicon(Context ctx, String faviconUrl) {
        if (faviconUrl == null || faviconUrl.isEmpty()) return null;
        try {
            File f = new File(faviconDir(ctx), faviconCacheName(faviconUrl));
            if (!f.exists() || f.length() == 0) return null;
            return android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath());
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 写单个 favicon 落盘（下载成功后调用；上限 512KB 防异常大图）
     */
    public static void saveFavicon(Context ctx, String faviconUrl, byte[] data) {
        if (faviconUrl == null || data == null || data.length == 0 || data.length > 512 * 1024) return;
        try {
            File f = new File(faviconDir(ctx), faviconCacheName(faviconUrl));
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(data);
            }
        } catch (Exception ignored) {}
    }

    // ========== 种子清单（断网/首启兜底） ==========

    /**
     * 读取打包的中国公开台种子清单（assets/radio_china.json）
     * 目录失败时兜底，也是"中国内地"分类的种子数据
     */
    public static List<Song> loadSeed(Context ctx) {
        try {
            String json = FileUtil.readAsset(ctx, "radio_china.json");
            if (json == null) return null;
            JSONArray arr = new JSONArray(json);
            List<Song> list = new ArrayList<>();
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                list.add(Song.fromRadio(
                        o.optString("uuid"),
                        o.optString("name"),
                        o.optString("stream"),
                        o.optString("favicon", ""),
                        o.optString("codec", "")));
            }
            return list;
        } catch (Exception e) {
            Log.e(TAG, "读取电台种子清单失败: " + e.getMessage());
            return null;
        }
    }

    // ========== 自定义电台清单（公共 Download/jingxin_radio.json，用户可自行编辑） ==========

    /** 清单文件名：放在 Download/jingxinmusic/radio/ 目录（旧位置 Download/ 根下兼容） */
    public static final String CUSTOM_FILE_NAME = "jingxin_radio.json";
    /** 台标目录：Download/jingxinmusic/radio/（清单与"电台名.png"台标同目录） */
    public static final String CUSTOM_DIR = "jingxinmusic/radio";
    /** 自定义清单在电台页根层的唯一入口目录名（与内置分类同级；内部再分文档分类） */
    public static final String CUSTOM_ROOT = "个人";
    /** 分类字段缺省归类 */
    private static final String CUSTOM_DEFAULT_CATEGORY = "未分类";
    /** 台标支持的图片扩展名 */
    private static final String[] LOGO_EXTS = { ".png", ".jpg", ".jpeg", ".webp" };

    /** 解析结果缓存：文件身份戳（mtime+length）变了才重新解析 */
    private static volatile long customStamp = -1;
    private static volatile java.util.LinkedHashMap<String, List<Song>> customMap =
            new java.util.LinkedHashMap<>();

    /** 台标文件映射缓存：目录内容变了才重扫（key=电台名小写，value=图片文件） */
    private static volatile long logoStamp = -1;
    private static volatile java.util.HashMap<String, File> logoMap = new java.util.HashMap<>();

    /** 台标/清单目录：Download/jingxinmusic/radio（不存在返回 null） */
    private static File radioDataDir() {
        try {
            File dir = new File(android.os.Environment
                    .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                    CUSTOM_DIR);
            return dir.isDirectory() ? dir : null;
        } catch (Exception e) {
            return null;
        }
    }

    private static File customFile() {
        try {
            // 新位置：Download/jingxinmusic/radio/jingxin_radio.json
            File dir = radioDataDir();
            if (dir != null) {
                File f = new File(dir, CUSTOM_FILE_NAME);
                if (f.exists() && f.length() > 0) return f;
            }
            // 旧位置兼容：Download/jingxin_radio.json
            File old = new File(android.os.Environment
                    .getExternalStoragePublicDirectory(android.os.Environment.DIRECTORY_DOWNLOADS),
                    CUSTOM_FILE_NAME);
            return (old.exists() && old.length() > 0) ? old : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 解析（带缓存）自定义清单：分类 → 电台列表
     * 格式：[{"name":..,"category":..,"stream":..,"codec":..(选),"favicon":..(选)}]
     * 与内置分类重名的自定义分类跳过；uuid=md5(流地址)，收藏跨文件改动稳定
     */
    private static java.util.LinkedHashMap<String, List<Song>> parseCustom(Context ctx) {
        File f = customFile();
        if (f == null) {
            customStamp = -1;
            customMap = new java.util.LinkedHashMap<>();
            return customMap;
        }
        long stamp = (f.lastModified() << 8) ^ f.length();
        if (stamp == customStamp) return customMap;
        java.util.LinkedHashMap<String, List<Song>> map = new java.util.LinkedHashMap<>();
        try {
            String json = FileUtil.readFile(f);
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.getJSONObject(i);
                String name = o.optString("name", "");
                String stream = o.optString("stream", "");
                if (name.isEmpty() || stream.isEmpty()) continue;
                String category = o.optString("category", "");
                if (category.isEmpty()) category = CUSTOM_DEFAULT_CATEGORY;
                // 与内置分类重名：跳过（fetch 分支按名字路由，避免歧义）
                if (isBuiltInTag(category)) continue;
                Song s = Song.fromRadio("custom_" + md5Hex(stream), name, stream,
                        o.optString("favicon", ""), o.optString("codec", ""));
                List<Song> list = map.get(category);
                if (list == null) { list = new ArrayList<>(); map.put(category, list); }
                list.add(s);
            }
            customStamp = stamp;
            customMap = map;
        } catch (Exception e) {
            Log.w(TAG, "自定义电台清单解析失败: " + e.getMessage());
            // 解析失败沿用上次结果（或空），不抛错——静默降级
        }
        return customMap;
    }

    private static boolean isBuiltInTag(String tag) {
        for (String t : TAGS) if (t.equals(tag)) return true;
        // 旧名保留禁用（避免与一级目录/地区歧义）：中国、香港、港澳、台湾
        return TAG_FAVORITE.equals(tag) || TAG_HK.equals(tag) || TAG_TW.equals(tag)
                || REGION_HKMO.equals(tag) || TAG_CN_LEGACY.equals(tag);
    }

    /** 自定义清单中的分类名（按文档出现顺序）；无文档/无有效条目返回空列表 */
    public static List<String> customCategories(Context ctx) {
        java.util.LinkedHashMap<String, List<Song>> map = parseCustom(ctx);
        return new ArrayList<>(map.keySet());
    }

    /** 自定义清单是否有可显示内容（决定根层"个人"目录卡是否出现） */
    public static boolean hasCustomData(Context ctx) {
        return !parseCustom(ctx).isEmpty();
    }

    /** 该分类是否来自自定义清单（fetch 路由判断） */
    public static boolean isCustomCategory(Context ctx, String tag) {
        if (tag == null) return false;
        return parseCustom(ctx).containsKey(tag);
    }

    /** 自定义分类下的电台列表（无则空列表，不返回 null） */
    public static List<Song> loadCustomStations(Context ctx, String category) {
        List<Song> list = parseCustom(ctx).get(category);
        return list != null ? new ArrayList<>(list) : new ArrayList<>();
    }

    private static String md5Hex(String s) {
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("MD5");
            byte[] d = md.digest(s.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : d) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(s.hashCode());
        }
    }

    // ========== 本地台标（Download/jingxinmusic/radio/电台名.png，用户可自行放置） ==========

    /**
     * 扫描台标目录建映射：电台名(小写trim) → 图片文件
     * 目录内容变化（文件名+大小集合）自动重扫；不支持大小写差异匹配
     */
    private static java.util.HashMap<String, File> parseLogoMap() {
        java.util.HashMap<String, File> map = new java.util.HashMap<>();
        File dir = radioDataDir();
        if (dir == null) {
            logoStamp = -1;
            logoMap = map;
            return map;
        }
        File[] files = dir.listFiles();
        if (files == null) return logoMap;
        long stamp = 7;
        for (File f : files) {
            String n = f.getName().toLowerCase();
            if (!isLogoName(n)) continue;
            stamp = stamp * 31 + n.hashCode() * 37L + f.length();
        }
        if (stamp == logoStamp) return logoMap;
        for (File f : files) {
            String n = f.getName().toLowerCase();
            if (!isLogoName(n)) continue;
            map.put(logoKey(n), f);
        }
        logoStamp = stamp;
        logoMap = map;
        return map;
    }

    private static boolean isLogoName(String lowerName) {
        for (String e : LOGO_EXTS) {
            if (lowerName.endsWith(e)) return true;
        }
        return false;
    }

    /** 文件名去扩展名 → 匹配键（trim + 小写） */
    private static String logoKey(String fileName) {
        int dot = fileName.lastIndexOf('.');
        String base = dot > 0 ? fileName.substring(0, dot) : fileName;
        return base.trim().toLowerCase();
    }

    /**
     * 读本地台标（Download/jingxinmusic/radio/电台名.png/.jpg/.jpeg/.webp），不读网络
     * @return 降采样 Bitmap（目标 ≤512px，防超大图占内存）或 null（无文件/解码失败）
     */
    public static Bitmap loadLocalLogo(String stationName) {
        if (stationName == null || stationName.isEmpty()) return null;
        try {
            File f = parseLogoMap().get(stationName.trim().toLowerCase());
            if (f == null || !f.exists()) return null;
            android.graphics.BitmapFactory.Options o = new android.graphics.BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            int sample = 1;
            while (o.outWidth / (sample * 2) >= 512 && o.outHeight / (sample * 2) >= 512) sample *= 2;
            android.graphics.BitmapFactory.Options o2 = new android.graphics.BitmapFactory.Options();
            o2.inSampleSize = sample;
            return android.graphics.BitmapFactory.decodeFile(f.getAbsolutePath(), o2);
        } catch (Exception e) {
            return null;
        }
    }

    // ========== 二级分类台列表进程内缓存（播放页返回/切 Tab 重进秒开） ==========

    /** 分类台列表缓存项（带写入时间做 TTL 判断） */
    private static final class TagStations {
        final List<Song> list; final long ts;
        TagStations(List<Song> list) { this.list = list; this.ts = System.currentTimeMillis(); }
    }

    /** tag → 台列表；仅网络来源分类（热门/标签/港澳台），收藏/个人清单不入缓存 */
    private static final java.util.concurrent.ConcurrentHashMap<String, TagStations> tagMem =
            new java.util.concurrent.ConcurrentHashMap<>();
    /** 缓存有效期：返回/重进秒开，超时后重新拉取刷新票数序 */
    private static final long TAG_MEM_TTL = 30 * 60 * 1000L;

    /** 取分类台列表缓存；无缓存或已过期返回 null */
    public static List<Song> memStations(String tag) {
        TagStations e = tag == null ? null : tagMem.get(tag);
        if (e == null) return null;
        if (System.currentTimeMillis() - e.ts > TAG_MEM_TTL) { tagMem.remove(tag); return null; }
        return e.list;
    }

    /** 存分类台列表缓存（网络成功返回后调用；收藏/自定义分类不入缓存） */
    public static void putMemStations(Context ctx, String tag, List<Song> list) {
        if (tag == null || list == null || list.isEmpty()) return;
        if (TAG_FAVORITE.equals(tag) || isCustomCategory(ctx, tag)) return;
        tagMem.put(tag, new TagStations(list));
    }

    // ========== 目录结果缓存（离线浏览） ==========

    private static File cacheDir(Context ctx) {
        File dir = new File(ctx.getFilesDir(), "radio_cache");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    private static String cacheFile(Context ctx, String key) {
        return new File(cacheDir(ctx), key + ".json").getAbsolutePath();
    }

    /**
     * 写入带时间戳的目录缓存（首次拉取后落盘，断网时读缓存）
     */
    public static void saveCache(Context ctx, String key, String json) {
        try {
            File f = new File(cacheFile(ctx, key));
            try (FileOutputStream fos = new FileOutputStream(f)) {
                String payload = System.currentTimeMillis() + "\n" + json;
                fos.write(payload.getBytes(StandardCharsets.UTF_8));
            }
        } catch (IOException e) {
            Log.w(TAG, "保存电台缓存失败: " + e.getMessage());
        }
    }

    /**
     * 读取目录缓存；超过 TTL 或不存在返回 null
     */
    public static String readCache(Context ctx, String key, long ttlMs) {
        File f = new File(cacheFile(ctx, key));
        if (!f.exists()) return null;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(f), StandardCharsets.UTF_8))) {
            String firstLine = br.readLine();
            if (firstLine == null) return null;
            long ts = Long.parseLong(firstLine.trim());
            if (System.currentTimeMillis() - ts > ttlMs) return null;
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = br.readLine()) != null) sb.append(line).append('\n');
            return sb.toString();
        } catch (Exception e) {
            return null;
        }
    }
}