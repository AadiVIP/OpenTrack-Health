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
    version = 4,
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

        /**
         * v3 lets imported weigh-ins carry their origin. Rows written before this migration are
         * all user entries or OpenTrack-pushed records, so both columns stay null for them.
         * The unique index allows repeated NULLs in SQLite, so it imposes nothing on those rows.
         */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE weight_logs ADD COLUMN sourcePackage TEXT")
                db.execSQL("ALTER TABLE weight_logs ADD COLUMN externalRecordId TEXT")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_weight_logs_sourcePackage_externalRecordId " +
                        "ON weight_logs(sourcePackage, externalRecordId)",
                )
            }
        }

        /**
         * One column added by [MIGRATION_3_4], in the shape both the migration and its test need.
         *
         * Declared as data rather than three `execSQL` strings so the test can check the *intent*
         * against Room's exported schema. A column added to an entity but forgotten here is the
         * classic migration bug: it compiles, it ships, and it crashes on every existing install
         * with "no such column".
         */
        data class AddedColumn(
            val table: String,
            val name: String,
            val type: String,
            val notNull: Boolean,
            val defaultValue: String? = null,
        ) {
            /** The exact statement Android runs. Kept here so the test asserts what ships. */
            val sql: String
                get() = buildString {
                    append("ALTER TABLE ").append(table).append(" ADD COLUMN ").append(name)
                    append(' ').append(type)
                    if (notNull) append(" NOT NULL")
                    if (defaultValue != null) append(" DEFAULT ").append(defaultValue)
                }
        }

        /** Every column v4 adds. Tests compare this against the exported schema. */
        val MIGRATION_3_4_COLUMNS = listOf(
            // Every pre-v4 workout predates barometric elevation tracking, so GPS is the honest
            // default for the rows that already exist — not merely a convenient one.
            AddedColumn("workout_sessions", "elevationSource", "TEXT", notNull = true, defaultValue = "'GPS'"),
            AddedColumn("workout_sessions", "floorsClimbed", "REAL", notNull = true, defaultValue = "0"),
            AddedColumn("workout_track_points", "verticalAccuracyM", "REAL", notNull = true, defaultValue = "0"),
        )

        /**
         * v4 records which sensor produced the elevation gain, adds the barometric floor count,
         * and stores the reported vertical accuracy so re-analysing a finished workout applies the
         * same trust gate the live recording did.
         *
         * `healthConnectVersion` is deliberately not duplicated: it is already the persisted sync
         * revision and the `clientRecordVersion` source, and a second counter would drift.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_3_4_COLUMNS.forEach { db.execSQL(it.sql) }
            }
        }

        val ALL_MIGRATIONS = arrayOf(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4)
    }
}
