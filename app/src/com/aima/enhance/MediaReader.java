package com.aima.enhance;

import android.content.ComponentName;
import android.content.Context;
import android.graphics.Bitmap;
import android.media.MediaMetadata;
import android.media.session.MediaController;
import android.media.session.MediaSessionManager;
import android.media.session.PlaybackState;

import java.util.List;

/**
 * 读"手机此刻在播放什么"（媒体会话），供车机上的播放界面用（v0.7 模式②）。
 *
 * 为什么能读：模块跑在**爱玛出行进程**里，而爱玛出行自己就持有「通知使用权」
 * （NotificationListenerService = net.easyconn.carman.NotificationService），
 * 所以 MediaSessionManager.getActiveSessions(那个组件) 是合法的 —— 不需要额外权限，
 * 也不需要 MediaProjection。
 *
 * 省电约定：每秒最多扫一次；封面只在曲目变化时重新取；播放位置用
 * baseMs + (now - baseAt) 插值，不去每秒问控制器。
 */
public final class MediaReader {

    /** 字段都是 volatile：写入在 HUD 的刷新线程，读取在绘制里 */
    public static volatile boolean has = false;
    public static volatile String title = "";
    public static volatile String artist = "";
    public static volatile String album = "";
    public static volatile String pkg = "";
    public static volatile boolean playing = false;
    public static volatile long durMs = -1L;
    public static volatile long baseMs = -1L;
    public static volatile long baseAt = 0L;
    public static volatile Bitmap art = null;
    /** 空态用的一句话（没会话时显示它） */
    public static volatile String state = "手机未在播放";

    private static final String NS_CLASS = "net.easyconn.carman.NotificationService";

    private static long sLastPoll = 0L;
    private static String sArtKey = "";

    private MediaReader() {
    }

    /** 当前应显示的位置（毫秒）；拿不到返回 -1 */
    public static long posMs() {
        if (baseMs < 0) {
            return -1L;
        }
        if (!playing) {
            return baseMs;
        }
        long p = baseMs + (System.currentTimeMillis() - baseAt);
        if (durMs > 0 && p > durMs) {
            return durMs;
        }
        return p;
    }

    /** 每秒最多一次；mode 不是 hud 时才被调用 */
    public static void poll(Context ctx) {
        if (ctx == null) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - sLastPoll < 1000L) {
            return;
        }
        sLastPoll = now;
        try {
            MediaSessionManager msm =
                    (MediaSessionManager) ctx.getSystemService(Context.MEDIA_SESSION_SERVICE);
            if (msm == null) {
                reset("系统没有媒体会话服务");
                return;
            }
            List<MediaController> list = msm.getActiveSessions(
                    new ComponentName(ctx.getPackageName(), NS_CLASS));
            if (list == null || list.isEmpty()) {
                reset("手机未在播放");
                return;
            }
            MediaController pick = null;
            for (MediaController c : list) {
                if (c == null) {
                    continue;
                }
                PlaybackState st = c.getPlaybackState();
                if (st != null && st.getState() == PlaybackState.STATE_PLAYING) {
                    pick = c;
                    break;
                }
            }
            if (pick == null) {
                pick = list.get(0);
            }
            read(pick);
        } catch (Throwable t) {
            reset("读媒体会话失败（" + t.getClass().getSimpleName() + "）");
        }
    }

    private static void read(MediaController c) {
        MediaMetadata m = c.getMetadata();
        PlaybackState st = c.getPlaybackState();

        String t = m == null ? "" : s(m, MediaMetadata.METADATA_KEY_TITLE);
        String a = m == null ? "" : s(m, MediaMetadata.METADATA_KEY_ARTIST);
        if (a.length() == 0 && m != null) {
            a = s(m, MediaMetadata.METADATA_KEY_ALBUM_ARTIST);
        }
        if (a.length() == 0 && m != null) {
            a = s(m, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE);
        }
        String al = m == null ? "" : s(m, MediaMetadata.METADATA_KEY_ALBUM);

        title = t;
        artist = a;
        album = al;
        pkg = c.getPackageName() == null ? "" : c.getPackageName();
        durMs = m == null ? -1L : m.getLong(MediaMetadata.METADATA_KEY_DURATION);
        baseMs = st == null ? -1L : st.getPosition();
        baseAt = System.currentTimeMillis();
        playing = st != null && st.getState() == PlaybackState.STATE_PLAYING;
        state = word(st);
        has = t.length() > 0 || a.length() > 0;

        // 封面：只在曲目变化时重新取（解码一次挺贵）
        String key = pkg + "|" + t + "|" + a;
        if (!key.equals(sArtKey)) {
            sArtKey = key;
            art = pickArt(m);
        }
    }

    private static String s(MediaMetadata m, String key) {
        try {
            String v = m.getString(key);
            return v == null ? "" : v.trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static Bitmap pickArt(MediaMetadata m) {
        if (m == null) {
            return null;
        }
        try {
            Bitmap b = m.getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART);
            if (b == null) {
                b = m.getBitmap(MediaMetadata.METADATA_KEY_ART);
            }
            if (b == null && m.getDescription() != null) {
                b = m.getDescription().getIconBitmap();
            }
            if (b == null) {
                b = m.getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON);
            }
            return b;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String word(PlaybackState st) {
        if (st == null) {
            return "空闲";
        }
        switch (st.getState()) {
            case PlaybackState.STATE_PLAYING:
                return "正在播放";
            case PlaybackState.STATE_PAUSED:
                return "已暂停";
            case PlaybackState.STATE_BUFFERING:
                return "缓冲中";
            case PlaybackState.STATE_STOPPED:
                return "已停止";
            case PlaybackState.STATE_FAST_FORWARDING:
                return "快进中";
            case PlaybackState.STATE_REWINDING:
                return "快退中";
            default:
                return "空闲";
        }
    }

    private static void reset(String why) {
        has = false;
        state = why;
        title = "";
        artist = "";
        album = "";
        pkg = "";
        playing = false;
        durMs = -1L;
        baseMs = -1L;
        art = null;
    }
}
