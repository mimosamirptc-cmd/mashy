package com.mashy.walkers.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Stop-sharing requests from the background sharing notification.
 * The notification's Stop action lands in a BroadcastReceiver;
 * the live session (if still composed) observes this and stops
 * itself so the panel never keeps claiming to share after the
 * user stopped from the notification. Keys are "requestId|uid".
 * In-memory only: after process death there is no session and
 * consent never auto-resumes (fresh Share tap required).
 */
object LiveSharingStopBus {
    private val _stops = MutableStateFlow<Set<String>>(emptySet())
    val stops: StateFlow<Set<String>> = _stops

    fun key(requestId: String, uid: String): String = "$requestId|$uid"

    fun requestStop(requestId: String, uid: String) {
        _stops.value = _stops.value + key(requestId, uid)
    }

    fun consume(requestId: String, uid: String) {
        _stops.value = _stops.value - key(requestId, uid)
    }
}
