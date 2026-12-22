package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.annotation.DrawableRes
import com.example.R
import com.example.data.MapStylePreset
import com.example.data.PuigDemGrid
import com.example.data.SamplePuigCampana
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.tan

/**
 * Renderizador 3D real offline para Puig Campana (y mapas normal/topo).
 * Usa raymarching por columnas de altura (sin drawBitmapMesh ni WebView/Mapbox)
 * con inScaled=false para evitar bitmaps gigantes o pantallas negras en emuladores.
 */
class PuigCampanaMapAssets(
    val width: Int,
    val height: Int,
    val pixels: IntArray,
    val bitmap: Bitmap,
    val demGrid: PuigDemGrid?,
    val mapStyle: MapStylePreset,
) {
    val worldW: Float = 1024f
    val worldH: Float = 768f
    private val texScaleX: Float = (width - 1f) / (worldW - 1f)
    private val texScaleY: Float = (height - 1f) / (worldH - 1f)

    private val mercTop = latToMercatorY(SamplePuigCampana.MAP_MAX_LAT)
    private val mercBottom = latToMercatorY(SamplePuigCampana.MAP_MIN_LAT)

    fun toMapX(lon: Double): Float {
        val u = ((lon - SamplePuigCampana.MAP_MIN_LON) /
            (SamplePuigCampana.MAP_MAX_LON - SamplePuigCampana.MAP_MIN_LON)).toFloat()
        return u * (worldW - 1f)
    }

    fun toMapY(lat: Double): Float {
        val v = ((mercTop - latToMercatorY(lat)) / (mercTop - mercBottom)).toFloat()
        return v * (worldH - 1f)
    }

    fun worldToTexScaleX(): Float = texScaleX
    fun worldToTexScaleY(): Float = texScaleY

    fun sampleElevationMeters(lat: Double, lon: Double): Float {
        return demGrid?.sampleElevationMeters(lat, lon) ?: 500f
    }

    fun sampleElevationAtMapXY(mx: Float, my: Float): Float = sampleDemAtMapXY(mx, my)

    private fun sampleDemAtMapXY(mx: Float, my: Float): Float {
        val grid = demGrid ?: return 500f
        val u = (mx / (worldW - 1f)).coerceIn(0f, 1f)
        val v = (my / (worldH - 1f)).coerceIn(0f, 1f)
        val fxAll = u * grid.cols
        val fyAll = v * grid.rows
        val ix = fxAll.toInt().coerceIn(0, grid.cols - 1)
        val iy = fyAll.toInt().coerceIn(0, grid.rows - 1)
        val fx = fxAll - ix
        val fy = fyAll - iy
        val e00 = grid.heightAtVertex(ix, iy)
        val e10 = grid.heightAtVertex(ix + 1, iy)
        val e01 = grid.heightAtVertex(ix, iy + 1)
        val e11 = grid.heightAtVertex(ix + 1, iy + 1)
        return (e00 * (1f - fx) + e10 * fx) * (1f - fy) + (e01 * (1f - fx) + e11 * fx) * fy
    }

    private fun samplePixelBilinear(mx: Float, my: Float): Int {
        val tx = (mx * texScaleX).coerceIn(0f, (width - 1.001f))
        val ty = (my * texScaleY).coerceIn(0f, (height - 1.001f))
        val x0 = tx.toInt()
        val y0 = ty.toInt()
        val x1 = min(x0 + 1, width - 1)
        val y1 = min(y0 + 1, height - 1)
        val fx = tx - x0
        val fy = ty - y0
        val row0 = y0 * width
        val row1 = y1 * width
        val c00 = pixels[row0 + x0]
        val c10 = pixels[row0 + x1]
        val c01 = pixels[row1 + x0]
        val c11 = pixels[row1 + x1]

        val w00 = (1f - fx) * (1f - fy)
        val w10 = fx * (1f - fy)
        val w01 = (1f - fx) * fy
        val w11 = fx * fy

        val r = (((c00 shr 16) and 0xFF) * w00 + ((c10 shr 16) and 0xFF) * w10 +
            ((c01 shr 16) and 0xFF) * w01 + ((c11 shr 16) and 0xFF) * w11).toInt()
        val g = (((c00 shr 8) and 0xFF) * w00 + ((c10 shr 8) and 0xFF) * w10 +
            ((c01 shr 8) and 0xFF) * w01 + ((c11 shr 8) and 0xFF) * w11).toInt()
        val b = ((c00 and 0xFF) * w00 + (c10 and 0xFF) * w10 +
            (c01 and 0xFF) * w01 + (c11 and 0xFF) * w11).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    /**
     * Renderiza el relieve 3D real en [outBitmap] con cámara detrás de ([focusX], [focusY])
     * mirando hacia [headingRad] (heading-up: el sentido de avance siempre apunta arriba).
     */
    fun renderTerrainFrame(
        outBitmap: Bitmap,
        frameBuf: IntArray,
        yBuffer: IntArray,
        camX: Float,
        camY: Float,
        camZ: Float,
        headingRad: Float,
        horizonRatio: Float,
        fovScale: Float,
        zScale: Float,
    ) {
        val w = outBitmap.width
        val h = outBitmap.height
        val fwdX = cos(headingRad)
        val fwdY = sin(headingRad)
        val rightX = -fwdY
        val rightY = fwdX
        val horizonY = h * horizonRatio

        val isDark = mapStyle == MapStylePreset.DARK
        val isSatellite = mapStyle == MapStylePreset.SATELLITE
        val skyTop = when {
            isDark -> 0xFF04070E.toInt()
            isSatellite -> 0xFF0A1D37.toInt()
            else -> 0xFF0E293B.toInt()
        }
        val skyMid = when {
            isDark -> 0xFF0E1729.toInt()
            isSatellite -> 0xFF285991.toInt()
            else -> 0xFF2B6075.toInt()
        }
        val horizonCol = when {
            isDark -> 0xFF1F2B42.toInt()
            isSatellite -> 0xFF9AC2E2.toInt()
            else -> 0xFFA4CBD3.toInt()
        }
        val lowCol = when {
            isDark -> 0xFF111827.toInt()
            isSatellite -> 0xFF5D83A5.toInt()
            else -> 0xFF6B9BA6.toInt()
        }

        val skyBlendH = horizonY + h * 0.14f
        for (y in 0 until h) {
            val skyC = if (y < skyBlendH) {
                val t = (y / skyBlendH).coerceIn(0f, 1f)
                if (t < 0.55f) lerpColor(skyTop, skyMid, t / 0.55f)
                else lerpColor(skyMid, horizonCol, (t - 0.55f) / 0.45f)
            } else {
                val t = ((y - skyBlendH) / (h * 0.22f)).coerceIn(0f, 1f)
                lerpColor(horizonCol, lowCol, t)
            }
            val row = y * w
            for (x in 0 until w) frameBuf[row + x] = skyC
        }
        for (x in 0 until w) yBuffer[x] = h

        val halfW = w * 0.5f
        val maxDist = 1080f
        var d = 32f
        val wLimit = worldW - 2f
        val hLimit = worldH - 2f
        while (d < maxDist) {
            val zStep = max(1.6f, d * 0.0085f)
            val baseLeftX = camX + fwdX * d - rightX * (d * halfW / fovScale)
            val baseLeftY = camY + fwdY * d - rightY * (d * halfW / fovScale)
            val stepX = rightX * d / fovScale
            val stepY = rightY * d / fovScale
            val fog = ((d - 420f) / 640f).coerceIn(0f, 0.88f)
            val invD = fovScale / d
            val useBilinear = d < 420f

            for (sx in 0 until w) {
                val wx = baseLeftX + stepX * sx
                val wy = baseLeftY + stepY * sx
                val sy: Int
                val col: Int
                if (wx >= 1f && wx < wLimit && wy >= 1f && wy < hLimit) {
                    val ele = sampleDemAtMapXY(wx, wy)
                    val worldZ = ele * zScale
                    sy = (horizonY + (camZ - worldZ) * invD).toInt()
                    val tex = if (useBilinear) {
                        samplePixelBilinear(wx, wy)
                    } else {
                        val ix = (wx * texScaleX).toInt().coerceIn(0, width - 1)
                        val iy = (wy * texScaleY).toInt().coerceIn(0, height - 1)
                        pixels[iy * width + ix]
                    }
                    col = if (fog > 0.01f) lerpColor(tex, horizonCol, fog) else tex
                } else {
                    sy = (horizonY + (camZ - 140f * zScale) * invD).toInt()
                    col = horizonCol
                }
                val top = max(0, sy)
                val bot = yBuffer[sx]
                if (top < bot) {
                    var off = top * w + sx
                    for (py in top until bot) {
                        frameBuf[off] = col
                        off += w
                    }
                    yBuffer[sx] = top
                }
            }
            d += zStep
        }

        outBitmap.setPixels(frameBuf, 0, w, 0, 0, w, h)
    }

    /**
     * Proyecta una coordenada de mapa (mx, my, eleM) a coordenadas de pantalla (0..screenW, 0..screenH),
     * replicando exactamente el reescalado de [bufW]x[bufH] -> [screenW]x[screenH] de drawBitmap.
     */
    fun projectToScreen(
        mx: Float,
        my: Float,
        eleM: Float,
        camX: Float,
        camY: Float,
        camZ: Float,
        headingRad: Float,
        horizonRatio: Float,
        fovScaleRatio: Float,
        zScale: Float,
        bufW: Int,
        bufH: Int,
        screenW: Float,
        screenH: Float,
    ): Pair<Float, Float>? {
        val fwdX = cos(headingRad)
        val fwdY = sin(headingRad)
        val rightX = -fwdY
        val rightY = fwdX
        val dx = mx - camX
        val dy = my - camY
        val depth = dx * fwdX + dy * fwdY
        if (depth < 8f) return null
        val side = dx * rightX + dy * rightY
        val fovBuf = bufW * fovScaleRatio
        val bx = bufW * 0.5f + (side / depth) * fovBuf
        val by = bufH * horizonRatio + ((camZ - eleM * zScale) / depth) * fovBuf
        val sx = bx * (screenW / bufW.toFloat())
        val sy = by * (screenH / bufH.toFloat())
        return sx to sy
    }

    private fun lerpColor(c1: Int, c2: Int, t: Float): Int {
        val ct = t.coerceIn(0f, 1f)
        val r1 = (c1 shr 16) and 0xFF
        val g1 = (c1 shr 8) and 0xFF
        val b1 = c1 and 0xFF
        val r2 = (c2 shr 16) and 0xFF
        val g2 = (c2 shr 8) and 0xFF
        val b2 = c2 and 0xFF
        val r = (r1 + (r2 - r1) * ct).toInt()
        val g = (g1 + (g2 - g1) * ct).toInt()
        val b = (b1 + (b2 - b1) * ct).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }

    companion object {
        private fun latToMercatorY(latDeg: Double): Double {
            val rad = Math.toRadians(latDeg.coerceIn(-85.0511, 85.0511))
            return ln(tan(Math.PI / 4.0 + rad / 2.0))
        }

        fun load(context: Context, mapStyle: MapStylePreset, demGrid: PuigDemGrid?): PuigCampanaMapAssets? {
            @DrawableRes val resId = when (mapStyle) {
                MapStylePreset.NORMAL -> R.drawable.map_puig_campana_normal
                MapStylePreset.SATELLITE, MapStylePreset.PNOA_FLYOVER -> R.drawable.map_puig_campana_satelite
                MapStylePreset.OUTDOORS, MapStylePreset.DARK -> R.drawable.map_puig_campana_relieve
            }
            return runCatching {
                val opts = BitmapFactory.Options().apply {
                    // CRÍTICO: evita que Android multiplique 1024x768 por la densidad (p. ej. 4096x3072 = 50 MB).
                    inScaled = false
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                val bmp = BitmapFactory.decodeResource(context.resources, resId, opts) ?: return null
                val w = bmp.width
                val h = bmp.height
                val px = IntArray(w * h)
                bmp.getPixels(px, 0, w, 0, 0, w, h)
                if (mapStyle == MapStylePreset.DARK) {
                    for (i in px.indices) {
                        val c = px[i]
                        val r = (((c shr 16) and 0xFF) * 0.36f).toInt()
                        val g = (((c shr 8) and 0xFF) * 0.42f).toInt()
                        val b = min(255, ((c and 0xFF) * 0.58f + 12f).toInt())
                        px[i] = (0xFF shl 24) or (r shl 16) or (g shl 8) or b
                    }
                    bmp.setPixels(px, 0, w, 0, 0, w, h)
                }
                PuigCampanaMapAssets(w, h, px, bmp, demGrid, mapStyle)
            }.getOrNull()
        }
    }
}
