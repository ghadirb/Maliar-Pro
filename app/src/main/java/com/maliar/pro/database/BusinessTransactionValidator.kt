package com.maliar.pro.database

/** Validation shared by business-ledger writes before any cash or inventory side effect. */
object BusinessTransactionValidator {
    fun validate(item: BusinessTransaction) {
        require(item.amount.isFinite() && item.amount > 0.0) {
            "Transaction amount must be finite and positive"
        }
        when (item.type) {
            BusinessTransactionType.PRODUCT_PURCHASE -> {
                require(item.productName.isNotBlank()) { "Product name is required for a purchase" }
                require(item.quantity.isFinite() && item.quantity > 0.0) {
                    "Purchase quantity must be finite and positive"
                }
                require(item.unitCost.isFinite() && item.unitCost > 0.0) {
                    "Purchase unit cost must be finite and positive"
                }
            }
            else -> Unit
        }
    }
}
