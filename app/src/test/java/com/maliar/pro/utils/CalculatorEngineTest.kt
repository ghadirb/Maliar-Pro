package com.maliar.pro.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import java.math.BigDecimal

class CalculatorEngineTest {
    private fun assertDecimalEquals(expected: String, actual: BigDecimal) {
        assertEquals(0, BigDecimal(expected).compareTo(actual))
    }

    @Test fun basicArithmeticUsesDecimalPrecision() {
        assertDecimalEquals("12.5", CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("2.5"), CalculatorEngine.Operation.ADD))
        assertDecimalEquals("7.5", CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("2.5"), CalculatorEngine.Operation.SUBTRACT))
        assertDecimalEquals("25", CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("2.5"), CalculatorEngine.Operation.MULTIPLY))
    }

    @Test fun divisionAndPercentOperationsWork() {
        assertDecimalEquals("3.33333333", CalculatorEngine.calculate(BigDecimal("10"), BigDecimal("3"), CalculatorEngine.Operation.DIVIDE))
        assertDecimalEquals("250", CalculatorEngine.calculate(BigDecimal("1000"), BigDecimal("25"), CalculatorEngine.Operation.PERCENT_OF))
        assertDecimalEquals("750", CalculatorEngine.calculate(BigDecimal("1000"), BigDecimal("25"), CalculatorEngine.Operation.DISCOUNT))
    }

    @Test fun arabicIndicDecimalSeparatorIsParsed() {
        assertEquals(BigDecimal("12.75"), CalculatorEngine.parseAmount("١٢٫٧٥"))
    }

    @Test fun divisionByZeroIsRejected() {
        assertThrows(IllegalArgumentException::class.java) {
            CalculatorEngine.calculate(BigDecimal("5"), BigDecimal.ZERO, CalculatorEngine.Operation.DIVIDE)
        }
        assertThrows(IllegalArgumentException::class.java) {
            CalculatorEngine.evaluateExpression("12 / 0")
        }
    }

    @Test fun persianDigitsAndSeparatorsAreParsed() {
        assertEquals(BigDecimal("12345.5"), CalculatorEngine.parseAmount("۱۲٬۳۴۵٫۵"))
        assertDecimalEquals("15", CalculatorEngine.evaluateExpression("۷ + ۸"))
    }

    @Test fun multipleNumbersAndOperatorPrecedenceWork() {
        assertDecimalEquals("15", CalculatorEngine.evaluateExpression("2 + 3 + 4 + 6"))
        assertDecimalEquals("20", CalculatorEngine.evaluateExpression("2 + 3 * 6"))
        assertDecimalEquals("14", CalculatorEngine.evaluateExpression("(2 + 5) * 2"))
        assertDecimalEquals("-3", CalculatorEngine.evaluateExpression("5 - 2 * 4"))
    }

    @Test fun percentageMatchesEverydayCalculatorBehavior() {
        assertDecimalEquals("220", CalculatorEngine.evaluateExpression("200 + 10%"))
        assertDecimalEquals("180", CalculatorEngine.evaluateExpression("200 - 10%"))
        assertDecimalEquals("20", CalculatorEngine.evaluateExpression("200 * 10%"))
        assertDecimalEquals("2000", CalculatorEngine.evaluateExpression("200 / 10%"))
    }
}