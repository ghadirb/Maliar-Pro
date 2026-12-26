package com.maliar.pro.database

import com.maliar.pro.utils.CustomerLedgerCalculator

/**
 * Separates recognized income from actual cash receipts and open customer receivables.
 * Credit-sale Income rows are excluded from cash because the corresponding PAYMENT ledger
 * entries are the actual receipts. Cash refunds reduce cash only in the period they occur.
 */
internal object FinancialReportCashflowCalculator {
    data class Summary(
        val cashReceived: Double,
        val outstandingReceivables: Double
    )

    fun calculate(
        periodIncomes: List<Income>,
        periodEntries: List<CustomerLedgerEntry>,
        periodReturns: List<ProductReturn>,
        allEntriesAsOfEnd: List<CustomerLedgerEntry>
    ): Summary {
        val creditSaleIncomeIds = allEntriesAsOfEnd
            .filter { it.type == CustomerLedgerType.CREDIT_SALE }
            .mapNotNull { it.linkedIncomeId }
            .toSet()

        val ordinaryCashIncome = periodIncomes
            .filter { it.id !in creditSaleIncomeIds }
            .sumOf { it.amount }
        val receivedCustomerPayments = periodEntries
            .filter { it.type == CustomerLedgerType.PAYMENT }
            .sumOf { it.amount }

        val outstanding = allEntriesAsOfEnd
            .groupBy { it.customerId }
            .values
            .sumOf { customerEntries ->
                CustomerLedgerCalculator.totals(customerEntries).balance.coerceAtLeast(0.0)
            }

        return Summary(
            cashReceived = ordinaryCashIncome + receivedCustomerPayments - periodReturns.sumOf { it.cashRefund },
            outstandingReceivables = outstanding
        )
    }
}
