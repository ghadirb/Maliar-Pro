package com.maliar.pro.database

/**
 * Computes the product/service split and known-cost profit for a report period.
 *
 * A return belongs to the period in which it was recorded, but its cost reversal may only
 * reduce known COGS when the original sale had a valid positive recorded cost. Unknown or
 * invalid costs must never leak into the displayed cost total or create artificial profit.
 */
internal object FinancialReportTotalsCalculator {
    data class Totals(
        val totalIncome: Double,
        val totalProductSales: Double,
        val totalCostOfGoods: Double,
        val totalServiceIncome: Double,
        val totalProfit: Double
    )

    fun calculate(
        periodIncomes: List<Income>,
        periodReturns: List<ProductReturn>,
        allIncomesById: Map<Long, Income>
    ): Totals {
        val productSales = periodIncomes.filter { it.isProductSale }
        val totalIncome = periodIncomes.sumOf { it.amount } -
            periodReturns.sumOf { it.revenueReversed }
        val totalProductSales = productSales.sumOf { it.amount } -
            periodReturns.sumOf { it.revenueReversed }

        val knownCostSales = productSales.filter { it.costOfGoods.isFinite() && it.costOfGoods > 0.0 }
        val returnedKnownCost = periodReturns.sumOf { returned ->
            val originalSale = allIncomesById[returned.saleIncomeId]
            if (originalSale != null && originalSale.isProductSale &&
                originalSale.costOfGoods.isFinite() && originalSale.costOfGoods > 0.0
            ) {
                returned.costOfGoodsReversed.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
            } else {
                0.0
            }
        }
        val totalCostOfGoods = knownCostSales.sumOf { it.costOfGoods } - returnedKnownCost
        val totalServiceIncome = totalIncome - totalProductSales

        val recordedProfit = periodIncomes.sumOf { income ->
            if (income.isProductSale &&
                (!income.costOfGoods.isFinite() || income.costOfGoods <= 0.0)
            ) 0.0 else income.profit
        }
        val returnedProfit = periodReturns.sumOf { returned ->
            val originalSale = allIncomesById[returned.saleIncomeId]
            if (originalSale != null && originalSale.isProductSale &&
                originalSale.costOfGoods.isFinite() && originalSale.costOfGoods > 0.0
            ) {
                returned.revenueReversed - (returned.costOfGoodsReversed.takeIf { it.isFinite() && it > 0.0 } ?: 0.0)
            } else {
                0.0
            }
        }

        return Totals(
            totalIncome = totalIncome,
            totalProductSales = totalProductSales,
            totalCostOfGoods = totalCostOfGoods,
            totalServiceIncome = totalServiceIncome,
            totalProfit = recordedProfit - returnedProfit
        )
    }
}
