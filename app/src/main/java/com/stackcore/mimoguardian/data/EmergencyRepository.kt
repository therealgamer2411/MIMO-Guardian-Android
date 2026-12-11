package com.stackcore.mimoguardian.data

import androidx.room.withTransaction
import com.stackcore.mimoguardian.mesh.EmergencyPacket
import com.stackcore.mimoguardian.mesh.EmergencyPacketMerger

data class EmergencyAcceptResult(val firstAlert:Boolean,val changed:Boolean,val rejectedReason:String?=null)
data class StoredEmergencyEnvelope(val packet:EmergencyPacket,val signedEnvelopeBytes:ByteArray?)

/** Call only after the origin signature has been verified by EmergencyEnvelopeAuthenticator. */
class EmergencyRepository(private val db:GuardianDatabase){
 private val dao=db.emergencyDao()

 suspend fun accept(
  packet:EmergencyPacket,
  now:Long,
  signedEnvelopeBytes:ByteArray?=null
 ):EmergencyAcceptResult=db.withTransaction {
  val existing=dao.find(packet.sosId)
  if(existing==null) {
   val recent=dao.recentOriginCount(packet.originId,now-10*60*1000L,now)
   if(recent>=10) return@withTransaction EmergencyAcceptResult(false,false,"origin rate limit")
  }
  val merged=EmergencyPacketMerger.merge(existing?.toPacket(),packet,now)
  if(merged.changed && merged.packet!=null) {
   val envelopeToKeep = when {
    existing == null -> signedEnvelopeBytes
    packet.revision > existing.revision -> signedEnvelopeBytes
    packet.revision == existing.revision && packet.hopCount < existing.hopCount -> signedEnvelopeBytes
    else -> existing.signedEnvelopeBytes
   }
   dao.put(EmergencyEntity.from(merged.packet,envelopeToKeep))
   dao.trimToMax(MAX_STORED_EMERGENCIES)
  }
  EmergencyAcceptResult(merged.isFirstReceipt,merged.changed,merged.rejectedReason)
 }

 suspend fun get(id:String)=dao.find(id)?.toPacket()
 suspend fun getStoredEnvelope(id:String):StoredEmergencyEnvelope? =
  dao.find(id)?.let { StoredEmergencyEnvelope(it.toPacket(),it.signedEnvelopeBytes) }
 suspend fun active(now:Long)=dao.active(now).map{it.toPacket()}
 suspend fun recentHistory(limit:Int=30)=dao.recentHistory(limit.coerceIn(1,100))
 suspend fun activeForOrigin(originId:String,now:Long)=dao.activeForOrigin(originId,now).map{it.toPacket()}
 suspend fun pendingForRelay(now:Long)=dao.pendingRelay(now).map{it.toPacket()}
 suspend fun pendingEnvelopes(now:Long)=dao.pendingRelay(now).map{
  StoredEmergencyEnvelope(it.toPacket(),it.signedEnvelopeBytes)
 }
 suspend fun updateRelayEnvelope(packet:EmergencyPacket,bytes:ByteArray)=db.withTransaction {
  // Persist route metadata and the exact authenticated envelope atomically.
  dao.put(EmergencyEntity.from(packet, bytes))
 }
 suspend fun pruneExpired(now:Long)=dao.deleteExpired(now)
 suspend fun activeCount(now:Long)=dao.activeCount(now)

 companion object {
  private const val MAX_STORED_EMERGENCIES=1000
 }
}
