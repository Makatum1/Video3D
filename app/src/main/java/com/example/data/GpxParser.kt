package com.example.data

import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone

/**
 * Resultado bruto de leer un archivo GPX antes de la limpieza.
 */
data class RawGpxData(
    val name: String?,
    val points: List<GpxPoint>,
    val segments: List<List<GpxPoint>> = emptyList(),
)

/**
 * Parser de archivos GPX basado en XmlPullParser (sin librerías externas).
 * Soporta puntos de track (<trkpt>) y de ruta (<rtept>), segmentos (<trkseg>),
 * altitud (<ele>) y fecha ISO-8601 (<time>).
 */
object GpxParser {

    private val ISO_PATTERNS = listOf(
        "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
        "yyyy-MM-dd'T'HH:mm:ssZ",
        "yyyy-MM-dd'T'HH:mm:ss",
        "yyyy-MM-dd HH:mm:ss",
    )

    private val tzColonRegex = Regex("([+-]\\d{2}):(\\d{2})$")

    private val isoFormatters: ThreadLocal<List<SimpleDateFormat>> = ThreadLocal.withInitial {
        ISO_PATTERNS.map { pattern ->
            SimpleDateFormat(pattern, Locale.US).apply {
                isLenient = false
                timeZone = TimeZone.getTimeZone("UTC")
            }
        }
    }

    fun parse(inputStream: InputStream): RawGpxData {
        val factory = XmlPullParserFactory.newInstance().apply {
            isNamespaceAware = false
        }
        val parser = factory.newPullParser()
        parser.setInput(inputStream, null)

        var routeName: String? = null
        val trackPoints = mutableListOf<GpxPoint>()
        val trackSegments = mutableListOf<List<GpxPoint>>()
        val currentSegment = mutableListOf<GpxPoint>()
        val unsegmentedTrackPoints = mutableListOf<GpxPoint>()
        val routeFallbackPoints = mutableListOf<GpxPoint>()
        val formatters = isoFormatters.get() ?: emptyList()

        var inMetadata = false
        var inTrack = false
        var inRoute = false
        var inWaypoint = false
        var inTrackSegment = false
        var inPoint = false
        var pointIsTrack = false

        var currentLat: Double? = null
        var currentLon: Double? = null
        var currentEle: Double? = null
        var currentTime: Long? = null
        var currentTag: String? = null
        val textBuffer = StringBuilder()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name?.lowercase(Locale.ROOT)
                    currentTag = tag
                    textBuffer.setLength(0)

                    when (tag) {
                        "metadata" -> inMetadata = true
                        "trk" -> inTrack = true
                        "rte" -> inRoute = true
                        "wpt" -> inWaypoint = true
                        "trkseg" -> {
                            if (currentSegment.isNotEmpty()) {
                                trackSegments.add(currentSegment.toList())
                                currentSegment.clear()
                            }
                            inTrackSegment = true
                        }
                        "trkpt", "rtept" -> {
                            inPoint = true
                            pointIsTrack = (tag == "trkpt")
                            currentLat = parser.getAttributeValue(null, "lat")?.trim()?.toDoubleOrNull()
                            currentLon = parser.getAttributeValue(null, "lon")?.trim()?.toDoubleOrNull()
                            currentEle = null
                            currentTime = null
                        }
                    }
                }

                XmlPullParser.TEXT -> {
                    if (currentTag == "ele" || currentTag == "time" || currentTag == "name") {
                        textBuffer.append(parser.text ?: "")
                    }
                }

                XmlPullParser.END_TAG -> {
                    val tag = parser.name?.lowercase(Locale.ROOT)
                    val text = textBuffer.toString().trim()

                    when (tag) {
                        "name" -> {
                            // Priorizar <trk>/<rte> frente a <metadata> e ignorar <wpt>, puntos o subetiquetas (<author>).
                            if (!inPoint && !inWaypoint && text.isNotEmpty()) {
                                if (inTrack || inRoute) {
                                    if (routeName.isNullOrBlank() || parser.depth <= 3) {
                                        routeName = text
                                    }
                                } else if (inMetadata && routeName.isNullOrBlank() && parser.depth == 3) {
                                    routeName = text
                                }
                            }
                        }

                        "ele" -> {
                            if (inPoint && text.isNotEmpty()) {
                                currentEle = text.toDoubleOrNull()
                            }
                        }

                        "time" -> {
                            if (inPoint && text.isNotEmpty()) {
                                currentTime = parseIsoTimestamp(text, formatters)
                            }
                        }

                        "trkpt", "rtept" -> {
                            val lat = currentLat
                            val lon = currentLon
                            if (lat != null && lon != null) {
                                val point = GpxPoint(
                                    latitude = lat,
                                    longitude = lon,
                                    elevationMeters = currentEle,
                                    timeEpochMillis = currentTime,
                                )
                                if (pointIsTrack) {
                                    trackPoints.add(point)
                                    if (inTrackSegment) {
                                        currentSegment.add(point)
                                    } else {
                                        unsegmentedTrackPoints.add(point)
                                    }
                                } else {
                                    routeFallbackPoints.add(point)
                                }
                            }
                            inPoint = false
                            currentLat = null
                            currentLon = null
                            currentEle = null
                            currentTime = null
                        }

                        "trkseg" -> {
                            if (currentSegment.isNotEmpty()) {
                                trackSegments.add(currentSegment.toList())
                                currentSegment.clear()
                            }
                            inTrackSegment = false
                        }

                        "metadata" -> inMetadata = false
                        "trk" -> inTrack = false
                        "rte" -> inRoute = false
                        "wpt" -> inWaypoint = false
                    }

                    currentTag = null
                    textBuffer.setLength(0)
                }
            }
            eventType = parser.next()
        }

        if (currentSegment.isNotEmpty()) {
            trackSegments.add(currentSegment.toList())
            currentSegment.clear()
        }
        if (unsegmentedTrackPoints.isNotEmpty()) {
            trackSegments.add(unsegmentedTrackPoints.toList())
        }

        val finalPoints = if (trackPoints.isNotEmpty()) trackPoints else routeFallbackPoints
        val finalSegments = when {
            trackSegments.isNotEmpty() -> trackSegments
            routeFallbackPoints.isNotEmpty() -> listOf(routeFallbackPoints.toList())
            else -> emptyList()
        }
        return RawGpxData(name = routeName, points = finalPoints, segments = finalSegments)
    }

    /**
     * Convierte timestamps ISO-8601 comunes en archivos GPX (con o sin milisegundos y zona horaria).
     * Reutiliza los [SimpleDateFormat] precreados por hilo.
     */
    private fun parseIsoTimestamp(raw: String, formatters: List<SimpleDateFormat>): Long? {
        // Normaliza zonas tipo "+02:00" a "+0200" y recorta nanosegundos a milisegundos.
        var normalized = raw.trim()
        if (normalized.endsWith("Z", ignoreCase = true)) {
            normalized = normalized.dropLast(1) + "+0000"
        } else {
            normalized = tzColonRegex.replace(normalized, "$1$2")
        }

        val dotIdx = normalized.indexOf('.')
        if (dotIdx >= 0) {
            val tzPos = normalized.indexOfAny(charArrayOf('+', '-'), startIndex = dotIdx)
            val endPos = if (tzPos > dotIdx) tzPos else normalized.length
            val frac = normalized.substring(dotIdx + 1, endPos)
            val millis = frac.padEnd(3, '0').take(3)
            normalized = normalized.substring(0, dotIdx + 1) + millis + normalized.substring(endPos)
        }

        for (sdf in formatters) {
            try {
                val parsed = sdf.parse(normalized)
                if (parsed != null) return parsed.time
            } catch (_: Exception) {
                // Probamos el siguiente formato ISO compatible.
            }
        }
        return null
    }
}
