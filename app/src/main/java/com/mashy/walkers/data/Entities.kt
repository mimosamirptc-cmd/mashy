package com.mashy.walkers.data

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "profile")
data class ProfileEntity(
    @PrimaryKey val id: Int = 1,
    /**
     * D6 (round 51): blank by default. The old default was Mahmoud's
     * own name ("Mahmoud Samir") baked into every fresh install, so a
     * stranger opening the app found his name pre-filled in
     * onboarding. The user types their own name; onboarding honestly
     * requires a non-blank name to proceed (ob_name_required) and
     * never re-inserts a default.
     */
    val name: String = "",
    /**
     * D6 (round 51): blank by default, same reason as [name] — the old
     * default was DEFAULT_CITY ("Giza"), his city. The user types
     * their own city; onboarding honestly requires a non-blank city
     * (ob_city_required — the city is the Walk Now request area) and
     * never re-inserts a default.
     */
    val city: String = "",
    val goal: Int = Constants.DEFAULT_GOAL,
    val weightKg: Int = Constants.DEFAULT_WEIGHT_KG,
    /** "en" or "ar" */
    val language: String = "en",
    val stepSource: String = StepSource.BUILTIN.name,
    val healthApp: String? = null,
    val healthConnected: Boolean = false,
    /** epoch ms of last Health Connect sync, 0 = never */
    val healthLastSync: Long = 0L,
    val streakFreezes: Int = 2,
    /** yyyy-MM of the last monthly freeze grant */
    val freezeMonth: String = "",
    /** end-of-day reminder HH:mm */
    val reminderTime: String = "20:00",
    val muteFriendNotifications: Boolean = false,
    val muteRequestNotifications: Boolean = false,
    val authMethod: String = AuthMethod.NONE.name,
    val authId: String = "",
    /**
     * Firebase Auth UID this local profile is linked to (v9).
     * "" = not linked: the profile is local-only and no cloud data
     * is read or written for it. Set on every successful Firebase
     * sign-in (AuthRepository) and cleared back to "" on sign-out;
     * the migration only ADDS the column with this default, so
     * existing profiles keep all their data and stay unlinked.
     */
    val firebaseUid: String = "",
    val avatarUri: String? = null,
    /** Illustrated avatar 0..5, -1 = none (a photo in avatarUri wins). */
    val avatarIndex: Int = -1,
    val onboardingDone: Boolean = false,
    /**
     * Height in cm (Phase 1 health). Null = unset — NEVER invent a
     * default height; BMI is only computed when this is set.
     * Added in v12.
     */
    val heightCm: Int? = null,
    /**
     * Daily water goal in ml (Phase 1 health). Sensible default
     * 2000 ml, editable in Profile. Added in v12.
     */
    val waterGoalMl: Int = 2000,
    /**
     * Daily sleep goal in minutes (Phase 2 health). Sensible default
     * 480 min (8 h), editable in Profile. Added in v13.
     */
    val sleepGoalMin: Int = 480,
    /**
     * B1 / QA #12: the last Firebase UID this local data was linked
     * to (v14). Unlike [firebaseUid] it is NOT cleared on sign-out,
     * so signing in as a DIFFERENT account while local data exists
     * can be detected and put to the user as a choice instead of
     * silently publishing the previous account's name/city under the
     * new UID. "" = never linked (or data cleared for a fresh
     * account, which then sets it to that account).
     */
    val lastLinkedUid: String = "",
    /**
     * P3 (v15): birth YEAR only — never a full birth date. Null =
     * not given yet; calories-out then shows the age/sex card
     * instead of numbers and never guesses an age. Asked in
     * onboarding step 2, editable from Me.
     */
    val birthYear: Int? = null,
    /**
     * P3 (v15): "MALE" or "FEMALE" (see [ProfileSex]), null = not
     * given yet. Only used for the Mifflin-St Jeor BMR estimate.
     */
    val sex: String? = null
)

/** One row per calendar day. THE single source of truth for steps/km/kcal. */
@Entity(tableName = "daily_steps")
data class DailyStepEntity(
    @PrimaryKey val date: String, // yyyy-MM-dd (Africa/Cairo)
    val steps: Int = 0,
    val goal: Int = Constants.DEFAULT_GOAL,
    val liveWalkSteps: Int = 0,
    val healthSteps: Int = 0,
    val manualSteps: Int = 0,
    /** Steps counted by the hardware sensor outside a live walk. */
    val backgroundSteps: Int = 0
)

@Entity(tableName = "walks")
data class WalkEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val startedAt: Long,
    val endedAt: Long? = null,
    val durationSec: Int = 0,
    val steps: Int = 0,
    /** GPS distance in km, null when no GPS */
    val gpsKm: Double? = null,
    /** JSON array of [lat, lng] or [lat, lng, alt] points; an
     * empty element `[]` is a manual-pause segment break
     * (see RouteSegments) */
    val routeJson: String? = null,
    val kind: String = WalkKind.SOLO.name,
    val buddyId: String? = null,
    /** The walk request this Buddy walk finished, if any (v7). Null for
     * solo walks and for walks finished before v7; the rating /
     * completion binding uses this first and only falls back to
     * closest-startedAt for legacy null rows. */
    val requestId: Long? = null,
    /** yyyy-MM-dd of the walk start (Africa/Cairo) */
    val date: String,
    val status: String = WalkStatus.RUNNING.name,
    /**
     * True only for walks saved from a detected-workout
     * suggestion, whose steps were already counted by the sensor
     * (background bucket) before the walk row existed — so
     * deleting one must NOT subtract its steps from the day
     * totals. Added in v13; pre-v13 walks read false.
     */
    val isDetected: Boolean = false
)

@Entity(tableName = "walk_requests")
data class WalkRequestEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val kind: String = RequestKind.NOW.name,
    /** yyyy-MM-dd */
    val date: String,
    /** HH:mm */
    val time: String,
    val area: String = "",
    val durationMin: Int = 45,
    val rangeKm: Int = Constants.DEFAULT_WALK_NOW_RANGE_KM,
    val status: String = RequestStatus.OPEN.name,
    val acceptedBy: String? = null,
    /** Quick fallback: if nobody is in range, schedule it */
    val fallbackEnabled: Boolean = false,
    val fallbackDate: String? = null,
    val fallbackTime: String? = null,
    val createdAt: Long = 0L,
    /** v8: true when the walker lookup threw and the row was expired
     * because the lookup failed — not because nobody was in range.
     * Lets the stale-clear tell a lookup failure ("failed") apart
     * from genuinely no walkers in range ("none"). */
    val lookupFailed: Boolean = false
)

@Entity(tableName = "messages")
data class MessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** walker id for 1:1 chat, group id for group chat */
    val chatId: String,
    val isGroup: Boolean = false,
    val sender: String, // "me" or walker/group member name
    val text: String,
    val time: Long = 0L
)

@Entity(tableName = "posts")
data class PostEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val author: String,
    val authorId: String = "",
    val text: String,
    val steps: Int? = null,
    val distanceKm: Double? = null,
    val kcal: Double? = null,
    val time: Long = 0L,
    val isMine: Boolean = false,
    /**
     * Area C (v11): the walk this post was shared from, if any. Null
     * for plain-text posts and for posts created before v11. The
     * post's route map reads the walk's stored routeJson through
     * this id — the link used to be dropped by createPost even
     * though it took a walkId.
     */
    val walkId: Long? = null,
    /** Area C (v11): kudos ("likes") on this post. Local-only: there
     * is no server, so the count is the device's own count and
     * [likedByMe] is whether this device gave a kudo. Never < 0. */
    val kudosCount: Int = 0,
    val likedByMe: Boolean = false
)

@Entity(tableName = "post_comments")
data class PostCommentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val postId: Long,
    val author: String,
    val text: String,
    val time: Long = 0L,
    val isMine: Boolean = false
)

@Entity(tableName = "challenges")
data class ChallengeEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val type: String = ChallengeType.WEEKLY.name,
    /** target total steps for the period, or goal-days for monthly */
    val targetSteps: Int = 0,
    val targetGoalDays: Int = 0,
    val startDate: String,
    val endDate: String,
    val progressSteps: Int = 0,
    val goalDaysDone: Int = 0,
    // Defaults to false (D19 footgun): a bare construction must
    // never silently arrive joined. The only site that creates a
    // joined row — Features.createChallenge, where creating IS
    // joining — passes joined = true explicitly; backup restore
    // passes the stored value explicitly too.
    val joined: Boolean = false
)

@Entity(tableName = "walkers")
data class WalkerEntity(
    @PrimaryKey val id: String,
    val name: String,
    val city: String = Constants.DEFAULT_CITY,
    val area: String = "",
    val distanceKm: Double = 0.0,
    val streak: Int = 0,
    val rating: Double = 0.0,
    val ratingCount: Int = 0,
    /** JSON array of badge ids */
    val badgesJson: String = "[]",
    /** JSON array of achievement strings */
    val achievementsJson: String = "[]",
    /** epoch ms when this walker "joined" (drives lifetime growth) */
    val joinedAt: Long = 0L,
    val avatarIndex: Int = 0
)

@Entity(tableName = "walker_ratings")
data class WalkerRatingEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val walkerId: String,
    val walkId: Long,
    val stars: Int,
    val time: Long = 0L
)

@Entity(tableName = "trusted_contacts")
data class TrustedContactEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    /** dialable phone number, digits only (Arabic-Indic normalised) */
    val phone: String
)

@Entity(tableName = "notifications")
data class NotificationEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val type: String,
    val title: String,
    val body: String,
    val time: Long = 0L,
    val isRead: Boolean = false
)

@Entity(tableName = "groups")
data class GroupEntity(
    @PrimaryKey val id: String,
    val name: String,
    val area: String = "",
    val memberCount: Int = 0,
    val joined: Boolean = false,
    /** Comma-separated walker ids of this group's roster (v6 seed
     * rosters; a blank roster means "not seeded yet"). The roster is
     * the group's members; [memberCount] stays the displayed headcount
     * and is NOT derived from this list. */
    val memberIds: String = ""
)

@Entity(tableName = "routes")
data class RouteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val area: String = "",
    val distanceKm: Double = 0.0,
    /** JSON array of [lat, lng] points */
    val pointsJson: String? = null
)

@Entity(tableName = "health_day_steps")
data class HealthDayStepEntity(
    @PrimaryKey val date: String, // yyyy-MM-dd
    val app: String = "",
    /** total the Health app reported for the day */
    val reportedSteps: Int = 0,
    /** net change this sync made to the day total (B1: may be
     * negative when a re-sync shrinks the health bucket) */
    val countedSteps: Int = 0
)

@Entity(tableName = "blocks")
data class BlockEntity(
    @PrimaryKey val walkerId: String
)

/** Live-walk session persisted so a walk survives process death / refresh. */
@Entity(tableName = "live_walk_session")
data class LiveWalkSessionEntity(
    @PrimaryKey val id: Int = 1,
    val startedAt: Long,
    val steps: Int = 0,
    val kind: String = WalkKind.SOLO.name,
    val buddyId: String? = null,
    val requestId: Long? = null,
    /** JSON array of [lat, lng] or [lat, lng, alt] points; an
     * empty element `[]` is a manual-pause segment break
     * (see RouteSegments) */
    val routeJson: String = "[]",
    val gpsKm: Double = 0.0,
    val paused: Boolean = false,
    /** True when the current pause was started by the automatic
     * no-steps pause (TrackingService auto-pause), false for a manual
     * pause. Cleared on resume. Lets the UI / service tell an
     * auto-pause apart from a pause the user chose. */
    val pausedByAuto: Boolean = false,
    /** Total ms spent paused during this walk (accumulated on pause/resume
     * via Repository.setLivePaused); finishLiveWalk subtracts it from the
     * saved duration so paused time is never counted as walking. */
    val totalPausedMs: Long = 0,
    /** Epoch ms when the current pause started, 0 when not paused.
     * Persisted (not in-memory): a pause -> process death -> finish
     * interval is still counted, because finishLiveWalk banks the open
     * interval from this field. Set on pause, cleared (0) on resume. */
    val pausedSinceMs: Long = 0,
    val lastStepAt: Long = 0L,
    /** Epoch ms of the most recent step counted into this session (v6).
     * Distinct from [lastStepAt] only by name contract: both are set to
     * now whenever [com.mashy.walkers.data.MashyRepository.addLiveSteps]
     * adds steps. Kept as a separate column so readers that key off
     * `lastStepAtMs` do not depend on the older field's history. */
    val lastStepAtMs: Long = 0L
)

/**
 * One weight log entry (Phase 1 health, v12). A history of weigh-ins;
 * the latest entry also updates [ProfileEntity.weightKg] (the single
 * source the rest of the app reads), so the two never drift apart.
 */
@Entity(tableName = "weight_entries")
data class WeightEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** yyyy-MM-dd (Africa/Cairo) */
    val date: String,
    val weightKg: Double,
    /** epoch ms of the log, 0 = unset */
    val time: Long = 0L
)

/**
 * One water log entry (Phase 1 health, v12). Each row is one drink
 * (e.g. a glass); the day's total is SUM(ml) over the date.
 */
@Entity(tableName = "water_entries")
data class WaterEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** yyyy-MM-dd (Africa/Cairo) */
    val date: String,
    /** millilitres in this drink, 1..2000 (enforced in Repository) */
    val ml: Int,
    /** epoch ms of the log, 0 = unset */
    val time: Long = 0L
)

/**
 * One manual sleep log entry (Phase 2 health, v13). One row per
 * night: [nightDate] is the night the bedtime belongs to — the
 * Cairo date of (bedtime − 12 h), [Dates.nightDateOf] (B1 / QA #6:
 * 00:30 on Dec 12 is the night of Dec 11) — derived from
 * [bedtimeMs] inside [MashyRepository.logSleepEntry], never passed
 * in by callers, so the two can never disagree. Health Connect sleep
 * sessions are read live and NEVER stored here: [source] is always
 * "manual". The v13→v14 migration recomputes [nightDate] for
 * existing rows and deletes nothing, so two rows can transiently
 * share a night; reads then take the newest [time] (see Daos).
 */
@Entity(tableName = "sleep_entries")
data class SleepEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** yyyy-MM-dd night key: Cairo date of (bedtime − 12 h) */
    val nightDate: String,
    /** epoch ms of bedtime */
    val bedtimeMs: Long,
    /** epoch ms of waking */
    val wakeMs: Long,
    /** always "manual" — Health Connect sessions are never stored */
    val source: String = "manual",
    /** epoch ms of the log, 0 = unset */
    val time: Long = 0L
)

/**
 * One pending auto-detected workout suggestion (Phase 2 health,
 * v13). This table holds PENDING suggestions only: Save creates a
 * finished solo walk from the row and deletes it, Discard deletes
 * it — so there is no status column and no row ever survives being
 * acted on. [kind] is "WALK" or "RUN".
 */
@Entity(tableName = "detected_workouts")
data class DetectedWorkoutEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** epoch ms the detected workout started */
    val startedAtMs: Long,
    /** epoch ms the detected workout ended */
    val endedAtMs: Long,
    /** steps counted during the detected workout */
    val steps: Int,
    /** "WALK" or "RUN" */
    val kind: String
)

/**
 * One food-diary entry (P3, v15). [meal] is a [FoodMeal] name,
 * [source] a [FoodSource] name. [name] and [portionLabel] are
 * stored in the language the user was using when they logged
 * the entry (the catalog name/unit, or exactly what they typed
 * for a manual entry) — switching language later does not
 * rewrite history. [kcal] is the entry total, 1..5000
 * (enforced in Repository).
 */
@Entity(tableName = "food_entries")
data class FoodEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** yyyy-MM-dd (Africa/Cairo) */
    val date: String,
    /** FoodMeal name: BREAKFAST / LUNCH / DINNER / SNACK */
    val meal: String,
    val name: String,
    /** entry total in kcal, 1..5000 */
    val kcal: Int,
    /** e.g. "2 × قرص (١٧ جم)" / "2 × patty (17 g)"; "" for manual */
    val portionLabel: String = "",
    /** epoch ms of the log, 0 = unset */
    val time: Long = 0L,
    /** FoodSource name: LIST / MANUAL */
    val source: String = FoodSource.LIST.name
)
