package com.maliar.pro.database

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

class AccountingManager(val context: Context) {

    private val appContext = context.applicationContext
    private val database = AppDatabase.getDatabase(context)
    private val accountingDao = database.accountingDao()
    private val financialStatusManager = FinancialStatusManager(context)
    private val businessManager = BusinessManager(context)

    // Income
    fun getAllIncomes(): Flow<List<Income>> {
        return accountingDao.getAllIncomes()
    }
    
    suspend fun getAllIncomesList(): List<Income> {
        return accountingDao.getAllIncomesList()
    }

    fun getAllProductReturns(): Flow<List<ProductReturn>> = accountingDao.getAllProductReturns()

    suspend fun getAllProductReturnsList(): List<ProductReturn> = accountingDao.getAllProductReturnsList()

    suspend fun getAllCustomerLedgerEntriesList(): List<CustomerLedgerEntry> =
        database.customerDao().getAllEntriesList()

    suspend fun getProductReturnsForSale(saleIncomeId: Long): List<ProductReturn> =
        accountingDao.getProductReturnsForSale(saleIncomeId)
    
    suspend fun getTotalIncome(): Double {
        return accountingDao.getTotalIncome() ?: 0.0
    }

    /** سود کل (تمام دوره) - amount minus costOfGoods across every income; equals
     *  getTotalIncome() for anyone who has never used «فروش کالا», since costOfGoods is 0
     *  for plain service income. */
    suspend fun getTotalProfit(): Double {
        return accountingDao.getTotalProfit() ?: 0.0
    }

    /** سود دوره جاری - see getPeriodBalance()/getMonthlyIncome() for the matching cash
     *  figures; this is the profit-based counterpart used by reports. */
    suspend fun getMonthlyProfit(): Double {
        val start = getFinancialPeriodStartMillis()
        return accountingDao.getMonthlyProfit(start) ?: 0.0
    }

    /** بهای تمام‌شده کالاهای فروخته‌شده در دوره جاری. */
    suspend fun getMonthlyCostOfGoods(): Double {
        val start = getFinancialPeriodStartMillis()
        return accountingDao.getMonthlyCostOfGoods(start) ?: 0.0
    }

    /** مجموع مبلغ فروش کالا (نه سود آن) در دوره جاری - بخشی از getMonthlyIncome(). */
    suspend fun getMonthlyProductSales(): Double {
        val start = getFinancialPeriodStartMillis()
        return accountingDao.getMonthlyProductSales(start) ?: 0.0
    }

    suspend fun addIncome(income: Income): Long {
        val id = database.withTransaction {
            val toSave = resolveSaleCost(income)
            val insertedId = accountingDao.insertIncome(toSave)
            financialStatusManager.adjustAssetBalanceStrict(toSave.accountId, toSave.amount)
            businessManager.adjustStockForSale(toSave.copy(id = insertedId), 1.0)
            insertedId
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return id
    }

    suspend fun updateIncome(income: Income) {
        database.withTransaction {
            require(accountingDao.getProductReturnsForSale(income.id).isEmpty()) {
                "A sale with recorded returns cannot be edited; preserve its return audit trail"
            }
            val previous = accountingDao.getIncomeById(income.id) ?: return@withTransaction
            // A return and a sale edit share the same Room transaction boundary, so they
            // cannot race and change the sale snapshot underneath each other.
            financialStatusManager.adjustAssetBalanceStrict(previous.accountId, -previous.amount)
            businessManager.adjustStockForSale(previous, -1.0)
            val toSave = resolveSaleCost(income)
            accountingDao.updateIncome(toSave)
            financialStatusManager.adjustAssetBalanceStrict(toSave.accountId, toSave.amount)
            businessManager.adjustStockForSale(toSave, 1.0)
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
    }

    /** Atomically updates a transaction only if the previewed snapshot is still current. */
    suspend fun updateIncomeIfUnchanged(
        income: Income,
        expectedAmount: Double,
        expectedDescription: String,
        expectedDate: Long
    ): Boolean {
        val updated = database.withTransaction {
            val previous = accountingDao.getIncomeById(income.id) ?: return@withTransaction false
            if (previous.amount != expectedAmount ||
                previous.description != expectedDescription ||
                previous.date != expectedDate
            ) return@withTransaction false
            if (accountingDao.getProductReturnsForSale(income.id).isNotEmpty()) return@withTransaction false
            if (database.customerDao().getEntryByLinkedIncomeId(income.id) != null) return@withTransaction false

            financialStatusManager.adjustAssetBalanceStrict(previous.accountId, -previous.amount)
            businessManager.adjustStockForSale(previous, -1.0)
            val toSave = resolveSaleCost(income)
            accountingDao.updateIncome(toSave)
            financialStatusManager.adjustAssetBalanceStrict(toSave.accountId, toSave.amount)
            businessManager.adjustStockForSale(toSave, 1.0)
            true
        }
        if (updated) com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return updated
    }

    suspend fun deleteIncome(income: Income) {
        database.withTransaction {
            require(accountingDao.getProductReturnsForSale(income.id).isEmpty()) {
                "A sale with recorded returns cannot be deleted; preserve its return audit trail"
            }
            val persisted = accountingDao.getIncomeById(income.id) ?: return@withTransaction
            accountingDao.deleteIncome(persisted)
            financialStatusManager.adjustAssetBalanceStrict(persisted.accountId, -persisted.amount)
            businessManager.adjustStockForSale(persisted, -1.0)
        }
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
    }

    // Expense
    fun getAllExpenses(): Flow<List<Expense>> {
        return accountingDao.getAllExpenses()
    }
    
    suspend fun getAllExpensesList(): List<Expense> {
        return accountingDao.getAllExpensesList()
    }
    
    suspend fun getTotalExpense(): Double {
        return accountingDao.getTotalExpense() ?: 0.0
    }

    suspend fun getExpenseTotalForAccount(accountId: Long): Double {
        return accountingDao.getExpenseTotalForAccount(accountId) ?: 0.0
    }

    suspend fun assignUnlinkedExpensesToAccount(accountId: Long) {
        accountingDao.assignUnlinkedExpensesToAccount(accountId)
    }
    
    suspend fun addExpense(
        expense: Expense,
        useDefaultAccount: Boolean = true
    ): Long {
        val linkedAccountId = expense.accountId ?: if (useDefaultAccount) {
            database.financialStatusDao()
                .getAssetsByPurposeList(AccountPurpose.DAILY_SPENDING)
                .firstOrNull()
                ?.id
        } else {
            null
        }
        val toSave = expense.copy(accountId = linkedAccountId)
        val id = accountingDao.insertExpense(toSave)
        financialStatusManager.adjustAssetBalance(linkedAccountId, -toSave.amount)
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        checkForUnusualExpense(expense, id)
        return id
    }

    /** Best-effort, local-only anomaly check: fires a single notification the moment a
     *  newly-added expense is far above what's typical for its own category this
     *  financial period, so the user finds out immediately instead of only if they
     *  happen to ask the assistant "هزینه غیرعادی؟" (see AssistantViewModel for that
     *  on-demand version, which this reuses the same >2x-average rule as). Needs at
     *  least [MIN_SAMPLES_FOR_ANOMALY] *other* same-category expenses this period before
     *  it will flag anything - too little history makes "average" meaningless and would
     *  otherwise nag on literally the first purchase in any new category. Never throws:
     *  this must never block or fail the actual expense save above it. */
    private suspend fun checkForUnusualExpense(expense: Expense, insertedId: Long) {
        if (expense.category.isBlank() || expense.amount <= 0.0) return
        try {
            val prefs = com.maliar.pro.utils.PreferencesManager(appContext)
            if (!prefs.isFinancialInsightsEnabled()) return
            val start = getFinancialPeriodStartMillis()
            val sameCategoryBefore = accountingDao.getAllExpensesList()
                .filter { it.category == expense.category && it.date >= start && it.id != insertedId }
            if (sameCategoryBefore.size < MIN_SAMPLES_FOR_ANOMALY) return
            val average = sameCategoryBefore.map { it.amount }.average()
            if (average <= 0.0 || expense.amount < average * ANOMALY_MULTIPLIER) return
            val amountText = com.maliar.pro.utils.CurrencyFormatter.format(expense.amount)
            val label = expense.description.ifBlank { expense.category }
            com.maliar.pro.utils.NotificationHelper.notifyFinancialInsight(
                appContext,
                "هزینه «$label» به مبلغ $amountText بیش از دو برابر میانگین هزینه‌های «${expense.category}» در این دوره است و می‌تواند غیرعادی باشد."
            )
        } catch (e: Exception) {
            // Best-effort feature; never let a notification failure affect the save above.
        }
    }

    companion object {
        private const val MIN_SAMPLES_FOR_ANOMALY = 3
        private const val ANOMALY_MULTIPLIER = 2.0
    }
    
    suspend fun updateExpense(expense: Expense) {
        val previous = accountingDao.getExpenseById(expense.id)
        if (previous != null) {
            // Same reverse-then-reapply pattern as updateIncome: undo the old amount's
            // effect on its old account first, then apply the new amount to the (possibly
            // different) new account.
            financialStatusManager.adjustAssetBalance(previous.accountId, previous.amount)
        }
        accountingDao.updateExpense(expense)
        financialStatusManager.adjustAssetBalance(expense.accountId, -expense.amount)
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
    }
    
    /** Atomic compare-and-update for assistant previews; prevents overwriting a newer edit. */
    suspend fun updateExpenseIfUnchanged(
        expense: Expense,
        expectedAmount: Double,
        expectedDescription: String,
        expectedDate: Long
    ): Boolean {
        val updated = database.withTransaction {
            val previous = accountingDao.getExpenseById(expense.id) ?: return@withTransaction false
            if (previous.amount != expectedAmount ||
                previous.description != expectedDescription ||
                previous.date != expectedDate
            ) return@withTransaction false

            financialStatusManager.adjustAssetBalance(previous.accountId, previous.amount)
            accountingDao.updateExpense(expense)
            financialStatusManager.adjustAssetBalance(expense.accountId, -expense.amount)
            true
        }
        if (updated) com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
        return updated
    }

    suspend fun deleteExpense(expense: Expense) {
        accountingDao.deleteExpense(expense)
        financialStatusManager.adjustAssetBalance(expense.accountId, expense.amount)
        com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(appContext)
    }
    
    // Check
    fun getAllChecks(): Flow<List<Check>> {
        return accountingDao.getAllChecks()
    }
    
    suspend fun getAllChecksList(): List<Check> {
        return accountingDao.getAllChecksList()
    }
    
    suspend fun getUncashedChecks(): List<Check> {
        return accountingDao.getUncashedChecks()
    }
    
    suspend fun getDueChecks(timestamp: Long = System.currentTimeMillis()): List<Check> {
        return accountingDao.getDueChecks(timestamp)
    }
    
    suspend fun addCheck(check: Check): Long {
        return accountingDao.insertCheck(check)
    }
    
    suspend fun updateCheck(check: Check) {
        accountingDao.updateCheck(check)
    }
    
    suspend fun deleteCheck(check: Check) {
        accountingDao.deleteCheck(check)
    }
    
    // Installment
    fun getAllInstallments(): Flow<List<Installment>> {
        return accountingDao.getAllInstallments()
    }
    
    suspend fun getAllInstallmentsList(): List<Installment> {
        return accountingDao.getAllInstallmentsList()
    }
    
    suspend fun getActiveInstallments(): List<Installment> {
        return accountingDao.getActiveInstallments()
    }
    
    suspend fun addInstallment(installment: Installment): Long {
        return accountingDao.insertInstallment(installment)
    }
    
    suspend fun updateInstallment(installment: Installment) {
        accountingDao.updateInstallment(installment)
    }
    
    suspend fun deleteInstallment(installment: Installment) {
        accountingDao.deleteInstallment(installment)
    }

    /** Marks one more occurrence of [installment] as paid: records a real [Expense]
     *  (so it shows up in reports/history exactly like any other spending, and - via
     *  [addExpense] - automatically deducts it from [installment.accountId] when one is
     *  set) and advances [Installment.paidInstallments]. No-ops and returns null if the
     *  installment is already fully paid, mirroring PeriodicPaymentManager.markPaid's
     *  duplicate-guard. */
    suspend fun payInstallment(installment: Installment): Installment? {
        if (installment.paidInstallments >= installment.totalInstallments) return null
        addExpense(
            Expense(
                category = "اقساط",
                amount = installment.installmentAmount,
                description = "قسط: ${installment.title}",
                date = System.currentTimeMillis(),
                accountId = installment.accountId
            )
        )
        val updated = installment.copy(
            paidInstallments = installment.paidInstallments + 1,
            lastPaymentDate = System.currentTimeMillis()
        )
        accountingDao.updateInstallment(updated)
        return updated
    }
    
    // Balance
    /** "تراز کل" - scoped to the current Jalali year (1 Farvardin onward), per the person's
     *  request, rather than the app's entire lifetime. Used by both the accounting
     *  dashboard's headline figure and the home-screen widget, so the two always agree. */
    suspend fun getBalance(): Double {
        val yearStart = com.maliar.pro.utils.PersianCalendarHelper.run {
            val (year, _, _) = getCurrentJalaliDate()
            jalaliToGregorianMillis(year, 1, 1)
        }
        val yearlyIncome = accountingDao.getMonthlyIncome(yearStart) ?: 0.0
        val yearlyExpense = accountingDao.getMonthlyExpense(yearStart) ?: 0.0
        return yearlyIncome - yearlyExpense
    }

    suspend fun getMonthlyIncome(): Double {
        val start = getFinancialPeriodStartMillis()
        return accountingDao.getMonthlyIncome(start) ?: 0.0
    }

    suspend fun getMonthlyExpense(): Double {
        val start = getFinancialPeriodStartMillis()
        return accountingDao.getMonthlyExpense(start) ?: 0.0
    }

    /** "تراز دوره" - period income minus period expense, using the same
     *  getFinancialPeriodStartMillis() boundary (the person's custom period-start-day
     *  from Profile) as AccountingViewModel.monthlyBalance on the accounting dashboard,
     *  so this and that screen always agree. Deliberately separate from getBalance()
     *  above ("تراز کل"), which is scoped to the whole Jalali year on purpose and
     *  shouldn't change just because the person picks a different period-start-day. */
    suspend fun getPeriodBalance(): Double = getMonthlyIncome() - getMonthlyExpense()

    /** A blank/zero cost on a named product means "use recorded stock cost"; a typed
     * value remains authoritative for old inventory or special cases. */
    private suspend fun resolveSaleCost(income: Income): Income {
        if (!income.isProductSale || income.productName.isBlank() || income.costOfGoods > 0) return income
        val stockCost = businessManager.inventoryCost(income.productName, income.productQuantity)
        return if (stockCost > 0) income.copy(costOfGoods = stockCost) else income
    }

    /** Epoch millis for the start of the *current* financial period, based on the
     *  period-start-day the user picked in the Profile tab (defaults to the 1st of the
     *  Jalali month when unset). Plain synchronous SharedPreferences + calendar math, so
     *  it's safe to call from reactive (non-suspend) Flow.map transforms too - see
     *  AccountingViewModel.isThisPeriod(). */
    fun getFinancialPeriodStartMillis(): Long {
        val periodStartDay = com.maliar.pro.utils.PreferencesManager(appContext).getFinancialPeriodStartDay()
        return com.maliar.pro.utils.PersianCalendarHelper.currentFinancialPeriodStartMillis(periodStartDay)
    }
}
