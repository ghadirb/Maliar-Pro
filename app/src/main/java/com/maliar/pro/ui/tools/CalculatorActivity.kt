package com.maliar.pro.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.maliar.pro.R
import com.maliar.pro.databinding.ActivityCalculatorBinding
import com.maliar.pro.utils.CalculatorEngine

class CalculatorActivity : AppCompatActivity() {
    private lateinit var binding: ActivityCalculatorBinding
    private val history = ArrayDeque<String>()
    private val historyPrefs by lazy { getSharedPreferences("calculator_history", MODE_PRIVATE) }
    private var expression = ""
    private var lastResult: java.math.BigDecimal? = null
    private var justEvaluated = false
    private var displayedExpression = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCalculatorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.calculator_title)
        binding.toolbar.setNavigationOnClickListener { finish() }

        restoreHistory()
        wireKeypad()
        binding.copyButton.setOnClickListener { copyResult() }
        binding.clearHistoryButton.setOnClickListener { clearHistory() }
        renderDisplay()
    }

    private fun wireKeypad() {
        listOf(
            binding.btn0 to "0", binding.btn1 to "1", binding.btn2 to "2",
            binding.btn3 to "3", binding.btn4 to "4", binding.btn5 to "5",
            binding.btn6 to "6", binding.btn7 to "7", binding.btn8 to "8",
            binding.btn9 to "9"
        ).forEach { (button, digit) -> button.setOnClickListener { appendDigit(digit) } }

        binding.btnAdd.setOnClickListener { appendOperator('+') }
        binding.btnSubtract.setOnClickListener { appendOperator('-') }
        binding.btnMultiply.setOnClickListener { appendOperator('*') }
        binding.btnDivide.setOnClickListener { appendOperator('/') }
        binding.btnPercent.setOnClickListener { appendPercent() }
        binding.btnDecimal.setOnClickListener { appendDecimal() }
        binding.btnSign.setOnClickListener { toggleSign() }
        binding.btnClear.setOnClickListener { clearCurrent() }
        binding.btnBackspace.setOnClickListener { deleteLast() }
        binding.btnEquals.setOnClickListener { calculate() }
    }

    private fun appendDigit(digit: String) {
        if (justEvaluated) {
            expression = ""
            displayedExpression = ""
            justEvaluated = false
        }
        if (expression.endsWith("%") || expression.endsWith(")")) expression += "*"
        expression += digit
        lastResult = null
        renderDisplay()
    }

    private fun appendDecimal() {
        if (justEvaluated) {
            expression = ""
            displayedExpression = ""
            justEvaluated = false
        }
        val separatorIndex = expression.indexOfLast { it in "+-*/()" }
        val currentNumber = expression.substring(separatorIndex + 1)
        if ('.' !in currentNumber) {
            expression += if (expression.isEmpty() || expression.last() in "+-*/(") "0." else "."
        }
        lastResult = null
        renderDisplay()
    }

    private fun appendOperator(operator: Char) {
        if (justEvaluated) {
            expression = lastResult?.let(CalculatorEngine::format) ?: expression
            lastResult = null
            displayedExpression = ""
            justEvaluated = false
        }
        if (expression.isEmpty()) {
            if (operator == '-') expression = "-"
            renderDisplay()
            return
        }
        val last = expression.last()
        if (last in "+*/-") {
            if (operator == '-' && last != '-') expression += operator
            else expression = expression.dropLast(1) + operator
        } else if (last != '.') {
            expression += operator
        }
        renderDisplay()
    }

    private fun appendPercent() {
        if (justEvaluated) {
            expression = lastResult?.let(CalculatorEngine::format) ?: expression
            lastResult = null
            displayedExpression = ""
            justEvaluated = false
        }
        if (expression.isNotEmpty() && (expression.last().isDigit() || expression.last() == ')')) {
            expression += "%"
            renderDisplay()
        }
    }

    private fun toggleSign() {
        if (justEvaluated) {
            expression = lastResult?.let(CalculatorEngine::format) ?: expression
            lastResult = null
            displayedExpression = ""
            justEvaluated = false
        }
        if (expression.isEmpty()) {
            expression = "-"
            renderDisplay()
            return
        }
        var start = expression.length
        while (start > 0 && (expression[start - 1].isDigit() || expression[start - 1] == '.')) start--
        if (start == expression.length) return
        if (start > 0 && expression[start - 1] == '-' &&
            (start - 1 == 0 || expression[start - 2] in "+-*/(")) {
            expression = expression.removeRange(start - 1, start)
        } else {
            expression = expression.substring(0, start) + "-" + expression.substring(start)
        }
        renderDisplay()
    }

    private fun deleteLast() {
        if (justEvaluated) {
            clearCurrent()
            return
        }
        if (expression.isNotEmpty()) expression = expression.dropLast(1)
        lastResult = null
        renderDisplay()
    }

    private fun calculate() {
        try {
            val source = expression
            val result = CalculatorEngine.evaluateExpression(source)
            val formatted = CalculatorEngine.format(result)
            displayedExpression = "$source ="
            lastResult = result
            expression = formatted
            justEvaluated = true
            history.addFirst("$source = $formatted")
            while (history.size > 20) history.removeLast()
            historyPrefs.edit().putString("items", history.joinToString("\n")).apply()
            renderHistory()
            renderDisplay()
        } catch (error: Exception) {
            val message = error.message?.takeIf { it.isNotBlank() } ?: getString(R.string.calculator_invalid_input)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun renderDisplay() {
        binding.expressionText.text = displayExpression(displayedExpression.ifBlank { expression })
        if (expression.isBlank()) {
            binding.resultText.text = "0"
            return
        }
        val canPreview = expression.last().isDigit() || expression.last() == '%' || expression.last() == ')'
        if (!canPreview) return
        runCatching { CalculatorEngine.evaluateExpression(expression) }
            .onSuccess { binding.resultText.text = CalculatorEngine.format(it) }
    }

    private fun displayExpression(value: String): String = value
        .replace("*", "×")
        .replace("/", "÷")
        .replace("-", "−")

    private fun copyResult() {
        val value = lastResult ?: runCatching { CalculatorEngine.evaluateExpression(expression) }.getOrNull()
        if (value == null) {
            Toast.makeText(this, R.string.calculator_nothing_to_copy, Toast.LENGTH_SHORT).show()
            return
        }
        val formatted = CalculatorEngine.format(value)
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("نتیجه محاسبه", formatted))
        Toast.makeText(this, R.string.calculator_copied, Toast.LENGTH_SHORT).show()
    }

    private fun clearCurrent() {
        expression = ""
        displayedExpression = ""
        lastResult = null
        justEvaluated = false
        renderDisplay()
    }

    private fun clearHistory() {
        history.clear()
        historyPrefs.edit().remove("items").apply()
        renderHistory()
    }

    private fun restoreHistory() {
        val saved = historyPrefs.getString("items", "").orEmpty()
        saved.lineSequence().filter { it.isNotBlank() }.take(20).forEach(history::addLast)
        renderHistory()
    }

    private fun renderHistory() {
        binding.historyText.text = if (history.isEmpty()) "هنوز محاسبه‌ای ثبت نشده است." else history.joinToString("\n")
    }
}