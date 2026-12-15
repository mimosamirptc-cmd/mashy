package com.mashy.walkers.service

import android.content.Context
import com.mashy.walkers.AppContainer
import com.mashy.walkers.R
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Local, deduplicated achievement alerts. First run only baselines existing progress. */
object AchievementNotifier {
    private val mutex = Mutex()
    suspend fun check(context: Context) = mutex.withLock {
        try {
            val snap = AppContainer.repository.achievementSnapshot()
            val prefs = context.getSharedPreferences("mashy_achievements", Context.MODE_PRIVATE)
            val seen = prefs.getStringSet("badges", null)
            val oldLevel = prefs.getInt("level", -1)
            val oldStreak = prefs.getInt("best_streak", -1)
            fun saveBaseline() {
                prefs.edit().putStringSet("badges", snap.badgeIds)
                    .putInt("level", maxOf(oldLevel, snap.level))
                    .putInt("best_streak", maxOf(oldStreak, snap.bestStreak)).apply()
            }
            if (seen == null || oldLevel < 0) {
                saveBaseline()
                return@withLock
            }
            val language = AppContainer.repository.getProfile().language
            val ctx = Notifications.localizedContext(context, language)
            val parts = mutableListOf<String>()
            if (snap.level > oldLevel) parts += ctx.getString(R.string.notif_achievement_level, snap.level)
            val milestones = listOf(3,7,14,30,60,90,180,365,730,1000)
            milestones.lastOrNull { it > oldStreak && snap.bestStreak >= it }?.let {
                parts += ctx.getString(R.string.notif_achievement_streak, it)
            }
            val newBadges = (snap.badgeIds - seen).mapNotNull { snap.badgeNames[it] }
            if (newBadges.isNotEmpty()) parts += ctx.getString(
                R.string.notif_achievement_badges,
                newBadges.take(3).joinToString(
                    if (language == "ar") "، " else ", "
                )
            )
            if (parts.isNotEmpty()) Notifications.showAndStore(
                ctx, 1010, "achievement",
                ctx.getString(R.string.notif_achievement_title),
                parts.joinToString(" • "), Notifications.DEST_BADGES
            )
            // Baseline advances only after the alert was attempted:
            // a failure above must not silently consume the
            // achievement. (A crash between notify and save may
            // re-alert once — preferable to losing it entirely.)
            saveBaseline()
        } catch (e: CancellationException) { throw e } catch (_: Exception) { }
    }
}
