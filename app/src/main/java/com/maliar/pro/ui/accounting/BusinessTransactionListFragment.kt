package com.maliar.pro.ui.accounting

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.navigation.fragment.findNavController
import com.maliar.pro.R
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.BusinessManager
import com.maliar.pro.database.BusinessTransaction
import com.maliar.pro.database.BusinessTransactionType
import com.maliar.pro.database.ProductInventory
import com.maliar.pro.database.InventoryAdjustment
import com.maliar.pro.database.CustomerManager
import com.maliar.pro.dialogs.BusinessTransactionDialog
import com.maliar.pro.utils.BusinessDashboardCalculator
import com.maliar.pro.utils.BusinessDashboardSummary
import com.maliar.pro.utils.CurrencyFormatter
import com.maliar.pro.utils.SubscriptionManager
import com.maliar.pro.ui.profile.SubscriptionActivity
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Business ledger plus a read-only dashboard built solely from the existing Room data. */
class BusinessTransactionListFragment : Fragment() {
    private val manager by lazy { BusinessManager(requireContext()) }
    private val accountingManager by lazy { AccountingManager(requireContext()) }
    private val customerManager by lazy { CustomerManager(requireContext()) }
    private lateinit var content: LinearLayout
    private val dateFormat = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        content = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 24, 32, 48)
        }
        return ScrollView(requireContext()).apply { addView(content) }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        content.addView(heading("کسب‌وکار من"))
        content.addView(TextView(requireContext()).apply {
            text = "فروش کالا، سود ناخالص و موجودی فقط از اطلاعات ثبت‌شده محاسبه می‌شوند."
            setTextColor(themeColor(R.color.text_secondary))
            setPadding(0, 4, 0, 16)
        })
        content.addView(android.widget.Button(requireContext()).apply {
            text = "ثبت تراکنش جدید"
            setOnClickListener { BusinessTransactionDialog(requireContext()).show() }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })
        content.addView(android.widget.Button(requireContext()).apply {
            text = "مشتریان و حساب نسیه"
            setOnClickListener { findNavController().navigate(R.id.action_businessTransactionListFragment_to_customerLedgerFragment) }
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = 12 })

        val dashboardBox = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        content.addView(dashboardBox)
        content.addView(heading("تراکنش‌های کسب‌وکار").apply { setPadding(0, 16, 0, 4) })
        val listBox = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        content.addView(listBox)

        viewLifecycleOwner.lifecycleScope.launch {
            combine(manager.getTransactions(), manager.getInventory(), accountingManager.getAllIncomes(), customerManager.getAll(), accountingManager.getAllProductReturns()) {
                    transactions, inventory, incomes, _, returns -> listOf(transactions, inventory, incomes, returns)
            }.collectLatest { values ->
                @Suppress("UNCHECKED_CAST")
                val transactions = values[0] as List<BusinessTransaction>
                @Suppress("UNCHECKED_CAST")
                val inventory = values[1] as List<ProductInventory>
                @Suppress("UNCHECKED_CAST")
                val incomes = values[2] as List<com.maliar.pro.database.Income>
                @Suppress("UNCHECKED_CAST")
                val returns = values[3] as List<com.maliar.pro.database.ProductReturn>
                val todayStart = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }.timeInMillis
                val summary = BusinessDashboardCalculator.calculate(
                    incomes, inventory, transactions,
                    accountingManager.getFinancialPeriodStartMillis(), todayStart,
                    returns = returns
                )
                val balances = customerManager.getBalancesList()
                val receivables = balances.sumOf { it.balance.coerceAtLeast(0.0) }
                val topDebtor = balances.filter { it.balance > 0.0 }.maxByOrNull { it.balance }
                renderDashboard(dashboardBox, summary, inventory, receivables, topDebtor)
                renderTransactions(listBox, transactions)
            }
        }
    }

    private fun renderDashboard(
        box: LinearLayout,
        summary: BusinessDashboardSummary,
        inventory: List<ProductInventory>,
        receivables: Double,
        topDebtor: com.maliar.pro.database.CustomerBalance?
    ) {
        box.removeAllViews()
        fun line(label: String, value: String) = TextView(requireContext()).apply {
            text = "$label: $value"
            textSize = 14f
            setTextColor(themeColor(R.color.text_primary))
            setPadding(16, 7, 16, 7)
        }
        box.addView(line("خالص فروش کالا امروز", CurrencyFormatter.format(summary.todayProductSales)))
        box.addView(line("فروش کالا در دورهٔ جاری", CurrencyFormatter.format(summary.periodProductSales)))
        box.addView(line("سود ناخالص قابل‌محاسبهٔ کالا", CurrencyFormatter.format(summary.periodGrossProfit)))
        box.addView(line("درآمد خدمات", CurrencyFormatter.format(summary.serviceRevenue)))
        box.addView(line("مازاد عملیاتی پیش از هزینه‌ها", CurrencyFormatter.format(summary.operatingSurplusBeforeExpenses)))
        if (summary.uncostedProductSaleCount > 0) box.addView(line(
            "فروش با بهای نامشخص", "${summary.uncostedProductSaleCount} مورد؛ در سود ناخالص منظور نشده‌اند"
        ))
        box.addView(line("تعداد فروش کالا", "${summary.periodSaleCount} مورد"))
        box.addView(line("ارزش بهای تمام‌شدهٔ موجودی", CurrencyFormatter.format(summary.inventoryCostValue)))
        box.addView(line("دریافتنی از مشتریان", CurrencyFormatter.format(receivables)))
        topDebtor?.let { box.addView(line("بیشترین بدهکار", "${it.customer.name} · ${CurrencyFormatter.format(it.balance)}")) }
        box.addView(line("پرداختی مرتبط با کسب‌وکار", CurrencyFormatter.format(summary.relatedPayments)))
        if (inventory.isNotEmpty()) box.addView(line("کالای ناموجود", "${summary.outOfStockCount} مورد"))
        summary.bestSellingProduct?.let { box.addView(line("پرفروش‌ترین کالا", "${it.name} · ${CurrencyFormatter.format(it.sales)}")) }
        summary.lowestProfitProduct?.let { box.addView(line("کم‌سودترین کالای ثبت‌شده", "${it.name} · ${CurrencyFormatter.format(it.profit)}")) }
        if (summary.lowStockProducts.isNotEmpty()) box.addView(line("رو به اتمام", summary.lowStockProducts.joinToString("، ") { "${it.name} (${plain(it.quantity)})" }))
        if (SubscriptionManager.isPremium(requireContext())) {
            if (summary.slowMovingProducts.isNotEmpty()) {
                box.addView(TextView(requireContext()).apply {
                    text = "کالاهای کم‌گردش و نیازمند بررسی"
                    textSize = 15f
                    setTypeface(null, 1)
                    setTextColor(themeColor(R.color.text_primary))
                    setPadding(16, 16, 16, 6)
                })
                summary.slowMovingProducts.take(8).forEach { item ->
                    val age = item.daysSinceLastSale?.let { "$it روز از آخرین فروش ثبت‌شده" } ?: "سابقه فروش ثبت نشده"
                    box.addView(line(item.name, "موجودی: ${plain(item.currentQuantity)} · فروش ۹۰روزه: ${plain(item.soldQuantityLast90Days)} · $age · ${item.status}"))
                }
            }
            box.addView(TextView(requireContext()).apply {
                text = "گردش فروش و پوشش موجودی (۳۰ روز اخیر)"
                textSize = 15f
                setTypeface(null, 1)
                setTextColor(themeColor(R.color.text_primary))
                setPadding(16, 16, 16, 6)
            })
            if (summary.productTurnover.isEmpty()) {
                box.addView(line(
                    "داده کافی نیست",
                    "برای تحلیل هر کالا حداقل ۳ فروش ثبت‌شده با فاصله زمانی حداقل ۷ روز لازم است."
                ))
            } else {
                summary.productTurnover.take(5).forEach { insight ->
                    val days = String.format(Locale.US, "%.1f", insight.stockCoverDays)
                    box.addView(line(
                        insight.name,
                        "فروش ۳۰روزه: ${plain(insight.soldQuantity)} · میانگین روزانه: ${String.format(Locale.US, "%.2f", insight.averageDailySales)} · پوشش موجودی: $days روز"
                    ))
                }
                box.addView(TextView(requireContext()).apply {
                    text = "پیشنهاد خرید مجدد (هدف: ۱۴ روز موجودی)"
                    textSize = 14f
                    setTypeface(null, 1)
                    setTextColor(themeColor(R.color.text_primary))
                    setPadding(16, 12, 16, 4)
                })
                if (summary.reorderRecommendations.isEmpty()) {
                    box.addView(line("نیاز به سفارش نیست", "موجودی کالاهای دارای سابقه فروش کافی، برای پوشش هدف فعلی مناسب است."))
                } else {
                    summary.reorderRecommendations.take(5).forEach { recommendation ->
                        val cost = recommendation.estimatedReorderCost?.let { CurrencyFormatter.format(it) }
                            ?: "بهای واحد معتبر ثبت نشده"
                        box.addView(line(
                            recommendation.name,
                            "مقدار پیشنهادی: ${plain(recommendation.suggestedReorderQuantity)} · برآورد هزینه: $cost"
                        ))
                    }
                }
            }
    
        } else {
            box.addView(TextView(requireContext()).apply {
                text = "تحلیل پیشرفته موجودی · پرمیوم"
                textSize = 15f
                setTypeface(null, 1)
                setTextColor(themeColor(R.color.text_primary))
                setPadding(16, 16, 16, 4)
            })
            box.addView(line(
                "امکانات پیشرفته",
                "شناسایی کالاهای کم‌گردش، محاسبه پوشش موجودی، تخمین زمان اتمام کالا و پیشنهاد مقدار و هزینه سفارش مجدد."
            ))
            box.addView(com.google.android.material.button.MaterialButton(requireContext()).apply {
                text = "مشاهده امکانات پرمیوم"
                setOnClickListener {
                    startActivity(Intent(requireContext(), SubscriptionActivity::class.java))
                }
            })
        }
        if (inventory.isNotEmpty()) {
            box.addView(TextView(requireContext()).apply {
                text = "حداقل موجودی هر کالا"
                textSize = 15f
                setTypeface(null, 1)
                setTextColor(themeColor(R.color.text_primary))
                setPadding(16, 16, 16, 6)
            })
            inventory.forEach { product ->
                // Keep the product details on their own full-width line. Placing the
                // long RTL label beside three intrinsic-width buttons caused it to
                // collapse into a very narrow column on common phone widths.
                val card = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    setPadding(12, 10, 12, 10)
                    background = android.graphics.drawable.GradientDrawable().apply {
                        setColor(themeColor(R.color.surface))
                        cornerRadius = 12f
                    }
                }
                card.addView(TextView(requireContext()).apply {
                    text = "${product.name} · موجودی: ${plain(product.quantity)} · حداقل: ${plain(product.minimumStock)}"
                    textSize = 14f
                    setTextColor(themeColor(R.color.text_primary))
                    textDirection = View.TEXT_DIRECTION_RTL
                    gravity = android.view.Gravity.START
                    setPadding(4, 2, 4, 10)
                }, LinearLayout.LayoutParams(-1, -2))

                val actions = LinearLayout(requireContext()).apply {
                    orientation = LinearLayout.HORIZONTAL
                    layoutDirection = View.LAYOUT_DIRECTION_RTL
                    gravity = android.view.Gravity.CENTER_VERTICAL
                }
                fun actionButton(label: String, onClick: () -> Unit) =
                    android.widget.Button(requireContext()).apply {
                        text = label
                        textSize = 12f
                        isAllCaps = false
                        minWidth = 0
                        minimumWidth = 0
                        setPadding(2, 0, 2, 0)
                        setSingleLine(true)
                        setOnClickListener { onClick() }
                    }
                listOf(
                    actionButton("تنظیم", { editMinimumStock(product) }),
                    actionButton("اصلاح", { editStockAdjustment(product) }),
                    actionButton("سوابق", { showInventoryHistory(product) })
                ).forEach { button ->
                    actions.addView(button, LinearLayout.LayoutParams(0, 44.dp(), 1f).apply {
                        marginStart = 3.dp()
                        marginEnd = 3.dp()
                    })
                }
                card.addView(actions, LinearLayout.LayoutParams(-1, -2))
                box.addView(card, LinearLayout.LayoutParams(-1, -2).apply {
                    bottomMargin = 8.dp()
                })
            }
        }
        if (summary.recentPurchases.isNotEmpty()) {
            box.addView(TextView(requireContext()).apply {
                text = "خریدهای اخیر"
                textSize = 14f
                setTypeface(null, 1)
                setTextColor(themeColor(R.color.text_primary))
                setPadding(16, 14, 16, 4)
            })
            summary.recentPurchases.forEach { purchase ->
                box.addView(TextView(requireContext()).apply {
                    text = "${purchase.productName.ifBlank { "کالای بدون نام" }} · ${CurrencyFormatter.format(purchase.amount)}"
                    textSize = 13f
                    setTextColor(themeColor(R.color.text_secondary))
                    setPadding(16, 3, 16, 3)
                })
            }
        }
        box.addView(TextView(requireContext()).apply {
            text = "هزینه‌های عمومی و شخصی از مازاد عملیاتی کسر نشده‌اند؛ در داده‌های فعلی امکان تشخیص مطمئن هزینه‌های مختص کسب‌وکار وجود ندارد. این عدد سود خالص نیست."
            textSize = 12f
            setTextColor(themeColor(R.color.text_secondary))
            setPadding(16, 12, 16, 4)
        })
    }

    private fun editStockAdjustment(product: ProductInventory) {
        val quantityInput = android.widget.EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL or
                android.text.InputType.TYPE_NUMBER_FLAG_SIGNED
            hint = "مثبت برای افزایش، منفی برای کاهش"
        }
        val reasonInput = android.widget.EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            hint = "دلیل اصلاح (مثلاً شمارش انبار)"
        }
        val fields = LinearLayout(requireContext()).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 8, 48, 0)
            addView(quantityInput)
            addView(reasonInput)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("اصلاح موجودی · ${product.name}")
            .setMessage("مقدار مثبت موجودی را افزایش می‌دهد و مقدار منفی آن را کاهش می‌دهد. موجودی نهایی نمی‌تواند منفی شود.")
            .setView(fields)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ثبت اصلاح") { _, _ ->
                fun normalize(raw: String) = raw.trim().map { digit ->
                    when (digit) {
                        in '۰'..'۹' -> ('0'.code + (digit.code - '۰'.code)).toChar()
                        in '٠'..'٩' -> ('0'.code + (digit.code - '٠'.code)).toChar()
                        '٫', '،' -> '.'
                        else -> digit
                    }
                }.joinToString("")
                val delta = normalize(quantityInput.text.toString()).toDoubleOrNull()
                val reason = reasonInput.text.toString().trim()
                if (delta == null || !delta.isFinite() || delta == 0.0 || reason.isBlank()) {
                    android.widget.Toast.makeText(requireContext(), "مقدار غیرصفر و دلیل اصلاح را وارد کنید.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    viewLifecycleOwner.lifecycleScope.launch {
                        try {
                            manager.adjustStockManually(product.name, delta, reason)
                            android.widget.Toast.makeText(requireContext(), "موجودی اصلاح و در سوابق ثبت شد.", android.widget.Toast.LENGTH_SHORT).show()
                        } catch (error: IllegalArgumentException) {
                            android.widget.Toast.makeText(requireContext(), error.message ?: "مقدار اصلاح معتبر نیست.", android.widget.Toast.LENGTH_LONG).show()
                        }
                    }
                }
            }
            .show()
    }

    private fun showInventoryHistory(product: ProductInventory) {
        viewLifecycleOwner.lifecycleScope.launch {
            val history = manager.getInventoryAdjustmentHistory(product.name)
            val message = if (history.isEmpty()) "برای این کالا هنوز اصلاح دستی ثبت نشده است." else history.joinToString("\n\n") { item ->
                val sign = if (item.quantityDelta > 0) "+" else ""
                "${sign}${plain(item.quantityDelta)} · ${item.reason}\n${dateFormat.format(Date(item.createdAt))}"
            }
            AlertDialog.Builder(requireContext())
                .setTitle("سوابق اصلاح · ${product.name}")
                .setMessage(message)
                .setPositiveButton("بستن", null)
                .show()
        }
    }

    private fun editMinimumStock(product: ProductInventory) {
        val input = android.widget.EditText(requireContext()).apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText(if (product.minimumStock == 0.0) "" else plain(product.minimumStock))
            hint = "۰ یعنی غیرفعال"
            setSelection(text.length)
        }
        AlertDialog.Builder(requireContext())
            .setTitle("حداقل موجودی · ${product.name}")
            .setMessage("وقتی موجودی به این عدد یا کمتر برسد، کالا در هشدار کمبود نمایش داده می‌شود. عدد صفر هشدار را غیرفعال می‌کند.")
            .setView(input)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ذخیره") { _, _ ->
                val normalized = input.text.toString().trim().map { digit ->
                    when (digit) {
                        in '۰'..'۹' -> ('0'.code + (digit.code - '۰'.code)).toChar()
                        in '٠'..'٩' -> ('0'.code + (digit.code - '٠'.code)).toChar()
                        else -> digit
                    }
                }.joinToString("")
                val value = normalized.toDoubleOrNull()
                if (value == null || !value.isFinite() || value < 0.0) {
                    android.widget.Toast.makeText(requireContext(), "یک عدد معتبر و غیرمنفی وارد کنید.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    viewLifecycleOwner.lifecycleScope.launch {
                        manager.setMinimumStock(product.name, value)
                        android.widget.Toast.makeText(requireContext(), "حداقل موجودی ذخیره شد.", android.widget.Toast.LENGTH_SHORT).show()
                    }
                }
            }
            .show()
    }

    private fun renderTransactions(box: LinearLayout, items: List<BusinessTransaction>) {
        box.removeAllViews()
        if (items.isEmpty()) {
            box.addView(TextView(requireContext()).apply {
                text = "هنوز تراکنشی ثبت نشده است."
                setTextColor(themeColor(R.color.text_secondary))
            })
            return
        }
        items.forEach { transaction ->
            box.addView(TextView(requireContext()).apply {
                text = "${typeLabel(transaction.type)}${detail(transaction)}\n${CurrencyFormatter.format(transaction.amount)} · ${dateFormat.format(Date(transaction.date))}"
                textSize = 14f
                setTextColor(themeColor(R.color.text_primary))
                setPadding(16, 14, 16, 14)
                setOnLongClickListener { confirmDelete(transaction); true }
            })
        }
    }

    private fun detail(tx: BusinessTransaction): String = when (tx.type) {
        BusinessTransactionType.PRODUCT_PURCHASE -> " · ${tx.productName} × ${plain(tx.quantity)} (${CurrencyFormatter.format(tx.unitCost)}/واحد)"
        else -> if (tx.description.isNotBlank()) " · ${tx.description}" else ""
    }

    private fun typeLabel(type: BusinessTransactionType) = when (type) {
        BusinessTransactionType.PRODUCT_PURCHASE -> "خرید کالا"
        BusinessTransactionType.TRANSFER -> "انتقال بین حساب‌ها"
        BusinessTransactionType.OWNER_DRAW -> "برداشت شخصی"
        BusinessTransactionType.CAPITAL_INJECTION -> "تزریق سرمایه"
        BusinessTransactionType.BANK_FEE -> "کارمزد بانکی"
    }

    private fun confirmDelete(tx: BusinessTransaction) {
        AlertDialog.Builder(requireContext())
            .setTitle("حذف تراکنش")
            .setMessage("«${typeLabel(tx.type)}» به مبلغ ${CurrencyFormatter.format(tx.amount)} حذف شود؟ موجودی حساب و کالا اصلاح می‌شود.")
            .setNegativeButton("لغو", null)
            .setPositiveButton("حذف") { _, _ -> viewLifecycleOwner.lifecycleScope.launch { manager.delete(tx) } }
            .show()
    }

    private fun Int.dp(): Int = (this * resources.displayMetrics.density).toInt()

    private fun plain(value: Double) = if (value == value.toLong().toDouble()) value.toLong().toString() else String.format(Locale.US, "%.2f", value)
    private fun heading(text: String) = TextView(requireContext()).apply { this.text = text; textSize = 18f; setTypeface(null, 1) }
    private fun themeColor(colorRes: Int) = androidx.core.content.ContextCompat.getColor(requireContext(), colorRes)
}
