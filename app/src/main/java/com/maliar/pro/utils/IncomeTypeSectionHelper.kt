package com.maliar.pro.utils

import android.graphics.Color
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import com.maliar.pro.R

/**
 * Shared wiring for the «نوع درآمد» (درآمد خدمات / فروش کالا) section in
 * dialog_add_income.xml, used by both AddIncomeDialog and EditIncomeDialog: shows/hides the
 * «بهای تمام‌شده» field based on the selected radio button and keeps the live "سود فروش"
 * preview in sync with whatever's currently typed in the amount/cost fields. Kept as one
 * small helper instead of duplicating this logic in both dialogs.
 */
object IncomeTypeSectionHelper {

    class Binding(
        private val radioProductSale: RadioButton,
        private val costOfGoodsInput: EditText,
        private val productNameInput: EditText,
        private val quantityInput: EditText,
        private val listPriceInput: EditText,
        private val discountInput: EditText
    ) {
        fun isProductSale(): Boolean = radioProductSale.isChecked

        /** 0 whenever "درآمد خدمات" is selected, regardless of what's left typed in the
         *  (hidden) cost field - so switching the radio back never accidentally saves a
         *  stray costOfGoods on a service income. */
        fun costOfGoods(): Double =
            if (isProductSale()) costOfGoodsInput.text.toString().toDoubleOrNull() ?: 0.0 else 0.0
        fun productName(): String = if (isProductSale()) productNameInput.text.toString().trim() else ""
        fun quantity(): Double = if (isProductSale()) quantityInput.text.toString().toDoubleOrNull()?.takeIf { it > 0 } ?: 1.0 else 1.0
        fun listPrice(): Double = if (isProductSale()) listPriceInput.text.toString().toDoubleOrNull() ?: 0.0 else 0.0
        fun discount(): Double = if (isProductSale()) discountInput.text.toString().toDoubleOrNull() ?: 0.0 else 0.0

        /** Pre-fills the section when opening EditIncomeDialog on an existing entry. */
        fun preset(isProductSale: Boolean, costOfGoods: Double) {
            radioProductSale.isChecked = isProductSale
            if (costOfGoods != 0.0) costOfGoodsInput.setText(formatPlain(costOfGoods))
        }
        fun presetDetails(income: com.maliar.pro.database.Income) {
            productNameInput.setText(income.productName)
            quantityInput.setText(formatPlain(income.productQuantity))
            if (income.listPrice > 0) listPriceInput.setText(formatPlain(income.listPrice))
            if (income.discountAmount > 0) discountInput.setText(formatPlain(income.discountAmount))
        }
    }

    fun bind(view: View): Binding {
        val radioGroup = view.findViewById<RadioGroup>(R.id.incomeTypeGroup)
        val radioProductSale = view.findViewById<RadioButton>(R.id.radioProductSale)
        val productSaleSection = view.findViewById<LinearLayout>(R.id.productSaleSection)
        val costOfGoodsInput = view.findViewById<EditText>(R.id.costOfGoodsInput)
        val productNameInput = view.findViewById<EditText>(R.id.productNameInput)
        val quantityInput = view.findViewById<EditText>(R.id.productQuantityInput)
        val listPriceInput = view.findViewById<EditText>(R.id.listPriceInput)
        val discountInput = view.findViewById<EditText>(R.id.discountAmountInput)
        val profitPreviewText = view.findViewById<TextView>(R.id.profitPreviewText)
        val amountInput = view.findViewById<EditText>(R.id.amountInput)

        fun refresh() {
            val isProductSale = radioProductSale.isChecked
            productSaleSection.visibility = if (isProductSale) View.VISIBLE else View.GONE
            if (!isProductSale) return
            val amount = amountInput.text.toString().toDoubleOrNull() ?: 0.0
            val cost = costOfGoodsInput.text.toString().toDoubleOrNull() ?: 0.0
            val listPrice = listPriceInput.text.toString().toDoubleOrNull() ?: 0.0
            val discount = discountInput.text.toString().toDoubleOrNull() ?: 0.0
            var preview = ProductSalePricingCalculator.calculate(amount, cost, listPrice, discount)

            // Keep the nullable result in a local val so Kotlin can safely smart-cast it.
            val initialExpectedNetAmount = preview.expectedNetAmount
            // When the user has not entered a receipt amount yet, prefill it once from
            // the list price minus discount. After that, amount remains the real cash
            // received and is the source of truth for balances and profit.
            if (amountInput.text.isBlank() && initialExpectedNetAmount != null &&
                initialExpectedNetAmount > 0.0
            ) {
                amountInput.setText(formatPlain(initialExpectedNetAmount))
                preview = ProductSalePricingCalculator.calculate(
                    initialExpectedNetAmount, cost, listPrice, discount
                )
            }

            val receiptText = "دریافتی ثبت‌شده: ${CurrencyFormatter.format(preview.recordedAmount)}"
            val profitText = "سود فروش: ${CurrencyFormatter.format(preview.grossProfit)}"
            val expectedNetAmount = preview.expectedNetAmount
            val breakdownText = when {
                !preview.hasValidDiscount -> " · خطا: تخفیف نباید از قیمت اولیه بیشتر باشد"
                expectedNetAmount != null && !preview.amountMatchesDiscountBreakdown ->
                    " · مبلغ پس از تخفیف: ${CurrencyFormatter.format(expectedNetAmount)} (با دریافتی ثبت‌شده متفاوت است)"
                else -> ""
            }
            profitPreviewText.text = "$receiptText · $profitText$breakdownText"
            profitPreviewText.setTextColor(
                Color.parseColor(if (preview.grossProfit < 0) "#F44336" else "#4CAF50")
            )
        }

        radioGroup.setOnCheckedChangeListener { _, _ -> refresh() }

        val watcher = object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) { refresh() }
        }
        amountInput.addTextChangedListener(watcher)
        costOfGoodsInput.addTextChangedListener(watcher)
        listPriceInput.addTextChangedListener(watcher)
        discountInput.addTextChangedListener(watcher)

        refresh()
        return Binding(radioProductSale, costOfGoodsInput, productNameInput, quantityInput, listPriceInput, discountInput)
    }

    private fun formatPlain(value: Double): String =
        if (value == value.toLong().toDouble()) value.toLong().toString() else value.toString()
}
