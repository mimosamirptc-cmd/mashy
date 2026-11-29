package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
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
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.Constants
import com.mashy.walkers.data.Dates
import com.mashy.walkers.data.PostCommentEntity
import com.mashy.walkers.data.PostEntity
import com.mashy.walkers.data.WalkEntity
import com.mashy.walkers.ui.ConfirmSheet
import com.mashy.walkers.ui.formatKcal
import com.mashy.walkers.ui.formatKm
import com.mashy.walkers.ui.formatNum
import com.mashy.walkers.ui.navigation.navigateToChat
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val PAGE_SIZE = 20

/**
 * Community feed: composer at the TOP (with walk stats attached when sharing
 * from a walk), paginated posts, expandable comment threads, groups with
 * Join/Leave + group chat entry, routes, leaderboard (Weekly/Monthly) and
 * teams whose totals come from live walker weekly paces — never invented.
 *
 * @param shareWalkId when set, the composer attaches that walk's stats.
 */
@Composable
fun CommunityScreen(navController: NavController, shareWalkId: Long? = null) {
    val repository = AppContainer.repository
    val features = AppContainer.features
    val scope = rememberCoroutineScope()

    val groups by features.groupsFlow().collectAsState(initial = emptyList())
    val routes by features.routesFlow().collectAsState(initial = emptyList())
    val profile by repository.profileFlow().collectAsState(initial = null)
    val arabic = profile?.language == "ar"

    // ---- composer ------------------------------------------------------------
    var composerText by remember { mutableStateOf("") }
    var posting by remember { mutableStateOf(false) }
    var composerStatus by remember { mutableStateOf<Int?>(null) }
    var attachedWalk by remember { mutableStateOf<WalkEntity?>(null) }

    LaunchedEffect(shareWalkId) {
        if (shareWalkId != null) {
            attachedWalk = repository.walksPage(200, 0)
                .firstOrNull { it.id == shareWalkId }
        }
    }

    // ---- posts (paginated) ---------------------------------------------------
    var posts by remember { mutableStateOf<List<PostEntity>>(emptyList()) }
    var postsOffset by remember { mutableStateOf(0) }
    var postsLoading by remember { mutableStateOf(false) }
    var postsHasMore by remember { mutableStateOf(true) }
    var postsLoaded by remember { mutableStateOf(false) }

    fun loadPosts(reset: Boolean) {
        scope.launch {
            postsLoading = true
            try {
                val offset = if (reset) 0 else postsOffset
                val page = features.postsPage(PAGE_SIZE, offset)
                posts = if (reset) page else posts + page
                postsOffset = offset + page.size
                postsHasMore = page.size == PAGE_SIZE
                postsLoaded = true
            } finally {
                postsLoading = false
            }
        }
    }

    LaunchedEffect(Unit) { loadPosts(reset = true) }

    // ---- leaderboard ---------------------------------------------------------
    var boardMonthly by remember { mutableStateOf(false) }
    var board by remember { mutableStateOf<List<com.mashy.walkers.data.MashyFeatures.BoardEntry>>(emptyList()) }
    var boardLoading by remember { mutableStateOf(false) }

    LaunchedEffect(boardMonthly) {
        boardLoading = true
        try {
            val today = Dates.todayLocalDate()
            board = if (boardMonthly) {
                features.monthlyBoard(today.year, today.monthValue)
            } else {
                features.weeklyBoard(Dates.weekStart(today))
            }
        } finally {
            boardLoading = false
        }
    }

    // Teams: seeded group names; members are the seeded walkers partitioned
    // deterministically, totals are the live weekly-board steps per member.
    val teams = remember(groups, board) {
        if (groups.isEmpty() || board.isEmpty()) emptyList()
        else {
            groups.mapIndexed { index, group ->
                val members = board.filter { entry ->
                    entry.walkerId != "me" &&
                        (entry.walkerId.hashCode() and Int.MAX_VALUE) % groups.size == index
                }
                val meEntry = board.firstOrNull { it.isMe }
                val total = members.sumOf { it.steps } +
                    if (index == 0 && meEntry != null) meEntry.steps else 0L
                group.name to total
            }
        }
    }

    // ---- comment state (per post) --------------------------------------------
    val expanded = remember { mutableStateMapOf<Long, Boolean>() }
    val comments = remember { mutableStateMapOf<Long, List<PostCommentEntity>>() }
    val commentCounts = remember { mutableStateMapOf<Long, Int>() }
    val commentDrafts = remember { mutableStateMapOf<Long, String>() }
    var deleteComment by remember { mutableStateOf<Pair<Long, PostCommentEntity>?>(null) }
    var groupError by remember { mutableStateOf(false) }
    var commentErrorId by remember { mutableStateOf<Long?>(null) }

    fun loadComments(postId: Long) {
        scope.launch {
            comments[postId] = features.latestComments(postId)
            commentCounts[postId] = features.commentsCount(postId)
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = stringResource(R.string.com_title),
                style = MaterialTheme.typography.headlineMedium,
                modifier = Modifier.padding(top = 16.dp)
            )
        }

        // ---- composer at the TOP ---------------------------------------------
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    attachedWalk?.let { walk ->
                        val km = walk.gpsKm ?: Constants.kmForSteps(walk.steps)
                        Text(
                            text = stringResource(R.string.com_attached_walk) + ": " +
                                stringResource(
                                    R.string.com_walk_stats_fmt,
                                    formatNum(walk.steps.toLong(), arabic),
                                    formatKm(km, arabic),
                                    formatKcal(Constants.kcalForSteps(walk.steps, profile?.weightKg ?: Constants.DEFAULT_WEIGHT_KG), arabic)
                                ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                    OutlinedTextField(
                        value = composerText,
                        onValueChange = { composerText = it; composerStatus = null },
                        placeholder = { Text(stringResource(R.string.com_composer_hint)) },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2
                    )
                    Spacer(Modifier.height(8.dp))
                    composerStatus?.let {
                        Text(stringResource(it))
                        Spacer(Modifier.height(8.dp))
                    }
                    Button(
                        enabled = !posting,
                        onClick = {
                            if (composerText.isBlank()) {
                                composerStatus = R.string.com_post_empty
                                return@Button
                            }
                            posting = true
                            scope.launch {
                                try {
                                    features.createPost(composerText, walkId = shareWalkId)
                                    composerText = ""
                                    composerStatus = R.string.com_posted
                                    loadPosts(reset = true)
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
        }

        // ---- posts -------------------------------------------------------------
        item {
            Text(
                text = stringResource(R.string.com_posts),
                style = MaterialTheme.typography.titleMedium
            )
        }
        if (!postsLoaded) {
            item { Text(stringResource(R.string.common_loading)) }
        } else if (posts.isEmpty()) {
            item { Text(stringResource(R.string.com_no_posts)) }
        }
        items(posts, key = { it.id }) { post ->
            PostCard(
                post = post,
                arabic = arabic,
                expanded = expanded[post.id] == true,
                comments = comments[post.id] ?: emptyList(),
                commentCount = commentCounts[post.id],
                draft = commentDrafts[post.id] ?: "",
                commentError = commentErrorId == post.id,
                onDraftChange = { commentDrafts[post.id] = it },
                onToggleComments = {
                    val now = expanded[post.id] != true
                    expanded[post.id] = now
                    if (now) loadComments(post.id)
                },
                onLoadEarlier = {
                    scope.launch {
                        val oldest = comments[post.id]?.firstOrNull()?.id ?: return@launch
                        val earlier = features.earlierComments(post.id, oldest)
                        if (earlier.isNotEmpty()) {
                            comments[post.id] = earlier + (comments[post.id] ?: emptyList())
                        }
                    }
                },
                onAddComment = {
                    val text = commentDrafts[post.id] ?: ""
                    if (text.isBlank()) return@PostCard
                    scope.launch {
                        try {
                            features.addComment(post.id, text)
                            commentDrafts[post.id] = ""
                            commentErrorId = null
                            loadComments(post.id)
                        } catch (e: Exception) {
                            commentErrorId = post.id
                        }
                    }
                },
                onDeleteComment = { comment ->
                    deleteComment = post.id to comment
                }
            )
        }
        if (postsHasMore && postsLoaded) {
            item {
                OutlinedButton(
                    enabled = !postsLoading,
                    onClick = { loadPosts(reset = false) },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.common_load_more))
                }
            }
        }

        // ---- groups --------------------------------------------------------------
        // No empty-state text exists for groups: hide the header entirely when
        // there is nothing to show, instead of a bare heading over blank space.
        if (groups.isNotEmpty()) {
            item {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.com_groups),
                    style = MaterialTheme.typography.titleMedium
                )
                if (groupError) {
                    Text(
                        stringResource(R.string.dt2_com_group_error),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
        items(groups, key = { it.id }) { group ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(group.name, style = MaterialTheme.typography.titleMedium)
                    Text(
                        text = group.area + " · " +
                            stringResource(R.string.com_members_fmt, group.memberCount),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    try {
                                        features.joinGroup(group.id, !group.joined)
                                        groupError = false
                                    } catch (e: Exception) {
                                        groupError = true
                                    }
                                }
                            }
                        ) {
                            Text(
                                if (group.joined) stringResource(R.string.com_leave)
                                else stringResource(R.string.com_join)
                            )
                        }
                        if (group.joined) {
                            Button(
                                onClick = {
                                    navController.navigateToChat(group.id, true, group.name)
                                }
                            ) {
                                Text(stringResource(R.string.com_open_chat))
                            }
                        }
                    }
                }
            }
        }

        // ---- routes ----------------------------------------------------------------
        if (routes.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.com_routes),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
        items(routes, key = { it.id }) { route ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    Text(route.name)
                    Text(
                        route.area,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Text(
                    stringResource(
                        R.string.com_route_km_fmt,
                        formatKm(route.distanceKm, arabic)
                    )
                )
            }
        }

        // ---- leaderboard -----------------------------------------------------------
        item {
            Text(
                text = stringResource(R.string.com_leaderboard),
                style = MaterialTheme.typography.titleMedium
            )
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
        } else if (board.isEmpty()) {
            item { Text(stringResource(R.string.com_no_board)) }
        }
        items(board.withIndex().toList(), key = { it.value.walkerId }) { (index, entry) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    "${index + 1}. " + if (entry.isMe) stringResource(R.string.common_you)
                    else entry.name,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    formatNum(entry.steps, arabic) + " " +
                        stringResource(R.string.common_steps)
                )
            }
        }

        // ---- teams -------------------------------------------------------------------
        if (teams.isNotEmpty()) {
            item {
                Text(
                    text = stringResource(R.string.com_teams),
                    style = MaterialTheme.typography.titleMedium
                )
            }
        }
        items(teams) { (teamName, total) ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(teamName, modifier = Modifier.weight(1f))
                Text(
                    stringResource(
                        R.string.com_team_total_fmt,
                        formatNum(total, arabic)
                    )
                )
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
                scope.launch {
                    features.deleteComment(comment.id, postId)
                    loadComments(postId)
                }
                deleteComment = null
            },
            onDismiss = { deleteComment = null }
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
    draft: String,
    commentError: Boolean,
    onDraftChange: (String) -> Unit,
    onToggleComments: () -> Unit,
    onLoadEarlier: () -> Unit,
    onAddComment: () -> Unit,
    onDeleteComment: (PostCommentEntity) -> Unit
) {
    val dateText = remember(post.time) {
        SimpleDateFormat("d MMM yyyy, HH:mm", Locale(if (arabic) "ar" else "en")).format(Date(post.time))
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(post.author, style = MaterialTheme.typography.titleMedium)
            Text(
                dateText,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(8.dp))
            Text(post.text)
            if (post.steps != null) {
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(
                        R.string.com_walk_stats_fmt,
                        formatNum(post.steps!!.toLong(), arabic),
                        formatKm(post.distanceKm ?: 0.0, arabic),
                        formatKcal(post.kcal ?: 0.0, arabic)
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
            Spacer(Modifier.height(8.dp))
            TextButton(onClick = onToggleComments) {
                Text(
                    if (expanded) stringResource(R.string.com_hide_comments)
                    else {
                        val count = commentCount ?: 0
                        stringResource(R.string.com_show_comments) + " (" +
                            formatNum(count.toLong(), arabic) + ")"
                    }
                )
            }
            if (expanded) {
                if (comments.isEmpty()) {
                    Text(stringResource(R.string.com_no_comments))
                } else {
                    if ((commentCount ?: 0) > comments.size) {
                        TextButton(onClick = onLoadEarlier) {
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
                                Text(
                                    text = comment.author,
                                    style = MaterialTheme.typography.labelLarge,
                                    modifier = Modifier.weight(1f)
                                )
                                if (comment.isMine) {
                                    TextButton(onClick = { onDeleteComment(comment) }) {
                                        Text(stringResource(R.string.common_delete))
                                    }
                                }
                            }
                            Text(comment.text)
                            if (!comment.isMine && comment.author == post.author) {
                                Text(
                                    text = stringResource(R.string.com_reply_by_author),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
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
                Button(onClick = onAddComment, enabled = draft.isNotBlank()) {
                    Text(stringResource(R.string.com_add_comment))
                }
                if (commentError) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        stringResource(R.string.dt2_com_comment_error),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}
