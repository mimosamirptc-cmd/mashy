package com.mashy.walkers.service

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import com.mashy.walkers.AppContainer
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Real SOS: sends an SMS alert to every trusted contact the user added
 * themselves. Contacts are never invented — when the list is empty the
 * result is [Result.NoContacts] and the UI must guide the user to add a
 * real contact first (never silently "send" to nobody).
 *
 * The message carries the user's name, the time, and — when a GPS fix is
 * available — a Google Maps link to the current position, so contacts can
 * actually find the user. Sending needs the SEND_SMS runtime permission;
 * without it the result is [Result.PermissionMissing].
 *
 * A drill ([drill]) only lists who would be alerted and sends nothing.
 */
object SosHelper {

    sealed interface Result {
        /** SMS sent to every contact. */
        data class Sent(val names: List<String>) : Result
        /** No trusted contacts exist yet — nothing was sent. */
        object NoContacts : Result
        /** SEND_SMS permission not granted — nothing was sent. */
        object PermissionMissing : Result
        /** Sending failed part-way; [sent] names the contacts reached. */
        data class Failed(val sent: List<String>, val reason: String) : Result
    }

    /** Names of the contacts a real SOS would alert right now (sends nothing). */
    suspend fun drill(context: Context): List<String> {
        AppContainer.init(context)
        return AppContainer.features.allContacts().map { it.name }
    }

    /** Send a real SOS SMS to every trusted contact. */
    suspend fun sendSos(context: Context): Result {
        AppContainer.init(context)
        val contacts = AppContainer.features.allContacts()
        if (contacts.isEmpty()) return Result.NoContacts
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.SEND_SMS)
            != PackageManager.PERMISSION_GRANTED
        ) return Result.PermissionMissing

        val profile = AppContainer.repository.getProfile()
        val arabic = profile.language == "ar"
        val time = LocalDateTime.now(ZoneId.of("Africa/Cairo"))
            .format(DateTimeFormatter.ofPattern("HH:mm"))
        val locationText = lastKnownLocationText(context)
        val message = if (arabic) {
            "تنبيه SOS من ${profile.name} — أحتاج مساعدة الآن ($time). $locationText"
        } else {
            "SOS alert from ${profile.name} — I need help now ($time). $locationText"
        }

        val sent = mutableListOf<String>()
        var failure: String? = null
        for (contact in contacts) {
            val phone = AppContainer.features.normalisePhone(contact.phone)
            if (phone.isBlank()) continue
            try {
                // getSystemService(SmsManager) is the API 31+ path;
                // getDefault() is kept for the minSdk 26 fallback.
                val sms = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    context.getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                val parts = sms.divideMessage(message)
                if (parts.size <= 1) {
                    sms.sendTextMessage(phone, null, message, null, null)
                } else {
                    sms.sendMultipartTextMessage(phone, null, parts, null, null)
                }
                sent += contact.name
            } catch (e: Exception) {
                failure = e.message ?: "send failed"
            }
        }
        return if (sent.isEmpty()) {
            Result.Failed(emptyList(), failure ?: "send failed")
        } else {
            AppContainer.features.notify(
                "sos", "SOS",
                if (arabic) "تم إرسال SOS إلى ${sent.joinToString(", ")}"
                else "SOS sent to ${sent.joinToString(", ")}"
            )
            if (failure != null) Result.Failed(sent, failure) else Result.Sent(sent)
        }
    }

    /** "Last known location" as a Maps link, or an empty string when unknown. */
    private fun lastKnownLocationText(context: Context): String {
        return try {
            val tracker = GpsTracker(context)
            val fix = tracker.lastKnownFix()
            if (fix != null) {
                "https://maps.google.com/?q=${fix.latitude},${fix.longitude}"
            } else {
                ""
            }
        } catch (_: Exception) {
            ""
        }
    }
}
