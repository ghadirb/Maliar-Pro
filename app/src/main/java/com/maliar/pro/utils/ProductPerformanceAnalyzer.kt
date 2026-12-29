package com.maliar.pro.utils

import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductReturn
import java.util.Locale

/** Aggregates net product sales after linked returns, without allocating general expenses. */
object ProductPerformanceAnalyzer {
    data class ProductSummary(
        val name: String,
        val revenue: Double,
        val costOfGoods: Double?,
        val grossProfit: Double?,
        val marginPercent: Double?,
        val quantity: Double,
        val salesCount: Int
    )

    data class Summary(
        val products: List<ProductSummary>,
        val totalProductRevenue: Double,
        val revenueWithKnownCost: Double,
        val knownCostOfGoods: Double,
        val knownGrossProfit: Double,
        val salesWithoutRecordedCost: Int,
        val unclassifiedSalesCount: Int,
        val unclassifiedRevenue: Double
    )

    private data class NetSale(
        val name: String,
        val amount: Double,
        val costOfGoods: Double,
        val quantity: Double,
        val salesCount: Int = 1
    )

    fun analyze(
        incomes: List<Income>,
        returns: List<ProductReturn> = emptyList(),
        allIncomes: List<Income> = incomes
    ): Summary {
        val returnsBySale = returns.groupBy { it.saleIncomeId }
        val productSales = incomes.asSequence()
            .filter { it.isProductSale && it.amount > 0.0 && it.productQuantity > 0.0 }
            .mapNotNull { sale ->
                val saleReturns = returnsBySale[sale.id].orEmpty()
                val returnedAmount = saleReturns.sumOf { it.revenueReversed }
                val returnedCost = saleReturns.sumOf { it.costOfGoodsReversed }
                val returnedQuantity = saleReturns.sumOf { it.quantity }
                val netAmount = (sale.amount - returnedAmount).coerceAtLeast(0.0)
                val netQuantity = (sale.productQuantity - returnedQuantity).coerceAtLeast(0.0)
                if (netAmount <= 0.0 || netQuantity <= 0.0) return@mapNotNull null
                NetSale(
                    name = sale.productName,
                    amount = netAmount,
                    costOfGoods = if (sale.costOfGoods > 0.0) {
                        (sale.costOfGoods - returnedCost).coerceAtLeast(0.0)
                    } else 0.0,
                    quantity = netQuantity
                )
            }
            .toMutableList()

        // A return recorded this period may reference a sale from an earlier period.
        // Represent it as a negative product event; do not re-add the original sale revenue.
        val periodSaleIds = incomes.map { it.id }.toSet()
        val salesById = allIncomes.associateBy { it.id }
        returns.asSequence()
            .filter { it.saleIncomeId !in periodSaleIds }
            .groupBy { it.saleIncomeId }
            .forEach { (saleId, saleReturns) ->
                val originalSale = salesById[saleId]
                    ?.takeIf { it.isProductSale && it.productName.isNotBlank() }
                    ?: return@forEach
                val reversedRevenue = saleReturns.sumOf { it.revenueReversed }
                val reversedQuantity = saleReturns.sumOf { it.quantity }
                if (reversedRevenue <= 0.0 && reversedQuantity <= 0.0) return@forEach
                productSales += NetSale(
                    name = originalSale.productName,
                    amount = -reversedRevenue,
                    costOfGoods = if (originalSale.costOfGoods.isFinite() && originalSale.costOfGoods > 0.0) {
                        -saleReturns.sumOf { it.costOfGoodsReversed }
                    } else 0.0,
                    quantity = -reversedQuantity,
                    salesCount = 0
                )
            }

        val namedSales = productSales.filter { it.name.isNotBlank() }
        val rows = namedSales.groupBy { it.name.trim().lowercase(Locale.ROOT) }
        val products = rows.values.map { sales ->
            val name = sales.first().name.trim()
            val knownCostSales = sales.filter { it.costOfGoods != 0.0 }
            val hasCompleteCost = knownCostSales.size == sales.size
            val revenue = sales.sumOf { it.amount }
            val cost = if (hasCompleteCost) sales.sumOf { it.costOfGoods } else null
            val profit = cost?.let { revenue - it }
            ProductSummary(
                name = name,
                revenue = revenue,
                costOfGoods = cost,
                grossProfit = profit,
                marginPercent = profit?.takeIf { revenue > 0.0 }?.let { it / revenue * 100.0 },
                quantity = sales.sumOf { it.quantity },
                salesCount = sales.sumOf { it.salesCount }
            )
        }.sortedWith(compareByDescending<ProductSummary> { it.revenue }.thenBy { it.name })

        val knownCostSales = productSales.filter { it.costOfGoods != 0.0 }
        val unnamedSales = productSales.filter { it.name.isBlank() }
        val revenueWithKnownCost = knownCostSales.sumOf { it.amount }
        val knownCostOfGoods = knownCostSales.sumOf { it.costOfGoods }
        return Summary(
            products = products,
            totalProductRevenue = productSales.sumOf { it.amount },
            revenueWithKnownCost = revenueWithKnownCost,
            knownCostOfGoods = knownCostOfGoods,
            knownGrossProfit = revenueWithKnownCost - knownCostOfGoods,
            salesWithoutRecordedCost = productSales.count { it.costOfGoods == 0.0 },
            unclassifiedSalesCount = unnamedSales.size,
            unclassifiedRevenue = unnamedSales.sumOf { it.amount }
        )
    }
}
