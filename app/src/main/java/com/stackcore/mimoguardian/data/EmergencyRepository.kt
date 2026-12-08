package com.stackcore.mimoguardian.data

import androidx.room.withTransaction
import com.stackcore.mimoguardian.mesh.EmergencyPacket
import com.stackcore.mimoguardian.mesh.EmergencyPacketMerger

data class EmergencyAcceptResult(val firstAlert:Boolean,val changed:Boolean,val rejectedReason:String?=null)
data class StoredEmergencyEnvelope(val packet:EmergencyPacket,val signedEnvelopeBytes:ByteArray?)

/** Call only after transport authentication has verified the packet origin. */
class EmergencyRepository(private val db:GuardianDatabase){
 private val dao=db.emergencyDao()

 suspend fun accept(
  packet:EmergencyPacket,
  now:Long,
  signedEnvelopeBytes:ByteArray?=null
 ):EmergencyAcceptResult=db.withTransaction {
  val merged=EmergencyPacketMerger.merge(dao.find(packet.sosId)?.toPacket(),packet,now)
  if(merged.changed && merged.packet!=null) {
   dao.put(EmergencyEntity.from(merged.packet,signedEnvelopeBytes))
  }
  EmergencyAcceptResult(merged.isFirstReceipt,merged.changed,merged.rejectedReason)
 }

 suspend fun get(id:String)=dao.find(id)?.toPacket()
 suspend fun active(now:Long)=dao.active(now).map{it.toPacket()}
 /** Includes cancellation/resolution records so terminal updates can propagate. */
 suspend fun pendingForRelay(now:Long)=dao.pendingRelay(now).map{it.toPacket()}
 suspend fun pendingEnvelopes(now:Long)=dao.pendingRelay(now).map{
  StoredEmergencyEnvelope(it.toPacket(),it.signedEnvelopeBytes)
 }
 suspend fun updateRelayEnvelope(packet:EmergencyPacket,bytes:ByteArray)=db.withTransaction {
  dao.updateRelayEnvelope(packet.sosId,packet.hopCount,bytes)
 }
 suspend fun pruneExpired(now:Long)=dao.deleteExpired(now)
 suspend fun activeCount(now:Long)=dao.activeCount(now)
}
