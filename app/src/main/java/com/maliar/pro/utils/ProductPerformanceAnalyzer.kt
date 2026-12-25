package com.maliar.pro.utils

import com.maliar.pro.database.Income
import java.util.Locale

/** Aggregates product sales without allocating general business expenses to individual products. */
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
        val salesWithoutRecordedCost: Int
    )

    fun analyze(incomes: List<Income>): Summary {
        // Use a locale-independent key so Widget/widget are one product on every device.
        // Keep the first non-blank spelling as the display name.
        val rows = incomes.filter { it.isProductSale && it.amount > 0.0 }
            .groupBy {
                it.productName.trim().ifBlank { "کالای بدون نام" }.lowercase(Locale.ROOT)
            }
        val products = rows.values.map { sales ->
            val name = sales.first().productName.trim().ifBlank { "کالای بدون نام" }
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
        return Summary(
            products = products,
            totalProductRevenue = products.sumOf { it.revenue },
            revenueWithKnownCost = knownRows.sumOf { it.revenue },
            knownCostOfGoods = knownRows.sumOf { it.costOfGoods ?: 0.0 },
            knownGrossProfit = knownRows.sumOf { it.grossProfit ?: 0.0 },
            salesWithoutRecordedCost = incomes.count { it.isProductSale && it.amount > 0.0 && it.costOfGoods <= 0.0 }
        )
    }
}
