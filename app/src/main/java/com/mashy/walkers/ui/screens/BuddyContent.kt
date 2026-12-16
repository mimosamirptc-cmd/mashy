package com.mashy.walkers.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mashy.walkers.R
import com.mashy.walkers.data.FirestoreRepository.CloudWalkRequest
import com.mashy.walkers.data.RequestKind
import com.mashy.walkers.data.RequestStatus
import com.mashy.walkers.ui.MashyScreenSidePadding
import com.mashy.walkers.ui.design.BannerTone
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.InlineBanner
import com.mashy.walkers.ui.design.LabelChip
import com.mashy.walkers.ui.design.PrimaryButton
import com.mashy.walkers.ui.design.SegmentedTabs
import com.mashy.walkers.ui.design.StateKind
import com.mashy.walkers.ui.design.StateView
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing

/**
 * R3b stateless Buddy shell: title, الآن · مجدول · المحادثات
 * SegmentedTabs, offline banner, honest push note, then the
 * tab content slot. BuddySignedIn is the thin stateful wrapper
 * (Firestore streams, guards, banners); screenshots render
 * this shell with sample rows labelled مثال/Example.
 */
data class BuddyContentState(
    val tab: Int = 0,
    val online: Boolean = true,
    val pushNote: String = "",
    val isSample: Boolean = false,
    val chatsUnreadCount: Int = 0
)

@Composable
fun BuddyContent(
    state: BuddyContentState,
    onTab: (Int) -> Unit = {},
    onRefresh: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(
                horizontal = MashyScreenSidePadding, vertical = 8.dp
            ),
            verticalAlignment = Alignment.CenterVertically
        ) {
            FitText(
                text = stringResource(R.string.buddy_title),
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.Bold)
            )
            if (state.isSample) {
                LabelChip(stringResource(R.string.design_catalog_example))
            }
            IconButton(onClick = onRefresh) {
                Icon(
                    Icons.Filled.Refresh,
                    contentDescription = stringResource(
                        R.string.buddy_refresh
                    )
                )
            }
        }
        SegmentedTabs(
            options = listOf(
                stringResource(R.string.buddy_tab_quick),
                stringResource(R.string.buddy_tab_scheduled),
                stringResource(R.string.buddy_tab_chats)
            ),
            selectedIndex = state.tab,
            onSelect = onTab,
            badges = listOf(0, 0, state.chatsUnreadCount),
            modifier = Modifier.padding(
                horizontal = MashyScreenSidePadding
            )
        )
        if (!state.online) {
            InlineBanner(
                text = stringResource(R.string.buddy_offline_banner),
                tone = BannerTone.WARNING,
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding, vertical = 4.dp
                )
            )
        }
        if (state.pushNote.isNotBlank()) {
            Text(
                text = state.pushNote,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(
                    horizontal = MashyScreenSidePadding, vertical = 8.dp
                )
            )
        }
        content()
    }
}

/** Screenshot sample kinds for Buddy (labelled مثال/Example). */
enum class BuddySampleKind {
    NOW_REQUESTS, NOW_EMPTY, SIGNED_OUT, ERROR,
    SCHEDULED, CHATS, ACCEPTED
}

/**
 * Sample Buddy screen for Roborazzi: same shell and design
 * components as production, sample data clearly labelled.
 * Never shipped as real people — debug screenshot use only.
 */
@Composable
fun BuddySampleContent(
    kind: BuddySampleKind,
    arabic: Boolean,
    // Labelled example defaults to the granted-permission
    // note; production BuddyContent receives its pushNote
    // already gated by BuddyScreen.
    notificationsGranted: Boolean = true
) {
    val colors = LocalMashyColors.current
    if (kind == BuddySampleKind.SIGNED_OUT) {
        Column(Modifier.fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(
                    horizontal = MashyScreenSidePadding, vertical = 8.dp
                ),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.buddy_title),
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.weight(1f)
                )
                LabelChip(
                    stringResource(R.string.design_catalog_example)
                )
            }
            SignInGate(onSignIn = {})
        }
        return
    }
    val tab = when (kind) {
        BuddySampleKind.SCHEDULED -> 1
        BuddySampleKind.CHATS -> 2
        else -> 0
    }
    BuddyContent(
        state = BuddyContentState(
            tab = tab,
            online = true,
            pushNote = stringResource(
                if (notificationsGranted) {
                    R.string.buddy_push_note
                } else {
                    R.string.buddy_push_note_no_permission
                }
            ),
            isSample = true
        )
    ) {
        Column(
            modifier = Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(MashySpacing.screenMargin),
            verticalArrangement = Arrangement.spacedBy(
                MashySpacing.cardGap
            )
        ) {
            when (kind) {
                BuddySampleKind.ERROR -> StateView(
                    kind = StateKind.ERROR,
                    title = stringResource(R.string.buddy_load_error),
                    actionLabel = stringResource(R.string.retry),
                    onAction = {}
                )
                BuddySampleKind.NOW_EMPTY -> {
                    PrimaryButton(
                        text = stringResource(R.string.buddy_request_now),
                        onClick = {}
                    )
                    Text(
                        text = stringResource(R.string.buddy_no_nearby),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.onSurfaceVariant
                    )
                }
                BuddySampleKind.NOW_REQUESTS -> {
                    PrimaryButton(
                        text = stringResource(R.string.buddy_request_now),
                        onClick = {}
                    )
                    FitText(
                        text = stringResource(
                            R.string.buddy_incoming_title
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface
                    )
                    IncomingRequestCard(
                        row = sampleIncomingRow(arabic, planned = false),
                        arabic = arabic,
                        accepting = false,
                        acceptEnabled = true,
                        onAccept = {}
                    )
                }
                BuddySampleKind.SCHEDULED -> {
                    PrimaryButton(
                        text = stringResource(R.string.buddy_publish),
                        onClick = {}
                    )
                    FitText(
                        text = stringResource(R.string.buddy_my_requests),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface
                    )
                    OpenPlannedRequestCard(
                        request = sampleOwnPlanned(arabic),
                        arabic = arabic,
                        onCancel = {}
                    )
                    FitText(
                        text = stringResource(
                            R.string.buddy_people_requests
                        ),
                        style = MaterialTheme.typography.titleLarge,
                        color = colors.onSurface
                    )
                    IncomingRequestCard(
                        row = sampleIncomingRow(arabic, planned = true),
                        arabic = arabic,
                        accepting = false,
                        acceptEnabled = true,
                        onAccept = {}
                    )
                    DesignCard {
                        FitText(
                            text = stringResource(
                                R.string.buddy_archive_title
                            ),
                            style = MaterialTheme.typography.titleMedium,
                            color = colors.onSurface
                        )
                    }
                }
                BuddySampleKind.CHATS -> {
                    ChatRowCard(
                        chat = BuddyChatRow(
                            request = sampleOwnPlanned(arabic).copy(
                                status = RequestStatus.ACCEPTED.name
                            ),
                            otherUid = "sample",
                            otherName = if (arabic) "سارة" else "Sara"
                        ),
                        arabic = arabic,
                        previewState =
                            BuddyViewModel.Companion.PreviewState.READY,
                        previewText = if (arabic) {
                            "تمام، نتقابل عند البوابة"
                        } else {
                            "Great, see you at the gate"
                        },
                        previewTimeMs =
                            System.currentTimeMillis() - 5 * 60_000L,
                        onOpenChat = {}
                    )
                }
                BuddySampleKind.ACCEPTED -> {
                    // BZ2 accepted card with match line
                    // (labelled مثال/Example by the shell).
                    CloudAcceptedRequestCard(
                        request = sampleOwnPlanned(arabic).copy(
                            kind = RequestKind.NOW.name,
                            status = RequestStatus.ACCEPTED.name,
                            accepterUid = "sample",
                            accepterName = if (arabic) {
                                "سارة"
                            } else {
                                "Sara"
                            },
                            createdAt = System.currentTimeMillis() -
                                5 * 60_000L
                        ),
                        myUid = "sample-me",
                        arabic = arabic,
                        routes = emptyList(),
                        onMessage = { _, _ -> },
                        onStartWalk = {},
                        onCancel = {},
                        matchLineOverride =
                            BuddyViewModel.Companion
                                .AcceptedMatchLine(
                                    district = if (arabic) {
                                        "المعادي"
                                    } else {
                                        "Maadi"
                                    },
                                    approxDistanceKm = 1.5,
                                    name = if (arabic) {
                                        "سارة"
                                    } else {
                                        "Sara"
                                    },
                                    viewerIsCreator = true
                                )
                    )
                }
                BuddySampleKind.SIGNED_OUT -> Unit
            }
        }
    }
}

/** Sample incoming row for screenshots (labelled مثال). */
private fun sampleIncomingRow(
    arabic: Boolean,
    planned: Boolean
): BuddyRequestRow {
    val nowMs = System.currentTimeMillis()
    val request = CloudWalkRequest(
        id = "sample-incoming",
        creatorUid = "sample",
        creatorName = if (arabic) "سارة" else "Sara",
        kind = if (planned) RequestKind.PLANNED.name
        else RequestKind.NOW.name,
        date = "2026-12-12",
        time = "18:00",
        area = if (arabic) "المعادي" else "Maadi",
        district = if (arabic) "المعادي" else "Maadi",
        status = RequestStatus.OPEN.name,
        createdAt = nowMs - 5 * 60_000L,
        expiresAt = nowMs + 25 * 60_000L
    )
    return BuddyViewModel.requestRow(request, nowMs, 1.2)
}

/** Sample own planned request for screenshots (labelled مثال). */
private fun sampleOwnPlanned(arabic: Boolean): CloudWalkRequest =
    CloudWalkRequest(
        id = "sample-own",
        creatorUid = "sample-me",
        kind = RequestKind.PLANNED.name,
        date = "2026-12-13",
        time = "18:00",
        area = if (arabic) "المعادي" else "Maadi",
        district = if (arabic) "المعادي" else "Maadi",
        status = RequestStatus.OPEN.name,
        createdAt = System.currentTimeMillis() - 60 * 60_000L
    )
