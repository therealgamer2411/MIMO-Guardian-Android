package com.stackcore.mimoguardian

import android.app.Application
import androidx.room.Room
import com.stackcore.mimoguardian.data.EmergencyRepository
import com.stackcore.mimoguardian.data.GuardianDatabase
import com.stackcore.mimoguardian.data.TrustedContactRepository

class GuardianApplication : Application() {
    lateinit var database: GuardianDatabase
        private set

    lateinit var emergencyRepository: EmergencyRepository
        private set

    lateinit var trustedContactRepository: TrustedContactRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = Room.databaseBuilder(
            applicationContext,
            GuardianDatabase::class.java,
            "mimo-guardian.db"
        )
            .addMigrations(GuardianDatabase.MIGRATION_1_2, GuardianDatabase.MIGRATION_2_3)
            .build()
        emergencyRepository = EmergencyRepository(database)
        trustedContactRepository = TrustedContactRepository(database)
    }
}
