package com.maliar.pro.database

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface BusinessDao {
    @Query("SELECT * FROM business_transactions ORDER BY date DESC")
    fun getAllTransactions(): Flow<List<BusinessTransaction>>
    @Query("SELECT * FROM business_transactions ORDER BY date DESC")
    suspend fun getAllTransactionsList(): List<BusinessTransaction>
    @Query("SELECT * FROM business_transactions WHERE id = :id LIMIT 1")
    suspend fun getTransaction(id: Long): BusinessTransaction?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun insertTransaction(item: BusinessTransaction): Long
    @Update suspend fun updateTransaction(item: BusinessTransaction)
    @Delete suspend fun deleteTransaction(item: BusinessTransaction)

    @Query("SELECT * FROM product_inventory ORDER BY name COLLATE NOCASE")
    fun getInventory(): Flow<List<ProductInventory>>
    @Query("SELECT * FROM product_inventory WHERE name = :name LIMIT 1")
    suspend fun getInventoryItem(name: String): ProductInventory?
    @Insert(onConflict = OnConflictStrategy.REPLACE) suspend fun upsertInventory(item: ProductInventory)
    /** Updates stock fields on conflict while preserving the user-configured alert threshold. */
    @Query("INSERT INTO product_inventory (name, quantity, averageUnitCost, minimumStock, updatedAt) VALUES (:name, :quantity, :averageUnitCost, 0.0, :updatedAt) ON CONFLICT(name) DO UPDATE SET quantity = excluded.quantity, averageUnitCost = excluded.averageUnitCost, updatedAt = excluded.updatedAt")
    suspend fun upsertStockPreservingMinimumStock(name: String, quantity: Double, averageUnitCost: Double, updatedAt: Long = System.currentTimeMillis())
    @Query("UPDATE product_inventory SET minimumStock = :minimumStock, updatedAt = :updatedAt WHERE name = :name")
    suspend fun updateMinimumStock(name: String, minimumStock: Double, updatedAt: Long = System.currentTimeMillis())
}
