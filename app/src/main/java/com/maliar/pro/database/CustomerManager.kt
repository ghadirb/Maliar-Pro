package com.maliar.pro.database

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import com.maliar.pro.utils.CustomerLedgerCalculator

data class CustomerBalance(
    val customer: Customer,
    val sales: Double,
    val payments: Double,
    val adjustments: Double,
    val returns: Double,
    val balance: Double,
    val lastTransactionAt: Long?
)

/**
 * Customer ledger that delegates money and stock side effects to existing managers.
 * A credit sale is represented by the existing Income/business-sale record, while a payment
 * only credits the selected cash/bank asset; revenue is never counted twice.
 */
class CustomerManager(context: Context) {
    private val appContext = context.applicationContext
    private val database = AppDatabase.getDatabase(appContext)
    private val dao = database.customerDao()
    private val accounting = AccountingManager(appContext)
    private val accounts = FinancialStatusManager(appContext)

    fun getAll(): Flow<List<Customer>> = dao.getAll()
    fun getCustomer(id: Long): Flow<Customer?> = dao.getByIdFlow(id)
    fun getEntries(customerId: Long): Flow<List<CustomerLedgerEntry>> = dao.getEntries(customerId)

    /** Lightweight per-customer reactive summary used by the detail screen. */
    fun getBalance(customerId: Long): Flow<CustomerBalance?> =
        combine(getCustomer(customerId), getEntries(customerId), accounting.getAllProductReturns()) { customer, entries, returns ->
            customer?.let { summarize(it, entries, returns) }
        }

    suspend fun getEntriesList(customerId: Long): List<CustomerLedgerEntry> = dao.getEntriesList(customerId)
    /** Read-only complete ledger snapshot for local customer analytics; no contact data is exposed. */
    suspend fun getAllEntriesList(): List<CustomerLedgerEntry> = dao.getAllEntriesList()

    suspend fun getBalancesList(): List<CustomerBalance> {
        val customers = getAll().first()
        val returns = accounting.getAllProductReturnsList()
        return customers.map { customer -> summarize(customer, dao.getEntriesList(customer.id), returns) }
    }

    suspend fun add(customer: Customer): Long = database.withTransaction { dao.insert(customer) }

    suspend fun update(customer: Customer) = database.withTransaction {
        dao.update(customer.copy(updatedAt = System.currentTimeMillis()))
    }

    /** Compare-and-update for assistant previews; ledger rows remain untouched. */
    suspend fun updateProfileIfUnchanged(
        id: Long,
        expectedName: String,
        expectedPhone: String,
        expectedDescription: String,
        newName: String,
        newPhone: String,
        newDescription: String
    ): Boolean = database.withTransaction {
        val current = dao.getById(id) ?: return@withTransaction false
        if (current.name != expectedName ||
            current.phoneNumber != expectedPhone ||
            current.description != expectedDescription
        ) return@withTransaction false
        val cleanName = newName.trim()
        if (cleanName.isBlank()) return@withTransaction false
        dao.update(current.copy(
            name = cleanName,
            phoneNumber = newPhone.trim(),
            description = newDescription.trim(),
            updatedAt = System.currentTimeMillis()
        ))
        true
    }

    /** A customer may only be removed before ledger activity exists, preserving audit data. */
    suspend fun delete(customer: Customer): Boolean = database.withTransaction {
        if (dao.getEntriesList(customer.id).isNotEmpty()) return@withTransaction false
        dao.delete(customer)
        true
    }

    suspend fun addCreditSale(customerId: Long, income: Income, note: String, dueDate: Long?): Long {
        val entryId = database.withTransaction {
            require(dao.getById(customerId) != null) { "Customer not found" }
            require(income.amount.isFinite() && income.amount > 0.0) { "Sale amount must be positive" }
            // Keep the income, stock reduction, and receivable entry atomic. If any database
            // write fails, Room rolls back the complete credit sale rather than leaving an
            // unlinked income or a stock-only change behind.
            val incomeId = accounting.addIncome(income.copy(accountId = null))
            val insertedEntryId = dao.insertEntry(CustomerLedgerEntry(
                customerId = customerId,
                type = CustomerLedgerType.CREDIT_SALE,
                amount = income.amount,
                dueDate = dueDate,
                note = note,
                linkedIncomeId = incomeId
            ))
            val earnedPoints = com.maliar.pro.utils.CustomerLoyaltyCalculator.pointsForSale(income.amount)
            if (earnedPoints > 0) {
                dao.insertLoyaltyTransaction(CustomerLoyaltyTransaction(
                    customerId = customerId,
                    pointsDelta = earnedPoints,
                    type = LoyaltyTransactionType.EARN,
                    basisAmount = income.amount,
                    saleIncomeId = incomeId,
                    note = "امتیاز فروش شماره $incomeId"
                ))
            }
            touch(customerId)
            insertedEntryId
        }
        // AccountingManager's nested transaction may request a widget refresh before this
        // outer transaction commits; request again after commit so the final state is shown.
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return entryId
    }

    /** Records a fully paid customer sale with linked income, stock and loyalty effects. */
    suspend fun addCashSale(customerId: Long, income: Income, note: String): Long {
        val entryId = database.withTransaction {
            require(dao.getById(customerId) != null) { "Customer not found" }
            require(income.amount.isFinite() && income.amount > 0.0) { "Sale amount must be positive" }
            require(income.accountId != null) { "A cash/bank account is required for a cash sale" }
            val incomeId = accounting.addIncome(income)
            val insertedEntryId = dao.insertEntry(CustomerLedgerEntry(
                customerId = customerId, type = CustomerLedgerType.CASH_SALE,
                amount = income.amount, note = note.trim(), linkedIncomeId = incomeId
            ))
            val earnedPoints = com.maliar.pro.utils.CustomerLoyaltyCalculator.pointsForSale(income.amount)
            if (earnedPoints > 0) dao.insertLoyaltyTransaction(CustomerLoyaltyTransaction(
                customerId = customerId, pointsDelta = earnedPoints, type = LoyaltyTransactionType.EARN,
                basisAmount = income.amount, saleIncomeId = incomeId,
                note = "امتیاز فروش نقدی شماره $incomeId"
            ))
            touch(customerId)
            insertedEntryId
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return entryId
    }

    suspend fun receivePayment(customerId: Long, amount: Double, accountId: Long?, note: String): Long {
        val id = database.withTransaction {
            val customer = dao.getById(customerId) ?: error("Customer not found")
            require(amount.isFinite() && amount > 0.0) { "Payment amount must be positive" }
            // The balance check and insertion share one write transaction. Two concurrent
            // payment attempts therefore cannot both spend the same outstanding balance.
            val balance = summarize(
                customer, dao.getEntriesList(customerId), accounting.getAllProductReturnsList()
            ).balance
            require(amount <= balance) { "Payment cannot exceed customer balance" }
            val insertedId = dao.insertEntry(CustomerLedgerEntry(
                customerId = customerId,
                type = CustomerLedgerType.PAYMENT,
                amount = amount,
                note = note,
                accountId = accountId
            ))
            accounts.adjustAssetBalanceStrict(accountId, amount)
            touch(customerId)
            insertedId
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return id
    }

    suspend fun addAdjustment(customerId: Long, amount: Double, note: String): Long =
        database.withTransaction {
            require(dao.getById(customerId) != null) { "Customer not found" }
            require(amount.isFinite() && amount != 0.0) { "Adjustment must be finite and non-zero" }
            val id = dao.insertEntry(CustomerLedgerEntry(
                customerId = customerId,
                type = CustomerLedgerType.ADJUSTMENT,
                amount = amount,
                note = note
            ))
            touch(customerId)
            id
        }

    fun getLoyaltyTransactions(customerId: Long): Flow<List<CustomerLoyaltyTransaction>> =
        dao.getLoyaltyTransactions(customerId)

    suspend fun getLoyaltyPoints(customerId: Long): Int =
        dao.getLoyaltyTransactionsList(customerId).sumOf { it.pointsDelta }.coerceAtLeast(0)

    /** Redemption is an explicit, manager-approved event; points are never converted to cash automatically. */
    suspend fun redeemLoyaltyPoints(
        customerId: Long,
        points: Int,
        rewardDescription: String,
        managerApproved: Boolean
    ): Long = database.withTransaction {
        require(managerApproved) { "Manager approval is required" }
        require(points > 0) { "Points must be positive" }
        val reward = rewardDescription.trim()
        require(reward.isNotBlank()) { "A reward description is required" }
        require(dao.getById(customerId) != null) { "Customer not found" }
        val available = dao.getLoyaltyTransactionsList(customerId).sumOf { it.pointsDelta }
        require(available >= points) { "Insufficient loyalty points" }
        dao.insertLoyaltyTransaction(CustomerLoyaltyTransaction(
            customerId = customerId,
            pointsDelta = -points,
            type = LoyaltyTransactionType.REDEEM,
            basisAmount = 0.0,
            note = "پاداش تأییدشده مدیر: $reward"
        ))
    }

    suspend fun deleteEntry(entry: CustomerLedgerEntry) {
        database.withTransaction {
            // Payments and adjustments are historical inputs to the FIFO allocation used
            // when a return splits its value between receivable reduction and cash refund.
            // Removing one after a return would silently change that split without changing
            // the immutable return record. Lock only entries dated on/before an affected
            // return; later activity cannot alter the allocation at the return event time.
            if (entry.type == CustomerLedgerType.CREDIT_SALE ||
                entry.type == CustomerLedgerType.CASH_SALE ||
                entry.type == CustomerLedgerType.PAYMENT ||
                entry.type == CustomerLedgerType.ADJUSTMENT
            ) {
                val hasDependentReturn = accounting.getAllProductReturnsList().any { returned ->
                    returned.customerId == entry.customerId && returned.date >= entry.date
                }
                require(!hasDependentReturn) {
                    "This ledger entry is part of a recorded product-return allocation and cannot be deleted"
                }
            }
            when (entry.type) {
                CustomerLedgerType.CREDIT_SALE, CustomerLedgerType.CASH_SALE -> entry.linkedIncomeId?.let { id ->
                    val earned = dao.getLoyaltyEarnForSale(id)
                    if (earned != null && earned.pointsDelta > 0) {
                        dao.insertLoyaltyTransaction(CustomerLoyaltyTransaction(
                            customerId = entry.customerId,
                            pointsDelta = -earned.pointsDelta,
                            type = LoyaltyTransactionType.SALE_VOID_REVERSAL,
                            basisAmount = earned.basisAmount,
                            saleIncomeId = id,
                            note = "ابطال امتیاز فروش حذف‌شده شماره $id"
                        ))
                    }
                    accounting.getAllIncomesList().firstOrNull { it.id == id }?.let { accounting.deleteIncome(it) }
                }
                CustomerLedgerType.PAYMENT -> accounts.adjustAssetBalanceStrict(entry.accountId, -entry.amount)
                CustomerLedgerType.ADJUSTMENT -> Unit
                CustomerLedgerType.RETURN -> error("A product return ledger entry cannot be deleted separately")
            }
            dao.deleteEntry(entry)
            touch(entry.customerId)
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
    }

    private suspend fun touch(customerId: Long) {
        dao.getById(customerId)?.let { dao.update(it.copy(updatedAt = System.currentTimeMillis())) }
    }

    private fun summarize(
        customer: Customer,
        entries: List<CustomerLedgerEntry>,
        allReturns: List<ProductReturn>
    ): CustomerBalance {
        val totals = CustomerLedgerCalculator.totals(entries)
        val customerReturns = allReturns.filter { it.customerId == customer.id }
        val lastActivity = maxOf(
            entries.maxOfOrNull { it.date } ?: 0L,
            customerReturns.maxOfOrNull { it.date } ?: 0L
        ).takeIf { it > 0L }
        return CustomerBalance(
            customer = customer,
            sales = totals.sales,
            payments = totals.payments,
            adjustments = totals.adjustments,
            returns = customerReturns.sumOf { it.revenueReversed },
            balance = totals.balance,
            lastTransactionAt = lastActivity
        )
    }
}
