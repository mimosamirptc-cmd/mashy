package com.mashy.walkers.ui.design

import androidx.compose.foundation.background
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
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.LocalFireDepartment
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.mashy.walkers.BuildConfig
import com.mashy.walkers.R
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing
import com.mashy.walkers.ui.theme.MashyTheme

/**
 * R1 debug-only design catalog: every component in all states with
 * sample data clearly labelled "مثال / Example". Gated on
 * BuildConfig.DEBUG and never wired into navigation; in release
 * it early-returns and is unreachable. Screenshot tests render it.
 */
@Composable
fun DesignCatalogScreen(modifier: Modifier = Modifier) {
    if (!BuildConfig.DEBUG) return
    val colors = LocalMashyColors.current
    var tab by remember { mutableIntStateOf(0) }
    var chipSelected by remember { mutableStateOf(true) }
    var showSheet by remember { mutableStateOf(false) }
    var switchOn by remember { mutableStateOf(true) }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(MashySpacing.l),
        verticalArrangement = Arrangement.spacedBy(MashySpacing.m)
    ) {
        Row {
            Text(
                text = stringResource(R.string.design_catalog_title),
                style = MaterialTheme.typography.headlineMedium,
                color = colors.onSurface,
                modifier = Modifier.weight(1f)
            )
            MashyChip(
                label = stringResource(R.string.design_catalog_example),
                selected = true,
                onClick = {}
            )
        }

        MetricHero(
            value = "٨٬٤٢٠",
            unit = stringResource(R.string.design_catalog_steps_today),
            label = stringResource(R.string.design_catalog_steps_today),
            source = MetricSource.PHONE_SENSOR,
            progress = 0.84f,
            progressCaption = stringResource(
                R.string.design_catalog_of_goal_fmt, "١٠٬٠٠٠"
            )
        )

        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.m)) {
            MetricTile(
                icon = Icons.Outlined.Place,
                value = "٦٫٢ كم",
                label = stringResource(R.string.design_catalog_distance),
                color = colors.metricDistance,
                onClick = {},
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                icon = Icons.Outlined.LocalFireDepartment,
                value = "٣١٠",
                label = stringResource(R.string.design_catalog_calories),
                color = colors.metricCalories,
                onClick = {},
                modifier = Modifier.weight(1f)
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.m)) {
            MetricTile(
                icon = Icons.Outlined.Bedtime,
                value = "٧:٣٠",
                label = stringResource(R.string.design_catalog_sleep),
                color = colors.metricSleep,
                modifier = Modifier.weight(1f)
            )
            MetricTile(
                icon = Icons.Outlined.WaterDrop,
                value = "٥ / ٨",
                label = stringResource(R.string.design_catalog_water),
                color = colors.metricWater,
                modifier = Modifier.weight(1f)
            )
        }

        ProgressRing(progress = 0.84f) {
            Column {
                Text(
                    text = "٨٤٪",
                    style = MaterialTheme.typography.headlineMedium,
                    color = colors.onSurface
                )
            }
        }

        PrimaryButton(
            text = stringResource(R.string.design_catalog_start_walk),
            onClick = {}
        )
        PrimaryButton(
            text = stringResource(R.string.design_catalog_loading),
            onClick = {},
            loading = true
        )
        SecondaryButton(
            text = stringResource(R.string.design_catalog_later),
            onClick = {}
        )
        TextButton(
            text = stringResource(R.string.design_catalog_skip),
            onClick = {}
        )

        SegmentedTabs(
            options = listOf(
                stringResource(R.string.design_catalog_week),
                stringResource(R.string.design_catalog_month),
                stringResource(R.string.design_catalog_year)
            ),
            selectedIndex = tab,
            onSelect = { tab = it }
        )
        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
            MashyChip(
                label = stringResource(R.string.design_catalog_week),
                selected = chipSelected,
                onClick = { chipSelected = true }
            )
            MashyChip(
                label = stringResource(R.string.design_catalog_month),
                selected = !chipSelected,
                onClick = { chipSelected = false }
            )
        }

        ListRow(
            title = stringResource(R.string.design_catalog_settings_row),
            subtitle = stringResource(R.string.design_catalog_settings_row_desc),
            icon = Icons.Outlined.Notifications,
            onClick = {},
            trailing = {
                Switch(
                    checked = switchOn,
                    onCheckedChange = { switchOn = it }
                )
            }
        )

        InlineBanner(text = stringResource(R.string.design_catalog_banner))
        InlineBanner(
            text = stringResource(R.string.design_catalog_error_body),
            tone = BannerTone.WARNING
        )
        InlineBanner(
            text = stringResource(R.string.design_catalog_error_body),
            tone = BannerTone.ERROR
        )

        Text(
            text = stringResource(R.string.design_catalog_weekly_title),
            style = MaterialTheme.typography.titleLarge,
            color = colors.onSurface
        )
        WeeklyGoalChart(
            days = listOf(
                WeeklyDay("السبت", 8200),
                WeeklyDay("الأحد", 10400),
                WeeklyDay("الاتنين", null),
                WeeklyDay("التلات", 6100),
                WeeklyDay("الأربع", 11200),
                WeeklyDay("الخميس", 9300),
                WeeklyDay("الجمعة", 4200, isToday = true, isFriday = true)
            ),
            goal = 10000,
            averageText = stringResource(
                R.string.design_weekly_average_fmt, "٨٬٤٠٠"
            )
        )

        LineChart(
            points = listOf(76f, 75.6f, 75.8f, 75.2f, 75f, 74.8f),
            color = colors.metricWeight
        )

        MapOverlayCard(
            attribution = stringResource(
                R.string.design_catalog_map_attribution
            )
        ) {
            Row {
                androidx.compose.material3.Icon(
                    imageVector = Icons.Outlined.DirectionsWalk,
                    contentDescription = stringResource(
                        R.string.design_catalog_map_card
                    ),
                    tint = colors.primary
                )
                Spacer(Modifier.padding(horizontal = MashySpacing.s))
                Text(
                    text = stringResource(R.string.design_catalog_map_card),
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurface
                )
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(MashySpacing.s)) {
            SourceTag(MetricSource.PHONE_SENSOR)
            SourceTag(MetricSource.HEALTH_CONNECT)
            SourceTag(MetricSource.MANUAL)
        }

        SecondaryButton(
            text = stringResource(R.string.design_catalog_confirm_title),
            onClick = { showSheet = true }
        )

        StateView(
            kind = StateKind.LOADING,
            title = stringResource(R.string.design_catalog_loading)
        )
        StateView(
            kind = StateKind.EMPTY,
            title = stringResource(R.string.design_catalog_empty_title),
            body = stringResource(R.string.design_catalog_empty_body)
        )
        StateView(
            kind = StateKind.ERROR,
            title = stringResource(R.string.design_catalog_error_title),
            body = stringResource(R.string.design_catalog_error_body),
            actionLabel = stringResource(R.string.design_catalog_retry),
            onAction = {}
        )
        StateView(
            kind = StateKind.OFFLINE,
            title = stringResource(R.string.design_catalog_offline_title),
            body = stringResource(R.string.design_catalog_offline_body)
        )
        StateView(
            kind = StateKind.PERMISSION,
            title = stringResource(R.string.design_catalog_permission_title),
            body = stringResource(R.string.design_catalog_permission_body),
            actionLabel = stringResource(R.string.design_catalog_retry),
            onAction = {}
        )
        Spacer(Modifier.height(MashySpacing.xl))
    }

    if (showSheet) {
        ConfirmSheet(
            title = stringResource(R.string.design_catalog_confirm_title),
            body = stringResource(R.string.design_catalog_confirm_body),
            confirmLabel = stringResource(R.string.design_catalog_delete),
            cancelLabel = stringResource(R.string.design_catalog_cancel),
            destructive = true,
            onConfirm = { showSheet = false },
            onDismiss = { showSheet = false }
        )
    }
}

/** Preview/screenshot entry: catalog inside the real theme. */
@Composable
fun DesignCatalogPreview(darkTheme: Boolean) {
    MashyTheme(darkTheme = darkTheme) {
        DesignCatalogScreen()
    }
}
