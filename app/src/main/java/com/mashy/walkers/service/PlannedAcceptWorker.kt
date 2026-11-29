package com.mashy.walkers.service

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.mashy.walkers.AppContainer
import com.mashy.walkers.data.RequestStatus
import java.util.concurrent.TimeUnit

/**
 * Accepts a planned walk request ~20 s after it is published, by the
 * nearest non-blocked walker — the same behaviour as the web app. The
 * 20-second delay is the work request's initial delay, so the accept lands
 * even if the app is in the background or was swiped away.
 *
 * The acceptance itself is stored by
 * [com.mashy.walkers.data.MashyFeatures.acceptPlannedRequest] (which also
 * writes the in-app notification row); this worker only adds the visible
 * system notification on top.
 */
class PlannedAcceptWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val requestId = inputData.getLong(KEY_REQUEST_ID, -1L)
        if (requestId < 0) return Result.failure()
        AppContainer.init(applicationContext)
        return try {
            val accepted = AppContainer.features.acceptPlannedRequest(requestId)
            if (accepted != null && accepted.status == RequestStatus.ACCEPTED.name) {
                val walker = accepted.acceptedBy?.let { AppContainer.features.getWalker(it) }
                val profile = AppContainer.repository.getProfile()
                val arabic = profile.language == "ar"
                val title = if (arabic) "تم قبول طلب المشي" else "Planned walk accepted"
                val body = if (arabic) {
                    "${walker?.name ?: ""} قبل طلب مشيك يوم ${accepted.date} الساعة ${accepted.time}."
                } else {
                    "${walker?.name ?: "A walker"} accepted your planned walk on ${accepted.date} at ${accepted.time}."
                }
                Notifications.show(
                    applicationContext, Notifications.NOTIF_REQUEST_ID, title, body
                )
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_REQUEST_ID = "request_id"

        /**
         * Enqueue acceptance for a planned request. Called from the Buddy
         * screen right after publishing. The accept lands ~20 s later.
         */
        fun enqueue(context: Context, requestId: Long) {
            val request = OneTimeWorkRequestBuilder<PlannedAcceptWorker>()
                .setInputData(workDataOf(KEY_REQUEST_ID to requestId))
                .setInitialDelay(20, TimeUnit.SECONDS)
                .addTag("planned_accept")
                .build()
            WorkManager.getInstance(context).enqueue(request)
        }
    }
}
