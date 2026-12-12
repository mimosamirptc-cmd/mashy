package com.mashy.walkers.service

import android.content.Context

/**
 * B0 (QA #13): the single persisted record of the contextual
 * permission prompts, shared by every screen that can ask.
 *
 * MainActivity owns the explanation cards, but LiveWalk asks for
 * ACTIVITY_RECOGNITION in context and Profile asks for
 * POST_NOTIFICATIONS in context. A denial (or grant) in either of
 * those launchers must resolve the corresponding B0 prompt here, or
 * MainActivity — whose in-memory flags were loaded at onCreate —
 * would re-ask on Home in the same session, and the Home banner
 * would offer Allow again after a permanent denial instead of
 * Settings. MainActivity re-reads this record on resume and when
 * the Home route becomes current, so a result recorded by another
 * screen is honoured without an app restart.
 */
object ContextualPromptPrefs {

    private const val PREFS_NAME = "mashy_prefs"
    private const val KEY_ACTIVITY_PROMPT_RESOLVED = "b0_activity_prompt_resolved"
    private const val KEY_ACTIVITY_DENIED = "b0_activity_denied"
    private const val KEY_NOTIFICATIONS_PROMPT_RESOLVED =
        "b0_notifications_prompt_resolved"

    data class State(
        val activityPromptResolved: Boolean = false,
        val activityDenied: Boolean = false,
        val notificationsPromptResolved: Boolean = false
    )

    fun read(context: Context): State = try {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        State(
            activityPromptResolved =
                prefs.getBoolean(KEY_ACTIVITY_PROMPT_RESOLVED, false),
            activityDenied = prefs.getBoolean(KEY_ACTIVITY_DENIED, false),
            notificationsPromptResolved =
                prefs.getBoolean(KEY_NOTIFICATIONS_PROMPT_RESOLVED, false)
        )
    } catch (_: Exception) {
        State()
    }

    /**
     * A system-dialog result for ACTIVITY_RECOGNITION, wherever it
     * was asked (MainActivity card/banner, LiveWalk card): the B0
     * prompt is resolved either way, and a denial is recorded so
     * the Home banner offers Settings — the only place a denied
     * (in particular permanently denied) permission can be changed
     * — instead of launching a dialog the system will auto-deny.
     */
    fun recordActivityResult(context: Context, granted: Boolean) {
        write(
            context,
            read(context).copy(
                activityPromptResolved = true,
                activityDenied = !granted
            )
        )
    }

    /** A system-dialog result for POST_NOTIFICATIONS (MainActivity
     * card or Profile notifications section): resolved either way. */
    fun recordNotificationsResult(context: Context, granted: Boolean) {
        // The grant itself is read from the platform; only the
        // prompt resolution is persisted.
        write(
            context,
            read(context).copy(notificationsPromptResolved = true)
        )
    }

    /** Later on the activity explanation card: resolved, but NOT a
     * denial — the banner keeps offering Allow, not only Settings. */
    fun recordActivityLater(context: Context) {
        write(context, read(context).copy(activityPromptResolved = true))
    }

    /** Later on the notifications explanation card. */
    fun recordNotificationsLater(context: Context) {
        write(context, read(context).copy(notificationsPromptResolved = true))
    }

    private fun write(context: Context, state: State) {
        try {
            context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
                .putBoolean(KEY_ACTIVITY_PROMPT_RESOLVED, state.activityPromptResolved)
                .putBoolean(KEY_ACTIVITY_DENIED, state.activityDenied)
                .putBoolean(
                    KEY_NOTIFICATIONS_PROMPT_RESOLVED,
                    state.notificationsPromptResolved
                )
                .apply()
        } catch (_: Exception) {
        }
    }
}
