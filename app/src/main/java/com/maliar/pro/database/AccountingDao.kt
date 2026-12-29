package com.maliar.pro.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountingDao {
    
    // Income
    @Query("SELECT * FROM incomes ORDER BY date DESC")
    fun getAllIncomes(): Flow<List<Income>>
    
    @Query("SELECT * FROM incomes ORDER BY date DESC")
    suspend fun getAllIncomesList(): List<Income>
    
    @Query("SELECT COALESCE(SUM(amount), 0) - COALESCE((SELECT SUM(revenueReversed) FROM product_returns), 0) FROM incomes")
    suspend fun getTotalIncome(): Double?

    @Query("SELECT * FROM incomes WHERE id = :id LIMIT 1")
    suspend fun getIncomeById(id: Long): Income?

    @Query("SELECT * FROM product_returns WHERE saleIncomeId = :saleIncomeId ORDER BY date ASC, id ASC")
    suspend fun getProductReturnsForSale(saleIncomeId: Long): List<ProductReturn>

    @Query("SELECT * FROM product_returns ORDER BY date DESC, id DESC")
    suspend fun getAllProductReturnsList(): List<ProductReturn>

    @Query("SELECT * FROM product_returns ORDER BY date DESC, id DESC")
    fun getAllProductReturns(): Flow<List<ProductReturn>>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertProductReturn(item: ProductReturn): Long

    @Query("SELECT COALESCE(SUM(amount), 0) - COALESCE((SELECT SUM(revenueReversed) FROM product_returns WHERE date >= :startDate), 0) FROM incomes WHERE date >= :startDate")
    suspend fun getMonthlyIncome(startDate: Long): Double?

    // Revenue keeps the real sale amount. Profit excludes product sales whose cost is
    // unknown instead of incorrectly treating their full revenue as profit; service income
    // still has a zero cost and is counted in full. Returns reverse revenue and known cost
    // only for the linked original sale.
    @Query("SELECT COALESCE(SUM(CASE WHEN isProductSale = 1 AND costOfGoods <= 0 THEN 0 ELSE amount - costOfGoods END), 0) - COALESCE((SELECT SUM(CASE WHEN i.costOfGoods > 0 THEN p.revenueReversed - p.costOfGoodsReversed ELSE 0 END) FROM product_returns p INNER JOIN incomes i ON i.id = p.saleIncomeId WHERE p.date >= :startDate), 0) FROM incomes WHERE date >= :startDate")
    suspend fun getMonthlyProfit(startDate: Long): Double?

    @Query("SELECT COALESCE(SUM(CASE WHEN isProductSale = 1 AND costOfGoods <= 0 THEN 0 ELSE amount - costOfGoods END), 0) - COALESCE((SELECT SUM(CASE WHEN i.costOfGoods > 0 THEN p.revenueReversed - p.costOfGoodsReversed ELSE 0 END) FROM product_returns p INNER JOIN incomes i ON i.id = p.saleIncomeId), 0) FROM incomes")
    suspend fun getTotalProfit(): Double?

    @Query("SELECT COALESCE(SUM(costOfGoods), 0) - COALESCE((SELECT SUM(costOfGoodsReversed) FROM product_returns WHERE date >= :startDate), 0) FROM incomes WHERE date >= :startDate AND isProductSale = 1")
    suspend fun getMonthlyCostOfGoods(startDate: Long): Double?

    @Query("SELECT COALESCE(SUM(amount), 0) - COALESCE((SELECT SUM(revenueReversed) FROM product_returns WHERE date >= :startDate), 0) FROM incomes WHERE date >= :startDate AND isProductSale = 1")
    suspend fun getMonthlyProductSales(startDate: Long): Double?
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertIncome(income: Income): Long
    
    @Update
    suspend fun updateIncome(income: Income)
    
    @Delete
    suspend fun deleteIncome(income: Income)
    
    @Query("DELETE FROM incomes WHERE id = :id")
    suspend fun deleteIncomeById(id: Long)
    
    // Expense
    @Query("SELECT * FROM expenses ORDER BY date DESC")
    fun getAllExpenses(): Flow<List<Expense>>
    
    @Query("SELECT * FROM expenses ORDER BY date DESC")
    suspend fun getAllExpensesList(): List<Expense>
    
    @Query("SELECT SUM(amount) FROM expenses")
    suspend fun getTotalExpense(): Double?

    @Query("SELECT * FROM expenses WHERE id = :id LIMIT 1")
    suspend fun getExpenseById(id: Long): Expense?

    @Query("SELECT SUM(amount) FROM expenses WHERE date >= :startDate")
    suspend fun getMonthlyExpense(startDate: Long): Double?

    @Query("SELECT SUM(amount) FROM expenses WHERE accountId = :accountId")
    suspend fun getExpenseTotalForAccount(accountId: Long): Double?

    @Query("UPDATE expenses SET accountId = :accountId WHERE accountId IS NULL")
    suspend fun assignUnlinkedExpensesToAccount(accountId: Long)
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertExpense(expense: Expense): Long
    
    @Update
    suspend fun updateExpense(expense: Expense)
    
    @Delete
    suspend fun deleteExpense(expense: Expense)
    
    @Query("DELETE FROM expenses WHERE id = :id")
    suspend fun deleteExpenseById(id: Long)
    
    // Check
    @Query("SELECT * FROM checks ORDER BY dueDate ASC")
    fun getAllChecks(): Flow<List<Check>>
    
    @Query("SELECT * FROM checks ORDER BY dueDate ASC")
    suspend fun getAllChecksList(): List<Check>
    
    @Query("SELECT * FROM checks WHERE isCashed = 0")
    suspend fun getUncashedChecks(): List<Check>
    
    @Query("SELECT * FROM checks WHERE dueDate <= :timestamp AND isCashed = 0")
    suspend fun getDueChecks(timestamp: Long): List<Check>
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCheck(check: Check): Long
    
    @Update
    suspend fun updateCheck(check: Check)
    
    @Delete
    suspend fun deleteCheck(check: Check)
    
    @Query("DELETE FROM checks WHERE id = :id")
    suspend fun deleteCheckById(id: Long)
    
    // Installment
    @Query("SELECT * FROM installments ORDER BY startDate DESC")
    fun getAllInstallments(): Flow<List<Installment>>
    
    @Query("SELECT * FROM installments ORDER BY startDate DESC")
    suspend fun getAllInstallmentsList(): List<Installment>
    
    @Query("SELECT * FROM installments WHERE paidInstallments < totalInstallments")
    suspend fun getActiveInstallments(): List<Installment>
    
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertInstallment(installment: Installment): Long
    
    @Update
    suspend fun updateInstallment(installment: Installment)
    
    @Delete
    suspend fun deleteInstallment(installment: Installment)
    
    @Query("DELETE FROM installments WHERE id = :id")
    suspend fun deleteInstallmentById(id: Long)
}
