package com.maliar.pro.ui.bankconnect

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.maliar.pro.BuildConfig
import com.maliar.pro.R
import com.maliar.pro.bankconnect.BankSmsSmartParser
import com.maliar.pro.bankconnect.BankSmsTemplateCatalogRepository
import com.maliar.pro.bankconnect.IranianBank
import com.maliar.pro.bankconnect.IranianBankDirectory
import com.maliar.pro.bankconnect.SmartBankSmsResult
import com.maliar.pro.database.AppDatabase
import com.maliar.pro.database.Asset
import com.maliar.pro.database.AssetType
import com.maliar.pro.database.BankSmsAccountConnection
import com.maliar.pro.database.BankSmsAccountSyncState
import com.maliar.pro.database.BankSmsImportRecord
import com.maliar.pro.database.BankSmsPersonalTemplate
import com.maliar.pro.database.Expense
import com.maliar.pro.database.FinancialStatusManager
import com.maliar.pro.database.Income
import com.maliar.pro.sms.BankSmsParser
import com.maliar.pro.sms.BankSmsLearningParser
import com.maliar.pro.widget.MaliarSummaryWidgetProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.KeyStore
import java.security.MessageDigest
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties

/**
 * Explicit, user-initiated bank SMS setup and per-account sync.
 * Inbox access exists only in the Myket flavor; this Activity never runs in background.
 * Raw message bodies remain in memory for this screen and are never persisted or uploaded.
 */
class BankSmsInboxActivity : AppCompatActivity() {

    private data class InboxSms(val id: Long, val sender: String, val body: String, val receivedAt: Long)
    private data class ParsedCandidate(val sms: InboxSms, val parsed: SmartBankSmsResult)
    private data class CandidateControl(val candidate: ParsedCandidate, val checkbox: CheckBox)

    private lateinit var content: LinearLayout
    private lateinit var status: TextView
    private var bank: IranianBank? = null
    private var connection: BankSmsAccountConnection? = null
    private var connectedAsset: Asset? = null
    private var candidates: List<ParsedCandidate> = emptyList()
    private val candidateControls = mutableListOf<CandidateControl>()
    private var allowInboxScanCheck: CheckBox? = null
    private var baseContentChildCount: Int = 0
    private var hasMorePendingRows: Boolean = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val connectionId = intent.getStringExtra(EXTRA_CONNECTION_ID)
        val bankId = intent.getStringExtra(EXTRA_BANK_ID)
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(applicationContext)
                if (!connectionId.isNullOrBlank()) {
                    val row = db.bankDirectoryDao().getConnection(connectionId)
                    val asset = row?.let { FinancialStatusManager(applicationContext).getAllAssetsList().firstOrNull { a -> a.id == it.assetId } }
                    row?.let { Triple(it, IranianBankDirectory.find(it.bankId), asset) }
                } else null
            }
            if (loaded != null) {
                connection = loaded.first
                bank = loaded.second
                connectedAsset = loaded.third
                if (bank == null || connectedAsset?.type != AssetType.BANK_ACCOUNT) {
                    showError("اتصال یا حساب بانکی پیدا نشد. اطلاعات مالی شما حذف نشده است.")
                } else {
                    showSyncScreen()
                }
            } else {
                bank = IranianBankDirectory.find(bankId.orEmpty())
                if (bank == null) showError("بانک انتخاب‌شده معتبر نیست.") else showSetupScreen()
            }
        }
    }

    private fun page(title: String, subtitle: String) {
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(18), dp(16), dp(24))
        }
        scroll.addView(content)
        setContentView(scroll)
        addText(title, 20f, true)
        addText(subtitle, 13f, false, dp(8))
        status = TextView(this).apply {
            textSize = 13f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(10), 0, dp(8))
        }
        content.addView(status)
        addText(
            "حریم خصوصی: بررسی فقط پس از زدن دکمه توسط شما انجام می‌شود. متن خام پیامک در پایگاه داده یا سرور ذخیره نمی‌شود.",
            11f, false, dp(8)
        )
    }

    private fun showSetupScreen() {
        val selected = bank ?: return
        page("افزودن حساب " + selected.name, "مالیار پیامک‌های بانکی قابل‌شناسایی را پیدا می‌کند تا حساب را بدون واردکردن دستی شناسه کامل اضافه کنید.")
        if (BuildConfig.STORE_CHANNEL == "myket") {
            addText("۱) اجازه بررسی صندوق پیامک فقط برای همین اقدام", 14f, true, dp(12))
            addConsentControl()
            addButton("بررسی پیامک‌های این بانک") { requestAndScan() }
        } else {
            addText("در این نسخه برای حفظ حریم خصوصی، صندوق پیامک خوانده نمی‌شود. پیامک بانک را از برنامه پیامک با گزینه Share بفرستید یا متن آن را دستی وارد کنید.", 12f, false, dp(12))
        }
        addButton("به‌روزرسانی الگوهای آماده") {
            status.text = "در حال دریافت الگوهای عمومی؛ هیچ پیامکی ارسال نمی‌شود."
            lifecycleScope.launch {
                try {
                    val count = BankSmsTemplateCatalogRepository.refresh(applicationContext)
                    status.text = "الگوهای آماده به‌روز شدند. تعداد الگوهای معتبر: " + count
                } catch (_: Exception) {
                    status.text = "دریافت الگوها انجام نشد. الگوهای قبلی و الگوهای شخصی بدون تغییر باقی ماندند."
                }
            }
        }
        addButton("ورود دستی یا اشتراک‌گذاری پیامک") {
            startActivity(Intent(this, BankSmsHubActivity::class.java).putExtra(EXTRA_OPEN_BANK_ID, selected.id))
        }
        addText("پس از شناسایی شناسه حساب، می‌توانید یک حساب جدید بسازید یا آن را به یکی از حساب‌های بانکی موجود وصل کنید.", 12f, false, dp(14))
        baseContentChildCount = content.childCount
    }

    private fun showSyncScreen() {
        val selected = bank ?: return
        val link = connection ?: return
        val asset = connectedAsset ?: return
        page("همگام‌سازی " + selected.name, "فقط پیامک‌های فرستنده متصل به همین حساب بررسی می‌شوند؛ پیامک‌های سایر حساب‌ها نادیده گرفته می‌شوند.")
        addText("حساب: " + asset.title + "  |  شناسه: " + link.maskedAccount, 14f, true, dp(10))
        addText("موجودی فعلی: " + toman(asset.value), 13f, false, dp(4))
        if (BuildConfig.STORE_CHANNEL == "myket") {
            addConsentControl()
            val automaticPreferenceKey = AUTO_IMPORT_CONNECTION_PREFIX + link.id
            content.addView(CheckBox(this).apply {
                text = "ثبت خودکار پیامک‌های معتبر این حساب در هر بار زدن دکمه بررسی (بدون نمایش فهرست؛ اسکن پس‌زمینه انجام نمی‌شود)"
                textSize = 12f
                isChecked = getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(automaticPreferenceKey, false)
                setOnCheckedChangeListener { _, checked ->
                    getSharedPreferences(PREFS_NAME, MODE_PRIVATE).edit()
                        .putBoolean(automaticPreferenceKey, checked).apply()
                }
            })
            addButton("بررسی پیامک‌های ثبت‌نشده همین حساب") { requestAndScan() }
        } else {
            addText("در این نسخه، پیامک‌ها از طریق Share یا ورود دستی دریافت می‌شوند. صندوق پیامک و ثبت خودکار آن در این کانال فعال نیست.", 12f, false, dp(10))
            addButton("ورود پیامک با Share یا دستی") {
                startActivity(Intent(this, BankSmsHubActivity::class.java).putExtra(EXTRA_OPEN_BANK_ID, selected.id))
            }
        }
        addButton("بازگشت به مدیریت بانک‌ها") {
            startActivity(Intent(this, BankSmsHubActivity::class.java).putExtra(EXTRA_OPEN_BANK_ID, selected.id))
            finish()
        }
        baseContentChildCount = content.childCount
    }

    private fun addConsentControl() {
        val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
        allowInboxScanCheck = CheckBox(this).apply {
            text = "موافقم مالیار فقط هنگام زدن دکمه بررسی، صندوق پیامک را برای پیامک‌های بانکی بخواند."
            textSize = 12f
            isChecked = prefs.getBoolean(ALLOW_INBOX_SCAN_KEY, false)
            setOnCheckedChangeListener { _, checked ->
                prefs.edit().putBoolean(ALLOW_INBOX_SCAN_KEY, checked).apply()
            }
        }
        content.addView(allowInboxScanCheck)
    }

    private fun requestAndScan() {
        if (BuildConfig.STORE_CHANNEL != "myket") {
            AlertDialog.Builder(this)
                .setTitle("روش ورود پیامک")
                .setMessage("اسکن صندوق پیامک فقط در نسخه مایکت فعال است. در این نسخه می‌توانید پیامک بانک را از برنامه پیامک با گزینه اشتراک‌گذاری بفرستید یا متن آن را در بخش مدیریت بانک‌ها وارد کنید.")
                .setPositiveButton("رفتن به ورود دستی") { _, _ ->
                    val bankId = bank?.id ?: return@setPositiveButton
                    startActivity(Intent(this, BankSmsHubActivity::class.java).putExtra(EXTRA_OPEN_BANK_ID, bankId))
                }
                .setNegativeButton("بستن", null)
                .show()
            return
        }
        if (allowInboxScanCheck?.isChecked != true) {
            status.text = "برای ادامه، ابتدا اجازه بررسی دستی صندوق پیامک را فعال کنید."
            return
        }
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED) {
            scanInbox()
        } else {
            AlertDialog.Builder(this)
                .setTitle("اجازه خواندن پیامک‌ها")
                .setMessage("این اجازه فقط برای پیدا کردن یا همگام‌سازی حساب بانکی استفاده می‌شود. هیچ اسکن خودکار یا پس‌زمینه‌ای انجام نمی‌شود و متن پیامک به سرور فرستاده نمی‌شود.")
                .setNegativeButton("انصراف", null)
                .setPositiveButton("ادامه و درخواست اجازه") { _, _ ->
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.READ_SMS), SMS_PERMISSION_REQUEST)
                }
                .show()
        }
    }

    @Deprecated("Deprecated in Android, retained for compatibility with the app's current permission flow")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == SMS_PERMISSION_REQUEST) {
            if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                if (getSharedPreferences(PREFS_NAME, MODE_PRIVATE).getBoolean(ALLOW_INBOX_SCAN_KEY, false)) scanInbox()
                else status.text = "اجازه بررسی دستی فعال نیست؛ هیچ پیامکی خوانده نشد."
            } else {
                status.text = "اجازه خواندن پیامک داده نشد. روش اشتراک‌گذاری پیامک همچنان قابل استفاده است."
            }
        }
    }

    private fun scanInbox() {
        val selectedBank = bank ?: return
        status.text = "در حال بررسی پیامک‌ها؛ این عملیات فقط به درخواست شما اجرا شده است..."
        candidateControls.clear()
        lifecycleScope.launch {
            try {
                val inbox = withContext(Dispatchers.IO) { readInbox() }
                val db = AppDatabase.getDatabase(applicationContext)
                val personal = withContext(Dispatchers.IO) { db.bankDirectoryDao().getTemplatesForBank(selectedBank.id) }
                val remote = BankSmsTemplateCatalogRepository.getTemplates(applicationContext, selectedBank.id)
                val templates = personal + remote
                val linked = connection
                val knownSenders = templates.map { IranianBankDirectory.normalize(it.senderKey) }
                    .filter { it.isNotBlank() }.toMutableSet()
                when (selectedBank.id) {
                    "mellat" -> knownSenders.add("bankmellat")
                    "vipaad" -> knownSenders.add("5000114")
                }

                val parsedRows = withContext(Dispatchers.Default) {
                    inbox.mapNotNull { sms ->
                        val senderKey = IranianBankDirectory.normalize(sms.sender)
                        if (linked != null && senderKey != linked.senderKey) return@mapNotNull null
                        val matchesBank = IranianBankDirectory.detect(sms.body)?.id == selectedBank.id ||
                            senderKey in knownSenders
                        if (linked == null && !matchesBank) return@mapNotNull null
                        val parsed = runCatching {
                            BankSmsSmartParser.parse(selectedBank, sms.sender, sms.body, sms.receivedAt, templates)
                        }.getOrNull() ?: return@mapNotNull null
                        if (parsed.accountIdentifier.isNullOrBlank()) return@mapNotNull null
                        if (parsed.currencyCode != "IRR" || parsed.amountUnit !in setOf("RIAL", "TOMAN")) return@mapNotNull null
                        if (parsed.confidence < MIN_CONFIDENCE) return@mapNotNull null
                        if (linked != null) {
                            val hash = runCatching { accountIdentityHmac(selectedBank.id, parsed.accountIdentifier) }.getOrNull()
                                ?: return@mapNotNull null
                            if (hash != linked.accountIdentityHash) return@mapNotNull null
                            if (parsed.transactionType == "انتقال") return@mapNotNull null
                        }
                        ParsedCandidate(sms, parsed)
                    }.distinctBy { fingerprint(it.parsed) }.sortedBy { it.parsed.timestamp }
                }
                candidates = parsedRows
                if (linked == null) showSetupResults(parsedRows)
                else showSyncResults(parsedRows, db)
            } catch (_: SecurityException) {
                status.text = "دسترسی به صندوق پیامک ممکن نشد. مجوز برنامه را بررسی کنید."
            } catch (_: Exception) {
                status.text = "بررسی پیامک‌ها انجام نشد. اتصال‌ها و اطلاعات قبلی شما بدون تغییر باقی ماندند."
            }
        }
    }

    private fun readInbox(): List<InboxSms> {
        val rows = mutableListOf<InboxSms>()
        val projection = arrayOf("_id", "address", "body", "date")
        contentResolver.query(Uri.parse("content://sms/inbox"), projection, null, null, "date DESC")?.use { cursor ->
            val idColumn = cursor.getColumnIndexOrThrow("_id")
            val senderColumn = cursor.getColumnIndexOrThrow("address")
            val bodyColumn = cursor.getColumnIndexOrThrow("body")
            val dateColumn = cursor.getColumnIndexOrThrow("date")
            var inspected = 0
            while (cursor.moveToNext() && inspected < MAX_INBOX_SCAN) {
                inspected++
                val body = cursor.getString(bodyColumn)?.trim().orEmpty()
                if (body.isBlank()) continue
                rows.add(
                    InboxSms(
                        id = cursor.getLong(idColumn),
                        sender = cursor.getString(senderColumn).orEmpty().take(120),
                        body = body.take(MAX_SMS_BODY_LENGTH),
                        receivedAt = cursor.getLong(dateColumn)
                    )
                )
            }
        }
        return rows
    }

    private fun showSetupResults(rows: List<ParsedCandidate>) {
        if (content.childCount > baseContentChildCount) {
            content.removeViews(baseContentChildCount, content.childCount - baseContentChildCount)
        }
        if (rows.isEmpty()) {
            status.text = "حساب قابل‌شناسایی پیدا نشد. می‌توانید یک پیامک نمونه را با Share وارد کنید یا الگوی شخصی بسازید."
            addButton("ورود دستی یا اشتراک‌گذاری پیامک") {
                val bankId = bank?.id ?: return@addButton
                startActivity(Intent(this, BankSmsHubActivity::class.java).putExtra(EXTRA_OPEN_BANK_ID, bankId))
            }
            return
        }
        status.text = "حساب‌های پیدا‌شده: " + rows.groupBy {
            IranianBankDirectory.normalize(it.sms.sender) + "|" + it.parsed.accountIdentifier
        }.size + " مورد. شناسه کامل حساب نمایش داده یا ذخیره نمی‌شود."
        val grouped = rows.groupBy { IranianBankDirectory.normalize(it.sms.sender) + "|" + it.parsed.accountIdentifier }
            .values.mapNotNull { group -> group.maxByOrNull { it.parsed.timestamp } }
            .sortedByDescending { it.parsed.timestamp }
            .take(MAX_SETUP_CANDIDATES)
        grouped.forEach { candidate ->
            val parsed = candidate.parsed
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(10), dp(12), dp(10))
                background = android.graphics.drawable.GradientDrawable().apply {
                    setColor(0x0C6C5CE7)
                    cornerRadius = dp(12).toFloat()
                    setStroke(dp(1), 0x336C5CE7)
                }
            }
            card.addView(TextView(this).apply {
                text = (parsed.bankName) + "  " + (parsed.maskedAccount ?: "حساب شناسایی‌شده") +
                    "\nفرستنده: " + candidate.sms.sender +
                    "\nآخرین پیام: " + formatDate(parsed.timestamp) +
                    "\n" + (if (parsed.direction == "INCOME") "واریز " else "برداشت ") + money(parsed.amount, parsed.amountUnit) +
                    "  |  مانده: " + (parsed.balance?.let { money(it, parsed.amountUnit) } ?: "در پیامک نیست")
                textSize = 12f
                setTextColor(getColor(R.color.text_primary))
            })
            val actions = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            actions.addView(smallButton("ساخت حساب جدید") { createAccount(candidate) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            actions.addView(smallButton("اتصال به حساب موجود") { connectExisting(candidate) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            card.addView(actions)
            content.addView(card)
        }
        addText("پس از ساخت یا اتصال، از صفحه خانه دکمه «بررسی پیامک‌ها» را کنار همان حساب بزنید تا تراکنش‌های قابل‌شناسایی وارد شوند.", 12f, false, dp(12))
    }

    private fun showSyncResults(rows: List<ParsedCandidate>, db: AppDatabase) {
        val link = connection ?: return
        val asset = connectedAsset ?: return
        if (content.childCount > baseContentChildCount) {
            content.removeViews(baseContentChildCount, content.childCount - baseContentChildCount)
        }
        if (rows.isEmpty()) {
            hasMorePendingRows = false
            status.text = "برای " + asset.title + " پیامک ثبت‌نشده و قابل‌اعتماد پیدا نشد. پیامک‌های مبهم یا متعلق به حساب‌های دیگر ثبت نشدند."
            return
        }
        // Database checks are done asynchronously before rendering the candidate controls.
        lifecycleScope.launch {
            val states = withContext(Dispatchers.IO) {
                val prefs = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                val sharedHashes = prefs.getStringSet("processed_shared_message_hashes", emptySet()).orEmpty()
                val inboxHashes = prefs.getStringSet("processed_message_hashes", emptySet()).orEmpty()
                rows.associate { row ->
                    val smartFingerprint = fingerprint(row.parsed)
                    val smartImported = db.bankSmsImportDao().getRecord(smartFingerprint)?.transactionImported == true
                    val legacy = BankSmsParser.parse(row.sms.sender, row.sms.body, row.sms.receivedAt)
                    val legacyAccount = legacy?.accountIdentifier ?: legacy?.accountLastDigits
                        ?: legacy?.let { "unknown-account:" + BankSmsLearningParser.normalizeSender(it.sender) }
                    val legacyFingerprint = legacy?.let {
                        sha256(listOf(
                            legacyAccount.orEmpty(), it.direction.name, it.amount.toString(),
                            (it.timestamp / 60_000L).toString(), it.balanceRial?.toString() ?: "no-balance"
                        ).joinToString("|"))
                    }
                    val legacyRecordImported = legacyFingerprint?.let {
                        db.bankSmsImportDao().getRecord(it)?.transactionImported == true
                    } ?: false
                    val legacyInboxHash = legacy?.let {
                        sha256(row.sms.sender + "\n" + it.timestamp + "\n" + row.sms.body)
                    }
                    val legacySharedHash = sha256(row.sms.sender + "\n" + normalizeDigits(row.sms.body).trim())
                    val emptySenderSharedHash = sha256("\n" + normalizeDigits(row.sms.body).trim())
                    val wasImportedBefore = legacyRecordImported ||
                        (legacyFingerprint != null && legacyFingerprint in sharedHashes) ||
                        (legacyInboxHash != null && legacyInboxHash in inboxHashes) ||
                        legacySharedHash in sharedHashes ||
                        emptySenderSharedHash in sharedHashes
                    row to (smartImported || wasImportedBefore)
                }
            }
            val pendingRows = rows.filterNot { states[it] == true }
            val importedBefore = rows.size - pendingRows.size
            val automaticMode = getSharedPreferences(PREFS_NAME, MODE_PRIVATE)
                .getBoolean(AUTO_IMPORT_CONNECTION_PREFIX + link.id, false)
            hasMorePendingRows = pendingRows.size > MAX_SYNC_PREVIEW
            status.text = "پیامک‌های ثبت‌نشده: " + pendingRows.size +
                " | قبلاً ثبت‌شده: " + importedBefore
            if (pendingRows.isEmpty()) {
                addText("همه پیامک‌های قابل‌شناسایی قبلاً ثبت شده‌اند.", 12f, false, dp(8))
                return@launch
            }
            pendingRows.take(MAX_SYNC_PREVIEW).forEach { candidate ->
                val parsed = candidate.parsed
                val checkbox = CheckBox(this@BankSmsInboxActivity).apply {
                    text = (if (parsed.direction == "INCOME") "واریز " else "برداشت ") +
                        money(parsed.amount, parsed.amountUnit) + " | " + formatDate(parsed.timestamp) +
                        "\nمانده: " + (parsed.balance?.let { money(it, parsed.amountUnit) } ?: "در پیامک نیست")
                    textSize = 12f
                    isChecked = true
                }
                candidateControls.add(CandidateControl(candidate, checkbox))
                if (!automaticMode) content.addView(checkbox)
            }
            if (automaticMode) {
                status.text = "ثبت خودکار پیامک‌های معتبر این حساب در حال انجام است..."
                confirmSync()
                return@launch
            }
            addText("انتقال بین حساب‌های خودتان به‌عنوان درآمد یا هزینه ثبت نمی‌شود. مانده فقط از پیامک دارای مانده معتبر و تاریخ قابل اتکا به‌روزرسانی می‌شود.", 11f, false, dp(8))
            addButton("ثبت پیامک‌های انتخاب‌شده و همگام‌سازی موجودی") { confirmSync() }
            if (hasMorePendingRows) {
                addText("برای مدیریت امن، در هر نوبت حداکثر " + MAX_SYNC_PREVIEW + " پیامک ثبت می‌شود. پس از ثبت این گروه، دوباره بررسی کنید تا پیامک‌های بعدی پردازش شوند.", 11f, false, dp(8))
            }
        }
    }

    private fun createAccount(candidate: ParsedCandidate) {
        val selectedBank = bank ?: return
        val suggested = selectedBank.name + " " + (candidate.parsed.maskedAccount ?: "")
        val name = EditText(this).apply {
            setText(suggested.trim())
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val starting = candidate.parsed.balance?.let { amountToToman(it, candidate.parsed.amountUnit) } ?: 0.0
        val balance = EditText(this).apply {
            hint = "موجودی آغازین به تومان"
            setText(if (candidate.parsed.balance != null) starting.toLong().toString() else "0")
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addTextTo(this, "نامی برای حساب وارد کنید:", 12f)
            addView(name)
            addTextTo(this, if (candidate.parsed.balance != null) "موجودی از آخرین پیامک دارای مانده خوانده شده است؛ در صورت نیاز اصلاح کنید." else "مانده در پیامک نبود؛ موجودی فعلی را خودتان وارد کنید.", 11f)
            addView(balance)
        }
        AlertDialog.Builder(this).setTitle("ساخت حساب بانکی").setView(panel)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ساخت و اتصال") { _, _ ->
                val title = name.text.toString().trim()
                val openingBalance = parseToman(balance.text.toString())
                if (title.isBlank() || openingBalance == null || openingBalance < 0.0) {
                    Toast.makeText(this, "نام یا موجودی معتبر نیست؛ حسابی ساخته نشد.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                lifecycleScope.launch {
                    try {
                        val saved = withContext(Dispatchers.IO) {
                            saveConnection(selectedBank, candidate, title, openingBalance)
                        }
                        if (saved == null) {
                            Toast.makeText(this@BankSmsInboxActivity, "این حساب قبلاً به مالیار متصل شده است؛ از مدیریت اتصال‌ها استفاده کنید.", Toast.LENGTH_LONG).show()
                        } else {
                            Toast.makeText(this@BankSmsInboxActivity, "حساب ساخته و متصل شد.", Toast.LENGTH_LONG).show()
                            startActivity(Intent(this@BankSmsInboxActivity, BankSmsInboxActivity::class.java)
                                .putExtra(EXTRA_CONNECTION_ID, saved.id))
                            finish()
                        }
                    } catch (_: Exception) {
                        Toast.makeText(this@BankSmsInboxActivity, "حساب ساخته نشد؛ اطلاعات قبلی شما تغییر نکرد.", Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun connectExisting(candidate: ParsedCandidate) {
        val selectedBank = bank ?: return
        lifecycleScope.launch {
            val accounts = withContext(Dispatchers.IO) {
                FinancialStatusManager(applicationContext).getAllAssetsList().filter { it.type == AssetType.BANK_ACCOUNT }
            }
            if (accounts.isEmpty()) {
                Toast.makeText(this@BankSmsInboxActivity, "ابتدا یک حساب بانکی در «حساب‌های من» بسازید.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val labels = accounts.map { it.title }
            val spinner = android.widget.Spinner(this@BankSmsInboxActivity).apply {
                adapter = android.widget.ArrayAdapter(this@BankSmsInboxActivity, android.R.layout.simple_spinner_dropdown_item, labels)
            }
            AlertDialog.Builder(this@BankSmsInboxActivity).setTitle("انتخاب حساب مقصد").setView(spinner)
                .setNegativeButton("انصراف", null)
                .setPositiveButton("اتصال حساب") { _, _ ->
                    lifecycleScope.launch {
                        try {
                            val chosen = accounts[spinner.selectedItemPosition]
                            val saved = withContext(Dispatchers.IO) { saveConnection(selectedBank, candidate, chosen.title, chosen.value, chosen.id) }
                            if (saved == null) {
                                Toast.makeText(this@BankSmsInboxActivity, "این شناسه حساب قبلاً متصل شده است.", Toast.LENGTH_LONG).show()
                            } else {
                                Toast.makeText(this@BankSmsInboxActivity, "حساب بانکی متصل شد.", Toast.LENGTH_LONG).show()
                                startActivity(Intent(this@BankSmsInboxActivity, BankSmsInboxActivity::class.java).putExtra(EXTRA_CONNECTION_ID, saved.id))
                                finish()
                            }
                        } catch (_: Exception) {
                            Toast.makeText(this@BankSmsInboxActivity, "اتصال انجام نشد؛ حساب و تراکنش‌های قبلی حفظ شدند.", Toast.LENGTH_LONG).show()
                        }
                    }
                }.show()
        }
    }

    private suspend fun saveConnection(
        selectedBank: IranianBank,
        candidate: ParsedCandidate,
        title: String,
        openingBalance: Double,
        existingAssetId: Long? = null
    ): BankSmsAccountConnection? {
        val accountIdentifier = candidate.parsed.accountIdentifier ?: return null
        val senderKey = IranianBankDirectory.normalize(candidate.sms.sender)
        val identityHash = accountIdentityHmac(selectedBank.id, accountIdentifier)
        val connectionId = sha256(selectedBank.id + "|" + senderKey + "|" + identityHash)
        val db = AppDatabase.getDatabase(applicationContext)
        val id = withContext(Dispatchers.IO) {
            db.withTransaction {
                if (db.bankDirectoryDao().getConnection(connectionId) != null) return@withTransaction null
                val assetId = if (existingAssetId != null) existingAssetId else {
                    db.financialStatusDao().insertAsset(
                        Asset(
                            type = AssetType.BANK_ACCOUNT,
                            title = title,
                            value = openingBalance,
                            description = "حساب متصل‌شده به پیامک بانکی " + selectedBank.name
                        )
                    )
                }
                val asset = db.financialStatusDao().getAssetById(assetId)
                    ?: error("Target bank account not found")
                check(asset.type == AssetType.BANK_ACCOUNT) { "Target asset is not a bank account" }
                // Existing asset balance is left untouched at link time. The first explicit sync
                // may replace it only when a trustworthy SMS balance is found.
                val connection = BankSmsAccountConnection(
                    id = connectionId,
                    bankId = selectedBank.id,
                    bankName = selectedBank.name,
                    senderKey = senderKey,
                    accountIdentityHash = identityHash,
                    maskedAccount = candidate.parsed.maskedAccount ?: "••••" + accountIdentifier.filter { it.isDigit() }.takeLast(4),
                    assetId = assetId
                )
                db.bankDirectoryDao().saveConnection(connection)
                if (existingAssetId == null) {
                    val anchorTime = if (candidate.parsed.balance != null) candidate.parsed.timestamp else System.currentTimeMillis()
                    db.bankSmsImportDao().saveAccountSyncState(
                        BankSmsAccountSyncState(assetId, anchorTime, openingBalance)
                    )
                }
                connection
            }
        }
        return id
    }

    private fun confirmSync() {
        val link = connection ?: return
        val asset = connectedAsset ?: return
        val selected = candidateControls.filter { it.checkbox.isChecked }.map { it.candidate }
        if (selected.isEmpty()) {
            status.text = "هیچ پیامکی برای ثبت انتخاب نشده است."
            return
        }
        status.text = "در حال ثبت تراکنش‌ها و کنترل موجودی..."
        lifecycleScope.launch {
            var imported = 0
            var duplicates = 0
            var balanceUpdates = 0
            var skipped = 0
            try {
                val db = AppDatabase.getDatabase(applicationContext)
                withContext(Dispatchers.IO) {
                    db.withTransaction {
                        val currentAsset = db.financialStatusDao().getAssetById(asset.id)
                            ?: error("Connected account no longer exists")
                        check(currentAsset.type == AssetType.BANK_ACCOUNT)
                        for (row in selected.sortedBy { it.parsed.timestamp }) {
                            val item = row.parsed
                            if (item.transactionType == "انتقال" || item.currencyCode != "IRR") {
                                skipped++
                                continue
                            }
                            val fingerprint = fingerprint(item)
                            val old = db.bankSmsImportDao().getRecord(fingerprint)
                            if (old?.transactionImported == true) {
                                duplicates++
                                continue
                            }
                            if (old == null) {
                                db.bankSmsImportDao().insertRecord(
                                    BankSmsImportRecord(fingerprint, asset.id, item.timestamp, false)
                                )
                            }
                            val amountToman = amountToToman(item.amount, item.amountUnit)
                            val previousSync = db.bankSmsImportDao().getAccountSyncState(asset.id)
                            val messageBalance = item.balance?.let { amountToToman(it, item.amountUnit) }
                            val description = "تراکنش بانکی " + item.bankName + " (ثبت از پیامک تأییدشده)"
                            if (item.direction == "INCOME") {
                                db.accountingDao().insertIncome(
                                    Income(amount = amountToman, description = description, date = item.timestamp,
                                        category = "واریز بانکی", accountId = asset.id)
                                )
                            } else if (item.direction == "EXPENSE") {
                                db.accountingDao().insertExpense(
                                    Expense(amount = amountToman, description = description, date = item.timestamp,
                                        category = "برداشت بانکی", accountId = asset.id)
                                )
                            } else {
                                skipped++
                                continue
                            }

                            if (previousSync == null) {
                                // Do not change a manually-entered balance using deltas until a bank baseline exists.
                                if (messageBalance != null) {
                                    val latestAsset = db.financialStatusDao().getAssetById(asset.id)
                                    if (latestAsset != null) db.financialStatusDao().updateAsset(
                                        latestAsset.copy(value = messageBalance, updatedAt = System.currentTimeMillis())
                                    )
                                    db.bankSmsImportDao().saveAccountSyncState(
                                        BankSmsAccountSyncState(asset.id, item.timestamp, messageBalance)
                                    )
                                    balanceUpdates++
                                }
                            } else if (item.timestamp > previousSync.lastBalanceTimestamp) {
                                val latestAsset = db.financialStatusDao().getAssetById(asset.id)
                                if (latestAsset != null) {
                                    val nextValue = if (messageBalance != null) {
                                        messageBalance
                                    } else if (item.direction == "INCOME") {
                                        latestAsset.value + amountToman
                                    } else {
                                        latestAsset.value - amountToman
                                    }
                                    db.financialStatusDao().updateAsset(latestAsset.copy(value = nextValue, updatedAt = System.currentTimeMillis()))
                                }
                                if (messageBalance != null) {
                                    db.bankSmsImportDao().saveAccountSyncState(
                                        BankSmsAccountSyncState(asset.id, item.timestamp, messageBalance)
                                    )
                                    balanceUpdates++
                                }
                            }
                            db.bankSmsImportDao().getRecord(fingerprint)?.let {
                                db.bankSmsImportDao().updateRecord(it.copy(accountId = asset.id, transactionImported = true))
                            }
                            imported++
                        }
                    }
                }
                MaliarSummaryWidgetProvider.requestUpdate(applicationContext)
                status.text = "گزارش همگام‌سازی " + asset.title + ":\nثبت‌شده: " + imported +
                    "\nتکراری: " + duplicates + "\nنیازمند بررسی/ردشده: " + skipped +
                    "\nبه‌روزرسانی مانده معتبر: " + balanceUpdates +
                    (if (hasMorePendingRows) "\nبرای پردازش پیامک‌های بعدی، دوباره دکمه بررسی را بزنید." else "") +
                    "\nهیچ پیامکی به سرور ارسال یا به‌صورت خام ذخیره نشد."
                candidateControls.forEach { it.checkbox.isEnabled = false }
            } catch (_: Exception) {
                status.text = "ثبت انجام نشد. عملیات تراکنش و سوابق در یک تراکنش پایگاه داده محافظت شدند؛ اطلاعات قبلی حفظ شده است."
            }
        }
    }

    private fun accountIdentityHmac(bankId: String, fullAccountIdentifier: String): String {
        val alias = "maliar_bank_sms_identity_hmac_v1"
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = (keyStore.getKey(alias, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
            generator.init(KeyGenParameterSpec.Builder(
                alias, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            ).setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build())
            generator.generateKey()
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        return mac.doFinal((bankId + "|" + fullAccountIdentifier).toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun fingerprint(item: SmartBankSmsResult): String {
        val account = item.accountIdentifier ?: "unknown-account:" + IranianBankDirectory.normalize(item.sender)
        val minute = item.timestamp / 60_000L
        val balance = item.balance?.toString() ?: "no-balance"
        val direction = if (item.direction == "INCOME") "INCOME" else "EXPENSE"
        return sha256(listOf(account, direction, item.amount.toString(), minute.toString(), balance).joinToString("|"))
    }

    private fun sha256(value: String): String =
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

    private fun amountToToman(amount: Long, unit: String): Double = when (unit) {
        "RIAL" -> amount.toDouble() / 10.0
        "TOMAN" -> amount.toDouble()
        else -> 0.0
    }

    private fun parseToman(value: String): Double? {
        val normalized = normalizeDigits(value).replace(",", "").replace("٬", "").replace("٫", ".")
        val cleaned = normalized.filter { it.isDigit() || it == '.' }
        return cleaned.toDoubleOrNull()
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { c ->
            append(when (c) {
                in '۰'..'۹' -> ('0'.code + c.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + c.code - '٠'.code).toChar()
                else -> c
            })
        }
    }

    private fun money(value: Long, unit: String): String {
        val label = if (unit == "RIAL") "ریال" else "تومان"
        return NumberFormat.getNumberInstance(Locale("fa", "IR")).format(value) + " " + label
    }

    private fun toman(value: Double): String =
        NumberFormat.getNumberInstance(Locale("fa", "IR")).format(value) + " تومان"

    private fun formatDate(timestamp: Long): String =
        SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("fa", "IR")).format(Date(timestamp))

    private fun showError(message: String) {
        page("اتصال بانکی", message)
        status.text = message
        addButton("بازگشت به خانه") { finish() }
    }

    private fun addText(text: String, size: Float, bold: Boolean, top: Int = 0) {
        content.addView(TextView(this).apply {
            this.text = text
            textSize = size
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            gravity = Gravity.RIGHT
            setPadding(0, top, 0, dp(4))
        })
    }

    private fun addTextTo(parent: LinearLayout, text: String, size: Float) {
        parent.addView(TextView(this).apply {
            this.text = text
            textSize = size
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(4), 0, dp(4))
        })
    }

    private fun addButton(label: String, callback: () -> Unit) {
        content.addView(Button(this).apply {
            text = label
            isAllCaps = false
            setOnClickListener { callback() }
        })
    }

    private fun smallButton(label: String, callback: () -> Unit): Button = Button(this).apply {
        text = label
        textSize = 11f
        isAllCaps = false
        setOnClickListener { callback() }
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_BANK_ID = "com.maliar.pro.extra.BANK_ID"
        const val EXTRA_CONNECTION_ID = "com.maliar.pro.extra.BANK_CONNECTION_ID"
        private const val EXTRA_OPEN_BANK_ID = "com.maliar.pro.extra.OPEN_BANK_ID"
        private const val PREFS_NAME = "bank_sms_import"
        private const val ALLOW_INBOX_SCAN_KEY = "allow_user_initiated_inbox_scan"
        private const val AUTO_IMPORT_CONNECTION_PREFIX = "auto_import_sms_connection_"
        private const val SMS_PERMISSION_REQUEST = 7611
        private const val MAX_INBOX_SCAN = 5000
        private const val MAX_SMS_BODY_LENGTH = 5000
        private const val MAX_SETUP_CANDIDATES = 20
        private const val MAX_SYNC_PREVIEW = 50
        private const val MIN_CONFIDENCE = 70
    }
}
