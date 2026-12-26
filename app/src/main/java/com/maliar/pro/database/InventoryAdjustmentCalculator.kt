package com.maliar.pro.database

/** Pure validation for applying a manual inventory quantity delta. */
internal object InventoryAdjustmentCalculator {
    fun apply(currentQuantity: Double, quantityDelta: Double): Double {
        require(currentQuantity.isFinite() && currentQuantity >= 0.0) { "Current stock must be finite and non-negative" }
        require(quantityDelta.isFinite() && quantityDelta != 0.0) { "A finite, non-zero quantity change is required" }
        val result = currentQuantity + quantityDelta
        require(result.isFinite() && result >= 0.0) { "Stock cannot become negative" }
        return result
    }
}
