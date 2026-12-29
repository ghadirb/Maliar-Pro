package com.maliar.pro.database

import org.junit.Assert.assertEquals
import org.junit.Test

class FinancialReportCashflowCalculatorTest {

    @Test
    fun separatesCreditSalesFromCashAndIncludesPaymentsAndRefunds() {
        val creditSale = Income(
            id = 1L, amount = 1_000.0, description = "فروش نسیه",
            date = 10L, isProductSale = true
        )
        val cashIncome = Income(
            id = 2L, amount = 200.0, description = "درآمد نقدی", date = 10L
        )
        val entries = listOf(
            CustomerLedgerEntry(
                id = 1L, customerId = 7L, type = CustomerLedgerType.CREDIT_SALE,
                amount = 1_000.0, date = 10L, linkedIncomeId = 1L
            ),
            CustomerLedgerEntry(
                id = 2L, customerId = 7L, type = CustomerLedgerType.PAYMENT,
                amount = 300.0, date = 11L, accountId = 4L
            ),
            CustomerLedgerEntry(
                id = 3L, customerId = 7L, type = CustomerLedgerType.RETURN,
                amount = 100.0, date = 12L, linkedIncomeId = 1L
            )
        )
        val returned = ProductReturn(
            id = 1L, saleIncomeId = 1L, customerId = 7L, quantity = 1.0,
            revenueReversed = 150.0, costOfGoodsReversed = 0.0,
            receivableReduction = 100.0, cashRefund = 50.0, date = 12L
        )

        val summary = FinancialReportCashflowCalculator.calculate(
            periodIncomes = listOf(creditSale, cashIncome),
            periodEntries = entries,
            periodReturns = listOf(returned),
            allEntries = entries,
            allEntriesAsOfEnd = entries,
            asOfMillis = 12L
        )

        assertEquals(450.0, summary.cashReceived, 0.001)
        assertEquals(600.0, summary.outstandingReceivables, 0.001)
    }

    @Test
    fun receivablesUseAllHistoryButExcludeCustomerCreditBalances() {
        val entries = listOf(
            CustomerLedgerEntry(
                id = 1L, customerId = 1L, type = CustomerLedgerType.CREDIT_SALE,
                amount = 500.0, date = 1L
            ),
            CustomerLedgerEntry(
                id = 2L, customerId = 1L, type = CustomerLedgerType.PAYMENT,
                amount = 100.0, date = 2L
            ),
            CustomerLedgerEntry(
                id = 3L, customerId = 2L, type = CustomerLedgerType.PAYMENT,
                amount = 250.0, date = 2L
            )
        )

        val summary = FinancialReportCashflowCalculator.calculate(
            periodIncomes = emptyList(),
            periodEntries = emptyList(),
            periodReturns = emptyList(),
            allEntries = entries,
            allEntriesAsOfEnd = entries,
            asOfMillis = 2L
        )

        assertEquals(400.0, summary.outstandingReceivables, 0.001)
    }

    @Test
    fun doesNotCountCreditSaleAsCashWhenLedgerEntryLinksItsIncome() {
        val sale = Income(
            id = 9L, amount = 900.0, description = "فروش نسیه",
            date = 5L, isProductSale = true
        )
        val entry = CustomerLedgerEntry(
            id = 1L, customerId = 3L, type = CustomerLedgerType.CREDIT_SALE,
            amount = 900.0, date = 5L, linkedIncomeId = 9L
        )

        val summary = FinancialReportCashflowCalculator.calculate(
            periodIncomes = listOf(sale),
            periodEntries = emptyList(),
            periodReturns = emptyList(),
            allEntries = listOf(entry),
            allEntriesAsOfEnd = listOf(entry),
            asOfMillis = 5L
        )

        assertEquals(0.0, summary.cashReceived, 0.001)
        assertEquals(900.0, summary.outstandingReceivables, 0.001)
    }
    @Test
    fun backdatedCreditSaleIsNotMisclassifiedAsCashBeforeLedgerEntryDate() {
        val backdatedSale = Income(
            id = 21L, amount = 700.0, description = "فروش نسیه با تاریخ قدیمی",
            date = 100L, isProductSale = true
        )
        val laterLedgerEntry = CustomerLedgerEntry(
            id = 5L, customerId = 8L, type = CustomerLedgerType.CREDIT_SALE,
            amount = 700.0, date = 500L, linkedIncomeId = 21L
        )

        val summary = FinancialReportCashflowCalculator.calculate(
            periodIncomes = listOf(backdatedSale),
            periodEntries = emptyList(),
            periodReturns = emptyList(),
            allEntries = listOf(laterLedgerEntry),
            allEntriesAsOfEnd = emptyList(),
            asOfMillis = 200L
        )

        assertEquals(0.0, summary.cashReceived, 0.001)
        assertEquals(0.0, summary.outstandingReceivables, 0.001)
    }


    @Test
    fun separatesOverdueAndDueSoonReceivablesAfterFifoPayments() {
        val entries = listOf(
            CustomerLedgerEntry(
                id = 1L, customerId = 4L, type = CustomerLedgerType.CREDIT_SALE,
                amount = 100.0, date = 1L, dueDate = 5L
            ),
            CustomerLedgerEntry(
                id = 2L, customerId = 4L, type = CustomerLedgerType.CREDIT_SALE,
                amount = 80.0, date = 2L, dueDate = 15L
            ),
            CustomerLedgerEntry(
                id = 3L, customerId = 4L, type = CustomerLedgerType.PAYMENT,
                amount = 40.0, date = 6L
            )
        )
        val summary = FinancialReportCashflowCalculator.calculate(
            periodIncomes = emptyList(),
            periodEntries = emptyList(),
            periodReturns = emptyList(),
            allEntries = entries,
            allEntriesAsOfEnd = entries,
            asOfMillis = 10L
        )

        assertEquals(140.0, summary.outstandingReceivables, 0.001)
        assertEquals(60.0, summary.overdueReceivables, 0.001)
        assertEquals(80.0, summary.dueSoonReceivables, 0.001)
    }

}
