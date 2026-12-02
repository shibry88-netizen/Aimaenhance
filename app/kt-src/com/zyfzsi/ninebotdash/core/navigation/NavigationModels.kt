// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.core.navigation

import java.util.Locale
import kotlin.math.abs

enum class NavigationTravelMode(
    val rawValue: String,
    val displayName: String,
    val shortLabel: String
) {
    ELECTROBIKE("electrobike", "电动车骑行", "电动车"),
    BICYCLING("bicycling", "自行车骑行", "自行车");

    companion object {
        fun fromRaw(raw: String?): NavigationTravelMode =
            entries.firstOrNull { it.rawValue == raw } ?: ELECTROBIKE
    }
}

enum class NavigationStatus(val rawValue: String) {
    IDLE("idle"),
    PLANNING("planning"),
    NAVIGATING("navigating"),
    REROUTING("rerouting"),
    ARRIVED("arrived"),
    ERROR("error")
}

enum class NavigationManeuver(val rawValue: String, val shortChineseAction: String) {
    STRAIGHT("straight", "直行"),
    LEFT("left", "左转"),
    RIGHT("right", "右转"),
    SLIGHT_LEFT("slight_left", "左前方"),
    SLIGHT_RIGHT("slight_right", "右前方"),
    SHARP_LEFT("sharp_left", "向左后转"),
    SHARP_RIGHT("sharp_right", "向右后转"),
    U_TURN("u_turn", "掉头"),
    ROUNDABOUT("roundabout", "环岛"),
    ARRIVE("arrive", "到达"),
    UNKNOWN("unknown", "沿路骑行");

    companion object {
        fun fromAmapAction(action: String, assistantAction: String = "", instruction: String = ""): NavigationManeuver {
            val combined = "$action $assistantAction".trim()
            val source = combined.ifEmpty { instruction }
            return when {
                source.contains("到达") || source.contains("目的地") -> ARRIVE
                source.contains("掉头") || source.contains("调头") -> U_TURN
                source.contains("环岛") -> ROUNDABOUT
                source.contains("左后") -> SHARP_LEFT
                source.contains("右后") -> SHARP_RIGHT
                source.contains("向左前方") || source.contains("左前方") || source.contains("靠左") || source.contains("微左") -> SLIGHT_LEFT
                source.contains("向右前方") || source.contains("右前方") || source.contains("靠右") || source.contains("微右") -> SLIGHT_RIGHT
                source.contains("左转") -> LEFT
                source.contains("右转") -> RIGHT
                source.contains("直行") || source.contains("骑行") -> STRAIGHT
                else -> STRAIGHT
            }
        }
    }
}

data class NavigationGeoPoint(
    val latitude: Double,
    val longitude: Double
) {
    val amapLngLatString: String
        get() = String.format(Locale.US, "%.6f,%.6f", longitude, latitude)

    companion object {
        fun parseAmapLngLat(raw: String): NavigationGeoPoint? {
            val parts = raw.trim().split(',')
            if (parts.size != 2) return null
            val lng = parts[0].trim().toDoubleOrNull() ?: return null
            val lat = parts[1].trim().toDoubleOrNull() ?: return null
            if (!lat.isFinite() || !lng.isFinite() || abs(lat) > 90.0 || abs(lng) > 180.0) return null
            return NavigationGeoPoint(latitude = lat, longitude = lng)
        }
    }
}

data class NavigationPOI(
    val id: String,
    val name: String,
    val address: String,
    val district: String,
    val coordinate: NavigationGeoPoint,
    val distanceMeters: Double? = null
) {
    val subtitle: String
        get() {
            val parts = listOf(district, address).filter { it.isNotEmpty() }
            return if (parts.isEmpty()) "目的地" else parts.joinToString(" · ")
        }
}

data class NavigationRouteStep(
    val instruction: String,
    val roadName: String,
    val orientation: String,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val maneuver: NavigationManeuver,
    val rawAction: String,
    val polyline: List<NavigationGeoPoint>
)

data class NavigationRoute(
    val travelMode: NavigationTravelMode,
    val origin: NavigationGeoPoint,
    val destination: NavigationGeoPoint,
    val destinationName: String,
    val totalDistanceMeters: Double,
    val totalDurationSeconds: Double,
    val steps: List<NavigationRouteStep>
)

data class NavigationMapPoint(
    val x: Double,
    val y: Double
)

/**
 * Render-ready immutable navigation HUD state carried inside `TelemetrySnapshot`.
 * Property names strictly match Swift `NavigationHUDState` for `Tools/sync_themes.py`.
 */
data class NavigationHUDState(
    val status: NavigationStatus = NavigationStatus.IDLE,
    val travelMode: NavigationTravelMode = NavigationTravelMode.ELECTROBIKE,
    val destinationName: String = "",
    val maneuver: NavigationManeuver = NavigationManeuver.STRAIGHT,
    val nextTurnDistanceMeters: Double = 0.0,
    val nextRoadName: String = "",
    val instructionText: String = "",
    val remainingDistanceMeters: Double = 0.0,
    val remainingDurationSeconds: Double = 0.0,
    val routeProgress: Double = 0.0,
    val offRouteMeters: Double = 0.0,
    val hasMapBackdrop: Boolean = false,
    val mapBackdropOffsetX: Double = 0.0,
    val mapBackdropOffsetY: Double = 0.0,
    val mapBackdropScale: Double = 1.0,
    val mapBackdropToken: Int = 0,
    val mapHeadingDeg: Double = 0.0,
    val mapScaleMetersPerPx: Double = 1.8,
    val upcomingPoints: List<NavigationMapPoint> = emptyList(),
    val passedPoints: List<NavigationMapPoint> = emptyList(),
    val hasNextTurnPoint: Boolean = false,
    val nextTurnX: Double = 0.0,
    val nextTurnY: Double = 0.0,
    val hasDestPoint: Boolean = false,
    val destX: Double = 0.0,
    val destY: Double = 0.0,
    val isDemoRoute: Boolean = false,
    val simpleMode: Boolean = false
)

object AmapKeyRedactor {
    fun mask(key: String): String {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) return "(未配置)"
        if (trimmed.length <= 8) return "****"
        return "${trimmed.take(4)}****${trimmed.takeLast(4)}"
    }
}
