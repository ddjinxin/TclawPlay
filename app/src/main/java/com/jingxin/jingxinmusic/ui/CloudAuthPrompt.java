package com.jingxin.jingxinmusic.ui;

import android.app.Activity;
import android.content.Context;

import androidx.fragment.app.Fragment;

import com.jingxin.jingxinmusic.HostActivity;
import com.jingxin.jingxinmusic.R;
import com.jingxin.jingxinmusic.fragment.AliyunLoginFragment;
import com.jingxin.jingxinmusic.fragment.BaiduLoginFragment;
import com.jingxin.jingxinmusic.fragment.Cloud189LoginFragment;
import com.jingxin.jingxinmusic.model.NetSource;
import com.jingxin.jingxinmusic.util.AliyunApi;
import com.jingxin.jingxinmusic.util.BaiduApi;
import com.jingxin.jingxinmusic.util.Cloud189Api;

/**
 * 云盘会话失效统一入口：清掉已失效的本地会话，并拉起对应扫码登录页。
 * 先清会话可保证登录页一定展示二维码（否则残留会话会误显示“已登录”），
 * 同时让浏览层后续按 hasSession=false 走“回源列表”的路径，不会反复弹页。
 */
public final class CloudAuthPrompt {

    private CloudAuthPrompt() {}

    /**
     * 打开对应云盘的扫码登录页。
     * @param type NetSource.TYPE_CLOUD189 / TYPE_ALIYUN / TYPE_BAIDU；其它类型忽略
     * @return true 表示已处理（含“已在该登录页”）
     */
    public static boolean open(Fragment from, String type) {
        if (from == null || type == null) return false;
        Activity a = from.getActivity();
        if (!from.isAdded() || a == null || a.isFinishing() || a.isDestroyed()) return false;
        if (!(a instanceof HostActivity)) return false;

        Fragment login;
        switch (type) {
            case NetSource.TYPE_CLOUD189: login = new Cloud189LoginFragment(); break;
            case NetSource.TYPE_ALIYUN: login = new AliyunLoginFragment(); break;
            case NetSource.TYPE_BAIDU: login = new BaiduLoginFragment(); break;
            default: return false;
        }
        clearSession(from.requireContext(), type);

        HostActivity host = (HostActivity) a;
        Fragment cur = host.getSupportFragmentManager().findFragmentById(R.id.fragment_container);
        if (cur != null && cur.getClass() == login.getClass()) return true;
        host.navigateTo(login, true);
        return true;
    }

    /** 清该云盘已失效的会话（各 Api 内部同时清直链缓存） */
    private static void clearSession(Context ctx, String type) {
        switch (type) {
            case NetSource.TYPE_CLOUD189:
                Cloud189Api.clearSession(ctx);
                Cloud189Api.invalidateUrlCache();
                break;
            case NetSource.TYPE_ALIYUN:
                AliyunApi.clearSession(ctx);
                break;
            case NetSource.TYPE_BAIDU:
                BaiduApi.clearSession(ctx);
                break;
            default:
                break;
        }
    }
}
