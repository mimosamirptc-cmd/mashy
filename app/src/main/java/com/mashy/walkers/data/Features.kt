package com.mashy.walkers.data

import android.content.Context
import android.util.Log
import com.mashy.walkers.R
import com.mashy.walkers.service.Notifications
import com.mashy.walkers.service.PlannedAcceptWorker
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.parseStrictIsoDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import androidx.room.withTransaction
import java.time.LocalDate

/** Social + Buddy + challenges + reports. Backed by the same Room database. */
class MashyFeatures(
    private val repo: MashyRepository,
    private val db: MashyDatabase
) {
    // Request states live in the RequestStatus enum (Constants.kt):
    // COMPLETED for an accepted request whose Buddy walk finished, EXPIRED
    // for a request that died on its own (nobody in range / time passed).
    // EXPIRED is kept apart from CANCELLED so the Buddy archive can label
    // expired rows distinctly from requests the user cancelled themselves —
    // the archive shows both (cancelled + expired), with the "Expired"
    // label on expired ones. Statuses are stored as the enum .name in the
    // String column, so they survive backup/restore.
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
    private val liveWalkDao = db.liveWalkSessionDao()

    /**
     * Serialises rateWalker's check+insert: without it two in-flight
     * ratings could both pass hasRatedWalk and both insert, inflating the
     * average (there is no unique index to enforce one rating per walk).
     */
    private val rateMutex = Mutex()

    /**
     * Serialises finishedWalkForRequest's legacy-walk claim (H-2):
     * the scan + stamp must be atomic, otherwise two concurrent
     * callers (the sweep + a completed card, or two cards) can both
     * pick the same unclaimed pre-v7 walk and both bind to it. The
     * whole scan runs under it — the scan is read-only Room paging,
     * and the sweep already calls this sequentially.
     */
    private val legacyClaimMutex = Mutex()

    /**
     * Serialises addContact's check+insert: without it two in-flight
     * adds (e.g. a rapid double-tap) could both pass the duplicate
     * check and both insert the same contact. There is no unique index
     * to enforce this in the DB, so the mutex is the guard.
     */
    private val contactMutex = Mutex()

    /**
     * Serialises createChallenge's dedupe-check+upsert (M-10): without
     * it two in-flight creates could both pass the duplicate check and
     * both upsert a new row. There is no unique index to enforce the
     * dedupe key in the DB, so the mutex is the guard — the same
     * pattern as [rateMutex] / [contactMutex].
     */
    private val challengeMutex = Mutex()

    /**
     * Serialises createPost's dedupe-check+insert (M-16): without it
     * two in-flight posts could both pass the duplicate check and both
     * insert. There is no unique index to enforce this in the DB, so
     * the mutex is the guard — the same pattern as [rateMutex] /
     * [contactMutex].
     */
    private val postMutex = Mutex()

    /** Window in which an identical post by the same author counts as
     * a duplicate of the earlier post (M-16). */
    private val postDedupeWindowMs = 10_000L

    /** Blank walker names must never reach a notification body (or a
     * chat destination title): fall back to the localised "Walking
     * buddy" string, the same fallback the UI paths use. */
    private fun walkerDisplayName(context: Context, name: String): String =
        name.takeIf { it.isNotBlank() } ?: context.getString(R.string.chat_walker_fallback)

    private suspend fun isArabic(): Boolean =
        try { repo.getProfile().language == "ar" } catch (e: CancellationException) { throw e } catch (_: Exception) { false }

    /** True when [date]/[time] is already in the past (Cairo). */
    private fun isPast(date: String, time: String): Boolean {
        return try {
            val d = Dates.parse(date)
            val today = Dates.todayLocalDate()
            when {
                d.isBefore(today) -> true
                d.isAfter(today) -> false
                else -> Dates.minutesOf(time) <= Dates.minutesOf(Dates.timeOfDay(System.currentTimeMillis()))
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Grace after a Walk Now walk window ends before its ACCEPTED row
     * is stale: the user was matched at once and may still be heading
     * to the meeting point, so the row must survive its own duration
     * plus this window. After that an abandoned Accepted card expires
     * instead of blocking Walk Now until a manual cancel (M-5).
     */
    private val acceptedNowGraceMin = 30

    /**
     * Minimum age before the sweeper may expire an OPEN Walk Now row
     * (A2-7): a NOW row's date/time is its creation time, so isPast is
     * true within its creation minute — without a floor, a Refresh
     * during a send could expire the row mid-send and post "walk
     * expired", and the accept path would then resurrect it. A send
     * takes seconds, so 5 minutes is far outside any in-flight send
     * while still letting a genuinely orphaned OPEN NOW row expire
     * as a backstop. Legacy rows with createdAt == 0 are far older
     * than this, so they stay eligible.
     */
    private val openNowMinAgeMs = 5 * 60 * 1000L

    /**
     * True when an ACCEPTED request's walk window has fully passed, so
     * the sweeper may expire it as stale. A Walk Now request's time is
     * its creation time, so isPast is true within the same minute — an
     * ACCEPTED NOW row must therefore NOT be judged by isPast alone,
     * or expiring it on the send handler's own refresh would kill the
     * Accepted card before any human could tap Start. NOW-kind
     * ACCEPTED rows are stale only once start + durationMin + the
     * grace above has passed (and a row dated before today is stale
     * outright). PLANNED ACCEPTED rows get a grace window — start time
     * + durationMin — so a walk accepted for 18:00 is not expired by
     * the next refresh after 18:00 while the user is at the meeting
     * point about to tap Start; expiry only fires once the walk
     * window has actually passed.
     */
    private fun isAcceptanceStale(req: WalkRequestEntity): Boolean {
        val graceMin = if (req.kind == RequestKind.NOW.name) acceptedNowGraceMin else 0
        return try {
            val d = Dates.parse(req.date)
            val today = Dates.todayLocalDate()
            when {
                d.isBefore(today) -> true
                d.isAfter(today) -> false
                else -> Dates.minutesOf(Dates.timeOfDay(System.currentTimeMillis())) >
                    Dates.minutesOf(req.time) + req.durationMin.coerceAtLeast(0) + graceMin
            }
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Walk-event notification: always stores the in-app DB row, and also
     * posts a REAL system notification (distinct id per request, deep link
     * to the Buddy tab or the relevant chat). This function NEVER throws:
     * both the DB insert and the system post are best-effort, so a
     * notification problem can never fail — or orphan the worker of — the
     * acceptance/cancellation that already happened.
     */
    private suspend fun notifyEvent(
        context: Context,
        type: String,
        requestId: Long?,
        destination: String?,
        title: String,
        body: String
    ) {
        try {
            notify(type, title, body)
        } catch (e: CancellationException) {
            // Cancellation must propagate: swallowing it would keep a
            // cancelled worker/scope running past its cancellation.
            throw e
        } catch (_: Exception) {
            // Best-effort only: the stored row is a fallback, not a
            // precondition — the caller must never fail over this.
        }
        try {
            Notifications.showSystemOnly(
                context,
                if (requestId != null) Notifications.requestNotifId(requestId) else Notifications.NOTIF_REQUEST_ID,
                type, title, body, destination
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Best-effort only: the DB row above is the fallback.
        }
    }

    /**
     * Enqueue the planned-acceptance worker for a request row, with one
     * retry. WorkManager.getInstance can throw (e.g. not yet
     * initialised); a second failure is NOT swallowed — it propagates
     * so the caller surfaces it, and the row is never left worker-less
     * without the user knowing.
     */
    private fun enqueuePlannedAccept(context: Context, requestId: Long) {
        try {
            PlannedAcceptWorker.enqueue(context, requestId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PlannedAcceptWorker.enqueue(context, requestId)
        }
    }

    /**
     * Expire a request row with one retry: a transient DB failure on the
     * EXPIRED update must not silently leave the row OPEN. If the retry
     * also fails the exception propagates, so the caller shows a failure
     * instead of the row sitting OPEN with no worker and no notice.
     * Cancellation is never retried — it propagates immediately.
     * [lookupFailed] marks the row as expired because the walker
     * lookup threw (A2-6), not because nobody was in range — the
     * stale-clear reads it to report "failed" instead of "none".
     * B-1 (round 15): a marker already set on the row is preserved
     * even when [lookupFailed] is false, so a caller expiring with
     * the default (notably the sweeper) cannot clear a marker that
     * was persisted on the still-OPEN row when an earlier expire
     * attempt failed.
     */
    private suspend fun expireRequestWithRetry(req: WalkRequestEntity, lookupFailed: Boolean = false) {
        val marker = lookupFailed || req.lookupFailed
        try {
            requestDao.update(req.copy(status = RequestStatus.EXPIRED.name, lookupFailed = marker))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            requestDao.update(req.copy(status = RequestStatus.EXPIRED.name, lookupFailed = marker))
        }
    }

    /**
     * Best-effort cleanup of a just-inserted planned row whose enqueue
     * (or preceding step) failed: mark it EXPIRED so no worker-less OPEN
     * card blocks a re-publish with DUPLICATE. Never throws — the
     * original failure is what propagates. (Delete would need a DAO
     * method that does not exist; EXPIRED rows are excluded from the
     * DUPLICATE check and shown in the archive, not the Scheduled tab.)
     */
    private suspend fun expireOrphanPlanned(planned: WalkRequestEntity) {
        try {
            requestDao.update(planned.copy(status = RequestStatus.EXPIRED.name))
        } catch (e: CancellationException) {
            // Best-effort cleanup first, then propagate the cancellation:
            // callers already handle CE, and swallowing it would keep a
            // cancelled scope running past its cancellation.
            try {
                requestDao.update(planned.copy(status = RequestStatus.EXPIRED.name))
            } catch (_: Exception) {
            }
            throw e
        } catch (_: Exception) {
        }
    }

    /**
     * Update a request row with one retry: a transient DB failure on the
     * update must not silently leave the row in its old state. Cancellation
     * is never retried — it propagates immediately.
     */
    private suspend fun updateRequestWithRetry(req: WalkRequestEntity) {
        try {
            requestDao.update(req)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            requestDao.update(req)
        }
    }

    // ------------------------------------------------------------- walk requests
    /**
     * Throws IllegalArgumentException("PAST_DATE") for a past fallback
     * date/time, ("DUPLICATE") when the fallback slot is already held,
     * and ("ALREADY_OPEN") when an OPEN/ACCEPTED NOW row already exists
     * — the DB-level duplicate guard, atomic with the insert (same
     * pattern as createPlanned): the UI tap guard can be raced past by
     * a rotation re-tap after the 8 s stale-clear, so the check must
     * live here, not only in the UI.
     */
    suspend fun createWalkNow(
        rangeKm: Int,
        fallbackEnabled: Boolean,
        fallbackDate: String?,
        fallbackTime: String?,
        context: Context,
        fallbackDurationMin: Int = 45
    ): WalkRequestEntity {
        if (fallbackEnabled && fallbackDate != null && fallbackTime != null && isPast(fallbackDate, fallbackTime)) {
            throw IllegalArgumentException("PAST_DATE")
        }
        val profile = repo.getProfile()
        val today = Dates.today()
        val req = WalkRequestEntity(
            kind = RequestKind.NOW.name,
            date = today,
            time = Dates.timeOfDay(System.currentTimeMillis()),
            area = profile.city,
            rangeKm = rangeKm,
            durationMin = fallbackDurationMin,
            fallbackEnabled = fallbackEnabled,
            fallbackDate = fallbackDate,
            fallbackTime = fallbackTime,
            createdAt = System.currentTimeMillis()
        )
        val id = db.withTransaction {
            if (requestDao.countOpenNow() > 0) throw IllegalArgumentException("ALREADY_OPEN")
            requestDao.insert(req)
        }
        return acceptWalkNow(req.copy(id = id), context)
    }

    /** Walk Now acceptance is decided at send time (web parity): if a walker is
     * in range, the nearest one (rotating by fewest acceptances) accepts at once.
     * If nobody is in range and the fallback is on, the walk is scheduled. */
    private suspend fun acceptWalkNow(req: WalkRequestEntity, context: Context): WalkRequestEntity {
        // Guarded: if the walker lookup throws, the NOW row must not stay
        // OPEN forever (nothing ever resolves a NOW row) while the UI
        // reports "send failed" and a re-send stacks a second row — expire
        // it best-effort, then propagate the failure.
        val walkers = try {
            val blocked = blockDao.allBlocked().toSet()
            walkerDao.all().filter { it.id !in blocked && it.distanceKm <= req.rangeKm }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // B-1 (round 15): persist the lookup-failure marker on the
            // still-OPEN row FIRST, best-effort — if the expire below
            // throws on both attempts, the row is left OPEN and the
            // sweeper later expires it; without the marker already on
            // the row, the sweeper would expire it with lookupFailed =
            // false and the stale-clear would report "none" instead of
            // "failed". expireRequestWithRetry also preserves an
            // already-set marker (see its KDoc), so the marker survives
            // either path. Cancellation is never swallowed here.
            try {
                requestDao.update(req.copy(lookupFailed = true))
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
            try {
                // A2-6: mark the expired row as a lookup failure, so
                // the stale-clear (which only sees the EXPIRED row)
                // reports "failed" instead of "no walkers in range".
                expireRequestWithRetry(req, lookupFailed = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
            throw e
        }
        if (walkers.isEmpty()) {
            if (req.fallbackEnabled && req.fallbackDate != null && req.fallbackTime != null) {
                val fbDate = req.fallbackDate
                val fbTime = req.fallbackTime
                val planned = WalkRequestEntity(
                    kind = RequestKind.PLANNED.name,
                    date = fbDate,
                    time = fbTime,
                    area = req.area,
                    durationMin = req.durationMin,
                    rangeKm = req.rangeKm,
                    createdAt = System.currentTimeMillis()
                )
                // DUPLICATE contract, same as createPlanned: the fallback
                // used to insert without checking, so a user with an OPEN
                // planned walk at the same date/time got a double booking.
                // Check + insert are atomic (one transaction) so two
                // concurrent fallbacks cannot both pass the check. On
                // DUPLICATE the NOW row is expired best-effort first: no
                // planned row was created and nothing will ever resolve
                // the NOW row, so leaving it OPEN would stack a dead
                // "Waiting…" card (the sweeper expires past-due OPEN NOW
                // rows as a backstop).
                val plannedId = try {
                    db.withTransaction {
                        if (requestDao.countOpenPlannedAt(fbDate, fbTime) > 0) {
                            throw IllegalArgumentException("DUPLICATE")
                        }
                        requestDao.insert(planned)
                    }
                } catch (e: IllegalArgumentException) {
                    if (e.message == "DUPLICATE") {
                        try {
                            expireRequestWithRetry(req)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Exception) {
                        }
                    }
                    throw e
                }
                // Expire the NOW row BEFORE the enqueue: if the enqueue
                // throws, the exception propagates before the update at
                // the end of this branch would ever run, leaving the NOW
                // row OPEN as a "Waiting…" card that can never resolve
                // alongside the OPEN planned row. One retry; a persistent
                // failure propagates (caller shows it) after the planned
                // row is cleaned up, so neither row is left OPEN.
                try {
                    expireRequestWithRetry(req)
                } catch (e: Exception) {
                    expireOrphanPlanned(planned.copy(id = plannedId))
                    throw e
                }
                // Enqueue here, synchronously right after the insert and
                // before any suspension point (notifyEvent below suspends):
                // the row and its acceptance worker can never be separated
                // by a UI cancellation, which used to leave fallback walks
                // worker-less forever. Application context, so the work
                // is not tied to the calling Activity. A persistent
                // enqueue failure throws (see enqueuePlannedAccept) so
                // the caller surfaces it instead of silently succeeding —
                // and the just-inserted planned row is expired first, so
                // no worker-less OPEN card blocks a re-publish.
                try {
                    enqueuePlannedAccept(context.applicationContext, plannedId)
                } catch (e: Exception) {
                    expireOrphanPlanned(planned.copy(id = plannedId))
                    throw e
                }
                val arabic = isArabic()
                notifyEvent(
                    context, "walk_request", plannedId, Notifications.DEST_BUDDY,
                    context.getString(R.string.notif_walk_scheduled_title),
                    context.getString(
                        R.string.notif_walk_scheduled_body,
                        formatDisplayDate(req.fallbackDate, arabic),
                        formatDisplayTime(req.fallbackTime, arabic)
                    )
                )
                // The NOW request is superseded by the scheduled one — it
                // expired above, before the enqueue (not a user
                // cancellation, so it stays out of the cancelled archive).
                return planned.copy(id = plannedId)
            }
            val arabic = isArabic()
            notifyEvent(
                context, "walk_request", req.id, Notifications.DEST_BUDDY,
                context.getString(R.string.notif_no_walkers_title),
                context.getString(R.string.notif_no_walkers_body, formatNum(req.rangeKm, arabic))
            )
            // Nobody in range and no fallback: expire the NOW request instead
            // of leaving it OPEN forever — nothing ever accepts a NOW request
            // after send time, so it would sit as a "Waiting…" card that can
            // never resolve, and repeated sends would stack such cards.
            // One retry; a persistent failure propagates to the caller.
            expireRequestWithRetry(req)
            return req.copy(status = RequestStatus.EXPIRED.name)
        }
        // pickAccepter retries its acceptanceCounts() scan once; if the
        // second scan throws, the exception used to propagate out of
        // acceptWalkNow with the NOW row left OPEN — nothing ever resolves
        // a NOW row, and a re-send then hits the ALREADY_OPEN guard for a
        // walk that never went out. Mirror the lookup-failure branch
        // above: persist the lookup-failure marker first (so the sweeper
        // still reports "failed" if the expire below throws on both
        // attempts), expire best-effort with lookupFailed = true, then
        // rethrow the original exception. Cancellation is never swallowed.
        val accepter = try {
            pickAccepter(walkers)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            try {
                requestDao.update(req.copy(lookupFailed = true))
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
            try {
                expireRequestWithRetry(req, lookupFailed = true)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
            throw e
        }
        val accepted = req.copy(status = RequestStatus.ACCEPTED.name, acceptedBy = accepter.id)
        try {
            updateRequestWithRetry(accepted)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Persistent DB failure: the acceptance never landed, so
            // the NOW row is still OPEN — expire it best-effort
            // (mirroring the lookup-failure branch above) so a re-send
            // does not hit the ALREADY_OPEN guard for a walk that never
            // went out. Never expire blindly: re-read the row first and
            // only expire it if it is still OPEN.
            try {
                val current = requestDao.get(req.id)
                if (current != null && current.status == RequestStatus.OPEN.name) {
                    expireRequestWithRetry(current)
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Exception) {
            }
            throw e
        }
        val accepterName = walkerDisplayName(context, accepter.name)
        notifyEvent(
            context, "walk_request", req.id,
            Notifications.chatDestination(accepter.id, false, accepterName),
            context.getString(R.string.notif_walk_now_accepted_title),
            context.getString(R.string.notif_walk_now_accepted_body, accepterName)
        )
        return accepted
    }

    /**
     * Acceptance counts over ALL requests, paging through the whole
     * table: a single page(500, 0) scan missed acceptances older than
     * the newest 500 rows, so rotation favoured walkers whose older
     * acceptances fell off the page.
     */
    private suspend fun acceptanceCounts(): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        var offset = 0
        while (true) {
            val page = requestDao.page(500, offset)
            for (id in page.mapNotNull { it.acceptedBy }) {
                counts[id] = (counts[id] ?: 0) + 1
            }
            if (page.size < 500) break
            offset += 500
        }
        return counts
    }

    private suspend fun pickAccepter(candidates: List<WalkerEntity>): WalkerEntity {
        // Rotate among nearest walkers by fewest past acceptances. One
        // retry on the scan: a transient DB throw here used to
        // fail the whole acceptance (and, in the worker, burn a retry)
        // even though the acceptance itself had not started. Cancellation
        // is never retried — it propagates immediately.
        val counts = try {
            acceptanceCounts()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            acceptanceCounts()
        }
        return candidates.sortedWith(
            compareBy<WalkerEntity> { counts[it.id] ?: 0 }.thenBy { it.distanceKm }
        ).first()
    }

    /**
     * Throws IllegalArgumentException("PAST_DATE") for a past date/time and
     * ("DUPLICATE") when an OPEN/ACCEPTED planned walk already exists at
     * the same date and time — callers map those codes to localised errors.
     * Enqueues the acceptance worker here (application context) right
     * after the row is inserted, so the row and its worker can never be
     * separated by a UI cancellation.
     */
    suspend fun createPlanned(date: String, time: String, durationMin: Int, rangeKm: Int = Constants.DEFAULT_WALK_NOW_RANGE_KM, context: Context): WalkRequestEntity {
        if (isPast(date, time)) throw IllegalArgumentException("PAST_DATE")
        val profile = repo.getProfile()
        val req = WalkRequestEntity(
            kind = RequestKind.PLANNED.name,
            date = date,
            time = time,
            area = profile.city,
            durationMin = durationMin,
            rangeKm = rangeKm,
            createdAt = System.currentTimeMillis()
        )
        // Contract query (WalkRequestDao.countOpenPlannedAt): a page scan
        // past ~500 requests could miss an existing planned walk at the
        // same date/time and allow a double booking. Check + insert are
        // atomic (one transaction) so two concurrent publishes cannot both
        // pass the check and insert a double booking.
        val id = db.withTransaction {
            if (requestDao.countOpenPlannedAt(date, time) > 0) throw IllegalArgumentException("DUPLICATE")
            requestDao.insert(req)
        }
        // Enqueue synchronously right after the insert: the row and its
        // acceptance worker can never be separated by a UI cancellation
        // (previously the Buddy screen enqueued after this returned, so
        // rotation/leaving mid-send left worker-less rows). A persistent
        // enqueue failure throws (see enqueuePlannedAccept) so the caller
        // surfaces it instead of silently succeeding — and the
        // just-inserted row is expired first, so no worker-less OPEN card
        // remains to block a re-publish with DUPLICATE.
        try {
            enqueuePlannedAccept(context.applicationContext, id)
        } catch (e: Exception) {
            expireOrphanPlanned(req.copy(id = id))
            throw e
        }
        return req.copy(id = id)
    }

    /** Planned requests are accepted ~20 s after publishing by the nearest walker.
     * The acceptance itself never fails because of a notification problem:
     * [notifyEvent] is best-effort, so a refused/muted post cannot retry or
     * undo the completed acceptance. An empty walker pool, or a time that
     * has already passed, expires the request with a clear notification
     * instead of leaving it OPEN forever. Every DB step is guarded with
     * one retry (see [expireRequestWithRetry], [updateRequestWithRetry]
     * and [pickAccepter]): a persistent failure propagates so the worker
     * retries / fails visibly, and the row is then expired by the sweeper
     * ([completeFinishedBuddyRequests]) once past-due — never left OPEN
     * with no worker and no notice. */
    suspend fun acceptPlannedRequest(requestId: Long, context: Context): WalkRequestEntity? {
        val req = requestDao.get(requestId) ?: return null
        if (req.status != RequestStatus.OPEN.name) return req
        val arabic = isArabic()
        if (isPast(req.date, req.time)) {
            expireRequestWithRetry(req)
            notifyEvent(
                context, "walk_request", req.id, Notifications.DEST_BUDDY,
                context.getString(R.string.notif_planned_expired_title),
                context.getString(
                    R.string.notif_planned_expired_body,
                    formatDisplayDate(req.date, arabic),
                    formatDisplayTime(req.time, arabic)
                )
            )
            return req.copy(status = RequestStatus.EXPIRED.name)
        }
        // Walker lookup with one retry per read: a transient DB throw used
        // to fail the whole acceptance with the row left OPEN.
        val blocked = try {
            blockDao.allBlocked().toSet()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            blockDao.allBlocked().toSet()
        }
        // Same range rule as Walk Now: only walkers within the request's
        // range can accept (previously any walker could, ignoring range).
        val walkers = try {
            walkerDao.all().filter { it.id !in blocked && it.distanceKm <= req.rangeKm }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            walkerDao.all().filter { it.id !in blocked && it.distanceKm <= req.rangeKm }
        }
        if (walkers.isEmpty()) {
            expireRequestWithRetry(req)
            notifyEvent(
                context, "walk_request", req.id, Notifications.DEST_BUDDY,
                context.getString(R.string.notif_planned_no_walker_title),
                context.getString(
                    R.string.notif_planned_no_walker_body,
                    formatDisplayDate(req.date, arabic),
                    formatDisplayTime(req.time, arabic)
                )
            )
            return req.copy(status = RequestStatus.EXPIRED.name)
        }
        val accepter = pickAccepter(walkers)
        // Re-read the row immediately before the write: the slot may have
        // passed during the walker lookup + acceptanceCounts paging, and a
        // BuddyScreen refresh sweep (completeFinishedBuddyRequests) may have
        // expired the row in that window — an unconditional update would
        // overwrite EXPIRED → ACCEPTED and post an "accepted" notification,
        // leaving a stale Accepted card (with a working Start) until
        // start+duration passes. Only write when the row is still OPEN, and
        // build the accepted copy from the re-read row (mirrors the NOW
        // guard). A block landing after the scan above is covered the same
        // way: blockWalker only cancels ACCEPTED rows, so a block that lands
        // between the scan and this write would otherwise accept a
        // now-blocked walker — re-check the block list and leave the row
        // OPEN (the sweeper expires it once past the slot) instead.
        val current = requestDao.get(requestId)
        if (current == null || current.status != RequestStatus.OPEN.name) return current
        if (blockDao.isBlocked(accepter.id)) return current
        val accepted = current.copy(status = RequestStatus.ACCEPTED.name, acceptedBy = accepter.id)
        updateRequestWithRetry(accepted)
        val accepterName = walkerDisplayName(context, accepter.name)
        notifyEvent(
            context, "walk_request", req.id,
            Notifications.chatDestination(accepter.id, false, accepterName),
            context.getString(R.string.notif_planned_accepted_title),
            context.getString(
                R.string.notif_planned_accepted_body,
                accepterName,
                formatDisplayDate(req.date, arabic),
                formatDisplayTime(req.time, arabic)
            )
        )
        return accepted
    }

    /** Outcome of [cancelRequestDetailed]: "not found", "already
     * terminal" and "already completed" are distinct — the UI must not
     * tell the user a request that was already cancelled/expired "no
     * longer exists", and must not tell them a finished walk was
     * "already cancelled or expired" (it was neither). */
    enum class CancelRequestResult { CANCELLED, NOT_FOUND, ALREADY_TERMINAL, ALREADY_COMPLETED }

    /** Cancel an OPEN/ACCEPTED request. Returns NOT_FOUND when the id does
     * not exist, ALREADY_COMPLETED when the walk already finished, and
     * ALREADY_TERMINAL when the request is already EXPIRED/CANCELLED.
     * Cancelling always notifies: an OPEN request used to be cancelled
     * silently, so the user got no record of it at all. Cancelling a
     * PLANNED request also cancels its acceptance worker, so it cannot
     * still fire after 20 s. */
    suspend fun cancelRequestDetailed(requestId: Long, context: Context): CancelRequestResult {
        val req = requestDao.get(requestId) ?: return CancelRequestResult.NOT_FOUND
        if (req.status == RequestStatus.COMPLETED.name) return CancelRequestResult.ALREADY_COMPLETED
        if (req.status != RequestStatus.OPEN.name && req.status != RequestStatus.ACCEPTED.name) return CancelRequestResult.ALREADY_TERMINAL
        // One retry, like the accept/expire paths: a transient DB throw
        // used to report "failed" although a retry would likely succeed.
        updateRequestWithRetry(req.copy(status = RequestStatus.CANCELLED.name))
        if (req.kind == RequestKind.PLANNED.name) {
            // Best-effort (never throws except on cancellation): a
            // cancelled OPEN planned walk's worker would otherwise still
            // fire after 20 s — a harmless early-return, but wasted work
            // and a race window with this cancel.
            PlannedAcceptWorker.cancel(context.applicationContext, req.id)
        }
        val arabic = isArabic()
        notifyEvent(
            context, "walk_request", req.id, Notifications.DEST_BUDDY,
            context.getString(R.string.notif_walk_cancelled_title),
            context.getString(
                R.string.notif_walk_cancelled_body,
                formatDisplayDate(req.date, arabic),
                formatDisplayTime(req.time, arabic)
            )
        )
        return CancelRequestResult.CANCELLED
    }

    /** Boolean form of [cancelRequestDetailed]: true only when the request
     * was actually cancelled. Kept for existing callers. */
    suspend fun cancelRequest(requestId: Long, context: Context): Boolean =
        cancelRequestDetailed(requestId, context) == CancelRequestResult.CANCELLED

    suspend fun requestsPage(limit: Int, offset: Int): List<WalkRequestEntity> = requestDao.page(limit, offset)
    suspend fun openRequests(): List<WalkRequestEntity> = requestDao.openRequests()

    /** Live list of all walk requests — the Buddy screen collects this. */
    fun requestsFlow(): Flow<List<WalkRequestEntity>> = requestDao.observeAll()

    /**
     * Mark an ACCEPTED request COMPLETED after its Buddy walk finished.
     * This is the Features-side hook for the finish flow: LiveWalkScreen's
     * finish summary (owned by another agent) should call this with the
     * finished walk's request id — Repository.finishLiveWalk() returns the
     * saved walk but the session (and its requestId) is cleared inside it,
     * so the finish screen must capture the request id BEFORE finishing.
     * As a safety net the Buddy screen also runs
     * [completeFinishedBuddyRequests] on every refresh, which completes any
     * accepted request that already has a finished Buddy walk.
     */
    suspend fun completeBuddyRequest(requestId: Long): Boolean {
        val req = requestDao.get(requestId) ?: return false
        if (req.status != RequestStatus.ACCEPTED.name) return false
        requestDao.update(req.copy(status = RequestStatus.COMPLETED.name))
        return true
    }

    /** The finished Buddy walk that belongs to [req], if any. Primary
     * binding is [WalkEntity.requestId] == [req].id (v7:
     * finishLiveWalk stores the live session's requestId on the saved
     * walk), so one walk can only ever complete its own request. Only
     * walks finished before v7 — requestId null — fall back to the
     * tightened closest-startedAt rule: same date as the request,
     * started at/after the request's creation, and within the walk
     * window (scheduled start ± duration + 60 min). The old unbounded
     * rule bound every completed card for the same buddy to the
     * closest walk regardless of distance or creation time, so one
     * walk completed several requests and the others could never
     * record a rating for their own walk. Used for the done/rateable
     * card state. Pages through ALL walks, not just the newest 500:
     * with >500 walks an old ACCEPTED request's finished walk was
     * missed and the row was then expired instead of completed
     * (rating lost).
     *
     * H-2 claim: a legacy walk returned here is CLAIMED for [req] by
     * stamping its requestId (persisted via WalkDao.update — the
     * claim survives a process restart, which a transient in-memory
     * set would not). From then on the walk matches only this
     * request, through the requestId path, and no second request
     * whose legacy window overlaps the same walk can bind to it —
     * without the stamp both would complete off the one walk and
     * both become rateable on the same walk id, and rateWalker's
     * (walkId, walkerId) dedup would let the second card show as
     * rated without the user ever rating it. The scan + stamp run
     * under [legacyClaimMutex], so two concurrent callers cannot
     * both claim the same walk. If the stamp itself fails, nothing
     * is bound this run and the request retries on the next sweep. */
    suspend fun finishedWalkForRequest(req: WalkRequestEntity): WalkEntity? {
        val buddyId = req.acceptedBy ?: return null
        // H-2: the whole scan + claim runs under legacyClaimMutex
        // (see the field) so two concurrent callers cannot both
        // pick — and stamp — the same unclaimed legacy walk.
        return legacyClaimMutex.withLock {
            // Scheduled start of the request, in epoch ms; null when the
            // date/time does not parse — then only the requestId binding
            // can match, because the legacy fallback has no window to
            // check against.
            val targetMs = try {
                val parts = req.time.split(":")
                val hour = parts.getOrNull(0)?.toIntOrNull() ?: 0
                val minute = parts.getOrNull(1)?.toIntOrNull() ?: 0
                Dates.parse(req.date).atTime(hour, minute).atZone(Dates.CAIRO).toInstant().toEpochMilli()
            } catch (_: Exception) {
                null
            }
            // Max distance from the scheduled start a legacy walk may be:
            // the request's own duration plus a 60-minute grace — a walk
            // may start late, or just before the scheduled time.
            val maxDistanceMs = (req.durationMin.coerceAtLeast(0) + 60) * 60_000L
            var byRequestId: WalkEntity? = null
            var byRequestIdDistance = Long.MAX_VALUE
            var bestLegacy: WalkEntity? = null
            var bestLegacyDistance = Long.MAX_VALUE
            var offset = 0
            while (true) {
                val page = walkDao.page(500, offset)
                for (walk in page) {
                    if (walk.kind != WalkKind.BUDDY.name || walk.buddyId != buddyId ||
                        walk.status != WalkStatus.FINISHED.name
                    ) continue
                    val distance = if (targetMs != null) kotlin.math.abs(walk.startedAt - targetMs) else 0L
                    if (walk.requestId == req.id) {
                        // Primary binding: the walk was finished for this
                        // exact request. One walk carries one requestId, so
                        // it can never be reused by another request. The
                        // closest one wins if a duplicate requestId row
                        // ever appears (e.g. restored from backup).
                        if (byRequestId == null || distance < byRequestIdDistance ||
                            (distance == byRequestIdDistance && walk.startedAt > byRequestId!!.startedAt)
                        ) {
                            byRequestId = walk
                            byRequestIdDistance = distance
                        }
                        continue
                    }
                    // Legacy fallback only: a walk already bound to
                    // another request must never be claimed here, and a
                    // walk with no requestId is only a candidate when it
                    // is on the request's date, started at/after the
                    // request was created, and inside the window above.
                    if (walk.requestId != null || targetMs == null) continue
                    if (walk.date != req.date || walk.startedAt < req.createdAt) continue
                    if (distance > maxDistanceMs) continue
                    if (bestLegacy == null || distance < bestLegacyDistance ||
                        (distance == bestLegacyDistance && walk.startedAt > bestLegacy!!.startedAt)
                    ) {
                        bestLegacy = walk
                        bestLegacyDistance = distance
                    }
                }
                if (page.size < 500) break
                offset += 500
            }
            // H-2 claim (see KDoc): stamp the legacy walk's
            // requestId so no second request can bind to it. V7+
            // walks need no claim — byRequestId already binds by
            // requestId alone.
            if (byRequestId != null) return@withLock byRequestId
            val legacy = bestLegacy ?: return@withLock null
            try {
                walkDao.update(legacy.copy(requestId = req.id))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Bind nothing this run: the request stays ACCEPTED
                // and retries on the next sweep, instead of
                // completing off a walk a second request could
                // still claim.
                Log.w("MashyFeatures", "Failed to claim legacy walk ${legacy.id} for request ${req.id}", e)
                return@withLock null
            }
            legacy.copy(requestId = req.id)
        }
    }

    /** Complete every accepted request that already has a finished Buddy
     * walk — EVERY finished request, not just the newest per buddy: the
     * old maxByOrNull-per-buddy pick left an older finished walk for
     * the same buddy uncompleted, and the stale filter then expired it
     * (rating lost). Each candidate has its own finished walk: see
     * [finishedWalkForRequest], which binds a walk to its own request
     * by requestId (v7), so in the normal case each request completes
     * against its own walk. A pre-v7, null-requestId walk is claimed
     * for the first request that binds to it (see
     * [finishedWalkForRequest]), so two requests whose tight legacy
     * windows overlap the same walk can no longer both complete off
     * it. Returns how many were completed.
     *
     * Also the stale-expiry safety net: a worker that failed permanently
     * (Result.failure after 3 attempts) leaves its row OPEN forever —
     * nothing else ever expires it. Expired here, with a notification
     * like the acceptPlannedRequest expiry path:
     * - OPEN PLANNED rows whose date/time is past;
     * - OPEN NOW rows whose date/time is past AND which are older
     *   than [openNowMinAgeMs] (an acceptWalkNow failure could
     *   previously leave one with nothing that ever resolves it;
     *   the age floor keeps a Refresh during a send from expiring
     *   the still-in-flight row — its date/time is its creation
     *   time, so isPast is true within its creation minute);
     * - ACCEPTED PLANNED rows whose walk window (start + durationMin)
     *   has fully passed and which were not completed above — the walk
     *   never started, so the request is stale, not completable.
     * - ACCEPTED NOW rows whose window (start + durationMin + a
     *   30-minute grace, see [isAcceptanceStale]) has fully passed —
     *   an abandoned Accepted card used to block Walk Now forever
     *   until a manual cancel; it now expires on its own horizon.
     * Rows whose finished-walk scan failed, or whose completion
     * update failed, are NOT expired this run: the scan/update may
     * have failed exactly because the walk finished, and expiring
     * them would send a wrong "Walk expired" notification for a
     * finished walk (rating lost). They are retried on the next
     * refresh, like the stale-expiry failures below.
     * Never expires the request of a walk that is live right now: its
     * time may pass mid-walk, and expiring it would leave the finish flow
     * with nothing to complete. If the live-session read itself fails,
     * ACCEPTED expiry is skipped this run (OPEN rows have no live walk
     * and are still expired).
     *
     * [context] is optional so existing callers keep compiling; without
     * it the expiry still happens, just without the notification.
     * Pages through ALL requests, not just the newest 500. */
    suspend fun completeFinishedBuddyRequests(context: Context? = null): Int {
        var done = 0
        // page() is ORDER BY createdAt DESC, so updating a row's status
        // never reorders the pages while they are being read.
        val all = mutableListOf<WalkRequestEntity>()
        var offset = 0
        while (true) {
            val page = requestDao.page(500, offset)
            all += page
            if (page.size < 500) break
            offset += 500
        }
        // A cancellation is never swallowed: it is recorded and rethrown
        // only after BOTH loops below, so one cancelled completion cannot
        // abort the entire sweep including the stale expiry. Declared
        // before the candidate scan so the scan and the live-session read
        // below can record into it too, instead of rethrowing at once.
        var pendingCancellation: CancellationException? = null
        // Ids whose finished-walk scan failed this run (H-4): the scan
        // may have failed exactly because the walk finished, so these
        // rows must NOT be stale-expired below — expiring one would
        // send a wrong "Walk expired" notification for a finished
        // walk. They are retried on the next refresh.
        val scanFailed = mutableSetOf<Long>()
        // Ids whose completion update failed this run (H-4): same
        // reason — the row may still hold a finished walk, so the
        // stale filter must skip it, like justCompleted.
        val completionFailed = mutableSetOf<Long>()
        // One bad walk scan must not abort the sweep: a candidate whose
        // finished-walk lookup throws is treated as "no finished walk".
        // A cancellation is recorded (not rethrown here) so the scan
        // still finishes and the loops below still run.
        val candidates = all.filter { req ->
            if (req.status != RequestStatus.ACCEPTED.name || req.acceptedBy == null) return@filter false
            try {
                finishedWalkForRequest(req) != null
            } catch (e: CancellationException) {
                if (pendingCancellation == null) pendingCancellation = e
                scanFailed += req.id
                false
            } catch (e: Exception) {
                scanFailed += req.id
                Log.w("MashyFeatures", "Failed to scan finished walk for request ${req.id}", e)
                false
            }
        }
        // Ids completed by this run: the stale filter below must be
        // computed from fresh statuses, not the `all` snapshot taken
        // before these rows became COMPLETED — otherwise a finished
        // walk whose scheduled time has passed is expired in the same
        // run, with a wrong "Walk expired" notification, and the user
        // never sees the COMPLETED/rateable card.
        val justCompleted = mutableSetOf<Long>()
        // Every candidate with a finished walk completes — grouping by
        // buddy and keeping only the newest used to leave an older
        // finished walk uncompleted, and the stale filter then expired
        // it with a wrong "Walk expired" notification (rating lost).
        // The update goes through updateRequestWithRetry, like the
        // stale path's expireRequestWithRetry: a transient DB throw
        // used to leave the row ACCEPTED and out of justCompleted, so
        // the same run's stale filter could expire a finished walk's
        // request.
        for (req in candidates) {
            try {
                updateRequestWithRetry(req.copy(status = RequestStatus.COMPLETED.name))
                justCompleted += req.id
                done++
            } catch (e: CancellationException) {
                if (pendingCancellation == null) pendingCancellation = e
                completionFailed += req.id
            } catch (e: Exception) {
                // One failing update must not abort the rest, or the
                // stale-expiry below — but the row is recorded as
                // completion-failed, so the stale filter skips it
                // instead of expiring a finished walk (H-4). Not
                // silent: the failure is logged, like the stale
                // expiry failure below (L-11).
                completionFailed += req.id
                Log.w("MashyFeatures", "Failed to complete finished walk request ${req.id}", e)
            }
        }
        var liveReadFailed = false
        val liveRequestId = try {
            liveWalkDao.get()?.requestId
        } catch (e: CancellationException) {
            // Recorded, not rethrown at once: the stale loop below must
            // still run for OPEN rows, and ACCEPTED expiry is skipped
            // this run because liveReadFailed is set.
            if (pendingCancellation == null) pendingCancellation = e
            liveReadFailed = true
            null
        } catch (_: Exception) {
            liveReadFailed = true
            null
        }
        val stale = all.filter { req ->
            if (req.id in justCompleted) return@filter false
            // H-4: a row whose scan or completion failed this run is
            // skipped — its finished walk may exist, and expiring it
            // would send a wrong "Walk expired" notification.
            if (req.id in scanFailed || req.id in completionFailed) return@filter false
            when {
                req.status == RequestStatus.OPEN.name &&
                    req.kind == RequestKind.PLANNED.name -> isPast(req.date, req.time)
                // A2-7: OPEN NOW rows get the age floor above — isPast
                // alone is true within the row's creation minute.
                req.status == RequestStatus.OPEN.name &&
                    req.kind == RequestKind.NOW.name ->
                    isPast(req.date, req.time) &&
                        System.currentTimeMillis() - req.createdAt >= openNowMinAgeMs
                // Completed above already covers the ACCEPTED rows with a
                // finished walk; the rest are stale only once their walk
                // window has fully passed (see isAcceptanceStale) —
                // unless the walk is live right now, or the live check
                // itself failed. ACCEPTED NOW rows expire on their own
                // start + duration + grace horizon (M-5).
                req.status == RequestStatus.ACCEPTED.name && !liveReadFailed &&
                    req.id != liveRequestId -> isAcceptanceStale(req)
                else -> false
            }
        }
        // L-16: isArabic() rethrows CancellationException (correct —
        // cancellation must propagate), but doing so here used to abort
        // the stale loop for this run before any stale row was expired.
        // Record it like the other cancellations in this sweep and
        // continue with the safe default (non-Arabic formatting), so
        // the expiry safety net still runs; it is rethrown at the end.
        val arabic = if (context != null) {
            try {
                isArabic()
            } catch (e: CancellationException) {
                if (pendingCancellation == null) pendingCancellation = e
                false
            }
        } else false
        // Best-effort per row, but a cancellation is never swallowed: it
        // is recorded (shared with the completion loop above) and
        // rethrown after the remaining rows are attempted.
        for (req in stale) {
            try {
                // B-1 (round 15): pass the row's own marker through —
                // a row whose lookup failed but whose expire failed
                // keeps lookupFailed = true (expireRequestWithRetry
                // also preserves it on its own; this makes the intent
                // explicit at the call site).
                expireRequestWithRetry(req, lookupFailed = req.lookupFailed)
                if (context != null) {
                    // L-6 (round 16): a row whose preserved
                    // lookupFailed marker means it expired because the
                    // walker lookup failed — not because its time
                    // passed. The in-app stale-clear banner already
                    // reports "failed" for that row, so the
                    // notification must not say the time passed.
                    notifyEvent(
                        context, "walk_request", req.id, Notifications.DEST_BUDDY,
                        context.getString(R.string.notif_walk_expired_title),
                        context.getString(
                            if (req.lookupFailed) R.string.notif_walk_expired_lookup_failed_body
                            else R.string.notif_walk_expired_body,
                            formatDisplayDate(req.date, arabic),
                            formatDisplayTime(req.time, arabic)
                        )
                    )
                }
            } catch (e: CancellationException) {
                if (pendingCancellation == null) pendingCancellation = e
            } catch (e: Exception) {
                // Not silent: the row stays OPEN (retried on the next
                // refresh, so it self-heals), but the failure is logged
                // instead of vanishing — an empty catch hid it entirely.
                Log.w("MashyFeatures", "Failed to expire stale walk request ${req.id}", e)
            }
        }
        pendingCancellation?.let { throw it }
        return done
    }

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

    /**
     * Store the user's own message. Returns the inserted row id, or -1 when
     * the message was blank, was NOT stored, or the 1:1 recipient is
     * blocked (B-2, round 15) — callers must only report a send failure
     * on -1, never on a reply problem. The simulated reply is a separate
     * step ([simulatedReply]) so it can be delayed without holding the
     * user's own message back.
     */
    suspend fun sendMessage(chatId: String, isGroup: Boolean, text: String): Long {
        if (text.isBlank()) return -1
        return try {
            // B-2 (round 15): never store a message to a blocked 1:1
            // walker — the reply side already suppresses blocked
            // walkers (see simulatedReply), and BuddyScreen hides them
            // entirely, so allowing the send would let the user keep
            // messaging someone they just blocked. Group chats are
            // unaffected: blocking one member does not block the group.
            // -1 is the honest "not stored" signal callers already
            // handle; the ChatScreen Send button is disabled too, so
            // this is the second guard, not the only one.
            if (!isGroup && blockDao.isBlocked(chatId)) return -1
            msgDao.insert(MessageEntity(chatId = chatId, isGroup = isGroup, sender = "me", text = text.trim(), time = System.currentTimeMillis()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            -1
        }
    }

    /**
     * Simulated reply from the other side (demo walkers, as in the web
     * app). Deliberately delayed 1.2–3.5 s and picked at random — never
     * instant, never cycling in a predictable order. The sender is always
     * the actual walker/group-member name from the database; when there is
     * no walker to answer (or the walker is blocked) there is no reply at
     * all — never a fake "Friend". A reply failure never fails the user's
     * own send: this is best-effort by design.
     */
    suspend fun simulatedReply(chatId: String, isGroup: Boolean, context: Context?) {
        delay((1200L..3500L).random())
        try {
            val arabic = isArabic()
            val buddyList = if (arabic) buddyRepliesAr else buddyReplies
            val groupList = if (arabic) groupRepliesAr else groupReplies
            val (sender, text) = if (isGroup) {
                // Blocked members never reply: groupMembers() already
                // filters them, and the filter here is a second guard so
                // a blocked member cannot slip in through any other
                // roster path. The user ("me") is never a reply sender
                // either — a simulated reply must come from another
                // walker, never from the user to themself.
                val blocked = blockDao.allBlocked().toSet()
                val members = groupMembers(chatId).filter { it.id != "me" && it.id !in blocked }
                if (members.isEmpty()) return
                // R51/D6: a blank roster name (restored blank walker) must
                // never be stored as the sender — ChatScreen renders the
                // sender as a bold label, so blank would leave a blank
                // line above the message. Same fallback as the 1:1 branch.
                (members.random().name.takeIf { it.isNotBlank() }
                    ?: context?.getString(R.string.chat_walker_fallback)
                    ?: if (arabic) "رفيق المشي" else "Walking buddy") to groupList.random()
            } else {
                if (blockDao.isBlocked(chatId)) return
                val walker = walkerDao.get(chatId)
                // No Context reaches this branch when context is null:
                // fall back to the profile language — the same locale
                // MainActivity applies — with the exact
                // chat_walker_fallback values ("Walking buddy" /
                // "رفيق المشي"), never a hardcoded English string in
                // Arabic UI. Same pattern as groupMembers() below.
                // R51/D6: blank (not just missing) walker name → fallback.
                val name = walker?.name?.takeIf { it.isNotBlank() }
                    ?: context?.getString(R.string.chat_walker_fallback)
                    ?: if (arabic) "رفيق المشي" else "Walking buddy"
                name to buddyList.random()
            }
            msgDao.insert(MessageEntity(chatId = chatId, isGroup = isGroup, sender = sender, text = text, time = System.currentTimeMillis()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Simulated replies are best-effort; never surface as a failure.
        }
    }

    /**
     * Application-scoped send: the message insert runs in [replyScope],
     * so leaving the chat mid-send cannot cancel it (the screen scope
     * would). The result is delivered on the main thread via [onResult].
     */
    fun sendMessageAsync(
        chatId: String,
        isGroup: Boolean,
        text: String,
        onResult: (Long) -> Unit = {}
    ) {
        replyScope.launch {
            val id = sendMessage(chatId, isGroup, text)
            withContext(Dispatchers.Main) {
                try {
                    onResult(id)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }

    /**
     * Application-scoped scope for the simulated reply: it survives
     * leaving the chat screen, so a reply due 1.2–3.5 s after sending is
     * still stored even if the user navigated away in the meantime.
     * [onReplyStored] runs on completion (e.g. the screen reloads if it
     * is still open); if the screen is gone its scope is cancelled and
     * the callback simply never runs — the stored reply is what matters.
     */
    private val replyScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun simulateReplyAsync(
        chatId: String,
        isGroup: Boolean,
        context: Context?,
        onReplyStored: () -> Unit = {}
    ) {
        replyScope.launch {
            simulatedReply(chatId, isGroup, context)
            try {
                onReplyStored()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    /**
     * Members of a group chat, from the group's seeded roster:
     * GroupEntity.memberIds holds the per-group, comma-separated
     * walker ids (DB v6 contract: each group was seeded with its own
     * DISTINCT subset of the seeded walkers), returned in stored
     * order. Unknown ids are skipped, so a stale id never invents a
     * member. Blocked members are filtered out at read time — the
     * stored roster is never destroyed, so unblocking restores them —
     * otherwise a blocked member kept appearing (and replying) in the
     * group. An unseeded/empty roster is honestly empty — the UI
     * shows its "No members yet" state — but groups that were seeded
     * with a roster now reply (see [simulatedReply]) and list their
     * members again. Never the same four walkers for every group.
     * A group the user joined also lists the user as "You": joinGroup
     * only bumps memberCount and the user is never in the stored
     * roster, so without this the members list never showed the user
     * as a member of a group they joined. The "me" id is the app's
     * existing convention for the user (posts, messages, leaderboard),
     * not a walker id; a blank profile name falls back to the
     * localised "You" label ([R.string.common_you], "You" / "أنت")
     * rather than an empty row, so "me" is always appended when
     * joined and the list is never one short of the stored count
     * (which includes +1 for the joined user). Consumers that pick
     * a reply sender must skip "me" (see [simulatedReply]).
     */
    suspend fun groupMembers(groupId: String, context: Context? = null): List<WalkerEntity> {
        val group = groupDao.get(groupId) ?: return emptyList()
        val ids = group.memberIds.split(",").map { it.trim() }.filter { it.isNotEmpty() }
        val blocked = blockDao.allBlocked().toSet()
        val members = ids.mapNotNull { walkerDao.get(it) }.filter { it.id !in blocked }
        if (!group.joined) return members
        val profile = repo.getProfile()
        // Blank profile name must not drop "me": fall back to the
        // localised "You" label (R.string.common_you, as CommunityScreen
        // renders it via stringResource). No Context reaches this data
        // layer from the current callers, so without one use the profile
        // language — the same locale MainActivity applies — with the
        // exact common_you values ("You" / "أنت"), never a new name.
        val myName = profile.name.takeIf { it.isNotBlank() }
            ?: context?.getString(R.string.common_you)
            ?: if (profile.language == "ar") "أنت" else "You"
        return members + WalkerEntity(id = "me", name = myName)
    }

    /**
     * Headcount matching exactly what [groupMembers] lists (L-27):
     * blocked roster members are excluded and "You" is included when
     * joined, so this count can never exceed the listed members.
     * The stored GroupEntity.memberCount is NOT this number — it is
     * the unfiltered roster headcount (roster size, +1 when joined)
     * and is what Community displays; it is left unchanged here
     * because the Entities contract says it is not derived from the
     * roster and the Repository seed repair rewrites any stored
     * count that is not rosterSize / rosterSize+1, so decrementing
     * it on block would be undone on the next launch. Any UI that
     * shows a count next to the [groupMembers] list must use this
     * function, not the stored memberCount.
     */
    suspend fun groupMemberCount(groupId: String): Int = groupMembers(groupId).size

    suspend fun latestMessages(chatId: String, isGroup: Boolean, limit: Int = 200): List<MessageEntity> =
        msgDao.latest(chatId, isGroup, limit).reversed()

    suspend fun earlierMessages(chatId: String, isGroup: Boolean, beforeId: Long, limit: Int = 200): List<MessageEntity> =
        msgDao.earlier(chatId, isGroup, beforeId, limit).reversed()

    // --------------------------------------------------------------------- posts
    suspend fun postsPage(limit: Int, offset: Int): List<PostEntity> = postDao.page(limit, offset)

    /**
     * Dedupe (M-16): an identical post by the same author within
     * [postDedupeWindowMs] returns the existing post's id instead of
     * inserting a second row. The UI guard only covers same-frame
     * double-taps, so a retried / re-sent create used to insert a
     * duplicate with a fresh generated id. The pre-insert check scans
     * the newest posts (time DESC, so the first identical match is
     * the newest one — if it is outside the window, no older one can
     * be inside it). Steps are part of the match so a post attached
     * to a walk is not collapsed into an identical plain-text post.
     * The whole check+insert runs under [postMutex] so two in-flight
     * creates cannot both pass the check and both insert.
     */
    suspend fun createPost(text: String, walkId: Long? = null): Long {
        val trimmed = text.trim()
        return postMutex.withLock {
            val now = System.currentTimeMillis()
            // The walk is read once, up front: its steps feed both the
            // dedupe match below and the inserted row.
            val walk = if (walkId == null) null else walkDao.get(walkId)
            val steps = walk?.steps
            val duplicate = postDao.page(50, 0).firstOrNull {
                it.authorId == "me" && it.text == trimmed && it.steps == steps &&
                    now - it.time in 0..postDedupeWindowMs
            }
            if (duplicate != null) return@withLock duplicate.id
            val profile = repo.getProfile()
            var km: Double? = null
            var kcal: Double? = null
            if (walk != null) {
                km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
                kcal = Constants.kcalForSteps(walk.steps, profile.weightKg)
            }
            postDao.insert(
                PostEntity(author = profile.name, authorId = "me", text = trimmed, steps = steps, distanceKm = km, kcal = kcal, time = now, isMine = true)
            )
        }
    }

    suspend fun deletePost(postId: Long) {
        val post = postDao.get(postId) ?: return
        // PostCommentEntity has no FK/CASCADE, so the post's comments
        // must be deleted explicitly or they are orphaned in the DB.
        // deleteByPost is added to PostCommentDao by the contract agent.
        // Atomic: if the post delete throws after the comments are gone,
        // the comments would be lost while the post remains — run both in
        // one transaction so either both happen or neither does.
        db.withTransaction {
            commentDao.deleteByPost(postId)
            postDao.delete(post)
        }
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
        // No fake auto-reply: previously the post author instantly replied
        // "Thanks! Great to hear from you." to every comment, which was an
        // invented person answering. Comments now stand on their own.
        return id
    }

    // Deletes by id directly — the old latest(postId, 500) scan silently
    // no-op'd for comments older than the latest 500. Returns false when
    // the comment does not exist (or belongs to another post). The get
    // AND the delete both run inside the transaction, so two concurrent
    // deletes cannot both pass the get check and both return true.
    suspend fun deleteComment(commentId: Long, postId: Long): Boolean {
        return db.withTransaction {
            val comment = commentDao.get(commentId) ?: return@withTransaction false
            if (comment.postId != postId) return@withTransaction false
            commentDao.delete(comment)
            true
        }
    }

    // --------------------------------------------------------------------- challenges
    fun challengesFlow(): Flow<List<ChallengeEntity>> = challengeDao.observeAll()

    /**
     * Dedupe (M-10): a challenge whose dedupe key (title + type +
     * targetSteps / targetGoalDays + startDate) already exists is not
     * inserted again — the existing challenge's id is returned. The
     * upsert used to take a generated id, so every call was a new row
     * and the UI guard only covered same-frame double-taps. There is
     * no DAO lookup by key (and no unique index), so the lookup scans
     * the observed challenges — the same observeAll().first() read
     * Repository already uses for challenges — and the whole
     * check+upsert runs under [challengeMutex] so two in-flight
     * creates cannot both pass the check and both insert.
     */
    suspend fun createChallenge(title: String, type: ChallengeType, targetSteps: Int, targetGoalDays: Int, startDate: String, endDate: String): Long {
        return challengeMutex.withLock {
            val trimmedTitle = title.trim()
            val existing = challengeDao.observeAll().first().firstOrNull {
                it.title.trim() == trimmedTitle && it.type == type.name &&
                    it.targetSteps == targetSteps && it.targetGoalDays == targetGoalDays &&
                    it.startDate == startDate
            }
            if (existing != null) return@withLock existing.id
            challengeDao.upsert(
                ChallengeEntity(title = title, type = type.name, targetSteps = targetSteps, targetGoalDays = targetGoalDays, startDate = startDate, endDate = endDate)
            )
        }
    }

    suspend fun deleteChallenge(id: Long) {
        challengeDao.get(id)?.let { challengeDao.delete(it) }
    }

    /** Recompute a challenge's progress from dated daily steps. */
    suspend fun refreshChallengeProgress(challengeId: Long) {
        val ch = challengeDao.get(challengeId) ?: return
        // Round 25 LOW-4 residual: a DB restored from a pre-round-22
        // backup can hold a daily_steps row whose date is not a real
        // calendar date (e.g. "2026-02-30") that still sorts inside
        // the challenge window in the SQL BETWEEN, inflating
        // progressSteps and goalDaysDone. daysInRange returns raw
        // rows, so filter Kotlin-side with the strict validator
        // before summing — same precondition as round 22 LOW-4.
        val days = repo.daysInRange(ch.startDate, ch.endDate)
            .filter { parseStrictIsoDate(it.date) != null }
        // Round 31 residual (item 3): clamp legacy negative-steps rows
        // to >= 0 — same read-time clamping as rangeSteps and the
        // report point() — so a negative row cannot subtract from the
        // stored progressSteps. goalDays below is untouched: a negative
        // steps value can never reach a realistic (positive) goal.
        // A legacy row can also carry goal <= 0 (pre-round-24
        // hand-edited backup; no backfill) — 0 >= 0 must not count
        // as goal-met, so require a positive goal.
        val steps = days.sumOf { it.steps.coerceAtLeast(0) }
        val goalDays = days.count { it.goal > 0 && it.steps >= it.goal }
        challengeDao.update(ch.copy(progressSteps = steps, goalDaysDone = goalDays))
    }

    // --------------------------------------------------------------------- walkers
    fun walkersFlow(): Flow<List<WalkerEntity>> = walkerDao.observeAll()
    suspend fun getWalker(id: String): WalkerEntity? = walkerDao.get(id)
    suspend fun allWalkers(): List<WalkerEntity> = walkerDao.all()

    suspend fun blockWalker(walkerId: String, context: Context? = null) {
        blockDao.block(BlockEntity(walkerId))
        // Blocking cancels any walk that walker ACCEPTED. OPEN requests are
        // broadcasts with no accepter (acceptedBy is only ever set on
        // ACCEPTED), so there is no OPEN request tied to this walker to
        // cancel — the confirm sheet promises exactly this, nothing more.
        // Per-request try/catch: one failing update/notification must not
        // leave later accepted walks for this walker still ACCEPTED. A
        // cancellation is recorded and rethrown only after the loop, so
        // every row is still attempted. Pages through ALL requests, not
        // just the newest 1000: with >1000 requests, blocking used to
        // leave older accepted walks ACCEPTED. (page() is ORDER BY
        // createdAt DESC, so updating a row's status never reorders the
        // pages while they are being read.)
        var pendingCancellation: CancellationException? = null
        var offset = 0
        while (true) {
            val page = requestDao.page(1000, offset)
            for (req in page) {
                if (req.acceptedBy == walkerId && req.status == RequestStatus.ACCEPTED.name) {
                    try {
                        requestDao.update(req.copy(status = RequestStatus.CANCELLED.name, acceptedBy = null))
                        // The user would otherwise only see the in-screen banner:
                        // post a notification for each cancelled accepted walk so
                        // the cancellation is recorded and visible like any other
                        // cancellation. Best-effort — notifyEvent never throws
                        // (except on scope cancellation, which must propagate).
                        if (context != null) {
                            val arabic = isArabic()
                            notifyEvent(
                                context, "walk_request", req.id, Notifications.DEST_BUDDY,
                                context.getString(R.string.notif_walk_cancelled_title),
                                context.getString(
                                    R.string.notif_walk_cancelled_body,
                                    formatDisplayDate(req.date, arabic),
                                    formatDisplayTime(req.time, arabic)
                                )
                            )
                        }
                    } catch (e: CancellationException) {
                        if (pendingCancellation == null) pendingCancellation = e
                    } catch (e: Exception) {
                        Log.w("MashyFeatures", "Failed to cancel accepted walk request ${req.id} for blocked walker $walkerId", e)
                    }
                }
            }
            if (page.size < 1000) break
            offset += 1000
        }
        pendingCancellation?.let { throw it }
    }

    suspend fun unblockWalker(walkerId: String) = blockDao.unblock(walkerId)
    suspend fun isBlocked(walkerId: String): Boolean = blockDao.isBlocked(walkerId)

    /** All blocked walker ids in one read (A4-26): callers must not
     * run one isBlocked query per walker. */
    suspend fun allBlockedIds(): List<String> = blockDao.allBlocked()

    /** Ratings are only allowed after a finished Buddy walk with that walker.
     * Verified against the finish flow: LiveWalkScreen finishes via
     * Repository.finishLiveWalk(), which saves a FINISHED Buddy walk with
     * the walker as buddyId — exactly what this checks. Both call sites
     * rate through this function: the LiveWalk finish summary and the
     * Buddy screen's completed-request card. One rating per walk: a second rating for the same walk is
     * rejected so the average cannot be inflated by re-rating. */
    suspend fun rateWalker(walkerId: String, walkId: Long, stars: Int): Boolean {
        if (stars !in 1..5) return false
        val walk = walkDao.get(walkId) ?: return false
        if (walk.kind != WalkKind.BUDDY.name || walk.buddyId != walkerId) return false
        if (walk.status != WalkStatus.FINISHED.name) return false
        // Check + insert under the mutex: two in-flight ratings used to
        // both pass hasRatedWalk and both insert, inflating the average.
        return rateMutex.withLock {
            if (hasRatedWalk(walkId, walkerId)) return@withLock false
            // The walker must exist before the rating is stored: a rating
            // for a walker deleted mid-rating would otherwise be inserted
            // and reported as success, with no walker row to attach the
            // updated average to.
            val walker = walkerDao.get(walkerId) ?: return@withLock false
            ratingDao.insert(WalkerRatingEntity(walkerId = walkerId, walkId = walkId, stars = stars, time = System.currentTimeMillis()))
            val ratings = ratingDao.forWalker(walkerId)
            val avg = ratings.map { it.stars }.average()
            walkerDao.upsert(walker.copy(rating = avg, ratingCount = ratings.size))
            true
        }
    }

    /** True when this walk already has a rating from the user. */
    suspend fun hasRatedWalk(walkId: Long, walkerId: String): Boolean =
        ratingDao.forWalker(walkerId).any { it.walkId == walkId }

    // --------------------------------------------------------------------- trusted contacts
    fun contactsFlow(): Flow<List<TrustedContactEntity>> = contactDao.observeAll()
    suspend fun allContacts(): List<TrustedContactEntity> = contactDao.all()

    /** Normalise a phone number for dedup + dialling. Arabic-Indic
     * digits are converted; a dialable number needs 7–15 digits.
     * Egyptian numbers are canonicalised to the international +20
     * form, so the national (0100…), international (+20100…),
     * bare country-code (20100…), trunked country-code (20100…,
     * 13 digits: 20 + the 11-digit national form) and
     * international-prefix (0020100…, 14 digits: 00 + 20 + the
     * 10-digit form, or 15 digits with the trunk 0 kept) spellings
     * of the same number normalise identically and dedup recognises
     * them as one contact. Other international numbers keep their
     * leading +; a bare national number outside Egypt keeps its
     * digits as dialled. The +20 form (not the national 0… form) is
     * the canonical one so SosHelper's "+" re-add stays correct and
     * new adds dedup against contacts already stored with a +20
     * number. Spellings that look Egyptian but are the wrong length
     * (e.g. a 10-digit 010… with a digit missing) are NOT silently
     * canonicalised — [addContact] rejects them instead. */
    fun normalisePhone(raw: String): String {
        val trimmed = raw.trim()
        val hadPlus = trimmed.startsWith("+")
        val digits = StringBuilder()
        for (c in trimmed) {
            when (c) {
                in '٠'..'٩' -> digits.append('0' + (c - '٠'))
                in '۰'..'۹' -> digits.append('0' + (c - '۰'))
                in '0'..'9' -> digits.append(c)
            }
        }
        val d = digits.toString()
        // Egyptian mobile: national 11 digits starting 01, or the
        // country-code form 20 + 10 digits (with or without the +),
        // or 20 + the 11-digit national form (13 digits, trunk 0
        // kept), or 00 + 20 + 10 digits (14 digits), or 00 + 20 +
        // the 11-digit national form (15 digits). Canonicalise all
        // spellings to +20 + the 10 national digits after the trunk 0.
        val national = when {
            d.length == 11 && d.startsWith("01") -> d.substring(1)
            d.length == 12 && d.startsWith("20") && !d.substring(2).startsWith("0") -> d.substring(2)
            d.length == 13 && d.startsWith("20") && d.substring(2).startsWith("01") -> d.substring(3)
            d.length == 14 && d.startsWith("0020") && !d.substring(4).startsWith("0") -> d.substring(4)
            d.length == 15 && d.startsWith("0020") && d.substring(4).startsWith("01") -> d.substring(5)
            else -> null
        }
        if (national != null) return "+20$national"
        return if (hadPlus && d.isNotEmpty()) "+$d" else d
    }

    suspend fun addContact(name: String, rawPhone: String): Result<Long> {
        val phone = normalisePhone(rawPhone)
        if (name.isBlank()) return Result.failure(IllegalArgumentException("Enter a name"))
        val digits = phone.filter { it.isDigit() }
        if (digits.length < 7 || digits.length > 15) {
            return Result.failure(IllegalArgumentException("Enter a dialable phone number"))
        }
        // M-6: a number that looks Egyptian (national 01…, country
        // code 20…, or international prefix 0020…) but did not
        // normalise to the canonical +20 + 10 digits form is the
        // wrong length — e.g. a 10-digit 010… with a digit missing —
        // and must be rejected, not stored non-canonical. The 10
        // digits after +20 must not start with 0 either: +20
        // followed by a trunk-kept 010… (e.g. +200101234567) is
        // that same malformed form, not a real number — the
        // canonicaliser's own branches require !startsWith("0")
        // there, so the regex requires [1-9] as the first digit.
        // Legitimate Egyptian mobiles are exactly 10 digits after
        // +20 — 10/11/12/15, all starting with 1 — so no legitimate
        // mobile is rejected; an 11-digit form after +20 is the
        // rejected trunk-kept form.
        // A non-Egyptian number keeps the 7–15 digit check above.
        val looksEgyptian = digits.startsWith("01") || digits.startsWith("20") || digits.startsWith("0020")
        if (looksEgyptian && !Regex("\\+20[1-9]\\d{9}").matches(phone)) {
            return Result.failure(IllegalArgumentException("Enter a dialable phone number"))
        }
        val cleanName = name.trim()
        // Dedup under the mutex: a rapid double-tap used to insert the
        // same contact twice. Dedup is phone-only (L-13): the same
        // number under a different name is the same contact, and
        // keeping both would text it twice on SOS. The stored phone
        // is normalised for the comparison, so a legacy row stored
        // non-canonical (e.g. 010…) still dedups against the new
        // canonical +20… form. The existing row is returned instead
        // of inserting again, so the UI reports it added.
        return contactMutex.withLock {
            val existing = contactDao.all().firstOrNull {
                normalisePhone(it.phone) == phone
            }
            if (existing != null) return@withLock Result.success(existing.id)
            val id = contactDao.insert(TrustedContactEntity(name = cleanName, phone = phone))
            Result.success(id)
        }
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

    /** Guard against rapid join/leave toggles racing each other: the
     * whole read + upsert runs under the mutex, so two concurrent
     * toggles for the same group cannot both read the same joined
     * state and both apply memberCount + 1. Same pattern as
     * [rateMutex] / [contactMutex]. (Previously a plain
     * mutableSetOf guard, whose add/remove is not thread-safe, so
     * two simultaneous toggles could both pass it.) */
    private val groupJoinMutex = Mutex()

    suspend fun joinGroup(groupId: String, joined: Boolean) {
        groupJoinMutex.withLock {
            val g = groupDao.get(groupId) ?: return@withLock
            if (g.joined == joined) return@withLock
            // Joining/leaving moves the member count (previously the count
            // never changed, so the toggle looked dead).
            groupDao.upsert(
                g.copy(
                    joined = joined,
                    memberCount = (g.memberCount + if (joined) 1 else -1).coerceAtLeast(0)
                )
            )
        }
    }

    fun routesFlow(): Flow<List<RouteEntity>> = routeDao.observeAll()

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

    /**
     * Monthly rivals over the SAME calendar-month range as the user's row:
     * every day of the month is iterated, and each day counts its share of
     * that week's pace (weeklyPace / 7) under that week's deterministic
     * factor. Weeks straddling a month boundary therefore contribute only
     * their in-month days. Previously 4 whole synthetic weeks were summed,
     * which covered days outside the month and dropped days 29–31, so the
     * ranking compared different periods.
     */
    suspend fun monthlyBoard(year: Int, month: Int): List<BoardEntry> {
        val first = LocalDate.of(year, month, 1)
        val last = first.plusMonths(1).minusDays(1)
        val mySteps = repo.rangeSteps(Dates.format(first), Dates.format(last)).toLong()
        val entries = mutableListOf(BoardEntry("me", repo.getProfile().name, mySteps, true))
        val blocked = blockDao.allBlocked().toSet()
        for (w in walkerDao.all()) {
            if (w.id in blocked) continue
            var total = 0.0
            var day = first
            while (!day.isAfter(last)) {
                val weekKey = Dates.format(Dates.weekStart(day))
                total += w.weeklyPace / 7.0 * Seed.weeklyFactor(w.id, weekKey)
                day = day.plusDays(1)
            }
            entries += BoardEntry(w.id, w.name, total.toLong(), false)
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

    // Round 31 item 3c: a pre-round-24 hand-edited backup can hold a
    // negative-steps daily row (live paths never write one; import now
    // skips them). Clamp to >= 0 here — the single construction site
    // for weekReport/monthReport DayPoints — so totalSteps, goalDays
    // and the per-day display never subtract or render negative, and
    // km/kcal derive from the clamped value. The day still exists, so
    // 0 steps correctly counts as goal-not-met for the streak.
    private fun point(day: DailyStepEntity, weightKg: Int): DayPoint {
        val steps = day.steps.coerceAtLeast(0)
        return DayPoint(day.date, steps, day.goal, Constants.kmForSteps(steps), Constants.kcalForSteps(steps, weightKg))
    }

    suspend fun weekReport(weekStart: LocalDate): WeekReport {
        val profile = repo.getProfile()
        // LOW-1: clamp the missing-day fallback goal to the live-path
        // range, like profileGoal() does for daily-row creation — a
        // legacy out-of-range profile.goal (pre-R24, no backfill) must
        // not make every missing day count as goal-met (0 >= 0).
        // Existing rows keep their stored goal via point(), so the
        // goalDays count below also requires a positive goal, for a
        // legacy row whose stored goal is <= 0.
        val goal = profile.goal.coerceIn(3000, 20000)
        val days = (0..6).map { weekStart.plusDays(it.toLong()) }
        val rows = repo.daysInRange(Dates.format(days.first()), Dates.format(days.last())).associateBy { it.date }
        val points = days.map { d ->
            val key = Dates.format(d)
            rows[key]?.let { point(it, profile.weightKg) } ?: DayPoint(key, 0, goal, 0.0, 0.0)
        }
        return WeekReport(Dates.format(weekStart), points, points.sumOf { it.steps }, points.sumOf { it.km }, points.sumOf { it.kcal }, points.count { it.goal > 0 && it.steps >= it.goal })
    }

    suspend fun monthReport(year: Int, month: Int): MonthReport {
        val profile = repo.getProfile()
        // LOW-1: same clamp as weekReport — a legacy out-of-range
        // profile.goal must not make missing days count as goal-met.
        val goal = profile.goal.coerceIn(3000, 20000)
        val dates = Dates.monthDays(year, month)
        val rows = repo.daysInRange(dates.first(), dates.last()).associateBy { it.date }
        val points = dates.map { key ->
            rows[key]?.let { point(it, profile.weightKg) } ?: DayPoint(key, 0, goal, 0.0, 0.0)
        }
        return MonthReport(year, month, points, points.sumOf { it.steps }, points.sumOf { it.km }, points.sumOf { it.kcal }, points.count { it.goal > 0 && it.steps >= it.goal })
    }

    suspend fun yearReport(year: Int): YearReport {
        val months = (1..12).map { monthReport(year, it) }
        return YearReport(year, months)
    }
}
