package com.maliar.pro.utils

import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType

/** Pure balance arithmetic and FIFO sale allocation for the customer ledger. */
object CustomerLedgerCalculator {
    data class Totals(
        val sales: Double,
        val payments: Double,
        val adjustments: Double,
        val returns: Double
    ) {
        val balance: Double get() = sales + adjustments - payments - returns
    }

    private data class SaleBalance(val incomeId: Long, var remaining: Double)

    fun totals(entries: List<CustomerLedgerEntry>): Totals = Totals(
        sales = entries.filter { it.type == CustomerLedgerType.CREDIT_SALE }.sumOf { it.amount },
        payments = entries.filter { it.type == CustomerLedgerType.PAYMENT }.sumOf { it.amount },
        adjustments = entries.filter { it.type == CustomerLedgerType.ADJUSTMENT }.sumOf { it.amount },
        returns = entries.filter { it.type == CustomerLedgerType.RETURN }.sumOf { it.amount }
    )

    /**
     * Allocates payments FIFO across credit sales and applies earlier sale-linked returns.
     * Adjustments remain customer-level and are intentionally not assigned to a sale.
     */
    fun outstandingForSale(entries: List<CustomerLedgerEntry>, incomeId: Long): Double {
        val openSales = mutableListOf<SaleBalance>()
        var unappliedCredit = 0.0
        entries.sortedWith(compareBy<CustomerLedgerEntry> { it.date }.thenBy { it.id }).forEach { entry ->
            when (entry.type) {
                CustomerLedgerType.CREDIT_SALE -> entry.linkedIncomeId?.let {
                    val amount = entry.amount.coerceAtLeast(0.0)
                    val appliedCredit = minOf(amount, unappliedCredit)
                    unappliedCredit -= appliedCredit
                    openSales += SaleBalance(it, amount - appliedCredit)
                }
                CustomerLedgerType.PAYMENT -> {
                    var remainingPayment = entry.amount.coerceAtLeast(0.0)
                    for (sale in openSales) {
                        if (remainingPayment <= 0.0) break
                        val applied = minOf(sale.remaining, remainingPayment)
                        sale.remaining -= applied
                        remainingPayment -= applied
                    }
                    unappliedCredit += remainingPayment
                }
                CustomerLedgerType.RETURN -> {
                    val sale = openSales.firstOrNull { it.incomeId == entry.linkedIncomeId }
                    if (sale != null) sale.remaining = (sale.remaining - entry.amount).coerceAtLeast(0.0)
                }
                CustomerLedgerType.ADJUSTMENT -> {
                    // A negative account adjustment is a write-off and reduces the oldest
                    // open receivables first. Positive adjustments remain unassigned to a sale.
                    var writeOff = (-entry.amount).coerceAtLeast(0.0)
                    for (sale in openSales) {
                        if (writeOff <= 0.0) break
                        val applied = minOf(sale.remaining, writeOff)
                        sale.remaining -= applied
                        writeOff -= applied
                    }
                    unappliedCredit += writeOff
                }
            }
        }
        return openSales.firstOrNull { it.incomeId == incomeId }?.remaining ?: 0.0
    }
}
