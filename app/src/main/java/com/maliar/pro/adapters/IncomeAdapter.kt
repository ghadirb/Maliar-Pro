package com.maliar.pro.adapters

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.recyclerview.widget.RecyclerView
import com.maliar.pro.database.Income
import com.maliar.pro.database.ProductReturn
import com.maliar.pro.databinding.ItemIncomeBinding
import com.maliar.pro.databinding.ItemMonthHeaderBinding
import com.maliar.pro.utils.CurrencyFormatter
import com.maliar.pro.utils.PersianCalendarHelper
import java.util.Locale

/**
 * Shows sales and return events in the Jalali month in which each event was recorded.
 * A return is a separate negative row, so a return made this month never rewrites an
 * earlier month's subtotal.
 */
class IncomeAdapter(
    private val onItemClick: (Income) -> Unit,
    private val onDeleteClick: (Income) -> Unit,
    private val onReturnClick: (Income) -> Unit = {}
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private sealed class Row {
        data class Header(val label: String, val subtotal: Double) : Row()
        data class IncomeItem(val income: Income) : Row()
        data class ReturnItem(val returned: ProductReturn) : Row()
    }

    private data class TimedRow(val timestamp: Long, val priority: Int, val row: Row)

    private var rows: List<Row> = emptyList()
    private var returnsBySale: Map<Long, List<ProductReturn>> = emptyMap()
    private var salesById: Map<Long, Income> = emptyMap()

    fun submitList(
        items: List<Income>,
        returnsInView: List<ProductReturn> = emptyList(),
        allSales: List<Income> = items,
        allReturns: List<ProductReturn> = returnsInView
    ) {
        returnsBySale = allReturns.groupBy { it.saleIncomeId }
        salesById = allSales.associateBy { it.id }

        val grouped = mutableMapOf<Pair<Int, Int>, MutableList<TimedRow>>()
        items.forEach { income ->
            val (year, month, _) = PersianCalendarHelper.gregorianMillisToJalali(income.date)
            grouped.getOrPut(year to month) { mutableListOf() }
                .add(TimedRow(income.date, 1, Row.IncomeItem(income)))
        }
        returnsInView.forEach { returned ->
            val (year, month, _) = PersianCalendarHelper.gregorianMillisToJalali(returned.date)
            grouped.getOrPut(year to month) { mutableListOf() }
                .add(TimedRow(returned.date, 0, Row.ReturnItem(returned)))
        }

        rows = buildList {
            grouped.keys.sortedWith(compareByDescending<Pair<Int, Int>> { it.first }.thenByDescending { it.second })
                .forEach { (year, month) ->
                    val monthRows = grouped.getValue(year to month)
                    val subtotal = monthRows.sumOf { timed ->
                        when (val row = timed.row) {
                            is Row.IncomeItem -> row.income.amount
                            is Row.ReturnItem -> -row.returned.revenueReversed
                            is Row.Header -> 0.0
                        }
                    }
                    val monthName = PersianCalendarHelper.PERSIAN_MONTH_NAMES.getOrElse(month - 1) { "" }
                    add(Row.Header("$monthName $year", subtotal))
                    monthRows.sortedWith(compareByDescending<TimedRow> { it.timestamp }.thenBy { it.priority })
                        .forEach { add(it.row) }
                }
        }
        notifyDataSetChanged()
    }

    override fun getItemCount(): Int = rows.size

    override fun getItemViewType(position: Int): Int =
        if (rows[position] is Row.Header) VIEW_TYPE_HEADER else VIEW_TYPE_ITEM

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
        if (viewType == VIEW_TYPE_HEADER) {
            HeaderViewHolder(ItemMonthHeaderBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        } else {
            IncomeViewHolder(ItemIncomeBinding.inflate(LayoutInflater.from(parent.context), parent, false))
        }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = rows[position]) {
            is Row.Header -> (holder as HeaderViewHolder).bind(row)
            is Row.IncomeItem -> (holder as IncomeViewHolder).bindIncome(row.income)
            is Row.ReturnItem -> (holder as IncomeViewHolder).bindReturn(row.returned)
        }
    }

    private class HeaderViewHolder(private val binding: ItemMonthHeaderBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bind(header: Row.Header) {
            binding.monthLabel.text = header.label
            binding.monthSubtotal.text = "جمع خالص: ${CurrencyFormatter.format(header.subtotal)}"
        }
    }

    inner class IncomeViewHolder(private val binding: ItemIncomeBinding) : RecyclerView.ViewHolder(binding.root) {
        fun bindIncome(income: Income) {
            binding.sourceText.text = income.category
            binding.amountText.setTextColor(android.graphics.Color.parseColor("#4CAF50"))
            binding.amountText.text = CurrencyFormatter.format(income.amount)
            binding.dateText.text = formatJalaliDate(income.date)
            binding.descriptionText.text = income.description

            val saleReturns = returnsBySale[income.id].orEmpty()
            val returnedRevenue = saleReturns.sumOf { it.revenueReversed }
            val returnedCost = saleReturns.sumOf { it.costOfGoodsReversed }
            val returnedQuantity = saleReturns.sumOf { it.quantity }
            if (income.isProductSale) {
                binding.profitBadgeText.visibility = View.VISIBLE
                val netRevenue = (income.amount - returnedRevenue).coerceAtLeast(0.0)
                val netCost = (income.costOfGoods - returnedCost).coerceAtLeast(0.0)
                val returnLabel = if (saleReturns.isNotEmpty()) {
                    " · برگشت تجمعی: ${CurrencyFormatter.format(returnedRevenue)} / ${plain(returnedQuantity)} واحد"
                } else ""
                val costLabel = if (income.costOfGoods > 0.0) CurrencyFormatter.format(netCost, "") else "ثبت نشده"
                val profitLabel = if (income.costOfGoods > 0.0) {
                    CurrencyFormatter.format(netRevenue - netCost, "")
                } else "نامشخص"
                binding.profitBadgeText.text =
                    "فروش کالا$returnLabel · بهای تمام‌شده خالص: $costLabel · سود باقی‌مانده پس از برگشت‌ها: $profitLabel"
            } else {
                binding.profitBadgeText.visibility = View.GONE
            }

            binding.root.setOnClickListener { onItemClick(income) }
            binding.deleteButton.visibility = View.VISIBLE
            binding.deleteButton.setOnClickListener { onDeleteClick(income) }
            val remainingQuantity = (income.productQuantity - returnedQuantity).coerceAtLeast(0.0)
            binding.returnButton.visibility =
                if (income.isProductSale && income.productName.isNotBlank() && remainingQuantity > 1e-9) View.VISIBLE
                else View.GONE
            binding.returnButton.setOnClickListener { onReturnClick(income) }
        }

        fun bindReturn(returned: ProductReturn) {
            val sale = salesById[returned.saleIncomeId]
            binding.sourceText.text = "برگشت کالا · ${sale?.productName?.ifBlank { "کالای فروخته‌شده" } ?: "کالای فروخته‌شده"}"
            binding.amountText.setTextColor(android.graphics.Color.parseColor("#D32F2F"))
            binding.amountText.text = "− ${CurrencyFormatter.format(returned.revenueReversed)}"
            binding.dateText.text = formatJalaliDate(returned.date)
            binding.descriptionText.text = returned.note.ifBlank { "برگشت از فروش شماره ${returned.saleIncomeId}" }
            binding.profitBadgeText.visibility = View.VISIBLE
            val profitReversed = returned.revenueReversed - returned.costOfGoodsReversed
            val costLabel = if (returned.costOfGoodsReversed > 0.0) {
                "اصلاح سود: ${CurrencyFormatter.format(profitReversed)}"
            } else "بهای تمام‌شدهٔ برگشتی نامشخص"
            binding.profitBadgeText.text = "$costLabel · تعداد برگشتی: ${plain(returned.quantity)}"
            binding.root.setOnClickListener(null)
            binding.deleteButton.visibility = View.GONE
            binding.returnButton.visibility = View.GONE
        }

        private fun plain(value: Double): String =
            if (value % 1.0 == 0.0) value.toLong().toString() else String.format(Locale.US, "%.2f", value)

        private fun formatJalaliDate(timestamp: Long): String {
            val (year, month, day) = PersianCalendarHelper.gregorianMillisToJalali(timestamp)
            return PersianCalendarHelper.formatJalali(year, month, day)
        }
    }

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ITEM = 1
    }
}
