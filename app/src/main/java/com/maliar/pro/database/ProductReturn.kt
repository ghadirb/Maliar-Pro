package com.maliar.pro.database

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Immutable audit record for a full or partial return of an existing product sale.
 * Monetary fields are split so an unpaid credit sale reduces receivable while only
 * money already collected is refunded to a cash/bank account.
 */
@Entity(
    tableName = "product_returns",
    indices = [Index(value = ["saleIncomeId"])]
)
data class ProductReturn(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val saleIncomeId: Long,
    val customerId: Long? = null,
    val quantity: Double,
    val revenueReversed: Double,
    val costOfGoodsReversed: Double,
    val receivableReduction: Double,
    val cashRefund: Double,
    @ColumnInfo(defaultValue = "0.0") val nonCashOffset: Double = 0.0,
    val refundAccountId: Long? = null,
    val note: String = "",
    val date: Long = System.currentTimeMillis(),
    val createdAt: Long = System.currentTimeMillis()
)
