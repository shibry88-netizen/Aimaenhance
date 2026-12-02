package com.aima.enhance;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.os.BatteryManager;
import android.os.Handler;
import android.os.Looper;
import android.view.View;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 投屏 HUD v2.0 —— 删减重排版（v0.7）
 *
 * 这一版**删掉了三块**：车控（车辆控制面板 / 安全闸 / 探测 / 无感解锁）、
 * 音乐（歌词气泡 / 歌名 / 播放状态）、转向图形（左上左转灯 / 左下右转灯 / 底部下一转箭头）。
 * 排版依据：《AimaEnhance · 投屏 HUD 排版规范 v2.0（删减重排版 · 地图放大）》。
 *
 * 分区（1024×400 基准坐标，绘制时统一乘 s = 实际宽 / 1024）：
 *   ① 顶部条  0,0     1024×72    车速 x28 · 时间 中心 x512 · 手机电量 右对齐 x950 + 图标 x964..990
 *   ② 通知列  832,80  184×256    最多 3 条
 *   ③ 地图区  8,80    816×256    透出底层真实百度地图；**区内不放任何东西**（指北针/来源标签可选且 ≤26px）
 *   ④ 底部条  0,344   1024×56    路名 x28 · 下一转 x300 + x346 · 剩余 x600 · 红绿灯 x850 + x869
 *
 * 不变量：画布 1024×400 @212dpi；触摸 = NONE（没有任何可点/可悬停/可滚动元素）；
 * 地图区里只有真实地图，周围面板 90% 不透明玻璃压在亮底地图上 —— 保证文字对比度。
 */
public class HudView extends View {

    private static final int ACCENT = 0xFF8FE8FF;      // ICE
    private static final int MINT = 0xFFB9FFC4;
    private static final int TEXT_MAIN = 0xF2FFFFFF;   // T1
    private static final int TEXT_DIM = 0x99FFFFFF;    // T2
    private static final int TEXT_FAINT = 0x5EFFFFFF;  // T3

    private static final int GLASS = 0xE60A0E14;       // rgba(10,14,20,.90)
    private static final int LINE = 0x1CFFFFFF;        // rgba(255,255,255,.11)
    private static final int CARD_LINE = 0x1AFFFFFF;   // rgba(255,255,255,.10)
    private static final int MAP_LINE = 0x33FFFFFF;    // rgba(255,255,255,.20)
    private static final int MAP_EMPTY_BG = 0xFF161B22;
    private static final int FLOAT_BG = 0xB80A0E14;    // rgba(10,14,20,.72)

    private final Paint p = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rc = new RectF();

    private final RectF rcTop = new RectF();
    private final RectF rcNotif = new RectF();
    private final RectF rcMap = new RectF();
    private final RectF rcBottom = new RectF();

    private final Typeface tfBlack = Typeface.create("sans-serif-black", Typeface.NORMAL);
    private final Typeface tfMed = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    private final Typeface tfReg = Typeface.create("sans-serif", Typeface.NORMAL);

    private final SimpleDateFormat hmFmt = new SimpleDateFormat("HH:mm", Locale.US);
    private final SimpleDateFormat dmFmt = new SimpleDateFormat("MM-dd EEE", Locale.CHINA);

    // ---- 手机电量（广播）----
    private int phonePct = -1;
    private boolean phoneCharging = false;

    // ---- 当前帧数据 ----
    private float speedKmh;
    private boolean speedOk;
    private String roadName = "";
    private String turnDist = "";
    private String turnAction = "";
    private String remainText = "";
    private int lights = -1;
    private final List<DataHub.Notif> liveNotifs = new ArrayList<DataHub.Notif>();
    private boolean mapReady;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            if (!"hud".equals(DataHub.mode)) {
                // 只有播放页需要读媒体会话；每秒最多一次，在 MediaReader 里节流
                MediaReader.poll(getContext());
            }
            refresh();
            invalidate();
            handler.postDelayed(this, 400L);   // 没有闪烁类动效了，400ms 足够
        }
    };

    private final BroadcastReceiver batteryRx = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            onBattery(intent);
        }
    };

    public HudView(Context context) {
        super(context);
        setClickable(false);
        setFocusable(false);
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        try {
            getContext().registerReceiver(batteryRx,
                    new IntentFilter(Intent.ACTION_BATTERY_CHANGED));
        } catch (Throwable ignored) {
        }
        handler.removeCallbacks(ticker);
        handler.post(ticker);
    }

    @Override
    protected void onDetachedFromWindow() {
        super.onDetachedFromWindow();
        try {
            getContext().unregisterReceiver(batteryRx);
        } catch (Throwable ignored) {
        }
        handler.removeCallbacks(ticker);
    }

    private void onBattery(Intent i) {
        if (i == null) {
            return;
        }
        int level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1);
        int scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, -1);
        if (level >= 0 && scale > 0) {
            phonePct = Math.round(level * 100f / scale);
        }
        int st = i.getIntExtra(BatteryManager.EXTRA_STATUS, -1);
        phoneCharging = st == BatteryManager.BATTERY_STATUS_CHARGING
                || st == BatteryManager.BATTERY_STATUS_FULL;
    }

    // ------------------------------------------------------------------ 数据

    /**
     * 只读真值，**不给假数据**（规范 §4：宁可是 `--`，也不要猜）。
     * 每项都有"接上没接上"的判定，接不上就交给绘制层显示空态。
     */
    private void refresh() {
        // 车速：只有 speedFresh 才算真值
        speedOk = DataHub.speedFresh() || DataHub.speedEver;
        speedKmh = speedOk ? Math.max(0f, DataHub.speedKmh) : 0f;

        // 导航文本
        boolean navi = DataHub.naviFresh();
        roadName = (navi && DataHub.roadName != null) ? DataHub.roadName.trim() : "";
        turnAction = navi ? safe(DataHub.turnName) : "";
        turnDist = navi ? fmtDist(DataHub.nextDistM) : "";
        remainText = navi ? fmtRemain(DataHub.remainKm, DataHub.remainMin) : "";
        lights = navi ? DataHub.remainLights : -1;

        // 通知（最多 3 条）
        liveNotifs.clear();
        liveNotifs.addAll(DataHub.notifs());
        while (liveNotifs.size() > 3) {
            liveNotifs.remove(liveNotifs.size() - 1);
        }

        mapReady = DataHub.mapRectKnown;
    }

    private static String safe(String s) {
        return s == null ? "" : s.trim();
    }

    private static String fmtDist(float m) {
        if (m < 0) {
            return "";
        }
        if (m < 1000f) {
            return ((int) Math.round(m / 10f) * 10) + "m";
        }
        return String.format(Locale.US, "%.1fkm", m / 1000f);
    }

    private static String fmtRemain(float km, int min) {
        if (km < 0 && min < 0) {
            return "";
        }
        StringBuilder sb = new StringBuilder("剩余 ");
        sb.append(km < 0 ? "--" : String.format(Locale.US, "%.1f km", km));
        if (min >= 0) {
            sb.append(" · 约 ").append(min).append(" min");
        }
        return sb.toString();
    }

    // ------------------------------------------------------------------ 绘制

    /**
     * 地图洞的归一化位置（0~1，相对整屏）。模块拿它把底层真实地图框到这块里。
     * v0.7：227,117 570×198 → **8,80 816×256**（宽 79.7% / 高 64.0%，面积 +85%）。
     */
    public static float[] middleRectFractions() {
        return new float[]{
                8f / 1024f,    // 0.0078125
                80f / 400f,    // 0.2
                824f / 1024f,  // 0.8046875
                336f / 400f    // 0.84
        };
    }

    // ---- 主题仪表（NinebotDash / FluxCluster 引擎，GPL-3.0）----
    // 懒加载：第一次进主题模式才构造，构造失败自动降级回液态玻璃 HUD，不影响原功能。
    private static volatile com.aima.themepack.AimaThemePack sThemePack;
    private static volatile boolean sThemePackFailed;

    @Override
    protected void onDraw(Canvas c) {
        float W = getWidth();
        float H = getHeight();
        if (W <= 0 || H <= 0) {
            return;
        }
        // 告诉模块「投屏还活着」：自动投屏靠这个信号避免长投屏被误判为已退出
        AimaModule.touchCastAlive();
        refresh();
        float s = W / 1024f;

        // 模式③：主题仪表 —— 整屏画 NinebotDash 主题（自带导航视口，不挖地图洞）
        if ("theme".equals(DataHub.mode)) {
            if (drawTheme(c, s)) {
                return;
            }
            // 主题渲染失败 → 降级到原 HUD（继续往下画）
        } else if (!"hud".equals(DataHub.mode)) {
            // 模式②（播放界面）时 HUD 让位，整屏画播放页
            playerPage(c, s);
            return;
        }

        rcTop.set(0, 0, 1024 * s, 72 * s);
        rcNotif.set(832 * s, 80 * s, 1016 * s, 336 * s);
        rcMap.set(8 * s, 80 * s, 824 * s, 336 * s);
        rcBottom.set(0, 344 * s, 1024 * s, 400 * s);

        // 面板之外**不铺底色**：那些地方要让底层真实地图透出来（含面板与地图之间的 8px 缝）
        topBar(c, s);
        notifColumn(c, s);
        mapArea(c, s);
        bottomBar(c, s);
    }

    /**
     * 把 DataHub 的真数据映射成主题输入并整屏绘制。
     * 缺数据一律留空（宁可 --，不编假值）——与整体规范一致。
     * @return true 已画好；false 渲染失败，调用方应降级到原 HUD
     */
    private boolean drawTheme(Canvas c, float s) {
        if (sThemePackFailed) {
            return false;
        }
        try {
            if (sThemePack == null) {
                sThemePack = com.aima.themepack.AimaThemePack.create();
            }
            com.aima.themepack.AimaThemePack.Inputs in =
                    new com.aima.themepack.AimaThemePack.Inputs();

            // 车速：只在曾经拿到真值时给，否则 0（主题会显示 0，非编造）
            in.setSpeedKmh(speedOk ? speedKmh : 0f);
            // 来源如实标注：模块的车速可能来自导航 GPS，也可能来自仪表 BLE，不能一律当车辆数据
            in.setSourceKind(DataHub.speedFromVehicle() ? 1 : 0);

            // 行程统计：极速 / 均速 / 本次里程 / 行驶时长（DataHub.Trip 实时积分，已落盘）
            if (DataHub.Trip.hasData()) {
                in.setMaxSpeedKmh(DataHub.Trip.maxKmh);
                in.setAvgSpeedKmh(DataHub.Trip.avgKmh);
                in.setTripDistanceKm(DataHub.Trip.distKm);
                in.setTripDurationSec(DataHub.Trip.durationSec());
            }
            // 近 60 帧速度序列（给主题画速度曲线；没有就空列表，主题自己有兜底）
            double[] hist = DataHub.speedHistory();
            if (hist.length > 1) {
                java.util.List<Double> hl = new java.util.ArrayList<>(hist.length);
                for (double d : hist) {
                    hl.add(d);
                }
                in.setSpeedHistory(hl);
            }

            // 车辆电量：DataHub.batteryEver 才给
            if (DataHub.batteryEver && DataHub.batteryPct >= 0) {
                in.setBatteryPercent(DataHub.batteryPct);
            }

            // 导航：只把真值映射进去
            boolean navi = DataHub.naviFresh();
            in.setNavActive(navi);
            if (navi) {
                in.setNavManeuver(themeManeuver(DataHub.naviDir));
                if (DataHub.nextDistM >= 0f) {
                    in.setNavNextTurnMeters(DataHub.nextDistM);
                }
                if (DataHub.remainKm >= 0f) {
                    in.setNavRemainingMeters(DataHub.remainKm * 1000.0);
                }
                if (DataHub.remainMin >= 0) {
                    in.setNavRemainingSeconds(DataHub.remainMin * 60.0);
                }
                in.setNavNextRoad(safe(DataHub.nextRoad));
                in.setNavDestination(safe(DataHub.naviDest));
                String instr = safe(DataHub.guideText);
                if (instr.length() == 0) {
                    instr = safe(DataHub.turnName);
                }
                in.setNavInstruction(instr);
            }

            String themeId = DataHub.themeId;
            android.graphics.Bitmap bm = sThemePack.render(in, themeId);
            if (bm == null || bm.isRecycled()) {
                return false;
            }
            android.graphics.Paint tp = themePaint;
            tp.setFilterBitmap(true);
            // 主题产物固定 1024×400，按 HUD 实际尺寸等比铺满
            c.drawBitmap(bm, null, new RectF(0f, 0f, 1024f * s, 400f * s), tp);
            return true;
        } catch (Throwable t) {
            sThemePackFailed = true;   // 一次性失败即锁定，避免每帧抛异常
            return false;
        }
    }

    private final Paint themePaint = new Paint(Paint.ANTI_ALIAS_FLAG);

    /** DataHub.naviDir(0左/1右/2直行/3掉头/4左前/5右前) → 主题 maneuver 枚举序号 */
    private static int themeManeuver(int dir) {
        switch (dir) {
            case 0: return 1;   // LEFT
            case 1: return 2;   // RIGHT
            case 3: return 7;   // U_TURN
            case 4: return 3;   // SLIGHT_LEFT
            case 5: return 4;   // SLIGHT_RIGHT
            default: return 0;  // STRAIGHT
        }
    }

    /**
     * 模式②「播放界面」：读手机正在播放的媒体会话，在车机上画一个满屏播放页。
     * 读不到会话就显示空态 —— 不编假数据（规范 §4 同款原则）。
     *
     * 版面（1024×400）：左 封面 232×232 @x56 垂直居中；右 x320 起 标题 30px /
     * 歌手 16px / 进度条 / 时间 / 播放状态 + 来源；右上角小钟。
     */
    private void playerPage(Canvas c, float s) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(0xFF0A0E14);
        c.drawRect(0, 0, 1024 * s, 400 * s, p);

        // 右上角小钟：骑车时也得知道几点
        p.setTypeface(tfReg);
        p.setTextSize(13 * s);
        p.setColor(TEXT_FAINT);
        String clock = hmFmt.format(new Date());
        c.drawText(clock, 984 * s - p.measureText(clock), vBase(p, 30 * s), p);

        if (!MediaReader.has) {
            p.setTypeface(tfMed);
            p.setTextSize(20 * s);
            p.setColor(TEXT_DIM);
            String t1 = "手机未在播放";
            c.drawText(t1, 512 * s - p.measureText(t1) / 2f, vBase(p, 186 * s), p);
            p.setTypeface(tfReg);
            p.setTextSize(13 * s);
            p.setColor(TEXT_FAINT);
            String t2 = "在手机上开始播放，这里就会显示播放界面";
            c.drawText(t2, 512 * s - p.measureText(t2) / 2f, vBase(p, 218 * s), p);
            // 只在"原因"与主文案不同时才补一行（比如权限/服务异常），避免重复
            String st = MediaReader.state == null ? "" : MediaReader.state;
            if (st.length() > 0 && !st.contains("未在播放")) {
                String t3 = "（" + st + "）";
                c.drawText(t3, 512 * s - p.measureText(t3) / 2f, vBase(p, 244 * s), p);
            }
            return;
        }

        // ---- 左：封面 ----
        float ax = 56 * s, ay = 84 * s, asz = 232 * s;
        RectF artBox = new RectF(ax, ay, ax + asz, ay + asz);
        android.graphics.Bitmap bm = MediaReader.art;
        if (bm != null && !bm.isRecycled()) {
            c.save();
            path.reset();
            path.addRoundRect(artBox, 14 * s, 14 * s, Path.Direction.CW);
            c.clipPath(path);
            c.drawBitmap(bm, null, artBox, p);
            c.restore();
        } else {
            p.setColor(0xFF161B22);
            c.drawRoundRect(artBox, 14 * s, 14 * s, p);
            p.setColor(TEXT_FAINT);
            p.setTypeface(tfReg);
            p.setTextSize(44 * s);
            c.drawText("♪", artBox.centerX() - p.measureText("♪") / 2f,
                    vBase(p, artBox.centerY()), p);
        }

        // ---- 右：标题 / 歌手 / 进度 / 状态 ----
        float x = 320 * s;
        float maxW = 984 * s - x;

        p.setTypeface(tfMed);
        p.setTextSize(30 * s);
        p.setColor(TEXT_MAIN);
        String ttl = MediaReader.title.length() > 0 ? MediaReader.title : "未知曲目";
        c.drawText(ellipsize(ttl, p, maxW), x, vBase(p, 130 * s), p);

        p.setTypeface(tfReg);
        p.setTextSize(16 * s);
        p.setColor(TEXT_DIM);
        String sub = MediaReader.artist;
        if (sub.length() == 0) {
            sub = MediaReader.album;
        }
        if (sub.length() == 0) {
            sub = MediaReader.pkg;
        }
        c.drawText(ellipsize(sub, p, maxW), x, vBase(p, 168 * s), p);

        // 进度条
        long pos = MediaReader.posMs();
        long dur = MediaReader.durMs;
        float barY = 232 * s, barH = 6 * s, barW = maxW;
        RectF bar = new RectF(x, barY, x + barW, barY + barH);
        p.setColor(0x33FFFFFF);
        c.drawRoundRect(bar, barH / 2f, barH / 2f, p);
        if (dur > 0 && pos >= 0) {
            float f = Math.min(1f, (float) pos / (float) dur);
            p.setColor(MINT);
            c.drawRoundRect(new RectF(x, barY, x + barW * f, barY + barH),
                    barH / 2f, barH / 2f, p);
        }

        p.setTypeface(tfReg);
        p.setTextSize(12 * s);
        p.setColor(TEXT_FAINT);
        c.drawText(mmss(pos), x, vBase(p, 260 * s), p);
        String total = dur > 0 ? mmss(dur) : "--:--";
        c.drawText(total, x + barW - p.measureText(total), vBase(p, 260 * s), p);

        // 播放状态 + 来源
        p.setTypeface(tfMed);
        p.setTextSize(14 * s);
        p.setColor(ACCENT);
        String st = MediaReader.state;
        c.drawText(st, x, vBase(p, 298 * s), p);
        float stW = p.measureText(st);
        p.setTypeface(tfReg);
        p.setTextSize(12 * s);
        p.setColor(TEXT_FAINT);
        String src = MediaReader.pkg.length() > 0 ? (" · " + MediaReader.pkg) : "";
        if (src.length() > 0) {
            c.drawText(ellipsize(src, p, Math.max(40f * s, maxW - stW - 8 * s)),
                    x + stW + 6 * s, vBase(p, 298 * s), p);
        }

        p.setTextSize(11 * s);
        c.drawText("在手机上换歌 · 车机屏不可触控", x, vBase(p, 340 * s), p);
        p.setStyle(Paint.Style.FILL);
    }

    /** 毫秒 -> m:ss */
    private static String mmss(long ms) {
        if (ms < 0) {
            return "--:--";
        }
        long sec = ms / 1000L;
        return String.format(Locale.US, "%d:%02d", sec / 60L, sec % 60L);
    }

    /** 90% 不透明玻璃（规范 §5：面板不留透明度给地图） */
    private void glass(Canvas c, RectF r, float radius, int alphaOver) {
        p.setShader(null);
        p.setStyle(Paint.Style.FILL);
        p.setColor(alphaOver);
        if (radius > 0) {
            c.drawRoundRect(r, radius, radius, p);
        } else {
            c.drawRect(r, p);
        }
    }

    /** 把文字垂直居中到 cy 所需的 baseline */
    private static float vBase(Paint p, float cy) {
        return cy - (p.ascent() + p.descent()) / 2f;
    }

    // ---------------------------------------------------------------- ① 顶部条

    private void topBar(Canvas c, float s) {
        glass(c, rcTop, 0f, GLASS);
        p.setStyle(Paint.Style.FILL);
        p.setColor(LINE);
        c.drawRect(0, rcTop.bottom - Math.max(1f, s), rcTop.right, rcTop.bottom, p);

        // ---- 车速：数字 44px Black，x=28，垂直居中 y=36 ----
        p.setTypeface(tfBlack);
        p.setTextSize(44 * s);
        p.setColor(speedOk ? TEXT_MAIN : TEXT_FAINT);
        String sp = speedOk ? String.valueOf((int) Math.round(speedKmh)) : "--";
        float bx = 28 * s;
        float cy = 36 * s;
        c.drawText(sp, bx, vBase(p, cy), p);
        float numW = p.measureText(sp);
        p.setTypeface(tfReg);
        p.setTextSize(13 * s);
        p.setColor(speedOk ? TEXT_DIM : TEXT_FAINT);
        c.drawText("km/h", bx + numW + 8 * s, vBase(p, cy), p);

        // ---- 时间：中心 x=512，第一行 24px 加粗 / 第二行 11px ----
        Date now = new Date();
        String t1 = hmFmt.format(now);
        String t2 = dmFmt.format(now);
        float mid = 512 * s;
        p.setTypeface(tfMed);
        p.setTextSize(24 * s);
        p.setColor(TEXT_MAIN);
        c.drawText(t1, mid - p.measureText(t1) / 2f, vBase(p, 30 * s), p);
        p.setTypeface(tfReg);
        p.setTextSize(11 * s);
        p.setColor(TEXT_FAINT);
        c.drawText(t2, mid - p.measureText(t2) / 2f, vBase(p, 52 * s), p);

        // ---- 手机电量：数字右对齐到 x=950，20px 加粗 MINT；图标 x=964..990 ----
        p.setTypeface(tfMed);
        p.setTextSize(20 * s);
        String bs = phonePct >= 0 ? (phonePct + "%") : "--";
        p.setColor(phonePct >= 0 ? MINT : TEXT_FAINT);
        c.drawText(bs, 950 * s - p.measureText(bs), vBase(p, cy), p);
        batteryIcon(c, 964 * s, cy, 26 * s, 13 * s);
    }

    /** 26×13 描边电池 + 按百分比的 MINT 填充 */
    private void batteryIcon(Canvas c, float left, float cy, float w, float h) {
        float top = cy - h / 2f;
        RectF body = new RectF(left, top, left + w - 4f, top + h);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, h / 9f));
        p.setColor(0x8CFFFFFF);                 // rgba(255,255,255,.55)
        c.drawRoundRect(body, h / 4f, h / 4f, p);
        // 正极小凸点
        p.setStyle(Paint.Style.FILL);
        float tipW = body.height() / 3f;
        RectF tip = new RectF(body.right + p.getStrokeWidth(),
                cy - tipW / 2f, body.right + p.getStrokeWidth() + 3f, cy + tipW / 2f);
        c.drawRoundRect(tip, 1.5f, 1.5f, p);
        if (phonePct > 0) {
            float inset = p.getStrokeWidth() + 1.5f;
            RectF fill = new RectF(body.left + inset, body.top + inset,
                    body.left + inset + (body.width() - inset * 2f) * Math.min(100, phonePct) / 100f,
                    body.bottom - inset);
            p.setColor(MINT);
            c.drawRoundRect(fill, h / 6f, h / 6f, p);
        }
    }

    // ---------------------------------------------------------------- ② 通知列

    private void notifColumn(Canvas c, float s) {
        glass(c, rcNotif, 10 * s, GLASS);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s));
        p.setColor(CARD_LINE);
        c.drawRoundRect(rcNotif, 10 * s, 10 * s, p);

        float pad = 12 * s;
        float x = rcNotif.left + pad;
        float maxW = rcNotif.width() - pad * 2f;

        p.setStyle(Paint.Style.FILL);
        p.setTypeface(tfReg);
        p.setTextSize(11 * s);
        p.setColor(TEXT_FAINT);
        c.drawText("通知", x, vBase(p, 92 * s), p);

        if (liveNotifs.isEmpty()) {
            // 空态：虚线框 + 「暂无通知」居中
            float top = 124 * s;
            float bottom = top + 56 * s;
            RectF box = new RectF(x, top, x + maxW, bottom);
            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, s));
            p.setColor(0x1FFFFFFF);
            p.setPathEffect(new android.graphics.DashPathEffect(
                    new float[]{5 * s, 4 * s}, 0f));
            c.drawRoundRect(box, 8 * s, 8 * s, p);
            p.setPathEffect(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(TEXT_FAINT);
            p.setTextSize(12 * s);
            String s0 = "暂无通知";
            c.drawText(s0, box.centerX() - p.measureText(s0) / 2f, vBase(p, box.centerY()), p);
            return;
        }

        float y = 108 * s;
        for (int i = 0; i < liveNotifs.size(); i++) {
            DataHub.Notif n = liveNotifs.get(i);
            // App 名 10px ICE
            p.setTypeface(tfMed);
            p.setTextSize(10 * s);
            p.setColor(ACCENT);
            c.drawText(clip(n.app == null ? "" : n.app, p, maxW), x, vBase(p, y + 6 * s), p);

            // 正文 12px T1，最多 2 行，超出 … 截断
            p.setTypeface(tfReg);
            p.setTextSize(12 * s);
            p.setColor(TEXT_MAIN);
            String[] lines = wrap2(n.text == null ? "" : n.text, p, maxW);
            float ly = y + 24 * s;
            for (int k = 0; k < lines.length; k++) {
                c.drawText(lines[k], x, vBase(p, ly), p);
                ly += 12 * s * 1.45f;
            }
            y += 10 * s + (lines.length * 12 * s * 1.45f) + 10 * s;
        }
    }

    /** 折成最多两行；第二行放不下的部分用 … 结尾 */
    private static String[] wrap2(String text, Paint p, float maxW) {
        List<String> out = new ArrayList<String>();
        StringBuilder line = new StringBuilder();
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch == '\n') {
                out.add(line.toString());
                line.setLength(0);
                if (out.size() >= 2) {
                    return new String[]{out.get(0), ellipsize(out.get(1), p, maxW)};
                }
                continue;
            }
            String cand = line.toString() + ch;
            if (p.measureText(cand) > maxW && line.length() > 0) {
                out.add(line.toString());
                line.setLength(0);
                if (out.size() >= 2) {
                    return new String[]{out.get(0),
                            ellipsize(text.substring(i), p, maxW)};
                }
            }
            line.append(ch);
        }
        if (line.length() > 0) {
            out.add(line.toString());
        }
        while (out.isEmpty()) {
            out.add("");
        }
        return new String[]{out.get(0),
                out.size() > 1 ? ellipsize(out.get(1), p, maxW) : ""};
    }

    private static String ellipsize(String s, Paint p, float maxW) {
        if (s == null || s.length() == 0) {
            return "";
        }
        if (p.measureText(s) <= maxW) {
            return s;
        }
        for (int n = s.length() - 1; n > 0; n--) {
            String cand = s.substring(0, n) + "…";
            if (p.measureText(cand) <= maxW) {
                return cand;
            }
        }
        return "…";
    }

    // ---------------------------------------------------------------- ③ 地图区

    private void mapArea(Canvas c, float s) {
        if (!mapReady) {
            // 空态：深底 + 极淡网格 + 提示（规范 §4）
            p.setShader(null);
            p.setStyle(Paint.Style.FILL);
            p.setColor(MAP_EMPTY_BG);
            c.drawRoundRect(rcMap, 10 * s, 10 * s, p);

            p.setStyle(Paint.Style.STROKE);
            p.setStrokeWidth(Math.max(1f, s));
            p.setColor(0x0FFFFFFF);
            float step = 32 * s;
            c.save();
            path.reset();
            path.addRoundRect(rcMap, 10 * s, 10 * s, Path.Direction.CW);
            c.clipPath(path);
            for (float gx = rcMap.left; gx < rcMap.right; gx += step) {
                c.drawLine(gx, rcMap.top, gx, rcMap.bottom, p);
            }
            for (float gy = rcMap.top; gy < rcMap.bottom; gy += step) {
                c.drawLine(rcMap.left, gy, rcMap.right, gy, p);
            }
            c.restore();

            p.setStyle(Paint.Style.FILL);
            p.setColor(TEXT_FAINT);
            p.setTypeface(tfReg);
            p.setTextSize(13 * s);
            String hint = "等待投屏地图就位…";
            c.drawText(hint, rcMap.centerX() - p.measureText(hint) / 2f,
                    vBase(p, rcMap.centerY()), p);
            return;
        }

        // 地图已就位：只画一圈细边框（区内不放任何东西）
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, s));
        p.setColor(MAP_LINE);
        c.drawRoundRect(rcMap, 10 * s, 10 * s, p);
        p.setStyle(Paint.Style.FILL);

        // 可选浮标：指北针（右上，内缩 8px，26×26）
        float cx = rcMap.right - 8 * s - 13 * s;
        float cy = rcMap.top + 8 * s + 13 * s;
        p.setColor(FLOAT_BG);
        c.drawCircle(cx, cy, 13 * s, p);
        p.setColor(ACCENT);
        p.setTypeface(tfMed);
        p.setTextSize(12 * s);
        c.drawText("N", cx - p.measureText("N") / 2f, vBase(p, cy), p);

        // 可选浮标：来源标签（右下，内缩 8px）
        String src = "百度地图 · 实况";
        p.setTypeface(tfReg);
        p.setTextSize(10 * s);
        float tw = p.measureText(src);
        float bx = rcMap.right - 8 * s - tw - 12 * s;
        float by = rcMap.bottom - 8 * s - 14 * s;
        RectF bg = new RectF(bx, by, bx + tw + 12 * s, by + 18 * s);
        p.setColor(FLOAT_BG);
        c.drawRoundRect(bg, 4 * s, 4 * s, p);
        p.setColor(0xF2FFFFFF);
        c.drawText(src, bx + 6 * s, vBase(p, bg.centerY()), p);
    }

    // ---------------------------------------------------------------- ④ 底部条

    private void bottomBar(Canvas c, float s) {
        glass(c, rcBottom, 0f, GLASS);
        p.setStyle(Paint.Style.FILL);
        p.setColor(LINE);
        c.drawRect(0, rcBottom.top, rcBottom.right, rcBottom.top + Math.max(1f, s), p);

        float cy = 372 * s;

        // ---- 路名 x=28，17px 加粗；最宽到 x=300（272px），超长截断 ----
        p.setTypeface(tfMed);
        p.setTextSize(17 * s);
        boolean hasRoad = roadName.length() > 0;
        p.setColor(hasRoad ? TEXT_MAIN : TEXT_FAINT);
        String road = hasRoad ? roadName : "未接入导航";
        c.drawText(ellipsize(road, p, 272 * s), 28 * s, vBase(p, cy), p);

        // ---- 下一转距离 x=300，17px 加粗 MINT（无值 → -- 且降级） ----
        p.setTypeface(tfMed);
        p.setTextSize(17 * s);
        boolean hasTurn = turnDist.length() > 0;
        p.setColor(hasTurn ? MINT : TEXT_FAINT);
        c.drawText(hasTurn ? turnDist : "--", 300 * s, vBase(p, cy), p);

        // ---- 下一转动作 x=346，13px T2（**纯文字，不要箭头图形**） ----
        p.setTypeface(tfReg);
        p.setTextSize(13 * s);
        String act = turnAction;
        if (act.length() == 0) {
            act = turnWord(DataHub.naviDir);
        }
        boolean hasAct = act != null && act.length() > 0;
        p.setColor(hasAct ? TEXT_DIM : TEXT_FAINT);
        c.drawText(ellipsize(hasAct ? act : "--", p, 200 * s), 346 * s, vBase(p, cy), p);

        // ---- 剩余 x=600，13px T2 ----
        p.setColor(remainText.length() > 0 ? TEXT_DIM : TEXT_FAINT);
        String rem = remainText.length() > 0 ? remainText : "剩余 --";
        c.drawText(ellipsize(rem, p, 230 * s), 600 * s, vBase(p, cy), p);

        // ---- 红绿灯：图标 x=850（11×20 竖排），文字 x=869 ----
        boolean hasLights = lights >= 0;
        trafficLight(c, 850 * s, cy, 11 * s, 20 * s, hasLights);
        p.setTypeface(tfReg);
        p.setTextSize(13 * s);
        p.setColor(hasLights ? TEXT_DIM : TEXT_FAINT);
        String lg = hasLights ? ("前方 " + lights + " 个红绿灯") : "--";
        c.drawText(ellipsize(lg, p, 140 * s), 869 * s, vBase(p, cy), p);

        p.setStyle(Paint.Style.FILL);
    }

    /** 11×20 竖排红绿灯；没接上数据时整体降暗 */
    private void trafficLight(Canvas c, float left, float cy, float w, float h, boolean lit) {
        float top = cy - h / 2f;
        RectF body = new RectF(left, top, left + w, top + h);
        p.setStyle(Paint.Style.FILL);
        p.setColor(lit ? 0x66000000 : 0x33000000);
        c.drawRoundRect(body, w / 3f, w / 3f, p);
        p.setStyle(Paint.Style.STROKE);
        p.setStrokeWidth(Math.max(1f, w / 11f));
        p.setColor(lit ? 0x8CFFFFFF : 0x40FFFFFF);
        c.drawRoundRect(body, w / 3f, w / 3f, p);
        p.setStyle(Paint.Style.FILL);

        int[] cols = {0xFFFF5A5A, 0xFFFFC24A, 0xFF54E07A};
        float r = w * 0.28f;
        for (int i = 0; i < 3; i++) {
            p.setColor(lit ? cols[i] : 0x40FFFFFF);
            float ccy = top + h * (0.25f + 0.25f * i);
            c.drawCircle(left + w / 2f, ccy, r, p);
        }
    }

    /** naviIcon 真值表里与方向有关的几档（纯文字，不画图形） */
    private static String turnWord(int dir) {
        switch (dir) {
            case 0:
                return "左转";
            case 1:
                return "右转";
            case 3:
                return "直行";
            case 4:
                return "掉头";
            default:
                return "";
        }
    }

    // ---------------------------------------------------------------- 小工具

    private static String clip(String text, Paint p, float maxW) {
        if (text == null) {
            return "";
        }
        if (p.measureText(text) <= maxW) {
            return text;
        }
        return ellipsize(text, p, maxW);
    }
}
