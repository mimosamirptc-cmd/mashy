package com.mashy.walkers.service

import android.content.Context
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.time.TimeRangeFilter
import com.mashy.walkers.AppContainer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Automatic Health Connect sync — the step source when the user links a
 * health app (Samsung Health, Google Fit, Health Connect itself).
 *
 * The sync is delta-only and delegates to
 * [com.mashy.walkers.data.MashyRepository.healthSync], so steps already
 * counted by live walks or a previous import are never counted twice:
 * a 9,000-step day total after a 3,600-step live walk adds exactly 5,400.
 *
 * Nothing here is automatic in the OS-permission sense: the user must have
 * granted the Steps read permission in Health Connect first. When the
 * permission is missing (or Health Connect is unavailable) the sync returns
 * 0 and the UI reports "nothing added" instead of pretending it synced.
 */
object HealthConnectManager {

    private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

    /** True when Health Connect is present on this device at all. */
    fun isAvailable(context: Context): Boolean {
        return try {
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
        } catch (_: Exception) {
            false
        }
    }

    /** True when the user has granted the Steps read permission. */
    suspend fun hasStepsPermission(context: Context): Boolean {
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            HealthPermission.getReadPermission(StepsRecord::class) in granted
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Contract the UI can launch (from an Activity) to ask the user for the
     * Steps read permission. Result is the set of granted permissions.
     */
    fun permissionContract(): ActivityResultContract<Set<String>, Set<String>> =
        PermissionController.createRequestPermissionResultContract()

    /** Permissions this sync needs, for the UI to request them up front. */
    fun requiredPermissions(): Set<String> =
        setOf(HealthPermission.getReadPermission(StepsRecord::class))

    /**
     * Sync today's total from Health Connect. Returns the steps actually
     * added (0 when nothing new, when permission is missing, or when Health
     * Connect is unavailable). Never throws — callers treat 0 as "no sync".
     */
    suspend fun syncToday(context: Context, app: String): Int {
        return try {
            if (!isAvailable(context)) return 0
            if (!hasStepsPermission(context)) return 0
            val today = LocalDate.now(CAIRO)
            val total = readDayTotal(context, today)
            AppContainer.repository.healthSync(app, total.toInt(), today.toString())
        } catch (_: Exception) {
            0
        }
    }

    /**
     * Backfill the last [days] days (at most 31 per call, matching the web
     * import limit). Returns the total steps added across all days.
     */
    suspend fun syncRange(context: Context, app: String, days: Int): Int {
        val capped = days.coerceIn(1, 31)
        if (!isAvailable(context)) return 0
        if (!hasStepsPermission(context)) return 0
        var added = 0
        val today = LocalDate.now(CAIRO)
        for (i in 0 until capped) {
            val date = today.minusDays(i.toLong())
            try {
                val total = readDayTotal(context, date)
                added += AppContainer.repository.healthSync(app, total.toInt(), date.toString())
            } catch (_: Exception) {
                // One bad day must not abort the rest of the range.
            }
        }
        return added
    }

    /** The total steps Health Connect reports for one calendar day (Cairo). */
    private suspend fun readDayTotal(context: Context, date: LocalDate): Long {
        val client = HealthConnectClient.getOrCreate(context)
        val start = date.atStartOfDay(CAIRO).toInstant()
        val end = if (date == LocalDate.now(CAIRO)) Instant.now() else date.plusDays(1).atStartOfDay(CAIRO).toInstant()
        val result = client.aggregate(
            AggregateRequest(
                metrics = setOf(StepsRecord.COUNT_TOTAL),
                timeRangeFilter = TimeRangeFilter.between(start, end)
            )
        )
        return result[StepsRecord.COUNT_TOTAL] ?: 0L
    }
}
