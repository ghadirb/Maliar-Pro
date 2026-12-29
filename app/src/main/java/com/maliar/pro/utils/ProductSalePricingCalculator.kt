package com.maliar.pro.utils

import kotlin.math.abs

/** Keeps the real recorded receipt authoritative while checking the optional list-price/discount breakdown. */
object ProductSalePricingCalculator {
    data class Preview(
        val recordedAmount: Double,
        val expectedNetAmount: Double?,
        val grossProfit: Double,
        val amountMatchesDiscountBreakdown: Boolean,
        val hasValidDiscount: Boolean
    )

    fun calculate(
        recordedAmount: Double,
        costOfGoods: Double,
        listPrice: Double,
        discountAmount: Double
    ): Preview {
        val hasPriceBreakdown = listPrice > 0.0 && listPrice.isFinite()
        val validDiscount = discountAmount.isFinite() && discountAmount >= 0.0 &&
            (!hasPriceBreakdown || discountAmount <= listPrice)
        val expectedNet = if (hasPriceBreakdown && validDiscount) listPrice - discountAmount else null
        return Preview(
            recordedAmount = recordedAmount,
            expectedNetAmount = expectedNet,
            grossProfit = recordedAmount - costOfGoods,
            amountMatchesDiscountBreakdown = expectedNet == null ||
                abs(recordedAmount - expectedNet) < 0.005,
            hasValidDiscount = validDiscount
        )
    }
}
