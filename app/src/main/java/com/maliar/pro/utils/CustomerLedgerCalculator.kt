package com.maliar.pro.utils

import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType
import com.maliar.pro.database.ProductReturn

/** Pure customer balance arithmetic and FIFO cash/receivable allocation. */
object CustomerLedgerCalculator {
    data class Totals(
        val sales: Double,
        val payments: Double,
        val adjustments: Double,
        val returns: Double,
        val creditSales: Double = sales
    ) {
        val balance: Double get() = creditSales + adjustments - payments - returns
    }

    data class SaleAllocation(val outstandingReceivable: Double, val paidAmount: Double)

    private data class SaleBalance(
        val incomeId: Long?,
        var remaining: Double,
        var paid: Double
    )

    private data class UnappliedCredit(var amount: Double, val isCashPayment: Boolean)

    private data class Event(
        val date: Long,
        val priority: Int,
        val order: Long,
        val entry: CustomerLedgerEntry? = null,
        val productReturn: ProductReturn? = null
    )

    fun totals(entries: List<CustomerLedgerEntry>): Totals {
        // A return is a reversal of a specific credit sale, never a free-standing
        // adjustment. Ignore legacy or malformed RETURN rows without a matching sale link.
        val linkedSaleIds = entries
            .filter { it.type == CustomerLedgerType.CREDIT_SALE || it.type == CustomerLedgerType.CASH_SALE }
            .mapNotNull { it.linkedIncomeId }
            .toSet()
        return Totals(
            sales = entries.filter { it.type == CustomerLedgerType.CREDIT_SALE || it.type == CustomerLedgerType.CASH_SALE }.sumOf { it.amount },
            payments = entries.filter { it.type == CustomerLedgerType.PAYMENT }.sumOf { it.amount },
            adjustments = entries.filter { it.type == CustomerLedgerType.ADJUSTMENT }.sumOf { it.amount },
            returns = entries
                .filter { it.type == CustomerLedgerType.RETURN && it.linkedIncomeId in linkedSaleIds }
                .sumOf { it.amount },
            creditSales = entries.filter { it.type == CustomerLedgerType.CREDIT_SALE }.sumOf { it.amount }
        )
    }

    fun outstandingForSale(
        entries: List<CustomerLedgerEntry>,
        incomeId: Long,
        returns: List<ProductReturn> = emptyList()
    ): Double = allocationForSale(entries, incomeId, returns).outstandingReceivable

    fun paidForSale(
        entries: List<CustomerLedgerEntry>,
        incomeId: Long,
        returns: List<ProductReturn> = emptyList()
    ): Double = allocationForSale(entries, incomeId, returns).paidAmount

    /**
     * Allocates payments FIFO across sales, preserves positive adjustment lots, applies
     * write-offs to the oldest open receivables, and reverses the cash/receivable portions
     * of prior returns against their original sale.
     */
    fun allocationForSale(
        entries: List<CustomerLedgerEntry>,
        incomeId: Long,
        returns: List<ProductReturn> = emptyList()
    ): SaleAllocation {
        val events = buildList {
            entries.filter { it.type != CustomerLedgerType.RETURN }.forEach { entry ->
                add(
                    Event(
                        date = entry.date,
                        priority = if (entry.type == CustomerLedgerType.CREDIT_SALE || entry.type == CustomerLedgerType.CASH_SALE) 0 else 1,
                        order = entry.id,
                        entry = entry
                    )
                )
            }
            returns.forEach { returned ->
                add(Event(date = returned.date, priority = 2, order = returned.id, productReturn = returned))
            }
        }.sortedWith(compareBy<Event> { it.date }.thenBy { it.priority }.thenBy { it.order })

        val openLots = mutableListOf<SaleBalance>()
        val unappliedCredits = mutableListOf<UnappliedCredit>()

        events.forEach { event ->
            val entry = event.entry
            val returned = event.productReturn
            when {
                entry?.type == CustomerLedgerType.CREDIT_SALE -> {
                    val amount = entry.amount.coerceAtLeast(0.0)
                    var remainingSale = amount
                    var paidAmount = 0.0
                    for (credit in unappliedCredits) {
                        if (remainingSale <= 0.0) break
                        val applied = minOf(remainingSale, credit.amount)
                        remainingSale -= applied
                        credit.amount -= applied
                        if (credit.isCashPayment) paidAmount += applied
                    }
                    unappliedCredits.removeAll { it.amount <= 0.0 }
                    openLots += SaleBalance(entry.linkedIncomeId, remainingSale, paidAmount)
                }
                entry?.type == CustomerLedgerType.CASH_SALE -> {
                    // Fully settled at sale time: never create a receivable or consume prepayments.
                    openLots += SaleBalance(entry.linkedIncomeId, 0.0, entry.amount.coerceAtLeast(0.0))
                }
                entry?.type == CustomerLedgerType.PAYMENT -> {
                    var remainingPayment = entry.amount.coerceAtLeast(0.0)
                    for (lot in openLots) {
                        if (remainingPayment <= 0.0) break
                        val applied = minOf(lot.remaining, remainingPayment)
                        lot.remaining -= applied
                        lot.paid += applied
                        remainingPayment -= applied
                    }
                    if (remainingPayment > 0.0) {
                        unappliedCredits += UnappliedCredit(remainingPayment, isCashPayment = true)
                    }
                }
                entry?.type == CustomerLedgerType.ADJUSTMENT -> {
                    if (entry.amount > 0.0) {
                        openLots += SaleBalance(null, entry.amount, 0.0)
                    } else if (entry.amount < 0.0) {
                        var writeOff = -entry.amount
                        for (lot in openLots) {
                            if (writeOff <= 0.0) break
                            val applied = minOf(lot.remaining, writeOff)
                            lot.remaining -= applied
                            writeOff -= applied
                        }
                        if (writeOff > 0.0) {
                            unappliedCredits += UnappliedCredit(writeOff, isCashPayment = false)
                        }
                    }
                }
                returned != null -> {
                    val lot = openLots.firstOrNull { it.incomeId == returned.saleIncomeId }
                    if (lot != null) {
                        lot.remaining = (lot.remaining - returned.receivableReduction).coerceAtLeast(0.0)
                        lot.paid = (lot.paid - returned.cashRefund).coerceAtLeast(0.0)
                    }
                }
            }
        }

        val sale = openLots.firstOrNull { it.incomeId == incomeId }
        return SaleAllocation(
            outstandingReceivable = sale?.remaining ?: 0.0,
            paidAmount = sale?.paid ?: 0.0
        )
    }
}
