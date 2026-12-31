package com.maliar.pro.ui.bankconnect

import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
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
import com.maliar.pro.database.BankSmsPersonalTemplate
import com.maliar.pro.database.FinancialStatusManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import java.security.KeyStore
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/** Independent bank directory. It never reads the SMS inbox or uploads SMS content. */
class BankSmsHubActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private var incomingBody: String? = null
    private var senderField: EditText? = null
    private var smsField: EditText? = null
    private var currentBank: IranianBank? = null
    private var currentResult: SmartBankSmsResult? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        incomingBody = sharedText(intent)
        val detected = incomingBody?.let { IranianBankDirectory.detect(it) }
        val requestedBank = intent.getStringExtra(EXTRA_OPEN_BANK_ID)?.let { IranianBankDirectory.find(it) }
        when {
            detected != null -> showBank(detected)
            requestedBank != null -> showBank(requestedBank)
            else -> showDirectory()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        incomingBody = sharedText(intent)
        val detected = incomingBody?.let { IranianBankDirectory.detect(it) }
        val requestedBank = intent.getStringExtra(EXTRA_OPEN_BANK_ID)?.let { IranianBankDirectory.find(it) }
        when {
            detected != null -> showBank(detected)
            requestedBank != null -> showBank(requestedBank)
            else -> showDirectory()
        }
    }

    private fun sharedText(intent: Intent?): String? {
        if (intent?.action != Intent.ACTION_SEND && intent?.action != Intent.ACTION_SEND_MULTIPLE) return null
        return intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotBlank() }?.take(12_000)
    }

    private fun page(title: String, subtitle: String? = null) {
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutDirection = View.LAYOUT_DIRECTION_RTL
            setPadding(dp(16), dp(18), dp(16), dp(24))
        }
        scroll.addView(content)
        setContentView(scroll)
        addText(title, 20f, true)
        if (!subtitle.isNullOrBlank()) addText(subtitle, 13f, false, dp(8))
        addPrivacyNote()
    }

    private fun showDirectory() {
        currentBank = null
        currentResult = null
        page("مدیریت بانک‌ها و اتصال هوشمند پیامک بانکی", "بانک را انتخاب کنید تا صفحه مستقل نمونه پیامک، الگوها و حساب‌های متصل آن باز شود.")
        addText("بانک‌ها", 16f, true, dp(14))
        IranianBankDirectory.banks.forEach { bank ->
            addButton("🏦  " + bank.name) { showBank(bank) }
        }
        addText("اتصال‌های بانکی ذخیره‌شده", 16f, true, dp(16))
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(applicationContext)
                val assets = FinancialStatusManager(applicationContext).getAllAssetsList().associateBy { it.id }
                db.bankDirectoryDao().getAllConnections().map { Pair(it, assets[it.assetId]) }
            }
            if (rows.isEmpty()) addText("هنوز اتصالی ثبت نشده است.", 12f, false)
            rows.forEach { pair ->
                val connection = pair.first
                val asset = pair.second
                addText(connection.bankName + "  " + connection.maskedAccount + "  ←  " + (asset?.title ?: "حساب حذف‌شده"), 13f, false, dp(4))
                val actions = LinearLayout(this@BankSmsHubActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(smallButton("تغییر حساب") { replaceAccount(connection) }, weighted())
                    addView(smallButton("ویرایش نام") { renameAccount(connection.assetId) }, weighted())
                    addView(smallButton("قطع اتصال") { disconnect(connection) }, weighted())
                }
                content.addView(actions)
            }
        }
        addButton("آزمایشگاه تست پیامک") { chooseBankForTestLab() }
        addButton("بازگشت") { finish() }
    }

    private fun showBank(bank: IranianBank) {
        currentBank = bank
        currentResult = null
        page(bank.name, "نمونه پیامک را دستی وارد کنید یا از برنامه پیامک با گزینه اشتراک‌گذاری به این صفحه بفرستید.")
        val categoryLabel = when (bank.category) {
            com.maliar.pro.bankconnect.IranianBankCategory.BANK -> "بانک"
            com.maliar.pro.bankconnect.IranianBankCategory.FOREIGN_BANK -> "بانک خارجی"
            com.maliar.pro.bankconnect.IranianBankCategory.CREDIT_INSTITUTION -> "مؤسسه اعتباری"
            com.maliar.pro.bankconnect.IranianBankCategory.DIGITAL_BRAND -> "برند بانکی"
        }
        addText("نوع نهاد: " + categoryLabel, 11f, false, dp(4))
        if (bank.note.isNotBlank()) addText(bank.note, 12f, false, dp(6))
        bank.parentBankId?.let { parentId ->
            IranianBankDirectory.find(parentId)?.let { parent ->
                addText("برند/خدمت وابسته به " + parent.name + "؛ صفحه و الگوی پیامک این بخش مستقل نگهداری می‌شود.", 11f, false, dp(4))
            }
        }
        addText("الگوهای آماده", 15f, true, dp(10))
        addButton("بررسی به‌روزرسانی الگوهای آماده") { refreshRemoteCatalog(bank) }
        addButton("افزودن حساب با پیامک‌های گوشی") {
            startActivity(Intent(this, BankSmsInboxActivity::class.java)
                .putExtra(BankSmsInboxActivity.EXTRA_BANK_ID, bank.id))
        }
        addButton("آزمایشگاه تست الگوها") { showTestLab(bank) }
        val cachedRemoteTemplates = BankSmsTemplateCatalogRepository.getTemplates(this, bank.id)
        if (cachedRemoteTemplates.isNotEmpty()) {
            cachedRemoteTemplates.forEach { remote ->
                addText(remote.label + " — الگوی آماده نسخه " + BankSmsTemplateCatalogRepository.cachedVersion(this), 12f, true, dp(3))
            }
        }
        val builtInPresets = com.maliar.pro.bankconnect.BankSmsBuiltInPresets.forBank(bank.id)
        if (builtInPresets.isEmpty()) {
            addText("فعلاً موتور عمومی محافظه‌کارانه فعال است؛ قالب اختصاصی این بانک پس از آزمون نمونه‌های بیشتر افزوده می‌شود.", 12f, false)
        } else {
            builtInPresets.forEach { preset ->
                val evidence = when (preset.evidence) {
                    com.maliar.pro.bankconnect.BankSmsPresetEvidence.PREVIOUS_IMPORTER_TESTED -> "مبتنی بر قالب آزمایش‌شده قبلی؛ نیازمند تأیید مجدد"
                    com.maliar.pro.bankconnect.BankSmsPresetEvidence.SYNTHETIC_ONLY -> "قالب اولیه؛ نیازمند تأیید"
                    com.maliar.pro.bankconnect.BankSmsPresetEvidence.GENERIC_FALLBACK -> "عمومی"
                }
                addText(preset.title + " — " + evidence, 12f, true, dp(4))
                addText(preset.description, 11f, false, dp(2))
            }
        }
        addText("الگوهای شخصی", 15f, true, dp(12))
        lifecycleScope.launch {
            val templates = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(applicationContext).bankDirectoryDao().getTemplatesForBank(bank.id)
            }
            if (templates.isEmpty()) addText("هنوز الگوی شخصی ثبت نشده است.", 12f, false)
            templates.forEach { template ->
                addText(template.label + " | فرستنده: " + template.senderKey + " | واحد: " + template.amountUnit, 12f, false, dp(4))
                addButton("ویرایش این الگو") {
                    editTemplate(bank, template.senderKey, "", null, template)
                }
                addButton("حذف این الگو") {
                    AlertDialog.Builder(this@BankSmsHubActivity)
                        .setMessage("فقط الگو حذف می‌شود؛ پیامک‌ها و تراکنش‌های قبلی تغییر نمی‌کنند.")
                        .setNegativeButton("انصراف", null)
                        .setPositiveButton("حذف") { _, _ ->
                            lifecycleScope.launch {
                                withContext(Dispatchers.IO) {
                                    AppDatabase.getDatabase(applicationContext).bankDirectoryDao().deleteTemplate(template.id)
                                }
                                showBank(bank)
                            }
                        }.show()
                }
            }
        }

        addText("تحلیل نمونه پیامک", 15f, true, dp(14))
        senderField = addInput("نام یا شماره فرستنده (اختیاری)", "")
        smsField = addInput("متن پیامک", incomingBody.orEmpty(), true)
        incomingBody = null
        addButton("تحلیل و نمایش نتیجه") { analyze(bank) }

        addText("حساب‌های متصل به این بانک", 15f, true, dp(16))
        lifecycleScope.launch {
            val rows = withContext(Dispatchers.IO) {
                val db = AppDatabase.getDatabase(applicationContext)
                val assets = FinancialStatusManager(applicationContext).getAllAssetsList().associateBy { it.id }
                db.bankDirectoryDao().getConnectionsForBank(bank.id).map { Pair(it, assets[it.assetId]) }
            }
            if (rows.isEmpty()) addText("حسابی به این بانک متصل نشده است.", 12f, false)
            rows.forEach { pair ->
                val connection = pair.first
                addText(connection.maskedAccount + "  ←  " + (pair.second?.title ?: "حساب حذف‌شده"), 13f, false, dp(4))
                val actions = LinearLayout(this@BankSmsHubActivity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(smallButton("تغییر حساب") { replaceAccount(connection) }, weighted())
                    addView(smallButton("ویرایش نام") { renameAccount(connection.assetId) }, weighted())
                    addView(smallButton("قطع اتصال") { disconnect(connection) }, weighted())
                }
                content.addView(actions)
            }
        }
        addButton("بازگشت به بانک‌ها") { showDirectory() }
    }

    private fun chooseBankForTestLab() {
        val banks = IranianBankDirectory.banks
        AlertDialog.Builder(this)
            .setTitle("انتخاب بانک برای آزمایش الگو")
            .setItems(banks.map { it.name }.toTypedArray()) { _, index -> showTestLab(banks[index]) }
            .setNegativeButton("انصراف", null)
            .show()
    }

    /** Runs a sample through built-in, personal and downloaded templates independently. */
    private fun showTestLab(bank: IranianBank) {
        currentBank = bank
        currentResult = null
        page("آزمایشگاه تست پیامک — " + bank.name,
            "یک نمونه پیامک وارد کنید تا موتور داخلی، الگوهای آماده و الگوهای شخصی جداگانه آزمایش شوند. متن نمونه ذخیره یا ارسال نمی‌شود.")
        val sender = addInput("نام یا شماره فرستنده پیامک", "")
        val sample = addInput("متن کامل پیامک نمونه", "", true)
        addButton("آزمایش همه الگوهای فعال") {
            val body = sample.text?.toString()?.trim().orEmpty()
            val senderText = sender.text?.toString()?.trim().orEmpty()
            if (body.isBlank()) {
                sample.error = "متن نمونه را وارد کنید."
                return@addButton
            }
            lifecycleScope.launch {
                val personal = withContext(Dispatchers.IO) {
                    AppDatabase.getDatabase(applicationContext).bankDirectoryDao().getTemplatesForBank(bank.id)
                }
                val remote = BankSmsTemplateCatalogRepository.getTemplates(applicationContext, bank.id)
                val resultRows = mutableListOf<Pair<String, SmartBankSmsResult?>>()
                resultRows += "موتور داخلی برنامه" to BankSmsSmartParser.parse(
                    bank, senderText, body, System.currentTimeMillis(), emptyList()
                )
                (personal + remote).forEach { template ->
                    val source = if (template.id.startsWith("remote:")) "الگوی آماده: " else "الگوی شخصی: "
                    val matchesSender = template.senderKey.isBlank() ||
                        IranianBankDirectory.normalize(template.senderKey) == IranianBankDirectory.normalize(senderText)
                    val parsed = if (matchesSender) {
                        BankSmsSmartParser.parse(bank, senderText, body, System.currentTimeMillis(), listOf(template))
                    } else null
                    resultRows += (source + template.label) to parsed
                }
                // Keep the sample fields visible so the user can adjust and rerun the test.
                content.removeViews(5, (content.childCount - 5).coerceAtLeast(0))
                var successful = 0
                resultRows.forEach { pair ->
                    val result = pair.second
                    if (result == null) {
                        addText(pair.first + " — پیامک با این الگو شناسایی نشد.", 12f, false, dp(8))
                    } else {
                        successful++
                        addText(
                            pair.first + "\n" +
                                (if (result.direction == "INCOME") "واریز" else "برداشت") + ": " +
                                result.amountLabel() + "\nمانده: " + result.balanceLabel() +
                                "\nحساب: " + (result.maskedAccount ?: "شناسه کامل در پیامک نیست") +
                                "\nاطمینان اولیه: " + result.confidence + "٪",
                            12f, true, dp(8)
                        )
                        addButton("استفاده از این نتیجه برای اتصال حساب") { showResult(bank, result, body) }
                    }
                }
                addText("نتیجه: " + successful + " الگو از " + resultRows.size + " حالت، پیامک را تحلیل کردند. اطمینان درصدی تضمین صحت نیست؛ مبلغ، واحد و جهت را بررسی کنید.", 12f, false, dp(10))
                addButton("تعریف یا اصلاح الگوی شخصی") {
                    val selected = resultRows.firstOrNull { it.second != null }?.second
                    editTemplate(bank, senderText, body, selected)
                }
                addButton("بازگشت به بانک") { showBank(bank) }
            }
        }
        addButton("بازگشت به بانک") { showBank(bank) }
    }

    private fun analyze(bank: IranianBank) {
        val body = smsField?.text?.toString()?.trim().orEmpty()
        if (body.isBlank()) {
            smsField?.error = "نمونه پیامک را وارد کنید."
            return
        }
        val sender = senderField?.text?.toString()?.trim().orEmpty()
        lifecycleScope.launch {
            val personalTemplates = withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(applicationContext).bankDirectoryDao().getTemplatesForBank(bank.id)
            }
            val remoteTemplates = BankSmsTemplateCatalogRepository.getTemplates(applicationContext, bank.id)
            val templates = personalTemplates + remoteTemplates
            val result = BankSmsSmartParser.parse(bank, sender, body, System.currentTimeMillis(), templates)
            if (result == null) {
                currentResult = null
                addText("قالب پیامک شناسایی نشد یا جهت تراکنش مبهم است. هیچ داده‌ای ذخیره نشد.", 13f, true, dp(10))
                addButton("تعریف الگوی شخصی از این نمونه") { editTemplate(bank, sender, body, null) }
            } else {
                currentResult = result
                showResult(bank, result, body)
            }
        }
    }

    private fun showResult(bank: IranianBank, item: SmartBankSmsResult, sample: String) {
        addText("نتیجه تحلیل — پیش از تأیید بررسی کنید", 16f, true, dp(12))
        val date = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale("fa", "IR")).format(Date(item.timestamp))
        val rows = listOf(
            "بانک" to item.bankName,
            "فرستنده" to item.sender.ifBlank { "نامشخص" },
            "شماره حساب" to (item.maskedAccount ?: "در پیامک مشخص نیست"),
            "شماره کارت" to (item.maskedCard ?: "در پیامک مشخص نیست؛ با شماره حساب اشتباه گرفته نمی‌شود"),
            "شناسه کامل حساب" to if (item.accountIdentifier == null) "برای اتصال قطعی کافی نیست" else "شناسایی شد؛ فقط هش ذخیره می‌شود",
            "مبلغ" to item.amountLabel(),
            "نوع تراکنش" to (if (item.direction == "INCOME") "واریز" else "برداشت") + " — " + item.transactionType,
            "مانده" to item.balanceLabel(),
            "تاریخ و ساعت" to date + if (item.timestampFromMessage) " (از متن)" else " (زمان دریافت/فعلی)",
            "واحد پول" to if (item.amountUnit == "UNKNOWN") "نامشخص" else item.amountUnit,
            "شاخص اطمینان اولیه" to item.confidence.toString() + "٪ (نه تضمین صحت)",
            "منبع" to when (item.source) {
                "PERSONAL_TEMPLATE" -> "الگوی شخصی"
                "REMOTE_TEMPLATE" -> "الگوی آماده دریافت‌شده"
                else -> "الگوی داخلی برنامه"
            }
        )
        rows.forEach { addText(it.first + ": " + it.second, 13f, false, dp(4)) }
        addText("متن نمونه فقط در حافظه همین صفحه است؛ در دیتابیس ذخیره نمی‌شود.", 11f, false, dp(8))
        addButton("اتصال به حساب بانکی موجود") { connectExisting(bank, item) }
        addButton("ساخت حساب جدید و اتصال (با تأیید)") { createAccount(bank, item) }
        addButton("تعریف و ذخیره الگوی شخصی") { editTemplate(bank, item.sender, sample, item) }
    }

    private fun connectExisting(bank: IranianBank, item: SmartBankSmsResult) {
        if (item.sender.isBlank()) {
            Toast.makeText(this, "برای اتصال پایدار، نام یا شماره فرستنده پیامک را هم وارد کنید.", Toast.LENGTH_LONG).show()
            return
        }
        if (item.accountIdentifier.isNullOrBlank()) {
            AlertDialog.Builder(this).setTitle("شناسه حساب کافی نیست")
                .setMessage("پیامک فقط شماره ماسک‌شده یا چهار رقم آخر را دارد. اتصال خودکار غیرفعال است تا چند حساب یک بانک با هم اشتباه نشوند.")
                .setPositiveButton("متوجه شدم", null).show()
            return
        }
        lifecycleScope.launch {
            val accounts = withContext(Dispatchers.IO) {
                FinancialStatusManager(applicationContext).getAllAssetsList().filter { it.type == AssetType.BANK_ACCOUNT }
            }
            if (accounts.isEmpty()) {
                Toast.makeText(this@BankSmsHubActivity, "ابتدا از بخش حساب‌های من حساب بانکی بسازید.", Toast.LENGTH_LONG).show()
                return@launch
            }
            val spinner = Spinner(this@BankSmsHubActivity).apply {
                adapter = ArrayAdapter(this@BankSmsHubActivity, android.R.layout.simple_spinner_dropdown_item, accounts.map { it.title })
            }
            AlertDialog.Builder(this@BankSmsHubActivity).setTitle("انتخاب حساب مقصد").setView(spinner)
                .setNegativeButton("انصراف", null)
                .setPositiveButton("تأیید اتصال") { _, _ ->
                    lifecycleScope.launch { persistConnection(bank, item, accounts[spinner.selectedItemPosition].id) }
                }.show()
        }
    }

    private suspend fun persistConnection(bank: IranianBank, item: SmartBankSmsResult, assetId: Long) {
        val fullId = item.accountIdentifier ?: return
        val senderKey = IranianBankDirectory.normalize(item.sender)
        try {
            val hash = hmacAccountIdentity(bank.id, fullId)
            val connectionId = digest(bank.id + "|" + senderKey + "|" + hash)
            val masked = item.maskedAccount ?: "••••" + fullId.takeLast(4)
            withContext(Dispatchers.IO) {
                AppDatabase.getDatabase(applicationContext).bankDirectoryDao().saveConnection(
                    BankSmsAccountConnection(
                        id = connectionId, bankId = bank.id, bankName = bank.name,
                        senderKey = senderKey, accountIdentityHash = hash,
                        maskedAccount = masked, assetId = assetId
                    )
                )
            }
            Toast.makeText(this, "اتصال ذخیره شد؛ شناسه کامل حساب نگهداری نشده است.", Toast.LENGTH_LONG).show()
            showBank(bank)
        } catch (_: Exception) {
            Toast.makeText(this, "ذخیره امن شناسه حساب در Android Keystore انجام نشد؛ اتصال ذخیره نشد.", Toast.LENGTH_LONG).show()
        }
    }

    private fun createAccount(bank: IranianBank, item: SmartBankSmsResult) {
        if (item.sender.isBlank()) {
            Toast.makeText(this, "برای اتصال پایدار، ابتدا نام یا شماره فرستنده پیامک را وارد کنید.", Toast.LENGTH_LONG).show()
            return
        }
        val fullId = item.accountIdentifier
        if (fullId.isNullOrBlank()) {
            Toast.makeText(this, "برای ساخت حساب، پیامک باید شناسه کامل و قابل اتکای حساب داشته باشد.", Toast.LENGTH_LONG).show()
            return
        }
        val name = EditText(this).apply {
            setText(bank.name + " " + (item.maskedAccount ?: ""))
            inputType = InputType.TYPE_CLASS_TEXT
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addTextTo(this, "نام حساب جدید:", 12f)
            addView(name)
            addTextTo(this, "مانده آغازین فقط با واحد پول مشخص از پیامک خوانده می‌شود؛ در غیر این صورت صفر خواهد بود.", 11f)
        }
        AlertDialog.Builder(this).setTitle("تأیید ساخت حساب بانکی").setView(panel)
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ساخت حساب و اتصال") { _, _ ->
                val title = name.text.toString().trim()
                if (title.isBlank()) return@setPositiveButton
                lifecycleScope.launch {
                    try {
                        val openingBalance = when (item.amountUnit) {
                            "RIAL" -> (item.balance ?: 0L).toDouble() / 10.0
                            "TOMAN" -> (item.balance ?: 0L).toDouble()
                            else -> 0.0
                        }
                        val db = AppDatabase.getDatabase(applicationContext)
                        withContext(Dispatchers.IO) {
                            db.withTransaction {
                                val assetId = db.financialStatusDao().insertAsset(
                                    Asset(
                                        type = AssetType.BANK_ACCOUNT,
                                        title = title,
                                        value = openingBalance,
                                        description = "ساخته‌شده با تأیید کاربر از بخش اتصال پیامک بانک " + bank.name
                                    )
                                )
                                val senderKey = IranianBankDirectory.normalize(item.sender)
                                val hash = hmacAccountIdentity(bank.id, fullId)
                                db.bankDirectoryDao().saveConnection(
                                    BankSmsAccountConnection(
                                        id = digest(bank.id + "|" + senderKey + "|" + hash),
                                        bankId = bank.id, bankName = bank.name,
                                        senderKey = senderKey, accountIdentityHash = hash,
                                        maskedAccount = item.maskedAccount ?: "••••" + fullId.takeLast(4),
                                        assetId = assetId
                                    )
                                )
                                if (item.balance != null && item.amountUnit in setOf("RIAL", "TOMAN")) {
                                    val balanceToman = if (item.amountUnit == "RIAL") {
                                        item.balance.toDouble() / 10.0
                                    } else item.balance.toDouble()
                                    db.bankSmsImportDao().saveAccountSyncState(
                                        com.maliar.pro.database.BankSmsAccountSyncState(
                                            accountId = assetId,
                                            lastBalanceTimestamp = item.timestamp,
                                            balanceToman = balanceToman
                                        )
                                    )
                                }
                            }
                        }
                        Toast.makeText(this@BankSmsHubActivity, "حساب ساخته و متصل شد.", Toast.LENGTH_LONG).show()
                        showBank(bank)
                    } catch (_: Exception) {
                        Toast.makeText(this@BankSmsHubActivity, "عملیات انجام نشد؛ حساب یا اتصال جدیدی ثبت نشد.", Toast.LENGTH_LONG).show()
                    }
                }
            }.show()
    }

    private fun editTemplate(
        bank: IranianBank,
        sender: String,
        sample: String,
        parsed: SmartBankSmsResult?,
        existing: BankSmsPersonalTemplate? = null
    ) {
        val senderEdit = dialogInput("شناسه دقیق فرستنده", existing?.senderKey ?: sender)
        val amountEdit = dialogInput(
            "عبارت ثابت پیش از مبلغ",
            existing?.amountMarker ?: when {
                sample.contains("مبلغ") -> "مبلغ"
                sample.contains("برداشت") -> "برداشت"
                sample.contains("واریز") -> "واریز"
                else -> "مبلغ"
            }
        )
        val balanceEdit = dialogInput("عبارت پیش از مانده (اختیاری)", existing?.balanceMarker ?: if (sample.contains("مانده")) "مانده" else "")
        val accountEdit = dialogInput("عبارت پیش از شناسه حساب", existing?.accountMarker ?: "حساب")
        val incomeEdit = dialogInput("نشانه‌های واریز با | جدا شوند", existing?.incomingMarkers ?: "واریز|دریافت|بستانکار")
        val expenseEdit = dialogInput("نشانه‌های برداشت با | جدا شوند", existing?.outgoingMarkers ?: "برداشت|خرید|پرداخت|کارمزد|کسر")
        val unit = Spinner(this).apply {
            adapter = ArrayAdapter(this@BankSmsHubActivity, android.R.layout.simple_spinner_dropdown_item, listOf("نامشخص", "ریال", "تومان"))
            setSelection(when (existing?.amountUnit ?: parsed?.amountUnit) { "RIAL" -> 1; "TOMAN" -> 2; else -> 0 })
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addTextTo(this, "فقط فیلدهای الگو ذخیره می‌شوند؛ متن پیامک نمونه ذخیره نمی‌شود.", 12f)
            addView(senderEdit); addView(amountEdit); addView(balanceEdit); addView(accountEdit)
            addView(incomeEdit); addView(expenseEdit); addView(unit)
        }
        AlertDialog.Builder(this).setTitle(if (existing == null) "تعریف الگوی شخصی" else "ویرایش الگوی شخصی")
            .setView(panel)
            .setNegativeButton("انصراف", null)
            .setPositiveButton(if (existing == null) "بررسی و ذخیره" else "ذخیره تغییرات") { _, _ ->
                val senderKey = IranianBankDirectory.normalize(senderEdit.text.toString())
                val marker = amountEdit.text.toString().trim()
                val extracted = if (existing == null) BankSmsSmartParser.extractNumberAfterMarker(sample, marker) else null
                if (senderKey.isBlank() || marker.isBlank() || marker.length > 80 ||
                    (existing == null && (extracted == null || (parsed != null && extracted != parsed.amount)))) {
                    Toast.makeText(this, "فرستنده یا عبارت مبلغ معتبر نیست؛ الگو ذخیره نشد.", Toast.LENGTH_LONG).show()
                    return@setPositiveButton
                }
                val amountUnit = when (unit.selectedItemPosition) { 1 -> "RIAL"; 2 -> "TOMAN"; else -> "UNKNOWN" }
                val template = BankSmsPersonalTemplate(
                    id = existing?.id ?: UUID.randomUUID().toString(),
                    bankId = bank.id, bankName = bank.name,
                    label = existing?.label ?: "الگوی شخصی " + SimpleDateFormat("yyyyMMdd-HHmm", Locale.US).format(Date()),
                    senderKey = senderKey, amountMarker = marker,
                    balanceMarker = balanceEdit.text.toString().trim().take(80),
                    accountMarker = accountEdit.text.toString().trim().take(80),
                    incomingMarkers = incomeEdit.text.toString().trim().take(300),
                    outgoingMarkers = expenseEdit.text.toString().trim().take(300),
                    amountUnit = amountUnit,
                    currencyCode = if (amountUnit == "UNKNOWN") "UNKNOWN" else "IRR",
                    createdAt = existing?.createdAt ?: System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        AppDatabase.getDatabase(applicationContext).bankDirectoryDao().saveTemplate(template)
                    }
                    Toast.makeText(
                        this@BankSmsHubActivity,
                        if (existing == null) "الگوی شخصی ذخیره شد؛ متن نمونه نگهداری نشده است." else "الگوی شخصی ویرایش شد.",
                        Toast.LENGTH_LONG
                    ).show()
                    showBank(bank)
                }
            }.show()
    }

    private fun refreshRemoteCatalog(bank: IranianBank) {
        Toast.makeText(this, "در حال بررسی فهرست الگوهای آماده؛ هیچ پیامکی ارسال نمی‌شود.", Toast.LENGTH_SHORT).show()
        lifecycleScope.launch {
            try {
                val count = BankSmsTemplateCatalogRepository.refresh(applicationContext)
                Toast.makeText(this@BankSmsHubActivity, "فهرست به‌روزرسانی شد؛ تعداد الگوهای معتبر: " + count, Toast.LENGTH_LONG).show()
            } catch (_: Exception) {
                Toast.makeText(this@BankSmsHubActivity, "به‌روزرسانی انجام نشد؛ الگوهای ذخیره‌شده و شخصی بدون تغییر باقی ماندند.", Toast.LENGTH_LONG).show()
            }
            showBank(bank)
        }
    }

    private fun replaceAccount(connection: BankSmsAccountConnection) {
        lifecycleScope.launch {
            val accounts = withContext(Dispatchers.IO) {
                FinancialStatusManager(applicationContext).getAllAssetsList().filter { it.type == AssetType.BANK_ACCOUNT }
            }
            if (accounts.isEmpty()) return@launch
            val spinner = Spinner(this@BankSmsHubActivity).apply {
                adapter = ArrayAdapter(this@BankSmsHubActivity, android.R.layout.simple_spinner_dropdown_item, accounts.map { it.title })
                setSelection(accounts.indexOfFirst { it.id == connection.assetId }.coerceAtLeast(0))
            }
            AlertDialog.Builder(this@BankSmsHubActivity).setTitle("تغییر حساب مقصد").setView(spinner)
                .setNegativeButton("انصراف", null)
                .setPositiveButton("ذخیره") { _, _ ->
                    lifecycleScope.launch {
                        withContext(Dispatchers.IO) {
                            AppDatabase.getDatabase(applicationContext).bankDirectoryDao()
                                .saveConnection(connection.copy(assetId = accounts[spinner.selectedItemPosition].id, updatedAt = System.currentTimeMillis()))
                        }
                        showDirectory()
                    }
                }.show()
        }
    }

    private fun renameAccount(assetId: Long) {
        lifecycleScope.launch {
            val manager = FinancialStatusManager(applicationContext)
            val asset = withContext(Dispatchers.IO) { manager.getAllAssetsList().firstOrNull { it.id == assetId } } ?: return@launch
            val edit = dialogInput("نام جدید حساب", asset.title)
            AlertDialog.Builder(this@BankSmsHubActivity).setTitle("ویرایش نام حساب").setView(edit)
                .setNegativeButton("انصراف", null)
                .setPositiveButton("ذخیره") { _, _ ->
                    val name = edit.text.toString().trim()
                    if (name.isNotBlank()) lifecycleScope.launch {
                        withContext(Dispatchers.IO) { manager.updateAsset(asset.copy(title = name, updatedAt = System.currentTimeMillis())) }
                        showDirectory()
                    }
                }.show()
        }
    }

    private fun disconnect(connection: BankSmsAccountConnection) {
        AlertDialog.Builder(this).setTitle("قطع اتصال بانک")
            .setMessage("فقط اتصال حذف می‌شود؛ حساب مالیار و تراکنش‌های قبلی باقی می‌مانند.")
            .setNegativeButton("انصراف", null)
            .setPositiveButton("قطع اتصال") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) { AppDatabase.getDatabase(applicationContext).bankDirectoryDao().deleteConnection(connection.id) }
                    showDirectory()
                }
            }.show()
    }

    private fun addPrivacyNote() {
        content.addView(TextView(this).apply {
            text = "حریم خصوصی: روش Share و ورود دستی بدون مجوز پیامک کار می‌کند. در نسخه مایکت، صندوق پیامک فقط پس از اجازه صریح و زدن دکمه بررسی برای بانک یا حساب انتخاب‌شده خوانده می‌شود؛ اسکن پس‌زمینه نداریم و متن خام ذخیره یا ارسال نمی‌شود."
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(dp(10), dp(10), dp(10), dp(10))
            setBackgroundColor(0x11000000)
        })
    }

    private fun addText(text: String, size: Float, bold: Boolean, top: Int = 0) {
        content.addView(TextView(this).apply {
            this.text = text
            textSize = size
            if (bold) setTypeface(typeface, Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
            gravity = Gravity.RIGHT
            setPadding(0, top, 0, dp(3))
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
        textSize = 10f
        isAllCaps = false
        setOnClickListener { callback() }
    }

    private fun addInput(hintText: String, initial: String, multiline: Boolean = false): EditText {
        val edit = EditText(this).apply {
            hint = hintText
            setText(initial)
            textSize = 13f
            inputType = if (multiline) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE else InputType.TYPE_CLASS_TEXT
            if (multiline) { minLines = 4; maxLines = 8; gravity = Gravity.TOP or Gravity.RIGHT }
        }
        content.addView(edit)
        return edit
    }

    private fun dialogInput(hintText: String, initial: String): EditText = EditText(this).apply {
        hint = hintText
        setText(initial)
        textSize = 13f
    }

    private fun addTextTo(parent: LinearLayout, text: String, size: Float) {
        parent.addView(TextView(this).apply { this.text = text; textSize = size; setPadding(0, dp(4), 0, dp(4)) })
    }

    private fun weighted(): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)

    /**
     * Uses a non-exportable Android Keystore HMAC key for stable, device-local account
     * identity. A copied database/preferences file alone cannot brute-force account IDs.
     * If Keystore is unavailable, the connection fails closed rather than using a plain hash.
     */
    private fun hmacAccountIdentity(bankId: String, fullAccountIdentifier: String): String {
        val alias = "maliar_bank_sms_identity_hmac_v1"
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val key = (keyStore.getKey(alias, null) as? SecretKey) ?: run {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_HMAC_SHA256, "AndroidKeyStore")
            generator.init(
                KeyGenParameterSpec.Builder(
                    alias,
                    KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
                ).setKeySize(256).setDigests(KeyProperties.DIGEST_SHA256).build()
            )
            generator.generateKey()
        }
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(key)
        return mac.doFinal("$bankId|$fullAccountIdentifier".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        const val EXTRA_OPEN_BANK_ID = "com.maliar.pro.extra.OPEN_BANK_ID"
    }
}
