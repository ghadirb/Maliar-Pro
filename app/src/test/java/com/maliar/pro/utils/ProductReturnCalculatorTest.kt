package com.maliar.pro.utils

import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductReturn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ProductReturnCalculatorTest {
    @Test
    fun fullCashSaleReturnRefundsAllCashAndReversesAllCost() {
        val result = ProductReturnCalculator.calculate(
            saleAmount = 1_000.0,
            saleQuantity = 4.0,
            saleCostOfGoods = 600.0,
            previouslyReturnedQuantity = 0.0,
            returnedQuantity = 4.0,
            outstandingReceivable = 0.0,
            paidAmount = 1_000.0
        )

        assertEquals(1_000.0, result.revenueReversed, 0.000001)
        assertEquals(600.0, result.costOfGoodsReversed, 0.000001)
        assertEquals(0.0, result.receivableReduction, 0.000001)
        assertEquals(1_000.0, result.cashRefund, 0.000001)
    }

    @Test
    fun unpaidCreditSaleReturnReducesReceivableWithoutCashRefund() {
        val result = ProductReturnCalculator.calculate(
            saleAmount = 1_000.0,
            saleQuantity = 2.0,
            saleCostOfGoods = 500.0,
            previouslyReturnedQuantity = 0.0,
            returnedQuantity = 1.0,
            outstandingReceivable = 1_000.0,
            paidAmount = 0.0
        )

        assertEquals(500.0, result.revenueReversed, 0.000001)
        assertEquals(250.0, result.costOfGoodsReversed, 0.000001)
        assertEquals(500.0, result.receivableReduction, 0.000001)
        assertEquals(0.0, result.cashRefund, 0.000001)
    }

    @Test
    fun partiallyPaidCreditSaleSplitsReceivableReductionAndCashRefund() {
        val result = ProductReturnCalculator.calculate(
            saleAmount = 1_000.0,
            saleQuantity = 2.0,
            saleCostOfGoods = 400.0,
            previouslyReturnedQuantity = 0.0,
            returnedQuantity = 1.0,
            outstandingReceivable = 200.0,
            paidAmount = 300.0
        )

        assertEquals(500.0, result.revenueReversed, 0.000001)
        assertEquals(200.0, result.receivableReduction, 0.000001)
        assertEquals(300.0, result.cashRefund, 0.000001)
    }

    @Test
    fun previousReturnReducesRemainingReturnableQuantity() {
        val result = ProductReturnCalculator.calculate(
            saleAmount = 900.0,
            saleQuantity = 3.0,
            saleCostOfGoods = 450.0,
            previouslyReturnedQuantity = 1.0,
            returnedQuantity = 1.0,
            outstandingReceivable = 300.0,
            paidAmount = 0.0
        )

        assertEquals(300.0, result.revenueReversed, 0.000001)
        assertEquals(150.0, result.costOfGoodsReversed, 0.000001)
        assertEquals(300.0, result.receivableReduction, 0.000001)
        assertEquals(0.0, result.cashRefund, 0.000001)
    }

    @Test
    fun rejectsReturningMoreThanRemainingSoldQuantity() {
        assertThrows(IllegalArgumentException::class.java) {
            ProductReturnCalculator.calculate(100.0, 2.0, 50.0, 1.5, 0.6, 0.0, 0.0)
        }
    }

    @Test
    fun rejectsInvalidMoneyAndQuantities() {
        assertThrows(IllegalArgumentException::class.java) {
            ProductReturnCalculator.calculate(Double.NaN, 1.0, 1.0, 0.0, 1.0, 0.0, 0.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProductReturnCalculator.calculate(100.0, 0.0, 1.0, 0.0, 1.0, 0.0, 0.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            ProductReturnCalculator.calculate(100.0, 1.0, 1.0, 0.0, 1.0, Double.POSITIVE_INFINITY, 0.0)
        }
    }

    @Test
    fun nonCashWriteOffDoesNotBecomeCashRefund() {
        val result = ProductReturnCalculator.calculate(
            saleAmount = 1_000.0,
            saleQuantity = 1.0,
            saleCostOfGoods = 400.0,
            previouslyReturnedQuantity = 0.0,
            returnedQuantity = 1.0,
            outstandingReceivable = 500.0,
            paidAmount = 0.0
        )
        assertEquals(500.0, result.receivableReduction, 0.000001)
        assertEquals(0.0, result.cashRefund, 0.000001)
        assertEquals(500.0, result.nonCashOffset, 0.000001)
    }

    @Test
    fun netRevenueUsesReturnEventDateNotOriginalSaleDate() {
        val oldSale = Income(amount = 1_000.0, description = "old sale", date = 50).copy(id = 7)
        val currentSale = Income(amount = 800.0, description = "current sale", date = 150).copy(id = 8)
        val returnFromOldSale = ProductReturn(
            saleIncomeId = 7, quantity = 1.0, revenueReversed = 300.0,
            costOfGoodsReversed = 100.0, receivableReduction = 0.0,
            cashRefund = 300.0, date = 160
        )
        val returnFromCurrentSale = ProductReturn(
            saleIncomeId = 8, quantity = 1.0, revenueReversed = 200.0,
            costOfGoodsReversed = 80.0, receivableReduction = 0.0,
            cashRefund = 200.0, date = 170
        )

        assertEquals(
            300.0,
            ProductReturnCalculator.netRevenueBetween(
                incomes = listOf(oldSale, currentSale),
                returns = listOf(returnFromOldSale, returnFromCurrentSale),
                startInclusive = 100,
                endInclusive = 180
            ),
            0.000001
        )
        assertEquals(
            500.0,
            ProductReturnCalculator.netRevenueBetween(
                incomes = listOf(oldSale, currentSale),
                returns = listOf(returnFromOldSale),
                startInclusive = 100,
                endInclusive = 180
            ),
            0.000001
        )
    }

    @Test
    fun netRevenueRejectsReversedDateWindow() {
        assertThrows(IllegalArgumentException::class.java) {
            ProductReturnCalculator.netRevenueBetween(emptyList(), emptyList(), 200, 100)
        }
    }
}
