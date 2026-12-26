package com.maliar.pro.utils

/**
 * Pure accounting calculation for returning part or all of a recorded product sale.
 *
 * The outstanding receivable is the amount still owed on this particular sale after
 * FIFO allocation of customer payments and earlier returns. Only that part of a return
 * cancels receivable; the remainder is an actual cash refund.
 */
object ProductReturnCalculator {
    data class Result(
        val returnedQuantity: Double,
        val revenueReversed: Double,
        val costOfGoodsReversed: Double,
        val receivableReduction: Double,
        val cashRefund: Double
    )

    fun calculate(
        saleAmount: Double,
        saleQuantity: Double,
        saleCostOfGoods: Double,
        previouslyReturnedQuantity: Double,
        returnedQuantity: Double,
        outstandingReceivable: Double
    ): Result {
        require(saleAmount.isFinite() && saleAmount > 0.0) { "Sale amount must be finite and positive" }
        require(saleQuantity.isFinite() && saleQuantity > 0.0) { "Sale quantity must be finite and positive" }
        require(saleCostOfGoods.isFinite() && saleCostOfGoods >= 0.0) { "Sale cost must be finite and non-negative" }
        require(previouslyReturnedQuantity.isFinite() && previouslyReturnedQuantity >= 0.0) {
            "Previously returned quantity must be finite and non-negative"
        }
        require(returnedQuantity.isFinite() && returnedQuantity > 0.0) {
            "Returned quantity must be finite and positive"
        }
        require(outstandingReceivable.isFinite() && outstandingReceivable >= 0.0) {
            "Outstanding receivable must be finite and non-negative"
        }
        require(previouslyReturnedQuantity + returnedQuantity <= saleQuantity + QUANTITY_EPSILON) {
            "Returned quantity cannot exceed the remaining sold quantity"
        }

        val revenuePerUnit = saleAmount / saleQuantity
        val costPerUnit = saleCostOfGoods / saleQuantity
        val revenueReversed = (revenuePerUnit * returnedQuantity).coerceAtMost(
            saleAmount * ((saleQuantity - previouslyReturnedQuantity) / saleQuantity)
        )
        val costReversed = (costPerUnit * returnedQuantity).coerceAtMost(
            saleCostOfGoods * ((saleQuantity - previouslyReturnedQuantity) / saleQuantity)
        )
        val remainingSaleRevenue = saleAmount *
            ((saleQuantity - previouslyReturnedQuantity) / saleQuantity)
        require(outstandingReceivable <= remainingSaleRevenue + MONEY_EPSILON) {
            "Outstanding receivable cannot exceed the unreturned sale amount"
        }

        val receivableReduction = minOf(revenueReversed, outstandingReceivable)
        val cashRefund = revenueReversed - receivableReduction
        return Result(
            returnedQuantity = returnedQuantity,
            revenueReversed = revenueReversed,
            costOfGoodsReversed = costReversed,
            receivableReduction = receivableReduction,
            cashRefund = cashRefund
        )
    }

    private const val QUANTITY_EPSILON = 1e-9
    private const val MONEY_EPSILON = 1e-6
}
