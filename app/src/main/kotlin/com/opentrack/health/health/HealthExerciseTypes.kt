package com.opentrack.health.health

import androidx.health.connect.client.records.ExerciseSessionRecord

/**
 * Maps catalog ids to stable Health Connect exercise constants. Exercise types that Health
 * Connect does not model fall back to OTHER_WORKOUT rather than inventing an unrelated type.
 */
object HealthExerciseTypes {

    fun fromCatalog(type: String): Int = when (type) {
        "WALKING" -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        "RUNNING" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        "RUNNING_TREADMILL" -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
        "BIKING" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
        "BIKING_STATIONARY" -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY
        "STRENGTH_TRAINING" -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        "WEIGHTLIFTING" -> ExerciseSessionRecord.EXERCISE_TYPE_WEIGHTLIFTING
        "CALISTHENICS" -> ExerciseSessionRecord.EXERCISE_TYPE_CALISTHENICS
        "BOOT_CAMP" -> ExerciseSessionRecord.EXERCISE_TYPE_BOOT_CAMP
        "HIGH_INTENSITY_INTERVAL_TRAINING" -> ExerciseSessionRecord.EXERCISE_TYPE_HIGH_INTENSITY_INTERVAL_TRAINING
        "ELLIPTICAL" -> ExerciseSessionRecord.EXERCISE_TYPE_ELLIPTICAL
        "STAIR_CLIMBING" -> ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING
        "STAIR_CLIMBING_MACHINE" -> ExerciseSessionRecord.EXERCISE_TYPE_STAIR_CLIMBING_MACHINE
        "ROWING" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING
        "ROWING_MACHINE" -> ExerciseSessionRecord.EXERCISE_TYPE_ROWING_MACHINE
        "YOGA" -> ExerciseSessionRecord.EXERCISE_TYPE_YOGA
        "PILATES" -> ExerciseSessionRecord.EXERCISE_TYPE_PILATES
        "STRETCHING" -> ExerciseSessionRecord.EXERCISE_TYPE_STRETCHING
        "GUIDED_BREATHING" -> ExerciseSessionRecord.EXERCISE_TYPE_GUIDED_BREATHING
        "SOCCER" -> ExerciseSessionRecord.EXERCISE_TYPE_SOCCER
        "FOOTBALL_AMERICAN" -> ExerciseSessionRecord.EXERCISE_TYPE_FOOTBALL_AMERICAN
        "BASKETBALL" -> ExerciseSessionRecord.EXERCISE_TYPE_BASKETBALL
        "CRICKET" -> ExerciseSessionRecord.EXERCISE_TYPE_CRICKET
        "BASEBALL" -> ExerciseSessionRecord.EXERCISE_TYPE_BASEBALL
        "SOFTBALL" -> ExerciseSessionRecord.EXERCISE_TYPE_SOFTBALL
        "VOLLEYBALL" -> ExerciseSessionRecord.EXERCISE_TYPE_VOLLEYBALL
        "HANDBALL" -> ExerciseSessionRecord.EXERCISE_TYPE_HANDBALL
        "RUGBY" -> ExerciseSessionRecord.EXERCISE_TYPE_RUGBY
        "HOCKEY" -> ExerciseSessionRecord.EXERCISE_TYPE_ICE_HOCKEY
        "FRISBEE_DISC" -> ExerciseSessionRecord.EXERCISE_TYPE_FRISBEE_DISC
        "GOLF" -> ExerciseSessionRecord.EXERCISE_TYPE_GOLF
        "FENCING" -> ExerciseSessionRecord.EXERCISE_TYPE_FENCING
        "HORSEBACK_RIDING" -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
        "TABLE_TENNIS" -> ExerciseSessionRecord.EXERCISE_TYPE_TABLE_TENNIS
        "TENNIS" -> ExerciseSessionRecord.EXERCISE_TYPE_TENNIS
        "SQUASH" -> ExerciseSessionRecord.EXERCISE_TYPE_SQUASH
        "RACQUETBALL" -> ExerciseSessionRecord.EXERCISE_TYPE_RACQUETBALL
        "BADMINTON" -> ExerciseSessionRecord.EXERCISE_TYPE_BADMINTON
        "SWIMMING_POOL" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_POOL
        "SWIMMING_OPEN_WATER" -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER
        "WATER_POLO" -> ExerciseSessionRecord.EXERCISE_TYPE_WATER_POLO
        "SURFING" -> ExerciseSessionRecord.EXERCISE_TYPE_SURFING
        "SCUBA_DIVING" -> ExerciseSessionRecord.EXERCISE_TYPE_SCUBA_DIVING
        "SAILING" -> ExerciseSessionRecord.EXERCISE_TYPE_SAILING
        "PADDLING" -> ExerciseSessionRecord.EXERCISE_TYPE_PADDLING
        "ROCK_CLIMBING" -> ExerciseSessionRecord.EXERCISE_TYPE_ROCK_CLIMBING
        "SKATING" -> ExerciseSessionRecord.EXERCISE_TYPE_SKATING
        "SKIING" -> ExerciseSessionRecord.EXERCISE_TYPE_SKIING
        "SNOWBOARDING" -> ExerciseSessionRecord.EXERCISE_TYPE_SNOWBOARDING
        "SNOWSHOEING" -> ExerciseSessionRecord.EXERCISE_TYPE_SNOWSHOEING
        "DANCING" -> ExerciseSessionRecord.EXERCISE_TYPE_DANCING
        "MARTIAL_ARTS" -> ExerciseSessionRecord.EXERCISE_TYPE_MARTIAL_ARTS
        "BOXING" -> ExerciseSessionRecord.EXERCISE_TYPE_BOXING
        "GYMNASTICS" -> ExerciseSessionRecord.EXERCISE_TYPE_GYMNASTICS
        "EXERCISE_CLASS" -> ExerciseSessionRecord.EXERCISE_TYPE_EXERCISE_CLASS
        "WHEELCHAIR" -> ExerciseSessionRecord.EXERCISE_TYPE_WHEELCHAIR
        else -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    }
}
