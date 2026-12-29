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
    /** Insert a default row only when absent; IGNORE is supported by older SQLite versions. */
    @Insert(onConflict = OnConflictStrategy.IGNORE) suspend fun insertInventoryIfAbsent(item: ProductInventory): Long
    /** Update stock columns only, preserving minimumStock even during concurrent threshold edits. */
    @Query("UPDATE product_inventory SET quantity = :quantity, averageUnitCost = :averageUnitCost, updatedAt = :updatedAt WHERE name = :name")
    suspend fun updateStockPreservingMinimumStock(name: String, quantity: Double, averageUnitCost: Double, updatedAt: Long = System.currentTimeMillis())
    @Query("UPDATE product_inventory SET minimumStock = :minimumStock, updatedAt = :updatedAt WHERE name = :name")
    suspend fun updateMinimumStock(name: String, minimumStock: Double, updatedAt: Long = System.currentTimeMillis())

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertInventoryAdjustment(item: InventoryAdjustment): Long

    @Query("SELECT * FROM inventory_adjustments WHERE productName = :productName ORDER BY createdAt DESC, id DESC")
    suspend fun getInventoryAdjustments(productName: String): List<InventoryAdjustment>

    @Query("SELECT * FROM inventory_adjustments ORDER BY createdAt DESC, id DESC LIMIT :limit")
    suspend fun getRecentInventoryAdjustments(limit: Int): List<InventoryAdjustment>
}
