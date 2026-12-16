package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import com.mashy.walkers.data.AppPrefs
import com.mashy.walkers.data.FirestoreRepository
import com.mashy.walkers.data.LeaderboardPeriod
import com.mashy.walkers.data.LeaderboardTotals
import com.mashy.walkers.ui.MashyCard
import com.mashy.walkers.ui.MashyCardGap
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.formatNum
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/**
 * Opt-in step ranking: today / this week (Saturday start) / this
 * month, most steps first. Nothing is published until the user
 * joins; leaving deletes the public row.
 */
@Composable
fun LeaderboardScreen(navController: NavController) {
    val context = LocalContext.current
    val repository = AppContainer.repository
    val firestore = AppContainer.firestoreRepository
    val scope = rememberCoroutineScope()
    val profile by repository.profileFlow().collectAsState(initial = null)
    val authUser by AppContainer.authRepository.currentUser.collectAsState()
    val arabic = profile?.language == "ar"
    val uid = profile?.firebaseUid.orEmpty()
    val signedIn = authUser != null && uid.isNotBlank() && authUser?.uid == uid

    var period by remember { mutableStateOf(LeaderboardPeriod.DAY) }
    var totals by remember { mutableStateOf<LeaderboardTotals?>(null) }
    var totalsError by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf(false) }
    var reloadKey by remember { mutableStateOf(0) }

    // Joined-state from the server row existence, never the
    // device-local pref (reinstall / other phone / deleted
    // elsewhere would lie). null = still checking.
    val ownRowFlow = remember(uid, signedIn, reloadKey) {
        if (signedIn) firestore.observeOwnLeaderboardRow(uid)
        else kotlinx.coroutines.flow.emptyFlow<Result<Boolean>>()
    }
    val ownRowResult by ownRowFlow.collectAsState(initial = null)
    val joined: Boolean? = ownRowResult?.getOrNull()
    val joinedError = ownRowResult?.isFailure == true
    // Keep the local mirror (used by the background resync) in
    // step with the server truth.
    LaunchedEffect(joined, uid) {
        if (joined != null && uid.isNotBlank()) {
            AppPrefs.setLeaderboardOptIn(context, uid, joined)
        }
    }

    LaunchedEffect(uid, signedIn, reloadKey) {
        totalsError = false
        totals = try {
            repository.leaderboardTotals()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            totalsError = true
            null
        }
    }

    // Refresh my row on open so today's steps are current —
    // only when the server says I actually joined.
    var rowRefreshed by remember(uid) { mutableStateOf(false) }
    LaunchedEffect(signedIn, joined, totals, profile) {
        val p = profile
        val t = totals
        if (signedIn && joined == true && p != null && t != null &&
            !rowRefreshed
        ) {
            rowRefreshed = true
            val level = try {
                repository.cloudProfileStats().level
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                1
            }
            firestore.syncLeaderboard(p, t, level)
        }
    }

    val entriesFlow = remember(period, totals?.keyFor(period), reloadKey) {
        val key = totals?.keyFor(period)
        if (key == null) {
            kotlinx.coroutines.flow.emptyFlow<Result<List<FirestoreRepository.LeaderboardEntry>>>()
        } else {
            firestore.observeLeaderboard(period, key)
        }
    }
    val entriesResult by entriesFlow.collectAsState(initial = null)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = MashyScreenSidePadding, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(MashyCardGap)
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { navController.popBackStack() }) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = null)
            }
            Text(
                text = stringResource(R.string.lb_title),
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(
                selected = period == LeaderboardPeriod.DAY,
                onClick = { period = LeaderboardPeriod.DAY },
                label = { Text(stringResource(R.string.lb_day)) }
            )
            FilterChip(
                selected = period == LeaderboardPeriod.WEEK,
                onClick = { period = LeaderboardPeriod.WEEK },
                label = { Text(stringResource(R.string.lb_week)) }
            )
            FilterChip(
                selected = period == LeaderboardPeriod.MONTH,
                onClick = { period = LeaderboardPeriod.MONTH },
                label = { Text(stringResource(R.string.lb_month)) }
            )
        }

        totals?.let { t ->
            Text(
                text = stringResource(
                    R.string.lb_my_steps,
                    formatNum(t.dailySteps, arabic),
                    formatNum(t.weeklySteps, arabic),
                    formatNum(t.monthlySteps, arabic)
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        if (!signedIn) {
            MashyCard {
                Text(stringResource(R.string.lb_sign_in))
            }
        } else if (joinedError) {
            MashyCard {
                Text(
                    text = stringResource(R.string.lb_joined_error),
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { reloadKey++ }) {
                    Text(stringResource(R.string.lb_retry))
                }
            }
        } else if (joined == true) {
            // Already joined: no join card, just status + leave.
            MashyCard {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = stringResource(R.string.lb_joined),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    OutlinedButton(
                        enabled = !busy,
                        onClick = {
                            if (busy) return@OutlinedButton
                            busy = true
                            actionError = false
                            scope.launch {
                                val ok = firestore.deleteLeaderboard(uid)
                                if (ok) {
                                    AppPrefs.setLeaderboardOptIn(
                                        context, uid, false
                                    )
                                } else {
                                    actionError = true
                                }
                                busy = false
                            }
                        }
                    ) { Text(stringResource(R.string.lb_leave)) }
                }
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator()
                }
                if (actionError) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.lb_action_error),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        } else if (joined == null) {
            CircularProgressIndicator()
        } else {
            // joined == false: offer joining.
            MashyCard {
                Text(
                    text = stringResource(R.string.lb_join_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.lb_join_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(12.dp))
                run {
                    Button(
                        enabled = !busy && profile != null && totals != null,
                        onClick = {
                            val p = profile ?: return@Button
                            val t = totals ?: return@Button
                            if (busy) return@Button
                            busy = true
                            actionError = false
                            scope.launch {
                                val level = try {
                                    repository.cloudProfileStats().level
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    1
                                }
                                val ok = firestore.syncLeaderboard(p, t, level)
                                if (ok) {
                                    AppPrefs.setLeaderboardOptIn(context, uid, true)
                                    // Server row now exists; the
                                    // own-row listener flips joined.
                                } else {
                                    actionError = true
                                }
                                busy = false
                            }
                        }
                    ) { Text(stringResource(R.string.lb_join)) }
                }
                if (busy) {
                    Spacer(Modifier.height(8.dp))
                    CircularProgressIndicator()
                }
                if (actionError) {
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.lb_action_error),
                        color = MaterialTheme.colorScheme.error
                    )
                }
            }
        }

        when {
            !signedIn -> Unit
            totalsError -> MashyCard {
                Text(
                    text = stringResource(R.string.lb_totals_error),
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { reloadKey++ }) {
                    Text(stringResource(R.string.lb_retry))
                }
            }
            totals == null -> CircularProgressIndicator()
            entriesResult == null -> CircularProgressIndicator()
            entriesResult!!.isFailure -> MashyCard {
                Text(
                    text = stringResource(R.string.lb_error),
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(onClick = { reloadKey++ }) {
                    Text(stringResource(R.string.lb_retry))
                }
            }
            entriesResult!!.getOrNull().isNullOrEmpty() -> MashyCard {
                Text(stringResource(R.string.lb_empty))
            }
            else -> entriesResult!!.getOrThrow().forEachIndexed { index, entry ->
                MashyCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "#${formatNum(index + 1, arabic)}  ${entry.name}" +
                                    if (entry.uid == uid) {
                                        " · " + stringResource(R.string.lb_you)
                                    } else {
                                        ""
                                    },
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = if (entry.uid == uid) {
                                    FontWeight.Bold
                                } else {
                                    FontWeight.Normal
                                }
                            )
                            Text(
                                text = listOf(entry.city, stringResource(
                                    R.string.lb_level,
                                    formatNum(entry.level, arabic)
                                )).filter { it.isNotBlank() }.joinToString(" · "),
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = stringResource(
                                R.string.lb_steps,
                                formatNum(entry.stepsFor(period), arabic)
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }
    }
}
