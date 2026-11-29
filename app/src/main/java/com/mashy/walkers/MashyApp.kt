package com.mashy.walkers

import android.app.Application
import android.content.Context
import androidx.room.Room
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
        db = Room.databaseBuilder(
            context.applicationContext,
            MashyDatabase::class.java,
            "mashy.db"
        ).fallbackToDestructiveMigration().build()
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
