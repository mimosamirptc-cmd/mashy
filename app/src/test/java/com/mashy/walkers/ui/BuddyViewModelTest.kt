package com.mashy.walkers.ui

import com.mashy.walkers.data.AcceptErrorMapping
import com.mashy.walkers.data.FirestoreRepository.AcceptRequestResult
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.FirestoreRepository.MatchInfo
import com.mashy.walkers.data.GeoHash
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.ui.screens.BuddyAcceptOutcome
import com.mashy.walkers.ui.screens.BuddyRepository
import com.mashy.walkers.ui.screens.BuddyViewModel
import com.mashy.walkers.ui.screens.ChatMessageMapping
import com.mashy.walkers.ui.screens.ChatMessageStatus
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** R3b: BuddyViewModel mapping with a fake repository. */
class BuddyViewModelTest {

    private class FakeRepository(
        var acceptResult: AcceptRequestResult =
            AcceptRequestResult.ACCEPTED,
        var acceptThrows: Boolean = false
    ) : BuddyRepository {
        var acceptCalls = 0
        var expireCalls = 0
        var lastDistrict: String? = null
        var lastCell: String? = null
        override suspend fun acceptRequest(
            requestId: String,
            accepterUid: String,
            accepterName: String,
            accepterDistrict: String,
            accepterGeohash6: String
        ): AcceptRequestResult {
            acceptCalls++
            lastDistrict = accepterDistrict
            lastCell = accepterGeohash6
            if (acceptThrows) throw IllegalStateException("fake")
            return acceptResult
        }

        override suspend fun expireRequest(requestId: String): Boolean {
            expireCalls++
            return true
        }
    }

    private val now = 1_800_000_000_000L
    private val myCell = GeoHash.encode(29.9602, 31.2569, 6)

    private fun request(
        id: String = "r1",
        creatorUid: String = "other",
        status: String = RequestStatus.OPEN.name,
        district: String = "المعادي",
        area: String = "المعادي",
        createdAt: Long = now - 5 * 60_000L,
        expiresAt: Long? = now + 25 * 60_000L,
        rangeKm: Int = 3,
        accepterUid: String = "",
        accepterName: String = "",
        creatorName: String = "سارة"
    ) = CloudWalkRequest(
        id = id,
        creatorUid = creatorUid,
        creatorName = creatorName,
        kind = RequestKind.NOW.name,
        status = status,
        district = district,
        area = area,
        createdAt = createdAt,
        expiresAt = expiresAt,
        rangeKm = rangeKm,
        geohash6 = myCell,
        geohash5 = myCell.take(5),
        accepterUid = accepterUid,
        accepterName = accepterName
    )

    @Test
    fun incomingFiltersBlockedExpiredOwnAndOutOfRange() {
        val farCell = GeoHash.encode(30.5, 31.9, 6)
        val rows = BuddyViewModel.filterIncoming(
            listOf(
                request(id = "near"),
                request(id = "blocked", creatorUid = "bad"),
                request(id = "own", creatorUid = "me"),
                request(id = "expired", expiresAt = now - 1),
                request(
                    id = "accepted",
                    status = RequestStatus.ACCEPTED.name
                ),
                request(id = "far", rangeKm = 1).copy(
                    geohash6 = farCell, geohash5 = farCell.take(5)
                )
            ),
            myUid = "me",
            blockedIds = setOf("bad"),
            viewerGeohash6 = myCell,
            nowMs = now
        )
        assertEquals(listOf("near"), rows.map { it.first.id })
    }

    @Test
    fun incomingWithoutViewerCellIsEmpty() {
        assertTrue(
            BuddyViewModel.filterIncoming(
                listOf(request()), "me", emptySet(), null, now
            ).isEmpty()
        )
    }

    @Test
    fun mutualClaimLaterRequesterClaimsEarlier() {
        val mine = request(id = "mine", creatorUid = "me", createdAt = now - 60_000L)
        val earlier = request(id = "earlier", createdAt = now - 120_000L)
        val later = request(id = "later", creatorUid = "third", createdAt = now)
        assertEquals(
            "earlier",
            BuddyViewModel.mutualClaimCandidate(
                mine, listOf(later, earlier), "me", emptySet(), now
            )?.id
        )
        // Earlier requester waits; later requester is sole claimer.
        assertNull(
            BuddyViewModel.mutualClaimCandidate(
                earlier.copy(creatorUid = "me"),
                listOf(mine.copy(creatorUid = "other")),
                "me", emptySet(), now
            )
        )
    }

    @Test
    fun searchScreenPrefersMatchedRequestOverOwnCancelled() {
        // Claude REVIEW_589b110 blocker: one snapshot holds my
        // CANCELLED request and the ACCEPTED mutual match.
        val ownCancelled = request(
            id = "mine", creatorUid = "me",
            status = RequestStatus.CANCELLED.name
        )
        val matched = request(
            id = "earlier", creatorUid = "other",
            status = RequestStatus.ACCEPTED.name,
            accepterUid = "me"
        )
        assertEquals(
            "earlier",
            BuddyViewModel.selectSearchRequest(
                requests = listOf(ownCancelled, matched),
                ownRequestId = "mine",
                effectiveRequestId = "mine",
                mutualAttemptedIds = setOf("earlier"),
                myUid = "me"
            )?.id
        )
        // No match yet: my own request is shown as before.
        assertEquals(
            "mine",
            BuddyViewModel.selectSearchRequest(
                requests = listOf(
                    ownCancelled.copy(status = RequestStatus.OPEN.name)
                ),
                ownRequestId = "mine",
                effectiveRequestId = "mine",
                mutualAttemptedIds = emptySet(),
                myUid = "me"
            )?.id
        )
        // An attempted request accepted by someone else is
        // never adopted.
        assertEquals(
            "mine",
            BuddyViewModel.selectSearchRequest(
                requests = listOf(
                    ownCancelled,
                    matched.copy(accepterUid = "third")
                ),
                ownRequestId = "mine",
                effectiveRequestId = "mine",
                mutualAttemptedIds = setOf("earlier"),
                myUid = "me"
            )?.id
        )
    }

    @Test
    fun mutualClaimRejectsBlockedAndAsymmetricRange() {
        val mine = request(id = "mine", creatorUid = "me", createdAt = now, rangeKm = 1)
        val farCell = GeoHash.encode(29.99, 31.2569, 6)
        val other = request(id = "other", createdAt = now - 60_000L, rangeKm = 5)
            .copy(geohash6 = farCell, geohash5 = farCell.take(5))
        assertNull(
            BuddyViewModel.mutualClaimCandidate(
                mine, listOf(other), "me", emptySet(), now
            )
        )
        assertNull(
            BuddyViewModel.mutualClaimCandidate(
                mine.copy(rangeKm = 5),
                listOf(request(id = "blocked", creatorUid = "bad", createdAt = now - 60_000L)),
                "me", setOf("bad"), now
            )
        )
    }

    @Test
    fun requestRowMinutesAgoAndDistrictFallback() {
        val row = BuddyViewModel.requestRow(request(), now)
        assertEquals(5L, row.minutesAgo)
        assertEquals("المعادي", row.district)
        val unknown = BuddyViewModel.requestRow(
            request(district = "", area = ""), now
        )
        assertNull(unknown.district)
        assertEquals(
            0L,
            BuddyViewModel.minutesAgo(now + 60_000L, now)
        )
    }

    @Test
    fun chatsFilterBlockedAndUnaccepted() {
        val chats = BuddyViewModel.chatRows(
            listOf(
                // Mine: I accepted someone else's request.
                request(
                    id = "a", status = RequestStatus.ACCEPTED.name,
                    accepterUid = "me"
                ),
                // Mine too, but the other party is blocked.
                request(
                    id = "b", creatorUid = "bad",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "me"
                ),
                // Mine, but not accepted yet — no chat.
                request(id = "c", accepterUid = "me"),
                request(
                    id = "d", creatorUid = "me",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "partner", accepterName = "عمر"
                ),
                // Not my chat at all.
                request(
                    id = "e", creatorUid = "x",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "y"
                ),
                // Blank other uid.
                request(
                    id = "f", creatorUid = "",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "me"
                )
            ),
            myUid = "me",
            blockedIds = setOf("bad"),
            fallbackName = "رفيق"
        )
        assertEquals(setOf("a", "d"), chats.map { it.request.id }.toSet())
        assertEquals(
            "عمر",
            chats.first { it.request.id == "d" }.otherName
        )
    }

    @Test
    fun scheduledSlotMustBeFuture() {
        // 2026-12-12 12:00 Cairo.
        val noon = java.time.LocalDateTime.of(2026, 12, 12, 12, 0)
            .atZone(java.time.ZoneId.of("Africa/Cairo"))
            .toInstant().toEpochMilli()
        assertTrue(
            BuddyViewModel.isValidScheduledSlot(
                "2026-12-12", "18:00", noon
            )
        )
        assertFalse(
            BuddyViewModel.isValidScheduledSlot(
                "2026-12-12", "11:00", noon
            )
        )
        assertFalse(
            BuddyViewModel.isValidScheduledSlot(
                "2026-12-11", "18:00", noon
            )
        )
        assertFalse(
            BuddyViewModel.isValidScheduledSlot("junk", "18:00", noon)
        )
        // STRICT: Feb 30 must not normalise to Mar 2.
        assertFalse(
            BuddyViewModel.isValidScheduledSlot(
                "2027-02-30", "18:00", noon
            )
        )
        assertFalse(
            BuddyViewModel.isValidScheduledSlot(
                "2026-12-13", "24:00", noon
            )
        )
        assertFalse(
            BuddyViewModel.isValidScheduledSlot(
                "2026-13-01", "18:00", noon
            )
        )
    }

    @Test
    fun acceptOutcomesWithFakeRepository() = runBlocking {
        val ok = FakeRepository(
            acceptResult = AcceptRequestResult.ACCEPTED
        )
        assertEquals(
            BuddyAcceptOutcome.ACCEPTED,
            BuddyViewModel(ok).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )
        assertEquals(1, ok.acceptCalls)

        val taken = FakeRepository(
            acceptResult = AcceptRequestResult.TAKEN
        )
        assertEquals(
            BuddyAcceptOutcome.TAKEN,
            BuddyViewModel(taken).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )

        // M2: a transaction failure is FAILED, never TAKEN.
        val failed = FakeRepository(
            acceptResult = AcceptRequestResult.FAILED
        )
        assertEquals(
            BuddyAcceptOutcome.FAILED,
            BuddyViewModel(failed).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )

        val expired = FakeRepository(
            acceptResult = AcceptRequestResult.EXPIRED
        )
        assertEquals(
            BuddyAcceptOutcome.EXPIRED,
            BuddyViewModel(expired).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )

        val failing = FakeRepository(acceptThrows = true)
        assertEquals(
            BuddyAcceptOutcome.FAILED,
            BuddyViewModel(failing).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )
    }

    @Test
    fun acceptExpiredRefusesAndFlips() = runBlocking {
        val fake = FakeRepository()
        val outcome = BuddyViewModel(fake).accept(
            request(expiresAt = now - 1), "me", "محمود", now
        )
        assertEquals(BuddyAcceptOutcome.EXPIRED, outcome)
        assertEquals(0, fake.acceptCalls)
        assertEquals(1, fake.expireCalls)
    }

    @Test
    fun visibleRequestsKeepBlockedAcceptedReachable() {
        val rows = BuddyViewModel.visibleRequests(
            listOf(
                // Mine: I accepted someone else's request.
                request(
                    id = "a", status = RequestStatus.ACCEPTED.name,
                    accepterUid = "me"
                ),
                // Mine, but the creator is blocked.
                request(
                    id = "b", creatorUid = "bad",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "me"
                ),
                request(
                    id = "c", creatorUid = "me",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "bad"
                ),
                // Mine, but still OPEN — wrong status here.
                request(id = "d", creatorUid = "me"),
                // Stranger's accepted request.
                request(
                    id = "e", creatorUid = "x",
                    status = RequestStatus.ACCEPTED.name,
                    accepterUid = "y"
                )
            ),
            myUid = "me",
            blockedIds = setOf("bad"),
            status = RequestStatus.ACCEPTED
        )
        // Blocked accepted walks stay reachable/cancellable.
        assertEquals(listOf("a", "b", "c"), rows.map { it.id })
    }

    @Test
    fun listAndPreviewStatesNeverFakeEmpty() {
        assertEquals(
            BuddyViewModel.Companion.ListState.LOADING,
            BuddyViewModel.listState(
                loaded = false, error = false, isEmpty = true
            )
        )
        assertEquals(
            BuddyViewModel.Companion.ListState.ERROR,
            BuddyViewModel.listState(
                loaded = false, error = true, isEmpty = true
            )
        )
        assertEquals(
            BuddyViewModel.Companion.ListState.EMPTY,
            BuddyViewModel.listState(
                loaded = true, error = false, isEmpty = true
            )
        )
        assertEquals(
            BuddyViewModel.Companion.ListState.CONTENT,
            BuddyViewModel.listState(
                loaded = true, error = true, isEmpty = false
            )
        )
        assertEquals(
            BuddyViewModel.Companion.PreviewState.LOADING,
            BuddyViewModel.previewState(
                loaded = false, error = false, hasMessage = false
            )
        )
        assertEquals(
            BuddyViewModel.Companion.PreviewState.ERROR,
            BuddyViewModel.previewState(
                loaded = false, error = true, hasMessage = false
            )
        )
        assertEquals(
            BuddyViewModel.Companion.PreviewState.EMPTY,
            BuddyViewModel.previewState(
                loaded = true, error = false, hasMessage = false
            )
        )
        assertEquals(
            BuddyViewModel.Companion.PreviewState.READY,
            BuddyViewModel.previewState(
                loaded = true, error = true, hasMessage = true
            )
        )
    }

    @Test
    fun messageStatusMapping() {
        assertEquals(
            ChatMessageStatus.PENDING,
            ChatMessageMapping.status(
                stored = false, inFlight = true, failed = false
            )
        )
        assertEquals(
            ChatMessageStatus.SENT,
            ChatMessageMapping.status(
                stored = true, inFlight = false, failed = false
            )
        )
        assertEquals(
            ChatMessageStatus.FAILED,
            ChatMessageMapping.status(
                stored = false, inFlight = false, failed = true
            )
        )
        // H1: stored locally but unacknowledged = PENDING.
        assertEquals(
            ChatMessageStatus.PENDING,
            ChatMessageMapping.status(
                stored = true, inFlight = false, failed = false,
                hasPendingWrites = true
            )
        )
        assertEquals(
            ChatMessageStatus.PENDING,
            ChatMessageMapping.status(
                stored = false, inFlight = false, failed = false
            )
        )
    }

    @Test
    fun pendingBubbleNotDuplicatedWhenStored() {
        assertTrue(
            ChatMessageMapping.isPendingRepresented(
                "تمام", 1_000L,
                listOf("تمام" to 1_500L)
            )
        )
        // Same text from before this send does not count.
        assertFalse(
            ChatMessageMapping.isPendingRepresented(
                "تمام", 1_000L,
                listOf("تمام" to 500L)
            )
        )
        assertFalse(
            ChatMessageMapping.isPendingRepresented(
                "تمام", 1_000L,
                listOf("أهلًا" to 1_500L)
            )
        )
        assertFalse(
            ChatMessageMapping.isPendingRepresented(
                "تمام", 1_000L, emptyList()
            )
        )
    }

    @Test
    fun acceptPassesDistrictAndCellForMatchDoc() = runBlocking {
        val fake = FakeRepository()
        BuddyViewModel(fake).accept(
            request(), "me", "محمود", now,
            myDistrict = "الدقي", myGeohash6 = myCell
        )
        assertEquals("الدقي", fake.lastDistrict)
        assertEquals(myCell, fake.lastCell)
    }

    @Test
    fun acceptedMatchLineWithAndWithoutDoc() {
        val match = MatchInfo(
            acceptorDistrict = "المعادي", approxDistanceKm = 1.5
        )
        // Creator viewing: accepter district from the doc.
        val mine = request(
            creatorUid = "me",
            status = RequestStatus.ACCEPTED.name,
            accepterUid = "other",
            district = "الدقي", area = "الدقي"
        )
        val line = BuddyViewModel.acceptedMatchLine(
            mine.copy(accepterName = "سارة"), "me", match
        )
        assertEquals("المعادي", line?.district)
        assertEquals(1.5, line!!.approxDistanceKm, 0.0)
        // BZ2.1 accepter line parts: name + district +
        // distance-from-you, viewer is the requester.
        assertEquals("سارة", line.name)
        assertTrue(line.viewerIsCreator)
        // Accepter viewing: creator district from the request.
        val theirs = request(
            creatorUid = "other",
            status = RequestStatus.ACCEPTED.name,
            accepterUid = "me",
            district = "الدقي", area = "الدقي"
        )
        // Distinct from the match doc's المعادي: proves the
        // accepter sees the CREATOR district from the request.
        val accepterLine = BuddyViewModel.acceptedMatchLine(
            theirs, "me", match
        )
        assertEquals("الدقي", accepterLine?.district)
        // Accepter viewing: creator's name, not the requester.
        assertEquals("سارة", accepterLine?.name)
        assertFalse(accepterLine!!.viewerIsCreator)
        // Malformed distance / non-participant: name only.
        assertNull(
            BuddyViewModel.acceptedMatchLine(
                mine, "me", MatchInfo("المعادي", 1.3)
            )
        )
        assertNull(
            BuddyViewModel.acceptedMatchLine(
                mine, "me", MatchInfo("المعادي", Double.NaN)
            )
        )
        assertNull(
            BuddyViewModel.acceptedMatchLine(mine, "third", match)
        )
        // Missing doc (old request): name only, never invented.
        assertNull(
            BuddyViewModel.acceptedMatchLine(mine, "me", null)
        )
        // Blank accepter district: distance part only.
        val blank = BuddyViewModel.acceptedMatchLine(
            mine, "me", MatchInfo("", 0.5)
        )
        assertNull(blank?.district)
        assertEquals(0.5, blank!!.approxDistanceKm, 0.0)
    }

    @Test
    fun acceptUnavailableAndNeedsLocationOutcomes() = runBlocking {
        // BZ2.1: UNAVAILABLE is its own outcome, never TAKEN.
        val unavailable = FakeRepository(
            acceptResult = AcceptRequestResult.UNAVAILABLE
        )
        assertEquals(
            BuddyAcceptOutcome.UNAVAILABLE,
            BuddyViewModel(unavailable).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )
        val needsLocation = FakeRepository(
            acceptResult = AcceptRequestResult.NEEDS_LOCATION
        )
        assertEquals(
            BuddyAcceptOutcome.NEEDS_LOCATION,
            BuddyViewModel(needsLocation).accept(
                request(), "me", "محمود", now,
                myGeohash6 = myCell
            )
        )
    }

    @Test
    fun acceptBlankOrInvalidGeohashNeedsLocation() = runBlocking {
        // BZ2.1: no valid own cell = NEEDS_LOCATION (UI shows
        // "محتاجين موقعك التقريبي عشان تقبل" + "افتح إعدادات
        // الموقع"), no accept attempt, no generic FAILED.
        for (cell in listOf("", "   ", "abc", "!!!!!!", "u4pruyd")) {
            val fake = FakeRepository()
            assertEquals(
                BuddyAcceptOutcome.NEEDS_LOCATION,
                BuddyViewModel(fake).accept(
                    request(), "me", "محمود", now,
                    myGeohash6 = cell
                )
            )
            assertEquals(0, fake.acceptCalls)
        }
    }

    @Test
    fun permissionDeniedMapsToUnavailableNeverTaken() {
        // BZ2.1/M2: PERMISSION_DENIED may mean accepted,
        // cancelled, blocked, or stale rules — UNAVAILABLE
        // ("الطلب ده مبقاش متاح"), never a proven lost race.
        // By code name: constructing a
        // FirebaseFirestoreException initializes Firebase
        // classes, which fails on the plain JVM (no
        // FirebaseApp) with ExceptionInInitializerError.
        assertEquals(
            AcceptRequestResult.UNAVAILABLE,
            AcceptErrorMapping.resultForCode("PERMISSION_DENIED")
        )
        assertEquals(
            AcceptRequestResult.FAILED,
            AcceptErrorMapping.resultForCode("UNAVAILABLE")
        )
        assertEquals(
            AcceptRequestResult.FAILED,
            AcceptErrorMapping.resultForCode(null)
        )
    }

    @Test
    fun takenOnlyWhenTransactionReadNonOpenStatus() {
        // BZ2.1/M2: TAKEN only for a read status other than
        // OPEN; a missing doc read no status = UNAVAILABLE;
        // OPEN proceeds (null); EXPIRED stays EXPIRED.
        assertNull(
            AcceptErrorMapping.resultForRead(
                true, RequestStatus.OPEN.name
            )
        )
        assertEquals(
            AcceptRequestResult.TAKEN,
            AcceptErrorMapping.resultForRead(
                true, RequestStatus.ACCEPTED.name
            )
        )
        assertEquals(
            AcceptRequestResult.TAKEN,
            AcceptErrorMapping.resultForRead(
                true, RequestStatus.CANCELLED.name
            )
        )
        assertEquals(
            AcceptRequestResult.TAKEN,
            AcceptErrorMapping.resultForRead(
                true, RequestStatus.COMPLETED.name
            )
        )
        assertEquals(
            AcceptRequestResult.EXPIRED,
            AcceptErrorMapping.resultForRead(
                true, RequestStatus.EXPIRED.name
            )
        )
        assertEquals(
            AcceptRequestResult.UNAVAILABLE,
            AcceptErrorMapping.resultForRead(false, null)
        )
        // A present doc with no/unknown status proves no
        // lost race either — never TAKEN.
        assertEquals(
            AcceptRequestResult.UNAVAILABLE,
            AcceptErrorMapping.resultForRead(true, null)
        )
        assertEquals(
            AcceptRequestResult.UNAVAILABLE,
            AcceptErrorMapping.resultForRead(true, "UNKNOWN")
        )
    }

    @Test
    fun relativeAgoHoursBoundaries() {
        // BZ2.1: <60 minutes, then whole hours —
        // 59m, 60m=1h "من ساعة", 119m=1h, 120m=2h
        // "من ساعتين", 180m=3h "من ٣ ساعات".
        fun ago(minutes: Long) =
            BuddyViewModel.relativeAgo(minutes)
        assertEquals(
            BuddyViewModel.Companion.RelativeAgo(
                59L,
                BuddyViewModel.Companion.RelativeAgoUnit.MINUTES
            ),
            ago(59L)
        )
        assertEquals(
            BuddyViewModel.Companion.RelativeAgo(
                1L,
                BuddyViewModel.Companion.RelativeAgoUnit.HOURS
            ),
            ago(60L)
        )
        assertEquals(1L, ago(119L).value)
        assertEquals(
            BuddyViewModel.Companion.RelativeAgoUnit.HOURS,
            ago(119L).unit
        )
        assertEquals(2L, ago(120L).value)
        assertEquals(3L, ago(180L).value)
        assertEquals(0L, ago(0L).value)
        assertEquals(
            BuddyViewModel.Companion.RelativeAgoUnit.MINUTES,
            ago(0L).unit
        )
    }

    @Test
    fun acceptedMetaDistrictNeverRepeatsRequesterDistrict() {
        // BZ2.1: viewer is the requester -> meta district
        // omitted (the accepter line carries المعادي once);
        // accepter viewing -> omitted only when the match
        // line already shows it.
        val match = MatchInfo(
            acceptorDistrict = "المعادي", approxDistanceKm = 1.5
        )
        val mine = request(
            creatorUid = "me",
            status = RequestStatus.ACCEPTED.name,
            accepterUid = "other", accepterName = "سارة",
            district = "المعادي", area = "المعادي"
        )
        val myLine = BuddyViewModel.acceptedMatchLine(
            mine, "me", match
        )
        assertEquals(
            "",
            BuddyViewModel.acceptedMetaDistrict(
                mine, "me", myLine
            )
        )
        // Even with no match doc, my own district is omitted.
        assertEquals(
            "",
            BuddyViewModel.acceptedMetaDistrict(mine, "me", null)
        )
        val theirs = request(
            creatorUid = "other",
            status = RequestStatus.ACCEPTED.name,
            accepterUid = "me",
            district = "الدقي", area = "الدقي"
        )
        val theirLine = BuddyViewModel.acceptedMatchLine(
            theirs, "me", match
        )
        assertEquals(
            "",
            BuddyViewModel.acceptedMetaDistrict(
                theirs, "me", theirLine
            )
        )
        assertEquals(
            "الدقي",
            BuddyViewModel.acceptedMetaDistrict(
                theirs, "me", null
            )
        )
    }

    @Test
    fun blockedChatLockedState() {
        assertTrue(
            BuddyViewModel.isChatLocked("bad", setOf("bad"))
        )
        assertFalse(
            BuddyViewModel.isChatLocked("good", setOf("bad"))
        )
        assertFalse(BuddyViewModel.isChatLocked(null, setOf("bad")))
        assertFalse(BuddyViewModel.isChatLocked("", setOf("")))
    }
}
