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

    private data class OpenAmount(val amount: Double, val dueDate: Long?)

    fun analyze(entries: List<CustomerLedgerEntry>, now: Long, dueSoonDays: Int = 7): AgingSummary {
        val open = mutableListOf<OpenAmount>()
        entries.sortedWith(compareBy<CustomerLedgerEntry> { it.date }.thenBy { it.id }).forEach { entry ->
            when (entry.type) {
                CustomerLedgerType.CREDIT_SALE -> if (entry.amount > 0.0) {
                    open += OpenAmount(entry.amount, entry.dueDate)
                }
                CustomerLedgerType.PAYMENT -> reduceOldest(open, entry.amount)
                CustomerLedgerType.ADJUSTMENT -> {
                    if (entry.amount > 0.0) open += OpenAmount(entry.amount, null)
                    else if (entry.amount < 0.0) reduceOldest(open, -entry.amount)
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

    private fun reduceOldest(open: MutableList<OpenAmount>, amount: Double) {
        var remaining = amount.coerceAtLeast(0.0)
        for (index in open.indices) {
            if (remaining <= 0.0) break
            val lot = open[index]
            val applied = minOf(lot.amount, remaining)
            open[index] = lot.copy(amount = lot.amount - applied)
            remaining -= applied
        }
    }

    private const val DAY_MS = 24L * 60L * 60L * 1000L
}
