package com.jingxin.jingxinmusic.fragment;

import android.Manifest;
import android.app.Activity;
import android.content.BroadcastReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.PorterDuff;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.IBinder;
import android.provider.MediaStore;
import android.text.Editable;
import android.text.TextWatcher;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageView;
import com.jingxin.jingxinmusic.view.DynamicBgView;
import android.widget.TextView;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.core.content.ContextCompat;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.adapter.BrowseAdapter;
import com.jingxin.jingxinmusic.adapter.SongAdapter;
import com.jingxin.jingxinmusic.cloud.AliyunProvider;
import com.jingxin.jingxinmusic.cloud.BaiduProvider;
import com.jingxin.jingxinmusic.cloud.Cloud189Provider;
import com.jingxin.jingxinmusic.cloud.CloudItem;
import com.jingxin.jingxinmusic.cloud.CloudProvider;
import com.jingxin.jingxinmusic.cloud.CloudProviders;
import com.jingxin.jingxinmusic.cloud.CloudRefs;
import com.jingxin.jingxinmusic.model.BrowseItem;
import com.jingxin.jingxinmusic.model.Song;
import com.jingxin.jingxinmusic.service.MusicPlayerService;
import com.jingxin.jingxinmusic.service.MusicPlayerService.MusicPlayerBinder;
import com.jingxin.jingxinmusic.ui.CloudAuthPrompt;
import com.jingxin.jingxinmusic.util.BitmapUtil;
import com.jingxin.jingxinmusic.util.BiliApi;
import com.jingxin.jingxinmusic.util.BiliConfig;
import com.jingxin.jingxinmusic.util.AliyunApi;
import com.jingxin.jingxinmusic.util.Cloud189Api;
import com.jingxin.jingxinmusic.util.CompatUtil;
import com.jingxin.jingxinmusic.util.FavoriteManager;
import com.jingxin.jingxinmusic.util.LocalDirectoryScanner;
import com.jingxin.jingxinmusic.util.MusicScanner;
import com.jingxin.jingxinmusic.util.NetSourceStore;
import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.RadioBrowserApi;
import com.jingxin.jingxinmusic.util.RadioFavoriteManager;
import com.jingxin.jingxinmusic.util.RadioMetricsStore;
import com.jingxin.jingxinmusic.util.RadioStreamProber;
import com.jingxin.jingxinmusic.util.ThemeColors;
import com.jingxin.jingxinmusic.util.UpdateHelper;
import com.jingxin.jingxinmusic.util.WebDavScanner;

import java.io.File;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.Stack;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 歌曲列表页面 Fragment
 * 三种模式：本地、云端、收藏
 */
public class MainFragment extends BaseFloatFragment {

    private static final String TAG = "MainFragment";

    private View mRootView;

    // 收藏列表适配器
    private SongAdapter songAdapter;
    private TextView tvSongCount;
    private TextView tvLoading;
    private TextView tvCopyright;
    private ImageView ivAppIcon;
    private EditText etSearch;
    private ImageView btnClose;
    private ImageView btnHelp;
    private View rootLayout;
    private DynamicBgView dynamicBgView;
    private View tabBar;
    private View titleBar;
    private int systemTopInset = 0;
    private View tabIndicator;
    private View tabBottomLine;
    private View indicatorLocal;
    private View indicatorCloud;
    private View indicatorBili;
    private View indicatorFavorite;
    private View titleAccentLine;
    private View miniShimmerLine;
    private View miniPlayerWrap;
    private RecyclerView rvList;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();

    // Tab views（LinearLayout 容器）
    private View tabLocal;
    private View tabCloud;
    private View tabBili;
    private View tabRadio;
    private View tabFavorite;
    // Tab 子文字（小标题 + 大标题）
    private TextView tabLocalTop, tabLocalTitle;
    private TextView tabCloudTop, tabCloudTitle;
    private TextView tabBiliTop, tabBiliTitle;
    private TextView tabRadioTop, tabRadioTitle;
    private TextView tabFavoriteTop, tabFavoriteTitle;

    // Browse area
    private View browseArea;
    private View favoriteArea;
    private View pathBar;
    private ImageView btnNavigateBack;
    private TextView tvBrowsePath;
    private ImageView btnWebDavSettings;
    private ImageView btnBiliSettings;
    private View searchBarContainer;
    private RecyclerView rvBrowse;
    private View webdavSetupArea;
    private View browseLoading;
    private TextView btnGoWebDavSettings;
    private TextView tvSetupMsg;

    // Browse adapter
    private BrowseAdapter browseAdapter;

    /** browseAdapter 当前已加载内容的 B站URL（null 表示非B站内容）；用于从播放页返回时复用，避免网格封面闪烁 */
    private String lastLoadedBiliUrl = null;

    // Local browse state
    private List<Song> allSongs = new ArrayList<>();
    private Stack<String> localNavStack = new Stack<>();
    private String localCurrentDir = null;

    // Cloud browse state
    private Stack<String> cloudNavStack = new Stack<>();
    private Stack<String> biliNavStack = new Stack<>();
    private String biliCurrentUrl = null;
    private String cloudCurrentUrl = null;

    // Current tab: 0=local, 1=cloud, 2=bili, 3=playlist(含收藏), 4=radio
    private int currentTab = 0;

    // 歌单Tab层级状态：PLAYLIST_LAYER_LIST=列表层；否则为已打开歌单 id（Playlist.ID_FAVORITE 或自建id）
    private static final long PLAYLIST_LAYER_LIST = -2L;
    private long currentPlaylistId = PLAYLIST_LAYER_LIST;
    private String currentPlaylistName = null;
    private List<com.jingxin.jingxinmusic.model.Playlist> playlistCache = null;

    // 歌单栏（详情层：返回 + 歌单名）
    private View playlistBar;
    private View btnPlaylistBack;
    private TextView tvPlaylistTitle;

    private boolean returningFromPlayer = false;
    /** onCreateView 已执行过（popBackStack 返回时实例保留，应恢复离开时的 tab 而非读 last_played） */
    private boolean viewCreatedOnce = false;

    // 主题
    private boolean isNightMode = true;
    private SharedPreferences themePrefs;

    private File favDir;

    private boolean hasAutoResumed = false;

    /** 标记已自动恢复过，防止悬浮返回时 new MainFragment 又自动跳到播放页 */
    public void setAutoResumed(boolean value) {
        hasAutoResumed = value;
    }

    private ActivityResultLauncher<String> permissionLauncher;
    private ActivityResultLauncher<String[]> multiPermissionLauncher;
    private ActivityResultLauncher<Intent> manageStorageLauncher;
    private boolean pendingScanAfterStoragePermission = false;

    private String currentPermissionRequest;

    private android.database.ContentObserver mediaStoreObserver;
    private volatile boolean isScanning = false;
    private volatile boolean isManualScanning = false;
    private final Object scanLock = new Object();
    private static final int SELF_SCAN_IGNORE_MS = 3000;
    private final Handler scanDebounceHandler = new Handler();
    private static final int SCAN_DEBOUNCE_MS = 500;

    // 存储广播
    private BroadcastReceiver storageReceiver;
    private boolean firstMountReceived = false;

    // onResume 存储卷快照
    private Set<String> lastStorageSnapshot = null;
    // onResume 缓存新鲜度检查
    private long lastShownCacheTime = 0;

    // Mini 播放条
    private View miniPlayer;
    private TextView miniSongTitle;
    private TextView miniSongArtist;
    private ImageView miniPlayPause;
    private ImageView miniCover;
    private com.jingxin.jingxinmusic.util.CoverRotationHelper coverRotationHelper = new com.jingxin.jingxinmusic.util.CoverRotationHelper();

    // 播放服务绑定
    private MusicPlayerBinder playerBinder;
    private boolean bound = false;

    // 动态主色背景：是否已启用（仅春意盎然风格）
    private boolean dynamicBgEnabled = false;

    // 监听播放状态变化的广播接收器
    private BroadcastReceiver playStateReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            String action = intent.getAction();
            if (MusicPlayerService.ACTION_SONG_CHANGED.equals(action)) {
                String title = intent.getStringExtra(MusicPlayerService.EXTRA_SONG_TITLE);
                String artist = intent.getStringExtra(MusicPlayerService.EXTRA_SONG_ARTIST);
                miniSongTitle.setText(title);
                miniSongArtist.setText(Song.displayArtist(artist));
                miniPlayerWrap.setVisibility(View.VISIBLE);
                if (shimmerAnimator != null && !shimmerAnimator.isRunning()) shimmerAnimator.start();
                // 电台：favicon 直载 mini 封面 + 主色取色（不走歌名搜图链路）
                // 优先用广播自带的歌曲字段（含 sourceType/coverUrl），binder 未就绪时也能认出电台
                Song changedSong = Song.fromIntent(intent);
                if ((changedSong == null || changedSong.title == null)
                        && bound && playerBinder != null) {
                    changedSong = playerBinder.getCurrentSong();
                }
                if (changedSong != null && changedSong.sourceType == Song.SOURCE_RADIO) {
                    loadMiniCoverAndColor(changedSong, dynamicBgEnabled);
                } else {
                    loadMiniCover(title, artist);
                    startCoverRotation();
                    // 春意盎然风格：提取封面主色更新首页背景
                    if (dynamicBgEnabled) {
                        extractAndApplyMagicBgColor(title, artist);
                    }
                }
            } else if (MusicPlayerService.ACTION_PLAY_STATE_CHANGED.equals(action)) {
                boolean playing = intent.getBooleanExtra(MusicPlayerService.EXTRA_IS_PLAYING, false);
                miniPlayPause.setImageResource(playing ? R.drawable.ic_pause : R.drawable.ic_play);
                if (playing) {
                    startCoverRotation();
                } else {
                    pauseCoverRotation();
                }
                String title = intent.getStringExtra(MusicPlayerService.EXTRA_SONG_TITLE);
                String artist = intent.getStringExtra(MusicPlayerService.EXTRA_SONG_ARTIST);
                if (title != null) {
                    miniSongTitle.setText(title);
                    miniSongArtist.setText(Song.displayArtist(artist));
                    miniPlayerWrap.setVisibility(View.VISIBLE);
                    if (shimmerAnimator != null && !shimmerAnimator.isRunning()) shimmerAnimator.start();
                }
                // 云盘会话失效（自动连播/主页起播）：主页同样直接弹对应扫码页
                if (intent.getBooleanExtra("play_error", false)) {
                    String msg = intent.getStringExtra("error_message");
                    if (msg != null) {
                        android.widget.Toast.makeText(requireContext(), msg,
                                android.widget.Toast.LENGTH_SHORT).show();
                    }
                    CloudAuthPrompt.open(MainFragment.this, intent.getStringExtra("auth_source"));
                }
            } else if (MusicPlayerService.ACTION_THEME_CHANGED.equals(action)) {
                // 高德日夜切换：悬浮态 Activity 已 stopped 不会走 onResume 重读，必须广播驱动刷新
                boolean amapNight = intent.getBooleanExtra(MusicPlayerService.EXTRA_IS_NIGHT, isNightMode);
                if (amapNight != isNightMode) {
                    isNightMode = amapNight;
                    updateThemeUI();
                    refreshPlaylistPanelTheme();
                }
            }
        }
    };

    // 手动扫描完成广播接收器
    private BroadcastReceiver scanCompleteReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (MusicScanner.ACTION_SCAN_COMPLETE.equals(intent.getAction())) {
                isManualScanning = false;
                Context ctx = context.getApplicationContext();
                executor.execute(() -> {
                    List<Song> songs = MusicScanner.loadCache(ctx);
                    if (songs == null) {
                        songs = MusicScanner.scanMusic(ctx);
                    }
                    List<Song> finalSongs = songs;
                    runOnUi(() -> {
                        if (isActivityGone()) return;
                        applyScanResult(finalSongs, ctx);
                    });
                });
            }
        }
    };

    private ServiceConnection serviceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            playerBinder = (MusicPlayerBinder) service;
            bound = true;
            updateMiniPlayerFromService();
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            playerBinder = null;
            bound = false;
        }
    };

    // ==================== 生命周期 ====================

    @Override
    public void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        permissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestPermission(),
                isGranted -> {
                    if (Manifest.permission.POST_NOTIFICATIONS.equals(currentPermissionRequest)) {
                        if (!isGranted) {
                            showNotificationPermissionDeniedDialog();
                        }
                    } else {
                        if (isGranted) {
                            checkManageStorageAndScan();
                        } else {
                            if (tvLoading != null) tvLoading.setVisibility(View.GONE);
                            if (tvSongCount != null) tvSongCount.setText("需要存储权限才能扫描音乐");
                        }
                    }
                    currentPermissionRequest = null;
                });

        manageStorageLauncher = registerForActivityResult(
                new StartActivityForResult(),
                result -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && pendingScanAfterStoragePermission) {
                        pendingScanAfterStoragePermission = false;
                        if (Environment.isExternalStorageManager()) {
                            clearCacheAndScan();
                        } else {
                            scanMusic();
                        }
                    }
                });

        multiPermissionLauncher = registerForActivityResult(
                new ActivityResultContracts.RequestMultiplePermissions(),
                result -> {
                    boolean readGranted = Boolean.TRUE.equals(result.get(Manifest.permission.READ_EXTERNAL_STORAGE));
                    if (readGranted) {
                        checkManageStorageAndScan();
                        // WRITE_EXTERNAL_STORAGE 的 maxSdkVersion=28，Android 10+ 系统不会授予该权限。
                        // 仅在 API <= 28 时检查写入权限被拒情况，避免 Android 10+ 误弹对话框
                        if (Build.VERSION.SDK_INT <= 28) {
                            boolean writeGranted = Boolean.TRUE.equals(result.get(Manifest.permission.WRITE_EXTERNAL_STORAGE));
                            if (!writeGranted && !shouldShowRequestPermissionRationale(Manifest.permission.WRITE_EXTERNAL_STORAGE)) {
                                showWriteStoragePermissionDeniedDialog();
                            }
                        }
                        requestNotificationPermissionIfNeeded();
                    } else {
                        if (tvLoading != null) tvLoading.setVisibility(View.GONE);
                        if (tvSongCount != null) tvSongCount.setText("需要存储权限才能扫描音乐");
                    }
                });
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.activity_main, container, false);
        mRootView = view;

        Context ctx = requireContext();

        favDir = FavoriteManager.getFavoriteDir(ctx);

        themePrefs = ctx.getSharedPreferences("theme", Context.MODE_PRIVATE);
        isNightMode = themePrefs.getBoolean("isNight", true);
        ThemeColors.init(ctx);
        // 冷启动恢复持久化主色：重查表后 updateThemeUI 秒出封面渐变（无绑定竞态）
        ThemeColors.restoreDominant(ctx);

        // 初始化视图
        tvSongCount = view.findViewById(R.id.tv_song_count);
        tvLoading = view.findViewById(R.id.tv_loading);
        ivAppIcon = view.findViewById(R.id.iv_app_icon);
        etSearch = view.findViewById(R.id.et_search);
        rootLayout = view.findViewById(R.id.root_layout);
        dynamicBgView = view.findViewById(R.id.dynamic_bg_view);
        tabBar = view.findViewById(R.id.tab_bar);
        titleBar = view.findViewById(R.id.title_bar);

        rootLayout.setOnApplyWindowInsetsListener((v, insets) -> {
            int topInset;
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
                topInset = insets.getInsets(android.view.WindowInsets.Type.systemBars()).top;
            } else {
                topInset = insets.getSystemWindowInsetTop();
            }
            if (systemTopInset != topInset) {
                systemTopInset = topInset;
                applyTitleBarTopMargin();
            }
            return insets;
        });
        tabIndicator = view.findViewById(R.id.tab_indicator);
        tabBottomLine = view.findViewById(R.id.tab_bottom_line);
        indicatorLocal = view.findViewById(R.id.indicator_local);
        indicatorCloud = view.findViewById(R.id.indicator_cloud);
        indicatorBili = view.findViewById(R.id.indicator_bili);
        indicatorFavorite = view.findViewById(R.id.indicator_favorite);
        titleAccentLine = view.findViewById(R.id.title_accent_line);
        miniShimmerLine = view.findViewById(R.id.mini_shimmer_line);
        miniPlayerWrap = view.findViewById(R.id.mini_player_wrap);
        tvCopyright = view.findViewById(R.id.tv_copyright);
        // 版权信息：版本号动态读取（随 App 升级自动更新），单行标语式
        try {
            String version = ctx.getPackageManager()
                    .getPackageInfo(ctx.getPackageName(), 0).versionName;
            tvCopyright.setText("心静，音自清 · v" + version);
        } catch (Exception ignored) {}
        rvList = view.findViewById(R.id.rv_song_list);

        browseArea = view.findViewById(R.id.browse_area);
        favoriteArea = view.findViewById(R.id.favorite_area);
        playlistBar = view.findViewById(R.id.playlist_bar);
        btnPlaylistBack = view.findViewById(R.id.btn_playlist_back);
        tvPlaylistTitle = view.findViewById(R.id.tv_playlist_title);
        btnPlaylistBack.setOnClickListener(v -> {
            if (currentTab == 3 && currentPlaylistId != PLAYLIST_LAYER_LIST) {
                loadPlaylistList();
            }
        });

        // 歌单栏跟随日夜主题（与 pathBar 文字颜色一致）
        pathBar = view.findViewById(R.id.path_bar);
        btnNavigateBack = view.findViewById(R.id.btn_navigate_back);
        tvBrowsePath = view.findViewById(R.id.tv_browse_path);
        btnWebDavSettings = view.findViewById(R.id.btn_webdav_settings);
        btnBiliSettings = view.findViewById(R.id.btn_bili_settings);
        searchBarContainer = view.findViewById(R.id.search_bar_container);
        rvBrowse = view.findViewById(R.id.rv_browse);
        webdavSetupArea = view.findViewById(R.id.webdav_setup_area);
        browseLoading = view.findViewById(R.id.loading_layout);
        btnGoWebDavSettings = view.findViewById(R.id.btn_go_webdav_settings);
        tvSetupMsg = view.findViewById(R.id.tv_webdav_setup_msg);

        miniPlayer = view.findViewById(R.id.mini_player);
        miniSongTitle = view.findViewById(R.id.mini_song_title);
        miniSongArtist = view.findViewById(R.id.mini_song_artist);
        miniPlayPause = view.findViewById(R.id.mini_play_pause);
        miniCover = view.findViewById(R.id.mini_cover);

        miniCover.setClipToOutline(true);
        miniCover.setOutlineProvider(new android.view.ViewOutlineProvider() {
            @Override
            public void getOutline(View v, android.graphics.Outline outline) {
                int size = Math.min(v.getWidth(), v.getHeight());
                if (size <= 0) size = 42;
                outline.setRoundRect(0, 0, size, size, size / 2f);
            }
        });
        coverRotationHelper.attach(miniCover);

        // 关闭按钮
        btnClose = view.findViewById(R.id.close_button);
        btnClose.setOnClickListener(v -> {
            // System.exit(0) 硬杀会截断 apply 异步写盘，退出前经 binder 同步 commit
            // 当前歌/索引/队列模式/进度，否则 last_played 残留上一次落盘的旧歌
            try {
                if (bound && playerBinder != null) playerBinder.saveNowSync();
            } catch (Exception ignored) {}
            ctx.stopService(new Intent(ctx, MusicPlayerService.class));
            requireActivity().finishAffinity();
            System.exit(0);
        });

        // 右上角按钮：进入设置页
        btnHelp = view.findViewById(R.id.help_button);
        btnHelp.setOnClickListener(v -> {
            ((HostActivity) requireActivity()).navigateTo(new SettingsFragment(), true);
        });

        // Tab
        tabLocal = view.findViewById(R.id.tab_local);
        tabCloud = view.findViewById(R.id.tab_cloud);
        tabBili = view.findViewById(R.id.tab_bili);
        tabRadio = view.findViewById(R.id.tab_radio);
        tabFavorite = view.findViewById(R.id.tab_favorite);
        tabLocalTop = view.findViewById(R.id.tab_local_top);
        tabLocalTitle = view.findViewById(R.id.tab_local_title);
        tabCloudTop = view.findViewById(R.id.tab_cloud_top);
        tabCloudTitle = view.findViewById(R.id.tab_cloud_title);
        tabBiliTop = view.findViewById(R.id.tab_bili_top);
        tabBiliTitle = view.findViewById(R.id.tab_bili_title);
        tabRadioTop = view.findViewById(R.id.tab_radio_top);
        tabRadioTitle = view.findViewById(R.id.tab_radio_title);
        tabFavoriteTop = view.findViewById(R.id.tab_favorite_top);
        tabFavoriteTitle = view.findViewById(R.id.tab_favorite_title);

        // 收藏列表 RecyclerView
        rvList.setLayoutManager(new LinearLayoutManager(ctx));
        songAdapter = new SongAdapter(ctx);
        songAdapter.setOnSongClickListener(this::onFavoriteSongClick);
        rvList.setAdapter(songAdapter);

        // 浏览 RecyclerView（复用实例：从播放页返回时保留已加载items与封面，避免重建闪烁）
        if (browseAdapter == null) {
            browseAdapter = new BrowseAdapter();
        }
        int spanCount = calcSpanCount();
        rvBrowse.setLayoutManager(new GridLayoutManager(ctx, spanCount));
        rvBrowse.setAdapter(browseAdapter);

        browseAdapter.setOnItemClickListener((item, position) -> {
            // 云盘根层：源卡片 → 进入源 / 新建源
            if (currentTab == 1 && item.source == BrowseItem.SOURCE_NET_LIST) {
                if (BrowseItem.NET_LIST_ADD_PATH.equals(item.path)) {
                    showAddSourceDialog();
                } else {
                    enterNetSource(NetSourceStore.getInstance(requireContext()).get(item.sourceId));
                }
                return;
            }
            if (item.isDirectory) {
                if (currentTab == 0) {
                    navigateLocalTo(item.path);
                } else if (currentTab == 1) {
                    navigateCloudTo(item.url);
                } else if (currentTab == 2) {
                    navigateBiliTo(item.url);
                } else if (currentTab == 3 && item.source == com.jingxin.jingxinmusic.model.BrowseItem.SOURCE_PLAYLIST) {
                    onPlaylistCardClick(item);
                } else if (currentTab == 4 && item.path != null && item.path.startsWith("radio://tag/")) {
                    // 统一从 path 解 tag（地区目录卡显示名带台数，不能直接用 name）
                    navigateRadioTo(item.path.substring("radio://tag/".length()));
                }
            } else {
                playFromBrowse(item);
            }
        });

        // 长按：歌单Tab管理（重命名/删除、上移/下移/移出）；
        // 其余Tab目录卡→「末级目录新建歌单」（本地/云/B站/电台）；
        // 具体歌曲卡→「添加到歌单」（WebDAV 现场构造，同播放链路）
        browseAdapter.setOnItemLongClickListener((item, position) -> {
            if (currentTab == 3) {
                return onPlaylistLongClick(item);
            }
            if (item.isDirectory) {
                return onDirectoryCardLongClick(item);
            }
            return onSongCardLongClick(item);
        });

        // 监听窗口尺寸变化
        view.addOnLayoutChangeListener(
                (View v, int left, int top, int right, int bottom,
                 int oldLeft, int oldTop, int oldRight, int oldBottom) -> {
                    if (isActivityGone()) return;
                    int newWidth = right - left;
                    int newHeight = bottom - top;
                    int oldWidth = oldRight - oldLeft;
                    int oldHeight = oldBottom - oldTop;
                    if (newWidth > 0 && (oldWidth <= 0 || newWidth != oldWidth || newHeight != oldHeight)) {
                        view.post(() -> {
                            if (isActivityGone()) return;
                            applyLandscapeProportionalLayout();
                            // 列数只随页面宽高变化：当前网格（歌单rvList/其余rvBrowse）统一重算
                            applyGridSpanToActiveList();
                            // 歌名字号同样按窗口几何重算：分屏/悬浮调整宽高不发 config 变化，
                            // 不重置会沿用整屏高度算出的字号（竖屏分屏里字偏大）
                            if (browseAdapter != null) {
                                browseAdapter.resetItemFontSize();
                                browseAdapter.notifyDataSetChanged();
                            }
                        });
                    }
                });

        updateThemeUI();

        // 春意盎然风格：如果有当前播放歌曲，提取主色
        checkDynamicBgStyle();
        if (dynamicBgEnabled) {
            view.post(() -> {
                if (!isActivityGone() && bound && playerBinder != null) {
                    Song currentSong = playerBinder.getCurrentSong();
                    if (currentSong != null && currentSong.title != null) {
                        extractAndApplyMagicBgColor(currentSong.title, currentSong.artist);
                    }
                }
            });
        }

        // 首次进入时如果横屏，立即应用比例布局
        view.post(() -> {
            if (!isActivityGone()) {
                applyLandscapeProportionalLayout();
            }
        });

        rootLayout.setVisibility(View.INVISIBLE);

        // Tab 切换
        tabLocal.setOnClickListener(v -> switchTab(0));
        tabCloud.setOnClickListener(v -> switchTab(1));
        tabBili.setOnClickListener(v -> switchTab(2));
        tabRadio.setOnClickListener(v -> switchTab(4));
        tabFavorite.setOnClickListener(v -> switchTab(3));

        // 返回按钮（电台三层也可返回）
        btnNavigateBack.setOnClickListener(v -> {
            if (currentTab == 0) {
                navigateLocalBack();
            } else if (currentTab == 1) {
                navigateCloudBack();
            } else if (currentTab == 2) {
                navigateBiliBack();
            } else if (currentTab == 3) {
                if (currentPlaylistId != PLAYLIST_LAYER_LIST) {
                    loadPlaylistList();
                }
            } else if (currentTab == 4) {
                navigateRadioBack();
            }
        });

        // 云端设置按钮（多源管理页；legacy 源内仍是旧页可编辑/调缓存——M3 起统一走管理页）
        btnWebDavSettings.setOnClickListener(v -> {
            if (currentTab == 1) {
                ((HostActivity) requireActivity()).navigateTo(new NetSourceManageFragment(), true);
            } else {
                ((HostActivity) requireActivity()).navigateTo(new WebDavSettingsFragment(), true);
            }
        });

        // B站设置按钮
        btnBiliSettings.setOnClickListener(v -> {
            ((HostActivity) requireActivity()).navigateTo(new BiliSettingsFragment(), true);
        });

        // 去配置按钮
        btnGoWebDavSettings.setOnClickListener(v -> {
            if (currentTab == 2) {
                ((HostActivity) requireActivity()).navigateTo(new BiliSettingsFragment(), true);
            } else {
                ((HostActivity) requireActivity()).navigateTo(new NetSourceManageFragment(), true);
            }
        });

        // 搜索功能
        etSearch.addTextChangedListener(new TextWatcher() {
            @Override
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}

            @Override
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                if (currentTab == 3) {
                    filterPlaylistItems(s.toString());
                } else {
                    songAdapter.filter(s.toString());
                }
                updateCountText();
            }

            @Override
            public void afterTextChanged(Editable s) {}
        });

        checkPermissionAndScan();

        // 初始 tab（从 HostActivity pendingTab 读取，或从 last_played 恢复）
        int initialTab = 0;
        if (getActivity() instanceof HostActivity) {
            HostActivity host = (HostActivity) getActivity();
            if (host.pendingTab >= 0) {
                initialTab = host.pendingTab;
                host.pendingTab = -1;
            } else if (viewCreatedOnce) {
                // popBackStack 返回（同实例重建视图）：恢复离开时的 tab，不读 last_played
                initialTab = currentTab;
            } else {
                // 悬浮模式返回时 new MainFragment()，从 last_played 恢复 tab
                String savedMode = ctx.getSharedPreferences("last_played", Context.MODE_PRIVATE)
                        .getString("playlist_mode", "all");
                if ("bili".equals(savedMode)) initialTab = 2;
                else if ("webdav".equals(savedMode)) initialTab = 1;
                else if ("radio".equals(savedMode)) initialTab = 4;
                else if ("favorites".equals(savedMode) || "playlist".equals(savedMode)) initialTab = 3;
            }
        }
        viewCreatedOnce = true;
        switchTab(initialTab);

        // 点击 mini 播放条
        miniPlayer.setOnClickListener(v -> openPlayerFromMini());

        // 播放/暂停
        miniPlayPause.setOnClickListener(v -> {
            if (bound && playerBinder != null) {
                playerBinder.togglePlayPause();
            }
        });

        // 绑定播放服务
        Intent serviceIntent = new Intent(ctx, MusicPlayerService.class);
        ctx.bindService(serviceIntent, serviceConnection, Context.BIND_AUTO_CREATE);

        // 注册播放状态广播接收器
        IntentFilter filter = new IntentFilter();
        filter.addAction(MusicPlayerService.ACTION_SONG_CHANGED);
        filter.addAction(MusicPlayerService.ACTION_PLAY_STATE_CHANGED);
        filter.addAction(MusicPlayerService.ACTION_THEME_CHANGED);
        CompatUtil.safeRegisterReceiver(ctx, playStateReceiver, filter);

        // 注册手动扫描完成广播接收器
        IntentFilter scanFilter = new IntentFilter(MusicScanner.ACTION_SCAN_COMPLETE);
        CompatUtil.safeRegisterReceiver(ctx, scanCompleteReceiver, scanFilter);

        // 注册存储挂载/卸载广播接收器
        storageReceiver = new BroadcastReceiver() {
            @Override
            public void onReceive(Context context, Intent intent) {
                String action = intent.getAction();
                if (Intent.ACTION_MEDIA_MOUNTED.equals(action)) {
                    if (!firstMountReceived) {
                        firstMountReceived = true;
                        return;
                    }
                    isScanning = false;
                    scanDebounceHandler.removeCallbacks(scanDebounceRunnable);
                    scanDebounceHandler.postDelayed(() -> {
                        MusicScanner.clearCache(context);
                        scanMusic(false);
                    }, 2000);
                } else if (Intent.ACTION_MEDIA_EJECT.equals(action) ||
                           Intent.ACTION_MEDIA_REMOVED.equals(action) ||
                           Intent.ACTION_MEDIA_BAD_REMOVAL.equals(action)) {
                    scanDebounceHandler.removeCallbacks(scanDebounceRunnable);
                    scanDebounceHandler.postDelayed(() -> {
                        MusicScanner.clearCache(context);
                        scanMusic(false);
                    }, 1000);
                }
            }
        };
        IntentFilter storageFilter = new IntentFilter();
        storageFilter.addAction(Intent.ACTION_MEDIA_MOUNTED);
        storageFilter.addAction(Intent.ACTION_MEDIA_EJECT);
        storageFilter.addAction(Intent.ACTION_MEDIA_REMOVED);
        storageFilter.addAction(Intent.ACTION_MEDIA_BAD_REMOVAL);
        storageFilter.addDataScheme("file");
        CompatUtil.safeRegisterReceiver(ctx, storageReceiver, storageFilter);

        // 注册 MediaStore ContentObserver（部分车机ROM的MediaStore Provider不可用，try-catch防护）
        mediaStoreObserver = new android.database.ContentObserver(null) {
            @Override
            public void onChange(boolean selfChange) {
                if (System.currentTimeMillis() - MusicScanner.lastMediaScanTime < SELF_SCAN_IGNORE_MS) {
                    return;
                }
                scanDebounceHandler.removeCallbacks(scanDebounceRunnable);
                scanDebounceHandler.postDelayed(scanDebounceRunnable, SCAN_DEBOUNCE_MS);
            }
        };
        try {
            ctx.getContentResolver().registerContentObserver(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, true, mediaStoreObserver);
        } catch (SecurityException e) {
            Log.w(TAG, "MediaStore ContentObserver 注册失败，自动扫描不可用: " + e.getMessage());
            mediaStoreObserver = null;
        }

        // 检查更新（设置关闭推送更新时跳过，帮助页手动检查不受影响）
        if (SettingsFragment.isUpdatePushEnabled(ctx)) {
            UpdateHelper.getInstance(ctx).checkOnLaunch(requireActivity());
        }

        return view;
    }

    @Override
    public void onResume() {
        super.onResume();

        // 非播放页恢复常规状态栏（系统垫下+主题色），与播放页沉浸互斥
        if (getActivity() instanceof HostActivity) {
            ((HostActivity) getActivity()).setStatusBarImmersive(false);
        }

        // 处理来自 HostActivity 的新 tab 请求
        if (getActivity() instanceof HostActivity) {
            HostActivity host = (HostActivity) getActivity();
            if (host.pendingTab >= 0) {
                switchTab(host.pendingTab);
                host.pendingTab = -1;
            }
        }

        rootLayout.setVisibility(View.VISIBLE);
        boolean savedNight = themePrefs.getBoolean("isNight", true);
        if (savedNight != isNightMode) {
            isNightMode = savedNight;
            updateThemeUI();
            refreshPlaylistPanelTheme();
        }

        // 窗口状态可能已变（旋转/进出悬浮）：重算顶部避让
        applyTitleBarTopMargin();

        // 从播放页返回时，根据上次播放来源恢复 tab
        // 不依赖 returningFromPlayer 实例变量（replace 会销毁重建 MainFragment 导致丢失）
        // 但从设置页返回时（popBackStack，同一实例）不应恢复 tab，否则会把当前 tab 覆盖成上次播放来源
        boolean tabChanged = false;
        if (returningFromPlayer) {
            SharedPreferences playPrefs = requireContext().getSharedPreferences("last_played", Context.MODE_PRIVATE);
            String savedPlaylistMode = playPrefs.getString("playlist_mode", "all");
            if ("bili".equals(savedPlaylistMode) && currentTab != 2) {
                currentTab = 2;
                String biliNavUrl = playPrefs.getString("bili_nav_url", "");
                if (!biliNavUrl.isEmpty()) {
                    biliCurrentUrl = biliNavUrl;
                }
                tabChanged = true;
            } else if ("webdav".equals(savedPlaylistMode) && currentTab != 1) {
                currentTab = 1;
                tabChanged = true;
            } else if ("radio".equals(savedPlaylistMode) && currentTab != 4) {
                currentTab = 4;
                tabChanged = true;
            }
        }
        returningFromPlayer = false;

        updateTabUI();
        refreshFavorites();
        // 仅在 tab 实际变化时才重新加载内容，避免从播放页返回时 WebDAV 区域闪烁
        if (tabChanged) {
            loadCurrentTabContent();
        }
        updateMiniPlayerFromService();

        // 存储\u5377快照比对：检测U盘变化
        checkStorageChanged();

        // \u7f13\u5b58\u65b0\u9c9c\u5ea6\u68c0\u67e5：手动扫描后返回首页时补偿刷新
        checkCacheRefreshed();

        // Android 11+: 从系统授权页返回后，如果刚获得权限则重新扫描
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                && pendingScanAfterStoragePermission
                && Environment.isExternalStorageManager()) {
            pendingScanAfterStoragePermission = false;
            clearCacheAndScan();
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (mRootView != null) {
            mRootView.post(() -> {
                if (isActivityGone()) return;
                applyLandscapeProportionalLayout();
                applyGridSpanToActiveList();
                if (browseAdapter != null) {
                    browseAdapter.resetItemFontSize();
                    browseAdapter.notifyDataSetChanged();
                }
            });
        }
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (coverRotationHelper != null) coverRotationHelper.release();
        if (shimmerAnimator != null) { shimmerAnimator.cancel(); shimmerAnimator = null; }
        try {
            if (getContext() != null) getContext().unregisterReceiver(playStateReceiver);
        } catch (Exception ignored) {}
        try {
            if (getContext() != null) getContext().unregisterReceiver(scanCompleteReceiver);
        } catch (Exception ignored) {}
        if (storageReceiver != null) {
            try {
                if (getContext() != null) getContext().unregisterReceiver(storageReceiver);
            } catch (Exception ignored) {}
            storageReceiver = null;
        }
        if (mediaStoreObserver != null && getContext() != null) {
            getContext().getContentResolver().unregisterContentObserver(mediaStoreObserver);
        }
        scanDebounceHandler.removeCallbacks(scanDebounceRunnable);
        if (bound && getContext() != null) {
            try {
                getContext().unbindService(serviceConnection);
            } catch (Exception ignored) {}
            bound = false;
        }
        mRootView = null;
    }

    @Override
    public void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    // ==================== 辅助方法 ====================

    private boolean isActivityGone() {
        Activity a = getActivity();
        return a == null || a.isFinishing() || a.isDestroyed();
    }

    private void runOnUi(Runnable r) {
        Activity a = getActivity();
        if (a != null) a.runOnUiThread(r);
    }

    // ==================== 导航到播放页 ====================

    private void navigateToPlayer(Bundle args) {
        if (getActivity() == null || !isAdded() || mRootView == null) return;
        // 任何主动进入播放页（点歌/mini条/浏览/自动恢复）后，返回列表页时都不应再自动跳回播放页
        hasAutoResumed = true;
        mRootView.post(() -> {
            // post 执行时 Fragment/Activity 可能已被销毁（乐酷分屏切换、崩溃重启竞态）
            if (getActivity() == null || !isAdded() || isActivityGone()) return;
            PlayerFragment fragment = new PlayerFragment();
            fragment.setArguments(args);
            ((HostActivity) requireActivity()).navigateTo(fragment, true);
        });
    }

    private Bundle buildPlayerArgs(Song song, int position, String playlistMode) {
        Bundle args = new Bundle();
        Intent temp = new Intent();
        song.toIntent(temp);
        if (temp.getExtras() != null) args.putAll(temp.getExtras());
        args.putInt("position", position);
        args.putString("playlist_mode", playlistMode);
        args.putBoolean("resume_play", true);
        if ("webdav".equals(playlistMode) || "bili".equals(playlistMode) || "radio".equals(playlistMode)) {
            args.putBoolean("from_webdav", true);
            args.putInt("song_index", position);
        }
        return args;
    }

    // ==================== Tab 切换 ====================

    /** Tab 选中色（三态：动态主色查表/动态无主色/静态主题），弹窗标题色复用同算法保持一致 */
    private int tabActiveColor() {
        boolean useDynamic = dynamicBgEnabled;
        if (useDynamic && ThemeColors.getRawDominantColor() != -1) {
            return com.jingxin.jingxinmusic.util.MagicColor.mapColor(
                    ThemeColors.getRawDominantColor(), isNightMode);
        } else if (useDynamic) {
            return isNightMode ? 0xFFFFFFFF : 0xFF222222;
        }
        return isNightMode ? ThemeColors.nightTabActive() : ThemeColors.dayTabActive();
    }

    private void updateTabUI() {
        int mode = currentTab;
        boolean useDynamic = dynamicBgEnabled;
        // Tab 颜色：白天用查表深色列（白底上要够深），夜间用浅色列（深底上要够亮）
        int activeColor, inactiveColor;
        if (useDynamic && ThemeColors.getRawDominantColor() != -1) {
            int tint = com.jingxin.jingxinmusic.util.MagicColor.mapColor(
                    ThemeColors.getRawDominantColor(), isNightMode);
            activeColor = tint;
            inactiveColor = com.jingxin.jingxinmusic.util.ColorUtil.adjustAlpha(tint, 0.5f);
        } else if (useDynamic) {
            activeColor = isNightMode ? 0xFFFFFFFF : 0xFF222222;
            inactiveColor = isNightMode ? 0x66FFFFFF : 0x88222222;
        } else {
            activeColor = isNightMode ? ThemeColors.nightTabActive() : ThemeColors.dayTabActive();
            inactiveColor = isNightMode ? ThemeColors.nightTabInactive() : ThemeColors.dayTabInactive();
        }

        // 双行 Tab 文字颜色
        setTabColor(tabLocalTop, tabLocalTitle, mode == 0, activeColor, inactiveColor);
        setTabColor(tabCloudTop, tabCloudTitle, mode == 1, activeColor, inactiveColor);
        setTabColor(tabBiliTop, tabBiliTitle, mode == 2, activeColor, inactiveColor);
        setTabColor(tabRadioTop, tabRadioTitle, mode == 4, activeColor, inactiveColor);
        setTabColor(tabFavoriteTop, tabFavoriteTitle, mode == 3, activeColor, inactiveColor);

        // 底部指示线 + 滑动指示器（与 Tab 文字同色）
        int indicatorColor = activeColor;
        int bottomLineColor = useDynamic
                ? (isNightMode ? 0x22FFFFFF : 0x22222222)
                : (isNightMode ? ThemeColors.nightDivider() : ThemeColors.dayDivider());
        if (tabBottomLine != null) tabBottomLine.setBackgroundColor(bottomLineColor);
        if (tabIndicator != null) {
            tabIndicator.setBackgroundColor(indicatorColor);
            // 滑动到当前 Tab 位置
            tabIndicator.post(() -> {
                View tabView = getTabView(mode);
                if (tabView != null && tabIndicator.getWidth() > 0) {
                    float tabWidth = tabView.getWidth();
                    float indicatorWidth = tabIndicator.getWidth();
                    float targetX = tabView.getX() + (tabWidth - indicatorWidth) / 2f;
                    tabIndicator.animate().translationX(targetX).setDuration(200).start();
                }
            });
        }
        // 旧指示器（隐藏占位）
        indicatorLocal.setBackgroundColor(0x00000000);
        indicatorCloud.setBackgroundColor(0x00000000);
        indicatorBili.setBackgroundColor(0x00000000);
        indicatorFavorite.setBackgroundColor(0x00000000);

        if (mode == 3) {
            browseArea.setVisibility(View.GONE);
            favoriteArea.setVisibility(View.VISIBLE);
        } else {
            browseArea.setVisibility(View.VISIBLE);
            favoriteArea.setVisibility(View.GONE);
        }
        // 歌单 Tab：主页不保留搜索行
        if (searchBarContainer != null) {
            searchBarContainer.setVisibility(mode == 3 ? View.GONE : View.VISIBLE);
        }
    }

    private void setTabColor(TextView top, TextView title, boolean selected, int activeColor, int inactiveColor) {
        int color = selected ? activeColor : inactiveColor;
        if (top != null) top.setTextColor(color);
        if (title != null) {
            title.setTextColor(color);
            title.setTypeface(null, selected ? Typeface.BOLD : Typeface.NORMAL);
        }
    }

    private View getTabView(int index) {
        if (index == 0) return tabLocal;
        if (index == 1) return tabCloud;
        if (index == 2) return tabBili;
        if (index == 4) return tabRadio;
        return tabFavorite;
    }

    private void switchTab(int mode) {
        currentTab = mode;
        updateTabUI();
        loadCurrentTabContent();
        etSearch.setText("");
        updateCountText();
    }

    private void loadCurrentTabContent() {
        if (currentTab == 0) {
            if (!allSongs.isEmpty()) {
                loadLocalItems();
            }
        } else if (currentTab == 1) {
            loadWebDavItems();
        } else if (currentTab == 2) {
            loadBiliItems();
        } else if (currentTab == 4) {
            loadRadioItems();
        } else {
            int spanCount = calcSpanCount();
            rvList.setLayoutManager(new GridLayoutManager(requireContext(), spanCount));
            rvList.setAdapter(browseAdapter);
            refreshFavorites();
            if (currentPlaylistId == PLAYLIST_LAYER_LIST) {
                loadPlaylistList();
            } else {
                loadPlaylistDetail();
            }
        }
    }

    // ==================== 本地浏览 ====================

    private void loadLocalItems() {
        navigateLocalTo(localCurrentDir);
    }

    private void navigateLocalTo(String dirPath) {
        if (dirPath != null && localCurrentDir != null && !dirPath.equals(localCurrentDir)) {
            localNavStack.push(localCurrentDir);
        }
        localCurrentDir = dirPath;

        List<BrowseItem> items = LocalDirectoryScanner.buildLevel(allSongs, dirPath);
        browseAdapter.setItems(items);
        lastLoadedBiliUrl = null;

        if (dirPath == null) {
            pathBar.setVisibility(View.GONE);
            btnWebDavSettings.setVisibility(View.GONE);
            btnBiliSettings.setVisibility(View.GONE);
        } else {
            pathBar.setVisibility(View.VISIBLE);
            btnWebDavSettings.setVisibility(View.GONE);
            btnBiliSettings.setVisibility(View.GONE);
            String dirName = new File(dirPath).getName();
            tvBrowsePath.setText(dirName);
        }
        webdavSetupArea.setVisibility(View.GONE);
        browseLoading.setVisibility(View.GONE);
        rvBrowse.setVisibility(View.VISIBLE);
        updateCountText();
    }

    private void navigateLocalBack() {
        if (localNavStack.isEmpty()) {
            localCurrentDir = null;
            navigateLocalTo(null);
            return;
        }
        String parentDir = localNavStack.pop();
        localCurrentDir = null;
        navigateLocalTo(parentDir);
    }

    // ==================== 云盘（多源）浏览 ====================

    /** 当前浏览的源（null = 根层源列表） */
    private NetSource activeNetSource;
    /** 云盘目录导航请求代号：递增丢弃旧回调，防快速连点/切源串列表 */
    private int cloudNavToken = 0;

    private void loadWebDavItems() {
        NetSourceStore store = NetSourceStore.getInstance(requireContext());
        List<NetSource> sources = store.listEnabled();
        if (sources.isEmpty()) {
            rvBrowse.setVisibility(View.GONE);
            browseLoading.setVisibility(View.GONE);
            pathBar.setVisibility(View.GONE);
            btnGoWebDavSettings.setVisibility(View.VISIBLE);
            tvSetupMsg.setText("添加 WebDAV / 云盘源以浏览云端音乐");
            webdavSetupArea.setVisibility(View.VISIBLE);
            activeNetSource = null;
            return;
        }

        webdavSetupArea.setVisibility(View.GONE);

        // 恢复上次浏览的源；无效则默认激活源；都没有则根层
        String activeId = store.getActiveId();
        if (activeNetSource != null) {
            NetSource cur = store.get(activeNetSource.id);
            if (cur != null && cur.enabled) {
                activeNetSource = cur;
            } else {
                activeNetSource = null;
                cloudCurrentUrl = null;
                cloudNavStack.clear();
            }
        } else if (activeId != null) {
            activeNetSource = store.get(activeId);
        }

        if (activeNetSource == null) {
            // 根层：源列表
            cloudCurrentUrl = null;
            showNetSourceList();
            return;
        }

        if (activeNetSource.isAliyun()) {
            // 会话失效不强制跳登录页（回 onResume 会循环绑架）：退回源列表
            if (!AliyunApi.hasSession(requireContext())) {
                activeNetSource = null;
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                showNetSourceList();
                return;
            }
            NetSourceStore.getInstance(requireContext()).ensureAliyunSource();
            restoreWebDavNavState();
            CloudProvider provider = CloudProviders.of(requireContext(), activeNetSource);
            String rootRef = provider != null ? provider.root() : null;
            String url = cloudCurrentUrl != null ? cloudCurrentUrl : rootRef;
            if (cloudCurrentUrl != null && provider != null
                    && !provider.isUnderRoot(cloudCurrentUrl)) {
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                url = rootRef;
            }
            navigateCloudTo(url);
            return;
        }
        if (activeNetSource.isBaidu()) {
            // 会话失效不强制跳登录页（回 onResume 会循环绑架）：退回源列表，用户主动点卡片时再登录
            if (!com.jingxin.jingxinmusic.util.BaiduApi.hasSession(requireContext())) {
                activeNetSource = null;
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                showNetSourceList();
                return;
            }
            NetSourceStore.getInstance(requireContext()).ensureBaiduSource();
            restoreWebDavNavState();
            CloudProvider provider = CloudProviders.of(requireContext(), activeNetSource);
            String rootRef = provider != null ? provider.root() : null;
            String url = cloudCurrentUrl != null ? cloudCurrentUrl : rootRef;
            if (cloudCurrentUrl != null && provider != null
                    && !provider.isUnderRoot(cloudCurrentUrl)) {
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                url = rootRef;
            }
            navigateCloudTo(url);
            return;
        }
        if (activeNetSource.isCloud189()) {
            // 会话失效不强制跳登录页（回 onResume 会循环绑架）：退回源列表
            if (!Cloud189Api.hasSession(requireContext())) {
                activeNetSource = null;
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                showNetSourceList();
                return;
            }
            NetSourceStore.getInstance(requireContext()).ensureCloud189Source(null);
            restoreWebDavNavState();
            CloudProvider provider = CloudProviders.of(requireContext(), activeNetSource);
            String rootRef = provider != null ? provider.root() : null;
            String url = cloudCurrentUrl != null ? cloudCurrentUrl : rootRef;
            // 换过根目录后，持久化里可能存了新根之外的旧 URL（或反之）——超出根下翻层的直接回根
            if (cloudCurrentUrl != null && provider != null
                    && !provider.isUnderRoot(cloudCurrentUrl)) {
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                url = rootRef;
            }
            navigateCloudTo(url);
            return;
        }
        if (activeNetSource.isWebDav()) {
            if (!activeNetSource.isConfigured()) {
                activeNetSource = null;
                cloudCurrentUrl = null;
                showNetSourceList();
                return;
            }
            restoreWebDavNavState();
            String url = cloudCurrentUrl != null ? cloudCurrentUrl : activeNetSource.rootUrl();
            navigateCloudTo(url);
        }
    }

    /** 根层：源卡片网格（复用目录卡样式，点卡片进源） */
    private void showNetSourceList() {
        cloudNavToken++;
        pathBar.setVisibility(View.GONE);
        btnWebDavSettings.setVisibility(View.VISIBLE);
        btnBiliSettings.setVisibility(View.GONE);
        webdavSetupArea.setVisibility(View.GONE);
        browseLoading.setVisibility(View.GONE);
        rvBrowse.setVisibility(View.VISIBLE);

        List<BrowseItem> items = new ArrayList<>();
        for (NetSource s : NetSourceStore.getInstance(requireContext()).listEnabled()) {
            items.add(BrowseItem.netSourceCard(s.id, s.name, s.type));
        }
        items.add(BrowseItem.netSourceCard(null, "＋ 添加源", null));
        browseAdapter.setItems(items);
        lastLoadedBiliUrl = null;
        updateCountText();
    }

    /** “＋添加源”：选择源类型，统一走 PlaylistPopupUI（与源管理页同一实现） */
    private void showAddSourceDialog() {
        final Context ctx = requireContext();
        final boolean night = isNightMode;
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        float sf = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.scale(ctx);
        android.widget.LinearLayout container = com.jingxin.jingxinmusic.ui.PlaylistPopupUI
                .container(ctx, "添加网络音源", sf, night,
                        com.jingxin.jingxinmusic.ui.PlaylistPopupUI.titleColor(night));
        android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        String[] labels = {"WebDAV · 群晖/坚果云/AList", "天翼云盘 · 扫码登录",
                "阿里云盘 · 扫码登录", "百度网盘 · 扫码登录"};
        for (int i = 0; i < labels.length; i++) {
            final int idx = i;
            list.addView(com.jingxin.jingxinmusic.ui.PlaylistPopupUI.item(ctx, labels[i], sf, night,
                    v -> {
                        popup.dismiss();
                        addSourcePick(idx);
                    }));
        }
        list.addView(com.jingxin.jingxinmusic.ui.PlaylistPopupUI.item(ctx, "取消", sf, night,
                v -> popup.dismiss()));
        com.jingxin.jingxinmusic.ui.PlaylistPopupUI.equalize(list);
        com.jingxin.jingxinmusic.ui.PlaylistPopupUI.showListPanel(ctx, rvBrowse, popup,
                container, list, sf, night,
                (int) (ctx.getResources().getDisplayMetrics().heightPixels * 0.80f));
    }

    private void addSourcePick(int which) {
        if (getActivity() instanceof HostActivity) {
            if (which == 0) {
                ((HostActivity) requireActivity()).navigateTo(new NetSourceSettingsFragment(), true);
            } else if (which == 1) {
                ((HostActivity) requireActivity()).navigateTo(new Cloud189LoginFragment(), true);
            } else if (which == 2) {
                ((HostActivity) requireActivity()).navigateTo(new AliyunLoginFragment(), true);
            } else {
                ((HostActivity) requireActivity()).navigateTo(new BaiduLoginFragment(), true);
            }
        }
    }

    /** 点源卡片：切换浏览源 */
    private void enterNetSource(NetSource s) {
        if (s == null || CloudProviders.of(requireContext(), s) == null) return;
        // 用户主动点云盘源卡片且会话失效：这里才跳登录页（loadWebDavItems 不再强制绑架）
        boolean needLogin = (s.isAliyun() && !AliyunApi.hasSession(requireContext()))
                || (s.isCloud189() && !Cloud189Api.hasSession(requireContext()))
                || (s.isBaidu() && !com.jingxin.jingxinmusic.util.BaiduApi.hasSession(requireContext()));
        if (needLogin) {
            if (getActivity() instanceof HostActivity) {
                ((HostActivity) requireActivity()).navigateTo(
                        s.isAliyun() ? new AliyunLoginFragment()
                                : (s.isBaidu() ? new BaiduLoginFragment()
                                : new Cloud189LoginFragment()), true);
            }
            return; // 不切激活源、不进目录；登录成功返回后源列表照旧
        }
        cloudNavStack.clear();
        cloudCurrentUrl = null;
        activeNetSource = s;
        NetSourceStore.getInstance(requireContext()).setActiveId(s.id);
        loadWebDavItems();
    }

    private void navigateCloudTo(String url) {
        if (url != null && cloudCurrentUrl != null && !url.equals(cloudCurrentUrl)) {
            cloudNavStack.push(cloudCurrentUrl);
        }
        cloudCurrentUrl = url;
        saveWebDavNavState();
        final int token = ++cloudNavToken;

        final CloudProvider provider = activeNetSource != null
                ? CloudProviders.of(requireContext(), activeNetSource) : null;
        final boolean isCloud = provider != null && activeNetSource.isCloudDrive();
        // 冷启动恢复导航后先灌回持久化的目录名缓存，路径栏首显即为名称（而非数字）
        if (isCloud) provider.restoreLabels();

        pathBar.setVisibility(View.VISIBLE);
        btnWebDavSettings.setVisibility(View.VISIBLE);
        btnBiliSettings.setVisibility(View.GONE);
        String displayPath = extractCloudDisplayPath(url);
        String prefix = activeNetSource != null ? activeNetSource.name : "";
        tvBrowsePath.setText("/ " + prefix + (displayPath.isEmpty() ? "" : " / " + displayPath));
        // 云盘：引用只有 folderId，名字在列表返回后才知 —— 先按栈缓存拼，列表回来后再修正
        if (isCloud) {
            String pending = buildCloudPathLabel(url);
            if (pending != null) tvBrowsePath.setText(pending);
        }

        webdavSetupArea.setVisibility(View.GONE);
        rvBrowse.setVisibility(View.GONE);
        browseLoading.setVisibility(View.VISIBLE);

        executor.execute(() -> {
            List<BrowseItem> browseItems = new ArrayList<>();
            String error = null;
            try {
                if (provider == null) throw new java.io.IOException("未找到该网络音源");
                for (CloudItem ci : provider.listDir(url)) {
                    browseItems.add(netBrowseItem(ci.name, ci.path, ci.url,
                            ci.isDirectory, ci.size, ci.modified, ci.contentType));
                }
            } catch (Exception e) {
                error = e.getMessage();
            }
            final List<BrowseItem> result = browseItems;
            final String err = error;
            runOnUi(() -> {
                if (isActivityGone() || token != cloudNavToken) return;
                browseLoading.setVisibility(View.GONE);
                if (err != null && result.isEmpty()) {
                    // 云盘会话失效：直接拉起对应扫码页（清会话后浏览层自然回到源列表，不会循环弹页）
                    if (isCloud && err.contains("AUTH") && activeNetSource != null
                            && CloudAuthPrompt.open(this, activeNetSource.type)) {
                        return;
                    }
                    rvBrowse.setVisibility(View.GONE);
                    tvSetupMsg.setText("加载失败：" + err);
                    webdavSetupArea.setVisibility(View.VISIBLE);
                    btnGoWebDavSettings.setVisibility(isCloud ? View.GONE : View.VISIBLE);
                    return;
                }
                rvBrowse.setVisibility(View.VISIBLE);
                browseAdapter.setItems(result);
                lastLoadedBiliUrl = null;
                updateCountText();
                // 路径栏修正：当前目录名与各级父目录名已在缓存中
                if (isCloud) {
                    String label = buildCloudPathLabel(url);
                    if (label != null) tvBrowsePath.setText(label);
                }
            });
        });
    }

    /** 网络源项目 → 浏览卡（WebDAV / 天翼 同一套卡片构造） */
    private static BrowseItem netBrowseItem(String name, String path, String url,
                                            boolean isDir, long size, long modified, String contentType) {
        return isDir
                ? BrowseItem.directory(name, path, url, Song.SOURCE_WEBDAV)
                : BrowseItem.webdavSong(name, path, url, size, modified, contentType);
    }

    private void navigateCloudBack() {
        if (activeNetSource == null) return; // 已在根层
        if (cloudNavStack.isEmpty()) {
            // 根目录内"上一级"回源列表（天翼自定义根/WebDAV 根/WebDAV 服务器根一致）
            cloudCurrentUrl = null;
            saveWebDavNavState();
            showNetSourceList();
            return;
        }
        String parentUrl = cloudNavStack.pop();
        cloudCurrentUrl = null;
        navigateCloudTo(parentUrl);
    }

    // ==================== 云盘导航状态持久化（按源分键） ====================

    /** 清当前天翼源的持久化导航状态（设根/恢复全盘时用，防旧层级被恢复） */
    private void clearCloud189NavState() {
        try {
            requireContext().getSharedPreferences(webDavNavKey(), Context.MODE_PRIVATE)
                    .edit().clear().apply();
        } catch (Exception ignored) {
        }
    }

    private String webDavNavKey() {
        return activeNetSource != null ? "webdav_nav_" + activeNetSource.id : "webdav_nav";
    }

    private void saveWebDavNavState() {
        saveNavState(webDavNavKey(), cloudCurrentUrl, cloudNavStack, "保存云盘导航状态失败");
    }

    private void restoreWebDavNavState() {
        if (cloudCurrentUrl != null || !cloudNavStack.isEmpty()) return;
        String[] result = restoreNavState(webDavNavKey(), cloudNavStack, "恢复云盘导航状态失败");
        if (result != null) cloudCurrentUrl = result[0];
    }

    // ==================== B站 浏览 ====================

    private void loadBiliItems() {
        BiliConfig biliConfig = new BiliConfig(requireContext());
        if (!biliConfig.isConfigured()) {
            rvBrowse.setVisibility(View.GONE);
            browseLoading.setVisibility(View.GONE);
            pathBar.setVisibility(View.GONE);
            webdavSetupArea.setVisibility(View.VISIBLE);
            btnGoWebDavSettings.setVisibility(View.VISIBLE);
            tvSetupMsg.setText("配置B站以浏览收藏音乐");
            return;
        }

        webdavSetupArea.setVisibility(View.GONE);
        restoreBiliNavState();
        navigateBiliTo(biliCurrentUrl);
    }

    private void navigateBiliTo(String url) {
        // 从播放页返回（popBackStack 同实例重建视图）或重复进入且内容未变时：
        // 直接复用已加载的 items 显示，避免整块列表 GONE→loading→重建造成的封面闪烁
        if (lastLoadedBiliUrl != null && lastLoadedBiliUrl.equals(url)
                && browseAdapter.getItems() != null && !browseAdapter.getItems().isEmpty()) {
            pathBar.setVisibility(View.VISIBLE);
            btnWebDavSettings.setVisibility(View.GONE);
            btnBiliSettings.setVisibility(View.VISIBLE);
            if (url == null) {
                tvBrowsePath.setText("/ B站收藏夹");
            } else {
                tvBrowsePath.setText("/ " + extractBiliDisplayPath(url));
            }
            webdavSetupArea.setVisibility(View.GONE);
            browseLoading.setVisibility(View.GONE);
            rvBrowse.setVisibility(View.VISIBLE);
            return;
        }
        if (url != null && biliCurrentUrl != null && !url.equals(biliCurrentUrl)) {
            biliNavStack.push(biliCurrentUrl);
        }
        biliCurrentUrl = url;
        saveBiliNavState();

        pathBar.setVisibility(View.VISIBLE);
        btnWebDavSettings.setVisibility(View.GONE);
        btnBiliSettings.setVisibility(View.VISIBLE);
        if (url == null) {
            tvBrowsePath.setText("/ B站收藏夹");
        } else {
            tvBrowsePath.setText("/ " + extractBiliDisplayPath(url));
        }

        webdavSetupArea.setVisibility(View.GONE);
        rvBrowse.setVisibility(View.GONE);
        browseLoading.setVisibility(View.VISIBLE);

        BiliConfig biliConfig = new BiliConfig(requireContext());

        executor.execute(() -> {
            List<BrowseItem> browseItems = new ArrayList<>();

            if (url == null) {
                List<BiliApi.FavoriteFolder> folders = BiliApi.getFavoriteFolders(biliConfig);
                for (BiliApi.FavoriteFolder ff : folders) {
                    browseItems.add(BrowseItem.biliFolder(ff.title, ff.id, ff.mediaCount, ff.cover));
                }
            } else if (url.startsWith("bili://folder/")) {
                long folderId = 0;
                try {
                    folderId = Long.parseLong(url.substring("bili://folder/".length()));
                } catch (NumberFormatException ignored) {}

                if (folderId > 0) {
                    List<BiliApi.FavoriteItem> items = BiliApi.getFavoriteItems(folderId, biliConfig);
                    for (BiliApi.FavoriteItem fi : items) {
                        if (fi.pageCount > 1) {
                            browseItems.add(BrowseItem.biliVideo(
                                    fi.bvid, fi.title, fi.upperName,
                                    fi.cover, fi.pageCount, fi.duration));
                        } else {
                            Song song = Song.fromBili(fi.bvid, fi.title, fi.upperName,
                                    fi.duration, fi.cover);
                            browseItems.add(BrowseItem.biliSong(song));
                        }
                    }
                }
            } else if (url.startsWith("bili://video/")) {
                String bvid = url.substring("bili://video/".length());
                List<BiliApi.VideoPage> pages = BiliApi.getVideoPages(bvid, biliConfig);

                String coverUrl = null;
                String upperName = "";
                String videoTitle = "";
                for (BrowseItem bi : browseAdapter.getItems()) {
                    if (bi.biliBvid != null && bi.biliBvid.equals(bvid)) {
                        coverUrl = bi.biliCover;
                        upperName = bi.biliUpperName;
                        videoTitle = bi.biliVideoTitle;
                        break;
                    }
                }

                for (BiliApi.VideoPage vp : pages) {
                    String partTitle;
                    if (vp.part != null && !vp.part.isEmpty()
                            && !vp.part.equals(videoTitle)) {
                        partTitle = vp.part;
                    } else if (pages.size() > 1) {
                        partTitle = videoTitle + " P" + vp.page;
                    } else {
                        partTitle = videoTitle;
                    }
                    Song song = Song.fromBili(bvid, partTitle, upperName,
                            vp.duration, coverUrl, vp.cid, vp.page, videoTitle);
                    browseItems.add(BrowseItem.biliSong(song));
                }
            }

            List<BrowseItem> finalItems = browseItems;
            runOnUi(() -> {
                if (isActivityGone()) return;
                browseLoading.setVisibility(View.GONE);
                rvBrowse.setVisibility(View.VISIBLE);
                browseAdapter.setItems(finalItems);
                lastLoadedBiliUrl = url;
                updateCountText();
            });
        });
    }

    private void navigateBiliBack() {
        if (biliNavStack.isEmpty()) {
            biliCurrentUrl = null;
            navigateBiliTo(null);
            return;
        }
        String parentUrl = biliNavStack.pop();
        biliCurrentUrl = null;
        navigateBiliTo(parentUrl);
    }

    private void saveBiliNavState() {
        saveNavState("bili_nav", biliCurrentUrl, biliNavStack, "保存B站导航状态失败");
    }

    private void restoreBiliNavState() {
        if (biliCurrentUrl != null || !biliNavStack.isEmpty()) return;
        String[] result = restoreNavState("bili_nav", biliNavStack, "恢复B站导航状态失败");
        if (result != null) biliCurrentUrl = result[0];
    }

    /**
     * 通用导航状态持久化（WebDAV/B站共用）
     */
    private void saveNavState(String prefsName, String currentUrl, Stack<String> stack, String errTag) {
        try {
            org.json.JSONArray stackArr = new org.json.JSONArray();
            for (String s : stack) {
                stackArr.put(s);
            }
            requireContext().getSharedPreferences(prefsName, Context.MODE_PRIVATE)
                    .edit()
                    .putString("current_url", currentUrl)
                    .putString("nav_stack", stackArr.toString())
                    .apply();
        } catch (Exception e) {
            Log.e(TAG, errTag + ": " + e.getMessage());
        }
    }

    /**
     * 通用导航状态恢复（WebDAV/B站共用）
     * @return [0]=currentUrl, 或 null 表示无保存状态
     */
    private String[] restoreNavState(String prefsName, Stack<String> stack, String errTag) {
        try {
            SharedPreferences prefs = requireContext().getSharedPreferences(prefsName, Context.MODE_PRIVATE);
            String currentUrl = prefs.getString("current_url", null);
            String stackJson = prefs.getString("nav_stack", null);
            if (stackJson != null) {
                org.json.JSONArray arr = new org.json.JSONArray(stackJson);
                for (int i = 0; i < arr.length(); i++) {
                    stack.push(arr.getString(i));
                }
            }
            return new String[]{currentUrl};
        } catch (Exception e) {
            Log.e(TAG, errTag + ": " + e.getMessage());
            return null;
        }
    }

    // ==================== 电台 浏览 ====================

    /** 电台当前所在分类（null=根分类层） */
    private String radioCurrentTag = null;

    /** 根层：分类目录网格（热门/中国/新闻/.../收藏） */
    private void loadRadioItems() {
        // 恢复离开时所在的分类/地区层级（播放页返回、切Tab重进都适用）；
        // 无记录（首次进入）回根层。存 prefs 而非内存：navigateToPlayer 后 MainFragment 可能被重建。
        android.content.SharedPreferences prefs = requireContext()
                .getSharedPreferences("last_played", Context.MODE_PRIVATE);
        String saved = prefs.getString("radio_nav_tag", null);
        navigateRadioTo(saved != null ? saved : radioCurrentTag);
    }

    /**
     * 进入分类：tag=null 显示根分类层，否则拉取该分类台列表
     */
    private void navigateRadioTo(String tag) {
        // 记忆里的空串等同于根层（根层离开时存 ""，不能当分类名按空标签查询）
        if (tag != null && tag.isEmpty()) tag = null;
        // 历史导航标签迁移：中国→中国内地、港澳/台湾/香港→港澳台；旧“中国/xx”→新前缀
        if (RadioBrowserApi.TAG_CN_LEGACY.equals(tag)) {
            tag = RadioBrowserApi.TAG_CN;
        } else if (RadioBrowserApi.TAG_HK.equals(tag) || RadioBrowserApi.REGION_HKMO.equals(tag)
                || RadioBrowserApi.TAG_TW.equals(tag)) {
            tag = RadioBrowserApi.TAG_HKTW;
        } else if ((RadioBrowserApi.CN_PREFIX_LEGACY + RadioBrowserApi.REGION_HKMO).equals(tag)
                || (RadioBrowserApi.CN_PREFIX_LEGACY + RadioBrowserApi.REGION_TW).equals(tag)) {
            tag = RadioBrowserApi.TAG_HKTW;
        } else if (tag != null && tag.startsWith(RadioBrowserApi.CN_PREFIX_LEGACY)) {
            tag = RadioBrowserApi.CN_PREFIX + tag.substring(RadioBrowserApi.CN_PREFIX_LEGACY.length());
        }
        radioCurrentTag = tag;
        // 记住当前层级：切Tab/进播放页后回来能回到所在目录（""表示根层）
        try {
            if (isAdded()) {
                requireContext().getSharedPreferences("last_played", Context.MODE_PRIVATE)
                        .edit().putString("radio_nav_tag", tag == null ? "" : tag).apply();
            }
        } catch (Exception ignored) {}
        if (tag == null) {
            // 根层：目录卡片（分类）
            List<BrowseItem> items = new ArrayList<>();
            for (String t : RadioBrowserApi.TAGS) {
                items.add(BrowseItem.radioCategory(t));
            }
            // 自定义清单：根层只出一张"个人"目录卡，内部再分文档分类
            if (RadioBrowserApi.hasCustomData(requireContext())) {
                items.add(BrowseItem.radioCategory(RadioBrowserApi.CUSTOM_ROOT));
            }
            // 电台收藏（与歌曲收藏分开存储，播放页收藏按钮写入）
            items.add(BrowseItem.radioCategory(RadioBrowserApi.TAG_FAVORITE));
            browseAdapter.setItems(items);
            lastLoadedBiliUrl = null;
            pathBar.setVisibility(View.GONE);
            btnWebDavSettings.setVisibility(View.GONE);
            btnBiliSettings.setVisibility(View.GONE);
            webdavSetupArea.setVisibility(View.GONE);
            browseLoading.setVisibility(View.GONE);
            rvBrowse.setVisibility(View.VISIBLE);
            updateCountText();
            return;
        }

        // 中国内地区：按地区（省/其他）分目录，港澳台为独立一级目录，进入地区后列全量
        if (RadioBrowserApi.TAG_CN.equals(tag)) { showChinaRegionDir(); return; }
        if (tag.startsWith(RadioBrowserApi.CN_PREFIX)) {
            showChinaRegionStations(tag.substring(RadioBrowserApi.CN_PREFIX.length()), tag);
            return;
        }

        // "个人"层：文档内分类目录卡（本地解析，同步显示）
        if (RadioBrowserApi.CUSTOM_ROOT.equals(tag)) {
            List<BrowseItem> catItems = new ArrayList<>();
            for (String c : RadioBrowserApi.customCategories(requireContext())) {
                catItems.add(BrowseItem.radioCategory(c));
            }
            browseAdapter.setItems(catItems);
            lastLoadedBiliUrl = null;
            pathBar.setVisibility(View.VISIBLE);
            tvBrowsePath.setText("/ " + RadioBrowserApi.CUSTOM_ROOT);
            btnWebDavSettings.setVisibility(View.GONE);
            btnBiliSettings.setVisibility(View.GONE);
            webdavSetupArea.setVisibility(View.GONE);
            browseLoading.setVisibility(View.GONE);
            rvBrowse.setVisibility(View.VISIBLE);
            updateCountText();
            return;
        }

        // 分类层：有进程内缓存直接还原（播放页返回/切 Tab 重进秒开），否则 loading → 拉取台列表
        pathBar.setVisibility(View.VISIBLE);
        btnWebDavSettings.setVisibility(View.GONE);
        btnBiliSettings.setVisibility(View.GONE);
        tvBrowsePath.setText(RadioBrowserApi.isCustomCategory(requireContext(), tag)
                ? "/ " + RadioBrowserApi.CUSTOM_ROOT + " / " + tag : "/ " + tag);
        webdavSetupArea.setVisibility(View.GONE);

        final String finalTag = tag;
        List<Song> memStations = RadioBrowserApi.memStations(finalTag);
        if (memStations != null) {
            List<BrowseItem> memItems = new ArrayList<>();
            for (Song s : memStations) memItems.add(BrowseItem.radioStation(s));
            browseLoading.setVisibility(View.GONE);
            rvBrowse.setVisibility(View.VISIBLE);
            browseAdapter.setItems(memItems);
            lastLoadedBiliUrl = null;
            updateCountText();
            maybeProbeRadioStations(finalTag, memStations);
            return;
        }

        rvBrowse.setVisibility(View.GONE);
        browseLoading.setVisibility(View.VISIBLE);

        executor.execute(() -> {
            List<Song> stations = fetchRadioStations(finalTag);
            // 网络拉取成功：写进程内缓存，供播放页返回/切 Tab 重进秒开
            if (stations != null && !stations.isEmpty()) {
                RadioBrowserApi.putMemStations(requireContext(), finalTag, stations);
            }
            List<BrowseItem> browseItems = new ArrayList<>();
            if (stations != null) {
                for (Song s : stations) {
                    browseItems.add(BrowseItem.radioStation(s));
                }
            }
            runOnUi(() -> {
                // 加载期间已切走 Tab 或换目录：丢弃结果，防电台列表覆盖其他 Tab 内容
                if (isActivityGone() || currentTab != 4 || !finalTag.equals(radioCurrentTag)) return;
                browseLoading.setVisibility(View.GONE);
                rvBrowse.setVisibility(View.VISIBLE);
                browseAdapter.setItems(browseItems);
                lastLoadedBiliUrl = null;
                updateCountText();
                if (browseItems.isEmpty()) {
                    // 收藏为空或加载失败：保留在当前层，计数文本显示 0 个电台
                }
                // ③电台智能测速：首屏未测台主动探测，完成后按实测延迟重排
                maybeProbeRadioStations(finalTag, stations);
            });
        });
    }

    /**
     * ③电台智能测速：设置开启时（不限网络类型），对当前分类前 20 台中未测且未判死的发起首包探测；
     * 完成后按实测延迟重排（未测保持原序在后）。收藏/个人自定义分类不主动探测只重排已有数据。
     */
    private void maybeProbeRadioStations(String tag, List<Song> stations) {
        if (stations == null || stations.isEmpty()) return;
        android.content.SharedPreferences prefs = requireContext()
                .getSharedPreferences(SettingsFragment.PREFS_NAME, android.content.Context.MODE_PRIVATE);
        boolean probeOn = prefs.getBoolean(SettingsFragment.KEY_RADIO_PROBE, false)
                && !RadioBrowserApi.TAG_FAVORITE.equals(tag)
                && !RadioBrowserApi.isCustomCategory(requireContext(), tag);
        resortRadioByDelay(tag, stations); // 先按已有数据（播过/历史探测）重排
        if (!probeOn) return;
        RadioMetricsStore store = RadioMetricsStore.get(requireContext());
        List<Song> toProbe = new ArrayList<>();
        for (Song s : stations) {
            String uuid = s.filePath != null && s.filePath.startsWith("radio://")
                    ? s.filePath.substring(7) : "";
            if (uuid.isEmpty()) continue;
            // 已测过的不重测；连续失败达上限的判死，不再白跑连接
            if (store.getDelay(uuid) == null
                    && store.getFails(uuid) < RadioStreamProber.PROBE_FAIL_LIMIT) toProbe.add(s);
            if (toProbe.size() >= 20) break; // 只测首屏约 20 台
        }
        if (toProbe.isEmpty()) return;
        RadioStreamProber.probeAll(requireContext(), toProbe, results ->
                runOnUi(() -> resortRadioByDelay(tag, stations)));
    }

    /** 按实测延迟升序重排当前分类（未测/失败保持原相对序排在已测之后），仍在该分类且停在电台 Tab 才刷新 */
    private void resortRadioByDelay(String tag, List<Song> stations) {
        // 测速回调可能几秒后才到：期间已切到其他 Tab 时丢弃，防覆盖其他 Tab 列表
        if (currentTab != 4 || !tag.equals(radioCurrentTag) || stations == null || stations.isEmpty()) return;
        RadioMetricsStore store = RadioMetricsStore.get(requireContext());
        List<Song> sorted = new ArrayList<>(stations);
        java.util.Collections.sort(sorted, (a, b) -> {
            Integer da = delayOf(store, a), db = delayOf(store, b);
            if (da == null && db == null) return 0;
            if (da == null) return 1;
            if (db == null) return -1;
            return Integer.compare(da, db);
        });
        if (sorted.equals(stations)) return; // 顺序无变化不重刷
        List<BrowseItem> items = new ArrayList<>();
        for (Song s : sorted) items.add(BrowseItem.radioStation(s));
        browseAdapter.setItems(items);
        updateCountText();
    }

    private static Integer delayOf(RadioMetricsStore store, Song s) {
        return s.filePath != null && s.filePath.startsWith("radio://")
                ? store.getDelay(s.filePath.substring(7)) : null;
    }

    /** 中国内地区一级：按地区分组展示目录（省/其他，港澳台已独立一级） */
    private void showChinaRegionDir() {
        pathBar.setVisibility(View.VISIBLE);
        tvBrowsePath.setText("/ " + RadioBrowserApi.TAG_CN);
        btnWebDavSettings.setVisibility(View.GONE);
        btnBiliSettings.setVisibility(View.GONE);
        webdavSetupArea.setVisibility(View.GONE);
        rvBrowse.setVisibility(View.GONE);
        browseLoading.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            java.util.LinkedHashMap<String, List<Song>> groups =
                    RadioBrowserApi.fetchChinaRegions(requireContext());
            List<BrowseItem> items = new ArrayList<>();
            for (java.util.Map.Entry<String, List<Song>> e : groups.entrySet()) {
                items.add(BrowseItem.radioRegionCard(e.getKey(), e.getValue().size()));
            }
            runOnUi(() -> {
                if (currentTab != 4 || !RadioBrowserApi.TAG_CN.equals(radioCurrentTag)) return; // 加载期间已切走/离开
                browseLoading.setVisibility(View.GONE);
                rvBrowse.setVisibility(View.VISIBLE);
                browseAdapter.setItems(items);
                lastLoadedBiliUrl = null;
                updateCountText();
            });
        });
    }

    /** 中国区二级：展示某地区全部台（不限量），复用探测/重排逻辑 */
    private void showChinaRegionStations(String region, String tag) {
        pathBar.setVisibility(View.VISIBLE);
        tvBrowsePath.setText("/ " + RadioBrowserApi.TAG_CN + " / " + region);
        btnWebDavSettings.setVisibility(View.GONE);
        btnBiliSettings.setVisibility(View.GONE);
        webdavSetupArea.setVisibility(View.GONE);
        rvBrowse.setVisibility(View.GONE);
        browseLoading.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            List<Song> stations = RadioBrowserApi.chinaRegionSongs(requireContext(), region);
            List<BrowseItem> items = new ArrayList<>();
            for (Song s : stations) items.add(BrowseItem.radioStation(s));
            runOnUi(() -> {
                if (isActivityGone() || currentTab != 4 || !tag.equals(radioCurrentTag)) return;
                browseLoading.setVisibility(View.GONE);
                rvBrowse.setVisibility(View.VISIBLE);
                browseAdapter.setItems(items);
                lastLoadedBiliUrl = null;
                updateCountText();
                maybeProbeRadioStations(tag, stations);
            });
        });
    }

    private void navigateRadioBack() {
        // 中国地区层 → 中国地区目录层
        if (radioCurrentTag != null && radioCurrentTag.startsWith(RadioBrowserApi.CN_PREFIX)) {
            navigateRadioTo(RadioBrowserApi.TAG_CN);
            return;
        }
        // 自定义分类层（个人内部）：先回"个人"分类层，再回根层
        if (radioCurrentTag != null
                && RadioBrowserApi.isCustomCategory(requireContext(), radioCurrentTag)) {
            navigateRadioTo(RadioBrowserApi.CUSTOM_ROOT);
        } else {
            navigateRadioTo(null);
        }
    }


    /**
     * 电台分类台列表拉取（原 navigateRadioTo 内联逻辑抽出复用）：
     * 收藏/自定义分类纯本地，其余走网络；失败兜底读缓存 → 中国/热门再试种子
     */
    private List<Song> fetchRadioStations(String finalTag) {
        List<Song> stations = null;
        if (RadioBrowserApi.TAG_FAVORITE.equals(finalTag)) {
            stations = RadioFavoriteManager.loadFavorites(requireContext());
            if (stations == null) stations = new ArrayList<>();
        } else if (RadioBrowserApi.TAG_HOT.equals(finalTag)) {
            stations = RadioBrowserApi.fetchHot(50);
        } else if (RadioBrowserApi.TAG_CN.equals(finalTag)) {
            stations = RadioBrowserApi.fetchByCountry("China", 50);
        } else if (RadioBrowserApi.TAG_HKTW.equals(finalTag)) {
            // 一级“港澳台”：香港30 + 台湾15 + 澳门5，各自按票数排名取头部
            stations = RadioBrowserApi.fetchHktwTop(requireContext());
        } else if (RadioBrowserApi.isCustomCategory(requireContext(), finalTag)) {
            // 自定义清单分类：本地读 Download/jingxin_radio.json，不走网络
            stations = RadioBrowserApi.loadCustomStations(requireContext(), finalTag);
        } else {
            stations = RadioBrowserApi.fetchByTag(finalTag, 50);
        }
        // 目录失败兜底：读缓存 → 中国/热门再试种子（自定义分类纯本地，不走网络兜底）
        if ((stations == null || stations.isEmpty())
                && !RadioBrowserApi.TAG_FAVORITE.equals(finalTag)
                && !RadioBrowserApi.isCustomCategory(requireContext(), finalTag)) {
            String cacheKey = RadioBrowserApi.TAG_HOT.equals(finalTag) ? "hot"
                    : (RadioBrowserApi.TAG_CN.equals(finalTag) ? "cn" : "tag_" + finalTag);
            String cached = RadioBrowserApi.readCache(requireContext(), cacheKey,
                    24 * 60 * 60 * 1000L);
            if (cached != null) {
                stations = RadioBrowserApi.parseStationJson(cached);
            }
            if ((stations == null || stations.isEmpty())
                    && ("热门".equals(finalTag) || RadioBrowserApi.TAG_CN.equals(finalTag))) {
                stations = RadioBrowserApi.loadSeed(requireContext());
            }
        }
        return stations;
    }

    private String extractBiliDisplayPath(String url) {
        if (url == null) return "B站收藏夹";
        if (url.startsWith("bili://folder/")) return "收藏夹";
        if (url.startsWith("bili://video/")) return "列表";
        return url;
    }

    /**
     * 云盘路径栏文案：url 为根时返回 "/ 根名"；
     * 否则沿 cloudNavStack 依序拼出 "源名 / 父1 / 父2 / 当前"。
     * 名字来自 Provider 的目录名缓存（进入过的层级都有记录；冷恢复只回退到当前层名）
     */
    private String buildCloudPathLabel(String url) {
        if (activeNetSource == null) return null;
        CloudProvider provider = CloudProviders.of(requireContext(), activeNetSource);
        if (provider == null) return null;
        String rootLabel = provider.rootLabel();
        String rootRef = provider.root();
        if (url == null || url.equals(rootRef)) {
            return "/ " + rootLabel;
        }
        String curName = provider.nameOf(url);
        if (curName == null) return null; // 名字未知：保留旧文案，列表回来后修正
        StringBuilder sb = new StringBuilder("/ ").append(rootLabel);
        // 栈内即"进入路径"，依序取父目录名（根本身不重复拼名）
        for (String u : cloudNavStack) {
            if (u.equals(rootRef)) continue;
            String n = provider.nameOf(u);
            if (n != null) sb.append(" / ").append(n);
        }
        sb.append(" / ").append(curName);
        return sb.toString();
    }

    private String extractCloudDisplayPath(String url) {
        String musicUrl = activeNetSource != null ? activeNetSource.rootUrl() : "";
        if (musicUrl == null) musicUrl = "";
        if (url != null && !musicUrl.isEmpty() && url.startsWith(musicUrl)) {
            String rel = url.substring(musicUrl.length());
            return rel.endsWith("/") && rel.length() > 1 ? rel.substring(0, rel.length() - 1) : rel;
        }
        try {
            int pathStart = url.indexOf("/", url.indexOf("//") + 2);
            if (pathStart > 0) {
                return url.substring(pathStart);
            }
        } catch (Exception e) {
            // ignore
        }
        return url;
    }

    // ==================== 从浏览项播放 ====================

    private void playFromBrowse(BrowseItem clickedItem) {
        if (currentTab == 3) {
            playFromPlaylist(clickedItem);
            return;
        }
        List<BrowseItem> items = browseAdapter.getItems();
        List<Song> playlist = new ArrayList<>();
        int playIndex = 0;

        if (clickedItem.source == Song.SOURCE_LOCAL) {
            for (int i = 0; i < items.size(); i++) {
                BrowseItem item = items.get(i);
                if (!item.isDirectory && item.song != null) {
                    playlist.add(item.song);
                    if (item == clickedItem) {
                        playIndex = playlist.size() - 1;
                    }
                }
            }

            if (playlist.isEmpty()) return;

            Bundle args = new Bundle();
            Intent temp = new Intent();
            playlist.get(playIndex).toIntent(temp);
            if (temp.getExtras() != null) args.putAll(temp.getExtras());
            args.putInt("position", playIndex);

            if (currentTab == 3) {
                args.putString("playlist_mode", "favorites");
            } else {
                args.putString("playlist_mode", "folder");
                args.putInt("folder_size", playlist.size());
                ArrayList<String> paths = new ArrayList<>();
                for (Song s : playlist) paths.add(s.filePath);
                args.putStringArrayList("folder_song_paths", paths);
            }
            navigateToPlayer(args);

        } else {
            long idBase = 1000000;
            for (int i = 0; i < items.size(); i++) {
                BrowseItem item = items.get(i);
                if (!item.isDirectory) {
                    Song song;
                    if (item.song != null) {
                        song = item.song;
                    } else if (item.source == Song.SOURCE_BILI) {
                        continue;
                    } else {
                        WebDavScanner.DavItem davItem = new WebDavScanner.DavItem(
                                item.name, item.path, item.url, false,
                                item.size, item.modified, item.contentType);
                        song = WebDavScanner.davItemToSong(davItem, idBase++);
                    }
                    song.id = idBase++;
                    playlist.add(song);
                    if (item == clickedItem) {
                        playIndex = playlist.size() - 1;
                    }
                }
            }

            if (playlist.isEmpty()) return;

            saveWebDavPlaylist(playlist, playIndex);

            String playlistMode = "webdav";
            if (clickedItem.source == Song.SOURCE_BILI) {
                playlistMode = "bili";
            } else if (clickedItem.source == Song.SOURCE_RADIO) {
                playlistMode = "radio";
            }

            Bundle args = new Bundle();
            Intent temp = new Intent();
            playlist.get(playIndex).toIntent(temp);
            if (temp.getExtras() != null) args.putAll(temp.getExtras());
            args.putInt("position", playIndex);
            args.putString("playlist_mode", playlistMode);
            args.putBoolean("from_webdav", true);
            args.putInt("webdav_playlist_size", playlist.size());
            if (clickedItem.source == Song.SOURCE_BILI) {
                args.putString("bili_nav_url", biliCurrentUrl != null ? biliCurrentUrl : "");
            }
            navigateToPlayer(args);
        }
    }

    private void saveWebDavPlaylist(List<Song> playlist, int playIndex) {
        try {
            org.json.JSONArray arr = new org.json.JSONArray();
            for (Song song : playlist) {
                arr.put(song.toJson());
            }
            requireContext().getSharedPreferences("webdav_playlist", Context.MODE_PRIVATE)
                    .edit()
                    .putString("playlist", arr.toString())
                    .putInt("play_index", playIndex)
                    .apply();
        } catch (Exception e) {
            Log.e(TAG, "保存播放列表失败: " + e.getMessage());
        }
    }

    // ==================== 收藏歌曲点击 ====================

    private void onFavoriteSongClick(Song song) {
        Bundle args = new Bundle();
        Intent temp = new Intent();
        song.toIntent(temp);
        if (temp.getExtras() != null) args.putAll(temp.getExtras());
        args.putInt("position", songAdapter.getSongPositionInFavorites(song));
        args.putString("playlist_mode", "favorites");
        navigateToPlayer(args);
    }

    // ==================== 歌单 Tab ====================

    /** 歌单Tab列表层：收藏置顶 + 自建歌单 + 新建卡；卡片挂第一首歌供封面渲染 */
    private void loadPlaylistList() {
        currentPlaylistId = PLAYLIST_LAYER_LIST;
        currentPlaylistName = null;
        playlistBar.setVisibility(View.GONE);

        List<BrowseItem> items = new ArrayList<>();
        List<Song> favSongs = FavoriteManager.loadFavorites(favDir);
        BrowseItem favCard = BrowseItem.playlistCard("我的收藏",
                com.jingxin.jingxinmusic.model.Playlist.ID_FAVORITE, favSongs.size());
        if (!favSongs.isEmpty()) favCard.song = favSongs.get(0);
        items.add(favCard);
        playlistCache = com.jingxin.jingxinmusic.util.PlaylistManager.loadAll(requireContext());
        for (com.jingxin.jingxinmusic.model.Playlist pl : playlistCache) {
            List<Song> songs = com.jingxin.jingxinmusic.util.PlaylistManager
                    .loadSongs(requireContext(), pl.id);
            BrowseItem card = BrowseItem.playlistCard(pl.name, pl.id, songs.size());
            card.playlistIsRadio = pl.isRadio; // 空电台歌单也用电台图标（元数据首曲定型）
            if (!songs.isEmpty()) {
                card.song = songs.get(0); // 首曲封面
            }
            items.add(card);
        }
        items.add(BrowseItem.playlistCard("新建歌单", BrowseItem.PLAYLIST_ID_NEW, 0));

        browseAdapter.setItems(items);
        lastLoadedBiliUrl = null;
        updateCountText();
    }

    /** 歌单Tab详情层：曲目列表（收藏/自建） */
    private void loadPlaylistDetail() {
        playlistBar.setVisibility(View.VISIBLE);
        tvPlaylistTitle.setText(currentPlaylistName != null ? currentPlaylistName : "");
        playlistBar.post(() -> tvPlaylistTitle.setTextColor(
                dynamicBgEnabled ? (isNightMode ? 0x99FFFFFF : 0x99222222)
                        : ThemeColors.themedColor(isNightMode, ThemeColors.dayTextSecondary(), ThemeColors.nightTextSecondary())));
        List<Song> songs = loadCurrentPlaylistSongs();
        List<BrowseItem> items = new ArrayList<>();
        for (Song song : songs) {
            items.add(playlistSongItem(song));
        }
        browseAdapter.setItems(items);
        lastLoadedBiliUrl = null;
        updateCountText();
    }

    /** 当前详情层歌单的曲目（收藏转发 FavoriteManager，自建读 PlaylistManager） */
    private List<Song> loadCurrentPlaylistSongs() {
        if (currentPlaylistId == com.jingxin.jingxinmusic.model.Playlist.ID_FAVORITE) {
            return FavoriteManager.loadFavorites(favDir);
        }
        return com.jingxin.jingxinmusic.util.PlaylistManager.loadSongs(requireContext(), currentPlaylistId);
    }

    /** 按音源分派 BrowseItem（歌单详情层，四源字段齐全可直接播放/加载封面） */
    private BrowseItem playlistSongItem(Song song) {
        switch (song.sourceType) {
            case Song.SOURCE_BILI: return BrowseItem.biliSong(song);
            case Song.SOURCE_RADIO: return BrowseItem.radioStation(song);
            case Song.SOURCE_WEBDAV: return BrowseItem.webdavSongFull(song);
            default: return BrowseItem.localSong(song);
        }
    }

    /** 列表层歌单卡点击：新建 / 打开收藏 / 打开自建 */
    private void onPlaylistCardClick(BrowseItem item) {
        if (item.playlistId == BrowseItem.PLAYLIST_ID_NEW) {
            showCreatePlaylistDialog();
        } else {
            currentPlaylistId = item.playlistId;
            currentPlaylistName = item.name;
            loadPlaylistDetail();
        }
    }

    /** 长按：列表层自建歌单卡→重命名/删除；详情层曲目卡→上移/下移/移出 */
    private boolean onPlaylistLongClick(BrowseItem item) {
        if (item.source == BrowseItem.SOURCE_PLAYLIST) {
            if (item.playlistId == com.jingxin.jingxinmusic.model.Playlist.ID_FAVORITE
                    || item.playlistId == BrowseItem.PLAYLIST_ID_NEW) {
                return false;
            }
            showManagePlaylistDialog(item);
            return true;
        } else if (!item.isDirectory && item.song != null) {
            showPlaylistSongMenu(item);
            return true;
        }
        return false;
    }

    /** 歌单外四Tab长按歌曲卡：WebDAV 现场构造 Song（同 playFromBrowse 播放链路）；song 缺失的卡不响应 */
    private boolean onSongCardLongClick(BrowseItem item) {
        if (item.isDirectory || item.source == BrowseItem.SOURCE_PLAYLIST) return false;
        Song song = item.song;
        if (song == null && item.source == Song.SOURCE_WEBDAV) {
            WebDavScanner.DavItem davItem = new WebDavScanner.DavItem(
                    item.name, item.path, item.url, false,
                    item.size, item.modified, item.contentType);
            song = WebDavScanner.davItemToSong(davItem, 0);
        }
        if (song == null || song.title == null || song.title.isEmpty()) return false;
        showAddToPlaylistDialog(song);
        return true;
    }

    // ==================== 末级目录 → 新建歌单（长按目录卡） ====================

    /**
     * 长按末级目录卡：目录下全部歌曲新建为歌单，歌单名=目录名。
     * 覆盖本地/云(WebDAV)/B站/电台四类目录；含子目录（非末级）或空目录不响应。
     * 同名歌单已存在时，弹窗内提示并提供「并入」选项。
     */
    private boolean onDirectoryCardLongClick(BrowseItem item) {
        if (!item.isDirectory || item.source == BrowseItem.SOURCE_PLAYLIST) return false;
        final String dirName = item.name != null ? item.name.trim() : "";
        if (dirName.isEmpty()) return false;
        final Context ctx = requireContext();
        // 云盘目录：长按 = 设根目录菜单（建歌单只对末级目录有效，云盘目录多为含子目录的层级）
        if (CloudRefs.isCloudRef(item.url)
                && activeNetSource != null && activeNetSource.isCloudDrive()) {
            showCloudSetRootDialog(item);
            return true;
        }
        executor.execute(() -> {
            List<Song> songs = collectDirectorySongs(item, ctx);
            runOnUi(() -> {
                if (isActivityGone()) return;
                // 非末级（含子目录）或空目录：长按不响应
                if (songs == null || songs.isEmpty()) return;
                showCreatePlaylistFromDirectoryDialog(dirName, songs);
            });
        });
        return true;
    }

    /** 云盘目录长按菜单：设为根目录 / 恢复默认根（统一左侧弹窗风格；天翼与阿里共用） */
    private void showCloudSetRootDialog(BrowseItem item) {
        final Context ctx = requireContext();
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        float sf = playlistPopupScale(3);
        android.widget.LinearLayout container =
                buildPlaylistPanelContainer(ctx, "根目录设置", sf);
        android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        // 设为根
        list.addView(buildPlaylistPanelItem(ctx, "设为根目录 · " + item.name, false, false, sf, v -> {
            popup.dismiss();
            NetSource src = NetSourceStore.getInstance(requireContext()).get(activeNetSource.id);
            if (src != null && src.isCloudDrive()) {
                if (src.isAliyun()) {
                    // 阿里：driveId 取当前引用，folderId 即 item.path
                    String body = item.url != null && item.url.startsWith("aliyun://")
                            ? item.url.substring("aliyun://".length()) : "";
                    String driveId = body.contains("/") ? body.substring(0, body.indexOf('/')) : "";
                    src.aliyunRootDrive = driveId;
                    src.aliyunRootId = item.path;
                    src.aliyunRootName = item.name;
                } else if (src.isBaidu()) {
                    // 百度：rootPath 存根路径（webdav 同字段，BaiduProvider.root() 直接读）
                    String path = com.jingxin.jingxinmusic.cloud.BaiduProvider
                            .dirPathOfRef(item.url);
                    src.rootPath = path != null ? path : "/";
                } else {
                    src.c189RootId = item.path;   // path 即 folderId
                    src.c189RootName = item.name;
                }
                NetSourceStore.getInstance(requireContext()).upsert(src);
                activeNetSource = src;
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                if (src.isAliyun()) AliyunProvider.clearLabels(ctx);
                else if (src.isBaidu()) BaiduProvider.clearLabels(ctx);
                else Cloud189Provider.clearLabels(ctx);
                // 关键：连同持久化导航一起清，否则 loadWebDavItems 的 restore 会把旧 -11 层级恢复回来
                clearCloud189NavState();
                android.widget.Toast.makeText(ctx, "已设为根目录：" + item.name, android.widget.Toast.LENGTH_SHORT).show();
                loadWebDavItems();
            }
        }));
        // 恢复整个云盘
        boolean hasCustomRoot = activeNetSource.isAliyun()
                ? (activeNetSource.aliyunRootId != null && !activeNetSource.aliyunRootId.isEmpty())
                : activeNetSource.isBaidu()
                ? (activeNetSource.rootPath != null && !activeNetSource.rootPath.isEmpty()
                    && !"/".equals(activeNetSource.rootPath))
                : (activeNetSource.c189RootId != null && !activeNetSource.c189RootId.isEmpty());
        list.addView(buildPlaylistPanelItem(ctx, hasCustomRoot
                ? "恢复为默认" : "当前：默认根", false, !hasCustomRoot, sf, v -> {
            popup.dismiss();
            NetSource src = NetSourceStore.getInstance(requireContext()).get(activeNetSource.id);
            if (src != null && src.isCloudDrive()) {
                if (src.isAliyun()) {
                    src.aliyunRootDrive = null;
                    src.aliyunRootId = null;
                    src.aliyunRootName = null;
                } else if (src.isBaidu()) {
                    src.rootPath = null;
                } else {
                    src.c189RootId = null;
                    src.c189RootName = null;
                }
                NetSourceStore.getInstance(requireContext()).upsert(src);
                activeNetSource = src;
                cloudCurrentUrl = null;
                cloudNavStack.clear();
                if (src.isAliyun()) AliyunProvider.clearLabels(ctx);
                else if (src.isBaidu()) BaiduProvider.clearLabels(ctx);
                else Cloud189Provider.clearLabels(ctx);
                clearCloud189NavState();
                android.widget.Toast.makeText(ctx, "已恢复为默认根", android.widget.Toast.LENGTH_SHORT).show();
                loadWebDavItems();
            }
        }));
        list.addView(buildPlaylistPanelItem(ctx, "取消", false, false, sf, v -> popup.dismiss()));
        equalizePlaylistItemWidth(list);
        showPlaylistPanelPopup(popup, ctx, container, list, sf);
    }

    /**
     * 取目录下全部歌曲：全为歌曲（无子目录）才返回非空；含子目录/异常返回 null（视为非末级）
     */
    private List<Song> collectDirectorySongs(BrowseItem item, Context ctx) {
        try {
            if (item.source == Song.SOURCE_LOCAL) {
                List<BrowseItem> level = LocalDirectoryScanner.buildLevel(allSongs, item.path);
                List<Song> songs = new ArrayList<>();
                for (BrowseItem bi : level) {
                    if (bi.isDirectory) return null;
                    if (bi.song != null) songs.add(bi.song);
                }
                return songs;
            }
            if (item.source == Song.SOURCE_WEBDAV) {
                // 云盘目录：url 为 scheme://id，按引用取 Provider 列目录
                if (CloudRefs.isCloudRef(item.url)) {
                    try {
                        CloudProvider provider = CloudProviders.forRef(ctx, item.url);
                        if (provider == null) return null;
                        List<Song> songs = new ArrayList<>();
                        for (CloudItem ci : provider.listDir(item.url)) {
                            if (ci.isDirectory) return null;
                            songs.add(WebDavScanner.davItemToSong(new WebDavScanner.DavItem(
                                    ci.name, ci.path, ci.url, false, ci.size, ci.modified,
                                    ci.contentType), 0));
                        }
                        return songs;
                    } catch (Exception e) {
                        return null;
                    }
                }
                // WebDAV：按 URL 找归属源（多源），找不到按激活源兜底
                NetSource src = NetSourceStore.getInstance(ctx).matchByUrl(item.url);
                if (src == null) src = NetSourceStore.getInstance(ctx).activeWebDav();
                if (src == null) return null;
                WebDavScanner scanner = new WebDavScanner(src);
                List<WebDavScanner.DavItem> davItems = scanner.listDirectory(item.url);
                List<Song> songs = new ArrayList<>();
                for (WebDavScanner.DavItem di : davItems) {
                    if (di.isDirectory) return null;
                    songs.add(WebDavScanner.davItemToSong(di, 0));
                }
                return songs;
            }
            if (item.source == Song.SOURCE_BILI) {
                BiliConfig config = new BiliConfig(ctx);
                if (item.biliBvid != null && !item.biliBvid.isEmpty()) {
                    // 多P视频目录：分P列表即末级
                    List<BiliApi.VideoPage> pages = BiliApi.getVideoPages(item.biliBvid, config);
                    List<Song> songs = new ArrayList<>();
                    if (pages != null) {
                        String upperName = item.biliUpperName != null ? item.biliUpperName : "";
                        String videoTitle = item.biliVideoTitle != null ? item.biliVideoTitle : "";
                        for (BiliApi.VideoPage vp : pages) {
                            String partTitle = (vp.part != null && !vp.part.isEmpty()
                                    && !vp.part.equals(videoTitle)) ? vp.part
                                    : (pages.size() > 1 ? videoTitle + " P" + vp.page : videoTitle);
                            songs.add(Song.fromBili(item.biliBvid, partTitle, upperName,
                                    vp.duration, item.biliCover, vp.cid, vp.page, videoTitle));
                        }
                    }
                    return songs;
                }
                if (item.biliFolderId > 0) {
                    // 收藏夹：内含多P视频（子目录）则非末级
                    List<BiliApi.FavoriteItem> favs = BiliApi.getFavoriteItems(item.biliFolderId, config);
                    List<Song> songs = new ArrayList<>();
                    for (BiliApi.FavoriteItem fi : favs) {
                        if (fi.pageCount > 1) return null;
                        songs.add(Song.fromBili(fi.bvid, fi.title, fi.upperName, fi.duration, fi.cover));
                    }
                    return songs;
                }
                return null;
            }
            if (item.source == Song.SOURCE_RADIO) {
                String tag = item.path != null && item.path.startsWith("radio://tag/")
                        ? item.path.substring("radio://tag/".length()) : null;
                // “个人”层/中国地区目录层是目录（非末级）；其余分类/地区=台列表
                if (tag == null || tag.isEmpty() || RadioBrowserApi.CUSTOM_ROOT.equals(tag)
                        || RadioBrowserApi.TAG_CN.equals(tag)) return null;
                if (tag.startsWith(RadioBrowserApi.CN_PREFIX)) {
                    List<Song> regionSongs = RadioBrowserApi.chinaRegionSongs(requireContext(),
                            tag.substring(RadioBrowserApi.CN_PREFIX.length()));
                    return regionSongs.isEmpty() ? null : regionSongs;
                }
                return fetchRadioStations(tag);
            }
        } catch (Exception e) {
        }
        return null;
    }

    /**
     * 末级目录 → 新建/添加到歌单弹窗：标题=目录名。
     * 列表 = 「创建歌单」+ 所有已有歌单 + 「取消」，点任一歌单即把本目录全部歌曲加入该歌单。
     * 不做电台↔歌曲类型互斥过滤；「创建」遇同名歌单时并入同名，避免重名。
     */
    private void showCreatePlaylistFromDirectoryDialog(final String dirName, final List<Song> songs) {
        final Context ctx = requireContext();
        final List<com.jingxin.jingxinmusic.model.Playlist> playlists =
                com.jingxin.jingxinmusic.util.PlaylistManager.loadAll(ctx);

        float sf = playlistPopupScale(playlists.size() + 2);
        android.widget.LinearLayout container = buildPlaylistPanelContainer(ctx, dirName, sf);
        android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();

        // 创建歌单（同名已存在则并入同名，避免重名）
        list.addView(buildPlaylistPanelItem(ctx, "创建歌单 · " + songs.size() + " 首",
                false, false, sf, v -> {
                    popup.dismiss();
                    com.jingxin.jingxinmusic.model.Playlist same = null;
                    for (com.jingxin.jingxinmusic.model.Playlist pl
                            : com.jingxin.jingxinmusic.util.PlaylistManager.loadAll(ctx)) {
                        if (dirName.equals(pl.name)) {
                            same = pl;
                            break;
                        }
                    }
                    if (same != null) {
                        int added = addSongsToPlaylist(ctx, same.id, songs);
                        android.widget.Toast.makeText(ctx,
                                added == 0 ? "同名歌单已存在，歌曲已全部在《" + dirName + "》中"
                                        : "同名歌单已存在，已并入《" + dirName + "》，新增 " + added + " 首",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    com.jingxin.jingxinmusic.model.Playlist pl =
                            com.jingxin.jingxinmusic.util.PlaylistManager.create(ctx, dirName);
                    if (pl == null) {
                        android.widget.Toast.makeText(ctx, "创建失败",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    addSongsToPlaylist(ctx, pl.id, songs);
                    android.widget.Toast.makeText(ctx, "已创建《" + dirName + "》并加入 " + songs.size() + " 首",
                            android.widget.Toast.LENGTH_SHORT).show();
                }));

        // 已有歌单：点即把本目录歌曲加入
        for (final com.jingxin.jingxinmusic.model.Playlist pl : playlists) {
            list.addView(buildPlaylistPanelItem(ctx, pl.name, false, false, sf, v -> {
                popup.dismiss();
                int added = addSongsToPlaylist(ctx, pl.id, songs);
                android.widget.Toast.makeText(ctx,
                        added == 0 ? "《" + pl.name + "》中已包含这些歌曲"
                                : "已添加 " + added + " 首到《" + pl.name + "》",
                        android.widget.Toast.LENGTH_SHORT).show();
            }));
        }

        list.addView(buildPlaylistPanelItem(ctx, "取消", false, false, sf, v -> popup.dismiss()));

        equalizePlaylistItemWidth(list);
        showPlaylistPanelPopup(popup, ctx, container, list, sf);
    }

    /** 把一组歌曲写入歌单（去重由 addSong 处理），返回实际新增数量 */
    private int addSongsToPlaylist(Context ctx, long playlistId, List<Song> songs) {
        int added = 0;
        for (Song s : songs) {
            if (com.jingxin.jingxinmusic.util.PlaylistManager.addSong(ctx, playlistId, s)) added++;
        }
        return added;
    }

    // ==================== 添加到歌单浮窗（完全套用播放页动效/装扮弹窗风格） ====================
    // 视觉规格唯一事实源同 PlayerFragment 选择类弹窗模板：贴左垂直居中、容器 pad10/20%黑/
    // 左直角右圆角 r16、标题 18sp 主题色、item 16sp/140dp 定宽胶囊/三态色（青色发光选中/
    // 暗灰禁用/灰底普通）/焦点态；列表区限高 80% 滚动；超高屏 maxSf 收缩。

    /** 缩放系数：同播放页 panelScaleFactor（横屏 0.03/竖屏 0.0188 锚点，超高屏按内容高反算收缩） */
    private float playlistPopupScale(int itemCount) {
        android.util.DisplayMetrics dm = requireContext().getResources().getDisplayMetrics();
        float density = dm.density;
        int viewH = dm.heightPixels;
        // 乐酷悬浮态按悬浮窗高度算缩放（与 PlaylistPopupUI.scale 同基准），弹窗不超出悬浮区
        int fh = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.floatHeightPx();
        if (fh > 0) viewH = fh;
        float basePx = android.util.TypedValue.applyDimension(
                android.util.TypedValue.COMPLEX_UNIT_SP, 16, dm);
        boolean landscape = dm.widthPixels > dm.heightPixels * 1.2f;
        float sf = Math.max(1f, viewH * (landscape ? 0.03f : 0.0188f) / basePx);
        float heightFactor = 20f + 18f * 1.33f + 12f
                + itemCount * (16f * 1.33f + 28f + 8f);
        float maxSf = viewH * 0.85f / (heightFactor * density);
        if (sf > maxSf) sf = maxSf;
        return sf;
    }

    /**
     * 弹窗容器背景（双层 LayerDrawable）：
     * 底层 = 昼 90% 浅白 / 夜 90% 黑（不透明度主体，压住底部内容）；
     * 顶层 = 封面主色动态渐变 60% 渗透（bgGradientDynamic 同款），形成色彩感
     * 同时底色的深浅属性（昼亮夜暗）主导可视亮度。无封面主色时顶层退回主题渐变。
     * 圆角左直右随 sf。封面切歌时主色由主页维护进 ThemeColors，弹窗即时取用。
     */
    private android.graphics.drawable.LayerDrawable playlistPanelBg(float density, float sf) {
        float r = 16 * density * sf;
        // 底层：90% 浅白 / 90% 黑
        android.graphics.drawable.GradientDrawable base =
                new android.graphics.drawable.GradientDrawable();
        base.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        base.setColor(isNightMode ? 0xE6101010 : 0xE6F2F2F0);
        // 顶层：封面动态渐变 60% 渗透
        int dominant = ThemeColors.getDominantColor();
        android.graphics.drawable.GradientDrawable grad = (dominant != -1)
                ? ThemeColors.bgGradientDynamic(isNightMode, dominant)
                : ThemeColors.bgGradient(isNightMode);
        grad.setCornerRadii(new float[]{0, 0, r, r, r, r, 0, 0});
        grad.setAlpha(153); // 60% 渗透：色彩可见，底色亮度主导
        return new android.graphics.drawable.LayerDrawable(
                new android.graphics.drawable.Drawable[]{base, grad});
    }

        /** 标准面板容器：左直角右圆角、pad10、含标题钉顶；昼 90% 浅白 / 夜 90% 黑底，标题色随日夜 */
    private android.widget.LinearLayout buildPlaylistPanelContainer(Context ctx, String titleText, float sf) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout container = new android.widget.LinearLayout(ctx);
        container.setOrientation(android.widget.LinearLayout.VERTICAL);
        container.setPadding(
                (int) (10 * density * sf), (int) (10 * density * sf),
                (int) (10 * density * sf), (int) (10 * density * sf));
        container.setBackground(playlistPanelBg(density, sf));

        android.widget.TextView title = new android.widget.TextView(ctx);
        title.setText(titleText);
        title.setTextColor(tabActiveColor()); // 与选中 Tab 文字同色（含动态取色模式）
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 18 * density * sf);
        title.setGravity(android.view.Gravity.CENTER);
        title.setSingleLine(true);
        title.setPadding(0, 0, 0, (int) (12 * density * sf));
        container.addView(title);
        // 容器最小宽度 = 标题自然宽 + 左右 padding（长标题如删除确认不截断，完整显示）
        title.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        int titleNeed = title.getMeasuredWidth() + (int) (20 * density * sf);
        container.setMinimumWidth(titleNeed);
        return container;
    }

    /**
     * 单列选项 item：自适应文字宽度圆角矩形式（不折行、所有项等宽对齐）、焦点态、
     * 三态底色（disabled 优先于 selected），圆角 8dp 随 sf；夜间浅字/日间深字随日夜
     */
    private android.widget.TextView buildPlaylistPanelItem(Context ctx, String text, boolean selected,
                                                             boolean disabled, float sf,
                                                             View.OnClickListener onClick) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.TextView item = new android.widget.TextView(ctx);
        item.setText(text);
        item.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 16 * density * sf);
        item.setGravity(android.view.Gravity.CENTER);
        item.setSingleLine(true); // 禁止折行；超长由外层统一宽度控制
        item.setPadding(
                (int) (20 * density * sf), (int) (14 * density * sf),
                (int) (20 * density * sf), (int) (14 * density * sf));
        item.setFocusable(!disabled);
        CompatUtil.setForegroundCompat(item, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));

        // 圆角矩形底（8dp 随 sf）：色值随日夜选对比色系
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(10 * density * sf);
        if (disabled) {
            item.setTextColor(isNightMode ? 0xFF7A7A7A : 0xFF9A9A9A);
            bg.setColor(isNightMode ? 0x992A2A2A : 0x99D8D8D4);
        } else if (selected) {
            item.setTextColor(ThemeColors.SPECTRUM_POPUP_SELECTED_TEXT);
            bg.setColor(android.graphics.Color.argb(200, 0, 230, 180)); // 青色发光选中（不透明度提升）
        } else {
            item.setTextColor(isNightMode ? 0xFFE8E8E8 : 0xFF303030);
            bg.setColor(isNightMode ? 0x99323232 : 0x99FFFFFF); // 夜深灰/日纯白圆角块
        }
        item.setBackground(bg);

        // 先取自然文字宽度（含内边距），后续由调用方统一拉齐为最长项宽度
        item.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        item.setTag(item.getMeasuredWidth());
        int natural = item.getMeasuredWidth() > 0 ? item.getMeasuredWidth() : (int) (140 * density * sf);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                natural, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (6 * density * sf), (int) (4 * density * sf),
                (int) (6 * density * sf), (int) (4 * density * sf));
        item.setLayoutParams(lp);
        item.setOnClickListener(onClick);
        return item;
    }

    /**
     * 填满型选项 item：宽度 MATCH_PARENT（随弹窗宽度=标题宽度伸缩，歌曲菜单等长标题场景用），
     * 其余视觉规格同 buildPlaylistPanelItem（圆角矩形/三态色/焦点态/单行）
     */
    private android.widget.TextView buildPlaylistFullWidthItem(Context ctx, String text, float sf,
                                                               View.OnClickListener onClick) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.TextView item = new android.widget.TextView(ctx);
        item.setText(text);
        item.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 16 * density * sf);
        item.setGravity(android.view.Gravity.CENTER);
        item.setSingleLine(true);
        item.setPadding(
                (int) (20 * density * sf), (int) (14 * density * sf),
                (int) (20 * density * sf), (int) (14 * density * sf));
        item.setFocusable(true);
        CompatUtil.setForegroundCompat(item, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));
        item.setTextColor(isNightMode ? 0xFFE8E8E8 : 0xFF303030);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(10 * density * sf);
        bg.setColor(isNightMode ? 0x99323232 : 0x99FFFFFF);
        item.setBackground(bg);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (6 * density * sf), (int) (4 * density * sf),
                (int) (6 * density * sf), (int) (4 * density * sf));
        item.setLayoutParams(lp);
        item.setOnClickListener(onClick);
        return item;
    }

    /** 拉齐列表内全部 item 宽度为最宽项（等宽对齐不折行）：在所有项 addView 完成后调 */
    private void equalizePlaylistItemWidth(android.widget.LinearLayout list) {
        int max = 0;
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            Object tag = c.getTag();
            if (tag instanceof Integer) max = Math.max(max, (Integer) tag);
        }
        if (max <= 0) return;
        // 乐酷悬浮态：限宽按悬浮窗算，长文本项不得把面板撑出悬浮区
        int fw = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.floatWidthPx();
        if (fw > 0) {
            int cap = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.maxWidth(requireContext())
                    - (int) (20 * getResources().getDisplayMetrics().density);
            if (max > cap) max = cap;
        }
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            Object tag = c.getTag();
            if (!(tag instanceof Integer)) continue;
            android.widget.LinearLayout.LayoutParams lp =
                    (android.widget.LinearLayout.LayoutParams) c.getLayoutParams();
            lp.width = max;
            c.setLayoutParams(lp);
        }
    }

    /** 统一收尾：列表区装入限高 ScrollView（80% 屏高）→ PopupWindow 贴左垂直居中（同播放页 showPanelPopup） */
    private void showPlaylistPanelPopup(android.widget.PopupWindow popup, Context ctx,
                                        android.widget.LinearLayout container,
                                        android.widget.LinearLayout list, float sf) {
        float density = getResources().getDisplayMetrics().density;

        // 可用高锚定两条流光线：上=标题栏底线 title_accent_line，下=迷你播放栏顶线 mini_shimmer_line，
        // 各留 5px 上下边距；流光线不可见（未播放）时退回 80% 屏高居中
        int topY = -1, bottomY = -1;
        int[] loc = new int[2];
        if (titleAccentLine != null && titleAccentLine.getVisibility() == View.VISIBLE
                && titleAccentLine.getHeight() > 0) {
            titleAccentLine.getLocationOnScreen(loc);
            topY = loc[1] + titleAccentLine.getHeight();
        }
        if (miniShimmerLine != null && miniShimmerLine.getVisibility() == View.VISIBLE
                && miniShimmerLine.getHeight() > 0 && miniShimmerLine.getWidth() > 0) {
            miniShimmerLine.getLocationOnScreen(loc);
            bottomY = loc[1];
        } else if (miniPlayer != null && miniPlayer.getVisibility() == View.VISIBLE
                && miniPlayer.getHeight() > 0) {
            // 迷你栏可见但流光线未显示：用迷你栏顶边近似
            miniPlayer.getLocationOnScreen(loc);
            bottomY = loc[1];
        }
        int maxListH;
        int popupTopY = -1; // 弹窗应处的屏幕 Y（上流光线+5px）
        if (topY >= 0 && bottomY > topY) {
            // 播放中：弹窗整体精确填满区间（顶=上流光线+5px，底=下流光线-5px）
            popupTopY = topY + 5;
            maxListH = bottomY - 5 - popupTopY;
        } else if (topY >= 0) {
            // 未播放（无下流光线/迷你栏）：顶=上流光线+5px，底=版权栏-2px
            int copyrightY = -1;
            if (tvCopyright != null && tvCopyright.getVisibility() == View.VISIBLE
                    && tvCopyright.getHeight() > 0) {
                int[] cLoc = new int[2];
                tvCopyright.getLocationOnScreen(cLoc);
                copyrightY = cLoc[1];
            }
            popupTopY = topY + 5;
            if (copyrightY > popupTopY) {
                maxListH = copyrightY - 2 - popupTopY;
            } else {
                maxListH = (int) (getResources().getDisplayMetrics().heightPixels * 0.80f);
            }
        } else {
            maxListH = (int) (getResources().getDisplayMetrics().heightPixels * 0.80f);
        }
        // 乐酷悬浮态：兜底限高按悬浮窗算（流光线锚定路径的坐标本就在悬浮区内，无需干预）
        int fh = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.floatHeightPx();
        if (fh > 0) maxListH = Math.min(maxListH, (int) (fh * 0.85f));

        android.widget.ScrollView scroller = new android.widget.ScrollView(ctx);
        scroller.setFillViewport(false);
        scroller.setOverScrollMode(View.OVER_SCROLL_NEVER);
        // ScrollView/列表横向撑满容器：填满型选项（歌曲菜单等）随弹窗宽（=标题宽）伸缩；
        // 弹窗整体宽度由容器 minimumWidth（标题宽）决定
        scroller.addView(list, new android.widget.FrameLayout.LayoutParams(
                android.widget.FrameLayout.LayoutParams.MATCH_PARENT,
                android.widget.FrameLayout.LayoutParams.WRAP_CONTENT));
        container.addView(scroller, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));
        // 流光线锚定模式：ScrollView 固定为区间高（弹窗上下边距各 5px 恒定）；
        // 兜底模式：内容不超时限高、超出才裁剪
        int scrollH = maxListH - (int) ((18 * 1.6f + 12 + 20) * density * sf);
        android.widget.LinearLayout.LayoutParams sLp =
                (android.widget.LinearLayout.LayoutParams) scroller.getLayoutParams();
        if (popupTopY >= 0) {
            sLp.height = Math.max(1, scrollH);
        } else {
            list.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
            if (list.getMeasuredHeight() > scrollH) {
                sLp.height = Math.max(1, scrollH);
            }
        }
        scroller.setLayoutParams(sLp);

        popup.setContentView(container);
        popup.setWidth(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setHeight(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setFocusable(true);
        popup.setOutsideTouchable(true);
        if (Build.VERSION.SDK_INT <= 22) {
            popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
        }
        popup.setElevation(8 * density * sf);
        // 乐酷悬浮态：弹窗限宽按悬浮窗算，防子窗口溢出到桌面
        int fw = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.floatWidthPx();
        if (fw > 0) {
            int cap = Math.min(fw - (int) (16 * density),
                    com.jingxin.jingxinmusic.ui.PlaylistPopupUI.maxWidth(ctx));
            container.measure(android.view.View.MeasureSpec.makeMeasureSpec(cap,
                            android.view.View.MeasureSpec.AT_MOST),
                    android.view.View.MeasureSpec.makeMeasureSpec(0,
                            android.view.View.MeasureSpec.UNSPECIFIED));
            popup.setWidth(Math.min(container.getMeasuredWidth(), cap));
        }
        if (rootLayout != null) {
            // 乐酷悬浮态：popupTopY 是屏幕坐标，showAtLocation 的 y 相对父窗口——
            // 用 rootLayout 屏幕坐标与窗口坐标差值补偏移，否则整体下移悬浮区 top
            int winTop = 0;
            if (com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().isFloating()
                    && rootLayout.isAttachedToWindow()) {
                int[] sLoc = new int[2], wLoc = new int[2];
                rootLayout.getLocationOnScreen(sLoc);
                rootLayout.getLocationInWindow(wLoc);
                winTop = sLoc[1] - wLoc[1];
            }
            if (popupTopY >= 0) {
                // 精确锚定：贴左，顶边 = 上流光线下缘 + 5px（Gravity.TOP 坐标即屏顶偏移）
                com.jingxin.jingxinmusic.ui.PlaylistPopupUI.showPopupSafe(popup, rootLayout,
                        android.view.Gravity.START | android.view.Gravity.TOP, 0,
                        Math.max(0, popupTopY - winTop));
            } else {
                com.jingxin.jingxinmusic.ui.PlaylistPopupUI.showPopupSafe(popup, rootLayout,
                        android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL, 0, 0);
            }
        }
        // 日夜切换时还在展示则原地刷新配色（详情层曲目菜单/歌单管理/删除确认等通用）
        registerPlaylistPanel(popup, container, sf);
    }

    // 当前活跃添加弹窗引用（含 sf），日夜切换时还在展示则刷新配色
    private android.widget.LinearLayout activePlaylistPanel;
    private float activePlaylistPanelSf = 1f;

    /** 长按歌曲卡弹窗：自建歌单 + 新建（不含收藏），已含/类型不符隐藏；动效弹窗同风格 */
    private void showAddToPlaylistDialog(final Song song) {
        final Context ctx = requireContext();
        final List<com.jingxin.jingxinmusic.model.Playlist> playlists =
                com.jingxin.jingxinmusic.util.PlaylistManager.loadAll(ctx);

        android.widget.LinearLayout container = buildPlaylistPanelContainer(ctx, "添加到歌单", 1f);
        android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);

        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        final boolean songIsRadio = song.sourceType == Song.SOURCE_RADIO;
        int visibleCount = 1; // 新建项
        List<com.jingxin.jingxinmusic.model.Playlist> visible = new ArrayList<>();
        for (com.jingxin.jingxinmusic.model.Playlist pl : playlists) {
            List<Song> plSongs = com.jingxin.jingxinmusic.util.PlaylistManager.loadSongs(ctx, pl.id);
            boolean contains = false;
            boolean typeMismatch = false;
            for (Song s : plSongs) {
                if (song.songKey().equals(s.songKey())) contains = true;
                if ((s.sourceType == Song.SOURCE_RADIO) != songIsRadio) typeMismatch = true;
            }
            // 电台↔音乐互斥：类型不符直接隐藏；已含该歌也直接隐藏（不再显示「已在」灰项）
            if (typeMismatch || contains) continue;
            visible.add(pl);
            visibleCount++;
        }
        float sf = playlistPopupScale(visibleCount);
        container = buildPlaylistPanelContainer(ctx, "添加到歌单", sf);

        for (final com.jingxin.jingxinmusic.model.Playlist pl : visible) {
            list.addView(buildPlaylistPanelItem(ctx, pl.name, false, false, sf, v -> {
                popup.dismiss();
                boolean ok = com.jingxin.jingxinmusic.util.PlaylistManager.addSong(ctx, pl.id, song);
                android.widget.Toast.makeText(ctx,
                        ok ? "已添加到《" + pl.name + "》" : "已在《" + pl.name + "》中",
                        android.widget.Toast.LENGTH_SHORT).show();
            }));
        }
        list.addView(buildPlaylistPanelItem(ctx, "新建歌单并加入", false, false, sf, v -> {
            popup.dismiss();
            showCreatePlaylistDialog(song);
        }));

        // 所有选项按最宽项拉齐（等宽对齐不折行）
        equalizePlaylistItemWidth(list);
        // 流光区间锚定 + 日夜 90% 底色（showPlaylistPanelPopup 内统一登记日夜刷新）
        showPlaylistPanelPopup(popup, ctx, container, list, sf);
    }

    /** 简化面板收尾（无 ScrollView 列表，直接容器展示）：贴左垂直居中/流光锚定同主收尾 */
    private void showPlaylistPanelPopup2(android.widget.PopupWindow popup, Context ctx,
                                         android.widget.LinearLayout container,
                                         android.widget.LinearLayout row, float sf) {
        popup.setContentView(container);
        popup.setWidth(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setHeight(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setFocusable(true);
        popup.setOutsideTouchable(true);
        if (Build.VERSION.SDK_INT <= 22) {
            popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
        }
        popup.setElevation(8 * getResources().getDisplayMetrics().density * sf);
        // 乐酷悬浮态：限宽按悬浮窗算（wrap 内容也不得溢出悬浮区）
        float dens = getResources().getDisplayMetrics().density;
        int fw = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.floatWidthPx();
        if (fw > 0 && container != null) {
            int cap = Math.min(fw - (int) (16 * dens),
                    com.jingxin.jingxinmusic.ui.PlaylistPopupUI.maxWidth(ctx));
            container.measure(android.view.View.MeasureSpec.makeMeasureSpec(cap,
                            android.view.View.MeasureSpec.AT_MOST),
                    android.view.View.MeasureSpec.makeMeasureSpec(0,
                            android.view.View.MeasureSpec.UNSPECIFIED));
            popup.setWidth(Math.min(container.getMeasuredWidth(), cap));
        }
        if (rootLayout != null) {
            com.jingxin.jingxinmusic.ui.PlaylistPopupUI.showPopupSafe(popup, rootLayout,
                    android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL, 0, 0);
        }
        // 日夜切换时还在展示则原地刷新配色
        registerPlaylistPanel(popup, container, sf);
        // 按钮行内两项等宽对齐（复用 equalize：遍历行内 TextView tag 逻辑）
        equalizePlaylistItemWidth(row);
    }

    /** 通用登记：弹窗显示后登记面板引用，dismiss 自动清理；日夜切换时 refreshPlaylistPanelTheme 原地刷新 */
    private void registerPlaylistPanel(android.widget.PopupWindow popup,
                                       android.widget.LinearLayout container, float sf) {
        final android.widget.LinearLayout finalPanel = container;
        activePlaylistPanel = finalPanel;
        activePlaylistPanelSf = sf;
        popup.setOnDismissListener(() -> {
            if (activePlaylistPanel == finalPanel) {
                activePlaylistPanel = null;
            }
        });
    }

    /**
     * 日夜切换时刷新活跃弹窗配色（容器底/标题/选项三态同步换色，不重建视图）。
     * updateThemeUI 的两个主题变化入口（onResume 重读/prefs 与 ACTION_THEME_CHANGED 广播）都调用。
     * 覆盖三类结构：面板菜单（标题+ScrollView选项）、输入卡（标题+输入框+按钮行）、通用。
     */
    private void refreshPlaylistPanelTheme() {
        android.widget.LinearLayout panel = activePlaylistPanel;
        if (panel == null) return;
        float density = getResources().getDisplayMetrics().density;
        panel.setBackground(playlistPanelBg(density, activePlaylistPanelSf));
        for (int i = 0; i < panel.getChildCount(); i++) {
            View child = panel.getChildAt(i);
            if (child instanceof android.widget.TextView) {
                // 标题：与选中 Tab 同色（随日夜/动态取色）
                ((android.widget.TextView) child).setTextColor(tabActiveColor());
            } else if (child instanceof android.widget.ScrollView) {
                // 面板菜单：ScrollView 内选项列表整体刷新
                android.view.ViewGroup vg = (android.view.ViewGroup) child;
                for (int j = 0; j < vg.getChildCount(); j++) {
                    View lv = vg.getChildAt(j);
                    if (lv instanceof android.widget.LinearLayout) {
                        refreshPlaylistItemColors((android.widget.LinearLayout) lv);
                    }
                }
            } else if (child instanceof android.widget.EditText) {
                // 输入卡：输入框文字/提示随日夜
                android.widget.EditText et = (android.widget.EditText) child;
                et.setTextColor(isNightMode ? 0xFFFFFFFF : 0xFF303030);
                et.setHintTextColor(isNightMode ? 0x80FFFFFF : 0x80303030);
            } else if (child instanceof android.widget.LinearLayout) {
                // 输入卡按钮行：取消/主按钮按文字重刷三态
                refreshPlaylistItemColors((android.widget.LinearLayout) child);
            }
        }
    }

    /** 弹窗选项行配色刷新：普通圆角块随日夜换、红色警示块保持红系、按钮刷新见卡片分支 */
    private void refreshPlaylistItemColors(android.widget.LinearLayout list) {
        float density = getResources().getDisplayMetrics().density;
        for (int i = 0; i < list.getChildCount(); i++) {
            View c = list.getChildAt(i);
            if (!(c instanceof android.widget.TextView)) continue;
            android.widget.TextView tv = (android.widget.TextView) c;
            android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
            bg.setCornerRadius(10 * density * activePlaylistPanelSf);
            CharSequence text = tv.getText();
            if (text != null && text.toString().contains("删除")) {
                // 红色警示项：保持红系，仅微调亮度
                bg.setColor(isNightMode ? 0x99B03030 : 0x99CC3A3A);
                tv.setTextColor(0xFFFFF0F0);
            } else {
                bg.setColor(isNightMode ? 0x99323232 : 0x99FFFFFF);
                tv.setTextColor(isNightMode ? 0xFFE8E8E8 : 0xFF303030);
            }
            tv.setBackground(bg);
        }
    }

    /** 新建歌单（歌单Tab入口：创建后进入详情） */
    private void showCreatePlaylistDialog() {
        showCreatePlaylistDialog(null);
    }

    /**
     * 新建歌单弹窗：居中卡片（同添加弹窗的封面双色渐变体系）——标题、输入框、取消/创建按钮行
     * @param initialSong 非空时创建后直接加入这首（长按添加入口），不跳页；null 为歌单Tab新建卡
     */
    private void showCreatePlaylistDialog(final Song initialSong) {
        final Context ctx = requireContext();
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        final android.widget.EditText input = new android.widget.EditText(ctx);
        android.widget.LinearLayout card = buildPlaylistInputCard(ctx, "新建歌单", "歌单名称", null, input,
                "取消", null,
                "创建", () -> {
                    String name = input.getText().toString().trim();
                    com.jingxin.jingxinmusic.model.Playlist pl =
                            com.jingxin.jingxinmusic.util.PlaylistManager.create(ctx, name);
                    if (pl == null) {
                        android.widget.Toast.makeText(ctx, "名称不能为空",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (initialSong != null) {
                        com.jingxin.jingxinmusic.util.PlaylistManager.addSong(ctx, pl.id, initialSong);
                        android.widget.Toast.makeText(ctx,
                                "已创建《" + pl.name + "》并加入「" + initialSong.title + "」",
                                android.widget.Toast.LENGTH_SHORT).show();
                        // 浏览Tab中触发：不切页；若正停在歌单Tab列表层则刷新计数
                        if (currentTab == 3 && currentPlaylistId == PLAYLIST_LAYER_LIST) {
                            loadPlaylistList();
                        }
                    } else {
                        android.widget.Toast.makeText(ctx, "已创建《" + pl.name + "》",
                                android.widget.Toast.LENGTH_SHORT).show();
                        // 创建后不进新歌单：留在列表层刷新即可（新卡出现在列表里）
                        currentPlaylistId = PLAYLIST_LAYER_LIST;
                        if (currentTab == 3) loadPlaylistList();
                    }
                }, popup);
        showPlaylistCardPopup(popup, ctx, card);
    }

    /** 自建歌单管理：重命名 / 删除（动效弹窗同风格） */
    private void showManagePlaylistDialog(BrowseItem item) {
        final Context ctx = requireContext();
        String[] options = {"重命名", "删除歌单"};
        float sf = playlistPopupScale(options.length + 1);
        android.widget.LinearLayout container = buildPlaylistPanelContainer(ctx, item.name, sf);
        android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        for (int i = 0; i < options.length; i++) {
            final String opt = options[i];
            list.addView(buildPlaylistPanelItem(ctx, opt, false, false, sf, v -> {
                popup.dismiss();
                if ("重命名".equals(opt)) {
                    showRenamePlaylistDialog(item.playlistId, item.name);
                } else {
                    showDeletePlaylistConfirm(item);
                }
            }));
        }
        equalizePlaylistItemWidth(list);
        showPlaylistPanelPopup(popup, ctx, container, list, sf);
    }

    /** 删除歌单确认（同风格弹窗：确认删除红色警示与取消同一行横排） */
    private void showDeletePlaylistConfirm(BrowseItem item) {
        final Context ctx = requireContext();
        float sf = playlistPopupScale(2);
        android.widget.LinearLayout container = buildPlaylistPanelContainer(ctx,
                "删除「" + item.name + "」？歌单内歌曲不会被删除", sf);
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        // 同一行：确认删除（红）+ 取消（普通），横排间距 8dp
        android.widget.LinearLayout row = new android.widget.LinearLayout(ctx);
        row.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        row.setGravity(android.view.Gravity.CENTER_HORIZONTAL);
        // 行内两块各占一半（weight=1），随弹窗宽度（=标题宽）伸缩
        android.widget.TextView danger = buildPlaylistDangerItem(ctx, "确认删除", sf, v -> {
            popup.dismiss();
            if (com.jingxin.jingxinmusic.util.PlaylistManager.delete(ctx, item.playlistId)) {
                android.widget.Toast.makeText(ctx, "已删除「" + item.name + "」",
                        android.widget.Toast.LENGTH_SHORT).show();
                loadPlaylistList();
            }
        });
        android.widget.LinearLayout.LayoutParams dlp =
                (android.widget.LinearLayout.LayoutParams) danger.getLayoutParams();
        dlp.width = 0;
        dlp.weight = 1;
        danger.setLayoutParams(dlp);
        row.addView(danger);
        android.widget.TextView cancelItem = buildPlaylistFullWidthItem(ctx, "取消", sf, v -> popup.dismiss());
        android.widget.LinearLayout.LayoutParams clp =
                (android.widget.LinearLayout.LayoutParams) cancelItem.getLayoutParams();
        clp.width = 0;
        clp.weight = 1;
        cancelItem.setLayoutParams(clp);
        row.addView(cancelItem);
        container.addView(row);
        showPlaylistPanelPopup2(popup, ctx, container, row, sf);
    }


    /** 重命名歌单弹窗：与新建同款居中卡片（复用 buildPlaylistInputCard） */
    private void showRenamePlaylistDialog(long playlistId, String oldName) {
        final Context ctx = requireContext();
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        final android.widget.EditText input = new android.widget.EditText(ctx);
        android.widget.LinearLayout card = buildPlaylistInputCard(ctx, "重命名歌单", "歌单名称", oldName, input,
                "取消", null,
                "确定", () -> {
                    String name = input.getText().toString().trim();
                    if (!com.jingxin.jingxinmusic.util.PlaylistManager.rename(ctx, playlistId, name)) {
                        android.widget.Toast.makeText(ctx, "名称不能为空",
                                android.widget.Toast.LENGTH_SHORT).show();
                        return;
                    }
                    if (currentPlaylistId == playlistId) {
                        currentPlaylistName = name;
                        tvPlaylistTitle.setText(name);
                    }
                    loadPlaylistList();
                }, popup);
        showPlaylistCardPopup(popup, ctx, card);
    }

    /**
     * 居中输入卡片（歌单输入弹窗通用容器）：与添加弹窗同体系——封面双色渐变背景（异步替换）、
     * 18sp 主题色标题、胶囊输入框、取消/主按钮行；主按钮空输入时禁用灰
     */
    private android.widget.LinearLayout buildPlaylistInputCard(Context ctx, String titleText, String hint,
                                                               String presetText, android.widget.EditText input,
                                                               String negativeText, Runnable negativeAction,
                                                               String positiveText, Runnable positiveAction,
                                                               android.widget.PopupWindow popup) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout card = new android.widget.LinearLayout(ctx);
        card.setOrientation(android.widget.LinearLayout.VERTICAL);
        card.setPadding((int) (16 * density), (int) (14 * density),
                (int) (16 * density), (int) (12 * density));
        // 与添加弹窗同底色：昼 90% 浅白 / 夜 90% 黑，左直角右圆角
        card.setBackground(playlistPanelBg(density, 1f));
        if (Build.VERSION.SDK_INT >= 21) {
            card.setElevation(10 * density);
        }

        // 标题
        android.widget.TextView title = new android.widget.TextView(ctx);
        title.setText(titleText);
        title.setTextColor(tabActiveColor()); // 与选中 Tab 文字同色
        title.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 18);
        title.setGravity(android.view.Gravity.CENTER);
        title.setPadding(0, 0, 0, (int) (12 * density));
        card.addView(title);

        // 输入框：胶囊底、主题输入文字色
        input.setHint(hint);
        if (presetText != null) {
            input.setText(presetText);
            input.setSelection(presetText.length());
        }
        input.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 15);
        input.setSingleLine(true);
        input.setTextColor(isNightMode ? 0xFFFFFFFF : 0xFF303030);
        input.setHintTextColor(isNightMode ? 0x80FFFFFF : 0x80303030);
        android.graphics.drawable.GradientDrawable inputBg = new android.graphics.drawable.GradientDrawable();
        inputBg.setCornerRadius(10 * density);
        inputBg.setColor(isNightMode ? 0x59FFFFFF : 0x59FFFFFF); // 35% 白输入底（深浅底均可读）
        input.setBackground(inputBg);
        input.setPadding((int) (14 * density), (int) (10 * density),
                (int) (14 * density), (int) (10 * density));
        card.addView(input, new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT));

        // 按钮行：取消（灰）+ 主按钮（青，空输入禁用）
        android.widget.LinearLayout btnRow = new android.widget.LinearLayout(ctx);
        btnRow.setOrientation(android.widget.LinearLayout.HORIZONTAL);
        btnRow.setGravity(android.view.Gravity.END);
        android.widget.LinearLayout.LayoutParams rowLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.MATCH_PARENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        rowLp.topMargin = (int) (14 * density);
        btnRow.setLayoutParams(rowLp);

        android.widget.TextView btnNegative = buildPlaylistBtn(ctx, negativeText, false, density, v -> {
            popup.dismiss();
            if (negativeAction != null) negativeAction.run();
        });
        android.widget.TextView btnPositive = buildPlaylistBtn(ctx, positiveText, false, density, v -> {
            if (input.getText().toString().trim().isEmpty()) return;
            popup.dismiss();
            positiveAction.run();
        });
        // 空输入实时禁用主按钮
        android.text.TextWatcher watcher = new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void onTextChanged(CharSequence s, int a, int b, int c) {}
            @Override public void afterTextChanged(Editable s) {
                boolean empty = s.toString().trim().isEmpty();
                btnPositive.setAlpha(empty ? 0.4f : 1f);
                btnPositive.setEnabled(!empty);
            }
        };
        input.addTextChangedListener(watcher);
        btnRow.addView(btnNegative);
        android.widget.LinearLayout.LayoutParams posLp = new android.widget.LinearLayout.LayoutParams(
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
                android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        posLp.leftMargin = (int) (10 * density);
        btnRow.addView(btnPositive, posLp);
        card.addView(btnRow);

        if (presetText == null) {
            btnPositive.setAlpha(0.4f);
            btnPositive.setEnabled(false);
        }
        return card;
    }

    /** 弹窗胶囊按钮：主按钮青发光底深字，次按钮灰底浅字，统一圆角与内边距 */
    private android.widget.TextView buildPlaylistBtn(Context ctx, String text, boolean primary,
                                                      float density, View.OnClickListener onClick) {
        android.widget.TextView btn = new android.widget.TextView(ctx);
        btn.setText(text);
        btn.setTextSize(android.util.TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setGravity(android.view.Gravity.CENTER);
        btn.setPadding((int) (18 * density), (int) (8 * density),
                (int) (18 * density), (int) (8 * density));
        btn.setFocusable(true);
        CompatUtil.setForegroundCompat(btn, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(16 * density);
        if (primary) {
            btn.setTextColor(ThemeColors.SPECTRUM_POPUP_SELECTED_TEXT);
            bg.setColor(android.graphics.Color.argb(153, 0, 230, 180));
        } else {
            btn.setTextColor(ThemeColors.SPECTRUM_POPUP_NORMAL_TEXT);
            bg.setColor(android.graphics.Color.argb(153, 68, 68, 68));
        }
        btn.setBackground(bg);
        btn.setOnClickListener(onClick);
        return btn;
    }

    /** 卡片弹窗收尾：贴左垂直居中展示（与添加弹窗同位），复用封面渐变取色 */
    private void showPlaylistCardPopup(android.widget.PopupWindow popup, Context ctx,
                                       android.widget.LinearLayout card) {
        popup.setContentView(card);
        float density = getResources().getDisplayMetrics().density;
        int minEdge = Math.min(getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().heightPixels);
        int width = Math.max((int) (minEdge * 0.42f), (int) (280 * density));
        // 乐酷悬浮态：限宽按悬浮窗算，防输入卡溢出悬浮区
        int fw = com.jingxin.jingxinmusic.ui.PlaylistPopupUI.floatWidthPx();
        if (fw > 0) width = Math.min(width, fw - (int) (32 * density));
        popup.setWidth(width);
        popup.setHeight(android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        popup.setFocusable(true);
        popup.setOutsideTouchable(true);
        if (Build.VERSION.SDK_INT <= 22) {
            popup.setBackgroundDrawable(new android.graphics.drawable.ColorDrawable(
                    android.graphics.Color.TRANSPARENT));
        }
        if (rootLayout != null) {
            com.jingxin.jingxinmusic.ui.PlaylistPopupUI.showPopupSafe(popup, rootLayout,
                    android.view.Gravity.START | android.view.Gravity.CENTER_VERTICAL, 0, 0);
        }
        // 日夜切换时还在展示则原地刷新配色（输入卡与面板菜单同机制）
        registerPlaylistPanel(popup, card, 1f);
    }

    /** 详情层曲目长按菜单：上移/下移/移出（收藏详情层仅「取消收藏」），动效弹窗同风格 */
    private void showPlaylistSongMenu(BrowseItem item) {
        final Context ctx = requireContext();
        final Song song = item.song;
        boolean isFav = currentPlaylistId == com.jingxin.jingxinmusic.model.Playlist.ID_FAVORITE;
        String[] options = isFav ? new String[]{"取消收藏"} : new String[]{"上移", "下移", "移出歌单"};
        float sf = playlistPopupScale(options.length + 1);
        android.widget.LinearLayout container = buildPlaylistPanelContainer(ctx, song.title, sf);
        android.widget.LinearLayout list = new android.widget.LinearLayout(ctx);
        list.setOrientation(android.widget.LinearLayout.VERTICAL);
        final android.widget.PopupWindow popup = new android.widget.PopupWindow();
        for (int i = 0; i < options.length; i++) {
            final String opt = options[i];
            final boolean isFavCase = isFav;
            list.addView(buildPlaylistFullWidthItem(ctx, opt, sf, v -> {
                popup.dismiss();
                if (isFavCase) {
                    FavoriteManager.removeFavorite(favDir, song);
                    loadPlaylistDetail();
                    return;
                }
                List<BrowseItem> items = browseAdapter.getItems();
                int index = -1;
                for (int j = 0; j < items.size(); j++) {
                    if (items.get(j) == item) { index = j; break; }
                }
                if (index < 0) return;
                if ("上移".equals(opt)) {
                    com.jingxin.jingxinmusic.util.PlaylistManager.moveSong(ctx, currentPlaylistId, index, index - 1);
                } else if ("下移".equals(opt)) {
                    com.jingxin.jingxinmusic.util.PlaylistManager.moveSong(ctx, currentPlaylistId, index, index + 1);
                } else {
                    com.jingxin.jingxinmusic.util.PlaylistManager.removeSong(ctx, currentPlaylistId, song);
                }
                loadPlaylistDetail();
            }));
        }
        showPlaylistPanelPopup(popup, ctx, container, list, sf);
    }

    /** 危险操作选项（删除类）：红色调圆角矩形，宽度自适应等宽逻辑同普通项 */
    private android.widget.TextView buildPlaylistDangerItem(Context ctx, String text, float sf,
                                                              View.OnClickListener onClick) {
        float density = getResources().getDisplayMetrics().density;
        android.widget.TextView item = new android.widget.TextView(ctx);
        item.setText(text);
        item.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, 16 * density * sf);
        item.setGravity(android.view.Gravity.CENTER);
        item.setSingleLine(true);
        item.setPadding(
                (int) (20 * density * sf), (int) (14 * density * sf),
                (int) (20 * density * sf), (int) (14 * density * sf));
        item.setFocusable(true);
        CompatUtil.setForegroundCompat(item, ctx.getResources().getDrawable(R.drawable.tv_focus_popup_item));
        item.setTextColor(0xFFFFF0F0);
        android.graphics.drawable.GradientDrawable bg = new android.graphics.drawable.GradientDrawable();
        bg.setCornerRadius(10 * density * sf);
        bg.setColor(0x99CC3A3A); // 红色警示底
        item.setBackground(bg);
        item.measure(View.MeasureSpec.UNSPECIFIED, View.MeasureSpec.UNSPECIFIED);
        item.setTag(item.getMeasuredWidth());
        int natural = item.getMeasuredWidth() > 0 ? item.getMeasuredWidth() : (int) (140 * density * sf);
        android.widget.LinearLayout.LayoutParams lp = new android.widget.LinearLayout.LayoutParams(
                natural, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT);
        lp.setMargins((int) (6 * density * sf), (int) (4 * density * sf),
                (int) (6 * density * sf), (int) (4 * density * sf));
        item.setLayoutParams(lp);
        item.setOnClickListener(onClick);
        return item;
    }

    /** 歌单Tab搜索：列表层过滤歌单名，详情层过滤曲目 */
    private void filterPlaylistItems(String query) {
        String q = query != null ? query.trim().toLowerCase() : "";
        if (currentPlaylistId == PLAYLIST_LAYER_LIST) {
            List<BrowseItem> items = new ArrayList<>();
            if (q.isEmpty() || "我的收藏".toLowerCase().contains(q)) {
                List<Song> favSongs = FavoriteManager.loadFavorites(favDir);
                BrowseItem favCard = BrowseItem.playlistCard("我的收藏",
                        com.jingxin.jingxinmusic.model.Playlist.ID_FAVORITE, favSongs.size());
                if (!favSongs.isEmpty()) favCard.song = favSongs.get(0); // 首曲封面
                items.add(favCard);
            }
            if (playlistCache != null) {
                for (com.jingxin.jingxinmusic.model.Playlist pl : playlistCache) {
                    if (q.isEmpty() || (pl.name != null && pl.name.toLowerCase().contains(q))) {
                        List<Song> songs = com.jingxin.jingxinmusic.util.PlaylistManager
                                .loadSongs(requireContext(), pl.id);
                        BrowseItem card = BrowseItem.playlistCard(pl.name, pl.id, songs.size());
                        card.playlistIsRadio = pl.isRadio; // 空电台歌单也用电台图标（元数据首曲定型）
                        if (!songs.isEmpty()) {
                            card.song = songs.get(0); // 首曲封面
                        }
                        items.add(card);
                    }
                }
            }
            items.add(BrowseItem.playlistCard("新建歌单", BrowseItem.PLAYLIST_ID_NEW, 0));
            browseAdapter.setItems(items);
        } else {
            List<BrowseItem> items = new ArrayList<>();
            for (Song song : loadCurrentPlaylistSongs()) {
                if (q.isEmpty()
                        || (song.title != null && song.title.toLowerCase().contains(q))
                        || (song.artist != null && song.artist.toLowerCase().contains(q))) {
                    items.add(playlistSongItem(song));
                }
            }
            browseAdapter.setItems(items);
        }
        lastLoadedBiliUrl = null;
    }

    /** 歌单详情层点歌播放：收集全部曲目，经 webdav_playlist 通道持久化队列 */
    private void playFromPlaylist(BrowseItem clickedItem) {
        List<Song> songs = new ArrayList<>();
        int playIndex = 0;
        List<BrowseItem> items = browseAdapter.getItems();
        for (BrowseItem item : items) {
            if (!item.isDirectory && item.song != null) {
                songs.add(item.song);
                if (item == clickedItem) {
                    playIndex = songs.size() - 1;
                }
            }
        }
        if (songs.isEmpty()) return;

        // 内置收藏歌单走 favorites 模式（播放页从 FavoriteManager 重读队列）；
        // 自建歌单曲目已 saveWebDavPlaylist 持久化，走 playlist 模式恢复
        boolean isFav = currentPlaylistId == com.jingxin.jingxinmusic.model.Playlist.ID_FAVORITE;
        if (!isFav) {
            saveWebDavPlaylist(songs, playIndex);
        }

        Bundle args = new Bundle();
        Intent temp = new Intent();
        songs.get(playIndex).toIntent(temp);
        if (temp.getExtras() != null) args.putAll(temp.getExtras());
        args.putInt("position", playIndex);
        args.putString("playlist_mode", isFav ? "favorites" : "playlist");
        navigateToPlayer(args);
    }

    // ==================== 数量文本 ====================

    private void updateCountText() {
        if (currentTab == 0) {
            List<BrowseItem> items = browseAdapter.getItems();
            int dirCount = 0, songCount = 0;
            for (BrowseItem item : items) {
                if (item.isDirectory) dirCount++;
                else songCount++;
            }
            if (localCurrentDir == null) {
                tvSongCount.setText(dirCount + " 个目录");
            } else {
                tvSongCount.setText(songCount + " 首歌曲");
            }
        } else if (currentTab == 1 || currentTab == 2) {
            List<BrowseItem> items = browseAdapter.getItems();
            int songCount = 0;
            for (BrowseItem item : items) {
                if (!item.isDirectory) songCount++;
            }
            tvSongCount.setText(songCount + " 首歌曲");
        } else if (currentTab == 4) {
            if (radioCurrentTag == null) {
                // TAGS + 电台收藏卡 + （有清单时）个人卡
                int catCount = RadioBrowserApi.TAGS.length + 1
                        + (RadioBrowserApi.hasCustomData(requireContext()) ? 1 : 0);
                tvSongCount.setText(catCount + " 个分类");
            } else if (RadioBrowserApi.CUSTOM_ROOT.equals(radioCurrentTag)) {
                tvSongCount.setText(RadioBrowserApi.customCategories(requireContext()).size() + " 个分类");
            } else {
                List<BrowseItem> items = browseAdapter.getItems();
                int stationCount = 0;
                for (BrowseItem item : items) {
                    if (!item.isDirectory) stationCount++;
                }
                tvSongCount.setText(stationCount + " 个电台");
            }
        } else {
            // 歌单Tab：列表层显示歌单数，详情层显示曲数
            List<BrowseItem> items = browseAdapter.getItems();
            if (currentPlaylistId == PLAYLIST_LAYER_LIST) {
                int playlistCount = 0;
                for (BrowseItem item : items) {
                    // 收藏卡 + 自建歌单卡（新建卡不计）
                    if (item.source == BrowseItem.SOURCE_PLAYLIST
                            && item.playlistId != BrowseItem.PLAYLIST_ID_NEW) {
                        playlistCount++;
                    }
                }
                tvSongCount.setText(playlistCount + " 个歌单");
            } else {
                int songCount = 0;
                for (BrowseItem item : items) {
                    if (!item.isDirectory) songCount++;
                }
                tvSongCount.setText(songCount + " 首歌曲");
            }
        }
    }

    // ==================== 主题 ====================

    private void updateThemeUI() {
        checkDynamicBgStyle();
        // 日夜切换时用原始封面主色重新查表（白天浅色/夜间深色）
        int rawDominant = ThemeColors.getRawDominantColor();
        if (rawDominant != -1) {
            int retint = com.jingxin.jingxinmusic.util.MagicColor.mapColor(rawDominant, !isNightMode);
            ThemeColors.setDominantColor(retint);
        }
        // 春意盎然风格：始终启用 DynamicBgView（有主色=渐变，无主色=纯底色）
        boolean useDynamic = dynamicBgEnabled;

        // 动态背景模式：DynamicBgView 可见并渲染，所有上层容器透明
        View contentLayout = mRootView.findViewById(R.id.content_layout);
        if (useDynamic) {
            int color = ThemeColors.getDominantColor();
            dynamicBgView.setVisibility(View.VISIBLE);
            dynamicBgView.setNightMode(isNightMode);
            dynamicBgView.setTintColor(color);  // -1 时只画底色
            rootLayout.setBackgroundColor(0x00000000);
            if (contentLayout != null) contentLayout.setBackgroundColor(0x00000000);
        } else {
            dynamicBgView.setVisibility(View.GONE);
            dynamicBgView.setTintColor(-1);
            if (contentLayout != null) contentLayout.setBackgroundColor(0x00000000);
        }

        if (isNightMode) {
            // 非动态模式设背景，动态模式下全部透明
            titleBar.setBackground(useDynamic ? null : ThemeColors.barGradient(true));
            tabBar.setBackground(useDynamic ? null : ThemeColors.barGradient(true));
            // 动态模式：统一白色文字/图标；非动态模式：用春意盎然主题色
            etSearch.setTextColor(useDynamic ? 0xFFFFFFFF : ThemeColors.nightTextPrimary());
            etSearch.setHintTextColor(useDynamic ? 0x66FFFFFF : ThemeColors.nightTextTertiary());
            tvSongCount.setTextColor(useDynamic ? 0x88FFFFFF : ThemeColors.nightTextTertiary());
            tvLoading.setTextColor(useDynamic ? 0x88FFFFFF : ThemeColors.nightTextTertiary());
            tvCopyright.setTextColor(useDynamic ? 0x44FFFFFF : ThemeColors.nightTextCopyright());
            // 顶部图标颜色同 Tab 大字
            updateTopIconColors();
            browseArea.setBackground(useDynamic ? null : ThemeColors.bgGradient(true));
            pathBar.setBackground(useDynamic ? null : ThemeColors.barGradient(true));
            tvBrowsePath.setTextColor(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            btnNavigateBack.setColorFilter(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            tvPlaylistTitle.setTextColor(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            ((ImageView) btnPlaylistBack).setColorFilter(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            btnWebDavSettings.setColorFilter(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            btnBiliSettings.setColorFilter(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            btnGoWebDavSettings.setTextColor(useDynamic ? 0xFFFFFFFF : ThemeColors.nightTabActive());
            tvSetupMsg.setTextColor(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            miniPlayer.setBackground(useDynamic ? null : ThemeColors.miniGradient(true));
            miniSongTitle.setTextColor(useDynamic ? 0xFFFFFFFF : ThemeColors.nightTextPrimary());
            miniSongArtist.setTextColor(useDynamic ? 0x99FFFFFF : ThemeColors.nightTextSecondary());
            miniPlayPause.clearColorFilter();
            // 非动态模式恢复 rootLayout 渐变
            if (!useDynamic) {
                rootLayout.setBackground(ThemeColors.bgGradient(true));
            }
        } else {
            titleBar.setBackground(useDynamic ? null : ThemeColors.barGradient(false));
            tabBar.setBackground(useDynamic ? null : ThemeColors.barGradient(false));
            // 动态模式：统一黑色文字/图标；非动态模式：用春意盎然主题色
            etSearch.setTextColor(useDynamic ? 0xFF222222 : ThemeColors.dayTextPrimary());
            etSearch.setHintTextColor(useDynamic ? 0x66222222 : ThemeColors.dayTextSecondary());
            tvSongCount.setTextColor(useDynamic ? 0x88222222 : ThemeColors.dayTextSecondary());
            tvLoading.setTextColor(useDynamic ? 0x88222222 : ThemeColors.dayTextSecondary());
            tvCopyright.setTextColor(useDynamic ? 0x44222222 : ThemeColors.dayTextCopyright());
            // 顶部图标颜色同 Tab 大字
            updateTopIconColors();
            browseArea.setBackground(useDynamic ? null : ThemeColors.bgGradient(false));
            pathBar.setBackground(useDynamic ? null : ThemeColors.barGradient(false));
            tvBrowsePath.setTextColor(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            btnNavigateBack.setColorFilter(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            tvPlaylistTitle.setTextColor(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            ((ImageView) btnPlaylistBack).setColorFilter(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            btnWebDavSettings.setColorFilter(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            btnBiliSettings.setColorFilter(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            btnGoWebDavSettings.setTextColor(useDynamic ? 0xFF222222 : ThemeColors.dayTabActive());
            tvSetupMsg.setTextColor(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            miniPlayer.setBackground(useDynamic ? null : ThemeColors.miniGradient(false));
            miniSongTitle.setTextColor(useDynamic ? 0xFF222222 : ThemeColors.dayTextPrimary());
            miniSongArtist.setTextColor(useDynamic ? 0x99222222 : ThemeColors.dayTextSecondary());
            miniPlayPause.setColorFilter(useDynamic ? 0xFF222222 : ThemeColors.dayTextPrimary(), PorterDuff.Mode.SRC_IN);
            if (!useDynamic) {
                rootLayout.setBackground(ThemeColors.bgGradient(false));
            }
        }
        // Tab 颜色：白天用查表深色列，夜间用浅色列（与背景相反，保证可读性）
        int activeColor, inactiveColor;
        if (useDynamic && ThemeColors.getRawDominantColor() != -1) {
            int tint = com.jingxin.jingxinmusic.util.MagicColor.mapColor(
                    ThemeColors.getRawDominantColor(), isNightMode);
            activeColor = tint;
            inactiveColor = com.jingxin.jingxinmusic.util.ColorUtil.adjustAlpha(tint, 0.5f);
        } else if (useDynamic) {
            activeColor = isNightMode ? 0xFFFFFFFF : 0xFF222222;
            inactiveColor = isNightMode ? 0x66FFFFFF : 0x88222222;
        } else {
            activeColor = isNightMode ? ThemeColors.nightTabActive() : ThemeColors.dayTabActive();
            inactiveColor = isNightMode ? ThemeColors.nightTabInactive() : ThemeColors.dayTabInactive();
        }
        setTabColor(tabLocalTop, tabLocalTitle, currentTab == 0, activeColor, inactiveColor);
        setTabColor(tabCloudTop, tabCloudTitle, currentTab == 1, activeColor, inactiveColor);
        setTabColor(tabBiliTop, tabBiliTitle, currentTab == 2, activeColor, inactiveColor);
        setTabColor(tabRadioTop, tabRadioTitle, currentTab == 4, activeColor, inactiveColor);
        setTabColor(tabFavoriteTop, tabFavoriteTitle, currentTab == 3, activeColor, inactiveColor);
        // 底部指示线 + 滑动指示器（与 Tab 文字同色）
        int indicatorColor = activeColor;
        int bottomLineColor = useDynamic
                ? (isNightMode ? 0x22FFFFFF : 0x22222222)
                : (isNightMode ? ThemeColors.nightDivider() : ThemeColors.dayDivider());
        if (tabBottomLine != null) tabBottomLine.setBackgroundColor(bottomLineColor);
        if (tabIndicator != null) {
            tabIndicator.setBackgroundColor(indicatorColor);
            tabIndicator.post(() -> {
                View tabView = getTabView(currentTab);
                if (tabView != null && tabIndicator.getWidth() > 0) {
                    float tabWidth = tabView.getWidth();
                    float indicatorWidth = tabIndicator.getWidth();
                    float targetX = tabView.getX() + (tabWidth - indicatorWidth) / 2f;
                    tabIndicator.setTranslationX(targetX);
                }
            });
        }
        // 流光线颜色：动态模式有主色时取封面查表色（白天深/夜间浅，同 Tab 方向）；否则白/黑或主题色
        updateShimmerLineColors();
        songAdapter.setNightMode(isNightMode);
        songAdapter.setDynamicBgMode(useDynamic);
        browseAdapter.setNightMode(isNightMode);
        browseAdapter.setDynamicBgMode(useDynamic);
        browseAdapter.notifyDataSetChanged();
        applyThemeToRecyclerViewItems();
    }

    private void applyThemeToRecyclerViewItems() {
        boolean useDynamic = dynamicBgEnabled;
        rvList.post(() -> {
            int childCount = rvList.getChildCount();
            for (int i = 0; i < childCount; i++) {
                View child = rvList.getChildAt(i);
                if (child.findViewById(R.id.tv_song_title) != null) {
                    TextView tvTitle = child.findViewById(R.id.tv_song_title);
                    TextView tvArtist = child.findViewById(R.id.tv_song_artist);
                    TextView tvDuration = child.findViewById(R.id.tv_song_duration);
                    // 动态模式：列表项透明（让 DynamicBgView 底色透出）；非动态：用主题色
                    child.setBackgroundColor(useDynamic ? 0x00000000 : ThemeColors.themedColor(isNightMode, ThemeColors.dayItemBg(), ThemeColors.nightItemBg()));
                    // 动态模式：白天黑夜间白
                    int titleColor = useDynamic ? (isNightMode ? 0xFFFFFFFF : 0xFF222222) : ThemeColors.themedColor(isNightMode, ThemeColors.dayTextPrimary(), ThemeColors.nightTextPrimary());
                    int subColor = useDynamic ? (isNightMode ? 0x99FFFFFF : 0x99222222) : ThemeColors.themedColor(isNightMode, ThemeColors.dayTextSecondary(), ThemeColors.nightTextSecondary());
                    int durColor = useDynamic ? (isNightMode ? 0x66FFFFFF : 0x66222222) : ThemeColors.themedColor(isNightMode, ThemeColors.dayTextSecondary(), ThemeColors.nightTextTertiary());
                    tvTitle.setTextColor(titleColor);
                    tvArtist.setTextColor(subColor);
                    tvDuration.setTextColor(durColor);
                }
            }
        });
    }

    // ==================== 收藏刷新 ====================

    private void refreshFavorites() {
        List<Song> favSongs = FavoriteManager.loadFavorites(favDir);
        List<Song> merged = new ArrayList<>();
        for (Song fav : favSongs) {
            Song matched = findSongInList(allSongs, fav.filePath);
            merged.add(matched != null ? matched : fav);
        }
        songAdapter.setFavoriteSongs(merged);
        songAdapter.setAllSongs(allSongs);
        if (currentTab == 3) {
            updateCountText();
        }
    }

    private Song findSongInList(List<Song> list, String filePath) {
        if (filePath == null) return null;
        for (Song s : list) {
            if (s.filePath != null && s.filePath.equals(filePath)) return s;
        }
        return null;
    }

    // ==================== 权限与扫描 ====================

    private void checkPermissionAndScan() {
        Context ctx = requireContext();
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_MEDIA_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                checkManageStorageAndScan();
                requestNotificationPermissionIfNeeded();
            } else {
                tvLoading.setVisibility(View.VISIBLE);
                currentPermissionRequest = Manifest.permission.READ_MEDIA_AUDIO;
                permissionLauncher.launch(Manifest.permission.READ_MEDIA_AUDIO);
            }
        } else {
            List<String> needed = new ArrayList<>();
            if (ContextCompat.checkSelfPermission(ctx, Manifest.permission.READ_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.READ_EXTERNAL_STORAGE);
            }
            if (android.os.Build.VERSION.SDK_INT <= 28 &&
                    ContextCompat.checkSelfPermission(ctx, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.WRITE_EXTERNAL_STORAGE);
            }
            if (needed.isEmpty()) {
                checkManageStorageAndScan();
                requestNotificationPermissionIfNeeded();
            } else {
                tvLoading.setVisibility(View.VISIBLE);
                multiPermissionLauncher.launch(needed.toArray(new String[0]));
            }
        }
    }

    /**
     * 清缓存 + 重置扫描状态 + 重新扫描
     */
    private void clearCacheAndScan() {
        MusicScanner.clearCache(requireContext());
        isScanning = false;
        scanMusic();
    }

    /**
     * 将扫描结果应用到 UI（4处重复逻辑统一）
     */
    private void applyScanResult(List<Song> songs, Context ctx) {
        allSongs = songs;
        songAdapter.setAllSongs(songs);
        tvLoading.setVisibility(View.GONE);
        browseLoading.setVisibility(View.GONE);
        rootLayout.setVisibility(View.VISIBLE);
        refreshFavorites();
        loadCurrentTabContent();
        updateCountText();
        applyThemeToRecyclerViewItems();
        File cacheFile = new File(ctx.getCacheDir(), "music_cache.json");
        lastShownCacheTime = cacheFile.lastModified();
    }

    /**
     * 跳转到 MANAGE_EXTERNAL_STORAGE 授权页（公共方法）
     */
    private void launchManageStoragePermission(Runnable onUnsupported) {
        try {
            Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION);
            intent.setData(Uri.parse("package:" + requireContext().getPackageName()));
            manageStorageLauncher.launch(intent);
        } catch (Exception e) {
            Log.w(TAG, "MANAGE_APP_ALL_FILES_ACCESS 不支持，尝试通用设置", e);
            try {
                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION);
                manageStorageLauncher.launch(intent);
            } catch (Exception e2) {
                Log.e(TAG, "无法打开文件访问权限设置页", e2);
                if (onUnsupported != null) onUnsupported.run();
            }
        }
    }

    /**
     * Android 11+: 检查 MANAGE_EXTERNAL_STORAGE（所有文件访问权限）
     */
    private void checkManageStorageAndScan() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            if (Environment.isExternalStorageManager()) {
                scanMusic();
            } else {
                new android.app.AlertDialog.Builder(requireContext())
                        .setTitle("需要文件访问权限")
                        .setMessage("扫描U盘音乐需要「所有文件访问权限」，否则U盘歌曲将无法显示。点击去授权跳转系统设置。")
                        .setPositiveButton("去授权", (dialog, which) -> {
                            pendingScanAfterStoragePermission = true;
                            launchManageStoragePermission(() -> {
                                pendingScanAfterStoragePermission = false;
                                scanMusic();
                            });
                        })
                        .setNegativeButton("跳过", (dialog, which) -> {
                            pendingScanAfterStoragePermission = false;
                            scanMusic();
                        })
                        .setCancelable(false)
                        .show();
            }
        } else {
            scanMusic();
        }
    }

    private void requestNotificationPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            if (ContextCompat.checkSelfPermission(requireContext(), Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED) {
                currentPermissionRequest = Manifest.permission.POST_NOTIFICATIONS;
                permissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS);
            }
        }
        requestOverlayPermissionIfNeeded();
    }

    private void showPermissionDeniedDialog(String title, String message, Runnable retryAction) {
        new android.app.AlertDialog.Builder(requireContext())
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton("去设置", (dialog, which) -> {
                    if (retryAction != null) retryAction.run();
                })
                .setNegativeButton("暂不", null)
                .show();
    }

    private void requestOverlayPermissionIfNeeded() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
            if (!android.provider.Settings.canDrawOverlays(requireContext())) {
                SharedPreferences prefs = requireContext().getSharedPreferences("overlay_permission", Context.MODE_PRIVATE);
                if (prefs.getBoolean("never_ask", false)) return;

                new android.app.AlertDialog.Builder(requireContext())
                        .setTitle("悬浮窗权限")
                        .setMessage("后台播放时需要悬浮窗权限来显示迷你播放窗口。是否前往设置开启？")
                        .setPositiveButton("去设置", (dialog, which) -> {
                            try {
                                Intent intent = new Intent(android.provider.Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                        Uri.parse("package:" + requireContext().getPackageName()));
                                startActivity(intent);
                            } catch (Exception e) {
                                Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                                intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
                                startActivity(intent);
                            }
                        })
                        .setNegativeButton("暂不", null)
                        .setNeutralButton("不再提示", (dialog, which) -> {
                            prefs.edit().putBoolean("never_ask", true).apply();
                        })
                        .show();
            }
        }
    }

    private void showNotificationPermissionDeniedDialog() {
        showPermissionDeniedDialog("通知权限",
                "播放控制通知需要通知权限才能正常显示。是否前往设置开启？",
                () -> {
                    try {
                        Intent intent = new Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS);
                        intent.putExtra(android.provider.Settings.EXTRA_APP_PACKAGE, requireContext().getPackageName());
                        startActivity(intent);
                    } catch (Exception e) {
                        Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
                        startActivity(intent);
                    }
                });
    }

    private void showWriteStoragePermissionDeniedDialog() {
        showPermissionDeniedDialog("存储写入权限",
                "歌词导出到公共目录需要写入权限。是否前往设置开启？",
                () -> {
                    try {
                        Intent intent = new Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS);
                        intent.setData(Uri.fromParts("package", requireContext().getPackageName(), null));
                        startActivity(intent);
                    } catch (Exception e) {
                        Log.e(TAG, "无法打开应用设置页", e);
                    }
                });
    }

    private void scanMusic() {
        scanMusic(true);
    }

    private void scanMusic(boolean tryAutoResume) {
        synchronized (scanLock) {
            if (isScanning) {
                return;
            }
            isScanning = true;
        }

        Context ctx = requireContext();
        List<Song> cached = MusicScanner.loadCache(ctx);

        if (cached != null && !cached.isEmpty()) {
            applyScanResult(cached, ctx);
            if (tryAutoResume) autoResumeLastPlayed(cached);
            // 缓存有效，无需后台全量扫描，避免返回列表页时重复刷新
            synchronized (scanLock) {
                isScanning = false;
            }
            return;
        }

        tvLoading.setVisibility(View.VISIBLE);
        tvSongCount.setText("正在扫描音乐...");
        rvBrowse.setVisibility(View.GONE);
        browseLoading.setVisibility(View.VISIBLE);

        final boolean finalTryAutoResume = tryAutoResume;
        executor.execute(() -> {
            if (!isActivityGone()) MusicScanner.triggerMediaScan(ctx);
            List<Song> songs = MusicScanner.scanMusic(ctx);
            runOnUi(() -> {
                if (isActivityGone()) return;
                synchronized (scanLock) {
                    isScanning = false;
                }
                applyScanResult(songs, ctx);
                if (finalTryAutoResume) autoResumeLastPlayed(songs);
            });
        });
    }

    private final Runnable scanDebounceRunnable = () -> {
        scanMusic(false);
    };

    // ==================== 存储卷快照比对 + 缓存新鲜度检查 ====================

    /**
     * 获取当前可移动存储路径集合快照
     */
    /**
     * 获取当前可移动存储路径集合快照（复用 MusicScanner.detectRemovableStorage）
     */
    private Set<String> getStorageSnapshot() {
        Set<String> snapshot = new HashSet<>();
        try {
            java.lang.reflect.Method m = MusicScanner.class.getDeclaredMethod("detectRemovableStorage", Context.class);
            m.setAccessible(true);
            @SuppressWarnings("unchecked")
            List<File> storages = (List<File>) m.invoke(null, requireContext());
            if (storages != null) {
                for (File f : storages) {
                    snapshot.add(f.getAbsolutePath());
                }
            }
        } catch (Exception e) {
            Log.w(TAG, "获取存储快照失败: " + e.getMessage());
        }
        return snapshot;
    }

    /**
     * onResume 时比对存储卷快照，检测U盘变化
     */
    private void checkStorageChanged() {
        Set<String> current = getStorageSnapshot();
        if (lastStorageSnapshot != null) {
            if (!current.equals(lastStorageSnapshot)) {
                MusicScanner.clearCache(requireContext());
                isScanning = false;
                scanMusic(false);
            }
        }
        lastStorageSnapshot = current;
    }

    /**
     * onResume 时检查缓存是否在手动扫描后被更新过
     * 若 lastShownCacheTime 之后缓存被更新 → 重新加载
     */
    private void checkCacheRefreshed() {
        File cacheFile = new File(requireContext().getCacheDir(), "music_cache.json");
        if (!cacheFile.exists()) return;
        long currentMod = cacheFile.lastModified();
        if (lastShownCacheTime > 0 && currentMod > lastShownCacheTime) {
            Context ctx = requireContext();
            executor.execute(() -> {
                List<Song> songs = MusicScanner.loadCache(ctx);
                if (songs == null) {
                    songs = MusicScanner.scanMusic(ctx);
                }
                List<Song> finalSongs = songs;
                runOnUi(() -> {
                    if (isActivityGone()) return;
                    applyScanResult(finalSongs, ctx);
                    lastShownCacheTime = currentMod;
                });
            });
        }
    }

    // ==================== 自动恢复上次播放 ====================

    private boolean autoResumeLastPlayed(List<Song> songs) {
        if (hasAutoResumed) {
            return false;
        }

        // 检查是否开启启动直达（播放或歌词动效，后者互斥优先）
        boolean resumeLyricEffect = SettingsFragment.isAutoResumeLyricEffectEnabled(requireContext());
        if (!resumeLyricEffect && !SettingsFragment.isAutoResumeEnabled(requireContext())) {
            return false;
        }

        SharedPreferences prefs = requireContext().getSharedPreferences("last_played", Context.MODE_PRIVATE);
        Song resumeSong = Song.fromPrefs(prefs);
        if (resumeSong == null) return false;

        long songId = resumeSong.id;
        int foundPosition = -1;
        for (int i = 0; i < songs.size(); i++) {
            if (songs.get(i).id == songId) {
                foundPosition = i;
                break;
            }
        }
        if (foundPosition < 0) foundPosition = prefs.getInt("position", 0);

        String savedPlaylistMode = prefs.getString("playlist_mode", "all");

        if ("bili".equals(savedPlaylistMode)) {
            currentTab = 2;
        } else if ("webdav".equals(savedPlaylistMode)) {
            currentTab = 1;
        }

        Bundle args = buildPlayerArgs(resumeSong, foundPosition, savedPlaylistMode);

        // 传递上次播放进度，供 PlayerFragment 恢复 seekTo
        long savedPosition = prefs.getLong("play_position", 0L);
        if (savedPosition > 0) {
            args.putLong("resume_position", savedPosition);
        }

        if ("folder".equals(savedPlaylistMode)) {
            java.util.Set<String> pathSet = prefs.getStringSet("folder_song_paths", null);
            if (pathSet != null && !pathSet.isEmpty()) {
                args.putStringArrayList("folder_song_paths", new ArrayList<>(pathSet));
            }
        }

        // 直达歌词动效：标记后由 PlayerFragment 在歌单就绪时自动进入上次记忆的效果
        if (resumeLyricEffect) {
            args.putBoolean("auto_enter_lyric_effect", true);
        }

        hasAutoResumed = true;
        navigateToPlayer(args);
        return true;
    }

    // ==================== Mini 播放条 ====================

    private void updateMiniPlayerFromService() {
        if (bound && playerBinder != null) {
            Song currentSong = playerBinder.getCurrentSong();
            if (currentSong != null && currentSong.title != null) {
                miniSongTitle.setText(currentSong.title);
                miniSongArtist.setText(Song.displayArtist(currentSong.artist));
                miniPlayerWrap.setVisibility(View.VISIBLE);
                if (shimmerAnimator != null && !shimmerAnimator.isRunning()) shimmerAnimator.start();
                miniPlayPause.setImageResource(playerBinder.isPlaying() ? R.drawable.ic_pause : R.drawable.ic_play);
                // 春意盎然：服务连接/回首页时提取主色
                // checkDynamicBgStyle 防时序：onServiceConnected 可能早于 onViewCreated 执行，
                // 此时 dynamicBgEnabled 尚未初始化（false），直接判断会漏掉首次取色
                checkDynamicBgStyle();
                if (currentSong.sourceType == Song.SOURCE_RADIO) {
                    // 电台：台标 favicon 直载（走歌名搜图会沿用上一首封面）
                    loadMiniCoverAndColor(currentSong, dynamicBgEnabled);
                } else {
                    loadMiniCover(currentSong.title, currentSong.artist);
                    if (dynamicBgEnabled) {
                        extractAndApplyMagicBgColor(currentSong.title, currentSong.artist);
                    }
                }
                if (playerBinder.isPlaying()) {
                    startCoverRotation();
                } else {
                    pauseCoverRotation();
                }
            }
        }
    }

    private void openPlayerFromMini() {
        if (bound && playerBinder != null) {
            Song currentSong = playerBinder.getCurrentSong();
            if (currentSong != null && currentSong.title != null && !currentSong.title.isEmpty()) {
                SharedPreferences prefs = requireContext().getSharedPreferences("last_played", Context.MODE_PRIVATE);
                String savedPlaylistMode = prefs.getString("playlist_mode", "all");
                String biliNavUrl = prefs.getString("bili_nav_url", "");

                Bundle args = buildPlayerArgs(currentSong, playerBinder.getCurrentIndex(), savedPlaylistMode);
                args.putString("bili_nav_url", biliNavUrl);

                returningFromPlayer = true;
                navigateToPlayer(args);
            } else if (playerBinder.isPlaying() || playerBinder.getCurrentIndex() >= 0) {
                SharedPreferences prefs = requireContext().getSharedPreferences("last_played", Context.MODE_PRIVATE);
                Song resumeSong = Song.fromPrefs(prefs);
                if (resumeSong != null) {
                    Bundle args = buildPlayerArgs(resumeSong, prefs.getInt("position", 0), prefs.getString("playlist_mode", "all"));
                    args.putString("bili_nav_url", prefs.getString("bili_nav_url", ""));

                    returningFromPlayer = true;
                    navigateToPlayer(args);
                }
            }
        }
    }

    /** 更新顶部左右按钮图标颜色（同 Tab 大字查表色） */
    private void updateTopIconColors() {
        if (btnClose == null || btnHelp == null) return;
        boolean useDynamic = dynamicBgEnabled;
        int color;
        if (useDynamic && ThemeColors.getRawDominantColor() != -1) {
            color = com.jingxin.jingxinmusic.util.MagicColor.mapColor(
                    ThemeColors.getRawDominantColor(), isNightMode);
        } else if (useDynamic) {
            color = isNightMode ? 0xFFFFFFFF : 0xFF222222;
        } else {
            color = isNightMode ? ThemeColors.nightTextPrimary() : ThemeColors.dayTextPrimary();
        }
        btnClose.setColorFilter(color, PorterDuff.Mode.SRC_IN);
        btnHelp.setColorFilter(color, PorterDuff.Mode.SRC_IN);
    }

    private android.animation.ObjectAnimator shimmerAnimator;
    /** 更新两条流光线（标题栏+迷你播放栏）颜色：动态模式取封面查表色 */
    private void updateShimmerLineColors() {
        if (titleAccentLine == null || miniShimmerLine == null) return;
        boolean useDynamic = dynamicBgEnabled;
        int brandGreen;
        if (useDynamic && ThemeColors.getRawDominantColor() != -1) {
            brandGreen = com.jingxin.jingxinmusic.util.MagicColor.mapColor(
                    ThemeColors.getRawDominantColor(), isNightMode);
        } else if (useDynamic) {
            brandGreen = isNightMode ? 0xCCFFFFFF : 0xCC222222;
        } else {
            brandGreen = isNightMode ? ThemeColors.nightTabIndicator() : ThemeColors.dayTabIndicator();
        }
        // 标题栏流光线：透明→色→色→透明
        android.graphics.drawable.GradientDrawable accentGradient = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ 0x00000000, brandGreen, brandGreen, 0x00000000 });
        titleAccentLine.setBackground(accentGradient);
        // 迷你播放栏流光线：透明→色→透明
        android.graphics.drawable.GradientDrawable shimmerGradient = new android.graphics.drawable.GradientDrawable(
                android.graphics.drawable.GradientDrawable.Orientation.LEFT_RIGHT,
                new int[]{ 0x00000000, brandGreen, 0x00000000 });
        miniShimmerLine.setBackground(shimmerGradient);
        startMiniShimmerAnimation();
    }

    private void startMiniShimmerAnimation() {
        if (miniShimmerLine == null) return;
        if (shimmerAnimator != null) shimmerAnimator.cancel();
        miniShimmerLine.setTranslationX(-miniShimmerLine.getWidth());
        shimmerAnimator = android.animation.ObjectAnimator.ofFloat(miniShimmerLine, "translationX",
                -getResources().getDisplayMetrics().widthPixels,
                getResources().getDisplayMetrics().widthPixels);
        shimmerAnimator.setDuration(3000);
        shimmerAnimator.setRepeatCount(android.animation.ObjectAnimator.INFINITE);
        shimmerAnimator.setInterpolator(new android.view.animation.LinearInterpolator());
        if (miniPlayerWrap != null && miniPlayerWrap.getVisibility() == View.VISIBLE) {
            shimmerAnimator.start();
        }
    }

    private void startCoverRotation() {
        coverRotationHelper.start();
    }

    private void pauseCoverRotation() {
        coverRotationHelper.pause();
    }

    /**
     * 电台：favicon 直载 mini 封面 + 主色取色（电台 Tab 封面也是 favicon，取色与歌曲封面同链路）
     */
    private void loadMiniCoverAndColor(Song song, boolean colorEnabled) {
        if (song == null) return;
        final String url = song.coverUrl != null ? song.coverUrl : "";
        final String name = song.title != null ? song.title : "";
        final android.content.Context ctx = getContext();
        executor.execute(() -> {
            android.graphics.Bitmap bmp = null;
            try {
                // 优先级与台卡/播放页一致：本地台标 → URL 落盘缓存 → 网络（成功后落盘）
                if (!name.isEmpty()) {
                    bmp = com.jingxin.jingxinmusic.util.RadioBrowserApi.loadLocalLogo(name);
                }
                if (bmp == null && !url.isEmpty() && ctx != null) {
                    bmp = com.jingxin.jingxinmusic.util.RadioBrowserApi.loadFavicon(ctx, url);
                }
                if (bmp == null && !url.isEmpty()) {
                    bmp = com.jingxin.jingxinmusic.util.HttpUtil.getBitmap(url);
                    if (bmp != null && ctx != null) {
                        com.jingxin.jingxinmusic.util.RadioBrowserApi.saveFavicon(ctx, url,
                                com.jingxin.jingxinmusic.util.HttpUtil.getBytes(url));
                    }
                }
            } catch (Exception e) {
                bmp = null;
            }
            if (bmp != null) {
                int size = Math.min(bmp.getWidth(), bmp.getHeight());
                android.graphics.Bitmap squared = android.graphics.Bitmap.createBitmap(
                        bmp,
                        (bmp.getWidth() - size) / 2,
                        (bmp.getHeight() - size) / 2,
                        size, size);
                android.graphics.Bitmap rounded = getScaledRoundedBitmap(squared, 42);
                runOnUi(() -> {
                    if (!isActivityGone()) miniCover.setImageBitmap(rounded);
                });
            } else {
                // 无台标：默认电台图标，不留上一首封面
                runOnUi(() -> {
                    if (!isActivityGone()) miniCover.setImageResource(R.drawable.ic_radio_station);
                });
            }
            if (colorEnabled) {
                extractAndApplyMagicBgColor(name.isEmpty() ? null : name, "电台", bmp);
            }
        });
    }

    private void loadMiniCover(String title, String artist) {
        if (title == null) return;
        executor.execute(() -> {
            android.graphics.Bitmap coverBitmap = null;
            try {
                File coverDir = com.jingxin.jingxinmusic.util.CoverLoader.getCoverDir(requireContext());
                if (coverDir != null) {
                    String coverName = Song.toFileName(title, artist != null ? artist : "") + ".jpg";
                    File coverFile = new File(coverDir, coverName);
                    if (coverFile.exists() && coverFile.length() > 0) {
                        coverBitmap = BitmapUtil.decodeSampledFromFile(coverFile.getAbsolutePath(), 200, 200);
                    }
                    if (coverBitmap == null) {
                        File[] coverFiles = coverDir.listFiles((dir, name) ->
                                name.startsWith(title) && name.endsWith(".jpg"));
                        if (coverFiles != null && coverFiles.length > 0) {
                            coverBitmap = BitmapUtil.decodeSampledFromFile(coverFiles[0].getAbsolutePath(), 200, 200);
                        }
                    }
                }
            } catch (Exception e) {
            }
            if (coverBitmap != null) {
                int size = Math.min(coverBitmap.getWidth(), coverBitmap.getHeight());
                android.graphics.Bitmap squared = android.graphics.Bitmap.createBitmap(
                        coverBitmap,
                        (coverBitmap.getWidth() - size) / 2,
                        (coverBitmap.getHeight() - size) / 2,
                        size, size);
                android.graphics.Bitmap rounded = getScaledRoundedBitmap(squared, 42);
                runOnUi(() -> {
                    if (!isActivityGone()) miniCover.setImageBitmap(rounded);
                });
            }
        });
    }

    private android.graphics.Bitmap getScaledRoundedBitmap(android.graphics.Bitmap bitmap, int dpSize) {
        float density = getResources().getDisplayMetrics().density;
        int px = (int) (dpSize * density);
        return BitmapUtil.createScaledCircularBitmap(bitmap, px);
    }

    // ==================== 动态主色背景（春意盎然） ====================

    /** 检查当前风格是否启用动态主色背景（仅春意盎然） */
    private void checkDynamicBgStyle() {
        dynamicBgEnabled = (ThemeColors.getStyleIndex() == 0);
    }

    /** 应用动态主色背景到首页 DynamicBgView */
    private void applyDynamicBg() {
        // 异步取色回调可能晚于 onDestroyView 到达，此时 mRootView 已为 null
        if (mRootView == null) return;
        int color = ThemeColors.getDominantColor();
        dynamicBgView.setVisibility(View.VISIBLE);
        dynamicBgView.setNightMode(isNightMode);
        dynamicBgView.setTintColor(color);  // -1 时只画底色
        rootLayout.setBackgroundColor(0x00000000);
        View contentLayout = mRootView.findViewById(R.id.content_layout);
        if (contentLayout != null) contentLayout.setBackgroundColor(0x00000000);
    }

    /**
     * 从封面提取主色并按 QQ Music 管线查表，应用到首页背景
     * （MagicColor.extractDominant 8桶取色 → MagicColor.mapColor 色相查10档表）
     */
    private void extractAndApplyMagicBgColor(String title, String artist) {
        extractAndApplyMagicBgColor(title, artist, null);
    }

    /**
     * 重载：coverBitmap 直通版（电台：favicon 网络图直接传入，跳过本地缓存查找）
     */
    private void extractAndApplyMagicBgColor(String title, String artist, android.graphics.Bitmap presetBitmap) {
        if (title == null) return;
        // 后台线程回调时 Fragment 可能已销毁，先快照 Context 引用
        final android.content.Context ctx = getActivity();
        if (ctx == null) return;
        executor.execute(() -> {
            android.graphics.Bitmap coverBitmap = presetBitmap;
            if (coverBitmap == null) {
            try {
                File coverDir = com.jingxin.jingxinmusic.util.CoverLoader.getCoverDir(ctx);
                if (coverDir != null) {
                    String coverName = Song.toFileName(title, artist != null ? artist : "") + ".jpg";
                    File coverFile = new File(coverDir, coverName);
                    if (coverFile.exists() && coverFile.length() > 0) {
                        coverBitmap = BitmapUtil.decodeSampledFromFile(coverFile.getAbsolutePath(), 70, 70);
                    }
                    if (coverBitmap == null) {
                        File[] coverFiles = coverDir.listFiles((dir, name) ->
                                name.startsWith(title) && name.endsWith(".jpg"));
                        if (coverFiles != null && coverFiles.length > 0) {
                            coverBitmap = BitmapUtil.decodeSampledFromFile(coverFiles[0].getAbsolutePath(), 70, 70);
                        }
                    }
                }
            } catch (Exception e) {
            }
            }
            if (coverBitmap == null) {
                // 无封面：清除动态主色，回退纯底色
                ThemeColors.clearDominantColor();
                runOnUi(() -> {
                if (!isActivityGone() && dynamicBgEnabled) {
                    applyDynamicBg();
                    updateTabUI();
                    updateShimmerLineColors();
                    updateTopIconColors();
                    // 文件夹卡片 6 色渐变依赖主色：轻量更新已显示卡片的渐变底色，
                    // 不重绑（notifyDataSetChanged 会“清空封面→异步回填”装一遍，切歌目录不应闪烁）
                    if (browseAdapter != null) browseAdapter.refreshFolderGradientColors();
                }
            });
            return;
            }
            // QQ Music 同款：70x70 缩图 → 8桶取主色 → 色相查表（白天浅色/夜间深色）
            int dominant = com.jingxin.jingxinmusic.util.MagicColor.extractDominant(coverBitmap);
            if (dominant != -1) {
                ThemeColors.setRawDominantColor(dominant);
                int tint = com.jingxin.jingxinmusic.util.MagicColor.mapColor(dominant, !isNightMode);
                ThemeColors.setDominantColor(tint);
            } else {
                ThemeColors.setRawDominantColor(-1);
                ThemeColors.setDominantColor(-1);
            }
            runOnUi(() -> {
                if (!isActivityGone() && dynamicBgEnabled) {
                    applyDynamicBg();
                    updateTabUI();
                    updateShimmerLineColors();
                    updateTopIconColors();
                    // 文件夹卡片 6 色渐变依赖主色：轻量更新渐变底色，不重绑（防切歌封面闪烁）
                    if (browseAdapter != null) browseAdapter.refreshFolderGradientColors();
                }
            });
        });
    }

    /**
     * 判断是否为横屏模式（基于实际宽高比，悬浮模式下优先使用悬浮区域尺寸）
     */
    private boolean isLandscapeMode() {
        int width = 0, height = 0;
        // 优先使用根视图实际测量尺寸（悬浮模式下 = 悬浮区域尺寸）
        if (mRootView != null && mRootView.getWidth() > 0 && mRootView.getHeight() > 0) {
            width = mRootView.getWidth();
            height = mRootView.getHeight();
        }
        // 回退到悬浮区域尺寸
        if (width <= 0 || height <= 0) {
            int floatW = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth();
            int floatH = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
            if (floatW > 0 && floatH > 0) {
                width = floatW;
                height = floatH;
            }
        }
        // 最后回退到窗口可见区域尺寸：不能用 DisplayMetrics——车机分屏/悬浮下
        // 那是整块屏幕（恒横屏），会把竖屏分页判成横屏（修复：横屏排版缩在竖屏区中间）
        if (width <= 0 || height <= 0) {
            android.graphics.Rect frame =
                    com.jingxin.jingxinmusic.util.WindowMetricsCompat.windowFrame(mRootView);
            if (frame.width() > 0 && frame.height() > 0) {
                width = frame.width();
                height = frame.height();
            }
        }
        if ((width <= 0 || height <= 0) && getContext() != null) {
            android.graphics.Rect frame =
                    com.jingxin.jingxinmusic.util.WindowMetricsCompat.windowFrame(getContext());
            if (frame.width() > 0 && frame.height() > 0) {
                width = frame.width();
                height = frame.height();
            }
        }
        return width > height * 1.1f;
    }

    private int calcSpanCount() {
        int screenWidth, screenHeight;
        if (mRootView != null && mRootView.getWidth() > 0 && mRootView.getHeight() > 0) {
            screenWidth = mRootView.getWidth();
            screenHeight = mRootView.getHeight();
        } else {
            // 悬浮模式下优先取悬浮区域尺寸
            int floatW = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatWidth();
            int floatH = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
            if (floatW > 0 && floatH > 0) {
                screenWidth = floatW;
                screenHeight = floatH;
            } else {
                // 回退链同 isLandscapeMode：悬浮区域 → 窗口可见区域（勿用 DisplayMetrics，分屏下恒整屏）
                android.graphics.Rect frame =
                        com.jingxin.jingxinmusic.util.WindowMetricsCompat.windowFrame(mRootView);
                if (frame.width() > 0 && frame.height() > 0) {
                    screenWidth = frame.width();
                    screenHeight = frame.height();
                } else {
                    screenWidth = getResources().getDisplayMetrics().widthPixels;
                    screenHeight = getResources().getDisplayMetrics().heightPixels;
                }
            }
        }
        boolean isLandscape = isLandscapeMode();
        int baseSpan = Math.max(3, screenWidth / 360);
        if (!isLandscape) return baseSpan;
        int availableH = (int) (screenHeight * 0.59f);
        int minSpanFor2Rows = (int) Math.ceil(2.0 * screenWidth / Math.max(1, availableH - 60));
        return Math.max(baseSpan, minSpanFor2Rows);
    }

    /**
     * 网格列数按当前页面宽高统一重算并应用到正在使用的网格：
     * 本地/云/B站/电台用 rvBrowse，歌单用 rvList——窗口尺寸变化
     * （乐酷分屏/全屏/悬浮/返回播放页）后两者都必须重算，
     * 防止歌单沿用窄窗时算出的列数、回全屏后出大卡片
     */
    private void applyGridSpanToActiveList() {
        RecyclerView rv = (currentTab == 3) ? rvList : rvBrowse;
        if (rv == null) return;
        int span = calcSpanCount();
        GridLayoutManager lm = rv.getLayoutManager() instanceof GridLayoutManager
                ? (GridLayoutManager) rv.getLayoutManager() : null;
        if (lm == null || lm.getSpanCount() != span) {
            rv.setLayoutManager(new GridLayoutManager(requireContext(), span));
            if (browseAdapter != null) browseAdapter.notifyDataSetChanged();
        }
    }

    // ==================== 横屏比例布局 ====================

    /**
     * 标题栏顶部避让计算：策略统一在 StatusBarAvoid（只补偿真实伸入状态栏的重叠量）
     */
    private int titleBarTopMargin() {
        return com.jingxin.jingxinmusic.util.StatusBarAvoid.effectiveTopInset(rootLayout, systemTopInset);
    }

    private void applyTitleBarTopMargin() {
        if (titleBar != null) {
            android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) titleBar.getLayoutParams();
            lp.topMargin = titleBarTopMargin();
            titleBar.setLayoutParams(lp);
        }
    }

    private void applyLandscapeProportionalLayout() {
        boolean isLandscape = isLandscapeMode();
        if (mRootView == null) return;
        int height = mRootView.getHeight();
        if (height == 0) {
            // 悬浮模式下根视图未布局时，取悬浮区域高度
            int floatH = com.jingxin.jingxinmusic.floatwindow.LecoFloatManager.getInstance().getFloatHeight();
            if (floatH > 0) {
                height = floatH;
            } else {
                return;
            }
        }
        float density = getResources().getDisplayMetrics().density;

        if (isLandscape) {
            int titleBarH = Math.max(36, (int) (height * 0.10f));
            if (titleBar != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) titleBar.getLayoutParams();
                lp.height = titleBarH;
                lp.topMargin = titleBarTopMargin();
                titleBar.setLayoutParams(lp);
                // 顶部图标按标题栏高度等比缩放，下限20dp防极小屏（下限不得反超比例值）
                int iconSize = (int) Math.max(20 * density, titleBarH * 0.72f);
                if (ivAppIcon != null) {
                    android.widget.FrameLayout.LayoutParams lp2 = (android.widget.FrameLayout.LayoutParams) ivAppIcon.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    ivAppIcon.setLayoutParams(lp2);
                    int appIconPadding = (int)(iconSize * 0.10f);
                    ivAppIcon.setPadding(appIconPadding, appIconPadding, appIconPadding, appIconPadding);
                }
                if (btnClose != null) {
                    android.widget.FrameLayout.LayoutParams lp2 = (android.widget.FrameLayout.LayoutParams) btnClose.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    lp2.leftMargin = (int) (8 * density);
                    btnClose.setLayoutParams(lp2);
                    btnClose.setPadding((int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f));
                }
                if (btnHelp != null) {
                    android.widget.FrameLayout.LayoutParams lp2 = (android.widget.FrameLayout.LayoutParams) btnHelp.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    lp2.rightMargin = (int) (8 * density);
                    btnHelp.setLayoutParams(lp2);
                    btnHelp.setPadding((int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f));
                }
            }
            int tabBarH = Math.max(28, (int) (height * 0.10f));
            if (tabBar != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) tabBar.getLayoutParams();
                lp.height = tabBarH;
                tabBar.setLayoutParams(lp);
                float tabTitleSize = Math.max(10f, tabBarH * 0.38f);
                float tabTopSize = Math.max(4f, tabBarH * 0.16f);
                if (tabLocalTitle != null) tabLocalTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabCloudTitle != null) tabCloudTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabBiliTitle != null) tabBiliTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabRadioTitle != null) tabRadioTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabFavoriteTitle != null) tabFavoriteTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabLocalTop != null) tabLocalTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabCloudTop != null) tabCloudTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabBiliTop != null) tabBiliTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabRadioTop != null) tabRadioTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabFavoriteTop != null) tabFavoriteTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
            }
            if (tvCopyright != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) tvCopyright.getLayoutParams();
                lp.topMargin = Math.max(2, (int) (height * 0.005f));
                lp.bottomMargin = Math.max(2, (int) (height * 0.01f));
                tvCopyright.setLayoutParams(lp);
                tvCopyright.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(8f, height * 0.02f));
            }
            int miniH = Math.max(36, (int) (height * 0.12f));
            if (miniPlayerWrap != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) miniPlayerWrap.getLayoutParams();
                lp.height = miniH;
                miniPlayerWrap.setLayoutParams(lp);
            }
            if (miniPlayer != null) {
                android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams) miniPlayer.getLayoutParams();
                lp.height = miniH - 2;
                miniPlayer.setLayoutParams(lp);
            }
            int miniCoverSize = Math.max(24, (int) (miniH * 0.72f));
            if (miniCover != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) miniCover.getLayoutParams();
                lp.width = miniCoverSize;
                lp.height = miniCoverSize;
                lp.leftMargin = Math.max(4, (int) (miniH * 0.15f));
                lp.rightMargin = Math.max(2, (int) (miniH * 0.1f));
                miniCover.setLayoutParams(lp);
            }
            if (miniPlayPause != null) {
                int btnSize = Math.max(28, (int) (miniH * 0.78f));
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) miniPlayPause.getLayoutParams();
                lp.width = btnSize;
                lp.height = btnSize;
                lp.rightMargin = Math.max(4, (int) (miniH * 0.15f));
                miniPlayPause.setLayoutParams(lp);
            }
            if (miniSongTitle != null) miniSongTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(10f, miniH * 0.24f));
            if (miniSongArtist != null) miniSongArtist.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(8f, miniH * 0.2f));
            int pathBarH = Math.max(28, (int) (height * 0.10f));
            if (pathBar != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) pathBar.getLayoutParams();
                lp.height = pathBarH;
                pathBar.setLayoutParams(lp);
                int pathIconSize = Math.max(20, (int) (pathBarH * 0.8f));
                if (btnNavigateBack != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnNavigateBack.getLayoutParams();
                    lp2.width = pathIconSize; lp2.height = pathIconSize;
                    btnNavigateBack.setLayoutParams(lp2);
                }
                if (btnWebDavSettings != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnWebDavSettings.getLayoutParams();
                    lp2.width = pathIconSize; lp2.height = pathIconSize;
                    btnWebDavSettings.setLayoutParams(lp2);
                }
                if (btnBiliSettings != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnBiliSettings.getLayoutParams();
                    lp2.width = pathIconSize; lp2.height = pathIconSize;
                    btnBiliSettings.setLayoutParams(lp2);
                }
                if (tvBrowsePath != null) tvBrowsePath.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(8f, pathBarH * 0.45f));
            }
            // 歌单返回栏与本地路径栏同规格（高度/图标/字体随屏高缩放）
            if (playlistBar != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) playlistBar.getLayoutParams();
                lp.height = pathBarH;
                playlistBar.setLayoutParams(lp);
                int pathIconSize = Math.max(20, (int) (pathBarH * 0.8f));
                if (btnPlaylistBack != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnPlaylistBack.getLayoutParams();
                    lp2.width = pathIconSize; lp2.height = pathIconSize;
                    btnPlaylistBack.setLayoutParams(lp2);
                }
                if (tvPlaylistTitle != null) tvPlaylistTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(8f, pathBarH * 0.45f));
            }
            if (etSearch != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) etSearch.getLayoutParams();
                lp.height = Math.max(28, (int) (height * 0.05f));
                etSearch.setLayoutParams(lp);
            }
        } else {
            if (titleBar != null) {
                int titleBarH = Math.max((int)(56 * density), (int)(height * 0.08f));
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) titleBar.getLayoutParams();
                lp.height = titleBarH;
                lp.topMargin = titleBarTopMargin();
                titleBar.setLayoutParams(lp);
                // 顶部图标按标题栏高度等比缩放，下限36dp
                int iconSize = Math.max((int)(36 * density), (int)(titleBarH * 0.72f));
                if (ivAppIcon != null) {
                    android.widget.FrameLayout.LayoutParams lp2 = (android.widget.FrameLayout.LayoutParams) ivAppIcon.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    ivAppIcon.setLayoutParams(lp2);
                }
                if (btnClose != null) {
                    android.widget.FrameLayout.LayoutParams lp2 = (android.widget.FrameLayout.LayoutParams) btnClose.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    lp2.leftMargin = (int) (8 * density);
                    btnClose.setLayoutParams(lp2);
                    btnClose.setPadding((int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f));
                }
                if (btnHelp != null) {
                    android.widget.FrameLayout.LayoutParams lp2 = (android.widget.FrameLayout.LayoutParams) btnHelp.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    lp2.rightMargin = (int) (8 * density);
                    btnHelp.setLayoutParams(lp2);
                    btnHelp.setPadding((int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f), (int)(iconSize * 0.17f));
                }
            }
            if (tabBar != null) {
                int tabBarH = Math.max((int)(56 * density), (int)(height * 0.08f));
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) tabBar.getLayoutParams();
                lp.height = tabBarH;
                tabBar.setLayoutParams(lp);
                float tabTitleSize = Math.max(14f * density, tabBarH * 0.25f);
                float tabTopSize = Math.max(6f * density, tabBarH * 0.11f);
                if (tabLocalTitle != null) tabLocalTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabCloudTitle != null) tabCloudTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabBiliTitle != null) tabBiliTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabRadioTitle != null) tabRadioTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabFavoriteTitle != null) tabFavoriteTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTitleSize);
                if (tabLocalTop != null) tabLocalTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabCloudTop != null) tabCloudTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabBiliTop != null) tabBiliTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabRadioTop != null) tabRadioTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                if (tabFavoriteTop != null) tabFavoriteTop.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, tabTopSize);
                // 指示器宽度 = Tab 宽度的 60%
                if (tabIndicator != null) {
                    android.widget.FrameLayout.LayoutParams ilp = (android.widget.FrameLayout.LayoutParams) tabIndicator.getLayoutParams();
                    ilp.width = Math.max((int)(39 * density), (int)(tabBarH * 0.7f));
                    tabIndicator.setLayoutParams(ilp);
                }
            }
            if (tvCopyright != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) tvCopyright.getLayoutParams();
                lp.topMargin = Math.max((int)(8 * density), (int)(height * 0.006f));
                lp.bottomMargin = Math.max((int)(12 * density), (int)(height * 0.008f));
                tvCopyright.setLayoutParams(lp);
                tvCopyright.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(11f * density, height * 0.016f));
            }
            int miniH = Math.max((int)(58 * density), (int)(height * 0.10f));
            if (miniPlayerWrap != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) miniPlayerWrap.getLayoutParams();
                lp.height = miniH;
                miniPlayerWrap.setLayoutParams(lp);
            }
            if (miniPlayer != null) {
                android.widget.FrameLayout.LayoutParams lp = (android.widget.FrameLayout.LayoutParams) miniPlayer.getLayoutParams();
                lp.height = miniH - 2;
                miniPlayer.setLayoutParams(lp);
            }
            int miniCoverSize = Math.max((int)(42 * density), (int)(miniH * 0.72f));
            if (miniCover != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) miniCover.getLayoutParams();
                lp.width = miniCoverSize; lp.height = miniCoverSize;
                lp.leftMargin = Math.max((int)(12 * density), (int)(miniH * 0.15f)); lp.rightMargin = Math.max((int)(8 * density), (int)(miniH * 0.1f));
                miniCover.setLayoutParams(lp);
            }
            int btnSize = Math.max((int)(44 * density), (int)(miniH * 0.76f));
            if (miniPlayPause != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) miniPlayPause.getLayoutParams();
                lp.width = btnSize; lp.height = btnSize;
                lp.rightMargin = Math.max((int)(12 * density), (int)(miniH * 0.15f));
                miniPlayPause.setLayoutParams(lp);
            }
            if (miniSongTitle != null) miniSongTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(14f * density, miniH * 0.24f));
            if (miniSongArtist != null) miniSongArtist.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(12f * density, miniH * 0.2f));
            int pathBarH = Math.max((int)(56 * density), (int)(height * 0.08f));
            if (pathBar != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) pathBar.getLayoutParams();
                lp.height = pathBarH;
                pathBar.setLayoutParams(lp);
                int iconSize = Math.max((int)(20 * density), (int)(pathBarH * 0.7f));
                if (btnNavigateBack != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnNavigateBack.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    btnNavigateBack.setLayoutParams(lp2);
                }
                if (btnWebDavSettings != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnWebDavSettings.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    btnWebDavSettings.setLayoutParams(lp2);
                }
                if (btnBiliSettings != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnBiliSettings.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    btnBiliSettings.setLayoutParams(lp2);
                }
                if (tvBrowsePath != null) tvBrowsePath.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(13f * density, pathBarH * 0.3f));
            }
            // 歌单返回栏与本地路径栏同规格（高度/图标/字体随屏高缩放）
            if (playlistBar != null) {
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) playlistBar.getLayoutParams();
                lp.height = pathBarH;
                playlistBar.setLayoutParams(lp);
                int iconSize = Math.max((int)(20 * density), (int)(pathBarH * 0.7f));
                if (btnPlaylistBack != null) {
                    android.widget.LinearLayout.LayoutParams lp2 = (android.widget.LinearLayout.LayoutParams) btnPlaylistBack.getLayoutParams();
                    lp2.width = iconSize; lp2.height = iconSize;
                    btnPlaylistBack.setLayoutParams(lp2);
                }
                if (tvPlaylistTitle != null) tvPlaylistTitle.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(13f * density, pathBarH * 0.3f));
            }
            if (searchBarContainer != null) {
                int searchBarH = Math.max((int)(40 * density), (int)(height * 0.08f));
                android.widget.LinearLayout.LayoutParams lp = (android.widget.LinearLayout.LayoutParams) searchBarContainer.getLayoutParams();
                lp.height = searchBarH;
                searchBarContainer.setLayoutParams(lp);
                if (etSearch != null) {
                    etSearch.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(14f * density, searchBarH * 0.28f));
                }
                if (tvSongCount != null) {
                    tvSongCount.setTextSize(android.util.TypedValue.COMPLEX_UNIT_PX, Math.max(12f * density, searchBarH * 0.24f));
                }
            }
        }
    }
}
