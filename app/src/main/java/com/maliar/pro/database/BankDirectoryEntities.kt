package com.maliar.pro.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** A bank-SMS identity link; full identifiers and raw SMS bodies are never stored. */
@Entity(
    tableName = "bank_sms_account_connections",
    indices = [
        Index(value = ["bankId", "senderKey", "accountIdentityHash"], unique = true),
        Index(value = ["assetId"])
    ]
)
data class BankSmsAccountConnection(
    @PrimaryKey val id: String,
    val bankId: String,
    val bankName: String,
    val senderKey: String,
    val accountIdentityHash: String,
    val maskedAccount: String,
    val assetId: Long,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

/** User-approved declarative SMS template. Marker values are plain text, not executable regex. */
@Entity(
    tableName = "bank_sms_personal_templates",
    indices = [Index(value = ["bankId"]), Index(value = ["bankId", "senderKey"])]
)
data class BankSmsPersonalTemplate(
    @PrimaryKey val id: String,
    val bankId: String,
    val bankName: String,
    val label: String,
    val senderKey: String,
    val amountMarker: String,
    val balanceMarker: String,
    val accountMarker: String,
    val incomingMarkers: String,
    val outgoingMarkers: String,
    val amountUnit: String,
    val currencyCode: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val enabled: Boolean = true
)
