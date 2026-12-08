package com.stackcore.mimoguardian.mesh

/**
 * Deterministic in-memory test double. Production inbox and relay queue use Room.
 * Returns true only for the first ACTIVE alert, not for later updates or terminal events.
 */
class EmergencyRelayStore {
    private val packets = linkedMapOf<String, EmergencyPacket>()

    @Synchronized
    fun accept(packet: EmergencyPacket, nowEpochMs: Long): Boolean {
        val result = EmergencyPacketMerger.merge(packets[packet.sosId], packet, nowEpochMs)
        val merged = result.packet
        if (merged != null && result.changed) packets[packet.sosId] = merged
        return result.isFirstReceipt
    }

    @Synchronized
    fun get(sosId: String): EmergencyPacket? = packets[sosId]

    @Synchronized
    fun active(nowEpochMs: Long): List<EmergencyPacket> {
        packets.entries.removeAll { (_, packet) -> packet.isExpired(nowEpochMs) }
        return packets.values.filter { it.status == EmergencyStatus.ACTIVE }
    }

    @Synchronized
    fun pendingForRelay(nowEpochMs: Long): List<EmergencyPacket> =
        packets.values.filter { it.canRelay(nowEpochMs) }
}
