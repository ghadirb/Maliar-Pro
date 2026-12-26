package com.maliar.pro.utils

import com.maliar.pro.database.Income
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ProductPerformanceAnalyzerTest {
    @Test fun aggregatesRevenueCostProfitAndMarginByProduct() {
        val result = ProductPerformanceAnalyzer.analyze(listOf(
            sale("چای", 300.0, 180.0, 2.0),
            sale("چای", 150.0, 90.0, 1.0),
            sale("قند", 100.0, 40.0, 1.0)
        ))
        val tea = result.products.first { it.name == "چای" }
        assertEquals(450.0, tea.revenue, 0.0)
        assertEquals(270.0, tea.costOfGoods!!, 0.0)
        assertEquals(180.0, tea.grossProfit!!, 0.0)
        assertEquals(40.0, tea.marginPercent!!, 0.0001)
        assertEquals(3.0, tea.quantity, 0.0)
        assertEquals(550.0, result.totalProductRevenue, 0.0)
        assertEquals(550.0, result.revenueWithKnownCost, 0.0)
        assertEquals(310.0, result.knownCostOfGoods, 0.0)
        assertEquals(240.0, result.knownGrossProfit, 0.0)
    }

    @Test fun groupsProductNamesIgnoringLatinLetterCase() {
        val result = ProductPerformanceAnalyzer.analyze(listOf(
            sale("Widget", 120.0, 60.0, 2.0),
            sale("widget", 80.0, 40.0, 1.0),
            sale("  WIDGET  ", 50.0, 25.0, 1.0)
        ))
        val item = result.products.single()
        assertEquals("Widget", item.name)
        assertEquals(250.0, item.revenue, 0.0)
        assertEquals(125.0, item.costOfGoods!!, 0.0)
        assertEquals(125.0, item.grossProfit!!, 0.0)
        assertEquals(4.0, item.quantity, 0.0)
        assertEquals(3, item.salesCount)
    }

    @Test fun keepsUnnamedSalesOutOfProductRankingButIncludesKnownCostsInTotals() {
        val result = ProductPerformanceAnalyzer.analyze(listOf(
            sale("", 200.0, 70.0, 2.0),
            sale("   ", 100.0, 30.0, 1.0),
            sale("چای", 150.0, 80.0, 1.0)
        ))
        assertEquals(1, result.products.size)
        assertEquals("چای", result.products.single().name)
        assertEquals(450.0, result.totalProductRevenue, 0.0)
        assertEquals(450.0, result.revenueWithKnownCost, 0.0)
        assertEquals(180.0, result.knownCostOfGoods, 0.0)
        assertEquals(270.0, result.knownGrossProfit, 0.0)
        assertEquals(2, result.unclassifiedSalesCount)
        assertEquals(300.0, result.unclassifiedRevenue, 0.0)
    }

    @Test fun missingOrZeroCostIsNotPresentedAsReliableProductMargin() {
        val result = ProductPerformanceAnalyzer.analyze(listOf(
            sale("کالای نامشخص", 200.0, 0.0, 1.0),
            sale("کالای نامشخص", 100.0, 50.0, 1.0)
        ))
        val item = result.products.single()
        assertNull(item.grossProfit)
        assertNull(item.marginPercent)
        assertEquals(1, result.salesWithoutRecordedCost)
        assertEquals(100.0, result.revenueWithKnownCost, 0.0)
        assertEquals(50.0, result.knownCostOfGoods, 0.0)
        assertEquals(50.0, result.knownGrossProfit, 0.0)
    }

    @Test fun ignoresServicesAndNonPositiveSales() {
        val result = ProductPerformanceAnalyzer.analyze(listOf(
            sale("خدمات", 100.0, 0.0, 1.0).copy(isProductSale = false),
            sale("کالای صفر", 0.0, 0.0, 1.0)
        ))
        assertEquals(0, result.products.size)
        assertEquals(0.0, result.totalProductRevenue, 0.0)
    }

    private fun sale(name: String, amount: Double, cost: Double, quantity: Double) = Income(
        amount = amount, description = name, date = 1L, isProductSale = true,
        productName = name, costOfGoods = cost, productQuantity = quantity
    )

    @Test fun subtractsPartialReturnsFromLinkedProductSales() {
        val original = sale("چای", 300.0, 180.0, 3.0).copy(id = 77)
        val returned = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 77, quantity = 1.0, revenueReversed = 100.0,
            costOfGoodsReversed = 60.0, receivableReduction = 0.0, cashRefund = 100.0
        )
        val result = ProductPerformanceAnalyzer.analyze(listOf(original), listOf(returned))
        val product = result.products.single()
        assertEquals(200.0, product.revenue, 0.0)
        assertEquals(120.0, product.costOfGoods!!, 0.0)
        assertEquals(80.0, product.grossProfit!!, 0.0)
        assertEquals(2.0, product.quantity, 0.0)
    }

    @Test fun subtractsCurrentPeriodReturnsFromSalesMadeInEarlierPeriods() {
        val oldSale = sale("چای", 300.0, 180.0, 3.0).copy(id = 91, date = 10L)
        val returned = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 91, quantity = 1.0, revenueReversed = 100.0,
            costOfGoodsReversed = 60.0, receivableReduction = 0.0, cashRefund = 100.0,
            date = 200L
        )
        val result = ProductPerformanceAnalyzer.analyze(
            incomes = emptyList(),
            returns = listOf(returned),
            allIncomes = listOf(oldSale)
        )
        val product = result.products.single()
        assertEquals(-100.0, product.revenue, 0.0)
        assertEquals(-60.0, product.costOfGoods!!, 0.0)
        assertEquals(-40.0, product.grossProfit!!, 0.0)
        assertEquals(-1.0, product.quantity, 0.0)
        assertEquals(0, product.salesCount)
        assertEquals(-100.0, result.totalProductRevenue, 0.0)
        assertEquals(-40.0, result.knownGrossProfit, 0.0)
    }

    @Test fun fullyReturnedSaleIsExcludedFromProductRanking() {
        val original = sale("چای", 300.0, 180.0, 3.0).copy(id = 78)
        val returned = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 78, quantity = 3.0, revenueReversed = 300.0,
            costOfGoodsReversed = 180.0, receivableReduction = 0.0, cashRefund = 300.0
        )
        val result = ProductPerformanceAnalyzer.analyze(listOf(original), listOf(returned))
        assertEquals(0, result.products.size)
        assertEquals(0.0, result.totalProductRevenue, 0.0)
    }

}
