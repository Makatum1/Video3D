package com.example.ui.components

import com.example.data.FlyoverSample
import com.example.data.FlyoverTimeline
import com.example.data.ImportedRoute
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import kotlin.math.cos
import kotlin.math.sin

/**
 * Parámetros configurables de la cámara 3D Flyover.
 */
data class FlyoverCameraConfig(
    val pitchDeg: Double = 65.0,
    val terrainExaggeration: Float = 1.3f,
    val lookAheadMeters: Double = 280.0,
    val baseZoom: Double = 14.9,
)

/**
 * Controlador de cámara 3D estilo Strava Flyover para MapLibre GL Native.
 * Mantiene estado suavizado de rumbo y zoom para evitar bandazos en curvas en Z
 * y realiza un encuadre panorámico 3D al finalizar el recorrido.
 */
class FlyoverCameraController(
    private var config: FlyoverCameraConfig = FlyoverCameraConfig(),
) {
    private var currentBearing: Double = 0.0
    private var currentZoom: Double = config.baseZoom
    private var initialized: Boolean = false
    private var overviewApplied: Boolean = false

    fun updateConfig(newConfig: FlyoverCameraConfig) {
        config = newConfig
    }

    fun reset(initialBearing: Double = 0.0) {
        currentBearing = FlyoverTimeline.normalizeDeg(initialBearing)
        currentZoom = config.baseZoom
        initialized = false
        overviewApplied = false
    }

    /**
     * Actualiza la cámara siguiendo al punto actual desde atrás y ligeramente elevada.
     * Desplaza el objetivo ligeramente hacia delante según el rumbo para encuadrar el relieve.
     */
    fun updateFollowCamera(
        map: MapLibreMap,
        sample: FlyoverSample,
        timeline: FlyoverTimeline,
        isPlaying: Boolean,
    ) {
        overviewApplied = false
        val targetBearing = timeline.bearingLookAhead(
            currentDist = sample.distanceMeters,
            curLat = sample.latitude,
            curLon = sample.longitude,
            lookAheadMeters = config.lookAheadMeters,
            fallbackBearing = sample.smoothedBearingDeg,
        )

        val targetZoom = computeDynamicZoom(sample)

        if (!initialized) {
            currentBearing = targetBearing
            currentZoom = targetZoom
            initialized = true
        } else {
            val bearingAlpha = if (isPlaying) 0.14 else 0.25
            val zoomAlpha = if (isPlaying) 0.08 else 0.18
            currentBearing = FlyoverTimeline.lerpAngleDeg(currentBearing, targetBearing, bearingAlpha)
            currentZoom += (targetZoom - currentZoom) * zoomAlpha
        }

        // Desplazar el centro de cámara ~95m por delante del marcador para verlo desde atrás.
        val forwardMeters = 95.0
        val radBearing = Math.toRadians(currentBearing)
        val dLat = (forwardMeters * cos(radBearing)) / 111_320.0
        val cosLat = cos(Math.toRadians(sample.latitude)).coerceAtLeast(0.1)
        val dLon = (forwardMeters * sin(radBearing)) / (111_320.0 * cosLat)

        val camTarget = LatLng(sample.latitude + dLat, sample.longitude + dLon)
        val pitch = config.pitchDeg.coerceIn(60.0, 70.0)

        val position = CameraPosition.Builder()
            .target(camTarget)
            .zoom(currentZoom)
            .tilt(pitch)
            .bearing(currentBearing)
            .build()

        map.moveCamera(CameraUpdateFactory.newCameraPosition(position))
    }

    /**
     * Al terminar el recorrido, aleja suavemente la cámara hasta encuadrar toda la ruta en 3D.
     */
    fun animateToOverview(
        map: MapLibreMap,
        route: ImportedRoute,
        paddingPx: Int = 140,
        durationMs: Int = 1_600,
    ) {
        if (overviewApplied) return
        overviewApplied = true
        val bounds = LatLngBounds.Builder()
            .include(LatLng(route.minLat, route.minLon))
            .include(LatLng(route.maxLat, route.maxLon))
            .build()
        val update = CameraUpdateFactory.newLatLngBounds(bounds, paddingPx)
        map.animateCamera(update, durationMs, object : MapLibreMap.CancelableCallback {
            override fun onCancel() = Unit
            override fun onFinish() {
                val cur = map.cameraPosition
                val tilted = CameraPosition.Builder(cur)
                    .tilt(45.0)
                    .build()
                map.animateCamera(CameraUpdateFactory.newCameraPosition(tilted), 700)
            }
        })
    }

    /**
     * Ajusta el zoom objetivo según velocidad instantánea y pendiente del terreno.
     */
    private fun computeDynamicZoom(sample: FlyoverSample): Double {
        val speedKmh = sample.instantSpeedKmh ?: 10.0
        val speedOffset = when {
            speedKmh > 35.0 -> -0.65
            speedKmh > 22.0 -> -0.35
            speedKmh < 6.0 -> 0.25
            else -> 0.0
        }
        val gradeAbs = kotlin.math.abs(sample.gradePercent ?: 0.0)
        val gradeOffset = when {
            gradeAbs > 12.0 -> 0.30
            gradeAbs > 6.0 -> 0.15
            else -> 0.0
        }
        return (config.baseZoom + speedOffset + gradeOffset).coerceIn(13.2, 16.4)
    }
}
