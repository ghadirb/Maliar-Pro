package com.maliar.pro.ui.sms

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.maliar.pro.BuildConfig
import com.google.android.material.card.MaterialCardView
import com.google.gson.Gson
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.AppDatabase
import com.maliar.pro.database.BankSmsImportRecord
import com.maliar.pro.database.BankSmsAccountSyncState
import com.maliar.pro.database.Asset
import com.maliar.pro.database.AssetType
import com.maliar.pro.database.Expense
import com.maliar.pro.database.FinancialStatusManager
import com.maliar.pro.database.Income
import com.maliar.pro.sms.BankSmsLearningParser
import com.maliar.pro.sms.BankSmsLearningRule
import com.maliar.pro.sms.BankSmsBatchPolicy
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
 * User-initiated bank SMS import: explicit Share plus optional Myket-only inbox scan.
 * Inbox access occurs only after a scan button tap and runtime permission grant;
 * there is no scan on launch or in the background. Raw SMS text remains in memory only.
 */
class BankSmsImportActivity : AppCompatActivity() {
    private data class Candidate(
        val fingerprint: String,
        val transaction: ParsedBankSms,
        val alreadyImported: Boolean = false
    )
    private data class PendingSms(val sender: String, val body: String, val receivedAt: Long?)
    private data class InboxSms(val id: Long, val sender: String, val body: String, val receivedAt: Long)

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
    private lateinit var dynamicContent: LinearLayout
    private lateinit var pastedMessageInput: EditText
    private var accounts: List<Asset> = emptyList()
    private var candidateControls: CandidateControls? = null
    private var currentFingerprint: String = ""
    private var currentBody: String = ""
    private var currentSender: String = ""
    // Shared SMS bodies remain in memory only for this explicit import session.
    private val pendingSharedMessages = mutableListOf<PendingSms>()
    private var pendingSharedIndex = 0
    private var autoApplySharedMessages = false
    private var autoSyncLastSharedBalance = false
    private var currentReceivedAt: Long? = null
    private var isInboxBatch = false
    private var pendingLinkedBatchScan = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "پیامک‌های بانکی"
        buildScreen()
        handleIncomingIntent(intent)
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
            text = "ورود انتخابی پیامک بانکی"
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        content.addView(TextView(this).apply {
            text = "روش اشتراک‌گذاری (Share) بدون مجوز پیامک کار می‌کند: اگر برنامه پیامک گوشی پشتیبانی می‌کند، یک یا چند پیام بانکی را انتخاب و با گزینه «اشتراک‌گذاری» به مالیار بفرستید. در نسخه مایکت، روش دوم فقط با روشن‌کردن اجازه اسکن و زدن دکمه اسکن، مجوز READ_SMS را درخواست می‌کند؛ هیچ اسکن خودکار یا پس‌زمینه‌ای وجود ندارد. پیام‌ها فقط در حافظه همین نشست بررسی می‌شوند و متن خام به سرور ارسال یا دائمی ذخیره نمی‌شود. ثبت تراکنش پس از تأیید شما انجام می‌شود؛ ثبت خودکار فقط برای پیام‌های شناخته‌شده و حساب‌های از قبل متصل‌شده، با فعال‌کردن گزینه مربوط ممکن است."
            textSize = 14f
            setPadding(0, dp(10), 0, dp(12))
        })

        status = TextView(this).apply {
            text = "برای ورود پیامک، از برنامه پیامک گوشی یک یا چند پیام را با مالیار به اشتراک بگذارید."
            textSize = 14f
            setPadding(0, dp(8), 0, dp(10))
        }
        content.addView(status)

        val smsPreferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        autoApplySharedMessages = smsPreferences.getBoolean(AUTO_APPLY_SHARED_KEY, false)
        autoSyncLastSharedBalance = smsPreferences.getBoolean(AUTO_SYNC_LAST_BALANCE_KEY, false)
        content.addView(CheckBox(this).apply {
            text = "ثبت خودکار پیامک‌های بانکی شناخته‌شده در روش Share یا اسکن (فقط حساب‌های از قبل متصل‌شده؛ بدون تغییر خودکار موجودی)"
            textSize = 13f
            isChecked = autoApplySharedMessages
            setOnCheckedChangeListener { _, checked ->
                autoApplySharedMessages = checked
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                    .putBoolean(AUTO_APPLY_SHARED_KEY, checked).apply()
            }
        })

        content.addView(CheckBox(this).apply {
            text = "همگام‌سازی خودکار مانده فقط از آخرین پیام انتخاب‌شده (در صورت روشن بودن ثبت خودکار؛ پیام دارای جدیدترین مانده را آخر انتخاب کنید؛ فقط حساب بانکی متصل؛ پیش‌فرض خاموش)"
            textSize = 13f
            isChecked = autoSyncLastSharedBalance
            setOnCheckedChangeListener { _, checked ->
                autoSyncLastSharedBalance = checked
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                    .putBoolean(AUTO_SYNC_LAST_BALANCE_KEY, checked).apply()
            }
        })

        content.addView(CheckBox(this).apply {
            text = "اجازه اسکن صندوق پیامک‌ها فقط وقتی خودم دکمه اسکن را می‌زنم"
            textSize = 13f
            isChecked = smsPreferences.getBoolean(ALLOW_INBOX_SCAN_KEY, false)
            setOnCheckedChangeListener { _, checked ->
                getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                    .putBoolean(ALLOW_INBOX_SCAN_KEY, checked).apply()
            }
        })
        content.addView(Button(this).apply {
            text = "اسکن پیامک‌های بانکی (فقط با درخواست من)"
            setOnClickListener { requestInboxScan() }
        })
        content.addView(Button(this).apply {
            text = "مدیریت حساب‌های متصل و ثبت گروهی مستقل"
            setOnClickListener { showLinkedAccountsManager() }
        })
        content.addView(Button(this).apply {
            text = "راهنمای انتخاب و ارسال پیامک"
            setOnClickListener { showSharingGuide() }
        })

        content.addView(TextView(this).apply {
            text = "اگر برنامه پیامک گزینه اشتراک‌گذاری ندارد، متن پیام را کپی و اینجا وارد کنید:"
            textSize = 13f
            setPadding(0, dp(12), 0, dp(4))
        })
        pastedMessageInput = EditText(this).apply {
            hint = "متن پیامک بانکی را اینجا جای‌گذاری کنید"
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            maxLines = 7
            gravity = Gravity.TOP or Gravity.RIGHT
        }
        content.addView(pastedMessageInput)
        content.addView(Button(this).apply {
            text = "تحلیل پیام کپی‌شده"
            setOnClickListener {
                val body = pastedMessageInput.text?.toString()?.trim().orEmpty()
                if (body.isBlank()) {
                    Toast.makeText(this@BankSmsImportActivity, "ابتدا متن پیامک را جای‌گذاری کنید.", Toast.LENGTH_SHORT).show()
                } else {
                    processMessage("", body)
                    content.post { (content.parent as? ScrollView)?.fullScroll(View.FOCUS_DOWN) }
                }
            }
        })

        dynamicContent = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        content.addView(dynamicContent)
    }

    private fun handleIncomingIntent(incoming: Intent?) {
        if (!isFeatureEnabled()) {
            status.text = "ورود دستی پیامک بانکی در تنظیمات مالیار خاموش است. ابتدا آن را فعال کنید."
            return
        }
        val action = incoming?.action
        if (action != Intent.ACTION_SEND && action != Intent.ACTION_SEND_MULTIPLE) {
            status.text = "پیامی دریافت نشده است. یک یا چند پیام را از برنامه پیامک گوشی با مالیار به اشتراک بگذارید."
            return
        }
        if (incoming.type?.startsWith("text/") != true) {
            status.text = "فقط پیام‌های متنی پشتیبانی می‌شوند."
            return
        }

        val subject = incoming.getStringExtra(Intent.EXTRA_SUBJECT).orEmpty().trim()
        val sharedTexts: List<String> = if (action == Intent.ACTION_SEND_MULTIPLE) {
            @Suppress("DEPRECATION")
            incoming.getCharSequenceArrayListExtra(Intent.EXTRA_TEXT)
                ?.mapNotNull { it?.toString()?.take(MAX_SHARED_TEXT_LENGTH)?.trim()?.takeIf(String::isNotBlank) }
                .orEmpty()
        } else {
            listOfNotNull(
                incoming.getCharSequenceExtra(Intent.EXTRA_TEXT)
                    ?.toString()?.take(MAX_SHARED_TEXT_LENGTH)?.trim()?.takeIf(String::isNotBlank)
            )
        }

        if (sharedTexts.isEmpty()) {
            status.text = "متن پیامک از برنامه مبدأ دریافت نشد. پیام‌ها را با گزینه اشتراک‌گذاری متن ارسال کنید."
            return
        }

        pendingSharedMessages.clear()
        pendingSharedIndex = 0
        isInboxBatch = false
        sharedTexts.forEach { shared ->
            val extracted = extractSenderAndBody(shared)
            val sender = subject.ifBlank { extracted.first }
            val body = extracted.second.ifBlank { shared }
            pendingSharedMessages += PendingSms(sender, body, null)
        }
        if (pendingSharedMessages.size > 1) {
            status.text = "${pendingSharedMessages.size} پیام دریافت شد. هر پیام جداگانه بررسی می‌شود؛ متن‌ها فقط تا پایان همین نشست در حافظه می‌مانند."
        }
        processNextSharedMessage()
    }

    private fun processNextSharedMessage() {
        if (pendingSharedIndex >= pendingSharedMessages.size) {
            pendingSharedMessages.clear()
            pendingSharedIndex = 0
            status.text = "بررسی پیام‌های انتخاب‌شده به پایان رسید."
            dynamicContent.removeAllViews()
            candidateControls = null
            return
        }
        val pending = pendingSharedMessages[pendingSharedIndex++]
        if (pendingSharedMessages.size > 1) {
            status.text = "در حال بررسی پیام ${pendingSharedIndex} از ${pendingSharedMessages.size} ..."
        }
        processMessage(pending.sender, pending.body, pending.receivedAt)
    }

    private fun addNextSharedMessageButton(label: String = "رد شدن از این پیام و بررسی پیام بعدی") {
        if (pendingSharedIndex >= pendingSharedMessages.size) return
        dynamicContent.addView(Button(this).apply {
            text = "$label (${pendingSharedIndex + 1} از ${pendingSharedMessages.size})"
            setOnClickListener { processNextSharedMessage() }
        })
    }

    private fun processMessage(sender: String, body: String, receivedAt: Long? = null) {
        if (!isFeatureEnabled()) {
            status.text = "ورود دستی پیامک بانکی در تنظیمات مالیار خاموش است. ابتدا آن را فعال کنید."
            return
        }
        currentSender = sender.trim()
        currentBody = body.take(MAX_SHARED_TEXT_LENGTH).trim()
        currentReceivedAt = receivedAt
        if (currentBody.isBlank()) {
            status.text = "متن پیامک خالی است."
            return
        }

        status.text = "پیام انتخاب‌شده فقط روی همین گوشی بررسی می‌شود..."
        dynamicContent.removeAllViews()
        lifecycleScope.launch {
            try {
            accounts = withContext(Dispatchers.IO) {
                runCatching { FinancialStatusManager(applicationContext).getAllAssetsList() }
                    .getOrDefault(emptyList())
                    .filter { it.type == AssetType.BANK_ACCOUNT || it.type == AssetType.CASH }
            }

            val now = currentReceivedAt ?: System.currentTimeMillis()
            // The built-in parser infers only the exact supported bank formats when Share omits sender metadata.
            val builtIn = BankSmsParser.parse(currentSender, currentBody, now)
            val learnedRules = loadLearningRules()
            val learned = when {
                currentSender.isNotBlank() -> learnedRules.firstNotNullOfOrNull { rule ->
                    BankSmsLearningParser.parse(currentSender, currentBody, now, rule)
                }
                else -> {
                    // When a share target omits sender details, only a unique learned rule
                    // matching the explicitly selected message can be used.
                    learnedRules.mapNotNull { rule ->
                        BankSmsLearningParser.parse(rule.senderLabel, currentBody, now, rule)
                    }.singleOrNull()
                }
            }

            val parsed = builtIn ?: learned
            if (parsed != null) {
                currentSender = parsed.sender
                currentFingerprint = fingerprint(parsed)
                val importedByPreviousInboxVersion = withContext(Dispatchers.IO) {
                    wasImportedByPreviousInboxVersion(parsed, currentBody)
                }
                val persistedImported = withContext(Dispatchers.IO) {
                    AppDatabase.getDatabase(applicationContext).bankSmsImportDao()
                        .getRecord(currentFingerprint)?.transactionImported == true
                }
                val previousSharedHashes = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                    .getStringSet(PROCESSED_SHARED_HASHES_KEY, emptySet()).orEmpty()
                val legacySharedImported =
                    legacySharedFingerprint(parsed.sender, currentBody) in previousSharedHashes ||
                    legacySharedFingerprint("", currentBody) in previousSharedHashes
                showCandidate(parsed, importedByPreviousInboxVersion || persistedImported || legacySharedImported)
            } else {
                showTrainingForm()
            }
            } catch (_: Exception) {
                dynamicContent.removeAllViews()
                status.text = "تحلیل پیام انجام نشد؛ هنگام بررسی پیام خطایی رخ داد."
                dynamicContent.addView(TextView(this@BankSmsImportActivity).apply {
                    text = "نتیجه تحلیل پیام کپی‌شده\nنمایش نتیجه با خطا روبه‌رو شد. لطفاً پیام را دوباره بررسی کنید."
                    textSize = 14f
                    setPadding(0, dp(12), 0, dp(12))
                })
            }
        }
    }


    /** The inbox is queried only after the user enables the option, taps Scan, and grants READ_SMS. */
    private fun requestInboxScan() {
        if (!isFeatureEnabled()) {
            Toast.makeText(this, "ابتدا ورود پیامک بانکی را در تنظیمات فعال کنید.", Toast.LENGTH_LONG).show()
            return
        }
        if (!getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).getBoolean(ALLOW_INBOX_SCAN_KEY, false)) {
            Toast.makeText(this, "ابتدا گزینه اجازه اسکن دستی را روشن کنید.", Toast.LENGTH_LONG).show()
            return
        }
        if (BuildConfig.STORE_CHANNEL != "myket") {
            AlertDialog.Builder(this).setTitle("اسکن صندوق پیامک")
                .setMessage("این قابلیت فقط در نسخه آزمایشی مخصوص مایکت قرار داده شده است. روش Share در همه نسخه‌ها بدون مجوز پیامک کار می‌کند.")
                .setPositiveButton("باشه", null).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            scanInboxAfterExplicitTap()
        } else {
            AlertDialog.Builder(this)
                .setTitle("اجازه خواندن پیامک‌ها")
                .setMessage("فقط پس از تأیید شما، پیامک‌های صندوق ورودی برای یافتن تراکنش‌های بانکی بررسی می‌شوند. با بازشدن برنامه یا در پس‌زمینه هیچ اسکن خودکاری انجام نمی‌شود. متن پیامک‌ها به سرور ارسال یا به‌صورت دائمی ذخیره نمی‌شود.")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("ادامه و درخواست مجوز") { _, _ ->
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_SMS), SMS_PERMISSION_REQUEST)
                }.show()
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == SMS_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (pendingLinkedBatchScan) {
                    pendingLinkedBatchScan = false
                    scanAndImportLinkedAccountMessages()
                } else {
                    scanInboxAfterExplicitTap()
                }
            } else {
                pendingLinkedBatchScan = false
                status.text = "مجوز خواندن پیامک داده نشد؛ روش Share همچنان بدون این مجوز قابل استفاده است."
            }
        }
    }

    private fun scanInboxAfterExplicitTap() {
        status.text = "در حال یافتن پیامک‌های بانکی؛ فقط به درخواست شما..."
        lifecycleScope.launch {
            val learnedRules = loadLearningRules()
            val messages = withContext(Dispatchers.IO) {
                val rows = mutableListOf<InboxSms>()
                val uri = Uri.parse("content://sms/inbox")
                val projection = arrayOf("_id", "address", "body", "date")
                runCatching {
                    contentResolver.query(uri, projection, null, null, "date DESC")?.use { cursor ->
                        val idCol = cursor.getColumnIndexOrThrow("_id")
                        val senderCol = cursor.getColumnIndexOrThrow("address")
                        val bodyCol = cursor.getColumnIndexOrThrow("body")
                        val dateCol = cursor.getColumnIndexOrThrow("date")
                        while (cursor.moveToNext() && rows.size < MAX_INBOX_BANK_RESULTS) {
                            val body = cursor.getString(bodyCol)?.trim().orEmpty()
                            if (body.isBlank()) continue
                            val sender = cursor.getString(senderCol).orEmpty()
                            val receivedAt = cursor.getLong(dateCol)
                            if (parseRecognizedMessage(sender, body, receivedAt, learnedRules) != null) {
                                rows += InboxSms(cursor.getLong(idCol), sender,
                                    body.take(MAX_SHARED_TEXT_LENGTH), receivedAt)
                            }
                        }
                    }
                }
                rows.sortedBy { it.receivedAt }
            }
            if (messages.isEmpty()) {
                status.text = "در پیامک‌های بررسی‌شده، تراکنش بانکیِ قابل‌شناسایی پیدا نشد. پیام‌های خدماتی و اپراتورها نمایش داده نمی‌شوند."
                return@launch
            }
            showInboxSelection(messages)
            status.append("\nکل صندوق ورودی تا یافتن حداکثر $MAX_INBOX_BANK_RESULTS پیام بانکی بررسی شد.")
        }
    }

    private fun parseRecognizedMessage(
        sender: String,
        body: String,
        timestamp: Long,
        learnedRules: List<BankSmsLearningRule>
    ): ParsedBankSms? {
        return BankSmsParser.parse(sender, body, timestamp)
            ?: learnedRules.firstNotNullOfOrNull { rule ->
                BankSmsLearningParser.parse(sender, body, timestamp, rule)
            }
    }

    private suspend fun showInboxSelection(messages: List<InboxSms>) {
        dynamicContent.removeAllViews()
        candidateControls = null
        status.text = "تراکنش‌های بانکی شناسایی‌شده؛ موارد قبلاً ثبت‌شده مشخص هستند و دوباره قابل انتخاب نیستند."

        val processed = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getStringSet(PROCESSED_SHARED_HASHES_KEY, emptySet()).orEmpty()
        val learnedRules = loadLearningRules()
        val legacyHashes = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getStringSet(LEGACY_PROCESSED_HASHES_KEY, emptySet()).orEmpty()
        val legacyImported = if (legacyHashes.isEmpty()) {
            emptyMap()
        } else {
            withContext(Dispatchers.IO) {
                // Load the ledger once for the whole inbox list instead of issuing a
                // database read for every SMS row.
                val manager = AccountingManager(applicationContext)
                val incomes = manager.getAllIncomesList()
                val expenses = manager.getAllExpensesList()
                messages.associate { sms ->
                    val parsed = parseRecognizedMessage(sms.sender, sms.body, sms.receivedAt, learnedRules)
                    val imported = when (parsed?.direction) {
                        ParsedBankSms.Direction.INCOME -> {
                            val prefix = "واریز از ${parsed.sender}"
                            incomes.any { row ->
                                row.description.startsWith(prefix) &&
                                    kotlin.math.abs(row.amount - parsed.amountToman) < 0.001 &&
                                    legacyFingerprint(parsed.sender, row.date, sms.body) in legacyHashes
                            }
                        }
                        ParsedBankSms.Direction.EXPENSE -> {
                            val prefix = "برداشت از ${parsed.sender}"
                            expenses.any { row ->
                                row.description.startsWith(prefix) &&
                                    kotlin.math.abs(row.amount - parsed.amountToman) < 0.001 &&
                                    legacyFingerprint(parsed.sender, row.date, sms.body) in legacyHashes
                            }
                        }
                        null -> false
                    }
                    sms.id to imported
                }
            }
        }
        val selectable = mutableListOf<InboxSms>()
        val checks = mutableListOf<CheckBox>()
        val formatter = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale.getDefault())

        val summary = TextView(this).apply {
            text = "تعداد پیامک بانکی شناسایی‌شده: ${messages.size}\nپیامک‌های ثبت‌شده دوباره وارد حسابداری نمی‌شوند."
            textSize = 14f
            setPadding(0, dp(4), 0, dp(12))
        }
        dynamicContent.addView(summary)

        messages.forEach { sms ->
            val parsed = parseRecognizedMessage(sms.sender, sms.body, sms.receivedAt, learnedRules)
            val hash = parsed?.let { fingerprint(it) }.orEmpty()
            val persistedImported = if (hash.isBlank()) false else runCatching {
                AppDatabase.getDatabase(applicationContext).bankSmsImportDao()
                    .getRecord(hash)?.transactionImported == true
            }.getOrDefault(false)
            val alreadyImported = hash in processed ||
                legacySharedFingerprint(sms.sender, sms.body) in processed ||
                legacyImported[sms.id] == true || persistedImported
            val card = MaterialCardView(this).apply {
                radius = dp(12).toFloat()
                cardElevation = dp(1).toFloat()
                setContentPadding(dp(12), dp(10), dp(12), dp(10))
                val params = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                layoutParams = params
            }
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutDirection = View.LAYOUT_DIRECTION_RTL
            }
            val amountLabel = parsed?.let {
                val amount = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(it.amountToman)
                "${if (it.direction == ParsedBankSms.Direction.INCOME) "واریز" else "برداشت"} | $amount تومان"
            }.orEmpty()
            val title = TextView(this).apply {
                text = if (alreadyImported) "✓ قبلاً ثبت شده" else amountLabel
                textSize = 14f
                setTypeface(typeface, android.graphics.Typeface.BOLD)
                setPadding(0, 0, 0, dp(3))
            }
            row.addView(title)
            row.addView(TextView(this).apply {
                text = "${sms.sender}  •  ${formatter.format(Date(sms.receivedAt))}"
                textSize = 12f
                setPadding(0, 0, 0, dp(3))
            })
            row.addView(TextView(this).apply {
                text = "متن اصلی پیامک (اعداد بدون تبدیل):\n" + sms.body.replace("\n", " ").take(110)
                textSize = 12f
                setPadding(0, dp(4), 0, 0)
            })

            if (alreadyImported) {
                row.addView(TextView(this).apply {
                    text = "این پیامک قبلاً در مالیار ثبت شده و برای جلوگیری از ثبت تکراری انتخاب نمی‌شود."
                    textSize = 11f
                    setPadding(0, dp(5), 0, 0)
                })
            } else {
                val check = CheckBox(this).apply {
                    text = "انتخاب برای بررسی و ثبت"
                    textSize = 12f
                    isChecked = false
                }
                checks += check
                selectable += sms
                row.addView(check)
            }
            card.addView(row)
            dynamicContent.addView(card)
        }

        val selectAll = Button(this).apply {
            text = "انتخاب همه پیامک‌های ثبت‌نشده"
            isEnabled = checks.isNotEmpty()
            setOnClickListener { checks.forEach { it.isChecked = true } }
        }
        dynamicContent.addView(selectAll)

        dynamicContent.addView(Button(this).apply {
            text = "بررسی پیامک‌های انتخاب‌شده"
            isEnabled = checks.isNotEmpty()
            setOnClickListener {
                val selected = selectable.filterIndexed { index, _ -> checks[index].isChecked }
                if (selected.isEmpty()) {
                    Toast.makeText(this@BankSmsImportActivity, "ابتدا یک پیامک ثبت‌نشده را انتخاب کنید.", Toast.LENGTH_SHORT).show()
                    return@setOnClickListener
                }
                pendingSharedMessages.clear()
                pendingSharedMessages.addAll(selected.map { PendingSms(it.sender, it.body, it.receivedAt) })
                pendingSharedIndex = 0
                isInboxBatch = true
                status.text = "${selected.size} پیامک انتخاب شد؛ به ترتیب زمان واقعی دریافت بررسی می‌شوند."
                processNextSharedMessage()
            }
        })

        dynamicContent.addView(Button(this).apply {
            text = "اسکن دوباره پیامک‌ها"
            setOnClickListener { requestInboxScan() }
        })
    }


    /** Independent third workflow: per-account opt-in and one-tap batch import. */
    private fun showLinkedAccountsManager() {
        lifecycleScope.launch {
            val bankAccounts = withContext(Dispatchers.IO) {
                FinancialStatusManager(applicationContext).getAllAssetsList()
                    .filter { it.type == AssetType.BANK_ACCOUNT }
            }
            val prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            val mappings = prefs.all.filter { (key, value) ->
                key.startsWith("linked_account_") && value is Long &&
                    bankAccounts.any { it.id == value }
            }
            val ids = mappings.values.filterIsInstance<Long>().distinct()
            dynamicContent.removeAllViews()
            status.text = "حساب‌های بانکی متصل"
            dynamicContent.addView(TextView(this@BankSmsImportActivity).apply {
                text = "این روش مستقل از Share و اسکن انتخابی است. فعال‌سازی برای هر حساب جداگانه انجام می‌شود؛ ثبت فقط با زدن دکمه اسکن و هرگز در پس‌زمینه انجام نمی‌شود."
                textSize = 13f
                setPadding(0, dp(4), 0, dp(12))
            })
            if (ids.isEmpty()) {
                dynamicContent.addView(TextView(this@BankSmsImportActivity).apply {
                    text = "حساب متصل بانکی پیدا نشد. ابتدا در روش فعلی یک پیامک را به حساب بانکی وصل و گزینه ذخیره اتصال را فعال کنید."
                    textSize = 14f
                })
            } else {
                ids.forEach { id ->
                    val asset = bankAccounts.first { it.id == id }
                    val count = mappings.values.count { it == id }
                    val linkedIdentifiers = mappings.filterValues { it == id }.keys
                        .map { it.removePrefix("linked_account_") }
                    val toggle = CheckBox(this@BankSmsImportActivity).apply {
                        text = "ثبت گروهی تراکنش‌های این حساب: " + asset.title
                        isChecked = prefs.getBoolean(AUTO_LINKED_ACCOUNT_PREFIX + id, false)
                        setOnCheckedChangeListener { _, checked ->
                            if (!checked) {
                                prefs.edit().putBoolean(AUTO_LINKED_ACCOUNT_PREFIX + id, false).apply()
                            } else if (!prefs.getBoolean(AUTO_LINKED_ACCOUNT_INITIALIZED_PREFIX + id, false)) {
                                isChecked = false
                                AlertDialog.Builder(this@BankSmsImportActivity)
                                    .setTitle("شروع ثبت گروهی " + asset.title)
                                    .setMessage("برای اولین بار، پیامک‌های قبلی هم بررسی شوند یا فقط پیامک‌هایی که از این لحظه به بعد می‌رسند؟")
                                    .setPositiveButton("فقط پیامک‌های جدید") { _, _ ->
                                        prefs.edit()
                                            .putBoolean(AUTO_LINKED_ACCOUNT_PREFIX + id, true)
                                            .putBoolean(AUTO_LINKED_ACCOUNT_INITIALIZED_PREFIX + id, true)
                                            .putLong(AUTO_LINKED_ACCOUNT_SINCE_PREFIX + id, System.currentTimeMillis())
                                            .apply()
                                        isChecked = true
                                    }
                                    .setNeutralButton("پیامک‌های قبلی هم بررسی شوند") { _, _ ->
                                        prefs.edit()
                                            .putBoolean(AUTO_LINKED_ACCOUNT_PREFIX + id, true)
                                            .putBoolean(AUTO_LINKED_ACCOUNT_INITIALIZED_PREFIX + id, true)
                                            .putLong(AUTO_LINKED_ACCOUNT_SINCE_PREFIX + id, 0L)
                                            .apply()
                                        isChecked = true
                                    }
                                    .setNegativeButton("انصراف", null)
                                    .show()
                            } else {
                                prefs.edit().putBoolean(AUTO_LINKED_ACCOUNT_PREFIX + id, true).apply()
                            }
                        }
                    }
                    dynamicContent.addView(MaterialCardView(this@BankSmsImportActivity).apply {
                        radius = dp(12).toFloat()
                        cardElevation = dp(1).toFloat()
                        setContentPadding(dp(12), dp(10), dp(12), dp(10))
                        val panel = LinearLayout(this@BankSmsImportActivity).apply {
                            orientation = LinearLayout.VERTICAL
                            addView(TextView(this@BankSmsImportActivity).apply {
                                text = asset.title
                                textSize = 15f
                                setTypeface(typeface, android.graphics.Typeface.BOLD)
                            })
                            addView(TextView(this@BankSmsImportActivity).apply {
                                text = "اتصال‌های بانکی ذخیره‌شده: " + count + "\nشناسه‌ها: " +
                                    linkedIdentifiers.joinToString("، ") + "\nموجودی فعلی: " +
                                    NumberFormat.getNumberInstance(Locale("fa", "IR")).format(asset.value) + " تومان"
                                textSize = 12f
                            })
                            addView(toggle)
                        }
                        addView(panel)
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    })
                }
                dynamicContent.addView(Button(this@BankSmsImportActivity).apply {
                    text = "اسکن و ثبت گروهی تراکنش‌های جدید حساب‌های فعال"
                    setOnClickListener { requestLinkedBatchScan() }
                })
            }
            dynamicContent.addView(Button(this@BankSmsImportActivity).apply {
                text = "بازگشت"
                setOnClickListener { buildScreen(); handleIncomingIntent(null) }
            })
        }
    }

    private fun requestLinkedBatchScan() {
        if (!isFeatureEnabled()) {
            status.text = "ورود پیامک بانکی در تنظیمات خاموش است."
            return
        }
        if (BuildConfig.STORE_CHANNEL != "myket") {
            AlertDialog.Builder(this).setTitle("ثبت گروهی حساب‌های متصل")
                .setMessage("اسکن صندوق فقط در نسخه مایکت و پس از مجوز صریح کاربر در دسترس است.")
                .setPositiveButton("باشه", null).show()
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            scanAndImportLinkedAccountMessages()
        } else {
            AlertDialog.Builder(this).setTitle("مجوز ثبت گروهی")
                .setMessage("فقط پیامک‌های حساب‌های متصل و فعال‌شده بررسی می‌شوند. متن خام پیامک ذخیره یا ارسال نمی‌شود.")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("ادامه") { _, _ ->
                    pendingLinkedBatchScan = true
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_SMS), SMS_PERMISSION_REQUEST)
                }.show()
        }
    }

    private fun scanAndImportLinkedAccountMessages() {
        status.text = "در حال بررسی پیامک‌های حساب‌های فعال..."
        lifecycleScope.launch {
            var imported = 0
            var duplicates = 0
            var skipped = 0
            var errors = 0
            val rules = loadLearningRules()
            val rows = withContext(Dispatchers.IO) {
                val result = mutableListOf<InboxSms>()
                contentResolver.query(Uri.parse("content://sms/inbox"),
                    arrayOf("_id", "address", "body", "date"), null, null, "date DESC")?.use { cursor ->
                    val id = cursor.getColumnIndexOrThrow("_id")
                    val address = cursor.getColumnIndexOrThrow("address")
                    val bodyIndex = cursor.getColumnIndexOrThrow("body")
                    val date = cursor.getColumnIndexOrThrow("date")
                    var recognizedCount = 0
                    while (cursor.moveToNext() && recognizedCount < MAX_INBOX_BANK_RESULTS) {
                        val body = cursor.getString(bodyIndex)?.trim().orEmpty()
                        if (body.isBlank()) continue
                        val sender = cursor.getString(address).orEmpty()
                        val received = cursor.getLong(date)
                        if (parseRecognizedMessage(sender, body, received, rules) != null) {
                            result += InboxSms(cursor.getLong(id), sender, body.take(MAX_SHARED_TEXT_LENGTH), received)
                            recognizedCount++
                        }
                    }
                }
                result.sortedBy { it.receivedAt }
            }
            val prefs = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            val bankAccounts = withContext(Dispatchers.IO) {
                FinancialStatusManager(applicationContext).getAllAssetsList().filter { it.type == AssetType.BANK_ACCOUNT }
            }
            val db = AppDatabase.getDatabase(applicationContext)
            val dao = db.bankSmsImportDao()
            for (sms in rows) {
                try {
                    val normalizedBody = normalizeDigits(sms.body).replace(" ", "")
                    if (listOf("انتقالوجه", "کارتبهکارت", "انتقالداخلی", "انتقالبهحساب").any { normalizedBody.contains(it) }) {
                        skipped++
                        continue
                    }
                    val item = parseRecognizedMessage(sms.sender, sms.body, sms.receivedAt, rules)
                    if (item == null) {
                        skipped++
                        continue
                    }
                    val accountId = prefs.getLong(connectionKey(item), -1L)
                    val scanSince = prefs.getLong(AUTO_LINKED_ACCOUNT_SINCE_PREFIX + accountId, 0L)
                    if (sms.receivedAt < scanSince) {
                        skipped++
                        continue
                    }
                    if (bankAccounts.none { it.id == accountId } ||
                        !prefs.getBoolean(AUTO_LINKED_ACCOUNT_PREFIX + accountId, false)) {
                        skipped++
                        continue
                    }
                    val fp = fingerprint(item)
                    val oldShared = prefs.getStringSet(PROCESSED_SHARED_HASHES_KEY, emptySet()).orEmpty()
                    val oldInbox = prefs.getStringSet(LEGACY_PROCESSED_HASHES_KEY, emptySet()).orEmpty()
                    if (fp in oldShared ||
                        legacySharedFingerprint(sms.sender, sms.body) in oldShared ||
                        legacySharedFingerprint("", sms.body) in oldShared ||
                        legacyFingerprint(item.sender, item.timestamp, sms.body) in oldInbox ||
                        wasImportedByPreviousInboxVersion(item, sms.body) ||
                        dao.getRecord(fp)?.transactionImported == true) {
                        duplicates++
                        continue
                    }
                    var saved = false
                    db.withTransaction {
                        val old = dao.getRecord(fp)
                        if (old?.transactionImported == true) return@withTransaction
                        if (old == null) dao.insertRecord(BankSmsImportRecord(
                            fingerprint = fp, accountId = accountId,
                            transactionTimestamp = item.timestamp, transactionImported = false
                        ))
                        val last = dao.getAccountSyncState(accountId)
                        val adjustBalance = last == null || item.timestamp > last.lastBalanceTimestamp
                        val description = "تراکنش بانکی " + item.sender + " (ثبت گروهی پیامک)"
                        when (item.direction) {
                            ParsedBankSms.Direction.INCOME -> {
                                db.accountingDao().insertIncome(Income(
                                    amount = item.amountToman,
                                    description = description,
                                    date = item.timestamp,
                                    category = "واریز بانکی",
                                    accountId = accountId
                                ))
                                if (adjustBalance) {
                                    val a = db.financialStatusDao().getAssetById(accountId)
                                    if (a != null) db.financialStatusDao().updateAsset(
                                        a.copy(value = a.value + item.amountToman, updatedAt = System.currentTimeMillis()))
                                }
                            }
                            ParsedBankSms.Direction.EXPENSE -> {
                                db.accountingDao().insertExpense(Expense(
                                    amount = item.amountToman,
                                    description = description,
                                    date = item.timestamp,
                                    category = "برداشت بانکی",
                                    accountId = accountId
                                ))
                                if (adjustBalance) {
                                    val a = db.financialStatusDao().getAssetById(accountId)
                                    if (a != null) db.financialStatusDao().updateAsset(
                                        a.copy(value = a.value - item.amountToman, updatedAt = System.currentTimeMillis()))
                                }
                            }
                        }
                        dao.getRecord(fp)?.let { dao.updateRecord(it.copy(accountId = accountId, transactionImported = true)) }
                        saved = true
                    }
                    if (saved) imported++ else duplicates++
                } catch (_: Exception) {
                    errors++
                }
            }
            if (rows.isNotEmpty()) {
                val latestSeen = rows.maxOf { it.receivedAt }
                bankAccounts.forEach { account ->
                    if (prefs.getBoolean(AUTO_LINKED_ACCOUNT_PREFIX + account.id, false)) {
                        val key = AUTO_LINKED_ACCOUNT_SINCE_PREFIX + account.id
                        val oldSince = prefs.getLong(key, 0L)
                        if (latestSeen > oldSince) prefs.edit().putLong(key, latestSeen).apply()
                    }
                }
            }
            com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(applicationContext)
            status.text = "گزارش ثبت گروهی:\nثبت‌شده: " + imported + "\nتکراری: " + duplicates +
                "\nبدون اتصال فعال: " + skipped + "\nخطا: " + errors
            dynamicContent.removeAllViews()
            dynamicContent.addView(TextView(this@BankSmsImportActivity).apply {
                text = status.text
                textSize = 15f
                setPadding(0, dp(12), 0, dp(12))
            })
            dynamicContent.addView(Button(this@BankSmsImportActivity).apply {
                text = "بازگشت به حساب‌های متصل"
                setOnClickListener { showLinkedAccountsManager() }
            })
        }
    }

    private fun showSharingGuide() {
        AlertDialog.Builder(this)
            .setTitle("ارسال یک پیامک به مالیار")
            .setMessage(
                "۱) برنامه پیامک گوشی را باز کنید.\n" +
                    "۲) یک یا چند پیام بانکی را انتخاب کنید (اگر برنامه پیامک انتخاب چندگانه دارد).\n" +
                    "۳) گزینه «اشتراک‌گذاری» یا «Share» را بزنید.\n" +
                    "۴) «مالیار پرو» را انتخاب کنید.\n\n" +
                    "نام گزینه‌ها در برنامه‌های پیامک مختلف ممکن است کمی متفاوت باشد. مالیار فقط همان پیام انتخاب‌شده را دریافت می‌کند؛ صندوق پیامک‌ها را نمی‌خواند."
            )
            .setPositiveButton("متوجه شدم", null)
            .show()
    }

    private fun extractSenderAndBody(shared: String): Pair<String, String> {
        val labeled = Regex(
            """(?is)^(?:فرستنده|sender|from|از)\s*[:：]\s*([^\r\n]{1,60})\s*[\r\n]+(.+)$"""
        ).find(shared.trim())
        return if (labeled != null) {
            labeled.groupValues[1].trim() to labeled.groupValues[2].trim()
        } else {
            "" to shared.trim()
        }
    }

    private fun showTrainingForm() {
        dynamicContent.removeAllViews()
        candidateControls = null
        status.text = "نتیجه تحلیل: قالب پیامک هنوز شناخته نشده است. می‌توانید همین نمونه را دستی معرفی کنید؛ متن کامل پیامک ذخیره نمی‌شود."
        dynamicContent.addView(TextView(this).apply {
            text = "نتیجه تحلیل پیام: قالب بانکی شناخته نشد"
            textSize = 16f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(8))
        })

        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(2).toFloat()
            setContentPadding(dp(14), dp(14), dp(14), dp(14))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        panel.addView(TextView(this).apply {
            text = "آموزش قالب پیامک جدید"
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        })
        panel.addView(TextView(this).apply {
            text = "نمونه انتخاب‌شده (فقط نمایش موقت):"
            textSize = 12f
            setPadding(0, dp(8), 0, dp(4))
        })
        panel.addView(TextView(this).apply {
            text = currentBody
            textSize = 13f
            setTextIsSelectable(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(0x11000000)
        })

        val senderInput = addInput(panel, "نام فرستنده یا شماره پیامک", currentSender, false)
        val amountInput = addInput(panel, "مبلغ همین تراکنش (عدد خالص)", "", true)
        panel.addView(TextView(this).apply {
            text = "نوع تراکنش:"
            textSize = 13f
            setPadding(0, dp(8), 0, dp(3))
        })
        val directionGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val incomeRadio = RadioButton(this).apply { id = View.generateViewId(); text = "واریز / درآمد" }
        val expenseRadio = RadioButton(this).apply { id = View.generateViewId(); text = "برداشت / هزینه" }
        directionGroup.addView(incomeRadio)
        directionGroup.addView(expenseRadio)
        incomeRadio.isChecked = true
        panel.addView(directionGroup)

        panel.addView(TextView(this).apply {
            text = "واحد مبلغ:"
            textSize = 13f
            setPadding(0, dp(8), 0, dp(3))
        })
        val unitGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        val rialRadio = RadioButton(this).apply { id = View.generateViewId(); text = "ریال" }
        val tomanRadio = RadioButton(this).apply { id = View.generateViewId(); text = "تومان" }
        rialRadio.isChecked = true
        unitGroup.addView(rialRadio)
        unitGroup.addView(tomanRadio)
        panel.addView(unitGroup)

        val markerInput = addInput(
            panel,
            "عبارت ثابت قبل از مبلغ برای پیام‌های بعدی (مثلاً «واریز مبلغ»)",
            findLikelyAmountMarker(currentBody),
            false
        )
        val balanceMarkerInput = addInput(
            panel,
            "عبارت قبل از مانده حساب (معمولاً «مانده»؛ در صورت نبود خالی بگذارید)",
            if (currentBody.contains("مانده")) "مانده" else "",
            false
        )
        val saveRule = CheckBox(this).apply {
            text = "این قالب برای پیامک‌های بعدی همین فرستنده ذخیره شود؛ فقط نام فرستنده و عبارت‌های راهنما ذخیره می‌شوند، نه متن پیامک."
            textSize = 12f
            isChecked = true
        }
        panel.addView(saveRule)

        panel.addView(Button(this).apply {
            text = "تأیید آموزش و ادامه ثبت"
            setOnClickListener {
                val sender = senderInput.text?.toString()?.trim().orEmpty()
                if (sender.isBlank()) {
                    senderInput.error = "نام فرستنده یا شماره پیامک را وارد کنید."
                    return@setOnClickListener
                }
                val amount = normalizeDigits(amountInput.text?.toString().orEmpty())
                    .filter { it.isDigit() }
                    .toLongOrNull()
                if (amount == null || amount <= 0L) {
                    amountInput.error = "مبلغ معتبر و بزرگ‌تر از صفر وارد کنید."
                    return@setOnClickListener
                }
                val isToman = unitGroup.checkedRadioButtonId == tomanRadio.id
                val multiplier = if (isToman) 10L else 1L
                if (amount > Long.MAX_VALUE / multiplier) {
                    amountInput.error = "مبلغ واردشده بیش از حد بزرگ است."
                    return@setOnClickListener
                }
                val amountRial = amount * multiplier
                val direction = if (directionGroup.checkedRadioButtonId == expenseRadio.id) {
                    ParsedBankSms.Direction.EXPENSE
                } else {
                    ParsedBankSms.Direction.INCOME
                }
                val marker = markerInput.text?.toString()?.trim().orEmpty()
                val balanceMarker = balanceMarkerInput.text?.toString()?.trim().orEmpty()
                val rule = BankSmsLearningRule(
                    senderKey = BankSmsLearningParser.normalizeSender(sender),
                    senderLabel = sender,
                    amountMarker = marker,
                    direction = if (direction == ParsedBankSms.Direction.INCOME) "INCOME" else "EXPENSE",
                    amountUnit = if (isToman) "TOMAN" else "RIAL",
                    balanceMarker = balanceMarker
                )

                if (saveRule.isChecked) {
                    if (marker.isBlank()) {
                        markerInput.error = "برای آموزش پیامک‌های بعدی، یک عبارت ثابت قبل از مبلغ وارد کنید."
                        return@setOnClickListener
                    }
                    val amountFromMarker = BankSmsLearningParser.extractNumberAfterMarker(currentBody, marker)
                    if (amountFromMarker == null) {
                        markerInput.error = "این عبارت در نمونه انتخابی به مبلغ نمی‌رسد؛ عبارت دقیق‌تری وارد کنید."
                        return@setOnClickListener
                    }
                    if (amountFromMarker != amount) {
                        markerInput.error = "مبلغی که از این عبارت استخراج می‌شود با مبلغ واردشده برابر نیست. عبارت یا مبلغ را اصلاح کنید."
                        return@setOnClickListener
                    }
                    saveLearningRule(rule)
                }

                val balanceValue = if (balanceMarker.isNotBlank()) {
                    BankSmsLearningParser.extractNumberAfterMarker(currentBody, balanceMarker)
                } else null
                val balanceRial = balanceValue?.let {
                    if (it > Long.MAX_VALUE / multiplier) null else it * multiplier
                }
                currentSender = sender
                val timestampResult = com.maliar.pro.sms.BankSmsDateParser.parseTimestamp(
                    currentBody, currentReceivedAt ?: System.currentTimeMillis()
                )
                val parsed = ParsedBankSms(
                    sender = sender,
                    amount = amountRial,
                    direction = direction,
                    timestamp = timestampResult.timestamp,
                    accountLastDigits = extractAccountSuffix(currentBody),
                    balanceRial = balanceRial,
                    timestampFromMessage = timestampResult.fromMessage
                )
                currentFingerprint = fingerprint(parsed)
                showCandidate(parsed)
                if (saveRule.isChecked) {
                    Toast.makeText(this@BankSmsImportActivity, "الگوی پیامک روی همین گوشی ذخیره شد.", Toast.LENGTH_SHORT).show()
                }
            }
        })
        card.addView(panel)
        dynamicContent.addView(card)
        addNextSharedMessageButton()
    }

    private fun findLikelyAmountMarker(body: String): String {
        val candidates = listOf("واریز مبلغ", "مبلغ", "برداشت", "خرید", "پرداخت", "کسر")
        return candidates.firstOrNull { body.contains(it) }.orEmpty()
    }

    private fun addInput(panel: LinearLayout, label: String, value: String, numeric: Boolean): EditText {
        panel.addView(TextView(this).apply {
            text = label
            textSize = 12f
            setPadding(0, dp(9), 0, dp(3))
        })
        return EditText(this).apply {
            inputType = if (numeric) InputType.TYPE_CLASS_NUMBER else InputType.TYPE_CLASS_TEXT
            setSingleLine(true)
            setText(value)
            textSize = 14f
            panel.addView(this)
        }
    }

    private fun showCandidate(item: ParsedBankSms, importedByPreviousInboxVersion: Boolean = false) {
        dynamicContent.removeAllViews()
        status.text = "پیام شناسایی شد. نتیجه تحلیل در ادامه نمایش داده شده است؛ حساب مقصد و گزینه‌ها را بررسی کنید."
        dynamicContent.addView(TextView(this).apply {
            text = "نتیجه تحلیل پیام"
            textSize = 17f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(8))
        })

        val preferences = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
        val processed = preferences.getStringSet(PROCESSED_SHARED_HASHES_KEY, emptySet()).orEmpty()
        val alreadyImported = currentFingerprint in processed || importedByPreviousInboxVersion
        val candidate = Candidate(currentFingerprint, item, alreadyImported)
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(2).toFloat()
            setContentPadding(dp(14), dp(12), dp(14), dp(12))
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }

        val toman = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(item.amountToman)
        val rial = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(item.amount)
        val date = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale("fa", "IR")).format(Date(item.timestamp))
        val isIncome = item.direction == ParsedBankSms.Direction.INCOME
        val direction = if (isIncome) "واریز بانکی" else "برداشت بانکی"
        val accountSuffix = item.accountLastDigits?.let { " | حساب: ****$it" }.orEmpty()

        val include = CheckBox(this).apply {
            text = (if (alreadyImported) "قبلاً ثبت شده | " else "") +
                "$direction | $toman تومان\nمبلغ پیامک: $rial ریال\n${item.sender} | ${if (item.timestampFromMessage) "تاریخ تراکنش از متن پیامک" else if (currentReceivedAt != null) "زمان دریافت پیامک" else "زمان تقریبی (تاریخ در متن موجود نبود)"}: $date$accountSuffix"
            textSize = 14f
            isChecked = !alreadyImported
            isEnabled = !alreadyImported
            gravity = Gravity.RIGHT
        }
        panel.addView(include)
        panel.addView(TextView(this).apply {
            text = "متن پیامک دریافت‌شده (فقط نمایش موقت):"
            textSize = 12f
            setPadding(0, dp(8), 0, dp(3))
        })
        panel.addView(TextView(this).apply {
            text = currentBody
            textSize = 12f
            setTextIsSelectable(true)
            setPadding(dp(8), dp(8), dp(8), dp(8))
            setBackgroundColor(0x11000000)
        })
        panel.addView(TextView(this).apply {
            text = if (currentReceivedAt != null) "تاریخ و ساعت از صندوق پیامک گوشی خوانده شده است. پیام‌ها به ترتیب زمان بررسی می‌شوند و فقط جدیدترین پیام انتخاب‌شده می‌تواند مبنای همگام‌سازی مانده باشد." else "زمان پیام در روش Share ممکن است همراه متن منتقل نشود؛ برای پیامک‌های قدیمی تاریخ متن را بررسی کنید و پیام دارای جدیدترین مانده را آخر انتخاب کنید."
            textSize = 12f
            setPadding(0, dp(5), 0, dp(8))
        })

        panel.addView(TextView(this).apply {
            text = "حسابی که این تراکنش به آن وصل شود:"
            textSize = 12f
            setPadding(0, dp(8), 0, dp(3))
        })
        val accountSpinner = Spinner(this)
        accountSpinner.adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            listOf("بدون اتصال به حساب") + accounts.map { it.title }
        ).also { it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }

        val savedAccountId = preferences.getLong(connectionKey(item), -1L)
        val savedIndex = accounts.indexOfFirst { it.id == savedAccountId }
        val matchedBySuffix = item.accountLastDigits?.let { suffix ->
            accounts.indices.filter { index ->
                accounts[index].title.filter { it.isDigit() }.takeLast(4) == suffix
            }
        }.orEmpty()
        val matchedIndex = when {
            savedIndex >= 0 -> savedIndex
            matchedBySuffix.size == 1 -> matchedBySuffix.single()
            else -> -1
        }
        accountSpinner.setSelection(if (matchedIndex >= 0) matchedIndex + 1 else 0)
        panel.addView(accountSpinner)

        val rememberConnection = CheckBox(this).apply {
            text = if (item.accountLastDigits != null) {
                "اتصال ${item.sender} و حساب ****${item.accountLastDigits} به حساب انتخابی برای دفعات بعد ذخیره شود."
            } else {
                "اتصال فرستنده ${item.sender} به حساب انتخابی ذخیره شود؛ چون شماره حساب در پیامک مشخص نیست، این اتصال را با دقت بررسی کنید."
            }
            textSize = 12f
            isChecked = savedIndex >= 0 && matchedIndex == savedIndex
        }
        panel.addView(rememberConnection)

        val balanceText = item.balanceToman?.let {
            NumberFormat.getNumberInstance(Locale("fa", "IR")).format(it)
        }
        val hasReliableBalanceTimestamp = item.timestampFromMessage || currentReceivedAt != null
        val batchSize = pendingSharedMessages.size.coerceAtLeast(1)
        val batchIndex = if (pendingSharedMessages.isEmpty()) 0 else (pendingSharedIndex - 1).coerceAtLeast(0)
        val isLastSharedMessage = batchIndex == batchSize - 1
        val syncBalance = CheckBox(this).apply {
            text = when {
                balanceText == null -> "این پیامک مانده حساب بانکی را اعلام نمی‌کند."
                !hasReliableBalanceTimestamp -> "مانده $balanceText تومان اعلام شده، اما تاریخ پیام در متن مشخص نیست؛ برای جلوگیری از بازگرداندن مانده قدیمی، همگام‌سازی غیرفعال است."
                pendingSharedMessages.size > 1 && !isLastSharedMessage ->
                    "مانده بانک: $balanceText تومان؛ همگام‌سازی فقط برای آخرین پیام انتخاب‌شده فعال است تا پیام قدیمی‌تر مانده را بازنگرداند."
                else -> "مانده اعلام‌شده بانک ($balanceText تومان) جایگزین موجودی فعلی حساب بانکی شود."
            }
            textSize = 12f
            isEnabled = item.balanceToman != null && hasReliableBalanceTimestamp && isLastSharedMessage &&
                accounts.getOrNull(accountSpinner.selectedItemPosition - 1)?.type == AssetType.BANK_ACCOUNT
            isChecked = false
        }
        accountSpinner.onItemSelectedListener = object : android.widget.AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: android.widget.AdapterView<*>?, view: View?, position: Int, id: Long) {
                syncBalance.isEnabled = item.balanceToman != null && hasReliableBalanceTimestamp && isLastSharedMessage &&
                    accounts.getOrNull(position - 1)?.type == AssetType.BANK_ACCOUNT
                if (!syncBalance.isEnabled) syncBalance.isChecked = false
            }
            override fun onNothingSelected(parent: android.widget.AdapterView<*>?) {
                syncBalance.isEnabled = false
                syncBalance.isChecked = false
            }
        }
        // Balance sync is independent from transaction import. For inbox batches, entries
        // are sorted by their actual SMS timestamp; for Share batches, the user must place
        // the newest balance message last because Share payloads may omit the SMS timestamp.
        syncBalance.isChecked = BankSmsBatchPolicy.canAutoSyncLastBalance(
            enabled = autoSyncLastSharedBalance && hasReliableBalanceTimestamp,
            selectedIndex = batchIndex,
            selectedCount = batchSize,
            hasParsedBalance = item.balanceToman != null,
            hasMappedBankAccount = accounts.getOrNull(accountSpinner.selectedItemPosition - 1)?.type == AssetType.BANK_ACCOUNT
        )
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
        dynamicContent.addView(card)

        candidateControls = CandidateControls(
            candidate, card, include, accountSpinner, category, rememberConnection, syncBalance
        )

        val confirmButton = Button(this).apply {
            text = "تأیید ثبت تراکنش و همگام‌سازی موجودی"
            setOnClickListener { confirmImport() }
        }
        dynamicContent.addView(confirmButton)
        if (alreadyImported && item.balanceToman == null) {
            confirmButton.isEnabled = false
            status.text = "این پیامک قبلاً وارد حسابداری شده است؛ برای جلوگیری از ثبت تکراری، دوباره ثبت نمی‌شود."
        }
        dynamicContent.addView(TextView(this).apply {
            text = "توجه: انتقال پول بین دو حساب متعلق به خودتان را به‌عنوان درآمد یا هزینه واقعی ثبت نکنید. در چنین موردی تیک ثبت تراکنش را بردارید؛ فقط در صورت داشتن مانده معتبر می‌توانید همگام‌سازی موجودی را جداگانه انتخاب کنید."
            textSize = 12f
            setPadding(0, dp(10), 0, dp(4))
        })
        addNextSharedMessageButton()

        // Auto-apply only explicitly shared, recognized messages with a saved account mapping.
        // Replacing the bank balance always remains a separate manual action.
        if (autoApplySharedMessages && alreadyImported) {
            // Never re-import a duplicate. If the user separately opted in to balance
            // sync, the final selected message may still update the mapped bank balance.
            if (syncBalance.isChecked && isLastSharedMessage && matchedIndex >= 0) {
                importSelected(candidateControls!!)
            } else {
                processNextSharedMessage()
            }
            return
        }
        if (autoApplySharedMessages && !alreadyImported && matchedIndex >= 0) {
            importSelected(candidateControls!!)
        }
    }

    private fun confirmImport() {
        val row = candidateControls ?: return
        if (!row.include.isChecked && !row.syncBalance.isChecked) {
            Toast.makeText(this, "ثبت تراکنش یا همگام‌سازی مانده را انتخاب کنید.", Toast.LENGTH_SHORT).show()
            return
        }
        val shouldImport = row.include.isChecked && !row.candidate.alreadyImported
        val shouldSync = row.syncBalance.isChecked
        val account = accounts.getOrNull(row.account.selectedItemPosition - 1)
        if (shouldSync && account?.type != AssetType.BANK_ACCOUNT) {
            Toast.makeText(this, "برای همگام‌سازی مانده، یک حساب بانکی انتخاب کنید.", Toast.LENGTH_LONG).show()
            return
        }
        val total = NumberFormat.getNumberInstance(Locale("fa", "IR"))
            .format(if (shouldImport) row.candidate.transaction.amountToman else 0.0)
        AlertDialog.Builder(this)
            .setTitle("تأیید نهایی")
            .setMessage(
                (if (shouldImport) "یک تراکنش به مبلغ $total تومان ثبت شود؟\n" else "تراکنش قبلاً ثبت شده و دوباره وارد نمی‌شود.\n") +
                    (if (shouldSync) "مانده اعلام‌شده بانک جایگزین موجودی حساب انتخابی می‌شود.\n" else "مانده حساب تغییر نمی‌کند.\n") +
                    "این عملیات فقط پس از تأیید شما انجام می‌شود."
            )
            .setNegativeButton("بازبینی", null)
            .setPositiveButton("تأیید") { _, _ -> importSelected(row) }
            .show()
    }

    private fun importSelected(row: CandidateControls) {
        val item = row.candidate.transaction
        val shouldImport = row.include.isChecked && !row.candidate.alreadyImported
        val shouldSync = row.syncBalance.isChecked
        val accountId = accounts.getOrNull(row.account.selectedItemPosition - 1)?.id
        if (!shouldImport && !shouldSync) return
        if (shouldSync && accountId == null) {
            Toast.makeText(this, "برای همگام‌سازی مانده، یک حساب بانکی انتخاب کنید.", Toast.LENGTH_LONG).show()
            return
        }

        val selectedCategory = row.category.text?.toString()?.trim().orEmpty()
        val parsedBalanceToman = item.balanceToman
        lifecycleScope.launch {
            var imported = false
            var balanceUpdated = false
            var balanceWasOlder = false
            try {
                withContext(Dispatchers.IO) {
                    val database = AppDatabase.getDatabase(applicationContext)
                    val smsDao = database.bankSmsImportDao()
                    val fingerprint = row.candidate.fingerprint
                    database.withTransaction {
                        var record = smsDao.getRecord(fingerprint)
                        if (shouldImport && record?.transactionImported != true) {
                            if (record == null) {
                                smsDao.insertRecord(BankSmsImportRecord(
                                    fingerprint = fingerprint, accountId = accountId,
                                    transactionTimestamp = item.timestamp, transactionImported = false
                                ))
                                record = smsDao.getRecord(fingerprint)
                                check(record != null) { "Unable to reserve this SMS import fingerprint" }
                            }
                            if (record?.transactionImported != true) {
                                val lastBalanceState = accountId?.let { smsDao.getAccountSyncState(it) }
                                val mayAdjustCurrentBalance = accountId != null &&
                                    (lastBalanceState == null || item.timestamp > lastBalanceState.lastBalanceTimestamp)
                                val category = selectedCategory.ifBlank {
                                        if (item.direction == ParsedBankSms.Direction.INCOME) "واریز بانکی" else "برداشت بانکی"
                                    }
                                val description = buildString {
                                    append(if (item.direction == ParsedBankSms.Direction.INCOME) "واریز از " else "برداشت از ")
                                    append(item.sender)
                                    item.accountIdentifier?.let { append(" - شناسه حساب $it") }
                                    item.accountLastDigits?.takeIf { item.accountIdentifier == null }
                                        ?.let { append(" - حساب ****$it") }
                                    append(" (ورود دستی پیامک بانکی)")
                                }
                                when (item.direction) {
                                    ParsedBankSms.Direction.INCOME -> {
                                        database.accountingDao().insertIncome(Income(
                                            amount = item.amountToman, description = description,
                                            date = item.timestamp, category = category, accountId = accountId
                                        ))
                                        if (mayAdjustCurrentBalance && accountId != null) {
                                            val asset = database.financialStatusDao().getAssetById(accountId)
                                            if (asset != null) database.financialStatusDao()
                                                .updateAsset(asset.copy(value = asset.value + item.amountToman, updatedAt = System.currentTimeMillis()))
                                        }
                                    }
                                    ParsedBankSms.Direction.EXPENSE -> {
                                        database.accountingDao().insertExpense(Expense(
                                            amount = item.amountToman, description = description,
                                            date = item.timestamp, category = category, accountId = accountId
                                        ))
                                        if (mayAdjustCurrentBalance && accountId != null) {
                                            val asset = database.financialStatusDao().getAssetById(accountId)
                                            if (asset != null) database.financialStatusDao()
                                                .updateAsset(asset.copy(value = asset.value - item.amountToman, updatedAt = System.currentTimeMillis()))
                                        }
                                    }
                                }
                                val saved = smsDao.getRecord(fingerprint)
                                if (saved != null) smsDao.updateRecord(
                                    saved.copy(accountId = accountId, transactionImported = true)
                                )
                                imported = true
                            }
                        }

                        if (shouldSync && accountId != null && parsedBalanceToman != null) {
                            val previous = smsDao.getAccountSyncState(accountId)
                            if (previous == null || item.timestamp > previous.lastBalanceTimestamp) {
                                val asset = database.financialStatusDao().getAssetById(accountId)
                                if (asset != null && asset.type == AssetType.BANK_ACCOUNT) {
                                    database.financialStatusDao().updateAsset(
                                        asset.copy(value = parsedBalanceToman, updatedAt = System.currentTimeMillis())
                                    )
                                    smsDao.saveAccountSyncState(BankSmsAccountSyncState(
                                        accountId = accountId, lastBalanceTimestamp = item.timestamp,
                                        balanceToman = parsedBalanceToman
                                    ))
                                    balanceUpdated = true
                                }
                            } else {
                                balanceWasOlder = true
                            }
                        }

                        if (record == null && !shouldImport && shouldSync) {
                            smsDao.insertRecord(BankSmsImportRecord(
                                fingerprint = fingerprint, accountId = accountId,
                                transactionTimestamp = item.timestamp, transactionImported = false
                            ))
                        }
                    }
                }

                if (imported) {
                    val processed = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
                        .getStringSet(PROCESSED_SHARED_HASHES_KEY, emptySet()).orEmpty().toMutableSet()
                    processed += row.candidate.fingerprint
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                        .putStringSet(PROCESSED_SHARED_HASHES_KEY, processed).apply()
                }
                if (accountId != null && row.rememberConnection.isChecked) {
                    getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
                        .putLong(connectionKey(item), accountId).apply()
                }

                com.maliar.pro.widget.MaliarSummaryWidgetProvider.requestUpdate(applicationContext)
                status.text = buildString {
                    append(if (imported) "تراکنش با موفقیت و به‌صورت اتمی ثبت شد." else "تراکنش تکراری بود یا ثبت آن انتخاب نشد.")
                    if (balanceUpdated) append(" مانده حساب با کنترل زمان آخرین مانده به‌روزرسانی شد.")
                    if (balanceWasOlder) append(" مانده این پیام قدیمی‌تر از آخرین مانده ثبت‌شده بود؛ موجودی تغییر نکرد.")
                    if (accountId != null && row.rememberConnection.isChecked) append(" اتصال این شناسه حساب ذخیره شد.")
                }
                dynamicContent.removeAllViews()
                candidateControls = null
                Toast.makeText(
                    this@BankSmsImportActivity,
                    if (balanceUpdated) "ثبت انجام شد و موجودی با کنترل تاریخ به‌روزرسانی شد." else "عملیات انتخاب‌شده انجام شد.",
                    Toast.LENGTH_LONG
                ).show()
                if (pendingSharedIndex < pendingSharedMessages.size) {
                    if (autoApplySharedMessages) processNextSharedMessage()
                    else addNextSharedMessageButton("ثبت شد؛ بررسی پیام بعدی")
                } else {
                    pendingSharedMessages.clear()
                    pendingSharedIndex = 0
                }
            } catch (_: Exception) {
                status.text = "ثبت انجام نشد. عملیات حسابداری و ثبت سابقه با هم برگشت داده شدند؛ دوباره بررسی کنید."
            }
        }
    }

    private fun loadLearningRules(): List<BankSmsLearningRule> {
        val json = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getString(LEARNED_RULES_KEY, "[]")
            .orEmpty()
        return runCatching {
            Gson().fromJson(json, Array<BankSmsLearningRule>::class.java)?.toList().orEmpty()
        }.getOrDefault(emptyList())
    }

    private fun saveLearningRule(rule: BankSmsLearningRule) {
        val rules = loadLearningRules()
            .filterNot {
                it.senderKey == rule.senderKey &&
                    it.amountMarker.equals(rule.amountMarker, ignoreCase = true)
            } + rule
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE).edit()
            .putString(LEARNED_RULES_KEY, Gson().toJson(rules))
            .apply()
    }

    /**
     * Preserve duplicate protection for messages already imported by the earlier
     * inbox-based experiment. The old feature saved sender + SMS timestamp + body
     * hashes; use the corresponding ledger date to reconstruct that legacy hash.
     */
    private suspend fun wasImportedByPreviousInboxVersion(
        item: ParsedBankSms,
        body: String
    ): Boolean {
        val legacyHashes = getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getStringSet(LEGACY_PROCESSED_HASHES_KEY, emptySet())
            .orEmpty()
        if (legacyHashes.isEmpty()) return false

        val amount = item.amountToman
        val descriptionPrefix = if (item.direction == ParsedBankSms.Direction.INCOME) {
            "واریز از ${item.sender}"
        } else {
            "برداشت از ${item.sender}"
        }
        val dates = when (item.direction) {
            ParsedBankSms.Direction.INCOME -> AccountingManager(applicationContext)
                .getAllIncomesList()
                .filter { it.description.startsWith(descriptionPrefix) && kotlin.math.abs(it.amount - amount) < 0.001 }
                .map { it.date }
            ParsedBankSms.Direction.EXPENSE -> AccountingManager(applicationContext)
                .getAllExpensesList()
                .filter { it.description.startsWith(descriptionPrefix) && kotlin.math.abs(it.amount - amount) < 0.001 }
                .map { it.date }
        }
        return dates.any { timestamp -> legacyFingerprint(item.sender, timestamp, body) in legacyHashes }
    }

    private fun legacyFingerprint(sender: String, timestamp: Long, body: String): String =
        sha256("$sender\n$timestamp\n$body")

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { byte -> "%02x".format(byte.toInt() and 0xff) }

    private fun connectionKey(item: ParsedBankSms): String {
        val senderKey = BankSmsLearningParser.normalizeSender(item.sender)
        val accountKey = item.accountIdentifier ?: item.accountLastDigits ?: "unknown"
        return "linked_account_${senderKey}_${accountKey}"
    }

    /** Sender-independent identity shared by inbox and Share paths. */
    private fun fingerprint(item: ParsedBankSms): String {
        val account = item.accountIdentifier ?: item.accountLastDigits ?: "unknown-account:${BankSmsLearningParser.normalizeSender(item.sender)}"
        val minute = item.timestamp / 60_000L
        val balance = item.balanceRial?.toString() ?: "no-balance"
        return sha256(listOf(account, item.direction.name, item.amount.toString(),
            minute.toString(), balance).joinToString("|"))
    }

    /** Compatibility with hashes written by earlier releases. */
    private fun legacySharedFingerprint(sender: String, body: String): String {
        val source = "$sender\n${normalizeDigits(body).trim()}".toByteArray(Charsets.UTF_8)
        return sha256(source.toString(Charsets.UTF_8))
    }

    private fun extractAccountSuffix(body: String): String? {
        val normalized = normalizeDigits(body)
        return Regex("""حساب\s*[:：]?\s*([0-9]{4,18})""")
            .find(normalized)?.groupValues?.getOrNull(1)?.takeLast(4)
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(
                when (ch) {
                    in '۰'..'۹' -> ('0'.code + (ch.code - '۰'.code)).toChar()
                    in '٠'..'٩' -> ('0'.code + (ch.code - '٠'.code)).toChar()
                    '٬', '،' -> ','
                    else -> ch
                }
            )
        }
    }

    private fun isFeatureEnabled(): Boolean =
        getSharedPreferences(PREFERENCES_NAME, MODE_PRIVATE)
            .getBoolean(FEATURE_ENABLED_KEY, false)

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val PREFERENCES_NAME = "bank_sms_import"
        private const val FEATURE_ENABLED_KEY = "enabled"
        private const val PROCESSED_SHARED_HASHES_KEY = "processed_shared_message_hashes"
        private const val LEGACY_PROCESSED_HASHES_KEY = "processed_message_hashes"
        private const val LEARNED_RULES_KEY = "learned_message_rules"
        private const val AUTO_APPLY_SHARED_KEY = "auto_apply_explicitly_shared_messages"
        private const val AUTO_SYNC_LAST_BALANCE_KEY = "auto_sync_last_explicitly_shared_balance"
        private const val ALLOW_INBOX_SCAN_KEY = "allow_user_initiated_inbox_scan"
        private const val SMS_PERMISSION_REQUEST = 7402
        private const val AUTO_LINKED_ACCOUNT_PREFIX = "auto_apply_linked_account_"
        private const val AUTO_LINKED_ACCOUNT_INITIALIZED_PREFIX = "linked_account_batch_initialized_"
        private const val AUTO_LINKED_ACCOUNT_SINCE_PREFIX = "linked_account_batch_since_"
        private const val MAX_INBOX_BANK_RESULTS = 500
        private const val MAX_SHARED_TEXT_LENGTH = 5_000
    }
}
