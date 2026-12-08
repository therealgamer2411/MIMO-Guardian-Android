package com.stackcore.mimoguardian.data
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.stackcore.mimoguardian.mesh.*
@Entity(tableName = "emergencies", indices = [Index(value = ["expiresAtEpochMs"]), Index(value = ["status"])])
data class EmergencyEntity(
 @PrimaryKey val sosId:String, val originId:String, val kind:String,
 val createdAtEpochMs:Long, val expiresAtEpochMs:Long, val hopCount:Int, val maxHops:Int,
 val latitude:Double?, val longitude:Double?, val accuracyMeters:Float?,
 val locationCapturedAtEpochMs:Long?, val locationSequence:Long?,
 val status:String, val revision:Long, val updatedAtEpochMs:Long, val encryptedDetails:ByteArray?, val signedEnvelopeBytes:ByteArray? = null
) {
 fun toPacket()=EmergencyPacket(
  sosId, originId, EmergencyKind.valueOf(kind), createdAtEpochMs, expiresAtEpochMs,
  hopCount, maxHops,
  if(latitude!=null && longitude!=null && locationCapturedAtEpochMs!=null && locationSequence!=null)
   LocationFix(latitude,longitude,accuracyMeters,locationCapturedAtEpochMs,locationSequence) else null,
  EmergencyStatus.valueOf(status), revision, updatedAtEpochMs, encryptedDetails
 )
 companion object {
  fun from(p:EmergencyPacket, envelopeBytes:ByteArray? = null)=EmergencyEntity(
   p.sosId,p.originId,p.kind.name,p.createdAtEpochMs,p.expiresAtEpochMs,p.hopCount,p.maxHops,
   p.location?.latitude,p.location?.longitude,p.location?.accuracyMeters,
   p.location?.capturedAtEpochMs,p.location?.sequence,p.status.name,p.revision,p.updatedAtEpochMs,p.opaqueEncryptedDetails,envelopeBytes
  )
 }
}
