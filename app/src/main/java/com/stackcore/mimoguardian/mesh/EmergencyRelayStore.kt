package com.stackcore.mimoguardian.mesh

/**
 * In-memory first implementation of deduplication and latest-location ordering.
 * Production implementation will persist this state in Room and verify packet signatures.
 */
class EmergencyRelayStore {
    private val packets = linkedMapOf<String, EmergencyPacket>()

    @Synchronized
    fun accept(packet: EmergencyPacket, nowEpochMs: Long): Boolean {
        if (packet.isExpired(nowEpochMs) || packet.status != EmergencyStatus.ACTIVE) return false
        val current = packets[packet.sosId]
        if (current == null) {
            packets[packet.sosId] = packet
            return true
        }

        val incomingFix = packet.location
        val currentFix = current.location
        val newerLocation = incomingFix != null &&
            (currentFix == null || incomingFix.sequence > currentFix.sequence)
        val shorterRoute = packet.hopCount < current.hopCount
        val newerStatus = packet.status != current.status

        if (newerLocation || shorterRoute || newerStatus) {
            packets[packet.sosId] = current.copy(
                location = if (newerLocation) incomingFix else currentFix,
                hopCount = minOf(current.hopCount, packet.hopCount),
                status = packet.status
            )
        }
        return false // known SOS: update state, but do not create a second alert
    }

    @Synchronized
    fun get(sosId: String): EmergencyPacket? = packets[sosId]

    @Synchronized
    fun active(nowEpochMs: Long): List<EmergencyPacket> {
        packets.entries.removeAll { (_, packet) -> packet.isExpired(nowEpochMs) }
        return packets.values.filter { it.status == EmergencyStatus.ACTIVE }
    }
}
