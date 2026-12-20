package com.example.data.db

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.Upsert
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import kotlinx.coroutines.flow.Flow

@Entity(tableName = "activities")
data class ActivityEntity(
    @PrimaryKey val id: String,
    val name: String,
    val fileName: String,
    val createdAt: Long,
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
    val rawPointCount: Int,
    val keptPointCount: Int,
    val invalidRemoved: Int,
    val duplicatesRemoved: Int,
    val gpsJumpsRemoved: Int,
    val elevationSpikesClamped: Int,
    val totalPauseMillis: Long,
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
    val pointsJsonPath: String,
    val photoCount: Int = 0,
    val originalGpxPath: String? = null,
)

@Entity(
    tableName = "activity_photos",
    foreignKeys = [
        ForeignKey(
            entity = ActivityEntity::class,
            parentColumns = ["id"],
            childColumns = ["activityId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("activityId")],
)
data class PhotoEntity(
    @PrimaryKey val id: String,
    val activityId: String,
    val filePath: String,
    val label: String,
    val latitude: Double?,
    val longitude: Double?,
    val takenAtMillis: Long?,
    val routeProgress: Float?,
    val source: String,
    val manualOverride: Boolean = false,
    val distanceFromRouteMeters: Double? = null,
    val isOutsideRoute: Boolean = false,
)

@Dao
interface ActivityDao {
    @Query("SELECT * FROM activities ORDER BY createdAt DESC")
    fun observeAllActivities(): Flow<List<ActivityEntity>>

    @Query("SELECT * FROM activities ORDER BY createdAt DESC")
    suspend fun getAllActivitiesOnce(): List<ActivityEntity>

    @Query("SELECT * FROM activities WHERE id = :id LIMIT 1")
    suspend fun getActivityById(id: String): ActivityEntity?

    @Upsert
    suspend fun insertActivity(entity: ActivityEntity)

    @Query("DELETE FROM activities WHERE id = :id")
    suspend fun deleteActivityById(id: String)

    @Query("UPDATE activities SET photoCount = :count WHERE id = :activityId")
    suspend fun updatePhotoCount(activityId: String, count: Int)

    @Query("SELECT * FROM activity_photos WHERE activityId = :activityId ORDER BY CASE WHEN routeProgress IS NULL THEN 2 ELSE 1 END, routeProgress ASC")
    fun observePhotosForActivity(activityId: String): Flow<List<PhotoEntity>>

    @Query("SELECT * FROM activity_photos WHERE activityId = :activityId ORDER BY CASE WHEN routeProgress IS NULL THEN 2 ELSE 1 END, routeProgress ASC")
    suspend fun getPhotosForActivityOnce(activityId: String): List<PhotoEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertPhotos(photos: List<PhotoEntity>)

    @Query(
        "UPDATE activity_photos SET routeProgress = :progress, source = :source, manualOverride = :manualOverride, isOutsideRoute = :isOutsideRoute WHERE id = :photoId",
    )
    suspend fun updatePhotoPlacement(
        photoId: String,
        progress: Float?,
        source: String,
        manualOverride: Boolean,
        isOutsideRoute: Boolean,
    )

    @Query("DELETE FROM activity_photos WHERE id = :photoId")
    suspend fun deletePhotoById(photoId: String)

    @Transaction
    suspend fun savePhotosAndCount(activityId: String, photos: List<PhotoEntity>) {
        insertPhotos(photos)
        val count = getPhotosForActivityOnce(activityId).size
        updatePhotoCount(activityId, count)
    }

    @Transaction
    suspend fun deletePhotoAndCount(activityId: String, photoId: String) {
        deletePhotoById(photoId)
        val count = getPhotosForActivityOnce(activityId).size
        updatePhotoCount(activityId, count)
    }
}

@Database(
    entities = [ActivityEntity::class, PhotoEntity::class],
    version = 2,
    exportSchema = false,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun activityDao(): ActivityDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        internal val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE activities ADD COLUMN originalGpxPath TEXT")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS activity_photos_new (
                        id TEXT NOT NULL PRIMARY KEY,
                        activityId TEXT NOT NULL,
                        filePath TEXT NOT NULL,
                        label TEXT NOT NULL,
                        latitude REAL,
                        longitude REAL,
                        takenAtMillis INTEGER,
                        routeProgress REAL,
                        source TEXT NOT NULL,
                        manualOverride INTEGER NOT NULL DEFAULT 0,
                        distanceFromRouteMeters REAL,
                        isOutsideRoute INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(activityId) REFERENCES activities(id) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT INTO activity_photos_new (id, activityId, filePath, label, latitude, longitude, takenAtMillis, routeProgress, source)
                    SELECT id, activityId, filePath, label, latitude, longitude, takenAtMillis, routeProgress, source FROM activity_photos
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE activity_photos")
                db.execSQL("ALTER TABLE activity_photos_new RENAME TO activity_photos")
                db.execSQL("CREATE INDEX IF NOT EXISTS index_activity_photos_activityId ON activity_photos(activityId)")
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "video3d_local.db",
                ).addMigrations(MIGRATION_1_2)
                    .fallbackToDestructiveMigrationOnDowngrade(true)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
