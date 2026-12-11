package com.stackcore.mimoguardian.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "trusted_contacts",
    indices = [Index(value = ["trustState"])]
)
data class TrustedContactEntity(
    @PrimaryKey val fingerprint: String,
    val displayName: String,
    val publicKeyX509: ByteArray,
    val trustState: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)
