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
import com.mashy.walkers.data.MashyDatabase
import com.mashy.walkers.data.MashyFeatures
import com.mashy.walkers.data.MashyRepository

/** Single container every layer (UI, services, workers) uses to reach data. */
object AppContainer {
    lateinit var db: MashyDatabase
        private set
    lateinit var repository: MashyRepository
        private set
    lateinit var features: MashyFeatures
        private set

    fun init(context: Context) {
        if (::db.isInitialized) return
        // Proper migrations, never a destructive fallback: a v1 user's
        // database must survive the upgrade instead of being wiped.
        db = Room.databaseBuilder(
            context.applicationContext,
            MashyDatabase::class.java,
            "mashy.db"
        ).addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8).build()
        repository = MashyRepository(db, context.applicationContext)
        features = MashyFeatures(repository, db)
    }
}

class MashyApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AppContainer.init(this)
    }
}
