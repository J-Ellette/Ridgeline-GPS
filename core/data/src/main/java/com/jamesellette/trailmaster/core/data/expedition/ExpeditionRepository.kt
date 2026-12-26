/*
 * Copyright (c) 2026 Ridgeline GPS. All rights reserved.
 *
 * Proprietary and confidential. Unauthorized copying, modification, distribution,
 * or use of this file, via any medium, is strictly prohibited.
 */
package com.jamesellette.trailmaster.core.data.expedition

import com.jamesellette.trailmaster.core.data.navigation.FollowResume
import com.jamesellette.trailmaster.core.data.repository.RecordingRepository
import com.jamesellette.trailmaster.core.data.repository.RouteRepository
import com.jamesellette.trailmaster.core.database.dao.ExpeditionDao
import com.jamesellette.trailmaster.core.database.dao.StoryDao
import com.jamesellette.trailmaster.core.database.entity.ExpeditionCorrectionEntity
import com.jamesellette.trailmaster.core.database.entity.ExpeditionDayEntity
import com.jamesellette.trailmaster.core.database.entity.ExpeditionEntity
import com.jamesellette.trailmaster.core.model.Expedition
import com.jamesellette.trailmaster.core.model.ExpeditionCheckKind
import com.jamesellette.trailmaster.core.model.ExpeditionDay
import com.jamesellette.trailmaster.core.model.ExpeditionJournal
import com.jamesellette.trailmaster.core.model.ExpeditionStatus
import com.jamesellette.trailmaster.core.model.Expeditions
import com.jamesellette.trailmaster.core.model.FollowKind
import com.jamesellette.trailmaster.core.model.FollowTarget
import com.jamesellette.trailmaster.core.model.GeoPoint
import com.jamesellette.trailmaster.core.model.JournalCorrection
import com.jamesellette.trailmaster.core.model.JournalKind
import com.jamesellette.trailmaster.core.model.JournalPoint
import com.jamesellette.trailmaster.core.model.JournalTrack
import com.jamesellette.trailmaster.core.model.RecordingStatus
import com.jamesellette.trailmaster.core.model.distanceMeters
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import java.time.Clock
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Expeditions on the phone (Session E02): the record, its days, where the hiker last was along the route, and
 * the journal's corrections. Nothing leaves the phone. The progress along the route is written while following
 * (every [Expeditions.KEEP_EVERY_METERS] or [Expeditions.KEEP_EVERY]), so after an app restart, a reboot or a
 * night with the phone off, following resumes on the right leg of an out-and-back and on the right day.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class ExpeditionRepository @Inject constructor(
    private val dao: ExpeditionDao,
    private val storyDao: StoryDao,
    private val recordings: RecordingRepository,
    private val routes: RouteRepository,
    private val clock: Clock,
) : FollowResume {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()

    fun observeAll(): Flow<List<Expedition>> = combine(dao.observeAll(), dao.observeAllDays()) { list, days ->
        val byId = days.groupBy { it.expeditionId }
        list.map { it.asModel(byId[it.id].orEmpty()) }
    }

    fun observe(id: Long): Flow<Expedition?> = combine(dao.observe(id), dao.observeDays(id)) { e, days -> e?.asModel(days) }

    /** The route's expedition: the one under way or planned, else the latest. */
    fun observeForRoute(routeId: Long): Flow<Expedition?> = dao.observeForRoute(routeId).flatMapLatest { list ->
        val pick = list.firstOrNull { it.status != ExpeditionStatus.FINISHED.name } ?: list.firstOrNull()
        pick?.let { observe(it.id) } ?: flowOf(null)
    }

    /** The expedition on the trail, if any. */
    val active: StateFlow<Expedition?> = dao.observeActive().flatMapLatest { e -> e?.let { observe(it.id) } ?: flowOf(null) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    fun observeCorrections(id: Long): Flow<List<JournalCorrection>> = dao.observeCorrections(id).map { list ->
        list.mapNotNull { c -> JournalKind.entries.firstOrNull { it.name == c.itemKind }?.let { JournalCorrection(it, c.itemId, c.day) } }
    }

    suspend fun create(routeId: Long, name: String, days: List<ExpeditionDay>, startDate: LocalDate, timeZone: String): Long {
        val now = clock.instant()
        val e = Expedition(routeId = routeId, name = name, startDate = startDate, timeZone = timeZone, days = days, createdAt = now, updatedAt = now)
        return dao.create(e.asEntity(), days.map { it.asEntity(0) })
    }

    /** Changes the expedition with [change], read fresh from the database. */
    suspend fun update(id: Long, change: (Expedition) -> Expedition) = lock.withLock {
        val current = load(id) ?: return@withLock
        val next = change(current).copy(id = id, updatedAt = clock.instant())
        dao.save(next.asEntity(), next.days.map { it.asEntity(id) })
    }

    /** Sets off (or carries on) on day [day]. Only one expedition is on the trail: any other goes back to planning. */
    suspend fun start(id: Long, day: Int) {
        lock.withLock {
            dao.active()?.takeIf { it.id != id }?.let { other -> dao.update(other.copy(status = ExpeditionStatus.PLANNING.name, updatedAt = clock.instant())) }
        }
        update(id) { e ->
            e.copy(
                status = ExpeditionStatus.ACTIVE,
                currentDay = day.coerceIn(1, maxOf(1, e.dayCount)),
                startedAt = e.startedAt ?: clock.instant(),
                // Starting a later day again than the progress says (after a correction): resume from its start.
                lastAlongMeters = e.day(day)?.let { d -> e.lastAlongMeters?.takeIf { it in d.fromMeters - Expeditions.ARRIVED_METERS..d.toMeters } ?: d.fromMeters },
                lastAlongAt = clock.instant(),
            )
        }
    }

    suspend fun finish(id: Long) = update(id) { it.copy(status = ExpeditionStatus.FINISHED, finishedAt = clock.instant()) }

    suspend fun setReviewed(id: Long, kind: ExpeditionCheckKind, reviewed: Boolean) =
        update(id) { it.copy(reviewed = if (reviewed) it.reviewed + kind else it.reviewed - kind) }

    /** The journal's correction: [itemId] to [day], or with null, left out of the expedition. */
    suspend fun correct(id: Long, kind: JournalKind, itemId: Long, day: Int?) = dao.setCorrection(ExpeditionCorrectionEntity(id, kind.name, itemId, day))

    /** Back to where the journal would put it. */
    suspend fun automatic(id: Long, kind: JournalKind, itemId: Long) = dao.clearCorrection(id, kind.name, itemId)

    suspend fun delete(id: Long) = dao.delete(id)

    /**
     * The journal, again whenever the expedition, its corrections or the recordings change. Recordings from a
     * day before the first day to two days after the last (or now, while on the trail) are considered;
     * the tracks are read, never written.
     */
    fun observeJournal(id: Long): Flow<ExpeditionJournal?> =
        combine(observe(id), observeCorrections(id), recordings.observeRecordings()) { e, c, r -> Triple(e, c, r) }
            .mapLatest { (e, corrections, all) ->
                e ?: return@mapLatest null
                val (from, until) = Expeditions.window(e, clock.instant())
                val candidates = all.filter { r ->
                    !r.startedAt.isBefore(from) && r.startedAt.isBefore(until) && (r.status == RecordingStatus.FINISHED || r.status == RecordingStatus.RECORDING || r.status == RecordingStatus.PAUSED)
                }
                val tracks = candidates.map { r ->
                    val points = thin(recordings.observeTrackPoints(r.id).first().sortedBy { it.timestamp }.map { it.point })
                    JournalTrack(r.id, r.name, r.startedAt, r.endedAt, r.distanceMeters, r.movingTimeMillis, r.ascentMeters, points)
                }
                val points = candidates.flatMap { r ->
                    recordings.observeMarkers(r.id).first().map { m -> JournalPoint(JournalKind.MARKER, m.id, r.id, m.time, m.point, m.label) } +
                        storyDao.photos(r.id).map { p -> JournalPoint(JournalKind.PHOTO, p.id, r.id, p.takenAt, p.lat?.let { lat -> p.lon?.let { GeoPoint(lat, it) } }, p.file) }
                }
                val line = routeLine(e.routeId)
                Expeditions.journal(e, line, tracks, points, corrections)
            }

    /** The route's line, as following uses it; empty once the route is deleted (the journal then goes by date). */
    suspend fun routeLine(routeId: Long): List<GeoPoint> = routes.observeRoute(routeId).first()?.let { r ->
        r.geometry.ifEmpty { r.waypoints.sortedBy { it.order }.map { it.point } }
    }.orEmpty()

    // --- FollowResume: progress along the route while following it ---

    override suspend fun resumeAlong(target: FollowTarget): Double? =
        active.value?.takeIf { it.matches(target) }?.lastAlongMeters ?: dao.active()?.let { e ->
            e.lastAlongMeters.takeIf { target.kind == FollowKind.ROUTE && !target.reversed && target.id == e.routeId.toString() }
        }

    override fun onAlong(target: FollowTarget, alongMeters: Double) {
        val e = active.value ?: return
        if (!e.matches(target)) return
        val now = clock.instant()
        if (!Expeditions.worthKeeping(e, alongMeters, now)) return
        scope.launch {
            lock.withLock {
                val current = dao.active()?.takeIf { it.id == e.id } ?: return@withLock
                val model = current.asModel(dao.days(e.id))
                if (!Expeditions.worthKeeping(model, alongMeters, now)) return@withLock
                dao.update(Expeditions.progress(model, alongMeters, now).asEntity())
            }
        }
    }

    private fun Expedition.matches(target: FollowTarget) =
        status == ExpeditionStatus.ACTIVE && target.kind == FollowKind.ROUTE && !target.reversed && target.id == routeId.toString()

    private suspend fun load(id: Long): Expedition? = dao.get(id)?.asModel(dao.days(id))

    private companion object {
        /** Track points for the journal's matching: one every this far is plenty. */
        const val THIN_METERS = 25.0

        fun thin(points: List<GeoPoint>): List<GeoPoint> {
            if (points.size <= 2) return points
            val out = ArrayList<GeoPoint>(points.size / 4 + 2)
            out += points.first()
            for (p in points) if (distanceMeters(out.last(), p) >= THIN_METERS) out += p
            if (out.last() != points.last()) out += points.last()
            return out
        }
    }
}

private fun ExpeditionEntity.asModel(days: List<ExpeditionDayEntity>) = Expedition(
    id = id,
    routeId = routeId,
    name = name,
    startDate = runCatching { LocalDate.parse(startDate) }.getOrDefault(LocalDate.ofEpochDay(0)),
    timeZone = timeZone,
    departTime = LocalTime.of((departMinutes / 60).coerceIn(0, 23), (departMinutes % 60).coerceIn(0, 59)),
    status = ExpeditionStatus.entries.firstOrNull { it.name == status } ?: ExpeditionStatus.PLANNING,
    days = days.sortedBy { it.number }.map { it.asModel() },
    currentDay = currentDay,
    lastAlongMeters = lastAlongMeters,
    lastAlongAt = lastAlongAt,
    reviewed = reviewed.split(',').mapNotNull { k -> ExpeditionCheckKind.entries.firstOrNull { it.name == k } }.toSet(),
    startedAt = startedAt,
    finishedAt = finishedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun Expedition.asEntity() = ExpeditionEntity(
    id = id,
    routeId = routeId,
    name = name,
    startDate = startDate.toString(),
    timeZone = timeZone,
    departMinutes = departTime.hour * 60 + departTime.minute,
    status = status.name,
    currentDay = currentDay,
    lastAlongMeters = lastAlongMeters,
    lastAlongAt = lastAlongAt,
    reviewed = reviewed.joinToString(",") { it.name },
    startedAt = startedAt,
    finishedAt = finishedAt,
    createdAt = createdAt,
    updatedAt = updatedAt,
)

private fun ExpeditionDayEntity.asModel() = ExpeditionDay(
    number = number,
    name = name,
    fromMeters = fromMeters,
    toMeters = toMeters,
    campName = campName,
    campPoint = campLat?.let { lat -> campLon?.let { GeoPoint(lat, it) } },
    campPoiId = campPoiId,
    delayDays = delayDays,
    movingTime = movingSeconds?.let { Duration.ofSeconds(it) },
    startPoint = startLat?.let { lat -> startLon?.let { GeoPoint(lat, it) } },
)

private fun ExpeditionDay.asEntity(expeditionId: Long) = ExpeditionDayEntity(
    expeditionId = expeditionId,
    number = number,
    name = name,
    fromMeters = fromMeters,
    toMeters = toMeters,
    campName = campName,
    campLat = campPoint?.latitude,
    campLon = campPoint?.longitude,
    campPoiId = campPoiId,
    delayDays = delayDays,
    movingSeconds = movingTime?.seconds,
    startLat = startPoint?.latitude,
    startLon = startPoint?.longitude,
)

@Module
@InstallIn(SingletonComponent::class)
abstract class ExpeditionModule {
    @Binds
    abstract fun followResume(repository: ExpeditionRepository): FollowResume
}
