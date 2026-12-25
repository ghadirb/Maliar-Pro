package com.maliar.pro.utils

import java.math.BigDecimal
import java.math.RoundingMode

/** Decimal calculator operations used by the in-app tool. */
object CalculatorEngine {
    enum class Operation { ADD, SUBTRACT, MULTIPLY, DIVIDE, PERCENT_OF, DISCOUNT }

    fun calculate(first: BigDecimal, second: BigDecimal, operation: Operation): BigDecimal =
        when (operation) {
            Operation.ADD -> first.add(second)
            Operation.SUBTRACT -> first.subtract(second)
            Operation.MULTIPLY -> first.multiply(second)
            Operation.DIVIDE -> {
                require(second.compareTo(BigDecimal.ZERO) != 0) { "تقسیم بر صفر مجاز نیست" }
                first.divide(second, 8, RoundingMode.HALF_UP).stripTrailingZeros()
            }
            Operation.PERCENT_OF -> first.multiply(second).divide(BigDecimal("100"), 8, RoundingMode.HALF_UP).stripTrailingZeros()
            Operation.DISCOUNT -> first.subtract(first.multiply(second).divide(BigDecimal("100"), 8, RoundingMode.HALF_UP)).stripTrailingZeros()
        }

    fun parseAmount(raw: String): BigDecimal {
        val normalized = raw.trim()
            .replace("۰", "0").replace("۱", "1").replace("۲", "2")
            .replace("۳", "3").replace("۴", "4").replace("۵", "5")
            .replace("۶", "6").replace("۷", "7").replace("۸", "8")
            .replace("۹", "9")
            .replace("٠", "0").replace("١", "1").replace("٢", "2")
            .replace("٣", "3").replace("٤", "4").replace("٥", "5")
            .replace("٦", "6").replace("٧", "7").replace("٨", "8")
            .replace("٩", "9")
            .replace("٫", ".").replace(",", "").replace("٬", "").replace(" ", "")
        require(normalized.isNotEmpty()) { "هر دو مقدار را وارد کنید" }
        return normalized.toBigDecimal()
    }

    fun format(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString()
}
