package com.mashy.walkers.service

import com.mashy.walkers.startActivityFromUi

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.time.TimeRangeFilter
import com.mashy.walkers.AppContainer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.CancellationException

/**
 * Automatic Health Connect sync — the step source when the user links a
 * health app (Samsung Health, Health Connect itself, or any app that writes
 * its steps to Health Connect). Google Fit is NOT linkable: Google closed
 * Fit to new sign-ups in 2024 and discontinued its APIs.
 *
 * The sync delegates to
 * [com.mashy.walkers.data.MashyRepository.healthSync], which
 * reconciles by max(builtIn + manual, HC total) (B1 / QA #1), so
 * steps already counted by live walks or a previous import are
 * never counted twice: a 9,000-step day total synced AFTER a
 * 3,600-step live walk has finished adds exactly 5,400, and a later
 * sensor catch-up of imported steps absorbs into the health bucket
 * instead of counting again.
 *
 * Major 2 (D18): a sync is SKIPPED while a live walk is in progress
 * ([syncTodayDetailed] returns [SyncResult.NoNewSteps] without reading
 * or importing anything). Live-walk steps live only in the session row
 * until Finish banks them, so a mid-walk import would compute its delta
 * against a day total that does not contain them yet and bank them a
 * second time on Finish (6,000 + 6,000 = 12,000). The skipped sync is
 * NOT rescheduled — the next periodic run, or a manual sync after the
 * walk finishes, imports the delta then.
 *
 * Nothing here is automatic in the OS-permission sense: the user must have
 * granted the Steps read permission in Health Connect first. When the
 * permission is missing (or Health Connect is unavailable) the sync returns
 * 0 and the UI reports "nothing added" instead of pretending it synced.
 *
 * Linking flow (the UI must follow it — calling [syncToday] alone never
 * links anything): check [providerState], launch [permissionContract] with
 * [requiredPermissions], then call [syncTodayDetailed] and show its result.
 * Until the permission is granted, every sync reports [SyncResult.NoPermission]
 * instead of failing silently.
 *
 * D4 (round 51): `getSdkStatus` alone cannot tell "provider not installed"
 * apart from "provider installed but too old" — both come back as
 * SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED. [providerState] resolves the
 * ambiguity with a PackageManager check for the provider app
 * (`com.google.android.apps.healthdata`), so the UI never tells a user
 * whose provider is missing that it "is installed but needs an update",
 * and never tells an installed user to install it. A provider that IS
 * installed and current but still cannot be reached (getOrCreate throwing)
 * is reported as [SyncResult.Unreachable], never as "denied" or "failed".
 */
object HealthConnectManager {

    private val CAIRO: ZoneId = ZoneId.of("Africa/Cairo")

    /** True when Health Connect is present on this device at all. */
    fun isAvailable(context: Context): Boolean {
        return try {
            HealthConnectClient.getSdkStatus(context) == HealthConnectClient.SDK_AVAILABLE
        } catch (e: CancellationException) {
            // A cancelled call is not "unavailable": propagate it so a
            // cancelled Home sync is not misreported as failed.
            throw e
        } catch (_: Exception) {
            false
        }
    }

    /**
     * Raw Health Connect SDK status (HealthConnectClient.SDK_AVAILABLE,
     * SDK_UNAVAILABLE, SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED). Prefer
     * [providerState]: SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED means
     * EITHER "provider not installed" OR "provider installed but too old",
     * and this raw value cannot tell the two apart.
     */
    fun sdkStatus(context: Context): Int {
        return try {
            HealthConnectClient.getSdkStatus(context)
        } catch (_: Exception) {
            HealthConnectClient.SDK_UNAVAILABLE
        }
    }

    /** Play Store package of the standalone "Health Connect by Android" app. */
    const val PROVIDER_PACKAGE: String = "com.google.android.apps.healthdata"

    /**
     * What the provider check actually found. AVAILABLE means Mashy may
     * proceed; the other three are mutually exclusive reasons it may not.
     */
    enum class ProviderState {
        /** SDK_AVAILABLE — the provider is present and current. */
        AVAILABLE,
        /** UPDATE_REQUIRED and the provider app is not installed at all. */
        NOT_INSTALLED,
        /** UPDATE_REQUIRED and the provider app IS installed — it is too old. */
        UPDATE_REQUIRED,
        /** SDK_UNAVAILABLE (or the status check itself failed): this phone
         * cannot run Health Connect, so there is no Play Store page that
         * fixes it. */
        UNSUPPORTED
    }

    /**
     * True when the standalone provider app is installed (any version).
     * Only consulted when the SDK status is UPDATE_REQUIRED: on Android 14+
     * Health Connect is a system service and the standalone app need not be
     * installed at all, so an installed-check on its own would mislabel a
     * working Android 14+ phone as "not installed" — the SDK status stays
     * the authority there (AVAILABLE short-circuits in [providerState]).
     * A disabled provider still reports installed here; its Play Store page
     * then offers Enable rather than Install, which is still the honest
     * next step. Never throws.
     */
    @Suppress("DEPRECATION") // getPackageInfo(String, Int) is deprecated in
    // API 33 but remains the only form available at minSdk 26; the
    // PackageInfoFlags overload needs API 33+.
    fun isProviderInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo(PROVIDER_PACKAGE, 0)
            true
        } catch (_: Exception) {
            false
        }
    }

    /**
     * The resolved provider state: the SDK status, disambiguated by the
     * PackageManager check where the SDK status is ambiguous. This is the
     * single source of truth for every connect/sync path in the app — no UI
     * path may branch on the raw [sdkStatus] value on its own. Never throws.
     *
     * Note on versions: the installed version is deliberately NOT compared
     * against anything here — the SDK publishes no minimum provider version
     * to compare with, so getSdkStatus is the only authority on whether the
     * installed provider is too old. The version is readable via
     * PackageManager, but it cannot answer "too old?", so it must not drive
     * the branch.
     */
    fun providerState(context: Context): ProviderState {
        return when (sdkStatus(context)) {
            HealthConnectClient.SDK_AVAILABLE -> ProviderState.AVAILABLE
            HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                if (isProviderInstalled(context)) ProviderState.UPDATE_REQUIRED
                else ProviderState.NOT_INSTALLED
            else -> ProviderState.UNSUPPORTED
        }
    }

    /** What a link-and-sync attempt actually did — never a silent 0. */
    sealed interface SyncResult {
        /** Steps were imported; [steps] is how many were actually added. */
        data class Added(val steps: Int) : SyncResult
        /**
         * The day total was pulled down to the Health Connect
         * figure because the background bucket held a large
         * excess HC could not account for (already-inflated row
         * repair in DayStepMath). [steps] is how many excess
         * steps were removed.
         */
        data class Corrected(val steps: Int) : SyncResult
        /** Linked and synced, but there was nothing new to add. */
        object NoNewSteps : SyncResult
        /** Health Connect is not present on this device at all. */
        object Unavailable : SyncResult
        /**
         * Health Connect is installed but its provider is too old for
         * this SDK (SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED, confirmed
         * installed by the PackageManager check in [providerState]). It
         * must be reported apart from [Unavailable] and [NotInstalled]:
         * the fix is an update, not an install — telling an installed
         * user to "install" sends them in a circle (D4, round 50).
         */
        object UpdateRequired : SyncResult
        /**
         * The provider app itself is not installed
         * (SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED, confirmed absent by
         * the PackageManager check in [providerState]). The fix is an
         * install from the Play Store — never "needs an update" (D4,
         * round 51). This is NOT Samsung Health: the missing app is the
         * separate "Health Connect by Android" app, and the UI must name
         * it as such.
         */
        object NotInstalled : SyncResult
        /**
         * The provider reports SDK_AVAILABLE, yet Health Connect cannot
         * be reached at all — `HealthConnectClient.getOrCreate` (or the
         * permission read) throws. The provider IS installed and current,
         * so neither "install" nor "update" is honest, and it is not a
         * permission denial either: the permission sheet may never have
         * appeared. The UI must say the link could not be opened and
         * offer a retry (D4, round 51, case (b)).
         */
        object Unreachable : SyncResult
        /** The user has not granted the Steps read permission. */
        object NoPermission : SyncResult
        /** The read itself failed (unexpected error). */
        object Failed : SyncResult
    }

    /**
     * What probing the permission state found, without launching anything.
     * [Granted] / [NotGranted] are the normal outcomes; [ProviderBroken]
     * means `getOrCreate` (or the granted-permissions read) threw, i.e.
     * the provider cannot be reached at all even though the SDK status
     * said AVAILABLE. Callers must NOT treat [ProviderBroken] as
     * "permission denied" and launch the permission sheet — the sheet
     * cannot open against an unreachable provider, and the user would see
     * a denial they never made (D4, round 51, case (b)).
     */
    sealed interface PermissionProbe {
        data object Granted : PermissionProbe
        data object NotGranted : PermissionProbe
        data object ProviderBroken : PermissionProbe
    }

    /** Probe the Steps permission state; see [PermissionProbe]. Never throws except on cancellation. */
    suspend fun permissionProbe(context: Context): PermissionProbe {
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            if (hasStepsPermission(granted)) PermissionProbe.Granted
            else PermissionProbe.NotGranted
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PermissionProbe.ProviderBroken
        }
    }

    /** True when the user has granted the Steps read permission. */
    suspend fun hasStepsPermission(context: Context): Boolean {
        return permissionProbe(context) == PermissionProbe.Granted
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
     * up to date — or when the sync was skipped because a live walk is in
     * progress (Major 2, D18: the walk's steps are counted exactly once, on
     * Finish, and the delta is imported by a later sync), [SyncResult.Unavailable] when this phone cannot run Health
     * Connect at all, [SyncResult.NotInstalled] when the provider app is
     * missing, [SyncResult.UpdateRequired] when the installed provider is
     * too old, [SyncResult.Unreachable] when the provider is installed and
     * current but cannot be reached, [SyncResult.NoPermission] when the
     * Steps permission was not granted, [SyncResult.Failed] on an unexpected
     * error. Never throws.
     */
    suspend fun syncTodayDetailed(context: Context, app: String): SyncResult {
        return try {
            // D4 (round 51): providerState — not the raw SDK status —
            // decides the branch, so "not installed" and "too old" are
            // never confused.
            when (providerState(context)) {
                ProviderState.AVAILABLE -> { /* proceed */ }
                ProviderState.UPDATE_REQUIRED -> return SyncResult.UpdateRequired
                ProviderState.NOT_INSTALLED -> return SyncResult.NotInstalled
                ProviderState.UNSUPPORTED -> return SyncResult.Unavailable
            }
            // D4 (round 51, case (b)): a throwing getOrCreate is
            // Unreachable, not "no permission" — the old code swallowed
            // the throw to false and the UI then launched a permission
            // sheet against a provider that cannot answer it.
            when (permissionProbe(context)) {
                PermissionProbe.Granted -> { /* proceed */ }
                PermissionProbe.NotGranted -> return SyncResult.NoPermission
                PermissionProbe.ProviderBroken -> return SyncResult.Unreachable
            }
            // Major 2 (D18): SKIP the sync while a live walk is in
            // progress — return NoNewSteps before any steps are read
            // or imported, and before any audit write or stamp. (The
            // providerState + permissionProbe calls above are Health
            // Connect SDK / permission checks, not steps reads — they
            // run before this guard.) Live-walk steps live only in the
            // session row until Finish banks them into the day total,
            // so a mid-walk import would bank them here (delta against
            // a day total that does not contain them yet) and again on
            // Finish.
            // This read MUST happen here, before healthSync: getLiveSession()
            // takes pauseMutex and healthSync takes it too (non-reentrant),
            // so calling it inside healthSync would deadlock. No lock is
            // held at this point, so this call is safe. A walk that starts
            // after this check holds 0 steps, so a delta computed after
            // it is still correct; a walk that finishes after it has
            // already banked its steps before healthSync's locked delta.
            if (AppContainer.repository.getLiveSession() != null) {
                return SyncResult.NoNewSteps
            }
            val today = LocalDate.now(CAIRO)
            val total = readDayTotal(context, today)
            val delta = AppContainer.repository.healthSync(app, total.toInt(), today.toString())
            when {
                delta > 0 -> SyncResult.Added(delta)
                delta < 0 -> SyncResult.Corrected(-delta)
                else -> SyncResult.NoNewSteps
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SyncResult.Failed
        }
    }

    /**
     * Open the Health Connect app in the Play Store so the user can install
     * it (needed on Android 13 and below, where Health Connect is a separate
     * app rather than a system service) or update it. The same page serves
     * both: the Play Store shows Install / Update / Open according to what
     * is on the phone, which is why the UI must label the button from the
     * resolved [ProviderState] instead of guessing. Falls back to the web
     * Play Store page. Never throws. Returns true if an app was launched,
     * false if neither the Play Store nor a browser could open it — the
     * caller uses that to clear its left-for-external-app flag.
     */
    fun openHealthConnectInPlayStore(context: Context): Boolean {
        try {
            val market = Intent(
                Intent.ACTION_VIEW,
                Uri.parse("market://details?id=$PROVIDER_PACKAGE")
            ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
            context.startActivityFromUi(market)
            return true
        } catch (_: Exception) {
            try {
                val web = Intent(
                    Intent.ACTION_VIEW,
                    Uri.parse("https://play.google.com/store/apps/details?id=$PROVIDER_PACKAGE")
                ).apply { addFlags(Intent.FLAG_ACTIVITY_NEW_TASK) }
                context.startActivityFromUi(web)
                return true
            } catch (_: Exception) {
                // No Play Store or browser to open: the UI already explains it.
                return false
            }
        }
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

    // ---- Sleep (Phase 2 health feature) ----------------------------

    /**
     * Permissions the Sleep screen needs, for the UI to request them
     * itself. Deliberately NOT part of [requiredPermissions]: the steps
     * linking flow must keep asking for steps only — the Sleep screen
     * requests the sleep permission separately, via the existing
     * [permissionContract].
     */
    fun sleepPermissions(): Set<String> =
        setOf(HealthPermission.getReadPermission(SleepSessionRecord::class))

    /** True when the Sleep read permission is in a granted-permission set (e.g. a permission-request result). */
    fun hasSleepPermission(granted: Set<String>): Boolean =
        HealthPermission.getReadPermission(SleepSessionRecord::class) in granted

    /** Probe the Sleep permission state; see [PermissionProbe]. Never throws except on cancellation. */
    suspend fun sleepPermissionProbe(context: Context): PermissionProbe {
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            val granted = client.permissionController.getGrantedPermissions()
            if (hasSleepPermission(granted)) PermissionProbe.Granted
            else PermissionProbe.NotGranted
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            PermissionProbe.ProviderBroken
        }
    }

    /** One Health Connect sleep session, reduced to what the Sleep screen needs. */
    data class SleepSession(val bedtimeMs: Long, val wakeMs: Long, val durationMin: Int)

    /**
     * B1 / QA #5+#16 (and #18): what a sleep read actually did.
     * [Failure] is distinct from a successful empty read — the old
     * code returned an empty list on any error, so the screen showed
     * "no sleep" when the read had actually failed (no silent
     * failure). The screen shows an error state with retry.
     */
    sealed interface SleepReadResult {
        data class Success(val sessions: List<SleepSession>) : SleepReadResult
        object Failure : SleepReadResult
    }

    /**
     * Stage types that count as sleep. connect-client 1.1.0-alpha11 has
     * no SLEEPING_IN_BED stage type (the record's stage constants are
     * UNKNOWN / AWAKE / SLEEPING / OUT_OF_BED / LIGHT / DEEP / REM /
     * AWAKE_IN_BED) — if a future client adds one, the allowlist below
     * must gain it. An unknown stage type is never counted.
     */
    private val SLEEP_STAGE_TYPES = setOf(
        SleepSessionRecord.STAGE_TYPE_SLEEPING,
        SleepSessionRecord.STAGE_TYPE_LIGHT,
        SleepSessionRecord.STAGE_TYPE_DEEP,
        SleepSessionRecord.STAGE_TYPE_REM
    )

    /**
     * Read sleep sessions in [from]..[to], sorted by bedtime ascending.
     *
     * Duration rule: when the record carries stages, the duration is
     * the sum of the non-awake stages (SLEEPING / LIGHT / DEEP / REM)
     * — AWAKE, AWAKE_IN_BED, OUT_OF_BED and UNKNOWN are excluded, so
     * time spent awake in bed is not counted as sleep. When the record
     * carries no stages, the duration is endTime − startTime. The
     * stage sum is capped at the session length, so overlapping or
     * malformed stage intervals can never report more sleep than the
     * session itself lasted. Never throws except on cancellation —
     * any other error returns [SleepReadResult.Failure], never an
     * empty success, so the UI shows an error state instead of a
     * fake "no sleep". Sessions are never invented: only records
     * Health Connect actually returns are listed.
     */
    suspend fun readSleepSessions(context: Context, from: Instant, to: Instant): SleepReadResult {
        return try {
            val client = HealthConnectClient.getOrCreate(context)
            val response = client.readRecords(
                ReadRecordsRequest(
                    SleepSessionRecord::class,
                    timeRangeFilter = TimeRangeFilter.between(from, to)
                )
            )
            SleepReadResult.Success(response.records.map { record ->
                val bedtimeMs = record.startTime.toEpochMilli()
                val wakeMs = record.endTime.toEpochMilli()
                val sessionMin = ((wakeMs - bedtimeMs) / 60_000L).toInt().coerceAtLeast(0)
                val durationMin = if (record.stages.isEmpty()) {
                    sessionMin
                } else {
                    val sleepMs = record.stages
                        .filter { it.stage in SLEEP_STAGE_TYPES }
                        .sumOf { (it.endTime.toEpochMilli() - it.startTime.toEpochMilli()).coerceAtLeast(0L) }
                    ((sleepMs / 60_000L).toInt()).coerceIn(0, sessionMin)
                }
                SleepSession(bedtimeMs, wakeMs, durationMin)
            }.sortedBy { it.bedtimeMs })
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            SleepReadResult.Failure
        }
    }
}
