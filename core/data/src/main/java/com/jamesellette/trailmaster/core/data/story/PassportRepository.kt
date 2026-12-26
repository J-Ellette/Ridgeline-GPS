/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.story

import com.jamesellette.trailmaster.core.data.hazards.ParkPlaceCatalog
import com.jamesellette.trailmaster.core.data.historic.HistoricRepository
import com.jamesellette.trailmaster.core.data.repository.EntitlementRepository
import com.jamesellette.trailmaster.core.data.repository.LongDistanceRepository
import com.jamesellette.trailmaster.core.data.repository.ORIGIN_IMPORTED
import com.jamesellette.trailmaster.core.data.repository.ORIGIN_RECORDED
import com.jamesellette.trailmaster.core.data.repository.PoiRepository
import com.jamesellette.trailmaster.core.data.repository.TrailRepository
import com.jamesellette.trailmaster.core.database.dao.PassportDao
import com.jamesellette.trailmaster.core.database.dao.StoryDao
import com.jamesellette.trailmaster.core.database.entity.PassportCoverageEntity
import com.jamesellette.trailmaster.core.database.entity.PassportSummitEntity
import com.jamesellette.trailmaster.core.database.entity.RecordingEntity
import com.jamesellette.trailmaster.core.model.AccessTier
import com.jamesellette.trailmaster.core.model.AccomplishmentSource
import com.jamesellette.trailmaster.core.model.BoundingBox
import com.jamesellette.trailmaster.core.model.Coverage
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.HikeCoverage
import com.jamesellette.trailmaster.core.model.LandManager
import com.jamesellette.trailmaster.core.model.LineProgresses
import com.jamesellette.trailmaster.core.model.LinePassport
import com.jamesellette.trailmaster.core.model.Passport
import com.jamesellette.trailmaster.core.model.PassportHike
import com.jamesellette.trailmaster.core.model.PassportReport
import com.jamesellette.trailmaster.core.model.PassportTrail
import com.jamesellette.trailmaster.core.model.PoiCategory
import com.jamesellette.trailmaster.core.model.SavedList
import com.jamesellette.trailmaster.core.model.Trail
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/**
 * The Personal Trail Passport (Session E03), worked out on the phone. Each finished recording is matched once to
 * the trails and peaks it passes, and what it walked is kept on its own ([PassportDao]): a deleted hike takes
 * only its own rows with it, an edited or replaced one (a new end time or length) and any change to the trail
 * files are matched again. The report is then built from those rows ([Passport.build]). Nothing leaves the phone.
 */
@Singleton
class PassportRepository @Inject constructor(
    private val dao: PassportDao,
    private val storyDao: StoryDao,
    private val trails: TrailRepository,
    private val pois: PoiRepository,
    private val progress: TrailProgressRepository,
    private val longDistance: LongDistanceRepository,
    private val historic: HistoricRepository,
    private val parks: ParkPlaceCatalog,
    private val entitlements: EntitlementRepository,
) {
    private val lock = Mutex()

    /** Changes when a finished recording is added, deleted, edited or replaced, so the screen can rebuild. */
    fun changes(): Flow<List<String>> = dao.observeFinished()
        .map { list -> list.map { "${it.id}|${it.endedAt?.toEpochMilli()}|${it.distanceMeters}|${it.name}" } }
        .distinctUntilChanged()

    /**
     * Matches every recording not matched yet, or changed since; returns how many were matched. Pro only: after a
     * lapse what was matched stays readable ([report]) and new hikes simply aren't added.
     */
    suspend fun refresh(): Int = if (entitlements.tier.value != AccessTier.PRO) 0 else lock.withLock {
        withContext(Dispatchers.Default) {
            val version = storyDao.regionVersions().joinToString(",")
            val counted = dao.counted().associate { it.recordingId to it.signature }
            var n = 0
            for (r in dao.finished()) {
                val signature = signature(r, version)
                if (counted[r.id] == signature) continue
                count(r, signature)
                n++
            }
            n
        }
    }

    private fun signature(r: RecordingEntity, version: String) = "$version|${r.endedAt?.toEpochMilli()}|${r.distanceMeters}|${r.startedAt.toEpochMilli()}"

    private suspend fun count(r: RecordingEntity, signature: String) {
        val segments = TrailProgressRepository.segments(storyDao.trackSpots(r.id))
        val points = segments.flatten()
        val box = BoundingBox.of(points)
        if (box == null || points.size < 2) {
            dao.replace(r.id, signature, emptyList(), emptyList())
            return
        }
        val pad = 0.0005
        val area = BoundingBox(box.south - pad, box.west - pad, box.north + pad, box.east + pad)
        val nearby = trails.trailsInArea(area, limit = 2_000).first().map { Passport.trail(it) }
        val coverage = Passport.coverage(r.id, segments, nearby).map { PassportCoverageEntity(it.recordingId, it.trailId, it.bits.size, Coverage.pack(it.bits)) }
        val peakPad = Passport.SUMMIT_METERS / 111_000.0 * 2
        val peaks = runCatching {
            pois.poisInArea(BoundingBox(box.south - peakPad, box.west - peakPad, box.north + peakPad, box.east + peakPad), setOf(PoiCategory.PEAK), limit = 5_000).first()
        }.getOrDefault(emptyList())
        val summits = Passport.summitsReached(segments, peaks).map { PassportSummitEntity(r.id, it.id) }
        dao.replace(r.id, signature, coverage, summits)
    }

    /** The whole passport, from what's been matched. Call [refresh] first for the newest hikes. */
    suspend fun report(zone: ZoneId = ZoneId.systemDefault()): PassportReport = withContext(Dispatchers.Default) {
        val recordings = dao.finished()
        val recordedByPoints = dao.withAccuracy().toSet()
        val hikes = recordings.map { r ->
            val source = when (r.origin) {
                ORIGIN_RECORDED -> AccomplishmentSource.RECORDED
                ORIGIN_IMPORTED -> AccomplishmentSource.IMPORTED
                // From before origins were kept: a phone's own fixes carry their accuracy, a file's don't.
                else -> if (r.id in recordedByPoints) AccomplishmentSource.RECORDED else AccomplishmentSource.IMPORTED
            }
            PassportHike(r.id, r.name, r.startedAt, r.distanceMeters, source)
        }
        val rows = dao.coverage()
        val done = trails.observeSavedTrails(SavedList.DONE).first()
        val doneIds = done.map { it.id }.toSet()
        val byHike = progress.observeAll().first().filterValues { it.doneRecordingId != null }.keys
        val ids = (rows.map { it.trailId } + doneIds).distinct()
        val loaded = HashMap<String, Trail>()
        done.forEach { loaded[it.id] = it }
        for (id in ids) if (id !in loaded) trails.observeTrail(id).first()?.let { loaded[id] = it }
        val regions = ids.chunked(900).flatMap { dao.regionsOf(it) }.groupBy({ it.trailId }, { it.regionCode })
        val regionRows = storyDao.observeRegionsDone().first()
        val parkNames = HashMap<String, String?>()
        val passportTrails = ids.mapNotNull { id ->
            val t = loaded[id] ?: return@mapNotNull null
            val park = if (t.landManager == LandManager.NATIONAL_PARK) parkNames.getOrPut(id) { parkName(t) } else null
            Passport.trail(t, regionCode = regions[id]?.firstOrNull(), parkName = park, markedDone = id in doneIds, doneByHike = id in byHike)
        }
        val coverage = rows.map { HikeCoverage(it.recordingId, it.trailId, Coverage.unpack(it.bits, it.samples)) }
        val summitRows = dao.summits().groupBy({ it.poiId }, { it.recordingId })
        val summits = summitRows.mapNotNull { (poiId, hikeIds) -> runCatching { pois.observePoi(poiId).first() }.getOrNull()?.let { it to hikeIds } }
        Passport.build(
            trails = passportTrails,
            hikes = hikes,
            coverage = coverage,
            summits = summits,
            scenic = scenic(),
            journeys = journeys(),
            regionNames = regionRows.associate { it.code to it.name },
            regionTotals = regionRows.associate { it.code to it.total },
            zone = zone,
        )
    }

    /** The national park a trail is in: the nearest NPS visitor center or campground's park, within 30 km. */
    private suspend fun parkName(t: Trail): String? = runCatching {
        parks.nearby(t.start, PARK_KM).first().firstNotNullOfOrNull { it.poi.details["park_name"]?.takeIf { n -> n.isNotBlank() } }
    }.getOrNull()

    /** Progress along the National Scenic Trails in the long-distance routes file. */
    private suspend fun scenic(): List<LinePassport> = runCatching {
        longDistance.observeRoutes().first().filter { Passport.isScenicTrail(it.name) }.mapNotNull { s ->
            val route = longDistance.observeRoute(s.id).first() ?: return@mapNotNull null
            val parts = route.sections.map { it.geometry to Coverage.WITHIN_METERS }
            val near = near(parts)
            if (near.isEmpty()) return@mapNotNull null
            LinePassport(route.id, route.name, LineProgresses.of(parts, near))
        }
    }.getOrDefault(emptyList())

    /** Progress along the historic journeys a hike has come near (Session 23G's radius by how sure each line is). */
    private suspend fun journeys(): List<LinePassport> = runCatching {
        historic.journeys().mapNotNull { j ->
            val parts = j.segments.map { it.line to LineProgresses.historicRadius(it.confidence) }
            val near = near(parts)
            if (near.isEmpty()) return@mapNotNull null
            LinePassport(j.id, j.title, LineProgresses.of(parts, near))
        }
    }.getOrDefault(emptyList())

    private suspend fun near(parts: List<Pair<List<GeoPoint>, Double>>): List<List<List<GeoPoint>>> =
        if (parts.isEmpty()) emptyList() else progress.tracksNear(parts)

    private companion object {
        const val PARK_KM = 30.0
    }
}
