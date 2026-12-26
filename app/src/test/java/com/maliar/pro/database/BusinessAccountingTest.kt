package com.maliar.pro.database

import org.junit.Assert.assertEquals
import org.junit.Test

class BusinessAccountingTest {
    @Test fun `service income is entirely profit`() {
        assertEquals(150_000.0, Income(amount = 150_000.0, description = "خدمت", date = 0).profit, 0.0)
    }

    @Test fun `product sale profit excludes cost of goods and discount stays auditable`() {
        val sale = Income(amount = 140_000.0, description = "فروش", date = 0,
            isProductSale = true, costOfGoods = 80_000.0, productName = "کالا",
            productQuantity = 1.0, listPrice = 150_000.0, discountAmount = 10_000.0)
        assertEquals(60_000.0, sale.profit, 0.0)
        assertEquals(10_000.0, sale.listPrice - sale.amount, 0.0)
    }

    @Test fun `manual inventory adjustment adds and removes stock`() {
        assertEquals(12.5, InventoryAdjustmentCalculator.apply(10.0, 2.5), 0.0)
        assertEquals(7.0, InventoryAdjustmentCalculator.apply(10.0, -3.0), 0.0)
    }

    @Test fun `manual inventory adjustment rejects negative resulting stock`() {
        try {
            InventoryAdjustmentCalculator.apply(2.0, -3.0)
            throw AssertionError("Expected a negative stock adjustment to be rejected")
        } catch (_: IllegalArgumentException) {
            // Expected: inventory cannot become negative.
        }
    }

    @Test fun `manual inventory adjustment rejects zero and non-finite deltas`() {
        listOf(0.0, Double.NaN, Double.POSITIVE_INFINITY).forEach { delta ->
            try {
                InventoryAdjustmentCalculator.apply(2.0, delta)
                throw AssertionError("Expected invalid delta to be rejected")
            } catch (_: IllegalArgumentException) {
                // Expected.
            }
        }
    }

}
