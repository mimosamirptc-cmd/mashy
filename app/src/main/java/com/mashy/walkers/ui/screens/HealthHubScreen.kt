package com.mashy.walkers.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.MonitorWeight
import androidx.compose.material.icons.outlined.WaterDrop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.mashy.walkers.R
import com.mashy.walkers.ui.design.DesignCard
import com.mashy.walkers.ui.design.FitText
import com.mashy.walkers.ui.design.ListRow
import com.mashy.walkers.ui.theme.LocalMashyColors
import com.mashy.walkers.ui.theme.MashySpacing

/**
 * R2 Health hub (design section 3): for this batch, a hub list of
 * design ListRows to the EXISTING screens — Steps (with active
 * minutes), walk History, Sleep, Weight & BMI, Water, Reports.
 * The hub itself is redesigned in R4; no screen logic changes
 * here, the rows only navigate.
 */
@Composable
fun HealthHubScreen(
    onOpenSteps: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSleep: () -> Unit,
    onOpenWeight: () -> Unit,
    onOpenWater: () -> Unit,
    onOpenReports: () -> Unit
) {
    val colors = LocalMashyColors.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.background)
            .verticalScroll(rememberScrollState())
            .padding(MashySpacing.screenMargin)
    ) {
        FitText(
            text = stringResource(R.string.health_hub_title),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onSurface
        )
        Spacer(Modifier.height(MashySpacing.l))
        DesignCard {
            HealthRow(
                icon = Icons.Outlined.DirectionsWalk,
                title = stringResource(R.string.steps_title),
                subtitle = stringResource(R.string.health_steps_desc),
                onClick = onOpenSteps
            )
            HealthDivider()
            HealthRow(
                icon = Icons.Outlined.History,
                title = stringResource(R.string.his_title),
                subtitle = stringResource(R.string.health_history_desc),
                onClick = onOpenHistory
            )
            HealthDivider()
            HealthRow(
                icon = Icons.Outlined.Bedtime,
                title = stringResource(R.string.slp_title),
                subtitle = stringResource(R.string.health_sleep_desc),
                onClick = onOpenSleep
            )
            HealthDivider()
            HealthRow(
                icon = Icons.Outlined.MonitorWeight,
                title = stringResource(R.string.wgt_title),
                subtitle = stringResource(R.string.health_weight_desc),
                onClick = onOpenWeight
            )
            HealthDivider()
            HealthRow(
                icon = Icons.Outlined.WaterDrop,
                title = stringResource(R.string.wtr_title),
                subtitle = stringResource(R.string.health_water_desc),
                onClick = onOpenWater
            )
            HealthDivider()
            HealthRow(
                icon = Icons.Outlined.Assessment,
                title = stringResource(R.string.health_reports),
                subtitle = stringResource(R.string.health_reports_desc),
                onClick = onOpenReports
            )
        }
    }
}

@Composable
private fun HealthRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    val colors = LocalMashyColors.current
    ListRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        onClick = onClick,
        trailing = {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = colors.onSurfaceVariant
            )
        }
    )
}

@Composable
private fun HealthDivider() {
    HorizontalDivider(color = LocalMashyColors.current.outlineVariant)
}
