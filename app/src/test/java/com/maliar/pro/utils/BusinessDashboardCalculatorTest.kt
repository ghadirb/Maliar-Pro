package com.maliar.pro.utils

import com.maliar.pro.database.BusinessTransaction
import com.maliar.pro.database.BusinessTransactionType
import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductInventory
import org.junit.Assert.assertEquals
import org.junit.Test

class BusinessDashboardCalculatorTest {
    @Test fun lowStockUsesEachProductsConfiguredThresholdAndZeroDisablesAlert() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = emptyList(),
            inventory = listOf(
                ProductInventory("below", quantity = 2.0, minimumStock = 3.0),
                ProductInventory("at", quantity = 4.0, minimumStock = 4.0),
                ProductInventory("above", quantity = 5.0, minimumStock = 4.0),
                ProductInventory("disabled", quantity = 0.0, minimumStock = 0.0)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0
        )
        assertEquals(listOf("below", "at"), result.lowStockProducts.map { it.name })
    }

    @Test fun usesOnlyRecordedProductSalesAndCurrentInventory() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 150.0, description = "sale", date = 200, isProductSale = true, costOfGoods = 80.0),
                Income(amount = 90.0, description = "service", date = 200),
                Income(amount = 120.0, description = "old sale", date = 50, isProductSale = true, costOfGoods = 50.0)
            ),
            inventory = listOf(ProductInventory("A", 2.0, 40.0), ProductInventory("B", -1.0, 70.0)),
            transactions = listOf(
                BusinessTransaction(id = 1, type = BusinessTransactionType.PRODUCT_PURCHASE, amount = 80.0, date = 190),
                BusinessTransaction(id = 2, type = BusinessTransactionType.TRANSFER, amount = 10.0, date = 210)
            ), periodStart = 100, todayStart = 180
        )
        assertEquals(150.0, result.todayProductSales, 0.0)
        assertEquals(150.0, result.periodProductSales, 0.0)
        assertEquals(70.0, result.periodGrossProfit, 0.0)
        assertEquals(1, result.periodSaleCount)
        assertEquals(80.0, result.inventoryCostValue, 0.0)
        assertEquals(1, result.outOfStockCount)
        assertEquals(listOf(1L), result.recentPurchases.map { it.id })
    }
    @Test fun reorderAdviceUsesThirtyDaySalesVelocityAndCurrentStock() {
        val day = 24L * 60L * 60L * 1000L
        val now = 30L * day
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 100.0, description = "A1", date = 0, isProductSale = true,
                    productName = "کالای الف", productQuantity = 10.0),
                Income(amount = 100.0, description = "A2", date = 7 * day, isProductSale = true,
                    productName = "کالای الف", productQuantity = 10.0),
                Income(amount = 100.0, description = "A3", date = 14 * day, isProductSale = true,
                    productName = "کالای الف", productQuantity = 10.0),
                Income(amount = 100.0, description = "B1", date = 0, isProductSale = true,
                    productName = "کالای ب", productQuantity = 5.0),
                Income(amount = 100.0, description = "B2", date = 14 * day, isProductSale = true,
                    productName = "کالای ب", productQuantity = 5.0)
            ),
            inventory = listOf(
                ProductInventory("کالای الف", quantity = 5.0, averageUnitCost = 10.0),
                ProductInventory("کالای ب", quantity = 30.0, averageUnitCost = 20.0)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )
        val insight = result.productTurnover.single { it.name == "کالای الف" }
        assertEquals(30.0, insight.soldQuantity, 0.0)
        assertEquals(1.0, insight.averageDailySales, 0.0)
        assertEquals(5.0, insight.currentQuantity, 0.0)
        assertEquals(5.0, insight.stockCoverDays, 0.0)
        assertEquals(9.0, insight.suggestedReorderQuantity, 0.0)
        assertEquals(90.0, insight.estimatedReorderCost!!, 0.0)
        assertEquals(listOf("کالای الف"), result.reorderRecommendations.map { it.name })
    }

    @Test fun reorderAdviceRequiresEnoughSalesHistoryAndOmitsUnpricedCostEstimate() {
        val day = 24L * 60L * 60L * 1000L
        val now = 30L * day
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 10.0, description = "s1", date = 0, isProductSale = true,
                    productName = "کم‌داده", productQuantity = 2.0),
                Income(amount = 10.0, description = "s2", date = 14 * day, isProductSale = true,
                    productName = "کم‌داده", productQuantity = 2.0),
                Income(amount = 10.0, description = "t1", date = 0, isProductSale = true,
                    productName = "بدون‌بها", productQuantity = 10.0),
                Income(amount = 10.0, description = "t2", date = 7 * day, isProductSale = true,
                    productName = "بدون‌بها", productQuantity = 10.0),
                Income(amount = 10.0, description = "t3", date = 14 * day, isProductSale = true,
                    productName = "بدون‌بها", productQuantity = 10.0)
            ),
            inventory = listOf(ProductInventory("بدون‌بها", quantity = 0.0, averageUnitCost = 0.0)),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )
        assertEquals(listOf("بدون‌بها"), result.productTurnover.map { it.name })
        assertEquals(1, result.reorderRecommendations.size)
        assertEquals(null, result.reorderRecommendations.single().estimatedReorderCost)
    }

    @Test fun inventoryValueIgnoresMissingOrInvalidUnitCosts() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = emptyList(),
            inventory = listOf(
                ProductInventory("valid", quantity = 2.0, averageUnitCost = 5.0),
                ProductInventory("unknown", quantity = 10.0, averageUnitCost = 0.0),
                ProductInventory("invalid", quantity = 4.0, averageUnitCost = Double.NaN)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = 0
        )
        assertEquals(10.0, result.inventoryCostValue, 0.0)
    }


    @Test fun reorderAdviceAggregatesStockRowsWithCaseInsensitiveProductNames() {
        val day = 24L * 60L * 60L * 1000L
        val now = 30L * day
        val sales = listOf(
            Income(amount = 10.0, description = "s1", date = 0, isProductSale = true,
                productName = "Widget", productQuantity = 10.0),
            Income(amount = 10.0, description = "s2", date = 7 * day, isProductSale = true,
                productName = "widget", productQuantity = 10.0),
            Income(amount = 10.0, description = "s3", date = 14 * day, isProductSale = true,
                productName = "WIDGET", productQuantity = 10.0)
        )
        val result = BusinessDashboardCalculator.calculate(
            incomes = sales,
            inventory = listOf(
                ProductInventory("Widget", quantity = 2.0, averageUnitCost = 10.0),
                ProductInventory("widget", quantity = 3.0, averageUnitCost = 20.0)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )

        val insight = result.productTurnover.single()
        assertEquals(5.0, insight.currentQuantity, 0.0)
        assertEquals(9.0, insight.suggestedReorderQuantity, 0.0)
        assertEquals(16.0, insight.estimatedReorderCost!! / insight.suggestedReorderQuantity, 0.0)
    }


    @Test fun duplicateStockRowsWithMissingCostDoNotProduceEstimatedReorderCost() {
        val day = 24L * 60L * 60L * 1000L
        val now = 30L * day
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 10.0, description = "s1", date = 0, isProductSale = true,
                    productName = "Widget", productQuantity = 10.0),
                Income(amount = 10.0, description = "s2", date = 7 * day, isProductSale = true,
                    productName = "widget", productQuantity = 10.0),
                Income(amount = 10.0, description = "s3", date = 14 * day, isProductSale = true,
                    productName = "WIDGET", productQuantity = 10.0)
            ),
            inventory = listOf(
                ProductInventory("Widget", quantity = 2.0, averageUnitCost = 10.0),
                ProductInventory("widget", quantity = 3.0, averageUnitCost = 0.0)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )

        val insight = result.productTurnover.single()
        assertEquals(5.0, insight.currentQuantity, 0.0)
        assertEquals(9.0, insight.suggestedReorderQuantity, 0.0)
        assertEquals(null, insight.estimatedReorderCost)
    }


    @Test fun operatingSurplusIncludesServiceRevenueAndKnownProductProfitOnly() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 200.0, description = "known product", date = 150,
                    isProductSale = true, costOfGoods = 120.0),
                Income(amount = 90.0, description = "service", date = 150),
                Income(amount = 300.0, description = "missing cost", date = 150,
                    isProductSale = true, costOfGoods = 0.0)
            ),
            inventory = emptyList(),
            transactions = emptyList(),
            periodStart = 100,
            todayStart = 100
        )
        assertEquals(80.0, result.periodGrossProfit, 0.0)
        assertEquals(90.0, result.serviceRevenue, 0.0)
        assertEquals(170.0, result.operatingSurplusBeforeExpenses, 0.0)
        assertEquals(1, result.uncostedProductSaleCount)
    }

    @Test fun productsWithUnknownCostAreExcludedFromProfitRanking() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 500.0, description = "unknown", date = 150,
                    isProductSale = true, productName = "نامشخص", costOfGoods = 0.0),
                Income(amount = 200.0, description = "known", date = 150,
                    isProductSale = true, productName = "معلوم", costOfGoods = 150.0)
            ),
            inventory = emptyList(),
            transactions = emptyList(),
            periodStart = 100,
            todayStart = 100,
            asOfMillis = 200
        )
        assertEquals("معلوم", result.lowestProfitProduct?.name)
        assertEquals(50.0, result.lowestProfitProduct?.profit ?: -1.0, 0.0)
        assertEquals(1, result.uncostedProductSaleCount)
    }

    @Test fun slowStockAggregatesCaseInsensitiveDuplicateInventoryRows() {
        val day = 24L * 60L * 60L * 1000L
        val now = 200L * day
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 40.0, description = "recent", date = 180L * day,
                    isProductSale = true, productName = "Widget", productQuantity = 4.0)
            ),
            inventory = listOf(
                ProductInventory("Widget", quantity = 10.0),
                ProductInventory("widget", quantity = 10.0)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )
        val insight = result.slowMovingProducts.single()
        assertEquals("Widget", insight.name)
        assertEquals(20.0, insight.currentQuantity, 0.0)
        assertEquals(4.0, insight.soldQuantityLast90Days, 0.0)
        assertEquals("گردش پایین؛ فروش ۹۰روزه کمتر از ۲۵٪ موجودی فعلی است", insight.status)
    }

    @Test fun slowStockAlertsDistinguishDormantFromNoRecordedSales() {
        val day = 24L * 60L * 60L * 1000L
        val now = 200L * day
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 50.0, description = "old", date = 50L * day,
                    isProductSale = true, productName = "راکد", productQuantity = 2.0),
                Income(amount = 50.0, description = "recent", date = 180L * day,
                    isProductSale = true, productName = "کم‌گردش", productQuantity = 1.0),
                Income(amount = 50.0, description = "recent2", date = 185L * day,
                    isProductSale = true, productName = "کم‌گردش", productQuantity = 1.0),
                Income(amount = 50.0, description = "active", date = 190L * day,
                    isProductSale = true, productName = "فروخته‌شده کافی", productQuantity = 2.0)
            ),
            inventory = listOf(
                ProductInventory("راکد", quantity = 8.0),
                ProductInventory("کم‌گردش", quantity = 20.0),
                ProductInventory("بدون سابقه", quantity = 3.0),
                ProductInventory("فروخته‌شده کافی", quantity = 2.0)
            ),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )
        val dormant = result.slowMovingProducts.single { it.name == "راکد" }
        assertEquals("بدون فروش ثبت‌شده در ۹۰ روز اخیر؛ نیازمند بررسی", dormant.status)
        assertEquals(150L, dormant.daysSinceLastSale)
        val unverified = result.slowMovingProducts.single { it.name == "بدون سابقه" }
        assertEquals(null, unverified.daysSinceLastSale)
        assertEquals(0.0, unverified.soldQuantityLast90Days, 0.0)
        val lowMovement = result.slowMovingProducts.single { it.name == "کم‌گردش" }
        assertEquals(2.0, lowMovement.soldQuantityLast90Days, 0.0)
        assertEquals("گردش پایین؛ فروش ۹۰روزه کمتر از ۲۵٪ موجودی فعلی است", lowMovement.status)
        assertEquals(3, result.slowMovingProducts.size)
    }


    @Test fun netProfitExcludesFutureDatedIncome() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 200.0, description = "known product", date = 150,
                    isProductSale = true, costOfGoods = 120.0),
                Income(amount = 90.0, description = "service", date = 150),
                Income(amount = 900.0, description = "future service", date = 250),
                Income(amount = 500.0, description = "future product", date = 250,
                    isProductSale = true, costOfGoods = 100.0)
            ),
            inventory = emptyList(),
            transactions = emptyList(),
            periodStart = 100,
            todayStart = 100,
            asOfMillis = 200
        )
        assertEquals(200.0, result.periodProductSales, 0.0)
        assertEquals(90.0, result.serviceRevenue, 0.0)
        assertEquals(80.0, result.periodGrossProfit, 0.0)
        assertEquals(170.0, result.operatingSurplusBeforeExpenses, 0.0)
        assertEquals(1, result.periodSaleCount)
    }

    @Test fun relatedPaymentsAndRecentPurchasesExcludeFutureTransactions() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = emptyList(),
            inventory = emptyList(),
            transactions = listOf(
                BusinessTransaction(id = 1, type = BusinessTransactionType.BANK_FEE, amount = 50.0, date = 150),
                BusinessTransaction(id = 2, type = BusinessTransactionType.OWNER_DRAW, amount = 20.0, date = 210),
                BusinessTransaction(id = 3, type = BusinessTransactionType.PRODUCT_PURCHASE, amount = 30.0, date = 220)
            ),
            periodStart = 100,
            todayStart = 100,
            asOfMillis = 200
        )
        assertEquals(50.0, result.relatedPayments, 0.0)
        assertEquals(emptyList<Long>(), result.recentPurchases.map { it.id })
    }

    @Test fun futureDatedSalesDoNotAffectSlowStockLastSaleOrMovement() {
        val day = 24L * 60L * 60L * 1000L
        val now = 200L * day
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 20.0, description = "old sale", date = 50L * day,
                    isProductSale = true, productName = "Old stock", productQuantity = 2.0),
                Income(amount = 20.0, description = "future sale", date = 250L * day,
                    isProductSale = true, productName = "Old stock", productQuantity = 50.0)
            ),
            inventory = listOf(ProductInventory("Old stock", quantity = 8.0)),
            transactions = emptyList(),
            periodStart = 0,
            todayStart = 0,
            asOfMillis = now
        )
        val insight = result.slowMovingProducts.single()
        assertEquals(150L, insight.daysSinceLastSale)
        assertEquals(0.0, insight.soldQuantityLast90Days, 0.0)
        assertEquals("بدون فروش ثبت‌شده در ۹۰ روز اخیر؛ نیازمند بررسی", insight.status)
    }

    @Test fun productPerformanceGroupsNamesCaseInsensitively() {
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(
                Income(amount = 100.0, description = "first", date = 150,
                    isProductSale = true, productName = "Widget", costOfGoods = 50.0),
                Income(amount = 200.0, description = "second", date = 160,
                    isProductSale = true, productName = " widget ", costOfGoods = 150.0)
            ),
            inventory = emptyList(),
            transactions = emptyList(),
            periodStart = 100,
            todayStart = 100,
            asOfMillis = 200
        )
        assertEquals("Widget", result.bestSellingProduct?.name)
        assertEquals(300.0, result.bestSellingProduct?.sales ?: 0.0, 0.0)
        assertEquals(2, result.bestSellingProduct?.count)
        assertEquals("Widget", result.lowestProfitProduct?.name)
        assertEquals(100.0, result.lowestProfitProduct?.profit ?: 0.0, 0.0)
    }


    @Test fun productReturnsReducePeriodRevenueAndKnownGrossProfit() {
        val sale = Income(
            amount = 1_000.0, description = "sale", date = 150,
            isProductSale = true, productName = "کالا", productQuantity = 2.0, costOfGoods = 600.0
        ).copy(id = 51)
        val returned = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 51, quantity = 1.0, revenueReversed = 500.0,
            costOfGoodsReversed = 300.0, receivableReduction = 0.0, cashRefund = 500.0, date = 170
        )
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(sale), inventory = emptyList(), transactions = emptyList(),
            periodStart = 100, todayStart = 160, asOfMillis = 200, returns = listOf(returned)
        )
        assertEquals(500.0, result.periodProductSales, 0.0)
        assertEquals(200.0, result.periodGrossProfit, 0.0)
        assertEquals(200.0, result.operatingSurplusBeforeExpenses, 0.0)
        assertEquals(-500.0, result.todayProductSales, 0.0)
    }

    @Test fun returnOfSaleFromEarlierPeriodReducesCurrentPeriodNetSales() {
        val oldSale = Income(
            amount = 1_000.0, description = "old sale", date = 50,
            isProductSale = true, productName = "کالا", productQuantity = 2.0, costOfGoods = 600.0
        ).copy(id = 52)
        val returned = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 52, quantity = 1.0, revenueReversed = 500.0,
            costOfGoodsReversed = 300.0, receivableReduction = 0.0, cashRefund = 500.0, date = 150
        )
        val result = BusinessDashboardCalculator.calculate(
            incomes = listOf(oldSale), inventory = emptyList(), transactions = emptyList(),
            periodStart = 100, todayStart = 100, asOfMillis = 200, returns = listOf(returned)
        )
        assertEquals(-500.0, result.periodProductSales, 0.0)
        assertEquals(-200.0, result.periodGrossProfit, 0.0)
    }

}
