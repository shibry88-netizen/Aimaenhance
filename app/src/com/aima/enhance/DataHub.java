package com.aima.enhance;

import java.util.ArrayList;
import java.util.List;

/**
 * 真实数据中枢：模块钩子写入，HUD 读取。
 *
 * 约定：
 *   - 每个通道都有 "ever" 标记（是否曾经拿到过真数据）。
 *   - HUD 逻辑：ever == true → 显示真值（过期就显示 --）；ever == false → 回落示例动画。
 *   - 所有写入都要 try/catch，绝不能把异常抛回被钩的热路径。
 */
public final class DataHub {

    /** 探针版本号：每次改钩子都 +1，方便对着日志确认跑的是哪版 */
    public static final int VERSION = 27;

    // ==================================================== 主题仪表（NinebotDash 主题包）
    /** 当前主题 id（见 AimaThemePack.THEME_IDS）；主题模式下 HudView 用它渲染整屏仪表。 */
    public static volatile String themeId = "cyber";

    // ==================================================== 自动投屏（v0.7.5 补完）
    //
    // 设计：连上车 → 自动起投屏；投屏建立后不再打扰；用户退出投屏后本轮不再重投；
    //       车断开 → 重置，等下一次连接。所有状态都可落盘，模块重启不丢。
    /** 自动投屏总开关（手机端点「自动投屏 开/关」控制，落盘第三行） */
    public static volatile boolean autoCast = true;
    /** 最近一次看到投屏 Presentation 的时间戳（>0 = 这条链路起过） */
    public static volatile long castAliveAt = 0L;
    /** 本轮投屏已由用户结束（Presentation 关闭）—— 不自动重投，等下次连接事件 */
    public static volatile boolean castEnded = false;
    /** 本轮自动尝试次数 / 最后一次尝试时间 */
    public static volatile int autoCastTries = 0;
    public static volatile long autoCastAt = 0L;
    /** 自动投屏当前状态（人话，写日志用） */
    public static volatile String autoCastNote = "待机";
    /** 真机上验证过能起投屏的方法名（用户手动成功一次后自动学到，落盘第四行） */
    public static volatile String castMethod = "";

    // ==================================================== 通知

    public static final class Notif {
        public final String app;
        public final String text;
        public final String pkg;
        public final long at;

        public Notif(String app, String text, String pkg, long at) {
            this.app = app;
            this.text = text;
            this.pkg = pkg;
            this.at = at;
        }
    }

    private static final List<Notif> NOTIFS = new ArrayList<Notif>();
    /** 每次有新通知 +1，HUD 用它判断"有没有变过" */
    public static volatile long notifVersion = 0L;
    public static volatile boolean notifEver = false;
    public static volatile long notifAt = 0L;

    public static void pushNotif(String app, String text, String pkg) {
        if (text == null) {
            return;
        }
        String t = text.trim();
        if (t.isEmpty()) {
            return;
        }
        if (t.length() > 60) {
            t = t.substring(0, 60);
        }
        long now = System.currentTimeMillis();
        synchronized (NOTIFS) {
            for (int i = 0; i < NOTIFS.size(); i++) {
                Notif n = NOTIFS.get(i);
                if (n.pkg != null && n.pkg.equals(pkg) && n.text.equals(t)
                        && now - n.at < 15000L) {
                    NOTIFS.remove(i);
                    break;
                }
            }
            NOTIFS.add(0, new Notif(app == null ? pkg : app, t, pkg, now));
            while (NOTIFS.size() > 8) {
                NOTIFS.remove(NOTIFS.size() - 1);
            }
        }
        notifEver = true;
        notifAt = now;
        notifVersion++;
        hit("通知");
    }

    /** 最新的在前，最多 8 条 */
    public static List<Notif> notifs() {
        synchronized (NOTIFS) {
            return new ArrayList<Notif>(NOTIFS);
        }
    }

    // ==================================================== 车速

    public static volatile boolean speedEver = false;
    public static volatile float speedKmh = 0f;
    public static volatile long speedAt = 0L;
    public static volatile String speedSrc = "";

    public static void setSpeed(float v, String src) {
        if (v < 0f || v > 400f) {
            return;
        }
        speedKmh = v;
        speedSrc = src;
        speedEver = true;
        speedAt = System.currentTimeMillis();
        // 主显示与统计必须同源，否则「表显 40、极速 38」这种自相矛盾会让人以为坏了
        Trip.feed(v);
        pushSpeedHistory(v);
        hit("车速");
    }

    public static boolean speedFresh() {
        return speedEver && System.currentTimeMillis() - speedAt < 8000L;
    }

    /** 当前车速是否来自车辆（BLE 仪表）而非导航 GPS 推算 */
    public static boolean speedFromVehicle() {
        return "仪表".equals(speedSrc);
    }

    /** 最近 60 帧车速环形缓冲（主题画速度曲线用） */
    private static final float[] SPEED_RING = new float[60];
    private static int speedRingIdx = 0;
    private static int speedRingCount = 0;

    private static void pushSpeedHistory(float v) {
        synchronized (SPEED_RING) {
            SPEED_RING[speedRingIdx] = v;
            speedRingIdx = (speedRingIdx + 1) % SPEED_RING.length;
            if (speedRingCount < SPEED_RING.length) {
                speedRingCount++;
            }
        }
    }

    /** 按时间顺序返回最近的车速（最旧 → 最新）；不足 2 帧时返回空数组 */
    public static double[] speedHistory() {
        synchronized (SPEED_RING) {
            if (speedRingCount < 2) {
                return new double[0];
            }
            double[] out = new double[speedRingCount];
            for (int i = 0; i < speedRingCount; i++) {
                int idx = (speedRingIdx - speedRingCount + i + SPEED_RING.length * 2) % SPEED_RING.length;
                out[i] = SPEED_RING[idx];
            }
            return out;
        }
    }

    // ==================================================== 行程统计（极速 / 均速 / 里程 / 时长）
    //
    // 为什么自己做：车不给里程，主题却要显示「极速 均速 本次里程」。
    // 做法：对车速做时间积分（梯形法）。三个必须的防线：
    //   1) 静止死区 2km/h —— GPS 停车漂移 1~3km/h，不设死区里程会一直虚涨；
    //   2) 单帧间隔上限 5s —— 断连后第一帧不能把几分钟当成"刚才一直在跑"积分；
    //   3) 极速加速度约束 —— 滤掉 GPS 单帧跳变（20→120→20），但持续高速仍会被接受。
    // 断档 30 分钟视为新行程，自动清零。
    public static final class Trip {

        /** 极速 km/h */
        public static volatile float maxKmh = 0f;
        /** 均速 km/h（行驶均速 = 里程 / 行驶时长，不含停车） */
        public static volatile float avgKmh = 0f;
        /** 本次里程 km */
        public static volatile float distKm = 0f;
        /** 行驶时长 ms（只累计速度高于死区的时间） */
        public static volatile long movingMs = 0L;
        /** 本次行程开始时间戳 */
        public static volatile long startedAt = 0L;

        private static volatile float lastSpeed = 0f;
        private static volatile long lastAt = 0L;
        private static volatile long lastSaveAt = 0L;

        /** 静止死区（km/h）：低于它不算里程、不算时长 */
        private static final float DEAD_KMH = 2.0f;
        /** 单帧最大积分间隔 */
        private static final long MAX_GAP_MS = 5000L;
        /** 断档多久自动开新行程 */
        private static final long NEW_TRIP_GAP_MS = 30L * 60L * 1000L;
        /** 极速物理约束：每秒最多允许变化多少 km/h（电动车 0→50 约 4s，留余量） */
        private static final float MAX_ACC_KMH_PER_SEC = 15f;

        /** 模块启动时由 AimaModule 注入，用于落盘 */
        public static volatile android.content.Context appCtx = null;

        /** 车速每来一帧调用一次（由 setSpeed 统一入口，已是同步方法） */
        public static synchronized void feed(float v) {
            try {
                if (v < 0f || v > 400f) {
                    return;
                }
                long now = System.currentTimeMillis();
                // 首次 / 断档太久 → 新行程。清零后继续走一遍，让这一帧成为起点（dt=0，不积分）
                boolean fresh = false;
                if (startedAt == 0L || (lastAt > 0L && now - lastAt > NEW_TRIP_GAP_MS)) {
                    reset(now, v);
                    fresh = true;
                }
                long dt = now - lastAt;
                if (lastAt > 0L && dt > 0L && dt <= MAX_GAP_MS) {
                    // 梯形积分：这一段的平均速度 × 时间
                    double mid = (v + lastSpeed) / 2.0;
                    if (mid > DEAD_KMH) {
                        distKm += (float) (mid * dt / 3600000.0);
                        movingMs += dt;
                    }
                    if (movingMs >= 5000L) {
                        avgKmh = (float) (distKm / (movingMs / 3600000.0));
                    }
                }
                // 极速：物理上不可能的单帧跳变不认；持续高速下一帧就会被接受
                // 同时低于死区的值不进极速（GPS 静止漂移 1~2km/h 不该成为「极速」）
                if (v > maxKmh && v >= DEAD_KMH) {
                    boolean plausible = true;
                    if (lastAt > 0L && dt > 0L && dt <= MAX_GAP_MS) {
                        float allow = (float) (MAX_ACC_KMH_PER_SEC * dt / 1000.0) + 3f;
                        if (v > lastSpeed + allow) {
                            plausible = false;
                        }
                    }
                    if (plausible) {
                        maxKmh = v;
                    }
                }
                lastSpeed = v;
                lastAt = now;
                save(fresh);
            } catch (Throwable ignored) {
            }
        }

        /** 手动清零（手机端「重置行程」/ 换车 / 想看单程数据） */
        public static synchronized void reset() {
            reset(System.currentTimeMillis(), speedKmh);
            save(true);
        }

        private static void reset(long now, float baseSpeed) {
            maxKmh = 0f;
            avgKmh = 0f;
            distKm = 0f;
            movingMs = 0L;
            startedAt = now;
            lastSpeed = baseSpeed;
            lastAt = now;
        }

        /** 是否有可显示的统计（至少跑过一小段，避免刚上车就显示 0.0） */
        public static boolean hasData() {
            return movingMs >= 3000L || maxKmh > 0f;
        }

        public static long durationSec() {
            return movingMs / 1000L;
        }

        // ---- 落盘：进程被杀（用户强停爱玛出行）后统计不归零 ----

        private static java.io.File file() {
            try {
                android.content.Context c = appCtx;
                if (c == null) {
                    return null;
                }
                java.io.File dir = c.getExternalFilesDir(null);
                if (dir == null) {
                    dir = c.getFilesDir();
                }
                if (dir == null) {
                    return null;
                }
                dir.mkdirs();
                return new java.io.File(dir, "AimaEnhance_trip.txt");
            } catch (Throwable t) {
                return null;
            }
        }

        /** 每 15 秒或里程每涨 0.1km 落一次，避免高频 IO */
        private static void save(boolean force) {
            try {
                long now = System.currentTimeMillis();
                if (!force && now - lastSaveAt < 15000L) {
                    return;
                }
                java.io.File f = file();
                if (f == null) {
                    return;
                }
                lastSaveAt = now;
                java.io.FileWriter w = new java.io.FileWriter(f, false);
                w.write(maxKmh + "|" + avgKmh + "|" + distKm + "|" + movingMs
                        + "|" + startedAt + "|" + lastAt);
                w.close();
            } catch (Throwable ignored) {
            }
        }

        /** 模块启动时调用一次 */
        public static synchronized void load() {
            try {
                java.io.File f = file();
                if (f == null || !f.exists()) {
                    return;
                }
                java.io.BufferedReader r = new java.io.BufferedReader(
                        new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
                String s = r.readLine();
                r.close();
                if (s == null) {
                    return;
                }
                String[] p = s.split("\\|");
                if (p.length < 6) {
                    return;
                }
                float mx = Float.parseFloat(p[0]);
                float av = Float.parseFloat(p[1]);
                float ds = Float.parseFloat(p[2]);
                long mv = Long.parseLong(p[3]);
                long st = Long.parseLong(p[4]);
                long la = Long.parseLong(p[5]);
                // 断档超过 30 分钟 → 上次行程已结束，不恢复
                if (la > 0L && System.currentTimeMillis() - la > NEW_TRIP_GAP_MS) {
                    return;
                }
                if (mx < 0f || mx > 400f || ds < 0f || mv < 0L) {
                    return;
                }
                maxKmh = mx;
                avgKmh = av;
                distKm = ds;
                movingMs = mv;
                startedAt = st;
                // lastAt = 0 表示「需要重新建立基准」：恢复后第一帧只当起点，
                // 不参与积分、不比极速，避免把停机期间的速度差算进去
                lastAt = 0L;
                lastSpeed = 0f;
                lastSaveAt = System.currentTimeMillis();
            } catch (Throwable ignored) {
            }
        }
    }

    // ==================================================== 车辆电量

    public static volatile boolean batteryEver = false;
    public static volatile int batteryPct = -1;
    public static volatile boolean charging = false;
    public static volatile long batteryAt = 0L;
    public static volatile String batterySrc = "";

    public static void setBattery(float v, String src) {
        float pct = v;
        if (pct > 0f && pct <= 1f) {
            pct = pct * 100f;
        }
        if (pct < 0f || pct > 100f) {
            return;
        }
        batteryPct = Math.round(pct);
        batterySrc = src;
        batteryEver = true;
        batteryAt = System.currentTimeMillis();
        hit("电量");
    }

    public static void setCharging(boolean b) {
        charging = b;
    }

    public static boolean batteryFresh() {
        return batteryEver && System.currentTimeMillis() - batteryAt < 120000L;
    }

    // ==================================================== 导航

    public static volatile boolean naviEver = false;
    public static volatile long naviAt = 0L;
    /** 下一转方向：0 左 1 右 2 直行 3 掉头 4 左前 5 右前 6 环岛 */
    public static volatile int naviDir = 2;
    /** 下一转原始 icon 码（未知语义时保留，供对日志） */
    public static volatile int naviIconRaw = -1;
    /** 距下一转的米数 */
    public static volatile float nextDistM = 0f;
    /** 剩余路程 km */
    public static volatile float remainKm = -1f;
    /** 剩余时间 分钟 */
    public static volatile int remainMin = -1;
    /** 到达时刻 epoch ms */
    public static volatile long arriveAt = 0L;
    /** 当前路段名 */
    public static volatile String roadName = "";
    /** 下一转要进入的路名 */
    public static volatile String nextRoad = "";
    /** 转向文字（来自导航自带的 turnIconName，如"左转"） */
    public static volatile String turnName = "";
    /** 路段引导文字（"左转进入解放路"） */
    public static volatile String guideText = "";
    /** 目的地名 */
    public static volatile String naviDest = "";
    /** 限速 km/h */
    public static volatile int speedLimit = -1;
    /** 是否见过仪表里的车辆电量控件（说明这条链路存在） */
    public static volatile boolean vehicleBatterySeen = false;

    // ---- 底层真实地图控件的边界（占整个投屏画面的比例），用于在 HUD 上"挖洞"透出百度地图 ----
    public static volatile boolean mapRectKnown = false;
    public static volatile float mapL = 0f, mapT = 0f, mapR = 0f, mapB = 0f;
    public static volatile int mapW = 0, mapH = 0;   // 记录时的父容器尺寸

    /** 车端 BLE MAC（离线客户端要用） */
    public static volatile String bleMac = "";

    /** 投屏模式：hud = 排版后的 HUD（默认）；cast = App 投屏 */
    public static volatile String mode = "hud";


    public static void setBleMac(String mac) {
        if (mac == null || mac.isEmpty()) {
            return;
        }
        bleMac = mac;
    }

    public static void setMapRect(int l, int t, int w, int h, int parentW, int parentH) {
        if (w <= 20 || h <= 20 || parentW <= 0 || parentH <= 0) {
            return;
        }
        mapL = (float) l / parentW;
        mapT = (float) t / parentH;
        mapR = (float) (l + w) / parentW;
        mapB = (float) (t + h) / parentH;
        mapW = parentW;
        mapH = parentH;
        mapRectKnown = true;
    }
    /** 剩余红绿灯数 */
    public static volatile int remainLights = -1;
    /** 导航提示语（onNotificationShow） */
    public static volatile String naviNotice = "";
    /** 导航自带的"剩余距离/时间"字符串（如 "5.1公里"） */
    public static volatile String remainDistStr = "";
    public static volatile String remainTimeStr = "";
    /** 原始值（米 / 秒），只用于对日志 */
    public static volatile int remainDistRaw = -1;
    public static volatile int remainTimeRaw = -1;

    public static void setNaviIcon(int icon) {
        naviIconRaw = icon;
        naviDir = mapIcon(icon);
        naviEver = true;
        naviAt = System.currentTimeMillis();
        hit("导航");
    }

    public static void setNextDist(float m) {
        if (m < 0f || m > 200000f) {
            return;
        }
        nextDistM = m;
        naviEver = true;
        naviAt = System.currentTimeMillis();
        hit("导航");
    }

    public static void setRemainKm(float km) {
        if (km < 0f || km > 2000f) {
            return;
        }
        remainKm = km;
        naviEver = true;
        naviAt = System.currentTimeMillis();
        hit("导航");
    }

    public static void setRemainMin(int min) {
        if (min < 0 || min > 3000) {
            return;
        }
        remainMin = min;
        naviEver = true;
        naviAt = System.currentTimeMillis();
        hit("导航");
    }

    public static void setArriveAt(long ms) {
        if (ms <= 0L) {
            return;
        }
        arriveAt = ms;
        hit("导航");
    }

    public static void setRoad(String r) {
        if (r == null || r.isEmpty()) {
            return;
        }
        roadName = r;
        hit("导航");
    }

    public static void setNextRoad(String r) {
        if (r == null || r.isEmpty()) {
            return;
        }
        nextRoad = r;
        hit("导航");
    }

    public static void setTurnName(String t) {
        if (t == null || t.isEmpty() || t.length() > 12) {
            return;
        }
        turnName = t;
        hit("导航");
    }

    public static void setGuideText(String t) {
        if (t == null || t.isEmpty() || t.length() > 30) {
            return;
        }
        guideText = t;
        hit("导航");
    }

    public static void setNaviDest(String d) {
        if (d == null || d.isEmpty() || d.length() > 40) {
            return;
        }
        naviDest = d;
        hit("导航");
    }

    public static void setSpeedLimit(int v) {
        if (v <= 0 || v > 200) {
            return;
        }
        speedLimit = v;
        hit("导航");
    }

    public static void noteVehicleBatteryView() {
        vehicleBatterySeen = true;
    }

    /** 导航原始剩余量：距离单位米、时间单位秒（真机实测 onRemainInfoUpdate(5090, 577)） */
    public static void setRemainRaw(int distMeters, int timeSeconds) {
        if (distMeters >= 0 && distMeters < 2000000) {
            remainDistRaw = distMeters;
            setRemainKm(distMeters / 1000f);
        }
        if (timeSeconds >= 0 && timeSeconds < 90000) {
            remainTimeRaw = timeSeconds;
            setRemainMin(timeSeconds / 60);
        }
    }

    public static void setRemainLights(int n) {
        if (n < 0 || n > 200) {
            return;
        }
        remainLights = n;
        hit("导航");
    }

    public static void setNaviNotice(String s) {
        if (s == null || s.isEmpty() || s.length() > 40) {
            return;
        }
        naviNotice = s;
        hit("导航");
    }

    public static void setRemainDistStr(String s) {
        if (s == null || s.isEmpty() || s.length() > 20) {
            return;
        }
        remainDistStr = s;
    }

    public static void setRemainTimeStr(String s) {
        if (s == null || s.isEmpty() || s.length() > 20) {
            return;
        }
        remainTimeStr = s;
    }

    public static boolean naviFresh() {
        return naviEver && System.currentTimeMillis() - naviAt < 20000L;
    }

    /**
     * EasyConn 的 naviIcon 字典（来自 ECP_P2C_PHONE_HUDINFO$NAVI_ICON 实测枚举）：
     *   0 UNDEFINED / 1 VEHICLE / 2 LEFT / 3 RIGHT / 4 LEFT_FRONT / 5 RIGHT_FRONT
     *   6 LEFT_REAR / 7 RIGHT_REAR / 8 TURN_LEFT / 9 GO_STRAIGHT / 10 VIA_POINT
     *   11 ENTER_ROUNDABOUT / 12 EXIT_ROUNDABOUT / 13 SERVICE_AREA / 14 TOLLGATE
     *   15 DESTINATION / 16 TUNNEL / 17 CROSSWALK / 18 OVERPASS / 19 UNDERGROUND
     * 统一成：0 左 / 1 右 / 2 直行 / 3 掉头 / 4 左前 / 5 右前
     */
    private static int mapIcon(int icon) {
        switch (icon) {
            case 2:
            case 6:
                return 0;
            case 3:
            case 7:
                return 1;
            case 4:
                return 4;
            case 5:
                return 5;
            case 8:
                return 3;
            default:
                return 2;
        }
    }

    // ==================================================== 探针计数（诊断用）

    private static final java.util.LinkedHashMap<String, Integer> HITS =
            new java.util.LinkedHashMap<String, Integer>();

    public static void hit(String channel) {
        synchronized (HITS) {
            Integer c = HITS.get(channel);
            HITS.put(channel, c == null ? 1 : c + 1);
        }
    }

    public static String hits() {
        StringBuilder sb = new StringBuilder();
        synchronized (HITS) {
            for (java.util.Map.Entry<String, Integer> e : HITS.entrySet()) {
                if (sb.length() > 0) {
                    sb.append(' ');
                }
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
        }
        return sb.length() == 0 ? "无" : sb.toString();
    }

    /** 一次快照：一次性看清导航这一路到底吸到没有（打日志用） */
    public static String snapshot() {
        return "road=" + roadName + " nextRoad=" + nextRoad + " turn=" + turnName
                + " icon=" + naviIconRaw + " dir=" + naviDir
                + " nextDist=" + ((int) nextDistM) + "m"
                + " remainRaw=" + remainDistRaw + "m/" + remainTimeRaw + "s"
                + " remain=" + remainKm + "km/" + remainMin + "min"
                + " str=" + remainDistStr + "|" + remainTimeStr
                + " spd=" + speedKmh + " limit=" + speedLimit
                + " lights=" + remainLights + " dest=" + naviDest
                + " guide=" + guideText + " notice=" + naviNotice
                + " mode=" + mode;
    }

    public static String summary() {
        return "v" + VERSION + " speed=" + (speedEver ? speedKmh + "/" + speedSrc : "--")
                + " batt=" + (batteryEver ? batteryPct + "%" : "--")
                + " navi=" + (naviEver ? (naviDir + "@" + nextDistM + "m/" + remainKm + "km") : "--")
                + " notif=" + notifVersion;
    }

    private DataHub() {
    }
}
