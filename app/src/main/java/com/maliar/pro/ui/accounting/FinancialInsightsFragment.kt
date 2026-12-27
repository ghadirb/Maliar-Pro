package com.maliar.pro.ui.accounting

import android.os.Bundle
import android.content.Intent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.maliar.pro.R
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.FinancialStatusManager
import com.maliar.pro.database.BudgetManager
import com.maliar.pro.utils.PersianCalendarHelper
import com.maliar.pro.utils.CurrencyFormatter
import com.maliar.pro.utils.ProductPerformanceAnalyzer
import com.maliar.pro.utils.SubscriptionManager
import com.maliar.pro.ui.profile.SubscriptionActivity
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Local, explainable financial insights. Each message is explicitly labelled and tied to data. */
class FinancialInsightsFragment : Fragment() {
    private val accounting by lazy { AccountingManager(requireContext()) }
    private val financial by lazy { FinancialStatusManager(requireContext()) }
    private lateinit var box: LinearLayout
    override fun onCreateView(i: android.view.LayoutInflater, c: ViewGroup?, s: Bundle?): View {
        box = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(28, 24, 28, 48) }
        return ScrollView(requireContext()).apply { addView(box) }
    }
    override fun onViewCreated(v: View, s: Bundle?) {
        super.onViewCreated(v, s)
        if (!SubscriptionManager.isPremium(requireContext())) {
            SubscriptionManager.trackEvent(requireContext(), "premium_gate_insights")
            renderPremiumPreview()
            return
        }
        lifecycleScope.launch {
            combine(accounting.getAllExpenses(), accounting.getAllIncomes(), financial.getAllDebts(), financial.getAllGoals(), accounting.getAllProductReturns()) { e, i, d, g, r -> arrayOf(e, i, d, g, r) }
                .collect { values ->
                    @Suppress("UNCHECKED_CAST") render(
                        values[0] as List<com.maliar.pro.database.Expense>,
                        values[1] as List<com.maliar.pro.database.Income>,
                        values[2] as List<com.maliar.pro.database.Debt>,
                        values[3] as List<com.maliar.pro.database.FinancialGoal>,
                        values[4] as List<com.maliar.pro.database.ProductReturn>
                    )
                }
        }
    }
    /** Keeps ordinary accounting free while reserving the advanced interpretation layer for Pro. */
    private fun renderPremiumPreview() {
        box.removeAllViews()
        box.addView(title("تحلیل مالی هوشمند · مالیار پرو"))
        box.addView(note("ثبت درآمد، هزینه، بدهی و مشاهده گزارش‌های پایه همچنان رایگان است. تحلیل روندها، عملکرد کالاها و پیشنهادهای هوشمند در نسخه پرمیوم فعال می‌شود."))
        box.addView(note("نمونه امکانات پرمیوم: مقایسه دوره‌های مالی، شناسایی هزینه‌های غیرعادی، بررسی حاشیه سود کالاها و تحلیل وضعیت اهداف مالی."))
        val button = com.google.android.material.button.MaterialButton(requireContext()).apply {
            text = "مشاهده و فعال‌سازی پرمیوم"
            setOnClickListener { startActivity(Intent(requireContext(), SubscriptionActivity::class.java)) }
        }
        box.addView(button)
        box.addView(note("برای تجربه همه این امکانات، می‌توانید دوره آزمایشی رایگان ۷ روزه را فعال کنید."))
    }

    private suspend fun render(expenses: List<com.maliar.pro.database.Expense>, incomes: List<com.maliar.pro.database.Income>, debts: List<com.maliar.pro.database.Debt>, goals: List<com.maliar.pro.database.FinancialGoal>, returns: List<com.maliar.pro.database.ProductReturn>) {
        box.removeAllViews(); box.addView(title("تحلیل مالی هوشمند"))
        box.addView(note("این بینش‌ها تقریبی و فقط بر اساس داده‌های ثبت‌شده در برنامه هستند؛ توصیهٔ قطعی مالی نیستند."))
        val start = accounting.getFinancialPeriodStartMillis()
        val periodIncomes = incomes.filter { it.date >= start }
        val periodReturns = returns.filter { it.date >= start }
        renderProductPerformance(periodIncomes, periodReturns, incomes)
        val current = expenses.filter { it.date >= start }
        val previousStart = start - (System.currentTimeMillis() - start).coerceAtLeast(24L * 60 * 60 * 1000)
        val previous = expenses.filter { it.date in previousStart until start }
        if (current.size < 2) add("دادهٔ کافی نیست", "برای تحلیل قابل‌اتکا حداقل چند هزینه در دورهٔ جاری لازم است.", "برچسب: بر اساس داده‌های ثبت‌شده")
        else {
            val currentTotal = current.sumOf { it.amount }; val previousTotal = previous.sumOf { it.amount }
            if (previousTotal > 0.0) {
                val change = ((currentTotal - previousTotal) / previousTotal * 100).toInt()
                add("مقایسه با دورهٔ قبل", "هزینهٔ دورهٔ جاری ${kotlin.math.abs(change)}٪ ${if (change >= 0) "بیشتر" else "کمتر"} است.", "برچسب: تقریبی · دادهٔ مرتبط: ${current.size} تراکنش")
            }
            val olderStart = previousStart - (start - previousStart)
            val older = expenses.filter { it.date in olderStart until previousStart }
            if (older.isNotEmpty()) add("مقایسه با میانگین دوره‌های اخیر", "میانگین هزینهٔ سه بازهٔ اخیر ${CurrencyFormatter.format((currentTotal + previousTotal + older.sumOf { it.amount }) / 3)} است.", "برچسب: تقریبی · مشاهدهٔ داده‌های هزینه")
            current.groupBy { it.category.ifBlank { "عمومی" } }.maxByOrNull { it.value.sumOf { x -> x.amount } }?.let { (category, rows) ->
                add("بیشترین دستهٔ هزینه", "دستهٔ «$category» با ${CurrencyFormatter.format(rows.sumOf { it.amount })} بیشترین سهم را دارد.", "برچسب: پیشنهاد · ${rows.size} تراکنش مرتبط", rows)
            }
            val avg = current.sumOf { it.amount } / current.size
            current.maxByOrNull { it.amount }?.takeIf { it.amount > avg * 2 }?.let { add("هزینهٔ غیرعادی", "هزینهٔ «${it.description.ifBlank { it.category }}» بیش از دو برابر میانگین این دوره است؛ بررسی آن پیشنهاد می‌شود.", "برچسب: پیشنهاد · تراکنش مرتبط", listOf(it)) }
        }
        val income = accounting.getMonthlyProfit(); val expense = current.sumOf { it.amount }
        add("وضعیت پس‌انداز", "خالص دورهٔ جاری: ${CurrencyFormatter.format(income - expense)}.", "برچسب: تقریبی · درآمد: ${CurrencyFormatter.format(income)} · هزینه: ${CurrencyFormatter.format(expense)}")
        val unpaid = debts.filter { !it.isPaid }.sumOf { it.amount }
        if (unpaid > 0) add("بدهی ثبت‌شده", "${CurrencyFormatter.format(unpaid)} بدهی پرداخت‌نشده در برنامه ثبت شده است.", "برچسب: بر اساس داده‌های ثبت‌شده")
        goals.filter { !it.isCompleted }.maxByOrNull { it.targetAmount - it.currentProgress }?.let { goal -> add("وضعیت هدف مالی", "برای هدف «${goal.title}» هنوز ${CurrencyFormatter.format((goal.targetAmount - goal.currentProgress).coerceAtLeast(0.0))} باقی مانده است.", "برچسب: بر اساس داده‌های ثبت‌شده") }
        val projected = income - expense
        if (projected < 0) add("خطر کمبود تراز", "خالص فعلی دوره منفی است؛ اگر روند ثبت‌شده ادامه یابد، کسری تراز محتمل است.", "برچسب: تقریبی · مشاهدهٔ داده‌های درآمد و هزینه")
    }

    private fun renderProductPerformance(
        periodIncomes: List<com.maliar.pro.database.Income>,
        periodReturns: List<com.maliar.pro.database.ProductReturn>,
        allIncomes: List<com.maliar.pro.database.Income>
    ) {
        val periodSaleIds = periodIncomes.map { it.id }.toSet()
        val summary = ProductPerformanceAnalyzer.analyze(periodIncomes, periodReturns, allIncomes)
        box.addView(title("عملکرد کالاها").apply { textSize = 18f; setPadding(0, 18, 0, 4) })
        if (summary.totalProductRevenue <= 0.0) {
            if (periodReturns.isNotEmpty()) {
                box.addView(note("در این دوره برگشت کالا به مبلغ ${CurrencyFormatter.format(periodReturns.sumOf { it.revenueReversed })} ثبت شده است."))
            } else {
                box.addView(note("در این دوره فروش کالایی ثبت نشده است."))
            }
            return
        }
        box.addView(note("فروش خالص کالا پس از برگشت‌های همین دوره: ${CurrencyFormatter.format(summary.totalProductRevenue)} · سود ناخالص قابل‌محاسبه: ${CurrencyFormatter.format(summary.knownGrossProfit)}"))
        if (periodReturns.isNotEmpty()) {
            val linkedOldSales = periodReturns.filter { it.saleIncomeId !in periodSaleIds }
            if (linkedOldSales.isNotEmpty()) box.addView(note("برگشت از فروش‌های دوره‌های قبل: ${CurrencyFormatter.format(linkedOldSales.sumOf { it.revenueReversed })}؛ این مبلغ در خالص درآمد و سود دوره کسر شده است."))
        }
        if (summary.unclassifiedSalesCount > 0) {
            box.addView(note("${summary.unclassifiedSalesCount} فروش با نام کالای خالی ثبت شده و از رتبه‌بندی کالاها کنار گذاشته شده است؛ مبلغ آن‌ها: ${CurrencyFormatter.format(summary.unclassifiedRevenue)}."))
        }
        if (summary.salesWithoutRecordedCost > 0) box.addView(note("${summary.salesWithoutRecordedCost} ردیف فروش، بهای تمام‌شدهٔ کامل ندارد؛ سود آن‌ها محاسبه نشده است."))
        summary.products.maxByOrNull { it.quantity }?.let {
            box.addView(note("پرفروش‌ترین از نظر تعداد: ${it.name} · ${formatQuantity(it.quantity)} واحد"))
        }
        summary.products.filter { it.marginPercent != null }.minByOrNull { it.marginPercent!! }?.let {
            box.addView(note("کمترین حاشیهٔ سود ثبت‌شده: ${it.name} · ${formatPercent(it.marginPercent!!)}٪"))
        }
        summary.products.forEach { item ->
            val cost = item.costOfGoods?.let { CurrencyFormatter.format(it) } ?: "ثبت ناقص"
            val profit = item.grossProfit?.let { CurrencyFormatter.format(it) } ?: "قابل محاسبه نیست"
            val margin = item.marginPercent?.let { "${formatPercent(it)}٪" } ?: "نامشخص"
            box.addView(LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(16, 12, 16, 12)
                addView(title(item.name).apply { textSize = 15f })
                addView(note("فروش: ${CurrencyFormatter.format(item.revenue)} · تعداد: ${formatQuantity(item.quantity)} · دفعات: ${item.salesCount}"))
                addView(note("بهای تمام‌شده: $cost · سود ناخالص: $profit · حاشیه سود: $margin"))
            })
        }
        box.addView(note("هزینه‌های عمومی جداگانه گزارش می‌شوند و بدون مبنای تخصیص از سود کالای خاص کم نشده‌اند."))
    }

    private fun formatQuantity(value: Double): String =
        if (value % 1.0 == 0.0) value.toLong().toString() else String.format(java.util.Locale.US, "%.2f", value)

    private fun formatPercent(value: Double): String = String.format(java.util.Locale.US, "%.1f", value)

    private fun add(h: String, body: String, tag: String, related: List<com.maliar.pro.database.Expense> = emptyList()) { box.addView(LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(16, 14, 16, 14); isClickable = related.isNotEmpty(); setOnClickListener { if (related.isNotEmpty()) androidx.appcompat.app.AlertDialog.Builder(requireContext()).setTitle("تراکنش‌های مرتبط").setMessage(related.take(10).joinToString("\n") { "${it.category}: ${CurrencyFormatter.format(it.amount)} · ${it.description}" }).setPositiveButton("بستن", null).show() }; addView(title(h).apply { textSize = 16f }); addView(note(body)); addView(note(tag + if (related.isNotEmpty()) " · لمس برای مشاهده" else "")) }) }
    private fun title(t: String) = TextView(requireContext()).apply { text = t; textSize = 21f; setTypeface(null, 1); setTextColor(requireContext().getColor(R.color.text_primary)) }
    private fun note(t: String) = TextView(requireContext()).apply { text = t; textSize = 13f; setPadding(0, 5, 0, 5); setTextColor(requireContext().getColor(R.color.text_secondary)) }
}
