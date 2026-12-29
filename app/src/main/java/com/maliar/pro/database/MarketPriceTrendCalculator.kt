package com.maliar.pro.database

/** Read-only comparison of the two newest valid quotes for one price type. */
data class MarketPriceTrend(
    val currentPrice: Double,
    val previousPrice: Double,
    val change: Double,
    val changePercent: Double,
    val direction: Direction
) {
    enum class Direction { UP, DOWN, STABLE }
}

object MarketPriceTrendCalculator {
    fun calculate(quotes: List<MarketPriceQuote>, priceType: String): MarketPriceTrend? {
        if (priceType !in setOf("RETAIL", "WHOLESALE")) return null
        val valid = quotes.asSequence()
            .filter { it.priceType == priceType && it.price.isFinite() && it.price > 0.0 }
            .sortedWith(compareByDescending<MarketPriceQuote> { it.checkedAt }.thenByDescending { it.id })
            .take(2).toList()
        if (valid.size < 2) return null
        val current = valid[0].price
        val previous = valid[1].price
        val change = current - previous
        val percent = (change / previous) * 100.0
        if (!change.isFinite() || !percent.isFinite()) return null
        val direction = when {
            change > 0.0 -> MarketPriceTrend.Direction.UP
            change < 0.0 -> MarketPriceTrend.Direction.DOWN
            else -> MarketPriceTrend.Direction.STABLE
        }
        return MarketPriceTrend(current, previous, change, percent, direction)
    }
}
