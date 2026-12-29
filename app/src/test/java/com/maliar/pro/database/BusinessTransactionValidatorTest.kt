package com.maliar.pro.database

import org.junit.Assert.fail
import org.junit.Test

class BusinessTransactionValidatorTest {
    @Test
    fun `valid product purchase is accepted`() {
        BusinessTransactionValidator.validate(
            BusinessTransaction(
                type = BusinessTransactionType.PRODUCT_PURCHASE,
                amount = 300_000.0,
                productName = "کالای آزمایشی",
                quantity = 3.0,
                unitCost = 100_000.0
            )
        )
    }

    @Test
    fun `non finite and non positive transaction amounts are rejected`() {
        listOf(0.0, -1.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { amount ->
            assertInvalid(
                BusinessTransaction(type = BusinessTransactionType.OWNER_DRAW, amount = amount)
            )
        }
    }

    @Test
    fun `purchase requires a named product and positive finite quantity and cost`() {
        val valid = BusinessTransaction(
            type = BusinessTransactionType.PRODUCT_PURCHASE,
            amount = 100.0,
            productName = "کالا",
            quantity = 1.0,
            unitCost = 100.0
        )
        assertInvalid(valid.copy(productName = "  "))
        assertInvalid(valid.copy(quantity = 0.0))
        assertInvalid(valid.copy(quantity = Double.NaN))
        assertInvalid(valid.copy(unitCost = 0.0))
        assertInvalid(valid.copy(unitCost = Double.POSITIVE_INFINITY))
    }

    @Test
    fun `cash movement types do not require product purchase fields`() {
        listOf(
            BusinessTransactionType.TRANSFER,
            BusinessTransactionType.OWNER_DRAW,
            BusinessTransactionType.CAPITAL_INJECTION,
            BusinessTransactionType.BANK_FEE
        ).forEach { type ->
            BusinessTransactionValidator.validate(
                BusinessTransaction(type = type, amount = 50_000.0)
            )
        }
    }

    private fun assertInvalid(item: BusinessTransaction) {
        try {
            BusinessTransactionValidator.validate(item)
            fail("Expected invalid business transaction to be rejected: $item")
        } catch (_: IllegalArgumentException) {
            // Expected.
        }
    }
}
