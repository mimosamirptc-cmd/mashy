package com.mashy.walkers.data

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        ProfileEntity::class,
        DailyStepEntity::class,
        WalkEntity::class,
        WalkRequestEntity::class,
        MessageEntity::class,
        PostEntity::class,
        PostCommentEntity::class,
        ChallengeEntity::class,
        WalkerEntity::class,
        WalkerRatingEntity::class,
        TrustedContactEntity::class,
        NotificationEntity::class,
        GroupEntity::class,
        RouteEntity::class,
        HealthDayStepEntity::class,
        BlockEntity::class,
        LiveWalkSessionEntity::class
    ],
    version = 1,
    exportSchema = false
)
abstract class MashyDatabase : RoomDatabase() {
    abstract fun profileDao(): ProfileDao
    abstract fun dailyStepDao(): DailyStepDao
    abstract fun walkDao(): WalkDao
    abstract fun walkRequestDao(): WalkRequestDao
    abstract fun messageDao(): MessageDao
    abstract fun postDao(): PostDao
    abstract fun postCommentDao(): PostCommentDao
    abstract fun challengeDao(): ChallengeDao
    abstract fun walkerDao(): WalkerDao
    abstract fun walkerRatingDao(): WalkerRatingDao
    abstract fun trustedContactDao(): TrustedContactDao
    abstract fun notificationDao(): NotificationDao
    abstract fun groupDao(): GroupDao
    abstract fun routeDao(): RouteDao
    abstract fun healthDayStepDao(): HealthDayStepDao
    abstract fun blockDao(): BlockDao
    abstract fun liveWalkSessionDao(): LiveWalkSessionDao
}
