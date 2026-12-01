package com.mashy.walkers.service

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mashy.walkers.AppContainer
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

/**
 * Accepts a planned walk request ~20 s after it is published, by the
 * nearest non-blocked walker in range — the same behaviour as the web app.
 * The 20-second delay is the work request's initial delay, so the accept
 * lands even if the app is in the background or was swiped away.
 *
 * Acceptance and notification are deliberately split:
 * - Step 1 (retryable): [com.mashy.walkers.data.MashyFeatures.acceptPlannedRequest]
 *   stores the acceptance and posts the notification best-effort (DB row
 *   always, system post mute-aware). A notification failure can never
 *   retry or undo the completed acceptance.
 * - Step 2 (not a step at all any more): this worker posts nothing itself
 *   — previously it posted a second, hardcoded, bilingual-inconsistent
 *   system notification on the single shared NOTIF_REQUEST_ID, which also
 *   double-stored nothing and overwrote other request notifications.
 * Only acceptance errors retry, at most 3 executions with exponential
 * backoff; after that the work fails instead of retrying forever.
 */
class PlannedAcceptWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val requestId = inputData.getLong(KEY_REQUEST_ID, -1L)
        if (requestId < 0) return Result.failure()
        AppContainer.init(applicationContext)
        return try {
            // Profile locale, not the device locale: the acceptance
            // notification strings are resolved from this context, and
            // the profile locale is only ever applied to the Activity.
            val language = try {
                AppContainer.repository.getProfile().language
            } catch (e: CancellationException) {
                // A cancellation during the profile read must not fall
                // through to accepting the request below.
                throw e
            } catch (_: Exception) {
                "en"
            }
            val ctx = Notifications.localizedContext(applicationContext, language)
            AppContainer.features.acceptPlannedRequest(requestId, ctx)
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            // runAttemptCount is 0-based, so the 3rd execution (count 2)
            // is the last: fail there instead of retrying a 4th time.
            if (runAttemptCount >= MAX_ATTEMPTS - 1) Result.failure() else Result.retry()
        }
    }

    companion object {
        const val KEY_REQUEST_ID = "request_id"
        private const val MAX_ATTEMPTS = 3

        /** Unique work name for one request's acceptance. Unique (not a
         * plain enqueue) so a second enqueue for the same request is a
         * no-op instead of a second worker, and so a cancelled request can
         * cancel its worker by this name. */
        fun uniqueName(requestId: Long): String = "planned_accept_$requestId"

        /**
         * Enqueue acceptance for a planned request. Currently has NO
         * callers: planned requests are cloud rows now, and the local
         * paths that used to call this are deleted (createPlanned, and
         * the Walk Now fallback in acceptWalkNow). Kept, not deleted,
         * so a future local planned-request path can call it right
         * after inserting the row — the accept then lands ~20 s later.
         * [cancel] is still called (Features, when a request is
         * cancelled before the 20 s fires).
         */
        fun enqueue(context: Context, requestId: Long) {
            val request = OneTimeWorkRequestBuilder<PlannedAcceptWorker>()
                .setInputData(workDataOf(KEY_REQUEST_ID to requestId))
                .setInitialDelay(20, TimeUnit.SECONDS)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .addTag("planned_accept")
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(
                uniqueName(requestId), ExistingWorkPolicy.KEEP, request
            )
        }

        /**
         * Cancel the acceptance worker for a request — e.g. the request
         * was cancelled before the 20 s fired. Best-effort: a WorkManager
         * failure here must not fail the cancellation itself (the row is
         * already CANCELLED; the worker early-returns on a non-OPEN row).
         */
        fun cancel(context: Context, requestId: Long) {
            try {
                WorkManager.getInstance(context).cancelUniqueWork(uniqueName(requestId))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
    }
}
