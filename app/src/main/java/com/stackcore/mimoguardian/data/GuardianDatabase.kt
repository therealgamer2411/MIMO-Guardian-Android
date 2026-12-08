package com.stackcore.mimoguardian.data
import androidx.room.Database
import androidx.room.RoomDatabase
@Database(entities=[EmergencyEntity::class],version=1,exportSchema=false)
abstract class GuardianDatabase:RoomDatabase(){ abstract fun emergencyDao():EmergencyDao }
