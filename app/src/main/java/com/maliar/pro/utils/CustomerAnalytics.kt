package com.maliar.pro.utils

import com.maliar.pro.database.CustomerBalance
import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType

/**
 * Local-only customer segmentation. It accepts already-loaded ledger data and never
 * transmits customer names, phone numbers, balances or purchase history.
 */
object CustomerAnalytics {
    data class CustomerSignal(
        val customerId: Long,
        val customerName: String,
        val salesTotal: Double,
        val purchaseCount: Int,
        val lastPurchaseAt: Long?,
        val daysSinceLastPurchase: Long?,
        val outstandingBalance: Double
    )

    data class Summary(
        val repeatCustomers: List<CustomerSignal>,
        val atRiskCustomers: List<CustomerSignal>,
        val highValueCustomers: List<CustomerSignal>
    )

    fun analyze(
        balances: List<CustomerBalance>,
        entriesByCustomer: Map<Long, List<CustomerLedgerEntry>>,
        now: Long,
        inactiveAfterDays: Int = 60,
        repeatPurchaseMinimum: Int = 3
    ): Summary {
        val signals = balances.mapNotNull { balance ->
            val sales = entriesByCustomer[balance.customer.id].orEmpty()
                .filter { (it.type == CustomerLedgerType.CREDIT_SALE || it.type == CustomerLedgerType.CASH_SALE) && it.amount > 0.0 }
            if (sales.isEmpty()) return@mapNotNull null
            val lastPurchase = sales.maxOfOrNull { it.date }
            val days = lastPurchase?.let { ((now - it).coerceAtLeast(0L) / DAY_MS) }
            CustomerSignal(
                customerId = balance.customer.id,
                customerName = balance.customer.name,
                salesTotal = balance.sales.coerceAtLeast(0.0),
                purchaseCount = sales.size,
                lastPurchaseAt = lastPurchase,
                daysSinceLastPurchase = days,
                outstandingBalance = balance.balance.coerceAtLeast(0.0)
            )
        }
        val highValueCount = if (signals.isEmpty()) 0 else
            kotlin.math.ceil(signals.size * HIGH_VALUE_SHARE).toInt().coerceAtLeast(1)
        return Summary(
            repeatCustomers = signals.filter { it.purchaseCount >= repeatPurchaseMinimum }
                .sortedWith(compareByDescending<CustomerSignal> { it.purchaseCount }.thenByDescending { it.salesTotal }),
            atRiskCustomers = signals.filter {
                it.purchaseCount >= 2 && (it.daysSinceLastPurchase ?: 0L) >= inactiveAfterDays
            }.sortedWith(compareByDescending<CustomerSignal> { it.daysSinceLastPurchase ?: 0L }.thenByDescending { it.salesTotal }),
            highValueCustomers = signals.sortedByDescending { it.salesTotal }.take(highValueCount)
                .filter { it.salesTotal > 0.0 }
        )
    }

    private const val DAY_MS = 24L * 60L * 60L * 1000L
    private const val HIGH_VALUE_SHARE = 0.20
}
