package com.maliar.pro.utils

import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType

/**
 * Ages unpaid customer invoices by applying receipts to the oldest open sale first.
 * This keeps overdue figures from counting a fully paid old invoice as overdue.
 */
object CustomerLedgerInsights {
    data class AgingSummary(
        val outstanding: Double,
        val overdue: Double,
        val dueSoon: Double,
        val oldestOverdueAt: Long?
    )

    private data class OpenAmount(val amount: Double, val dueDate: Long?, val incomeId: Long? = null)

    fun analyze(entries: List<CustomerLedgerEntry>, now: Long, dueSoonDays: Int = 7): AgingSummary {
        val open = mutableListOf<OpenAmount>()
        // Credits that exceed the currently open debt remain available for future sales.
        var unappliedCredit = 0.0
        // Match CustomerLedgerCalculator's event ordering: sales first, then payments and
        // adjustments, and returns last. In particular, a same-timestamp RETURN must not
        // be processed before its linked CREDIT_SALE just because its row ID is smaller.
        entries.sortedWith(
            compareBy<CustomerLedgerEntry> { it.date }
                .thenBy { entry ->
                    when (entry.type) {
                        CustomerLedgerType.CREDIT_SALE, CustomerLedgerType.CASH_SALE -> 0
                        CustomerLedgerType.PAYMENT, CustomerLedgerType.ADJUSTMENT -> 1
                        CustomerLedgerType.RETURN -> 2
                    }
                }
                .thenBy { it.id }
        ).forEach { entry ->
            when (entry.type) {
                CustomerLedgerType.CREDIT_SALE -> if (entry.amount > 0.0) {
                    val appliedCredit = minOf(entry.amount, unappliedCredit)
                    unappliedCredit -= appliedCredit
                    val remainingSale = entry.amount - appliedCredit
                    if (remainingSale > 0.0) open += OpenAmount(remainingSale, entry.dueDate, entry.linkedIncomeId)
                }
                CustomerLedgerType.CASH_SALE -> Unit // Cash sales never create an open receivable.
                CustomerLedgerType.PAYMENT -> unappliedCredit += reduceOldest(open, entry.amount)
                CustomerLedgerType.ADJUSTMENT -> {
                    if (entry.amount > 0.0) open += OpenAmount(entry.amount, null, null)
                    else if (entry.amount < 0.0) unappliedCredit += reduceOldest(open, -entry.amount)
                }
                CustomerLedgerType.RETURN -> {
                    // A return must identify its original sale. Null IDs must never match
                    // adjustment lots (or any other unlinked balance) whose incomeId is null.
                    val linkedIncomeId = entry.linkedIncomeId
                    if (linkedIncomeId != null) {
                        val index = open.indexOfFirst { it.incomeId == linkedIncomeId }
                        if (index >= 0) {
                            val lot = open[index]
                            open[index] = lot.copy(amount = (lot.amount - entry.amount).coerceAtLeast(0.0))
                        }
                    }
                }
            }
        }
        val endOfDueSoon = now + dueSoonDays.coerceAtLeast(0) * DAY_MS
        val overdueLots = open.filter { it.amount > 0.0 && it.dueDate != null && it.dueDate < now }
        return AgingSummary(
            outstanding = open.sumOf { it.amount.coerceAtLeast(0.0) },
            overdue = overdueLots.sumOf { it.amount },
            dueSoon = open.filter { it.amount > 0.0 && it.dueDate != null && it.dueDate in now..endOfDueSoon }.sumOf { it.amount },
            oldestOverdueAt = overdueLots.mapNotNull { it.dueDate }.minOrNull()
        )
    }

    /** Returns the portion of a credit that could not be matched to an open debt. */
    private fun reduceOldest(open: MutableList<OpenAmount>, amount: Double): Double {
        var remaining = amount.coerceAtLeast(0.0)
        for (index in open.indices) {
            if (remaining <= 0.0) break
            val lot = open[index]
            val applied = minOf(lot.amount, remaining)
            open[index] = lot.copy(amount = lot.amount - applied)
            remaining -= applied
        }
        return remaining
    }

    private const val DAY_MS = 24L * 60L * 60L * 1000L
}
