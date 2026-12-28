package com.maliar.pro.database

import org.junit.Assert.*
import org.junit.Test

class MarketPriceTrendCalculatorTest {
    private fun quote(price: Double, type: String = "RETAIL", at: Long = 1L, id: Long = 0L) =
        MarketPriceQuote(id = id, productId = 1L, source = "test", priceType = type, price = price, checkedAt = at)

    @Test fun calculatesRetailIncreaseAndPercentage() {
        val r = MarketPriceTrendCalculator.calculate(listOf(quote(120.0, at = 2), quote(100.0, at = 1)), "RETAIL")!!
        assertEquals(20.0, r.change, 0.0001)
        assertEquals(20.0, r.changePercent, 0.0001)
        assertEquals(MarketPriceTrend.Direction.UP, r.direction)
    }

    @Test fun calculatesWholesaleDecrease() {
        val r = MarketPriceTrendCalculator.calculate(listOf(quote(75.0, "WHOLESALE", 2), quote(100.0, "WHOLESALE", 1)), "WHOLESALE")!!
        assertEquals(-25.0, r.change, 0.0001)
        assertEquals(-25.0, r.changePercent, 0.0001)
        assertEquals(MarketPriceTrend.Direction.DOWN, r.direction)
    }

    @Test fun reportsStableWhenPricesMatch() {
        val r = MarketPriceTrendCalculator.calculate(listOf(quote(100.0, at = 2), quote(100.0, at = 1)), "RETAIL")!!
        assertEquals(MarketPriceTrend.Direction.STABLE, r.direction)
        assertEquals(0.0, r.changePercent, 0.0)
    }

    @Test fun requiresTwoValidQuotesOfRequestedType() {
        assertNull(MarketPriceTrendCalculator.calculate(listOf(quote(100.0)), "RETAIL"))
        assertNull(MarketPriceTrendCalculator.calculate(listOf(quote(100.0, "WHOLESALE"), quote(90.0, "WHOLESALE", 0)), "RETAIL"))
    }

    @Test fun ignoresInvalidPricesAndUsesNewestTimestampThenId() {
        val values = listOf(quote(Double.NaN, at = 5), quote(Double.POSITIVE_INFINITY, at = 4), quote(-2.0, at = 3), quote(130.0, at = 2, id = 9), quote(120.0, at = 2, id = 8), quote(100.0, at = 1))
        val r = MarketPriceTrendCalculator.calculate(values, "RETAIL")!!
        assertEquals(130.0, r.currentPrice, 0.0)
        assertEquals(120.0, r.previousPrice, 0.0)
    }

    @Test fun rejectsUnknownPriceType() {
        assertNull(MarketPriceTrendCalculator.calculate(listOf(quote(100.0), quote(90.0, at = 0)), "AVERAGE"))
    }
}
