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
        // Blank product names cannot safely identify a product; keep them in an
        // unclassified bucket rather than merging unrelated goods into one item.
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

        val knownRows = products.filter { it.grossProfit != null }
        val unnamedSales = productSales.filter { it.productName.isBlank() }
        return Summary(
            products = products,
            totalProductRevenue = productSales.sumOf { it.amount },
            revenueWithKnownCost = knownRows.sumOf { it.revenue },
            knownCostOfGoods = knownRows.sumOf { it.costOfGoods ?: 0.0 },
            knownGrossProfit = knownRows.sumOf { it.grossProfit ?: 0.0 },
            salesWithoutRecordedCost = productSales.count { it.costOfGoods <= 0.0 },
            unclassifiedSalesCount = unnamedSales.size,
            unclassifiedRevenue = unnamedSales.sumOf { it.amount }
        )
    }
}
