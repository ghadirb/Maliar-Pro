package com.maliar.pro.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductSalePricingCalculatorTest {
    @Test fun recordedAmountRemainsTheSourceOfTruthForProfit() {
        val preview = ProductSalePricingCalculator.calculate(900.0, 500.0, 1_000.0, 100.0)
        assertEquals(900.0, preview.recordedAmount, 0.0)
        assertEquals(900.0, preview.grossProfit + 500.0, 0.0)
        assertEquals(900.0, preview.expectedNetAmount?.plus(100.0) ?: 0.0, 0.0)
        assertFalse(preview.amountMatchesDiscountBreakdown)
    }

    @Test fun matchingDiscountBreakdownIsRecognized() {
        val preview = ProductSalePricingCalculator.calculate(900.0, 500.0, 1_000.0, 100.0)
        assertTrue(preview.hasValidDiscount)
        assertTrue(preview.amountMatchesDiscountBreakdown)
    }

    @Test fun discountGreaterThanListPriceIsInvalidAndHasNoExpectedNet() {
        val preview = ProductSalePricingCalculator.calculate(100.0, 50.0, 1_000.0, 1_100.0)
        assertFalse(preview.hasValidDiscount)
        assertNull(preview.expectedNetAmount)
        assertEquals(50.0, preview.grossProfit, 0.0)
    }

    @Test fun serviceStyleWithoutListPriceHasNoDiscountComparison() {
        val preview = ProductSalePricingCalculator.calculate(700.0, 200.0, 0.0, 0.0)
        assertNull(preview.expectedNetAmount)
        assertTrue(preview.amountMatchesDiscountBreakdown)
        assertEquals(500.0, preview.grossProfit, 0.0)
    }
}
