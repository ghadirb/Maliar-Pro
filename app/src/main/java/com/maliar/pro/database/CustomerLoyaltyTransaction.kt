package com.maliar.pro.database

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class LoyaltyTransactionType { EARN, RETURN_REVERSAL, SALE_VOID_REVERSAL, REDEEM }

/** Immutable audit trail. Positive pointsDelta earn points; negative values reverse or redeem them. */
@Entity(
    tableName = "customer_loyalty_transactions",
    indices = [Index(value = ["customerId", "createdAt"]), Index(value = ["saleIncomeId"])]
)
data class CustomerLoyaltyTransaction(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val customerId: Long,
    val pointsDelta: Int,
    val type: LoyaltyTransactionType,
    val basisAmount: Double,
    val saleIncomeId: Long? = null,
    val productReturnId: Long? = null,
    val note: String = "",
    val createdAt: Long = System.currentTimeMillis()
)
