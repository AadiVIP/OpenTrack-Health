package com.opentrack.health.data.repository

import android.content.Context
import com.opentrack.health.domain.model.CatalogWorkout
import com.opentrack.health.domain.model.WorkoutCatalog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class CatalogRepository @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private var cached: List<CatalogWorkout>? = null
    private var byId: Map<String, CatalogWorkout> = emptyMap()

    suspend fun all(): List<CatalogWorkout> = mutex.withLock {
        cached ?: loadLocked()
    }

    suspend fun byId(id: String): CatalogWorkout? {
        all()
        return byId[id]
    }

    suspend fun categories(): List<String> = all().map { it.category }.distinct().sorted()

    suspend fun forIds(ids: List<String>): List<CatalogWorkout> {
        val map = all().associateBy { it.id }
        return ids.mapNotNull { map[it] }
    }

    private suspend fun loadLocked(): List<CatalogWorkout> = withContext(Dispatchers.IO) {
        val catalog = context.assets.open("workouts_catalog.json").bufferedReader().use { reader ->
            json.decodeFromString<WorkoutCatalog>(reader.readText())
        }
        require(catalog.workouts.isNotEmpty()) { "Bundled workout catalog is empty" }
        val ids = catalog.workouts.map { it.id }
        require(ids.size == ids.distinct().size) { "Duplicate workout ids in catalog" }
        cached = catalog.workouts
        byId = catalog.workouts.associateBy { it.id }
        catalog.workouts
    }
}
