package com.aima.enhance;

import android.graphics.Bitmap;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * 主题缩略图渲染器 —— 用真正的 FluxCluster 引擎把 14 套主题各画一张预览图。
 *
 * 关键点：
 *  - renderFrame() 内部复用同一张 Bitmap，返回值不能直接缓存，必须立刻缩放成独立副本；
 *  - 引擎非线程安全，所有渲染串行化（单线程池）；
 *  - 缩略图固定 512×200（原图 1024×400 的一半），14 张约 5.6MB，可接受。
 *
 * 预览用的是一份固定演示数据（车速 48 / 电量 76% / 导航中），
 * 只为展示主题长相，不代表实车数据。
 */
final class ThemePreview {

    static final int THUMB_W = 512;
    static final int THUMB_H = 200;

    interface Listener {
        void onReady(String themeId, Bitmap thumb);
    }

    private static final Map<String, Bitmap> CACHE = new HashMap<String, Bitmap>();
    private static final Set<String> PENDING = new HashSet<String>();
    private static final ExecutorService POOL = Executors.newSingleThreadExecutor();

    private static com.aima.themepack.AimaThemePack sPack;

    private ThemePreview() {
    }

    static Bitmap cached(String id) {
        synchronized (CACHE) {
            return CACHE.get(id);
        }
    }

    /** 同步取（缓存命中）或异步渲染后回调。回调在主线程。 */
    static void request(final String id, final Listener l) {
        if (id == null) {
            return;
        }
        Bitmap hit = cached(id);
        if (hit != null) {
            l.onReady(id, hit);
            return;
        }
        synchronized (PENDING) {
            if (PENDING.contains(id)) {
                return;   // 已在队列里，避免重复渲染
            }
            PENDING.add(id);
        }
        POOL.execute(new Runnable() {
            @Override
            public void run() {
                Bitmap thumb = null;
                try {
                    thumb = renderNow(id);
                } catch (Throwable ignored) {
                    // 单个主题渲染失败不影响其它
                }
                synchronized (CACHE) {
                    if (thumb != null) {
                        CACHE.put(id, thumb);
                    }
                }
                synchronized (PENDING) {
                    PENDING.remove(id);
                }
                final Bitmap out = thumb;
                if (out != null) {
                    l.onReady(id, out);
                }
            }
        });
    }

    private static Bitmap renderNow(String id) {
        if (sPack == null) {
            sPack = com.aima.themepack.AimaThemePack.create();
        }
        com.aima.themepack.AimaThemePack.Inputs in =
                new com.aima.themepack.AimaThemePack.Inputs();
        // 固定演示数据（仅预览用）
        in.setSpeedKmh(48);
        in.setMaxSpeedKmh(120);
        in.setSourceKind(1);
        in.setBatteryPercent(76);
        in.setNavActive(true);
        in.setNavManeuver(2);            // RIGHT
        in.setNavNextTurnMeters(320);
        in.setNavNextRoad("解放路");
        in.setNavDestination("公司");
        in.setNavRemainingMeters(4200);
        in.setNavRemainingSeconds(900);
        in.setNavInstruction("右转进入解放路");

        Bitmap raw = sPack.render(in, id);
        if (raw == null || raw.isRecycled()) {
            return null;
        }
        // 必须复制：引擎内部那张是复用的
        return Bitmap.createScaledBitmap(raw, THUMB_W, THUMB_H, true);
    }

    /** 预热：进入主题选择时一次性把 14 张排进队列 */
    static void warmUp(String[] ids, final Listener l) {
        for (String id : ids) {
            request(id, l);
        }
    }
}
