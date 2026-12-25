package com.maliar.pro.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class CalculatorEngineTest {
    @Test fun basicArithmeticUsesDecimalPrecision() {
        assertEquals(BigDecimal("12.5"), CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("2.5"), CalculatorEngine.Operation.ADD))
        assertEquals(BigDecimal("7.5"), CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("2.5"), CalculatorEngine.Operation.SUBTRACT))
        assertEquals(BigDecimal("25.0"), CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("2.5"), CalculatorEngine.Operation.MULTIPLY))
    }

    @Test fun divisionAndPercentOperationsWork() {
        assertEquals(BigDecimal("3.33333333"), CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("3"), CalculatorEngine.Operation.DIVIDE))
        assertEquals(BigDecimal("250"), CalculatorEngine.calculate(BigDecimal("1000"), BigDecimal("25"), CalculatorEngine.Operation.PERCENT_OF))
        assertEquals(BigDecimal("750"), CalculatorEngine.calculate(BigDecimal("1000"), BigDecimal("25"), CalculatorEngine.Operation.DISCOUNT))
    }

    @Test fun arabicIndicDecimalSeparatorIsParsed() {
        assertEquals(BigDecimal("12.75"), CalculatorEngine.parseAmount("١٢٫٧٥"))
    }

    @Test fun divisionByZeroIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            CalculatorEngine.calculate(BigDecimal("5"), BigDecimal.ZERO, CalculatorEngine.Operation.DIVIDE)
        }
    }

    @Test fun PersianDigitsAndSeparatorsAreParsed() {
        assertEquals(BigDecimal("12345.5"), CalculatorEngine.parseAmount("۱۲٬۳۴۵٫۵"))
    }
}
