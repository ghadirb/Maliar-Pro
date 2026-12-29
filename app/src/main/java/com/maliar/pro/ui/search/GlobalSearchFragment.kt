package com.maliar.pro.ui.search

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.BusinessManager
import com.maliar.pro.database.CustomerManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Read-only search across existing customer, accounting and inventory records. */
class GlobalSearchFragment : Fragment() {
    private data class SearchRecord(val category: String, val title: String, val detail: String) {
        val searchable: String get() = normalizeSearchText("$category $title $detail")
    }

    private lateinit var queryInput: EditText
    private lateinit var resultContainer: LinearLayout
    private lateinit var statusText: TextView
    private var records: List<SearchRecord> = emptyList()

    override fun onCreateView(inflater: LayoutInflater, parent: ViewGroup?, state: Bundle?): View {
        val context = requireContext()
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 20, 20, 28)
        }
        root.addView(TextView(context).apply {
            text = "جست‌وجوی سراسری"
            textSize = 22f
            setTextColor(0xFF202124.toInt())
            setPadding(0, 0, 0, 12)
        })
        queryInput = EditText(context).apply {
            hint = "نام مشتری، کالا، شرح درآمد یا هزینه..."
            setSingleLine(true)
            setPadding(16, 12, 16, 12)
        }
        root.addView(queryInput, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ))
        statusText = TextView(context).apply {
            text = "در حال دریافت اطلاعات..."
            textSize = 13f
            setPadding(4, 12, 4, 8)
        }
        root.addView(statusText)
        val scroll = ScrollView(context)
        resultContainer = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        scroll.addView(resultContainer)
        root.addView(scroll, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f
        ))
        return root
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        queryInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                render(s?.toString().orEmpty())
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })
        val appContext = requireContext().applicationContext
        viewLifecycleOwner.lifecycleScope.launch {
            try {
                records = withContext(Dispatchers.IO) {
                    val accounting = AccountingManager(appContext)
                    val customers = CustomerManager(appContext)
                    val business = BusinessManager(appContext)
                    buildList {
                        customers.getAll().first().forEach { customer ->
                            add(SearchRecord("مشتری", customer.name,
                                listOf(customer.phoneNumber, customer.description).filter { it.isNotBlank() }.joinToString(" · ")))
                        }
                        accounting.getAllIncomesList().forEach { income ->
                            add(SearchRecord("درآمد", income.description.ifBlank { income.category.ifBlank { "درآمد" } },
                                listOf(income.category, income.productName, income.amount.toLong().toString()).filter { it.isNotBlank() }.joinToString(" · ")))
                        }
                        accounting.getAllExpensesList().forEach { expense ->
                            add(SearchRecord("هزینه", expense.description.ifBlank { expense.category.ifBlank { "هزینه" } },
                                listOf(expense.category, expense.amount.toLong().toString()).filter { it.isNotBlank() }.joinToString(" · ")))
                        }
                        business.getInventory().first().forEach { item ->
                            add(SearchRecord("موجودی کالا", item.name,
                                "موجودی: ${item.quantity} · میانگین بهای خرید: ${item.averageUnitCost.toLong()}"))
                        }
                        business.getTransactions().first().forEach { item ->
                            val label = item.productName.ifBlank { item.description.ifBlank { item.type.name } }
                            add(SearchRecord("تراکنش کسب‌وکار", label,
                                listOf(item.supplier, item.description, item.amount.toLong().toString()).filter { it.isNotBlank() }.joinToString(" · ")))
                        }
                    }
                }
                statusText.text = "جست‌وجو در ${records.size} رکورد موجود · فقط خواندنی"
                render(queryInput.text?.toString().orEmpty())
            } catch (error: Exception) {
                statusText.text = "دریافت اطلاعات ناموفق بود. دوباره وارد این بخش شوید."
            }
        }
    }

    private fun render(rawQuery: String) {
        if (!::resultContainer.isInitialized) return
        val query = normalizeSearchText(rawQuery)
        resultContainer.removeAllViews()
        if (query.isBlank()) {
            statusText.text = "برای شروع، نام یا بخشی از شرح موردنظر را بنویسید."
            return
        }
        val matches = records.asSequence().filter { it.searchable.contains(query) }.take(100).toList()
        statusText.text = if (matches.isEmpty()) "موردی پیدا نشد." else "${matches.size} نتیجه${if (matches.size == 100) " (نمایش حداکثر ۱۰۰ مورد)" else ""}"
        matches.forEach { item ->
            resultContainer.addView(LinearLayout(requireContext()).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(14, 12, 14, 12)
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0xFFF4F5F7.toInt())
                    cornerRadius = 18f
                }
                val categoryView = TextView(requireContext()).apply {
                    text = item.category
                    textSize = 11f
                    setTextColor(0xFF5F6368.toInt())
                }
                val titleView = TextView(requireContext()).apply {
                    text = item.title
                    textSize = 16f
                    setTextColor(0xFF202124.toInt())
                    setPadding(0, 3, 0, 2)
                }
                val detailView = TextView(requireContext()).apply {
                    text = item.detail
                    textSize = 12f
                    setTextColor(0xFF5F6368.toInt())
                }
                addView(categoryView); addView(titleView); addView(detailView)
            }, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = 8 })
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase()
        .replace('ي', 'ی').replace('ك', 'ک').replace("‌", " ")
        .replace(Regex("\\s+"), " ")
}

private fun normalizeSearchText(value: String): String = value.trim().lowercase()
    .replace('ي', 'ی').replace('ك', 'ک').replace("‌", " ")
    .replace(Regex("\\s+"), " ")
