package com.maliar.pro.utils

import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductReturn

/**
 * Pure accounting calculation for returning part or all of a recorded product sale.
 *
 * The outstanding receivable and paid amount are allocated to this sale using the
 * customer ledger's FIFO history. Only the outstanding part reduces receivable, only
 * money actually collected can be refunded as cash, and prior non-cash write-offs are
 * recorded separately rather than being mistaken for cash payments.
 */
object ProductReturnCalculator {
    /**
     * Recognized revenue in an event-time window. A return belongs to the date it was
     * processed, not the date of the original sale.
     */
    fun netRevenueBetween(
        incomes: List<Income>,
        returns: List<ProductReturn>,
        startInclusive: Long,
        endInclusive: Long
    ): Double {
        require(endInclusive >= startInclusive) { "End date must not precede start date" }
        val income = incomes.filter { it.date in startInclusive..endInclusive }.sumOf { it.amount }
        val reversed = returns.filter { it.date in startInclusive..endInclusive }.sumOf { it.revenueReversed }
        return income - reversed
    }

    data class Result(
        val returnedQuantity: Double,
        val revenueReversed: Double,
        val costOfGoodsReversed: Double,
        val receivableReduction: Double,
        val cashRefund: Double,
        val nonCashOffset: Double
    )

    fun calculate(
        saleAmount: Double,
        saleQuantity: Double,
        saleCostOfGoods: Double,
        previouslyReturnedQuantity: Double,
        returnedQuantity: Double,
        outstandingReceivable: Double,
        paidAmount: Double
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
        require(paidAmount.isFinite() && paidAmount >= 0.0) {
            "Paid amount must be finite and non-negative"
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
        // Only money actually collected can be refunded as cash. A prior write-off or
        // non-cash customer adjustment must never be mistaken for a cash receipt.
        val cashRefund = minOf(revenueReversed - receivableReduction, paidAmount)
        val nonCashOffset = (revenueReversed - receivableReduction - cashRefund).coerceAtLeast(0.0)
        return Result(
            returnedQuantity = returnedQuantity,
            revenueReversed = revenueReversed,
            costOfGoodsReversed = costReversed,
            receivableReduction = receivableReduction,
            cashRefund = cashRefund,
            nonCashOffset = nonCashOffset
        )
    }

    private const val QUANTITY_EPSILON = 1e-9
    private const val MONEY_EPSILON = 1e-6
}
