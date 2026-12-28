package com.maliar.pro.database

data class MarketPricePeriodComparison(val currentQuote: MarketPriceQuote, val previousQuote: MarketPriceQuote, val change: Double, val changePercent: Double)

object MarketPricePeriodComparisonCalculator {
    const val WEEK_MS = 7L * 24L * 60L * 60L * 1000L
    const val MONTH_MS = 30L * 24L * 60L * 60L * 1000L
    fun compare(quotes: List<MarketPriceQuote>, priceType: String, periodMs: Long, nowMillis: Long = System.currentTimeMillis()): MarketPricePeriodComparison? {
        if (priceType !in setOf("RETAIL", "WHOLESALE") || periodMs <= 0L) return null
        val start = nowMillis - periodMs
        val previousStart = start - periodMs
        val valid = quotes.asSequence().filter { it.priceType == priceType && it.price.isFinite() && it.price > 0.0 }
            .sortedWith(compareByDescending<MarketPriceQuote> { it.checkedAt }.thenByDescending { it.id }).toList()
        val current = valid.firstOrNull { it.checkedAt in start..nowMillis } ?: return null
        val previous = valid.firstOrNull { it.checkedAt in previousStart until start } ?: return null
        val change = current.price - previous.price
        val percent = (change / previous.price) * 100.0
        if (!change.isFinite() || !percent.isFinite()) return null
        return MarketPricePeriodComparison(current, previous, change, percent)
    }
}

data class MarketPriceProfitEstimate(val weightedUnitCost: Double, val retailMarketPrice: Double, val grossProfitPerUnit: Double, val grossMarginPercent: Double)

object MarketPriceProfitEstimator {
    fun estimate(purchases: List<ProductPurchase>, quotes: List<MarketPriceQuote>): MarketPriceProfitEstimate? {
        val valid = purchases.filter { it.purchasePrice.isFinite() && it.purchasePrice > 0.0 && it.quantity.isFinite() && it.quantity > 0.0 }
        if (valid.isEmpty()) return null
        val quantity = valid.sumOf { it.quantity }
        val cost = valid.sumOf { it.purchasePrice * it.quantity }
        if (!quantity.isFinite() || quantity <= 0.0 || !cost.isFinite()) return null
        val unitCost = cost / quantity
        val retail = quotes.asSequence().filter { it.priceType == "RETAIL" && it.price.isFinite() && it.price > 0.0 }
            .sortedWith(compareByDescending<MarketPriceQuote> { it.checkedAt }.thenByDescending { it.id }).firstOrNull()?.price ?: return null
        val profit = retail - unitCost
        val margin = (profit / retail) * 100.0
        if (!unitCost.isFinite() || unitCost <= 0.0 || !profit.isFinite() || !margin.isFinite()) return null
        return MarketPriceProfitEstimate(unitCost, retail, profit, margin)
    }
}
