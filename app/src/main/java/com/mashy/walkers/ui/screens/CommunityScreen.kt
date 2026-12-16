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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.ThumbUp
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.PostCommentEntity
import com.mashy.walkers.data.PostEntity
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyCardGap
import com.mashy.walkers.ui.MashyCardPadding
import com.mashy.walkers.ui.MashyCardShape
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.RouteMap
import com.mashy.walkers.ui.SectionTitle
import com.mashy.walkers.ui.formatDuration
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.navigateToChat
import com.mashy.walkers.ui.toArabicDigits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.math.roundToInt

private const val PAGE_SIZE = 20

// latestComments returns at most this many rows (Features
// .latestComments default limit); a shorter list is therefore not a
// truncated page. Must stay in sync with that default.
private const val LATEST_COMMENTS_LIMIT = 200

/**
 * Community feed: composer at the TOP, paginated posts, expandable comment
 * threads, groups with Join/Leave + group chat entry, routes, and a
 * leaderboard (Weekly/Monthly) — all totals from live data, never invented.
 *
 * Post cards follow Strava's feed shape (approved MIX direction): avatar +
 * name + time header, title text, labelled stats row (Distance / Time /
 * Pace / Steps / Calories), the walked route on a real map, and a Kudos +
 * comments row. Kudos counts are the real persisted counts (0 for the
 * seeded friends' posts — nobody has kudoed them yet); a walk post with
 * no route points shows no map area at all, never a placeholder map.
 * Time + Pace come from the walk itself (durationSec + gpsKm), loaded
 * lazily per walk post by loadWalkExtras via Features.getWalk — never
 * invented; while the walk has not loaded, those columns are omitted.
 * When the loaded walk has no gpsKm, Pace falls back to the post's
 * stored distanceKm (duration still from the walk).
 *
 * Removed (H5/M17): the share-walk attach flow. Nothing ever passed a
 * walk id here, there was no Share button anywhere, and the composer could
 * neither detach the walk nor explain a missing one — a dead end. Sharing
 * a walk now lives on History rows via the Android share sheet. The
 * composer posts plain text only; Features.createPost(walkId = …) is
 * unused by the UI.
 *
 * Removed (M2): the Teams section duplicated Groups (same seeded group
 * names, members partitioned arbitrarily) and is gone entirely.
 */
@Composable
fun CommunityScreen(navController: NavController) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    // collectAsState(initial = null): the Flow's initial empty list is
    // indistinguishable from "no groups/routes", so a null initial lets us
    // show a loading state until the first emission instead of flashing
    // the empty state on first paint.
    val groupsOrNull by features.groupsFlow().collectAsState(initial = null)
    val routesOrNull by features.routesFlow().collectAsState(initial = null)
    val groups = groupsOrNull ?: emptyList()
    val routes = routesOrNull ?: emptyList()
    val groupsLoaded = groupsOrNull != null
    val routesLoaded = routesOrNull != null
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    // ---- composer ------------------------------------------------------------
    var composerText by remember { mutableStateOf("") }
    var posting by remember { mutableStateOf(false) }
    var composerStatus by remember { mutableStateOf<Int?>(null) }

    // ---- comment state (per post) --------------------------------------------
    val expanded = remember { mutableStateMapOf<Long, Boolean>() }
    val comments = remember { mutableStateMapOf<Long, List<PostCommentEntity>>() }
    val commentCounts = remember { mutableStateMapOf<Long, Int>() }
    // Posts whose comment count is unknown (a count load failed): the
    // stale entry is dropped (see loadPosts) and the UI renders no count
    // for these posts instead of a stale or zero count as fact. Cleared
    // by the next successful count load for that post.
    val countsFailed = remember { mutableStateOf(setOf<Long>()) }
    // Per-post "no earlier comments can exist" flag (D2, R18): set when
    // a comment load proves the window is complete — a latest page
    // shorter than LATEST_COMMENTS_LIMIT, or an earlier page shorter
    // than the same limit, means no rows older than the loaded ones
    // exist. Without it, a stale-high stored total kept "Load earlier"
    // visible after every visible comment was already loaded. A full
    // page clears it (older rows may still exist). Pruned with its post
    // on a reset refresh, like the other per-post state below.
    val commentsFullyLoaded = remember { mutableStateOf(setOf<Long>()) }
    val commentDrafts = remember { mutableStateMapOf<Long, String>() }
    var deleteComment by remember { mutableStateOf<Pair<Long, PostCommentEntity>?>(null) }
    // Groups whose last join/leave failed: a SET of group ids, not a
    // single boolean (same shape as busyGroupIds) — with one boolean, a
    // failed join on group A was cleared by a later successful join or
    // leave on group B, hiding A's failure. The error renders under its
    // own group's card below.
    val groupErrorIds = remember { mutableStateOf(setOf<String>()) }
    // Groups currently joining/leaving: a SET, not a single id (same
    // shape as deletingPostIds) — with one id, tapping Join on group B
    // overwrote group A's busy flag, and A's finally re-enabled A's
    // button while B's join was still in flight, while concurrent
    // joinGroup calls used stale group.joined snapshots.
    val busyGroupIds = remember { mutableStateOf(setOf<String>()) }
    // Group headcounts matching the members actually listed (L-27):
    // the stored GroupEntity.memberCount is the unfiltered roster
    // headcount and can exceed the listed members when someone is
    // blocked, so the card below shows groupMemberCount(groupId) —
    // blocked members excluded, "You" included when joined — loaded
    // into this map. A missing entry means the count has not loaded
    // yet: the card shows the area alone rather than the stored count
    // (or 0) as fact (same rule as the comment counts above).
    val memberCounts = remember { mutableStateMapOf<String, Int>() }
    suspend fun loadMemberCounts(ids: List<String>) {
        for (id in ids) {
            try {
                memberCounts[id] = features.groupMemberCount(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep the last-known count for this group; a failure
                // leaves the card without a fresh count, not with a
                // wrong one.
            }
        }
    }
    // A3-D3: comments whose delete failed: a SET of (postId, commentId)
    // pairs, not a single owner pair (same shape as postDeleteErrorIds
    // and groupErrorIds) — with one owner, a second failed comment
    // delete overwrote the first, hiding it, and a later success could
    // clear an error it did not own. Each failed comment shows its own
    // error + Retry (A3-D4) until its own delete succeeds. The pair
    // keeps the error renderable under its own comment and prunable
    // with its post.
    val deleteCommentErrorOwners = remember { mutableStateOf(setOf<Pair<Long, Long>>()) }
    fun setDeleteCommentError(postId: Long, commentId: Long) {
        deleteCommentErrorOwners.value += postId to commentId
    }
    fun clearDeleteCommentErrorIfOwnedBy(postId: Long, commentId: Long) {
        deleteCommentErrorOwners.value -= postId to commentId
    }
    // Comments currently being deleted: a SET, not a single id — two
    // overlapping deletes must each hold their own indication (same
    // shape as deletingPostIds).
    val deletingCommentIds = remember { mutableStateOf(setOf<Long>()) }
    // Per-post comment errors: post id -> string res of the error to show.
    // A Set<Long> alone would lose WHICH error (load vs add), and a single
    // Long? lost every other post's error when a second post failed — so
    // the map is both the per-post error set and its message.
    val commentErrorRes = remember { mutableStateMapOf<Long, Int>() }
    // Per-post in-flight flags for comment actions: a double-tap must
    // not launch two identical loads/adds (the second tap's coroutine
    // would read the same oldest id / insert the same comment twice).
    // The buttons disable while their flag is set.
    val loadingEarlier = remember { mutableStateMapOf<Long, Boolean>() }
    val postingComment = remember { mutableStateMapOf<Long, Boolean>() }
    // Per-post in-flight flag for the initial comment load on expand:
    // without it the expanded block rendered "No comments" while the
    // load was still in flight (comments[postId] is empty until it
    // lands), a false empty state on a slow device. Cleared only by
    // the load that set it (token-guarded in loadComments' finally).
    val loadingComments = remember { mutableStateMapOf<Long, Boolean>() }

    // Sequence token per post: every comment load bumps the token and only
    // the newest load may write its result. Without this, two in-flight
    // loads race last-writer-wins and an older fetch can land after a
    // newer one and revert the thread to its pre-comment state.
    val commentLoadSeq = remember { mutableStateMapOf<Long, Int>() }

    // Declared here (ahead of the posts section below) so loadComments
    // can guard against writing state for a post that is no longer in
    // the loaded list — the same drop-check onLoadEarlier uses.
    var posts by remember { mutableStateOf<List<PostEntity>>(emptyList()) }

    // Blocked walkers for the feed filter (A2-1, R17): ids + display
    // names, loaded like ProfileScreen's blockedIds (one
    // allBlockedIds() read, not one isBlocked query per walker).
    // Names are needed too: seeded posts carry authorId "" (the seed
    // inserts PostEntity without it, discarding Seed.POSTS' id) and
    // comments carry no author id at all (PostCommentEntity has only
    // `author`), so name matching is the only route for those rows.
    // Seed walker names are unique, and own rows (isMine) are never
    // filtered, so a name match only hides another walker's rows.
    var blockedIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var blockedAuthorNames by remember { mutableStateOf<Set<String>>(emptySet()) }
    suspend fun loadBlocked() {
        try {
            val ids = features.allBlockedIds().toSet()
            // Resolve the names into a LOCAL first: publishing the ids
            // and then failing on the names used to reset
            // blockedAuthorNames to emptySet(), unhiding every
            // name-matched (seeded) blocked post/comment until the next
            // successful load. On a names failure keep the last-known
            // names — the ids above still publish, because that read
            // succeeded and id matching stays fresh.
            val names = try {
                features.allWalkers().filter { it.id in ids }.map { it.name }.toSet()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                blockedAuthorNames
            }
            // Publish both together, after both reads have resolved.
            blockedIds = ids
            blockedAuthorNames = names
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // Keep the last-known set: a failed load must not clear
            // the filter and unhide blocked walkers.
        }
    }
    // A post is hidden when its author is blocked — by id when present
    // (restored / own posts), by display name when the id is blank
    // (seeded posts). Own posts are never hidden.
    fun isPostHidden(post: PostEntity) =
        !post.isMine && (post.authorId in blockedIds || post.author in blockedAuthorNames)
    // A comment is hidden when its author name belongs to a blocked
    // walker (comments carry no author id). Own comments are never hidden.
    fun isCommentHidden(comment: PostCommentEntity) =
        !comment.isMine && comment.author in blockedAuthorNames

    // Suspend (not fire-and-forget): callers that must see the fresh
    // thread — the add-comment flow — await the reload inside their own
    // coroutine, so postingComment only clears after the reload lands and
    // a second add cannot start while the first reload is still in flight.
    // Fire-and-forget callers wrap this in scope.launch.
    suspend fun loadComments(postId: Long) {
        val token = (commentLoadSeq[postId] ?: 0) + 1
        commentLoadSeq[postId] = token
        loadingComments[postId] = true
        try {
            val latest = features.latestComments(postId)
            val count = features.commentsCount(postId)
            // Drop a stale result: a newer load started after this one.
            if (commentLoadSeq[postId] != token) return
            // Drop the result if the post is no longer in the loaded list
            // (deleted, or pushed off the page by a reset refresh) —
            // writing it would recreate state the reset prune just
            // removed (same guard as onLoadEarlier).
            if (posts.none { it.id == postId }) return
            // Reconcile the pair: the two queries run sequentially, so
            // an insert landing between them yields a list missing the
            // new comment with a count that includes it — a spurious
            // "Load earlier" button that fetches nothing. A list shorter
            // than the count that is also shorter than a full page
            // cannot have older rows, so trust the list's size as the
            // effective count. Self-heals on the next reload.
            val effectiveCount =
                if (latest.size < count && latest.size < LATEST_COMMENTS_LIMIT) latest.size
                else count
            comments[postId] = latest
            commentCounts[postId] = effectiveCount
            // D2: a short latest page proves no older rows exist, so no
            // further *visible* comment can exist either — the thread is
            // fully loaded. A full page may still have older rows, so it
            // clears the flag (same short-page reasoning as the
            // effectiveCount reconcile above).
            commentsFullyLoaded.value =
                if (latest.size < LATEST_COMMENTS_LIMIT) commentsFullyLoaded.value + postId
                else commentsFullyLoaded.value - postId
            countsFailed.value -= postId
            // A successful load clears a previous load error for this
            // post (not only an add-comment success).
            commentErrorRes.remove(postId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (commentLoadSeq[postId] == token && posts.any { it.id == postId }) {
                commentErrorRes[postId] = R.string.dt2_com_comments_load_error
                // The count is unknown too — but keep the last-known
                // count: dropping it hid the "Load earlier" button
                // ((commentCount ?: 0) > comments.size went false) even
                // though earlier comments still exist. countsFailed
                // alone marks it stale, so the collapsed label shows no
                // count until the next successful reload.
                countsFailed.value += postId
            }
        } finally {
            // Only the current load may clear the flag: a stale load
            // returning early must not clear a newer load's flag. (If
            // the post was pruned meanwhile, the prune removed the
            // flag entry itself.)
            if (commentLoadSeq[postId] == token) loadingComments[postId] = false
        }
    }

    // ---- posts (paginated) ---------------------------------------------------
    var postsOffset by remember { mutableStateOf(0) }
    var postsLoading by remember { mutableStateOf(false) }
    var postsHasMore by remember { mutableStateOf(true) }
    var postsLoaded by remember { mutableStateOf(false) }
    var postsError by remember { mutableStateOf(false) }
    // R21-1: whether the last load actually started was a reset, so
    // the error-branch Retry below re-runs the same kind of load:
    // a failed reset refresh (post-delete / composer refresh) must
    // Retry as a reset, while a failed Load-more must Retry as the
    // next page at the same offset, keeping already-loaded pages.
    // Updated on every load that starts (see loadPosts); a queued or
    // dropped attempt does not update it until it actually runs.
    var lastLoadWasReset by remember { mutableStateOf(true) }
    // N3: posts whose delete failed: a SET of post ids, not a single
    // boolean (same shape as groupErrorIds above, and the per-item
    // M-11/M-14 pattern — Challenges' deleteErrorChallengeId and this
    // screen's deleteCommentErrorOwners): with one boolean, a failed
    // delete on post A was cleared by a later successful delete on
    // post B, hiding A's failure, and the error rendered as a global
    // banner with no post attached. The error renders inside its own
    // post's card below.
    val postDeleteErrorIds = remember { mutableStateOf(setOf<Long>()) }
    var deletePost by remember { mutableStateOf<PostEntity?>(null) }
    // Posts currently being deleted: each row dims + shows a spinner
    // until its post-delete refresh lands (or fails), so the post does
    // not sit in the list with no indication anything is happening.
    // A SET, not a single id: two overlapping deletes must each hold
    // their own indication — with one id, the second delete overwrote
    // the first, and the first refresh's callback cleared the flag
    // while the second delete was still running, undimming its row
    // and re-enabling its Delete button mid-delete.
    val deletingPostIds = remember { mutableStateOf(setOf<Long>()) }
    // A refresh requested while a page load is in flight (composer post
    // / post delete): the load's busy guard used to drop it silently,
    // so the new post never appeared / the deleted post stayed visible
    // until re-entry. It is now queued and runs when the load finishes.
    var pendingPostsRefresh by remember { mutableStateOf(false) }
    // Completion callbacks queued with a pending refresh (a LIST, not
    // a single slot): the post-delete flow queues its callback while a
    // load is in flight, and the composer can then queue a reset with
    // no callback — a single slot would be overwritten with null and
    // the delete callback never invoked, leaving that post's entry in
    // postDeleteErrorIds visible forever even though the refresh
    // succeeded. The
    // post-delete flow clears its error only when its refresh actually
    // succeeds, even when the refresh had to wait for an in-flight load.
    var pendingRefreshCallbacks by remember { mutableStateOf<List<((Boolean) -> Unit)>>(emptyList()) }

    // ---- walk extras: route points + kudos (Strava feed shape) --------------
    // Route points per walk post, loaded lazily (only when post.walkId
    // != null) and cached per post: a cached entry is never refetched
    // on recomposition. Text-only posts (walkId == null) never trigger
    // a load. A failed load is recorded in routeFailedIds and shows no
    // map — the same as a walk with no points — never a fake map.
    val routeSegmentsByPost = remember {
        mutableStateMapOf<Long, List<List<Pair<Double, Double>>>>()
    }
    val routeLoadingIds = remember { mutableStateOf(setOf<Long>()) }
    val routeFailedIds = remember { mutableStateOf(setOf<Long>()) }
    // Walk duration + distance per walk post, loaded by the same
    // loadWalkExtras call as the route points (one getWalk per post)
    // and cached the same way: a cached entry is never refetched on
    // recomposition. They feed PostCard's Time + Pace columns; a
    // missing entry means the walk has not loaded (or is gone), and
    // the columns are omitted, never faked. Pruned with the post on
    // a reset refresh / delete, like routeSegmentsByPost.
    val walkDurationByPost = remember { mutableStateMapOf<Long, Int>() }
    val walkDistanceByPost = remember { mutableStateMapOf<Long, Double>() }
    // Kudos overrides: the `posts` list holds PostEntity snapshots, so
    // a toggle would not show until the next page load. The override
    // (liked, count) is applied on top of the snapshot right after
    // toggleKudos returns, and the next loadPosts refresh replaces both
    // with the persisted DB values (source of truth). The count is
    // derived from toggleKudos' returned liked state exactly as the
    // contract guarantees (toggle, never below 0) — never invented.
    // A null return means the post is gone (deleted mid-toggle):
    // toggleKudosNow changes nothing then, no count, no error.
    val kudosOverrides = remember { mutableStateMapOf<Long, Pair<Boolean, Int>>() }
    val kudosBusyIds = remember { mutableStateOf(setOf<Long>()) }
    val kudosErrorIds = remember { mutableStateOf(setOf<Long>()) }

    // Walk extras (Time + Pace): the stats row's Time + Pace columns
    // need the walk itself (durationSec + gpsKm), loaded here with
    // Features.getWalk(walkId) alongside walkRouteSegments — the
    // getter exists (Area C) and this loader uses it. Both loads
    // are lazy (only when post.walkId != null), cached per post,
    // and guarded the same way: a cached entry is never refetched,
    // a stale result (post gone while loading) is dropped, and a
    // failed route load is recorded in routeFailedIds. A walk that
    // fails to load (or is gone) simply leaves Time/Pace uncached,
    // so PostCard omits those columns instead of inventing numbers
    // — and a walk failure must not poison the route load, so the
    // getWalk call has its own guard and never marks the route failed.
    suspend fun loadWalkExtras(postId: Long, walkId: Long) {
        if (postId in routeSegmentsByPost || postId in routeLoadingIds.value ||
            postId in routeFailedIds.value
        ) return
        routeLoadingIds.value += postId
        try {
            val walk = try {
                features.getWalk(walkId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val segments = features.walkRouteSegments(walkId)
            // Drop a stale result: the post left the loaded list
            // (deleted, or pushed off the page by a reset refresh)
            // while loading — writing it would recreate pruned state
            // (same guard as loadComments).
            if (posts.none { it.id == postId }) return
            routeSegmentsByPost[postId] = segments
            if (walk != null) {
                walkDurationByPost[postId] = walk.durationSec
                walk.gpsKm?.let { walkDistanceByPost[postId] = it }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (posts.any { it.id == postId }) routeFailedIds.value += postId
        } finally {
            routeLoadingIds.value -= postId
        }
    }

    // The kudos toggle, with the same synchronous busy guard as the
    // post/comment deletes (M-10 shape): a same-frame second tap
    // returns before launching a second toggle for the same post.
    fun toggleKudosNow(post: PostEntity) {
        if (post.id in kudosBusyIds.value) return
        kudosBusyIds.value += post.id
        scope.launch {
            try {
                val liked = features.toggleKudos(post.id)
                    ?: return@launch // Post deleted mid-toggle: the
                // count is untouched and no error is shown — a null
                // is "missing", not a removal, so applying -1 here
                // would spuriously drop the count.
                val base = kudosOverrides[post.id]?.second ?: post.kudosCount
                val updated = (base + if (liked) 1 else -1).coerceAtLeast(0)
                kudosOverrides[post.id] = liked to updated
                kudosErrorIds.value -= post.id
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                kudosErrorIds.value += post.id
            } finally {
                kudosBusyIds.value -= post.id
            }
        }
    }

    // onComplete reports whether THIS load's fetch succeeded (false
    // when it was dropped, failed, or cancelled). Callers that must
    // act only on a successful refresh — the post-delete flow — pass
    // one; fire-and-forget callers omit it.
    fun loadPosts(reset: Boolean, onComplete: ((Boolean) -> Unit)? = null) {
        // Busy guard: a double-tap must not start two loads at the same
        // offset. postsLoading is set synchronously here (not inside the
        // coroutine) so the second tap sees it; the buttons also disable
        // while loading. Same guard HistoryScreen.load uses.
        if (postsLoading) {
            // Queue a refresh instead of dropping it: the callers that
            // can hit this (composer post / post delete) only ever ask
            // for reset = true, and the queued load runs from the
            // finally block below once the in-flight load finishes.
            if (reset) {
                pendingPostsRefresh = true
                if (onComplete != null) pendingRefreshCallbacks = pendingRefreshCallbacks + onComplete
            } else {
                onComplete?.invoke(false)
            }
            return
        }
        // R21-1: record the kind of load that is actually starting,
        // so the error-branch Retry re-runs this same kind. Recorded
        // here — after the busy guard — not at entry: a queued reset
        // or a dropped Load-more is not a load yet, and recording it
        // would make Retry repeat the wrong kind after the in-flight
        // load fails. The queued load records itself when it runs.
        lastLoadWasReset = reset
        postsLoading = true
        scope.launch {
            var succeeded = false
            try {
                val offset = if (reset) 0 else postsOffset
                // Fetch one row past the page (PAGE_SIZE + 1): hasMore is
                // true only when a further row actually exists, so the
                // Load-more button never appears for an exact multiple of
                // PAGE_SIZE and can never be a dead tap.
                val fetched = features.postsPage(PAGE_SIZE + 1, offset)
                val page = fetched.take(PAGE_SIZE)
                // Comment counts load BEFORE the posts are published:
                // each count query suspends, so publishing first let a
                // recomposition show "Show comments (0)" before the
                // real count landed. Counts are fetched into locals,
                // then posts + counts are published together below.
                // One post's failure must not block the others' counts.
                val countsForPage = mutableMapOf<Long, Int>()
                val countsFailedForPage = mutableSetOf<Long>()
                for (post in page) {
                    try {
                        countsForPage[post.id] = features.commentsCount(post.id)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        countsFailedForPage.add(post.id)
                    }
                }
                posts = if (reset) page else posts + page
                if (reset) {
                    // Prune per-post state to the current page: a reset
                    // refresh can push a post off page 1, and its
                    // expanded/comments/draft/count/error entries would
                    // otherwise leak for the screen's lifetime.
                    val pageIds = page.map { it.id }.toSet()
                    val staleIds = (expanded.keys + comments.keys + commentCounts.keys +
                        commentDrafts.keys + commentErrorRes.keys + loadingEarlier.keys +
                        postingComment.keys + commentLoadSeq.keys + countsFailed.value +
                        commentsFullyLoaded.value +
                        loadingComments.keys + postDeleteErrorIds.value +
                        routeSegmentsByPost.keys + walkDurationByPost.keys +
                        walkDistanceByPost.keys + kudosOverrides.keys)
                        .filter { it !in pageIds }
                    for (id in staleIds) {
                        expanded.remove(id)
                        comments.remove(id)
                        commentCounts.remove(id)
                        countsFailed.value -= id
                        commentsFullyLoaded.value -= id
                        commentDrafts.remove(id)
                        commentErrorRes.remove(id)
                        loadingEarlier.remove(id)
                        postingComment.remove(id)
                        commentLoadSeq.remove(id)
                        loadingComments.remove(id)
                        postDeleteErrorIds.value -= id
                        routeSegmentsByPost.remove(id)
                        routeLoadingIds.value -= id
                        routeFailedIds.value -= id
                        walkDurationByPost.remove(id)
                        walkDistanceByPost.remove(id)
                        kudosOverrides.remove(id)
                        kudosBusyIds.value -= id
                        kudosErrorIds.value -= id
                    }
                    // The delete-comment errors are owned by (post,
                    // comment) pairs: prune them with their post, or
                    // they would linger for a post no longer on the page.
                    deleteCommentErrorOwners.value =
                        deleteCommentErrorOwners.value.filterNot { it.first !in pageIds }.toSet()
                }
                postsOffset = offset + page.size
                postsHasMore = fetched.size > PAGE_SIZE
                postsLoaded = true
                postsError = false
                // Publish the counts together with the posts above: a
                // failed count keeps the last-known count and marks the
                // post count-unknown, so the UI shows no count instead of
                // a stale count next to fresh data — and never presents
                // 0 as fact.
                for ((id, count) in countsForPage) {
                    commentCounts[id] = count
                    countsFailed.value -= id
                }
                for (id in countsFailedForPage) {
                    // Keep the last-known count (M-12): dropping it hid
                    // the count and the "Load earlier" button
                    // ((commentCount ?: 0) > comments.size went false)
                    // even though earlier comments still exist.
                    // countsFailed alone marks it stale, so the collapsed
                    // label shows no count until the next successful
                    // reload (same as loadComments' failure path).
                    countsFailed.value += id
                }
                // Post success is separate from count success: a refresh
                // that loaded the posts confirms the deleted post is
                // absent from the refreshed list even when a count load
                // failed, so onComplete(true) clears the delete error;
                // the failed counts are still reported via countsFailed.
                succeeded = true
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Keep any already-loaded posts; show the error (M15).
                // postsLoaded stays false on a first-load failure, so the
                // empty branch below cannot win over the error + Retry.
                postsError = true
            } finally {
                postsLoading = false
                if (pendingPostsRefresh) {
                    pendingPostsRefresh = false
                    val queued = pendingRefreshCallbacks
                    pendingRefreshCallbacks = emptyList()
                    loadPosts(reset = true, onComplete = { ok -> queued.forEach { it(ok) } })
                }
                onComplete?.invoke(succeeded)
            }
        }
    }

    // The comment-delete attempt, shared by the confirm sheet and the
    // inline Retry on a failed comment (A3-D4): Retry re-runs exactly
    // this, so it needs no second Delete tap + confirm — the user
    // already confirmed this comment's delete once.
    fun deleteCommentNow(postId: Long, comment: PostCommentEntity) {
        // Synchronous guard (M-10 shape, mirroring Challenges'
        // deleteChallengeNow): the contains check + synchronous add
        // run BEFORE the launch, so a same-frame second tap — e.g. a
        // double-tap on the inline Retry — returns before launching a
        // second delete for the same comment. Adding inside the launch
        // was too late: both launches ran, the second deleteComment
        // returned false for an already-deleted comment, and set a
        // spurious error.
        if (comment.id in deletingCommentIds.value) return
        deletingCommentIds.value += comment.id
        scope.launch {
            // Guarded: a failed or not-found delete shows a visible
            // error instead of silently leaving the comment in
            // place. deleteComment now deletes by id directly, so
            // comments older than the latest 500 are covered too.
            // The per-comment deleting indicator was added by the
            // guard above, so the row shows "Deleting…"
            // while the delete is in flight; the finally below
            // clears it on every path.
            try {
                val deleted = features.deleteComment(comment.id, postId)
                if (deleted) {
                    clearDeleteCommentErrorIfOwnedBy(postId, comment.id)
                    loadComments(postId)
                } else {
                    setDeleteCommentError(postId, comment.id)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                setDeleteCommentError(postId, comment.id)
            } finally {
                deletingCommentIds.value -= comment.id
            }
        }
    }

    // The post-delete attempt, shared by the confirm sheet and the
    // inline Retry on a failed post (A3-D4): Retry re-runs exactly
    // this, so it needs no second Delete tap + confirm.
    fun deletePostNow(post: PostEntity) {
        // Synchronous guard (M-10 shape, mirroring Challenges'
        // deleteChallengeNow): the contains check + synchronous add
        // run BEFORE the launch, so a same-frame second tap — e.g. a
        // double-tap on the inline Retry — returns before launching a
        // second delete for the same post. Adding inside the launch
        // was too late.
        if (post.id in deletingPostIds.value) return
        deletingPostIds.value += post.id
        scope.launch {
            try {
                features.deletePost(post.id)
                // Clear the delete error only once the refresh
                // below has actually succeeded: clearing it
                // before left the deleted post visible (refresh
                // failed) with only the generic posts error.
                loadPosts(reset = true) { ok ->
                    if (ok) {
                        // Prune ALL per-post state for the
                        // deleted post, only now that the refresh
                        // confirms it is gone: pruning before the
                        // refresh succeeded collapsed the thread
                        // and lost the user's typed comment draft
                        // on a failed delete.
                        commentErrorRes.remove(post.id)
                        comments.remove(post.id)
                        expanded.remove(post.id)
                        commentDrafts.remove(post.id)
                        commentCounts.remove(post.id)
                        countsFailed.value -= post.id
                        loadingEarlier.remove(post.id)
                        postingComment.remove(post.id)
                        commentLoadSeq.remove(post.id)
                        loadingComments.remove(post.id)
                        routeSegmentsByPost.remove(post.id)
                        routeLoadingIds.value -= post.id
                        routeFailedIds.value -= post.id
                        walkDurationByPost.remove(post.id)
                        walkDistanceByPost.remove(post.id)
                        kudosOverrides.remove(post.id)
                        kudosBusyIds.value -= post.id
                        kudosErrorIds.value -= post.id
                        // N3: clear only this post's error, only
                        // once the refresh confirms it is gone —
                        // another post's delete error survives.
                        postDeleteErrorIds.value -= post.id
                    } else {
                        // A3-17: the delete itself succeeded but the
                        // refresh failed, so the deleted post is
                        // still listed with only the generic posts
                        // error and no indication which post failed.
                        // Attach the failure to this post: its card
                        // shows its own delete error + inline Retry
                        // (PostCard, deleteError), and the generic
                        // posts-error Retry still self-heals the list.
                        postDeleteErrorIds.value += post.id
                    }
                    deletingPostIds.value -= post.id
                }
            } catch (e: CancellationException) {
                deletingPostIds.value -= post.id
                throw e
            } catch (_: Exception) {
                deletingPostIds.value -= post.id
                // N3: attach the failure to this post only.
                postDeleteErrorIds.value += post.id
            }
        }
    }

    LaunchedEffect(Unit) {
        loadBlocked()
        loadPosts(reset = true)
    }

    // (L-27) Load the listed-member headcounts whenever the group list
    // changes — a join/leave emits a new list (and flips whether "You"
    // is included in the count) — and prune entries for groups no
    // longer listed.
    LaunchedEffect(groups) {
        val ids = groups.map { it.id }.toSet()
        (memberCounts.keys - ids).forEach { memberCounts.remove(it) }
        loadMemberCounts(groups.map { it.id })
    }
    // Counts go stale while the screen is in the back stack (blocking
    // happens in the group chat, which does not emit a new group list):
    // reload them whenever the screen resumes, with the CURRENT list
    // (rememberUpdatedState, same shape as ChallengesScreen's
    // challengesRef).
    val groupsRef = rememberUpdatedState(groups)
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        scope.launch {
            loadBlocked()
            loadMemberCounts(groupsRef.value.map { it.id })
        }
    }

    // ---- leaderboard ---------------------------------------------------------
    var boardMonthly by remember { mutableStateOf(false) }
    var board by remember { mutableStateOf<List<com.mashy.walkers.data.MashyFeatures.BoardEntry>>(emptyList()) }
    var boardLoading by remember { mutableStateOf(true) }
    var boardError by remember { mutableStateOf(false) }
    var boardRetryToken by remember { mutableIntStateOf(0) }

    LaunchedEffect(boardMonthly, boardRetryToken) {
        // Clear the previous tab's board first (M15): a stale weekly board
        // must never sit under the Monthly chip (or vice versa).
        board = emptyList()
        boardError = false
        boardLoading = true
        // Guard the result against a chip change mid-load (M15).
        val requestedMonthly = boardMonthly
        try {
            val today = Dates.todayLocalDate()
            val result = if (requestedMonthly) {
                // Monthly rivals are built over the real calendar month
                // (Features.monthlyBoard iterates the month's days); the
                // old 4-synthetic-weeks build is gone Features-side.
                features.monthlyBoard(today.year, today.monthValue)
            } else {
                features.weeklyBoard(Dates.weekStart(today))
            }
            if (boardMonthly == requestedMonthly) board = result
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (boardMonthly == requestedMonthly) boardError = true
        } finally {
            if (boardMonthly == requestedMonthly) boardLoading = false
        }
    }

    // A2-1 (R17): the feed renders only unblocked authors' posts.
    // The underlying `posts` list stays unfiltered, so loadPosts'
    // paging / prune logic (and the per-post state keyed on it) is
    // untouched — the filter applies at render only.
    val visiblePosts = posts.filter { !isPostHidden(it) }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = MashyScreenSidePadding),
        // Defect 8: the shared 16dp card rhythm.
        verticalArrangement = Arrangement.spacedBy(MashyCardGap)
    ) {
        item {
            // R2: Community left the bottom nav (route kept for
            // deep links), so it needs a detail-screen back arrow.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 16.dp)
            ) {
                IconButton(onClick = { navController.popBackStack() }) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = stringResource(R.string.back)
                    )
                }
                Text(
                    text = stringResource(R.string.com_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // ---- composer at the TOP ---------------------------------------------
        item {
            // Defect 8: the shared MashyCard, like every other card.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    OutlinedTextField(
                        value = composerText,
                        onValueChange = { composerText = it; composerStatus = null },
                        placeholder = { Text(stringResource(R.string.com_composer_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                    Spacer(Modifier.height(8.dp))
                    composerStatus?.let {
                        // Error statuses render in the error colour (M-16):
                        // in the default colour a failed post was
                        // indistinguishable from the "Posted" success.
                        Text(
                            stringResource(it),
                            color = if (it == R.string.dt2_com_post_error ||
                                it == R.string.com_post_empty
                            ) MaterialTheme.colorScheme.error
                            else Color.Unspecified
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    // Defect 8: the Post action is a full-width
                    // primary button, like other primary actions.
                    Button(
                        enabled = !posting,
                        modifier = Modifier.fillMaxWidth().height(56.dp),
                        onClick = {
                            // Synchronous guard (M-16): enabled = !posting
                            // only takes effect after recomposition, so a
                            // second tap in the same frame ran before
                            // posting was visible to the button and posted
                            // twice. posting is set synchronously below,
                            // so the second tap sees it here and returns.
                            if (posting) return@Button
                            if (composerText.isBlank()) {
                                composerStatus = R.string.com_post_empty
                                return@Button
                            }
                            posting = true
                            scope.launch {
                                try {
                                    features.createPost(composerText)
                                    composerText = ""
                                    composerStatus = R.string.com_posted
                                    loadPosts(reset = true)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    composerStatus = R.string.dt2_com_post_error
                                } finally {
                                    posting = false
                                }
                            }
                        }
                    ) {
                        if (posting) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .size(18.dp)
                                    .padding(end = 8.dp)
                            )
                            Text(stringResource(R.string.com_posting))
                        } else {
                            Text(stringResource(R.string.com_post))
                        }
                    }
            }
        }

        // ---- posts -------------------------------------------------------------
        item {
            SectionTitle(text = stringResource(R.string.com_posts))
        }
        if (!postsLoaded) {
            // First load: loading OR error+retry, never both at once (M15).
            if (postsError) {
                item {
                    Text(
                        stringResource(R.string.com_posts_error),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                item {
                    OutlinedButton(
                        enabled = !postsLoading,
                        onClick = { loadPosts(reset = true) }
                    ) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            } else {
                item {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Text(
                            stringResource(R.string.common_loading),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        } else if (postsError) {
            // A3-R19-1: error BEFORE the empty branch (mirrors
            // HistoryScreen) — a later page failed while nothing is
            // visible (all-blocked page 1 + failed page 2, failed
            // delete/composer refresh) used to show the filtered-empty
            // message instead of the error, with Load-more hidden by
            // the !postsError gate and no in-screen recovery. Keep the
            // loaded posts when there are any, show the error with its
            // OWN Retry — the Load-more button below is hidden while
            // the error stands, so Retry is the only path and is never
            // mislabelled as "Load more".
            item {
                Text(
                    stringResource(R.string.com_posts_error),
                    color = MaterialTheme.colorScheme.error
                )
            }
            item {
                OutlinedButton(
                    enabled = !postsLoading,
                    // R21-1: Retry re-runs the same kind of load that
                    // failed (lastLoadWasReset), not always reset =
                    // false: after a failed reset refresh Retry must
                    // re-run the reset (deleted post disappears / new
                    // post appears); after a failed Load-more it must
                    // fetch the next page at the same offset, keeping
                    // already-loaded pages. Always reset = true would
                    // drop those pages on a Load-more retry.
                    onClick = { loadPosts(reset = lastLoadWasReset) }
                ) {
                    Text(stringResource(R.string.common_retry))
                }
            }
        } else if (visiblePosts.isEmpty()) {
            // D3 (R18): distinguish "no posts at all" from "posts exist
            // but every loaded one is from a blocked walker" — the old
            // com_no_posts here claimed the feed was empty while posts
            // were only filtered out. Reached only when there is no
            // error (the postsError branch above wins first).
            item {
                Text(
                    stringResource(
                        if (posts.isEmpty()) R.string.com_no_posts
                        else R.string.com_no_visible_posts
                    ),
                )
            }
        }
        // Crash fix (R52): keys must be unique across the WHOLE
        // LazyColumn, not just within one items() block. Posts and
        // routes are different tables whose autoGenerate id sequences
        // both start at 1 — on a fresh install the 3 seed posts are
        // ids 1,2,3 AND the 3 seed routes are ids 1,2,3, so the bare
        // Long keys collided and Compose threw
        // "Key <N> was already used" the moment scrolling first
        // measured a route row. Namespaced String keys make a
        // collision impossible by construction.
        items(visiblePosts, key = { "post-${it.id}" }) { post ->
            // Lazy route load: only walk posts (walkId != null) trigger
            // one, and loadWalkExtras guards against refetching a
            // cached / in-flight / failed post on recomposition.
            // Text-only posts (walkId == null) never trigger a load.
            val walkId = post.walkId
            if (walkId != null) {
                LaunchedEffect(post.id, walkId) {
                    loadWalkExtras(post.id, walkId)
                }
            }
            PostCard(
                post = post,
                arabic = arabic,
                expanded = expanded[post.id] == true,
                // A2-1: blocked walkers' comments are hidden; the
                // unfiltered thread stays in `comments` so the
                // Load-earlier paging (oldest-id read) is unaffected.
                comments = (comments[post.id] ?: emptyList()).filter { !isCommentHidden(it) },
                // The count is the VISIBLE total: the stored total
                // minus blocked comments among the loaded ones. It is
                // only an upper bound while the window is incomplete —
                // blocked comments beyond the latest-200 window are not
                // subtracted yet — so it drives the "Load earlier"
                // check only, never the collapsed label once the thread
                // has loaded: PostCard shows the visible comments
                // actually in hand then (comments.size), so the
                // collapsed count matches the expanded thread (D2, R18).
                commentCount = commentCounts[post.id]?.let { total ->
                    total - (comments[post.id] ?: emptyList()).count { isCommentHidden(it) }
                },
                countUnknown = post.id in countsFailed.value,
                // D2: whether this thread has loaded at all (its
                // collapsed label then shows the loaded visible count)
                // and whether its window is proven complete (no further
                // *visible* comment can exist, so "Load earlier" hides).
                commentsLoaded = comments[post.id] != null,
                commentsFullyLoaded = post.id in commentsFullyLoaded.value,
                // D3 (R19): from the unfiltered loaded thread, so
                // PostCard can tell a genuinely empty thread from one
                // whose loaded comments are all from blocked walkers.
                hasBlockedComments = (comments[post.id] ?: emptyList()).any { isCommentHidden(it) },
                draft = commentDrafts[post.id] ?: "",
                commentErrorRes = commentErrorRes[post.id],
                loadingEarlier = loadingEarlier[post.id] == true,
                commentsLoading = loadingComments[post.id] == true,
                postingComment = postingComment[post.id] == true,
                deleting = post.id in deletingPostIds.value,
                // N3: this post's own delete error (M-11/M-14 pattern):
                // the global banner is gone, so a failed delete shows
                // under its own post, and another post's success cannot
                // clear it.
                deleteError = post.id in postDeleteErrorIds.value,
                // A3-D3: this post's comment-delete errors — the
                // (post, comment) pairs owned by this post. PostCard
                // checks pair membership per comment, so several
                // failed comment deletes on different posts (or the
                // same post) each keep their own error.
                deleteCommentErrorOwners = deleteCommentErrorOwners.value,
                deletingCommentIds = deletingCommentIds.value,
                // Strava shape: the real persisted kudos (a toggle
                // override applied on top of the snapshot) + the cached
                // route points (empty until the lazy load lands, or when
                // the walk has no route — PostCard shows no map then).
                kudosCount = kudosOverrides[post.id]?.second ?: post.kudosCount,
                likedByMe = kudosOverrides[post.id]?.first ?: post.likedByMe,
                routeSegments = routeSegmentsByPost[post.id] ?: emptyList(),
                // Time + Pace from the lazily loaded walk (see
                // loadWalkExtras): null until the load lands, and
                // PostCard omits those columns rather than faking them.
                walkDurationSec = walkDurationByPost[post.id],
                walkDistanceKm = walkDistanceByPost[post.id],
                kudosBusy = post.id in kudosBusyIds.value,
                kudosError = post.id in kudosErrorIds.value,
                onToggleKudos = { toggleKudosNow(post) },
                onDraftChange = { commentDrafts[post.id] = it },
                onToggleComments = {
                    val now = expanded[post.id] != true
                    expanded[post.id] = now
                    // Skip the reload when the thread is already loaded
                    // (L-21): expanding used to re-run loadComments every
                    // time even though the comments were already in hand.
                    // comments[post.id] == null means never loaded (or a
                    // previous load failed / the post was pruned), so
                    // those cases still reload; a present entry — even an
                    // empty list — means loaded. Also skip while a load
                    // is already in flight for this post.
                    if (now && comments[post.id] == null &&
                        loadingComments[post.id] != true
                    ) {
                        scope.launch { loadComments(post.id) }
                    }
                },
                onLoadEarlier = {
                    // Busy guard: a double-tap must not launch two loads
                    // that both read the same oldest id before either
                    // prepends (same batch prepended twice). The button
                    // also disables while loadingEarlier is set.
                    if (loadingEarlier[post.id] == true) return@PostCard
                    loadingEarlier[post.id] = true
                    scope.launch {
                        // The oldest id is read BEFORE the token bump:
                        // bumping first and then returning early (no
                        // comments yet) left an in-flight loadComments
                        // stale, and its token-guarded finally never
                        // cleared loadingComments[postId] — a stuck
                        // flag. With no oldest id there is nothing to
                        // load, so clear the busy flag and return.
                        val oldest = comments[post.id]?.firstOrNull()?.id
                        if (oldest == null) {
                            loadingEarlier[post.id] = false
                            return@launch
                        }
                        // Token discipline (same as loadComments): bump
                        // commentLoadSeq so an in-flight loadComments
                        // cannot land after this prepend and wipe the
                        // earlier batch — and vice versa.
                        val token = (commentLoadSeq[post.id] ?: 0) + 1
                        commentLoadSeq[post.id] = token
                        // Guarded: a Room failure here used to be an
                        // uncaught coroutine exception and crashed the
                        // app. It now shows this post's own comment error
                        // (per-post map, so other posts keep theirs).
                        try {
                            val earlier = features.earlierComments(post.id, oldest)
                            // Drop the result if a newer comment load
                            // started meanwhile, or if the post is no
                            // longer in the loaded list (deleted, or
                            // pushed off the page by a reset refresh) —
                            // writing it would recreate pruned state.
                            if (commentLoadSeq[post.id] != token) return@launch
                            if (posts.none { it.id == post.id }) return@launch
                            // D2: a short earlier page (including an empty
                            // one) proves no rows older than this batch
                            // exist, so no further *visible* comment can
                            // exist either — "Load earlier" hides even
                            // when the stored total is stale-high. A full
                            // page may still have older rows, so it
                            // clears the flag.
                            commentsFullyLoaded.value =
                                if (earlier.size < LATEST_COMMENTS_LIMIT) commentsFullyLoaded.value + post.id
                                else commentsFullyLoaded.value - post.id
                            if (earlier.isNotEmpty()) {
                                // Dedupe by id (defense in depth): a
                                // second tap that slipped past the busy
                                // guard must not prepend the same batch
                                // twice.
                                val existingIds = (comments[post.id] ?: emptyList())
                                    .map { it.id }.toSet()
                                val fresh = earlier.filterNot { it.id in existingIds }
                                if (fresh.isNotEmpty()) {
                                    comments[post.id] = fresh + (comments[post.id] ?: emptyList())
                                }
                            }
                            commentErrorRes.remove(post.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            commentErrorRes[post.id] = R.string.dt2_com_comments_load_error
                        } finally {
                            // A loadComments in flight when this load
                            // bumped the token returns stale, and its
                            // token-guarded finally never clears
                            // loadingComments — clear it here, but only
                            // for this token, so a newer load's flag is
                            // untouched.
                            if (commentLoadSeq[post.id] == token) loadingComments[post.id] = false
                            loadingEarlier[post.id] = false
                        }
                    }
                },
                onAddComment = {
                    // Busy guard (mirrors the composer posting guard):
                    // the draft is cleared only after addComment
                    // succeeds, so a double-tap before the first call
                    // completes would insert two rows. The button also
                    // disables while postingComment is set.
                    if (postingComment[post.id] == true) return@PostCard
                    val text = commentDrafts[post.id] ?: ""
                    if (text.isBlank()) return@PostCard
                    postingComment[post.id] = true
                    scope.launch {
                        try {
                            features.addComment(post.id, text)
                            commentDrafts[post.id] = ""
                            commentErrorRes.remove(post.id)
                            // Awaited: loadComments is suspend, so the
                            // reload lands before postingComment clears
                            // and a second add cannot race it.
                            loadComments(post.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            commentErrorRes[post.id] = R.string.dt2_com_comment_error
                        } finally {
                            postingComment[post.id] = false
                        }
                    }
                },
                onDeleteComment = { comment ->
                    deleteComment = post.id to comment
                },
                // A3-D4: inline retries — re-attempt the delete for
                // that post / comment without Delete + confirm again
                // (already confirmed once).
                onRetryDeleteComment = { comment -> deleteCommentNow(post.id, comment) },
                onDeletePost = { deletePost = post },
                onRetryDeletePost = { deletePostNow(post) }
            )
        }
        if (postsHasMore && postsLoaded && !postsError) {
            // D3 (R19): Load-more stays visible while more pages exist
            // even when nothing is visible yet — it is the only way to
            // page past a page 1 that is all-blocked (no pull-to-refresh
            // on this screen, and re-entry reloads page 1 only). It
            // hides only once the feed is fully loaded (postsHasMore
            // false): then the filtered-empty message above stands
            // alone, with no end-of-list footer under it either (that
            // branch still requires visiblePosts.isNotEmpty()).
            item {
                OutlinedButton(
                    enabled = !postsLoading,
                    onClick = { loadPosts(reset = false) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.common_load_more))
                }
            }
        } else if (postsLoaded && visiblePosts.isNotEmpty() && !postsError) {
            // End of list (L7): no wasted "Load more" tap on a short page.
            // Gated on !postsError (mirrors HistoryScreen): when a later
            // page fails, the error + Retry above renders instead of a
            // footer claiming the list is complete.
            item {
                Text(
                    stringResource(R.string.common_end_of_list),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // ---- groups --------------------------------------------------------------
        // The header is always shown (L9); an empty section gets an explicit
        // empty state instead of vanishing.
        item {
            Spacer(Modifier.height(8.dp))
            SectionTitle(text = stringResource(R.string.com_groups))
            if (!groupsLoaded) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.common_loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (groups.isEmpty()) {
                Text(
                    stringResource(R.string.com_no_groups),
                )
            }
        }
        items(groups, key = { "group-${it.id}" }) { group ->
            // Defect 8: the shared MashyCard, like every other card.
            MashyCard(modifier = Modifier.fillMaxWidth()) {
                    Text(
                        group.name,
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    // The count beside the group is the listed-member
                    // headcount (L-27), not the stored memberCount: the
                    // stored count is the unfiltered roster headcount
                    // and exceeds the members actually listed when
                    // someone is blocked. Until it loads, the card shows
                    // the area alone — never the stored count or 0 as
                    // fact.
                    val listedCount = memberCounts[group.id]
                    Text(
                        text = if (listedCount != null) {
                            group.area + " · " +
                                // R15 sweep: plurals — the member
                                // count governs.
                                pluralStringResource(
                                    R.plurals.com_members_fmt,
                                    listedCount,
                                    formatNum(listedCount.toLong(), arabic)
                                )
                        } else {
                            group.area
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            // Busy guard (M5, UI side): disable while the
                            // join/leave coroutine runs, so a double-tap
                            // cannot fire it twice. The member-count update
                            // itself is Features-side (another agent).
                            enabled = group.id !in busyGroupIds.value,
                            onClick = {
                                // Synchronous guard: enabled = ... only
                                // takes effect after recomposition, so a
                                // second same-frame tap ran before the
                                // button disabled and launched a second
                                // coroutine whose finally removed the id
                                // while the first join was still in
                                // flight. The contains check + synchronous
                                // add run before the launch, so the second
                                // tap returns here.
                                if (group.id in busyGroupIds.value) return@OutlinedButton
                                busyGroupIds.value += group.id
                                scope.launch {
                                    try {
                                        features.joinGroup(group.id, !group.joined)
                                        groupErrorIds.value -= group.id
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        groupErrorIds.value += group.id
                                    } finally {
                                        busyGroupIds.value -= group.id
                                    }
                                }
                            }
                        ) {
                            // D12: one line (maxLines=1 + Ellipsis) —
                            // at an enlarged font "Open group chat" is
                            // the wider label and the row used to squeeze
                            // the second button's label.
                            Text(
                                if (group.joined) stringResource(R.string.com_leave)
                                else stringResource(R.string.com_join),
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        if (group.joined) {
                            Button(
                                modifier = Modifier.weight(1f, fill = false),
                                onClick = {
                                    navController.navigateToChat(group.id, true, group.name)
                                }
                            ) {
                                Text(
                                    stringResource(R.string.com_open_chat),
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                    // This group's own join/leave error (per-group set):
                    // another group's success must not hide it.
                    if (group.id in groupErrorIds.value) {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            stringResource(R.string.dt2_com_group_error),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
            }
        }

        // ---- routes ----------------------------------------------------------------
        // Header always shown (L9) with an explicit empty state; rows are
        // plain info rows — no click, no chevron (M3: they do nothing).
        item {
            SectionTitle(text = stringResource(R.string.com_routes))
            if (!routesLoaded) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    CircularProgressIndicator(modifier = Modifier.size(20.dp))
                    Text(
                        stringResource(R.string.common_loading),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            } else if (routes.isEmpty()) {
                Text(
                    stringResource(R.string.com_no_routes),
                )
            }
        }
        items(routes, key = { "route-${it.id}" }) { route ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    // Defect 8: Google Fit list-row scale — a bold
                    // title over a muted subtitle, value right-aligned.
                    Text(
                        route.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        route.area,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text(
                    stringResource(
                        R.string.com_route_km_fmt,
                        formatKm(route.distanceKm, arabic)
                    ),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        // B2 (QA #3): hide the leaderboard while it would contain
        // only the user — a one-person "leaderboard" is not a
        // ranking. It appears once real rivals exist (boardError
        // still shows, so a failed load is never silent).
        if (boardError || board.any { !it.isMe } || (boardLoading && boardRetryToken > 0)) {
            // ---- leaderboard -----------------------------------------------------------
            item {
                SectionTitle(text = stringResource(R.string.com_leaderboard))
                Spacer(Modifier.height(8.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = !boardMonthly,
                        onClick = { boardMonthly = false },
                        label = { Text(stringResource(R.string.com_board_weekly)) }
                    )
                    FilterChip(
                        selected = boardMonthly,
                        onClick = { boardMonthly = true },
                        label = { Text(stringResource(R.string.com_board_monthly)) }
                    )
                }
            }
            if (boardLoading) {
                item { LinearProgressIndicator(modifier = Modifier.fillMaxWidth()) }
            } else if (boardError) {
                item {
                    Text(
                        stringResource(R.string.com_board_error),
                        color = MaterialTheme.colorScheme.error
                    )
                }
                item {
                    OutlinedButton(onClick = { boardRetryToken++ }) {
                        Text(stringResource(R.string.common_retry))
                    }
                }
            } else if (board.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.com_no_board),
                    )
                }
            }
            items(board.withIndex().toList(), key = { "board-${it.value.walkerId}" }) { (index, entry) ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        // Rank in locale digits (L5); seeded names stay as
                        // proper nouns and are not presented as translated.
                        formatNum((index + 1).toLong(), arabic) + ". " +
                            if (entry.isMe) stringResource(R.string.common_you)
                            else entry.name,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Text(
                        // R16: plurals — the leaderboard step total governs
                        // (any value incl. 0/1/2); BoardEntry.steps is a Long.
                        pluralStringResource(
                            R.plurals.common_steps_fmt,
                            entry.steps.toInt(),
                            formatNum(entry.steps, arabic)
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }

    deleteComment?.let { (postId, comment) ->
        ConfirmSheet(
            title = stringResource(R.string.com_delete_comment_title),
            message = stringResource(R.string.com_delete_comment_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                deleteCommentNow(postId, comment)
                deleteComment = null
            },
            onDismiss = { deleteComment = null }
        )
    }

    deletePost?.let { post ->
        ConfirmSheet(
            title = stringResource(R.string.com_delete_post_title),
            message = stringResource(R.string.com_delete_post_msg),
            confirmLabel = stringResource(R.string.common_delete),
            onConfirm = {
                deletePostNow(post)
                deletePost = null
            },
            onDismiss = { deletePost = null }
        )
    }
}

@Composable
private fun PostCard(
    post: PostEntity,
    arabic: Boolean,
    expanded: Boolean,
    comments: List<PostCommentEntity>,
    commentCount: Int?,
    countUnknown: Boolean = false,
    // D2 (R18): commentsLoaded — this thread has loaded at least once,
    // so its collapsed label shows the visible comments actually in
    // hand (comments.size) instead of the stored total, which still
    // counts blocked comments beyond the loaded window. Before the
    // first load nothing is in hand and commentCount is shown as
    // before. commentsFullyLoaded — a short page proved no older rows
    // exist, so no further *visible* comment can exist and "Load
    // earlier" hides even when the stored total is stale-high.
    commentsLoaded: Boolean = false,
    commentsFullyLoaded: Boolean = false,
    // D3 (R19): true when the thread's loaded (unfiltered) comments
    // include at least one from a blocked walker. PostCard receives
    // only the filtered list, so without this it cannot tell a
    // genuinely empty thread from one whose comments are all filtered
    // out — commentCount is the visible total and is 0 in both cases
    // once the window is complete.
    hasBlockedComments: Boolean = false,
    draft: String,
    commentErrorRes: Int?,
    loadingEarlier: Boolean,
    commentsLoading: Boolean = false,
    postingComment: Boolean,
    deleting: Boolean = false,
    // N3: this post's own delete error (M-11/M-14 pattern) — true
    // only when this post's delete failed; rendered inside the card.
    deleteError: Boolean = false,
    // A3-D3: this post's comment-delete errors, as (postId, commentId)
    // pairs (a SET upstream): PostCard checks pair membership per
    // comment, so several failed comment deletes each keep their own
    // error. The deleting set holds the per-comment "Deleting…"
    // indicators.
    deleteCommentErrorOwners: Set<Pair<Long, Long>> = emptySet(),
    deletingCommentIds: Set<Long> = emptySet(),
    // Strava shape: the real persisted kudos + the cached route points
    // for this post's walk (empty while the lazy load is in flight, or
    // when the walk has no route — no map renders then).
    // walkDurationSec / walkDistanceKm feed the Time + Pace columns;
    // both are null until the lazy walk load lands (see
    // loadWalkExtras, which fetches them via Features.getWalk) —
    // the columns are omitted, never faked.
    kudosCount: Int = 0,
    likedByMe: Boolean = false,
    routeSegments: List<List<Pair<Double, Double>>> = emptyList(),
    walkDurationSec: Int? = null,
    walkDistanceKm: Double? = null,
    kudosBusy: Boolean = false,
    kudosError: Boolean = false,
    onToggleKudos: () -> Unit = {},
    onDraftChange: (String) -> Unit,
    onToggleComments: () -> Unit,
    onLoadEarlier: () -> Unit,
    onAddComment: () -> Unit,
    onDeleteComment: (PostCommentEntity) -> Unit,
    onDeletePost: () -> Unit,
    // A3-D4: inline retries — re-attempt the delete for that comment /
    // post without Delete + confirm again.
    onRetryDeleteComment: (PostCommentEntity) -> Unit = {},
    onRetryDeletePost: () -> Unit = {}
) {
    // Locale digits for dates (L6): SimpleDateFormat with an "ar" locale
    // does not guarantee Arabic-Indic digits, so convert explicitly.
    // Pinned to Africa/Cairo (like Dates.timeOfDay): a post's time must
    // not shift with the device timezone.
    val dateText = remember(post.time, arabic) {
        val raw = SimpleDateFormat("d MMM yyyy, HH:mm", Locale(if (arabic) "ar" else "en")).apply {
            timeZone = TimeZone.getTimeZone(Dates.CAIRO)
        }.format(Date(post.time))
        if (arabic) toArabicDigits(raw) else raw
    }
    // Own posts are labelled "You" (L6).
    // R51/D6: a blank author (post made while the profile name
    // is empty) reads bare "You" for own posts, and the generic
    // "Walking buddy" for others' — never " · You" with a blank
    // hole before it. The avatar circle below shows this name's
    // first letter (a post has no photo to show).
    val authorText = if (post.author.isBlank()) {
        if (post.isMine) stringResource(R.string.common_you)
        else stringResource(R.string.chat_walker_fallback)
    } else post.author +
        if (post.isMine) " · " + stringResource(R.string.common_you) else ""
    // Pace (Strava's "8:32 /mi" shape, metric here): minutes per km
    // from the loaded walk, falling back to the post's stored
    // distanceKm when the walk has no gpsKm. Null when the walk is
    // not loaded (or has no usable duration/distance) — the Pace
    // column is then omitted, never faked (see loadWalkExtras).
    val paceText = if (walkDurationSec != null && walkDurationSec > 0) {
        val km = walkDistanceKm ?: post.distanceKm
        if (km != null) formatPaceMinPerKm(walkDurationSec, km, arabic) else null
    } else null
    // Labelled stats row (Strava's Distance / Time / Pace columns,
    // then the stored Steps / Calories). Text-only posts (walkId ==
    // null) have no walk, so they show only the stored stats; a post
    // with no stats at all shows no row. The walk cannot be loaded,
    // the row still renders from the stored stats alone.
    val stats = buildList {
        post.distanceKm?.let {
            add(
                R.string.com_stat_distance to
                    formatKm(it, arabic) + " " + stringResource(R.string.common_km)
            )
        }
        if (walkDurationSec != null && walkDurationSec > 0) {
            add(R.string.com_stat_time to formatDuration(walkDurationSec.toLong(), arabic))
        }
        paceText?.let {
            add(
                R.string.com_stat_pace to
                    stringResource(R.string.com_pace_fmt, it, stringResource(R.string.common_km))
            )
        }
        post.steps?.let {
            add(R.string.com_stat_steps to formatNum(it.toLong(), arabic))
        }
        post.kcal?.let {
            add(
                R.string.com_stat_kcal to
                    pluralStringResource(
                        R.plurals.com_walk_stats_kcal_fmt,
                        it.roundToInt(),
                        formatKcal(it, arabic)
                    )
            )
        }
    }
    // Defect 8: 24dp corners + soft elevation, 20dp padding, like
    // every other card in the app.
    Card(
        modifier = Modifier.fillMaxWidth().alpha(if (deleting) 0.5f else 1f),
        shape = MashyCardShape,
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Column(Modifier.padding(MashyCardPadding)) {
            if (deleting) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    Text(
                        text = stringResource(R.string.com_post_deleting),
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(start = 8.dp),
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(Modifier.height(8.dp))
            }
            // Strava header: avatar + name + time. The name shrinks to
            // one line (standing rule) instead of wrapping.
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = authorText.firstOrNull()?.uppercaseChar()?.toString() ?: "",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        textAlign = TextAlign.Center,
                        maxLines = 1
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = authorText,
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        dateText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                // Own posts can be deleted (M6), after a confirm sheet.
                if (post.isMine) {
                    TextButton(onClick = onDeletePost, enabled = !deleting) {
                        Text(
                            stringResource(R.string.common_delete),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            // N3: this post's own delete error (M-11/M-14 pattern): the
            // global banner is gone, so a failed delete is shown here,
            // on the post that failed, visible without expanding its
            // comments, and nowhere else.
            // A3-D4: with an inline Retry that re-attempts the delete
            // for this post (no Delete + confirm again). The error
            // text alone used to say "Try again" with no way to do so
            // except re-tapping Delete and re-confirming.
            if (deleteError) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = stringResource(R.string.com_post_delete_error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
                TextButton(
                    onClick = onRetryDeletePost,
                    enabled = !deleting
                ) {
                    Text(stringResource(R.string.common_retry))
                }
            }
            Spacer(Modifier.height(8.dp))
            // Title / text — Strava's bold activity title. User-written
            // body text, so it wraps like a chat message (D12's one-line
            // rule is for labels, not body content) — only the scale
            // changes here.
            Text(
                post.text,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            if (stats.isNotEmpty()) {
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    for ((labelRes, value) in stats) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = stringResource(labelRes),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            Text(
                                text = value,
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
            }
            // Route map — only when the walk actually has a route (2+
            // points). No points, no map area at all, never a placeholder
            // map. RouteMap renders the route on MapLibre/OpenFreeMap.
            if (routeSegments.sumOf { it.size } >= 2) {
                Spacer(Modifier.height(12.dp))
                RouteMap(
                    segments = routeSegments,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(180.dp)
                        .clip(RoundedCornerShape(16.dp))
                )
            }
            Spacer(Modifier.height(8.dp))
            // Kudos + comments row (Strava's bottom row): the kudos
            // button shows the real persisted count and fills when the
            // user has kudoed this post; the comments button keeps the
            // exact old label behaviour (count, red when unknown).
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                TextButton(
                    onClick = onToggleKudos,
                    enabled = !kudosBusy,
                    modifier = Modifier.weight(1f)
                ) {
                    if (kudosBusy) {
                        CircularProgressIndicator(modifier = Modifier.size(18.dp))
                    } else if (likedByMe) {
                        Icon(
                            imageVector = Icons.Filled.ThumbUp,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Outlined.ThumbUp,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = stringResource(R.string.com_kudos) + " · " +
                            formatNum(kudosCount.toLong(), arabic),
                        color = if (likedByMe) MaterialTheme.colorScheme.primary
                        else Color.Unspecified,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                TextButton(
                    onClick = onToggleComments,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.ChatBubbleOutline,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = if (expanded) stringResource(R.string.com_hide_comments)
                        else if (countUnknown) {
                            // Count failed to load: show no count at all
                            // rather than a stale or 0 count as fact. A
                            // successful reload (expanding the thread, or a
                            // fresh post list) restores the number.
                            stringResource(R.string.com_show_comments)
                        } else {
                            // D2 (R18): once loaded, the collapsed count is
                            // the visible comments actually in hand
                            // (comments.size — the filtered list), so it
                            // matches the thread that expands instead of the
                            // stored total, which still counts blocked
                            // comments beyond the loaded window and dropped
                            // after expanding. Before the first load the
                            // stored total is the only number available.
                            val count = if (commentsLoaded) comments.size else commentCount ?: 0
                            stringResource(R.string.com_show_comments) + " (" +
                                formatNum(count.toLong(), arabic) + ")"
                        },
                        // Count failed to load: the button itself turns red,
                        // so the failure is visible on the collapsed button
                        // instead of being undiscoverable until the thread is
                        // expanded — the plain label used to read exactly
                        // like a count that had not loaded yet. Expanding
                        // retries the load and reveals the per-post error
                        // if it fails again.
                        color = if (!expanded && countUnknown) MaterialTheme.colorScheme.error
                        else Color.Unspecified,
                        maxLines = 1,
                        softWrap = false,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            // This post's own kudos error: tapping Kudos again retries
            // (the button stays enabled), so no separate Retry is needed.
            if (kudosError) {
                Text(
                    text = stringResource(R.string.com_kudos_error),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall
                )
            }
            if (expanded) {
                if (commentsLoading && comments.isEmpty()) {
                    // Loading, not empty: without this the first expand
                    // flashed "No comments" until the load landed, even
                    // when comments existed.
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CircularProgressIndicator(modifier = Modifier.size(20.dp))
                        Text(
                            stringResource(R.string.common_loading),
                            maxLines = 1,
                            softWrap = false,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                } else if (commentErrorRes != null && comments.isEmpty()) {
                    // Failure, not empty: the error shows here, in place
                    // of the false empty state, instead of buried after
                    // the Add-comment button below.
                    Text(
                        stringResource(commentErrorRes),
                        color = MaterialTheme.colorScheme.error
                    )
                } else if (comments.isEmpty()) {
                    // D3 (R19, comment-level analogue of the feed's
                    // com_no_visible_posts): a thread whose loaded
                    // comments are all from blocked walkers must not
                    // claim it has no comments at all. hasBlockedComments
                    // is true only when the unfiltered loaded list is
                    // non-empty — the filtered list alone cannot tell
                    // the two apart, and neither can commentCount (the
                    // visible total, 0 in both cases once the window is
                    // complete). Before the first load the loading branch
                    // above wins; on a load failure the error branch
                    // above wins, so this branch only runs on a loaded
                    // thread.
                    Text(
                        stringResource(
                            if (hasBlockedComments) R.string.com_no_visible_comments
                            else R.string.com_no_comments
                        ),
                    )
                    // Escape hatch (same D3 reasoning as the feed's
                    // Load-more, R19): when the window is incomplete,
                    // older visible comments may still exist below the
                    // blocked latest page, so "Load earlier" stays
                    // reachable even with no visible comment on screen —
                    // same condition as in the non-empty branch below.
                    // With a complete window there is nothing older to
                    // load, so the message stands alone.
                    if (hasBlockedComments && !commentsFullyLoaded &&
                        (commentCount ?: 0) > comments.size
                    ) {
                        TextButton(onClick = onLoadEarlier, enabled = !loadingEarlier) {
                            Text(stringResource(R.string.com_load_earlier))
                        }
                    }
                } else {
                    // D2 (R18): "Load earlier" hides once no further
                    // *visible* comment can exist — proven by a short
                    // page (commentsFullyLoaded), not only by the stored
                    // total dropping to the loaded size, which a
                    // stale-high total or blocked rows beyond the window
                    // could keep true with nothing visible left to load.
                    if (!commentsFullyLoaded && (commentCount ?: 0) > comments.size) {
                        TextButton(onClick = onLoadEarlier, enabled = !loadingEarlier) {
                            Text(stringResource(R.string.com_load_earlier))
                        }
                    }
                    for (comment in comments) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                // Own comments are labelled "You" (L6).
                                // R51/D6: blank author — bare "You" for own
                                // comments, generic "Walking buddy" for
                                // others' (same as posts above).
                                Text(
                                    text = if (comment.author.isBlank()) {
                                        if (comment.isMine) stringResource(R.string.common_you)
                                        else stringResource(R.string.chat_walker_fallback)
                                    } else comment.author +
                                        if (comment.isMine) " · " + stringResource(R.string.common_you) else "",
                                    style = MaterialTheme.typography.labelLarge,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                if (comment.isMine) {
                                    // N2: disabled while this comment is
                                    // deleting — a second tap used to open
                                    // a second confirm sheet for a comment
                                    // already being deleted.
                                    TextButton(
                                        onClick = { onDeleteComment(comment) },
                                        enabled = comment.id !in deletingCommentIds
                                    ) {
                                        Text(stringResource(R.string.common_delete))
                                    }
                                }
                            }
                            Text(comment.text)
                            // Per-comment deleting indicator (M-14): the
                            // row shows "Deleting…" while its delete is in
                            // flight, instead of sitting unchanged.
                            if (comment.id in deletingCommentIds) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(modifier = Modifier.size(18.dp))
                                    Text(
                                        text = stringResource(R.string.com_comment_deleting),
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(start = 8.dp),
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            // This comment's own delete error (M-14 /
                            // A3-D3): the global banner is gone, so a
                            // failed delete is shown here, on the comment
                            // that failed, and another comment's success
                            // cannot clear it (pair membership in the
                            // error set, not a single owner).
                            // A3-D4: with an inline Retry that re-attempts
                            // the delete for this comment (no Delete +
                            // confirm again).
                            if ((post.id to comment.id) in deleteCommentErrorOwners) {
                                Text(
                                    text = stringResource(R.string.dt2_com_comment_delete_error),
                                    color = MaterialTheme.colorScheme.error,
                                    style = MaterialTheme.typography.bodySmall
                                )
                                TextButton(
                                    onClick = { onRetryDeleteComment(comment) },
                                    enabled = comment.id !in deletingCommentIds
                                ) {
                                    Text(stringResource(R.string.common_retry))
                                }
                            }
                            // Comment timestamp (L6), pinned to Cairo like
                            // the post timestamp above.
                            Text(
                                text = run {
                                    val raw = SimpleDateFormat(
                                        "d MMM yyyy, HH:mm",
                                        Locale(if (arabic) "ar" else "en")
                                    ).apply {
                                        timeZone = TimeZone.getTimeZone(Dates.CAIRO)
                                    }.format(Date(comment.time))
                                    if (arabic) toArabicDigits(raw) else raw
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                            if (!comment.isMine && comment.author == post.author) {
                                Text(
                                    text = stringResource(R.string.com_reply_by_author),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                    softWrap = false,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = draft,
                    onValueChange = onDraftChange,
                    placeholder = { Text(stringResource(R.string.com_comment_hint)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Spacer(Modifier.height(8.dp))
                Button(onClick = onAddComment, enabled = draft.isNotBlank() && !postingComment) {
                    Text(stringResource(R.string.com_add_comment))
                }
                // Shown here only when comments loaded: with an empty
                // thread the same error already shows above, in place of
                // "No comments", instead of being duplicated here.
                if (comments.isNotEmpty()) {
                    commentErrorRes?.let { res ->
                        Spacer(Modifier.height(4.dp))
                        Text(
                            stringResource(res),
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }
        }
    }
}

/**
 * Pace as "M:SS" per km (Strava's "8:32 /mi" shape, metric here), or
 * null when it cannot be computed honestly (no/zero distance or
 * duration). Never throws, never invents a pace.
 */
private fun formatPaceMinPerKm(durationSec: Int, km: Double, arabic: Boolean): String? {
    if (durationSec <= 0 || km <= 0.0) return null
    val totalSecPerKm = durationSec / km
    val minutes = (totalSecPerKm / 60).toInt()
    val seconds = (totalSecPerKm % 60).roundToInt()
    // 59.6s rounds to 60 — carry into the next minute ("8:60" is nonsense).
    val (m, s) = if (seconds >= 60) minutes + 1 to 0 else minutes to seconds
    val text = "%d:%02d".format(Locale.US, m, s)
    return if (arabic) toArabicDigits(text) else text
}
