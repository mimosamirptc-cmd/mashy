package com.mashy.walkers.data

import android.content.Context
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.first
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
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
                groupDao.upsert(GroupEntity(id = id, name = name, area = area, memberCount = 24, joined = id == "g1"))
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
    }

    // ------------------------------------------------------------------ profile
    fun profileFlow(): Flow<ProfileEntity?> = profileDao.observe()
    suspend fun getProfile(): ProfileEntity = profileDao.get() ?: ProfileEntity().also { profileDao.upsert(it) }
    suspend fun updateProfile(profile: ProfileEntity) = profileDao.update(profile)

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
        val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = getProfile().goal)
        dayDao.upsert(row.copy(steps = row.steps + steps, manualSteps = row.manualSteps + steps))
    }

    /** Background steps counted by the hardware sensor outside a live walk. */
    suspend fun recordBackgroundSteps(steps: Int) {
        if (steps <= 0) return
        addSteps(Dates.today(), steps, StepSource.BUILTIN)
    }

    /** Add steps from a source, keeping the per-source breakdown. */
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

    // ------------------------------------------------------------------ streak
    suspend fun computeStreak(): Streak.Result {
        val rows = dayDao.range("2000-01-01", Dates.today())
        val today = Dates.todayLocalDate()
        // Simulation always starts from the fixed initial grant (1); the
        // monthly grants inside the simulation reproduce the stored balance.
        return Streak.fromDailySteps(rows, startingFreezes = 1, today = today)
    }

    /** Recompute streak after a day boundary and persist the remaining freezes. */
    suspend fun refreshStreakFreezes() {
        val result = computeStreak()
        val profile = getProfile()
        if (profile.streakFreezes != result.freezesLeft) {
            updateProfile(profile.copy(streakFreezes = result.freezesLeft, freezeMonth = Dates.monthOf(Dates.todayLocalDate())))
        }
    }

    // ------------------------------------------------------------------ live walk
    suspend fun getLiveSession(): LiveWalkSessionEntity? = sessionDao.get()

    suspend fun startLiveWalk(kind: WalkKind, buddyId: String?, requestId: Long?): LiveWalkSessionEntity {
        val now = System.currentTimeMillis()
        val session = LiveWalkSessionEntity(
            startedAt = now, kind = kind.name, buddyId = buddyId,
            requestId = requestId, lastStepAt = now
        )
        sessionDao.upsert(session)
        return session
    }

    suspend fun addLiveSteps(count: Int) {
        val s = sessionDao.get() ?: return
        sessionDao.upsert(s.copy(steps = s.steps + count, lastStepAt = System.currentTimeMillis()))
    }

    suspend fun addGpsPoint(lat: Double, lng: Double) {
        val s = sessionDao.get() ?: return
        val points = decodePoints(s.routeJson).toMutableList()
        val prev = points.lastOrNull()
        var km = s.gpsKm
        if (prev != null) km += haversineKm(prev.first, prev.second, lat, lng)
        points += lat to lng
        sessionDao.upsert(s.copy(routeJson = Json.encodeToString(points.map { listOf(it.first, it.second) }), gpsKm = km))
    }

    suspend fun setLivePaused(paused: Boolean) {
        val s = sessionDao.get() ?: return
        sessionDao.upsert(s.copy(paused = paused))
    }

    /**
     * Finish the live walk. Steps are split across midnight (Cairo) so each
     * day gets its own share. The walk is only cleared after a successful save.
     * Returns the saved walk, or null if there was no session.
     */
    suspend fun finishLiveWalk(): WalkEntity? {
        val s = sessionDao.get() ?: return null
        val now = System.currentTimeMillis()
        val durationSec = ((now - s.startedAt) / 1000).toInt().coerceAtMost(86_400)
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
            date = startDate,
            status = WalkStatus.FINISHED.name
        )
        val id = walkDao.insert(walk)
        sessionDao.clear()
        return walk.copy(id = id)
    }

    suspend fun discardLiveWalk() {
        sessionDao.clear()
    }

    /** Delete a finished walk (with its steps removed from the day totals). */
    suspend fun deleteWalk(walkId: Long): Boolean {
        val walk = walkDao.get(walkId) ?: return false
        val row = dayDao.get(walk.date)
        if (row != null) {
            dayDao.upsert(
                row.copy(
                    steps = (row.steps - walk.steps).coerceAtLeast(0),
                    liveWalkSteps = (row.liveWalkSteps - walk.steps).coerceAtLeast(0)
                )
            )
        }
        walkDao.delete(walk)
        return true
    }

    suspend fun walksPage(limit: Int, offset: Int): List<WalkEntity> = walkDao.page(limit, offset)

    /** Remove test walks (<=30 s and <=100 steps) with a backup file first. */
    suspend fun clearTestWalks(): Int {
        val testWalks = walkDao.page(200, 0).filter { it.durationSec <= 30 && it.steps <= 100 }
        if (testWalks.isEmpty()) return 0
        Backup.writeAutoBackup(context, exportBackupJson())
        for (w in testWalks) deleteWalk(w.id)
        return testWalks.size
    }

    // ------------------------------------------------------------------ Health Connect (delta-only)
    /**
     * Import the day total the Health app reports. Only the delta over what is
     * already counted (live-walk + previously imported steps) is added, so a
     * 9,000-step import after a 3,600-step live walk adds 5,400 — never double.
     * Returns the number of steps actually added.
     */
    suspend fun healthSync(app: String, reportedTotalToday: Int, date: String = Dates.today()): Int {
        val row = dayDao.get(date) ?: DailyStepEntity(date = date, goal = getProfile().goal)
        val alreadyCounted = row.liveWalkSteps + row.healthSteps
        val delta = (reportedTotalToday - alreadyCounted).coerceAtLeast(0)
        healthDao.upsert(
            HealthDayStepEntity(date = date, app = app, reportedSteps = reportedTotalToday, countedSteps = row.healthSteps + delta)
        )
        if (delta > 0) addSteps(date, delta, StepSource.HEALTH)
        val profile = getProfile()
        updateProfile(profile.copy(healthLastSync = System.currentTimeMillis(), healthApp = app, healthConnected = true, stepSource = StepSource.HEALTH.name))
        return delta
    }

    suspend fun setStepSource(source: StepSource, healthApp: String? = null) {
        val profile = getProfile()
        val connected = if (source == StepSource.HEALTH) profile.healthConnected else false
        updateProfile(profile.copy(stepSource = source.name, healthApp = healthApp ?: profile.healthApp, healthConnected = connected))
    }

    suspend fun disconnectHealth() {
        val profile = getProfile()
        updateProfile(profile.copy(healthConnected = false, stepSource = StepSource.BUILTIN.name))
    }

    // ------------------------------------------------------------------ backup
    suspend fun exportBackupJson(): String {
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
                authMethod = profile.authMethod, authId = profile.authId, avatarUri = profile.avatarUri
            ),
            dailySteps = dayDao.range("2000-01-01", "2100-01-01").map {
                Backup.DailyStepJson(it.date, it.steps, it.goal, it.liveWalkSteps, it.healthSteps, it.manualSteps)
            },
            walks = walkDao.page(10_000, 0).map {
                Backup.WalkJson(it.startedAt, it.endedAt, it.durationSec, it.steps, it.gpsKm, it.routeJson, it.kind, it.buddyId, it.date, it.status)
            },
            walkRequests = requestDao.page(10_000, 0).map {
                Backup.WalkRequestJson(it.kind, it.date, it.time, it.area, it.durationMin, it.rangeKm, it.status, it.acceptedBy, it.fallbackEnabled, it.fallbackDate, it.fallbackTime, it.createdAt)
            },
            messages = emptyList(), // filled below from raw query (all chats)
            posts = postDao.page(10_000, 0).map {
                Backup.PostJson(it.author, it.authorId, it.text, it.steps, it.distanceKm, it.kcal, it.time, it.isMine)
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
            notifications = notifDao.page(10_000, 0).map {
                Backup.NotificationJson(it.type, it.title, it.body, it.time, it.isRead)
            },
            groups = groupDao.observeAll().first().map {
                Backup.GroupJson(it.id, it.name, it.area, it.memberCount, it.joined)
            },
            routes = routeDao.observeAll().first().map {
                Backup.RouteJson(it.name, it.area, it.distanceKm, it.pointsJson)
            },
            healthDaySteps = healthDao.recent().map {
                Backup.HealthDayStepJson(it.date, it.app, it.reportedSteps, it.countedSteps)
            },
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
     */
    suspend fun importBackupJson(raw: String): Result<Unit> {
        val parsed = try {
            Backup.fromJson(raw)
        } catch (_: Exception) {
            return Result.failure(IllegalArgumentException("INVALID_BACKUP"))
        }
        val profile = parsed.profile
        if (profile == null || profile.name.isBlank()) {
            return Result.failure(IllegalArgumentException("INVALID_BACKUP"))
        }
        Backup.writeAutoBackup(context, exportBackupJson())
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

        profileDao.upsert(
            ProfileEntity(
                name = profile.name, city = profile.city, goal = profile.goal, weightKg = profile.weightKg,
                language = profile.language, stepSource = profile.stepSource, healthApp = profile.healthApp,
                healthConnected = profile.healthConnected, healthLastSync = profile.healthLastSync,
                streakFreezes = profile.streakFreezes, freezeMonth = profile.freezeMonth,
                reminderTime = profile.reminderTime,
                muteFriendNotifications = profile.muteFriendNotifications,
                muteRequestNotifications = profile.muteRequestNotifications,
                authMethod = profile.authMethod, authId = profile.authId, avatarUri = profile.avatarUri,
                onboardingDone = true
            )
        )
        for (d in parsed.dailySteps) dayDao.upsert(DailyStepEntity(d.date, d.steps, d.goal, d.liveWalkSteps, d.healthSteps, d.manualSteps))
        for (w in parsed.walks) walkDao.insert(WalkEntity(startedAt = w.startedAt, endedAt = w.endedAt, durationSec = w.durationSec, steps = w.steps, gpsKm = w.gpsKm, routeJson = w.routeJson, kind = w.kind, buddyId = w.buddyId, date = w.date, status = w.status))
        for (r in parsed.walkRequests) requestDao.insert(WalkRequestEntity(kind = r.kind, date = r.date, time = r.time, area = r.area, durationMin = r.durationMin, rangeKm = r.rangeKm, status = r.status, acceptedBy = r.acceptedBy, fallbackEnabled = r.fallbackEnabled, fallbackDate = r.fallbackDate, fallbackTime = r.fallbackTime, createdAt = r.createdAt))
        for (m in parsed.messages) msgDao.insert(MessageEntity(chatId = m.chatId, isGroup = m.isGroup, sender = m.sender, text = m.text, time = m.time))
        for (p in parsed.posts) postDao.insert(PostEntity(author = p.author, authorId = p.authorId, text = p.text, steps = p.steps, distanceKm = p.distanceKm, kcal = p.kcal, time = p.time, isMine = p.isMine))
        // Comments reference post ids by insertion order; they are restored by
        // matching on the original post order (posts were inserted in order).
        val restoredPosts = postDao.page(10_000, 0).sortedBy { it.id }
        for (c in parsed.postComments) {
            val target = restoredPosts.getOrNull(c.postId.toInt().coerceAtLeast(0))
            if (target != null) commentDao.insert(PostCommentEntity(postId = target.id, author = c.author, text = c.text, time = c.time, isMine = c.isMine))
        }
        for (c in parsed.challenges) challengeDao.upsert(ChallengeEntity(title = c.title, type = c.type, targetSteps = c.targetSteps, targetGoalDays = c.targetGoalDays, startDate = c.startDate, endDate = c.endDate, progressSteps = c.progressSteps, goalDaysDone = c.goalDaysDone, joined = c.joined))
        for (w in parsed.walkers) walkerDao.upsert(WalkerEntity(id = w.id, name = w.name, city = w.city, area = w.area, distanceKm = w.distanceKm, lifetimeSteps = w.lifetimeSteps, streak = w.streak, rating = w.rating, ratingCount = w.ratingCount, badgesJson = w.badgesJson, achievementsJson = w.achievementsJson, weeklyPace = w.weeklyPace, joinedAt = w.joinedAt, avatarIndex = w.avatarIndex))
        for (r in parsed.walkerRatings) ratingDao.insert(WalkerRatingEntity(walkerId = r.walkerId, walkId = r.walkId, stars = r.stars, time = r.time))
        for (c in parsed.trustedContacts) contactDao.insert(TrustedContactEntity(name = c.name, phone = c.phone))
        for (n in parsed.notifications) notifDao.insert(NotificationEntity(type = n.type, title = n.title, body = n.body, time = n.time, isRead = n.isRead))
        for (g in parsed.groups) groupDao.upsert(GroupEntity(id = g.id, name = g.name, area = g.area, memberCount = g.memberCount, joined = g.joined))
        for (r in parsed.routes) routeDao.upsert(RouteEntity(name = r.name, area = r.area, distanceKm = r.distanceKm, pointsJson = r.pointsJson))
        for (h in parsed.healthDaySteps) healthDao.upsert(HealthDayStepEntity(date = h.date, app = h.app, reportedSteps = h.reportedSteps, countedSteps = h.countedSteps))
        for (b in parsed.blocks) blockDao.block(BlockEntity(b))
        return Result.success(Unit)
    }

    /** Restore the automatic backup taken before the last import. */
    suspend fun undoLastImport(): Result<Unit> {
        val raw = Backup.readAutoBackup(context) ?: return Result.failure(IllegalStateException("NO_AUTO_BACKUP"))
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

    // DAOs exposed for feature repositories in the same package
    internal fun dbs(): MashyDatabase = db
}
