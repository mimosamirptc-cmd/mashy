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
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import kotlin.math.roundToInt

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
    private val weightDao = db.weightEntryDao()
    private val waterDao = db.waterEntryDao()
    private val sleepDao = db.sleepEntryDao()
    private val detectedDao = db.detectedWorkoutDao()
    private val foodDao = db.foodEntryDao()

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

    // ------------------------------------------------------------------ setup
    suspend fun ensureSeeded() {
        if (profileDao.get() == null) {
            profileDao.upsert(ProfileEntity(freezeMonth = Dates.monthOf(Dates.todayLocalDate())))
        }
        // Firebase phase 1: NO fictional walkers are seeded any more.
        // The walkers table is now only a display-name fallback for
        // historical walks/chats that already reference its ids, and
        // Buddy discovery reads real Firestore profiles instead — so a
        // fresh install must not invent people to walk with. Rows
        // already seeded on existing installs are deliberately LEFT
        // untouched (deleting them would break History rows and old
        // chats that reference those walker ids); they are simply
        // never presented as discoverable buddies again.
        // B2 (QA #3): the fictional Community posts and groups are
        // NO LONGER seeded on fresh installs — Community shows an
        // honest empty state until real content exists. Existing
        // installs already hold the seeded rows, so delete them
        // here, once: SeedCleanup matches only the exact seed shape
        // (seeded author + text, never the user's own post; groups
        // g1-g3 with the seeded name/area/roster), so anything the
        // user wrote is kept. Idempotent — after the first run no
        // row matches and nothing is deleted again.
        for (post in SeedCleanup.postsToDelete(postDao.observeAll().first())) {
            postDao.delete(post)
        }
        for (group in SeedCleanup.groupsToDelete(groupDao.observeAll().first())) {
            groupDao.delete(group)
        }
        // FINAL-3 (FIX-M51 #3): the fabricated Seed.ROUTES are NO
        // LONGER seeded — invented route names/distances were shown
        // as suggested meeting places. Delete the already-seeded
        // rows on existing installs, exact-match only (SeedCleanup:
        // name + area + distance, no recorded points), so a route
        // the user imported with real points is kept. RouteDao has
        // no single-row delete, so rewrite the table inside one
        // transaction: clear, then re-upsert every kept row with
        // its original id/points. Runs only while a seeded row
        // exists; afterwards this is a no-op (idempotent).
        val storedRoutes = routeDao.observeAll().first()
        val seededRoutes = SeedCleanup.routesToDelete(storedRoutes)
        if (seededRoutes.isNotEmpty()) {
            val seededIds = seededRoutes.map { it.id }.toSet()
            db.withTransaction {
                routeDao.clearAll()
                for (route in storedRoutes) {
                    if (route.id !in seededIds) routeDao.upsert(route)
                }
            }
        }
        // D19: the two challenge presets are gone — presets are now
        // GOALS in Profile (daily / weekly / monthly), so nothing is
        // seeded here any more. The seed inserts are REMOVED, not
        // kept: re-seeding them would re-create the exact "Joined"
        // rows this defect is about.
        //
        // Upgrade cleanup for existing installs: phones that ran an
        // older build already hold the two seeded rows (joined=true)
        // in their DB, and removing the inserts above only fixes
        // fresh installs. Delete those rows once, here in
        // ensureSeeded() (runs on app start), and never again —
        // a second run finds nothing to delete (idempotent).
        //
        // PROOF it cannot delete a real join — the predicate is the
        // full seed shape, all five fields at once:
        //   title == "Weekly steps" AND type == WEEKLY
        //     AND targetSteps == 56_000 AND targetGoalDays == 0
        //     AND joined == true
        //   — or the monthly twin ("Monthly goal days", MONTHLY,
        //     targetGoalDays == 20, targetSteps == 0, joined == true).
        // A genuine preset join can never match: tapping Join stored
        // the language-independent key "preset:weekly:<target>" /
        // "preset:monthly:<target>" as the title (ChallengesScreen),
        // never "Weekly steps" / "Monthly goal days", so the title
        // test alone already excludes every real join — those rows
        // stay joined and keep showing in the joined list. A custom
        // challenge can never match either: custom rows are created
        // with type CUSTOM, never WEEKLY / MONTHLY, so even a custom
        // challenge literally titled "Weekly steps" with target
        // 56_000 is excluded by the type test. startDate is
        // deliberately NOT matched: the seed's startDate was the
        // week/month start on the day that phone first seeded, so
        // no single date identifies it — and the five matched
        // fields already identify it uniquely.
        for (ch in challengeDao.observeAll().first()) {
            val isWeeklySeed = ch.title == "Weekly steps" &&
                ch.type == ChallengeType.WEEKLY.name &&
                ch.targetSteps == 56_000 && ch.targetGoalDays == 0 && ch.joined
            val isMonthlySeed = ch.title == "Monthly goal days" &&
                ch.type == ChallengeType.MONTHLY.name &&
                ch.targetGoalDays == 20 && ch.targetSteps == 0 && ch.joined
            if (isWeeklySeed || isMonthlySeed) {
                challengeDao.delete(ch)
            }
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
                    } catch (e: CancellationException) {
                        throw e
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

    // ------------------------------------------------------------------ Phase 1 health
    /**
     * Log a weigh-in and keep the profile's weight in step: the entry
     * is the history, [ProfileEntity.weightKg] (rounded to whole kg,
     * the profile's unit) is the single source the rest of the app
     * reads. [weightKg] must be 30..300 — anything else is a caller
     * bug, not a weigh-in, so it throws instead of storing a nonsense
     * row (mirroring [logWater]'s 1..2000 rule). Only a real weigh-in
     * moves the profile weight.
     */
    suspend fun logWeight(weightKg: Double, date: String = Dates.today()): WeightEntryEntity {
        require(weightKg in 30.0..300.0) { "weightKg must be 30..300" }
        val entry = WeightEntryEntity(date = date, weightKg = weightKg, time = System.currentTimeMillis())
        val id = weightDao.insert(entry)
        updateProfileAtomically { it.copy(weightKg = weightKg.roundToInt()) }
        return entry.copy(id = id)
    }

    /**
     * F1: onboarding weight becomes the FIRST weight-history entry
     * (Today's tile, Health and BMI read weight_entries, not the
     * profile copy). Only when no entry exists yet — re-running
     * onboarding over real history must not fabricate a weigh-in.
     * Returns true when the entry was written.
     */
    suspend fun logWeightIfFirst(weightKg: Double): Boolean {
        if (weightKg !in 30.0..300.0) return false
        if (weightDao.count() > 0) return false
        logWeight(weightKg)
        return true
    }

    suspend fun latestWeight(): WeightEntryEntity? = weightDao.latest()

    suspend fun weightHistory(limit: Int = 60): List<WeightEntryEntity> = weightDao.history(limit)

    /**
     * Delete a weigh-in and resync the profile weight to the newest
     * remaining entry (or DEFAULT_WEIGHT_KG = unset when none is
     * left), in the same serialised step as the delete — otherwise
     * deleting the latest entry would leave the profile pointing at
     * a weigh-in that no longer exists.
     */
    suspend fun deleteWeightEntry(id: Long) {
        pauseMutex.withLock {
            weightDao.deleteById(id)
            val latest = weightDao.latest()
            val current = getProfile()
            profileDao.update(
                current.copy(
                    weightKg = latest?.weightKg?.roundToInt() ?: Constants.DEFAULT_WEIGHT_KG
                )
            )
        }
    }

    /**
     * Set the profile height in cm; null = unset (never invent one).
     * A set height is clamped to 50..250 (the range the import path
     * already enforces) so a caller bug cannot store a nonsense value.
     */
    suspend fun updateHeight(heightCm: Int?) {
        updateProfileAtomically { it.copy(heightCm = heightCm?.coerceIn(50, 250)) }
    }

    /**
     * Log one drink. [ml] must be 1..2000 — anything else is a caller
     * bug, not a drink, so it throws instead of storing a nonsense row.
     */
    suspend fun logWater(ml: Int, date: String = Dates.today()): WaterEntryEntity {
        require(ml in 1..2000) { "ml must be 1..2000" }
        val entry = WaterEntryEntity(date = date, ml = ml, time = System.currentTimeMillis())
        val id = waterDao.insert(entry)
        return entry.copy(id = id)
    }

    suspend fun waterToday(date: String = Dates.today()): Int = waterDao.totalForDate(date)

    /** Live water total for a day — the water UI collects this. */
    fun waterTodayFlow(date: String): Flow<Int> = waterDao.observeTotalForDate(date)

    suspend fun waterEntriesToday(date: String = Dates.today()): List<WaterEntryEntity> =
        waterDao.entriesForDate(date)

    suspend fun waterEntriesInRange(from: String, to: String): List<WaterEntryEntity> =
        waterDao.entriesInRange(from, to)

    suspend fun deleteWaterEntry(id: Long) = waterDao.deleteById(id)

    /** Daily water goal in ml, clamped to the live-path range 500..5000. */
    suspend fun setWaterGoalMl(ml: Int) {
        val goal = ml.coerceIn(500, 5000)
        updateProfileAtomically { it.copy(waterGoalMl = goal) }
    }

    /**
     * Active minutes for one day: recorded finished-walk duration
     * plus an approximate duration for real non-manual steps taken
     * outside a saved walk. Walk steps are covered by the walk, so
     * they are never estimated a second time.
     */
    suspend fun activeMinutesResultForDate(
        date: String
    ): ActiveMinutesMath.Result {
        val row = dayDao.get(date)
        val parts = walkPartsByDate(date, date)[date].orEmpty()
        return ActiveMinutesMath.forDay(
            totalSteps = row?.steps ?: parts.sumOf { it.steps },
            manualSteps = row?.manualSteps ?: 0,
            walks = parts
        )
    }

    suspend fun activeMinutesForDate(date: String): Int =
        activeMinutesResultForDate(date).minutes

    /** Same as [activeMinutesForDate] over an inclusive date range. */
    suspend fun activeMinutesInRange(from: String, to: String): Int {
        val rows = dayDao.range(from, to).associateBy { it.date }
        val partsByDate = walkPartsByDate(from, to)
        return (rows.keys + partsByDate.keys).sumOf { date ->
            val row = rows[date]
            val parts = partsByDate[date].orEmpty()
            ActiveMinutesMath.forDay(
                totalSteps = row?.steps ?: parts.sumOf { it.steps },
                manualSteps = row?.manualSteps ?: 0,
                walks = parts
            ).minutes
        }
    }

    /**
     * Finished-walk step/duration shares by Cairo date. A walk
     * crossing midnight contributes only its share to each date;
     * grouping the whole walk under its start date made the next
     * day estimate its live steps again while the start day was
     * over-covered. Duration follows the same elapsed-time split
     * as steps, with cumulative rounding so shares sum to the
     * recorded duration.
     */
    private suspend fun walkPartsByDate(
        from: String,
        to: String
    ): Map<String, List<ActiveMinutesMath.WalkPart>> {
        val rangeStartMs = Dates.parse(from).atStartOfDay(Dates.CAIRO)
            .toInstant().toEpochMilli()
        val rangeEndMs = Dates.parse(to).plusDays(1)
            .atStartOfDay(Dates.CAIRO).toInstant().toEpochMilli()
        val result = mutableMapOf<String, MutableList<ActiveMinutesMath.WalkPart>>()
        for (walk in walkDao.allFinished()) {
            val endedAt = walk.endedAt ?: walk.startedAt
            if (endedAt < rangeStartMs || walk.startedAt >= rangeEndMs) {
                continue
            }
            val shares = StepAttribution.splitInterval(
                steps = walk.steps,
                startedAtMs = walk.startedAt,
                endedAtMs = endedAt
            )
            val totalMs = shares.sumOf { it.segmentMs }
            var cumulativeMs = 0L
            var allocatedSec = 0
            for (share in shares) {
                cumulativeMs += share.segmentMs
                val cumulativeSec = if (totalMs <= 0L) {
                    walk.durationSec.coerceAtLeast(0)
                } else if (cumulativeMs >= totalMs) {
                    walk.durationSec.coerceAtLeast(0)
                } else {
                    ((walk.durationSec.coerceAtLeast(0).toLong() *
                        cumulativeMs + totalMs / 2L) / totalMs).toInt()
                        .coerceIn(
                            allocatedSec,
                            walk.durationSec.coerceAtLeast(0)
                        )
                }
                val durationSec = cumulativeSec - allocatedSec
                allocatedSec = cumulativeSec
                if (share.date in from..to) {
                    result.getOrPut(share.date) { mutableListOf() } +=
                        ActiveMinutesMath.WalkPart(
                            steps = share.steps,
                            durationSec = durationSec
                        )
                }
            }
        }
        return result
    }

    /** Finished walks in an inclusive date range, newest first. */
    suspend fun walksFinishedInRange(from: String, to: String): List<WalkEntity> =
        walkDao.finishedInRange(from, to)

    // ------------------------------------------------------------------ Phase 2 health
    /**
     * Log one night's sleep manually. [nightDate] is computed here
     * from [bedtimeMs] via [Dates.nightDateOf] (B1 / QA #6: Cairo
     * date of bedtime − 12 h, so 00:30 belongs to the previous
     * night) — the single place that derives it, so the stored
     * night can never disagree with the bedtime. The duration must
     * be 30 min..20 h — anything
     * else is a caller bug, not a night's sleep, so it throws
     * instead of storing a nonsense row (mirroring [logWeight] /
     * [logWater]). Health Connect sessions are read live and never
     * reach this function: the stored [source] is always "manual".
     * Logging a night twice REPLACES the first entry: one row per
     * night, so the screen merge's associateBy { nightDate } can
     * never pick an undefined one of two rows.
     */
    suspend fun logSleepEntry(bedtimeMs: Long, wakeMs: Long): SleepEntryEntity {
        require(wakeMs > bedtimeMs) { "wakeMs must be after bedtimeMs" }
        val durationMs = wakeMs - bedtimeMs
        require(durationMs in 30L * 60 * 1000..20L * 60 * 60 * 1000) { "sleep duration must be 30 min..20 h" }
        val nightDate = Dates.nightDateOf(bedtimeMs)
        return pauseMutex.withLock {
            db.withTransaction {
                // One row per night: delete any entries already
                // logged for this night before inserting the new one
                // (deleteByNight, plural: the v13→v14 recompute may
                // have left two rows on this night, and re-logging
                // the night replaces both with the user's explicit
                // new entry). The delete + insert run under
                // [pauseMutex] inside one Room transaction, so two
                // concurrent logs for the same night cannot both
                // read "absent" and both insert. (No UNIQUE index:
                // this replace is the enforcement.)
                sleepDao.deleteByNight(nightDate)
                val entry = SleepEntryEntity(
                    nightDate = nightDate,
                    bedtimeMs = bedtimeMs,
                    wakeMs = wakeMs,
                    source = "manual",
                    time = System.currentTimeMillis()
                )
                val id = sleepDao.insert(entry)
                entry.copy(id = id)
            }
        }
    }

    /** The logged night for one yyyy-MM-dd date, if any. */
    suspend fun sleepEntryForNight(nightDate: String): SleepEntryEntity? =
        sleepDao.sleepEntryForNight(nightDate)

    /**
     * Logged nights in an inclusive date range, newest first, one
     * row per night. B1 / QA #6: the v13→v14 recompute deletes
     * nothing, so a night can hold two rows until it is re-logged;
     * the DAO orders newest-log-first within a night and this keeps
     * only that first row per night (newest time wins at read).
     */
    suspend fun sleepEntriesInRange(from: String, to: String): List<SleepEntryEntity> =
        sleepDao.entriesInRange(from, to).distinctBy { it.nightDate }

    suspend fun deleteSleepEntry(id: Long) = sleepDao.deleteById(id)

    /** Daily sleep goal in minutes, clamped to the live-path range 240..720 (4 h..12 h). */
    suspend fun setSleepGoalMin(min: Int) {
        val goal = min.coerceIn(240, 720)
        updateProfileAtomically { it.copy(sleepGoalMin = goal) }
    }

    /**
     * Record one auto-detected workout as a pending suggestion.
     * Returns null (and stores nothing) when a suggestion with the
     * same [startedAtMs] already exists — the detector can fire
     * twice for one bout, and the second firing must not stack a
     * duplicate card. The check and the insert run under
     * [pauseMutex] so two concurrent detections cannot both read
     * "absent" and both insert. [kind] must be "WALK" or "RUN",
     * [steps] > 0 and [endedAtMs] after [startedAtMs] — anything
     * else is a caller bug, so it throws (mirroring [logWeight] /
     * [logWater]).
     */
    suspend fun createDetectedWorkout(
        startedAtMs: Long, endedAtMs: Long, steps: Int, kind: String,
        routeJson: String? = null, gpsKm: Double? = null
    ): DetectedWorkoutEntity? {
        require(kind == "WALK" || kind == "RUN") { "kind must be WALK or RUN" }
        require(steps > 500) { "steps must be over 500" }
        require(endedAtMs > startedAtMs) { "endedAtMs must be after startedAtMs" }
        return pauseMutex.withLock {
            // Auto-recorded in Walk history (Mahmoud): no pending
            // suggestion tap. Dedupe by bout start against both a
            // legacy pending suggestion and an already-saved walk.
            if (detectedDao.byStartedAt(startedAtMs) != null) return@withLock null
            if (walkDao.byStartedAt(startedAtMs) != null) return@withLock null
            val durationSec = ((endedAtMs - startedAtMs) / 1000).toInt().coerceIn(0, 86_400)
            val id = walkDao.insert(
                WalkEntity(
                    startedAt = startedAtMs, endedAt = endedAtMs,
                    durationSec = durationSec, steps = steps,
                    gpsKm = gpsKm?.takeIf { it > 0.0 },
                    routeJson = routeJson?.takeIf { it != "[]" },
                    kind = WalkKind.SOLO.name,
                    date = Dates.dateOf(startedAtMs),
                    status = WalkStatus.FINISHED.name,
                    isDetected = true
                )
            )
            DetectedWorkoutEntity(id = id, startedAtMs = startedAtMs, endedAtMs = endedAtMs, steps = steps, kind = kind)
        }
    }

    /** Pending detected-workout suggestions, newest first. */
    suspend fun pendingDetectedWorkouts(): List<DetectedWorkoutEntity> =
        detectedDao.pending()

    /**
     * Save a pending suggestion as a finished solo walk and delete
     * the suggestion. Returns the new walk id, or null when the
     * suggestion id does not exist (already saved or discarded).
     * The read, the walk insert and the suggestion delete run under
     * [pauseMutex] inside one Room transaction, so two concurrent
     * saves of the same suggestion cannot both insert a walk: the
     * second finds the row already gone and returns null. The
     * walk's steps are NOT banked into daily_steps here — they were
     * already counted live by the sensor while the user walked
     * (background steps); banking them again would double-count.
     * gpsKm is null: detection has no GPS.
     */
    suspend fun saveDetectedWorkout(id: Long): Long? {
        return pauseMutex.withLock {
            db.withTransaction {
                val suggestion = detectedDao.get(id) ?: return@withTransaction null
                val durationSec = ((suggestion.endedAtMs - suggestion.startedAtMs) / 1000)
                    .toInt().coerceIn(0, 86_400)
                val walk = WalkEntity(
                    startedAt = suggestion.startedAtMs,
                    endedAt = suggestion.endedAtMs,
                    durationSec = durationSec,
                    steps = suggestion.steps,
                    gpsKm = null,
                    kind = WalkKind.SOLO.name,
                    date = Dates.dateOf(suggestion.startedAtMs),
                    status = WalkStatus.FINISHED.name,
                    isDetected = true
                )
                val walkId = walkDao.insert(walk)
                detectedDao.deleteById(id)
                walkId
            }
        }
    }

    /** Discard a pending suggestion. Deletes the suggestion row
     * only — walk history is never touched. */
    suspend fun discardDetectedWorkout(id: Long) = detectedDao.deleteById(id)

    // ------------------------------------------------------------------ P3 food diary + calories
    /**
     * Save the birth year + sex the calories estimate needs.
     * Both null clears them (the age/sex card comes back);
     * a set year must be a plausible birth year and a set sex
     * MALE/FEMALE — anything else is a caller bug, so it throws
     * instead of storing a nonsense profile (mirroring
     * [logWeight] / [logWater]). Birth YEAR only, never a date.
     */
    suspend fun updateBirthYearSex(birthYear: Int?, sex: String?) {
        val currentYear = Dates.todayLocalDate().year
        require(
            birthYear == null ||
                Calories.isValidBirthYear(birthYear, currentYear)
        ) { "birthYear must be a plausible birth year" }
        require(sex == null || Calories.isValidSex(sex)) {
            "sex must be MALE or FEMALE"
        }
        updateProfileAtomically {
            it.copy(birthYear = birthYear, sex = sex)
        }
    }

    /**
     * Log one food entry. [meal] must be a [FoodMeal] name,
     * [source] a [FoodSource] name, [name] non-blank and
     * [kcal] 1..5000 (the manual-entry cap, applied to list
     * entries too) — anything else is a caller bug, so it
     * throws instead of storing a nonsense row. [date] must be
     * a real yyyy-MM-dd day. Entries for a past day are stamped
     * at that day's noon by the caller via [timeMs].
     */
    suspend fun addFoodEntry(
        date: String,
        meal: String,
        name: String,
        kcal: Int,
        portionLabel: String,
        source: String,
        timeMs: Long = System.currentTimeMillis()
    ): FoodEntryEntity {
        require(isValidBackupDate(date)) { "date must be yyyy-MM-dd" }
        require(FoodMeal.entries.any { it.name == meal }) {
            "meal must be BREAKFAST/LUNCH/DINNER/SNACK"
        }
        require(FoodSource.entries.any { it.name == source }) {
            "source must be LIST or MANUAL"
        }
        require(name.isNotBlank()) { "name must not be blank" }
        require(kcal in FoodCatalog.MANUAL_KCAL_MIN..FoodCatalog.MANUAL_KCAL_MAX) {
            "kcal must be 1..5000"
        }
        val entry = FoodEntryEntity(
            date = date,
            meal = meal,
            name = name.trim(),
            kcal = kcal,
            portionLabel = portionLabel.trim(),
            time = timeMs.coerceAtLeast(0L),
            source = source
        )
        val id = foodDao.insert(entry)
        return entry.copy(id = id)
    }

    /** One day's food entries in log order. */
    suspend fun foodEntriesForDate(date: String): List<FoodEntryEntity> =
        foodDao.entriesForDate(date)

    /** Live one-day food list — the أكلي screen collects this. */
    fun foodEntriesFlow(date: String): Flow<List<FoodEntryEntity>> =
        foodDao.observeEntriesForDate(date)

    /** Total kcal logged on one day. */
    suspend fun foodKcalForDate(date: String): Int =
        foodDao.totalKcalForDate(date)

    /** Live day kcal total — the Today / Health tiles collect this. */
    fun foodKcalFlow(date: String): Flow<Int> =
        foodDao.observeTotalKcalForDate(date)

    suspend fun deleteFoodEntry(id: Long) = foodDao.deleteById(id)

    /**
     * «كرّر وجبة امبارح»: copy every entry of [meal] from
     * [fromDate] into [toDate] (the viewed day; its previous
     * day is the source). Returns how many entries were copied
     * (0 when the source meal was empty — the UI hides the
     * button then, this is the data-layer guard). The read +
     * inserts run under [pauseMutex] in one transaction, so a
     * double tap cannot copy the meal twice from a stale read
     * interleaved with another writer. Copied rows keep name /
     * kcal / portion / source; their time is now for today,
     * the target day's noon for a past day.
     */
    suspend fun repeatMeal(
        fromDate: String,
        toDate: String,
        meal: String
    ): Int {
        require(FoodMeal.entries.any { it.name == meal }) {
            "meal must be BREAKFAST/LUNCH/DINNER/SNACK"
        }
        return pauseMutex.withLock {
            db.withTransaction {
                val source = foodDao.entriesForMeal(fromDate, meal)
                if (source.isEmpty()) return@withTransaction 0
                val timeMs = if (toDate == Dates.today()) {
                    System.currentTimeMillis()
                } else {
                    Dates.noonMs(toDate)
                }
                for (entry in source) {
                    foodDao.insert(
                        entry.copy(id = 0, date = toDate, time = timeMs)
                    )
                }
                source.size
            }
        }
    }

    // ------------------------------------------------------------------ daily steps
    /** Profile goal clamped to the live-path range (3000..20000), mirroring
     * the import clamp. A pre-round-24 out-of-range profile.goal must not
     * mint bad daily rows: the Onboarding seed never runs for
     * already-onboarded users and the Profile seed never writes the
     * profile back, so every daily-row creation site uses this helper. */
    private suspend fun profileGoal(): Int = getProfile().goal.coerceIn(3000, 20000)

    // LOW-2: the whole get-or-insert runs under [pauseMutex], like every
    // other daily_steps read-modify-write (recordBackgroundSteps /
    // addManualSteps / healthSync). Unlocked, a concurrent locked writer
    // could create the row with steps between this get (null) and this
    // upsert (REPLACE), and the 0-step upsert would wipe that delta.
    // No caller holds pauseMutex (see audit: HomeScreen refresh(),
    // ReminderWorker doWork(), TrackingService refreshNotification()),
    // and no Repository function calls today() from inside a withLock
    // block, so this cannot deadlock on the non-reentrant mutex.
    suspend fun today(): DailyStepEntity {
        val date = Dates.today()
        return pauseMutex.withLock {
            val row = dayDao.get(date) ?: run {
                val goal = profileGoal()
                DailyStepEntity(date = date, goal = goal).also { dayDao.upsert(it) }
            }
            // Round 35 LOW-1: read-time clamp only (DB untouched) — a
            // legacy pre-round-24 row can hold negative steps (import
            // skips such rows now, live writers guard steps <= 0, but
            // there is no backfill), and every today() consumer reads
            // the total raw (ReminderWorker's remaining count, the
            // TrackingService idle notification). Clamp steps and all
            // four per-source buckets to >= 0 on the returned copy,
            // mirroring the round-26 import clamps; the stored row is
            // never rewritten here, so a later writer still reads the
            // raw row from the DAO and adds to it normally.
            row.copy(
                steps = row.steps.coerceAtLeast(0),
                liveWalkSteps = row.liveWalkSteps.coerceAtLeast(0),
                healthSteps = row.healthSteps.coerceAtLeast(0),
                manualSteps = row.manualSteps.coerceAtLeast(0),
                backgroundSteps = row.backgroundSteps.coerceAtLeast(0)
            )
        }
    }

    // Round 35 LOW-1: same read-time clamp as today(), on the Flow —
    // HomeScreen and ProfileScreen render todayFlow() directly, never
    // today()'s return value, so clamping today() alone would still
    // leave Home's step ring showing a legacy negative total (and its
    // negative km/kcal/progress). Null (no row yet) passes through
    // unchanged; the stored row is never rewritten here.
    fun todayFlow(): Flow<DailyStepEntity?> = dayDao.observe(Dates.today()).map { row ->
        row?.copy(
            steps = row.steps.coerceAtLeast(0),
            liveWalkSteps = row.liveWalkSteps.coerceAtLeast(0),
            healthSteps = row.healthSteps.coerceAtLeast(0),
            manualSteps = row.manualSteps.coerceAtLeast(0),
            backgroundSteps = row.backgroundSteps.coerceAtLeast(0)
        )
    }

    /**
     * B1 / QA #1: a day row as [DayStepMath.Buckets], buckets clamped
     * at 0. A legacy bucket-inconsistent row (only possible from a
     * hand-edited backup: live writers keep steps == sum of buckets)
     * keeps its excess total as manual steps, so converting can
     * never silently drop counted steps; the next write then stores
     * a consistent row again.
     */
    private fun DailyStepEntity.toBuckets(): DayStepMath.Buckets {
        val buckets = DayStepMath.Buckets(
            live = liveWalkSteps.coerceAtLeast(0),
            background = backgroundSteps.coerceAtLeast(0),
            manual = manualSteps.coerceAtLeast(0),
            health = healthSteps.coerceAtLeast(0)
        )
        val excess = steps.coerceAtLeast(0) - buckets.total
        return if (excess > 0) buckets.copy(manual = buckets.manual + excess) else buckets
    }

    /** Store [buckets] back onto this row: total is the bucket sum. */
    private fun DailyStepEntity.withBuckets(buckets: DayStepMath.Buckets): DailyStepEntity =
        copy(
            steps = buckets.total,
            liveWalkSteps = buckets.live,
            healthSteps = buckets.health,
            manualSteps = buckets.manual,
            backgroundSteps = buckets.background
        )

    suspend fun addManualSteps(date: String, steps: Int) {
        if (steps <= 0) return
        // Same read-modify-write race as recordBackgroundSteps (a sensor
        // background step landing during a manual add loses one delta):
        // serialise under pauseMutex. B1: the delta absorbs into the
        // health bucket first (DayStepMath), so manual steps added
        // after an HC sync are never counted twice.
        pauseMutex.withLock {
            val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = profileGoal())
            val updated = DayStepMath.addDelta(
                row.toBuckets(), steps, DayStepMath.DeltaBucket.MANUAL
            )
            dayDao.upsert(row.withBuckets(updated))
        }
    }

    /** Background steps counted by the hardware sensor outside a live walk.
     * They go in their own bucket ([DailyStepEntity.backgroundSteps]) — never
     * into liveWalkSteps, so live-walk totals stay honest. */
    suspend fun recordBackgroundSteps(steps: Int) {
        if (steps <= 0) return
        recordBackgroundStepAllocations(
            listOf(StepAttribution.Allocation(Dates.today(), steps))
        )
    }

    /**
     * Bank one hardware-counter delta by its attributed Cairo
     * dates (see [StepAttribution]). A delta delivered after
     * midnight may belong wholly or partly to yesterday; writing
     * it all to Dates.today() at delivery time was the
     * 2026-12-18 inflated-Friday defect. All dated shares are
     * written under one [pauseMutex] hold so a concurrent HC sync
     * or manual add cannot interleave between the shares.
     */
    suspend fun recordBackgroundStepAllocations(
        allocations: List<StepAttribution.Allocation>
    ) {
        val dated = allocations.filter { it.steps > 0 }
        if (dated.isEmpty()) return
        pauseMutex.withLock {
            for (allocation in dated) {
                val row = dayDao.get(allocation.date)
                    ?: DailyStepEntity(
                        date = allocation.date,
                        goal = profileGoal()
                    )
                // B1 / QA #1: sensor catch-up absorbs into
                // healthSteps first — steps HC already imported
                // for that date must not count again when the
                // built-in counter delivers them late.
                val updated = DayStepMath.addDelta(
                    row.toBuckets(),
                    allocation.steps,
                    DayStepMath.DeltaBucket.BACKGROUND
                )
                dayDao.upsert(row.withBuckets(updated))
            }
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
        val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = profileGoal())
        // B1 / QA #1: live-walk banking absorbs into healthSteps
        // first, like background deltas — a walk whose steps HC
        // already imported (sync skipped mid-walk, imported after a
        // previous finish, …) must not bank them a second time.
        // HEALTH has no caller here any more (healthSync recomputes
        // the bucket via DayStepMath.sync); it maps to a plain
        // health-bucket add for completeness.
        val buckets = row.toBuckets()
        val updated = when (source) {
            StepSource.BUILTIN -> DayStepMath.addDelta(buckets, steps, DayStepMath.DeltaBucket.LIVE)
            StepSource.HEALTH -> buckets.copy(health = buckets.health + steps)
            StepSource.MANUAL -> DayStepMath.addDelta(buckets, steps, DayStepMath.DeltaBucket.MANUAL)
        }
        dayDao.upsert(row.withBuckets(updated))
    }

    // Round 25 LOW-4 residual: a SQL SUM cannot exclude
    // bad-date rows sorting inside the window (e.g. "2026-02-30" from
    // an old backup) — filter Kotlin-side with the strict validator
    // and sum in Kotlin. Identical to the SQL SUM for valid data
    // (0 for an empty range).
    suspend fun rangeSteps(from: String, to: String): Int =
        dayDao.range(from, to).filter { isValidBackupDate(it.date) }.sumOf { it.steps.coerceAtLeast(0) }
    suspend fun daysInRange(from: String, to: String): List<DailyStepEntity> = dayDao.range(from, to)

    /** Real local step totals for the opt-in ranking. */
    suspend fun leaderboardTotals(): LeaderboardTotals {
        val today = Dates.todayLocalDate()
        val rows = dayDao.range(
            Dates.format(LeaderboardPolicy.rangeStart(today)),
            Dates.format(today)
        ).filter { isValidBackupDate(it.date) }
        return LeaderboardPolicy.totals(today, rows.associate { it.date to it.steps })
    }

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
        // Round 31: read-time clamp only (never a DB write) — a legacy
        // negative-steps row (pre-round-24 hand-edited backup; import
        // skips such rows now) counts as 0 steps here, so it cannot
        // subtract from lifetime km or any total summed from these rows,
        // while the day itself still exists and still fails its goal
        // (0 < goal) in Streak.fromDailySteps, so streak semantics are
        // unchanged.
        return dayDao.range(from, Dates.today()).map { it.copy(steps = it.steps.coerceAtLeast(0)) }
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

    suspend fun addGpsPoint(lat: Double, lng: Double, alt: Double? = null) {
        // Same race as addLiveSteps (two GPS points, one read, one lost
        // point / lost distance): serialise under pauseMutex.
        pauseMutex.withLock {
            val s = sessionDao.get() ?: return@withLock
            // Never record while paused, enforced here as well as in
            // TrackingService's GPS callback: a fix whose callback
            // read the session just before a manual pause must not
            // land after it and credit paused movement.
            if (s.paused) return@withLock
            // Segment-aware append: after a manual-pause break the
            // point opens a new segment and adds no distance, so
            // movement during the pause is never credited (see
            // RouteSegments). Altitudes and breaks already stored
            // are preserved verbatim.
            val appended = RouteSegments.appendPoint(s.routeJson, lat, lng, alt)
            sessionDao.upsert(
                s.copy(
                    routeJson = appended.routeJson,
                    gpsKm = s.gpsKm + appended.addedKm
                )
            )
        }
    }

    /** Pause or resume the live walk. [auto] marks a pause started by
     * the automatic no-steps pause (TrackingService auto-pause checker);
     * manual paths use the default false. A pause stores pausedByAuto =
     * [auto]; a resume always clears it. Resuming from a MANUAL pause
     * also appends a route segment break (see [RouteSegments]);
     * resuming from an auto pause deliberately does not. */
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
                // Also repair the auto flag when it disagrees — but
                // never flip a MANUAL pause to auto: the auto-pause
                // checker firing on a stale read while a manual pause
                // is already in effect must not turn the user's pause
                // into one that steps can auto-resume, or whose resume
                // credits paused movement (no route break, below).
                // The reverse (user pressing pause during an auto
                // pause) still takes ownership as a manual pause.
                val flagRepair = s.pausedByAuto && !auto
                if (paused && (s.pausedSinceMs == 0L || flagRepair)) {
                    sessionDao.upsert(
                        s.copy(
                            pausedSinceMs = if (s.pausedSinceMs == 0L) System.currentTimeMillis() else s.pausedSinceMs,
                            pausedByAuto = if (flagRepair) auto else s.pausedByAuto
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
                // A MANUAL pause cuts the route: append a segment
                // break in this same write, so the first GPS point
                // after resume opens a new segment instead of
                // crediting all movement made while paused (GPS is
                // not recorded during the pause) and the drawn line
                // does not join across the gap. Explicit decision:
                // an AUTO pause gets no break — it only spans an
                // idle stretch and auto-resumes on movement, so its
                // movement stays credited as part of the walk. Who
                // started the pause (pausedByAuto) decides, not who
                // taps resume. See RouteSegments.
                val routeJson = if (s.pausedByAuto) {
                    s.routeJson
                } else {
                    RouteSegments.appendBreak(s.routeJson)
                }
                sessionDao.upsert(s.copy(paused = false, totalPausedMs = s.totalPausedMs + extra, pausedSinceMs = 0, pausedByAuto = false, routeJson = routeJson))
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
        // Split steps across every Cairo date the walk touches,
        // proportionally by elapsed time in each date. Accepted
        // residual: the split is proportional to wall-clock
        // elapsed time, so a walk paused across midnight
        // misattributes steps (steps only accrue while unpaused,
        // but paused time still counts in the split). Walk totals,
        // duration and km are unaffected, and finish and delete
        // use the identical formula, so they stay self-consistent.
        // A correct split would need pause-interval data, which is
        // not stored — a data-model change, not worth it for this
        // edge. A walk spanning two midnights gives the middle
        // day its share; it is not dumped on the end date.
        val startDate = Dates.dateOf(s.startedAt)
        for (share in StepAttribution.splitInterval(
            steps = s.steps,
            startedAtMs = s.startedAt,
            endedAtMs = now
        )) {
            addSteps(share.date, share.steps, StepSource.BUILTIN)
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
        return walk.copy(id = id)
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

    /** Delete a finished walk (with its steps removed from the day totals —
     * except a walk saved from a detected-workout suggestion, whose steps
     * were never banked by the save and so are never subtracted here).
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
     * while holding [pauseMutex] (deleteWalk already does — pauseMutex
     * is not re-entrant, so this must never take it itself). The caller
     * provides the Room transaction when one is needed; deleteWalk wraps
     * this in one.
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
        // A walk saved from a detected-workout suggestion never banked
        // its steps (they were already in the day total via the
        // background bucket), so deleting one subtracts NOTHING here:
        // subtracting would understate the day total and the lifetime
        // totals / XP. The row itself is still deleted below.
        if (!walk.isDetected) {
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
        }
        walkDao.delete(walk)
    }

    /** Per-day step shares for a walk, using the same proportional
     * split as [finishLiveWalk] across every Cairo date touched.
     * Accepted residual: the split is proportional to wall-clock
     * elapsed time, so a walk paused across midnight misattributes
     * steps across the boundary; walk totals, duration and km are
     * unaffected, and finish and delete use this same formula, so
     * they stay self-consistent. */
    private fun splitWalkStepsByDay(walk: WalkEntity): List<Pair<String, Int>> {
        val endAt = walk.endedAt
            ?: return listOf(Dates.dateOf(walk.startedAt) to walk.steps)
        return StepAttribution.splitInterval(
            steps = walk.steps,
            startedAtMs = walk.startedAt,
            endedAtMs = endAt
        ).map { it.date to it.steps }
    }

    suspend fun walksPage(limit: Int, offset: Int): List<WalkEntity> = walkDao.page(limit, offset)

    /**
     * Walk count for XP (+50/walk) and walk badges, uncapped (L-24):
     * COUNT(*) instead of paging 10,000 rows. B1: only non-detected
     * FINISHED walks count (see WalkDao.count) — a saved detected
     * walk earns distance XP via daily steps, never the +50, and
     * does not advance walk badges. History/reports still list it.
     */
    suspend fun totalWalks(): Int = walkDao.count()

    /**
     * BZ: real, rounded lifetime stats for the public cloud profile
     * (Buddy cards). Same computation Profile shows: lifetime km
     * from daily steps (bad-date rows excluded), XP level from
     * [Levels], best streak, earned badge count. Rounded to whole
     * km; no location, no step-level detail ever leaves the phone.
     */
    /**
     * F5: lifetime km — daily-steps km plus finished walks' GPS
     * excess (see [Constants.lifetimeKm]). The single source Me,
     * Levels, Steps, XP/badges and the cloud profile all read, so
     * a GPS walk with missing steps counts everywhere alike.
     */
    suspend fun lifetimeKm(): Double {
        val rows = lifetimeDailySteps().filter { isValidBackupDate(it.date) }
        val walks = walkDao.allFinished().map { it.steps to it.gpsKm }
        return Constants.lifetimeKm(rows.sumOf { it.steps }, walks)
    }

    /** F5: today's GPS-excess kcal (finished walks dated [date]). */
    suspend fun gpsExcessKcalForDate(date: String): Double =
        walkDao.finishedInRange(date, date).sumOf {
            Constants.kcalForGpsExcessKm(Constants.gpsExcessKm(it.steps, it.gpsKm))
        }

    suspend fun cloudProfileStats(): FirestoreRepository.ProfileStats {
        val rows = lifetimeDailySteps().filter { isValidBackupDate(it.date) }
        val lifetimeKm = lifetimeKm()
        val walks = totalWalks()
        val streak = computeStreak(rows)
        val xp = Levels.xpFor(lifetimeKm, walks, streak.longestStreak)
        val displayedLevel = Levels.levelForXp(xp).index + 1
        // L1: title badges keyed to best-ever level (SharedPreferences,
        // same store Profile uses); raising it here keeps the cloud
        // badge count consistent with Profile.
        val bestLevelPrefs = context.getSharedPreferences(
            Levels.BEST_LEVEL_PREFS, Context.MODE_PRIVATE
        )
        val storedBest = bestLevelPrefs.getInt(Levels.BEST_LEVEL_KEY, 0)
        val bestLevelEver = Levels.bestLevelEver(storedBest, displayedLevel)
        if (bestLevelEver > storedBest) {
            bestLevelPrefs.edit().putInt(Levels.BEST_LEVEL_KEY, bestLevelEver).apply()
        }
        return FirestoreRepository.ProfileStats(
            totalKm = kotlin.math.round(lifetimeKm).toInt().coerceAtLeast(0),
            level = displayedLevel,
            bestStreak = streak.longestStreak.coerceAtLeast(0),
            badges = Levels.badgesFor(
                lifetimeKm, streak.longestStreak, streak.currentStreak, walks,
                bestLevelEver = bestLevelEver
            ).size
        )
    }

    data class AchievementSnapshot(val level:Int,val bestStreak:Int,val badgeIds:Set<String>,val badgeNames:Map<String,String>)
    suspend fun achievementSnapshot(): AchievementSnapshot {
        val rows=lifetimeDailySteps().filter{isValidBackupDate(it.date)}; val km=lifetimeKm(); val walks=totalWalks(); val streak=computeStreak(rows)
        val level=Levels.levelForXp(Levels.xpFor(km,walks,streak.longestStreak)).index+1
        val prefs=context.getSharedPreferences(Levels.BEST_LEVEL_PREFS,Context.MODE_PRIVATE); val best=Levels.bestLevelEver(prefs.getInt(Levels.BEST_LEVEL_KEY,0),level)
        val arabic=getProfile().language=="ar"; val badges=Levels.badgesFor(km,streak.longestStreak,streak.currentStreak,walks,arabic,best)
        return AchievementSnapshot(level,streak.longestStreak,badges.map{it.id}.toSet(),badges.associate{it.id to it.name})
    }

    /** Walks started at or after [fromMillis] (epoch ms). */
    suspend fun countWalksSince(fromMillis: Long): Int = walkDao.countSince(fromMillis)

    // ------------------------------------------------------------------ Health Connect (max, never sum)
    /**
     * Import the day total the Health app reports. B1 / QA #1: the
     * built-in counter and Health Connect count the same steps, so
     * the day total normally becomes
     * max(builtIn + manual, reportedTotal) — never their sum.
     * healthSteps is recomputed from scratch as
     * max(0, reported − (live + background + manual)) on every sync
     * (it may shrink), and later sensor/live deltas absorb into it
     * first (DayStepMath), so a late sensor catch-up cannot count
     * imported steps a second time. The bounded exception is
     * DayStepMath's large-background-excess repair, which pulls an
     * already-inflated background bucket back to the HC figure.
     * Returns the net change to the day total (negative when a
     * re-sync shrinks the health bucket or repairs background
     * excess, 0 when the built-in counter is already ahead).
     */
    suspend fun healthSync(app: String, reportedTotalToday: Int, date: String = Dates.today()): Int {
        // The day-row read-modify-write runs under pauseMutex: two
        // concurrent syncs (periodic HealthSyncWorker vs a Profile
        // syncNow / Onboarding Finish) must not both recompute from
        // the same stored row. The Health Connect permission/client
        // calls stay outside the lock (the caller does them before
        // calling here); only the DB section is locked. The profile
        // link update below runs after the lock is released, via
        // updateProfileAtomically.
        val delta = pauseMutex.withLock {
            val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = profileGoal())
            val before = row.toBuckets()
            // Defence in depth against a sync racing a live walk:
            // HealthConnectManager skips mid-walk syncs, but if one
            // lands here anyway, the session's unbanked steps are
            // already inside the reported HC total and must not be
            // imported now and banked again on Finish.
            val session = sessionDao.get()
            val unbankedLiveSteps = if (
                session != null && date == Dates.today() &&
                Dates.dateOf(session.startedAt) == date
            ) session.steps.coerceAtLeast(0) else 0
            val after = DayStepMath.sync(
                before, reportedTotalToday, unbankedLiveSteps
            )
            val delta = after.total - before.total
            // countedSteps is the net change THIS sync made to the
            // day total — not the cumulative health bucket, which is
            // already derivable from healthSteps.
            healthDao.upsert(
                HealthDayStepEntity(date = date, app = app, reportedSteps = reportedTotalToday, countedSteps = delta)
            )
            if (after != before) {
                dayDao.upsert(row.withBuckets(after))
            }
            delta
        }
        // The link itself is verified by the caller (HealthConnectManager
        // checked the Steps permission and read a real total before calling
        // here), so the link may be recorded — but "last sync = now" is only
        // stamped when the sync actually changed the day total, whether by
        // importing steps or repairing inflated background excess. A 0-step
        // sync must not present as a fresh import. D17: no step source is
        // switched here (or anywhere) — Built-in is always on and this
        // import reconciles against the HC figure, so there is no "active
        // source" to set.
        if (delta != 0) {
            updateProfileAtomically { it.copy(healthLastSync = System.currentTimeMillis(), healthApp = app, healthConnected = true) }
        } else {
            updateProfileAtomically { it.copy(healthApp = app, healthConnected = true) }
        }
        return delta
    }

    // D17: setStepSource is deleted — there is no step-source mode to
    // switch any more. Built-in is always on, Health Connect is an
    // additional import reconciled by max (healthSync), and
    // Manual is an additional add-on (addManualSteps). The stepSource
    // column stays for backup compat only; see the restore fallback
    // below, which maps a stored MANUAL back to BUILTIN.
    suspend fun disconnectHealth() {
        // Clear ONLY the link (connected flag / app / last sync) so Profile
        // stops showing a stale "Connected before / Last sync" forever
        // after a disconnect. The stepSource column is deliberately left
        // alone: it no longer selects a counting source (D17), so there
        // is nothing to reset here.
        updateProfileAtomically { it.copy(healthConnected = false, healthApp = null, healthLastSync = 0L) }
    }

    // ------------------------------------------------------------------ account switch (QA #12)
    /**
     * True when this device holds local user data worth protecting
     * on an account switch: a named/city profile, onboarding done,
     * or any recorded steps/walks/sleep/weight/water/contacts. A
     * blank fresh-install profile with no rows is not local data —
     * signing in then links without asking.
     */
    suspend fun hasLocalUserData(): Boolean {
        val profile = getProfile()
        if (profile.name.isNotBlank() || profile.city.isNotBlank() || profile.onboardingDone ||
            !profile.avatarUri.isNullOrBlank() || profile.avatarIndex != -1 ||
            profile.heightCm != null || profile.weightKg != Constants.DEFAULT_WEIGHT_KG ||
            profile.birthYear != null || profile.sex != null ||
            profile.healthConnected
        ) {
            return true
        }
        return dayDao.count() > 0 || walkDao.countAll() > 0 ||
            sleepDao.count() > 0 || weightDao.count() > 0 ||
            waterDao.count() > 0 || foodDao.count() > 0 ||
            contactDao.count() > 0 ||
            requestDao.count() > 0 || detectedDao.count() > 0 ||
            blockDao.count() > 0 || sessionDao.count() > 0 ||
            healthDao.count() > 0 || msgDao.countAll() > 0 ||
            challengeDao.count() > 0 || postDao.countMine() > 0 ||
            notifDao.count() > 0 ||
            // fx_food: favourites/recents/own foods are local
            // user data too (SharedPreferences, not Room).
            FoodUserStore.hasData(context)
    }

    /**
     * B1 re-test fix: the workout detector's in-progress bout lives
     * in "mashy_tracking" SharedPreferences (and in the running
     * TrackingService's memory), not in Room — clearing/importing
     * the DB alone would let a bout started under the previous
     * account/data emit a suggestion into the fresh data. Removing
     * the persisted bout covers a dead service; the reset stamp is
     * what a running service checks before its next feed/idle tick
     * (TrackingService.checkDetectorResetLocked). The sensor
     * baseline key is deliberately untouched: clearing it would
     * lose the delta since the last reading.
     */
    private fun resetDetectorBout() {
        try {
            context.getSharedPreferences("mashy_tracking", Context.MODE_PRIVATE)
                .edit()
                .remove("wdt_bout_start_ms")
                .remove("wdt_bout_steps")
                .remove("wdt_bout_last_step_ms")
                .remove("wdt_bout_suggested")
                // Cached notification steps/km/walking hint are the
                // old data's too — the next refresh recomputes them.
                .remove("cached_steps")
                .remove("cached_km")
                .remove("cached_paused")
                .remove("cached_walking")
                .putLong("wdt_reset_at", System.currentTimeMillis())
                .apply()
        } catch (_: Exception) {
            // Best effort: detection state is not step counting.
        }
    }

    /**
     * B1 / QA #12 option (a): clear ALL local data and start fresh
     * for [newUid]. Call ONLY after the user explicitly chose this
     * AND a backup export has already been produced for them (the
     * dialog enforces export-then-confirm; nothing here deletes on
     * its own). The fresh profile keeps only the UI language (not
     * personal data) and is linked to the new account, with
     * lastLinkedUid set to it so the next switch is detected too.
     * Onboarding runs again for the new account.
     */
    suspend fun clearAllLocalDataForNewAccount(newUid: String, method: AuthMethod) {
        // Before the DB clear, so a detector tick landing during it
        // resets instead of emitting the old account's bout into
        // the fresh data.
        resetDetectorBout()
        pauseMutex.withLock {
            db.withTransaction {
                val language = getProfile().language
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
                weightDao.clearAll()
                waterDao.clearAll()
                sleepDao.clearAll()
                foodDao.clearAll()
                detectedDao.clearAll()
                blockDao.clearAll()
                sessionDao.clear()
                profileDao.upsert(
                    ProfileEntity(
                        language = language,
                        authMethod = method.name,
                        authId = newUid,
                        firebaseUid = newUid,
                        lastLinkedUid = newUid,
                        onboardingDone = false
                    )
                )
            }
        }
        // Non-Room local data: the pre-import auto-backup file (a
        // full copy of the old data — Undo would restore it under
        // the new account) and avatar photos. Best effort per file;
        // the exported backup the user just saved via the share
        // sheet is theirs and is not touched.
        try {
            Backup.autoBackupFile(context).delete()
        } catch (_: Exception) {
        }
        // L1: the best-ever level (title badges) and the ladder
        // banner flag are per-account state in SharedPreferences —
        // the fresh account must not inherit the old account's
        // milestone titles (same contamination class as QA #12).
        try {
            context.getSharedPreferences(Levels.BEST_LEVEL_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(Levels.BEST_LEVEL_KEY)
                .remove("l1_ladder_banner_dismissed")
                .apply()
        } catch (_: Exception) {
        }
        // fx_food: favourites/recents/own foods are per-account
        // too — the fresh account must not inherit them.
        try {
            FoodUserStore.clear(context)
        } catch (_: Exception) {
        }
        try {
            File(context.filesDir, "avatars").listFiles()?.forEach { file ->
                try {
                    if (file.isFile) file.delete()
                } catch (_: Exception) {
                }
            }
        } catch (_: Exception) {
        }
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
     * silently truncated exports and totals once a
     * lifetime of walks passed it. Page size 500. Callers run under
     * [pauseMutex] inside a transaction (export), so no concurrent writer can shift offsets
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
     * inside one Room transaction, exactly like the import path's
     * snapshot — a walk finishing or a sync landing mid-export can no
     * longer tear the backup (steps without their walk or vice versa).
     * Callers that already hold the lock and a transaction
     * (importBackupJson) must use [exportBackupJsonUnchecked] instead:
     * [pauseMutex] is not re-entrant, so calling this one there would
     * deadlock. The ProfileScreen call site is untouched — the lock
     * lives here.
     */
    suspend fun exportBackupJson(): String =
        pauseMutex.withLock { db.withTransaction { exportBackupJsonUnchecked() } }

    /** The export itself, with no locking: call only while holding
     * [pauseMutex] inside a transaction (exportBackupJson provides
     * both for standalone callers; the import path already holds
     * them when it snapshots). */
    private suspend fun exportBackupJsonUnchecked(): String {
        // Raw queries below (allHealthDaySteps, messages, comments,
        // ratings) use db.openHelper.readableDatabase. That returns the
        // SAME underlying SQLiteDatabase instance as the writable
        // database Room's withTransaction() begins its transaction on
        // (one helper, one cached connection), so when this export runs
        // inside db.withTransaction — the import path's auto-backup
        // snapshot — the raw queries join that transaction
        // and read the same consistent snapshot as the DAO calls. No
        // separate connection is involved; do not switch them to
        // writableDatabase (identical object) or to a new helper.
        val profile = getProfile()
        // All walker ratings: the export is the backup's only ratings
        // source, and walkerRatings is what import restores into
        // walker_ratings (see importBackupUnchecked) — an empty list
        // here would lose every rating row on export/restore, so
        // hasRatedWalk would return false and a rated walk would
        // become rateable again. There is no DAO "all ratings" query
        // (ratingDao.forWalker("") only ever returns the ratings of a
        // walker literally called ""), so this uses the same raw-query
        // form as messages/comments below (same-transaction snapshot,
        // see the note above).
        val allRatings = db.openHelper.readableDatabase
            .query("SELECT walkerId, walkId, stars, time FROM walker_ratings ORDER BY id ASC")
            .use { c ->
                val out = mutableListOf<Backup.WalkerRatingJson>()
                while (c.moveToNext()) {
                    out += Backup.WalkerRatingJson(c.getString(0), c.getLong(1), c.getInt(2), c.getLong(3))
                }
                out
            }
        val data = Backup.BackupData(
            exportedAt = System.currentTimeMillis(),
            bestLevelEver = context.getSharedPreferences(
                Levels.BEST_LEVEL_PREFS, Context.MODE_PRIVATE
            ).getInt(Levels.BEST_LEVEL_KEY, 0),
            profile = Backup.ProfileJson(
                name = profile.name, city = profile.city, goal = profile.goal, weightKg = profile.weightKg,
                language = profile.language, stepSource = profile.stepSource, healthApp = profile.healthApp,
                healthConnected = profile.healthConnected, healthLastSync = profile.healthLastSync,
                streakFreezes = profile.streakFreezes, freezeMonth = profile.freezeMonth,
                reminderTime = profile.reminderTime,
                muteFriendNotifications = profile.muteFriendNotifications,
                muteRequestNotifications = profile.muteRequestNotifications,
                authMethod = AuthMethod.NONE.name, authId = "", avatarUri = profile.avatarUri,
                avatarIndex = profile.avatarIndex,
                heightCm = profile.heightCm, waterGoalMl = profile.waterGoalMl,
                sleepGoalMin = profile.sleepGoalMin,
                // P3 (v15): birth year + sex for the calories
                // estimate (year only, never a full date).
                birthYear = profile.birthYear, sex = profile.sex
            ),
            dailySteps = dayDao.range("2000-01-01", "2100-01-01").map {
                Backup.DailyStepJson(it.date, it.steps, it.goal, it.liveWalkSteps, it.healthSteps, it.manualSteps, it.backgroundSteps)
            },
            walks = allWalks().map {
                Backup.WalkJson(it.startedAt, it.endedAt, it.durationSec, it.steps, it.gpsKm, it.routeJson, it.kind, it.buddyId, it.date, it.status, it.requestId, it.id, it.isDetected)
            },
            walkRequests = allWalkRequests().map {
                Backup.WalkRequestJson(it.kind, it.date, it.time, it.area, it.durationMin, it.rangeKm, it.status, it.acceptedBy, it.fallbackEnabled, it.fallbackDate, it.fallbackTime, it.createdAt, it.id, it.lookupFailed)
            },
            messages = emptyList(), // filled below from raw query (all chats)
            posts = allPosts().map {
                Backup.PostJson(it.author, it.authorId, it.text, it.steps, it.distanceKm, it.kcal, it.time, it.isMine, it.id, it.walkId, it.kudosCount, it.likedByMe)
            },
            postComments = emptyList(),
            challenges = challengeDao.observeAll().first().map {
                Backup.ChallengeJson(it.title, it.type, it.targetSteps, it.targetGoalDays, it.startDate, it.endDate, it.progressSteps, it.goalDaysDone, it.joined)
            },
            walkers = walkerDao.all().map {
                Backup.WalkerJson(it.id, it.name, it.city, it.area, it.distanceKm, it.streak, it.rating, it.ratingCount, it.badgesJson, it.achievementsJson, it.joinedAt, it.avatarIndex)
            },
            walkerRatings = allRatings,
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
            blocks = blockDao.allBlocked(),
            // Phase 1 health (v12): all weigh-ins and water logs.
            weightEntries = weightDao.all().map {
                Backup.WeightEntryJson(it.date, it.weightKg, it.time)
            },
            waterEntries = waterDao.all().map {
                Backup.WaterEntryJson(it.date, it.ml, it.time)
            },
            // Phase 2 health (v13): all manual sleep logs.
            sleepEntries = sleepDao.all().map {
                Backup.SleepEntryJson(it.nightDate, it.bedtimeMs, it.wakeMs, it.source, it.time)
            },
            // P3 (v15): all food-diary entries.
            foodEntries = foodDao.all().map {
                Backup.FoodEntryJson(it.date, it.meal, it.name, it.kcal, it.portionLabel, it.time, it.source)
            }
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
        return Backup.toJson(data.copy(messages = allMessages, postComments = allComments))
    }

    /**
     * Import a backup. Refuses (INVALID_BACKUP) before changing anything when
     * the file is not a backup or its profile is empty. Takes an automatic
     * backup of the current data first, so a bad import can be undone.
     * Never throws (except CancellationException, which propagates):
     * a DB/IO failure inside the transaction (or in the
     * pre-transaction export / auto-backup write) is a failed Result, so
     * callers can report it instead of crashing on an uncaught exception.
     * On success the restored profile is returned, so the UI can seed its
     * settings fields from it directly instead of waiting on the flow.
     * (No @Transaction here: it is a documented no-op on a non-DAO
     * method — the real atomicity is the withTransaction below.)
     *
     * Round 29 LOW-3: [isUndo] skips the pre-import auto-backup snapshot.
     * [undoLastImport] restores the auto-backup file itself, so snapshotting
     * the current DB first would overwrite that file with the just-undone
     * (imported) state and a second Undo would re-apply the import.
     * With the skip, the file keeps the pre-import snapshot after an undo.
     * Defaults to false, so the single real-import caller is unaffected.
     */
    suspend fun importBackupJson(raw: String, isUndo: Boolean = false): Result<ProfileEntity> {
        val parsed = try {
            Backup.fromJson(raw)
        } catch (_: Exception) {
            return Result.failure(InvalidBackupException())
        }
        val profile = parsed.profile
        // R51/D6: only a MISSING profile refuses the import. A blank name
        // is legitimate now — a fresh install starts with an empty name,
        // so its own backup carries one — and rejecting it would make the
        // user's own backup unrestorable. The blank name restores
        // verbatim below; every display site falls back to "You" /
        // "Walking buddy" instead of showing it raw.
        if (profile == null) {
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
                // Final audit: never replace the DB under a live walk.
                if (sessionDao.get() != null) {
                    return@withLock Result.failure<ProfileEntity>(
                        LiveWalkActiveException()
                    )
                }
                // Round 29 LOW-3: an undo must NOT snapshot first — the
                // auto-backup file IS the pre-import state being restored.
                if (!isUndo) {
                    val snapshot = db.withTransaction { exportBackupJsonUnchecked() }
                    Backup.writeAutoBackup(context, snapshot)
                }
                // A detector bout from before the restore must not
                // emit into the restored data (see resetDetectorBout).
                resetDetectorBout()
                // Atomic: the whole replace runs in one Room transaction, so a
                // crash mid-import cannot leave a half-replaced database.
                db.withTransaction {
                    importBackupUnchecked(parsed, profile)
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * True when [date] is a valid yyyy-MM-dd (Africa/Cairo) date.
     * Backup files are user-editable JSON: a hand-edited or corrupt date
     * must never reach the DB, where Streak.fromDailySteps parses every
     * daily_steps row (Dates.parse) and would throw on every streak
     * computation. Import callers use this to SKIP unparseable rows —
     * one bad row must not fail a whole restore.
     *
     * Round 22 L-4: STRICT, not [Dates.parse]'s SMART. Dates.parse
     * resolves "2026-02-30" to 2026-02-28, so the old validator let an
     * impossible date into daily_steps, where Streak.fromDailySteps
     * then collapsed it onto the real 2026-02-28 row (last wins).
     * Dates.parse itself is NOT changed (other consumers may rely on
     * SMART); only this validator is strict — exact yyyy-MM-dd shape
     * plus ISO_LOCAL_DATE, whose resolver is STRICT and rejects a
     * day-of-month the month does not have.
     */
    private fun isValidBackupDate(date: String): Boolean {
        if (!Regex("^\\d{4}-\\d{2}-\\d{2}$").matches(date)) return false
        return try {
            // Round 26: ISO_LOCAL_DATE is already STRICT, so this is a
            // clarity-only no-op — it pins the resolver style explicitly
            // so a future reader cannot mistake it for SMART parsing.
            val parsed = LocalDate.parse(date, DateTimeFormatter.ISO_LOCAL_DATE.withResolverStyle(ResolverStyle.STRICT))
            // Final audit: reject ancient/far-future years — streak
            // simulation walks day-by-day from the earliest row.
            parsed.year in 2000..2100
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Round 24 LOW-2: the import-side mirror of the phone validation
     * in [Features.addContact] — a normalised phone is diallable when
     * it has 7..15 digits, and an Egyptian-looking number must be the
     * canonical +20 + 10 digits form (M-6), with the first digit
     * after +20 not 0 (a trunk-kept +2001… is malformed, not a real
     * number). Import skips rows that fail it; live addContact
     * rejects them. Kept here (not in Features) because the import
     * path lives in this file.
     */
    private fun isDiallablePhone(phone: String): Boolean {
        val digits = phone.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) return false
        val looksEgyptian = digits.startsWith("01") || digits.startsWith("20") || digits.startsWith("0020")
        if (looksEgyptian && !Regex("\\+20[1-9]\\d{9}").matches(phone)) return false
        return true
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
        weightDao.clearAll()
        waterDao.clearAll()
        sleepDao.clearAll()
        foodDao.clearAll()
        // Phase 2 health (v13): pending detected-workout suggestions
        // are transient, like the live-walk session below — a restore
        // replaces the DB state, so stale suggestions from before the
        // restore are cleared with it instead of surviving alongside
        // replaced walks. They are NOT exported (see Backup.kt).
        detectedDao.clearAll()
        blockDao.clearAll()
        sessionDao.clear()

        // B1 / QA #12: a backup carries no account link (export
        // strips it), so the CURRENT link state is preserved across
        // the restore instead of reset to blank. Resetting
        // lastLinkedUid to "" would make the next sign-in link
        // without a choice (AccountSwitchPolicy: never linked =
        // LINK) and publish the restored name under whatever
        // account signs in next. Preserving it means: signed in as
        // B and importing is B's explicit adoption (the observer
        // upserts under B); signed out with lastLinkedUid = A, a
        // later B sign-in still gets the choice dialog; a pending
        // switch stays pending (firebaseUid stays blank).
        val currentLink = getProfile()
        val restoredProfile = ProfileEntity(
            name = profile.name, city = profile.city,
            // Round 24 LOW-1: a hand-edited backup can carry out-of-range
            // numerics / unknown enums — clamp to the live-path ranges
            // (goal slider 3000..20000 and weight 30..300, both in
            // ProfileScreen and OnboardingScreen) and fall back unknown
            // enums to the live defaults, so a bad backup can no longer
            // leave a goal <= 0 (every day goal-met in Streak) or a
            // language / step source with no chip selected.
            goal = profile.goal.coerceIn(3000, 20000),
            // D6 (round 51): 0 means "no weight set" (DEFAULT_WEIGHT_KG)
            // — a fresh install stores 0, and a backup of it must
            // restore 0, not invent a weight. coerceIn(30, 300) would
            // turn that 0 into 30 kg. Only clamp a weight that was
            // actually set; a backup that already holds a real weight
            // (e.g. 75 from the owner's own data) is clamped as before.
            weightKg = if (profile.weightKg == Constants.DEFAULT_WEIGHT_KG) Constants.DEFAULT_WEIGHT_KG else profile.weightKg.coerceIn(30, 300),
            language = if (profile.language == "en" || profile.language == "ar") profile.language else "en",
            // D17: a stored MANUAL falls back to BUILTIN — MANUAL no
            // longer selects a counting source (Built-in is always on;
            // Manual is only an additional add-on in Profile), so a
            // restored MANUAL must not linger as a stored mode. A bare
            // getOrDefault is NOT enough: valueOf(MANUAL) succeeds.
            stepSource = runCatching { StepSource.valueOf(profile.stepSource) }.getOrDefault(StepSource.BUILTIN).let { if (it == StepSource.MANUAL) StepSource.BUILTIN else it }.name,
            healthApp = profile.healthApp,
            healthConnected = profile.healthConnected, healthLastSync = profile.healthLastSync,
            // Round 25: a hand-edited backup can carry a negative freeze
            // count — clamp to >= 0 (refreshStreakFreezes overwrites
            // this on the live path anyway, so this only guards the
            // restore itself). freezeMonth / reminderTime are left
            // unvalidated: nothing parses freezeMonth, and a malformed
            // reminderTime already falls back to 20:00 in
            // ReminderWorker.delayUntilNextReminder.
            streakFreezes = profile.streakFreezes.coerceAtLeast(0), freezeMonth = profile.freezeMonth,
            reminderTime = profile.reminderTime,
            muteFriendNotifications = profile.muteFriendNotifications,
            muteRequestNotifications = profile.muteRequestNotifications,
            authMethod = currentLink.authMethod, authId = currentLink.authId,
            firebaseUid = currentLink.firebaseUid,
            lastLinkedUid = currentLink.lastLinkedUid,
            avatarUri = profile.avatarUri,
            avatarIndex = profile.avatarIndex,
            // Phase 1 health (v12): height restores verbatim when set
            // (null = unset, never invented); a hand-edited out-of-range
            // height clamps to the plausible 50..250 cm, and the water
            // goal clamps to the live-path range 500..5000 ml, like
            // setWaterGoalMl. Old backups (no fields) restore null /
            // 2000 via the BackupData defaults.
            heightCm = profile.heightCm?.coerceIn(50, 250),
            waterGoalMl = profile.waterGoalMl.coerceIn(500, 5000),
            // Phase 2 health (v13): the sleep goal clamps to the
            // live-path range 240..720 min (4 h..12 h), like
            // setSleepGoalMin. Old backups (no field) restore 480
            // via the BackupData default.
            sleepGoalMin = profile.sleepGoalMin.coerceIn(240, 720),
            // P3 (v15): birth year + sex restore as a pair, only
            // when BOTH are valid (plausible year, MALE/FEMALE) —
            // a hand-edited half-pair restores as unset (null /
            // null) so the calories card asks instead of computing
            // from a guessed half. Old backups (no fields) restore
            // null / null via the BackupData defaults.
            birthYear = profile.birthYear?.takeIf {
                Calories.isValidBirthYear(it, Dates.todayLocalDate().year) &&
                    Calories.isValidSex(profile.sex)
            },
            sex = profile.sex?.takeIf {
                Calories.isValidSex(it) &&
                    Calories.isValidBirthYear(
                        profile.birthYear, Dates.todayLocalDate().year
                    )
            },
            onboardingDone = true
        )
        profileDao.upsert(restoredProfile)
        // NEW-A4-1: skip rows whose date does not parse — a malformed
        // date in daily_steps would throw in Streak.fromDailySteps on
        // every streak computation. One bad row never fails the whole
        // restore; the same guard below covers every other yyyy-MM-dd
        // column the import restores verbatim.
        for (d in parsed.dailySteps) {
            if (!isValidBackupDate(d.date)) continue
            // Round 24 LOW-2: a negative step count has no live meaning —
            // skip the row. A daily goal comes from the profile goal on
            // the live path, clamped 3000..20000 at row creation via
            // profileGoal(), so clamp the row's goal into that range
            // instead of skipping the row.
            if (d.steps < 0) continue
            // Round 36 item 3: skip rows whose per-source buckets do
            // not sum to the total. Every live writer adds the same
            // delta to the total and exactly one bucket (today's
            // get-or-insert creates an all-zero row; addSteps /
            // addManualSteps / recordBackgroundSteps / healthSync add
            // one delta to both; finish/delete use the identical
            // midnight-split share for total and liveWalkSteps), and
            // Seed seeds no daily rows, so a live row always satisfies
            // steps == sum(buckets) — a mismatch can only come from a
            // hand-edited backup. Skip the row like a bad date or a
            // negative total instead of adjusting a bucket or the
            // total: capping a bucket at the total would misrepresent
            // the bucket, and inventing steps is worse than dropping
            // one corrupt day. Clamp negatives first (round-26 rule),
            // then compare as Long so four huge hand-edited buckets
            // cannot overflow past the check. Rows already in the DB
            // are untouched (no backfill): this guards restores only.
            val liveWalk = d.liveWalkSteps.coerceAtLeast(0)
            val health = d.healthSteps.coerceAtLeast(0)
            val manual = d.manualSteps.coerceAtLeast(0)
            val background = d.backgroundSteps.coerceAtLeast(0)
            if (liveWalk.toLong() + health + manual + background != d.steps.toLong()) continue
            dayDao.upsert(DailyStepEntity(d.date, d.steps, d.goal.coerceIn(3000, 20000), liveWalk, health, manual, background))
        }
        // Round 22 H-1: walks and requests carry their ORIGINAL ids in
        // the backup now (WalkJson.id / WalkRequestJson.id), and import
        // builds old-id -> new-id maps exactly like the post-comment map
        // below — the inserts return the fresh row ids, so the maps are
        // correct whatever sqlite_sequence does after clearAll (DELETE
        // does not reset it, so new ids do NOT restart at 1). Requests
        // are restored BEFORE walks because a walk's requestId must be
        // remapped through the request map at insert time. Old backups
        // (all ids 0) fall back to position: export order is time DESC,
        // so under the dense-ids assumption the row at export index i
        // carried old id (count - i) — the newest row has the largest
        // old id. The fallback runs ONLY for pure old-format backups, so
        // it can never shadow a real-id lookup. A row skipped for a bad
        // date gets no map entry, so references to it become orphans: a
        // walk's requestId falls back to null (the legacy-null binding
        // in finishedWalkForRequest still applies) and a rating for it
        // is dropped outright (an orphaned rating would otherwise still
        // count in the walker's average at the next rateWalker
        // recompute).
        val oldRequestIdToNewId = mutableMapOf<Long, Long>()
        val pureOldRequests = parsed.walkRequests.all { it.id == 0L }
        parsed.walkRequests.forEachIndexed { index, r ->
            if (!isValidBackupDate(r.date)) return@forEachIndexed
            if (r.fallbackDate != null && !isValidBackupDate(r.fallbackDate)) return@forEachIndexed
            // Round 30: fall back unknown enum strings to the live
            // defaults (same stepSource pattern as the profile above) —
            // a hand-edited kind/status falls out of every Buddy filter
            // otherwise. PLANNED is the safe kind fallback. The old
            // reason — restoring a row as NOW would trip createWalkNow's
            // ALREADY_OPEN guard — no longer applies: createWalkNow is
            // deleted, countOpenNow (Daos.kt:121) has no live caller, and
            // Features.kt:335 is inside acceptPlannedRequest (the walker
            // lookup), not a guard. What still makes PLANNED safer is
            // expiry: an OPEN PLANNED row expires on isPast alone
            // (Features.kt:735–736) while an OPEN NOW row also needs the
            // 5-minute age floor (Features.kt:741–742, openNowMinAgeMs),
            // so a restored row with a recent createdAt expires sooner
            // as PLANNED; and an ACCEPTED PLANNED row is stricter (grace
            // 0 vs NOW's +30 min, Features.kt:131,162). The numerics are
            // Int, so clamp with the Int zero.
            val newId = requestDao.insert(WalkRequestEntity(kind = runCatching { RequestKind.valueOf(r.kind) }.getOrDefault(RequestKind.PLANNED).name, date = r.date, time = r.time, area = r.area, durationMin = r.durationMin.coerceAtLeast(0), rangeKm = r.rangeKm.coerceAtLeast(0), status = runCatching { RequestStatus.valueOf(r.status) }.getOrDefault(RequestStatus.OPEN).name, acceptedBy = r.acceptedBy, fallbackEnabled = r.fallbackEnabled, fallbackDate = r.fallbackDate, fallbackTime = r.fallbackTime, createdAt = r.createdAt, lookupFailed = r.lookupFailed))
            if (r.id != 0L) {
                oldRequestIdToNewId[r.id] = newId
            } else if (pureOldRequests) {
                oldRequestIdToNewId[(parsed.walkRequests.size - index).toLong()] = newId
            }
        }
        val oldWalkIdToNewId = mutableMapOf<Long, Long>()
        val pureOldWalks = parsed.walks.all { it.id == 0L }
        parsed.walks.forEachIndexed { index, w ->
            if (!isValidBackupDate(w.date)) return@forEachIndexed
            // Round 24 LOW-2: a negative step count or duration has no
            // live meaning — skip the row (same drop treatment as the
            // stars guard below).
            if (w.steps < 0 || w.durationSec < 0) return@forEachIndexed
            val remappedRequestId = w.requestId?.let { oldRequestIdToNewId[it] }
            // Round 30: fall back unknown enum strings to the live
            // defaults (same stepSource pattern as the profile above) —
            // the walks table only ever receives FINISHED rows live
            // (finishLiveWalkLocked inserts FINISHED only), so FINISHED
            // is the consistent status fallback and keeps the row
            // rateable; SOLO is the solo-walk kind. Round 31: RUNNING
            // is also mapped to FINISHED — it is a valid enum value, so
            // the valueOf fallback above cannot catch it, but a RUNNING
            // value in a backup is by construction hand-edited or stale
            // (no live session exists to resume after a restore), and a
            // restored RUNNING walk is a finished walk by definition.
            val newId = walkDao.insert(WalkEntity(startedAt = w.startedAt, endedAt = w.endedAt, durationSec = w.durationSec, steps = w.steps, gpsKm = w.gpsKm?.coerceAtLeast(0.0), routeJson = w.routeJson, kind = runCatching { WalkKind.valueOf(w.kind) }.getOrDefault(WalkKind.SOLO).name, buddyId = w.buddyId, requestId = remappedRequestId, date = w.date, status = runCatching { WalkStatus.valueOf(w.status) }.getOrDefault(WalkStatus.FINISHED).let { if (it == WalkStatus.RUNNING) WalkStatus.FINISHED else it }.name, isDetected = w.isDetected))
            if (w.id != 0L) {
                oldWalkIdToNewId[w.id] = newId
            } else if (pureOldWalks) {
                oldWalkIdToNewId[(parsed.walks.size - index).toLong()] = newId
            }
        }
        for (m in parsed.messages) msgDao.insert(MessageEntity(chatId = m.chatId, isGroup = m.isGroup, sender = m.sender, text = m.text, time = m.time))
        // Round 25: post steps is a display counter — clamp a negative
        // value to 0 instead of dropping the row (steps is nullable, so
        // a null stays null).
        // B2 (QA #3): a pre-B2 backup still carries the seeded fake
        // posts — skip them on import (like seed walkers below) so
        // a restore never resurrects fictional content in-session.
        // insertedPostIds stays index-aligned with parsed.posts
        // (null = skipped) for the comment id remap below.
        val insertedPostIds = mutableListOf<Long?>()
        for (p in parsed.posts) {
            val entity = PostEntity(author = p.author, authorId = p.authorId, text = p.text, steps = p.steps?.coerceAtLeast(0), distanceKm = p.distanceKm?.coerceAtLeast(0.0), kcal = p.kcal?.coerceAtLeast(0.0), time = p.time, isMine = p.isMine,
            // Area C (v11): restore the walk link + kudos. The walk id
            // is the OLD walk id, so it is remapped through the same
            // oldWalkIdToNewId map the walks loop above built — a
            // link to a walk that was not restored (dropped row)
            // becomes null rather than a dangling id. A negative
            // kudos count from a hand-edited backup clamps to 0 —
            // and likedByMe is dropped with it (count <= 0), so a
            // hand-edited backup cannot restore liked=true with
            // no kudos behind it.
            walkId = p.walkId?.let { oldWalkIdToNewId[it] }, kudosCount = p.kudosCount.coerceAtLeast(0), likedByMe = p.likedByMe && p.kudosCount > 0)
            insertedPostIds += if (SeedCleanup.isSeededPost(entity)) null else postDao.insert(entity)
        }
        // Comments reference the ORIGINAL post ids. The old code treated
        // a 1-based, non-contiguous post id as a 0-based index into the
        // restored list, attaching comments to the wrong post (off by one,
        // and worse after any deletion). Build an old-id -> new-id map:
        // backups written by this version carry the original id in
        // PostJson.id; older backups (all ids 0) fall back to position
        // in the exported list: export order is time DESC, so under the
        // dense-ids assumption the row at export index i carried old id
        // (count - i) — the newest row has the largest old id. The
        // restored list is in that same export order (new-id ASC, since
        // inserts happen in export order), so the fallback key is
        // (count - index), matching the walk/request fallbacks above.
        // The positional fallback runs ONLY for pure old-format backups:
        // for new-format backups it would pollute the map, and an orphan
        // comment (on a post deleted before export —
        // deletePost deletes the post but not its comments) would map
        // positionally onto a surviving post instead of being dropped.
        // A positional key must also never shadow a real-id lookup, so the
        // two branches are exclusive. Orphan comments (postId not in the
        // map) are dropped by the `?: continue` below.
        val oldIdToNewId = mutableMapOf<Long, Long>()
        val pureOldFormat = parsed.posts.all { it.id == 0L }
        parsed.posts.forEachIndexed { index, postJson ->
            val newId = insertedPostIds.getOrNull(index) ?: return@forEachIndexed
            if (postJson.id != 0L) {
                oldIdToNewId[postJson.id] = newId
            } else if (pureOldFormat) {
                oldIdToNewId[(parsed.posts.size - index).toLong()] = newId
            }
        }
        for (c in parsed.postComments) {
            val targetId = oldIdToNewId[c.postId] ?: continue
            commentDao.insert(PostCommentEntity(postId = targetId, author = c.author, text = c.text, time = c.time, isMine = c.isMine))
        }
        for (c in parsed.challenges) {
            if (!isValidBackupDate(c.startDate) || !isValidBackupDate(c.endDate)) continue
            // Round 24 LOW-2: the effective target is targetSteps when
            // > 0, else targetGoalDays (ChallengesScreen:1023-1025) — a
            // row with neither > 0 has no valid target, so skip it.
            if (c.targetSteps <= 0 && c.targetGoalDays <= 0) continue
            // Round 25: progress counters are display values — clamp
            // negatives to 0 instead of dropping the row (progress is
            // recomputed by refreshChallengeProgress on the live path).
            // Round 30: fall back an unknown challenge type to WEEKLY
            // (the default tab) — an unknown type renders in no
            // Challenges tab while still being progress-updated.
            challengeDao.upsert(ChallengeEntity(title = c.title, type = runCatching { ChallengeType.valueOf(c.type) }.getOrDefault(ChallengeType.WEEKLY).name, targetSteps = c.targetSteps, targetGoalDays = c.targetGoalDays, startDate = c.startDate, endDate = c.endDate, progressSteps = c.progressSteps.coerceAtLeast(0), goalDaysDone = c.goalDaysDone.coerceAtLeast(0), joined = c.joined))
        }
        // Round 24 LOW-2: the live path (rateWalker) only ever stores a
        // rating averaged from 1..5 stars, so 0..5, with count >= 0 —
        // clamp a hand-edited backup's values into that range instead
        // of dropping the walker row.
        // Round 25: streak is a display counter — clamp negatives to 0
        // the same way (the old lifetimeSteps clause is gone with the
        // field, LOW-2).
        // Seed directory ids are never restored: a backup only ever
        // contains the seed walkers (no real walker rows are ever
        // created), and re-inserting them would present invented
        // people as real again. Non-seed rows (a hand-edited backup)
        // still restore as before.
        val seedWalkerIds = Seed.WALKERS.map { it.id }.toSet()
        for (w in parsed.walkers) {
            if (w.id in seedWalkerIds) continue
            walkerDao.upsert(WalkerEntity(id = w.id, name = w.name, city = w.city, area = w.area, distanceKm = w.distanceKm.coerceAtLeast(0.0), streak = w.streak.coerceAtLeast(0), rating = w.rating.coerceIn(0.0, 5.0), ratingCount = w.ratingCount.coerceAtLeast(0), badgesJson = w.badgesJson, achievementsJson = w.achievementsJson, joinedAt = w.joinedAt, avatarIndex = w.avatarIndex))
        }
        for (r in parsed.walkerRatings) {
            // Round 22 H-1: drop ratings whose walk was skipped on import
            // (bad date) or never existed in the backup — a verbatim
            // walkId would bind the rating to the wrong walk, or to no
            // walk while still inflating the walker's average at the next
            // rateWalker recompute.
            // Round 23: drop ratings with stars outside 1..5 — the live
            // path enforces the same range in rateWalker, and an
            // out-of-range value from a hand-edited backup would
            // otherwise be averaged into the walker at the next
            // rateWalker recompute. Exported values are always 1..5.
            val targetWalkId = oldWalkIdToNewId[r.walkId] ?: continue
            if (r.stars !in 1..5) continue
            ratingDao.insert(WalkerRatingEntity(walkerId = r.walkerId, walkId = targetWalkId, stars = r.stars, time = r.time))
        }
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
            // Round 24 LOW-2: same validation as live Features.addContact
            // — a blank name or an undiallable/short phone is skipped,
            // not stored. The phone is normalised first (same
            // canonicaliser the dedup below uses), then checked with the
            // same rules addContact applies (M-6).
            if (c.name.isBlank()) continue
            // H-3: the single canonical normaliser in Features — the
            // old Repository copy (digits-only, no +20) is deleted, so
            // import dedup now agrees with addContact.
            val phone = AppContainer.features.normalisePhone(c.phone)
            if (!isDiallablePhone(phone)) continue
            if (!seenPhones.add(phone)) continue
            contactDao.insert(TrustedContactEntity(name = c.name.trim(), phone = phone))
        }
        for (n in parsed.notifications) notifDao.insert(NotificationEntity(type = n.type, title = n.title, body = n.body, time = n.time, isRead = n.isRead))
        // Round 25: memberCount / distanceKm / reported / counted steps
        // are display counters — clamp negatives to 0 instead of
        // dropping the row (distanceKm is Double).
        // B2 (QA #3): same skip for the seeded fake groups g1-g3.
        for (g in parsed.groups) {
            val entity = GroupEntity(id = g.id, name = g.name, area = g.area, memberCount = g.memberCount.coerceAtLeast(0), joined = g.joined, memberIds = g.memberIds)
            if (!SeedCleanup.isSeededGroup(entity)) groupDao.upsert(entity)
        }
        for (r in parsed.routes) routeDao.upsert(RouteEntity(name = r.name, area = r.area, distanceKm = r.distanceKm.coerceAtLeast(0.0), pointsJson = r.pointsJson))
        for (h in parsed.healthDaySteps) {
            if (!isValidBackupDate(h.date)) continue
            healthDao.upsert(HealthDayStepEntity(date = h.date, app = h.app, reportedSteps = h.reportedSteps.coerceAtLeast(0), countedSteps = h.countedSteps.coerceAtLeast(0)))
        }
        // Phase 1 health (v12): weigh-ins and water logs restore like
        // the other dated tables — bad dates are skipped, and rows
        // with no live meaning are skipped too (a weight outside the
        // live 30..300 kg range logWeight enforces, or a drink outside
        // the live 1..2000 ml range logWater enforces).
        // The profile weight above already restores the latest weight;
        // these rows restore the history behind it.
        for (w in parsed.weightEntries) {
            if (!isValidBackupDate(w.date)) continue
            if (w.weightKg !in 30.0..300.0) continue
            weightDao.insert(WeightEntryEntity(date = w.date, weightKg = w.weightKg, time = w.time))
        }
        for (w in parsed.waterEntries) {
            if (!isValidBackupDate(w.date)) continue
            if (w.ml !in 1..2000) continue
            waterDao.insert(WaterEntryEntity(date = w.date, ml = w.ml, time = w.time))
        }
        // Phase 2 health (v13, B1 / QA #6): manual sleep logs
        // restore like the other dated tables — rows with no live
        // meaning are skipped (an end at or before the start, or a
        // duration outside the live 30 min..20 h range logSleepEntry
        // enforces). The stored nightDate is NOT trusted and NOT
        // validated against the bedtime: it is recomputed with the
        // current rule (Dates.nightDateOf, bedtime − 12 h). That
        // accepts old backups written under the pre-B1 rule (Cairo
        // date of bedtime) and repairs their nights on import,
        // exactly like the v13→v14 migration does in place. Only
        // "manual" is ever stored: Health Connect sessions are read
        // live, never stored. The recompute is guarded so one absurd
        // bedtimeMs cannot throw and fail the whole restore.
        // Recomputing can land two rows on one night (an old backup
        // holding both 00:30 and the previous 23:30 under different
        // stored dates, or a hand-edited duplicate): keep the
        // newest log time per night, matching the read rule, and
        // insert only that row. An invalid row never blocks a valid
        // row for the same night — validation happens before the
        // per-night winner is chosen.
        val sleepByNight = mutableMapOf<String, SleepEntryEntity>()
        for (s in parsed.sleepEntries) {
            if (s.wakeMs <= s.bedtimeMs) continue
            if (s.wakeMs - s.bedtimeMs !in 30L * 60 * 1000..20L * 60 * 60 * 1000) continue
            val nightDate = try {
                Dates.nightDateOf(s.bedtimeMs)
            } catch (_: Exception) {
                continue
            }
            val candidate = SleepEntryEntity(
                nightDate = nightDate, bedtimeMs = s.bedtimeMs,
                wakeMs = s.wakeMs, source = "manual", time = s.time
            )
            val existing = sleepByNight[nightDate]
            if (existing == null || candidate.time >= existing.time) {
                sleepByNight[nightDate] = candidate
            }
        }
        for (entry in sleepByNight.values.sortedBy { it.bedtimeMs }) {
            sleepDao.insert(entry)
        }
        // P3 (v15): food-diary entries restore like the other
        // dated tables — bad dates and rows with no live meaning
        // are skipped (unknown meal/source, blank name, kcal
        // outside the live 1..5000 range addFoodEntry enforces).
        // Old backups carry no foodEntries and restore none.
        for (f in parsed.foodEntries) {
            if (!isValidBackupDate(f.date)) continue
            if (FoodMeal.entries.none { it.name == f.meal }) continue
            if (FoodSource.entries.none { it.name == f.source }) continue
            if (f.name.isBlank()) continue
            if (f.kcal !in FoodCatalog.MANUAL_KCAL_MIN..FoodCatalog.MANUAL_KCAL_MAX) continue
            foodDao.insert(
                FoodEntryEntity(
                    date = f.date, meal = f.meal, name = f.name.trim(),
                    kcal = f.kcal, portionLabel = f.portionLabel.trim(),
                    time = f.time.coerceAtLeast(0L), source = f.source
                )
            )
        }
        for (b in parsed.blocks) blockDao.block(BlockEntity(b))
        // L1: best-ever level restores from the backup (0 for old
        // backups) — never keep the previous data's titles, and
        // never lose titles the backup had earned. Clamped sane.
        try {
            context.getSharedPreferences(Levels.BEST_LEVEL_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putInt(Levels.BEST_LEVEL_KEY, parsed.bestLevelEver.coerceIn(0, 10_000))
                .apply()
        } catch (_: Exception) {
        }
        return Result.success(restoredProfile)
    }

    /** Restore the automatic backup taken before the last import.
     * Round 29 LOW-3: passes isUndo so the restore does not overwrite
     * the auto-backup file with a snapshot of the just-undone state —
     * the file keeps the pre-import snapshot, so a second Undo cannot
     * re-apply the import. (The UI also disables the button after a
     * successful undo; this is the data-layer half of the fix.) */
    suspend fun undoLastImport(): Result<ProfileEntity> {
        val raw = Backup.readAutoBackup(context) ?: return Result.failure(NoAutoBackupException())
        return importBackupJson(raw, isUndo = true)
    }

    // ------------------------------------------------------------------ helpers
    /** All route points flattened across segments. Breaks are
     * dropped — use [decodeSegments] wherever the route line is
     * drawn, so it never joins across a manual pause. */
    fun decodePoints(json: String?): List<Pair<Double, Double>> =
        RouteSegments.decodePoints(json)

    /**
     * The route as segments separated by manual-pause breaks
     * (`[]` markers in routeJson; see [RouteSegments]). Old routes
     * without breaks decode as a single segment.
     */
    fun decodeSegments(json: String?): List<List<Pair<Double, Double>>> =
        RouteSegments.decodeSegments(json)

    /**
     * Like [decodePoints] but keeps the altitude: each point is
     * (lat, lng, alt), with alt null when the stored point has only
     * [lat, lng]. Segment breaks are dropped. Never throws — bad
     * JSON yields an empty list.
     */
    fun decodePointsWithAlt(json: String?): List<Triple<Double, Double, Double?>> {
        if (json.isNullOrBlank() || json == "[]") return emptyList()
        return try {
            Json.decodeFromString<List<List<Double>>>(json).mapNotNull {
                if (it.size >= 2) Triple(it[0], it[1], it.getOrNull(2)) else null
            }
        } catch (_: Exception) {
            emptyList()
        }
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
        } catch (e: CancellationException) {
            throw e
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
