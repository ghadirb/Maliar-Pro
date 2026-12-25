package com.maliar.pro.ui.tools

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.os.Bundle
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.maliar.pro.R
import com.maliar.pro.databinding.ActivityCalculatorBinding
import com.maliar.pro.utils.CalculatorEngine

class CalculatorActivity : AppCompatActivity() {
    private lateinit var binding: ActivityCalculatorBinding
    private val history = ArrayDeque<String>()
    private val historyPrefs by lazy { getSharedPreferences("calculator_history", MODE_PRIVATE) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityCalculatorBinding.inflate(layoutInflater)
        setContentView(binding.root)

        setSupportActionBar(binding.toolbar)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)
        supportActionBar?.title = getString(R.string.calculator_title)
        binding.toolbar.setNavigationOnClickListener { finish() }

        restoreHistory()

        binding.operationSpinner.adapter = ArrayAdapter.createFromResource(
            this, R.array.calculator_operations, android.R.layout.simple_spinner_item
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        binding.calculateButton.setOnClickListener { calculate() }
        binding.clearButton.setOnClickListener {
            binding.firstAmount.text?.clear()
            binding.secondAmount.text?.clear()
            binding.resultText.text = getString(R.string.calculator_result_placeholder)
            history.clear()
            historyPrefs.edit().remove("items").apply()
            binding.historyText.text = ""
        }
        binding.copyButton.setOnClickListener {
            val result = binding.resultText.text.toString()
            if (result.isBlank() || result == getString(R.string.calculator_result_placeholder)) {
                Toast.makeText(this, R.string.calculator_nothing_to_copy, Toast.LENGTH_SHORT).show()
            } else {
                val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("نتیجه محاسبه", result))
                Toast.makeText(this, R.string.calculator_copied, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun restoreHistory() {
        val saved = historyPrefs.getString("items", "").orEmpty()
        saved.lineSequence().filter { it.isNotBlank() }.take(20).forEach(history::addLast)
        binding.historyText.text = history.joinToString("\n")
    }

    private fun calculate() {
        try {
            val first = CalculatorEngine.parseAmount(binding.firstAmount.text?.toString().orEmpty())
            val second = CalculatorEngine.parseAmount(binding.secondAmount.text?.toString().orEmpty())
            val operation = CalculatorEngine.Operation.values()[binding.operationSpinner.selectedItemPosition]
            val result = CalculatorEngine.calculate(first, second, operation)
            val formatted = CalculatorEngine.format(result)
            binding.resultText.text = formatted
            val expression = "${CalculatorEngine.format(first)} ${operationLabel(operation)} ${CalculatorEngine.format(second)} = $formatted"
            history.addFirst(expression)
            while (history.size > 5) history.removeLast()
            binding.historyText.text = history.joinToString("\n")
            historyPrefs.edit().putString("items", history.joinToString("\n")).apply()
        } catch (error: Exception) {
            binding.resultText.text = getString(R.string.calculator_result_placeholder)
            val message = error.message?.takeIf { it.isNotBlank() } ?: getString(R.string.calculator_invalid_input)
            Toast.makeText(this, message, Toast.LENGTH_LONG).show()
        }
    }

    private fun operationLabel(operation: CalculatorEngine.Operation): String = when (operation) {
        CalculatorEngine.Operation.ADD -> "+"
        CalculatorEngine.Operation.SUBTRACT -> "−"
        CalculatorEngine.Operation.MULTIPLY -> "×"
        CalculatorEngine.Operation.DIVIDE -> "÷"
        CalculatorEngine.Operation.PERCENT_OF -> "٪ از"
        CalculatorEngine.Operation.DISCOUNT -> "٪ تخفیف"
    }
}
