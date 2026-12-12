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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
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
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AccountSwitchPolicy
import com.mashy.walkers.data.FirestoreRepository.CloudMessage
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.MessageEntity
import com.mashy.walkers.data.WalkerEntity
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
private data class ChatMsg(
    val key: String,
    val mine: Boolean,
    val senderName: String,
    val text: String,
    val time: Long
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
    time = time
)

private sealed interface ChatRow {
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
    onBack: () -> Unit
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
            val walker = features.getWalker(chatId)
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
    LaunchedEffect(chatId, isGroup, isCloudChat, cloudRetryNonce) {
        if (!isCloudChat) return@LaunchedEffect
        try {
            firestore.observeMessages(chatId).collect { result ->
                result.onSuccess {
                    cloudMessages = it
                    cloudLoadError = false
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
            if (sending && pending != null) {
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

    Column(modifier = Modifier.fillMaxSize()) {
        // Header with back (+ members info for group chats, and
        // block/report info for 1:1 chats — A2-10: the Info button
        // is shown for both, and the dialog below loads the single
        // walker for a 1:1 chat instead of a group roster.)
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.back))
            }
            Column(modifier = Modifier.weight(1f)) {
                // Defect 8: one line (D12) — a long chat title must
                // shrink, never wrap under the Info button.
                Text(
                    text = title.ifBlank { stringResource(R.string.chat_title) },
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
                // Cloud phase 1: the "demo" note is gone — a real chat
                // never labels itself demo, and a legacy chat says so
                // above the input instead (chat_not_real_user).
            }
            IconButton(onClick = { showMembers = true }) {
                Icon(Icons.Filled.Info, contentDescription = stringResource(R.string.chat_members_title))
            }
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
            !chatKindLoaded -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.chat_loading),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            isCloudChat && cloudLoadError && cloudMessages.isNullOrEmpty() -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ErrorText(stringResource(R.string.chat_load_error))
                        TextButton(onClick = { cloudRetryNonce++ }) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            }
            isCloudChat && cloudMessages == null -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.chat_loading),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            isCloudChat && cloudMessages!!.isEmpty() -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.chat_no_messages),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            !isCloudChat && loading && messages.isEmpty() -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator()
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            stringResource(R.string.chat_loading),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            !isCloudChat && messages.isEmpty() && loadError.isNotBlank() -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        ErrorText(stringResource(R.string.chat_load_error))
                        TextButton(onClick = { reload() }) {
                            Text(stringResource(R.string.retry))
                        }
                    }
                }
            }
            !isCloudChat && messages.isEmpty() -> {
                Box(modifier = Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Text(
                        stringResource(R.string.chat_no_messages),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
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
                    if (hasMore) {
                        item {
                            if (earlierError) {
                                // The last Load-earlier page failed: show
                                // the error with Retry instead of the
                                // button, and keep hasMore true so the
                                // history is not latched as exhausted.
                                Column(modifier = Modifier.fillMaxWidth()) {
                                    ErrorText(stringResource(R.string.chat_load_error))
                                    TextButton(
                                        onClick = { loadEarlier() },
                                        enabled = !loadingEarlier
                                    ) {
                                        Text(stringResource(R.string.retry))
                                    }
                                }
                            } else {
                                TextButton(
                                    onClick = { loadEarlier() },
                                    enabled = !loadingEarlier
                                ) {
                                    Text(
                                        if (loadingEarlier) stringResource(R.string.chat_loading)
                                        else stringResource(R.string.chat_load_earlier)
                                    )
                                }
                            }
                        }
                    }
                    items(rows, key = { row ->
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
                                            text = formatDisplayDate(row.date, arabic == true),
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
                                val msg = row.msg
                                val mine = msg.mine
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = if (mine) Arrangement.End else Arrangement.Start
                                ) {
                                    // Defect 8: chat bubbles get the
                                    // rounded 16dp bubble shape (not the
                                    // default M3 card corners) and a
                                    // touch more inner padding.
                                    Card(
                                        colors = CardDefaults.cardColors(
                                            containerColor = if (mine) MaterialTheme.colorScheme.primaryContainer
                                            else MaterialTheme.colorScheme.surfaceVariant
                                        ),
                                        shape = RoundedCornerShape(16.dp),
                                        modifier = Modifier.widthIn(max = 280.dp)
                                    ) {
                                        Column(modifier = Modifier.padding(12.dp)) {
                                            if (!mine) {
                                                Text(
                                                    text = msg.senderName.takeIf { it.isNotBlank() } ?: stringResource(R.string.chat_walker_fallback),
                                                    style = MaterialTheme.typography.labelMedium,
                                                    fontWeight = FontWeight.Bold,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                            Text(text = msg.text, style = MaterialTheme.typography.bodyMedium)
                                            // Timestamps: HH:mm today, day + time
                                            // (with year) otherwise, in the
                                            // profile locale.
                                            Text(
                                                text = remember(msg.time, arabic) {
                                                    val day = Dates.dateOf(msg.time)
                                                    val time = formatDisplayTime(Dates.timeOfDay(msg.time), arabic == true)
                                                    if (day == Dates.today()) time
                                                    else "${formatDisplayDate(day, arabic == true)}, $time"
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                softWrap = false,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            // Every own message here is
                                            // stored in the database, and
                                            // stored means sent — the label
                                            // is not limited to messages
                                            // sent in this session.
                                            if (mine) {
                                                Text(
                                                    text = stringResource(R.string.chat_sent),
                                                    style = MaterialTheme.typography.labelSmall,
                                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    maxLines = 1,
                                                    softWrap = false,
                                                    overflow = TextOverflow.Ellipsis
                                                )
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        if (loadError.isNotBlank() && messages.isNotEmpty()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ErrorText(
                    stringResource(R.string.chat_load_error),
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { reload() }) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
        // Cloud phase 1: the same reload banner for a cloud chat whose
        // live stream failed after messages had already loaded.
        if (isCloudChat && cloudLoadError && cloudMessages?.isNotEmpty() == true) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(horizontal = MashyScreenSidePadding),
                verticalAlignment = Alignment.CenterVertically
            ) {
                ErrorText(
                    stringResource(R.string.chat_load_error),
                    modifier = Modifier.weight(1f)
                )
                TextButton(onClick = { cloudRetryNonce++ }) {
                    Text(stringResource(R.string.retry))
                }
            }
        }
        when (sendError) {
            "failed" -> ErrorText(stringResource(R.string.chat_send_error), modifier = Modifier.padding(horizontal = MashyScreenSidePadding))
            "blank" -> ErrorText(stringResource(R.string.chat_blank), modifier = Modifier.padding(horizontal = MashyScreenSidePadding))
        }

        // Input + Send
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp)) {
            // Cloud phase 1: a legacy local chat (seed walker or seed
            // group) has nobody real on the other side, so sending is
            // disabled and the history is read-only. The note says so
            // plainly instead of letting the user type into a dead chat
            // or faking a reply. (A blocked legacy walker is covered by
            // the same note — sending is disabled for the whole chat
            // either way.)
            if (chatKindLoaded && !isCloudChat) {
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
                    value = input,
                    onValueChange = {
                        // Over the 1000-char cap: trim to the cap instead
                        // of discarding the whole paste.
                        input = it.take(CHAT_MAX_LENGTH)
                        // A stale send error ("blank"/"failed") must not
                        // persist while the user is typing a new message:
                        // it clears on input change, not only on the next
                        // send attempt.
                        if (sendError.isNotBlank()) sendError = ""
                    },
                    label = { Text(stringResource(R.string.chat_type_message)) },
                    modifier = Modifier.weight(1f),
                    // Cloud phase 1: only a cloud chat can send. A legacy
                    // local chat is read-only history (nobody real is on
                    // the other side), so the field stays disabled with
                    // the note above explaining why. Disabled until the
                    // chat-kind detection lands (chatKindLoaded) — before
                    // it, a fast tap must not send into the wrong chat.
                    enabled = chatKindLoaded && isCloudChat,
                    singleLine = false,
                    maxLines = 4
                )
                // ND-2 (round 18): spinner while the chat-kind detection
                // is pending (1:1 chats only — groups resolve at once),
                // so the briefly disabled input reads as loading, not
                // frozen. It disappears exactly when chatKindLoaded sets.
                if (!isGroup && !chatKindLoaded) {
                    CircularProgressIndicator(modifier = Modifier.size(24.dp).padding(start = 8.dp))
                }
                IconButton(
                    onClick = {
                        if (sending) return@IconButton
                        // Legacy local chats cannot send: nobody real is
                        // on the other side. The button is disabled for
                        // them; this is the second guard, not the only one.
                        if (!isCloudChat) return@IconButton
                        val uid = myUid ?: return@IconButton
                        // B1.1 / B1-1: re-check the account link at
                        // send time, not only at detection time.
                        if (!AccountSwitchPolicy.canUseCloud(profileFirebaseUid, uid)) {
                            return@IconButton
                        }
                        val text = input.trim()
                        if (text.isBlank()) {
                            sendError = "blank"
                            return@IconButton
                        }
                        sending = true
                        sendError = ""
                        // Clear synchronously, BEFORE the async send: the
                        // text is captured in `text` and in pendingSendText,
                        // so a rotation mid-send cannot resurrect
                        // already-sent text. The cloud send below restores
                        // it on failure (into an empty input only, so a
                        // draft typed meanwhile survives).
                        input = ""
                        pendingSendText = text
                        pendingSendAt = System.currentTimeMillis()
                        scope.launch {
                            try {
                                // Suspends until Firestore confirms the
                                // write, and returns false (not a throw)
                                // when it fails: the message is never
                                // shown as sent before that — it appears
                                // via the live observeMessages flow once
                                // stored. No simulated reply follows, ever.
                                val ok = firestore.sendMessage(chatId, uid, myName, text)
                                if (!ok) {
                                    // The message was NOT stored: honest
                                    // failure, input restored so it can be
                                    // retried — but only into an empty
                                    // input: the field stays enabled while
                                    // sending, so the user may have typed
                                    // a new draft mid-send and that must
                                    // survive. The failure is still shown
                                    // below.
                                    pendingSendText = null
                                    if (input.isEmpty()) input = text
                                    sendError = "failed"
                                } else {
                                    pendingSendText = null
                                    // A late success after a grace restore
                                    // (the local 2.5 s / 8 s effects are
                                    // gated off for cloud chats, but the
                                    // restore above can still run on a
                                    // failure path) left the restored sent
                                    // text in the input: clear it only when
                                    // it still holds exactly the sent text —
                                    // never unconditionally, so a draft typed
                                    // during the send survives.
                                    if (input == text) input = ""
                                    sendError = ""
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Same failure path as a false return:
                                // not stored, restore for retry.
                                pendingSendText = null
                                if (input.isEmpty()) input = text
                                sendError = "failed"
                            } finally {
                                sending = false
                            }
                        }
                    },
                    // Same gate as the input above: a fast Send tap
                    // before the chat-kind detection lands must not send
                    // into the wrong chat.
                    enabled = !sending && chatKindLoaded && isCloudChat
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = stringResource(R.string.send))
                }
            }
            Text(
                text = "${formatNum(input.length, arabic == true)} / ${formatNum(CHAT_MAX_LENGTH, arabic == true)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 4.dp, top = 2.dp)
            )
        }
        Spacer(modifier = Modifier.height(4.dp))
    }

    // Members / info sheet: real member list with block and report —
    // the group roster for a group chat, the single walker for a
    // 1:1 chat (A2-10).
    if (showMembers) {
        AlertDialog(
            onDismissRequest = { showMembers = false },
            title = {
                Text(
                    stringResource(R.string.chat_members_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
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
                                Text(
                                    stringResource(R.string.chat_loading),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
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
                            Text(
                                text = title.ifBlank { stringResource(R.string.chat_walker_fallback) },
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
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
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                        members.isEmpty() -> Text(
                            stringResource(R.string.chat_no_members),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    // A failed block/report is visible, never silent: the
                    // member stays listed (the action did not happen) and
                    // the error shows above the list, so the tap can be
                    // retried.
                    if (memberActionError) {
                        ErrorText(stringResource(R.string.chat_load_error))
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
                            Text(
                                text = if (isMe) {
                                    if (displayName == youLabel) youLabel
                                    else stringResource(R.string.chat_member_you, displayName)
                                } else displayName,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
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
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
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
