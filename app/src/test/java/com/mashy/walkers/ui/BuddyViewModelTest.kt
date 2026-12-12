package com.mashy.walkers.ui

import com.mashy.walkers.data.FirestoreRepository.AcceptRequestResult
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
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
        override suspend fun acceptRequest(
            requestId: String, accepterUid: String, accepterName: String
        ): AcceptRequestResult {
            acceptCalls++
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
            BuddyViewModel(ok).accept(request(), "me", "محمود", now)
        )
        assertEquals(1, ok.acceptCalls)

        val taken = FakeRepository(
            acceptResult = AcceptRequestResult.TAKEN
        )
        assertEquals(
            BuddyAcceptOutcome.TAKEN,
            BuddyViewModel(taken).accept(request(), "me", "محمود", now)
        )

        // M2: a transaction failure is FAILED, never TAKEN.
        val failed = FakeRepository(
            acceptResult = AcceptRequestResult.FAILED
        )
        assertEquals(
            BuddyAcceptOutcome.FAILED,
            BuddyViewModel(failed).accept(request(), "me", "محمود", now)
        )

        val expired = FakeRepository(
            acceptResult = AcceptRequestResult.EXPIRED
        )
        assertEquals(
            BuddyAcceptOutcome.EXPIRED,
            BuddyViewModel(expired).accept(request(), "me", "محمود", now)
        )

        val failing = FakeRepository(acceptThrows = true)
        assertEquals(
            BuddyAcceptOutcome.FAILED,
            BuddyViewModel(failing).accept(request(), "me", "محمود", now)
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
    fun visibleRequestsHideBlockedAccepted() {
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
        assertEquals(listOf("a"), rows.map { it.id })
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
}
