package com.maliar.pro.utils

import com.maliar.pro.database.Customer
import com.maliar.pro.database.CustomerBalance
import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CustomerAnalyticsTest {
    @Test fun segmentsRepeatInactiveAndHighValueCustomersLocally() {
        val now = 100L * DAY
        val balances = listOf(
            balance(1, "وفادار", 900.0, 100.0),
            balance(2, "در معرض ریزش", 500.0, 0.0),
            balance(3, "ارزشمند", 2000.0, 0.0),
            balance(4, "تک خرید", 100.0, 0.0)
        )
        val entries = mapOf(
            1L to sales(1, listOf(20L, 40L, 90L)),
            2L to sales(2, listOf(1L, 10L)),
            3L to sales(3, listOf(70L, 80L)),
            4L to sales(4, listOf(99L))
        )
        val result = CustomerAnalytics.analyze(balances, entries, now)
        assertEquals(listOf(1L), result.repeatCustomers.map { it.customerId })
        assertEquals(listOf(2L), result.atRiskCustomers.map { it.customerId })
        assertEquals(3L, result.highValueCustomers.first().customerId)
    }

    @Test fun cashSalesCountAsCustomerPurchasesForLoyaltySegmentation() {
        val customerBalance = balance(9, "مشتری نقدی", 300.0, 0.0)
        val entries = mapOf(9L to listOf(
            CustomerLedgerEntry(id = 1, customerId = 9, type = CustomerLedgerType.CASH_SALE, amount = 100.0, date = DAY),
            CustomerLedgerEntry(id = 2, customerId = 9, type = CustomerLedgerType.CASH_SALE, amount = 100.0, date = 2L * DAY),
            CustomerLedgerEntry(id = 3, customerId = 9, type = CustomerLedgerType.CASH_SALE, amount = 100.0, date = 3L * DAY)
        ))
        val result = CustomerAnalytics.analyze(listOf(customerBalance), entries, 4L * DAY)
        assertEquals(listOf(9L), result.repeatCustomers.map { it.customerId })
        assertEquals(3, result.repeatCustomers.single().purchaseCount)
    }

    @Test fun excludesCustomersWithoutPurchasesAndDoesNotTreatPaymentsAsPurchases() {
        val balances = listOf(balance(1, "بدون خرید", 0.0, 0.0))
        val entries = mapOf(1L to listOf(
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 50.0, date = DAY)
        ))
        val result = CustomerAnalytics.analyze(balances, entries, 100L * DAY)
        assertTrue(result.repeatCustomers.isEmpty())
        assertTrue(result.atRiskCustomers.isEmpty())
        assertTrue(result.highValueCustomers.isEmpty())
    }

    private fun balance(id: Long, name: String, sales: Double, debt: Double) = CustomerBalance(
        customer = Customer(id = id, name = name), sales = sales, payments = 0.0,
        adjustments = 0.0, returns = 0.0, balance = debt, lastTransactionAt = null
    )

    private fun sales(customerId: Long, days: List<Long>) = days.mapIndexed { index, day ->
        CustomerLedgerEntry(id = index + 1L, customerId = customerId,
            type = CustomerLedgerType.CREDIT_SALE, amount = 100.0, date = day * DAY)
    }

    companion object { private const val DAY = 24L * 60L * 60L * 1000L }
}
