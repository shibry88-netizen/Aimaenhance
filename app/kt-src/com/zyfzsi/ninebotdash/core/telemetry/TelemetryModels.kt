// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.telemetry

import com.zyfzsi.ninebotdash.core.battery.BatterySourceKind
import com.zyfzsi.ninebotdash.core.navigation.NavigationHUDState
import java.util.Locale
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Active primary speed/telemetry source feeding the dashboard. */
enum class TelemetrySource(val rawValue: String, val shortLabel: String) {
    DEMO("demo", "模拟"),
    GPS_IMU("gps_imu", "GPS"),
    VEHICLE_BLE("vehicle_ble", "BLE"),
    EXTERNAL_CONTROLLER("external_controller", "外控");

    val isDirectBLE: Boolean
        get() = this == VEHICLE_BLE || this == EXTERNAL_CONTROLLER

    companion object {
        fun fromRaw(raw: String?): TelemetrySource? = entries.firstOrNull { it.rawValue == raw }
    }
}

/** Distribution source tier of a registered [DashboardTheme]. */
enum class ThemeTier(val rawValue: String, val displayName: String, val shortBadge: String) {
    OFFICIAL("official", "官方内置", "官方"),
    COMMUNITY("community", "社区主题", "社区")
}

/** Extensible vehicle dashboard brand identifiers for explicit theme compatibility declarations. */
enum class DashboardBrand(
    val rawValue: String,
    val displayName: String,
    val isCastingSupported: Boolean
) {
    NINEBOT("ninebot", "九号", true),
    ZEEHO("zeeho", "极核", true);

    val badgeLabel: String
        get() = if (isCastingSupported) displayName else "${displayName}（预适配）"
}

/** Extensible physical screen size classes for explicit theme compatibility declarations. */
enum class DashboardScreenSize(
    val rawValue: String,
    val displayName: String,
    val shortLabel: String
) {
    FOUR_THREE_INCH("4.3inch", "4.3 寸", "4.3\""),
    FIVE_INCH("5inch", "5 寸", "5\""),
    SIX_TWO_INCH("6.2inch", "6.2 寸", "6.2\""),
    SEVEN_INCH("7inch", "7 寸", "7\"")
}

/** Explicit brand & screen-size compatibility matrix advertised by each [DashboardTheme]. */
data class ThemeCompatibility(
    val brands: List<DashboardBrand> = DashboardBrand.entries,
    val screens: List<DashboardScreenSize> = DashboardScreenSize.entries,
    val supportsAllBrands: Boolean = true,
    val supportsAllScreens: Boolean = true
) {
    fun supports(brand: DashboardBrand): Boolean =
        supportsAllBrands || brands.contains(brand)

    fun supports(screen: DashboardScreenSize): Boolean =
        supportsAllScreens || screens.contains(screen)

    fun supports(model: com.zyfzsi.ninebotdash.core.stream.NinebotDashboardModel): Boolean =
        supports(model.brand) && supports(model.screenSize)

    val compactBrandsSummary: String
        get() = if (supportsAllBrands) {
            "全品牌（${DashboardBrand.entries.joinToString("/") { it.displayName }}等）"
        } else {
            brands.joinToString(" · ") { it.badgeLabel }
        }

    val compactScreensSummary: String
        get() {
            val list = screens.joinToString(" / ") { it.shortLabel }
            return if (supportsAllScreens) "$list 全尺寸" else list
        }
}

/** Declarative runtime capabilities advertised by each [DashboardTheme]. */
data class ThemeCapabilities(
    val isReactiveLayout: Boolean = false,
    val supportsNavigation: Boolean = false,
    val usesMapBackdrop: Boolean = false,
    val isContinuousDynamic: Boolean = false
)

// NOTE: `DashboardTheme` is auto-generated in `GeneratedThemeRegistry.kt` by `Tools/sync_themes.py`.

/** Factory Ninebot TPMS (`0x04:0x8A`, 10-byte M5 P layout) front/rear tire pressure & temperature snapshot. */
data class TirePressureReading(
    val frontPressureBar: Double? = null,
    val frontTemperatureC: Double? = null,
    val rearPressureBar: Double? = null,
    val rearTemperatureC: Double? = null,
    val isSamplePreview: Boolean = false
) {
    val hasSamples: Boolean
        get() = frontPressureBar != null || frontTemperatureC != null ||
            rearPressureBar != null || rearTemperatureC != null

    companion object {
        const val PAYLOAD_LENGTH = 10
        val SAMPLE_PREVIEW = TirePressureReading(
            frontPressureBar = 2.4,
            frontTemperatureC = 25.0,
            rearPressureBar = 2.6,
            rearTemperatureC = 30.0,
            isSamplePreview = true
        )

        /**
         * Decodes a 10-byte `rTirePressureRealTimeInfo` payload from BLE board `0x04` register `0x8A`.
         * Each word stores rear in the low byte and front in the high byte; `0` means no sensor sample.
         */
        fun decode(payload: ByteArray): TirePressureReading? {
            if (payload.size < PAYLOAD_LENGTH) return null
            fun sample(idx: Int): Double? {
                val v = payload[idx].toInt() and 0xFF
                return if (v == 0) null else v.toDouble()
            }
            return TirePressureReading(
                frontPressureBar = sample(3)?.let { it / 50.0 },
                frontTemperatureC = sample(5)?.let { it - 40.0 },
                rearPressureBar = sample(2)?.let { it / 50.0 },
                rearTemperatureC = sample(4)?.let { it - 40.0 },
                isSamplePreview = false
            )
        }
    }
}

/** Range register preference on authenticated Ninebot V2 vehicles (`0x25` standard vs `0xAF` precise). */
enum class NinebotRangeMode(val rawValue: String, val displayName: String, val shortLabel: String) {
    STANDARD("standard", "常规续航 (0x25)", "常规"),
    PRECISE("precise", "精准续航 (0xAF)", "精准");

    companion object {
        fun fromRaw(raw: String?): NinebotRangeMode =
            entries.firstOrNull { it.rawValue == raw } ?: STANDARD
    }
}

/**
 * Amap weather + rain alert (Spec §5.2). Empty (`hasData == false`, `rainAlert == 0`) until the rider
 * has an Amap Key and a GPS fix. Exact twin of Swift `WeatherReading`.
 *
 * - `rainAlert`: 0 = none, 1 = rain expected later today, 2 = raining now.
 * - `alertSinceSec`: `snapshotClockSec` value when the current alert level/wording first appeared.
 */
data class WeatherReading(
    val conditionText: String = "",
    val temperatureC: Double? = null,
    val rainAlert: Int = 0,
    val alertText: String = "",
    val alertSinceSec: Double = 0.0
) {
    val hasData: Boolean
        get() = conditionText.isNotEmpty() || temperatureC != null

    /**
     * True while the shared rain banner is on screen or fading (same window as
     * `weatherAlertBannerAlpha` in `Themes/WeatherAlertBanner.swift`), so the frame gate keeps a
     * smooth cadence at a standstill. [clockSec] is the snapshot clock (epoch seconds on Android).
     */
    fun bannerActive(clockSec: Double): Boolean {
        if (rainAlert <= 0 || alertSinceSec <= 0.0 || alertText.isEmpty()) return false
        val age = clockSec - alertSinceSec
        if (age < 0.0) return false
        return age % BANNER_REPEAT_SEC < BANNER_SHOW_SEC + 0.5
    }

    companion object {
        const val ALERT_NONE = 0
        const val ALERT_RAIN_LATER = 1
        const val ALERT_RAINING_NOW = 2
        /** Keep in sync with `weatherBannerShowSec` / `weatherBannerRepeatSec` (Spec §3.4). */
        const val BANNER_SHOW_SEC = 12.0
        const val BANNER_REPEAT_SEC = 600.0
    }
}

/** Immutable telemetry frame consumed by the offscreen renderer. */
data class TelemetrySnapshot(
    val speedKmh: Double = 0.0,
    val maxSpeedKmh: Double = 0.0,
    val avgSpeedKmh: Double = 0.0,
    val tripDistanceKm: Double = 0.0,
    val tripDurationSec: Double = 0.0,
    val altitudeMeters: Double = 0.0,
    val headingDegrees: Double = 0.0,
    val gpsAccuracyMeters: Double = -1.0,
    val hasGPSFix: Boolean = false,
    val leanAngleDeg: Double = 0.0,
    val maxLeftLeanDeg: Double = 0.0,
    val maxRightLeanDeg: Double = 0.0,
    val longitudinalG: Double = 0.0,
    val telemetrySource: TelemetrySource = TelemetrySource.GPS_IMU,
    val vehiclePowerWatts: Double? = null,
    val peakPowerWatts: Double = 0.0,
    val peakRegenWatts: Double = 0.0,
    val vehicleBatteryPercent: Int? = null,
    val vehicleBatteryVoltage: Double? = null,
    val batterySourceKind: BatterySourceKind = BatterySourceKind.NONE,
    val batteryNominalVoltage: Int? = null,
    val batteryIsEstimated: Boolean = false,
    val vehicleRangeKm: Double? = null,
    val vehicleMainPowerOn: Boolean? = null,
    val bleConnected: Boolean = false,
    val batteryLevel: Double = -1.0,
    val isCharging: Boolean = false,
    val speedHistory: List<Double> = emptyList(),
    val timestampMs: Long = System.currentTimeMillis(),
    val isSimulated: Boolean = false,
    val dashboardConnected: Boolean = false,
    val maxScaleKmh: Double = 80.0,
    val navigation: NavigationHUDState? = null,
    val tirePressure: TirePressureReading = TirePressureReading(),
    val vehicleTripDistanceKm: Double? = null,
    val vehicleRunningTimeSec: Double? = null,
    val weather: WeatherReading = WeatherReading()
) {
    val displayedTripDistanceKm: Double
        get() = if (!isSimulated && vehicleTripDistanceKm != null) max(0.0, vehicleTripDistanceKm) else max(0.0, tripDistanceKm)

    val usesVehicleTripDistance: Boolean
        get() = !isSimulated && vehicleTripDistanceKm != null

    val displayedTripDurationSec: Double
        get() = if (!isSimulated && vehicleRunningTimeSec != null) max(0.0, vehicleRunningTimeSec) else max(0.0, tripDurationSec)

    val usesVehicleRunningTime: Boolean
        get() = !isSimulated && vehicleRunningTimeSec != null

    val rideDurationLabel: String
        get() = if (usesVehicleRunningTime) "运行时长" else "骑行时长"

    val compassLabel: String
        get() {
            val normalized = ((headingDegrees % 360.0) + 360.0) % 360.0
            val dirs = arrayOf("N", "NE", "E", "SE", "S", "SW", "W", "NW")
            val idx = ((normalized + 22.5) / 45.0).toInt() % 8
            return dirs[idx]
        }

    val formattedDuration: String
        get() {
            val total = max(0, displayedTripDurationSec.toInt())
            val hours = total / 3600
            val minutes = (total % 3600) / 60
            val seconds = total % 60
            return if (hours > 0) {
                String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
            } else {
                String.format(Locale.US, "%02d:%02d", minutes, seconds)
            }
        }

    companion object {
        fun formatPower(watts: Double?, compact: Boolean = false): String {
            if (watts == null) return if (compact) "--" else "-- W"
            val rounded = watts.roundToInt()
            return if (abs(rounded) >= 1000) {
                val kw = rounded / 1000.0
                if (compact) String.format(Locale.US, "%.1fkW", kw)
                else String.format(Locale.US, "%.1f kW", kw)
            } else {
                if (compact) "${rounded}W" else "$rounded W"
            }
        }
    }
}
