package com.stackcore.mimoguardian

import android.app.Application
import androidx.room.Room
import com.stackcore.mimoguardian.data.EmergencyRepository
import com.stackcore.mimoguardian.data.GuardianDatabase

class GuardianApplication : Application() {
    lateinit var database: GuardianDatabase
        private set

    lateinit var emergencyRepository: EmergencyRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(
            applicationContext,
            GuardianDatabase::class.java,
            "mimo-guardian.db"
        )
            .addMigrations(GuardianDatabase.MIGRATION_1_2)
            .build()
        emergencyRepository = EmergencyRepository(database)
    }
}
