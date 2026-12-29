package com.maliar.pro.ui.sms

import android.Manifest
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Bundle
import android.provider.Telephony
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.ArrayAdapter
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.Asset
import com.maliar.pro.database.AssetType
import com.maliar.pro.database.Expense
import com.maliar.pro.database.Income
import com.maliar.pro.database.FinancialStatusManager
import com.maliar.pro.sms.BankSmsParser
import com.maliar.pro.sms.ParsedBankSms
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * User-initiated bank SMS import.
 *
 * Raw SMS text is inspected in memory only. Import requires a second, explicit
 * confirmation. A local SHA-256 fingerprint is saved after each successful insert
 * solely to prevent duplicate imports; no message body is persisted or transmitted.
 */
class BankSmsImportActivity : AppCompatActivity() {
    private data class Candidate(
        val fingerprint: String,
        val transaction: ParsedBankSms,
        val alreadyImported: Boolean = false
    )

    private data class CandidateControls(
        val candidate: Candidate,
        val card: MaterialCardView,
        val include: CheckBox,
        val account: Spinner,
        val category: EditText,
        val rememberConnection: CheckBox,
        val syncBalance: CheckBox
    )

    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private lateinit var importButton: Button
    private val controls = mutableListOf<CandidateControls>()
    private var accounts: List<Asset> = emptyList()

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) readAndPreview() else {
            status.text = "مجوز خواندن پیامک داده نشد. هیچ پیامکی خوانده نشده است."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "ورود پیامک بانکی"
        buildScreen()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(content)
        setContentView(scroll)

        content.addView(TextView(this).apply {
            text = "تشخیص و ثبت پیامک‌های بانکی"
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })

        content.addView(TextView(this).apply {
            text = "با اجازه شما، فقط هنگام فشردن دکمه بررسی، پیامک‌های صندوق ورودی روی همین گوشی خوانده می‌شوند. متن پیامک‌ها ذخیره یا ارسال نمی‌شود. پس از بررسی، فقط موارد انتخاب‌شده و تأییدشده در سوابق درآمد و هزینه ثبت می‌شوند. می‌توانید فرستنده و شماره حساب را به یکی از حساب‌های «حساب‌های من» وصل کنید و این اتصال را برای دفعات بعد به خاطر بسپارید. اگر پیامک مانده حساب را اعلام کند، جایگزینی مانده فقط با تیک جداگانه شما انجام می‌شود. مبلغ پیامک بانک‌های ایرانی از ریال به تومان تبدیل می‌شود."
            textSize = 14f
            setPadding(0, dp(10), 0, dp(14))
        })

        val scan = Button(this).apply {
            text = "بررسی پیامک‌های بانکی"
            isEnabled = isFeatureEnabled()
            setOnClickListener { requestAndScan() }
        }
        content.addView(scan)

        status = TextView(this).apply {
            text = "برای شروع، دکمه بالا را بزنید."
            textSize = 14f
            setPadding(0, dp(14), 0, dp(10))
        }
        content.addView(status)
    }

    private fun isFeatureEnabled(): Boolean =
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(FEATURE_ENABLED_KEY, false)

    private fun requestAndScan() {
        if (!isFeatureEnabled()) {
            status.text = "ابتدا در تنظیمات مالیار گزینه «اجازه بررسی پیامک بانکی» را فعال کنید."
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            readAndPreview()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("اجازه خواندن پیامک‌ها")
            .setMessage("برای پیدا کردن تراکنش‌های بانکی، اندروید مجوز خواندن پیامک‌ها را درخواست می‌کند. خواندن فقط با اقدام مستقیم شما انجام می‌شود؛ پیامک‌ها به سرور ارسال نمی‌شوند.")
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ادامه") { _, _ ->
                permissionLauncher.launch(Manifest.permission.READ_SMS)
            }
            .show()
    }

    private fun readAndPreview() {
        if (!isFeatureEnabled()) {
            status.text = "قابلیت بررسی پیامک بانکی غیرفعال شده است. آن را از تنظیمات دوباره فعال کنید."
            return
        }
        status.text = "در حال بررسی محلی پیامک‌ها..."
        clearResults()
        lifecycleScope.launch {
            val result = withContext(Dispatchers.IO) { scanInbox() }
            if (isFinishing || isDestroyed) return@launch
            if (result.second != null) {
                status.text = result.second
                return@launch
            }
            accounts = withContext(Dispatchers.IO) {
                runCatching { FinancialStatusManager(applicationContext).getAllAssetsList() }
                    .getOrDefault(emptyList())
                    .filter { it.type == AssetType.BANK_ACCOUNT || it.type == AssetType.CASH }
            }
            val matches = result.first.sortedByDescending { it.transaction.timestamp }
            status.text = "پیامک‌های بانکی قابل بررسی در ۹۰ روز اخیر: ${matches.size}\nموارد قبلاً ثبت‌شده فقط برای همگام‌سازی مانده نشان داده می‌شوند و دوباره وارد حسابداری نمی‌شوند."
            if (matches.isEmpty()) {
                addResultText("پیامک بانکی جدیدی برای ثبت پیدا نشد. اگر قالب بانک دیگری پشتیبانی نشود، نام فرستنده و متن نمونه را می‌توان برای افزودن الگوی آن بررسی کرد.")
                return@launch
            }
            matches.forEach { addCandidateCard(it) }
            importButton = Button(this@BankSmsImportActivity).apply {
                text = "تأیید ثبت و همگام‌سازی انتخاب‌ها"
                setOnClickListener { confirmImport() }
            }
            content.addView(importButton)
            addResultText("نکته: واریزها در درآمد و برداشت‌ها در هزینه ثبت می‌شوند. اگر تراکنش صرفاً انتقال بین دو حساب متعلق به خودتان است، فعلاً آن ردیف را انتخاب نکنید؛ این نسخه هنوز انتقال داخلی دوطرفه را جداگانه ثبت نمی‌کند و نباید آن را درآمد یا هزینه واقعی حساب کرد.")
        }
    }

    private fun scanInbox(): Pair<List<Candidate>, String?> {
        val cutoff = System.currentTimeMillis() - 90L * 24L * 60L * 60L * 1000L
        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val processed = preferences.getStringSet(PROCESSED_HASHES_KEY, emptySet()).orEmpty()
        val seen = HashSet<String>()
        val matches = mutableListOf<Candidate>()
        try {
            // Keep the projection and query shape compatible with the original working
            // implementation used on Android 10 devices. Do not request optional columns.
            val projection = arrayOf(
                Telephony.Sms.ADDRESS,
                Telephony.Sms.BODY,
                Telephony.Sms.DATE
            )
            val cursor: Cursor? = contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(cutoff.toString()),
                "${Telephony.Sms.DATE} DESC"
            )
            cursor?.use {
                val addressIndex = it.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIndex = it.getColumnIndex(Telephony.Sms.BODY)
                val dateIndex = it.getColumnIndex(Telephony.Sms.DATE)
                if (addressIndex < 0 || bodyIndex < 0 || dateIndex < 0) {
                    throw IllegalStateException("SMS provider did not return the requested columns")
                }
                while (it.moveToNext()) {
                    val sender = it.getString(addressIndex).orEmpty()
                    val body = it.getString(bodyIndex).orEmpty()
                    val timestamp = it.getLong(dateIndex)
                    val fingerprint = fingerprint(sender, body, timestamp)
                    if (!seen.add(fingerprint)) continue
                    val parsed = BankSmsParser.parse(sender, body, timestamp) ?: continue
                    val alreadyImported = fingerprint in processed
                    // Previously imported rows are retained only when they carry an exact
                    // bank balance snapshot, so the user can reconcile balances later
                    // without creating a duplicate income/expense.
                    if (alreadyImported && parsed.balanceToman == null) continue
                    matches += Candidate(fingerprint, parsed, alreadyImported)
                }
            }
            return matches to null
        } catch (_: SecurityException) {
            return emptyList<Candidate>() to "دسترسی خواندن پیامک‌ها در دسترس نیست."
        } catch (_: RuntimeException) {
            return emptyList<Candidate>() to "خواندن پیامک‌ها در این گوشی ممکن نشد."
        }
    }

    private fun addCandidateCard(candidate: Candidate) {
        val item = candidate.transaction
        val isIncome = item.direction == ParsedBankSms.Direction.INCOME
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(2).toFloat()
            setContentPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val toman = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(item.amountToman)
        val rial = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(item.amount)
        val date = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale("fa", "IR")).format(Date(item.timestamp))
        val direction = if (isIncome) "واریز بانکی" else "برداشت بانکی"
        val accountSuffix = item.accountLastDigits?.let { " | حساب: ****$it" }.orEmpty()

        val include = CheckBox(this).apply {
            text = (if (candidate.alreadyImported) "قبلاً ثبت شده | " else "") +
                "$direction | $toman تومان\nمبلغ پیامک: $rial ریال\n${item.sender}  $date$accountSuffix"
            textSize = 14f
            isChecked = !candidate.alreadyImported
            isEnabled = !candidate.alreadyImported
            gravity = Gravity.RIGHT
        }
        panel.addView(include)

        panel.addView(TextView(this).apply {
            text = "حسابی که موجودی آن تغییر کند:"
            textSize = 12f
            setPadding(0, dp(8), 0, dp(3))
        })
        val accountSpinner = Spinner(this)
        val accountNames = listOf("بدون اتصال به حساب") + accounts.map { it.title }
        accountSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            accountNames
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
        val linkKey = connectionKey(item)
        val savedAccountId = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getLong(linkKey, -1L)
        val savedIndex = accounts.indexOfFirst { it.id == savedAccountId }
        val suffixMatches = item.accountLastDigits?.let { suffix ->
            accounts.indices.filter { index ->
                accounts[index].title.filter { it.isDigit() }.takeLast(4) == suffix
            }
        }.orEmpty()
        val matchedAccountIndex = when {
            savedIndex >= 0 -> savedIndex
            suffixMatches.size == 1 -> suffixMatches.single()
            else -> -1
        }
        accountSpinner.setSelection(if (matchedAccountIndex >= 0) matchedAccountIndex + 1 else 0)
        panel.addView(accountSpinner)

        val rememberConnection = CheckBox(this).apply {
            text = if (item.accountLastDigits != null) {
                "اتصال ${item.sender} و حساب ****${item.accountLastDigits} به انتخاب فعلی برای دفعات بعد ذخیره شود."
            } else {
                "اتصال فرستنده ${item.sender} به انتخاب فعلی برای دفعات بعد ذخیره شود؛ شماره حساب مشخص نیست، پس فقط وقتی آن را فعال کنید که این فرستنده به همین حساب تعلق دارد."
            }
            textSize = 12f
            isChecked = savedIndex >= 0 && matchedAccountIndex == savedIndex
        }
        panel.addView(rememberConnection)

        val balanceText = item.balanceToman?.let {
            NumberFormat.getNumberInstance(Locale("fa", "IR")).format(it)
        }
        val syncBalance = CheckBox(this).apply {
            text = if (balanceText != null) {
                "مانده اعلام‌شده بانک ($balanceText تومان) جایگزین موجودی فعلی این حساب بانکی شود؛ فقط در صورت اطمینان از درستی شماره حساب و تاریخ پیامک."
            } else {
                "این پیامک مانده حساب بانکی را اعلام نمی‌کند."
            }
            textSize = 12f
            isEnabled = item.balanceToman != null &&
                accounts.getOrNull(accountSpinner.selectedItemPosition - 1)?.type == AssetType.BANK_ACCOUNT
            isChecked = false
        }
        accountSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                syncBalance.isEnabled = item.balanceToman != null &&
                    accounts.getOrNull(position - 1)?.type == AssetType.BANK_ACCOUNT
                if (!syncBalance.isEnabled) syncBalance.isChecked = false
            }
            override fun onNothingSelected(parent: AdapterView<*>?) {
                syncBalance.isEnabled = false
                syncBalance.isChecked = false
            }
        }
        panel.addView(syncBalance)

        panel.addView(TextView(this).apply {
            text = "دسته‌بندی قابل ویرایش:"
            textSize = 12f
            setPadding(0, dp(8), 0, dp(3))
        })
        val category = EditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine(true)
            setText(if (isIncome) "واریز بانکی" else "برداشت بانکی")
            textSize = 14f
        }
        panel.addView(category)
        card.addView(panel)
        content.addView(card)
        controls += CandidateControls(
            candidate, card, include, accountSpinner, category, rememberConnection, syncBalance
        )
    }

    private fun confirmImport() {
        val selected = controls.filter { it.include.isChecked || it.syncBalance.isChecked }
        if (selected.isEmpty()) {
            Toast.makeText(this, "هیچ تراکنش یا همگام‌سازی مانده‌ای انتخاب نشده است.", Toast.LENGTH_SHORT).show()
            return
        }
        val newTransactions = selected.filter {
            it.include.isChecked && !it.candidate.alreadyImported
        }
        val balanceRows = selected.filter { it.syncBalance.isChecked }
        val total = newTransactions.sumOf { it.candidate.transaction.amountToman }
        val totalText = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(total)
        AlertDialog.Builder(this)
            .setTitle("تأیید ثبت و همگام‌سازی حساب")
            .setMessage(
                "تراکنش جدید برای ثبت: ${newTransactions.size}\n" +
                    "جمع مبالغ تراکنش‌های جدید: $totalText تومان\n" +
                    "مانده حساب برای به‌روزرسانی: ${balanceRows.size}\n\n" +
                    "تراکنش‌های قبلاً ثبت‌شده دوباره وارد حسابداری نمی‌شوند. " +
                    "مانده انتخاب‌شده از پیامک فقط پس از تأیید شما جایگزین مانده فعلی حساب بانکی می‌شود."
            )
            .setNegativeButton("بازبینی", null)
            .setPositiveButton("تأیید") { _, _ -> importSelected(selected) }
            .show()
    }

    private fun importSelected(selected: List<CandidateControls>) {
        importButton.isEnabled = false
        lifecycleScope.launch {
            var imported = 0
            var failed = 0
            val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            val processed = preferences.getStringSet(PROCESSED_HASHES_KEY, emptySet())
                .orEmpty().toMutableSet()
            val manager = AccountingManager(applicationContext)
            // Keep only the newest explicitly accepted bank balance for each linked account.
            val balanceUpdates = linkedMapOf<Long, Pair<Long, Double>>()
            val handledRows = mutableListOf<CandidateControls>()

            selected.forEach { row ->
                val item = row.candidate.transaction
                val shouldImport = row.include.isChecked && !row.candidate.alreadyImported
                val shouldSyncBalance = row.syncBalance.isChecked
                if (!shouldImport && !shouldSyncBalance) return@forEach

                val amountToman = item.amountToman
                if (shouldImport && amountToman <= 0.0) {
                    failed++
                    return@forEach
                }
                val category = row.category.text?.toString()?.trim().orEmpty()
                    .ifBlank {
                        if (item.direction == ParsedBankSms.Direction.INCOME) "واریز بانکی" else "برداشت بانکی"
                    }
                val accountId = if (row.account.selectedItemPosition > 0) {
                    accounts.getOrNull(row.account.selectedItemPosition - 1)?.id
                } else null
                val description = buildString {
                    append(if (item.direction == ParsedBankSms.Direction.INCOME) "واریز از " else "برداشت از ")
                    append(item.sender)
                    item.accountLastDigits?.let { append(" - حساب ****$it") }
                    append(" (ورود از پیامک بانکی)")
                }

                try {
                    if (shouldImport) {
                        withContext(Dispatchers.IO) {
                            when (item.direction) {
                                ParsedBankSms.Direction.INCOME -> manager.addIncome(
                                    Income(
                                        amount = amountToman,
                                        description = description,
                                        date = item.timestamp,
                                        category = category,
                                        accountId = accountId
                                    )
                                )
                                ParsedBankSms.Direction.EXPENSE -> manager.addExpense(
                                    Expense(
                                        amount = amountToman,
                                        description = description,
                                        date = item.timestamp,
                                        category = category,
                                        accountId = accountId
                                    ),
                                    useDefaultAccount = false
                                )
                            }
                        }
                        processed += row.candidate.fingerprint
                        preferences.edit().putStringSet(PROCESSED_HASHES_KEY, processed.toSet()).apply()
                        imported++
                    }

                    if (accountId != null && row.rememberConnection.isChecked) {
                        preferences.edit().putLong(connectionKey(item), accountId).apply()
                    }
                    val snapshot = item.balanceToman
                    if (accountId != null && shouldSyncBalance && snapshot != null) {
                        val previous = balanceUpdates[accountId]
                        if (previous == null || item.timestamp > previous.first) {
                            balanceUpdates[accountId] = item.timestamp to snapshot
                        }
                    }
                    handledRows += row
                } catch (_: Exception) {
                    failed++
                }
            }

            var balancesUpdated = 0
            val financialStatus = FinancialStatusManager(applicationContext)
            balanceUpdates.forEach { (accountId, snapshot) ->
                val updated = withContext(Dispatchers.IO) {
                    financialStatus.setBankAccountBalanceFromSms(accountId, snapshot.second)
                }
                if (updated) balancesUpdated++
            }

            handledRows.forEach { content.removeView(it.card) }
            controls.removeAll(handledRows.toSet())

            status.text = "ثبت انجام شد: $imported تراکنش جدید" +
                (if (balancesUpdated > 0) " | مانده دقیق $balancesUpdated حساب بانکی از جدیدترین پیامک انتخاب‌شده به‌روزرسانی شد." else "") +
                (if (failed > 0) " | ناموفق: $failed مورد." else "")
            importButton.isEnabled = controls.isNotEmpty()
            if (controls.isEmpty()) importButton.visibility = View.GONE
            Toast.makeText(
                this@BankSmsImportActivity,
                "تراکنش ثبت‌شده: $imported | مانده به‌روزشده: $balancesUpdated",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun clearResults() {
        while (content.childCount > 4) content.removeViewAt(4)
        controls.clear()
    }

    private fun addResultText(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 13f
            setPadding(0, dp(12), 0, dp(12))
        })
    }

    private fun connectionKey(item: ParsedBankSms): String {
        val senderKey = item.sender.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        val accountKey = item.accountLastDigits ?: "unknown"
        return "linked_account_${senderKey}_${accountKey}"
    }

    private fun fingerprint(sender: String, body: String, timestamp: Long): String {
        val source = "$sender\n$timestamp\n$body".toByteArray(Charsets.UTF_8)
        return MessageDigest.getInstance("SHA-256")
            .digest(source)
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFERENCES_NAME = "bank_sms_import"
        private const val FEATURE_ENABLED_KEY = "enabled"
        private const val PROCESSED_HASHES_KEY = "processed_message_hashes"
    }
}
