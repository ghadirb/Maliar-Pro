package com.maliar.pro.database

/**
 * Detects a large deviation in the newest quote against the median of earlier
 * quotes of the same type. This is informational only and never changes data.
 */
data class MarketPriceAnomaly(
    val currentPrice: Double,
    val baselineMedian: Double,
    val deviationPercent: Double,
    val direction: Direction,
    val baselineCount: Int
) {
    enum class Direction { ABOVE, BELOW }
}

object MarketPriceAnomalyDetector {
    const val MIN_BASELINE_QUOTES = 5
    const val DEFAULT_THRESHOLD_PERCENT = 20.0

    fun detect(
        quotes: List<MarketPriceQuote>,
        priceType: String,
        thresholdPercent: Double = DEFAULT_THRESHOLD_PERCENT
    ): MarketPriceAnomaly? {
        if (priceType !in setOf("RETAIL", "WHOLESALE")) return null
        if (!thresholdPercent.isFinite() || thresholdPercent <= 0.0) return null

        val valid = quotes.asSequence()
            .filter { it.priceType == priceType && it.price.isFinite() && it.price > 0.0 }
            .sortedWith(compareByDescending<MarketPriceQuote> { it.checkedAt }.thenByDescending { it.id })
            .toList()

        // Require five historical observations plus the newest quote. Sparse
        // histories must never be labelled anomalous.
        if (valid.size < MIN_BASELINE_QUOTES + 1) return null

        val current = valid.first().price
        val baselineValues = valid.drop(1).take(MIN_BASELINE_QUOTES).map { it.price }.sorted()
        val median = (baselineValues[2] + baselineValues[3]) / 2.0
        if (!median.isFinite() || median <= 0.0) return null

        val deviation = ((current - median) / median) * 100.0
        if (!deviation.isFinite() || kotlin.math.abs(deviation) < thresholdPercent) return null

        return MarketPriceAnomaly(
            currentPrice = current,
            baselineMedian = median,
            deviationPercent = deviation,
            direction = if (deviation > 0.0) MarketPriceAnomaly.Direction.ABOVE else MarketPriceAnomaly.Direction.BELOW,
            baselineCount = baselineValues.size
        )
    }
}
