package com.example.data

import androidx.compose.runtime.Immutable

/**
 * Punto geográfico individual extraído de un archivo GPX.
 */
@Immutable
data class GpxPoint(
    val latitude: Double,
    val longitude: Double,
    val elevationMeters: Double? = null,
    val timeEpochMillis: Long? = null,
)

/**
 * Resumen de las correcciones aplicadas durante la limpieza de datos GPS.
 */
@Immutable
data class CleaningReport(
    val rawPointCount: Int,
    val keptPointCount: Int,
    val invalidRemoved: Int,
    val duplicatesRemoved: Int,
    val gpsJumpsRemoved: Int,
    val elevationSpikesClamped: Int,
    val totalPauseMillis: Long,
)

/**
 * Estadísticas globales calculadas sobre la ruta ya depurada.
 */
@Immutable
data class RouteStats(
    val distanceMeters: Double,
    val elevationGainMeters: Double?,
    val elevationLossMeters: Double?,
    val maxElevationMeters: Double?,
    val minElevationMeters: Double?,
    val totalTimeMillis: Long?,
    val movingTimeMillis: Long?,
    val averageSpeedKmh: Double?,
    val averagePaceMinPerKm: Double?,
    val hasElevationData: Boolean,
    val hasTimeData: Boolean,
)

/**
 * Ruta GPX lista para visualizar en el mapa 3D, animar y guardar en historial local.
 * El archivo GPX original se conserva intacto en [originalGpxPath].
 */
@Immutable
data class ImportedRoute(
    val activityId: String,
    val name: String,
    val fileName: String,
    val cleanedPoints: List<GpxPoint>,
    val mapPoints: List<GpxPoint>,
    val stats: RouteStats,
    val cleaningReport: CleaningReport,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val originalGpxPath: String? = null,
)

/**
 * Origen del posicionamiento de una foto sobre la ruta (Relive 3D).
 */
enum class PhotoSource(val id: String, val label: String) {
    EXIF_GPS("exif_gps", "GPS EXIF"),
    EXIF_TIME("exif_time", "Hora EXIF"),
    MANUAL("manual", "Manual"),
    PENDING_MANUAL("pending_manual", "Pendiente de ubicación manual"),
}

/**
 * Foto asociada a una posición concreta de la ruta (o pendiente de asignación manual).
 * Nunca se inventa una ubicación sin confirmación del usuario.
 */
@Immutable
data class RoutePhoto(
    val id: String,
    val activityId: String,
    val filePath: String,
    val label: String,
    val latitude: Double?,
    val longitude: Double?,
    val takenAtMillis: Long?,
    /** Progreso normalizado (0f..1f) o null cuando está pendiente de ubicación manual. */
    val routeProgress: Float?,
    val source: PhotoSource,
    /** Indica si la ubicación manual sobrescribe los metadatos EXIF originales. */
    val manualOverride: Boolean = false,
    /** Distancia en metros al trackpoint más cercano cuando proviene de GPS EXIF. */
    val distanceFromRouteMeters: Double? = null,
    /** Verdadero si la foto estaba fuera del recorrido (> 250 m) y se ajustó al punto más cercano. */
    val isOutsideRoute: Boolean = false,
) {
    val isPlaced: Boolean get() = routeProgress != null && source != PhotoSource.PENDING_MANUAL
}

/**
 * Canción cargada en formato MP3 / WAV / M4A con waveform, beats y ajustes de mezcla.
 */
@Immutable
data class AudioTrack(
    val id: String,
    val activityId: String,
    val filePath: String,
    val displayName: String,
    val mimeType: String,
    val durationMillis: Long,
    val waveformPeaks: List<Float> = emptyList(),
    val beatTimestampsMs: List<Long> = emptyList(),
    val trimStartMs: Long = 0L,
    val trimEndMs: Long = durationMillis,
    val offsetMs: Long = 0L,
    val fadeInMs: Long = 800L,
    val fadeOutMs: Long = 1200L,
    val volume: Float = 0.9f,
    val loopToFit: Boolean = true,
    val syncPhotosToBeats: Boolean = false,
    val hasRealAnalysis: Boolean = true,
) {
    val effectiveDurationMs: Long
        get() = (trimEndMs - trimStartMs).coerceAtLeast(500L)
}

/**
 * Ajustes de calidad gráfica 3D para adaptar la fluidez en móviles Android de gama media.
 */
enum class QualityPreset(
    val id: String,
    val pixelRatioCap: Double,
    val terrainExaggeration: Double,
    val enableAtmosphere: Boolean,
    val maxMapPoints: Int,
) {
    LOW("low", 1.25, 1.15, false, 2_500),
    MEDIUM("medium", 2.0, 1.35, true, 6_000),
    HIGH("high", 3.0, 1.55, true, 12_000),
}

/**
 * Estilos de mapa disponibles.
 */
enum class MapStylePreset(
    val id: String,
    val label: String,
    val mapboxStyleUrl: String,
) {
    PNOA_FLYOVER("pnoa_flyover", "Flyover 3D (PNOA)", "pnoa://flyover"),
    NORMAL("normal", "Normal", "mapbox://styles/mapbox/streets-v12"),
    SATELLITE("satellite", "Satélite 3D", "mapbox://styles/mapbox/satellite-streets-v12"),
    OUTDOORS("outdoors", "Topo", "mapbox://styles/mapbox/outdoors-v12"),
    DARK("dark", "Nocturno", "mapbox://styles/mapbox/dark-v11"),
}

/**
 * Paletas de color para el trazado de la ruta.
 */
enum class RouteColorTheme(
    val id: String,
    val label: String,
    val startHex: String,
    val midHex: String,
    val endHex: String,
    val startColorArgb: Long,
    val midColorArgb: Long,
    val endColorArgb: Long,
) {
    NEON("neon", "Neón", "#22D3EE", "#A855F7", "#FB923C", 0xFF22D3EE, 0xFFA855F7, 0xFFFB923C),
    FIRE("fire", "Fuego", "#FACC15", "#FB923C", "#F43F5E", 0xFFFACC15, 0xFFFB923C, 0xFFF43F5E),
    GLACIER("glacier", "Glaciar", "#E0F2FE", "#38BDF8", "#6366F1", 0xFFE0F2FE, 0xFF38BDF8, 0xFF6366F1),
    FOREST("forest", "Selva", "#A7F3D0", "#34D399", "#0D9488", 0xFFA7F3D0, 0xFF34D399, 0xFF0D9488),
}

/**
 * Velocidades disponibles para la animación del sobrevuelo y la exportación MP4 (0,5x a 16x).
 */
enum class FlyoverSpeed(val multiplier: Float, val label: String) {
    X0_5(0.5f, "0,5x"),
    X1(1f, "1x"),
    X2(2f, "2x"),
    X4(4f, "4x"),
    X8(8f, "8x"),
    X16(16f, "16x"),
}

/**
 * Opciones de formato de vídeo para exportación MP4.
 */
enum class ExportAspectRatio(val id: String, val label: String, val widthFactor: Int, val heightFactor: Int) {
    VERTICAL_9_16("9_16", "9:16", 9, 16),
    SQUARE_1_1("1_1", "1:1", 1, 1),
    HORIZONTAL_16_9("16_9", "16:9", 16, 9),
}

enum class ExportResolution(val id: String, val label: String, val shortEdgePx: Int, val bitRateBps: Int) {
    FHD_1080("1080p", "1080p", 1080, 14_000_000),
    UHD_4K("4k", "4K", 2160, 28_000_000),
    HD_720("720p", "720p", 720, 7_500_000),
}

enum class ExportDuration(val seconds: Int, val label: String) {
    AUTO_GPX(0, "Según GPX"),
    S15(15, "15 s"),
    S30(30, "30 s"),
    S60(60, "60 s"),
    S90(90, "90 s"),
}

@Immutable
data class ExportOptions(
    val duration: ExportDuration = ExportDuration.AUTO_GPX,
    val resolution: ExportResolution = ExportResolution.FHD_1080,
    val aspectRatio: ExportAspectRatio = ExportAspectRatio.VERTICAL_9_16,
    val showStats: Boolean = true,
    val includePhotos: Boolean = true,
    val includeAudio: Boolean = true,
    val useMapSnapshotBackground: Boolean = true,
) {
    fun outputDimensions(): Pair<Int, Int> {
        val rawW: Int
        val rawH: Int
        when (aspectRatio) {
            ExportAspectRatio.VERTICAL_9_16 -> {
                rawW = resolution.shortEdgePx
                rawH = (resolution.shortEdgePx * 16) / 9
            }
            ExportAspectRatio.SQUARE_1_1 -> {
                rawW = resolution.shortEdgePx
                rawH = resolution.shortEdgePx
            }
            ExportAspectRatio.HORIZONTAL_16_9 -> {
                rawW = (resolution.shortEdgePx * 16) / 9
                rawH = resolution.shortEdgePx
            }
        }
        val evenW = (rawW / 16) * 16
        val evenH = (rawH / 16) * 16
        return evenW.coerceAtLeast(320) to evenH.coerceAtLeast(320)
    }

    /**
     * Calcula una duración coherente con la ruta GPX cuando [duration] es AUTO_GPX
     * (entre 15 s y 90 s base a 1x) y la ajusta según la velocidad [playbackSpeed].
     */
    fun resolvedDurationSeconds(
        route: ImportedRoute?,
        playbackSpeed: FlyoverSpeed = FlyoverSpeed.X1,
    ): Int {
        val baseSeconds = if (duration != ExportDuration.AUTO_GPX) {
            duration.seconds.coerceIn(5, 180)
        } else if (route == null) {
            30
        } else {
            val distKm = route.stats.distanceMeters / 1000.0
            val rawTimeMin = (route.stats.movingTimeMillis ?: route.stats.totalTimeMillis ?: 0L) / 60_000.0
            val byDistance = (14.0 + distKm * 0.9).toInt()
            val byTime = if (rawTimeMin > 1.0) (14.0 + rawTimeMin * 0.10).toInt() else byDistance
            maxOf(byDistance, byTime).coerceIn(15, 42)
        }
        val mult = playbackSpeed.multiplier.coerceAtLeast(0.5f)
        return Math.round(baseSeconds / mult).coerceIn(5, 180)
    }
}

sealed interface ExportStatus {
    data object Idle : ExportStatus
    data class Encoding(val progress: Float, val statusText: String) : ExportStatus
    data class Success(
        val filePath: String,
        val fileName: String,
        val sizeBytes: Long,
        val includedAudio: Boolean = false,
        val savedToGallery: Boolean = false,
    ) : ExportStatus
    data class Error(val message: String) : ExportStatus
}

/**
 * Vídeo MP4 generado localmente y disponible en el apartado de Vídeos creados.
 */
@Immutable
data class ExportedVideoItem(
    val filePath: String,
    val fileName: String,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
    val durationMillis: Long? = null,
    val width: Int? = null,
    val height: Int? = null,
    val savedToGallery: Boolean = false,
)

/**
 * Estado del motor de mapa 3D (Mapbox GL JS en WebView o vista previa local).
 */
sealed interface MapEngineStatus {
    data object Idle : MapEngineStatus
    data object Loading : MapEngineStatus
    data object Ready : MapEngineStatus
    data object MissingToken : MapEngineStatus
    data object Offline : MapEngineStatus
    data class Error(val message: String) : MapEngineStatus
}

/**
 * Hoja modal activa sobre el visor 3D.
 */
enum class ActiveSheet {
    NONE,
    SUMMARY,
    PHOTOS,
    AUDIO,
    EXPORT,
    HISTORY,
    STYLES,
    VIDEOS,
}

/**
 * Estado de alta frecuencia de la reproducción del sobrevuelo (separado de [Video3DUiState]
 * para evitar recomponer toda la pantalla a ~60 Hz).
 */
@Immutable
data class PlaybackState(
    val progress: Float = 0f,
    val currentSample: FlyoverSample? = null,
)

/**
 * Estado global de Video3D (Relive 3D completo).
 */
@Immutable
data class Video3DUiState(
    val route: ImportedRoute? = null,
    val timeline: FlyoverTimeline? = null,
    val photos: List<RoutePhoto> = emptyList(),
    /** Lista anti-solapamiento de fotos activas en el punto actual del recorrido. */
    val activePhotoCards: List<RoutePhoto> = emptyList(),
    /** Foto seleccionada en el editor de ubicación manual. */
    val selectedPhotoIdForManualEdit: String? = null,
    /** Canción sincronizada (MP3 / WAV / M4A). */
    val audioTrack: AudioTrack? = null,
    val isImporting: Boolean = false,
    val isImportingPhotos: Boolean = false,
    val isAnalyzingAudio: Boolean = false,
    val statusMessage: String? = null,
    val importError: String? = null,
    val qualityPreset: QualityPreset = QualityPreset.MEDIUM,
    val mapStyle: MapStylePreset = MapStylePreset.SATELLITE,
    val routeColorTheme: RouteColorTheme = RouteColorTheme.NEON,
    val mapStatus: MapEngineStatus = MapEngineStatus.Idle,
    val activeSheet: ActiveSheet = ActiveSheet.NONE,
    val showCleaningDetails: Boolean = false,
    val recenterNonce: Int = 0,
    val mapRetryNonce: Int = 0,
    // Controles de sobrevuelo (progress y currentSample viven en PlaybackState)
    val isPlaying: Boolean = false,
    val showFinishSummary: Boolean = false,
    val playbackSpeed: FlyoverSpeed = FlyoverSpeed.X1,
    val followCamera: Boolean = true,
    val focusCameraOnPhotos: Boolean = true,
    // Exportación de vídeo MP4
    val exportOptions: ExportOptions = ExportOptions(),
    val exportStatus: ExportStatus = ExportStatus.Idle,
    val exportedVideos: List<ExportedVideoItem> = emptyList(),
    val previewVideo: ExportedVideoItem? = null,
    // Historial local
    val historyQuery: String = "",
)
