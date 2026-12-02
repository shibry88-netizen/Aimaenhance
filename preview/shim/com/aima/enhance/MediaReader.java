package com.aima.enhance;

import android.content.Context;
import android.graphics.Bitmap;

/**
 * 预览器专用桩：字段与真实 MediaReader 一致，但由 HudPreview 直接塞假数据，
 * 不碰 android.media.session.*（预览器没有那些 shim）。
 */
public final class MediaReader {
    public static boolean has = false;
    public static String title = "";
    public static String artist = "";
    public static String album = "";
    public static String pkg = "";
    public static boolean playing = false;
    public static long durMs = -1L;
    public static long baseMs = -1L;
    public static long baseAt = 0L;
    public static Bitmap art = null;
    public static String state = "手机未在播放";

    public static void poll(Context ctx) { }

    public static long posMs() {
        return baseMs;
    }

    private MediaReader() { }
}
