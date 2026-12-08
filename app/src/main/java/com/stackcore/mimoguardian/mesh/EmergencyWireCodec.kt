package com.stackcore.mimoguardian.mesh
import android.util.Base64
import org.json.JSONObject
/** Versioned wire codec. Decode does not authenticate; verify signatures before accepting packets. */
object EmergencyWireCodec{
 private const val VERSION=1
 fun encode(p:EmergencyPacket):ByteArray{
  val j=JSONObject().put("v",VERSION).put("sosId",p.sosId).put("originId",p.originId)
   .put("kind",p.kind.name).put("createdAt",p.createdAtEpochMs).put("expiresAt",p.expiresAtEpochMs)
   .put("hopCount",p.hopCount).put("maxHops",p.maxHops).put("status",p.status.name)
   .put("revision",p.revision).put("updatedAt",p.updatedAtEpochMs)
  p.location?.let{f->j.put("location",JSONObject().put("lat",f.latitude).put("lon",f.longitude)
   .put("accuracy",f.accuracyMeters?:JSONObject.NULL).put("capturedAt",f.capturedAtEpochMs).put("sequence",f.sequence))}
  p.opaqueEncryptedDetails?.let{j.put("encryptedDetails",Base64.encodeToString(it,Base64.NO_WRAP))}
  return j.toString().toByteArray(Charsets.UTF_8)
 }
 fun decode(bytes:ByteArray):EmergencyPacket{
  require(bytes.size<=64*1024){"Packet exceeds 64 KiB"}
  val j=JSONObject(bytes.toString(Charsets.UTF_8))
  require(j.getInt("v")==VERSION){"Unsupported packet version"}
  val l=j.optJSONObject("location")
  val fix=l?.let{LocationFix(it.getDouble("lat"),it.getDouble("lon"),
   if(it.isNull("accuracy"))null else it.getDouble("accuracy").toFloat(),
   it.getLong("capturedAt"),it.getLong("sequence"))}
  val payload=if(j.has("encryptedDetails"))Base64.decode(j.getString("encryptedDetails"),Base64.DEFAULT)else null
  return EmergencyPacket(
   sosId=j.getString("sosId"),originId=j.getString("originId"),kind=EmergencyKind.valueOf(j.getString("kind")),
   createdAtEpochMs=j.getLong("createdAt"),expiresAtEpochMs=j.getLong("expiresAt"),
   hopCount=j.getInt("hopCount"),maxHops=j.getInt("maxHops"),location=fix,
   status=EmergencyStatus.valueOf(j.getString("status")),revision=j.getLong("revision"),
   updatedAtEpochMs=j.getLong("updatedAt"),opaqueEncryptedDetails=payload
  )
 }
}
