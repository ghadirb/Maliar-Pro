package com.maliar.pro.utils

/** Deterministic, local loyalty math. One point per 100,000 toman of net product revenue. */
object CustomerLoyaltyCalculator {
    const val TOMAN_PER_POINT = 100_000.0

    fun pointsForSale(netAmount: Double): Int {
        require(netAmount.isFinite() && netAmount >= 0.0)
        return kotlin.math.floor(netAmount / TOMAN_PER_POINT).toInt()
    }

    /** Returns only the additional points to reverse after this return; never reverses more than earned. */
    fun pointsToReverse(
        saleAmount: Double,
        previouslyReturnedRevenue: Double,
        currentReturnedRevenue: Double,
        originallyEarnedPoints: Int,
        alreadyReversedPoints: Int
    ): Int {
        require(listOf(saleAmount, previouslyReturnedRevenue, currentReturnedRevenue).all { it.isFinite() && it >= 0.0 })
        require(originallyEarnedPoints >= 0 && alreadyReversedPoints >= 0)
        val netRevenue = (saleAmount - previouslyReturnedRevenue - currentReturnedRevenue).coerceAtLeast(0.0)
        val remaining = pointsForSale(netRevenue).coerceIn(0, originallyEarnedPoints)
        return (originallyEarnedPoints - remaining - alreadyReversedPoints).coerceAtLeast(0)
    }
}
