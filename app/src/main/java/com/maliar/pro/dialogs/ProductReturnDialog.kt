package com.maliar.pro.dialogs

import android.content.Context
import android.text.InputType
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.Toast
import android.text.InputType
import androidx.appcompat.app.AlertDialog
import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductReturnManager
import com.maliar.pro.utils.AccountSpinnerHelper
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/** Dialog for recording a full or partial return of an existing product sale. */
class ProductReturnDialog(
    private val context: Context,
    private val sale: Income,
    private val onCompleted: () -> Unit = {}
) {
    fun show() {
        if (!sale.isProductSale || sale.productName.isBlank()) {
            Toast.makeText(context, "فقط فروش کالای نام‌دار قابل برگشت است.", Toast.LENGTH_LONG).show()
            return
        }
        val quantity = EditText(context).apply {
            hint = "تعداد برگشتی"
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val refundAccount = Spinner(context)
        var accounts = emptyList<com.maliar.pro.database.Asset>()
        AccountSpinnerHelper.populate(context, refundAccount, preselectAccountId = sale.accountId) {
            accounts = it
        }
        val note = EditText(context).apply {
            hint = "علت یا توضیح برگشت (اختیاری)"
        }
        val box = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 12, 48, 0)
            addView(quantity)
            addView(refundAccount)
            addView(note)
        }

        AlertDialog.Builder(context)
            .setTitle("برگشت کالا · ${sale.productName}")
            .setMessage(
                "فروش ثبت‌شده: ${sale.productQuantity} واحد\n" +
                    "مبلغ فروش: ${sale.amount}\n" +
                    "حساب بازپرداخت فقط زمانی لازم است که بخشی از مبلغ قبلاً دریافت شده باشد."
            )
            .setView(box)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ثبت برگشت") { _, _ ->
                val entered = normalize(quantity.text.toString()).toDoubleOrNull()
                if (entered == null || !entered.isFinite() || entered <= 0.0) {
                    Toast.makeText(context, "تعداد برگشتی معتبر وارد کنید.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val accountId = AccountSpinnerHelper.selectedAccountId(refundAccount, accounts)
                CoroutineScope(Dispatchers.Main).launch {
                    runCatching {
                        ProductReturnManager(context).returnProduct(
                            saleIncomeId = sale.id,
                            quantity = entered,
                            refundAccountId = accountId,
                            note = note.text.toString()
                        )
                    }.onSuccess {
                        Toast.makeText(context, "برگشت کالا و اصلاح حساب‌ها ثبت شد.", Toast.LENGTH_LONG).show()
                        onCompleted()
                    }.onFailure { error ->
                        Toast.makeText(
                            context,
                            error.message ?: "ثبت برگشت کالا ناموفق بود.",
                            Toast.LENGTH_LONG
                        ).show()
                    }
                }
            }
            .show()
    }

    private fun normalize(raw: String): String = raw.trim().map { char ->
        when (char) {
            in '۰'..'۹' -> ('0'.code + char.code - '۰'.code).toChar()
            in '٠'..'٩' -> ('0'.code + char.code - '٠'.code).toChar()
            '٫', '،' -> '.'
            else -> char
        }
    }.joinToString("")
}
