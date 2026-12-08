package com.stackcore.mimoguardian.data
import androidx.room.*
@Dao interface EmergencyDao {
 @Query("SELECT * FROM emergencies WHERE sosId=:id LIMIT 1") suspend fun find(id:String):EmergencyEntity?
 @Insert(onConflict=OnConflictStrategy.REPLACE) suspend fun put(entity:EmergencyEntity)
 @Query("SELECT * FROM emergencies WHERE status='ACTIVE' AND expiresAtEpochMs>:now ORDER BY updatedAtEpochMs DESC") suspend fun active(now:Long):List<EmergencyEntity>
 @Query("SELECT * FROM emergencies WHERE status='ACTIVE' AND originId=:origin AND expiresAtEpochMs>:now ORDER BY updatedAtEpochMs DESC") suspend fun activeForOrigin(origin:String,now:Long):List<EmergencyEntity>
 @Query("SELECT * FROM emergencies WHERE expiresAtEpochMs>:now AND hopCount<maxHops ORDER BY updatedAtEpochMs DESC") suspend fun pendingRelay(now:Long):List<EmergencyEntity>
 @Query("UPDATE emergencies SET signedEnvelopeBytes=:bytes WHERE sosId=:id") suspend fun updateRelayEnvelope(id:String,bytes:ByteArray)
 @Query("DELETE FROM emergencies WHERE expiresAtEpochMs<=:now") suspend fun deleteExpired(now:Long):Int
 @Query("SELECT COUNT(*) FROM emergencies WHERE originId=:origin AND createdAtEpochMs>=:since AND expiresAtEpochMs>:now") suspend fun recentOriginCount(origin:String,since:Long,now:Long):Int
 @Query("DELETE FROM emergencies WHERE sosId NOT IN (SELECT sosId FROM emergencies ORDER BY updatedAtEpochMs DESC LIMIT :maxRows)") suspend fun trimToMax(maxRows:Int):Int
 @Query("SELECT COUNT(*) FROM emergencies WHERE status='ACTIVE' AND expiresAtEpochMs>:now") suspend fun activeCount(now:Long):Int
}
