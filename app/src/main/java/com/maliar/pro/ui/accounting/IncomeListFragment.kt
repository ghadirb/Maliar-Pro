package com.maliar.pro.ui.accounting

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.fragment.app.Fragment
import androidx.fragment.app.viewModels
import androidx.lifecycle.lifecycleScope
import androidx.recyclerview.widget.LinearLayoutManager
import com.maliar.pro.adapters.IncomeAdapter
import com.maliar.pro.databinding.FragmentIncomeListBinding
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.dialogs.AddIncomeDialog
import com.maliar.pro.dialogs.EditIncomeDialog
import com.maliar.pro.dialogs.ProductReturnDialog
import com.maliar.pro.viewmodels.AccountingViewModel
import com.maliar.pro.viewmodels.AccountingViewModelFactory
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.combine
import com.maliar.pro.utils.PersianCalendarHelper

class IncomeListFragment : Fragment() {
    private lateinit var binding: FragmentIncomeListBinding
    private lateinit var adapter: IncomeAdapter
    private var allIncomes: List<com.maliar.pro.database.Income> = emptyList()
    private var allReturns: List<com.maliar.pro.database.ProductReturn> = emptyList()
    private var selectedMonth: Pair<Int, Int>? = null
    private val accountingManager by lazy { AccountingManager(requireContext()) }
    private val viewModel: AccountingViewModel by viewModels {
        AccountingViewModelFactory(AccountingManager(requireContext()))
    }

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View {
        binding = FragmentIncomeListBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        adapter = IncomeAdapter(
            onItemClick = { showEditIncomeDialog(it) },
            onDeleteClick = { deleteIncome(it) },
            onReturnClick = { income -> ProductReturnDialog(requireContext(), income).show() }
        )
        binding.incomeRecyclerView.layoutManager = LinearLayoutManager(requireContext())
        binding.incomeRecyclerView.adapter = adapter
        binding.addIncomeFab.setOnClickListener { AddIncomeDialog(requireContext(), viewModel).show() }
        binding.incomeMonthFilterButton.setOnClickListener { showMonthPicker() }
        loadIncomes()
    }

    private fun showEditIncomeDialog(income: com.maliar.pro.database.Income) {
        lifecycleScope.launch {
            if (accountingManager.getProductReturnsForSale(income.id).isNotEmpty()) {
                android.widget.Toast.makeText(requireContext(), "فروشی که برگشت دارد برای حفظ سوابق قابل ویرایش نیست.", android.widget.Toast.LENGTH_LONG).show()
            } else {
                EditIncomeDialog(requireContext(), viewModel, income).show()
            }
        }
    }

    private fun loadIncomes() {
        lifecycleScope.launch {
            combine(viewModel.incomeList, accountingManager.getAllProductReturns()) { incomes, returns ->
                incomes to returns
            }.collect { (incomes, returns) ->
                allIncomes = incomes
                allReturns = returns
                val visible = selectedMonth?.let { (y, m) ->
                    incomes.filter { item ->
                        PersianCalendarHelper.gregorianMillisToJalali(item.date).let { d -> d.first == y && d.second == m }
                    }
                } ?: incomes
                val visibleReturns = selectedMonth?.let { (y, m) ->
                    returns.filter { returned ->
                        PersianCalendarHelper.gregorianMillisToJalali(returned.date).let { d -> d.first == y && d.second == m }
                    }
                } ?: returns
                adapter.submitList(visible, visibleReturns, incomes, returns)
            }
        }
    }

    private fun showMonthPicker() {
        val year = android.widget.EditText(requireContext()).apply { hint = "سال شمسی"; inputType = 2 }
        val month = android.widget.EditText(requireContext()).apply { hint = "ماه ۱ تا ۱۲"; inputType = 2 }
        val box = android.widget.LinearLayout(requireContext()).apply { orientation = 1; addView(year); addView(month) }
        androidx.appcompat.app.AlertDialog.Builder(requireContext()).setTitle("انتخاب ماه و سال")
            .setView(box).setNegativeButton("پاک کردن فیلتر") { _, _ -> selectedMonth = null; binding.incomeFilterLabel.text = "همه درآمدها"; adapter.submitList(allIncomes, allReturns, allIncomes, allReturns) }
            .setPositiveButton("نمایش") { _, _ ->
                val y = year.text.toString().toIntOrNull(); val m = month.text.toString().toIntOrNull()
                if (y == null || m == null || m !in 1..12) return@setPositiveButton
                selectedMonth = y to m; binding.incomeFilterLabel.text = "درآمدهای $m/$y"
                val visibleIncomes = allIncomes.filter { PersianCalendarHelper.gregorianMillisToJalali(it.date).let { d -> d.first == y && d.second == m } }
                val visibleReturns = allReturns.filter { PersianCalendarHelper.gregorianMillisToJalali(it.date).let { d -> d.first == y && d.second == m } }
                adapter.submitList(visibleIncomes, visibleReturns, allIncomes, allReturns)
            }.show()
    }

    private fun deleteIncome(income: com.maliar.pro.database.Income) {
        lifecycleScope.launch {
            if (accountingManager.getProductReturnsForSale(income.id).isNotEmpty()) {
                android.widget.Toast.makeText(requireContext(), "فروشی که برگشت دارد قابل حذف نیست؛ سابقهٔ مالی حفظ می‌شود.", android.widget.Toast.LENGTH_LONG).show()
            } else {
                viewModel.deleteIncome(income)
            }
        }
    }
}
