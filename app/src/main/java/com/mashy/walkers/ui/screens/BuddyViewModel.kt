package com.mashy.walkers.ui.screens

import androidx.lifecycle.ViewModel
import com.mashy.walkers.data.FirestoreRepository
import com.mashy.walkers.data.FirestoreRepository.AcceptRequestResult
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.WalkRequestTiming
import kotlinx.coroutines.CancellationException
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle

/**
 * R3b: Buddy cloud logic moved out of BuddyScreen.
 *
 * The screen keeps its composition state (banners, pickers,
 * guards); every decision that can be wrong — who is shown,
 * what a row says, whether a scheduled slot is valid, what an
 * accept outcome means — lives here, is called from production
 * composition, and is unit-tested with a fake repository.
 * (Re-test M1: the earlier StateFlow mirror that production
 * never read is gone; the companion mappings below ARE the
 * production path, not a parallel copy.)
 */

/** The cloud calls Buddy needs, fakeable in tests. */
interface BuddyRepository {
    suspend fun acceptRequest(
        requestId: String,
        accepterUid: String,
        accepterName: String,
        accepterDistrict: String,
        accepterGeohash6: String
    ): AcceptRequestResult

    suspend fun expireRequest(requestId: String): Boolean
}

/** Production gateway: exactly the existing Firestore calls. */
class FirestoreBuddyRepository(
    private val firestore: FirestoreRepository
) : BuddyRepository {
    override suspend fun acceptRequest(
        requestId: String,
        accepterUid: String,
        accepterName: String,
        accepterDistrict: String,
        accepterGeohash6: String
    ): AcceptRequestResult = firestore.acceptRequest(
        requestId, accepterUid, accepterName,
        accepterDistrict, accepterGeohash6
    )

    override suspend fun expireRequest(requestId: String): Boolean =
        firestore.expireRequest(requestId)
}

/**
 * BZ2.1 accept outcomes for the UI. TAKEN only when the
 * transaction read a status other than OPEN (M2);
 * UNAVAILABLE = PERMISSION_DENIED / gone ("الطلب ده مبقاش
 * متاح"); NEEDS_LOCATION = no valid own geohash6 cell
 * ("محتاجين موقعك التقريبي عشان تقبل" + location settings).
 */
enum class BuddyAcceptOutcome {
    ACCEPTED, TAKEN, UNAVAILABLE, EXPIRED,
    NEEDS_LOCATION, FAILED
}

/** One incoming-request row, fully mapped for display. */
data class BuddyRequestRow(
    val request: CloudWalkRequest,
    /** Null = unknown area; the UI shows منطقة مش معروفة. */
    val district: String?,
    val minutesAgo: Long,
    val distanceKm: Double?
)

/** One chats-tab row: an active match, never invented. */
data class BuddyChatRow(
    val request: CloudWalkRequest,
    val otherUid: String,
    val otherName: String
)

class BuddyViewModel(
    private val repository: BuddyRepository
) : ViewModel() {

    /**
     * Accept one incoming request. Expired requests are refused
     * (and flipped to EXPIRED for everyone) without an accept
     * attempt; a blank/invalid own cell is NEEDS_LOCATION
     * without an accept attempt; a lost race is TAKEN only
     * when the transaction read a non-OPEN status, never a
     * silent success and never a rules/network failure (M2).
     */
    suspend fun accept(
        request: CloudWalkRequest,
        myUid: String,
        myName: String,
        nowMs: Long,
        // BZ2: my district + own cell for the private match
        // doc. The cell is used on-device for the rounded
        // distance only and is never written anywhere.
        myDistrict: String = "",
        myGeohash6: String = ""
    ): BuddyAcceptOutcome {
        if (WalkRequestTiming.isExpired(request.expiresAt, nowMs)) {
            try {
                repository.expireRequest(request.id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
            return BuddyAcceptOutcome.EXPIRED
        }
        // BZ2.1: without a valid own cell there is no honest
        // distance for the match doc — ask for the approximate
        // location instead of a generic failure.
        val cell = myGeohash6.trim().lowercase()
        if (cell.length != 6 || !GeoHash.isValid(cell)) {
            return BuddyAcceptOutcome.NEEDS_LOCATION
        }
        return try {
            // M2/BZ2.1: TAKEN only when the transaction read a
            // status other than OPEN; PERMISSION_DENIED is
            // UNAVAILABLE and a network failure is FAILED —
            // neither must ever read as a lost race.
            when (
                repository.acceptRequest(
                    request.id, myUid, myName, myDistrict, myGeohash6
                )
            ) {
                AcceptRequestResult.ACCEPTED ->
                    BuddyAcceptOutcome.ACCEPTED
                AcceptRequestResult.TAKEN -> BuddyAcceptOutcome.TAKEN
                AcceptRequestResult.UNAVAILABLE ->
                    BuddyAcceptOutcome.UNAVAILABLE
                AcceptRequestResult.EXPIRED ->
                    BuddyAcceptOutcome.EXPIRED
                AcceptRequestResult.NEEDS_LOCATION ->
                    BuddyAcceptOutcome.NEEDS_LOCATION
                AcceptRequestResult.FAILED -> BuddyAcceptOutcome.FAILED
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            BuddyAcceptOutcome.FAILED
        }
    }

    companion object {
        /**
         * Mutual Walk Now: when both people are searching, the
         * earlier request deterministically wins (createdAt, then
         * id). Only the later requester claims it, accepting the
         * winner and cancelling their own request atomically.
         * Both chosen ranges must contain the coarse distance.
         */
        fun mutualClaimCandidate(
            mine: CloudWalkRequest,
            incoming: List<CloudWalkRequest>,
            myUid: String,
            blockedIds: Set<String>,
            nowMs: Long
        ): CloudWalkRequest? {
            if (mine.creatorUid != myUid ||
                mine.kind != RequestKind.NOW.name ||
                mine.status != RequestStatus.OPEN.name ||
                WalkRequestTiming.isExpired(mine.expiresAt, nowMs) ||
                mine.geohash6.length != 6 ||
                !GeoHash.isValid(mine.geohash6)
            ) return null
            return incoming.filter { other ->
                other.id != mine.id &&
                    other.creatorUid != myUid &&
                    other.creatorUid !in blockedIds &&
                    other.kind == RequestKind.NOW.name &&
                    other.status == RequestStatus.OPEN.name &&
                    !WalkRequestTiming.isExpired(other.expiresAt, nowMs) &&
                    other.geohash6.length == 6 &&
                    GeoHash.isValid(other.geohash6) &&
                    GeoHash.approxDistanceKm(mine.geohash6, other.geohash6) <=
                        minOf(mine.rangeKm, other.rangeKm) &&
                    (other.createdAt < mine.createdAt ||
                        (other.createdAt == mine.createdAt &&
                        (other.creatorUid < mine.creatorUid ||
                            (other.creatorUid == mine.creatorUid && other.id < mine.id))))
            }.minWithOrNull(compareBy<CloudWalkRequest>({ it.createdAt }, { it.creatorUid }, { it.id }))
        }

        /**
         * Which request the Walk Now search screen shows.
         * Mutual-match race (Claude REVIEW_589b110 blocker):
         * the claim transaction cancels my own request and
         * accepts the earlier one atomically, so one snapshot
         * can contain BOTH my CANCELLED request and the
         * ACCEPTED match where I am the accepter. The match
         * must win — preferring my own request left the phone
         * stuck on the cancelled screen with no walk started.
         * Order: an already-switched effective request, then
         * an attempted mutual match now ACCEPTED by me, then
         * my own request.
         */
        fun selectSearchRequest(
            requests: List<CloudWalkRequest>,
            ownRequestId: String,
            effectiveRequestId: String,
            mutualAttemptedIds: Set<String>,
            myUid: String
        ): CloudWalkRequest? {
            if (effectiveRequestId != ownRequestId) {
                requests.firstOrNull { it.id == effectiveRequestId }
                    ?.let { return it }
            }
            requests.firstOrNull {
                it.id in mutualAttemptedIds &&
                    it.status == RequestStatus.ACCEPTED.name &&
                    it.accepterUid == myUid
            }?.let { return it }
            return requests.firstOrNull { it.id == ownRequestId }
        }

        fun filterIncoming(
            requests: List<CloudWalkRequest>,
            myUid: String,
            blockedIds: Set<String>,
            viewerGeohash6: String?,
            nowMs: Long
        ): List<Pair<CloudWalkRequest, Double>> {
            if (viewerGeohash6 == null) return emptyList()
            return requests
                .filter {
                    it.status == RequestStatus.OPEN.name &&
                        it.creatorUid != myUid &&
                        it.creatorUid !in blockedIds &&
                        it.geohash6.length == 6 &&
                        GeoHash.isValid(it.geohash6) &&
                        !WalkRequestTiming.isExpired(it.expiresAt, nowMs)
                }
                .map {
                    it to GeoHash.approxDistanceKm(
                        viewerGeohash6, it.geohash6
                    )
                }
                .filter { (req, distanceKm) ->
                    distanceKm <= req.rangeKm
                }
                .sortedWith(
                    compareBy(
                        { it.second },
                        { it.first.expiresAt ?: Long.MAX_VALUE }
                    )
                )
        }

        /**
         * BZ2/BZ2.1 accepted-card match line parts: the OTHER
         * party's name + district + the rounded distance from
         * the viewer ("سارة · المعادي · حوالي ١٫٥ كم منك"),
         * from the private match doc. Creator viewing:
         * accepter's name + district from the doc. Accepter
         * viewing: creator's name + district from the request
         * itself. Missing doc (old request) returns null —
         * name only, never invented, even though the creator
         * district is known. A blank district keeps the name +
         * distance parts only; a blank name stays null so the
         * caller can substitute its localised fallback.
         */
        data class AcceptedMatchLine(
            val district: String?,
            val approxDistanceKm: Double,
            val name: String? = null,
            val viewerIsCreator: Boolean = false
        )

        fun acceptedMatchLine(
            request: CloudWalkRequest,
            myUid: String,
            match: FirestoreRepository.MatchInfo?
        ): AcceptedMatchLine? {
            if (match == null || myUid.isBlank()) return null
            // Participant only, and only a rules-valid distance
            // (0..10, 0.5 multiple): malformed data shows name
            // only instead of an invented distance.
            if (myUid != request.creatorUid &&
                myUid != request.accepterUid
            ) return null
            val km = match.approxDistanceKm
            if (km.isNaN() || km < 0.0 || km > 10.0 ||
                km * 2 != kotlin.math.floor(km * 2)
            ) return null
            val viewerIsCreator = request.creatorUid == myUid
            val district = if (viewerIsCreator) {
                match.acceptorDistrict
            } else {
                request.district.ifBlank { request.area }
            }.takeIf { it.isNotBlank() }
            val name = if (viewerIsCreator) {
                request.accepterName
            } else {
                request.creatorName
            }.takeIf { it.isNotBlank() }
            return AcceptedMatchLine(
                district = district,
                approxDistanceKm = match.approxDistanceKm,
                name = name,
                viewerIsCreator = viewerIsCreator
            )
        }

        /**
         * BZ2.1: district for the accepted card's meta/date
         * line, "" = omit it. The requester's district is
         * never repeated when the viewer IS the requester
         * (it is their own district, and the accepter line
         * already carries the other party's); for the
         * accepter it is omitted when the match line already
         * shows it, and kept only when no match line does.
         */
        fun acceptedMetaDistrict(
            request: CloudWalkRequest,
            myUid: String,
            matchLine: AcceptedMatchLine?
        ): String = when {
            request.creatorUid == myUid -> ""
            matchLine?.district != null -> ""
            else -> request.district.ifBlank { request.area }
        }

        /**
         * BZ2 blocked-chat state: locked (no composer) when
         * the other party is in my local block list. The
         * reverse direction (they blocked me) is not readable
         * by design — their block list is owner-only — and is
         * enforced by the rules on send instead.
         */
        fun isChatLocked(
            otherUid: String?,
            blockedIds: Set<String>
        ): Boolean =
            !otherUid.isNullOrBlank() && otherUid in blockedIds

        /** District fallback: blank stays unknown, never invented. */
        fun requestRow(
            request: CloudWalkRequest,
            nowMs: Long,
            distanceKm: Double? = null
        ): BuddyRequestRow = BuddyRequestRow(
            request = request,
            district = request.district.takeIf { it.isNotBlank() }
                ?: request.area.takeIf { it.isNotBlank() },
            minutesAgo = minutesAgo(request.createdAt, nowMs),
            distanceKm = distanceKm
        )

        fun minutesAgo(createdAtMs: Long, nowMs: Long): Long =
            ((nowMs - createdAtMs).coerceAtLeast(0L)) / 60_000L

        /** BZ2.1 relative-time unit: minutes under an hour. */
        enum class RelativeAgoUnit { MINUTES, HOURS }

        data class RelativeAgo(
            val value: Long,
            val unit: RelativeAgoUnit
        )

        /**
         * BZ2.1: "من ٥ دقايق" under 60 minutes, then whole
         * hours — "من ساعة" (60–119), "من ساعتين" (120–179),
         * "من ٣ ساعات" (180+) — never "من ٦٠ دقيقة".
         */
        fun relativeAgo(minutesAgo: Long): RelativeAgo =
            if (minutesAgo < 60L) {
                RelativeAgo(
                    minutesAgo.coerceAtLeast(0L),
                    RelativeAgoUnit.MINUTES
                )
            } else {
                RelativeAgo(minutesAgo / 60L, RelativeAgoUnit.HOURS)
            }

        fun chatRows(
            requests: List<CloudWalkRequest>,
            myUid: String,
            blockedIds: Set<String>,
            fallbackName: String
        ): List<BuddyChatRow> = requests
            .filter { it.status == RequestStatus.ACCEPTED.name }
            .mapNotNull { req ->
                // Only chats I actually take part in, with a real
                // other party — never a stranger's match or a
                // blank-uid row.
                if (req.creatorUid != myUid &&
                    req.accepterUid != myUid
                ) {
                    return@mapNotNull null
                }
                val otherUid = if (req.creatorUid == myUid) {
                    req.accepterUid.takeIf { it.isNotBlank() }
                } else {
                    req.creatorUid.takeIf { it.isNotBlank() }
                } ?: return@mapNotNull null
                if (otherUid in blockedIds) return@mapNotNull null
                val rawName = if (req.creatorUid == myUid) {
                    req.accepterName
                } else {
                    req.creatorName
                }
                BuddyChatRow(
                    request = req,
                    otherUid = otherUid,
                    otherName = rawName?.takeIf { it.isNotBlank() }
                        ?: fallbackName
                )
            }
            .sortedByDescending { it.request.createdAt }

        /**
         * My requests in [status] whose other party is not
         * blocked (H2): after blocking, the accepted card — with
         * its Message/Start/Cancel entry points — must disappear
         * exactly like the chat row does. Rows with no other
         * party yet (own OPEN) are kept; rows I do not take part
         * in are dropped.
         */
        fun visibleRequests(
            requests: List<CloudWalkRequest>,
            myUid: String,
            blockedIds: Set<String>,
            status: RequestStatus
        ): List<CloudWalkRequest> = requests.filter { req ->
            if (req.status != status.name) return@filter false
            if (req.creatorUid != myUid &&
                req.accepterUid != myUid
            ) {
                return@filter false
            }
            val otherUid = if (req.creatorUid == myUid) {
                req.accepterUid.takeIf { it.isNotBlank() }
            } else {
                req.creatorUid.takeIf { it.isNotBlank() }
            }
            // An ACCEPTED walk stays visible even when the
            // partner is blocked: it must remain reachable and
            // cancellable, never a live walk with no UI. Other
            // statuses hide blocked partners as before.
            status == RequestStatus.ACCEPTED || otherUid == null ||
                otherUid !in blockedIds
        }

        /** Honest list state: loading/error never read as empty. */
        enum class ListState { LOADING, EMPTY, CONTENT, ERROR }

        fun listState(
            loaded: Boolean,
            error: Boolean,
            isEmpty: Boolean
        ): ListState = when {
            !isEmpty -> ListState.CONTENT
            error -> ListState.ERROR
            !loaded -> ListState.LOADING
            else -> ListState.EMPTY
        }

        /**
         * Chats-tab preview state for one row (M5). READY with
         * [error] means the last-good preview is stale — the
         * caller must say so on the row (stale note + retry),
         * never present it as current.
         */
        enum class PreviewState { LOADING, EMPTY, READY, ERROR }

        fun previewState(
            loaded: Boolean,
            error: Boolean,
            hasMessage: Boolean
        ): PreviewState = when {
            hasMessage -> PreviewState.READY
            error -> PreviewState.ERROR
            !loaded -> PreviewState.LOADING
            else -> PreviewState.EMPTY
        }

        /**
         * A scheduled slot is valid only in the future (Cairo
         * wall-clock, same rule the pickers already used).
         * Malformed input is invalid, never silently accepted.
         */
        fun isValidScheduledSlot(
            date: String,
            time: String,
            nowMs: Long
        ): Boolean = try {
            // STRICT + uuuu: Feb 30 / 24:00 are malformed, not
            // silently normalised to a different real slot.
            val slot = LocalDateTime.parse(
                "$date $time",
                DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")
                    .withResolverStyle(ResolverStyle.STRICT)
            )
            val slotMs = slot
                .atZone(ZoneId.of("Africa/Cairo"))
                .toInstant().toEpochMilli()
            slotMs > nowMs
        } catch (_: Exception) {
            false
        }
    }
}

/** Per-message send state, from the real write state only. */
enum class ChatMessageStatus { PENDING, SENT, FAILED }

object ChatMessageMapping {
    /**
     * SENT only for a stored message the server acknowledged
     * (no pending writes). A locally queued write
     * (hasPendingWrites, e.g. offline) and the in-flight text
     * are PENDING; a write that returned no id is FAILED
     * (retry offered). Nothing here invents read receipts.
     */
    fun status(
        stored: Boolean,
        inFlight: Boolean,
        failed: Boolean,
        hasPendingWrites: Boolean = false
    ): ChatMessageStatus = when {
        failed -> ChatMessageStatus.FAILED
        hasPendingWrites -> ChatMessageStatus.PENDING
        stored && !inFlight -> ChatMessageStatus.SENT
        else -> ChatMessageStatus.PENDING
    }

    /**
     * True when the in-flight text is already represented by a
     * stored own message (the locally queued write appearing in
     * the snapshot), so the separate pending bubble must not
     * render a duplicate (H1). [ownMessages] is (text, timeMs)
     * of own stored messages; only one stored at/after the
     * send started counts.
     */
    fun isPendingRepresented(
        pendingText: String,
        pendingAtMs: Long,
        ownMessages: List<Pair<String, Long>>
    ): Boolean = ownMessages.any { (text, timeMs) ->
        text == pendingText && timeMs >= pendingAtMs
    }
}
