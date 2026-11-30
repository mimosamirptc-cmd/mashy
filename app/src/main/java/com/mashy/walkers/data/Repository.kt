package com.mashy.walkers.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.mashy.walkers.AppContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Single access point for all app data and business logic.
 * All numbers derive from dated daily_steps (single source of truth).
 */
class MashyRepository(
    private val db: MashyDatabase,
    private val context: Context
) {
    private val profileDao = db.profileDao()
    private val dayDao = db.dailyStepDao()
    private val walkDao = db.walkDao()
    private val requestDao = db.walkRequestDao()
    private val msgDao = db.messageDao()
    private val postDao = db.postDao()
    private val commentDao = db.postCommentDao()
    private val challengeDao = db.challengeDao()
    private val walkerDao = db.walkerDao()
    private val ratingDao = db.walkerRatingDao()
    private val contactDao = db.trustedContactDao()
    private val notifDao = db.notificationDao()
    private val groupDao = db.groupDao()
    private val routeDao = db.routeDao()
    private val healthDao = db.healthDayStepDao()
    private val blockDao = db.blockDao()
    private val sessionDao = db.liveWalkSessionDao()

    // Serialises EVERY read-modify-write on the single-row live-walk
    // session table (id = 1, upsert REPLACE), the single-row profile
    // table (id = 1, [updateProfileAtomically]) and the daily_steps /
    // health_day_steps rows: setLivePaused, addLiveSteps, addGpsPoint,
    // recordBackgroundSteps, addManualSteps, healthSync, finishLiveWalk
    // (read + clear) and discardLiveWalk / the import clear. Without
    // this, two rapid sensor or GPS events can both read steps = N and
    // both upsert N+delta1 / N+delta2, silently losing the first delta;
    // and a setLivePaused that read the session just before a clear and
    // upserts just after it resurrects a cleared session row
    // ("Walk in progress" again). Callers must acquire this mutex BEFORE
    // any DB call (never hold a Room transaction while waiting on it) so
    // no lock inversion with the DB can deadlock. TrackingService keeps
    // its own mutex (lock order service→repository).
    private val pauseMutex = Mutex()

    // Per-group seed rosters (v6): comma-separated walker ids from
    // Seed.WALKERS. Each group gets a DISTINCT subset — never the same
    // walkers for every group (g1: sara/tarek/omar/huda,
    // g2: omar/yasmin/karim/nourhan, g3: sara/huda/karim).
    private val GROUP_ROSTERS = mapOf(
        "g1" to "sara,tarek,omar,huda",
        "g2" to "omar,yasmin,karim,nourhan",
        "g3" to "sara,huda,karim"
    )

    // ------------------------------------------------------------------ setup
    suspend fun ensureSeeded() {
        if (profileDao.get() == null) {
            profileDao.upsert(ProfileEntity(freezeMonth = Dates.monthOf(Dates.todayLocalDate())))
        }
        if (walkerDao.all().isEmpty()) {
            val now = System.currentTimeMillis()
            walkerDao.upsertAll(Seed.WALKERS.map { Seed.toEntity(it, now) })
        }
        if (postDao.page(1, 0).isEmpty()) {
            val now = System.currentTimeMillis()
            for ((_, author, text) in Seed.POSTS) {
                postDao.insert(PostEntity(author = author, text = text, time = now))
            }
        }
        if (groupDao.observeAll().first().isEmpty()) {
            for ((id, name, area) in Seed.GROUPS) {
                // memberCount is the roster size at rest, + 1 for the
                // group the user joined (round 10 wrote rosterSize
                // even when joined, while groupMembers() lists the
                // roster plus "me" — the list showed 5, the count 4).
                // Join/leave still adjusts it by ±1 (Features).
                val rosterSize = GROUP_ROSTERS[id]?.split(",")?.size ?: 0
                groupDao.upsert(
                    GroupEntity(
                        id = id, name = name, area = area,
                        memberCount = rosterSize + if (id == "g1") 1 else 0,
                        joined = id == "g1", memberIds = GROUP_ROSTERS[id].orEmpty()
                    )
                )
            }
        }
        // v6 backfill: groups seeded before memberIds existed have a
        // blank roster — fill the seed groups' rosters once. Only
        // groups whose roster is still blank are touched, and only the
        // three seed ids have a roster, so a roster set by any other
        // path is never overwritten.
        for ((id, roster) in GROUP_ROSTERS) {
            val existing = groupDao.get(id)
            if (existing != null) {
                val rosterSize = roster.split(",").size
                if (existing.memberIds.isBlank()) {
                    groupDao.upsert(
                        existing.copy(
                            memberIds = roster,
                            memberCount = rosterSize + if (existing.joined) 1 else 0
                        )
                    )
                } else if (existing.memberCount != rosterSize + if (existing.joined) 1 else 0) {
                    // Repair the stale v6 seed (24, or 25 after a join
                    // on top of 24) AND the v6 off-by-one: a joined
                    // group was seeded with rosterSize while
                    // groupMembers() lists rosterSize + 1 (the user,
                    // "me"), and the old guard treated rosterSize as a
                    // legitimate value for a joined group, so the
                    // backfill never repaired it. The only legitimate
                    // at-rest value is rosterSize (+ 1 when joined, via
                    // joinGroup's ±1), so any other count is repaired
                    // to it; a join is never undone here.
                    groupDao.upsert(
                        existing.copy(
                            memberCount = rosterSize + if (existing.joined) 1 else 0
                        )
                    )
                }
            }
        }
        if (routeDao.observeAll().first().isEmpty()) {
            for ((name, area, km) in Seed.ROUTES) {
                routeDao.upsert(RouteEntity(name = name, area = area, distanceKm = km))
            }
        }
        if (challengeDao.observeAll().first().isEmpty()) {
            val today = Dates.todayLocalDate()
            val weekStart = Dates.weekStart(today)
            challengeDao.upsert(
                ChallengeEntity(
                    title = "Weekly steps",
                    type = ChallengeType.WEEKLY.name,
                    targetSteps = 56_000,
                    startDate = Dates.format(weekStart),
                    endDate = Dates.format(weekStart.plusDays(6))
                )
            )
            challengeDao.upsert(
                ChallengeEntity(
                    title = "Monthly goal days",
                    type = ChallengeType.MONTHLY.name,
                    targetGoalDays = 20,
                    startDate = Dates.format(Dates.monthStart(today)),
                    endDate = Dates.format(Dates.monthStart(today).plusMonths(1).minusDays(1))
                )
            )
        }
        // H-3 backfill (see backfillContactPhones): normalise stored
        // contact phones to the canonical +20 form. Idempotent — after
        // the first run every stored phone is already canonical.
        backfillContactPhones()
    }

    /**
     * One-time backfill for H-3: normalise every stored
     * [TrustedContactEntity.phone] with the single canonical
     * [MashyFeatures.normalisePhone] (via [AppContainer.features] —
     * this repository holds no Features instance, and Features holds
     * this repository, so the container is the only path; it is only
     * ever called after AppContainer.init, which MainActivity and all
     * workers run first). National-form rows ("0100…") and bare
     * country-code rows ("20100…") become "+20100…", so they dedup
     * against contacts already stored in +20 form instead of
     * duplicating. Rows that collide on normalised phone after
     * normalisation keep the first (lowest id) and drop the later
     * ones — the same phone-only dedup key addContact uses
     * (Features.addContact): the same number under a different name
     * is the same contact, and keeping both would text it twice on
     * SOS. The delete + re-insert keeps the original id
     * (there is no @Update on TrustedContactDao), and the whole
     * backfill runs in one transaction under [pauseMutex], so a
     * failure rolls everything back instead of half-renaming the
     * address book. Per-row failures are skipped, never aborting the
     * run. Idempotent: a second run finds every phone already
     * canonical and every key already unique, and changes nothing.
     */
    suspend fun backfillContactPhones() {
        pauseMutex.withLock {
            db.withTransaction {
                // Phone-only dedup, like addContact: contactDao.all()
                // is ORDER BY id ASC, so the first row seen for a
                // phone is the lowest id and later rows — even under
                // a different name — are dropped.
                val seenPhones = mutableSetOf<String>()
                for (c in contactDao.all()) {
                    try {
                        val phone = AppContainer.features.normalisePhone(c.phone)
                        if (!seenPhones.add(phone)) {
                            contactDao.delete(c)
                            continue
                        }
                        if (phone != c.phone) {
                            contactDao.delete(c)
                            contactDao.insert(c.copy(phone = phone))
                        }
                    } catch (_: Exception) {
                        continue
                    }
                }
            }
        }
    }

    // ------------------------------------------------------------------ profile
    fun profileFlow(): Flow<ProfileEntity?> = profileDao.observe()
    suspend fun getProfile(): ProfileEntity = profileDao.get() ?: ProfileEntity().also { profileDao.upsert(it) }
    suspend fun updateProfile(profile: ProfileEntity) = profileDao.update(profile)

    /** Atomic profile read-modify-write: the read, the transform and the
     * upsert run under [pauseMutex], so two concurrent settings saves
     * (e.g. name/city Save racing weight Save) cannot each read the same
     * stale snapshot and have the second upsert silently clobber the
     * first. UI code must use this instead of getProfile().copy() +
     * updateProfile(). Plain [updateProfile] stays for callers that
     * already hold a fresh row (none left in the UI; internal callers
     * below use this method too). */
    suspend fun updateProfileAtomically(transform: (ProfileEntity) -> ProfileEntity) {
        pauseMutex.withLock {
            val current = getProfile()
            profileDao.update(transform(current))
        }
    }

    // ------------------------------------------------------------------ daily steps
    suspend fun today(): DailyStepEntity {
        val date = Dates.today()
        return dayDao.get(date) ?: run {
            val goal = getProfile().goal
            DailyStepEntity(date = date, goal = goal).also { dayDao.upsert(it) }
        }
    }

    fun todayFlow(): Flow<DailyStepEntity?> = dayDao.observe(Dates.today())

    suspend fun addManualSteps(date: String, steps: Int) {
        if (steps <= 0) return
        // Same read-modify-write race as recordBackgroundSteps (a sensor
        // background step landing during a manual add loses one delta):
        // serialise under pauseMutex.
        pauseMutex.withLock {
            val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = getProfile().goal)
            dayDao.upsert(row.copy(steps = row.steps + steps, manualSteps = row.manualSteps + steps))
        }
    }

    /** Background steps counted by the hardware sensor outside a live walk.
     * They go in their own bucket ([DailyStepEntity.backgroundSteps]) — never
     * into liveWalkSteps, so live-walk totals stay honest. */
    suspend fun recordBackgroundSteps(steps: Int) {
        if (steps <= 0) return
        // Same read-modify-write race as addLiveSteps (two rapid sensor
        // deltas can both read the same row): serialise under pauseMutex.
        pauseMutex.withLock {
            val date = Dates.today()
            val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = getProfile().goal)
            dayDao.upsert(row.copy(steps = row.steps + steps, backgroundSteps = row.backgroundSteps + steps))
        }
    }

    /** Add steps from a source, keeping the per-source breakdown.
     * Call ONLY while holding [pauseMutex] (finishLiveWalk already does
     * — it is the only caller; healthSync inlines its own day-row
     * upsert and never calls this, so do not assume it is a lock-holder
     * for this function): this is a read-modify-write on the day
     * row, and an unlocked call would race recordBackgroundSteps /
     * addManualSteps / a concurrent healthSync. */
    private suspend fun addSteps(date: String, steps: Int, source: StepSource) {
        if (steps <= 0) return
        val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = getProfile().goal)
        val updated = when (source) {
            StepSource.BUILTIN -> row.copy(steps = row.steps + steps, liveWalkSteps = row.liveWalkSteps + steps)
            StepSource.HEALTH -> row.copy(steps = row.steps + steps, healthSteps = row.healthSteps + steps)
            StepSource.MANUAL -> row.copy(steps = row.steps + steps, manualSteps = row.manualSteps + steps)
        }
        dayDao.upsert(updated)
    }

    suspend fun rangeSteps(from: String, to: String): Int = dayDao.sumRange(from, to)
    suspend fun daysInRange(from: String, to: String): List<DailyStepEntity> = dayDao.range(from, to)

    /**
     * All daily-steps rows, bounded below by the earliest date that
     * actually has data (MIN(date)) instead of the old 2000-01-01
     * floor, so the read covers only real data, not 26 empty years.
     * Empty table -> empty list, with no range read at all. Used by
     * the lifetime stats load and [computeStreak], which used to each
     * re-read the same full range per stats load.
     */
    suspend fun lifetimeDailySteps(): List<DailyStepEntity> {
        val from = dayDao.earliestDate() ?: return emptyList()
        return dayDao.range(from, Dates.today())
    }

    // ------------------------------------------------------------------ streak
    suspend fun computeStreak(): Streak.Result = computeStreak(lifetimeDailySteps())

    /** Streak over already-loaded rows, so a caller that already read
     * the lifetime table (e.g. Profile's stats load) does not re-read
     * the same rows a second time (A4-20). */
    suspend fun computeStreak(rows: List<DailyStepEntity>): Streak.Result {
        val today = Dates.todayLocalDate()
        // Simulation always starts from the fixed initial grant (1); the
        // monthly grants inside the simulation reproduce the stored balance.
        return Streak.fromDailySteps(rows, startingFreezes = 1, today = today)
    }

    /** Recompute streak after a day boundary and persist the remaining freezes. */
    suspend fun refreshStreakFreezes() {
        val result = computeStreak()
        updateProfileAtomically { profile ->
            if (profile.streakFreezes != result.freezesLeft) {
                profile.copy(streakFreezes = result.freezesLeft, freezeMonth = Dates.monthOf(Dates.todayLocalDate()))
            } else {
                profile
            }
        }
    }

    // ------------------------------------------------------------------ live walk
    suspend fun getLiveSession(): LiveWalkSessionEntity? = pauseMutex.withLock { sessionDao.get() }

    suspend fun startLiveWalk(kind: WalkKind, buddyId: String?, requestId: Long?): LiveWalkSessionEntity {
        // NEVER overwrite an existing live session: a second start (e.g. a
        // Buddy accept landing while a walk is already running) must return
        // the session that is already live, unchanged. The whole
        // check-then-act runs under pauseMutex: unlocked, two concurrent
        // starts could both read null and the second REPLACE upsert would
        // overwrite the first's kind/buddyId/requestId — and a start whose
        // upsert landed just before finishLiveWalk/discardLiveWalk's
        // locked clear() would have its brand-new session wiped.
        return pauseMutex.withLock {
            sessionDao.get()?.let { return@withLock it }
            val now = System.currentTimeMillis()
            val session = LiveWalkSessionEntity(
                startedAt = now, kind = kind.name, buddyId = buddyId,
                requestId = requestId, lastStepAt = now, lastStepAtMs = now
            )
            sessionDao.upsert(session)
            session
        }
    }

    suspend fun addLiveSteps(count: Int) {
        // Serialised under pauseMutex: two rapid sensor events must not
        // both read steps = N and upsert N+delta1 / N+delta2, losing one.
        pauseMutex.withLock {
            val s = sessionDao.get() ?: return@withLock
            val now = System.currentTimeMillis()
            sessionDao.upsert(
                s.copy(
                    steps = s.steps + count,
                    lastStepAt = now,
                    lastStepAtMs = now
                )
            )
        }
    }

    suspend fun addGpsPoint(lat: Double, lng: Double) {
        // Same race as addLiveSteps (two GPS points, one read, one lost
        // point / lost distance): serialise under pauseMutex.
        pauseMutex.withLock {
            val s = sessionDao.get() ?: return@withLock
            val points = decodePoints(s.routeJson).toMutableList()
            val prev = points.lastOrNull()
            var km = s.gpsKm
            if (prev != null) km += haversineKm(prev.first, prev.second, lat, lng)
            points += lat to lng
            sessionDao.upsert(s.copy(routeJson = Json.encodeToString(points.map { listOf(it.first, it.second) }), gpsKm = km))
        }
    }

    /** Pause or resume the live walk. [auto] marks a pause started by
     * the automatic no-steps pause (TrackingService auto-pause checker);
     * manual paths use the default false. A pause stores pausedByAuto =
     * [auto]; a resume always clears it. */
    suspend fun setLivePaused(paused: Boolean, auto: Boolean = false) {
        // The whole read-modify-write runs under pauseMutex: this is the
        // single serialisation point for ALL pause writers (UI togglePause
        // plus TrackingService pause/resume/auto-pause/auto-resume).
        pauseMutex.withLock {
            val s = sessionDao.get() ?: return@withLock
            if (paused == s.paused) {
                // A pre-v4 row can be paused with no pause start (paused
                // across the v3→v4 upgrade): backfill it so finishLiveWalk
                // banks the open interval instead of 0. The banked total
                // is untouched — only the missing start is repaired.
                // Also repair the auto flag when it disagrees (e.g. the
                // auto-pause checker firing while a manual pause is
                // already in effect): the flag describes who started
                // the current pause, not who called most recently.
                if (paused && (s.pausedSinceMs == 0L || s.pausedByAuto != auto)) {
                    sessionDao.upsert(
                        s.copy(
                            pausedSinceMs = if (s.pausedSinceMs == 0L) System.currentTimeMillis() else s.pausedSinceMs,
                            pausedByAuto = auto
                        )
                    )
                }
                return@withLock
            }
            val now = System.currentTimeMillis()
            if (paused) {
                // Pausing: persist when the pause started, so the interval
                // survives process death (finishLiveWalk banks it from the
                // persisted field), and record whether the pause was
                // automatic or manual.
                sessionDao.upsert(s.copy(paused = true, pausedSinceMs = now, pausedByAuto = auto))
            } else {
                // Resuming: bank the interval that just ended, clear it,
                // and clear the auto-pause flag — the walk is live again.
                val extra = if (s.pausedSinceMs > 0) (now - s.pausedSinceMs).coerceAtLeast(0L) else 0L
                sessionDao.upsert(s.copy(paused = false, totalPausedMs = s.totalPausedMs + extra, pausedSinceMs = 0, pausedByAuto = false))
            }
        }
    }

    /**
     * Finish the live walk. Steps are split across midnight (Cairo) so each
     * day gets its own share. The walk is only cleared after a successful save.
     * Returns the saved walk, or null if there was no session.
     *
     * The whole finish runs under [pauseMutex] and inside one Room
     * transaction, retried up to 3 times on a transient failure: the
     * session read, the step banking, the walk insert, the request
     * completion and the session clear are one atomic unit, so a throw
     * after the insert rolls the insert back instead of leaving the
     * session uncleared for a retry that would insert a duplicate
     * walk — and [findFinishedWalkForSession] also catches a walk a
     * previous attempt did commit, returning it instead of inserting
     * again. The finished walk stores the session's request id (H-2),
     * so the rating / completion binding can match by request instead
     * of by closest start time. Cancellation is never retried.
     */
    suspend fun finishLiveWalk(): WalkEntity? {
        // The WHOLE finish runs under pauseMutex: the session read, the
        // paused-fields duration computation and the clear are one atomic
        // unit. Otherwise steps arriving mid-finish (or a setLivePaused
        // that read just before the clear) can vanish from the saved walk
        // or resurrect the cleared session row.
        return pauseMutex.withLock {
            var lastError: Exception? = null
            repeat(3) { attempt ->
                try {
                    return@withLock db.withTransaction { finishLiveWalkLocked() }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    if (attempt < 2) delay(100L * (attempt + 1))
                }
            }
            throw lastError ?: IllegalStateException("finishLiveWalk failed")
        }
    }

    /**
     * One finish attempt. Call ONLY while holding [pauseMutex] and
     * inside a Room transaction (finishLiveWalk provides both, the
     * same shape as [deleteWalk]): the step banking, the insert, the
     * request completion and the session clear commit or roll back
     * together, so a mid-finish failure can be retried cleanly.
     */
    private suspend fun finishLiveWalkLocked(): WalkEntity? {
        val s = sessionDao.get() ?: return null
        // Idempotency: a previous attempt may already have committed
        // this session's walk (a failure surfacing after the commit).
        // Return that walk instead of inserting a duplicate — and
        // clear the stale session so a further retry finds nothing.
        findFinishedWalkForSession(s)?.let { existing ->
            sessionDao.clear()
            return existing
        }
        val now = System.currentTimeMillis()
        // Paused time is never walking time: add any interval still open
        // (finished while paused) from the PERSISTED pausedSinceMs and
        // subtract the banked total. The persisted field is what makes a
        // pause -> process death -> finish interval count correctly.
        val openPausedMs = if (s.paused && s.pausedSinceMs > 0) {
            (now - s.pausedSinceMs).coerceAtLeast(0L)
        } else 0L
        val totalPausedMs = s.totalPausedMs + openPausedMs
        val durationSec = ((now - s.startedAt - totalPausedMs) / 1000)
            .toInt().coerceIn(0, 86_400)
        // Split steps across the midnight boundary proportionally by time.
        val startDate = Dates.dateOf(s.startedAt)
        val endDate = Dates.dateOf(now)
        if (startDate == endDate) {
            addSteps(startDate, s.steps, StepSource.BUILTIN)
        } else {
            val midnight = startDate.let { Dates.parse(it).plusDays(1).atStartOfDay(Dates.CAIRO).toInstant().toEpochMilli() }
            val totalMs = (now - s.startedAt).coerceAtLeast(1)
            val beforeMs = (midnight - s.startedAt).coerceIn(0, totalMs)
            val beforeSteps = (s.steps.toLong() * beforeMs / totalMs).toInt()
            addSteps(startDate, beforeSteps, StepSource.BUILTIN)
            addSteps(endDate, s.steps - beforeSteps, StepSource.BUILTIN)
        }
        val walk = WalkEntity(
            startedAt = s.startedAt,
            endedAt = now,
            durationSec = durationSec,
            steps = s.steps,
            gpsKm = if (s.gpsKm > 0) s.gpsKm else null,
            routeJson = if (s.routeJson != "[]") s.routeJson else null,
            kind = s.kind,
            buddyId = s.buddyId,
            requestId = s.requestId,
            date = startDate,
            status = WalkStatus.FINISHED.name
        )
        val id = walkDao.insert(walk)
        // A finished Buddy walk completes its accepted walk request, so the
        // Accepted card in Buddy does not stay live forever (the
        // finish-summary / rating flow keys off this).
        if (s.kind == WalkKind.BUDDY.name && s.requestId != null) {
            val req = requestDao.get(s.requestId)
            if (req != null && req.status == RequestStatus.ACCEPTED.name) {
                requestDao.update(req.copy(status = RequestStatus.COMPLETED.name))
            }
        }
        sessionDao.clear()
        walk.copy(id = id)
    }

    /**
     * The finished walk for live session [s], if one was already
     * committed by an earlier finish attempt: same start instant,
     * kind, buddy and step count, and — for a Buddy walk — the same
     * request id. Walks page newest-first, so the scan stops at the
     * first row older than the session start: no later row can match,
     * and normally only the first page is read at all. A genuinely
     * new session can only false-match if it started in the very same
     * millisecond with the same kind, buddy and step count, which a
     * fresh session (0 steps at start, steps only added while live)
     * cannot do while the old walk's steps are already banked.
     * Call only from [finishLiveWalkLocked].
     */
    private suspend fun findFinishedWalkForSession(s: LiveWalkSessionEntity): WalkEntity? {
        var offset = 0
        while (true) {
            val page = walkDao.page(200, offset)
            for (walk in page) {
                if (walk.startedAt < s.startedAt) return null
                if (walk.startedAt != s.startedAt) continue
                if (walk.status == WalkStatus.FINISHED.name &&
                    walk.kind == s.kind && walk.buddyId == s.buddyId &&
                    walk.steps == s.steps &&
                    (s.requestId == null || walk.requestId == s.requestId)
                ) return walk
            }
            if (page.size < 200) return null
            offset += page.size
        }
    }

    suspend fun discardLiveWalk() {
        // Clearing the session row clears its pausedSinceMs too. Under
        // pauseMutex: a setLivePaused that read just before this clear
        // must not upsert just after it and resurrect the session.
        pauseMutex.withLock { sessionDao.clear() }
    }

    /** Delete a finished walk (with its steps removed from the day totals).
     * A midnight-crossing walk was SPLIT across two days by finishLiveWalk,
     * so the deletion subtracts the same per-day shares — not the full
     * steps from the start date only. The subtraction AND the row delete
     * are one atomic unit (round 10): both run under [pauseMutex] inside
     * a single Room transaction, so two concurrent deletes of the same
     * walk cannot both subtract, and a process death between the
     * subtraction and the delete rolls the subtraction back instead of
     * leaving the walk present with its steps already subtracted. */
    suspend fun deleteWalk(walkId: Long): Boolean {
        return pauseMutex.withLock {
            db.withTransaction {
                val walk = walkDao.get(walkId) ?: return@withTransaction false
                deleteWalkLocked(walk)
                true
            }
        }
    }

    /**
     * Subtract a walk's per-day step shares and delete its row. Call ONLY
     * while holding [pauseMutex] (deleteWalk and clearTestWalks already
     * do — pauseMutex is not re-entrant, so this must never take it
     * itself). The caller provides the Room transaction when one is
     * needed; deleteWalk wraps this in one, clearTestWalks wraps its
     * whole delete loop in one.
     */
    private suspend fun deleteWalkLocked(walk: WalkEntity) {
        // The per-day subtraction is a read-modify-write on daily_steps
        // (read row, subtract the per-day share, upsert) and runs under
        // pauseMutex like every other day-row writer (addManualSteps /
        // recordBackgroundSteps / healthSync / finishLiveWalk): two
        // deletes of same-day walks, or a delete landing during a
        // finish / health-sync, used to both read steps = N and have
        // the last upsert win, silently losing one subtraction and
        // leaving the day total overstated.
        for ((date, share) in splitWalkStepsByDay(walk)) {
            if (share <= 0) continue
            val row = dayDao.get(date) ?: continue
            dayDao.upsert(
                row.copy(
                    steps = (row.steps - share).coerceAtLeast(0),
                    liveWalkSteps = (row.liveWalkSteps - share).coerceAtLeast(0)
                )
            )
        }
        walkDao.delete(walk)
    }

    /** Per-day step shares for a walk, using the same proportional
     * midnight split as [finishLiveWalk]: steps before Cairo midnight go
     * to the start date, the rest to the end date. Single-day walks
     * return one share. */
    private fun splitWalkStepsByDay(walk: WalkEntity): List<Pair<String, Int>> {
        val startDate = Dates.dateOf(walk.startedAt)
        val endAt = walk.endedAt ?: return listOf(startDate to walk.steps)
        val endDate = Dates.dateOf(endAt)
        if (startDate == endDate) return listOf(startDate to walk.steps)
        val midnight = Dates.parse(startDate).plusDays(1)
            .atStartOfDay(Dates.CAIRO).toInstant().toEpochMilli()
        val totalMs = (endAt - walk.startedAt).coerceAtLeast(1)
        val beforeMs = (midnight - walk.startedAt).coerceIn(0, totalMs)
        val beforeSteps = (walk.steps.toLong() * beforeMs / totalMs).toInt()
        return listOf(startDate to beforeSteps, endDate to (walk.steps - beforeSteps))
    }

    suspend fun walksPage(limit: Int, offset: Int): List<WalkEntity> = walkDao.page(limit, offset)

    /** Total finished walks, uncapped (L-24): COUNT(*) instead of
     * paging 10,000 rows and counting them. ProfileScreen already
     * uses this (ProfileScreen.kt:138), not walksPage(10_000, 0).size. */
    suspend fun totalWalks(): Int = walkDao.count()

    /** Walks started at or after [fromMillis] (epoch ms). */
    suspend fun countWalksSince(fromMillis: Long): Int = walkDao.countSince(fromMillis)

    /** Remove test walks (<=30 s and <=100 steps) with a backup file first. */
    suspend fun clearTestWalks(): Int {
        // The test-walk collection, the snapshot and the fingerprint are
        // captured together, under pauseMutex inside one transaction:
        // collecting first and snapshotting later (the old shape)
        // missed a walk finishing mid-loop, and paging by offset while
        // rows were being added could skip a row. Paging inside the
        // lock is safe — no writer can interleave while it is held.
        // The snapshot and the deletes are still not one step, because
        // the auto-backup file write is blocking I/O and the lock cannot
        // be held across it: (1) capture snapshot + fingerprint under
        // the lock; (2) release the lock and write the auto-backup file;
        // (3) re-acquire the lock and recompute the fingerprint — if
        // anything changed in the window (a finish / health-sync /
        // manual add landing between the snapshot and the deletes),
        // ABORT without deleting anything and throw, so the UI reports
        // an error and the user can retry — deleting would drop data the
        // backup lacks, and the backup file left behind is a consistent
        // snapshot of the un-changed DB, so restoring it later is a
        // no-op; (4) otherwise delete every test walk under the same
        // lock, in one Room transaction, via the locked delete variant.
        val (testWalks, snapshot, fingerprint) = pauseMutex.withLock {
            db.withTransaction {
                Triple(
                    allWalks().filter { it.durationSec <= 30 && it.steps <= 100 },
                    exportBackupJsonUnchecked(),
                    dataFingerprint()
                )
            }
        }
        if (testWalks.isEmpty()) return 0
        // H-6: the clear snapshot goes to its OWN auto-backup file, not
        // the import-undo file — writing here used to overwrite the
        // pre-import snapshot, so import → clear → Undo restored the
        // pre-clear state instead of the pre-import state.
        Backup.writeClearAutoBackup(context, snapshot)
        return pauseMutex.withLock {
            db.withTransaction {
                if (dataFingerprint() != fingerprint) {
                    throw IllegalStateException("clear aborted: walks changed during backup")
                }
                for (w in testWalks) deleteWalkLocked(w)
                testWalks.size
            }
        }
    }

    /**
     * Cheap fingerprint of the walks + daily-step rows, used by
     * [clearTestWalks] to detect a concurrent write between its backup
     * snapshot and its deletes. Any finish / sync / manual add / delete
     * changes a walk row or a day total, so it changes this value.
     * Must be computed inside the same transaction as the snapshot it
     * is compared against. Pages through ALL walks (L-24): the old
     * 10,000-row cap let a concurrent write past row 10,000 go
     * undetected.
     */
    private suspend fun dataFingerprint(): Int {
        var h = 17
        for (w in allWalks()) {
            h = 31 * h + w.id.hashCode()
            h = 31 * h + w.steps
            h = 31 * h + w.startedAt.hashCode()
        }
        for (d in dayDao.range("2000-01-01", "2100-01-01")) {
            h = 31 * h + d.date.hashCode()
            h = 31 * h + d.steps
            h = 31 * h + d.liveWalkSteps
        }
        return h
    }

    // ------------------------------------------------------------------ Health Connect (delta-only)
    /**
     * Import the day total the Health app reports. Only the delta over what is
     * already counted (live-walk + previously imported steps) is added, so a
     * 9,000-step import after a 3,600-step live walk adds 5,400 — never double.
     * Returns the number of steps actually added.
     */
    suspend fun healthSync(app: String, reportedTotalToday: Int, date: String = Dates.today()): Int {
        // The day-row read-modify-write (read row, compute the delta over
        // what is already counted, write health_day_steps, add the delta
        // to daily_steps) runs under pauseMutex: two concurrent syncs
        // (periodic HealthSyncWorker vs a Profile syncNow / Onboarding
        // Finish) used to compute the same delta from the same
        // alreadyCounted and both add it — double-count. The Health
        // Connect permission/client calls stay outside the lock (the
        // caller does them before calling here); only the DB section is
        // locked. The profile link update below runs after the lock is
        // released, via updateProfileAtomically.
        val delta = pauseMutex.withLock {
            val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = getProfile().goal)
            // Every counted bucket counts against the reported total, including
            // manual and background steps — otherwise a manual entry is
            // imported a second time by the next sync.
            val alreadyCounted = row.liveWalkSteps + row.healthSteps + row.manualSteps + row.backgroundSteps
            val delta = (reportedTotalToday - alreadyCounted).coerceAtLeast(0)
            healthDao.upsert(
                HealthDayStepEntity(date = date, app = app, reportedSteps = reportedTotalToday, countedSteps = row.healthSteps + delta)
            )
            if (delta > 0) {
                dayDao.upsert(row.copy(steps = row.steps + delta, healthSteps = row.healthSteps + delta))
            }
            delta
        }
        // The link itself is verified by the caller (HealthConnectManager
        // checked the Steps permission and read a real total before calling
        // here), so the link may be recorded — but "last sync = now" is only
        // stamped when steps were actually imported. A 0-step sync must not
        // present as a fresh import. The active step source is the UI's
        // decision (set only after a successful sync); it is not forced here.
        if (delta > 0) {
            updateProfileAtomically { it.copy(healthLastSync = System.currentTimeMillis(), healthApp = app, healthConnected = true) }
        } else {
            updateProfileAtomically { it.copy(healthApp = app, healthConnected = true) }
        }
        return delta
    }

    suspend fun setStepSource(source: StepSource, healthApp: String? = null) {
        // Switching the ACTIVE source never disconnects Health Connect: the
        // link (healthConnected / healthApp / last sync) stays, only the
        // source used for counting changes. Background Health Connect sync
        // pauses while another source is active and resumes on switch-back.
        updateProfileAtomically { it.copy(stepSource = source.name, healthApp = healthApp ?: it.healthApp) }
    }

    suspend fun disconnectHealth() {
        // Clear ONLY the link (connected flag / app / last sync) so Profile
        // stops showing a stale "Connected before / Last sync" forever
        // after a disconnect. The step source is deliberately left alone:
        // forcing it to BUILTIN discarded a prior MANUAL preference.
        updateProfileAtomically { it.copy(healthConnected = false, healthApp = null, healthLastSync = 0L) }
    }

    // ------------------------------------------------------------------ backup
    /** Every health_day_steps row, oldest first (no LIMIT). */
    private suspend fun allHealthDaySteps(): List<Backup.HealthDayStepJson> {
        return db.openHelper.readableDatabase
            .query("SELECT date, app, reportedSteps, countedSteps FROM health_day_steps ORDER BY date ASC")
            .use { c ->
                val out = mutableListOf<Backup.HealthDayStepJson>()
                while (c.moveToNext()) {
                    out += Backup.HealthDayStepJson(c.getString(0), c.getString(1), c.getInt(2), c.getInt(3))
                }
                out
            }
    }

    /**
     * Page through an entire table, no cap (L-24): a 10,000-row cap
     * silently truncated exports, fingerprints and totals once a
     * lifetime of walks passed it. Page size 500. Callers run under
     * [pauseMutex] inside a transaction (export / clear /
     * fingerprint), so no concurrent writer can shift offsets
     * mid-scan; the import path pages its restore the same way.
     */
    private suspend fun allWalks(): List<WalkEntity> {
        val out = mutableListOf<WalkEntity>()
        var offset = 0
        while (true) {
            val page = walkDao.page(500, offset)
            out += page
            if (page.size < 500) break
            offset += page.size
        }
        return out
    }

    private suspend fun allWalkRequests(): List<WalkRequestEntity> {
        val out = mutableListOf<WalkRequestEntity>()
        var offset = 0
        while (true) {
            val page = requestDao.page(500, offset)
            out += page
            if (page.size < 500) break
            offset += page.size
        }
        return out
    }

    private suspend fun allPosts(): List<PostEntity> {
        val out = mutableListOf<PostEntity>()
        var offset = 0
        while (true) {
            val page = postDao.page(500, offset)
            out += page
            if (page.size < 500) break
            offset += page.size
        }
        return out
    }

    private suspend fun allNotifications(): List<NotificationEntity> {
        val out = mutableListOf<NotificationEntity>()
        var offset = 0
        while (true) {
            val page = notifDao.page(500, offset)
            out += page
            if (page.size < 500) break
            offset += page.size
        }
        return out
    }

    /**
     * Standalone export (H-1): the whole export runs under [pauseMutex]
     * inside one Room transaction, exactly like the import and clear
     * paths' snapshots — a walk finishing or a sync landing mid-export
     * can no longer tear the backup (steps without their walk or vice
     * versa). Callers that already hold the lock and a transaction
     * (importBackupJson, clearTestWalks) must use
     * [exportBackupJsonUnchecked] instead: [pauseMutex] is not
     * re-entrant, so calling this one there would deadlock. The
     * ProfileScreen call site is untouched — the lock lives here.
     */
    suspend fun exportBackupJson(): String =
        pauseMutex.withLock { db.withTransaction { exportBackupJsonUnchecked() } }

    /** The export itself, with no locking: call only while holding
     * [pauseMutex] inside a transaction (exportBackupJson provides
     * both for standalone callers; the import / clear paths already
     * hold them when they snapshot). */
    private suspend fun exportBackupJsonUnchecked(): String {
        // Raw queries below (allHealthDaySteps, messages, comments,
        // ratings) use db.openHelper.readableDatabase. That returns the
        // SAME underlying SQLiteDatabase instance as the writable
        // database Room's withTransaction() begins its transaction on
        // (one helper, one cached connection), so when this export runs
        // inside db.withTransaction — the import path and clearTestWalks'
        // auto-backup snapshot — the raw queries join that transaction
        // and read the same consistent snapshot as the DAO calls. No
        // separate connection is involved; do not switch them to
        // writableDatabase (identical object) or to a new helper.
        val profile = getProfile()
        val data = Backup.BackupData(
            exportedAt = System.currentTimeMillis(),
            profile = Backup.ProfileJson(
                name = profile.name, city = profile.city, goal = profile.goal, weightKg = profile.weightKg,
                language = profile.language, stepSource = profile.stepSource, healthApp = profile.healthApp,
                healthConnected = profile.healthConnected, healthLastSync = profile.healthLastSync,
                streakFreezes = profile.streakFreezes, freezeMonth = profile.freezeMonth,
                reminderTime = profile.reminderTime,
                muteFriendNotifications = profile.muteFriendNotifications,
                muteRequestNotifications = profile.muteRequestNotifications,
                authMethod = AuthMethod.NONE.name, authId = "", avatarUri = profile.avatarUri,
                avatarIndex = profile.avatarIndex
            ),
            dailySteps = dayDao.range("2000-01-01", "2100-01-01").map {
                Backup.DailyStepJson(it.date, it.steps, it.goal, it.liveWalkSteps, it.healthSteps, it.manualSteps, it.backgroundSteps)
            },
            walks = allWalks().map {
                Backup.WalkJson(it.startedAt, it.endedAt, it.durationSec, it.steps, it.gpsKm, it.routeJson, it.kind, it.buddyId, it.date, it.status, it.requestId)
            },
            walkRequests = allWalkRequests().map {
                Backup.WalkRequestJson(it.kind, it.date, it.time, it.area, it.durationMin, it.rangeKm, it.status, it.acceptedBy, it.fallbackEnabled, it.fallbackDate, it.fallbackTime, it.createdAt)
            },
            messages = emptyList(), // filled below from raw query (all chats)
            posts = allPosts().map {
                Backup.PostJson(it.author, it.authorId, it.text, it.steps, it.distanceKm, it.kcal, it.time, it.isMine, it.id)
            },
            postComments = emptyList(),
            challenges = challengeDao.observeAll().first().map {
                Backup.ChallengeJson(it.title, it.type, it.targetSteps, it.targetGoalDays, it.startDate, it.endDate, it.progressSteps, it.goalDaysDone, it.joined)
            },
            walkers = walkerDao.all().map {
                Backup.WalkerJson(it.id, it.name, it.city, it.area, it.distanceKm, it.lifetimeSteps, it.streak, it.rating, it.ratingCount, it.badgesJson, it.achievementsJson, it.weeklyPace, it.joinedAt, it.avatarIndex)
            },
            walkerRatings = ratingDao.forWalker("").map {
                Backup.WalkerRatingJson(it.walkerId, it.walkId, it.stars, it.time)
            },
            trustedContacts = contactDao.all().map { Backup.TrustedContactJson(it.name, it.phone) },
            notifications = allNotifications().map {
                Backup.NotificationJson(it.type, it.title, it.body, it.time, it.isRead)
            },
            groups = groupDao.observeAll().first().map {
                Backup.GroupJson(it.id, it.name, it.area, it.memberCount, it.joined, it.memberIds)
            },
            routes = routeDao.observeAll().first().map {
                Backup.RouteJson(it.name, it.area, it.distanceKm, it.pointsJson)
            },
            // ALL health rows (no LIMIT): a backup must not silently
            // drop history older than a month.
            healthDaySteps = allHealthDaySteps(),
            blocks = blockDao.allBlocked()
        )
        // Messages and comments need their own queries (no chat filter here).
        val allMessages = db.openHelper.readableDatabase
            .query("SELECT chatId, isGroup, sender, text, time FROM messages ORDER BY id ASC")
            .use { c ->
                val out = mutableListOf<Backup.MessageJson>()
                while (c.moveToNext()) {
                    out += Backup.MessageJson(c.getString(0), c.getInt(1) == 1, c.getString(2), c.getString(3), c.getLong(4))
                }
                out
            }
        val allComments = db.openHelper.readableDatabase
            .query("SELECT postId, author, text, time, isMine FROM post_comments ORDER BY id ASC")
            .use { c ->
                val out = mutableListOf<Backup.PostCommentJson>()
                while (c.moveToNext()) {
                    out += Backup.PostCommentJson(c.getLong(0), c.getString(1), c.getString(2), c.getLong(3), c.getInt(4) == 1)
                }
                out
            }
        val allRatings = db.openHelper.readableDatabase
            .query("SELECT walkerId, walkId, stars, time FROM walker_ratings ORDER BY id ASC")
            .use { c ->
                val out = mutableListOf<Backup.WalkerRatingJson>()
                while (c.moveToNext()) {
                    out += Backup.WalkerRatingJson(c.getString(0), c.getLong(1), c.getInt(2), c.getLong(3))
                }
                out
            }
        return Backup.toJson(data.copy(messages = allMessages, postComments = allComments, walkerRatings = allRatings))
    }

    /**
     * Import a backup. Refuses (INVALID_BACKUP) before changing anything when
     * the file is not a backup or its profile is empty. Takes an automatic
     * backup of the current data first, so a bad import can be undone.
     * Never throws: a DB/IO failure inside the transaction (or in the
     * pre-transaction export / auto-backup write) is a failed Result, so
     * callers can report it instead of crashing on an uncaught exception.
     * On success the restored profile is returned, so the UI can seed its
     * settings fields from it directly instead of waiting on the flow.
     * (No @Transaction here: it is a documented no-op on a non-DAO
     * method — the real atomicity is the withTransaction below.)
     */
    suspend fun importBackupJson(raw: String): Result<ProfileEntity> {
        val parsed = try {
            Backup.fromJson(raw)
        } catch (_: Exception) {
            return Result.failure(InvalidBackupException())
        }
        val profile = parsed.profile
        if (profile == null || profile.name.isBlank()) {
            return Result.failure(InvalidBackupException())
        }
        return try {
            // The whole import runs under pauseMutex, acquired BEFORE any
            // transaction starts: the import's sessionDao.clear() must be
            // serialised against setLivePaused / addLiveSteps (a
            // setLivePaused that read just before the clear and upserts
            // just after it would resurrect the session), and taking the
            // mutex outside the transaction avoids waiting on it while
            // holding the DB — a setLivePaused holding the mutex only
            // ever waits on a free DB, so no lock inversion can deadlock.
            // The pre-import auto-backup export runs inside a read
            // transaction under the same lock, so it is a consistent
            // snapshot: a concurrent finishLiveWalk can no longer tear
            // it (steps without their walk or vice versa), which would
            // make undo restore inconsistent data.
            pauseMutex.withLock {
                val snapshot = db.withTransaction { exportBackupJsonUnchecked() }
                Backup.writeAutoBackup(context, snapshot)
                // Atomic: the whole replace runs in one Room transaction, so a
                // crash mid-import cannot leave a half-replaced database.
                db.withTransaction {
                    importBackupUnchecked(parsed, profile)
                }
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun importBackupUnchecked(
        parsed: Backup.BackupData,
        profile: Backup.ProfileJson
    ): Result<ProfileEntity> {
        // Replace everything.
        dayDao.clearAll()
        walkDao.clearAll()
        requestDao.clearAll()
        msgDao.clearAll()
        postDao.clearAll()
        commentDao.clearAll()
        challengeDao.clearAll()
        walkerDao.clearAll()
        ratingDao.clearAll()
        contactDao.clearAll()
        notifDao.clearAll()
        groupDao.clearAll()
        routeDao.clearAll()
        healthDao.clearAll()
        blockDao.clearAll()
        sessionDao.clear()

        val restoredProfile = ProfileEntity(
            name = profile.name, city = profile.city, goal = profile.goal, weightKg = profile.weightKg,
            language = profile.language, stepSource = profile.stepSource, healthApp = profile.healthApp,
            healthConnected = profile.healthConnected, healthLastSync = profile.healthLastSync,
            streakFreezes = profile.streakFreezes, freezeMonth = profile.freezeMonth,
            reminderTime = profile.reminderTime,
            muteFriendNotifications = profile.muteFriendNotifications,
            muteRequestNotifications = profile.muteRequestNotifications,
            authMethod = AuthMethod.NONE.name, authId = "", avatarUri = profile.avatarUri,
            avatarIndex = profile.avatarIndex,
            onboardingDone = true
        )
        profileDao.upsert(restoredProfile)
        for (d in parsed.dailySteps) dayDao.upsert(DailyStepEntity(d.date, d.steps, d.goal, d.liveWalkSteps, d.healthSteps, d.manualSteps, d.backgroundSteps))
        for (w in parsed.walks) walkDao.insert(WalkEntity(startedAt = w.startedAt, endedAt = w.endedAt, durationSec = w.durationSec, steps = w.steps, gpsKm = w.gpsKm, routeJson = w.routeJson, kind = w.kind, buddyId = w.buddyId, requestId = w.requestId, date = w.date, status = w.status))
        for (r in parsed.walkRequests) requestDao.insert(WalkRequestEntity(kind = r.kind, date = r.date, time = r.time, area = r.area, durationMin = r.durationMin, rangeKm = r.rangeKm, status = r.status, acceptedBy = r.acceptedBy, fallbackEnabled = r.fallbackEnabled, fallbackDate = r.fallbackDate, fallbackTime = r.fallbackTime, createdAt = r.createdAt))
        for (m in parsed.messages) msgDao.insert(MessageEntity(chatId = m.chatId, isGroup = m.isGroup, sender = m.sender, text = m.text, time = m.time))
        for (p in parsed.posts) postDao.insert(PostEntity(author = p.author, authorId = p.authorId, text = p.text, steps = p.steps, distanceKm = p.distanceKm, kcal = p.kcal, time = p.time, isMine = p.isMine))
        // Comments reference the ORIGINAL post ids. The old code treated
        // a 1-based, non-contiguous post id as a 0-based index into the
        // restored list, attaching comments to the wrong post (off by one,
        // and worse after any deletion). Build an old-id -> new-id map:
        // backups written by this version carry the original id in
        // PostJson.id; older backups (all ids 0) fall back to position
        // (1-based) in the exported list, which is the order posts were
        // restored in. The positional fallback runs ONLY for pure
        // old-format backups: for new-format backups it would pollute the
        // map, and an orphan comment (on a post deleted before export —
        // deletePost deletes the post but not its comments) would map
        // positionally onto a surviving post instead of being dropped.
        // A positional key must also never shadow a real-id lookup, so the
        // two branches are exclusive. Orphan comments (postId not in the
        // map) are dropped by the `?: continue` below.
        val restoredPosts = allPosts().sortedBy { it.id }
        val oldIdToNewId = mutableMapOf<Long, Long>()
        val pureOldFormat = parsed.posts.all { it.id == 0L }
        parsed.posts.forEachIndexed { index, postJson ->
            val newId = restoredPosts.getOrNull(index)?.id ?: return@forEachIndexed
            if (postJson.id != 0L) {
                oldIdToNewId[postJson.id] = newId
            } else if (pureOldFormat) {
                oldIdToNewId[(index + 1).toLong()] = newId
            }
        }
        for (c in parsed.postComments) {
            val targetId = oldIdToNewId[c.postId] ?: continue
            commentDao.insert(PostCommentEntity(postId = targetId, author = c.author, text = c.text, time = c.time, isMine = c.isMine))
        }
        for (c in parsed.challenges) challengeDao.upsert(ChallengeEntity(title = c.title, type = c.type, targetSteps = c.targetSteps, targetGoalDays = c.targetGoalDays, startDate = c.startDate, endDate = c.endDate, progressSteps = c.progressSteps, goalDaysDone = c.goalDaysDone, joined = c.joined))
        for (w in parsed.walkers) walkerDao.upsert(WalkerEntity(id = w.id, name = w.name, city = w.city, area = w.area, distanceKm = w.distanceKm, lifetimeSteps = w.lifetimeSteps, streak = w.streak, rating = w.rating, ratingCount = w.ratingCount, badgesJson = w.badgesJson, achievementsJson = w.achievementsJson, weeklyPace = w.weeklyPace, joinedAt = w.joinedAt, avatarIndex = w.avatarIndex))
        for (r in parsed.walkerRatings) ratingDao.insert(WalkerRatingEntity(walkerId = r.walkerId, walkId = r.walkId, stars = r.stars, time = r.time))
        // Round 10: dedupe contacts on import, with the same rule as
        // Features.addContact (normalised phone only — the same number
        // under a different name is the same contact, and keeping both
        // would text it twice on SOS) — a backup file containing
        // duplicates, or a re-import, used to re-enter duplicates
        // through this direct insert. Keep the first occurrence, drop
        // later ones. (The import clears the table first, so only
        // duplicates WITHIN the backup file can occur here.)
        val seenPhones = mutableSetOf<String>()
        for (c in parsed.trustedContacts) {
            // H-3: the single canonical normaliser in Features — the
            // old Repository copy (digits-only, no +20) is deleted, so
            // import dedup now agrees with addContact.
            val phone = AppContainer.features.normalisePhone(c.phone)
            if (!seenPhones.add(phone)) continue
            contactDao.insert(TrustedContactEntity(name = c.name.trim(), phone = phone))
        }
        for (n in parsed.notifications) notifDao.insert(NotificationEntity(type = n.type, title = n.title, body = n.body, time = n.time, isRead = n.isRead))
        for (g in parsed.groups) groupDao.upsert(GroupEntity(id = g.id, name = g.name, area = g.area, memberCount = g.memberCount, joined = g.joined, memberIds = g.memberIds))
        for (r in parsed.routes) routeDao.upsert(RouteEntity(name = r.name, area = r.area, distanceKm = r.distanceKm, pointsJson = r.pointsJson))
        for (h in parsed.healthDaySteps) healthDao.upsert(HealthDayStepEntity(date = h.date, app = h.app, reportedSteps = h.reportedSteps, countedSteps = h.countedSteps))
        for (b in parsed.blocks) blockDao.block(BlockEntity(b))
        return Result.success(restoredProfile)
    }

    /** Restore the automatic backup taken before the last import. */
    suspend fun undoLastImport(): Result<ProfileEntity> {
        val raw = Backup.readAutoBackup(context) ?: return Result.failure(NoAutoBackupException())
        return importBackupJson(raw)
    }

    // ------------------------------------------------------------------ helpers
    fun decodePoints(json: String?): List<Pair<Double, Double>> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return try {
            Json.decodeFromString<List<List<Double>>>(json).mapNotNull {
                if (it.size >= 2) it[0] to it[1] else null
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }

    /**
     * Delete avatar files under filesDir/avatars/ that no profile
     * references any more (L-28): a photo replaced or removed, or a
     * copy that failed part-way and was never adopted, orphans when
     * the process dies between the copy and the delete of the previous
     * file. Only the profile's current [ProfileEntity.avatarUri]
     * counts as referenced (walkers use drawable avatarIndex values,
     * never files); only files strictly inside filesDir/avatars/
     * (canonical-path check, so ".." cannot escape) are ever deleted.
     * Best effort per file — a failed delete just leaves that orphan.
     * If the current avatar cannot be determined (profile read fails)
     * nothing is deleted at all. Runs on Dispatchers.IO. Returns how
     * many files were deleted. Startup wiring lives in MainActivity
     * (another agent); this only defines the sweep.
     */
    suspend fun sweepOrphanAvatars(context: Context): Int = withContext(Dispatchers.IO) {
        val referenced: String? = try {
            val uri = getProfile().avatarUri
            when {
                uri.isNullOrBlank() -> null
                uri.startsWith("/") -> File(uri).canonicalPath
                uri.startsWith("file://") -> Uri.parse(uri).path?.let { File(it).canonicalPath }
                else -> null // content:// or other scheme: no file in avatars/ is referenced
            }
        } catch (_: Exception) {
            return@withContext 0
        }
        val dir = File(context.filesDir, "avatars")
        if (!dir.isDirectory) return@withContext 0
        val dirCanonical = try {
            dir.canonicalPath
        } catch (_: Exception) {
            return@withContext 0
        }
        val files = try {
            dir.listFiles()
        } catch (_: Exception) {
            null
        } ?: return@withContext 0
        var deleted = 0
        for (f in files) {
            try {
                if (!f.isFile) continue
                val canonical = f.canonicalPath
                if (!canonical.startsWith(dirCanonical + File.separator)) continue
                if (canonical != referenced && f.delete()) deleted++
            } catch (_: Exception) {
                // Best effort only.
            }
        }
        deleted
    }

    // DAOs exposed for feature repositories in the same package
    internal fun dbs(): MashyDatabase = db
}
