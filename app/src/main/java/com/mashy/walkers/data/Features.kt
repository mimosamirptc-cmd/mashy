package com.mashy.walkers.data

import kotlinx.coroutines.flow.Flow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.time.LocalDate

/** Social + Buddy + challenges + reports. Backed by the same Room database. */
class MashyFeatures(
    private val repo: MashyRepository,
    private val db: MashyDatabase
) {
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
    private val blockDao = db.blockDao()
    private val walkDao = db.walkDao()

    // ------------------------------------------------------------- walk requests
    suspend fun createWalkNow(
        rangeKm: Int,
        fallbackEnabled: Boolean,
        fallbackDate: String?,
        fallbackTime: String?
    ): WalkRequestEntity {
        val profile = repo.getProfile()
        val today = Dates.today()
        val req = WalkRequestEntity(
            kind = RequestKind.NOW.name,
            date = today,
            time = Dates.timeOfDay(System.currentTimeMillis()),
            area = profile.city,
            rangeKm = rangeKm,
            fallbackEnabled = fallbackEnabled,
            fallbackDate = fallbackDate,
            fallbackTime = fallbackTime,
            createdAt = System.currentTimeMillis()
        )
        val id = requestDao.insert(req)
        return acceptWalkNow(req.copy(id = id))
    }

    /** Walk Now acceptance is decided at send time (web parity): if a walker is
     * in range, the nearest one (rotating by fewest acceptances) accepts at once.
     * If nobody is in range and the fallback is on, the walk is scheduled. */
    private suspend fun acceptWalkNow(req: WalkRequestEntity): WalkRequestEntity {
        val blocked = blockDao.allBlocked().toSet()
        val walkers = walkerDao.all().filter { it.id !in blocked && it.distanceKm <= req.rangeKm }
        if (walkers.isEmpty()) {
            if (req.fallbackEnabled && req.fallbackDate != null && req.fallbackTime != null) {
                val planned = WalkRequestEntity(
                    kind = RequestKind.PLANNED.name,
                    date = req.fallbackDate,
                    time = req.fallbackTime,
                    area = req.area,
                    durationMin = req.durationMin,
                    rangeKm = req.rangeKm,
                    createdAt = System.currentTimeMillis()
                )
                val plannedId = requestDao.insert(planned)
                notify(
                    "walk_request",
                    "No one in range — walk scheduled",
                    "Your instant request found nobody in range, so it was scheduled for ${req.fallbackDate} at ${req.fallbackTime}."
                )
                requestDao.update(req.copy(status = RequestStatus.CANCELLED.name))
                return planned.copy(id = plannedId)
            }
            notify("walk_request", "No walkers in range", "No walkers are within ${req.rangeKm} km right now. Try again later.")
            // Nobody in range and no fallback: close the NOW request instead
            // of leaving it OPEN forever — nothing ever accepts a NOW request
            // after send time, so it would sit as a "Waiting…" card that can
            // never resolve, and repeated sends would stack such cards.
            requestDao.update(req.copy(status = RequestStatus.CANCELLED.name))
            return req.copy(status = RequestStatus.CANCELLED.name)
        }
        val accepter = pickAccepter(walkers)
        val accepted = req.copy(status = RequestStatus.ACCEPTED.name, acceptedBy = accepter.id)
        requestDao.update(accepted)
        notify(
            "walk_request",
            "Walk accepted",
            "${accepter.name} accepted your Walk Now request. Suggested meeting points are in the Buddy tab."
        )
        return accepted
    }

    private suspend fun pickAccepter(candidates: List<WalkerEntity>): WalkerEntity {
        // Rotate among nearest walkers by fewest past acceptances.
        val counts = requestDao.page(500, 0)
            .mapNotNull { it.acceptedBy }
            .groupingBy { it }.eachCount()
        return candidates.sortedWith(
            compareBy<WalkerEntity> { counts[it.id] ?: 0 }.thenBy { it.distanceKm }
        ).first()
    }

    suspend fun createPlanned(date: String, time: String, durationMin: Int): WalkRequestEntity {
        val profile = repo.getProfile()
        val req = WalkRequestEntity(
            kind = RequestKind.PLANNED.name,
            date = date,
            time = time,
            area = profile.city,
            durationMin = durationMin,
            rangeKm = Constants.DEFAULT_WALK_NOW_RANGE_KM,
            createdAt = System.currentTimeMillis()
        )
        val id = requestDao.insert(req)
        return req.copy(id = id)
    }

    /** Planned requests are accepted ~20 s after publishing by the nearest walker. */
    suspend fun acceptPlannedRequest(requestId: Long): WalkRequestEntity? {
        val req = requestDao.get(requestId) ?: return null
        if (req.status != RequestStatus.OPEN.name) return req
        val blocked = blockDao.allBlocked().toSet()
        val walkers = walkerDao.all().filter { it.id !in blocked }
        if (walkers.isEmpty()) return req
        val accepter = pickAccepter(walkers)
        val accepted = req.copy(status = RequestStatus.ACCEPTED.name, acceptedBy = accepter.id)
        requestDao.update(accepted)
        notify("walk_request", "Planned walk accepted", "${accepter.name} accepted your planned walk on ${req.date} at ${req.time}.")
        return accepted
    }

    suspend fun cancelRequest(requestId: Long) {
        val req = requestDao.get(requestId) ?: return
        requestDao.update(req.copy(status = RequestStatus.CANCELLED.name))
        // Blocking a walker also cancels their standing acceptance (web parity).
        if (req.acceptedBy != null) {
            notify("walk_request", "Walk request cancelled", "Your walk request was cancelled.")
        }
    }

    suspend fun requestsPage(limit: Int, offset: Int): List<WalkRequestEntity> = requestDao.page(limit, offset)
    suspend fun openRequests(): List<WalkRequestEntity> = requestDao.openRequests()

    // --------------------------------------------------------------------- chat
    private val buddyReplies = listOf(
        "Sounds good! See you there.",
        "Perfect, I will be there on time.",
        "Great — let us meet at the suggested point.",
        "I am in! Bringing water.",
        "Let us do it, see you soon."
    )
    private val groupReplies = listOf(
        "Count me in!",
        "I will join the next one.",
        "Great route, let us walk it again.",
        "See you all at the meeting point."
    )
    // Arabic variants — simulated replies must match the app language,
    // otherwise the "walker" answers in English inside Arabic UI.
    private val buddyRepliesAr = listOf(
        "تمام! أشوفك هناك.",
        "ممتاز، هكون هناك في المعاد.",
        "جميل — نتقابل عند نقطة التجمع.",
        "أنا جاي! هجيب ميّه.",
        "يلا بينا، أشوفك قريب."
    )
    private val groupRepliesAr = listOf(
        "أنا معاكم!",
        "هشارك في المشية الجاية.",
        "طريق جميل، نمشيه تاني.",
        "أشوفكم كلكم عند نقطة التجمع."
    )
    private val groupMembers = listOf("Sara", "Omar", "Tarek", "Huda")

    suspend fun sendMessage(chatId: String, isGroup: Boolean, text: String) {
        if (text.isBlank()) return
        val now = System.currentTimeMillis()
        msgDao.insert(MessageEntity(chatId = chatId, isGroup = isGroup, sender = "me", text = text.trim(), time = now))
        // Simulated reply from the other side (demo walkers, as in the web app).
        val count = msgDao.count(chatId, isGroup)
        val arabic = try { repo.getProfile().language == "ar" } catch (_: Exception) { false }
        val buddyList = if (arabic) buddyRepliesAr else buddyReplies
        val groupList = if (arabic) groupRepliesAr else groupReplies
        val reply = if (isGroup) {
            val member = groupMembers[(count % groupMembers.size)]
            member to groupList[count % groupList.size]
        } else {
            val walker = walkerDao.get(chatId)
            (walker?.name ?: "Friend") to buddyList[count % buddyList.size]
        }
        msgDao.insert(MessageEntity(chatId = chatId, isGroup = isGroup, sender = reply.first, text = reply.second, time = now + 1000))
    }

    suspend fun latestMessages(chatId: String, isGroup: Boolean, limit: Int = 200): List<MessageEntity> =
        msgDao.latest(chatId, isGroup, limit).reversed()

    suspend fun earlierMessages(chatId: String, isGroup: Boolean, beforeId: Long, limit: Int = 200): List<MessageEntity> =
        msgDao.earlier(chatId, isGroup, beforeId, limit).reversed()

    // --------------------------------------------------------------------- posts
    suspend fun postsPage(limit: Int, offset: Int): List<PostEntity> = postDao.page(limit, offset)

    suspend fun createPost(text: String, walkId: Long? = null): Long {
        val profile = repo.getProfile()
        var steps: Int? = null
        var km: Double? = null
        var kcal: Double? = null
        if (walkId != null) {
            val walk = walkDao.get(walkId)
            if (walk != null) {
                steps = walk.steps
                km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
                kcal = Constants.kcalForSteps(walk.steps, profile.weightKg)
            }
        }
        return postDao.insert(
            PostEntity(author = profile.name, authorId = "me", text = text.trim(), steps = steps, distanceKm = km, kcal = kcal, time = System.currentTimeMillis(), isMine = true)
        )
    }

    suspend fun deletePost(postId: Long) {
        val post = postDao.get(postId) ?: return
        postDao.delete(post)
    }

    suspend fun latestComments(postId: Long, limit: Int = 200): List<PostCommentEntity> =
        commentDao.latest(postId, limit).reversed()

    suspend fun earlierComments(postId: Long, beforeId: Long, limit: Int = 200): List<PostCommentEntity> =
        commentDao.earlier(postId, beforeId, limit).reversed()

    suspend fun commentsCount(postId: Long): Int = commentDao.count(postId)

    suspend fun addComment(postId: Long, text: String): Long {
        if (text.isBlank()) return -1
        val profile = repo.getProfile()
        val id = commentDao.insert(
            PostCommentEntity(postId = postId, author = profile.name, text = text.trim(), time = System.currentTimeMillis(), isMine = true)
        )
        // The post author replies (demo friends, as in the web app).
        val post = postDao.get(postId)
        if (post != null && !post.isMine) {
            commentDao.insert(
                PostCommentEntity(postId = postId, author = post.author, text = "Thanks! Great to hear from you.", time = System.currentTimeMillis() + 1000)
            )
        }
        return id
    }

    suspend fun deleteComment(commentId: Long, postId: Long) {
        val comments = commentDao.latest(postId, 500)
        comments.firstOrNull { it.id == commentId }?.let { commentDao.delete(it) }
    }

    // --------------------------------------------------------------------- challenges
    fun challengesFlow(): Flow<List<ChallengeEntity>> = challengeDao.observeAll()

    suspend fun createChallenge(title: String, type: ChallengeType, targetSteps: Int, targetGoalDays: Int, startDate: String, endDate: String): Long {
        return challengeDao.upsert(
            ChallengeEntity(title = title, type = type.name, targetSteps = targetSteps, targetGoalDays = targetGoalDays, startDate = startDate, endDate = endDate)
        )
    }

    suspend fun deleteChallenge(id: Long) {
        challengeDao.get(id)?.let { challengeDao.delete(it) }
    }

    /** Recompute a challenge's progress from dated daily steps. */
    suspend fun refreshChallengeProgress(challengeId: Long) {
        val ch = challengeDao.get(challengeId) ?: return
        val days = repo.daysInRange(ch.startDate, ch.endDate)
        val steps = days.sumOf { it.steps }
        val goalDays = days.count { it.steps >= it.goal }
        challengeDao.update(ch.copy(progressSteps = steps, goalDaysDone = goalDays))
    }

    // --------------------------------------------------------------------- walkers
    fun walkersFlow(): Flow<List<WalkerEntity>> = walkerDao.observeAll()
    suspend fun getWalker(id: String): WalkerEntity? = walkerDao.get(id)
    suspend fun allWalkers(): List<WalkerEntity> = walkerDao.all()

    suspend fun blockWalker(walkerId: String) {
        blockDao.block(BlockEntity(walkerId))
        // Blocking cancels any standing acceptance from that walker.
        for (req in requestDao.openRequests()) {
            if (req.acceptedBy == walkerId) {
                requestDao.update(req.copy(status = RequestStatus.CANCELLED.name, acceptedBy = null))
            }
        }
        val latest = requestDao.latestAcceptedNow()
        if (latest?.acceptedBy == walkerId) {
            requestDao.update(latest.copy(status = RequestStatus.CANCELLED.name, acceptedBy = null))
        }
    }

    suspend fun unblockWalker(walkerId: String) = blockDao.unblock(walkerId)
    suspend fun isBlocked(walkerId: String): Boolean = blockDao.isBlocked(walkerId)

    /** Ratings are only allowed after a finished Buddy walk with that walker. */
    suspend fun rateWalker(walkerId: String, walkId: Long, stars: Int): Boolean {
        val walk = walkDao.get(walkId) ?: return false
        if (walk.kind != WalkKind.BUDDY.name || walk.buddyId != walkerId) return false
        if (walk.status != WalkStatus.FINISHED.name) return false
        ratingDao.insert(WalkerRatingEntity(walkerId = walkerId, walkId = walkId, stars = stars, time = System.currentTimeMillis()))
        val walker = walkerDao.get(walkerId) ?: return true
        val ratings = ratingDao.forWalker(walkerId)
        val avg = ratings.map { it.stars }.average()
        walkerDao.upsert(walker.copy(rating = avg, ratingCount = ratings.size))
        return true
    }

    // --------------------------------------------------------------------- trusted contacts
    fun contactsFlow(): Flow<List<TrustedContactEntity>> = contactDao.observeAll()
    suspend fun allContacts(): List<TrustedContactEntity> = contactDao.all()

    /** Normalise Arabic-Indic digits; a dialable number needs 7–15 digits. */
    fun normalisePhone(raw: String): String {
        val sb = StringBuilder()
        for (c in raw) {
            when (c) {
                in '٠'..'٩' -> sb.append('0' + (c - '٠'))
                in '۰'..'۹' -> sb.append('0' + (c - '۰'))
                in '0'..'9' -> sb.append(c)
            }
        }
        return sb.toString()
    }

    suspend fun addContact(name: String, rawPhone: String): Result<Long> {
        val phone = normalisePhone(rawPhone)
        if (name.isBlank()) return Result.failure(IllegalArgumentException("Enter a name"))
        if (phone.length < 7 || phone.length > 15) {
            return Result.failure(IllegalArgumentException("Enter a dialable phone number"))
        }
        val id = contactDao.insert(TrustedContactEntity(name = name.trim(), phone = phone))
        return Result.success(id)
    }

    suspend fun deleteContact(contact: TrustedContactEntity) = contactDao.delete(contact)

    // --------------------------------------------------------------------- notifications
    suspend fun notify(type: String, title: String, body: String): NotificationEntity {
        val entity = NotificationEntity(type = type, title = title, body = body, time = System.currentTimeMillis())
        val id = notifDao.insert(entity)
        return entity.copy(id = id)
    }

    suspend fun notificationsPage(limit: Int, offset: Int): List<NotificationEntity> = notifDao.page(limit, offset)
    suspend fun unreadCount(): Int = notifDao.unreadCount()
    suspend fun markAllNotificationsRead() = notifDao.markAllRead()
    suspend fun deleteNotification(id: Long) = notifDao.deleteById(id)

    // --------------------------------------------------------------------- groups / routes
    fun groupsFlow(): Flow<List<GroupEntity>> = groupDao.observeAll()
    suspend fun joinGroup(groupId: String, joined: Boolean) {
        val g = groupDao.get(groupId) ?: return
        groupDao.upsert(g.copy(joined = joined))
    }

    fun routesFlow(): Flow<List<RouteEntity>> = routeDao.observeAll()
    suspend fun addRoute(name: String, area: String, distanceKm: Double, pointsJson: String?) {
        routeDao.upsert(RouteEntity(name = name, area = area, distanceKm = distanceKm, pointsJson = pointsJson))
    }

    // --------------------------------------------------------------------- leaderboard
    data class BoardEntry(val walkerId: String, val name: String, val steps: Long, val isMe: Boolean)

    /** Live rivals: typical week x deterministic 0.75–1.25 factor, totals grow weekly. */
    suspend fun weeklyBoard(weekStart: LocalDate): List<BoardEntry> {
        val weekKey = Dates.format(weekStart)
        val mySteps = repo.rangeSteps(Dates.format(weekStart), Dates.format(weekStart.plusDays(6))).toLong()
        val entries = mutableListOf(BoardEntry("me", repo.getProfile().name, mySteps, true))
        val blocked = blockDao.allBlocked().toSet()
        for (w in walkerDao.all()) {
            if (w.id in blocked) continue
            val factor = Seed.weeklyFactor(w.id, weekKey)
            val steps = (w.weeklyPace * factor).toLong()
            entries += BoardEntry(w.id, w.name, steps, false)
        }
        return entries.sortedByDescending { it.steps }
    }

    suspend fun monthlyBoard(year: Int, month: Int): List<BoardEntry> {
        val first = LocalDate.of(year, month, 1)
        val last = first.plusMonths(1).minusDays(1)
        val mySteps = repo.rangeSteps(Dates.format(first), Dates.format(last)).toLong()
        val entries = mutableListOf(BoardEntry("me", repo.getProfile().name, mySteps, true))
        val blocked = blockDao.allBlocked().toSet()
        val weeksInMonth = 4
        for (w in walkerDao.all()) {
            if (w.id in blocked) continue
            var total = 0L
            for (i in 0 until weeksInMonth) {
                val wk = Dates.weekStart(first.plusDays(i * 7L))
                total += (w.weeklyPace * Seed.weeklyFactor(w.id, Dates.format(wk))).toLong()
            }
            entries += BoardEntry(w.id, w.name, total, false)
        }
        return entries.sortedByDescending { it.steps }
    }

    /** A walker's lifetime total grows week by week from its seed total. */
    fun lifetimeSteps(walker: WalkerEntity, nowMs: Long): Long {
        val weeks = ((nowMs - walker.joinedAt) / (7L * 24 * 60 * 60 * 1000)).coerceAtLeast(0)
        return walker.lifetimeSteps + weeks * walker.weeklyPace
    }

    // --------------------------------------------------------------------- reports
    data class DayPoint(val date: String, val steps: Int, val goal: Int, val km: Double, val kcal: Double)
    data class WeekReport(val weekStart: String, val days: List<DayPoint>, val totalSteps: Int, val totalKm: Double, val totalKcal: Double, val goalDays: Int)
    data class MonthReport(val year: Int, val month: Int, val days: List<DayPoint>, val totalSteps: Int, val totalKm: Double, val totalKcal: Double, val goalDays: Int)
    data class YearReport(val year: Int, val months: List<MonthReport>)

    private fun point(day: DailyStepEntity, weightKg: Int): DayPoint =
        DayPoint(day.date, day.steps, day.goal, Constants.kmForSteps(day.steps), Constants.kcalForSteps(day.steps, weightKg))

    suspend fun weekReport(weekStart: LocalDate): WeekReport {
        val profile = repo.getProfile()
        val days = (0..6).map { weekStart.plusDays(it.toLong()) }
        val rows = repo.daysInRange(Dates.format(days.first()), Dates.format(days.last())).associateBy { it.date }
        val points = days.map { d ->
            val key = Dates.format(d)
            rows[key]?.let { point(it, profile.weightKg) } ?: DayPoint(key, 0, profile.goal, 0.0, 0.0)
        }
        return WeekReport(Dates.format(weekStart), points, points.sumOf { it.steps }, points.sumOf { it.km }, points.sumOf { it.kcal }, points.count { it.steps >= it.goal })
    }

    suspend fun monthReport(year: Int, month: Int): MonthReport {
        val profile = repo.getProfile()
        val dates = Dates.monthDays(year, month)
        val rows = repo.daysInRange(dates.first(), dates.last()).associateBy { it.date }
        val points = dates.map { key ->
            rows[key]?.let { point(it, profile.weightKg) } ?: DayPoint(key, 0, profile.goal, 0.0, 0.0)
        }
        return MonthReport(year, month, points, points.sumOf { it.steps }, points.sumOf { it.km }, points.sumOf { it.kcal }, points.count { it.steps >= it.goal })
    }

    suspend fun yearReport(year: Int): YearReport {
        val months = (1..12).map { monthReport(year, it) }
        return YearReport(year, months)
    }
}
