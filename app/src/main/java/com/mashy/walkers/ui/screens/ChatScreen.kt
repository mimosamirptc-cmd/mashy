package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.FirestoreRepository.CloudMessage
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.MessageEntity
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.data.StartTogetherPolicy
import com.mashy.walkers.data.WalkChatReadStore
import com.mashy.walkers.data.WalkKind
import com.mashy.walkers.service.TrackingService
import com.mashy.walkers.ui.design.ConfirmSheet
import com.mashy.walkers.ui.design.ConfirmSheetContent
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SecondaryButton
import com.mashy.walkers.data.WalkerEntity
import com.mashy.walkers.service.PushNotifier
import com.mashy.walkers.ui.ErrorText
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.formatDisplayDate
import com.mashy.walkers.ui.formatDisplayTime
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

// latestMessages returns at most this many; "Load earlier" only makes sense
// when a full page came back (otherwise there is nothing older to load).
private const val CHAT_PAGE_SIZE = 200
private const val CHAT_MAX_LENGTH = 1000

/** One rendered message, local or cloud: the two sources share the list. */
internal data class ChatMsg(
    val key: String,
    val mine: Boolean,
    val senderName: String,
    val text: String,
    val time: Long,
    /** Own-message send state; SENT for other people's. */
    val status: ChatMessageStatus = ChatMessageStatus.SENT
)

private fun MessageEntity.toChatMsg(): ChatMsg = ChatMsg(
    key = "msg-$id",
    mine = sender == "me",
    senderName = sender,
    text = text,
    time = time
)

private fun CloudMessage.toChatMsg(myUid: String?): ChatMsg = ChatMsg(
    key = "cloud-$id",
    mine = senderUid == myUid,
    senderName = senderName,
    text = text,
    time = time,
    // H1: a locally queued write (offline) is ⏳ until the
    // server acknowledges it — never ✓ on cache presence.
    status = ChatMessageMapping.status(
        stored = true,
        inFlight = false,
        failed = false,
        hasPendingWrites = hasPendingWrites
    )
)

internal sealed interface ChatRow {
    data class Day(val date: String) : ChatRow
    data class Msg(val msg: ChatMsg) : ChatRow
}

private fun buildRows(messages: List<ChatMsg>): List<ChatRow> {
    val rows = mutableListOf<ChatRow>()
    var lastDate = ""
    for (m in messages) {
        val d = Dates.dateOf(m.time)
        if (d != lastDate) {
            rows += ChatRow.Day(d)
            lastDate = d
        }
        rows += ChatRow.Msg(m)
    }
    return rows
}

/**
 * Chat with one walker ([isGroup] false) or a group ([isGroup] true).
 * Opens only because the user tapped Message somewhere — this screen never
 * opens anything else on its own.
 *
 * Cloud phase 1: when [chatId] is a Firestore walk-request doc id (a chat
 * opened from an accepted cloud request), messages come from
 * FirestoreRepository.observeMessages and sends go through
 * FirestoreRepository.sendMessage — a message is never shown as sent
 * before Firestore confirms it, and no reply is ever simulated. Local
 * 1:1 chats (seed walkers) and seed groups are read-only history: nobody
 * real is on the other side, so sending is disabled with an honest note
 * instead of sending into the void or faking a reply.
 */
@Composable
fun ChatScreen(
    chatId: String,
    isGroup: Boolean,
    title: String,
    onBack: () -> Unit,
    // R3b pinned card "ابدأ المشي سوا" navigates to Live walk.
    onStartWalk: () -> Unit = {},
    // Pinned accepted card -> consented meetup map.
    onOpenMeetup: (String) -> Unit = {}
) {
    val features = AppContainer.features
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val profile by AppContainer.repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"
    // Cloud identity, collected live (ProfileScreen does the same):
    // a snapshot taken once per composition would keep the signed-in
    // UI (Send enabled) after a sign-out while this chat sits on the
    // back stack. Null when signed out (Buddy gates on sign-in, but a
    // chat can also be reached from elsewhere while signed out).
    val authUser by AppContainer.authRepository.currentUser.collectAsState()
    val myUid = authUser?.uid
    // Name written onto sent cloud messages. A blank profile name never
    // reaches Firestore as a blank — the generic "Walking buddy" label.
    val myName = profile?.name?.takeIf { it.isNotBlank() }
        ?: stringResource(R.string.chat_walker_fallback)
    val firestore = AppContainer.firestoreRepository
    // Direct 1:1 chat from Other walkers: chatId = "direct:<otherUid>".
    val directOtherUid = chatId.removePrefix("direct:")
        .takeIf { chatId.startsWith("direct:") && it.isNotBlank() }

    // Cloud phase 1 — which kind of chat is this? A local 1:1 chat
    // always has a walker row (seed walkers are never deleted) and a
    // local group always has a group row, so a signed-in user opening a
    // chat id that matches neither is in a cloud request chat (chatId is
    // the Firestore request doc id). Signed-out users can only be in
    // local chats: without a uid there is no cloud chat to open. The
    // detection is async (one Room read), so chatKindLoaded gates the
    // input and the content below — before it lands, nothing sends and
    // the spinner shows instead of a wrongly-enabled input.
    // Declared up here, before the send-reconciliation effects below:
    // a lambda can only capture a local declared earlier in the source.
    var isCloudChat by remember(chatId, isGroup) { mutableStateOf(false) }
    var chatKindLoaded by remember(chatId, isGroup) { mutableStateOf(false) }
    // Keyed on myUid too: a sign-out while this chat is on the back
    // stack re-runs detection, so the chat falls back to local
    // read-only instead of keeping the signed-in cloud UI.
    // B1.1 / B1-1: keyed on the profile link too, and a chat is
    // cloud only when the local profile is linked to the signed-in
    // account. While an account switch awaits the user's choice
    // the profile is unlinked but Firebase is signed in as the new
    // account — sending then would publish under the new UID with
    // the previous account's name, so it stays read-only local.
    // Profile not loaded yet fails safe the same way and re-runs
    // when the link state lands.
    val profileFirebaseUid = profile?.firebaseUid ?: ""
    LaunchedEffect(chatId, isGroup, myUid, profileFirebaseUid) {
        if (isGroup) {
            isCloudChat = false
            chatKindLoaded = true
            return@LaunchedEffect
        }
        try {
            val walker = if (directOtherUid != null) null
                else features.getWalker(chatId)
            isCloudChat = walker == null &&
                AccountSwitchPolicy.canUseCloud(profileFirebaseUid, myUid)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // A failed read fails safe: a real cloud chat misread as
            // local is read-only (sending disabled) instead of sending
            // into the void.
            isCloudChat = false
        }
        chatKindLoaded = true
    }

    // Keyed by (chatId, isGroup): when the same composition survives a
    // chat change (e.g. a notification tap while already in a chat reuses
    // the top entry via launchSingleTop), every per-chat value resets
    // instead of leaking the old chat's state into the new one — its
    // messages, its history-exhausted latch, and its reported members.
    var messages by remember(chatId, isGroup) { mutableStateOf<List<MessageEntity>>(emptyList()) }
    // Draft is chat-scoped too: a half-typed message for chat A must not
    // appear in chat B after a switch.
    var input by rememberSaveable(chatId, isGroup) { mutableStateOf("") }
    // Saveable, not plain remember: a "failed" banner set by the
    // rotation-mid-send reconciliation below used to vanish on rotation,
    // so the user never saw that the send had failed.
    var sendError by rememberSaveable(chatId, isGroup) { mutableStateOf("") }
    // In-flight send guard: a double tap must not store the message twice
    // (plus two simulated replies). Saveable, not plain remember: a
    // rotation mid-send used to reset it to false, so a second tap could
    // duplicate the message. (A callback that belonged to the dead
    // composition can never clear the restored flag — see pendingSendText
    // below and the reconciliation in reloadNow.)
    var sending by rememberSaveable(chatId, isGroup) { mutableStateOf(false) }
    // H1 alive flag (BuddyScreen pattern): true while THIS
    // composition's send coroutine runs. Plain remember, not
    // saveable — rotation/process death kills the coroutine, so
    // a restored composition sees false and only then may the
    // reconciliation effects below judge the restored flags.
    // While alive (e.g. offline, write queued for minutes) they
    // must never restore the text, show failure, or clear
    // `sending` under the live write.
    var sendAlive by remember(chatId, isGroup) { mutableStateOf(false) }
    // B-2 (round 15): whether the 1:1 walker of this chat is blocked.
    // Group chats never set it (blocking a member does not block the
    // group). Read live from the DB, not from the members dialog list —
    // the dialog filters blocked walkers out, so it cannot report them.
    // Cloud phase 1: the flag only drives the members dialog's blocked
    // state now — sending is gated on the chat kind (isCloudChat), not
    // on this flag, because legacy chats never send at all.
    var isWalkerBlocked by remember(chatId, isGroup) { mutableStateOf(false) }
    // Text + start time of a send whose callback may belong to a dead
    // composition (rotation mid-send): the new composition reconciles
    // against the loaded messages — a matching own message means the send
    // landed; none after a grace reload means it failed and the text is
    // restored for retry.
    var pendingSendText by rememberSaveable(chatId, isGroup) { mutableStateOf<String?>(null) }
    var pendingSendAt by rememberSaveable(chatId, isGroup) { mutableStateOf(0L) }
    var loadingEarlier by remember(chatId, isGroup) { mutableStateOf(false) }
    var hasMore by remember(chatId, isGroup) { mutableStateOf(false) }
    // Latched once a page comes back short (or empty): history is fully
    // exhausted, so a later send/reply reload — whose latest page is full
    // again — must not resurrect the Load-earlier button for one empty tap.
    // Saveable like earlierPages: plain remember lost the latch on
    // rotation and resurrected "Load earlier" for one empty tap when the
    // total was exactly the fetched limit.
    var historyExhausted by rememberSaveable(chatId, isGroup) { mutableStateOf(false) }
    // A failed Load-earlier page is NOT exhaustion: it is a separate
    // error state with Retry, so a transient failure never latches
    // hasMore = false for the screen's lifetime.
    var earlierError by remember(chatId, isGroup) { mutableStateOf(false) }
    // How many earlier pages were loaded: plain remember would lose the
    // count on rotation, and the restored scroll index would then point
    // into a truncated list (latest 200 only). Persisted, so the first
    // load after rotation fetches the same depth again (see reloadNow).
    var earlierPages by rememberSaveable(chatId, isGroup) { mutableStateOf(0) }
    var loading by remember(chatId, isGroup) { mutableStateOf(true) }
    var loadError by remember(chatId, isGroup) { mutableStateOf("") }
    var showMembers by rememberSaveable(chatId, isGroup) { mutableStateOf(false) }
    var members by remember(chatId, isGroup) { mutableStateOf<List<WalkerEntity>>(emptyList()) }
    // Members load state: loading / empty / error are distinct — the dialog
    // used to show "No members" while loading AND on load failure.
    var membersLoading by remember(chatId, isGroup) { mutableStateOf(false) }
    var membersError by remember(chatId, isGroup) { mutableStateOf(false) }
    var membersRetryNonce by remember(chatId, isGroup) { mutableStateOf(0) }
    var memberNotice by rememberSaveable(chatId, isGroup) { mutableStateOf("") }
    // A block/report that failed (not cancelled): shown in the dialog so
    // the tap is never silently a no-op — the member stays listed and the
    // user can retry. Cleared when the dialog reopens or an action
    // succeeds.
    var memberActionError by rememberSaveable(chatId, isGroup) { mutableStateOf(false) }
    // Members already reported this session — a second tap must not stack
    // another identical report row. Saveable list form (a Set is not
    // Bundle-saveable): plain remember lost the list on rotation, so a
    // re-report after rotation stored a duplicate report row. Same
    // pattern as BuddyScreen's blockedIdList.
    var reportedIdList by rememberSaveable(chatId, isGroup) { mutableStateOf(listOf<String>()) }
    // Plain derived value (recomputed on every recomposition): a local
    // property cannot have a custom getter in Kotlin — `val x get() = ...`
    // inside a function body is a compile error ("Unexpected tokens" at
    // `get`), which broke the CI builds for commits a7261533 and 0b9e3a35.
    val reportedIds: Set<String> = reportedIdList.toSet()
    // Keyed by (chatId, isGroup) like the rest: a reused composition
    // must not hand the new chat the old chat's scroll index.
    // rememberSaveable (not plain remember) with LazyListState.Saver,
    // so rotation / activity recreation restores the scroll position
    // instead of yanking the user back to the newest message.
    val listState = rememberSaveable(chatId, isGroup, saver = LazyListState.Saver) { LazyListState() }

    // Live cloud messages: null = not loaded yet (distinct from a
    // genuinely empty chat). A Firestore failure surfaces as a visible
    // error, never propagates out of LaunchedEffect and crashes the app.
    // The observer emits Result: on failure the last-good list stays
    // on screen and only the error flag is set.
    var cloudMessages by remember(chatId, isGroup) { mutableStateOf<List<CloudMessage>?>(null) }
    var cloudLoadError by remember(chatId, isGroup) { mutableStateOf(false) }
    var cloudRetryNonce by remember(chatId, isGroup) { mutableStateOf(0) }
    // R3b: pinned walk card + header menu + failed-message retry.
    var cloudRequest by remember(chatId, isGroup) {
        mutableStateOf<CloudWalkRequest?>(null)
    }
    var failedText by rememberSaveable(chatId, isGroup) {
        mutableStateOf<String?>(null)
    }
    var showBlockConfirm by rememberSaveable(chatId, isGroup) {
        mutableStateOf(false)
    }
    var showEndConfirm by rememberSaveable(chatId, isGroup) {
        mutableStateOf(false)
    }
    var cloudReported by rememberSaveable(chatId, isGroup) {
        mutableStateOf(false)
    }
    var showReportReasons by rememberSaveable(chatId, isGroup) {
        mutableStateOf(false)
    }
    var reportBusy by remember { mutableStateOf(false) }
    // M6 pinned-card actions: in-flight start guard (saveable +
    // alive flag + grace-clear, Buddy pattern), honest errors
    // with their own copy — never message-send copy.
    var startingTogether by rememberSaveable(chatId, isGroup) {
        mutableStateOf(false)
    }
    var startAlive by remember(chatId, isGroup) {
        mutableStateOf(false)
    }
    var startError by rememberSaveable(chatId, isGroup) {
        mutableStateOf("")
    }
    var endError by rememberSaveable(chatId, isGroup) {
        mutableStateOf(false)
    }
    // Pinned card/menu source state: error/loaded are distinct
    // from "request gone" — absence is never silent.
    var cloudRequestLoaded by remember(chatId, isGroup) {
        mutableStateOf(false)
    }
    var cloudRequestError by remember(chatId, isGroup) {
        mutableStateOf(false)
    }
    var cloudRequestRetryNonce by remember(chatId, isGroup) {
        mutableStateOf(0)
    }
    LaunchedEffect(startingTogether) {
        if (startingTogether) {
            delay(8000)
            if (startingTogether && !startAlive) {
                startingTogether = false
            }
        }
    }
    LaunchedEffect(startError, endError) {
        if (startError.isNotBlank() || endError) {
            delay(8000)
            startError = ""
            endError = false
        }
    }
    // Report/block confirmation visible outside the members
    // dialog too (cloud report happens from the header menu).
    LaunchedEffect(memberNotice) {
        if (memberNotice.isNotBlank() && !showMembers) {
            delay(8000)
            memberNotice = ""
        }
    }
    LaunchedEffect(
        chatId, isGroup, isCloudChat, myUid, cloudRequestRetryNonce
    ) {
        val uid = myUid
        if (!isCloudChat || uid == null || directOtherUid != null) {
            return@LaunchedEffect
        }
        try {
            firestore.observeMyRequests(uid).collect { result ->
                result.onSuccess { requests ->
                    cloudRequest = requests.firstOrNull { it.id == chatId }
                    cloudRequestLoaded = true
                    cloudRequestError = false
                }.onFailure {
                    cloudRequestError = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            cloudRequestError = true
        }
    }
    // Only a real other party: I must be a participant and
    // their uid must be non-blank — a blank creatorUid (or a
    // request I do not take part in) must never expose
    // Block/Report/Start against "" or a stranger.
    val otherUid = directOtherUid ?: cloudRequest?.let { req ->
        when {
            myUid == null -> null
            req.creatorUid == myUid ->
                req.accepterUid.takeIf { it.isNotBlank() }
            req.accepterUid == myUid ->
                req.creatorUid.takeIf { it.isNotBlank() }
            else -> null
        }
    }
    LaunchedEffect(chatId, isGroup, isCloudChat, cloudRetryNonce, myUid) {
        if (!isCloudChat) return@LaunchedEffect
        try {
            val flow = if (directOtherUid != null && myUid != null) {
                firestore.observeDirectMessages(myUid, directOtherUid)
            } else {
                firestore.observeMessages(chatId)
            }
            flow.collect { result ->
                result.onSuccess {
                    cloudMessages = it
                    cloudLoadError = false
                    if (directOtherUid != null && myUid != null) {
                        scope.launch {
                            try {
                                firestore.markDirectChatRead(
                                    myUid, directOtherUid
                                )
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Unread dot may stay; chat itself
                                // is already loaded honestly.
                            }
                        }
                    }
                }.onFailure {
                    cloudLoadError = true
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            cloudLoadError = true
        }
    }

    // The rendered list: cloud messages for a cloud chat, the local
    // messages state for a legacy chat. Both map to ChatMsg, so the one
    // LazyColumn below serves both.
    val cloudChatMsgs = remember(cloudMessages, myUid) {
        cloudMessages?.map { it.toChatMsg(myUid) } ?: emptyList()
    }
    val localChatMsgs = remember(messages) { messages.map { it.toChatMsg() } }
    val displayMsgs = if (isCloudChat) cloudChatMsgs else localChatMsgs
    val rows = remember(displayMsgs) { buildRows(displayMsgs) }

    suspend fun reloadNow() {
        loading = true
        try {
            // Fetch the same depth the user had loaded: the latest page
            // plus one page per earlier page, so after a rotation the
            // restored scroll index points at the same message instead of
            // into a truncated latest-200 list. The short-page check below
            // is against this same limit, so hasMore stays correct.
            val limit = CHAT_PAGE_SIZE * (1 + earlierPages)
            val latest = features.latestMessages(chatId, isGroup, limit)
            // An empty latest page means the table holds nothing for
            // this chat (e.g. cleared mid-session by a backup restore):
            // clear the in-memory list instead of merging, or the merge
            // below keeps every stale message (oldestLatest is
            // Long.MAX_VALUE when latest is empty, so the filter keeps
            // all of them). Unless a send is in flight — its message may
            // simply not be stored yet, and clearing here would drop the
            // pending reconciliation's evidence.
            if (latest.isEmpty()) {
                if (!sending) messages = emptyList()
            } else {
                // Merge, never replace: earlier pages the user already
                // loaded (older than the newest page) are kept, so a
                // send/reply reload never wipes them back to the latest
                // 200 only. distinctBy guards against overlap. On a
                // chat change the keyed state above starts empty, so
                // this first reload is a replace in effect — no old
                // chat's messages can survive into the new chat.
                val oldestLatest = latest.minOfOrNull { it.id } ?: Long.MAX_VALUE
                messages = (messages.filter { it.id < oldestLatest } + latest)
                    .distinctBy { it.id }.sortedBy { it.id }
            }
            // A short latest page means there is no older history at
            // all; latch it, so hasMore can never come back on a
            // later reload once history is exhausted.
            if (latest.size < limit) historyExhausted = true
            hasMore = !historyExhausted && latest.size >= limit
            loadError = ""
            // Rotation-mid-send reconciliation: the send's callback
            // belonged to the dead composition, so nothing cleared the
            // restored `sending` flag — but the sent message is in the
            // database now, and this reload just read it. A matching own
            // message (same text, stored at/after the send started) means
            // the send landed: clear the flag here, in state the new
            // composition reads.
            val pending = pendingSendText
            if (sending && pending != null && !sendAlive) {
                val landed = messages.any { it.sender == "me" && it.text == pending && it.time >= pendingSendAt }
                if (landed) {
                    pendingSendText = null
                    sending = false
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            loadError = "failed"
        } finally {
            loading = false
        }
    }

    fun reload() {
        scope.launch { reloadNow() }
    }

    // One Load-earlier page. A failure is reported through earlierError
    // and retried from the same button — it never sets
    // historyExhausted, so a transient error cannot hide the button
    // for the rest of the screen's lifetime. Only a genuinely empty
    // page (or a short one) latches exhaustion.
    fun loadEarlier() {
        scope.launch {
            loadingEarlier = true
            earlierError = false
            try {
                val firstId = messages.firstOrNull()?.id ?: 0L
                val older = try {
                    features.earlierMessages(chatId, isGroup, firstId)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    null
                }
                if (older == null) {
                    earlierError = true
                } else if (older.isEmpty()) {
                    historyExhausted = true
                    hasMore = false
                } else {
                    // A short page means there is
                    // nothing more to load — hide
                    // the button instead of wasting
                    // a tap on an empty page, and
                    // latch exhaustion so a later
                    // reload never brings it back.
                    val hadButton = hasMore
                    if (older.size < CHAT_PAGE_SIZE) historyExhausted = true
                    hasMore = !historyExhausted && older.size >= CHAT_PAGE_SIZE
                    // Remember the depth: after a rotation reloadNow
                    // fetches this many pages again, so the restored
                    // scroll index points at the same message.
                    earlierPages++
                    // Re-read the row count HERE, after the fetch: a
                    // concurrent reload() can change `messages` mid-flight,
                    // so a count captured before the await can overcount
                    // and the re-anchor overshoots. Both sizes are derived
                    // from the same post-fetch snapshot.
                    val currentMessages = messages
                    val newMessages = (older + currentMessages).distinctBy { it.id }
                    // distinctBy: a reply/send may trigger reload() while
                    // this page is in flight, so `older` can overlap
                    // messages already loaded — without it the stale
                    // firstId above would re-prepend duplicates.
                    val addedRows = buildRows(newMessages.map { it.toChatMsg() }).size - buildRows(currentMessages.map { it.toChatMsg() }).size
                    messages = newMessages
                    // Re-read the viewport anchor HERE, at scroll time:
                    // the user may have scrolled during the load, so the
                    // values captured before suspending would be stale
                    // and the viewport would jump on completion. The
                    // state write above has not recomposed yet, so these
                    // still describe the pre-load list the user is
                    // looking at.
                    val firstVisible = listState.firstVisibleItemIndex
                    val firstOffset = listState.firstVisibleItemScrollOffset
                    // Keep the viewport anchored on
                    // the same message it was on.
                    // When the button disappears
                    // (short page), the button item
                    // itself is removed, shifting
                    // every row up by 1 — subtract
                    // it or the anchor lands one
                    // message too low. And when the
                    // button itself was the first
                    // visible item (firstVisible ==
                    // 0, the normal tap case), the
                    // previous first message is row
                    // 0 at list index 1 — anchoring
                    // on index 0 would land one row
                    // above that message. The
                    // button's own scroll offset
                    // must not be reused for the
                    // message row: when the button
                    // was first visible, the message
                    // row sat just below it, so its
                    // offset is 0. But index 0 is
                    // the button ONLY when the button
                    // row actually existed (hadButton,
                    // read after the fetch): if a
                    // concurrent reload already
                    // removed it, index 0 is a
                    // message and the anchor must
                    // stay on firstVisible itself.
                    val anchorIndex = if (firstVisible == 0 && hadButton) 1 else firstVisible
                    val shift = addedRows - (if (hadButton && !hasMore) 1 else 0)
                    val anchorOffset = if (firstVisible == 0 && hadButton) 0 else firstOffset
                    listState.scrollToItem(anchorIndex + shift, anchorOffset)
                }
            } finally {
                // A rethrown CancellationException must still clear the
                // in-flight flag, or the Load-earlier button stays
                // disabled for the rest of the screen's lifetime.
                loadingEarlier = false
            }
        }
    }

    LaunchedEffect(chatId, isGroup) { reload() }

    // Rotation-mid-send, failure half of the reconciliation: the success
    // half runs inside reloadNow (local chats — a matching own message
    // clears the flag) or the live cloud flow (cloud chats — the branch
    // below checks cloudMessages for the pending text). If the send's
    // callback belonged to the dead composition and
    // no matching message ever lands, nothing would clear `sending` or
    // restore the text — so after a grace period this reloads once more
    // and, if the message is still absent, treats the send as failed:
    // the text is restored for retry and the error shown. In the normal
    // path the callback clears `sending` first and this effect restarts
    // with sending == false, so it never fires. (While this waits, the
    // input stays enabled — only the Send button is disabled — so the
    // user may type a new draft; a restore below must not overwrite it,
    // and no second tap can duplicate the message while `sending`.)
    LaunchedEffect(sending, pendingSendText, chatKindLoaded) {
        // Keyed on chatKindLoaded too: after a rotation the chat-kind
        // detection has not landed yet (isCloudChat is still false),
        // and the local branch below would wrongly fail a cloud send
        // by looking for it in the local table. Until detection
        // lands, wait — the effect restarts when it does.
        if (!chatKindLoaded) return@LaunchedEffect
        if (!sending) return@LaunchedEffect
        val pending = pendingSendText ?: return@LaunchedEffect
        delay(2500)
        // H1: a live send coroutine owns the outcome.
        if (sendAlive) return@LaunchedEffect
        if (isCloudChat) {
            // Cloud reconciliation: the send's callback belonged to
            // the dead composition, but the message arrives via the
            // live observeMessages flow. A matching own message means
            // the send landed — clear the flag. Absent after the
            // grace period proves nothing yet (the write may still
            // be in flight over the network), so failure is left to
            // the 8 s stale-clear below, never failed here.
            if (sending && pendingSendText == pending) {
                val landed = cloudMessages?.any { it.senderUid == myUid && it.text == pending && it.time >= pendingSendAt } == true
                if (landed) {
                    pendingSendText = null
                    sending = false
                }
            }
            return@LaunchedEffect
        }
        reloadNow()
        if (sending && pendingSendText == pending) {
            val landed = messages.any { it.sender == "me" && it.text == pending && it.time >= pendingSendAt }
            if (!landed) {
                // Idempotency guard: a slow DB insert can land after
                // the reload above read, so "absent" there does not
                // prove the send failed — restoring the text and then
                // having the insert land would let the user re-send a
                // duplicate. Re-read the DB immediately before
                // restoring, and only restore if the message is still
                // absent (reloadNow's own reconciliation also clears
                // `sending` if it landed, so the guard below then
                // skips the restore entirely).
                reloadNow()
                if (sending && pendingSendText == pending) {
                    val stillAbsent = messages.none { it.sender == "me" && it.text == pending && it.time >= pendingSendAt }
                    if (stillAbsent) {
                        // Restore only into an empty input: the field
                        // stays enabled while sending, so the user may
                        // have typed a new draft during the grace
                        // window — that draft must survive. The pending
                        // text is then unrecoverable for retry; the
                        // failure is still shown below.
                        if (input.isEmpty()) input = pending
                        sendError = "failed"
                        pendingSendText = null
                        sending = false
                    }
                }
            }
        }
    }

    // Stale-clear for a restored sending flag: the grace effect above
    // returns early when pendingSendText is null, so a state restored as
    // sending=true, pendingSendText=null would otherwise leave Send
    // disabled for the rest of the chat visit with no recovery except
    // leaving. Same 8 s stale-clear BuddyScreen uses for
    // sending/publishing/ratingBusy. In the normal path the send
    // callback clears `sending` first and this never fires. When it
    // does fire, the send never resolved, so it is a failure, not a
    // silent clear: the pending text (if any) is restored into the
    // input for retry — only if the input is still empty, so a draft
    // typed meanwhile survives — and the send error is shown — after one last
    // re-read, so a slow insert that landed after the grace reloads
    // does not get restored and re-sent as a duplicate.
    LaunchedEffect(sending, chatKindLoaded) {
        // Same chatKindLoaded guard as the 2.5 s effect above: a
        // restored sending=true must never be failed by a local-table
        // re-read before the chat kind is known.
        if (!chatKindLoaded) return@LaunchedEffect
        if (sending) {
            delay(8000)
            if (!sending) return@LaunchedEffect
            // H1: never judge a send whose coroutine is alive in
            // this composition (offline queue can outlive 8 s by
            // far). Only orphaned restored state is reconciled.
            if (sendAlive) return@LaunchedEffect
            if (isCloudChat) {
                // Cloud stale-clear: a matching own message in the
                // live flow means the send landed — clear the flag.
                // Otherwise, after one last re-read (a slow listener
                // delivery can land after the first check, and
                // restoring then would let the user re-send a
                // duplicate), fail visibly and restore the text.
                // The re-read is cloudMessages itself: the live
                // Result-based observeMessages flow's latest success
                // emission, so a listener failure keeps the last-good
                // list instead of clearing it.
                val cloudPending = pendingSendText
                if (cloudPending != null) {
                    val landed = cloudMessages?.any { it.senderUid == myUid && it.text == cloudPending && it.time >= pendingSendAt } == true
                    if (landed) {
                        pendingSendText = null
                    } else {
                        delay(1000)
                        val stillAbsent = cloudMessages?.any { it.senderUid == myUid && it.text == cloudPending && it.time >= pendingSendAt } != true
                        if (stillAbsent && sending && pendingSendText == cloudPending) {
                            if (input.isEmpty()) input = cloudPending
                            sendError = "failed"
                            pendingSendText = null
                        }
                    }
                } else {
                    // No text survived to restore: at least show the
                    // failure instead of clearing silently.
                    sendError = "failed"
                }
                sending = false
                return@LaunchedEffect
            }
            val pending = pendingSendText
            if (pending != null) {
                reloadNow()
                if (sending && pendingSendText == pending) {
                    val landed = messages.any { it.sender == "me" && it.text == pending && it.time >= pendingSendAt }
                    if (!landed) {
                        // Same guard as the 2.5 s grace effect above:
                        // restore only into an empty input, so a draft
                        // typed during the 8 s window survives. The
                        // failure is still shown below.
                        if (input.isEmpty()) input = pending
                        sendError = "failed"
                        pendingSendText = null
                    }
                }
            } else {
                // No text survived to restore (the input was already
                // cleared at send time and nothing kept a copy): at
                // least show the failure instead of clearing silently.
                sendError = "failed"
            }
            sending = false
        }
    }

    // Track whether the user is at the bottom. Auto-scroll happens only
    // when they are (or on first load) — prepending older messages must
    // never yank the list to the newest message.
    // Keyed by (chatId, isGroup): a stale false from the old chat would
    // suppress the new chat's first-load auto-scroll to the bottom.
    // rememberSaveable, not plain remember: after rotation the list
    // restores scrolled-up as false, so the LaunchedEffect(messages.size)
    // auto-scroll does not fire on the restore load and yank the user to
    // the bottom while they were reading older messages. (At the bottom
    // it restores true, and scrolling there is correct.)
    var atBottom by rememberSaveable(chatId, isGroup) { mutableStateOf(true) }
    LaunchedEffect(listState) {
        snapshotFlow {
            listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index to
                listState.layoutInfo.totalItemsCount
        }.collect { (last, total) ->
            atBottom = total == 0 || last == total - 1
        }
    }
    LaunchedEffect(rows.size) {
        if (rows.isNotEmpty() && atBottom) {
            listState.scrollToItem(rows.size - 1)
        }
    }

    LaunchedEffect(showMembers, membersRetryNonce, isCloudChat) {
        if (showMembers) {
            memberNotice = ""
            memberActionError = false
            if (isCloudChat) {
                // No local roster exists for a cloud request chat: the
                // dialog below shows the partner (the chat title) with
                // no block/report actions, instead of loading a local
                // list that can only come back empty.
                membersLoading = false
                membersError = false
                members = emptyList()
                return@LaunchedEffect
            }
            membersLoading = true
            membersError = false
            try {
                // A2-10: a 1:1 chat has one member — the walker
                // itself — so the same block/report dialog works
                // for it. A blocked walker is filtered out, like
                // groupMembers filters blocked roster members.
                members = if (isGroup) {
                    features.groupMembers(chatId)
                } else {
                    val walker = features.getWalker(chatId)
                    if (walker == null || features.isBlocked(walker.id)) emptyList() else listOf(walker)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                membersError = true
            } finally {
                membersLoading = false
            }
        }
    }

    // B-2 (round 15): refresh the blocked flag on chat change and
    // whenever the members dialog opens or closes — blocking happens
    // in that dialog, and unblocking happens in Profile, so the flag
    // must be re-read when returning to this chat, not only at first
    // composition. A load failure leaves the last value in place.
    LaunchedEffect(chatId, isGroup, showMembers) {
        if (isGroup) {
            isWalkerBlocked = false
            return@LaunchedEffect
        }
        try {
            isWalkerBlocked = features.isBlocked(chatId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }
    }

    // L-8 (round 16): same ON_RESUME re-read BuddyScreen uses — the
    // effect above only re-reads on chat change / dialog open-close, so
    // a Profile unblock while this screen is in the back stack would
    // leave a stale-true flag (and a disabled Send) after returning.
    // Unreachable today (no Profile deep link from Chat), but one nav
    // change away. A load failure leaves the last value in place.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            if (isGroup) return@launch
            try {
                isWalkerBlocked = features.isBlocked(chatId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }

    // BZ2 blocked-chat gate: other party in my local block
    // list locks the chat (no composer), including direct /
    // deep-link entry. Re-read when the partner resolves and
    // on resume (unblock happens in Profile). The reverse
    // direction is rules-enforced on send (their block list
    // is owner-only and unreadable here by design).
    // Tri-state: null = not known yet. The composer stays
    // disabled until the block read resolves, so a blocked
    // partner's chat never briefly offers a live composer
    // (deep-link entry included); reset on partner change.
    var otherBlocked by remember(chatId, isGroup) {
        mutableStateOf<Boolean?>(null)
    }
    LaunchedEffect(otherUid) {
        val target = otherUid
        otherBlocked = null
        otherBlocked = if (target.isNullOrBlank()) {
            false
        } else {
            try {
                features.isBlocked(target)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }
    }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val target = otherUid
        if (!target.isNullOrBlank()) {
            scope.launch {
                try {
                    otherBlocked = features.isBlocked(target)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                }
            }
        }
    }
    val blockedChat = isCloudChat && otherBlocked == true &&
        BuddyViewModel.isChatLocked(
            otherUid,
            otherUid?.let { setOf(it) } ?: emptySet()
        )
    // Finished/cancelled/expired walk chat: read-only. The walk
    // is over, so no composer — direct chats (no request) and
    // open/accepted walks are unaffected.
    val finishedChat = isCloudChat && directOtherUid == null &&
        cloudRequest?.status in setOf(
            RequestStatus.COMPLETED.name,
            RequestStatus.CANCELLED.name,
            RequestStatus.EXPIRED.name
        )
    // Walk chat before accept: messaging opens only once the
    // walk is accepted (an OPEN request has no partner yet, or
    // the other side has not agreed to talk).
    val notAcceptedYet = isCloudChat && directOtherUid == null &&
        cloudRequest?.status == RequestStatus.OPEN.name
    // Opening a walk chat marks it read (unread dot/badge).
    LaunchedEffect(cloudMessages, myUid, directOtherUid) {
        val uid = myUid ?: return@LaunchedEffect
        if (directOtherUid != null) return@LaunchedEffect
        val lastTime = cloudMessages?.maxOfOrNull { it.time }
            ?: return@LaunchedEffect
        WalkChatReadStore.markRead(context, uid, chatId, lastTime)
    }
    // BZ2 private match info for the pinned card.
    val matchInfo = rememberMatchInfo(
        chatId,
        enabled = isCloudChat && cloudRequest != null
    )
    val matchLine = cloudRequest?.let { req ->
        BuddyViewModel.acceptedMatchLine(req, myUid ?: "", matchInfo)
    }

    // R3b: one send path for the Send button and the failed
    // bubble's إعادة. Pending bubble shows while the write is
    // in flight (offline = queued ⏳); failure keeps the text
    // in a failed bubble with retry, never faked as sent.
    fun sendChatText(rawText: String) {
        if (sending || !isCloudChat || blockedChat ||
            finishedChat || notAcceptedYet ||
            otherBlocked != false
        ) return
        val uid = myUid
        if (uid == null || !AccountSwitchPolicy.canUseCloud(profileFirebaseUid, uid)) {
            if (rawText.isNotBlank()) { failedText = rawText.trim(); sendError = "failed" }
            return
        }
        val text = rawText.trim()
        if (text.isBlank()) {
            sendError = "blank"
            return
        }
        sending = true
        sendAlive = true
        sendError = ""
        failedText = null
        if (input.trim() == text) input = ""
        pendingSendText = text
        pendingSendAt = System.currentTimeMillis()
        scope.launch {
            try {
                // Re-check the block list at send time: a block
                // made after this screen opened (or whose mirror
                // is still queued) must still stop the send.
                val target = otherUid
                if (!target.isNullOrBlank() &&
                    features.isBlocked(target)
                ) {
                    otherBlocked = true
                    pendingSendText = null
                    failedText = text
                    sendError = "failed"
                    return@launch
                }
                val messageId = if (directOtherUid != null) {
                    firestore.sendDirectMessage(
                        uid, directOtherUid, myName, text
                    )
                } else {
                    firestore.sendMessage(chatId, uid, myName, text)
                }
                if (messageId.isBlank()) {
                    pendingSendText = null
                    failedText = text
                    sendError = "failed"
                } else {
                    if (directOtherUid != null) {
                        PushNotifier.directMessageSent(
                            firestore.directChatId(uid, directOtherUid),
                            messageId,
                            uid
                        )
                    } else {
                        PushNotifier.messageSent(chatId, messageId, uid)
                    }
                    pendingSendText = null
                    failedText = null
                    if (input == text) input = ""
                    sendError = ""
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pendingSendText = null
                failedText = text
                sendError = "failed"
            } finally {
                sending = false
                // Cleared last: reconciliation effects see
                // sending=false first and never judge a send
                // that just resolved.
                sendAlive = false
            }
        }
    }

    // R3b.1: stateless ChatContent; this wrapper owns the
    // streams, guards and dialogs.
    val pendingRepresented = pendingSendText != null &&
        ChatMessageMapping.isPendingRepresented(
            pendingSendText!!,
            pendingSendAt,
            (cloudMessages ?: emptyList())
                .filter { it.senderUid == myUid }
                .map { it.text to it.time }
        )
    ChatContent(
        state = ChatContentState(
            title = title,
            arabic = arabic == true,
            showMembersButton = isGroup,
            showMenu = isCloudChat && !otherUid.isNullOrBlank(),
            reportEnabled = !cloudReported,
            memberNoticeText = if (
                memberNotice.isNotBlank() && !showMembers
            ) {
                when {
                    memberNotice.startsWith("block:") -> stringResource(
                        R.string.chat_member_blocked,
                        memberNotice.removePrefix("block:")
                    )
                    memberNotice.startsWith("report:") -> stringResource(
                        R.string.chat_reported,
                        memberNotice.removePrefix("report:")
                    )
                    else -> memberNotice
                }
            } else {
                null
            },
            memberActionError = memberActionError && !showMembers,
            pinnedRequest = if (isCloudChat) cloudRequest else null,
            pinnedError = isCloudChat && directOtherUid == null &&
                cloudRequest == null && cloudRequestError,
            pinnedUnavailable = isCloudChat && directOtherUid == null &&
                cloudRequest == null && cloudRequestLoaded &&
                !cloudRequestError,
            matchLine = matchLine,
            viewerIsCreator = !myUid.isNullOrBlank() &&
                cloudRequest?.creatorUid == myUid,
            blockedChat = blockedChat,
            finishedChat = finishedChat,
            notAcceptedYet = notAcceptedYet,
            startEnabled = !startingTogether,
            startError = startError,
            endError = endError,
            bodyState = when {
                !chatKindLoaded -> ChatBodyState.LOADING_KIND
                isCloudChat && cloudLoadError &&
                    cloudMessages.isNullOrEmpty() ->
                    ChatBodyState.CLOUD_ERROR
                isCloudChat && cloudMessages == null ->
                    ChatBodyState.CLOUD_LOADING
                isCloudChat && cloudMessages!!.isEmpty() &&
                    pendingSendText == null && failedText == null ->
                    ChatBodyState.CLOUD_EMPTY
                !isCloudChat && loading && messages.isEmpty() ->
                    ChatBodyState.LOCAL_LOADING
                !isCloudChat && messages.isEmpty() &&
                    loadError.isNotBlank() ->
                    ChatBodyState.LOCAL_ERROR
                !isCloudChat && messages.isEmpty() ->
                    ChatBodyState.LOCAL_EMPTY
                else -> ChatBodyState.LIST
            },
            rows = rows,
            hasMore = hasMore,
            earlierError = earlierError,
            loadingEarlier = loadingEarlier,
            pendingText = if (
                isCloudChat && sending && !pendingRepresented
            ) {
                pendingSendText
            } else {
                null
            },
            failedText = if (isCloudChat && !sending) {
                failedText
            } else {
                null
            },
            loadErrorBanner = loadError.isNotBlank() &&
                messages.isNotEmpty(),
            cloudLoadErrorBanner = isCloudChat && cloudLoadError &&
                cloudMessages?.isNotEmpty() == true,
            sendError = sendError,
            readOnlyNote = chatKindLoaded && !isCloudChat,
            input = input,
            composerEnabled = chatKindLoaded && isCloudChat &&
                !blockedChat && !finishedChat &&
                !notAcceptedYet &&
                otherBlocked == false,
            showKindSpinner = !isGroup && !chatKindLoaded,
            sendEnabled = !sending && chatKindLoaded &&
                isCloudChat && !blockedChat && !finishedChat &&
                !notAcceptedYet &&
                otherBlocked == false
        ),
        callbacks = ChatContentCallbacks(
            onBack = onBack,
            onShowMembers = { showMembers = true },
            onBlockRequest = { showBlockConfirm = true },
            onReport = {
                if (otherUid.isNullOrBlank() || myUid == null) {
                    memberActionError = true
                } else {
                    showReportReasons = true
                }
            },
            onPinnedRetry = { cloudRequestRetryNonce++ },
            onStartTogether = {
                val partner = otherUid
                val req = cloudRequest
                if (req != null && StartTogetherPolicy.gate(
                        kind = req.kind,
                        plannedAtMs = req.plannedAt,
                        durationMin = req.durationMin,
                        nowMs = System.currentTimeMillis()
                    ) != StartTogetherPolicy.Gate.OK
                ) {
                    // Too early/late for a planned walk: the card
                    // explains why; never start it anyway.
                } else if (partner == null) {
                    startError = "failed"
                } else if (!startingTogether) {
                    startingTogether = true
                    startAlive = true
                    startError = ""
                    scope.launch {
                        try {
                            val session = AppContainer.repository
                                .startLiveWalk(
                                    WalkKind.BUDDY, partner, null
                                )
                            if (session.buddyId != partner ||
                                session.requestId != null
                            ) {
                                startError = "busy"
                            } else {
                                context.getSharedPreferences(
                                    BUDDY_PREFS_NAME,
                                    android.content.Context.MODE_PRIVATE
                                ).edit()
                                    .putString(
                                        KEY_LIVE_CLOUD_REQUEST_ID, chatId
                                    )
                                    .putLong(
                                        KEY_LIVE_CLOUD_REQUEST_STARTED_AT,
                                        session.startedAt
                                    )
                                    .apply()
                                TrackingService.start(
                                    context, liveWalk = true
                                )
                                onStartWalk()
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            startError = "failed"
                        } finally {
                            startingTogether = false
                            startAlive = false
                        }
                    }
                }
            },
            onEndCancelRequest = { showEndConfirm = true },
            onOpenMeetup = {
                if (directOtherUid == null) onOpenMeetup(chatId)
            },
            onCloudRetry = { cloudRetryNonce++ },
            onReload = { reload() },
            onLoadEarlier = { loadEarlier() },
            onRetryFailed = { failedText?.let { sendChatText(it) } },
            onInputChange = {
                input = it.take(CHAT_MAX_LENGTH)
                if (sendError.isNotBlank()) sendError = ""
            },
            onSend = { sendChatText(input) }
        ),
        listState = listState
    )

    if (showReportReasons && !otherUid.isNullOrBlank()) {
        androidx.compose.material3.AlertDialog(
            onDismissRequest = {
                if (!reportBusy) showReportReasons = false
            },
            title = {
                Text(stringResource(R.string.fx_report_reason_title))
            },
            text = {
                Column {
                    listOf(
                        "spam" to R.string.fx_report_spam,
                        "harassment" to R.string.fx_report_harassment,
                        "unsafe" to R.string.fx_report_unsafe,
                        "other" to R.string.fx_report_other
                    ).forEach { (reason, labelRes) ->
                        TextButton(
                            enabled = !reportBusy,
                            onClick = {
                                val target = otherUid
                                val uid = myUid
                                if (target.isNullOrBlank() ||
                                    uid == null
                                ) {
                                    memberActionError = true
                                    showReportReasons = false
                                } else {
                                    reportBusy = true
                                    scope.launch {
                                        try {
                                            val ok = if (
                                                directOtherUid != null
                                            ) {
                                                firestore
                                                    .submitDirectReport(
                                                        uid, target, reason
                                                    )
                                            } else {
                                                firestore.submitReport(
                                                    uid, target,
                                                    chatId, reason
                                                )
                                            }
                                            if (ok) {
                                                cloudReported = true
                                                memberNotice = "report:" +
                                                    title.ifBlank {
                                                        context.getString(
                                                            R.string
                                                                .chat_walker_fallback
                                                        )
                                                    }
                                                showReportReasons = false
                                            } else {
                                                memberActionError = true
                                            }
                                        } catch (
                                            e: CancellationException
                                        ) {
                                            throw e
                                        } catch (_: Exception) {
                                            memberActionError = true
                                        } finally {
                                            reportBusy = false
                                        }
                                    }
                                }
                            }
                        ) {
                            Text(stringResource(labelRes))
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = {
                TextButton(
                    enabled = !reportBusy,
                    onClick = { showReportReasons = false }
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }
    if (showBlockConfirm && !otherUid.isNullOrBlank()) {
        ConfirmSheet(
            title = stringResource(
                R.string.chat_block_confirm_title,
                title.ifBlank {
                    stringResource(R.string.chat_walker_fallback)
                }
            ),
            body = stringResource(R.string.chat_block_confirm_body),
            confirmLabel = stringResource(R.string.buddy_block),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                showBlockConfirm = false
                val target = otherUid
                val uid = myUid
                if (target.isNullOrBlank() || uid == null) {
                    // Never a silent close: without both uids
                    // the block (and its server mirror) cannot
                    // happen, so say so instead of leaving.
                    memberActionError = true
                } else {
                    scope.launch {
                        try {
                            features.blockWalker(target, context)
                            val mirrored = firestore
                                .writeServerBlock(uid, target)
                            if (!mirrored) {
                                firestore.queueServerBlock(
                                    uid, target, true
                                )
                            }
                            // F4: blocking cancels the accepted
                            // walk with this partner, so neither
                            // side is left with a live «مقبول»
                            // walk they cannot cancel. Rules
                            // already allow a participant
                            // ACCEPTED -> CANCELLED (status only).
                            if (directOtherUid == null) {
                                // Blocking ends exact-location
                                // sharing for this request too.
                                firestore.stopLiveLocation(chatId, uid)
                            }
                            if (com.mashy.walkers.data
                                    .BlockCancelPolicy
                                    .cancelOnBlock(cloudRequest?.status)
                            ) {
                                firestore.cancelRequest(chatId, uid)
                            }
                            onBack()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            memberActionError = true
                        }
                    }
                }
            },
            onDismiss = { showBlockConfirm = false }
        )
    }
    if (showEndConfirm) {
        ConfirmSheet(
            title = stringResource(R.string.chat_end_confirm_title),
            body = stringResource(R.string.chat_end_confirm_body),
            confirmLabel = stringResource(R.string.chat_cancel_walk),
            cancelLabel = stringResource(R.string.common_cancel),
            destructive = true,
            onConfirm = {
                showEndConfirm = false
                val uid = myUid
                if (uid == null) {
                    // Never a silent close: no uid, no cancel
                    // — the honest error shows instead.
                    endError = true
                } else {
                    scope.launch {
                        try {
                            val ok = firestore.cancelRequest(chatId, uid)
                            if (ok) onBack() else endError = true
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            endError = true
                        }
                    }
                }
            },
            onDismiss = { showEndConfirm = false }
        )
    }

    // Members / info sheet: real member list with block and report —
    // the group roster for a group chat, the single walker for a
    // 1:1 chat (A2-10).
    if (showMembers) {
        AlertDialog(
            onDismissRequest = { showMembers = false },
            title = {
                FitText(
                    text = stringResource(R.string.chat_members_title),
                    style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                // Scrollable: the list used to be a plain Column, which
                // overflows once a real roster lands (group rosters are
                // restored now, so this is no longer latent).
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    when {
                        membersLoading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(20.dp))
                                FitText(
                                    text = stringResource(R.string.chat_loading)
                                )
                            }
                        }
                        membersError -> {
                            ErrorText(stringResource(R.string.chat_load_error))
                            TextButton(onClick = { membersRetryNonce++ }) {
                                Text(stringResource(R.string.retry))
                            }
                        }
                        // Cloud phase 1: a cloud request chat has one real
                        // partner (the chat title) and no local roster to
                        // list. No block/report actions here yet: blocking
                        // a cloud user from the chat needs their uid, which
                        // the request id alone does not carry — blocking
                        // is available from the Buddy list instead.
                        isCloudChat -> {
                            FitText(
                                text = title.ifBlank { stringResource(R.string.chat_walker_fallback) },
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            Text(
                                text = stringResource(R.string.chat_cloud_member_note),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        // L-4 (round 16): a blocked 1:1 walker is
                        // filtered out of `members`, so the empty list
                        // used to render "No members yet" — with no
                        // unblock affordance or explanation — right
                        // after blocking inside this very dialog. Show
                        // the blocked state instead; the walker is
                        // unblocked in Profile. Nothing is auto-unblocked
                        // or auto-closed here.
                        !isGroup && isWalkerBlocked -> Text(
                            stringResource(R.string.chat_blocked_walker),
                        )
                        members.isEmpty() -> Text(
                            stringResource(R.string.chat_no_members),
                        )
                    }
                    // A failed block/report is visible, never silent: the
                    // member stays listed (the action did not happen) and
                    // the error shows above the list, so the tap can be
                    // retried.
                    if (memberActionError) {
                        ErrorText(stringResource(R.string.chat_action_error))
                    }
                    // The list renders ONLY when it is neither loading nor
                    // failed: previously it rendered unconditionally, so a
                    // stale list showed under the Loading/Error state.
                    // Never for a cloud chat: the cloud branch above shows
                    // the partner instead (members is empty there).
                    if (!membersLoading && !membersError && !isCloudChat) {
                        members.forEach { member ->
                        // The user ("me", appended by groupMembers for
                        // joined groups) is labelled "You" with their
                        // profile name and has no Block/Report actions:
                        // blocking or reporting oneself is meaningless,
                        // and the buttons must never appear on that row.
                        val isMe = member.id == "me"
                        // L-14 follow-up: with a blank profile name the
                        // "me" member's name is already the localised "You"
                        // label — render it bare instead of "You (You)".
                        val youLabel = stringResource(R.string.common_you)
                        // Low 5: a blank walker name (hand-edited backup
                        // restore) must never render as an empty row label
                        // or a nameless block/report notice — fall back to
                        // the localised "Walking buddy" label.
                        val displayName = member.name.takeIf { it.isNotBlank() }
                            ?: stringResource(R.string.chat_walker_fallback)
                        Row(
                            modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            FitText(
                                text = if (isMe) {
                                    if (displayName == youLabel) youLabel
                                    else stringResource(R.string.chat_member_you, displayName)
                                } else displayName,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.bodyMedium
                            )
                            if (!isMe) {
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        features.blockWalker(member.id, context)
                                        members = members.filter { it.id != member.id }
                                        memberActionError = false
                                        memberNotice = "block:$displayName"
                                        // B-2 (round 15): a 1:1 block must
                                        // disable Send at once — the dialog
                                        // sits over the chat, and the user
                                        // must not keep messaging someone
                                        // they just blocked. (The
                                        // LaunchedEffect above re-reads the
                                        // flag when the dialog closes too.)
                                        if (!isGroup && member.id == chatId) isWalkerBlocked = true
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        memberActionError = true
                                    }
                                }
                            }) { Text(stringResource(R.string.buddy_block)) }
                            TextButton(onClick = {
                                scope.launch {
                                    try {
                                        // Recorded in the in-app
                                        // notifications table — a report
                                        // that is stored, not just claimed.
                                        // One report row per member per
                                        // session: a repeat tap shows the
                                        // confirmation again but stores
                                        // nothing more.
                                        if (member.id !in reportedIds) {
                                            features.notify(
                                                "report",
                                                context.getString(R.string.chat_report),
                                                context.getString(R.string.chat_reported, displayName)
                                            )
                                            reportedIdList = reportedIdList + member.id
                                        }
                                        memberActionError = false
                                        memberNotice = "report:$displayName"
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (_: Exception) {
                                        memberActionError = true
                                    }
                                }
                            }) { Text(stringResource(R.string.chat_report)) }
                            }
                        }
                        }
                    }
                    if (memberNotice.isNotBlank()) {
                        Spacer(modifier = Modifier.height(8.dp))
                        // Block and report are separate notices: blocking
                        // used to show the report confirmation text.
                        Text(
                            text = when {
                                memberNotice.startsWith("block:") -> stringResource(
                                    R.string.chat_member_blocked,
                                    memberNotice.removePrefix("block:")
                                )
                                memberNotice.startsWith("report:") -> stringResource(
                                    R.string.chat_reported,
                                    memberNotice.removePrefix("report:")
                                )
                                else -> memberNotice
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showMembers = false }) {
                    Text(stringResource(R.string.close))
                }
            }
        )
    }
}


/** Which body the chat shows; decided by the wrapper. */
internal enum class ChatBodyState {
    LOADING_KIND, CLOUD_ERROR, CLOUD_LOADING, CLOUD_EMPTY,
    LOCAL_LOADING, LOCAL_ERROR, LOCAL_EMPTY, LIST
}

/**
 * R3b.1 stateless chat: real top bar (back + members + ⋮
 * Block/Report), pinned walk card, messages and composer.
 * ChatScreen (wrapper: streams, guards, dialogs) and the
 * screenshot sample both render this — no hand-made header.
 */
internal data class ChatContentState(
    val title: String = "",
    val arabic: Boolean = false,
    val isSample: Boolean = false,
    val showMembersButton: Boolean = false,
    val showMenu: Boolean = false,
    val reportEnabled: Boolean = true,
    val memberNoticeText: String? = null,
    val memberActionError: Boolean = false,
    val pinnedRequest: CloudWalkRequest? = null,
    val pinnedError: Boolean = false,
    val pinnedUnavailable: Boolean = false,
    // BZ2: private match line on the pinned card; null =
    // missing doc, name only.
    val matchLine: BuddyViewModel.Companion.AcceptedMatchLine? = null,
    // BZ2.1: viewer created the pinned request — its district
    // is not repeated on the pinned card.
    val viewerIsCreator: Boolean = false,
    // BZ2: other party is in my block list — locked chat,
    // no composer (deep-link entry included).
    val blockedChat: Boolean = false,
    // Walk finished/cancelled/expired: read-only note, no composer.
    val finishedChat: Boolean = false,
    /** OPEN walk request: messaging opens after accept. */
    val notAcceptedYet: Boolean = false,
    val startEnabled: Boolean = true,
    val startError: String = "",
    val endError: Boolean = false,
    val bodyState: ChatBodyState = ChatBodyState.LIST,
    val rows: List<ChatRow> = emptyList(),
    val hasMore: Boolean = false,
    val earlierError: Boolean = false,
    val loadingEarlier: Boolean = false,
    val pendingText: String? = null,
    val failedText: String? = null,
    val loadErrorBanner: Boolean = false,
    val cloudLoadErrorBanner: Boolean = false,
    val sendError: String = "",
    val readOnlyNote: Boolean = false,
    val input: String = "",
    val composerEnabled: Boolean = true,
    val showKindSpinner: Boolean = false,
    val sendEnabled: Boolean = true
)

internal data class ChatContentCallbacks(
    val onBack: () -> Unit = {},
    val onShowMembers: () -> Unit = {},
    val onBlockRequest: () -> Unit = {},
    val onReport: () -> Unit = {},
    val onPinnedRetry: () -> Unit = {},
    val onStartTogether: () -> Unit = {},
    val onEndCancelRequest: () -> Unit = {},
    val onOpenMeetup: () -> Unit = {},
    val onCloudRetry: () -> Unit = {},
    val onReload: () -> Unit = {},
    val onLoadEarlier: () -> Unit = {},
    val onRetryFailed: () -> Unit = {},
    val onInputChange: (String) -> Unit = {},
    val onSend: () -> Unit = {}
)

@Composable
internal fun ChatContent(
    state: ChatContentState,
    callbacks: ChatContentCallbacks = ChatContentCallbacks(),
    listState: LazyListState = remember { LazyListState() }
) {
    var showChatMenu by remember { mutableStateOf(false) }
    Column(modifier = Modifier.fillMaxSize()) {
        // Header with back. Members info is group-only; 1:1
        // request chats use the menu for block/report.
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = callbacks.onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Column(modifier = Modifier.weight(1f)) {
                // Defect 8: one line (D12) — a long chat title must
                // shrink, never wrap under the Info button.
                FitText(
                    text = state.title.ifBlank { stringResource(R.string.chat_title) },
                    style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
                )
                // Cloud phase 1: the "demo" note is gone — a real chat
                // never labels itself demo, and a legacy chat says so
                // above the input instead (chat_not_real_user).
            }
            if (state.isSample) {
                com.mashy.walkers.ui.design.LabelChip(
                    stringResource(R.string.design_catalog_example)
                )
            }
            if (state.showMembersButton) {
                IconButton(onClick = callbacks.onShowMembers) {
                    Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.chat_members_title))
                }
            }
            if (state.showMenu) {
                Box {
                    IconButton(onClick = { showChatMenu = true }) {
                        Icon(
                            Icons.Filled.MoreVert,
                            contentDescription = stringResource(
                                R.string.chat_menu
                            )
                        )
                    }
                    DropdownMenu(
                        expanded = showChatMenu,
                        onDismissRequest = { showChatMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = {
                                Text(stringResource(R.string.buddy_block))
                            },
                            onClick = {
                                showChatMenu = false
                                callbacks.onBlockRequest()
                            }
                        )
                        DropdownMenuItem(
                            text = {
                                Text(stringResource(R.string.chat_report))
                            },
                            enabled = state.reportEnabled,
                            onClick = {
                                showChatMenu = false
                                callbacks.onReport()
                            }
                        )
                    }
                }
            }
        }

        // Visible report/block confirmation + action error,
        // outside the members dialog (cloud report is here).
        val memberNoticeText = state.memberNoticeText
        if (memberNoticeText != null) {
            Text(
                text = memberNoticeText,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding, vertical = 4.dp
                )
            )
        }
        if (state.memberActionError) {
            ErrorText(
                stringResource(R.string.chat_action_error),
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding
                )
            )
        }

        // R3b pinned walk card (cloud chats): real request
        // details + start together + end/cancel behind confirm.
        // M6: absence on load error / gone request is said
        // plainly with retry, never silently missing.
        val pinned = state.pinnedRequest
        if (state.pinnedError) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(
                    horizontal = MashyScreenSidePadding, vertical = 4.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ErrorText(
                    stringResource(R.string.buddy_load_error),
                    modifier = Modifier.weight(1f)
                )
                TextButton(
                    onClick = callbacks.onPinnedRetry
                ) {
                    Text(stringResource(R.string.retry))
                }
            }
        } else if (state.pinnedUnavailable) {
            Text(
                text = stringResource(R.string.chat_walk_unavailable),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding, vertical = 4.dp
                )
            )
        }
        if (pinned != null) {
            ChatWalkCard(
                request = pinned,
                arabic = state.arabic,
                startEnabled = state.startEnabled &&
                    !state.blockedChat,
                matchLine = state.matchLine,
                viewerIsCreator = state.viewerIsCreator,
                // F4: cancel stays enabled even when blocked —
                // blocking must never trap an accepted walk.
                actionsEnabled = true,
                onStartTogether = callbacks.onStartTogether,
                onEndCancel = callbacks.onEndCancelRequest,
                onOpenMeetup = callbacks.onOpenMeetup
            )
        }
        if (state.startError.isNotBlank()) {
            ErrorText(
                stringResource(
                    if (state.startError == "busy") {
                        R.string.dt2_buddy_walk_busy
                    } else {
                        R.string.dt2_buddy_start_error
                    }
                ),
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding
                )
            )
        }
        if (state.endError) {
            ErrorText(
                stringResource(R.string.dt2_buddy_cancel_error),
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding
                )
            )
        }

        when {
            // Cloud phase 1 branches first, and every local branch
            // below is gated on !isCloudChat: local `messages` is
            // always empty for a cloud chat (reload reads Room by the
            // Firestore doc id, which has no local rows), so an
            // ungated local "no messages" branch would swallow every
            // cloud chat's list. The list branch renders `rows`,
            // which is driven by displayMsgs — cloud messages for a
            // cloud chat, local messages otherwise.
            state.bodyState == ChatBodyState.LOADING_KIND -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        FitText(
                            text = stringResource(R.string.chat_loading)
                        )
                    }
                }
            }
            state.bodyState == ChatBodyState.CLOUD_ERROR -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ErrorText(stringResource(R.string.chat_load_error))
                        TextButton(onClick = callbacks.onCloudRetry) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            }
            state.bodyState == ChatBodyState.CLOUD_LOADING -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        FitText(
                            text = stringResource(R.string.chat_loading)
                        )
                    }
                }
            }
            state.bodyState == ChatBodyState.CLOUD_EMPTY -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.chat_no_messages),
                    )
                }
            }
            state.bodyState == ChatBodyState.LOCAL_LOADING -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        FitText(
                            text = stringResource(R.string.chat_loading)
                        )
                    }
                }
            }
            state.bodyState == ChatBodyState.LOCAL_ERROR -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ErrorText(stringResource(R.string.chat_load_error))
                        TextButton(onClick = callbacks.onReload) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            }
            state.bodyState == ChatBodyState.LOCAL_EMPTY -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.chat_no_messages),
                    )
                }
            }
            else -> {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = MashyScreenSidePadding, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (state.hasMore) {
                        item {
                            if (state.earlierError) {
                                // The last Load-earlier page failed: show
                                // the error with Retry instead of the
                                // button, and keep hasMore true so the
                                // history is not latched as exhausted.
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    ErrorText(stringResource(R.string.chat_load_error))
                                    TextButton(
                                        onClick = callbacks.onLoadEarlier,
                                        enabled = !state.loadingEarlier
                                    ) {
                                        Text(stringResource(R.string.retry))
                                    }
                                }
                            } else {
                                TextButton(
                                    onClick = callbacks.onLoadEarlier,
                                    enabled = !state.loadingEarlier
                                ) {
                                    Text(
                                        if (state.loadingEarlier) stringResource(R.string.chat_loading)
                                        else stringResource(R.string.chat_load_earlier)
                                    )
                                }
                            }
                        }
                    }
                    items(state.rows, key = { row ->
                        when (row) {
                            is ChatRow.Day -> "day-${row.date}"
                            is ChatRow.Msg -> "msg-${row.msg.key}"
                        }
                    }) { row ->
                        when (row) {
                            is ChatRow.Day -> {
                                // Day separator, year included — in a
                                // muted pill, like WhatsApp/Telegram day
                                // separators (defect 8), not bare text.
                                Row(
                                    modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.Center
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surfaceVariant)
                                            .padding(horizontal = 12.dp, vertical = 4.dp)
                                    ) {
                                        Text(
                                            text = formatDisplayDate(row.date, state.arabic),
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            textAlign = TextAlign.Center,
                                            maxLines = 1,
                                            softWrap = false,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            is ChatRow.Msg -> {
                                ChatMessageBubble(
                                    msg = row.msg,
                                    arabic = state.arabic
                                )
                            }
                        }
                    }
                }
            }
        }

        // R3b per-message state: pending (offline queues here)
        // and failed with إعادة, from the real write state.
        // The wrapper decides visibility (H1: a queued write
        // already in the snapshot is not duplicated here).
        val pendingText = state.pendingText
        if (pendingText != null) {
            ChatStatusBubble(
                text = pendingText,
                status = ChatMessageStatus.PENDING,
                onRetry = null
            )
        }
        val failed = state.failedText
        if (failed != null) {
            ChatStatusBubble(
                text = failed,
                status = ChatMessageStatus.FAILED,
                onRetry = callbacks.onRetryFailed
            )
        }
        if (state.loadErrorBanner) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ErrorText(
                    stringResource(R.string.chat_load_error),
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = callbacks.onReload) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
        if (state.cloudLoadErrorBanner) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ErrorText(
                    stringResource(R.string.chat_load_error),
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = callbacks.onCloudRetry) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
        when (state.sendError) {
            "failed" -> ErrorText(stringResource(R.string.chat_send_error), modifier = Modifier.padding(horizontal = MashyScreenSidePadding))
            "blank" -> ErrorText(stringResource(R.string.chat_blank), modifier = Modifier.padding(horizontal = MashyScreenSidePadding))
        }

        // BZ2 blocked / finished / not-yet-accepted walk chat:
        // note, NO composer.
        if (state.blockedChat || state.finishedChat ||
            state.notAcceptedYet
        ) {
            Column(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                FitText(
                    text = stringResource(
                        when {
                            state.blockedChat -> R.string.chat_locked
                            state.notAcceptedYet ->
                                R.string.chat_not_accepted_yet
                            else -> R.string.chat_finished_title
                        }
                    ),
                    style = MaterialTheme.typography.titleMedium
                        .copy(fontWeight = FontWeight.Bold)
                )
                Text(
                    text = stringResource(
                        when {
                            state.blockedChat ->
                                R.string.chat_locked_body
                            state.notAcceptedYet ->
                                R.string.chat_not_accepted_yet
                            else -> R.string.chat_finished_body
                        }
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Spacer(modifier = Modifier.height(4.dp))
            return@Column
        }

        // Input + Send (real composer, also in screenshots).
        // F3: imePadding on the composer ONLY — with adjustResize
        // the message list (weight 1f) shrinks and the top bar +
        // pinned card stay fixed instead of the whole screen
        // panning up under the keyboard.
        Column(
            modifier = Modifier.fillMaxWidth().imePadding()
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            if (state.readOnlyNote) {
                ErrorText(
                    stringResource(R.string.chat_not_real_user),
                    modifier = Modifier.padding(start = 4.dp, bottom = 4.dp)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = state.input,
                    onValueChange = callbacks.onInputChange,
                    label = { Text(stringResource(R.string.chat_type_message)) },
                    modifier = Modifier.weight(1f),
                    enabled = state.composerEnabled,
                    singleLine = false,
                    maxLines = 4
                )
                if (state.showKindSpinner) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp).padding(start = 8.dp))
                }
                IconButton(
                    onClick = callbacks.onSend,
                    enabled = state.sendEnabled
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
                }
            }
            Text(
                text = "${formatNum(state.input.length, state.arabic)} / ${formatNum(CHAT_MAX_LENGTH, state.arabic)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
    }
}

/**
 * One message bubble (production list + screenshot sample —
 * M7). Own messages show ⏳ while the write is unacknowledged
 * and ✓ only after server acknowledgement (H1).
 */
@Composable
internal fun ChatMessageBubble(msg: ChatMsg, arabic: Boolean) {
    val mine = msg.mine
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (mine) Arrangement.End
        else Arrangement.Start
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = if (mine) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                }
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                if (!mine) {
                    FitText(
                        text = msg.senderName.takeIf { it.isNotBlank() }
                            ?: stringResource(
                                R.string.chat_walker_fallback
                            ),
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold)
                    )
                }
                Text(
                    text = msg.text,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Content
                    )
                )
                FitText(
                    text = remember(msg.time, arabic) {
                        val day = Dates.dateOf(msg.time)
                        val time = formatDisplayTime(
                            Dates.timeOfDay(msg.time), arabic
                        )
                        if (day == Dates.today()) time
                        else "${formatDisplayDate(day, arabic)}, $time"
                    },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (mine) {
                    FitText(
                        text = stringResource(
                            if (msg.status ==
                                ChatMessageStatus.PENDING
                            ) {
                                R.string.chat_msg_pending
                            } else {
                                R.string.chat_msg_sent
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme
                            .onSurfaceVariant
                    )
                }
            }
        }
    }
}

/** R3b pinned walk card: time / district / status + actions. */
@Composable
internal fun ChatWalkCard(
    request: CloudWalkRequest,
    arabic: Boolean,
    startEnabled: Boolean = true,
    matchLine: BuddyViewModel.Companion.AcceptedMatchLine? = null,
    viewerIsCreator: Boolean = false,
    actionsEnabled: Boolean = true,
    onStartTogether: () -> Unit = {},
    onEndCancel: () -> Unit = {},
    onOpenMeetup: () -> Unit = {}
) {
    val statusLabel = stringResource(
        when (request.status) {
            RequestStatus.ACCEPTED.name -> R.string.chat_status_accepted
            RequestStatus.COMPLETED.name -> R.string.chat_status_completed
            RequestStatus.CANCELLED.name -> R.string.chat_status_cancelled
            RequestStatus.EXPIRED.name -> R.string.chat_status_expired
            else -> R.string.chat_status_open
        }
    )
    // BZ2.1: the requester's district is not repeated when
    // the viewer is the requester, nor when the match line
    // below already shows it (accepter viewing); otherwise
    // it shows once, unknown labelled honestly.
    val district = if (viewerIsCreator ||
        matchLine?.district != null
    ) {
        null
    } else {
        BuddyViewModel.requestRow(request, 0L).district
            ?: stringResource(R.string.buddy_district_unknown)
    }
    DesignCard(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = MashyScreenSidePadding, vertical = 4.dp)
    ) {
        // D12: date · district · status is a sentence, not a
        // label — it wraps at bodySmall instead of shrinking
        // to fit one line.
        val whenLabel =
            // R3b.1: NOW pinned card shows no date/time.
            if (request.kind == RequestKind.PLANNED.name) {
                formatDisplayDate(request.date, arabic) + " " +
                    formatDisplayTime(request.time, arabic)
            } else {
                nowMetaLine(request.createdAt, "", arabic)
            }
        Text(
            text = if (district != null) {
                stringResource(
                    R.string.chat_walk_details_fmt,
                    whenLabel, district, statusLabel
                )
            } else {
                stringResource(
                    R.string.chat_walk_details_no_district_fmt,
                    whenLabel, statusLabel
                )
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface
        )
        // BZ2.1: "المعادي · حوالي ١٫٥ كم منك" from
        // private/match; the name is the chat title already.
        AcceptedMatchLineText(
            line = matchLine, arabic = arabic,
            includeName = false
        )
        // M1 (REVIEW_589b110): no Start/Cancel actions on a
        // cancelled/completed/expired walk — disabled buttons
        // still invited a tap that started a solo walk.
        if (request.status == RequestStatus.ACCEPTED.name ||
            request.status == RequestStatus.OPEN.name
        ) {
        Spacer(modifier = Modifier.height(8.dp))
        if (request.status == RequestStatus.ACCEPTED.name) {
            Spacer(modifier = Modifier.height(8.dp))
            SecondaryButton(
                text = stringResource(R.string.buddy_meet_on_map),
                onClick = onOpenMeetup,
                enabled = actionsEnabled
            )
        }
        // Planned walks cannot start before their window (a walk
        // planned for tomorrow must not start today from chat).
        val startGate = StartTogetherPolicy.gate(
            kind = request.kind,
            plannedAtMs = request.plannedAt,
            durationMin = request.durationMin,
            nowMs = System.currentTimeMillis()
        )
        if (startGate != StartTogetherPolicy.Gate.OK &&
            request.status == RequestStatus.ACCEPTED.name
        ) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = if (startGate ==
                    StartTogetherPolicy.Gate.TOO_LATE
                ) {
                    stringResource(R.string.start_together_too_late)
                } else {
                    stringResource(
                        R.string.start_together_too_early_fmt,
                        formatDisplayDate(request.date, arabic) + " " +
                            formatDisplayTime(request.time, arabic)
                    )
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(modifier = Modifier.height(8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(modifier = Modifier.weight(1f)) {
                PrimaryButton(
                    text = stringResource(R.string.chat_start_together),
                    onClick = onStartTogether,
                    enabled = startEnabled &&
                        startGate == StartTogetherPolicy.Gate.OK &&
                        request.status ==
                        RequestStatus.ACCEPTED.name
                )
            }
            Box(modifier = Modifier.weight(1f)) {
                SecondaryButton(
                    // R3b.1: label by state, no slash label.
                    // F12: the pinned card is pre-walk, so this
                    // cancels the request — «إلغاء المشية», not
                    // «إنهاء المشية» (ending is the live walk's).
                    text = stringResource(R.string.chat_cancel_walk),
                    onClick = onEndCancel,
                    enabled = actionsEnabled && (request.status ==
                        RequestStatus.ACCEPTED.name ||
                        request.status == RequestStatus.OPEN.name)
                )
            }
        }
        }
    }
}

/** Own-message bubble with real send state (⏳ / ⚠ + إعادة). */
@Composable
internal fun ChatStatusBubble(
    text: String,
    status: ChatMessageStatus,
    onRetry: (() -> Unit)?
) {
    Row(
        modifier = Modifier.fillMaxWidth()
            .padding(horizontal = MashyScreenSidePadding, vertical = 2.dp),
        horizontalArrangement = Arrangement.End
    ) {
        Card(
            colors = CardDefaults.cardColors(
                containerColor = MaterialTheme.colorScheme.primaryContainer
            ),
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 280.dp)
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        textDirection = TextDirection.Content
                    )
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    FitText(
                        text = stringResource(
                            when (status) {
                                ChatMessageStatus.PENDING ->
                                    R.string.chat_msg_pending
                                ChatMessageStatus.FAILED ->
                                    R.string.chat_msg_failed
                                ChatMessageStatus.SENT ->
                                    R.string.chat_msg_sent
                            }
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (status == ChatMessageStatus.FAILED &&
                        onRetry != null
                    ) {
                        TextButton(onClick = onRetry) {
                            Text(stringResource(R.string.chat_msg_retry))
                        }
                    }
                }
            }
        }
    }
}

/**
 * Screenshot sample chat (labelled مثال/Example): the real
 * ChatContent — top bar, pinned card, bubbles, composer —
 * with sample data only.
 */
@Composable
internal fun ChatSampleContent(
    arabic: Boolean,
    withPendingFailed: Boolean = false,
    blockConfirm: Boolean = false,
    blockedChat: Boolean = false
) {
    val name = if (arabic) "سارة" else "Sara"
    val now = System.currentTimeMillis()
    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.weight(1f)) {
            ChatContent(
                state = ChatContentState(
                    title = name,
                    arabic = arabic,
                    isSample = true,
                    showMenu = true,
                    pinnedRequest = CloudWalkRequest(
                        id = "sample",
                        creatorUid = "sample-me",
                        accepterUid = "sample",
                        accepterName = name,
                        date = "2026-12-12",
                        time = "18:00",
                        district = if (arabic) "المعادي" else "Maadi",
                        status = RequestStatus.ACCEPTED.name,
                        createdAt = now - 5 * 60_000L
                    ),
                    // BZ2.1 sample match line (مثال/Example):
                    // viewer is the requester, so the pinned
                    // card shows المعادي once — on this line.
                    matchLine = BuddyViewModel.Companion
                        .AcceptedMatchLine(
                            district = if (arabic) {
                                "المعادي"
                            } else {
                                "Maadi"
                            },
                            approxDistanceKm = 1.5,
                            name = name,
                            viewerIsCreator = true
                        ),
                    viewerIsCreator = true,
                    blockedChat = blockedChat,
                    bodyState = ChatBodyState.LIST,
                    rows = buildRows(
                        listOf(
                            ChatMsg(
                                key = "sample-other",
                                mine = false,
                                senderName = name,
                                text = if (arabic) {
                                    "تمام، نتقابل عند البوابة الساعة ٦"
                                } else {
                                    "Great, see you at the gate at 6"
                                },
                                time = now - 5 * 60_000L
                            ),
                            ChatMsg(
                                key = "sample-mine",
                                mine = true,
                                senderName = "",
                                text = if (arabic) {
                                    "تمام، أنا جاي"
                                } else {
                                    "OK, on my way"
                                },
                                time = now - 4 * 60_000L,
                                status = ChatMessageStatus.SENT
                            )
                        )
                    ),
                    pendingText = if (withPendingFailed) {
                        if (arabic) "قربت أوصل" else "Almost there"
                    } else {
                        null
                    },
                    failedText = if (withPendingFailed) {
                        if (arabic) {
                            "استنيني خمس دقايق"
                        } else {
                            "Wait five minutes"
                        }
                    } else {
                        null
                    },
                    input = ""
                )
            )
        }
        if (blockConfirm) {
            // Real ConfirmSheet content, in a card instead of
            // a modal window for the screenshot.
            DesignCard(
                modifier = Modifier.fillMaxWidth()
                    .padding(horizontal = MashyScreenSidePadding)
            ) {
                ConfirmSheetContent(
                    title = stringResource(
                        R.string.chat_block_confirm_title, name
                    ),
                    body = stringResource(
                        R.string.chat_block_confirm_body
                    ),
                    confirmLabel = stringResource(R.string.buddy_block),
                    cancelLabel = stringResource(R.string.common_cancel),
                    onConfirm = {},
                    onDismiss = {},
                    destructive = true
                )
            }
        }
    }
}
