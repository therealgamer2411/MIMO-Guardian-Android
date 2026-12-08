package com.stackcore.mimoguardian.data

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(entities=[EmergencyEntity::class],version=2,exportSchema=false)
abstract class GuardianDatabase:RoomDatabase(){
 abstract fun emergencyDao():EmergencyDao
 companion object {
  val MIGRATION_1_2 = object : Migration(1,2) {
   override fun migrate(db:SupportSQLiteDatabase) {
    db.execSQL("ALTER TABLE emergencies ADD COLUMN signedEnvelopeBytes BLOB")
   }
  }
 }
}
