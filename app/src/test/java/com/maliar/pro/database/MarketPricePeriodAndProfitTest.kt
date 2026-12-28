package com.maliar.pro.database

import org.junit.Assert.*
import org.junit.Test

class MarketPricePeriodAndProfitTest {
    private fun quote(price: Double, type: String = "RETAIL", at: Long, id: Long = 0L) =
        MarketPriceQuote(id = id, productId = 1L, source = "test", priceType = type, price = price, checkedAt = at)
    private fun purchase(price: Double, quantity: Double) = ProductPurchase(productId = 1L, purchasePrice = price, quantity = quantity)

    @Test fun comparesLatestQuotesInAdjacentWeeklyWindows() {
        val now = 100L * MarketPricePeriodComparisonCalculator.WEEK_MS
        val values = listOf(quote(120.0, at = now - 2 * MarketPricePeriodComparisonCalculator.WEEK_MS), quote(150.0, at = now - MarketPricePeriodComparisonCalculator.WEEK_MS / 2))
        val result = MarketPricePeriodComparisonCalculator.compare(values, "RETAIL", MarketPricePeriodComparisonCalculator.WEEK_MS, now)!!
        assertEquals(120.0, result.previousQuote.price, 0.0)
        assertEquals(150.0, result.currentQuote.price, 0.0)
        assertEquals(25.0, result.changePercent, 0.0001)
    }

    @Test fun comparesMonthlyWindows() {
        val now = 100L * MarketPricePeriodComparisonCalculator.MONTH_MS
        val values = listOf(
            quote(500.0, at = now - 2 * MarketPricePeriodComparisonCalculator.MONTH_MS),
            quote(550.0, at = now - MarketPricePeriodComparisonCalculator.MONTH_MS / 3)
        )
        val result = MarketPricePeriodComparisonCalculator.compare(values, "RETAIL", MarketPricePeriodComparisonCalculator.MONTH_MS, now)!!
        assertEquals(10.0, result.changePercent, 0.0001)
    }

    @Test fun separatesRetailAndWholesaleAndRequiresBothWindows() {
        val now = 100L * MarketPricePeriodComparisonCalculator.WEEK_MS
        val values = listOf(quote(100.0, "WHOLESALE", now - 2 * MarketPricePeriodComparisonCalculator.WEEK_MS), quote(150.0, "RETAIL", now - MarketPricePeriodComparisonCalculator.WEEK_MS / 2))
        assertNull(MarketPricePeriodComparisonCalculator.compare(values, "RETAIL", MarketPricePeriodComparisonCalculator.WEEK_MS, now))
        assertNull(MarketPricePeriodComparisonCalculator.compare(values, "OTHER", MarketPricePeriodComparisonCalculator.WEEK_MS, now))
    }

    @Test fun rejectsInvalidPeriodAndIgnoresInvalidQuotes() {
        val now = 100L * MarketPricePeriodComparisonCalculator.WEEK_MS
        val values = listOf(quote(100.0, at = now - 2 * MarketPricePeriodComparisonCalculator.WEEK_MS), quote(Double.NaN, at = now - MarketPricePeriodComparisonCalculator.WEEK_MS / 2))
        assertNull(MarketPricePeriodComparisonCalculator.compare(values, "RETAIL", 0L, now))
        assertNull(MarketPricePeriodComparisonCalculator.compare(values, "RETAIL", MarketPricePeriodComparisonCalculator.WEEK_MS, now))
    }

    @Test fun computesQuantityWeightedPurchaseCostAndGrossMargin() {
        val result = MarketPriceProfitEstimator.estimate(listOf(purchase(100.0, 1.0), purchase(200.0, 3.0)), listOf(quote(250.0, at = 10)))!!
        assertEquals(175.0, result.weightedUnitCost, 0.0001)
        assertEquals(75.0, result.grossProfitPerUnit, 0.0001)
        assertEquals(30.0, result.grossMarginPercent, 0.0001)
    }

    @Test fun showsNegativeGrossMarginWhenRetailQuoteBelowCost() {
        val result = MarketPriceProfitEstimator.estimate(listOf(purchase(200.0, 2.0)), listOf(quote(150.0, at = 10)))!!
        assertEquals(-50.0, result.grossProfitPerUnit, 0.0001)
        assertTrue(result.grossMarginPercent < 0.0)
    }

    @Test fun requiresValidPurchasesAndRetailQuote() {
        assertNull(MarketPriceProfitEstimator.estimate(listOf(purchase(-1.0, 1.0)), listOf(quote(100.0, at = 1))))
        assertNull(MarketPriceProfitEstimator.estimate(listOf(purchase(100.0, 1.0)), listOf(quote(100.0, "WHOLESALE", 1))))
    }
}
