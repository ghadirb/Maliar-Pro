package com.maliar.pro.database

import org.junit.Assert.assertEquals
import org.junit.Test

class FinancialReportTotalsCalculatorTest {

    @Test
    fun returnsOnlyReverseKnownCostForOriginalSalesWithRecordedCost() {
        val knownCostSale = Income(
            id = 1L, amount = 100.0, description = "کالای دارای بها",
            date = 1L, isProductSale = true, costOfGoods = 60.0
        )
        val unknownCostSale = Income(
            id = 2L, amount = 50.0, description = "کالای بدون بها",
            date = 1L, isProductSale = true, costOfGoods = 0.0
        )
        val serviceIncome = Income(
            id = 3L, amount = 30.0, description = "خدمات", date = 1L
        )
        val knownSaleReturn = ProductReturn(
            id = 11L, saleIncomeId = 1L, quantity = 1.0,
            revenueReversed = 20.0, costOfGoodsReversed = 12.0,
            receivableReduction = 0.0, cashRefund = 20.0, date = 2L
        )
        val unknownSaleReturn = ProductReturn(
            id = 12L, saleIncomeId = 2L, quantity = 1.0,
            revenueReversed = 10.0, costOfGoodsReversed = 0.0,
            receivableReduction = 0.0, cashRefund = 10.0, date = 2L
        )
        val incomes = listOf(knownCostSale, unknownCostSale, serviceIncome)

        val totals = FinancialReportTotalsCalculator.calculate(
            periodIncomes = incomes,
            periodReturns = listOf(knownSaleReturn, unknownSaleReturn),
            allIncomesById = incomes.associateBy { it.id }
        )

        assertEquals(150.0, totals.totalIncome, 0.001)
        assertEquals(120.0, totals.totalProductSales, 0.001)
        assertEquals(48.0, totals.totalCostOfGoods, 0.001)
        assertEquals(30.0, totals.totalServiceIncome, 0.001)
        assertEquals(62.0, totals.totalProfit, 0.001)
    }

    @Test
    fun nonFiniteAndNonPositiveProductCostsDoNotEnterKnownCostTotal() {
        val nanCostSale = Income(
            id = 1L, amount = 100.0, description = "بهای نامعتبر",
            date = 1L, isProductSale = true, costOfGoods = Double.NaN
        )
        val negativeCostSale = Income(
            id = 2L, amount = 50.0, description = "بهای منفی",
            date = 1L, isProductSale = true, costOfGoods = -5.0
        )

        val totals = FinancialReportTotalsCalculator.calculate(
            periodIncomes = listOf(nanCostSale, negativeCostSale),
            periodReturns = emptyList(),
            allIncomesById = mapOf(1L to nanCostSale, 2L to negativeCostSale)
        )

        assertEquals(0.0, totals.totalCostOfGoods, 0.001)
        assertEquals(0.0, totals.totalProfit, 0.001)
    }

    @Test
    fun returnFromEarlierSaleReducesKnownCostInTheReturnPeriod() {
        val originalSale = Income(
            id = 7L, amount = 200.0, description = "فروش ماه قبل",
            date = 1L, isProductSale = true, costOfGoods = 120.0
        )
        val returned = ProductReturn(
            id = 21L, saleIncomeId = 7L, quantity = 1.0,
            revenueReversed = 40.0, costOfGoodsReversed = 24.0,
            receivableReduction = 0.0, cashRefund = 40.0, date = 10L
        )

        val totals = FinancialReportTotalsCalculator.calculate(
            periodIncomes = emptyList(),
            periodReturns = listOf(returned),
            allIncomesById = mapOf(originalSale.id to originalSale)
        )

        assertEquals(-40.0, totals.totalIncome, 0.001)
        assertEquals(-40.0, totals.totalProductSales, 0.001)
        assertEquals(-24.0, totals.totalCostOfGoods, 0.001)
        assertEquals(-16.0, totals.totalProfit, 0.001)
    }
}
