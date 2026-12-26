package com.maliar.pro.utils

import com.maliar.pro.database.Income
import java.util.Locale

/** Aggregates named product sales without allocating general business expenses to products. */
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

    fun analyze(incomes: List<Income>): Summary {
        val productSales = incomes.filter { it.isProductSale && it.amount > 0.0 }
        // Blank product names cannot safely identify a product; keep them out of
        // product rankings while still including individually costed sales in totals.
        val namedSales = productSales.filter { it.productName.isNotBlank() }
        val rows = namedSales.groupBy { it.productName.trim().lowercase(Locale.ROOT) }
        val products = rows.values.map { sales ->
            val name = sales.first().productName.trim()
            val knownCostSales = sales.filter { it.costOfGoods > 0.0 }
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
                quantity = sales.sumOf { it.productQuantity.coerceAtLeast(0.0) },
                salesCount = sales.size
            )
        }.sortedWith(compareByDescending<ProductSummary> { it.revenue }.thenBy { it.name })

        // Aggregate profit is calculated per sale with a recorded positive cost.
        // This includes unnamed sales and known-cost rows from partially costed
        // products, without pretending that missing-cost rows have a known margin.
        val knownCostSales = productSales.filter { it.costOfGoods > 0.0 }
        val unnamedSales = productSales.filter { it.productName.isBlank() }
        val revenueWithKnownCost = knownCostSales.sumOf { it.amount }
        val knownCostOfGoods = knownCostSales.sumOf { it.costOfGoods }
        return Summary(
            products = products,
            totalProductRevenue = productSales.sumOf { it.amount },
            revenueWithKnownCost = revenueWithKnownCost,
            knownCostOfGoods = knownCostOfGoods,
            knownGrossProfit = revenueWithKnownCost - knownCostOfGoods,
            salesWithoutRecordedCost = productSales.count { it.costOfGoods <= 0.0 },
            unclassifiedSalesCount = unnamedSales.size,
            unclassifiedRevenue = unnamedSales.sumOf { it.amount }
        )
    }
}
