package com.mashy.walkers.service

import android.content.Context
import android.content.Intent
import android.net.Uri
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
 * health app (Samsung Health, Health Connect itself, or any app that writes
 * its steps to Health Connect). Google Fit is NOT linkable: Google closed
 * Fit to new sign-ups in 2024 and discontinued its APIs.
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
 *
 * Linking flow (the UI must follow it — calling [syncToday] alone never
 * links anything): check [isAvailable], launch [permissionContract] with
 * [requiredPermissions], then call [syncTodayDetailed] and show its result.
 * Until the permission is granted, every sync reports [SyncResult.NoPermission]
 * instead of failing silently.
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

    /**
     * Raw Health Connect SDK status (HealthConnectClient.SDK_AVAILABLE,
     * SDK_UNAVAILABLE, SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED). The UI uses
     * it to tell "not installed — can install from the Play Store" apart from
     * "this phone cannot run Health Connect at all".
     */
    fun sdkStatus(context: Context): Int {
        return try {
            HealthConnectClient.getSdkStatus(context)
        } catch (_: Exception) {
            HealthConnectClient.SDK_UNAVAILABLE
        }
    }

    /** What a link-and-sync attempt actually did — never a silent 0. */
    sealed interface SyncResult {
        /** Steps were imported; [steps] is how many were actually added. */
        data class Added(val steps: Int) : SyncResult
        /** Linked and synced, but there was nothing new to add. */
        object NoNewSteps : SyncResult
        /** Health Connect is not present on this device at all. */
        object Unavailable : SyncResult
        /** The user has not granted the Steps read permission. */
        object NoPermission : SyncResult
        /** The read itself failed (unexpected error). */
        object Failed : SyncResult
    }

    /** True when the user has granted the Steps read permission. */
    suspend fun hasStepsPermission(context: Context): Boolean {
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            hasStepsPermission(granted)
        } catch (_: Exception) {
            false
        }
    }

    /** True when the Steps read permission is in a granted-permission set (e.g. a permission-request result). */
    fun hasStepsPermission(granted: Set<String>): Boolean =
        HealthPermission.getReadPermission(StepsRecord::class) in granted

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
     * Kept for the background worker; the link UI uses [syncTodayDetailed],
     * which reports *why* nothing was added instead of a silent 0.
     */
    suspend fun syncToday(context: Context, app: String): Int {
        return when (val result = syncTodayDetailed(context, app)) {
            is SyncResult.Added -> result.steps
            else -> 0
        }
    }

    /**
     * Sync today's total and report exactly what happened: [SyncResult.Added]
     * with the steps added, [SyncResult.NoNewSteps] when linked but already
     * up to date, [SyncResult.Unavailable] when Health Connect is missing,
     * [SyncResult.NoPermission] when the Steps permission was not granted,
     * [SyncResult.Failed] on an unexpected error. Never throws.
     */
    suspend fun syncTodayDetailed(context: Context, app: String): SyncResult {
        return try {
            if (!isAvailable(context)) return SyncResult.Unavailable
            if (!hasStepsPermission(context)) return SyncResult.NoPermission
            val today = LocalDate.now(CAIRO)
            val total = readDayTotal(context, today)
            val added = AppContainer.repository.healthSync(app, total.toInt(), today.toString())
            if (added > 0) SyncResult.Added(added) else SyncResult.NoNewSteps
        } catch (_: Exception) {
            SyncResult.Failed
        }
    }

    /**
     * Open the Health Connect app in the Play Store so the user can install
     * it (needed on Android 13 and below, where Health Connect is a separate
     * app rather than a system service). Falls back to the web Play Store
     * page. Never throws.
     */
    fun openHealthConnectInPlayStore(context: Context) {
        try {
            val market = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("market://details?id=com.google.android.apps.healthdata")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivity(market)
        } catch (_: Exception) {
            try {
                val web = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=com.google.android.apps.healthdata")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivity(web)
            } catch (_: Exception) {
                // No Play Store or browser to open: the UI already explains it.
            }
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
