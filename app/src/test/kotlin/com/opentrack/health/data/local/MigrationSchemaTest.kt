package com.opentrack.health.data.local

import com.google.common.truth.Truth.assertThat
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.io.File

/**
 * Guards the one migration bug SQLite cannot catch at compile time: a column present on the entity
 * but missing from the `ALTER TABLE` list.
 *
 * Room's own `MigrationTestHelper` needs instrumentation, which this project does not run on the
 * JVM. The exported schema JSON, however, is generated *from the entities*, so comparing the
 * migration's declared columns against it catches the drift without a device — and catches it in
 * the direction that actually crashes at runtime: an entity field with no matching column.
 *
 * `app/schemas` is committed, so this runs on a clean checkout with no prior build.
 */
class MigrationSchemaTest {

    private fun schema(version: Int): JsonObject {
        val name = AppDatabase::class.java.name
        val candidates = listOf(
            File("schemas/$name/$version.json"),
            File("app/schemas/$name/$version.json"),
            File("../app/schemas/$name/$version.json"),
        )
        val file = candidates.firstOrNull { it.isFile }
            ?: error("Room schema JSON not found. Looked in:\n${candidates.joinToString("\n") { it.absolutePath }}")
        return Json.parseToJsonElement(file.readText()).jsonObject
    }

    private fun columnsOf(schema: JsonObject, table: String): Map<String, JsonObject> {
        val entities = schema.getValue("database").jsonObject.getValue("entities").jsonArray
        val entity = entities.map { it.jsonObject }
            .firstOrNull { it.getValue("tableName").jsonPrimitive.content == table }
            ?: error("Table $table is not in the exported schema")
        return entity.getValue("fields").jsonArray
            .map { it.jsonObject }
            .associateBy { it.getValue("columnName").jsonPrimitive.content }
    }

    @Test
    fun apkVersionMatchesTheHighestMigration() {
        // A version bumped without a migration, or a migration written without a bump, both ship
        // as "Room cannot verify the data integrity" on an already-installed app.
        assertThat(AppDatabase.ALL_MIGRATIONS.maxOf { it.endVersion }).isEqualTo(HIGHEST_SCHEMA_VERSION)
        assertThat(AppDatabase.ALL_MIGRATIONS.map { it.startVersion to it.endVersion })
            .containsExactly(1 to 2, 2 to 3, 3 to 4)
            .inOrder()
    }

    @Test
    fun everyMigratedColumnExistsOnTheEntity() {
        val schema = schema(HIGHEST_SCHEMA_VERSION)
        val sessions = columnsOf(schema, "workout_sessions")
        val points = columnsOf(schema, "workout_track_points")

        AppDatabase.MIGRATION_3_4_COLUMNS.forEach { added ->
            val field = when (added.table) {
                "workout_sessions" -> sessions[added.name]
                "workout_track_points" -> points[added.name]
                else -> error("Unexpected table ${added.table} in the v4 column list")
            }
            assertThat(field).isNotNull()
            assertThat(field!!.getValue("affinity").jsonPrimitive.content).isEqualTo(added.type)
            assertThat(field.getValue("notNull").jsonPrimitive.boolean).isEqualTo(added.notNull)
        }
    }

    @Test
    fun everyNewNotNullColumnCarriesADefault() {
        // SQLite refuses `ADD COLUMN ... NOT NULL` without a DEFAULT when the table already has
        // rows, and every existing install has rows. This is the failure that would only ever show
        // up on an upgrade, never on a fresh install.
        AppDatabase.MIGRATION_3_4_COLUMNS.filter { it.notNull }.forEach { added ->
            assertThat(added.defaultValue).isNotNull()
            assertThat(added.sql).contains("NOT NULL DEFAULT")
        }
    }

    @Test
    fun elevationSourceDefaultsToGpsForPreV4Rows() {
        val column = AppDatabase.MIGRATION_3_4_COLUMNS.single { it.name == "elevationSource" }
        // Pre-v4 sessions were recorded before a barometer path existed, so they really were GPS.
        assertThat(column.sql).isEqualTo(
            "ALTER TABLE workout_sessions ADD COLUMN elevationSource TEXT NOT NULL DEFAULT 'GPS'",
        )
    }

    @Test
    fun floorsDefaultToZeroForPreV4Rows() {
        val column = AppDatabase.MIGRATION_3_4_COLUMNS.single { it.name == "floorsClimbed" }
        assertThat(column.sql).isEqualTo(
            "ALTER TABLE workout_sessions ADD COLUMN floorsClimbed REAL NOT NULL DEFAULT 0",
        )
    }

    @Test
    fun migrationSqlIsExactlyWhatTheTablesNeed() {
        assertThat(AppDatabase.MIGRATION_3_4_COLUMNS.map { it.sql }).containsExactly(
            "ALTER TABLE workout_sessions ADD COLUMN elevationSource TEXT NOT NULL DEFAULT 'GPS'",
            "ALTER TABLE workout_sessions ADD COLUMN floorsClimbed REAL NOT NULL DEFAULT 0",
            "ALTER TABLE workout_track_points ADD COLUMN verticalAccuracyM REAL NOT NULL DEFAULT 0",
        ).inOrder()
    }

    private companion object {
        /** Mirrors `@Database(version = ...)`. A literal, so an accidental bump is visible here. */
        const val HIGHEST_SCHEMA_VERSION = 4
    }
}
