package com.maliar.pro.database

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class InventoryAdjustmentCalculatorTest {
    @Test
    fun increaseStock() {
        assertEquals(8.0, InventoryAdjustmentCalculator.apply(5.0, 3.0), 0.0)
    }

    @Test
    fun reduceStockToZero() {
        assertEquals(0.0, InventoryAdjustmentCalculator.apply(3.0, -3.0), 0.0)
    }

    @Test
    fun rejectNegativeResult() {
        assertThrows(IllegalArgumentException::class.java) {
            InventoryAdjustmentCalculator.apply(2.0, -3.0)
        }
    }

    @Test
    fun rejectZeroAndNonFiniteDeltas() {
        listOf(0.0, -0.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { delta ->
            assertThrows(IllegalArgumentException::class.java) {
                InventoryAdjustmentCalculator.apply(2.0, delta)
            }
        }
    }

    @Test
    fun rejectInvalidStartingStock() {
        listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY).forEach { stock ->
            assertThrows(IllegalArgumentException::class.java) {
                InventoryAdjustmentCalculator.apply(stock, 1.0)
            }
        }
    }
}
