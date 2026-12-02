// AimaThemePack — 把 NinebotDash 的 FluxCluster 主题渲染层封装成给 AimaEnhance（Java）调用的独立入口。
// 依赖上游 NinebotDash (https://github.com/zyfzsi/NinebotDash, GPL-3.0-only + NOTICE §7)。
// 本文件为桥接适配层，沿用 GPL-3.0-only 授权。
package com.aima.themepack

import android.graphics.Bitmap
import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.navigation.NavigationHUDState
import com.zyfzsi.ninebotdash.core.navigation.NavigationManeuver
import com.zyfzsi.ninebotdash.core.navigation.NavigationStatus
import com.zyfzsi.ninebotdash.core.navigation.NavigationTravelMode
import com.zyfzsi.ninebotdash.core.telemetry.DashboardScreenSize
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySource
import com.zyfzsi.ninebotdash.core.telemetry.TirePressureReading
import com.zyfzsi.ninebotdash.renderer.AndroidDashboardRenderer
import com.zyfzsi.ninebotdash.renderer.DashScreenProfile

/**
 * 面向爱玛黑翼 S360 的仪表主题渲染包。
 *
 * 上游 FluxCluster 引擎只负责"把一份 [TelemetrySnapshot] 画成 Bitmap"，
 * 不碰 BLE / Wi-Fi / 车辆协议。AimaEnhance 只需把 DataHub 里的真数据
 * 通过 [Inputs] 喂进来，即可在投屏虚拟屏上显示任意一套上游主题。
 */
class AimaThemePack private constructor(
    private val renderer: AndroidDashboardRenderer,
    private val screen: DashScreenProfile
) {
    /** 可供 Java 侧逐字段填写的输入数据（均为可空/默认值，缺数据即显示 --，不编假值）。 */
    data class Inputs(
        var speedKmh: Double = 0.0,
        var maxSpeedKmh: Double = 0.0,
        var avgSpeedKmh: Double = 0.0,
        var tripDistanceKm: Double = 0.0,
        var tripDurationSec: Double = 0.0,
        var headingDegrees: Double = 0.0,
        var hasGPSFix: Boolean = true,
        var longitudinalG: Double = 0.0,
        /** 车速来源：0=GPS(默认) 1=车辆BLE 2=外控 */
        var sourceKind: Int = 0,
        /** 实时功率(W)；null 时主题自动切到 ±G 显示 */
        var powerWatts: Double? = null,
        var peakPowerWatts: Double = 0.0,
        var peakRegenWatts: Double = 0.0,
        /** 电量百分比 0..100；null = 不显示 */
        var batteryPercent: Int? = null,
        var batteryVoltage: Double? = null,
        var batteryNominalVoltage: Int? = 72,
        var batterySourceKind: Int = 0,
        var rangeKm: Double? = null,
        var speedHistory: List<Double> = emptyList(),
        var timestampMs: Long = System.currentTimeMillis(),
        // 导航（可选，来自 AimaEnhance 的 MirrorNaviViewController / PacketNavigate）
        var navActive: Boolean = false,
        var navManeuver: Int = 0,
        var navNextTurnMeters: Double = 0.0,
        var navNextRoad: String = "",
        var navDestination: String = "",
        var navRemainingMeters: Double = 0.0,
        var navRemainingSeconds: Double = 0.0,
        var navInstruction: String = "",
        var navSimpleMode: Boolean = false,
        // 胎压（可选，bar/°C）
        var tireFrontBar: Double? = null,
        var tireFrontC: Double? = null,
        var tireRearBar: Double? = null,
        var tireRearC: Double? = null
    )

    companion object {
        /** 爱玛黑翼 S360：5 寸 TFT，投屏虚拟屏 1024×400 @212dpi，无触控。 */
        @JvmField
        val AIMA_S360: DashScreenProfile = DashScreenProfile(
            id = "aima_s360",
            displayName = "爱玛黑翼 S360 (1024×400)",
            width = 1024.0,
            height = 400.0,
            physicalInches = 5.0,
            topInset = 0.0,
            bottomInset = 0.0,
            floatingAnchor = com.zyfzsi.ninebotdash.renderer.KeepoutAnchor.NONE,
            floatingKeepout = null,
            brand = null,       // 走 supportsAllBrands，所有主题都可用
            screenSize = null   // 走 supportsAllScreens
        )

        @JvmStatic
        fun create(): AimaThemePack = create(AIMA_S360)

        @JvmStatic
        fun create(screen: DashScreenProfile): AimaThemePack =
            AimaThemePack(AndroidDashboardRenderer(), screen)

        /** 14 套主题的稳定 id 列表（供 App 侧做选择器）。 */
        @JvmField
        val THEME_IDS: Array<String> = arrayOf(
            "cyber", "track", "daylight", "motosport", "hyper", "blade",
            "kinetik", "cockpit", "navhud", "warp", "apex", "moon",
            "pocketarcade", "lightdots"
        )

        @JvmField
        val THEME_NAMES: Array<String> = arrayOf(
            "运动霓虹", "赛道遥测", "极简高亮", "Moto Sport", "超维引擎", "锋线竞速",
            "动能竞速", "超跑座舱", "战机导航", "曲速穿梭", "钛曜巨盘", "月球",
            "掌上街机", "光点"
        )

        /** 把 id 解析为上游枚举；未知 id 回落到 cyber。 */
        @JvmStatic
        fun themeOf(id: String?): DashboardTheme =
            DashboardTheme.fromRaw(id) ?: DashboardTheme.CYBER_SPORT
    }

    /**
     * 把输入数据渲染成 1024×400 的 ARGB_8888 Bitmap。
     * 调用方拿到的 bitmap 可直接在自己的 Canvas 上 drawBitmap 到投屏 View。
     */
    @JvmOverloads
    fun render(inputs: Inputs, themeId: String?, drawKeepoutGuides: Boolean = false): Bitmap {
        val theme = themeOf(themeId)
        return renderer.renderFrame(buildSnapshot(inputs), theme, screen, drawKeepoutGuides)
    }

    /** 用上游枚举直接渲染（Java 侧可缓存枚举避免每次解析 id）。 */
    @JvmOverloads
    fun renderWithTheme(inputs: Inputs, theme: DashboardTheme, drawKeepoutGuides: Boolean = false): Bitmap =
        renderer.renderFrame(buildSnapshot(inputs), theme, screen, drawKeepoutGuides)

    /** 可选：把导航底图（AimaEnhance 框选出的百度地图 Bitmap）注入，供 navhud 等主题融合显示。 */
    fun setMapBackdrop(bitmap: Bitmap?) {
        renderer.setDynamicMapBackdrop(bitmap)
    }

    private fun buildSnapshot(i: Inputs): TelemetrySnapshot {
        val source = when (i.sourceKind) {
            1 -> TelemetrySource.VEHICLE_BLE
            2 -> TelemetrySource.EXTERNAL_CONTROLLER
            else -> TelemetrySource.GPS_IMU
        }
        val batteryKind = when (i.batterySourceKind) {
            1 -> BatterySourceKind.VEHICLE_BLE
            2 -> BatterySourceKind.SMART_BMS
            3 -> BatterySourceKind.XIAOHA_BLE
            4 -> BatterySourceKind.VOLTAGE_ESTIMATED
            else -> BatterySourceKind.NONE
        }
        val nav = if (i.navActive) {
            NavigationHUDState(
                status = NavigationStatus.NAVIGATING,
                travelMode = NavigationTravelMode.ELECTROBIKE,
                destinationName = i.navDestination,
                maneuver = navManeuver(i.navManeuver),
                nextTurnDistanceMeters = i.navNextTurnMeters,
                nextRoadName = i.navNextRoad,
                instructionText = i.navInstruction,
                remainingDistanceMeters = i.navRemainingMeters,
                remainingDurationSeconds = i.navRemainingSeconds,
                simpleMode = i.navSimpleMode,
                hasMapBackdrop = true
            )
        } else null
        return TelemetrySnapshot(
            speedKmh = i.speedKmh,
            maxSpeedKmh = i.maxSpeedKmh,
            avgSpeedKmh = i.avgSpeedKmh,
            tripDistanceKm = i.tripDistanceKm,
            tripDurationSec = i.tripDurationSec,
            headingDegrees = i.headingDegrees,
            hasGPSFix = i.hasGPSFix,
            longitudinalG = i.longitudinalG,
            telemetrySource = source,
            vehiclePowerWatts = i.powerWatts,
            peakPowerWatts = i.peakPowerWatts,
            peakRegenWatts = i.peakRegenWatts,
            vehicleBatteryPercent = i.batteryPercent,
            vehicleBatteryVoltage = i.batteryVoltage,
            batteryNominalVoltage = i.batteryNominalVoltage,
            batterySourceKind = batteryKind,
            vehicleRangeKm = i.rangeKm,
            speedHistory = i.speedHistory,
            timestampMs = i.timestampMs,
            navigation = nav,
            tirePressure = TirePressureReading(
                frontPressureBar = i.tireFrontBar,
                frontTemperatureC = i.tireFrontC,
                rearPressureBar = i.tireRearBar,
                rearTemperatureC = i.tireRearC
            )
        )
    }

    private fun navManeuver(v: Int): NavigationManeuver = when (v) {
        1 -> NavigationManeuver.LEFT
        2 -> NavigationManeuver.RIGHT
        3 -> NavigationManeuver.SLIGHT_LEFT
        4 -> NavigationManeuver.SLIGHT_RIGHT
        5 -> NavigationManeuver.SHARP_LEFT
        6 -> NavigationManeuver.SHARP_RIGHT
        7 -> NavigationManeuver.U_TURN
        8 -> NavigationManeuver.ROUNDABOUT
        9 -> NavigationManeuver.ARRIVE
        else -> NavigationManeuver.STRAIGHT
    }
}
