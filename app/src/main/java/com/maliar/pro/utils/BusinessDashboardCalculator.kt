package com.maliar.pro.utils

import com.maliar.pro.database.BusinessTransaction
import com.maliar.pro.database.BusinessTransactionType
import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductInventory
import java.util.Locale

/** Read-only business figures derived from the existing sales, purchase and stock ledgers. */
data class BusinessDashboardSummary(
    val todayProductSales: Double,
    val periodProductSales: Double,
    val periodGrossProfit: Double,
    val serviceRevenue: Double,
    val operatingSurplusBeforeExpenses: Double,
    val uncostedProductSaleCount: Int,
    val periodSaleCount: Int,
    val inventoryCostValue: Double,
    val outOfStockCount: Int,
    val recentPurchases: List<BusinessTransaction>,
    val bestSellingProduct: ProductPerformance?,
    val lowestProfitProduct: ProductPerformance?,
    val lowStockProducts: List<ProductInventory>,
    val relatedPayments: Double,
    val productTurnover: List<ProductTurnoverInsight>,
    val reorderRecommendations: List<ProductTurnoverInsight>,
    val slowMovingProducts: List<SlowMovingProductInsight>
)

data class ProductPerformance(val name: String, val sales: Double, val count: Int, val profit: Double = 0.0)

/**
 * Sales velocity and stock cover are derived from recorded product-sale quantities.
 * This is not an accounting inventory-turnover ratio: historical average inventory is
 * unavailable in the current data model.
 */
data class SlowMovingProductInsight(
    val name: String,
    val currentQuantity: Double,
    val soldQuantityLast90Days: Double,
    val daysSinceLastSale: Long?,
    val status: String
)

data class ProductTurnoverInsight(
    val name: String,
    val soldQuantity: Double,
    val averageDailySales: Double,
    val currentQuantity: Double,
    val stockCoverDays: Double,
    val suggestedReorderQuantity: Double,
    val estimatedReorderCost: Double?,
    val saleCount: Int
)

object BusinessDashboardCalculator {
    const val DEFAULT_LOOKBACK_DAYS = 30
    const val DEFAULT_TARGET_COVER_DAYS = 14
    private const val MINIMUM_SALE_COUNT = 3
    private const val MINIMUM_SALES_SPAN_DAYS = 7L
    private const val DAY_MILLIS = 24L * 60L * 60L * 1000L

    fun calculate(
        incomes: List<Income>, inventory: List<ProductInventory>, transactions: List<BusinessTransaction>,
        periodStart: Long, todayStart: Long,
        asOfMillis: Long = System.currentTimeMillis(),
        lookbackDays: Int = DEFAULT_LOOKBACK_DAYS,
        targetCoverDays: Int = DEFAULT_TARGET_COVER_DAYS
    ): BusinessDashboardSummary {
        require(lookbackDays > 0) { "Lookback days must be positive" }
        require(targetCoverDays > 0) { "Target cover days must be positive" }
        val periodIncomes = incomes.filter { it.date >= periodStart && it.date <= asOfMillis }
        val periodSales = periodIncomes.filter { it.isProductSale }
        val periodServiceRevenue = periodIncomes.filter { !it.isProductSale }.sumOf { it.amount }
        val knownCostProductSales = periodSales.filter { it.costOfGoods.isFinite() && it.costOfGoods > 0.0 }
        val periodKnownGrossProfit = knownCostProductSales.sumOf { it.amount - it.costOfGoods }
        val uncostedSalesCount = periodSales.count { !it.costOfGoods.isFinite() || it.costOfGoods <= 0.0 }
        // Product names are user-entered; treat casing/outer whitespace as formatting,
        // not as separate products. Keep the first recorded spelling for display.
        val products = periodSales.filter { it.productName.isNotBlank() }
            .groupBy { it.productName.trim().lowercase(Locale.ROOT) }
            .map { (_, rows) ->
                ProductPerformance(rows.first().productName.trim(), rows.sumOf { it.amount }, rows.size)
            }
        val productsWithKnownCost = periodSales.filter {
            it.productName.isNotBlank() && it.costOfGoods.isFinite() && it.costOfGoods > 0.0
        }.groupBy { it.productName.trim().lowercase(Locale.ROOT) }
            .map { (_, rows) ->
                ProductPerformance(rows.first().productName.trim(), rows.sumOf { it.amount }, rows.size,
                    rows.sumOf { it.amount - it.costOfGoods })
            }
        val turnover = calculateProductTurnover(
            incomes = incomes,
            inventory = inventory,
            asOfMillis = asOfMillis,
            lookbackDays = lookbackDays,
            targetCoverDays = targetCoverDays
        )
        return BusinessDashboardSummary(
            todayProductSales = periodSales.filter { it.date >= todayStart }.sumOf { it.amount },
            periodProductSales = periodSales.sumOf { it.amount },
            periodGrossProfit = periodKnownGrossProfit,
            serviceRevenue = periodServiceRevenue,
            operatingSurplusBeforeExpenses = periodServiceRevenue + periodKnownGrossProfit,
            uncostedProductSaleCount = uncostedSalesCount,
            periodSaleCount = periodSales.size,
            inventoryCostValue = inventory.filter {
                it.quantity > 0.0 && it.quantity.isFinite() &&
                    it.averageUnitCost > 0.0 && it.averageUnitCost.isFinite()
            }.sumOf { it.quantity * it.averageUnitCost },
            outOfStockCount = inventory.count { it.quantity <= 0.0 },
            recentPurchases = transactions.filter {
                it.type == BusinessTransactionType.PRODUCT_PURCHASE && it.date <= asOfMillis
            }.sortedByDescending { it.date }.take(3),
            bestSellingProduct = products.maxByOrNull { it.sales },
            lowestProfitProduct = productsWithKnownCost.minByOrNull { it.profit },
            lowStockProducts = inventory.filter { it.minimumStock > 0.0 && it.quantity <= it.minimumStock }
                .sortedBy { it.quantity }.take(3),
            relatedPayments = transactions.filter {
                it.type == BusinessTransactionType.BANK_FEE || it.type == BusinessTransactionType.OWNER_DRAW
            }.filter { it.date in periodStart..asOfMillis }.sumOf { it.amount },
            productTurnover = turnover,
            reorderRecommendations = turnover.filter { it.suggestedReorderQuantity > 0.0 },
            slowMovingProducts = calculateSlowMovingProducts(incomes, inventory, asOfMillis)
        )
    }

    /**
     * Flags only stocked products with evidence in the 90-day sales window.
     * No sale in the window is called dormant only when an older recorded sale exists;
     * products with no sales history are labelled as unverified instead.
     * Low movement is a transparent heuristic: 90-day sold quantity is below 25% of
     * current stock. It is an alert for review, not an accounting turnover ratio.
     */
    private fun calculateSlowMovingProducts(
        incomes: List<Income>, inventory: List<ProductInventory>, asOfMillis: Long
    ): List<SlowMovingProductInsight> {
        val windowStart = asOfMillis - 90L * DAY_MILLIS
        val salesByName = incomes.filter {
            it.isProductSale && it.date <= asOfMillis && it.productName.isNotBlank() &&
                it.productQuantity.isFinite() && it.productQuantity > 0.0
        }.groupBy { it.productName.trim().lowercase(Locale.ROOT) }
        val stockByName = inventory
            .filter { it.name.isNotBlank() && it.quantity.isFinite() && it.quantity > 0.0 }
            .groupBy { it.name.trim().lowercase(Locale.ROOT) }
        return stockByName.mapNotNull { (key, stockRows) ->
            val stockName = stockRows.first().name.trim()
            val stockQuantity = stockRows.sumOf { it.quantity }
            val sales = salesByName[key].orEmpty()
            val recentSales = sales.filter { it.date in windowStart..asOfMillis }
            val sold90 = recentSales.sumOf { it.productQuantity }
            val lastSale = sales.maxOfOrNull { it.date }
            val daysSince = lastSale?.let { ((asOfMillis - it).coerceAtLeast(0L) / DAY_MILLIS) }
            val status = when {
                lastSale == null -> "فروش ثبت‌شده‌ای برای این کالا وجود ندارد؛ وضعیت گردش نامشخص است"
                lastSale < windowStart -> "بدون فروش ثبت‌شده در ۹۰ روز اخیر؛ نیازمند بررسی"
                sold90 < stockQuantity * 0.25 -> "گردش پایین؛ فروش ۹۰روزه کمتر از ۲۵٪ موجودی فعلی است"
                else -> return@mapNotNull null
            }
            SlowMovingProductInsight(stockName, stockQuantity, sold90, daysSince, status)
        }
            .sortedWith(compareByDescending<SlowMovingProductInsight> { it.daysSinceLastSale ?: Long.MAX_VALUE }
                .thenByDescending { it.currentQuantity })
    }

    private fun calculateProductTurnover(
        incomes: List<Income>,
        inventory: List<ProductInventory>,
        asOfMillis: Long,
        lookbackDays: Int,
        targetCoverDays: Int
    ): List<ProductTurnoverInsight> {
        val windowStart = asOfMillis - lookbackDays.toLong() * DAY_MILLIS
        data class StockSnapshot(val quantity: Double, val averageUnitCost: Double?)
        val stockByName = inventory
            .filter { it.name.isNotBlank() }
            .groupBy { it.name.trim().lowercase(Locale.ROOT) }
            .mapValues { (_, rows) ->
                val validQuantity = rows.mapNotNull { row ->
                    row.quantity.takeIf { it.isFinite() && it > 0.0 }
                }
                val quantity = validQuantity.sum()
                val positiveStockRows = rows.filter {
                    it.quantity.isFinite() && it.quantity > 0.0
                }
                val allPositiveStockRowsArePriced = positiveStockRows.isNotEmpty() &&
                    positiveStockRows.all {
                        it.averageUnitCost.isFinite() && it.averageUnitCost > 0.0
                    }
                val pricedQuantity = positiveStockRows.sumOf { it.quantity }
                val weightedCost = if (allPositiveStockRowsArePriced && pricedQuantity > 0.0) {
                    positiveStockRows.sumOf { it.quantity * it.averageUnitCost } / pricedQuantity
                } else {
                    null
                }
                StockSnapshot(quantity = quantity, averageUnitCost = weightedCost)
            }
        return incomes.asSequence()
            .filter {
                it.isProductSale && it.date in windowStart..asOfMillis &&
                    it.productName.isNotBlank() && it.productQuantity > 0.0 &&
                    it.productQuantity.isFinite()
            }
            .groupBy { it.productName.trim().lowercase(Locale.ROOT) }
            .mapNotNull { (key, sales) ->
                val distinctSales = sales.sortedBy { it.date }
                val firstSale = distinctSales.firstOrNull() ?: return@mapNotNull null
                val lastSale = distinctSales.last()
                val spanDays = (lastSale.date - firstSale.date) / DAY_MILLIS
                // Avoid misleading reorder advice from one-off or very sparse records.
                if (sales.size < MINIMUM_SALE_COUNT || spanDays < MINIMUM_SALES_SPAN_DAYS) {
                    return@mapNotNull null
                }
                val soldQuantity = sales.sumOf { it.productQuantity }
                if (!soldQuantity.isFinite() || soldQuantity <= 0.0) return@mapNotNull null
                val dailyRate = soldQuantity / lookbackDays.toDouble()
                if (!dailyRate.isFinite() || dailyRate <= 0.0) return@mapNotNull null
                val stock = stockByName[key]
                val currentQuantity = stock?.quantity ?: 0.0
                val targetQuantity = dailyRate * targetCoverDays
                val reorderQuantity = (targetQuantity - currentQuantity).coerceAtLeast(0.0)
                val averageCost = stock?.averageUnitCost
                val estimatedCost = if (reorderQuantity > 0.0 && averageCost != null &&
                    averageCost.isFinite() && averageCost > 0.0
                ) reorderQuantity * averageCost else null
                ProductTurnoverInsight(
                    name = firstSale.productName.trim(),
                    soldQuantity = soldQuantity,
                    averageDailySales = dailyRate,
                    currentQuantity = currentQuantity,
                    stockCoverDays = currentQuantity / dailyRate,
                    suggestedReorderQuantity = reorderQuantity,
                    estimatedReorderCost = estimatedCost,
                    saleCount = sales.size
                )
            }
            .sortedWith(compareBy<ProductTurnoverInsight> { it.stockCoverDays }.thenByDescending { it.soldQuantity })
    }
}
