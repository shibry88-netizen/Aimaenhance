// Copyright (c) 2026 Fancy (zyfzsi) <https://github.com/zyfzsi/NinebotDash>
// SPDX-License-Identifier: GPL-3.0-only
// Licensed under the GNU General Public License v3.0 with additional terms under Section 7 (see NOTICE).

package com.zyfzsi.ninebotdash.renderer

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import com.zyfzsi.ninebotdash.core.stream.NinebotDashboardModel
import com.zyfzsi.ninebotdash.core.telemetry.DashboardTheme
import com.zyfzsi.ninebotdash.core.telemetry.TelemetrySnapshot
import com.zyfzsi.ninebotdash.renderer.generated.PowerFXState
import com.zyfzsi.ninebotdash.renderer.generated.ReactiveThemeState
import com.zyfzsi.ninebotdash.renderer.generated.dispatchGeneratedTheme
import com.zyfzsi.ninebotdash.renderer.generated.drawKeepoutDebugOverlay
import com.zyfzsi.ninebotdash.renderer.generated.drawWeatherAlertBanner
import java.io.ByteArrayOutputStream
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Multi-resolution ARGB_8888 renderer dispatching all 10 cross-platform themes synced
 * from `Sources/NinebotDashCore/Themes/`.
 *
 * Reactive themes draw natively at `screenProfile.width x screenProfile.height` (zero letterboxing);
 * unmigrated legacy themes automatically receive a crisp vector AspectFit viewport transform.
 */
class AndroidDashboardRenderer(private val appContext: Context? = null) {
    companion object {
        const val WIDTH = 848
        const val HEIGHT = 480
        private val ASSET_SUBDIRS = arrayOf("themes")
    }

    private val powerFX = PowerFXState()
    private val reactiveFX = ReactiveThemeState()
    @Volatile
    private var dynamicMapBackdrop: Bitmap? = null
    private val spriteCache = HashMap<String, Bitmap>()
    private val missingSprites = HashSet<String>()
    private var bitmap: Bitmap = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
    private var rawCanvas: Canvas = Canvas(bitmap)
    private val dashCanvas = AndroidDashCanvas(rawCanvas, DashScreenProfile.FIVE_INCH) { name -> loadSprite(name) }
    private val jpegBuffer = ByteArrayOutputStream(65_536)

    fun setDynamicMapBackdrop(bitmap: Bitmap?) {
        dynamicMapBackdrop = bitmap
    }

    private fun loadSprite(name: String): Bitmap? {
        if (name == "__nav_map_backdrop") return dynamicMapBackdrop
        spriteCache[name]?.let { return it }
        if (missingSprites.contains(name)) return null
        val assets = appContext?.assets ?: return null
        for (dir in ASSET_SUBDIRS) {
            val path = "$dir/$name.png"
            val decoded = runCatching {
                assets.open(path).use { stream -> BitmapFactory.decodeStream(stream) }
            }.getOrNull()
            if (decoded != null) {
                spriteCache[name] = decoded
                return decoded
            }
        }
        missingSprites.add(name)
        return null
    }

    private fun ensureBitmapSize(targetW: Int, targetH: Int) {
        if (bitmap.width != targetW || bitmap.height != targetH) {
            bitmap = Bitmap.createBitmap(targetW, targetH, Bitmap.Config.ARGB_8888)
            rawCanvas = Canvas(bitmap)
        }
    }

    /**
     * Renders [snapshot] with [theme] into the internal ARGB_8888 bitmap matching [screenProfile].
     * Callers must finish reading/copying/blitting before the next call to [renderFrame].
     */
    fun renderFrame(
        snapshot: TelemetrySnapshot,
        theme: DashboardTheme,
        screenProfile: DashScreenProfile = DashScreenProfile.FIVE_INCH,
        drawKeepoutGuides: Boolean = false
    ): Bitmap {
        val renderW = max(64, screenProfile.width.roundToInt())
        val renderH = max(64, screenProfile.height.roundToInt())
        ensureBitmapSize(renderW, renderH)

        rawCanvas.drawColor(Color.BLACK)
        dashCanvas.bind(rawCanvas, screenProfile)

        val needsZeehoViewport = screenProfile.id == DashScreenProfile.ZEEHO_SIX_TWO_INCH.id
        val needsLegacyViewport = !needsZeehoViewport && !theme.capabilities.isReactiveLayout && (renderW != WIDTH || renderH != HEIGHT)
        if (needsZeehoViewport) {
            // Render themes in their native 16:9 reference coordinate space (848x480 with 48px top bar
            // cropped away since ZEEHO 6.2" draws its own native top/bottom bars outside the 1024x480
            // video window), then isotropically vector-scale the 848x432 active workspace to 942x480
            // centered inside 1024x480. Preserves exact 1:1 proportions without editing theme layouts.
            val srcW = WIDTH.toDouble()
            val srcH = HEIGHT.toDouble()
            val cropTop = 48.0
            val activeH = srcH - cropTop
            val s = kotlin.math.min(renderW.toDouble() / srcW, renderH.toDouble() / activeH)
            val fitW = srcW * s
            val fitH = activeH * s
            val dx = (renderW.toDouble() - fitW) * 0.5
            val dy = (renderH.toDouble() - fitH) * 0.5
            val virtualProfile = DashScreenProfile(
                id = screenProfile.id,
                displayName = screenProfile.displayName,
                width = srcW,
                height = srcH,
                physicalInches = screenProfile.physicalInches,
                topInset = cropTop,
                floatingAnchor = KeepoutAnchor.NONE,
                floatingKeepout = null,
                brand = screenProfile.brand,
                screenSize = screenProfile.screenSize
            )
            dashCanvas.save()
            dashCanvas.clipRect(DashRect(dx, dy, fitW, fitH))
            dashCanvas.translate(dx, dy - cropTop * s)
            dashCanvas.scale(s, s)
            dashCanvas.screen = virtualProfile
        } else if (needsLegacyViewport) {
            val fit = NinebotDashboardModel.aspectFitRect(WIDTH, HEIGHT, renderW, renderH)
            val s = fit.width.toDouble() / WIDTH.toDouble()
            dashCanvas.save()
            dashCanvas.clipRect(DashRect(fit.x.toDouble(), fit.y.toDouble(), fit.width.toDouble(), fit.height.toDouble()))
            dashCanvas.translate(fit.x.toDouble(), fit.y.toDouble())
            dashCanvas.scale(s, s)
            dashCanvas.screen = DashScreenProfile.FIVE_INCH
        }

        dispatchGeneratedTheme(theme, dashCanvas, powerFX, reactiveFX, snapshot)
        // Shared rain alert strip on top of every theme (Spec §3.4).
        drawWeatherAlertBanner(dashCanvas, snapshot)

        if (needsZeehoViewport || needsLegacyViewport) {
            dashCanvas.restore()
            dashCanvas.screen = screenProfile
        }

        if (drawKeepoutGuides) {
            drawKeepoutDebugOverlay(dashCanvas)
        }
        return bitmap
    }

    /**
     * Renders into a freshly allocated Bitmap matching [screenProfile] (safe for independent ownership / snapshots).
     */
    fun renderStandaloneBitmap(
        snapshot: TelemetrySnapshot,
        theme: DashboardTheme,
        screenProfile: DashScreenProfile = DashScreenProfile.FIVE_INCH,
        drawKeepoutGuides: Boolean = false
    ): Bitmap {
        renderFrame(snapshot, theme, screenProfile, drawKeepoutGuides)
        return bitmap.copy(Bitmap.Config.ARGB_8888, false)
    }

    /**
     * Encodes the given [bmp] to JPEG bytes for HTTP MJPEG live preview & snapshot downloads.
     */
    fun encodeJpeg(bmp: Bitmap = bitmap, quality: Int = 82): ByteArray {
        jpegBuffer.reset()
        bmp.compress(Bitmap.CompressFormat.JPEG, quality.coerceIn(30, 100), jpegBuffer)
        return jpegBuffer.toByteArray()
    }
}
