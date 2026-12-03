package com.opentrack.health.di

import android.content.Context
import androidx.room.Room
import com.opentrack.health.data.local.AppDatabase
import com.opentrack.health.data.local.dao.DailyStepDao
import com.opentrack.health.data.local.dao.HydrationDao
import com.opentrack.health.data.local.dao.SensorBaselineDao
import com.opentrack.health.data.local.dao.SleepDao
import com.opentrack.health.data.local.dao.SyncLogDao
import com.opentrack.health.data.local.dao.WeightDao
import com.opentrack.health.data.local.dao.WorkoutDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    @Provides
    @Singleton
    fun provideDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, AppDatabase.NAME)
            .setJournalMode(androidx.room.RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .addMigrations(*AppDatabase.ALL_MIGRATIONS)
            .build()

    @Provides fun workoutDao(db: AppDatabase): WorkoutDao = db.workoutDao()
    @Provides fun dailyStepDao(db: AppDatabase): DailyStepDao = db.dailyStepDao()
    @Provides fun hydrationDao(db: AppDatabase): HydrationDao = db.hydrationDao()
    @Provides fun weightDao(db: AppDatabase): WeightDao = db.weightDao()
    @Provides fun sleepDao(db: AppDatabase): SleepDao = db.sleepDao()
    @Provides fun syncLogDao(db: AppDatabase): SyncLogDao = db.syncLogDao()
    @Provides fun sensorBaselineDao(db: AppDatabase): SensorBaselineDao = db.sensorBaselineDao()
}
