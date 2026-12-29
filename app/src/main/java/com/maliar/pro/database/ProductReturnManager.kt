package com.maliar.pro.database

import android.content.Context
import androidx.room.withTransaction
import com.maliar.pro.utils.ProductReturnCalculator

/**
 * Coordinates a product return across the sale, customer ledger, stock and cash account.
 * All database effects commit or roll back together.
 */
class ProductReturnManager(context: Context) {
    private val appContext = context.applicationContext
    private val database = AppDatabase.getDatabase(appContext)
    private val accountingDao = database.accountingDao()
    private val customerDao = database.customerDao()
    private val accounts = FinancialStatusManager(appContext)
    private val business = BusinessManager(appContext)

    suspend fun getReturnsForSale(saleIncomeId: Long): List<ProductReturn> =
        accountingDao.getProductReturnsForSale(saleIncomeId)

    suspend fun returnProduct(
        saleIncomeId: Long,
        quantity: Double,
        refundAccountId: Long?,
        note: String = ""
    ): Long {
        val id = database.withTransaction {
            val sale = accountingDao.getIncomeById(saleIncomeId)
                ?: error("Sale not found")
            require(sale.isProductSale) { "Only product sales can be returned" }
            require(sale.productName.isNotBlank()) { "A product name is required for returns" }

            val previousReturns = accountingDao.getProductReturnsForSale(saleIncomeId)
            val alreadyReturnedQuantity = previousReturns.sumOf { it.quantity }
            val customerEntry = customerDao.getEntryByLinkedIncomeId(saleIncomeId)
            val customerEntries = customerEntry?.let { customerDao.getEntriesList(it.customerId) }.orEmpty()
            val customerReturns = if (customerEntry != null) {
                accountingDao.getAllProductReturnsList().filter { it.customerId == customerEntry.customerId }
            } else emptyList()
            val allocation = if (customerEntry != null) {
                com.maliar.pro.utils.CustomerLedgerCalculator.allocationForSale(
                    customerEntries, saleIncomeId, customerReturns
                )
            } else {
                com.maliar.pro.utils.CustomerLedgerCalculator.SaleAllocation(
                    outstandingReceivable = 0.0,
                    paidAmount = (sale.amount - previousReturns.sumOf { it.cashRefund }).coerceAtLeast(0.0)
                )
            }

            val calculation = ProductReturnCalculator.calculate(
                saleAmount = sale.amount,
                saleQuantity = sale.productQuantity,
                saleCostOfGoods = sale.costOfGoods,
                previouslyReturnedQuantity = alreadyReturnedQuantity,
                returnedQuantity = quantity,
                outstandingReceivable = allocation.outstandingReceivable,
                paidAmount = allocation.paidAmount
            )
            require(calculation.cashRefund == 0.0 || refundAccountId != null) {
                "A refund account is required when money must be returned"
            }
            if (calculation.cashRefund > 0.0) {
                require(database.financialStatusDao().getAssetById(refundAccountId!!) != null) {
                    "The selected refund account no longer exists"
                }
            }

            val now = System.currentTimeMillis()
            val returnId = accountingDao.insertProductReturn(
                ProductReturn(
                    saleIncomeId = saleIncomeId,
                    customerId = customerEntry?.customerId,
                    quantity = calculation.returnedQuantity,
                    revenueReversed = calculation.revenueReversed,
                    costOfGoodsReversed = calculation.costOfGoodsReversed,
                    receivableReduction = calculation.receivableReduction,
                    cashRefund = calculation.cashRefund,
                    nonCashOffset = calculation.nonCashOffset,
                    refundAccountId = refundAccountId.takeIf { calculation.cashRefund > 0.0 },
                    note = note.trim(),
                    date = now
                )
            )

            if (customerEntry != null) {
                val loyaltyEarn = customerDao.getLoyaltyEarnForSale(saleIncomeId)
                if (loyaltyEarn != null) {
                    val alreadyReversedPoints = customerDao.getLoyaltyReturnReversalsForSale(saleIncomeId)
                        .sumOf { -it.pointsDelta }
                    val earnedPoints = loyaltyEarn.pointsDelta.coerceAtLeast(0)
                    val netSaleAfterThisReturn = (sale.amount -
                        previousReturns.sumOf { it.revenueReversed } -
                        calculation.revenueReversed).coerceAtLeast(0.0)
                    val pointsThatShouldRemain = kotlin.math.floor(netSaleAfterThisReturn / 100_000.0)
                        .toInt().coerceIn(0, earnedPoints)
                    val pointsToReverse = (earnedPoints - pointsThatShouldRemain - alreadyReversedPoints)
                        .coerceAtLeast(0)
                    if (pointsToReverse > 0) {
                        customerDao.insertLoyaltyTransaction(CustomerLoyaltyTransaction(
                            customerId = customerEntry.customerId,
                            pointsDelta = -pointsToReverse,
                            type = LoyaltyTransactionType.RETURN_REVERSAL,
                            basisAmount = calculation.revenueReversed,
                            saleIncomeId = saleIncomeId,
                            productReturnId = returnId,
                            note = "کسر امتیاز بابت برگشت فروش شماره $saleIncomeId"
                        ))
                    }
                }
                customerDao.insertEntry(
                    CustomerLedgerEntry(
                        customerId = customerEntry.customerId,
                        type = CustomerLedgerType.RETURN,
                        amount = calculation.receivableReduction,
                        date = now,
                        note = buildString {
                            append("برگشت ${sale.productName} از فروش شماره $saleIncomeId")
                            if (calculation.cashRefund > 0.0) append(" · بازپرداخت نقدی: ${com.maliar.pro.utils.CurrencyFormatter.format(calculation.cashRefund)}")
                            if (calculation.nonCashOffset > 0.0) append(" · کاهش ناشی از اصلاح غیرنقدی قبلی: ${com.maliar.pro.utils.CurrencyFormatter.format(calculation.nonCashOffset)}")
                            note.trim().takeIf { it.isNotBlank() }?.let { append(" · ").append(it) }
                        },
                        linkedIncomeId = saleIncomeId
                    )
                )
                customerDao.getById(customerEntry.customerId)?.let {
                    customerDao.update(it.copy(updatedAt = now))
                }
            }

            if (calculation.cashRefund > 0.0) {
                accounts.adjustAssetBalanceStrict(refundAccountId, -calculation.cashRefund)
            }
            business.adjustStockForReturn(
                sale = sale,
                returnedQuantity = calculation.returnedQuantity,
                returnedCost = calculation.costOfGoodsReversed
            )
            returnId
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return id
    }
}
