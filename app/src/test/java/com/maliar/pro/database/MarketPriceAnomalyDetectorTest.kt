package com.maliar.pro.database

import org.junit.Assert.*
import org.junit.Test

class MarketPriceAnomalyDetectorTest {
    private fun quote(price: Double, type: String = "RETAIL", at: Long, id: Long = 0L) =
        MarketPriceQuote(id = id, productId = 1L, source = "test", priceType = type, price = price, checkedAt = at)

    @Test fun flagsLargeIncreaseAgainstHistoricalMedian() {
        val history = (1L..5L).map { quote(100.0, at = it) } + quote(130.0, at = 6)
        val result = MarketPriceAnomalyDetector.detect(history, "RETAIL")!!
        assertEquals(100.0, result.baselineMedian, 0.0)
        assertEquals(30.0, result.deviationPercent, 0.0001)
        assertEquals(MarketPriceAnomaly.Direction.ABOVE, result.direction)
        assertEquals(5, result.baselineCount)
    }

    @Test fun flagsLargeDecrease() {
        val history = (1L..5L).map { quote(200.0, "WHOLESALE", it) } + quote(150.0, "WHOLESALE", 6)
        val result = MarketPriceAnomalyDetector.detect(history, "WHOLESALE")!!
        assertEquals(-25.0, result.deviationPercent, 0.0001)
        assertEquals(MarketPriceAnomaly.Direction.BELOW, result.direction)
    }

    @Test fun doesNotFlagSmallChanges() {
        val history = (1L..5L).map { quote(100.0, at = it) } + quote(119.99, at = 6)
        assertNull(MarketPriceAnomalyDetector.detect(history, "RETAIL"))
    }

    @Test fun requiresFiveHistoricalQuotesAndNewestQuote() {
        val history = (1L..5L).map { quote(100.0, at = it) }
        assertNull(MarketPriceAnomalyDetector.detect(history, "RETAIL"))
        assertNull(MarketPriceAnomalyDetector.detect(history.take(5), "RETAIL"))
    }

    @Test fun keepsRetailAndWholesaleHistoriesSeparate() {
        val history = (1L..5L).map { quote(100.0, "WHOLESALE", it) } + quote(150.0, "RETAIL", 6)
        assertNull(MarketPriceAnomalyDetector.detect(history, "WHOLESALE"))
        assertNull(MarketPriceAnomalyDetector.detect(history, "RETAIL"))
    }

    @Test fun ignoresInvalidQuotes() {
        val history = (1L..5L).map { quote(100.0, at = it) } +
            listOf(quote(Double.NaN, at = 7), quote(Double.POSITIVE_INFINITY, at = 8), quote(-1.0, at = 9))
        assertNull(MarketPriceAnomalyDetector.detect(history, "RETAIL"))
    }

    @Test fun rejectsInvalidThresholdAndPriceType() {
        val history = (1L..5L).map { quote(100.0, at = it) } + quote(150.0, at = 6)
        assertNull(MarketPriceAnomalyDetector.detect(history, "RETAIL", 0.0))
        assertNull(MarketPriceAnomalyDetector.detect(history, "OTHER"))
    }
}
