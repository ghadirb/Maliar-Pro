package com.maliar.pro.utils

import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CustomerLedgerInsightsTest {
    @Test fun cashSalesDoNotAppearAsOpenOrOverdueReceivables() {
        val summary = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(
                id = 1, customerId = 1, type = CustomerLedgerType.CASH_SALE,
                amount = 250_000.0, date = 10, dueDate = 20, linkedIncomeId = 91
            )
        ), now = 100)
        assertEquals(0.0, summary.outstanding, 0.0)
        assertEquals(0.0, summary.overdue, 0.0)
        assertEquals(0.0, summary.dueSoon, 0.0)
    }

    @Test fun paymentsSettleOldestInvoiceBeforeOverdueIsCalculated() {
        val now = 10L * DAY
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 100.0, date = 1L * DAY, dueDate = 5L * DAY),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 80.0, date = 2L * DAY, dueDate = 9L * DAY),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 100.0, date = 8L * DAY)
        ), now)

        assertEquals(80.0, result.outstanding, 0.0)
        assertEquals(80.0, result.overdue, 0.0)
        assertEquals(0.0, result.dueSoon, 0.0)
        assertEquals(9L * DAY, result.oldestOverdueAt)
    }

    @Test fun paymentCanClearOverdueAmountAndUpcomingDueIsSeparate() {
        val now = 10L * DAY
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 150.0, date = DAY, dueDate = 8L * DAY),
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 100.0, date = 9L * DAY),
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 70.0, date = 9L * DAY, dueDate = 15L * DAY)
        ), now)

        assertEquals(120.0, result.outstanding, 0.0)
        assertEquals(50.0, result.overdue, 0.0)
        assertEquals(70.0, result.dueSoon, 0.0)
    }

    @Test fun unappliedCreditOffsetsFutureCreditSales() {
        val now = 10L * DAY
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -120.0, date = DAY),
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 100.0, date = 2L * DAY, dueDate = 5L * DAY),
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 80.0, date = 3L * DAY, dueDate = 9L * DAY)
        ), now)

        assertEquals(60.0, result.outstanding, 0.0)
        assertEquals(60.0, result.overdue, 0.0)
        assertEquals(0.0, result.dueSoon, 0.0)
    }

    @Test fun salesWithoutDueDateAreNotReportedAsOverdue() {
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 90.0, date = 1L, dueDate = null)
        ), 100L)
        assertEquals(90.0, result.outstanding, 0.0)
        assertEquals(0.0, result.overdue, 0.0)
        assertNull(result.oldestOverdueAt)
    }

    @Test fun sameTimestampReturnIsAppliedAfterItsLinkedSaleEvenWithLowerRowId() {
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(
                id = 1, customerId = 1, type = CustomerLedgerType.RETURN,
                amount = 40.0, date = 5L * DAY, linkedIncomeId = 77
            ),
            CustomerLedgerEntry(
                id = 2, customerId = 1, type = CustomerLedgerType.CREDIT_SALE,
                amount = 100.0, date = 5L * DAY, dueDate = 6L * DAY, linkedIncomeId = 77
            )
        ), 10L * DAY)

        assertEquals(60.0, result.outstanding, 0.0)
        assertEquals(60.0, result.overdue, 0.0)
        assertEquals(0.0, result.dueSoon, 0.0)
    }

    @Test fun returnWithoutLinkedIncomeDoesNotReduceUnrelatedAdjustmentBalance() {
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(
                id = 1, customerId = 1, type = CustomerLedgerType.ADJUSTMENT,
                amount = 50.0, date = DAY
            ),
            CustomerLedgerEntry(
                id = 2, customerId = 1, type = CustomerLedgerType.RETURN,
                amount = 30.0, date = 2L * DAY, linkedIncomeId = null
            )
        ), 10L * DAY)

        assertEquals(50.0, result.outstanding, 0.0)
        assertEquals(0.0, result.overdue, 0.0)
        assertEquals(0.0, result.dueSoon, 0.0)
    }

    companion object { private const val DAY = 24L * 60L * 60L * 1000L }

    @Test fun productReturnReducesTheLinkedInvoiceBeforeOverdueAging() {
        val now = 10L * DAY
        val result = CustomerLedgerInsights.analyze(listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = DAY, dueDate = 5L * DAY, linkedIncomeId = 77),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.RETURN, amount = 400.0, date = 8L * DAY, linkedIncomeId = 77)
        ), now)

        assertEquals(600.0, result.outstanding, 0.0)
        assertEquals(600.0, result.overdue, 0.0)
        assertEquals(0.0, result.dueSoon, 0.0)
    }
}
