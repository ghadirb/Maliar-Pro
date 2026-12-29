package com.maliar.pro.utils

import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType
import org.junit.Assert.assertEquals
import org.junit.Test

class CustomerLedgerCalculatorTest {
    @Test fun partialSettlementAndAdjustmentKeepCorrectBalance() {
        val totals = CustomerLedgerCalculator.totals(listOf(
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 3_000_000.0),
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 1_000_000.0),
            CustomerLedgerEntry(customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -200_000.0)
        ))
        assertEquals(3_000_000.0, totals.sales, 0.0)
        assertEquals(1_000_000.0, totals.payments, 0.0)
        assertEquals(1_800_000.0, totals.balance, 0.0)
    }

    @Test fun cashSalesAreIncludedInSalesButDoNotIncreaseReceivables() {
        val totals = CustomerLedgerCalculator.totals(listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 2_000.0, linkedIncomeId = 41),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.CASH_SALE, amount = 3_000.0, linkedIncomeId = 42),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 500.0)
        ))
        assertEquals(5_000.0, totals.sales, 0.0)
        assertEquals(2_000.0, totals.creditSales, 0.0)
        assertEquals(1_500.0, totals.balance, 0.0)
    }

    @Test fun cashSaleAllocationIsFullyPaidAndHasNoReceivable() {
        val entries = listOf(CustomerLedgerEntry(
            id = 1, customerId = 1, type = CustomerLedgerType.CASH_SALE,
            amount = 1_000.0, date = 10, linkedIncomeId = 77
        ))
        val allocation = CustomerLedgerCalculator.allocationForSale(entries, 77)
        assertEquals(0.0, allocation.outstandingReceivable, 0.0)
        assertEquals(1_000.0, allocation.paidAmount, 0.0)
    }

    @Test fun returnedCreditSaleReducesCustomerBalance() {
        val totals = CustomerLedgerCalculator.totals(listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 2_000.0, linkedIncomeId = 41),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 500.0),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.RETURN, amount = 300.0, linkedIncomeId = 41)
        ))
        assertEquals(2_000.0, totals.sales, 0.0)
        assertEquals(500.0, totals.payments, 0.0)
        assertEquals(300.0, totals.returns, 0.0)
        assertEquals(1_200.0, totals.balance, 0.0)
    }

    @Test fun unlinkedOrUnknownReturnsDoNotReduceCustomerBalance() {
        val totals = CustomerLedgerCalculator.totals(listOf(
            CustomerLedgerEntry(
                id = 1, customerId = 1, type = CustomerLedgerType.ADJUSTMENT,
                amount = 50.0, date = 10
            ),
            CustomerLedgerEntry(
                id = 2, customerId = 1, type = CustomerLedgerType.RETURN,
                amount = 30.0, date = 20, linkedIncomeId = null
            ),
            CustomerLedgerEntry(
                id = 3, customerId = 1, type = CustomerLedgerType.RETURN,
                amount = 10.0, date = 30, linkedIncomeId = 999
            )
        ))

        assertEquals(0.0, totals.sales, 0.0)
        assertEquals(0.0, totals.returns, 0.0)
        assertEquals(50.0, totals.balance, 0.0)
    }

    @Test fun outstandingForSaleAllocatesPaymentsFifoAndAppliesSaleReturn() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 10, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 800.0, date = 20, linkedIncomeId = 102),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 1_200.0, date = 30),
            CustomerLedgerEntry(id = 4, customerId = 1, type = CustomerLedgerType.RETURN, amount = 200.0, date = 40, linkedIncomeId = 102)
        )

        val returns = listOf(
            com.maliar.pro.database.ProductReturn(
                saleIncomeId = 102, quantity = 1.0, revenueReversed = 200.0,
                costOfGoodsReversed = 0.0, receivableReduction = 200.0, cashRefund = 0.0, date = 40
            )
        )
        assertEquals(0.0, CustomerLedgerCalculator.outstandingForSale(entries, 101, returns), 0.0)
        assertEquals(400.0, CustomerLedgerCalculator.outstandingForSale(entries, 102, returns), 0.0)
    }

    @Test fun customerAdjustmentsAreNotAssignedToAnIndividualSale() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 500.0, date = 10, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = 100.0, date = 20)
        )
        assertEquals(500.0, CustomerLedgerCalculator.outstandingForSale(entries, 101), 0.0)
    }

    @Test fun negativeAdjustmentReducesOldestSaleReceivable() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 500.0, date = 10, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 300.0, date = 20, linkedIncomeId = 102),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -200.0, date = 30)
        )
        assertEquals(300.0, CustomerLedgerCalculator.outstandingForSale(entries, 101), 0.0)
        assertEquals(300.0, CustomerLedgerCalculator.outstandingForSale(entries, 102), 0.0)
    }

    @Test fun unappliedCustomerWriteOffOffsetsFutureSalesFifo() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -120.0, date = 10),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 100.0, date = 20, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 80.0, date = 30, linkedIncomeId = 102)
        )
        assertEquals(0.0, CustomerLedgerCalculator.outstandingForSale(entries, 101), 0.0)
        assertEquals(60.0, CustomerLedgerCalculator.outstandingForSale(entries, 102), 0.0)
    }

    @Test fun paidAmountExcludesWriteOffsAndPriorCashRefunds() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 10, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 700.0, date = 20),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -200.0, date = 30),
            CustomerLedgerEntry(id = 4, customerId = 1, type = CustomerLedgerType.RETURN, amount = 100.0, date = 40, linkedIncomeId = 101)
        )
        val returns = listOf(
            com.maliar.pro.database.ProductReturn(
                saleIncomeId = 101, quantity = 0.3, revenueReversed = 300.0,
                costOfGoodsReversed = 120.0, receivableReduction = 100.0,
                cashRefund = 200.0, nonCashOffset = 0.0, date = 40
            )
        )
        val allocation = CustomerLedgerCalculator.allocationForSale(entries, 101, returns)
        assertEquals(0.0, allocation.outstandingReceivable, 0.0)
        assertEquals(500.0, allocation.paidAmount, 0.0)
    }

    @Test fun aWriteOffDoesNotCountAsCashPaidForReturnRefund() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 10, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -500.0, date = 20)
        )
        val allocation = CustomerLedgerCalculator.allocationForSale(entries, 101)
        assertEquals(500.0, allocation.outstandingReceivable, 0.0)
        assertEquals(0.0, allocation.paidAmount, 0.0)
    }

    @Test fun prepaymentBeforeWriteOffRemainsActualCashForLaterSale() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 1_000.0, date = 10),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -500.0, date = 20),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 30, linkedIncomeId = 101)
        )
        val allocation = CustomerLedgerCalculator.allocationForSale(entries, 101)
        assertEquals(0.0, allocation.outstandingReceivable, 0.0)
        assertEquals(1_000.0, allocation.paidAmount, 0.0)
    }

    @Test fun writeOffBeforePrepaymentIsNotMistakenForCashPaid() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -500.0, date = 10),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 1_000.0, date = 20),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 30, linkedIncomeId = 101)
        )
        val allocation = CustomerLedgerCalculator.allocationForSale(entries, 101)
        assertEquals(0.0, allocation.outstandingReceivable, 0.0)
        assertEquals(500.0, allocation.paidAmount, 0.0)
    }

    @Test fun returnAfterPrepaymentSplitsReceivableAndActualCashCorrectly() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 700.0, date = 10),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 20, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.RETURN, amount = 300.0, date = 30, linkedIncomeId = 101)
        )
        val returned = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 101,
            quantity = 0.5,
            revenueReversed = 500.0,
            costOfGoodsReversed = 200.0,
            receivableReduction = 300.0,
            cashRefund = 200.0,
            nonCashOffset = 0.0,
            date = 30
        )

        val allocation = CustomerLedgerCalculator.allocationForSale(entries, 101, listOf(returned))
        assertEquals(0.0, allocation.outstandingReceivable, 0.0)
        assertEquals(500.0, allocation.paidAmount, 0.0)
    }

    @Test fun sequentialReturnsNeverRefundMoreCashThanRemainsPaid() {
        val entries = listOf(
            CustomerLedgerEntry(id = 1, customerId = 1, type = CustomerLedgerType.CREDIT_SALE, amount = 1_000.0, date = 10, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 2, customerId = 1, type = CustomerLedgerType.PAYMENT, amount = 700.0, date = 20),
            CustomerLedgerEntry(id = 3, customerId = 1, type = CustomerLedgerType.ADJUSTMENT, amount = -200.0, date = 30),
            CustomerLedgerEntry(id = 4, customerId = 1, type = CustomerLedgerType.RETURN, amount = 100.0, date = 40, linkedIncomeId = 101),
            CustomerLedgerEntry(id = 5, customerId = 1, type = CustomerLedgerType.RETURN, amount = 0.0, date = 50, linkedIncomeId = 101)
        )
        val firstReturn = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 101, quantity = 0.3, revenueReversed = 300.0,
            costOfGoodsReversed = 120.0, receivableReduction = 100.0,
            cashRefund = 200.0, nonCashOffset = 0.0, date = 40
        )
        val secondReturn = com.maliar.pro.database.ProductReturn(
            saleIncomeId = 101, quantity = 0.2, revenueReversed = 200.0,
            costOfGoodsReversed = 80.0, receivableReduction = 0.0,
            cashRefund = 200.0, nonCashOffset = 0.0, date = 50
        )

        val allocation = CustomerLedgerCalculator.allocationForSale(
            entries, 101, listOf(firstReturn, secondReturn)
        )
        assertEquals(0.0, allocation.outstandingReceivable, 0.0)
        assertEquals(300.0, allocation.paidAmount, 0.0)
    }

}
