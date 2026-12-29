package com.maliar.pro.ui.accounting

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import com.maliar.pro.R
import com.maliar.pro.ui.profile.SubscriptionActivity
import com.maliar.pro.database.Asset
import com.maliar.pro.database.Customer
import com.maliar.pro.database.CustomerLedgerEntry
import com.maliar.pro.database.CustomerLedgerType
import com.maliar.pro.database.LoyaltyTransactionType
import com.maliar.pro.database.CustomerManager
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.Income
import com.maliar.pro.database.ReminderEntity
import com.maliar.pro.database.SmartReminderManager
import com.maliar.pro.utils.AccountSpinnerHelper
import com.maliar.pro.utils.CurrencyFormatter
import com.maliar.pro.utils.CustomerLedgerInsights
import com.maliar.pro.utils.CustomerAnalytics
import com.maliar.pro.utils.CustomerInvoicePdfExporter
import com.maliar.pro.utils.SubscriptionManager
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Compact customer list and ledger UI; no duplicate balance or cash ledger is maintained here. */
class CustomerLedgerFragment : Fragment() {
    private val manager by lazy { CustomerManager(requireContext()) }
    private lateinit var content: LinearLayout
    private var observer: Job? = null
    private var customerAnalyticsGateTracked = false
    private var pendingInvoiceData: CustomerInvoicePdfExporter.InvoiceData? = null
    private val invoicePdfLauncher = registerForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/pdf")
    ) { uri ->
        val data = pendingInvoiceData
        pendingInvoiceData = null
        if (uri != null && data != null) {
            viewLifecycleOwner.lifecycleScope.launch {
                runCatching { CustomerInvoicePdfExporter.write(requireContext(), uri, data) }
                    .onSuccess {
                        android.widget.Toast.makeText(requireContext(), "فایل PDF آماده شد.", android.widget.Toast.LENGTH_SHORT).show()
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "application/pdf"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        startActivity(Intent.createChooser(shareIntent, "اشتراک‌گذاری PDF"))
                    }
                    .onFailure { android.widget.Toast.makeText(requireContext(), it.message ?: "ساخت PDF انجام نشد.", android.widget.Toast.LENGTH_LONG).show() }
            }
        }
    }

    override fun onCreateView(inflater: android.view.LayoutInflater, container: ViewGroup?, state: Bundle?): View {
        content = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 24, 32, 48) }
        return ScrollView(requireContext()).apply { addView(content) }
    }

    override fun onViewCreated(view: View, state: Bundle?) {
        super.onViewCreated(view, state)
        showCustomers()
    }

    private fun showCustomers() {
        observer?.cancel()
        content.removeAllViews()
        content.addView(title("مشتریان و حساب نسیه"))
        content.addView(TextView(requireContext()).apply {
            text = "فروش نسیه فقط طلب مشتری را افزایش می‌دهد؛ دریافت وجه فقط به حساب انتخاب‌شده واریز می‌شود."
            setTextColor(color(R.color.text_secondary)); setPadding(0, 4, 0, 12)
        })
        content.addView(android.widget.Button(requireContext()).apply {
            text = "افزودن مشتری"
            setOnClickListener { addCustomerDialog() }
        })
        val rows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 12, 0, 0) }
        content.addView(rows)
        observer = viewLifecycleOwner.lifecycleScope.launch {
            manager.getAll().collectLatest {
                // Highest-debt customers first, matching the "بیشترین بدهکاران" business
                // report requested in the spec; customers with a credit (negative) balance
                // or none sort after debtors, alphabetically among themselves.
                val balances = manager.getBalancesList()
                    .sortedWith(compareByDescending<com.maliar.pro.database.CustomerBalance> { it.balance.coerceAtLeast(0.0) }
                        .thenBy { it.customer.name })
                rows.removeAllViews()
                val now = System.currentTimeMillis()
                // Load each ledger once; both receivables aging and premium segmentation
                // reuse the same local snapshot instead of querying the database twice.
                val entriesByCustomer = balances.associate { item ->
                    item.customer.id to manager.getEntriesList(item.customer.id)
                }
                val aging = balances.map { item ->
                    item to CustomerLedgerInsights.analyze(entriesByCustomer[item.customer.id].orEmpty(), now)
                }
                val overdueCustomers = aging.filter { it.second.overdue > 0.0 }
                val totalOverdue = overdueCustomers.sumOf { it.second.overdue }
                val dueSoon = aging.sumOf { it.second.dueSoon }
                rows.addView(note("گزارش پیگیری مطالبات\nسررسیدگذشته: ${CurrencyFormatter.format(totalOverdue)} · ${overdueCustomers.size} مشتری\nسررسید ۷ روز آینده: ${CurrencyFormatter.format(dueSoon)}"))
                if (overdueCustomers.isNotEmpty()) {
                    rows.addView(note("بدهکاران دارای سررسید گذشته"))
                    overdueCustomers.sortedByDescending { it.second.overdue }.take(3).forEach { (item, insight) ->
                        rows.addView(note("${item.customer.name}: ${CurrencyFormatter.format(insight.overdue)}"))
                    }
                }
                if (SubscriptionManager.isPremium(requireContext())) {
                    val customerInsights = CustomerAnalytics.analyze(balances, entriesByCustomer, now)
                    rows.addView(note("تحليل متقدم مشتریان · پرمیوم"))
                    rows.addView(note("مشتریان وفادار: ${customerInsights.repeatCustomers.size} · در معرض ریزش: ${customerInsights.atRiskCustomers.size} · مشتریان باارزش: ${customerInsights.highValueCustomers.size}"))
                    customerInsights.atRiskCustomers.take(3).forEach { item ->
                        rows.addView(note("نیازمند پیگیری: ${item.customerName} · آخرین خرید ${item.daysSinceLastPurchase} روز قبل"))
                    }
                    customerInsights.highValueCustomers.take(3).forEach { item ->
                        rows.addView(note("مشتری باارزش: ${item.customerName} · خرید ثبت‌شده: ${CurrencyFormatter.format(item.salesTotal)}"))
                    }
                    customerInsights.repeatCustomers.take(3).forEach { item ->
                        rows.addView(note("مشتری وفادار: ${item.customerName} · ${item.purchaseCount} خرید"))
                    }
                } else {
                    if (!customerAnalyticsGateTracked) {
                        SubscriptionManager.trackEvent(requireContext(), "premium_gate_customer_analytics")
                        customerAnalyticsGateTracked = true
                    }
                    rows.addView(note("تحلیل هوشمند مشتریان · پرمیوم\nشناسایی مشتریان وفادار، مشتریان کم‌فعال و در معرض ریزش و مشتریان باارزش؛ تحلیل فقط روی همین گوشی انجام می‌شود."))
                    rows.addView(android.widget.Button(requireContext()).apply {
                        text = "مشاهده امکانات پرمیوم"
                        setOnClickListener {
                            startActivity(Intent(requireContext(), SubscriptionActivity::class.java))
                        }
                    })
                }
                if (balances.isEmpty()) {
                    rows.addView(note("هنوز مشتری ثبت نشده است."))
                } else balances.forEach { item ->
                    rows.addView(TextView(requireContext()).apply {
                        text = "${item.customer.name}\nمانده: ${CurrencyFormatter.format(item.balance)} · خرید: ${CurrencyFormatter.format(item.sales)} · دریافت: ${CurrencyFormatter.format(item.payments)} · برگشت: ${CurrencyFormatter.format(item.returns)}"
                        textSize = 15f; setTextColor(color(R.color.text_primary)); setPadding(16, 16, 16, 16)
                        setOnClickListener { showCustomer(item.customer) }
                    })
                }
            }
        }
    }

    private fun showCustomer(customer: Customer) {
        observer?.cancel()
        content.removeAllViews()
        content.addView(android.widget.Button(requireContext()).apply { text = "بازگشت به مشتریان"; setOnClickListener { showCustomers() } })
        content.addView(title(customer.name).apply { setPadding(0, 16, 0, 0) })
        val summary = TextView(requireContext()).apply { setTextColor(color(R.color.text_primary)); setPadding(0, 8, 0, 12) }
        content.addView(summary)
        val sale = android.widget.Button(requireContext()).apply { text = "ثبت فروش نسیه"; setOnClickListener { creditSaleDialog(customer) } }
        val cashSale = android.widget.Button(requireContext()).apply { text = "ثبت فروش نقدی"; setOnClickListener { cashSaleDialog(customer) } }
        val payment = android.widget.Button(requireContext()).apply { text = "دریافت وجه"; setOnClickListener { paymentDialog(customer) } }
        val adjustment = android.widget.Button(requireContext()).apply { text = "اصلاح حساب"; setOnClickListener { adjustmentDialog(customer) } }
        val reminder = android.widget.Button(requireContext()).apply { text = "یادآوری پیگیری بدهی"; setOnClickListener { reminderDialog(customer) } }
        val edit = android.widget.Button(requireContext()).apply { text = "ویرایش اطلاعات مشتری"; setOnClickListener { editCustomerDialog(customer) } }
        val delete = android.widget.Button(requireContext()).apply { text = "حذف مشتری"; setOnClickListener { confirmDeleteCustomer(customer) } }
        val loyalty = android.widget.Button(requireContext()).apply {
            text = "امتیاز وفاداری و پاداش"
            setOnClickListener { showLoyaltyDialog(customer) }
        }
        val proForma = android.widget.Button(requireContext()).apply {
            text = "تهیه پیش‌فاکتور PDF"
            setOnClickListener { preInvoiceDialog(customer) }
        }
        content.addView(sale); content.addView(cashSale); content.addView(payment); content.addView(adjustment); content.addView(reminder)
        content.addView(loyalty); content.addView(proForma); content.addView(edit); content.addView(delete)
        content.addView(title("گردش حساب").apply { textSize = 16f; setPadding(0, 16, 0, 4) })
        val rows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
        content.addView(rows)
        observer = viewLifecycleOwner.lifecycleScope.launch {
            manager.getBalance(customer.id).collectLatest { balance ->
                if (balance != null) summary.text = "مانده فعلی: ${CurrencyFormatter.format(balance.balance)}\nکل فروش: ${CurrencyFormatter.format(balance.sales)} · دریافت: ${CurrencyFormatter.format(balance.payments)} · برگشت: ${CurrencyFormatter.format(balance.returns)}"
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            manager.getEntries(customer.id).collectLatest { entries ->
                rows.removeAllViews()
                if (entries.isEmpty()) rows.addView(note("هنوز گردش حسابی ثبت نشده است."))
                else entries.forEach { entry ->
                    val itemRow = LinearLayout(requireContext()).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(12, 8, 12, 8)
                    }
                    itemRow.addView(TextView(requireContext()).apply {
                        text = "${entryLabel(entry.type)} · ${CurrencyFormatter.format(entry.amount)}${entry.note.takeIf { it.isNotBlank() }?.let { "\n$it" } ?: ""}"
                        textSize = 14f; setTextColor(color(R.color.text_primary)); setPadding(4, 8, 4, 8)
                        setOnLongClickListener {
                            if (entry.type == CustomerLedgerType.RETURN) {
                                android.widget.Toast.makeText(requireContext(), "سابقه برگشت کالا جداگانه حذف نمی‌شود.", android.widget.Toast.LENGTH_LONG).show()
                            } else confirmDeleteEntry(entry)
                            true
                        }
                    })
                    if ((entry.type == CustomerLedgerType.CREDIT_SALE || entry.type == CustomerLedgerType.CASH_SALE) && entry.linkedIncomeId != null) {
                        itemRow.addView(android.widget.Button(requireContext()).apply {
                            text = "دریافت فاکتور PDF"
                            setOnClickListener { exportSaleInvoice(customer, entry.linkedIncomeId) }
                        })
                    }
                    rows.addView(itemRow)
                }
            }
        }
    }

    private fun showLoyaltyDialog(customer: Customer) {
        viewLifecycleOwner.lifecycleScope.launch {
            val points = manager.getLoyaltyPoints(customer.id)
            val history = manager.getLoyaltyTransactions(customer.id).first()
            val panel = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(32, 16, 32, 8) }
            panel.addView(note("امتیاز قابل استفاده: $points\nهر ۱۰۰٬۰۰۰ تومان خرید خالص ثبت‌شده: ۱ امتیاز\nبرگشت کالا امتیاز همان خرید را اصلاح می‌کند.\nفقط خریدهای متصل به پرونده این مشتری امتیاز می‌گیرند."))
            panel.addView(note("تاریخچه امتیازها"))
            val historyRows = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL }
            panel.addView(historyRows)
            history.take(30).forEach { item ->
                val label = when (item.type) {
                    LoyaltyTransactionType.EARN -> "کسب امتیاز"
                    LoyaltyTransactionType.RETURN_REVERSAL -> "کسر بابت برگشت"
                    LoyaltyTransactionType.SALE_VOID_REVERSAL -> "ابطال امتیاز فروش حذف‌شده"
                    LoyaltyTransactionType.REDEEM -> "دریافت پاداش"
                }
                historyRows.addView(note("$label · ${if (item.pointsDelta > 0) "+" else ""}${item.pointsDelta} امتیاز\n${item.note}"))
            }
            if (history.isEmpty()) historyRows.addView(note("هنوز امتیازی ثبت نشده است."))
            val scroll = ScrollView(requireContext()).apply { addView(panel) }
            AlertDialog.Builder(requireContext())
                .setTitle("باشگاه مشتریان · ${customer.name}")
                .setView(scroll)
                .setNeutralButton("ثبت پاداش") { _, _ -> redeemLoyaltyDialog(customer, points) }
                .setPositiveButton("بستن", null)
                .show()
        }
    }

    private fun redeemLoyaltyDialog(customer: Customer, availablePoints: Int) {
        if (availablePoints <= 0) {
            android.widget.Toast.makeText(requireContext(), "امتیاز قابل استفاده‌ای وجود ندارد.", android.widget.Toast.LENGTH_SHORT).show()
            return
        }
        val box = formBox()
        val points = field("تعداد امتیاز مصرفی (حداکثر $availablePoints)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER
        }
        val reward = field("شرح پاداش یا تخفیف")
        box.addView(points); box.addView(reward)
        AlertDialog.Builder(requireContext())
            .setTitle("ثبت پاداش با تأیید مدیر")
            .setMessage("امتیاز به‌صورت خودکار معادل پول نیست؛ نوع و ارزش پاداش را مدیر تعیین می‌کند.")
            .setView(box)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("تأیید مدیر و ثبت") { _, _ ->
                val count = points.text.toString().toIntOrNull() ?: 0
                val description = reward.text.toString().trim()
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { manager.redeemLoyaltyPoints(customer.id, count, description, managerApproved = true) }
                        .onSuccess {
                            android.widget.Toast.makeText(requireContext(), "پاداش ثبت شد.", android.widget.Toast.LENGTH_SHORT).show()
                            showLoyaltyDialog(customer)
                        }
                        .onFailure {
                            android.widget.Toast.makeText(requireContext(), it.message ?: "ثبت پاداش انجام نشد.", android.widget.Toast.LENGTH_LONG).show()
                        }
                }
            }.show()
    }

    private fun exportSaleInvoice(customer: Customer, incomeId: Long) {
        viewLifecycleOwner.lifecycleScope.launch {
            val income = AccountingManager(requireContext()).getAllIncomesList().firstOrNull { it.id == incomeId }
            if (income == null) {
                android.widget.Toast.makeText(requireContext(), "اطلاعات فروش برای فاکتور پیدا نشد.", android.widget.Toast.LENGTH_LONG).show()
                return@launch
            }
            val quantity = income.productQuantity.takeIf { it > 0.0 } ?: 1.0
            val unitPrice = if (income.listPrice > 0.0) income.listPrice / quantity else
                ((income.amount + income.discountAmount) / quantity)
            val date = com.maliar.pro.utils.PersianCalendarHelper.gregorianMillisToJalali(income.date)
                .let { "${it.third}/${it.second}/${it.first}" }
            pendingInvoiceData = CustomerInvoicePdfExporter.InvoiceData(
                documentTitle = "فاکتور فروش",
                documentNumber = "MAL-${income.id}",
                customerName = customer.name,
                customerPhone = customer.phoneNumber,
                itemName = income.productName.ifBlank { income.description.ifBlank { income.category.ifBlank { "کالا یا خدمت" } } },
                quantity = quantity,
                unitPrice = unitPrice,
                discount = income.discountAmount,
                total = income.amount,
                date = date,
                note = income.description
            )
            invoicePdfLauncher.launch("invoice-${income.id}.pdf")
        }
    }

    private fun preInvoiceDialog(customer: Customer) {
        val box = formBox()
        val item = field("نام کالا یا خدمت")
        val quantity = field("تعداد").apply {
            setText("1")
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val unitPrice = field("قیمت واحد (تومان)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val discount = field("تخفیف (تومان)").apply {
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setText("0")
        }
        val note = field("توضیحات (اختیاری)")
        box.addView(item); box.addView(quantity); box.addView(unitPrice); box.addView(discount); box.addView(note)
        AlertDialog.Builder(requireContext())
            .setTitle("تهیه پیش‌فاکتور برای ${customer.name}")
            .setView(box)
            .setNegativeButton("لغو", null)
            .setPositiveButton("ساخت PDF") { _, _ ->
                val count = quantity.text.toString().toDoubleOrNull() ?: 0.0
                val price = unitPrice.text.toString().toDoubleOrNull() ?: 0.0
                val off = discount.text.toString().toDoubleOrNull() ?: 0.0
                val subtotal = count * price
                if (item.text.toString().isBlank() || count <= 0 || price <= 0 || off < 0 || off > subtotal) {
                    android.widget.Toast.makeText(requireContext(), "نام کالا، تعداد، قیمت و تخفیف را بررسی کنید.", android.widget.Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val now = System.currentTimeMillis()
                val date = com.maliar.pro.utils.PersianCalendarHelper.gregorianMillisToJalali(now)
                    .let { "${it.third}/${it.second}/${it.first}" }
                pendingInvoiceData = CustomerInvoicePdfExporter.InvoiceData(
                    documentTitle = "پیش‌فاکتور",
                    documentNumber = "PRE-$now",
                    customerName = customer.name,
                    customerPhone = customer.phoneNumber,
                    itemName = item.text.toString().trim(),
                    quantity = count,
                    unitPrice = price,
                    discount = off,
                    total = subtotal - off,
                    date = date,
                    note = note.text.toString().trim()
                )
                invoicePdfLauncher.launch("proforma-$now.pdf")
            }.show()
    }

    private fun addCustomerDialog() {
        val box = formBox()
        val name = field("نام مشتری")
        val phone = field("شماره تماس (اختیاری)")
        val note = field("توضیحات (اختیاری)")
        box.addView(name); box.addView(phone); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("افزودن مشتری").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ذخیره") { _, _ ->
                val title = name.text.toString().trim()
                if (title.isNotBlank()) viewLifecycleOwner.lifecycleScope.launch { manager.add(Customer(name = title, phoneNumber = phone.text.toString().trim(), description = note.text.toString().trim())) }
            }.show()
    }

    private fun editCustomerDialog(customer: Customer) {
        val box = formBox()
        val name = field("نام مشتری").apply { setText(customer.name) }
        val phone = field("شماره تماس (اختیاری)").apply { setText(customer.phoneNumber) }
        val note = field("توضیحات (اختیاری)").apply { setText(customer.description) }
        box.addView(name); box.addView(phone); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("ویرایش مشتری").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ذخیره تغییرات") { _, _ ->
                val updatedName = name.text.toString().trim()
                if (updatedName.isBlank()) {
                    android.widget.Toast.makeText(requireContext(), "نام مشتری نمی‌تواند خالی باشد.", android.widget.Toast.LENGTH_LONG).show()
                } else {
                    viewLifecycleOwner.lifecycleScope.launch {
                        val updated = customer.copy(
                            name = updatedName,
                            phoneNumber = phone.text.toString().trim(),
                            description = note.text.toString().trim()
                        )
                        manager.update(updated)
                        android.widget.Toast.makeText(requireContext(), "اطلاعات مشتری ویرایش شد.", android.widget.Toast.LENGTH_SHORT).show()
                        showCustomer(updated)
                    }
                }
            }.show()
    }

    private fun confirmDeleteCustomer(customer: Customer) {
        AlertDialog.Builder(requireContext())
            .setTitle("حذف مشتری")
            .setMessage("مشتری «${customer.name}» حذف شود؟ اگر برای او گردش حساب ثبت شده باشد، حذف کامل انجام نمی‌شود تا سوابق مالی محفوظ بماند.")
            .setNegativeButton("انصراف", null)
            .setPositiveButton("حذف") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    val deleted = manager.delete(customer)
                    if (deleted) {
                        android.widget.Toast.makeText(requireContext(), "مشتری حذف شد.", android.widget.Toast.LENGTH_SHORT).show()
                        showCustomers()
                    } else {
                        AlertDialog.Builder(requireContext())
                            .setTitle("امکان حذف وجود ندارد")
                            .setMessage("برای این مشتری سابقه فروش، دریافت وجه یا گردش حساب ثبت شده است. برای حفظ سوابق مالی، حذف کامل مجاز نیست؛ می‌توانید نام و اطلاعات تماس او را ویرایش کنید.")
                            .setPositiveButton("متوجه شدم", null)
                            .show()
                    }
                }
            }.show()
    }

    private fun creditSaleDialog(customer: Customer) {
        val box = formBox()
        val amount = field("مبلغ فروش")
        val product = field("نام کالا (اختیاری؛ برای کسر موجودی)")
        val cost = field("بهای تمام‌شده (اختیاری)")
        val dueDays = field("مهلت پرداخت به روز (اختیاری؛ مثلاً ۷)")
        val note = field("یادداشت")
        box.addView(amount); box.addView(product); box.addView(cost); box.addView(dueDays); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("فروش نسیه به ${customer.name}").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ثبت") { _, _ ->
                val value = amount.text.toString().toDoubleOrNull() ?: 0.0
                if (value > 0) viewLifecycleOwner.lifecycleScope.launch {
                    manager.addCreditSale(customer.id, Income(
                        amount = value, description = note.text.toString().trim(), date = System.currentTimeMillis(),
                        category = "فروش نسیه", isProductSale = product.text.toString().trim().isNotBlank(),
                        productName = product.text.toString().trim(), costOfGoods = cost.text.toString().toDoubleOrNull() ?: 0.0
                    ), note.text.toString().trim(), dueDays.text.toString().toIntOrNull()?.coerceIn(1, 365)?.let { System.currentTimeMillis() + it * 24L * 60 * 60 * 1000 })
                }
            }.show()
    }

    private fun cashSaleDialog(customer: Customer) {
        val box = formBox()
        val amount = field("مبلغ فروش نقدی")
        val product = field("نام کالا (اختیاری؛ برای کسر موجودی)")
        val cost = field("بهای تمام‌شده (اختیاری)")
        val note = field("یادداشت")
        val spinner = Spinner(requireContext())
        var accounts: List<Asset> = emptyList()
        AccountSpinnerHelper.populate(requireContext(), spinner) { accounts = it }
        box.addView(amount); box.addView(product); box.addView(cost); box.addView(spinner); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("فروش نقدی به ${customer.name}").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ثبت") { _, _ ->
                val value = amount.text.toString().toDoubleOrNull() ?: 0.0
                val accountId = AccountSpinnerHelper.selectedAccountId(spinner, accounts)
                if (value <= 0.0 || accountId == null) {
                    android.widget.Toast.makeText(requireContext(), "مبلغ معتبر و حساب دریافت وجه را انتخاب کنید.", android.widget.Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { manager.addCashSale(customer.id, Income(
                        amount = value,
                        description = note.text.toString().trim().ifBlank { "فروش نقدی به ${customer.name}" },
                        date = System.currentTimeMillis(), category = "فروش نقدی", accountId = accountId,
                        isProductSale = product.text.toString().trim().isNotBlank(),
                        productName = product.text.toString().trim(),
                        costOfGoods = cost.text.toString().toDoubleOrNull() ?: 0.0
                    ), note.text.toString().trim()) }
                        .onFailure { android.widget.Toast.makeText(requireContext(), it.message ?: "ثبت فروش نقدی انجام نشد.", android.widget.Toast.LENGTH_LONG).show() }
                }
            }.show()
    }

    private fun paymentDialog(customer: Customer) {
        val box = formBox()
        val amount = field("مبلغ دریافت")
        val note = field("یادداشت")
        val spinner = Spinner(requireContext())
        var accounts: List<Asset> = emptyList()
        AccountSpinnerHelper.populate(requireContext(), spinner) { accounts = it }
        box.addView(amount); box.addView(spinner); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("دریافت وجه از ${customer.name}").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ثبت") { _, _ ->
                val value = amount.text.toString().toDoubleOrNull() ?: 0.0
                if (value > 0) viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { manager.receivePayment(customer.id, value, AccountSpinnerHelper.selectedAccountId(spinner, accounts), note.text.toString().trim()) }
                }
            }.show()
    }

    private fun adjustmentDialog(customer: Customer) {
        val box = formBox()
        val amount = field("مبلغ اصلاح (مثبت: افزایش طلب، منفی: کاهش طلب)")
        val note = field("علت اصلاح")
        box.addView(amount); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("اصلاح حساب ${customer.name}").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ثبت") { _, _ ->
                val value = amount.text.toString().toDoubleOrNull() ?: 0.0
                if (value != 0.0 && note.text.toString().trim().isNotBlank()) viewLifecycleOwner.lifecycleScope.launch {
                    manager.addAdjustment(customer.id, value, note.text.toString().trim())
                }
            }.show()
    }

    private fun reminderDialog(customer: Customer) {
        val box = formBox()
        val days = field("تعداد روز تا یادآوری (پیش‌فرض ۷)")
        val note = field("متن یادآوری (اختیاری)")
        box.addView(days); box.addView(note)
        AlertDialog.Builder(requireContext()).setTitle("یادآوری پیگیری ${customer.name}").setView(box)
            .setNegativeButton("لغو", null).setPositiveButton("ثبت") { _, _ ->
                val afterDays = (days.text.toString().toIntOrNull() ?: 7).coerceIn(1, 365)
                viewLifecycleOwner.lifecycleScope.launch {
                    SmartReminderManager(requireContext()).addReminder(ReminderEntity(
                        title = "پیگیری بدهی مشتری: ${customer.name}",
                        description = note.text.toString().trim().ifBlank { "مانده حساب مشتری را بررسی کنید." },
                        triggerTime = System.currentTimeMillis() + afterDays * 24L * 60 * 60 * 1000,
                        category = "مشتریان",
                        relatedPerson = customer.name,
                        contactPhoneNumber = customer.phoneNumber
                    ))
                }
            }.show()
    }

    private fun confirmDeleteEntry(entry: CustomerLedgerEntry) {
        AlertDialog.Builder(requireContext()).setTitle("حذف گردش حساب")
            .setMessage("این عملیات و اثر مالی وابسته به آن اصلاح می‌شود.")
            .setNegativeButton("لغو", null).setPositiveButton("حذف") { _, _ ->
                viewLifecycleOwner.lifecycleScope.launch {
                    runCatching { manager.deleteEntry(entry) }
                        .onFailure {
                            android.widget.Toast.makeText(
                                requireContext(),
                                "این گردش قابل حذف نیست؛ ممکن است فروش سابقه برگشت کالا داشته باشد.",
                                android.widget.Toast.LENGTH_LONG
                            ).show()
                        }
                }
            }.show()
    }

    private fun entryLabel(type: CustomerLedgerType) = when (type) { CustomerLedgerType.CREDIT_SALE -> "فروش نسیه"; CustomerLedgerType.CASH_SALE -> "فروش نقدی"; CustomerLedgerType.PAYMENT -> "دریافت وجه"; CustomerLedgerType.ADJUSTMENT -> "اصلاح حساب"; CustomerLedgerType.RETURN -> "برگشت کالا" }
    private fun title(value: String) = TextView(requireContext()).apply { text = value; textSize = 20f; setTypeface(null, 1); setTextColor(color(R.color.text_primary)) }
    private fun note(value: String) = TextView(requireContext()).apply { text = value; setTextColor(color(R.color.text_secondary)); setPadding(16, 16, 16, 16) }
    private fun formBox() = LinearLayout(requireContext()).apply { orientation = LinearLayout.VERTICAL; setPadding(36, 12, 36, 12) }
    private fun field(hint: String) = EditText(requireContext()).apply { this.hint = hint }
    private fun color(res: Int) = androidx.core.content.ContextCompat.getColor(requireContext(), res)
}
