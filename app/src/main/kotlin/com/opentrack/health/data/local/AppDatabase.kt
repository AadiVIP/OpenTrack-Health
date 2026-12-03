package com.opentrack.health.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.HydrationDao
import com.opentrack.health.data.local.dao.SensorBaselineDao
import com.opentrack.health.data.local.dao.SleepDao
import com.opentrack.health.data.local.dao.SyncLogDao
import com.opentrack.health.data.local.dao.WeightDao
import com.opentrack.health.data.local.dao.WorkoutDao
import com.opentrack.health.data.local.entity.DailyStepBucketEntity
import com.opentrack.health.data.local.entity.HydrationLogEntity
import com.opentrack.health.data.local.entity.SensorBaselineEntity
import com.opentrack.health.data.local.entity.SleepLogEntity
import com.opentrack.health.data.local.entity.SyncLogEntity
import com.opentrack.health.data.local.entity.WeightLogEntity
import com.opentrack.health.data.local.entity.WorkoutSessionEntity
import com.opentrack.health.data.local.entity.WorkoutTrackPointEntity

@Database(
    entities = [
        WorkoutSessionEntity::class,
        WorkoutTrackPointEntity::class,
        DailyStepBucketEntity::class,
        HydrationLogEntity::class,
        WeightLogEntity::class,
        SleepLogEntity::class,
        SyncLogEntity::class,
        SensorBaselineEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun workoutDao(): WorkoutDao
    abstract fun dailyStepDao(): DailyStepDao
    abstract fun hydrationDao(): HydrationDao
    abstract fun weightDao(): WeightDao
    abstract fun sleepDao(): SleepDao
    abstract fun syncLogDao(): SyncLogDao
    abstract fun sensorBaselineDao(): SensorBaselineDao

    companion object {
        const val NAME = "opentrack_health.db"

        /**
         * v1 merged imported Health Connect totals into the same columns that are pushed back
         * out, which could double count another app's steps. v2 gives imported data its own
         * columns and moves whatever was previously imported out of the pushed fields.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE daily_step_buckets ADD COLUMN importedSteps INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE daily_step_buckets ADD COLUMN importedDistanceMeters REAL NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE daily_step_buckets ADD COLUMN importedCalories REAL NOT NULL DEFAULT 0")
                db.execSQL(
                    "UPDATE daily_step_buckets SET importedSteps = 0, " +
                        "importedDistanceMeters = 0, importedCalories = 0",
                )
            }
        }

        val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2)
    }
}
