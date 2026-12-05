package com.opentrack.health.domain.engine

import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Test

/**
 * Slippy-map arithmetic is the part of offline caching that is silently wrong when it is wrong: a
 * one-tile shift puts the cached area next to the route instead of on it, and the user only finds
 * out on a hillside with no signal. These tests pin the maths against known-good coordinates.
 */
class TileGridTest {

    private val london = RouteBounds(
        minLatitude = 51.5074,
        minLongitude = -0.1278,
        maxLatitude = 51.5074,
        maxLongitude = -0.1278,
    )

    // ------------------------------------------------------------------ coordinate maths

    @Test
    fun knownTileCoordinatesAtZoomZeroAndTen() {
        // Zoom 0 is a single tile covering the whole world.
        assertThat(TileGrid.tileX(0.0, 0)).isEqualTo(0)
        assertThat(TileGrid.tileY(0.0, 0)).isEqualTo(0)

        // The canonical OSM example: 13.4 / 52.5 at zoom 10 is tile 550 / 335.
        assertThat(TileGrid.tileX(13.4, 10)).isEqualTo(550)
        assertThat(TileGrid.tileY(52.5, 10)).isEqualTo(335)
    }

    @Test
    fun northIsASmallerRowThanSouth() {
        val north = TileGrid.tileY(60.0, 12)
        val south = TileGrid.tileY(40.0, 12)
        assertThat(north).isLessThan(south)
    }

    @Test
    fun eastIsALargerColumnThanWest() {
        assertThat(TileGrid.tileX(-10.0, 12)).isLessThan(TileGrid.tileX(10.0, 12))
    }

    @Test
    fun tileToCoordinateRoundTripsBackToTheSameTile() {
        for (zoom in 0..16) {
            val n = TileGrid.tilesPerAxis(zoom)
            val x = n / 3
            val y = n / 5
            assertThat(TileGrid.tileX(TileGrid.tileToLongitude(x, zoom) + 1e-9, zoom)).isEqualTo(x)
            assertThat(TileGrid.tileY(TileGrid.tileToLatitude(y, zoom) - 1e-9, zoom)).isEqualTo(y)
        }
    }

    @Test
    fun coordinatesAreClampedToTheWorld() {
        // Beyond the antimeridian and past the pole: the tile indices must still be legal, because
        // MapTileIndex throws on an out-of-range index and that would abort a whole cache run.
        assertThat(TileGrid.tileX(200.0, 5)).isEqualTo(TileGrid.tilesPerAxis(5) - 1)
        assertThat(TileGrid.tileX(-200.0, 5)).isEqualTo(0)
        assertThat(TileGrid.tileY(89.9, 5)).isEqualTo(0)
        assertThat(TileGrid.tileY(-89.9, 5)).isEqualTo(TileGrid.tilesPerAxis(5) - 1)
    }

    @Test
    fun zoomLevelsQuadrupleTheTileCount() {
        // Each zoom level doubles the tiles per axis, so the total tile count is four times the
        // previous level. That is the relationship the per-run cap is budgeted against.
        for (zoom in 0..10) {
            val axis = TileGrid.tilesPerAxis(zoom)
            val nextAxis = TileGrid.tilesPerAxis(zoom + 1)
            assertThat(nextAxis).isEqualTo(axis * 2)
            assertThat(nextAxis * nextAxis).isEqualTo(axis * axis * 4)
        }
    }

    // ------------------------------------------------------------------ padding

    @Test
    fun singlePointRouteGetsAUsableBox() {
        val padded = TileGrid.pad(london)

        assertThat(padded.maxLatitude - padded.minLatitude)
            .isAtLeast(TileGrid.MIN_HALF_SPAN_DEGREES * 2 - 1e-9)
        assertThat(padded.maxLongitude - padded.minLongitude)
            .isAtLeast(TileGrid.MIN_HALF_SPAN_DEGREES * 2 - 1e-9)
        // Padding is symmetric around the original point.
        assertThat(padded.centerLatitude).isWithin(1e-9).of(51.5074)
        assertThat(padded.centerLongitude).isWithin(1e-9).of(-0.1278)
    }

    @Test
    fun singlePointRouteProducesMoreThanOneTile() {
        // The bug this guards: a degenerate box produced exactly one tile per zoom, so a cached
        // "area" was a single square and the route ran off the edge of it.
        val tiles = TileGrid.tilesCovering(london, 15)
        assertThat(tiles.size).isGreaterThan(1)
    }

    @Test
    fun paddingNeverShrinksARealRoute() {
        val real = RouteBounds(
            minLatitude = 51.40,
            minLongitude = -0.30,
            maxLatitude = 51.60,
            maxLongitude = -0.05,
        )
        val padded = TileGrid.pad(real)

        assertThat(padded.minLatitude).isAtMost(real.minLatitude)
        assertThat(padded.maxLatitude).isAtLeast(real.maxLatitude)
        assertThat(padded.minLongitude).isAtMost(real.minLongitude)
        assertThat(padded.maxLongitude).isAtLeast(real.maxLongitude)
    }

    @Test
    fun paddingStaysInsideTheWorld() {
        val atPole = RouteBounds(84.9999, 179.9999, 85.0, 180.0)
        val padded = TileGrid.pad(atPole)

        assertThat(padded.maxLatitude).isAtMost(85.0)
        assertThat(padded.maxLongitude).isAtMost(180.0)
    }

    // ------------------------------------------------------------------ coverage & cap

    @Test
    fun coveringTilesSpanTheBox() {
        val bounds = RouteBounds(51.50, -0.14, 51.52, -0.10)
        val tiles = TileGrid.tilesCovering(bounds, 14)

        assertThat(tiles).isNotEmpty()
        // Every tile must sit inside the padded box's tile range, or the cached area misses part
        // of the route.
        val padded = TileGrid.pad(bounds)
        val minX = TileGrid.tileX(padded.minLongitude, 14)
        val maxX = TileGrid.tileX(padded.maxLongitude, 14)
        tiles.forEach {
            assertThat(it.zoom).isEqualTo(14)
            assertThat(it.x).isAtLeast(minX)
            assertThat(it.x).isAtMost(maxX)
        }
        // Rows ascend north to south.
        tiles.zipWithNext().forEach { (a, b) -> assertThat(b.y).isAtLeast(a.y) }
    }

    @Test
    fun capIsNeverExceededAcrossAllZooms() {
        // A large area at high zooms would be thousands of tiles unbounded.
        val big = RouteBounds(50.0, -2.0, 52.0, 0.0)
        val tiles = TileGrid.tilesForBounds(big, 13..16, maxTiles = 250)

        assertThat(tiles.size).isAtMost(250)
        assertThat(tiles).isNotEmpty()
    }

    @Test
    fun capZeroProducesNothingRatherThanFailing() {
        assertThat(TileGrid.tilesForBounds(london, 13..16, maxTiles = 0)).isEmpty()
        assertThat(TileGrid.tilesForBounds(london, 13..16, maxTiles = -5)).isEmpty()
    }

    @Test
    fun lowZoomsAreFilledFirstSoAnAbortedRunStillHasAnOverview() {
        // With a budget that the first level alone exhausts, everything must be zoom 13. Getting
        // detail-of-a-corner instead of an overview of the route is the failure this prevents.
        val big = RouteBounds(50.0, -2.0, 52.0, 0.0)
        val level13 = TileGrid.tilesCovering(big, 13).size
        val tiles = TileGrid.tilesForBounds(big, 13..16, maxTiles = level13 + 5)

        assertThat(tiles.count { it.zoom == 13 }).isEqualTo(level13)
        assertThat(tiles.count { it.zoom == 16 }).isEqualTo(0)
    }

    @Test
    fun aPartiallyFittedLevelIsSampledAcrossTheWholeBox() {
        // The last level does not fit, so it is sampled; the sample must span the box rather than
        // pile into its north-west corner.
        val big = RouteBounds(50.0, -2.0, 52.0, 0.0)
        val level13 = TileGrid.tilesCovering(big, 13).size
        val tiles = TileGrid.tilesForBounds(big, 13..16, maxTiles = level13 + 6)

        val sampled = tiles.filter { it.zoom == 14 }
        assertThat(sampled.size).isAtMost(6)
        // Sampled tiles are spread across distinct columns, not clustered.
        if (sampled.size > 1) {
            assertThat(sampled.map { it.x }.distinct().size).isGreaterThan(1)
        }
    }

    @Test
    fun tileSetIsDeterministic() {
        val a = TileGrid.tilesForBounds(london, 13..16)
        val b = TileGrid.tilesForBounds(london, 13..16)
        assertThat(a).isEqualTo(b)
    }

    @Test
    fun tileSetHasNoDuplicates() {
        val tiles = TileGrid.tilesForBounds(london, 13..16)
        assertThat(tiles.map { it.key }.distinct()).hasSize(tiles.size)
    }

    // ------------------------------------------------------------------ cacher

    private class FakeStore(private val cached: MutableSet<String> = mutableSetOf()) : TileStore {
        var failWrites = false
        override fun exists(tile: TileIndex): Boolean = tile.key in cached
        override fun save(tile: TileIndex, data: ByteArray): Boolean {
            if (failWrites) return false
            cached.add(tile.key)
            return true
        }
    }

    private class FakeFetcher(private val offline: Boolean = false) : TileFetcher {
        var calls = 0
        override fun fetch(tile: TileIndex): ByteArray? {
            calls++
            return if (offline) null else byteArrayOf(1, 2, 3)
        }
    }

    @Test
    fun cacherCountsAddedAndAlreadyCachedTiles() = runTest {
        val store = FakeStore()
        val cacher = OfflineTileCacher(store, FakeFetcher(), maxTiles = 20)

        val result = cacher.cache(london)

        assertThat(result.total).isAtMost(20)
        assertThat(result.added).isEqualTo(result.total)
        assertThat(result.alreadyCached).isEqualTo(0)
        assertThat(result.failed).isEqualTo(0)
    }

    @Test
    fun secondRunDownloadsNothing() = runTest {
        val store = FakeStore()
        val fetcher = FakeFetcher()
        val cacher = OfflineTileCacher(store, fetcher, maxTiles = 20)
        cacher.cache(london)
        val firstCalls = fetcher.calls

        val result = cacher.cache(london)

        assertThat(result.added).isEqualTo(0)
        assertThat(result.alreadyCached).isEqualTo(result.total)
        // No new network traffic: the whole point of the exists() check.
        assertThat(fetcher.calls).isEqualTo(firstCalls)
    }

    @Test
    fun offlineRunReportsFailuresInsteadOfThrowing() = runTest {
        val result = OfflineTileCacher(FakeStore(), FakeFetcher(offline = true), maxTiles = 10)
            .cache(london)

        assertThat(result.total).isGreaterThan(0)
        assertThat(result.failed).isEqualTo(result.total)
        assertThat(result.added).isEqualTo(0)
        assertThat(result.isSuccess).isFalse()
    }

    @Test
    fun writeFailureIsCountedNotThrown() = runTest {
        val store = FakeStore().apply { failWrites = true }
        val result = OfflineTileCacher(store, FakeFetcher(), maxTiles = 10).cache(london)

        assertThat(result.added).isEqualTo(0)
        assertThat(result.failed).isEqualTo(result.total)
    }

    @Test
    fun aThrowingStoreDoesNotAbortTheRun() = runTest {
        // A locked SQLite database is a real failure mode; it must cost one tile, not the job.
        val throwingStore = object : TileStore {
            var seen = 0
            override fun exists(tile: TileIndex): Boolean {
                seen++
                throw IllegalStateException("database is locked")
            }
            override fun save(tile: TileIndex, data: ByteArray): Boolean =
                throw IllegalStateException("database is locked")
        }
        val result = OfflineTileCacher(throwingStore, FakeFetcher(), maxTiles = 5).cache(london)

        assertThat(throwingStore.seen).isGreaterThan(0)
        // exists() failing is treated as "not cached", so the fetch succeeds and the save fails.
        assertThat(result.failed).isEqualTo(result.total)
    }

    @Test
    fun progressIsReportedForEveryTile() = runTest {
        val seen = mutableListOf<Pair<Int, Int>>()
        val cacher = OfflineTileCacher(FakeStore(), FakeFetcher(), maxTiles = 6)

        val result = cacher.cache(london) { done, total -> seen.add(done to total) }

        assertThat(seen).hasSize(result.total)
        assertThat(seen.first().first).isEqualTo(1)
        assertThat(seen.last().first).isEqualTo(result.total)
        seen.forEach { (_, total) -> assertThat(total).isEqualTo(result.total) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun cancellationStopsTheRunAndReportsWhatCompleted() = runTest {
        val store = FakeStore()
        val fetcher = object : TileFetcher {
            var calls = 0
            override fun fetch(tile: TileIndex): ByteArray? {
                calls++
                return byteArrayOf(1)
            }
        }
        val cacher = OfflineTileCacher(store, fetcher, maxTiles = 60)
        var cancelled: CacheResult? = null

        val job = launch {
            cancelled = cacher.cache(london) { done, _ ->
                // Cancel from inside the progress callback, after a few tiles.
                if (done == 3) throw kotlinx.coroutines.CancellationException("stop")
            }
        }
        job.join()

        assertThat(cancelled).isNotNull()
        assertThat(cancelled!!.cancelled).isTrue()
        assertThat(cancelled!!.added).isAtMost(3)
        assertThat(fetcher.calls).isAtMost(3)
    }

    @Test
    fun degenerateBoundsStillCacheSomething() = runTest {
        // A single GPS point, the shape that made the old code fail.
        val result = OfflineTileCacher(FakeStore(), FakeFetcher(), maxTiles = 250).cache(london)

        assertThat(result.total).isGreaterThan(1)
        assertThat(result.added).isEqualTo(result.total)
    }

    @Test
    fun unknownZoomRangeYieldsNothingRatherThanThrowing() = runTest {
        val result = OfflineTileCacher(FakeStore(), FakeFetcher(), maxTiles = 10, zoomRange = 16..13)
            .cache(london)

        assertThat(result.total).isEqualTo(0)
        assertThat(result.isSuccess).isTrue()
    }

    @Test
    fun cacheResultIsSuccessOnlyWithNoFailuresAndNoCancellation() {
        assertThat(CacheResult(10, 10, 0, 0).isSuccess).isTrue()
        assertThat(CacheResult(10, 5, 4, 1).isSuccess).isFalse()
        assertThat(CacheResult(10, 5, 4, 0, cancelled = true).isSuccess).isFalse()
    }

    @Test
    fun emptyBoxWithNoTilesIsAQuietSuccess() = runTest {
        val empty = RouteBounds(0.0, 0.0, 0.0, 0.0)
        val result = OfflineTileCacher(FakeStore(), FakeFetcher(), maxTiles = 0).cache(empty)
        assertThat(result.total).isEqualTo(0)
    }

    @Test
    fun defaultBudgetMatchesTheDocumentedCap() {
        assertThat(TileGrid.DEFAULT_MAX_TILES).isEqualTo(250)
        assertThat(TileGrid.DEFAULT_ZOOM_RANGE).isEqualTo(13..16)
    }
}
