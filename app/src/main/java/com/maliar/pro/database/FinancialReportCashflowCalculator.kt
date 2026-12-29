package com.maliar.pro.database

import com.maliar.pro.utils.CustomerLedgerCalculator
import com.maliar.pro.utils.CustomerLedgerInsights

/**
 * Separates recognized income from actual cash receipts and open customer receivables.
 * Credit-sale Income rows are excluded from cash because the corresponding PAYMENT ledger
 * entries are the actual receipts. Cash refunds reduce cash only in the period they occur.
 */
internal object FinancialReportCashflowCalculator {
    data class Summary(
        val cashReceived: Double,
        val outstandingReceivables: Double,
        val overdueReceivables: Double,
        val dueSoonReceivables: Double
    )

    fun calculate(
        periodIncomes: List<Income>,
        periodEntries: List<CustomerLedgerEntry>,
        periodReturns: List<ProductReturn>,
        allEntries: List<CustomerLedgerEntry>,
        allEntriesAsOfEnd: List<CustomerLedgerEntry>,
        asOfMillis: Long
    ): Summary {
        // Use the full ledger to identify credit-sale income rows even when the ledger
        // event was entered after a backdated sale falls into the selected report period.
        val creditSaleIncomeIds = allEntries
            .filter { it.type == CustomerLedgerType.CREDIT_SALE }
            .mapNotNull { it.linkedIncomeId }
            .toSet()

        val ordinaryCashIncome = periodIncomes
            .filter { it.id !in creditSaleIncomeIds }
            .sumOf { it.amount }
        val receivedCustomerPayments = periodEntries
            .filter { it.type == CustomerLedgerType.PAYMENT }
            .sumOf { it.amount }

        val customerEntries = allEntriesAsOfEnd.groupBy { it.customerId }
        val outstanding = customerEntries.values.sumOf { entries ->
            CustomerLedgerCalculator.totals(entries).balance.coerceAtLeast(0.0)
        }
        val aging = customerEntries.values.map { entries ->
            CustomerLedgerInsights.analyze(entries, asOfMillis)
        }

        return Summary(
            cashReceived = ordinaryCashIncome + receivedCustomerPayments - periodReturns.sumOf { it.cashRefund },
            outstandingReceivables = outstanding,
            overdueReceivables = aging.sumOf { it.overdue },
            dueSoonReceivables = aging.sumOf { it.dueSoon }
        )
    }
}
