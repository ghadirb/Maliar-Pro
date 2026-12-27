package com.maliar.pro.utils

import java.math.BigDecimal
import java.math.RoundingMode

/** Decimal calculator operations and expression evaluator used by the in-app tool. */
object CalculatorEngine {
    enum class Operation { ADD, SUBTRACT, MULTIPLY, DIVIDE, PERCENT_OF, DISCOUNT }

    fun calculate(first: BigDecimal, second: BigDecimal, operation: Operation): BigDecimal =
        when (operation) {
            Operation.ADD -> first.add(second)
            Operation.SUBTRACT -> first.subtract(second)
            Operation.MULTIPLY -> first.multiply(second)
            Operation.DIVIDE -> divide(first, second)
            Operation.PERCENT_OF -> first.multiply(second).divide(BigDecimal("100"), 8, RoundingMode.HALF_UP).stripTrailingZeros()
            Operation.DISCOUNT -> first.subtract(first.multiply(second).divide(BigDecimal("100"), 8, RoundingMode.HALF_UP)).stripTrailingZeros()
        }

    /** Evaluates a normal calculator expression with precedence, parentheses and postfix %. */
    fun evaluateExpression(raw: String): BigDecimal {
        val normalized = normalizeDigits(raw)
            .replace("×", "*")
            .replace("✕", "*")
            .replace("÷", "/")
            .replace("−", "-")
            .replace("٪", "%")
            .replace("٬", "")
            .replace(",", "")
            .replace(" ", "")
        require(normalized.isNotEmpty()) { "عبارت محاسباتی خالی است" }
        return ExpressionParser(normalized).parse().stripTrailingZeros()
    }

    fun parseAmount(raw: String): BigDecimal {
        val normalized = normalizeDigits(raw)
            .replace("٫", ".")
            .replace("٬", "")
            .replace(",", "")
            .replace(" ", "")
        require(normalized.isNotEmpty()) { "مقدار را وارد کنید" }
        return normalized.toBigDecimal()
    }

    fun format(value: BigDecimal): String =
        value.stripTrailingZeros().toPlainString()

    private fun divide(first: BigDecimal, second: BigDecimal): BigDecimal {
        require(second.compareTo(BigDecimal.ZERO) != 0) { "تقسیم بر صفر مجاز نیست" }
        return first.divide(second, 8, RoundingMode.HALF_UP).stripTrailingZeros()
    }

    private fun normalizeDigits(value: String): String = value.trim()
        .replace("۰", "0").replace("۱", "1").replace("۲", "2")
        .replace("۳", "3").replace("۴", "4").replace("۵", "5")
        .replace("۶", "6").replace("۷", "7").replace("۸", "8")
        .replace("۹", "9")
        .replace("٠", "0").replace("١", "1").replace("٢", "2")
        .replace("٣", "3").replace("٤", "4").replace("٥", "5")
        .replace("٦", "6").replace("٧", "7").replace("٨", "8")
        .replace("٩", "9")
        .replace("٫", ".")

    private data class ParsedValue(val value: BigDecimal, val isPercent: Boolean = false)

    private class ExpressionParser(private val source: String) {
        private var position = 0

        fun parse(): BigDecimal {
            val result = parseExpression().value
            require(position == source.length) { "عبارت محاسباتی معتبر نیست" }
            return result
        }

        private fun parseExpression(): ParsedValue {
            var left = parseTerm()
            while (position < source.length) {
                val operator = source[position]
                if (operator != '+' && operator != '-') break
                position++
                val right = parseTerm()
                val operand = if (right.isPercent) left.value.multiply(right.value) else right.value
                left = ParsedValue(
                    if (operator == '+') left.value.add(operand) else left.value.subtract(operand)
                )
            }
            return left
        }

        private fun parseTerm(): ParsedValue {
            var left = parseUnary()
            while (position < source.length) {
                val operator = source[position]
                if (operator != '*' && operator != '/') break
                position++
                val right = parseUnary()
                left = ParsedValue(
                    if (operator == '*') left.value.multiply(right.value)
                    else divide(left.value, right.value)
                )
            }
            return left
        }

        private fun parseUnary(): ParsedValue {
            if (position < source.length && (source[position] == '+' || source[position] == '-')) {
                val sign = source[position++]
                val value = parseUnary()
                return ParsedValue(if (sign == '-') value.value.negate() else value.value, value.isPercent)
            }
            var value = parsePrimary()
            while (position < source.length && source[position] == '%') {
                position++
                value = ParsedValue(value.value.divide(BigDecimal("100"), 12, RoundingMode.HALF_UP), true)
            }
            return value
        }

        private fun parsePrimary(): ParsedValue {
            require(position < source.length) { "عدد ناقص است" }
            if (source[position] == '(') {
                position++
                val value = parseExpression().value
                require(position < source.length && source[position] == ')') { "پرانتز بسته نشده است" }
                position++
                return ParsedValue(value)
            }

            val start = position
            var digits = 0
            while (position < source.length && source[position].isDigit()) {
                position++
                digits++
            }
            if (position < source.length && source[position] == '.') {
                position++
                while (position < source.length && source[position].isDigit()) {
                    position++
                    digits++
                }
            }
            require(digits > 0) { "عدد معتبر نیست" }
            val token = source.substring(start, position).let {
                if (it.startsWith(".")) "0$it" else it
            }
            return ParsedValue(token.toBigDecimal())
        }
    }
}