package com.stackcore.mimoguardian.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [EmergencyEntity::class, TrustedContactEntity::class],
    version = 3,
    exportSchema = false
)
abstract class GuardianDatabase : RoomDatabase() {
    abstract fun emergencyDao(): EmergencyDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE emergencies ADD COLUMN signedEnvelopeBytes BLOB")
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """CREATE TABLE IF NOT EXISTS trusted_contacts (
                        fingerprint TEXT NOT NULL PRIMARY KEY,
                        displayName TEXT NOT NULL,
                        publicKeyX509 BLOB NOT NULL,
                        trustState TEXT NOT NULL,
                        createdAtEpochMs INTEGER NOT NULL,
                        updatedAtEpochMs INTEGER NOT NULL
                    )"""
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS index_trusted_contacts_trustState ON trusted_contacts(trustState)")
            }
        }
    }
}
