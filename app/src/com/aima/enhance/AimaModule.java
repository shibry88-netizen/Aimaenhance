package com.aima.enhance;

import android.app.Presentation;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.os.Bundle;
import android.util.Log;
import android.view.Surface;
import android.view.View;
import android.view.ViewGroup;

import java.lang.reflect.Constructor;
import java.io.File;
import java.io.FileWriter;
import java.lang.reflect.Method;
import java.util.List;

import io.github.libxposed.api.XposedInterface;
import io.github.libxposed.api.XposedModule;
import io.github.libxposed.api.XposedModuleInterface;

/**
 * AimaEnhance —— 爱玛 S360 投屏 HUD（LSPosed 模块 / libxposed API 102）
 * 目标进程：com.adb.useroperation
 *
 * v0.3：HUD 改为全屏不透明（完全盖住 EasyConn 原本的导航界面），右上角显示手机电量。
 * v0.4.3：**探针版** —— 抓仪表按键码（MultifunctionKey / WRC / EPTypes）与投屏会话入口。
 */
public class AimaModule extends XposedModule {

    public static final String TAG = "AimaEnhance";
    public static final String TARGET = "com.adb.useroperation";
    private static final String OVERLAY_TAG = "aima_enhance_overlay";

    private static final boolean OBSERVE = true;
    private static final boolean OVERLAY = true;

    private static AimaModule sInstance;
    /** App 自己的 ClassLoader —— 模块的 ClassLoader 看不到 App 的 dex */
    private static ClassLoader sAppCl;
    private static boolean pKey, pEp, pWrc, pVm, pInstalled;
    private static boolean pBtn, pKeyUtil, pAct, pWrc2;
    private static boolean pDumped;
    private static boolean pData;
    private static boolean pAuto;
    /** 控制广播是否已注册（v0.7.2：以前只试一次，currentApp() 为 null 就永远没注册上） */
    private static boolean pCtlReg;
    private static long lastCastTry = 0L;
    private static File sSink2;
    private static boolean pNotif, pNaviData;
    private static boolean pBle, pStorage, pCrypto, pReconDone, pKeys;
    private static View sDecorView;
    /** 自动投屏「入口学习」：最近一次被调用的 EcVirModeManager 方法 + 时间 */
    private static volatile String sLastEcMethod = "";
    private static volatile long sLastEcMethodAt = 0L;
    /**
     * 自动投屏触发窗口：只在「进程刚起 / 刚连上车 / 刚手动开启」之后的一段时间内自动起投。
     * 否则用户只是想查骑行记录，也会被莫名其妙顶到投屏页。
     */
    private static volatile long sAutoCastWindowUntil = 0L;

    @Override
    public void onModuleLoaded(XposedModuleInterface.ModuleLoadedParam param) {
        sInstance = this;
        info("模块已加载 process=" + param.getProcessName()
                + " systemServer=" + param.isSystemServer()
                + " apiVersion=" + getApiVersion()
                + " framework=" + getFrameworkName() + " " + getFrameworkVersion());
        sProcName = param.getProcessName();
        probe("模块加载进程 = " + param.getProcessName()
                + " | 数据中枢版本 = v" + DataHub.VERSION
                + " | v0.7.4 抓包开关");
    }

    @Override
    public void onPackageLoaded(XposedModuleInterface.PackageLoadedParam param) {
        info("onPackageLoaded " + param.getPackageName());
    }

    @Override
    public void onPackageReady(XposedModuleInterface.PackageReadyParam param) {
        info("onPackageReady " + param.getPackageName());
        if (!TARGET.equals(param.getPackageName())) {
            return;
        }
        try {
            sAppCl = param.getClassLoader();
            info("appClassLoader = " + sAppCl);
            hookVirtualDisplay();
            hookMediaCodec();
            hookPresentation();
            hookProbe();
            info("=== 钩子安装完成 ===");
        } catch (Throwable t) {
            error("安装钩子失败", t);
        }
    }

    private void hookVirtualDisplay() {
        hookByName(android.hardware.display.DisplayManager.class, "createVirtualDisplay", "DisplayManager");
        try {
            Class<?> dmGlobal = Class.forName("android.hardware.display.DisplayManagerGlobal");
            hookByName(dmGlobal, "createVirtualDisplay", "DisplayManagerGlobal");
        } catch (Throwable t) {
            info("DisplayManagerGlobal 取不到: " + t);
        }
    }

    private void hookMediaCodec() {
        Class<?> c = android.media.MediaCodec.class;
        hookByName(c, "createInputSurface", "MediaCodec");
        hookByName(c, "createByCodecName", "MediaCodec");
        hookByName(c, "createEncoderByType", "MediaCodec");
        hookByName(c, "configure", "MediaCodec");
    }

    private void hookPresentation() {
        Class<?> c = Presentation.class;
        hookByName(c, "onCreate", "Presentation");
        hookByName(c, "onStart", "Presentation");
        hookByName(c, "onAttachedToWindow", "Presentation");
        hookByName(c, "show", "Presentation");
        hookByName(c, "setContentView", "Presentation");
        // 自动投屏要能分辨「用户主动退出了投屏」，否则会在用户退出后反复拉起。
        // 注意：dismiss() 是父类 Dialog 声明的方法，挂在 Presentation 上是挂不到的。
        hookByName(c, "onStop", "Presentation.onStop");
        hookByName(android.app.Dialog.class, "dismiss", "Presentation.dismiss");
        for (Constructor<?> ctor : c.getDeclaredConstructors()) {
            try {
                ctor.setAccessible(true);
                hook(ctor).setId(TAG + ":Presentation.<init>")
                        .intercept(new TraceHooker("Presentation.<init>"));
                info("已挂钩 Presentation 构造器 " + ctor);
            } catch (Throwable t) {
                error("hook 构造器失败 " + ctor, t);
            }
        }
    }

    private void hookByName(Class<?> clazz, String name, String label) {
        if (clazz == null) {
            return;
        }
        int count = 0;
        for (Method m : clazz.getDeclaredMethods()) {
            if (!name.equals(m.getName())) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":" + label + "." + name)
                        .intercept(new TraceHooker(label + "." + name));
                count++;
            } catch (Throwable t) {
                error("hook 失败 " + m, t);
            }
        }
        info("已挂钩 " + clazz.getName() + "." + name + " 共 " + count + " 个重载");
    }

    private final class TraceHooker implements XposedInterface.Hooker {

        private final String label;

        TraceHooker(String label) {
            this.label = label;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            String head = null;
            if (OBSERVE) {
                try {
                    head = describeCall(chain, label);
                } catch (Throwable ignored) {
                }
            }
            Object result;
            try {
                result = chain.proceed();
            } catch (Throwable t) {
                if (head != null) {
                    info(head + "  !! 抛出 " + t);
                }
                throw t;
            }
            if (head != null) {
                try {
                    info(head + "  ->  " + describe(result));
                } catch (Throwable ignored) {
                }
            }
            Object self = null;
            try {
                self = chain.getThisObject();
            } catch (Throwable ignored) {
            }
            // 自动投屏「入口学习」：记住用户在手机上点「互联」时到底走了哪个方法，
            // 下次自动投屏就能精确复用（不再盲调全部候选）。
            if (label != null && label.startsWith("EcVirModeManager.")) {
                sLastEcMethod = label.substring("EcVirModeManager.".length());
                sLastEcMethodAt = System.currentTimeMillis();
            }
            if (OVERLAY && self instanceof Presentation) {
                if (!pInstalled) {
                    ClassLoader cl = self.getClass().getClassLoader();
                    if (cl != null) {
                        sAppCl = cl;
                    }
                    hookProbe();
                }
                if (label != null && label.startsWith("Presentation.dismiss")) {
                    noteCastEnded();
                } else if (label != null && label.startsWith("Presentation.onStop")) {
                    // 切后台也会走 onStop，不代表用户退出投屏 —— 不当作结束，也不重复挂 View
                } else {
                    maybeAttachOverlay((Presentation) self);
                }
            }
            return result;
        }
    }

    private void maybeAttachOverlay(final Presentation p) {
        try {
            // 看到 Presentation 就说明投屏会话真的起来了 —— 自动投屏在这里收网
            noteCastAlive();
            final View decor = p.getWindow().getDecorView();
            if (decor == null) {
                return;
            }
            decor.post(new Runnable() {
                @Override
                public void run() {
                    try {
                        attachOverlay(decor);
                    } catch (Throwable t) {
                        error("挂载 HUD 失败", t);
                    }
                }
            });
        } catch (Throwable t) {
            error("取 decorView 失败", t);
        }
    }

    private void attachOverlay(View decor) {
        try {
            ensureSink(decor.getContext());
        } catch (Throwable ignored) {
        }
        // v0.7.2：这里有真正的 Context —— 广播接收器如果之前在 hookProbe 阶段没注册上
        //（那时 currentApp() 还是 null），必须在这儿补挂，否则「切模式 / 立即投屏」永远收不到。
        try {
            registerControlReceiverOnce(decor.getContext());
        } catch (Throwable ignored) {
        }
        if (!pDumped) {
            pDumped = true;
            try {
                dumpClassInventory();
            } catch (Throwable t) {
                probe("dump 异常: " + t);
            }
            try {
                dumpEnums();
            } catch (Throwable t) {
                probe("dump 枚举异常: " + t);
            }
            try {
                dumpStorage();
                dumpCrypto();
                dumpKeys();
                hookBleTopology();
                if (!pReconDone) {
                    pReconDone = true;
                    reconVerdict();
                }
            } catch (Throwable t) {
                probe("侦察异常: " + t);
            }
        }
        if (!(decor instanceof ViewGroup)) {
            info("decorView 不是 ViewGroup：" + decor);
            return;
        }
        sDecorView = decor;
        ViewGroup root = (ViewGroup) decor;
        if (root.findViewWithTag(OVERLAY_TAG) != null) {
            info("HUD 已存在，跳过");
            return;
        }
        info("=== 挂载 HUD，当前层级 ===");
        dumpView(root, 0);

        HudView hud = new HudView(root.getContext());
        hud.setTag(OVERLAY_TAG);
        root.addView(hud, new ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        info("HUD 已挂载，decorView 子视图数=" + root.getChildCount());
    }

    /** 当前框进中部的那块地图控件（延时补框时复用，不重新找） */
    private static volatile View sMapView;
    private static volatile int sMapFrameCount;
    private static volatile long sLastFrameAt;

    /**
     * 把底层"镜像地图"控件**等比框进中部间隙**。
     *
     * 为什么不按地图原生边界挖洞：地图原生可视区通常比中部那块大得多，
     * 那样挖出来的洞会让地图铺满整屏，我们四周的半透明玻璃面板压在亮底地图上，
     * 车速这些字就看不清了。
     *
     * 做法：洞固定 = 中部间隙（和示例图一致的布局）；再把地图控件平移（必要时放大）
     * 到正好盖住这块 —— **只平移不缩小**，所以地图上的路名不会被压小。
     */
    private static void recordMapRect(final View mapView) {
        if (mapView == null) {
            return;
        }
        sMapView = mapView;
        try {
            mapView.postDelayed(new Runnable() {
                @Override
                public void run() {
                    frameMapNow(mapView);
                }
            }, 1500L);
        } catch (Throwable ignored) {
        }
    }

    /** 延时补框：控件重建 / 布局晚到都能追上（4s / 8s / 15s 各补一次） */
    private static void reframeMap() {
        View mv = sMapView;
        if (mv == null) {
            return;
        }
        frameMapNow(mv);
    }

    /** 真正的框选动作；幂等 —— 每次先把上一次的平移清掉再算，避免多次叠加漂移 */
    private static void frameMapNow(View mapView) {
        try {
            if (mapView == null || mapView.getParent() == null) {
                return;
            }
            View decor = sDecorView;
            if (decor == null) {
                probe("地图框选：没有 decorView");
                return;
            }
            int dw = decor.getWidth();
            int dh = decor.getHeight();
            if (dw <= 0 || dh <= 0) {
                probe("地图框选：容器尺寸为 0");
                return;
            }
            float[] f = HudView.middleRectFractions();
            int L = Math.round(f[0] * dw);
            int T = Math.round(f[1] * dh);
            int R = Math.round(f[2] * dw);
            int B = Math.round(f[3] * dh);
            int w = R - L;
            int h = B - T;
            // 洞固定在中部间隙（HUD 就按这个比例挖）
            DataHub.setMapRect(L, T, w, h, dw, dh);

            // 中间这些容器别裁剪子视图，否则平移/放大的地图会被裁掉
            android.view.ViewParent vp = mapView.getParent();
            int guard = 0;
            while (vp instanceof ViewGroup && guard++ < 8) {
                ((ViewGroup) vp).setClipChildren(false);
                ((ViewGroup) vp).setClipToPadding(false);
                vp = vp.getParent();
            }

            int[] de = new int[2];
            decor.getLocationOnScreen(de);
            int[] me = new int[2];
            mapView.getLocationOnScreen(me);
            // getLocationOnScreen 已经把上一次的 translation 算进去了，先减掉再算增量
            int curL = Math.round(me[0] - de[0] - mapView.getTranslationX());
            int curT = Math.round(me[1] - de[1] - mapView.getTranslationY());
            int cw = mapView.getWidth();
            int ch = mapView.getHeight();
            if (cw <= 0 || ch <= 0) {
                probe("地图框选：控件尺寸为 0");
                return;
            }
            // 只放大不缩小：地图比洞小时放大填满；比洞大时保持原生缩放，靠平移居中
            float k = Math.max(1f, Math.max((float) w / cw, (float) h / ch));
            mapView.setPivotX(cw / 2f);
            mapView.setPivotY(ch / 2f);
            mapView.setScaleX(k);
            mapView.setScaleY(k);
            mapView.setTranslationX(L + w / 2f - (curL + cw / 2f));
            mapView.setTranslationY(T + h / 2f - (curT + ch / 2f));
            sMapFrameCount++;
            sLastFrameAt = System.currentTimeMillis();
            probe("地图已框进中部 #" + sMapFrameCount
                    + " 控件=" + shortName(mapView.getClass().getName())
                    + " 目标=" + L + "," + T + " " + w + "x" + h
                    + " 原生=" + curL + "," + curT + " " + cw + "x" + ch
                    + " 缩放=" + k + " 容器=" + dw + "x" + dh);
        } catch (Throwable e) {
            probe("地图框选异常 " + e);
        }
    }

    private static View mapArg(XposedInterface.Chain chain, Object ret) {
        try {
            java.util.List<Object> a = chain.getArgs();
            for (int i = 0; i < a.size(); i++) {
                if (a.get(i) instanceof View) {
                    return (View) a.get(i);
                }
            }
            if (ret instanceof View) {
                return (View) ret;
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private void dumpView(View v, int depth) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < depth; i++) {
            sb.append("  ");
        }
        sb.append(v.getClass().getSimpleName());
        if (v.getId() != View.NO_ID) {
            sb.append(" id=0x").append(Integer.toHexString(v.getId()));
        }
        sb.append(' ').append(v.getWidth()).append('x').append(v.getHeight());
        sb.append(" vis=").append(v.getVisibility());
        info("VIEW " + sb);
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) {
                dumpView(g.getChildAt(i), depth + 1);
            }
        }
    }

    // ------------------------------------------------------------------ 探针

    private static File sSink;
    private static final java.util.ArrayList<String> sPending = new java.util.ArrayList<>();

    /** v0.4.3 探针：抓按键码 + 投屏会话入口 */
        private void hookProbe() {
        // 1) 多功能键：上 / 下 / 确定 / 返回 + 单击 / 双击 / 长按
        if (!pKey) {
            Class<?> mk = findAppClass("net.easyconn.carman.sdk_communication.MultifunctionKey");
            if (mk == null) {
                probe("MultifunctionKey 未找到（稍后重试）");
            } else {
                hookByName(mk, "setKeyType", "MultifunctionKey");
                hookByName(mk, "setAction", "MultifunctionKey");
                pKey = true;
                probe("已挂钩 MultifunctionKey");
            }
        }

        // 2) EPSDK 协议层（车辆按键入口）
        if (!pEp) {
            Class<?> ep = findAppClass("com.easyconn.epsdk.EPTypes");
            if (ep == null) {
                probe("EPTypes 未找到（稍后重试）");
            } else {
                int n = 0;
                for (Method m : ep.getDeclaredMethods()) {
                    try {
                        m.setAccessible(true);
                        hook(m).setId(TAG + ":EPTypes." + m.getName())
                                .intercept(new TraceHooker("EPTypes." + m.getName()));
                        n++;
                    } catch (Throwable ignored) {
                    }
                }
                pEp = true;
                probe("已挂钩 EPTypes 方法 " + n + " 个");
            }
        }

        // 3) BLE 侧 WRC（多功能键）回调
        if (!pWrc) {
            Class<?> bd = findAppClass("net.easyconn.carman.ble.BleDispatcher");
            if (bd == null) {
                probe("BleDispatcher 未找到（稍后重试）");
            } else {
                int n = 0;
                for (Class<?> inner : bd.getDeclaredClasses()) {
                    for (Method m : inner.getDeclaredMethods()) {
                        if (!"onWrcKeyEvent".equals(m.getName())) {
                            continue;
                        }
                        try {
                            m.setAccessible(true);
                            hook(m).setId(TAG + ":WRC.onWrcKeyEvent")
                                    .intercept(new TraceHooker("WRC.onWrcKeyEvent"));
                            n++;
                        } catch (Throwable ignored) {
                        }
                    }
                }
                pWrc = true;
                probe("已挂钩 WRC.onWrcKeyEvent " + n + " 个");
            }
        }

        // 4) 投屏会话（b 路线：自动起投屏）
        if (!pVm) {
            Class<?> vm = findAppClass("net.easyconn.carman.ec.EcVirModeManager");
            if (vm == null) {
                probe("EcVirModeManager 未找到（稍后重试）");
            } else {
                int n = 0;
                for (Method m : vm.getDeclaredMethods()) {
                    try {
                        m.setAccessible(true);
                        hook(m).setId(TAG + ":EcVirModeManager." + m.getName())
                                .intercept(new TraceHooker("EcVirModeManager." + m.getName()));
                        n++;
                    } catch (Throwable ignored) {
                    }
                }
                pVm = true;
                probe("已挂钩 EcVirModeManager 方法 " + n + " 个");
            }
        }

        // 5) 仪表按键：C2P 按钮事件 + MCU 回调（真正的入口）
        if (!pBtn) {
            boolean any = false;
            Class<?> c1 = findAppClass("net.easyconn.carman.sdk_communication.C2P.ECP_C2P_SEND_BTN_EVENT_TO_PHONE");
            if (c1 != null) {
                hookByName(c1, "process", "SEND_BTN_EVENT");
                any = true;
            }
            Class<?> c2 = findAppClass("net.easyconn.carman.ecmcu.EcMcuManager");
            if (c2 != null) {
                hookByName(c2, "onBtnCode", "EcMcuManager");
                any = true;
            }
            Class<?> c3 = findAppClass("net.easyconn.carman.ecmcu.IEPCallBackImpl");
            if (c3 != null) {
                hookByName(c3, "onBtnCode", "IEPCallBackImpl");
                any = true;
            }
            pBtn = any;
            probe("按键探针 btn=" + any);
        }

        // 6) KeyEvent 路径
        if (!pKeyUtil) {
            Class<?> ku = findAppClass("net.easyconn.carman.utils.KeyCodeEventUtil");
            if (ku != null) {
                hookByName(ku, "onKeyDown", "KeyCodeEventUtil");
                pKeyUtil = true;
                probe("已挂钩 KeyCodeEventUtil.onKeyDown");
            }
        }
        if (!pAct) {
            Class<?> ba = findAppClass("net.easyconn.carman.common.base.BaseProjectableActivity");
            if (ba != null) {
                hookByName(ba, "onKeyDown", "BaseProjectableActivity");
                hookByName(ba, "onKeyUp", "BaseProjectableActivity");
                pAct = true;
                probe("已挂钩 BaseProjectableActivity.onKeyDown/onKeyUp");
            }
        }

        // 7) WRC 补扫
        if (!pWrc2) {
            int n = 0;
            Class<?> sc = findAppClass("net.easyconn.carman.bluetooth.callback.SafeCallback");
            if (sc != null) {
                for (Class<?> inner : sc.getDeclaredClasses()) {
                    for (Method m : inner.getDeclaredMethods()) {
                        if (!"onWrcKeyEvent".equals(m.getName())) {
                            continue;
                        }
                        try {
                            m.setAccessible(true);
                            hook(m).setId(TAG + ":SafeCallback.onWrcKeyEvent")
                                    .intercept(new TraceHooker("SafeCallback.onWrcKeyEvent"));
                            n++;
                        } catch (Throwable t) {
                            probe("WRC 钩失败: " + t);
                        }
                    }
                }
            }
            pWrc2 = true;
            probe("SafeCallback.onWrcKeyEvent 挂钩 " + n + " 个");
        }

        // 8) 数据探针：车辆真实数据 + 双胞空间按键
        if (!pData) {
            String[][] byName = {
                    {"net.easyconn.carman.navi.virtual.VirtualNaviMotoView", "onUpdateSpeed"},
                    {"net.easyconn.carman.navi.virtual.VirtualNaviMotoView", "onUpdateNaviInfo"},
                    {"net.easyconn.carman.navi.virtual.VirtualNaviMotoView", "onUpdateSatellites"},
                    {"net.easyconn.carman.navi.virtual.VirtualNaviMotoView", "onUpdateTraffic"},
                    {"net.easyconn.carman.navi.layer.view.MirrorSpeedView", "updateSpeed"},
                    {"net.easyconn.carman.navi.layer.view.MirrorSpeedView", "updateSatellites"},
                    {"net.easyconn.carman.navi.virtual.SpeedView", "updateSpeed"},
                    {"net.easyconn.carman.navi.fragment.navi.SpeedView", "updateSpeed"},
                    {"net.easyconn.carman.common.view.BatteryView", "setPower"},
                    {"net.easyconn.carman.common.view.BatteryView", "setCharging"},
                    {"net.easyconn.carman.ble.model.PacketVANRealtimeRequest", "getInfo"},
                    {"net.easyconn.carman.ble.model.PacketVANNonRealtimeRequest", "getInfo"},
                    {"net.easyconn.carman.ec.twinspace.TwinSpaceManager", "dispatchKeyEvent"},
                    {"net.easyconn.carman.ec.twinspace.TwinSpaceManager", "launchApp"},
                    {"net.easyconn.carman.ecmcu.EcMcuManager", "onBtnCode"},
            };
            int n = 0;
            hookData("net.easyconn.carman.navi.virtual.VirtualNaviMotoView", "onUpdateSpeed", "speed");
            hookData("net.easyconn.carman.navi.layer.view.MirrorSpeedView", "updateSpeed", "speed");
            hookData("net.easyconn.carman.navi.virtual.SpeedView", "updateSpeed", "speed");
            hookData("net.easyconn.carman.navi.fragment.navi.SpeedView", "updateSpeed", "speed");
            hookData("net.easyconn.carman.common.view.BatteryView", "setPower", "power");
            hookData("net.easyconn.carman.common.view.BatteryView", "setCharging", "charging");
            for (String[] t : byName) {
                Class<?> c = findAppClass(t[0]);
                if (c == null) {
                    continue;
                }
                n += hookCount(c, t[1], shortName(t[0]));
            }
            // （v0.4.9 已撤掉：BleParser / TwinSpaceManager 等热路径上的「全部方法」钩子会造成 App 闪退）
            pData = true;
            probe("数据探针已挂 " + n + " 个");
        }

        // 9) 自动投屏
        if (!pAuto) {
            pAuto = true;
            Context ctx = currentApp();
            if (ctx != null) {
                registerControlReceiver(ctx);
            } else {
                probe("广播注册延后（进投屏时补）");
            }
            int n = hookAutoCastSignals();
            probe("自动投屏就绪：连接信号钩 " + n + " 个"
                    + " · 开关=" + (DataHub.autoCast ? "开" : "关")
                    + " · 已学入口=" + (DataHub.castMethod.length() == 0 ? "无" : DataHub.castMethod));
            // 进程刚起来时先别急：给 App 连车 / 收数据留几秒，到点再判
            openAutoCastWindow("进程就绪", 120000L);
            scheduleAutoCast("进程就绪", 6000L);
        }

        // 10) 实时消息：爱玛出行自己就是「通知使用权」持有者，直接钩它
        hookNotifications();
        // 12) 导航 / 仪表数据（只观察 + 尽力吸收）
        hookNaviData();
        // 13) 脱离 App 可行性侦察
        hookBleTopology();
        dumpCrypto();
        dumpStorage();
        // 14) 明文层（Packet*）+ 车控
        hookPackets();
        // 15) v0.7.4 明文 + 归因：加密层 / 真正在跑的协议栈 / 车控语义 / 收包
        hookV074();
        startAliveTicker();

        pInstalled = pKey && pEp && pWrc && pVm && pBtn && pKeyUtil && pAct && pWrc2 && pData;
        probe("探针状态 key=" + pKey + " ep=" + pEp + " wrc=" + pWrc + " vm=" + pVm
                + " btn=" + pBtn + " keyUtil=" + pKeyUtil + " act=" + pAct + " wrc2=" + pWrc2);
    }

    // ================================================================== v0.6 实时数据
    //
    // 三条数据通道：
    //   1) 通知  —— 爱玛出行自己持有「通知使用权」，钩它的 NotificationService 即可
    //   2) 音乐  —— MusicControlManager 的播放回调（歌名 / 歌手 / 进度）
    //   3) 导航  —— 投屏导航控制器与仪表视图的 onUpdate*，先观察再吸收
    //
    // 设计原则：所有钩子都在 main 进程内；只读不写；单方法最多打 6~10 条日志。

    /** 1) 实时消息 */
    private void hookNotifications() {
        if (pNotif) {
            return;
        }
        Class<?> ns = findAppClass("net.easyconn.carman.NotificationService");
        if (ns == null) {
            probe("NotificationService 未找到（实时消息不可用）");
            return;
        }
        pNotif = true;
        dumpMembers(ns);
        int n = 0;
        for (Method m : ns.getDeclaredMethods()) {
            String nm = m.getName();
            if (!("onNotificationPosted".equals(nm) || "onNotificationRemoved".equals(nm)
                    || "onListenerConnected".equals(nm))) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":NOTIF." + nm).intercept(new NotifHooker(nm));
                n++;
            } catch (Throwable t) {
                probe("通知钩失败 " + nm + " : " + t);
            }
        }
        probe("通知钩已挂 " + n + " 个（实时消息通道）");
    }

    private final class NotifHooker implements XposedInterface.Hooker {

        private final String name;

        NotifHooker(String name) {
            this.name = name;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object r = chain.proceed();
            try {
                if ("onListenerConnected".equals(name)) {
                    probe("通知监听已连接：实时消息通道就绪");
                    return r;
                }
                if (!"onNotificationPosted".equals(name)) {
                    return r;
                }
                List<Object> a = chain.getArgs();
                if (a.isEmpty()) {
                    return r;
                }
                handNotification(a.get(0));
            } catch (Throwable t) {
                probe("通知解析异常 " + t);
            }
            return r;
        }
    }

    private static int sNotifProbe = 0;

    private void handNotification(Object o) {
        if (!(o instanceof android.service.notification.StatusBarNotification)) {
            return;
        }
        android.service.notification.StatusBarNotification sbn =
                (android.service.notification.StatusBarNotification) o;
        String pkg = sbn.getPackageName();
        if (pkg == null || TARGET.equals(pkg) || notifBlocked(pkg)) {
            return;
        }
        android.app.Notification n = sbn.getNotification();
        if (n == null) {
            return;
        }
        if ((n.flags & android.app.Notification.FLAG_GROUP_SUMMARY) != 0) {
            return;
        }
        android.os.Bundle ex = n.extras;
        String title = extra(ex, android.app.Notification.EXTRA_TITLE);
        String text = extra(ex, android.app.Notification.EXTRA_TEXT);
        String big = extra(ex, android.app.Notification.EXTRA_BIG_TEXT);
        String sub = extra(ex, android.app.Notification.EXTRA_SUB_TEXT);
        String ticker = n.tickerText == null ? "" : n.tickerText.toString();
        if (text.isEmpty() && !big.isEmpty()) {
            text = big;
        }
        if (text.isEmpty()) {
            text = ticker;
        }
        if (text.isEmpty()) {
            text = sub;
        }
        String line = title.isEmpty() ? text : (text.isEmpty() ? title : title + "：" + text);
        if (line.trim().isEmpty()) {
            return;
        }
        String app = labelOf(pkg);
        DataHub.pushNotif(app, line, pkg);
        if (sNotifProbe < 30) {
            sNotifProbe++;
            probe("通知捕获 [" + app + "] " + line);
        }
    }

    private static String extra(android.os.Bundle b, String key) {
        if (b == null) {
            return "";
        }
        try {
            CharSequence cs = b.getCharSequence(key);
            return cs == null ? "" : cs.toString().replace('\n', ' ').trim();
        } catch (Throwable t) {
            return "";
        }
    }

    private static final java.util.HashMap<String, String> sLabels =
            new java.util.HashMap<String, String>();

    /** 刷屏/系统类通知直接丢掉（实测 Clash 每秒一条流量通知，会把面板刷死） */
    private static final String[] NOTIF_BLOCK = {
            "clash", "systemui", "com.android.", "com.miui.", "com.xiaomi.",
            "com.google.android.", "android", "net.easyconn", "com.adb.useroperation",
    };

    private static boolean notifBlocked(String pkg) {
        if (pkg == null) {
            return true;
        }
        String p = pkg.toLowerCase(java.util.Locale.US);
        for (String b : NOTIF_BLOCK) {
            if (p.contains(b)) {
                return true;
            }
        }
        return false;
    }

    private static String labelOf(String pkg) {
        synchronized (sLabels) {
            String v = sLabels.get(pkg);
            if (v != null) {
                return v;
            }
        }
        String label = pkg;
        try {
            Context c = currentApp();
            if (c != null) {
                android.content.pm.PackageManager pm = c.getPackageManager();
                label = String.valueOf(pm.getApplicationLabel(pm.getApplicationInfo(pkg, 0)));
            }
        } catch (Throwable ignored) {
        }
        synchronized (sLabels) {
            sLabels.put(pkg, label);
        }
        return label;
    }

    /** 3) 导航 / 仪表 */
    private void hookNaviData() {
        if (pNaviData) {
            return;
        }
        pNaviData = true;
        int n = 0;
        // 投屏地图控件（挖洞透出它）—— 必须最先挂：地图容器是从它里面拿到的，
        // 而且同一方法被 hook 第二次会被框架拒绝，不能被下面的整类观察钩抢先。
        n += hookMapView("net.carman.baidumap.presenter.MirrorNaviViewController", "showMirrorMap");
        String[] watch = {
                // 数据源头：两个 CallBack 单例，字段里就是最新快照
                "net.carman.baidumap.inter.BdMpaNaviInfoCallBack",
                "net.carman.baidumap.inter.BdMpaBikeInfoCallBack",
                "net.carman.baidumap.utils.BdNaviDataManager",
                "net.easyconn.carman.navi.driver.view.child.NavigationInfoView",
                // 投屏导航控制器：showMirrorMap 由 hookMapView 单独钩，这里绝不能再整类观察，
                // 否则同一方法被 hook 第二次会被框架静默拒绝（v0.6.8 地图框选失效的根因）
                "net.carman.baidumap.presenter.CarmanNaviViewPresenter",
                "net.carman.baidumap.view.mirror.MirrorNaviGuideView",
                "net.carman.baidumap.view.mirror.GuidePanelMoto",
                "net.carman.baidumap.view.mirror.GuidePanelMoto$1",
                "net.carman.baidumap.view.mirror.GuidePanelMoto$2",
                "net.carman.baidumap.view.mirror.GuidePanelMotoAdvance",
                "net.carman.baidumap.view.mirror.guide.GuidePanelHudNone",
                "net.carman.baidumap.view.mirror.guide.GuidePanelHudNone$1",
                "net.carman.baidumap.view.mirror.guide.GuidePanelHudNone$2",
                // 数据中枢与图标工具
                "net.easyconn.carman.baidumap.BMapDataController",
                "net.easyconn.carman.baidumap.BMapDataController$1",
                "net.easyconn.carman.baidumap.BMapHudIconChangeUtil",
                "net.easyconn.carman.baidumap.BMapIconChangeUtil",
                "net.easyconn.carman.baidumap.BMapDataController$NaviInfo",
                "net.easyconn.carman.navi.presenter.NavigationInfo",
                "net.easyconn.carman.navi.layer.view.MirrorNaviInfoPortView",
                // 仪表视图
                "net.easyconn.carman.navi.layer.VirtualNaviViewMotoPort",
                "net.easyconn.carman.navi.virtual.VirtualNaviMotoView",
        };
        for (String cn : watch) {
            n += hookBeanClass(cn, "navi", 6, null);
        }
        // MirrorNaviViewController 里除地图外的几个有用方法，单独补观察（不与上面的地图钩重叠）
        n += hookMethod("net.carman.baidumap.presenter.MirrorNaviViewController", "setRouteMargin", "navi", 3);
        n += hookMethod("net.carman.baidumap.presenter.MirrorNaviViewController", "removeMirrorMap", "navi", 3);
        n += hookMethod("net.carman.baidumap.presenter.MirrorNaviViewController", "removeNaviGuide", "navi", 3);
        // 单点精确钩：返回值就是数据本体
        n += hookMethod("net.carman.baidumap.utils.BdNaviDataManager", "getNavigationInfo", "navi", 6);
        n += hookMethod("net.carman.baidumap.utils.BdNaviDataManager", "getBikeNaviInfo", "navi", 6);
        n += hookMethod("net.carman.baidumap.inter.BdMpaNaviInfoCallBack", "getNavigationInfo", "navi", 6);
        n += hookMethod("net.easyconn.carman.bridge.BMapBridge", "getNavigationInfo", "navi", 6);
        n += hookMethod("net.easyconn.carman.bridge.BMapBridge", "getBikeNaviInfo", "navi", 6);
        n += hookMethod("net.carman.baidumap.bridge.BMapBridgeImpl", "getNavigationInfo", "navi", 6);
        n += hookMethod("net.carman.baidumap.bridge.BMapBridgeImpl", "getBikeNaviInfo", "navi", 6);
        n += hookMethod("net.carman.baidumap.inter.BdMpaBikeInfoCallBack", "getBikeNaviInfo", "navi", 6);
        // 爱玛自研 Flutter 高德导航插件：车辆电量
        n += hookMethod("com.aima.flutter_amap_navi.RideNaviHandler", "getBatteryValue", "batt", 6);
        probe("导航/仪表观察钩已挂 " + n + " 个");
    }

    /**
     * 挂一个"观察类"：非 getter/setter/绘制类的方法全部挂上。
     * 前 maxLog 次调用把参数结构 dump 到日志（用于反推数据模型），同时吸收已知字段。
     */
    private int hookBeanClass(String className, String kind, int maxLog, String requiredPrefix) {
        Class<?> c = findAppClass(className);
        if (c == null) {
            probe("观察类未找到 " + className);
            return 0;
        }
        dumpMembers(c);
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            String nm = m.getName();
            if (nm.length() <= 2
                    || nm.startsWith("get") || nm.startsWith("set") || nm.startsWith("is")
                    || "hashCode".equals(nm) || "equals".equals(nm) || "toString".equals(nm)
                    || nm.startsWith("onDraw") || nm.startsWith("dispatch")
                    || nm.startsWith("onMeasure") || nm.startsWith("onLayout")
                    || nm.startsWith("$") || nm.contains("lambda")
                    || nm.contains("access$") || nm.contains("Nest$")) {
                continue;
            }
            if (requiredPrefix != null && !nm.startsWith(requiredPrefix)) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":BEAN." + shortName(className) + "." + nm + "#" + n)
                        .intercept(new BeanHooker(kind, shortName(className) + "." + nm, maxLog));
                n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    private static long sLastSnap = 0L;

    /** 每 2.5 秒打一次导航快照，一次跑测就能确认每一路是否接上 */
    private static void maybeSnapshot() {
        long now = System.currentTimeMillis();
        if (now - sLastSnap < 2500L) {
            return;
        }
        sLastSnap = now;
        probe("快照 " + DataHub.snapshot());
        flushHot();
        // 兜底：还没注册上就再试一次（拿得到 currentApp 就能成）
        registerControlReceiverOnce(null);
    }

    /** 钩"把地图控件塞进来"的方法，拿到控件后量它的位置 */
    private int hookMapView(String className, String methodName) {
        Class<?> c = findAppClass(className);
        if (c == null) {
            probe("地图类未找到 " + className);
            return 0;
        }
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            if (!methodName.equals(m.getName())) {
                continue;
            }
            final int idx = n;
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":MAPVIEW." + methodName + "#" + idx)
                        .intercept(new XposedInterface.Hooker() {
                    @Override
                    public Object intercept(XposedInterface.Chain chain) throws Throwable {
                        Object r = chain.proceed();
                        try {
                            View mv = mapArg(chain, r);
                            if (mv != null) {
                                recordMapRect(mv);
                                // 地图可能延迟布局或被重建，多补几次
                                for (long d : new long[]{4000L, 8000L, 15000L}) {
                                    mv.postDelayed(new Runnable() {
                                        @Override
                                        public void run() {
                                            reframeMap();
                                        }
                                    }, d);
                                }
                            }
                        } catch (Throwable e) {
                            probe("地图拦截异常 " + e);
                        }
                        return r;
                    }
                });
                n++;
            } catch (Throwable e) {
                probe("地图钩子失败 " + methodName + "#" + idx + " -> " + e);
            }
        }
        probe("地图钩子 " + methodName + " 挂 " + n + " 个");
        return n;
    }

    /** 精确钩一个方法（按类名 + 方法名） */
    private int hookMethod(String className, String methodName, String kind, int maxLog) {
        Class<?> c = findAppClass(className);
        if (c == null) {
            return 0;
        }
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            if (!methodName.equals(m.getName())) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":M." + shortName(className) + "." + methodName + "#" + n)
                        .intercept(new BeanHooker(kind, shortName(className) + "." + methodName, maxLog));
                n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    private final class BeanHooker implements XposedInterface.Hooker {

        private final String kind;
        private final String label;
        private final int maxLog;

        BeanHooker(String kind, String label, int maxLog) {
            this.kind = kind;
            this.label = label;
            this.maxLog = maxLog;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object r = chain.proceed();
            try {
                if (logOnce(kind + "#" + label, maxLog)) {
                    probe("观察 " + label + "(" + describeArgs(chain) + ")");
                }
                if (logOnce(kind + "#" + label + "#ret", maxLog)) {
                    probe("观察 " + label + " -> " + bean(r, 2));
                }
                List<Object> args = chain.getArgs();
                String lname = label.toLowerCase(java.util.Locale.US);
                Object self = null;
                try {
                    self = chain.getThisObject();
                } catch (Throwable ignored) {
                }
                sAbsorbBudget = 800;
                if ("navi".equals(kind)) {
                    absorbNaviArgs(lname, args);
                    maybeSnapshot();
                }
                for (int i = 0; i < args.size(); i++) {
                    Object a = args.get(i);
                    absorbOne(kind, lname, a);
                }
                // 返回值里往往就是数据本体（getXxx / playingInfo / callback_*）
                absorbOne(kind, lname, r);
                // 关键：this 的字段就是最新数据快照
                //   MirrorNaviGuideView.bNaviInfo / .iGuidePanel
                //   BdMpaNaviInfoCallBack.naviInfo / BdMpaBikeInfoCallBack.bikeNaviInfo
                absorbOne(kind, lname, self);
                sForceWalk = true;
                try {
                    absorbOne(kind, lname, self);
                } finally {
                    sForceWalk = false;
                }
            } catch (Throwable ignored) {
            }
            return r;
        }
    }

    private static final java.util.HashMap<String, Integer> sLogCount =
            new java.util.HashMap<String, Integer>();

    /** 吸收预算：防止在超大对象图上递归过深 */
    private static int sAbsorbBudget;

    private static boolean logOnce(String key, int max) {
        synchronized (sLogCount) {
            Integer c = sLogCount.get(key);
            int v = c == null ? 0 : c;
            if (v >= max) {
                return false;
            }
            sLogCount.put(key, v + 1);
            return true;
        }
    }

    private static String describeArgs(XposedInterface.Chain chain) {
        StringBuilder sb = new StringBuilder();
        List<Object> args = chain.getArgs();
        for (int i = 0; i < args.size() && i < 8; i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(bean(args.get(i), 2));
        }
        return sb.length() > 1200 ? sb.substring(0, 1200) + "…" : sb.toString();
    }

    /** 把一个对象浅层展开成 名字=值 的可读串（最多两层、每层 24 个字段） */
    private static String bean(Object o, int depth) {
        if (o == null) {
            return "null";
        }
        if (o instanceof String) {
            String s = (String) o;
            return '"' + (s.length() > 60 ? s.substring(0, 60) + "…" : s) + '"';
        }
        if (o instanceof Number || o instanceof Boolean) {
            return String.valueOf(o);
        }
        Class<?> cc = o.getClass();
        if (cc.isArray()) {
            return cc.getSimpleName() + "[]";
        }
        if (depth <= 0) {
            return cc.getSimpleName();
        }
        StringBuilder sb = new StringBuilder(cc.getSimpleName()).append('{');
        Class<?> c = cc;
        int n = 0;
        while (c != null && !"java.lang.Object".equals(c.getName()) && n < 24) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                if (n++ >= 24) {
                    break;
                }
                try {
                    f.setAccessible(true);
                    sb.append(f.getName()).append('=').append(bean(f.get(o), depth - 1)).append(' ');
                } catch (Throwable ignored) {
                }
            }
            c = c.getSuperclass();
        }
        return sb.append('}').toString();
    }

    private static Float toF(Object o) {
        return o instanceof Number ? ((Number) o).floatValue() : null;
    }

    /**
     * 按方法名把参数摆到正确字段上。
     * 依据真机签名：onRemainInfoUpdate(米, 秒) / onSpeedUpdate(速度, 限速) /
     * onRemainLightsUpdate(红绿灯数, ?) / onRoadNameUpdate(路名) / onNotificationShow(文字)
     */
    private static void absorbNaviArgs(String n, List<Object> args) {
        if (args.isEmpty()) {
            return;
        }
        if (n.contains("speedupdate")) {
            Float a = toF(args.get(0));
            if (a != null && a >= 0 && a <= 400) {
                DataHub.setSpeed(a, "导航");
            }
            if (args.size() > 1) {
                Float b = toF(args.get(1));
                if (b != null && b > 0 && b <= 200) {
                    DataHub.setSpeedLimit((int) (float) b);
                }
            }
            return;
        }
        if (n.contains("remaininfoupdate")) {
            Float a = toF(args.get(0));
            Float b = args.size() > 1 ? toF(args.get(1)) : null;
            DataHub.setRemainRaw(a == null ? -1 : (int) (float) a, b == null ? -1 : (int) (float) b);
            return;
        }
        if (n.contains("remainlightsupdate")) {
            Float a = toF(args.get(0));
            if (a != null) {
                DataHub.setRemainLights((int) (float) a);
            }
            return;
        }
        if (n.contains("roadguidetextupdate")) {
            for (int i = 0; i < args.size(); i++) {
                Object o = args.get(i);
                if (o instanceof CharSequence && ((CharSequence) o).length() > 0) {
                    DataHub.setGuideText(o.toString());
                    break;
                }
            }
            return;
        }
        if (n.contains("roadnameupdate")) {
            for (int i = 0; i < args.size(); i++) {
                Object o = args.get(i);
                if (o instanceof CharSequence && ((CharSequence) o).length() > 0) {
                    DataHub.setRoad(o.toString());
                    break;
                }
            }
            return;
        }
        if (n.contains("notificationshow")) {
            Object o = args.get(0);
            if (o instanceof CharSequence && ((CharSequence) o).length() > 0) {
                DataHub.setNaviNotice(o.toString());
            }
            return;
        }
        if (n.contains("routeguideicon")) {
            Float a = toF(args.get(0));
            if (a != null && a >= 0 && a < 40) {
                DataHub.setNaviIcon((int) (float) a);
            }
            return;
        }
        if (n.contains("routedetailinfo") || n.contains("simplemapinfo")
                || n.contains("guideinfoupdate") || n.contains("highwaypanel")) {
            for (int i = 0; i < args.size(); i++) {
                absorbNavi(args.get(i), 0);
            }
        }
    }

    /** 统一入口：数字直取 + 字段递归 + getter 精确抽取 */
    private static void absorbOne(String kind, String lname, Object o) {
        if (o == null) {
            return;
        }
        try {
            if ("batt".equals(kind) && o instanceof Number) {
                DataHub.setBattery(((Number) o).floatValue(), "爱玛导航");
                return;
            }
            if (o instanceof Number) {
                double d = ((Number) o).doubleValue();
                if (lname.contains("remaindistance") || lname.contains("retaindistance")
                        || lname.contains("retainalldistance")) {
                    DataHub.setRemainKm((float) (d >= 1000 ? d / 1000.0 : d));
                } else if (lname.contains("remaintime") || lname.contains("retainalltime")) {
                    DataHub.setRemainMin((int) (d > 300 ? d / 60.0 : d));
                } else if (lname.contains("speed") && !lname.contains("limit")
                        && !lname.contains("camera")) {
                    DataHub.setSpeed((float) d, "导航");
                } else if (lname.contains("speedlimit")) {
                    DataHub.setSpeedLimit((int) d);
                } else if (lname.contains("distance") || lname.contains("curstepretain")) {
                    DataHub.setNextDist((float) d);
                } else if (lname.contains("naviicon") || lname.contains("crossicontype")) {
                    DataHub.setNaviIcon((int) d);
                }
                return;
            }
            if ("navi".equals(kind)) {
                absorbNavi(o, 0);
            } else if (false) {
            } else if ("batt".equals(kind)) {
                Float v = num(o, "getValue");
                if (v == null) {
                    v = num(o, "getBatteryValue");
                }
                if (v == null) {
                    v = num(o, "getBattery");
                }
                if (v != null) {
                    DataHub.setBattery(v, "爱玛导航");
                }
            }
        } catch (Throwable ignored) {
        }
    }

    /** self 是 View 时（MirrorNaviGuideView / GuidePanelHudNone 都是 View）也允许读第 0 层字段 */
    private static boolean sForceWalk = false;

    /** 从任意回调参数里"吸收"导航信息（只认名字明确的字段） */
    private static void absorbNavi(Object o, int depth) {
        if (o == null || depth > 2 || sAbsorbBudget-- < 0) {
            return;
        }
        if (o instanceof Number || o instanceof String || o instanceof Boolean) {
            return;
        }
        boolean allowView = sForceWalk && depth == 0;
        if (!allowView && (o instanceof android.view.View || o instanceof android.content.Context)) {
            return;
        }
        Class<?> cc = o.getClass();
        String cn = cc.getName().toLowerCase(java.util.Locale.US);
        if (cn.startsWith("java.") || cn.startsWith("android.") || cn.startsWith("kotlin.")
                || cn.startsWith("dalvik.")) {
            return;
        }
        boolean plausible = cn.contains("navi") || cn.contains("hud") || cn.contains("guide")
                || cn.contains("speed") || cn.contains("moto") || cn.contains("mirror")
                || cn.contains("bmap") || cn.contains("bdmap") || cn.contains("drive")
                || cn.contains("baidu") || cn.contains("bike");
        if (depth <= 2 && isNaviBean(cn)) {
            absorbGetters(o);
        }
        Class<?> c = cc;
        int guard = 0;
        while (c != null && !"java.lang.Object".equals(c.getName()) && guard++ < 4) {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                Object v;
                try {
                    f.setAccessible(true);
                    v = f.get(o);
                } catch (Throwable t) {
                    continue;
                }
                if (v == null) {
                    continue;
                }
                String fn = f.getName().toLowerCase(java.util.Locale.US);
                if (v instanceof Number) {
                    double d = ((Number) v).doubleValue();
                    if (plausible && (fn.contains("naviicon") || fn.equals("icon") || fn.equals("micon"))) {
                        if (d >= 0 && d < 40) {
                            DataHub.setNaviIcon((int) d);
                        }
                    } else if (plausible && fn.contains("destinationremainingdistance")) {
                        if (d >= 0 && d < 2000000) {
                            DataHub.setRemainKm((float) (d / 1000.0));
                        }
                    } else if (plausible && (fn.contains("roadremainingdistance")
                            || fn.contains("remaineddistance") || fn.contains("remaindistance")
                            || fn.contains("nextdistance") || fn.contains("crossdistance")
                            || fn.contains("remaindist"))) {
                        if (d >= 0 && d < 200000) {
                            DataHub.setNextDist((float) d);
                        }
                    } else if (plausible && (fn.contains("remainingtime") || fn.contains("remainedtime")
                            || fn.contains("remainsecond") || fn.contains("remaintime")
                            || fn.contains("retainalltime"))) {
                        if (d >= 0 && d < 200000) {
                            DataHub.setRemainMin((int) (d / 60.0));
                        }
                    } else if (plausible && fn.contains("arrivetime")) {
                        if (d > 1000000000000L) {
                            DataHub.setArriveAt((long) d);
                        }
                    } else if (plausible && fn.contains("speed") && !fn.contains("limit")
                            && !fn.contains("camera")) {
                        if (d >= 0 && d <= 400) {
                            DataHub.setSpeed((float) d, "导航");
                        }
                    }
                } else if (v instanceof String) {
                    String sv = (String) v;
                    if (plausible && sv.length() > 0 && sv.length() < 30
                            && (fn.contains("roadname") || fn.contains("currentroad")
                            || fn.contains("nextroad"))) {
                        DataHub.setRoad(sv);
                    }
                } else if (v instanceof CharSequence) {
                    String sv = v.toString();
                    if (plausible && sv.length() > 0 && sv.length() < 30 && fn.contains("road")) {
                        DataHub.setRoad(sv);
                    }
                } else if (!(v instanceof android.view.View)) {
                    absorbNavi(v, depth + 1);
                }
            }
            c = c.getSuperclass();
        }
    }

    /** 是不是"导航数据 bean"（按类名后缀精确匹配，避免对无关对象做反射取值） */
    private static boolean isNaviBean(String cn) {
        return cn.endsWith("navigationinfo") || cn.endsWith("bnaviguideinfo")
                || cn.endsWith("bikenaviinfo") || cn.endsWith("guidepanelmoto")
                || cn.endsWith("naviinfo") || cn.endsWith("hudinfo")
                || cn.endsWith("guidanceinfo") || cn.endsWith("guideinfo");
    }

    /** 精确抽取：按已知 getter 名取值（字段名映射来自 v0.6.0/v0.6.1 的字典 dump） */
    private static void absorbGetters(Object o) {
        Float v;
        String t;

        String cname = o.getClass().getName();
        if ((t = str(o, "getTurnIconName")) != null) {
            DataHub.setTurnName(t);
        }
        if (cname.contains("NaviGuideInfo") || cname.contains("GuideInfo")) {
            // 引导段：roadName 是"即将进入的路"
            if ((t = str(o, "getRoadName")) != null) {
                DataHub.setNextRoad(t);
            }
        } else {
            if ((t = str(o, "getCurrentRoadName")) != null) {
                DataHub.setRoad(t);
            } else if ((t = str(o, "getCurrentRoad")) != null) {
                DataHub.setRoad(t);
            } else if ((t = str(o, "getNextRoadName")) != null) {
                DataHub.setNextRoad(t);
            }
        }
        if ((t = str(o, "getNaviDestination")) != null) {
            DataHub.setNaviDest(t);
        }
        // 导航图标吗（整型）
        v = num(o, "getNaviIcon");
        if (v != null && v >= 0 && v < 40) {
            DataHub.setNaviIcon((int) (float) v);
        }
        v = num(o, "getCrossIconType");
        if (v != null && v >= 0 && v < 40) {
            DataHub.setNaviIcon((int) (float) v);
        }
        // 下一转距离（米）
        v = num(o, "getCurStepRetainDistance");
        if (v == null) {
            v = num(o, "getDistance");
        }
        if (v != null && v >= 0 && v < 200000) {
            DataHub.setNextDist(v);
        }
        // 引导文字（BikeNaviInfo.guideOne/guideTwo："左转进入淮河路"）
        if ((t = str(o, "getGuideOne")) != null) {
            DataHub.setGuideText(t);
        } else if ((t = str(o, "getGuideTwo")) != null) {
            DataHub.setGuideText(t);
        }
        // 导航自带的格式化字符串
        if ((t = str(o, "getRemainDistanceStr")) != null) {
            DataHub.setRemainDistStr(t);
        }
        if ((t = str(o, "getRemainTimeStr")) != null) {
            DataHub.setRemainTimeStr(t);
        }
        // 全程剩余（米 / 秒）
        // 单位固定：距离=米、时间=秒（真机实测 5090 / 577）
        v = num(o, "getRemainDistance");
        if (v == null) {
            v = num(o, "getRetainAllDistance");
        }
        Float vt = num(o, "getRemainTime");
        if (vt == null) {
            vt = num(o, "getRetainAllTime");
        }
        if (v != null || vt != null) {
            DataHub.setRemainRaw(v == null ? -1 : (int) (float) v,
                    vt == null ? -1 : (int) (float) vt);
        }
        // 车速 / 限速
        v = num(o, "getSpeed");
        if (v != null && v >= 0 && v <= 400) {
            DataHub.setSpeed(v, "导航");
        }
        v = num(o, "getSpeedLimit");
        if (v != null && v > 0 && v <= 200) {
            DataHub.setSpeedLimit((int) (float) v);
        }
        // 下一转距离（BNaviGuideInfo.distance，单位米）
        if (cname.contains("NaviGuideInfo")) {
            v = num(o, "getDistance");
            if (v != null && v >= 0) {
                DataHub.setNextDist(v);
            }
        }
        // GuidePanelMoto：remainDistance / remainTime 是 public 字段
        Float fd = numField(o, "remainDistance");
        Float ft = numField(o, "remainTime");
        if (fd != null || ft != null) {
            DataHub.setRemainRaw(fd == null ? -1 : (int) (float) fd,
                    ft == null ? -1 : (int) (float) ft);
        }
        // 面板里的车辆电量
        Object bat = obj(o, "vBatteryView");
        if (bat != null) {
            DataHub.noteVehicleBatteryView();
        }
        // 转向箭头：导航 SDK 直接给的是 Bitmap，存下来我们就能看图反推方向
        Object ti = obj(o, "turnIcon");
        if (ti == null) {
            ti = objGetter(o, "getTurnIcon");
        }
        if (ti instanceof android.graphics.Bitmap) {
            saveTurnIcon((android.graphics.Bitmap) ti);
        }
        // 路口放大图信息（含 turnIcon / roadName / remainDistance）
        Object em = objGetter(o, "getEnlargeMapInfo");
        if (em != null) {
            Object emi = obj(em, "turnIcon");
            if (emi instanceof android.graphics.Bitmap) {
                saveTurnIcon((android.graphics.Bitmap) emi);
            }
        }
    }

    private static boolean sTurnIconSaved = false;

    /** 把导航自带的转向箭头 Bitmap 存成 PNG（一次即可） */
    private static void saveTurnIcon(android.graphics.Bitmap bm) {
        if (sTurnIconSaved || bm == null || sSink == null) {
            return;
        }
        sTurnIconSaved = true;
        try {
            File out = new File(sSink.getParentFile(), "AimaEnhance_turnicon.png");
            java.io.FileOutputStream fo = new java.io.FileOutputStream(out);
            bm.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, fo);
            fo.close();
            probe("转向图标已存盘 " + out + " " + bm.getWidth() + "x" + bm.getHeight()
                    + " 像素(取样点)=" + bm.getPixel(bm.getWidth() / 2, bm.getHeight() / 2));
        } catch (Throwable t) {
            probe("转向图标存盘失败 " + t);
        }
    }

    private static Object objGetter(Object o, String getter) {
        if (o == null) {
            return null;
        }
        try {
            Method m = o.getClass().getMethod(getter);
            m.setAccessible(true);
            return m.invoke(o);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object obj(Object o, String field) {
        if (o == null) {
            return null;
        }
        Class<?> c = o.getClass();
        int guard = 0;
        while (c != null && !"java.lang.Object".equals(c.getName()) && guard++ < 5) {
            try {
                java.lang.reflect.Field f = c.getDeclaredField(field);
                f.setAccessible(true);
                return f.get(o);
            } catch (Throwable ignored) {
            }
            c = c.getSuperclass();
        }
        return null;
    }

    private static Float numField(Object o, String field) {
        Object v = obj(o, field);
        return v instanceof Number ? ((Number) v).floatValue() : null;
    }

    private static Float num(Object o, String getter) {
        if (o == null) {
            return null;
        }
        try {
            Method m = o.getClass().getMethod(getter);
            m.setAccessible(true);
            Object r = m.invoke(o);
            return r instanceof Number ? ((Number) r).floatValue() : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String str(Object o, String getter) {
        if (o == null) {
            return null;
        }
        try {
            Method m = o.getClass().getMethod(getter);
            m.setAccessible(true);
            Object r = m.invoke(o);
            if (r instanceof String) {
                String s = (String) r;
                return s.isEmpty() ? null : s;
            }
            return null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    // ------------------------------------------------------------------ 字典 dump（供下一版精确接线）

    private void dumpEnums() {
        inv("# ===== 枚举/字典 dump（数据中枢 v" + DataHub.VERSION + "）=====");
        dumpEnum("net.easyconn.carman.sdk_communication.P2C.ECP_P2C_PHONE_HUDINFO$NAVI_ICON");
        dumpEnum("net.easyconn.carman.sdk_communication.P2C.ECP_P2C_PHONE_HUDINFO$NAVI_CAMERA");
        dumpMembers(findAppClass("net.easyconn.carman.sdk_communication.P2C.ECP_P2C_PHONE_HUDINFO$HUDINFO"));
        dumpMembers(findAppClass("net.easyconn.carman.sdk_communication.P2C.ECP_P2C_PHONE_NOTIFICATION_MESSAGE$NotifyInfo"));
        dumpEnum("com.easyconn.epsdk.EPTypes$EPBtnCode");
        dumpEnum("com.easyconn.epsdk.EPTypes$EPBtnEventType");
        dumpMembers(findAppClass("net.easyconn.carman.common.control.PhoneControlCarManager"));
        dumpMembers(findAppClass("net.easyconn.carman.common.control.CarDevice"));
        dumpMembers(findAppClass("net.easyconn.carman.common.control.CarDeviceControlCallback"));
        dumpMembers(findAppClass("net.easyconn.carman.sdk_communication.P2C.ECP_P2C_PHONE_CONTROL_CAR"));
        dumpMembers(findAppClass("net.easyconn.carman.sdk_communication.P2C.ECP_P2C_CAR_CMD"));
        dumpMembers(findAppClass("net.easyconn.carman.NotificationService"));
        dumpMembers(findAppClass("net.easyconn.carman.mirror.InstrumentPresentation"));
        dumpMembers(findAppClass("net.easyconn.carman.view.InstrumentRootView"));
        dumpMembers(findAppClass("net.easyconn.carman.ble.model.PacketVANRealtimeRequest"));
        dumpMembers(findAppClass("net.easyconn.carman.navi.model.MotoUpdateInfo"));
        live("数据中枢 v" + DataHub.VERSION + " 启动");
    }

    private static void dumpEnum(String name) {
        Class<?> c = findAppClass(name);
        if (c == null) {
            inv("# ENUM " + name + " (未找到)");
            return;
        }
        inv("# ENUM " + name);
        try {
            Object[] cs = c.getEnumConstants();
            if (cs == null) {
                inv("#   (不是枚举)");
                return;
            }
            for (Object e : cs) {
                inv("#   " + ((Enum<?>) e).ordinal() + " = " + ((Enum<?>) e).name());
            }
        } catch (Throwable t) {
            inv("#   枚举失败 " + t);
        }
    }

    private static void dumpMembers(Class<?> c) {
        if (c == null) {
            return;
        }
        StringBuilder sb = new StringBuilder("MEMBERS ").append(c.getName());
        try {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                sb.append(" | ").append(f.getType().getSimpleName()).append(' ').append(f.getName());
            }
            for (java.lang.reflect.Constructor<?> k : c.getDeclaredConstructors()) {
                sb.append(" | <init>/").append(k.getParameterCount());
            }
            for (Method m : c.getDeclaredMethods()) {
                sb.append(" | ").append(m.getName()).append('/').append(m.getParameterCount());
            }
        } catch (Throwable ignored) {
        }
        inv(sb.toString());
    }

    /** 往 HUD 日志里写一行（带版本号，方便确认跑的是哪版） */
    private static void live(String msg) {
        probe("[LIVE v" + DataHub.VERSION + "] " + msg);
        inv("# LIVE v" + DataHub.VERSION + " " + msg);
    }

    // ================================================================== v0.6.3 脱离 App 可行性侦察
    //
    // 目的：回答三个问题 —— 车端 BLE 能不能被第三方连？密钥在本地还是云端？指令有没有防重放？
    // 产出：AimaEnhance_recon.txt（长值一律打码，只留键名与长度）
    // 手段：只读不写；全部低频钩子；不做任何协议改动。

    private static File sSink3;
    private static final java.util.ArrayList<String> sPendingRecon = new java.util.ArrayList<String>();

    private static void recon(String msg) {
        synchronized (sPendingRecon) {
            if (sPendingRecon.size() < 20000) {
                sPendingRecon.add(msg);
            }
        }
        flushRecon();
    }

    private static void flushRecon() {
        synchronized (sPendingRecon) {
            if (sPendingRecon.isEmpty()) {
                return;
            }
            if (sSink3 == null) {
                if (sSink == null) {
                    return;
                }
                File parent = sSink.getParentFile();
                if (parent == null) {
                    return;
                }
                sSink3 = new File(parent, "AimaEnhance_recon.txt");
            }
            try {
                FileWriter w = new FileWriter(sSink3, true);
                for (String line : sPendingRecon) {
                    w.write(line + "\n");
                }
                w.close();
                sPendingRecon.clear();
            } catch (Throwable ignored) {
            }
        }
    }

    /** 长值打码：只留前 6 位 + 长度，避免账号 token / 密钥明文落进日志 */
    private static String maskVal(String v) {
        if (v == null) {
            return "null";
        }
        if (v.length() >= 8) {
            return v.substring(0, 6) + "…(len=" + v.length() + ")";
        }
        return v;
    }

    private static String maskXml(String xml) {
        try {
            java.util.regex.Pattern p = java.util.regex.Pattern.compile(">([^<]{8,})<");
            java.util.regex.Matcher m = p.matcher(xml);
            StringBuffer sb = new StringBuffer();
            while (m.find()) {
                m.appendReplacement(sb,
                        ">" + java.util.regex.Matcher.quoteReplacement(maskVal(m.group(1))) + "<");
            }
            m.appendTail(sb);
            return sb.toString();
        } catch (Throwable t) {
            return "(mask 失败)";
        }
    }

    private static String readFileHead(File f, int max) {
        try {
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int len = (int) Math.min((long) max, Math.max(0L, f.length()));
            byte[] b = new byte[len];
            int n = in.read(b);
            in.close();
            if (n <= 0) {
                return "";
            }
            return new String(b, 0, n, "UTF-8");
        } catch (Throwable t) {
            return "(读失败 " + t + ")";
        }
    }

    /** ① 本地存储：车端绑定信息 / 令牌 存在哪 */
    private void dumpStorage() {
        if (pStorage) {
            return;
        }
        pStorage = true;
        Context c = currentApp();
        if (c == null) {
            pStorage = false;
            probe("存储侦察：拿不到 context，稍后重试");
            return;
        }
        recon("# ===== 存储侦察（长值已打码）=====");
        File base = c.getDataDir();
        recon("[STORAGE] dataDir = " + base);
        File sp = new File(base, "shared_prefs");
        File[] fs = sp.listFiles();
        if (fs != null && fs.length > 0) {
            for (File f : fs) {
                recon("[STORAGE] === " + f.getName() + " (" + f.length() + "B) ===");
                recon("[STORAGE] " + maskXml(readFileHead(f, 20000)));
            }
        } else {
            recon("[STORAGE] shared_prefs 为空或不可读: " + sp);
        }
        File db = new File(base, "databases");
        File[] ds = db.listFiles();
        if (ds != null) {
            for (File f : ds) {
                recon("[STORAGE] db " + f.getName() + " " + f.length() + "B");
            }
        }
        File fl = c.getFilesDir();
        File[] ls = fl.listFiles();
        if (ls != null) {
            for (File f : ls) {
                recon("[STORAGE] file " + f.getName() + " " + f.length() + "B");
            }
        }
        probe("存储侦察完成 -> AimaEnhance_recon.txt");
    }

    /** ② 密钥材料 + 协议栈的成员表与常量值 */
    private void dumpCrypto() {
        if (pCrypto) {
            return;
        }
        pCrypto = true;
        recon("# ===== 密钥 / 鉴权 / 协议栈 =====");
        String[] classes = {
                "net.easyconn.carman.utils.RSAUtil",
                "net.easyconn.carman.utils.MD5Utils",
                "net.easyconn.carman.hud.protocol.utils.RSAUtils",
                "net.easyconn.carman.hud.protocol.utils.MD5Utils",
                "net.easyconn.carman.common.httpapi.api.DeviceTokenHttp",
                "net.easyconn.carman.common.httpapi.request.DeviceTokenRequest",
                "net.easyconn.carman.config.local.Authorization",
                "net.easyconn.carman.config.local.EcThirdKeyConfig",
                "net.easyconn.carman.ec.EcMotoAuthCallBack",
                "net.easyconn.carman.ec.EcAuthCallback",
                "net.easyconn.carman.hud.protocol.HudProtocolManager",
                "net.easyconn.carman.hud.protocol.HudProtocolManagerWrapper",
                "net.easyconn.carman.hud.protocol.DataManager",
                "net.easyconn.carman.hud.protocol.Command",
                "net.easyconn.carman.hud.protocol.Constant",
                "net.easyconn.carman.hud.protocol.ECCommand",
                "net.easyconn.carman.hud.protocol.CommandParser",
                "net.easyconn.carman.hud.protocol.CommandReceiveParser",
                "net.easyconn.carman.ble.controller.BleDataController",
                "net.easyconn.carman.ble.BleDispatcher",
                "net.easyconn.carman.ble.BleConnectHelper",
                "net.easyconn.carman.bluetooth.BluetoothConnectManager",
        };
        for (String cn : classes) {
            Class<?> c = findAppClass(cn);
            if (c == null) {
                recon("[CRYPTO] 未找到 " + cn);
                continue;
            }
            dumpMembersToRecon(c);
            dumpStaticValues(c);
        }
        probe("密钥侦察完成");
    }

    private static void dumpMembersToRecon(Class<?> c) {
        StringBuilder sb = new StringBuilder("[MEMBERS] ").append(c.getName());
        try {
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                sb.append(" | ").append(f.getType().getSimpleName()).append(' ').append(f.getName());
            }
            for (Method m : c.getDeclaredMethods()) {
                sb.append(" | ").append(m.getName()).append('/').append(m.getParameterCount());
            }
        } catch (Throwable ignored) {
        }
        recon(sb.toString());
    }

    private static void dumpStaticValues(Class<?> c) {
        for (java.lang.reflect.Field f : c.getDeclaredFields()) {
            if (!java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                continue;
            }
            Class<?> t = f.getType();
            if (t != String.class && !t.isPrimitive()) {
                continue;
            }
            try {
                f.setAccessible(true);
                Object v = f.get(null);
                String sv = String.valueOf(v);
                String fn = f.getName().toLowerCase(java.util.Locale.US);
                boolean secret = fn.contains("key") || fn.contains("secret") || fn.contains("token")
                        || fn.contains("pwd") || fn.contains("pass") || fn.contains("sign")
                        || fn.equals("iv") || fn.contains("uuid") || fn.contains("sn");
                recon("[STATIC] " + c.getSimpleName() + "." + f.getName() + " = "
                        + (secret ? maskVal(sv)
                        : (sv.length() > 80 ? sv.substring(0, 80) + "…" : sv)));
            } catch (Throwable ignored) {
            }
        }
    }

    /** ③ 车端 BLE 拓扑：服务 / 特征值 / 属性 */
    private void hookBleTopology() {
        if (pBle) {
            return;
        }
        Class<?> gatt = findAppClass("android.bluetooth.BluetoothGatt");
        if (gatt == null) {
            recon("[BLE] BluetoothGatt 取不到");
            return;
        }
        pBle = true;
        int n = 0;
        for (Method m : gatt.getDeclaredMethods()) {
            String nm = m.getName();
            if (!("discoverServices".equals(nm) || "getServices".equals(nm) || "getService".equals(nm)
                    || "connect".equals(nm) || "disconnect".equals(nm) || "close".equals(nm)
                    || "writeCharacteristic".equals(nm) || "writeDescriptor".equals(nm)
                    || "readCharacteristic".equals(nm) || "setCharacteristicNotification".equals(nm))) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":BLE." + nm).intercept(new BleHooker(nm));
                n++;
            } catch (Throwable ignored) {
            }
        }
        probe("蓝牙拓扑钩已挂 " + n + " 个");
        // 协议编解码路径（低频，只观察）
        int m2 = 0;
        for (String cn : new String[]{
                "net.easyconn.carman.hud.protocol.CommandParser",
                "net.easyconn.carman.hud.protocol.CommandReceiveParser",
                "net.easyconn.carman.hud.protocol.ECCommand",
        }) {
            m2 += hookBeanClass(cn, "recon", 12, null);
        }
        probe("协议编解码观察钩已挂 " + m2 + " 个");
    }

    private final class BleHooker implements XposedInterface.Hooker {

        private final String name;

        BleHooker(String name) {
            this.name = name;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object r = chain.proceed();
            try {
                Object self = chain.getThisObject();
                if ("discoverServices".equals(name) || "getServices".equals(name)) {
                    reconBle(self, name);
                } else if ("connect".equals(name)) {
                    if (self instanceof android.bluetooth.BluetoothGatt) {
                        sGatt = (android.bluetooth.BluetoothGatt) self;
                    }
                    recon("[BLE] connect() -> " + describe(r)
                            + " this=" + describe(self));
                    hot("SESSION 发起连接 -> " + r + " pid=" + android.os.Process.myPid());
                    flushFrames();
                } else if ("disconnect".equals(name) || "close".equals(name)) {
                    hot("SESSION " + name + "() 调用（链路断开）");
                    flushFrames();
                    recon("[BLE] " + name + "() <- " + describeArgs(chain));
                } else if ("getServices".equals(name)
                        && self instanceof android.bluetooth.BluetoothGatt) {
                    sGatt = (android.bluetooth.BluetoothGatt) self;
                } else if ("writeCharacteristic".equals(name)) {
                    Object c0 = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
                    byte[] v = null;
                    String chUuid = "?";
                    try {
                        if (c0 instanceof android.bluetooth.BluetoothGattCharacteristic) {
                            android.bluetooth.BluetoothGattCharacteristic cch =
                                    (android.bluetooth.BluetoothGattCharacteristic) c0;
                            v = cch.getValue();
                            chUuid = String.valueOf(cch.getUuid());
                        }
                    } catch (Throwable ignored) {
                    }
                    recon("[BLE] writeCharacteristic <- " + hexOf(v));
                    sTxFrames++;
                    hot("TXW ok=" + r + " ch=" + shortUuid(chUuid) + " n=" + (v == null ? 0 : v.length)
                            + " " + hexOf(v) + " " + stackBrief(4));
                    flushFrames();
                } else if ("writeDescriptor".equals(name)) {
                    Object c0 = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
                    String w = "?";
                    try {
                        if (c0 instanceof android.bluetooth.BluetoothGattDescriptor) {
                            w = shortUuid(String.valueOf(
                                    ((android.bluetooth.BluetoothGattDescriptor) c0).getUuid()))
                                    + " " + hexOf(((android.bluetooth.BluetoothGattDescriptor) c0).getValue());
                        }
                    } catch (Throwable ignored) {
                    }
                    hot("TXD ok=" + r + " " + w);
                    flushFrames();
                } else if ("readCharacteristic".equals(name)) {
                    Object c0 = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
                    byte[] v = null;
                    try {
                        if (c0 instanceof android.bluetooth.BluetoothGattCharacteristic) {
                            v = ((android.bluetooth.BluetoothGattCharacteristic) c0).getValue();
                        }
                    } catch (Throwable ignored) {
                    }
                    recon("[BLE] readCharacteristic <- " + hexOf(v));
                    recon("[BLE] readCharacteristic -> " + hexOf(r));
                } else if (logOnce("BLE#" + name, 30)) {
                    recon("[BLE] " + name + "(" + describeArgs(chain) + ")");
                }
            } catch (Throwable ignored) {
            }
            return r;
        }
    }

    private void reconBle(Object gatt, String from) {
        if (!(gatt instanceof android.bluetooth.BluetoothGatt)) {
            return;
        }
        android.bluetooth.BluetoothGatt g = (android.bluetooth.BluetoothGatt) gatt;
        // v0.6.9：顺手留一份活着的 Gatt，RSSI 轮询要用它
        sGatt = g;
        try {
            android.bluetooth.BluetoothDevice d = g.getDevice();
            if (d != null) {
                DataHub.setBleMac(d.getAddress());
            }
            recon("[BLE] gatt(" + from + ") device="
                    + (d == null ? "?" : (d.getAddress() + " / " + d.getName())));
        } catch (Throwable ignored) {
        }
        if (!"discoverServices".equals(from) && !logOnce("BLE#svc", 3)) {
            return;
        }
        try {
            java.util.List<android.bluetooth.BluetoothGattService> svcs = g.getServices();
            recon("[BLE] service count = " + (svcs == null ? -1 : svcs.size()));
            if (svcs == null) {
                return;
            }
            for (android.bluetooth.BluetoothGattService s : svcs) {
                StringBuilder sb = new StringBuilder("[BLE] SVC ").append(s.getUuid());
                java.util.List<android.bluetooth.BluetoothGattCharacteristic> cs = s.getCharacteristics();
                if (cs != null) {
                    for (android.bluetooth.BluetoothGattCharacteristic ch : cs) {
                        if (sb.length() > 3000) {
                            break;
                        }
                        sb.append("\n      CHR ").append(ch.getUuid())
                                .append(" props=0x").append(Integer.toHexString(ch.getProperties()));
                    }
                }
                recon(sb.toString());
            }
        } catch (Throwable t) {
            recon("[BLE] dump services 失败 " + t);
        }
    }

    private static final java.util.regex.Pattern KEY_ENTRY =
            java.util.regex.Pattern.compile("<string name=\"([^\"]*)\">([^<]*)</string>");

    /**
     * 导出车端密钥材料到 AimaEnhance_keys.txt。
     * 这是"脱离 App"的最后一公里：车端 BLE 用的是 AES（16 字节块），
     * AES Key / IV / RSA 密钥对都能在 shared_prefs 里找到。
     * ⚠️ 该文件含明文密钥，只能自己用。
     */
    private void dumpKeys() {
        if (pKeys) {
            return;
        }
        Context ctx = currentApp();
        if (ctx == null) {
            return;
        }
        pKeys = true;
        File dir = new File(ctx.getDataDir(), "shared_prefs");
        String[] files = {"app_prefs", "share_data", "pref", "pref1", "FlutterSharedPreferences",
                "FlutterSecureStorage", "FlutterSecureKeyStorage",
                "authStatus_com.adb.useroperation", "KEYSTORE_SETTING", "VERIFY_SP",
                "license_auth", "ssoconfigs", "fz.d"};
        String[] kw = {"key", "aes", "iv", "rsa", "token", "secret", "sign", "huid", "mac",
                "password", "pwd", "sn", "salt", "bind", "device"};
        StringBuilder sb = new StringBuilder();
        sb.append("# AimaEnhance 密钥导出   数据中枢 v").append(DataHub.VERSION).append('\n');
        sb.append("# 车端 BLE MAC = ").append(DataHub.bleMac).append('\n');
        sb.append("# ⚠️ 本文件含车端明文密钥（RSA / AES / 按车绑定 key），只给自己用\n");
        sb.append("#    不要外传、不要提交进任何公开仓库\n");
        sb.append("# 用途：离线解密车端 BLE（服务 0xFF78）报文，验证能否脱离爱玛出行直连整车\n\n");
        int found = 0;
        for (String name : files) {
            File f = new File(dir, name + ".xml");
            if (!f.exists()) {
                continue;
            }
            String xml = readFileHead(f, 400000);
            if (xml.isEmpty()) {
                continue;
            }
            StringBuilder block = new StringBuilder();
            java.util.regex.Matcher m = KEY_ENTRY.matcher(xml);
            int n = 0;
            while (m.find()) {
                String kn = m.group(1);
                String kv = m.group(2);
                String low = kn.toLowerCase(java.util.Locale.US);
                boolean hit = false;
                for (String k : kw) {
                    if (low.contains(k)) {
                        hit = true;
                        break;
                    }
                }
                if (!hit || kv.isEmpty()) {
                    continue;
                }
                block.append("KEY ").append(kn).append(" = ").append(kv).append('\n');
                n++;
                if (n > 400) {
                    break;
                }
            }
            if (n > 0) {
                sb.append("### ").append(f.getName()).append("   (").append(n).append(" 条)\n");
                sb.append(block).append('\n');
                found += n;
            }
        }
        sb.append("# 共导出 ").append(found).append(" 条\n");
        writeKeysFile(sb.toString());
        probe("密钥导出完成（" + found + " 条）");
    }

    /** 密钥单独一个文件写（和 recon 分开，你只发这一个就够） */
    private static void writeKeysFile(String content) {
        try {
            if (sSink == null) {
                probe("密钥写盘失败：日志目录还没建好");
                return;
            }
            File parent = sSink.getParentFile();
            if (parent == null) {
                return;
            }
            File f = new File(parent, "AimaEnhance_keys.txt");
            FileWriter w = new FileWriter(f, false);
            w.write(content);
            w.close();
            probe("密钥文件 = " + f.getAbsolutePath() + "  (" + content.length() + " 字节)");
        } catch (Throwable t) {
            probe("密钥写盘异常 " + t);
        }
    }

    /** 汇总判定：把三个问题的结论直接写在日志末尾 */
    private void reconVerdict() {
        recon("# ===== 判定 =====");
        recon("# BLE 是否可被第三方连：看上面 [BLE] SVC 有没有服务/特征值。有 = 可连；只有 device 没有 SVC = 没连上或不可连。");
        recon("# 密钥在本地还是云端：看 [STORAGE] shared_prefs 里有没有 key/token/secret/uuid 之类的键，以及 [STATIC] 里的常量。");
        recon("# 是否防重放：看 [BLE] writeCharacteristic 的调用序列里有没有递增计数/时间戳。");
        recon("# 注意：长值已打码；需要明文请在手机上直接看 /data/data/com.adb.useroperation/shared_prefs/。");
    }

    // ================================================================== v0.6.8 明文层探针 + 车控 + 蓝牙距离

    // 热路径上的日志：只进内存缓冲，由低频处统一落盘（v0.4.8 就是死在热路径写盘）
    private static final java.util.ArrayList<String> sHot = new java.util.ArrayList<String>();

    private static void hot(String msg) {
        synchronized (sHot) {
            if (sHot.size() < 1200) {
                sHot.add(System.currentTimeMillis() + "  " + msg);
            }
        }
    }

    private static void flushHot() {
        synchronized (sHot) {
            if (sHot.isEmpty()) {
                return;
            }
            if (sSink != null) {
                try {
                    FileWriter w = new FileWriter(sSink, true);
                    for (String line : sHot) {
                        w.write(line + "\n");
                    }
                    w.close();
                } catch (Throwable ignored) {
                }
            }
            sHot.clear();
        }
    }

    /** 观察 ble.model.Packet* 这一层 —— 这是"解密之后"的明文，不需要破密码学 */
    private static boolean pPacket;
    private static android.bluetooth.BluetoothGatt sGatt;

    private void hookPackets() {
        if (pPacket) {
            return;
        }
        pPacket = true;
        String[] classes = {
                "net.easyconn.carman.ble.model.Packet",
                "net.easyconn.carman.ble.model.PacketConst",
                "net.easyconn.carman.ble.model.ECCommand",
                "net.easyconn.carman.ble.model.PacketCommand",
                "net.easyconn.carman.ble.model.PacketVANRealtimeRequest",
                "net.easyconn.carman.ble.model.PacketVANNonRealtimeRequest",
                "net.easyconn.carman.ble.model.PacketHandShakeRequest",
                "net.easyconn.carman.ble.model.PacketHandShakeResponse",
                "net.easyconn.carman.ble.model.PacketVANHandShakeRequest",
                "net.easyconn.carman.ble.model.PacketVANHandShakeResponse",
                "net.easyconn.carman.ble.model.PacketNavigate",
                "net.easyconn.carman.ble.model.PacketLocationResponse",
                "net.easyconn.carman.ble.model.PacketAppMessage",
                "net.easyconn.carman.ble.model.PacketAppMessageRequest",
                "net.easyconn.carman.ble.model.PacketWeatherResponse",
                "net.easyconn.carman.ble.model.PacketSyncTimeResponse",
                "net.easyconn.carman.ble.model.PacketThemeResponse",
                "net.easyconn.carman.ble.model.PacketHotspotInfoResponse",
                "net.easyconn.carman.ble.model.PacketAltitudeResponse",
                "net.easyconn.carman.ble.model.PacketBuildNetRequest",
                "net.easyconn.carman.ble.model.PacketBuildNetResponse",
                "net.easyconn.carman.ble.model.PacketBuildNetCompleteResponse",
                "net.easyconn.carman.ble.model.PacketConsumeOilHistoryRequest",
                "net.easyconn.carman.ble.controller.BleDataController",
        };
        int n = 0;
        for (String cn : classes) {
            Class<?> c = findAppClass(cn);
            if (c == null) {
                continue;
            }
            dumpMembersToRecon(c);
            dumpStaticValues(c);
            n += hookPacketClass(c, cn);
        }
        probe("明文层观察钩已挂 " + n + " 个（抓包模式：全方法 + 十六进制）");
    }

    /**
     * v0.7.3 抓包模式：Packet* 每一层的方法都挂上，参数/返回值按十六进制记下来。
     * 目的：拿到一次「真手机解锁」的**明文帧**，供 ESP32 复刻协议。
     * 日志节流 500ms 刷一次，不在热路径直接写文件。
     */
    private int hookPacketClass(Class<?> c, String cn) {
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            String nm = m.getName();
            if (nm.length() <= 2 || nm.startsWith("$") || nm.contains("lambda")
                    || nm.contains("access$") || nm.contains("Nest$")) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":FRAME." + shortName(cn) + "." + nm + "#" + n)
                        .intercept(new FrameHooker(shortName(cn) + "." + nm));
                n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    private static long sLastFrameFlush;

    private static void flushFrames() {
        long now = System.currentTimeMillis();
        if (now - sLastFrameFlush < 500L) {
            return;
        }
        sLastFrameFlush = now;
        flushHot();
    }

    /** 把任意值尽量写成"能看懂的十六进制 / 文本" */
    private static String hexOf(Object o) {
        if (o == null) {
            return "null";
        }
        if (o instanceof byte[]) {
            byte[] b = (byte[]) o;
            StringBuilder sb = new StringBuilder("byte[").append(b.length).append("] ");
            int lim = Math.min(b.length, 512);
            for (int i = 0; i < lim; i++) {
                sb.append(String.format(java.util.Locale.US, "%02x", b[i]));
            }
            if (b.length > lim) {
                sb.append("…");
            }
            return sb.toString();
        }
        if (o instanceof String) {
            String s = (String) o;
            return "\"" + (s.length() > 160 ? s.substring(0, 160) + "…" : s) + "\"";
        }
        if (o instanceof Number || o instanceof Boolean) {
            return String.valueOf(o);
        }
        return bean(o, 1);
    }

    private static final class FrameHooker implements XposedInterface.Hooker {

        private final String label;
        private int seen;

        FrameHooker(String label) {
            this.label = label;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object r = chain.proceed();
            if (seen++ >= 300) {
                return r;
            }
            try {
                java.util.List<Object> a = chain.getArgs();
                StringBuilder sb = new StringBuilder("BLEPKT ").append(label).append('(');
                for (int i = 0; i < a.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(hexOf(a.get(i)));
                }
                sb.append(") -> ").append(hexOf(r));
                hot(sb.toString());
                flushFrames();
            } catch (Throwable ignored) {
            }
            return r;
        }
    }


    // ================================================================== v0.7.4 明文 + 归因
    //
    // 为什么重做一套：v0.7.3 钩的 net.easyconn.carman.ble.model.Packet* 是**死路**
    // （2026-10-18 抓包实测：整份日志里那一层只被调 5 次，全是 SDK 自己初始化）。
    // 真正在跑的是 net.easyconn.carman.hud.protocol.* 这套栈：
    //   HudProtocolManagerWrapper → DataManager/Command → 编码 → BluetoothGatt
    // 线上形态已确认是 [类型 1B][长度 1B][AES-ECB 密文]（见《BLE 报文分析》文档）。
    // 本次目标：拿到「用户动作 → 明文 Command → 线上密文帧」三元组 + 判密钥是否按会话变。

    private static boolean pV074;
    private static int sTxFrames;
    private static int sRxFrames;
    private static int sV74Lines = 3000;
    private static int sStackBudget = 80;
    private static boolean pTicker;
    private static String sProcName = "?";

    private void hookV074() {
        if (pV074) {
            return;
        }
        pV074 = true;
        probe("=== v0.7.4 明文+归因 抓包开关打开 ===");

        // ① 加密层：只要编码是 Java 做的，一次就能拿到 AES 密钥/模式/明文↔密文
        int c = 0;
        c += hookAllMethods("javax.crypto.Cipher", "CIPHER", 40);
        c += hookAllMethods("javax.crypto.spec.SecretKeySpec", "KEYSPEC", 8);
        c += hookAllMethods("javax.crypto.spec.IvParameterSpec", "IVSPEC", 8);
        c += hookAllMethods("javax.crypto.spec.GCMParameterSpec", "GCMSPEC", 8);
        c += hookAllMethods("javax.crypto.Mac", "MAC", 12);
        probe("① 加解密钩已挂 " + c + " 个（有 V74 CIPHER/KEYSPEC 行 = 编码在 Java 层，直接拿密钥）");

        // ② 真正在跑的协议栈（收发都在这一层）
        int p = 0;
        for (String cn : new String[]{
                "net.easyconn.carman.hud.protocol.HudProtocolManager",
                "net.easyconn.carman.hud.protocol.HudProtocolManagerWrapper",
                "net.easyconn.carman.hud.protocol.DataManager",
                "net.easyconn.carman.hud.protocol.Command",
        }) {
            Class<?> k = findAppClass(cn);
            if (k == null) {
                probe("② 缺类 " + cn);
                continue;
            }
            dumpMembersToRecon(k);
            dumpStaticValues(k);
            p += hookAllMethods(k, shortName(cn), 200);
        }
        probe("② hud.protocol 观察钩已挂 " + p + " 个");

        // ③ 车控语义：invokeAction / Property / 通道 JSON
        int v = 0;
        for (String cn : new String[]{
                "net.easyconn.carman.common.control.CarDevice",
                "net.easyconn.carman.common.control.PhoneControlCarManager",
                "net.easyconn.carman.common.control.bean.ControlAbility",
                "net.easyconn.carman.common.control.request.ControlRequest",
                "net.easyconn.carman.common.control.response.ControlResponse",
        }) {
            Class<?> k = findAppClass(cn);
            if (k == null) {
                continue;
            }
            dumpMembersToRecon(k);
            dumpStaticValues(k);
            v += hookAllMethods(k, shortName(cn), 200);
        }
        dumpEnum("net.easyconn.carman.common.control.bean.Property");
        dumpEnum("net.easyconn.carman.common.control.bean.ControlIntent");
        probe("③ 车控语义钩已挂 " + v + " 个");

        // ④ 收包兜底：框架把通知写进特征值这一步（RX 一定会经过）
        int r = hookAllMethods(android.bluetooth.BluetoothGattCharacteristic.class, "CHSETVAL", 120);
        probe("④ 收包兜底钩已挂 " + r + " 个（CHSETVAL = 特征值被写入，RX 通知走这里）");
    }

    /** 每 20 秒写一行存活心跳：证明「App 一起来就在记」，也方便和 btsnoop 对时间轴 */
    private static void startAliveTicker() {
        if (pTicker) {
            return;
        }
        pTicker = true;
        Thread th = new Thread(new Runnable() {
            @Override
            public void run() {
                for (int i = 0; i < 240; i++) {
                    try {
                        Thread.sleep(20000L);
                    } catch (Throwable t) {
                        return;
                    }
                    try {
                        probe("ALIVE #" + (i + 1) + " 进程=" + sProcName
                                + " pid=" + android.os.Process.myPid()
                                + " 已运行=" + (android.os.SystemClock.elapsedRealtime() / 1000L) + "s"
                                + " 累计发=" + sTxFrames + " 收=" + sRxFrames
                                + " 已写行=" + (3000 - sV74Lines));
                    } catch (Throwable ignored) {
                    }
                    // 自动投屏兜底：万一进程启动时没赶上连接事件，靠心跳补一次判断
                    try {
                        autoCastTick("心跳");
                    } catch (Throwable ignored) {
                    }
                }
            }
        }, "aima-v074-alive");
        th.setDaemon(true);
        th.start();
    }

    /** 挂某个类的全部方法（跳过合成方法），日志走带时间戳的 hot 缓冲 */
    private int hookAllMethods(String className, String tag, int budget) {
        Class<?> c = null;
        try {
            c = Class.forName(className, false, AimaModule.class.getClassLoader());
        } catch (Throwable ignored) {
        }
        if (c == null) {
            c = findAppClass(className);
        }
        if (c == null) {
            probe("缺类 " + className);
            return 0;
        }
        return hookAllMethods(c, tag, budget);
    }

    private int hookAllMethods(Class<?> c, String tag, int budget) {
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            String nm = m.getName();
            if (nm.startsWith("$") || nm.contains("lambda") || nm.contains("access$")
                    || nm.contains("Nest$")) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":V74." + tag + "." + nm + "#" + n)
                        .intercept(new HexHooker(tag + "." + nm, budget));
                n++;
            } catch (Throwable ignored) {
            }
        }
        if (n > 0) {
            probe("V74 " + tag + " <- " + c.getName() + " 钩上 " + n + " 个");
        }
        return n;
    }

    /** 计数闸：全局行数上限，超了就彻底不干活（避免热路径把 App 拖死） */
    private static boolean v74Allow() {
        if (sV74Lines <= 0) {
            return false;
        }
        sV74Lines--;
        return true;
    }

    private static final class HexHooker implements XposedInterface.Hooker {

        private final String label;
        private final int max;
        private int seen;

        HexHooker(String label, int max) {
            this.label = label;
            this.max = max;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            if (seen >= max || sV74Lines <= 0) {
                return chain.proceed();
            }
            String in = null;
            try {
                java.util.List<Object> a = chain.getArgs();
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < a.size(); i++) {
                    if (i > 0) {
                        sb.append(", ");
                    }
                    sb.append(argText(a.get(i)));
                }
                in = sb.toString();
            } catch (Throwable ignored) {
            }
            Object r = chain.proceed();
            try {
                if (seen++ < max && v74Allow()) {
                    hot("V74 " + label + "(" + in + ") -> " + argText(r));
                    flushFrames();
                }
            } catch (Throwable ignored) {
            }
            return r;
        }
    }

    /** 参数/返回值尽量写成看得懂的十六进制 */
    private static String argText(Object o) {
        if (o == null) {
            return "null";
        }
        try {
            if (o instanceof byte[]) {
                return hexOf(o);
            }
            if (o instanceof String || o instanceof Number || o instanceof Boolean
                    || o instanceof Character) {
                return String.valueOf(o);
            }
            if (o instanceof javax.crypto.SecretKey) {
                javax.crypto.SecretKey k = (javax.crypto.SecretKey) o;
                return "Key{" + k.getAlgorithm() + " " + hexOf(k.getEncoded()) + "}";
            }
            if (o instanceof java.security.spec.AlgorithmParameterSpec) {
                Object iv = callObj(o, "getIV");
                if (iv != null) {
                    return o.getClass().getSimpleName() + "{iv=" + hexOf(iv) + "}";
                }
                return o.getClass().getSimpleName() + "{}";
            }
            if ("net.easyconn.carman.hud.protocol.Command".equals(o.getClass().getName())) {
                return "Command{type=" + callObj(o, "getCommandType")
                        + " data=" + hexOf(callObj(o, "getData"))
                        + " needEncode=" + getField(o, "needEncode") + "}";
            }
        } catch (Throwable ignored) {
        }
        return hexOf(o);
    }

    /** 16 位短 UUID，看 0xFF78 / 0x1800 这类一眼就懂 */
    private static String shortUuid(String u) {
        if (u == null) {
            return "?";
        }
        if (u.length() >= 8) {
            return "0x" + u.substring(4, 8);
        }
        return u;
    }

    /** 简短调用栈：谁在发这一帧（只做前 N 次，不在热路径常态跑） */
    private static String stackBrief(int n) {
        if (sStackBudget <= 0) {
            return "";
        }
        sStackBudget--;
        try {
            StackTraceElement[] st = new Throwable().getStackTrace();
            StringBuilder sb = new StringBuilder("栈=");
            int c = 0;
            for (StackTraceElement e : st) {
                String cn = e.getClassName();
                if (cn.startsWith("com.aima.enhance") || cn.startsWith("java.lang.Thread")) {
                    continue;
                }
                sb.append(cn.substring(cn.lastIndexOf('.') + 1)).append('#').append(e.getMethodName())
                        .append(" < ");
                if (++c >= n) {
                    break;
                }
            }
            return sb.toString();
        } catch (Throwable t) {
            return "";
        }
    }

    private int hookHotClass(Class<?> c, String cn) {
        int n = 0;
        for (Method m : c.getDeclaredMethods()) {
            String nm = m.getName();
            if (nm.length() <= 2 || nm.startsWith("$") || nm.contains("lambda")
                    || nm.contains("access$") || nm.contains("Nest$")) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":HOT." + shortName(cn) + "." + nm + "#" + n)
                        .intercept(new HotHooker(shortName(cn) + "." + nm));
                n++;
            } catch (Throwable ignored) {
            }
        }
        return n;
    }

    /** 每个方法只在拦截器实例上数前 N 次，之后秒退，绝不在热路径上做重活 */
    private static final class HotHooker implements XposedInterface.Hooker {

        private final String label;
        private int seen;

        HotHooker(String label) {
            this.label = label;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object r = chain.proceed();
            if (seen++ >= 6) {
                return r;
            }
            try {
                hot("PKT " + label + "(" + describeArgs(chain) + ") -> " + bean(r, 2));
            } catch (Throwable ignored) {
            }
            return r;
        }
    }

    /**
     * v0.6.12：车端车控通道是活的（真机日志里 onReceiveChannel("57201") 反复出现），
     * 但没人去要设备表，所以一直看不到设备/属性名。
     * 这里把通道上的四个收包方法全钩上：原始 JSON 写进 recon + 一收到通道事件就自动要一次设备表。
     */
    private static boolean pCarCh;

    private static final Object NO_FIT = new Object();

    /** 从 RequestDeviceCallback 回调里拿到的设备表（管理器自己没存住也能用） */
    private static java.util.Map<?, ?> sCarDeviceMap;

    /** 车控通道一起来就自动要一次设备表，不用用户手点「探测」 */
    private static boolean sAutoProbed;

    private static Object callObj(Object target, String name, Object... args) {
        if (target == null) {
            return null;
        }
        try {
            Class<?> c = target.getClass();
            while (c != null) {
                for (Method m : c.getDeclaredMethods()) {
                    if (!name.equals(m.getName()) || m.getParameterCount() != args.length) {
                        continue;
                    }
                    m.setAccessible(true);
                    return m.invoke(target, args);
                }
                c = c.getSuperclass();
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    // ------------------------------------------------------------------ 自动投屏

    /**
     * 触发源：BLE 连接 / 断开。
     *
     * v0.7.5 之前这里是「只打日志的探针」，autoCastEnabled 只被赋值从不被读，
     * 所以「自动投屏」从 v0.5 起一直是个空开关。现在连接事件直接驱动状态机。
     */
    private int hookAutoCastSignals() {
        int n = 0;
        Class<?> bd = findAppClass("net.easyconn.carman.ble.BleDispatcher");
        if (bd == null) {
            probe("[AUTO] BleDispatcher 未找到，改用车在数据判在线");
            return 0;
        }
        java.util.ArrayList<Class<?>> hosts = new java.util.ArrayList<Class<?>>();
        hosts.add(bd);
        try {
            for (Class<?> inner : bd.getDeclaredClasses()) {
                hosts.add(inner);
            }
        } catch (Throwable ignored) {
        }
        java.util.HashSet<String> seen = new java.util.HashSet<String>();
        for (Class<?> h : hosts) {
            for (Method m : h.getDeclaredMethods()) {
                String nm = m.getName();
                String low = nm.toLowerCase();
                boolean connect = low.contains("connect") || low.contains("statechange");
                // 注意：disconnect 里也含 "connect"，所以下面 AutoCastHooker 必须先判断开
                boolean drop = low.contains("disconnect") || low.equals("close")
                        || low.contains("lost");
                if (!connect && !drop) {
                    continue;
                }
                String key = h.getName() + "#" + nm;
                if (!seen.add(key)) {
                    continue;
                }
                try {
                    m.setAccessible(true);
                    hook(m).setId(TAG + ":AUTOCAST." + shortName(h.getName()) + "." + nm)
                            .intercept(new AutoCastHooker(nm));
                    n++;
                } catch (Throwable ignored) {
                }
            }
        }
        return n;
    }

    /** 连接事件 → 排一次自动投屏；断开事件 → 收工等下次 */
    private final class AutoCastHooker implements XposedInterface.Hooker {

        private final String name;

        AutoCastHooker(String name) {
            this.name = name;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object r = chain.proceed();
            try {
                String low = name.toLowerCase();
                if (low.contains("disconnect") || low.equals("close")
                        || low.contains("lost")) {
                    DataHub.castAliveAt = 0L;
                    DataHub.castEnded = false;
                    DataHub.autoCastTries = 0;
                    DataHub.autoCastNote = "车已断开，等待重连";
                    probe("[AUTO] 断开事件 " + name + " → 重置自动投屏");
                    return r;
                }
                // onConnectionStateChange(gatt, status, newState)：newState 2 = 已连接
                if (low.contains("statechange")) {
                    int state = -1;
                    try {
                        for (Object a : chain.getArgs()) {
                            if (a instanceof Integer) {
                                state = ((Integer) a).intValue();
                            }
                        }
                    } catch (Throwable ignored) {
                    }
                    if (state != 2) {
                        return r;
                    }
                }
                DataHub.castEnded = false;
                DataHub.autoCastTries = 0;
                DataHub.autoCastNote = "检测到车已连接";
                openAutoCastWindow("连接事件", 120000L);
                probe("[AUTO] 连接事件 " + name + "(" + describeArgs(chain) + ")"
                        + (DataHub.autoCast ? " → 4 秒后尝试" : " → 开关关，不投"));
                if (DataHub.autoCast) {
                    scheduleAutoCast("连接事件", 4000L);
                }
            } catch (Throwable ignored) {
            }
            return r;
        }
    }

    /** 延迟执行一次判定（独立线程，绝不在钩子线程里 sleep） */
    private static void scheduleAutoCast(final String reason, final long delayMs) {
        try {
            Thread th = new Thread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Thread.sleep(delayMs);
                    } catch (Throwable t) {
                        return;
                    }
                    autoCastTick(reason);
                }
            }, "aima-autocast");
            th.setDaemon(true);
            th.start();
        } catch (Throwable ignored) {
        }
    }

    /** 开一段自动投屏窗口（毫秒）。窗口外只记录状态，不动手 */
    private static void openAutoCastWindow(String why, long ms) {
        sAutoCastWindowUntil = System.currentTimeMillis() + ms;
        probe("[AUTO] 触发窗口开启 " + (ms / 1000L) + "s（" + why + "）");
    }

    /**
     * 自动投屏唯一决策点（幂等，可被多个事件反复调用）。五道闸：
     *   1 开关关 → 不做
     *   2 两分钟内见过 Presentation → 已经投着，不打扰
     *   3 本轮已由用户结束 → 不重投，等下次连接
     *   4 车不在线（没有车速/电量数据）→ 不弹，免得平白跳页面
     *   5 距上次尝试 <12 秒 / 本轮已满 4 次 → 退避
     */
    private static void autoCastTick(String reason) {
        int seq;
        try {
            // 心跳线程与事件线程可能同时进来：判定 + 计数必须串行，否则会重复拉起
            synchronized (AimaModule.class) {
                if (!DataHub.autoCast) {
                    DataHub.autoCastNote = "开关已关";
                    return;
                }
                long now = System.currentTimeMillis();
                if (DataHub.castAliveAt > 0 && now - DataHub.castAliveAt < 120000L) {
                    DataHub.autoCastNote = "投屏已建立";
                    return;
                }
                if (DataHub.castEnded) {
                    DataHub.autoCastNote = "本轮已结束，等下次连接";
                    return;
                }
                if (now > sAutoCastWindowUntil) {
                    DataHub.autoCastNote = "不在触发窗口内（避免反复弹页）";
                    return;
                }
                if (!vehicleOnline()) {
                    DataHub.autoCastNote = "车未连接（无实时数据）";
                    return;
                }
                if (now - DataHub.autoCastAt < 12000L) {
                    return;
                }
                if (DataHub.autoCastTries >= 4) {
                    DataHub.autoCastNote = "本轮 4 次未成功，等下次连接";
                    return;
                }
                DataHub.autoCastTries++;
                DataHub.autoCastAt = now;
                seq = DataHub.autoCastTries;
                DataHub.autoCastNote = "第 " + seq + " 次尝试（" + reason + "）";
            }
            probe("[AUTO] === 自动投屏 第 " + seq + " 次 · reason=" + reason
                    + " · 入口=" + (DataHub.castMethod.length() == 0 ? "默认候选" : DataHub.castMethod)
                    + " ===");
            if (sInstance != null) {
                sInstance.tryStartCast("自动/" + reason);
            }
            if (seq < 4) {
                // 必须大于 12 秒节流，否则下一次一定被拦、重试链就断了
                scheduleAutoCast(reason, 13000L);
            }
        } catch (Throwable t) {
            probe("[AUTO] tick 异常 " + t);
        }
    }

    /**
     * 车在不在线：App 正在收车速或电量，就一定连着车。
     * 比「配对过 MAC」可靠 —— MAC 只说明曾经连过。
     */
    private static boolean vehicleOnline() {
        return DataHub.speedFresh() || DataHub.batteryFresh();
    }

    /**
     * HUD 每帧回调：只要 HUD 还在画，就说明投屏链路真的活着。
     * 否则长投屏（超过 2 分钟没有任何 Presentation 生命周期回调）会被误判为"已退出"。
     */
    public static void touchCastAlive() {
        try {
            long now = System.currentTimeMillis();
            if (now - DataHub.castAliveAt > 1000L) {
                // 只续命，不动 castEnded：用户刚退出时可能还有一帧，不能被它"复活"
                DataHub.castAliveAt = now;
            }
        } catch (Throwable ignored) {
        }
    }

    /** 看到 Presentation = 投屏真的建立：清计数，并记住刚才那条有效路径 */
    private void noteCastAlive() {        DataHub.castAliveAt = System.currentTimeMillis();
        DataHub.castEnded = false;
        DataHub.autoCastTries = 0;
        DataHub.autoCastNote = "投屏已建立";
        try {
            if (sLastEcMethod.length() > 0
                    && System.currentTimeMillis() - sLastEcMethodAt < 45000L
                    && !sLastEcMethod.equals(DataHub.castMethod)) {
                DataHub.castMethod = sLastEcMethod;
                persistMode(DataHub.mode);
                probe("[AUTO] 学到有效入口：" + sLastEcMethod + "（下次自动投屏优先复用）");
            }
        } catch (Throwable ignored) {
        }
    }

    /** 投屏结束（用户退出 / 页面关闭）：本轮不再自动重投 */
    private static void noteCastEnded() {
        try {
            long now = System.currentTimeMillis();
            // 刚建立就被报 stop，多半是页面重建，不算用户退出
            if (DataHub.castAliveAt > 0 && now - DataHub.castAliveAt < 8000L) {
                return;
            }
            DataHub.castEnded = true;
            DataHub.autoCastNote = "投屏已退出";
            probe("[AUTO] 投屏结束（Presentation 关闭）→ 本轮不再自动重投");
        } catch (Throwable ignored) {
        }
    }

    /** 收工语义的方法名：自动投屏绝不能调（会把刚建好的投屏关掉） */
    private static boolean isTeardown(String name) {
        String n = name.toLowerCase();
        return n.contains("stop") || n.contains("close") || n.contains("release")
                || n.contains("exit") || n.contains("reset") || n.contains("destroy")
                || n.contains("disconnect") || n.contains("cancel") || n.contains("pause")
                || n.contains("finish");
    }

    private void registerControlReceiver(Context ctx) {
        if (pCtlReg) {
            return;
        }
        try {
            // 行程统计需要一个 Context 才能落盘：广播注册时正好是可靠的入口
            try {
                Context app = ctx.getApplicationContext();
                DataHub.Trip.appCtx = app != null ? app : ctx;
                DataHub.Trip.load();
            } catch (Throwable ignored) {
            }
            BroadcastReceiver rx = new BroadcastReceiver() {
                @Override
                public void onReceive(Context c, Intent i) {
                    String a = i == null ? "" : String.valueOf(i.getAction());
                    if ("com.aima.enhance.MODE".equals(a)) {
                        String m = i.getStringExtra("mode");
                        DataHub.mode = (m == null || m.length() == 0) ? "hud" : m;
                        persistMode(DataHub.mode);
                        probe("投屏模式 = " + DataHub.mode
                                + ("hud".equals(DataHub.mode) ? "（排版后的 HUD）" : "（手机播放界面）"));
                    } else if ("com.aima.enhance.THEME".equals(a)) {
                        String t = i.getStringExtra("theme");
                        if (t != null && t.length() > 0) {
                            DataHub.themeId = t;
                            persistTheme(t);
                            probe("仪表主题 = " + t);
                        }
                    } else if ("com.aima.enhance.TRY_CAST".equals(a)) {
                        tryStartCast("手动触发");
                    } else if ("com.aima.enhance.AUTO_ON".equals(a)) {
                        DataHub.autoCast = true;
                        DataHub.castEnded = false;
                        DataHub.autoCastTries = 0;
                        DataHub.autoCastNote = "手动开启";
                        persistMode(DataHub.mode);
                        probe("[AUTO] 自动投屏：开 → 1.5 秒后判一次（车在线就投）");
                        openAutoCastWindow("手动开启", 60000L);
                        scheduleAutoCast("手动开启", 1500L);
                    } else if ("com.aima.enhance.AUTO_OFF".equals(a)) {
                        DataHub.autoCast = false;
                        DataHub.autoCastNote = "手动关闭";
                        persistMode(DataHub.mode);
                        probe("[AUTO] 自动投屏：关");
                    } else if ("com.aima.enhance.TRIP_RESET".equals(a)) {
                        DataHub.Trip.reset();
                        probe("行程统计已重置（极速 / 均速 / 里程 归零）");
                    }
                }
            };
            IntentFilter f = new IntentFilter();
            f.addAction("com.aima.enhance.MODE");
            f.addAction("com.aima.enhance.THEME");
            f.addAction("com.aima.enhance.TRY_CAST");
            f.addAction("com.aima.enhance.AUTO_ON");
            f.addAction("com.aima.enhance.AUTO_OFF");
            f.addAction("com.aima.enhance.TRIP_RESET");
            boolean ok = false;
            try {
                ctx.registerReceiver(rx, f, Context.RECEIVER_EXPORTED);
                ok = true;
            } catch (Throwable t) {
                probe("新版注册失败，回退旧 API: " + t);
            }
            if (!ok) {
                ctx.registerReceiver(rx, f);
            }
            pCtlReg = true;
            probe("控制广播已注册");
            // 广播通了才有意义读落地模式：模块重启后不能把用户选的模式丢掉
            loadMode();
        } catch (Throwable t) {
            probe("注册广播失败: " + t);
        }
    }

    /** 广播接收器补挂入口：Presentation 挂载、定期快照都来试一次（幂等） */
    private static void registerControlReceiverOnce(Context ctx) {
        if (pCtlReg || sInstance == null) {
            return;
        }
        Context c = ctx != null ? ctx : currentApp();
        if (c == null) {
            return;
        }
        sInstance.registerControlReceiver(c);
    }

    /** 模式落地文件（模块进程重启后仍然生效） */
    private static File modeFile() {
        try {
            Context c = currentApp();
            if (c == null) {
                return null;
            }
            File dir = c.getExternalFilesDir(null);
            if (dir == null) {
                dir = c.getFilesDir();
            }
            if (dir == null) {
                return null;
            }
            dir.mkdirs();
            return new File(dir, "AimaEnhance_mode.txt");
        } catch (Throwable t) {
            return null;
        }
    }

    private static void loadMode() {
        try {
            File f = modeFile();
            if (f == null || !f.exists()) {
                probe("投屏模式：无落地文件，按默认 = " + DataHub.mode);
                return;
            }
            java.io.BufferedReader r = new java.io.BufferedReader(
                    new java.io.InputStreamReader(new java.io.FileInputStream(f), "UTF-8"));
            String s = r.readLine();          // 第一行：模式
            String t = r.readLine();          // 第二行：主题 id
            String a = r.readLine();          // 第三行：自动投屏开关（1/0）
            String m = r.readLine();          // 第四行：已学到的有效投屏入口
            r.close();
            if (s != null && s.trim().length() > 0) {
                DataHub.mode = s.trim();
                probe("投屏模式：从落地文件恢复 = " + DataHub.mode);
            }
            if (t != null && t.trim().length() > 0) {
                DataHub.themeId = t.trim();
                probe("仪表主题：从落地文件恢复 = " + DataHub.themeId);
            }
            if (a != null && a.trim().length() > 0) {
                DataHub.autoCast = "1".equals(a.trim()) || "true".equalsIgnoreCase(a.trim());
                probe("自动投屏：从落地文件恢复 = " + (DataHub.autoCast ? "开" : "关"));
            }
            if (m != null && m.trim().length() > 0) {
                DataHub.castMethod = m.trim();
                probe("投屏入口：从落地文件恢复 = " + DataHub.castMethod);
            }
        } catch (Throwable t) {
            probe("投屏模式读取失败 " + t);
        }
    }

    private static void persistMode(String m) {
        writeModeFile(m == null ? "hud" : m, DataHub.themeId);
    }

    private static void persistTheme(String themeId) {
        writeModeFile(DataHub.mode, themeId);
    }

    /** 落地文件：模式 / 主题 / 自动投屏开关 / 已学入口（进程重启后都生效） */
    private static void writeModeFile(String mode, String theme) {
        try {
            File f = modeFile();
            if (f == null) {
                return;
            }
            FileWriter w = new FileWriter(f, false);
            w.write((mode == null ? "hud" : mode)
                    + "\n" + (theme == null ? "cyber" : theme)
                    + "\n" + (DataHub.autoCast ? "1" : "0")
                    + "\n" + (DataHub.castMethod == null ? "" : DataHub.castMethod));
            w.close();
        } catch (Throwable t) {
            probe("模式/主题落盘失败 " + t);
        }
    }

    /** 依次尝试候选入口，全部打日志 */
    private void tryStartCast(String reason) {
        long now = System.currentTimeMillis();
        if (now - lastCastTry < 5000L) {
            probe("发起太频繁，跳过（" + reason + "）");
            return;
        }
        lastCastTry = now;
        probe("=== 尝试发起投屏  reason=" + reason + " ===");

        // 学到过有效入口：先精确复用它，不再盲调全部候选
        if (DataHub.castMethod.length() > 0) {
            probe("[AUTO] 复用已学入口 EcVirModeManager." + DataHub.castMethod);
            if (invokeEcMethod(DataHub.castMethod)) {
                return;
            }
            probe("[AUTO] 已学入口失败，回退默认候选");
        }

        Context ctx = currentApp();
        if (ctx == null) {
            probe("候选1 跳过：context 为空");
        } else {
            try {
                Intent it = new Intent();
                it.setClassName(TARGET, "net.easyconn.carman.EcActivity");
                it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(it);
                probe("候选1 EcActivity.startActivity 已发出");
            } catch (Throwable t) {
                probe("候选1 startActivity 失败: " + t);
            }
        }

        callNoArg("net.easyconn.carman.ec.twinspace.TwinSpaceManager", "powerOnTwinSpace");
        callNoArg("net.easyconn.carman.ec.EcVirModeManager", null);
        callNoArg("net.easyconn.carman.ec.TrueMirrorService", null);
    }

    /** 精确调一个 EcVirModeManager 无参方法（学到的入口），成功返回 true */
    private boolean invokeEcMethod(String name) {
        Class<?> c = findAppClass("net.easyconn.carman.ec.EcVirModeManager");
        if (c == null) {
            return false;
        }
        Object inst = null;
        try {
            Method gi = c.getDeclaredMethod("getInstance");
            gi.setAccessible(true);
            inst = gi.invoke(null);
        } catch (Throwable ignored) {
        }
        try {
            Method m = c.getDeclaredMethod(name);
            m.setAccessible(true);
            Object r = m.invoke(inst);
            probe("[AUTO] EcVirModeManager." + name + "() -> " + describe(r));
            return true;
        } catch (Throwable t) {
            probe("[AUTO] EcVirModeManager." + name + "() 失败: " + t);
            return false;
        }
    }

    private void callNoArg(String className, String onlyName) {
        Class<?> c = findAppClass(className);
        if (c == null) {
            probe("候选 " + className + " 找不到");
            return;
        }
        Object inst = null;
        try {
            Method gi = c.getDeclaredMethod("getInstance");
            gi.setAccessible(true);
            inst = gi.invoke(null);
            probe(shortName(className) + ".getInstance() -> " + describe(inst));
        } catch (Throwable ignored) {
        }
        for (Method m : c.getDeclaredMethods()) {
            if (m.getParameterCount() != 0) {
                continue;
            }
            if (onlyName != null && !onlyName.equals(m.getName())) {
                continue;
            }
            if (m.getName().startsWith("get") || m.getName().startsWith("is")) {
                continue;
            }
            // 「全调」模式下必须跳过收工语义的方法，否则会把刚建立的投屏关掉
            if (onlyName == null && isTeardown(m.getName())) {
                probe("跳过收工方法 " + shortName(className) + "." + m.getName() + "()");
                continue;
            }
            try {
                m.setAccessible(true);
                Object r = m.invoke(inst);
                probe("调用 " + shortName(className) + "." + m.getName() + "() -> " + describe(r));
            } catch (Throwable t) {
                probe("调用 " + shortName(className) + "." + m.getName() + "() 抛错: " + t);
            }
        }
    }

    private void hookData(String className, String methodName, String kind) {
        Class<?> c = findAppClass(className);
        if (c == null) {
            return;
        }
        for (Method m : c.getDeclaredMethods()) {
            if (!methodName.equals(m.getName()) || m.getParameterCount() != 1) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":DATA." + kind + "." + shortName(className))
                        .intercept(new DataHooker(kind));
                probe("\u6570\u636e\u94a9 " + shortName(className) + "." + methodName + " -> " + kind);
            } catch (Throwable ignored) {
            }
        }
    }

    private static Float extractNumber(Object o) {
        if (o == null) {
            return null;
        }
        if (o instanceof Number) {
            return ((Number) o).floatValue();
        }
        try {
            for (String n : new String[]{"getSpeed", "getValue", "getSpeedValue", "getCurrentSpeed"}) {
                try {
                    Method m = o.getClass().getMethod(n);
                    m.setAccessible(true);
                    Object r = m.invoke(o);
                    if (r instanceof Number) {
                        return ((Number) r).floatValue();
                    }
                } catch (Throwable ignored) {
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    private final class DataHooker implements XposedInterface.Hooker {
        private final String kind;

        DataHooker(String kind) {
            this.kind = kind;
        }

        @Override
        public Object intercept(XposedInterface.Chain chain) throws Throwable {
            Object result = chain.proceed();
            try {
                Object a0 = chain.getArgs().isEmpty() ? null : chain.getArgs().get(0);
                if ("speed".equals(kind)) {
                    Float f = extractNumber(a0);
                    if (f != null) {
                        DataHub.setSpeed(f, "仪表");
                    }
                } else if ("power".equals(kind)) {
                    Float f = extractNumber(a0);
                    if (f != null) {
                        DataHub.setBattery(f, "BatteryView");
                    }
                } else if ("charging".equals(kind)) {
                    if (a0 instanceof Boolean) {
                        DataHub.setCharging((Boolean) a0);
                    }
                }
            } catch (Throwable ignored) {
            }
            return result;
        }
    }

    private static String shortName(String full) {
        int i = full.lastIndexOf('.');
        return i < 0 ? full : full.substring(i + 1);
    }

    private int hookCount(Class<?> clazz, String name, String label) {
        int count = 0;
        for (Method m : clazz.getDeclaredMethods()) {
            if (!name.equals(m.getName())) {
                continue;
            }
            try {
                m.setAccessible(true);
                hook(m).setId(TAG + ":" + label + "." + name)
                        .intercept(new TraceHooker(label + "." + name));
                count++;
            } catch (Throwable ignored) {
            }
        }
        return count;
    }

    /** 用 App 自己的 ClassLoader 找类 */
    private static Class<?> findAppClass(String name) {
        ClassLoader[] pool = {sAppCl, Thread.currentThread().getContextClassLoader(),
                AimaModule.class.getClassLoader()};
        for (ClassLoader cl : pool) {
            if (cl == null) {
                continue;
            }
            try {
                return Class.forName(name, false, cl);
            } catch (Throwable ignored) {
            }
        }
        return null;
    }


    private static long sProbeWindow = 0L;
    private static int sProbeCount = 0;

    /** 限流：同一秒内最多写 40 行，避免热路径把磁盘写死 */
    private static boolean probeAllow() {
        long now = System.currentTimeMillis() / 1000L;
        if (now != sProbeWindow) {
            sProbeWindow = now;
            sProbeCount = 0;
        }
        sProbeCount++;
        return sProbeCount <= 40;
    }

    private static void probe(String msg) {
        Log.i(TAG, "PROBE " + msg);
        AimaModule m = sInstance;
        if (m != null) {
            try {
                m.log(Log.INFO, TAG, "PROBE " + msg);
            } catch (Throwable ignored) {
            }
        }
        if (!probeAllow()) {
            return;
        }
        ensureSink(null);
        flushInv();
        if (sSink == null) {
            synchronized (sPending) {
                sPending.add(msg);
            }
            return;
        }
        writeLine(msg);
    }

    /** 建日志文件：外部私有目录优先，退到内部私有目录 */
    private static void ensureSink(Context ctx) {
        if (sSink != null) {
            return;
        }
        Context c = ctx != null ? ctx : currentApp();
        if (c == null) {
            return;
        }
        try {
            File dir = c.getExternalFilesDir(null);
            if (dir != null) {
                dir.mkdirs();
                sSink = new File(dir, "AimaEnhance_probe.log");
            }
        } catch (Throwable ignored) {
        }
        if (sSink == null) {
            try {
                sSink = new File(c.getFilesDir(), "AimaEnhance_probe.log");
            } catch (Throwable ignored) {
            }
        }
        if (sSink != null) {
            writeLine("\u63a2\u9488\u65e5\u5fd7\u6587\u4ef6 = " + sSink.getAbsolutePath());
            synchronized (sPending) {
                for (String line : sPending) {
                    writeLine(line);
                }
                sPending.clear();
            }
        }
        flushInv();
    }

    private static void writeLine(String msg) {
        try {
            FileWriter w = new FileWriter(sSink, true);
            w.write(System.currentTimeMillis() + "  " + msg + "\n");
            w.close();
        } catch (Throwable ignored) {
        }
    }

    private static Context currentApp() {
        try {
            Class<?> at = Class.forName("android.app.ActivityThread");
            Method m = at.getDeclaredMethod("currentApplication");
            m.setAccessible(true);
            return (Context) m.invoke(null);
        } catch (Throwable t) {
            return null;
        }
    }

    /** 把按键码翻译成人话 */
    static String keyName(Object v) {
        if (!(v instanceof Number)) {
            return "";
        }
        int i = ((Number) v).intValue();
        switch (i) {
            case 4224: return " <KEY_BACK>";
            case 4355: return " <FOCUS_LEFT>";
            case 4356: return " <FOCUS_RIGHT>";
            case 4357: return " <FOCUS_UP>";
            case 4358: return " <FOCUS_DOWN>";
            case 4359: return " <FOCUS_ENTER>";
            case 4192: return " <TOPLEFT>";
            case 4193: return " <TOPRIGHT>";
            case 4194: return " <BOTTOMLEFT>";
            case 4195: return " <BOTTOMRIGHT>";
            case 4160: return " <MEDIA_PLAY>";
            case 4161: return " <MEDIA_NEXT>";
            case 4162: return " <MEDIA_PREVIOUS>";
            case 4163: return " <MEDIA_PAUSE>";
            case 4167: return " <MEDIA_PLAY_PAUSE>";
            case 4176: return " <VOL_UP>";
            case 4177: return " <VOL_DOWN>";
            case 4608: return " <PW_MENU>";
            case 4609: return " <PW_HOME>";
            case 4610: return " <PW_BACK>";
            case 3: return " <DOUBLE_CLICK>";
            case -95: return " <ACTION_SINGLE>";
            case -93: return " <ACTION_LONG_PRESS>";
            case 8: return " <WRC_LEFT_DOWN>";
            case 16: return " <WRC_CENTER>";
            default: return "";
        }
    }

    // ------------------------------------------------------------------ 全景探针

    private static final java.util.ArrayList<String> sPendingInv = new java.util.ArrayList<String>();

    private static void inv(String msg) {
        synchronized (sPendingInv) {
            if (sPendingInv.size() < 60000) {
                sPendingInv.add(msg);
            }
        }
        flushInv();
    }

    /** 把排队的 dump 行批量落盘（一次开文件写一批，比逐行快得多） */
    private static void flushInv() {
        synchronized (sPendingInv) {
            if (sPendingInv.isEmpty()) {
                return;
            }
            if (sSink2 == null) {
                if (sSink == null) {
                    return;
                }
                File parent = sSink.getParentFile();
                if (parent == null) {
                    return;
                }
                sSink2 = new File(parent, "AimaEnhance_classes.txt");
            }
            try {
                FileWriter w = new FileWriter(sSink2, true);
                for (String line : sPendingInv) {
                    w.write(line + "\n");
                }
                w.close();
                sPendingInv.clear();
            } catch (Throwable ignored) {
            }
        }
    }

    private static Object getField(Object target, String name) {
        if (target == null) {
            return null;
        }
        try {
            Class<?> c = target.getClass();
            while (c != null) {
                try {
                    java.lang.reflect.Field f = c.getDeclaredField(name);
                    f.setAccessible(true);
                    return f.get(target);
                } catch (NoSuchFieldException e) {
                    c = c.getSuperclass();
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }

    /** 把 App 所有类名 + 可疑类的字段/方法名 dump 出来 */
    private void dumpClassInventory() {
        ClassLoader cl = sAppCl != null ? sAppCl : AimaModule.class.getClassLoader();
        java.util.LinkedHashSet<String> names = new java.util.LinkedHashSet<>();
        try {
            Object pathList = getField(cl, "pathList");
            Object[] elems = (Object[]) getField(pathList, "dexElements");
            if (elems != null) {
                for (Object el : elems) {
                    Object df = getField(el, "dexFile");
                    if (df == null) {
                        continue;
                    }
                    Method m = df.getClass().getDeclaredMethod("entries");
                    m.setAccessible(true);
                    Object e = m.invoke(df);
                    if (e instanceof java.util.Enumeration) {
                        java.util.Enumeration<?> en = (java.util.Enumeration<?>) e;
                        while (en.hasMoreElements()) {
                            Object o = en.nextElement();
                            if (o instanceof String) {
                                names.add((String) o);
                            }
                        }
                    }
                }
            }
        } catch (Throwable t) {
            probe("dex 枚举失败: " + t);
        }
        probe("全部类名数 = " + names.size());
        inv("# 全部类名数 = " + names.size());

        String[] kws = {"twin", "Twin", "meter", "Meter", "Dash", "dash", "Vehicle", "vehicle",
                "Moto", "moto", "Battery", "battery", "Speed", "speed", "VAN", "Van",
                "Instrument", "instrument", "Odometer", "odometer", "Voltage", "voltage",
                "EVCU", "evcu", "McuManager", "Realtime", "realtime", "Lyric", "lyric",
                "Mileage", "mileage", "Wheel", "wheel", "Motor", "motor",
                "Notify", "Notification", "Playing", "Audio", "Music", "music",
                "Baidu", "bdmap", "BMap", "BdMpa", "Hud", "HUD", "Navi", "navi",
                "Guide", "guide", "Ride", "Bike", "Control", "Lock", "Key"};
        int hit = 0;
        for (String n : names) {
            if (!(n.contains("easyconn") || n.contains("adb") || n.contains("aima")
                    || n.contains("net.carman"))) {
                continue;
            }
            boolean keep = false;
            for (String k : kws) {
                if (n.contains(k)) {
                    keep = true;
                    break;
                }
            }
            if (!keep) {
                continue;
            }
            hit++;
            inv("CLASS " + n + members(n));
        }
        probe("命中可疑类 = " + hit);
        inv("# 命中可疑类 = " + hit);

        int all = 0;
        for (String n : names) {
            if (n.startsWith("net.easyconn.carman") || n.startsWith("net.carman")) {
                all++;
                inv("EC " + n);
            }
        }
        probe("net.easyconn.carman 包类数 = " + all);
    }

    private String members(String name) {
        StringBuilder sb = new StringBuilder();
        try {
            Class<?> c = findAppClass(name);
            if (c == null) {
                return " (load-fail)";
            }
            for (java.lang.reflect.Field f : c.getDeclaredFields()) {
                if (java.lang.reflect.Modifier.isStatic(f.getModifiers())) {
                    continue;
                }
                sb.append(" | ").append(f.getType().getSimpleName()).append(' ').append(f.getName());
            }
            for (Method m : c.getDeclaredMethods()) {
                sb.append(" | ").append(m.getName()).append('/').append(m.getParameterCount());
            }
        } catch (Throwable ignored) {
        }
        return sb.toString();
    }

    private static String describeCall(XposedInterface.Chain chain, String label) {
        StringBuilder sb = new StringBuilder("CALL ").append(label).append('(');
        List<Object> args = chain.getArgs();
        for (int i = 0; i < args.size(); i++) {
            if (i > 0) {
                sb.append(", ");
            }
            sb.append(describe(args.get(i)));
        }
        sb.append(") this=").append(describe(chain.getThisObject()));
        return sb.toString();
    }

    private static String describe(Object o) {
        if (o == null) {
            return "null";
        }
        if (o instanceof String) {
            return '"' + (String) o + '"';
        }
        if (o instanceof Surface) {
            return "Surface@" + hex(o) + " valid=" + ((Surface) o).isValid();
        }
        if (o instanceof Number || o instanceof Boolean) {
            return String.valueOf(o) + keyName(o);
        }
        if (o instanceof Class) {
            return ((Class<?>) o).getName();
        }
        String s = o.getClass().getSimpleName() + "@" + hex(o) + " " + String.valueOf(o);
        return s.length() > 220 ? s.substring(0, 220) + "…" : s;
    }

    private static String hex(Object o) {
        return Integer.toHexString(System.identityHashCode(o));
    }

    private static void info(String msg) {
        Log.i(TAG, msg);
        AimaModule m = sInstance;
        if (m != null) {
            try {
                m.log(Log.INFO, TAG, msg);
            } catch (Throwable ignored) {
            }
        }
    }

    private static void error(String msg, Throwable t) {
        Log.e(TAG, msg, t);
        AimaModule m = sInstance;
        if (m != null) {
            try {
                m.log(Log.ERROR, TAG, msg + " : " + t, t);
            } catch (Throwable ignored) {
            }
        }
    }
}
