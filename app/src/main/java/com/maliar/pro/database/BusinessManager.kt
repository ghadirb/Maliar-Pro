package com.maliar.pro.database

import android.content.Context
import androidx.room.withTransaction
import kotlinx.coroutines.flow.Flow

/** Coordinates stock with cash movements. Purchases are inventory assets, never expenses. */
class BusinessManager(context: Context) {
    private val appContext = context.applicationContext
    private val database = AppDatabase.getDatabase(appContext)
    private val dao = database.businessDao()
    private val accounts = FinancialStatusManager(appContext)

    fun getInventory(): Flow<List<ProductInventory>> = dao.getInventory()
    fun getTransactions(): Flow<List<BusinessTransaction>> = dao.getAllTransactions()

    suspend fun getInventoryAdjustmentHistory(productName: String): List<InventoryAdjustment> =
        dao.getInventoryAdjustments(productName.trim())

    suspend fun getRecentInventoryAdjustments(limit: Int = 30): List<InventoryAdjustment> =
        dao.getRecentInventoryAdjustments(limit.coerceIn(1, 200))

    /** Applies a manual stock correction and writes its audit record in the same DB transaction. */
    suspend fun adjustStockManually(name: String, quantityDelta: Double, reason: String) {
        val normalizedName = name.trim()
        val normalizedReason = reason.trim()
        require(normalizedName.isNotEmpty()) { "Product name is required" }
        require(quantityDelta.isFinite() && quantityDelta != 0.0) { "A finite, non-zero quantity change is required" }
        require(normalizedReason.isNotEmpty()) { "Adjustment reason is required" }
        database.withTransaction {
            val current = dao.getInventoryItem(normalizedName) ?: ProductInventory(normalizedName)
            val newQuantity = InventoryAdjustmentCalculator.apply(current.quantity, quantityDelta)
            dao.insertInventoryIfAbsent(ProductInventory(normalizedName))
            dao.updateStockPreservingMinimumStock(
                normalizedName, newQuantity, current.averageUnitCost, System.currentTimeMillis()
            )
            dao.insertInventoryAdjustment(
                InventoryAdjustment(
                    productName = normalizedName,
                    quantityDelta = quantityDelta,
                    reason = normalizedReason
                )
            )
        }
    }

    /**
     * Assistant-only compare-and-adjust: abort if stock changed after the user saw the
     * preview. The quantity update and audit row are committed atomically.
     */
    suspend fun adjustStockManuallyIfUnchanged(
        name: String,
        expectedQuantity: Double,
        quantityDelta: Double,
        reason: String
    ): Boolean {
        val normalizedName = name.trim()
        val normalizedReason = reason.trim()
        require(normalizedName.isNotEmpty()) { "Product name is required" }
        require(expectedQuantity.isFinite() && expectedQuantity >= 0.0) { "Expected stock must be non-negative" }
        require(quantityDelta.isFinite() && quantityDelta != 0.0) { "A finite, non-zero quantity change is required" }
        require(normalizedReason.isNotEmpty()) { "Adjustment reason is required" }
        return database.withTransaction {
            val current = dao.getInventoryItem(normalizedName)
            val currentQuantity = current?.quantity ?: 0.0
            if (currentQuantity != expectedQuantity) return@withTransaction false
            val newQuantity = InventoryAdjustmentCalculator.apply(currentQuantity, quantityDelta)
            dao.insertInventoryIfAbsent(ProductInventory(normalizedName))
            dao.updateStockPreservingMinimumStock(
                normalizedName, newQuantity, current?.averageUnitCost ?: 0.0, System.currentTimeMillis()
            )
            dao.insertInventoryAdjustment(
                InventoryAdjustment(productName = normalizedName, quantityDelta = quantityDelta, reason = normalizedReason)
            )
            true
        }
    }

    /** Zero disables the low-stock alert; negative values are rejected. */
    suspend fun setMinimumStock(name: String, minimumStock: Double) {
        require(minimumStock >= 0.0 && minimumStock.isFinite()) { "Minimum stock must be a finite non-negative number" }
        val normalizedName = name.trim()
        require(normalizedName.isNotEmpty()) { "Product name is required" }
        // Update only the threshold column: a concurrent sale/purchase must not be
        // overwritten by a stale quantity or average-cost snapshot.
        dao.updateMinimumStock(normalizedName, minimumStock, System.currentTimeMillis())
    }
    /** Ensures a row exists, then updates only stock fields; avoids SQLite UPSERT syntax unavailable on older Android. */
    private suspend fun saveStockPreservingMinimumStock(name: String, quantity: Double, averageUnitCost: Double) {
        dao.insertInventoryIfAbsent(ProductInventory(name))
        dao.updateStockPreservingMinimumStock(name, quantity, averageUnitCost, System.currentTimeMillis())
    }

    suspend fun inventoryCost(name: String, quantity: Double): Double =
        (dao.getInventoryItem(name.trim())?.averageUnitCost ?: 0.0) * quantity

    suspend fun add(item: BusinessTransaction): Long {
        BusinessTransactionValidator.validate(item)
        val id = database.withTransaction {
            val insertedId = dao.insertTransaction(item)
            apply(item, 1.0)
            reconcileInventory(item.productName)
            insertedId
        }
        // Catalog enrichment is best-effort and stays outside the accounting transaction.
        syncProductPricing(item)
        return id
    }

    suspend fun update(item: BusinessTransaction) {
        BusinessTransactionValidator.validate(item)
        val shouldSyncProduct = database.withTransaction {
            val previous = dao.getTransaction(item.id) ?: return@withTransaction false
            apply(previous, -1.0)
            dao.updateTransaction(item)
            apply(item, 1.0)
            reconcileInventory(previous.productName)
            reconcileInventory(item.productName)
            item.type == BusinessTransactionType.PRODUCT_PURCHASE
        }
        if (shouldSyncProduct) syncProductPricing(item)
    }

    suspend fun delete(item: BusinessTransaction) {
        database.withTransaction {
            val persisted = dao.getTransaction(item.id) ?: return@withTransaction
            dao.deleteTransaction(persisted)
            apply(persisted, -1.0)
            reconcileInventory(persisted.productName)
        }
    }

    private suspend fun apply(item: BusinessTransaction, direction: Double) {
        when (item.type) {
            BusinessTransactionType.PRODUCT_PURCHASE -> {
                accounts.adjustAssetBalanceStrict(item.fromAccountId, -item.amount * direction)
                val name = item.productName.trim()
                if (name.isNotEmpty()) {
                    val old = dao.getInventoryItem(name) ?: ProductInventory(name)
                    val delta = item.quantity * direction
                    val newQuantity = old.quantity + delta
                    val newCost = if (direction > 0 && newQuantity > 0) {
                        ((old.quantity * old.averageUnitCost) + (item.quantity * item.unitCost)) / newQuantity
                    } else old.averageUnitCost
                    saveStockPreservingMinimumStock(name, newQuantity, newCost)
                }
            }
            BusinessTransactionType.TRANSFER -> {
                accounts.adjustAssetBalanceStrict(item.fromAccountId, -item.amount * direction)
                accounts.adjustAssetBalanceStrict(item.toAccountId, item.amount * direction)
            }
            BusinessTransactionType.OWNER_DRAW -> accounts.adjustAssetBalanceStrict(item.fromAccountId, -item.amount * direction)
            BusinessTransactionType.CAPITAL_INJECTION -> accounts.adjustAssetBalanceStrict(item.toAccountId, item.amount * direction)
            BusinessTransactionType.BANK_FEE -> accounts.adjustAssetBalanceStrict(item.fromAccountId, -item.amount * direction)
        }
    }

    /** A product bought in accounting becomes visible in «قیمت کالاها» automatically.
     * Purchase history stays in the accounting ledger, which is the source of truth. */
    private suspend fun syncProductPricing(item: BusinessTransaction) {
        if (item.type == BusinessTransactionType.PRODUCT_PURCHASE && item.productName.isNotBlank()) {
            MarketAssistantManager(appContext).ensureProduct(item.productName)
        }
    }

    /** Re-derives quantity and weighted cost from the immutable purchase history after
     * edit/delete; this avoids a drifting average cost when an old purchase is corrected. */
    private suspend fun reconcileInventory(rawName: String) {
        val name = rawName.trim()
        if (name.isBlank()) return
        val purchases = dao.getAllTransactionsList().filter {
            it.type == BusinessTransactionType.PRODUCT_PURCHASE && it.productName.trim() == name
        }
        val purchasedQuantity = purchases.sumOf { it.quantity }
        val purchasedValue = purchases.sumOf { it.quantity * it.unitCost }
        val returnRows = database.accountingDao().getAllProductReturnsList().filter { returned ->
            val originalSale = database.accountingDao().getIncomeById(returned.saleIncomeId)
            originalSale?.productName?.trim() == name && returned.costOfGoodsReversed > 0.0
        }
        val returnedQuantity = returnRows.sumOf { it.quantity }
        val returnedCost = returnRows.sumOf { it.costOfGoodsReversed }
        val costedQuantity = purchasedQuantity + returnedQuantity
        val current = dao.getInventoryItem(name) ?: ProductInventory(name)
        // Keep sale-reduced stock quantity; recompute weighted cost from purchases and
        // returned units with a known original cost basis.
        val average = if (costedQuantity > 0.0) (purchasedValue + returnedCost) / costedQuantity else 0.0
        saveStockPreservingMinimumStock(name, current.quantity, average)
    }

    suspend fun adjustStockForSale(income: Income, direction: Double) {
        if (!income.isProductSale || income.productName.isBlank()) return
        val name = income.productName.trim()
        val old = dao.getInventoryItem(name) ?: ProductInventory(name)
        saveStockPreservingMinimumStock(name, old.quantity - income.productQuantity * direction, old.averageUnitCost)
    }

    /** Restores returned units and their original cost basis without changing the sale record. */
    suspend fun adjustStockForReturn(sale: Income, returnedQuantity: Double, returnedCost: Double) {
        require(sale.isProductSale && sale.productName.isNotBlank()) { "A named product sale is required" }
        require(returnedQuantity.isFinite() && returnedQuantity > 0.0) { "Returned quantity must be positive" }
        require(returnedCost.isFinite() && returnedCost >= 0.0) { "Returned cost must be non-negative" }
        val name = sale.productName.trim()
        val old = dao.getInventoryItem(name) ?: ProductInventory(name)
        val newQuantity = old.quantity + returnedQuantity
        val newAverageCost = when {
            returnedCost <= 0.0 -> old.averageUnitCost
            newQuantity <= 0.0 -> old.averageUnitCost
            old.quantity <= 0.0 -> returnedCost / returnedQuantity
            old.averageUnitCost <= 0.0 -> 0.0
            else -> ((old.quantity * old.averageUnitCost) + returnedCost) / newQuantity
        }
        saveStockPreservingMinimumStock(name, newQuantity, newAverageCost)
    }
}
