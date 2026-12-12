package com.mashy.walkers

import android.app.Application
import android.content.Context
import androidx.room.Room
import com.mashy.walkers.data.MIGRATION_1_2
import com.mashy.walkers.data.MIGRATION_2_3
import com.mashy.walkers.data.MIGRATION_3_4
import com.mashy.walkers.data.MIGRATION_4_5
import com.mashy.walkers.data.MIGRATION_5_6
import com.mashy.walkers.data.MIGRATION_6_7
import com.mashy.walkers.data.MIGRATION_7_8
import com.mashy.walkers.data.MIGRATION_8_9
import com.mashy.walkers.data.MIGRATION_10_11
import com.mashy.walkers.data.MIGRATION_11_12
import com.mashy.walkers.data.MIGRATION_12_13
import com.mashy.walkers.data.MIGRATION_13_14
import com.mashy.walkers.data.MIGRATION_14_15
import com.mashy.walkers.data.MIGRATION_9_10
import com.mashy.walkers.data.AuthRepository
import com.mashy.walkers.data.FirestoreRepository
import com.mashy.walkers.data.MashyDatabase
import com.mashy.walkers.data.MashyFeatures
import com.mashy.walkers.data.MashyRepository

/** Single container every layer (UI, services, workers) uses to reach data. */
object AppContainer {
    /** Application context, for layers without an Activity
     * (auth-state listener clearing push opt-in on sign-out). */
    lateinit var appContext: Context
        private set
    lateinit var db: MashyDatabase
        private set
    lateinit var repository: MashyRepository
        private set
    lateinit var features: MashyFeatures
        private set
    /**
     * Cloud data access (Firestore walk requests, profiles, chat).
     * Initialised after [repository]: AuthRepository links the local
     * profile through it, and the messaging service updates the FCM
     * token through it. Local-first: the app works fully without it
     * (signed out / offline); it only ever syncs a linked profile.
     */
    lateinit var firestoreRepository: FirestoreRepository
        private set
    /** Firebase Auth (Google / phone / email sign-in). Initialised
     * after [repository] and [firestoreRepository], which it needs to
     * link the local profile on sign-in. */
    lateinit var authRepository: AuthRepository
        private set

    fun init(context: Context) {
        if (::db.isInitialized) return
        appContext = context.applicationContext
        // Proper migrations, never a destructive fallback: a v1 user's
        // database must survive the upgrade instead of being wiped.
        db = Room.databaseBuilder(
            context.applicationContext,
            MashyDatabase::class.java,
            "mashy.db"
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15).build()
        repository = MashyRepository(db, context.applicationContext)
        firestoreRepository = FirestoreRepository(context.applicationContext)
        authRepository = AuthRepository(repository, firestoreRepository)
        features = MashyFeatures(repository, db)
    }
}

class MashyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
    }
}
