package com.maliar.pro.viewmodels

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.maliar.pro.database.AccountingManager
import com.maliar.pro.database.ReminderManager
import com.maliar.pro.database.FinancialStatusManager
import com.maliar.pro.database.Income
import com.maliar.pro.database.Expense
import com.maliar.pro.database.Reminder
import com.maliar.pro.database.Priority
import com.maliar.pro.database.RecurringType
import com.maliar.pro.database.ContactManager
import com.maliar.pro.database.CustomerManager
import com.maliar.pro.database.MarketAssistantManager
import com.maliar.pro.database.MarketPriceTrendAssistant
import com.maliar.pro.database.BusinessManager
import com.maliar.pro.models.AIProvider
import com.maliar.pro.utils.PreferencesManager
import com.maliar.pro.utils.VoiceCallHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.util.Date
import org.json.JSONArray
import org.json.JSONObject

class AssistantViewModel(
    private val appContext: android.content.Context,
    private val accountingManager: AccountingManager,
    private val reminderManager: ReminderManager,
    private val financialManager: FinancialStatusManager
) : ViewModel() {
    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()
    private val _isProcessing = MutableStateFlow(false)
    val isProcessing: StateFlow<Boolean> = _isProcessing.asStateFlow()
    // Pending natural-language writes are held in memory until the user explicitly confirms.
    private var pendingWriteCommand: String? = null

    private enum class DeleteKind(val label: String) {
        INCOME("درآمد"), EXPENSE("هزینه"), ASSET("دارایی"), DEBT("بدهی"), GOAL("هدف مالی")
    }

    private data class PendingDelete(
        val kind: DeleteKind,
        val id: Long,
        val title: String,
        val amount: Double,
        val createdAt: Long
    )

    private data class DeleteResolution(
        val target: PendingDelete? = null,
        val message: String
    )

    private data class PendingEdit(
        val kind: DeleteKind,
        val id: Long,
        val title: String,
        val oldAmount: Double,
        val createdAt: Long,
        val newAmount: Double
    )

    private data class EditResolution(
        val target: PendingEdit? = null,
        val message: String
    )

    private var pendingDeleteTarget: PendingDelete? = null
    private var pendingEditTarget: PendingEdit? = null
    private data class PendingCustomerEdit(
        val id: Long, val oldName: String, val oldPhone: String, val oldDescription: String,
        val newName: String, val newPhone: String, val newDescription: String,
        val fieldLabel: String, val newValue: String
    )
    private data class CustomerEditResolution(val target: PendingCustomerEdit? = null, val message: String)
    private var pendingCustomerEdit: PendingCustomerEdit? = null
    private val customerManager by lazy { CustomerManager(appContext) }
    private data class PendingProductEdit(
        val id: Long,
        val oldName: String, val oldCategory: String, val oldBrand: String, val oldModel: String, val oldBarcode: String,
        val newCategory: String, val newBrand: String, val newModel: String, val newBarcode: String,
        val fieldLabel: String, val newValue: String
    )
    private data class ProductEditResolution(val target: PendingProductEdit? = null, val message: String)
    private var pendingProductEdit: PendingProductEdit? = null
    private val marketAssistantManager by lazy { MarketAssistantManager(appContext) }
    private data class PendingStockAdjustment(
        val productName: String,
        val expectedQuantity: Double,
        val quantityDelta: Double
    )
    private data class StockAdjustmentResolution(val target: PendingStockAdjustment? = null, val message: String)
    private var pendingStockAdjustment: PendingStockAdjustment? = null
    private data class PendingMarketQuote(val productId: Long, val productName: String, val priceType: String, val price: Double)
    private data class MarketQuoteResolution(val target: PendingMarketQuote? = null, val message: String)
    private var pendingMarketQuote: PendingMarketQuote? = null
    private val businessManager by lazy { BusinessManager(appContext) }

    enum class ResponseSource(val label: String, val metricKey: String) {
        LOCAL("پاسخ بر اساس داده‌ها و محاسبات خود برنامه", "local"),
        ONLINE("پاسخ مدل هوش مصنوعی آنلاین", "online"),
        FALLBACK("پاسخ جایگزین؛ مدل آنلاین پاسخ نداد", "fallback"),
        SYSTEM("پیام سیستمی برنامه", "system"),
        UNKNOWN("", "unknown")
    }

    data class ChatMessage(
        val id: String, val text: String, val isUser: Boolean,
        val source: ResponseSource = ResponseSource.UNKNOWN
    )

    private fun appendAssistantMessage(text: String, source: ResponseSource) {
        com.maliar.pro.utils.AssistantRoutingDiagnostics(appContext).record(source.metricKey)
        _chatMessages.value = _chatMessages.value + ChatMessage(
            (System.currentTimeMillis() + 1).toString(), text, false, source
        )
    }
    data class QuickTransactionPreview(
        val isIncome: Boolean,
        val amount: Double,
        val description: String
    )

    private val smartReminderManager by lazy { com.maliar.pro.database.SmartReminderManager(appContext) }

    fun previewQuickTransaction(message: String): QuickTransactionPreview? {
        val normalized = message.trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
        // The quick dialog bypasses sendMessage() and therefore must be stricter:
        // a report such as "هزینه‌های برج ۱۱ چقدر بوده؟" contains both an expense
        // keyword and a parseable number (11), but is not a transaction command.
        val questionOrReportTerms = listOf(
            "؟", "چقدر", "چند", "کجا", "کدام", "کدوم", "چرا", "چطور", "چگونه",
            "تحلیل", "گزارش", "مقایسه", "وضعیت", "بررسی", "برج", "ماه", "ماهانه",
            "این ماه", "ماه جاری", "امروز", "دیروز", "هفته", "سال"
        )
        if (questionOrReportTerms.any { normalized.contains(it) }) return null
        if (listOf("ویرایش", "تغییر", "اصلاح").any { normalized.contains(it) }) return null

        val incomeKeywords = listOf("درآمد", "حقوق", "دریافت کردم", "دریافتی", "واریز شد", "واریز کردم", "فروش")
        val expenseKeywords = listOf("هزینه", "خرج کردم", "خرج شد", "پرداخت کردم", "خریدم", "خرید کردم", "پرداختی")
        val isIncome = incomeKeywords.any { normalized.contains(it) }
        val isExpense = expenseKeywords.any { normalized.contains(it) }
        if (isIncome == isExpense) return null

        // Require an explicit action phrase before opening a direct transaction dialog.
        // Mere mention of "هزینه/درآمد" plus a number is not sufficient intent to write.
        val explicitWritePhrases = listOf(
            "ثبت کن", "ثبت هزینه", "ثبت درآمد", "هزینه ثبت کن", "درآمد ثبت کن",
            "اضافه کن", "وارد کن", "ذخیره کن", "پرداخت کردم", "پرداخت شد",
            "خرج کردم", "خرج شد", "هزینه کردم", "خریدم", "خرید کردم",
            "دریافت کردم", "واریز کردم", "واریز شد", "حقوق گرفتم", "فروختم"
        )
        if (explicitWritePhrases.none { normalized.contains(it) }) return null

        val amount = parsePersianAmount(normalized) ?: return null
        if (amount <= 0.0) return null
        return QuickTransactionPreview(isIncome, amount, message.trim())
    }

    fun confirmQuickTransaction(preview: QuickTransactionPreview) {
        viewModelScope.launch {
            val formatted = com.maliar.pro.utils.CurrencyFormatter.format(preview.amount, "")
            if (preview.isIncome) {
                accountingManager.addIncome(
                    Income(amount = preview.amount, description = preview.description, date = Date().time)
                )
            } else {
                accountingManager.addExpense(
                    Expense(amount = preview.amount, description = preview.description, date = Date().time)
                )
            }
            val kind = if (preview.isIncome) "درآمد" else "هزینه"
            val balance = com.maliar.pro.utils.CurrencyFormatter.format(accountingManager.getBalance(), "")
            appendAssistantMessage(
                "✅ $kind به مبلغ $formatted تومان ثبت شد.\n💰 موجودی جدید: $balance تومان",
                ResponseSource.LOCAL
            )
        }
    }

    fun sendMessage(message: String) {
        viewModelScope.launch {
            _isProcessing.value = true
            _chatMessages.value = _chatMessages.value + ChatMessage(System.currentTimeMillis().toString(), message, true)

            // Never mutate accounting, reminders, assets, debts, or goals from a
            // single natural-language message. First show a preview and wait for an
            // explicit confirmation in the next message.
            val pending = pendingWriteCommand
            if (pending != null) {
                val decision = message.trim().lowercase()
                    .replace('ي', 'ی').replace('ك', 'ک')
                if (decision in setOf("تأیید", "تایید", "بله", "بله ثبت کن", "اجرا کن", "انجام بده", "تأیید و ثبت")) {
                    pendingWriteCommand = null
                    val deleteSnapshot = pendingDeleteTarget
                    val editSnapshot = pendingEditTarget
                    val customerEditSnapshot = pendingCustomerEdit
                    val productEditSnapshot = pendingProductEdit
                    val stockAdjustmentSnapshot = pendingStockAdjustment
                    val marketQuoteSnapshot = pendingMarketQuote
                    pendingDeleteTarget = null
                    pendingEditTarget = null
                    pendingCustomerEdit = null
                    pendingProductEdit = null
                    pendingStockAdjustment = null
                    pendingMarketQuote = null
                    val result = when {
                        marketQuoteSnapshot != null -> executeManualMarketQuote(marketQuoteSnapshot)
                        stockAdjustmentSnapshot != null -> executeStockAdjustment(stockAdjustmentSnapshot)
                        productEditSnapshot != null -> executeProductProfileEdit(productEditSnapshot)
                        customerEditSnapshot != null -> executeCustomerProfileEdit(customerEditSnapshot)
                        deleteSnapshot != null -> executePendingDelete(deleteSnapshot)
                        editSnapshot != null && (editSnapshot.kind == DeleteKind.INCOME || editSnapshot.kind == DeleteKind.EXPENSE) ->
                            executeAccountingEdit(editSnapshot)
                        editSnapshot != null -> executePendingEdit(editSnapshot)
                        else -> runLocalCommand(pending)
                            ?: "⚠️ دستور قبلی دیگر قابل اجرا نبود؛ لطفاً آن را دوباره و دقیق‌تر وارد کنید."
                    }
                    val guardedOperation = deleteSnapshot != null || editSnapshot != null || customerEditSnapshot != null || productEditSnapshot != null || stockAdjustmentSnapshot != null || marketQuoteSnapshot != null
                    appendAssistantMessage(result, if (guardedOperation && !result.startsWith("✅")) ResponseSource.SYSTEM else ResponseSource.LOCAL)
                    _isProcessing.value = false
                    return@launch
                }
                if (decision in setOf("لغو", "انصراف", "نه", "بی‌خیال", "بیخیال")) {
                    pendingWriteCommand = null
                    pendingDeleteTarget = null
                    pendingEditTarget = null
                    pendingCustomerEdit = null
                    pendingProductEdit = null
                    pendingStockAdjustment = null
                    pendingMarketQuote = null
                    appendAssistantMessage("درخواست ثبت/تغییر لغو شد؛ هیچ اطلاعاتی تغییر نکرد.", ResponseSource.SYSTEM)
                    _isProcessing.value = false
                    return@launch
                }
                appendAssistantMessage("یک عملیات در انتظار تأیید دارید. برای اجرای همان عملیات «تأیید» و برای لغو آن «لغو» را بفرستید. تا آن زمان هیچ تغییری انجام نمی‌شود.", ResponseSource.SYSTEM)
                _isProcessing.value = false
                return@launch
            }

            if (isDeleteIntent(message)) {
                val resolution = resolveDeleteTarget(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingDeleteTarget = target
                    val amountText = com.maliar.pro.utils.CurrencyFormatter.format(target.amount, "")
                    appendAssistantMessage(
                        "پیش‌نمایش حذف\nنوع اطلاعات: ${target.kind.label}\nعنوان: «${target.title}»\nمبلغ: $amountText تومان\n\nاگر همین مورد را می‌خواهید حذف کنید «تأیید» و برای لغو «لغو» را بفرستید. تا پیش از تأیید هیچ اطلاعاتی حذف نمی‌شود.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (isStockAdjustmentIntent(message)) {
                val resolution = resolveStockAdjustment(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingStockAdjustment = target
                    val currentText = com.maliar.pro.utils.CurrencyFormatter.format(target.expectedQuantity, "")
                    val newText = com.maliar.pro.utils.CurrencyFormatter.format(target.expectedQuantity + target.quantityDelta, "")
                    val deltaText = com.maliar.pro.utils.CurrencyFormatter.format(kotlin.math.abs(target.quantityDelta), "")
                    val action = if (target.quantityDelta > 0) "افزایش" else "کاهش"
                    appendAssistantMessage(
                        "پیش‌نمایش تعدیل موجودی کالا\nکالا: «${target.productName}»\nموجودی فعلی: $currentText\nمقدار $action: $deltaText\nموجودی پس از تغییر: $newText\n\nاین عملیات فقط موجودی را اصلاح می‌کند و سابقه خرید، فروش، بهای میانگین و حداقل موجودی را تغییر نمی‌دهد؛ یک ردیف سابقه تعدیل ثبت می‌شود. برای اجرا «تأیید» و برای لغو «لغو» را بفرستید.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (isManualMarketPriceIntent(message)) {
                val resolution = resolveManualMarketPrice(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingMarketQuote = target
                    val kind = if (target.priceType == "WHOLESALE") "عمده" else "خرده"
                    val priceText = com.maliar.pro.utils.CurrencyFormatter.format(target.price, "")
                    appendAssistantMessage(
                        "پیش‌نمایش ثبت قیمت بازار\nکالا: «${target.productName}»\nنوع قیمت: $kind\nقیمت: $priceText تومان\nمنبع: ثبت دستی توسط شما\n\nاین کار یک سابقه قیمت جدید اضافه می‌کند؛ قیمت‌های قبلی، قیمت فروش معاملات، خریدها و موجودی تغییر نمی‌کنند. برای ثبت «تأیید» و برای لغو «لغو» را بفرستید.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (MarketPriceTrendAssistant.isIntent(message)) {
                val answer = MarketPriceTrendAssistant.answer(message, marketAssistantManager)
                appendAssistantMessage(answer, ResponseSource.LOCAL)
                _isProcessing.value = false
                return@launch
            }

            if (isProductProfileEditIntent(message)) {
                val resolution = resolveProductProfileEdit(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingProductEdit = target
                    val oldValue = when (target.fieldLabel) {
                        "دسته‌بندی" -> target.oldCategory
                        "برند" -> target.oldBrand
                        "مدل" -> target.oldModel
                        else -> target.oldBarcode
                    }
                    appendAssistantMessage(
                        "پیش‌نمایش ویرایش مشخصات کالا\nکالا: «" + target.oldName + "»\nفیلد: " + target.fieldLabel +
                            "\nمقدار فعلی: «" + oldValue + "»\nمقدار جدید: «" + target.newValue +
                            "»\n\nنام کالا، قیمت‌ها، موجودی انبار و سوابق خرید و فروش تغییر نمی‌کنند. برای اجرا «تأیید» و برای لغو «لغو» را بفرستید.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (isCustomerProfileEditIntent(message)) {
                val resolution = resolveCustomerProfileEdit(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingCustomerEdit = target
                    val oldValue = when (target.fieldLabel) {
                        "نام" -> target.oldName
                        "شماره تماس" -> target.oldPhone
                        else -> target.oldDescription
                    }
                    appendAssistantMessage(
                        "پیش‌نمایش ویرایش مشخصات مشتری\nمشتری: «" + target.oldName + "»\nفیلد: " + target.fieldLabel +
                            "\nمقدار فعلی: «" + oldValue + "»\nمقدار جدید: «" + target.newValue +
                            "»\n\nسوابق مالی و گردش حساب مشتری دست‌نخورده می‌مانند. برای اجرا «تأیید» و برای لغو «لغو» را بفرستید.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (isAccountingEditIntent(message)) {
                val resolution = resolveAccountingEdit(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingEditTarget = target
                    val oldText = com.maliar.pro.utils.CurrencyFormatter.format(target.oldAmount, "")
                    val newText = com.maliar.pro.utils.CurrencyFormatter.format(target.newAmount, "")
                    appendAssistantMessage(
                        "پیش‌نمایش ویرایش تراکنش\nنوع اطلاعات: ${target.kind.label}\nعنوان: «${target.title}»\nمبلغ فعلی: $oldText تومان\nمبلغ جدید: $newText تومان\n\nتوضیحات و تاریخ فعلی حفظ می‌شوند. اگر همین تغییر را می‌خواهید «تأیید» و برای لغو «لغو» را بفرستید. تا پیش از تأیید هیچ اطلاعاتی تغییر نمی‌کند.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (isFinancialStatusEditIntent(message)) {
                val resolution = resolveFinancialStatusEdit(message)
                val target = resolution.target
                if (target == null) {
                    appendAssistantMessage(resolution.message, ResponseSource.SYSTEM)
                } else {
                    pendingWriteCommand = message
                    pendingEditTarget = target
                    val oldText = com.maliar.pro.utils.CurrencyFormatter.format(target.oldAmount, "")
                    val newText = com.maliar.pro.utils.CurrencyFormatter.format(target.newAmount, "")
                    appendAssistantMessage(
                        "پیش‌نمایش ویرایش\nنوع اطلاعات: ${target.kind.label}\nعنوان: «${target.title}»\nمبلغ فعلی: $oldText تومان\nمبلغ جدید: $newText تومان\n\nاگر همین تغییر را می‌خواهید «تأیید» و برای لغو «لغو» را بفرستید. تا پیش از تأیید هیچ اطلاعاتی تغییر نمی‌کند.",
                        ResponseSource.SYSTEM
                    )
                }
                _isProcessing.value = false
                return@launch
            }

            if (isPotentialWriteCommand(message)) {
                pendingWriteCommand = message
                val amount = parsePersianAmount(message)
                val kind = when {
                    listOf("درآمد", "حقوق", "دریافت کردم", "دریافتی", "واریز شد", "واریز کردم", "فروش").any { message.contains(it) } -> "ثبت درآمد"
                    listOf("هزینه", "خرج کردم", "خرج شد", "پرداخت کردم", "خریدم", "خرید کردم", "پرداختی").any { message.contains(it) } -> "ثبت هزینه"
                    listOf("دارایی").any { message.contains(it) } -> "ثبت دارایی"
                    listOf("بدهی", "بدهکارم", "بدهکار شدم", "بدهکار هستم").any { message.contains(it) } -> "ثبت بدهی"
                    listOf("هدف مالی", "هدف پس‌انداز", "هدف پس انداز").any { message.contains(it) } -> "ثبت هدف مالی"
                    else -> "تنظیم یادآوری"
                }
                val amountLine = amount?.takeIf { it > 0 }?.let {
                    "\nمبلغ تشخیص‌داده‌شده: ${com.maliar.pro.utils.CurrencyFormatter.format(it, "")} تومان"
                } ?: ""
                appendAssistantMessage(
                    "پیش‌نمایش عملیات: $kind$amountLine\nمتن درخواست: «${message.trim()}»\nاگر اطلاعات درست است «تأیید» و اگر منصرف شده‌اید «لغو» را بفرستید. تا قبل از تأیید شما هیچ تغییری در برنامه انجام نمی‌شود.",
                    ResponseSource.SYSTEM
                )
                _isProcessing.value = false
                return@launch
            }

            val localActionResult = runLocalCommand(message)
            if (localActionResult != null) {
                appendAssistantMessage(localActionResult, ResponseSource.LOCAL)
                _isProcessing.value = false
                return@launch
            }

            // App-related commands are still executed locally above, but general questions
            // are now allowed to reach the online model as long as quota/subscription allows it.

            // Try online AI: the user's own personal key first if they've added one
            // (Settings -> کلیدهای هوش مصنوعی), otherwise the shared/free tier via
            // AIBackendClient - a server-side proxy that holds the real provider key in
            // Google Apps Script's Script Properties and never ships it in the APK. See
            // AutoProvisioningManager for why this replaced a local downloaded-key flow.
            var responseSource = ResponseSource.ONLINE
            val response = try {
                if (!com.maliar.pro.utils.SubscriptionManager.canUseAi(appContext)) {
                    responseSource = ResponseSource.SYSTEM
                    com.maliar.pro.utils.SubscriptionManager.upgradeMessage(appContext)
                } else {
                    val personalKeys = getActiveKeys()
                    val aiReply = if (personalKeys.isNotEmpty()) {
                        val gapgptResponse = callGapgptAI(message)
                        if (gapgptResponse != null) gapgptResponse else {
                            val liaraResponse = callLiaraAI(message)
                            if (liaraResponse != null) liaraResponse else {
                                responseSource = ResponseSource.FALLBACK
                                "⚠️ اتصال به سرویس‌های هوش مصنوعی آنلاین برقرار نشد (شبکه یا کلید نامعتبر است).\n\n" + processCommand(message)
                            }
                        }
                    } else {
                        val sharedResponse = callSharedProxyAI(message)
                        if (sharedResponse != null) sharedResponse else {
                            responseSource = ResponseSource.FALLBACK
                            "⚠️ اتصال به دستیار آنلاین برقرار نشد. اتصال اینترنت را بررسی کنید، یا از بخش تنظیمات → کلیدهای هوش مصنوعی، کلید شخصی خودتان را اضافه کنید.\n\n" + processCommand(message)
                        }
                    }
                    com.maliar.pro.utils.SubscriptionManager.recordAiUsage(appContext)
                    aiReply
                }
            } catch (e: Exception) {
                responseSource = ResponseSource.FALLBACK
                "⚠️ خطا در ارتباط با دستیار آنلاین: ${e.message}\n\n" + processCommand(message)
            }

            appendAssistantMessage(response, responseSource)
            _isProcessing.value = false
        }
    }

    private fun isDeleteIntent(message: String): Boolean {
        val normalized = message.trim().lowercase().replace('ي', 'ی').replace('ك', 'ک')
        return listOf("حذف کن", "حذفش کن", "حذف کنید", "پاک کن", "پاکش کن", "بردار", "حذف شود")
            .any { normalized.contains(it) }
    }

    private fun isFinancialStatusEditIntent(message: String): Boolean {
        val normalized = normalizeDeleteText(message)
        val hasEditVerb = listOf("ویرایش", "تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن")
            .any { normalized.contains(it) }
        val hasStatusType = listOf("دارایی", "بدهی", "هدف مالی", "هدف پس انداز", "هدف پس‌انداز", "هدف")
            .any { normalized.contains(it) }
        return hasEditVerb && hasStatusType
    }

    private suspend fun resolveFinancialStatusEdit(message: String): EditResolution {
        val normalized = normalizeDeleteText(message)
        val amountTail = Regex("(?:^|\\s)به\\s+(.+)$").findAll(normalized).lastOrNull()?.groupValues?.get(1)
            ?: Regex("(?:مبلغ جدید|مقدار جدید|ارزش جدید)\\s+(.+)$").find(normalized)?.groupValues?.get(1)
        val newAmount = amountTail?.let { parsePersianAmount(it) }
        if (newAmount == null || newAmount <= 0.0) {
            return EditResolution(message = "مبلغ جدید را متوجه نشدم. نمونه: «مبلغ دارایی خانه را به ۱۰۰ میلیون تومان تغییر بده». هیچ اطلاعاتی تغییر نکرد.")
        }

        val kinds = listOf(
            DeleteKind.ASSET to listOf("دارایی"),
            DeleteKind.DEBT to listOf("بدهی"),
            DeleteKind.GOAL to listOf("هدف مالی", "هدف پس انداز", "هدف پس‌انداز", "هدف")
        )
        val matchedKinds = kinds.filter { (_, words) -> words.any { normalized.contains(it) } }
        if (matchedKinds.size != 1) {
            return EditResolution(message = "نوع اطلاعات را دقیق مشخص کنید؛ دارایی، بدهی یا هدف مالی. هیچ اطلاعاتی تغییر نکرد.")
        }
        val kind = matchedKinds.single().first
        val candidates = when (kind) {
            DeleteKind.ASSET -> financialManager.getAllAssetsList().map {
                PendingEdit(kind, it.id, it.title, it.value, it.createdAt, newAmount)
            }
            DeleteKind.DEBT -> financialManager.getAllDebtsList().map {
                PendingEdit(kind, it.id, it.title, it.amount, it.createdAt, newAmount)
            }
            DeleteKind.GOAL -> financialManager.getAllGoalsList().map {
                PendingEdit(kind, it.id, it.title, it.targetAmount, it.createdAt, newAmount)
            }
            else -> emptyList()
        }
        if (candidates.isEmpty()) {
            return EditResolution(message = "موردی از نوع «${kind.label}» برای ویرایش پیدا نشد؛ هیچ اطلاعاتی تغییر نکرد.")
        }

        val latestRequested = listOf("آخرین", "جدیدترین", "آخرین ثبت").any { normalized.contains(it) }
        val stopWords = setOf(
            "ویرایش", "تغییر", "بده", "کن", "کنید", "اصلاح", "به", "روز", "بروزرسانی",
            "مبلغ", "جدید", "مقدار", "ارزش", "را", "رو", "از", "این", "آن", "یک", "یه", "مورد",
            "آخرین", "جدیدترین", "مالی", "دارایی", "بدهی", "هدف", "پس", "انداز",
            "میلیون", "هزار", "تومان"
        )
        val queryTokens = normalized.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it.any { char -> char.isLetter() } && it !in stopWords && it.toDoubleOrNull() == null }
        val matches = if (latestRequested) {
            listOfNotNull(candidates.maxByOrNull { it.createdAt })
        } else {
            if (queryTokens.isEmpty()) {
                return EditResolution(message = "برای جلوگیری از ویرایش مورد اشتباه، عنوان دقیق را بنویسید یا صریحاً بگویید «آخرین دارایی را ویرایش کن». هیچ اطلاعاتی تغییر نکرد.")
            }
            candidates.filter { candidate ->
                val title = normalizeDeleteText(candidate.title)
                queryTokens.all { title.contains(it) }
            }
        }
        if (matches.size != 1) {
            if (matches.isEmpty()) {
                return EditResolution(message = "مورد یکتایی با این عنوان پیدا نشد. عنوان دقیق‌تری بنویسید یا صریحاً «آخرین ${kind.label}» را مشخص کنید. هیچ اطلاعاتی تغییر نکرد.")
            }
            val options = matches.take(4).joinToString("\n") {
                "• ${it.title} — ${com.maliar.pro.utils.CurrencyFormatter.format(it.oldAmount, "")} تومان"
            }
            return EditResolution(message = "چند مورد با این عنوان پیدا شد و نمی‌خواهم مورد اشتباهی تغییر کند:\n$options\nلطفاً عنوان دقیق‌تری بنویسید. هیچ اطلاعاتی تغییر نکرد.")
        }
        val target = matches.single()
        when (target.kind) {
            DeleteKind.DEBT -> {
                val debt = financialManager.getAllDebtsList().firstOrNull { it.id == target.id }
                if (debt?.isPaid == true) {
                    return EditResolution(message = "این بدهی تسویه‌شده است؛ برای حفظ سابقه تسویه، ویرایش مبلغ آن از دستیار مجاز نیست.")
                }
            }
            DeleteKind.ASSET -> {
                val asset = financialManager.getAllAssetsList().firstOrNull { it.id == target.id }
                if (asset?.goldGrams != null) {
                    return EditResolution(message = "ارزش این دارایی طلا بر اساس وزن و نرخ زنده محاسبه می‌شود. برای جلوگیری از ناسازگاری، مبلغ آن را از دستیار تغییر نمی‌دهم؛ وزن طلا را از بخش دارایی‌ها ویرایش کنید.")
                }
            }
            else -> Unit
        }
        if (target.kind == DeleteKind.GOAL) {
            val goal = financialManager.getAllGoalsList().firstOrNull { it.id == target.id }
            if (goal != null && newAmount <= goal.currentProgress) {
                return EditResolution(message = "مبلغ هدف جدید باید از پیشرفت فعلی هدف بیشتر باشد؛ در غیر این صورت وضعیت تکمیل هدف ناسازگار می‌شود. هیچ اطلاعاتی تغییر نکرد.")
            }
        }
        return EditResolution(target = target, message = "مورد برای ویرایش آماده است.")
    }

    private suspend fun executePendingEdit(target: PendingEdit): String {
        if (target.newAmount <= 0.0) return "⚠️ مبلغ جدید معتبر نیست؛ هیچ تغییری انجام نشد."
        when (target.kind) {
            DeleteKind.ASSET -> {
                val item = financialManager.getAllAssetsList().firstOrNull { it.id == target.id }
                    ?: return "⚠️ دارایی دیگر در سوابق وجود ندارد؛ ویرایش انجام نشد."
                if (item.title != target.title || item.value != target.oldAmount || item.createdAt != target.createdAt) {
                    return "⚠️ اطلاعات دارایی از زمان پیش‌نمایش تغییر کرده است؛ برای جلوگیری از بازنویسی اطلاعات جدید، عملیات لغو شد."
                }
                if (item.goldGrams != null) return "⚠️ دارایی طلای دارای وزن ثبت‌شده است و مبلغ آن به‌صورت زنده محاسبه می‌شود؛ ویرایش مبلغ از دستیار انجام نشد."
                financialManager.updateAsset(item.copy(value = target.newAmount, updatedAt = System.currentTimeMillis()))
            }
            DeleteKind.DEBT -> {
                val item = financialManager.getAllDebtsList().firstOrNull { it.id == target.id }
                    ?: return "⚠️ بدهی دیگر در سوابق وجود ندارد؛ ویرایش انجام نشد."
                if (item.title != target.title || item.amount != target.oldAmount || item.createdAt != target.createdAt) {
                    return "⚠️ اطلاعات بدهی از زمان پیش‌نمایش تغییر کرده است؛ عملیات لغو شد."
                }
                if (item.isPaid) return "⚠️ این بدهی تسویه شده است؛ ویرایش مبلغ آن مجاز نیست."
                financialManager.updateDebt(item.copy(amount = target.newAmount, updatedAt = System.currentTimeMillis()))
            }
            DeleteKind.GOAL -> {
                val item = financialManager.getAllGoalsList().firstOrNull { it.id == target.id }
                    ?: return "⚠️ هدف مالی دیگر در سوابق وجود ندارد؛ ویرایش انجام نشد."
                if (item.title != target.title || item.targetAmount != target.oldAmount || item.createdAt != target.createdAt) {
                    return "⚠️ اطلاعات هدف مالی از زمان پیش‌نمایش تغییر کرده است؛ عملیات لغو شد."
                }
                if (target.newAmount <= item.currentProgress) {
                    return "⚠️ مبلغ جدید باید از پیشرفت فعلی هدف بیشتر باشد؛ ویرایش انجام نشد."
                }
                financialManager.updateGoal(item.copy(
                    targetAmount = target.newAmount,
                    isCompleted = false,
                    updatedAt = System.currentTimeMillis()
                ))
            }
            else -> return "⚠️ این نوع اطلاعات در این مسیر ویرایش پشتیبانی نمی‌شود."
        }
        return "✅ مبلغ «${target.title}» با تأیید شما از ${com.maliar.pro.utils.CurrencyFormatter.format(target.oldAmount, "")} به ${com.maliar.pro.utils.CurrencyFormatter.format(target.newAmount, "")} تومان تغییر کرد."
    }

    private fun isStockAdjustmentIntent(message: String): Boolean {
        val normalized = normalizeDeleteText(message)
        val hasInventory = normalized.contains("موجودی")
        val hasProduct = normalized.contains("کالا") || normalized.contains("محصول")
        val hasAction = listOf("افزایش", "اضافه", "زیاد", "کاهش", "کم کن", "کمتر", "خارج کن")
            .any { normalized.contains(it) }
        return hasInventory && hasProduct && hasAction
    }

    private suspend fun resolveStockAdjustment(message: String): StockAdjustmentResolution {
        val normalized = normalizeDeleteText(message)
        val increase = listOf("افزایش", "اضافه", "زیاد").any { normalized.contains(it) }
        val decrease = listOf("کاهش", "کم کن", "کمتر", "خارج کن").any { normalized.contains(it) }
        if (increase == decrease) return StockAdjustmentResolution(
            message = "جهت تغییر موجودی را روشن کنید؛ مثلاً «موجودی کالای لپ‌تاپ را ۳ عدد افزایش بده» یا «۲ عدد کاهش بده». هیچ تغییری انجام نشد."
        )
        val productPart = when {
            normalized.contains("کالای") -> normalized.substringAfter("کالای").substringBefore(" را ").trim()
            normalized.contains("کالا") -> normalized.substringAfter("کالا").substringBefore(" را ").trim()
            normalized.contains("محصول") -> normalized.substringAfter("محصول").substringBefore(" را ").trim()
            else -> ""
        }
        val quantityText = normalized.substringAfter(" را ", "")
        val amount = parsePersianAmount(quantityText)
        if (amount == null || !amount.isFinite() || amount <= 0.0) return StockAdjustmentResolution(
            message = "تعداد تغییر موجودی را بعد از نام کالا و پیش از فعل افزایش/کاهش وارد کنید؛ مثلاً «موجودی کالای لپ‌تاپ را ۳ عدد افزایش بده». هیچ تغییری انجام نشد."
        )
        val stop = setOf("موجودی", "کالا", "کالای", "محصول", "را", "به", "میزان", "تعداد", "عدد",
            "افزایش", "اضافه", "زیاد", "کاهش", "کم", "کمتر", "کن", "بده", "خارج", "از")
        val tokens = productPart.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it !in stop }
        if (tokens.isEmpty()) return StockAdjustmentResolution(message = "نام کالا را دقیق وارد کنید؛ نمونه: «موجودی کالای لپ‌تاپ را ۳ عدد افزایش بده».")
        val inventory = businessManager.getInventory().first()
        val catalog = marketAssistantManager.products().first()
        val knownNames = (inventory.map { it.name } + catalog.map { it.name }).distinct()
        val matches = knownNames.filter { name ->
            val normalizedName = normalizeDeleteText(name)
            tokens.all { normalizedName.contains(it) }
        }
        if (matches.size != 1) {
            val detail = if (matches.isEmpty()) "کالای یکتایی در فهرست کالاها پیدا نشد." else
                "چند کالا پیدا شد: " + matches.take(5).joinToString("، ") + "."
            return StockAdjustmentResolution(message = detail + " نام دقیق‌تر را وارد کنید؛ هیچ تغییری انجام نشد.")
        }
        val productName = matches.single()
        val currentQuantity = inventory.firstOrNull { it.name.equals(productName, ignoreCase = true) }?.quantity ?: 0.0
        val delta = if (increase) amount else -amount
        try {
            com.maliar.pro.database.InventoryAdjustmentCalculator.apply(currentQuantity, delta)
        } catch (_: IllegalArgumentException) {
            return StockAdjustmentResolution(message = "موجودی کالا برای این کاهش کافی نیست؛ موجودی فعلی $currentQuantity است. هیچ تغییری انجام نشد.")
        }
        return StockAdjustmentResolution(
            PendingStockAdjustment(productName, currentQuantity, delta), "آماده"
        )
    }

    private suspend fun executeStockAdjustment(target: PendingStockAdjustment): String {
        val saved = businessManager.adjustStockManuallyIfUnchanged(
            target.productName, target.expectedQuantity, target.quantityDelta, "اصلاح دستی موجودی با تأیید دستیار"
        )
        if (!saved) return "⚠️ موجودی کالا از زمان پیش‌نمایش تغییر کرده است؛ برای جلوگیری از ثبت مقدار اشتباه عملیات لغو شد. موجودی را دوباره بررسی و درخواست را تکرار کنید."
        val newQuantity = target.expectedQuantity + target.quantityDelta
        return "✅ موجودی «${target.productName}» پس از تأیید شما از ${target.expectedQuantity} به $newQuantity تغییر کرد. سابقه تعدیل نیز ثبت شد."
    }

    private fun isManualMarketPriceIntent(message: String): Boolean {
        val normalized = normalizeDeleteText(message)
        val hasWrite = listOf("ثبت کن", "ثبت کن", "اضافه کن", "وارد کن", "ذخیره کن").any { normalized.contains(it) }
        val hasPrice = normalized.contains("قیمت") && (normalized.contains("کالا") || normalized.contains("محصول"))
        val isQuestion = listOf("؟", "چقدر", "چند", "تحلیل", "مقایسه", "آخرین", "نمایش بده").any { normalized.contains(it) }
        return hasWrite && hasPrice && !isQuestion
    }

    private suspend fun resolveManualMarketPrice(message: String): MarketQuoteResolution {
        val normalized = normalizeDeleteText(message)
        val priceType = when {
            normalized.contains("عمده") -> "WHOLESALE"
            normalized.contains("خرده") || normalized.contains("بازار") -> "RETAIL"
            else -> return MarketQuoteResolution(message = "نوع قیمت را مشخص کنید؛ مثلاً «قیمت عمده کالای لپ‌تاپ را ۲۵ میلیون تومان ثبت کن» یا «قیمت خرده ...». هیچ قیمتی ثبت نشد.")
        }
        val productPart = when {
            normalized.contains("کالای") -> normalized.substringAfter("کالای").substringBefore(" را ").trim()
            normalized.contains("کالا") -> normalized.substringAfter("کالا").substringBefore(" را ").trim()
            normalized.contains("محصول") -> normalized.substringAfter("محصول").substringBefore(" را ").trim()
            else -> ""
        }
        val priceTail = normalized.substringAfter(" را ", "")
        val amount = parsePersianAmount(priceTail)
        if (amount == null || !amount.isFinite() || amount <= 0.0) {
            return MarketQuoteResolution(message = "مبلغ قیمت را بعد از «را» وارد کنید؛ نمونه: «قیمت عمده کالای لپ‌تاپ را ۲۵ میلیون تومان ثبت کن». هیچ قیمتی ثبت نشد.")
        }
        val stop = setOf("قیمت", "کالا", "کالای", "محصول", "را", "به", "مبلغ", "عمده", "خرده", "بازار", "تومان", "ثبت", "کن", "اضافه", "وارد", "ذخیره")
        val tokens = productPart.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in stop }
        if (tokens.isEmpty()) return MarketQuoteResolution(message = "نام کالا را دقیق وارد کنید. هیچ قیمتی ثبت نشد.")
        val products = marketAssistantManager.products().first()
        val matches = products.filter { product ->
            val name = normalizeDeleteText(product.name)
            tokens.all { name.contains(it) }
        }
        if (matches.size != 1) {
            val detail = if (matches.isEmpty()) "کالای یکتایی پیدا نشد." else "چند کالا پیدا شد: " + matches.take(5).joinToString("، ") { it.name } + "."
            return MarketQuoteResolution(message = detail + " نام دقیق‌تر را وارد کنید؛ هیچ قیمتی ثبت نشد.")
        }
        val product = matches.single()
        return MarketQuoteResolution(PendingMarketQuote(product.id, product.name, priceType, amount), "آماده")
    }

    private suspend fun executeManualMarketQuote(target: PendingMarketQuote): String {
        val saved = marketAssistantManager.addManualQuoteIfProductUnchanged(
            target.productId, target.productName, target.priceType, target.price
        )
        if (!saved) return "⚠️ کالا از زمان پیش‌نمایش تغییر کرده یا مبلغ معتبر نیست؛ قیمت ثبت نشد. درخواست را دوباره بررسی کنید."
        val kind = if (target.priceType == "WHOLESALE") "عمده" else "خرده"
        val amount = com.maliar.pro.utils.CurrencyFormatter.format(target.price, "")
        return "✅ قیمت $kind کالای «${target.productName}» به مبلغ $amount تومان به‌عنوان سابقه جدید ثبت شد. قیمت‌های قبلی و معاملات تغییر نکردند."
    }

    private fun isProductProfileEditIntent(message: String): Boolean {
        val normalized = normalizeDeleteText(message)
        val edit = listOf("ویرایش", "تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن")
            .any { normalized.contains(it) }
        val hasProduct = normalized.contains("کالا") || normalized.contains("محصول")
        val field = listOf("دسته بندی", "دسته‌بندی", "برند", "مدل", "بارکد").any { normalized.contains(it) }
        return edit && hasProduct && field
    }

    private suspend fun resolveProductProfileEdit(message: String): ProductEditResolution {
        val normalized = normalizeDeleteText(message)
        val field = when {
            normalized.contains("دسته بندی") || normalized.contains("دسته‌بندی") -> "category"
            normalized.contains("برند") -> "brand"
            normalized.contains("مدل") -> "model"
            normalized.contains("بارکد") -> "barcode"
            else -> return ProductEditResolution(message = "فیلد کالا را مشخص کنید: دسته‌بندی، برند، مدل یا بارکد.")
        }
        val delimiter = normalized.lastIndexOf(" به ")
        if (delimiter < 0) return ProductEditResolution(message = "مقدار جدید را مشخص کنید؛ نمونه: دسته‌بندی کالای لپ‌تاپ را به دیجیتال تغییر بده.")
        var newValue = normalized.substring(delimiter + 4).trim()
        val endings = listOf("تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن")
        for (ending in endings) if (newValue.endsWith(ending)) newValue = newValue.removeSuffix(ending).trim()
        if (newValue.isBlank()) return ProductEditResolution(message = "مقدار جدید خالی است.")
        val productPart = when {
            normalized.contains("کالا") -> normalized.substringAfter("کالا").removePrefix("ی").trim().substringBefore(" را ").trim()
            else -> normalized.substringAfter("محصول").trim().substringBefore(" را ").trim()
        }
        val stop = setOf("دسته", "بندی", "دسته‌بندی", "برند", "مدل", "بارکد", "را", "به", "کالا", "کالای", "محصول", "ویرایش", "تغییر", "بده", "کن", "اصلاح")
        val tokens = productPart.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in stop }
        if (tokens.isEmpty()) return ProductEditResolution(message = "نام کالا را دقیق وارد کنید.")
        val products = marketAssistantManager.products().first()
        val matches = products.filter { product ->
            val name = normalizeDeleteText(product.name)
            tokens.all { name.contains(it) }
        }
        if (matches.size != 1) {
            val detail = if (matches.isEmpty()) "کالای یکتایی پیدا نشد." else
                "چند کالا پیدا شد: " + matches.take(5).joinToString("، ") { it.name } + "."
            return ProductEditResolution(message = detail + " نام دقیق‌تری وارد کنید. هیچ تغییری انجام نشد.")
        }
        val product = matches.single()
        val newCategory = if (field == "category") newValue else product.category
        val newBrand = if (field == "brand") newValue else product.brand
        val newModel = if (field == "model") newValue else product.model
        val newBarcode = if (field == "barcode") newValue else product.barcode
        val label = when (field) {
            "category" -> "دسته‌بندی"
            "brand" -> "برند"
            "model" -> "مدل"
            else -> "بارکد"
        }
        return ProductEditResolution(PendingProductEdit(
            product.id, product.name, product.category, product.brand, product.model, product.barcode,
            newCategory, newBrand, newModel, newBarcode, label, newValue
        ), "آماده")
    }

    private suspend fun executeProductProfileEdit(target: PendingProductEdit): String {
        val saved = marketAssistantManager.updateProductProfileIfUnchanged(
            target.id, target.oldName, target.oldCategory, target.oldBrand, target.oldModel, target.oldBarcode,
            target.newCategory, target.newBrand, target.newModel, target.newBarcode
        )
        return if (saved) {
            "✅ مشخصات کالای «" + target.oldName + "» به‌روزرسانی شد. نام کالا، موجودی، قیمت‌ها و سوابق خرید و فروش بدون تغییر ماندند."
        } else {
            "مشخصات کالا از زمان پیش‌نمایش تغییر کرده یا کالا حذف شده است؛ عملیات لغو شد."
        }
    }

    private fun isCustomerProfileEditIntent(message: String): Boolean {
        val normalized = normalizeDeleteText(message)
        val edit = listOf("ویرایش", "تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن")
            .any { normalized.contains(it) }
        val field = listOf("نام", "شماره تماس", "تلفن", "توضیحات", "شرح").any { normalized.contains(it) }
        return edit && normalized.contains("مشتری") && field
    }

    private suspend fun resolveCustomerProfileEdit(message: String): CustomerEditResolution {
        val normalized = normalizeDeleteText(message)
        val field = when {
            normalized.contains("شماره تماس") || normalized.contains("تلفن") -> "phone"
            normalized.contains("توضیحات") || normalized.contains("شرح") -> "description"
            normalized.contains("نام") -> "name"
            else -> return CustomerEditResolution(message = "فیلد مشتری را مشخص کنید: نام، شماره تماس یا توضیحات.")
        }
        val delimiter = normalized.lastIndexOf(" به ")
        if (delimiter < 0) return CustomerEditResolution(message = "مقدار جدید را مشخص کنید؛ نمونه: نام مشتری احمدی را به محمدی تغییر بده.")
        var newValue = normalized.substring(delimiter + 4).trim()
        val endings = listOf("تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن")
        for (ending in endings) if (newValue.endsWith(ending)) newValue = newValue.removeSuffix(ending).trim()
        if (newValue.isBlank()) return CustomerEditResolution(message = "مقدار جدید خالی است.")
        val customerPart = normalized.substringAfter("مشتری", "").substringBefore(" را ").trim()
        val stop = setOf("نام", "شماره", "تماس", "تلفن", "توضیحات", "شرح", "را", "به", "مشتری", "ویرایش", "تغییر", "بده", "کن", "اصلاح")
        val tokens = customerPart.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 && it !in stop }
        if (tokens.isEmpty()) return CustomerEditResolution(message = "عنوان مشتری را دقیق بنویسید.")
        val matches = customerManager.getAll().first().filter { customer ->
            val name = normalizeDeleteText(customer.name)
            tokens.all { name.contains(it) }
        }
        if (matches.size != 1) {
            val detail = if (matches.isEmpty()) "مشتری یکتایی پیدا نشد." else
                "چند مشتری پیدا شد: " + matches.take(5).joinToString("، ") { it.name } + "."
            return CustomerEditResolution(message = detail + " نام دقیق‌تری وارد کنید. هیچ تغییری انجام نشد.")
        }
        val customer = matches.single()
        val newName = if (field == "name") newValue else customer.name
        val newPhone = if (field == "phone") newValue.filter { it.isDigit() || it == '+' || it == '-' || it == ' ' } else customer.phoneNumber
        val newDescription = if (field == "description") newValue else customer.description
        if (field == "phone" && newPhone.count { it.isDigit() } < 7)
            return CustomerEditResolution(message = "شماره تماس معتبر نیست؛ حداقل ۷ رقم وارد کنید.")
        val label = when (field) { "name" -> "نام"; "phone" -> "شماره تماس"; else -> "توضیحات" }
        return CustomerEditResolution(PendingCustomerEdit(
            customer.id, customer.name, customer.phoneNumber, customer.description,
            newName, newPhone, newDescription, label, newValue
        ), "آماده")
    }

    private suspend fun executeCustomerProfileEdit(target: PendingCustomerEdit): String {
        val saved = customerManager.updateProfileIfUnchanged(
            target.id, target.oldName, target.oldPhone, target.oldDescription,
            target.newName, target.newPhone, target.newDescription
        )
        return if (saved) {
            "✅ مشخصات مشتری «" + target.oldName + "» با موفقیت به‌روزرسانی شد. سوابق مالی و گردش حساب او تغییر نکرد."
        } else {
            "مشخصات مشتری از زمان پیش‌نمایش تغییر کرده یا مشتری حذف شده است؛ عملیات لغو شد."
        }
    }

    private fun isAccountingEditIntent(message: String): Boolean {
        val normalized = normalizeDeleteText(message)
        val hasEditVerb = listOf(
            "ویرایش", "تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن"
        ).any { normalized.contains(it) }
        val hasAccountingType = listOf("درآمد", "هزینه", "خرج", "فروش").any { normalized.contains(it) }
        return hasEditVerb && hasAccountingType
    }

    private suspend fun resolveAccountingEdit(message: String): EditResolution {
        val normalized = normalizeDeleteText(message)
        val amountTail = Regex("(?:^|\\s)به\\s+(.+)$").findAll(normalized).lastOrNull()?.groupValues?.get(1)
            ?: Regex("(?:مبلغ جدید|مقدار جدید)\\s+(.+)$").find(normalized)?.groupValues?.get(1)
        val newAmount = amountTail?.let { parsePersianAmount(it) }
        if (newAmount == null || !newAmount.isFinite() || newAmount <= 0.0) {
            return EditResolution(message = "مبلغ جدید را متوجه نشدم. نمونه: «مبلغ هزینه ناهار را به ۵۰۰ هزار تومان تغییر بده». هیچ اطلاعاتی تغییر نکرد.")
        }

        val kinds = listOf(
            DeleteKind.INCOME to listOf("درآمد", "فروش"),
            DeleteKind.EXPENSE to listOf("هزینه", "خرج")
        )
        val matchedKinds = kinds.filter { (_, words) -> words.any { normalized.contains(it) } }
        if (matchedKinds.size != 1) {
            return EditResolution(message = "نوع تراکنش را دقیق مشخص کنید؛ درآمد یا هزینه. هیچ اطلاعاتی تغییر نکرد.")
        }
        val kind = matchedKinds.single().first
        val candidates = when (kind) {
            DeleteKind.INCOME -> accountingManager.getAllIncomesList().map {
                PendingEdit(kind, it.id, it.description, it.amount, it.date, newAmount)
            }
            DeleteKind.EXPENSE -> accountingManager.getAllExpensesList().map {
                PendingEdit(kind, it.id, it.description, it.amount, it.date, newAmount)
            }
            else -> emptyList()
        }
        if (candidates.isEmpty()) {
            return EditResolution(message = "تراکنشی از نوع «${kind.label}» برای ویرایش پیدا نشد؛ هیچ اطلاعاتی تغییر نکرد.")
        }

        val latestRequested = listOf("آخرین", "جدیدترین", "آخرین ثبت").any { normalized.contains(it) }
        val stopWords = setOf(
            "ویرایش", "تغییر", "بده", "کن", "کنید", "اصلاح", "به", "روز", "بروزرسانی",
            "مبلغ", "جدید", "مقدار", "را", "رو", "از", "این", "آن", "یک", "یه", "مورد",
            "آخرین", "جدیدترین", "درآمد", "هزینه", "خرج", "فروش", "میلیون", "هزار", "تومان"
        )
        val queryTokens = normalized.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it.any { char -> char.isLetter() } && it !in stopWords }
        val matches = if (latestRequested) {
            listOfNotNull(candidates.maxByOrNull { it.createdAt })
        } else {
            if (queryTokens.isEmpty()) {
                return EditResolution(message = "برای جلوگیری از ویرایش مورد اشتباه، عنوان دقیق را بنویسید یا صریحاً بگویید «آخرین ${kind.label} را ویرایش کن». هیچ اطلاعاتی تغییر نکرد.")
            }
            candidates.filter { candidate ->
                val title = normalizeDeleteText(candidate.title)
                queryTokens.all { title.contains(it) }
            }
        }
        if (matches.size != 1) {
            if (matches.isEmpty()) {
                return EditResolution(message = "مورد یکتایی با این عنوان پیدا نشد. عنوان دقیق‌تری بنویسید یا صریحاً «آخرین ${kind.label}» را مشخص کنید. هیچ اطلاعاتی تغییر نکرد.")
            }
            val options = matches.take(4).joinToString("\n") {
                "• ${it.title.ifBlank { kind.label }} — ${com.maliar.pro.utils.CurrencyFormatter.format(it.oldAmount, "")} تومان"
            }
            return EditResolution(message = "چند تراکنش با این عنوان پیدا شد؛ برای جلوگیری از تغییر مورد اشتباه، عنوان دقیق‌تری بنویسید:\n$options\nهیچ اطلاعاتی تغییر نکرد.")
        }

        val target = matches.single()
        if (target.kind == DeleteKind.INCOME) {
            if (accountingManager.getProductReturnsForSale(target.id).isNotEmpty()) {
                return EditResolution(message = "برای این فروش مرجوعی ثبت شده است؛ ویرایش مبلغ از دستیار مجاز نیست تا سابقه مرجوعی و حسابداری ناسازگار نشود.")
            }
            if (accountingManager.getAllCustomerLedgerEntriesList().any { it.linkedIncomeId == target.id }) {
                return EditResolution(message = "این درآمد به فروش اعتباری یک مشتری متصل است. برای حفظ مانده‌حساب مشتری، مبلغ آن را از دستیار تغییر نمی‌دهم؛ از بخش مشتریان و فروش اعتباری اصلاح کنید.")
            }
        }
        return EditResolution(target = target, message = "تراکنش برای ویرایش آماده است.")
    }

    private suspend fun executeAccountingEdit(target: PendingEdit): String {
        if (target.newAmount <= 0.0 || !target.newAmount.isFinite()) {
            return "⚠️ مبلغ جدید معتبر نیست؛ هیچ تغییری انجام نشد."
        }
        when (target.kind) {
            DeleteKind.INCOME -> {
                val item = accountingManager.getAllIncomesList().firstOrNull { it.id == target.id }
                    ?: return "⚠️ درآمد دیگر در سوابق وجود ندارد؛ ویرایش انجام نشد."
                if (item.description != target.title || item.amount != target.oldAmount || item.date != target.createdAt) {
                    return "⚠️ درآمد از زمان پیش‌نمایش تغییر کرده است؛ برای جلوگیری از بازنویسی اطلاعات جدید، عملیات لغو شد."
                }
                if (accountingManager.getProductReturnsForSale(item.id).isNotEmpty()) {
                    return "⚠️ برای این فروش مرجوعی ثبت شده است؛ ویرایش مبلغ متوقف شد."
                }
                if (accountingManager.getAllCustomerLedgerEntriesList().any { it.linkedIncomeId == item.id }) {
                    return "⚠️ این درآمد به حساب مشتری متصل است؛ برای حفظ مانده‌حساب، ویرایش انجام نشد."
                }
                val saved = accountingManager.updateIncomeIfUnchanged(
                    item.copy(amount = target.newAmount),
                    expectedAmount = target.oldAmount,
                    expectedDescription = target.title,
                    expectedDate = target.createdAt
                )
                if (!saved) return "⚠️ درآمد از زمان پیش‌نمایش تغییر کرده یا به سابقه وابسته‌ای متصل شده است؛ عملیات لغو شد."
            }
            DeleteKind.EXPENSE -> {
                val item = accountingManager.getAllExpensesList().firstOrNull { it.id == target.id }
                    ?: return "⚠️ هزینه دیگر در سوابق وجود ندارد؛ ویرایش انجام نشد."
                if (item.description != target.title || item.amount != target.oldAmount || item.date != target.createdAt) {
                    return "⚠️ هزینه از زمان پیش‌نمایش تغییر کرده است؛ عملیات لغو شد."
                }
                val saved = accountingManager.updateExpenseIfUnchanged(
                    item.copy(amount = target.newAmount),
                    expectedAmount = target.oldAmount,
                    expectedDescription = target.title,
                    expectedDate = target.createdAt
                )
                if (!saved) return "⚠️ هزینه از زمان پیش‌نمایش تغییر کرده است؛ عملیات لغو شد."
            }
            else -> return "⚠️ این نوع اطلاعات در مسیر ویرایش تراکنش پشتیبانی نمی‌شود."
        }
        return "✅ مبلغ «${target.title}» پس از تأیید شما از ${com.maliar.pro.utils.CurrencyFormatter.format(target.oldAmount, "")} به ${com.maliar.pro.utils.CurrencyFormatter.format(target.newAmount, "")} تومان تغییر کرد. عنوان، دسته‌بندی، تاریخ و سایر جزئیات حفظ شدند."
    }

    private fun normalizeDeleteText(value: String): String =
        normalizeDigits(value).trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
            .replace(Regex("\\s+"), " ")

    private suspend fun resolveDeleteTarget(message: String): DeleteResolution {
        val normalized = normalizeDeleteText(message)
        val kinds = listOf(
            DeleteKind.INCOME to listOf("درآمد", "حقوق", "فروش", "دریافتی"),
            DeleteKind.EXPENSE to listOf("هزینه", "خرج", "پرداخت", "خرید"),
            DeleteKind.ASSET to listOf("دارایی"),
            DeleteKind.DEBT to listOf("بدهی"),
            DeleteKind.GOAL to listOf("هدف مالی", "هدف پس‌انداز", "هدف پس انداز", "هدف")
        )
        val matchedKinds = kinds.filter { (_, words) -> words.any { normalized.contains(it) } }
        if (matchedKinds.size != 1) {
            return DeleteResolution(message = "برای حذف، نوع مورد را دقیق مشخص کنید؛ مثلاً «آخرین هزینه را حذف کن»، «دارایی خانه را حذف کن» یا «هدف سفر را حذف کن». هیچ اطلاعاتی تغییر نکرد.")
        }
        val kind = matchedKinds.single().first

        val candidates = when (kind) {
            DeleteKind.INCOME -> accountingManager.getAllIncomesList().map {
                PendingDelete(kind, it.id, it.description, it.amount, it.date)
            }
            DeleteKind.EXPENSE -> accountingManager.getAllExpensesList().map {
                PendingDelete(kind, it.id, it.description, it.amount, it.date)
            }
            DeleteKind.ASSET -> financialManager.getAllAssetsList().map {
                PendingDelete(kind, it.id, it.title, it.value, it.createdAt)
            }
            DeleteKind.DEBT -> financialManager.getAllDebtsList().map {
                PendingDelete(kind, it.id, it.title, it.amount, it.createdAt)
            }
            DeleteKind.GOAL -> financialManager.getAllGoalsList().map {
                PendingDelete(kind, it.id, it.title, it.targetAmount, it.createdAt)
            }
        }
        if (candidates.isEmpty()) {
            return DeleteResolution(message = "موردی از نوع «${kind.label}» برای حذف پیدا نشد؛ هیچ اطلاعاتی تغییر نکرد.")
        }

        val latestRequested = listOf("آخرین", "جدیدترین", "آخرین ثبت").any { normalized.contains(it) }
        val stopWords = setOf(
            "حذف", "حذفش", "کن", "کنید", "پاک", "پاکش", "بردار", "شود", "را", "رو",
            "از", "در", "این", "آن", "یه", "یک", "مورد", "ثبت", "آخرین", "جدیدترین",
            "مالی", "حسابداری", "هزینه", "خرج", "پرداخت", "خرید", "درآمد", "حقوق",
            "فروش", "دریافتی", "دارایی", "بدهی", "هدف", "پس‌انداز", "پس", "انداز"
        )
        val queryTokens = normalized.split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length > 1 && it.any { char -> char.isLetter() } && it !in stopWords }
        val matches = if (latestRequested) {
            listOfNotNull(candidates.maxByOrNull { it.createdAt })
        } else {
            if (queryTokens.isEmpty()) {
                return DeleteResolution(message = "برای جلوگیری از حذف اشتباهی، یا «آخرین ${kind.label}» را مشخص کنید یا عنوان دقیق مورد را بنویسید. هیچ اطلاعاتی تغییر نکرد.")
            }
            candidates.filter { candidate ->
                val title = normalizeDeleteText(candidate.title)
                queryTokens.all { title.contains(it) }
            }
        }

        if (matches.size != 1) {
            if (matches.isEmpty()) {
                return DeleteResolution(message = "مورد یکتایی با عنوان واردشده پیدا نشد. عنوان دقیق را بنویسید یا صریحاً بگویید «آخرین ${kind.label} را حذف کن». هیچ اطلاعاتی تغییر نکرد.")
            }
            val options = matches.take(4).joinToString("\n") {
                "• ${it.title.ifBlank { kind.label }} — ${com.maliar.pro.utils.CurrencyFormatter.format(it.amount, "")} تومان"
            }
            return DeleteResolution(message = "چند مورد با این مشخصات پیدا شد و نمی‌خواهم مورد اشتباهی حذف شود:\n$options\nلطفاً عنوان دقیق‌تری بنویسید. هیچ اطلاعاتی تغییر نکرد.")
        }

        val target = matches.single()
        val blockReason = getDeleteBlockReason(target)
        if (blockReason != null) return DeleteResolution(message = blockReason)
        return DeleteResolution(
            target = target,
            message = "مورد برای حذف آماده است."
        )
    }

    private suspend fun getDeleteBlockReason(target: PendingDelete): String? {
        return when (target.kind) {
            DeleteKind.INCOME -> {
                if (accountingManager.getProductReturnsForSale(target.id).isNotEmpty()) {
                    "این درآمد مربوط به فروشی است که برای آن مرجوعی ثبت شده؛ برای حفظ سوابق مرجوعی، حذف آن از دستیار مجاز نیست. از بخش فروش و مرجوعی‌ها بررسی کنید."
                } else null
            }
            DeleteKind.ASSET -> {
                val hasLinkedIncome = accountingManager.getAllIncomesList().any { it.accountId == target.id }
                val hasLinkedExpense = accountingManager.getAllExpensesList().any { it.accountId == target.id }
                val hasLinkedDebt = financialManager.getAllDebtsList().any { it.accountId == target.id }
                val hasLinkedInstallment = accountingManager.getAllInstallmentsList().any { it.accountId == target.id }
                val hasLinkedPeriodicPayment = com.maliar.pro.database.PeriodicPaymentManager(appContext)
                    .getAllList().any { it.accountId == target.id }
                if (hasLinkedIncome || hasLinkedExpense || hasLinkedDebt || hasLinkedInstallment || hasLinkedPeriodicPayment) {
                    "این دارایی به سوابق درآمد، هزینه، بدهی، قسط یا پرداخت دوره‌ای متصل است. برای جلوگیری از قطع ارتباط حساب‌ها، ابتدا سوابق وابسته را به حساب دیگری منتقل یا اصلاح کنید؛ سپس حذف کنید."
                } else null
            }
            DeleteKind.DEBT -> {
                val debt = financialManager.getAllDebtsList().firstOrNull { it.id == target.id }
                if (debt?.isPaid == true) {
                    "این بدهی تسویه‌شده است؛ حذف آن ممکن است سابقه تسویه و هزینه متناظر را مخدوش کند. از حذف آن از طریق دستیار جلوگیری شد."
                } else null
            }
            else -> null
        }
    }

    private suspend fun executePendingDelete(target: PendingDelete): String {
        val current = when (target.kind) {
            DeleteKind.INCOME -> accountingManager.getAllIncomesList().firstOrNull { it.id == target.id }?.let {
                Triple(it.description, it.amount, it.date)
            }
            DeleteKind.EXPENSE -> accountingManager.getAllExpensesList().firstOrNull { it.id == target.id }?.let {
                Triple(it.description, it.amount, it.date)
            }
            DeleteKind.ASSET -> financialManager.getAllAssetsList().firstOrNull { it.id == target.id }?.let {
                Triple(it.title, it.value, it.createdAt)
            }
            DeleteKind.DEBT -> financialManager.getAllDebtsList().firstOrNull { it.id == target.id }?.let {
                Triple(it.title, it.amount, it.createdAt)
            }
            DeleteKind.GOAL -> financialManager.getAllGoalsList().firstOrNull { it.id == target.id }?.let {
                Triple(it.title, it.targetAmount, it.createdAt)
            }
        } ?: return "⚠️ این مورد دیگر در سوابق وجود ندارد؛ هیچ اطلاعاتی حذف نشد."

        if (current.first != target.title || current.second != target.amount || current.third != target.createdAt) {
            return "⚠️ اطلاعات این مورد از زمان نمایش پیش‌نمایش تغییر کرده است. برای جلوگیری از حذف اشتباهی، عملیات لغو شد؛ دوباره مورد را انتخاب کنید."
        }
        val blockReason = getDeleteBlockReason(target)
        if (blockReason != null) return blockReason

        when (target.kind) {
            DeleteKind.INCOME -> {
                val item = accountingManager.getAllIncomesList().firstOrNull { it.id == target.id } ?: return "⚠️ درآمد پیدا نشد؛ حذف انجام نشد."
                accountingManager.deleteIncome(item)
            }
            DeleteKind.EXPENSE -> {
                val item = accountingManager.getAllExpensesList().firstOrNull { it.id == target.id } ?: return "⚠️ هزینه پیدا نشد؛ حذف انجام نشد."
                accountingManager.deleteExpense(item)
            }
            DeleteKind.ASSET -> {
                val item = financialManager.getAllAssetsList().firstOrNull { it.id == target.id } ?: return "⚠️ دارایی پیدا نشد؛ حذف انجام نشد."
                financialManager.deleteAsset(item)
            }
            DeleteKind.DEBT -> {
                val item = financialManager.getAllDebtsList().firstOrNull { it.id == target.id } ?: return "⚠️ بدهی پیدا نشد؛ حذف انجام نشد."
                financialManager.deleteDebt(item)
            }
            DeleteKind.GOAL -> {
                val item = financialManager.getAllGoalsList().firstOrNull { it.id == target.id } ?: return "⚠️ هدف مالی پیدا نشد؛ حذف انجام نشد."
                financialManager.deleteGoal(item)
            }
        }
        return "✅ ${target.kind.label} «${target.title}» پس از تأیید شما حذف شد."
    }

    private suspend fun runLocalCommand(message: String): String? = try {
        val normalized = message.trim().lowercase().replace('ي', 'ی').replace('ك', 'ک')
        if (normalized in setOf("گزارش مسیر دستیار", "آمار مسیریابی دستیار", "وضعیت مسیریابی دستیار")) {
            com.maliar.pro.utils.AssistantRoutingDiagnostics(appContext).summary()
        } else {
            tryExecuteLocalFinancialQuery(message)
                ?: tryExecuteAccountingCommand(message)
                ?: tryExecuteReminderCommand(message)
                ?: tryExecuteFinancialStatusCommand(message)
        }
    } catch (e: Exception) {
        android.util.Log.e("AssistantVM", "Local command execution failed", e)
        "❌ اجرای عملیات با خطا روبه‌رو شد. پیش از تکرار، نتیجه را در فهرست ثبت‌ها بررسی کنید."
    }

    private fun isPotentialWriteCommand(message: String): Boolean {
        val normalized = message.trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
        val hasAmount = (parsePersianAmount(normalized) ?: 0.0) > 0.0
        val explicitAccountingActions = listOf(
            "ثبت کن", "ثبت هزینه", "ثبت درآمد", "هزینه ثبت کن", "درآمد ثبت کن",
            "اضافه کن", "وارد کن", "ذخیره کن", "پرداخت کردم", "پرداخت شد",
            "خرج کردم", "خرج شد", "هزینه کردم", "خریدم", "خرید کردم",
            "دریافت کردم", "واریز کردم", "واریز شد", "حقوق گرفتم", "فروختم",
            "ویرایش هزینه", "ویرایش درآمد", "تغییر هزینه", "تغییر درآمد", "اصلاح هزینه", "اصلاح درآمد"
        )
        val accountingTopics = listOf("درآمد", "حقوق", "دریافت", "واریز", "فروش",
            "هزینه", "خرج", "پرداخت", "خرید")
        val explicitStatusActions = listOf("ثبت کن", "ثبت دارایی", "ثبت بدهی", "ثبت هدف", "ثبت دارایی کن", "ثبت بدهی کن", "ثبت هدف کن",
            "اضافه کن", "وارد کن", "ذخیره کن", "ویرایش", "تغییر بده", "تغییر کن", "اصلاح کن", "به روز کن", "بروزرسانی کن")
        val statusTopics = listOf("دارایی", "بدهی", "بدهکار", "هدف مالی", "هدف پس‌انداز", "هدف پس انداز")
        val isAccountingWrite = hasAmount &&
            accountingTopics.any { normalized.contains(it) } &&
            explicitAccountingActions.any { normalized.contains(it) }
        val isStatusWrite = hasAmount &&
            statusTopics.any { normalized.contains(it) } &&
            explicitStatusActions.any { normalized.contains(it) }
        val asksQuestionOrAnalysis = listOf(
            "؟", "چقدر", "چند", "کجا", "کدام", "کدوم", "چرا", "چطور", "چگونه",
            "تحلیل", "گزارش", "مقایسه", "بیشترین", "کمترین", "وضعیت", "بررسی",
            "این ماه", "ماه جاری", "ماهانه", "برج", "در چه", "چه مقدار", "چه میزان"
        ).any { normalized.contains(it) }
        val reminderActionKeywords = listOf("یادم بنداز", "یادآوری کن", "بهم یادآوری کن", "یاداوری کن",
            "یادآوری بذار", "یادآوری بگذار", "یه یادآوری", "یک یادآوری", "برام یادآوری",
            "یادت باشه", "یادت بمونه", "یادم نره", "یادم باشه",
            "الارم بذار", "الارم بگذار", "هشدار بذار", "هشدار بگذار", "ریمایندر بذار")
        val reminderWithTime = (normalized.contains("یادآوری") || normalized.contains("بهم بگو")) &&
            listOf("ساعت", "دقیقه", "فردا", "پس فردا", "پس‌فردا", "امروز", "هر ").any { normalized.contains(it) }
        return ((!asksQuestionOrAnalysis) && (isAccountingWrite || isStatusWrite)) ||
            reminderActionKeywords.any { normalized.contains(it) } || reminderWithTime
    }

    private suspend fun tryExecuteLocalFinancialQuery(message: String): String? {
        val text = message.trim()

        // Deterministic financial analytics: compute figures from the app's own
        // accounting queries rather than asking the language model to estimate them.
        val normalized = text.lowercase().replace('ي', 'ی').replace('ك', 'ک')
        val money = { value: Double -> com.maliar.pro.utils.CurrencyFormatter.format(value) }
        val asksProfit = normalized.contains("سود") || normalized.contains("حاشیه سود") ||
            normalized.contains("سودآوری") || normalized.contains("سود اوری")
        val asksCashFlow = normalized.contains("جریان نقدی") || normalized.contains("جریان پول") ||
            normalized.contains("تراز این ماه") || normalized.contains("وضعیت نقدینگی")
        if (asksProfit) {
            val totalProfit = accountingManager.getTotalProfit()
            val periodProfit = accountingManager.getMonthlyProfit()
            val productSales = accountingManager.getMonthlyProductSales()
            val productCost = accountingManager.getMonthlyCostOfGoods()
            val periodIncome = accountingManager.getMonthlyIncome()
            val periodExpense = accountingManager.getMonthlyExpense()
            val margin = if (productSales > 0.0) (periodProfit / productSales) * 100.0 else null
            val marginText = margin?.let { String.format(java.util.Locale.US, "%.1f%%", it) }
                ?: "به‌دلیل نبود فروش کالایی قابل محاسبه نیست"
            return "گزارش سود بر اساس اطلاعات ثبت‌شده:\n" +
                "• سود کل ثبت‌شده از فروش: ${money(totalProfit)} تومان\n" +
                "• سود فروش در دوره جاری: ${money(periodProfit)} تومان\n" +
                "• فروش کالایی دوره جاری: ${money(productSales)} تومان\n" +
                "• بهای تمام‌شده کالای فروخته‌شده: ${money(productCost)} تومان\n" +
                "• حاشیه سود فروش کالایی در دوره جاری: $marginText\n" +
                "• درآمد کل دوره: ${money(periodIncome)} تومان؛ هزینه ثبت‌شده دوره: ${money(periodExpense)} تومان\n" +
                "توجه: سود فروش با تراز نقدی یکی نیست؛ تراز نقدی درآمد منهای هزینه ثبت‌شده است. ارقام بالا از داده‌های برنامه محاسبه شده‌اند."
        }
        if (asksCashFlow) {
            val income = accountingManager.getMonthlyIncome()
            val expense = accountingManager.getMonthlyExpense()
            val balance = income - expense
            val ratio = if (expense > 0.0) income / expense else null
            val status = when {
                balance > 0.0 -> "مثبت؛ درآمد ثبت‌شده از هزینه بیشتر است."
                balance < 0.0 -> "منفی؛ هزینه ثبت‌شده از درآمد بیشتر است."
                else -> "متعادل؛ درآمد و هزینه ثبت‌شده برابرند."
            }
            return "گزارش جریان نقدی دوره جاری:\n" +
                "• مجموع درآمد: ${money(income)} تومان\n" +
                "• مجموع هزینه: ${money(expense)} تومان\n" +
                "• خالص جریان ثبت‌شده: ${money(balance)} تومان\n" +
                "• نسبت درآمد به هزینه: ${ratio?.let { String.format(java.util.Locale.US, "%.2f", it) } ?: "قابل محاسبه نیست"}\n" +
                "• ارزیابی: $status\n" +
                "این گزارش بر اساس درآمدها و هزینه‌های ثبت‌شده در دوره مالی جاری است و جایگزین موجودی واقعی بانک یا صندوق نیست."
        }
        val asksAnomaly = text.contains("\u063a\u06cc\u0631\u0639\u0627\u062f\u06cc") ||
            text.contains("\u063a\u06cc\u0631 \u0639\u0627\u062f\u06cc") || text.contains("\u0646\u0627\u0647\u0646\u062c\u0627\u0631")
        if (asksAnomaly) {
            val start = accountingManager.getFinancialPeriodStartMillis()
            val expenses = accountingManager.getAllExpensesList().filter { it.date >= start }
            if (expenses.size < 3) return "برای شناسایی هزینه غیرعادی، حداقل سه هزینه در دوره جاری لازم است."
            val average = expenses.map { it.amount }.average()
            val unusual = expenses.maxByOrNull { it.amount }
            return if (unusual != null && unusual.amount > average * 2.0) {
                "هزینه «${unusual.description.ifBlank { unusual.category.ifBlank { "بدون توضیح" } }}» با مبلغ " +
                    "${com.maliar.pro.utils.CurrencyFormatter.format(unusual.amount)} بیش از دو برابر میانگین است و می‌تواند غیرعادی باشد."
            } else "در داده‌های دوره جاری هزینه‌ای بیش از دو برابر میانگین پیدا نشد."
        }
        val asksDebtScenario = (text.contains("\u0627\u06af\u0631") || text.contains("\u0628\u06cc\u0634\u062a\u0631 \u0628\u067e\u0631\u062f\u0627\u0632\u0645")) &&
            (text.contains("\u0628\u062f\u0647\u06cc") || text.contains("\u0642\u0633\u0637"))
        if (asksDebtScenario) {
            val extra = parsePersianAmount(text)
            val debts = financialManager.getAllDebtsList().filter { !it.isPaid }
            val total = debts.sumOf { it.amount }
            if (debts.isEmpty() || total <= 0.0) return "بدهی پرداخت‌نشده‌ای برای تحلیل ثبت نشده است."
            if (extra == null || extra <= 0.0) return "مبلغ پرداخت اضافه را هم وارد کنید؛ مثلاً «اگر ماهانه یک میلیون بیشتر بپردازم چه می‌شود؟»."
            val monthly = debts.mapNotNull { it.installmentAmount }.sum().coerceAtLeast(0.0)
            val baselineMonths = if (monthly > 0.0) kotlin.math.ceil(total / monthly) else null
            val acceleratedMonths = if (monthly + extra > 0.0) kotlin.math.ceil(total / (monthly + extra)) else null
            return if (baselineMonths == null) {
                "مبلغ قسط فعلی برای بدهی‌ها ثبت نشده است؛ امکان محاسبه سناریوی تسویه وجود ندارد."
            } else {
                "بدهی پرداخت‌نشده: ${com.maliar.pro.utils.CurrencyFormatter.format(total)}\n" +
                    "پرداخت ماهانه فعلی: ${com.maliar.pro.utils.CurrencyFormatter.format(monthly)}\n" +
                    "با پرداخت اضافه ${com.maliar.pro.utils.CurrencyFormatter.format(extra)}، " +
                    "زمان تخمینی از حدود $baselineMonths ماه به حدود ${acceleratedMonths ?: baselineMonths} ماه می‌رسد.\n" +
                    "این سناریو پیشنهادی است و هیچ پرداختی ثبت نمی‌کند."
            }
        }
        val asksSavingsDuration = (text.contains("\u0686\u0647 \u0645\u062f\u062a") ||
            text.contains("\u0632\u0645\u0627\u0646 \u0631\u0633\u06cc\u062f\u0646")) &&
            (text.contains("\u067e\u0633\u200c\u0627\u0646\u062f\u0627\u0632") || text.contains("\u0647\u062f\u0641"))
        if (asksSavingsDuration) {
            val goal = financialManager.getActiveGoals().minByOrNull { it.targetDate }
                ?: return "برای برنامه‌ریزی پس‌انداز، ابتدا یک هدف مالی فعال ثبت کنید."
            val remaining = (goal.targetAmount - goal.currentProgress).coerceAtLeast(0.0)
            val monthly = accountingManager.getMonthlyIncome() - accountingManager.getMonthlyExpense()
            if (remaining <= 0.0) return "هدف «${goal.title}» تکمیل شده است."
            if (monthly <= 0.0) return "با تراز فعلی، مبلغ پس‌انداز ماهانه مثبت نیست؛ ابتدا درآمد و هزینه‌ها را بررسی کنید."
            val months = kotlin.math.ceil(remaining / monthly).toInt().coerceAtLeast(1)
            return "با پس‌انداز ماهانه فعلی حدود ${com.maliar.pro.utils.CurrencyFormatter.format(monthly)}، " +
                "رسیدن به هدف «${goal.title}» تقریباً $months ماه زمان می‌برد. این برآورد تخمینی است."
        }
        val asksWeeklyBudget = text.contains("\u0647\u0641\u062a\u0647") && text.contains("\u0628\u0648\u062f\u062c\u0647")
        if (asksWeeklyBudget) {
            val expenses = accountingManager.getAllExpensesList()
            val now = java.util.Calendar.getInstance()
            val weekStart = (now.clone() as java.util.Calendar).apply {
                set(java.util.Calendar.DAY_OF_WEEK, java.util.Calendar.SATURDAY)
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            val historyStart = weekStart - 12L * 7 * 24 * 60 * 60 * 1000
            val history = expenses.filter { it.date >= historyStart && it.date < weekStart }
            if (history.isEmpty()) return "برای پیشنهاد بودجه هفتگی، سابقه هزینه کافی ثبت نشده است."
            val suggested = history.sumOf { it.amount } / 12.0
            val current = expenses.filter { it.date >= weekStart }.sumOf { it.amount }
            return "بودجه پیشنهادی هفتگی: ${com.maliar.pro.utils.CurrencyFormatter.format(suggested)}\n" +
                "هزینه ثبت‌شده این هفته: ${com.maliar.pro.utils.CurrencyFormatter.format(current)}\n" +
                "این مبلغ پیشنهادی و قابل ویرایش است."
        }
        val asksCategoryBudget = text.contains("\u0628\u0648\u062f\u062c\u0647") && text.contains("\u062f\u0633\u062a\u0647")
        if (asksCategoryBudget) {
            val start = accountingManager.getFinancialPeriodStartMillis()
            val top = accountingManager.getAllExpensesList()
                .filter { it.date >= start }
                .groupBy { it.category.trim().ifBlank { "عمومی" } }
                .mapValues { (_, items) -> items.sumOf { it.amount } }
                .maxByOrNull { it.value }
            return if (top == null) "برای پیشنهاد بودجه دسته‌ای، داده کافی وجود ندارد."
            else "بودجه پیشنهادی دسته «${top.key}»: " +
                "${com.maliar.pro.utils.CurrencyFormatter.format(top.value * 1.10)}. این مقدار تخمینی است."
        }
        val asksToday = text.contains("امروز")
        val asksMonth = text.contains("این ماه") || text.contains("ماه جاری") ||
            text.contains("تو این ماه") || text.contains("در این ماه") || text.contains("ماهانه")
        val asksExpense = text.contains("خرج") || text.contains("هزینه") || text.contains("خرج‌کرد") ||
            text.contains("خرج کرد") || text.contains("مخارج") || text.contains("پرداختی")
        val asksIncome = text.contains("درآمد") || text.contains("دریافت")
        val asksDebt = text.contains("بدهی") || text.contains("قسط")
        val asksBalance = text.contains("موجودی") || text.contains("مانده") || text.contains("تراز")

        // Resolve explicit Jalali month questions locally, using every matching ledger row.
        val normalizedCalendarQuery = normalizeDigits(text).lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
        val jalaliMonthNames = linkedMapOf(
            "فروردین" to 1, "اردیبهشت" to 2, "خرداد" to 3, "تیر" to 4,
            "مرداد" to 5, "شهریور" to 6, "مهر" to 7, "آبان" to 8,
            "آذر" to 9, "دی" to 10, "بهمن" to 11, "اسفند" to 12
        )
        val numericMonth = Regex("(?:برج|ماه)\\s*(1[0-2]|0?[1-9])\\b")
            .find(normalizedCalendarQuery)?.groupValues?.get(1)?.toIntOrNull()
        val spokenMonthNumbers = mapOf(
            "اول" to 1, "یک" to 1, "دوم" to 2, "دو" to 2, "سوم" to 3, "سه" to 3,
            "چهارم" to 4, "چهار" to 4, "پنجم" to 5, "پنج" to 5, "ششم" to 6, "شش" to 6,
            "هفتم" to 7, "هفت" to 7, "هشتم" to 8, "هشت" to 8, "نهم" to 9, "نه" to 9,
            "دهم" to 10, "ده" to 10, "یازدهم" to 11, "یازده" to 11,
            "دوازدهم" to 12, "دوازده" to 12
        )
        val spokenMonth = Regex("(?:برج|ماه)\\s*(اول|یک|دوم|دو|سوم|سه|چهارم|چهار|پنجم|پنج|ششم|شش|هفتم|هفت|هشتم|هشت|نهم|نه|دهم|ده|یازدهم|یازده|دوازدهم|دوازده)\\b")
            .find(normalizedCalendarQuery)?.groupValues?.get(1)?.let { spokenMonthNumbers[it] }
        val namedMonth = jalaliMonthNames.entries.firstOrNull {
            normalizedCalendarQuery.contains(it.key)
        }?.value
        val requestedJalaliMonth = numericMonth ?: spokenMonth ?: namedMonth
        val requestedJalaliYear = Regex("سال\\s*(13[0-9]{2}|14[0-9]{2})")
            .find(normalizedCalendarQuery)?.groupValues?.get(1)?.toIntOrNull()
        if (requestedJalaliMonth != null && (asksExpense || asksIncome)) {
            val currentJalaliDate = com.maliar.pro.utils.PersianCalendarHelper.getCurrentJalaliDate()
            val currentYear = currentJalaliDate.first
            val currentMonth = currentJalaliDate.second
            // For a past-tense financial-history question, a month later than the
            // current Jalali month most likely refers to the previous completed year.
            val year = requestedJalaliYear ?: if (requestedJalaliMonth > currentMonth) currentYear - 1 else currentYear
            val month = requestedJalaliMonth
            val start = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(year, month, 1)
            val (nextYear, nextMonth) = if (month == 12) (year + 1) to 1 else year to (month + 1)
            val end = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(nextYear, nextMonth, 1)
            val monthLabel = com.maliar.pro.utils.PersianCalendarHelper.PERSIAN_MONTH_NAMES[month - 1]
            val reportLines = mutableListOf<String>()
            if (asksExpense) {
                val rows = accountingManager.getAllExpensesList().filter { it.date >= start && it.date < end }
                val total = rows.sumOf { it.amount }
                reportLines.add("هزینه‌های $monthLabel $year: ${money(total)}؛ تعداد ثبت‌ها: ${rows.size}")
                val categories = rows.groupBy { it.category.trim().ifBlank { "عمومی" } }
                    .mapValues { (_, items) -> items.sumOf { it.amount } }
                    .entries.sortedByDescending { it.value }.take(5)
                if (categories.isNotEmpty()) {
                    reportLines.add("بیشترین دسته‌های هزینه:")
                    categories.forEachIndexed { index, item ->
                        val share = if (total > 0.0) item.value / total * 100.0 else 0.0
                        reportLines.add("${index + 1}. ${item.key}: ${money(item.value)} (${String.format(java.util.Locale.US, "%.1f", share)}٪)")
                    }
                }
            }
            if (asksIncome) {
                val rows = accountingManager.getAllIncomesList().filter { it.date >= start && it.date < end }
                val total = rows.sumOf { it.amount }
                reportLines.add("درآمدهای $monthLabel $year: ${money(total)}؛ تعداد ثبت‌ها: ${rows.size}")
                val categories = rows.groupBy { it.category.trim().ifBlank { "عمومی" } }
                    .mapValues { (_, items) -> items.sumOf { it.amount } }
                    .entries.sortedByDescending { it.value }.take(5)
                if (categories.isNotEmpty()) {
                    reportLines.add("بیشترین دسته‌های درآمد:")
                    categories.forEachIndexed { index, item ->
                        val share = if (total > 0.0) item.value / total * 100.0 else 0.0
                        reportLines.add("${index + 1}. ${item.key}: ${money(item.value)} (${String.format(java.util.Locale.US, "%.1f", share)}٪)")
                    }
                }
            }
            reportLines.add("این گزارش با بازه دقیق ماه شمسی و از روی تمام ردیف‌های ثبت‌شده محاسبه شده است.")
            return reportLines.joinToString("\n")
        }

        val asksTop = (text.contains("بیشترین") || text.contains("بیشتر") || text.contains("عمده")) &&
            (asksExpense || text.contains("هزینه") || text.contains("مصرف"))
        val asksQuery = text.contains("چقدر") || text.contains("کجا") || text.contains("جمع") ||
            text.contains("موارد") || text.contains("کدام") || asksTop
        // Let the online model handle open-ended ranking/comparison questions using
        // the structured expense and income breakdown included in its system context.
        // This avoids fixed canned replies for natural phrasings such as "بیشترین خرج کجا بوده؟".
        if (asksTop) return null
        if (asksDebt && asksQuery) {
            val debts = financialManager.getAllDebtsList().filter { !it.isPaid }
            val unpaid = debts.sumOf { it.amount }
            val installments = accountingManager.getActiveInstallments()
            val nearest = debts.mapNotNull { debt ->
                debt.endDate?.let { it to debt }
            }.minByOrNull { it.first }
            val nearestText = nearest?.let {
                val days = ((it.first - System.currentTimeMillis()) / (24L * 60 * 60 * 1000)).toInt()
                val timing = if (days < 0) "عقب‌افتاده" else "حدود $days روز دیگر"
                "نزدیک‌ترین سررسید: «${it.second.title}»، $timing."
            } ?: "برای بدهی‌های ثبت‌شده سررسید مشخصی وجود ندارد."
            return "مجموع بدهی‌های پرداخت‌نشده: ${com.maliar.pro.utils.CurrencyFormatter.format(unpaid)}\n" +
                "تعداد بدهی‌های پرداخت‌نشده: ${debts.size}\n" +
                "تعداد اقساط فعال: ${installments.size}\n" +
                nearestText + "\nاین گزارش فقط بر اساس اطلاعات ثبت‌شده در برنامه است."
        }
        val asksHabit = (text.contains("\u0686\u0647 \u0631\u0648\u0632") ||
            text.contains("\u0631\u0648\u0632\u0647\u0627\u06cc") ||
            text.contains("\u0627\u0644\u0606\u0648\u06cc \u0647\u0641\u062a\u0647")) &&
            (text.contains("\u062e\u0631\u062c") || text.contains("\u0647\u0632\u06cc\u0646\u0647"))
        if (asksHabit) {
            val start = accountingManager.getFinancialPeriodStartMillis()
            val dayNames = mapOf(
                java.util.Calendar.SATURDAY to "شنبه",
                java.util.Calendar.SUNDAY to "یکشنبه",
                java.util.Calendar.MONDAY to "دوشنبه",
                java.util.Calendar.TUESDAY to "سه‌شنبه",
                java.util.Calendar.WEDNESDAY to "چهارشنبه",
                java.util.Calendar.THURSDAY to "پنجشنبه",
                java.util.Calendar.FRIDAY to "جمعه"
            )
            val byDay = accountingManager.getAllExpensesList()
                .asSequence()
                .filter { it.date >= start }
                .groupBy { expense ->
                    java.util.Calendar.getInstance().apply { timeInMillis = expense.date }
                        .get(java.util.Calendar.DAY_OF_WEEK)
                }
                .mapValues { (_, items) -> items.sumOf { it.amount } }
            val top = byDay.maxByOrNull { it.value }
            return if (top == null) {
                "در دوره جاری هنوز هزینه‌ای برای تحلیل روزهای هفته ثبت نشده است."
            } else {
                "بیشترین هزینه ثبت‌شده در دوره جاری مربوط به روز ${dayNames[top.key] ?: "نامشخص"} است: " +
                    "${com.maliar.pro.utils.CurrencyFormatter.format(top.value)}. این تحلیل بر اساس داده‌های ثبت‌شده است."
            }
        }
        val asksSavingAdvice = (text.contains("\u0635\u0631\u0641\u0647\u200c\u062c\u0648\u06cc\u06cc") ||
            text.contains("\u0635\u0631\u0641\u0647 \u062c\u0648\u06cc\u06cc") ||
            text.contains("\u06a9\u0645\u062a\u0631 \u062e\u0631\u062c")) &&
            (text.contains("\u0686\u0637\u0648\u0631") || text.contains("\u067e\u06cc\u0634\u0646\u0647\u0627\u062f") ||
                text.contains("\u06a9\u0645\u062a\u0631"))
        if (asksSavingAdvice) {
            val start = accountingManager.getFinancialPeriodStartMillis()
            val top = accountingManager.getAllExpensesList()
                .asSequence()
                .filter { it.date >= start }
                .groupBy { it.category.trim().ifBlank { "عمومی" } }
                .mapValues { (_, items) -> items.sumOf { it.amount } }
                .maxByOrNull { it.value }
            return if (top == null || top.value <= 0.0) {
                "برای پیشنهاد صرفه‌جویی، ابتدا چند هزینه در دوره جاری ثبت کنید."
            } else {
                val saving = top.value * 0.20
                "بیشترین ظرفیت کاهش هزینه فعلی مربوط به دسته «${top.key}» است. " +
                    "اگر هزینه این دسته را حدود ۲۰٪ کاهش دهید، صرفه‌جویی پیشنهادی حدود " +
                    "${com.maliar.pro.utils.CurrencyFormatter.format(saving)} خواهد بود. این فقط یک پیشنهاد تخمینی است."
            }
        }
        val asksCompare = (text.contains("\u0686\u0631\u0627") || text.contains("\u0645\u0642\u0627\u06cc\u0633\u0647")) &&
            (text.contains("\u0645\u0627\u0647 \u0642\u0628\u0644") || text.contains("\u062f\u0648\u0631\u0647 \u0642\u0628\u0644")) &&
            (text.contains("\u062e\u0631\u062c") || text.contains("\u0647\u0632\u06cc\u0646\u0647"))
        if (asksCompare) {
            val now = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }.timeInMillis
            val currentStart = accountingManager.getFinancialPeriodStartMillis()
            // Compare equivalent elapsed portions of two actual financial periods.
            // Subtracting elapsed days from currentStart accidentally compared against
            // the tail of the previous month instead of its beginning.
            val periodStartDay = PreferencesManager(appContext).getFinancialPeriodStartDay()
            val previousStart = com.maliar.pro.utils.PersianCalendarHelper
                .financialPeriodStartMillisForOffset(periodStartDay, 1)
            val elapsedMillis = (now - currentStart).coerceAtLeast(24L * 60 * 60 * 1000)
            val previousEnd = (previousStart + elapsedMillis).coerceAtMost(currentStart)
            val expenses = accountingManager.getAllExpensesList()
            val currentExpenses = expenses.filter { it.date >= currentStart && it.date < now + 24L * 60 * 60 * 1000 }
            val previousExpenses = expenses.filter { it.date >= previousStart && it.date < previousEnd }
            val current = currentExpenses.sumOf { it.amount }
            val previous = previousExpenses.sumOf { it.amount }
            if (previous <= 0.0) {
                return "برای مقایسه با همین بازه از دوره قبل، هزینه‌ی کافی ثبت نشده است."
            }
            val change = (current - previous) / previous * 100.0
            val direction = if (change >= 0.0) "افزایش" else "کاهش"
            val currentByCategory = currentExpenses.groupBy { it.category.trim().ifBlank { "عمومی" } }
                .mapValues { (_, items) -> items.sumOf { it.amount } }
            val previousByCategory = previousExpenses.groupBy { it.category.trim().ifBlank { "عمومی" } }
                .mapValues { (_, items) -> items.sumOf { it.amount } }
            val leadingIncrease = (currentByCategory.keys + previousByCategory.keys).distinct()
                .map { category -> category to ((currentByCategory[category] ?: 0.0) - (previousByCategory[category] ?: 0.0)) }
                .filter { it.second > 0.0 }
                .maxByOrNull { it.second }
            val explanation = leadingIncrease?.let { (category, delta) ->
                "\nبیشترین سهم افزایش مربوط به «$category» است (حدود ${com.maliar.pro.utils.CurrencyFormatter.format(delta)} بیشتر از بازه مشابه قبل)."
            }.orEmpty()
            return "هزینه‌های بازه جاری نسبت به بازه مشابه دوره قبل حدود ${kotlin.math.abs(change).toInt()}٪ $direction داشته است.\n" +
                "بازه جاری: ${com.maliar.pro.utils.CurrencyFormatter.format(current)}؛ " +
                "بازه مشابه قبل: ${com.maliar.pro.utils.CurrencyFormatter.format(previous)}." + explanation
        }
        val asksForecast = text.contains("\u067e\u06cc\u0634\u200c\u0628\u06cc\u0646\u06cc") ||
            text.contains("\u067e\u06cc\u0634 \u0628\u06cc\u0646\u06cc") ||
            text.contains("\u0648\u0636\u0639\u06cc\u062a \u0622\u06cc\u0646\u062f\u0647")
        if (asksForecast) {
            val income = accountingManager.getMonthlyIncome()
            val expense = accountingManager.getMonthlyExpense()
            if (income <= 0.0 && expense <= 0.0) {
                return "برای پیش‌بینی، اطلاعات مالی کافی در دوره جاری ثبت نشده است."
            }
            val start = accountingManager.getFinancialPeriodStartMillis()
            val elapsedDays = ((System.currentTimeMillis() - start) / (24L * 60 * 60 * 1000))
                .toInt().coerceAtLeast(0) + 1
            val dailyNet = (income - expense) / elapsedDays
            val targetDays = when {
                text.contains("\u067e\u0627\u06cc\u0627\u0646 \u0645\u0627\u0647") -> 30
                text.contains("\u06f1\u06f5") || text.contains("15") -> 15
                else -> 7
            }
            val forecast = (income - expense) + dailyNet * targetDays
            return "پیش‌بینی تخمینی تراز برای $targetDays روز آینده: " +
                "${com.maliar.pro.utils.CurrencyFormatter.format(forecast)}. این عدد تضمینی نیست."
        }
        val asksSpendable = (text.contains("\u0645\u06cc\u200c\u062a\u0648\u0627\u0646\u0645") ||
            text.contains("\u0645\u06cc\u062a\u0648\u0646\u0645") ||
            text.contains("\u0642\u0627\u0628\u0644 \u062e\u0631\u062c")) &&
            (text.contains("\u062e\u0631\u062c") || text.contains("\u0647\u0632\u06cc\u0646\u0647"))
        if (asksSpendable) {
            val balance = accountingManager.getBalance()
            return if (balance <= 0.0) {
                "بر اساس اطلاعات فعلی، مبلغ قابل‌خرج پیشنهادی صفر است؛ این نتیجه تخمینی است."
            } else {
                "مبلغ پیشنهادی قابل‌خرج بر اساس تراز فعلی: " +
                    "${com.maliar.pro.utils.CurrencyFormatter.format(balance)}. این عدد تخمینی است و تضمین مالی نیست."
            }
        }
        val asksSavingsPlan = (text.contains("\u067e\u0633\u200c\u0627\u0646\u062f\u0627\u0632") ||
            text.contains("\u067e\u0633\u0627\u0646\u062f\u0627\u0632")) &&
            (text.contains("\u0645\u0627\u0647\u0627\u0646\u0647") || text.contains("\u0686\u0642\u062f\u0631") ||
                text.contains("\u0647\u062f\u0641"))
        if (asksSavingsPlan) {
            val goals = financialManager.getActiveGoals()
            val goal = goals.firstOrNull { goal ->
                goal.title.isNotBlank() && text.contains(goal.title, ignoreCase = true)
            } ?: goals.minByOrNull { it.targetDate }
            if (goal == null) {
                return "برای محاسبه برنامه پس‌انداز، ابتدا حداقل یک هدف مالی فعال ثبت کنید."
            }
            val remaining = (goal.targetAmount - goal.currentProgress).coerceAtLeast(0.0)
            if (remaining <= 0.0 || goal.isCompleted) {
                return "هدف «${goal.title}» تکمیل شده است و مبلغ باقی‌مانده‌ای ندارد."
            }
            val daysLeft = ((goal.targetDate - System.currentTimeMillis()) /
                (24L * 60 * 60 * 1000)).toInt()
            if (daysLeft <= 0) {
                return "تاریخ هدف «${goal.title}» گذشته یا امروز است؛ لطفاً تاریخ هدف را بررسی کنید."
            }
            val monthsLeft = kotlin.math.ceil(daysLeft / 30.44).toInt().coerceAtLeast(1)
            val monthly = remaining / monthsLeft
            return "برای هدف «${goal.title}» حدود $monthsLeft ماه زمان باقی مانده است.\n" +
                "پس‌انداز پیشنهادی ماهانه: ${com.maliar.pro.utils.CurrencyFormatter.format(monthly)}\n" +
                "این مبلغ تخمینی است و قابل ویرایش توسط شماست."
        }
        val asksPurchase = (text.contains("\u0645\u06cc\u200c\u062e\u0648\u0627\u0647\u0645") ||
            text.contains("\u0645\u06cc\u062e\u0648\u0627\u0645") ||
            text.contains("\u0645\u06cc \u062e\u0648\u0627\u0647\u0645") ||
            text.contains("\u0642\u0635\u062f \u062f\u0627\u0631\u0645")) &&
            (text.contains("\u0628\u062e\u0631\u0645") || text.contains("\u062e\u0631\u06cc\u062f"))
        if (asksPurchase) {
            val amount = parsePersianAmount(text)
            if (amount == null || amount <= 0.0) {
                return "برای تصمیم‌یار خرید، مبلغ خرید را هم وارد کنید؛ مثلاً «می‌خواهم کالای ۳۰ میلیون تومانی بخرم»."
            }
            val balance = accountingManager.getBalance()
            val after = balance - amount
            val result = when {
                balance <= 0.0 -> "با اطلاعات فعلی، موجودی مثبتی برای این خرید دیده نمی‌شود."
                after < 0.0 -> "این خرید طبق موجودی فعلی فشار مالی ایجاد می‌کند و موجودی را منفی می‌کند."
                amount > balance * 0.5 -> "این خرید بیش از نیمی از موجودی فعلی را مصرف می‌کند؛ بهتر است زمان یا مبلغ آن را دوباره بررسی کنید."
                else -> "این خرید از نظر موجودی فعلی قابل انجام به نظر می‌رسد، اما پیشنهاد قطعی مالی نیست."
            }
            return "مبلغ خرید: ${com.maliar.pro.utils.CurrencyFormatter.format(amount)}\n" +
                "موجودی فعلی: ${com.maliar.pro.utils.CurrencyFormatter.format(balance)}\n" +
                "موجودی پیشنهادی پس از خرید: ${com.maliar.pro.utils.CurrencyFormatter.format(after)}\n" +
                result
        }
        val asksScenario = text.contains("\u0627\u06af\u0631") &&
            (text.contains("\u062e\u0631\u062c") || text.contains("\u0647\u0632\u06cc\u0646\u0647") ||
                text.contains("\u062e\u0631\u06cc\u062f"))
        if (asksScenario) {
            val amount = parsePersianAmount(text)
            if (amount == null || amount <= 0.0) return "لطفاً مبلغ خرید یا هزینه را واضح‌تر وارد کنید."
            val before = accountingManager.getBalance()
            val after = before - amount
            val projectedExpense = accountingManager.getMonthlyExpense() + amount
            val warning = if (after < 0.0) {
                "هشدار: موجودی پیشنهادی منفی می‌شود."
            } else {
                "این فقط یک محاسبه پیشنهادی است و چیزی ثبت نخواهد شد."
            }
            return "قبل از هزینه: ${com.maliar.pro.utils.CurrencyFormatter.format(before)}\n" +
                "پس از هزینه پیشنهادی: ${com.maliar.pro.utils.CurrencyFormatter.format(after)}\n" +
                "هزینه دوره جاری پس از این سناریو: ${com.maliar.pro.utils.CurrencyFormatter.format(projectedExpense)}\n" +
                warning
        }
        if (asksBalance && !asksDebt && !asksExpense && !asksIncome && asksQuery) {
            val balance = accountingManager.getBalance()
            return "موجودی فعلی شما: ${com.maliar.pro.utils.CurrencyFormatter.format(balance)}."
        }
        // Top-spending questions default to the current financial period even without
        // an explicit "this month" phrase. Resolve them from local ledger rows, not a
        // language model that has no direct access to the underlying transactions.
        if ((!asksMonth && !asksToday && !asksTop) || !asksQuery || (asksExpense == asksIncome)) return null

        if (asksToday) {
            val dayStartCalendar = java.util.Calendar.getInstance().apply {
                set(java.util.Calendar.HOUR_OF_DAY, 0)
                set(java.util.Calendar.MINUTE, 0)
                set(java.util.Calendar.SECOND, 0)
                set(java.util.Calendar.MILLISECOND, 0)
            }
            val dayStart = dayStartCalendar.timeInMillis
            val dayEnd = dayStartCalendar.apply {
                add(java.util.Calendar.DAY_OF_MONTH, 1)
            }.timeInMillis
            return if (asksExpense) {
                val total = accountingManager.getAllExpensesList()
                    .asSequence()
                    .filter { it.date in dayStart until dayEnd }
                    .sumOf { it.amount }
                "مجموع هزینه‌های امروز: ${com.maliar.pro.utils.CurrencyFormatter.format(total)}."
            } else {
                val total = accountingManager.getAllIncomesList()
                    .asSequence()
                    .filter { it.date in dayStart until dayEnd }
                    .sumOf { it.amount }
                "مجموع درآمدهای امروز: ${com.maliar.pro.utils.CurrencyFormatter.format(total)}."
            }
        }

        return when {
            asksTop -> {
                val expenses = accountingManager.getAllExpensesList()
                    .filter { it.date >= accountingManager.getFinancialPeriodStartMillis() }
                val ranked = expenses.groupBy { it.category.trim().ifBlank { "عمومی" } }
                    .mapValues { (_, items) -> items.sumOf { it.amount } }
                    .entries.sortedByDescending { it.value }.take(5)
                if (ranked.isEmpty()) {
                    "در دوره جاری هنوز هزینه‌ای ثبت نشده است. ابتدا هزینه‌ها را در حسابداری ثبت کنید تا بتوانم بیشترین محل خرج را مشخص کنم."
                } else {
                    val total = ranked.sumOf { it.value }
                    val details = ranked.mapIndexed { index, item ->
                        "${index + 1}. ${item.key}: ${com.maliar.pro.utils.CurrencyFormatter.format(item.value)}"
                    }.joinToString("\n")
                    val top = ranked.first()
                    val share = if (total > 0.0) (top.value / total * 100.0).toInt() else 0
                    "بیشترین هزینه‌های ثبت‌شده در دوره جاری شما به‌ترتیب این موارد است:\n$details\n" +
                        "بیشترین سهم مربوط به «${top.key}» است (حدود $share٪ از مجموع همین پنج دسته). " +
                        "این گزارش بر اساس تراکنش‌های ثبت‌شده در برنامه تهیه شده است."
                }
            }
            asksExpense -> {
                val total = accountingManager.getMonthlyExpense()
                "مجموع هزینه‌های دوره جاری: ${com.maliar.pro.utils.CurrencyFormatter.format(total)}."
            }
            else -> {
                val total = accountingManager.getMonthlyIncome()
                "مجموع درآمدهای دوره جاری: ${com.maliar.pro.utils.CurrencyFormatter.format(total)}."
            }
        }
    }

    /** Converts Persian/Arabic-Indic digits in a string to plain ASCII digits. */
    private fun isAppRelatedMessage(message: String): Boolean {
        val normalized = normalizeDigits(message).lowercase()
        val keywords = listOf(
            "\u0645\u0627\u0644\u06cc\u0627\u0631",
            "\u0628\u0631\u0646\u0627\u0645\u0647",
            "\u062d\u0633\u0627\u0628\u062f\u0627\u0631\u06cc",
            "\u0645\u0627\u0644\u06cc",
            "\u062f\u0631\u0622\u0645\u062f",
            "\u0647\u0632\u06cc\u0646\u0647",
            "\u062e\u0631\u062c",
            "\u0648\u0627\u0631\u06cc\u0632",
            "\u0628\u0631\u062f\u0627\u0634\u062a",
            "\u067e\u0631\u062f\u0627\u062e\u062a",
            "\u0645\u0648\u062c\u0648\u062f\u06cc",
            "\u0645\u0627\u0646\u062f\u0647",
            "\u0628\u0627\u0646\u06a9",
            "\u062d\u0633\u0627\u0628",
            "\u06a9\u0627\u0631\u062a",
            "\u0686\u06a9",
            "\u0642\u0633\u0637",
            "\u0627\u0642\u0633\u0627\u0637",
            "\u062f\u0627\u0631\u0627\u06cc\u06cc",
            "\u0628\u062f\u0647\u06cc",
            "\u0647\u062f\u0641",
            "\u0628\u0648\u062f\u062c\u0647",
            "\u06cc\u0627\u062f\u0622\u0648\u0631",
            "\u06cc\u0627\u062f\u0645",
            "\u0647\u0634\u062f\u0627\u0631",
            "\u0627\u0644\u0627\u0631\u0645",
            "\u062a\u0645\u0627\u0633",
            "\u0645\u062e\u0627\u0637\u0628",
            "\u0627\u0634\u062a\u0631\u0627\u06a9",
            "\u067e\u0631\u06cc\u0645\u06cc\u0648\u0645",
            "\u06a9\u0644\u06cc\u062f",
            "\u062a\u0646\u0638\u06cc\u0645\u0627\u062a",
            "\u067e\u0634\u062a\u06cc\u0628\u0627\u0646",
            "api",
            "openai",
            "gapgpt",
            "liara",
            "gpt"
        )
        return keywords.any { normalized.contains(it) }
    }

    private fun normalizeDigits(text: String): String {
        val persian = "۰۱۲۳۴۵۶۷۸۹"
        val arabic = "٠١٢٣٤٥٦٧٨٩"
        var result = text
        persian.forEachIndexed { i, ch -> result = result.replace(ch, ('0' + i)) }
        arabic.forEachIndexed { i, ch -> result = result.replace(ch, ('0' + i)) }
        return result
    }

    /** Parses amounts like "500 هزار", "2 میلیون", "500000", "5,000,000 تومان". */
    private fun parsePersianAmount(text: String): Double? {
        val normalized = normalizeDigits(text)
        val regex = Regex("([0-9][0-9,.]*)\\s*(میلیون|هزار)?")
        val match = regex.findAll(normalized).firstOrNull { it.groupValues[1].isNotBlank() }
        if (match != null) {
            val digitAmount = match.groupValues[1].replace(",", "").toDoubleOrNull()
            if (digitAmount != null) {
                return when (match.groupValues[2]) {
                    "هزار" -> digitAmount * 1000
                    "میلیون" -> digitAmount * 1_000_000
                    else -> digitAmount
                }
            }
        }
        // No digits in the message at all - a dictated voice command very often comes
        // through with the amount spoken as words ("پنجاه هزار تومان") rather than digits,
        // and that used to mean the amount silently failed to parse, the local accounting
        // handler returned null, and the online chat model took over and just *claimed*
        // the amount was recorded without anything real being saved.
        return parsePersianWordAmount(text)
    }

    /**
     * Parses a Persian number spelled out in words, e.g. "پنجاه هزار", "دویست و ده هزار",
     * "دو میلیون و پانصد هزار", "نیم میلیون". Stops at the first word that isn't part of a
     * number so it doesn't accidentally pick up unrelated numbers later in the sentence.
     */
    private fun parsePersianWordAmount(text: String): Double? {
        val tokens = text.replace("،", " ").split(Regex("\\s+")).filter { it.isNotBlank() }
        var total = 0.0
        var current = 0.0
        var matchedAny = false
        for (token in tokens) {
            when {
                token == "و" -> continue
                token == "نیم" -> {
                    current = 0.5
                    matchedAny = true
                }
                PERSIAN_NUMBER_WORDS.containsKey(token) -> {
                    current += PERSIAN_NUMBER_WORDS.getValue(token)
                    matchedAny = true
                }
                PERSIAN_NUMBER_MULTIPLIERS.containsKey(token) -> {
                    val multiplier = PERSIAN_NUMBER_MULTIPLIERS.getValue(token)
                    total += (if (current == 0.0) 1.0 else current) * multiplier
                    current = 0.0
                    matchedAny = true
                }
                matchedAny -> break
            }
        }
        total += current
        return if (matchedAny && total > 0) total else null
    }

    /**
     * Detects an income/expense recording command and, if found, actually writes it to
     * the accounting database and returns a confirmation with the real updated balance.
     * Returns null (no side effect) if the message isn't a recognizable command, so the
     * caller can fall through to normal AI chat / queries.
     */
    private suspend fun tryExecuteAccountingCommand(message: String): String? {
        val incomeKeywords = listOf("درآمد", "حقوق", "دریافت کردم", "دریافتی", "واریز شد", "واریز کردم", "فروش")
        val expenseKeywords = listOf("هزینه", "خرج کردم", "خرج شد", "پرداخت کردم", "خریدم", "خرید کردم", "پرداختی")

        val normalizedMessage = message.trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
        val isIncome = incomeKeywords.any { normalizedMessage.contains(it) }
        val isExpense = expenseKeywords.any { normalizedMessage.contains(it) }
        val isEdit = listOf("ویرایش", "تغییر", "اصلاح", "بروزرسانی", "به‌روزرسانی").any { normalizedMessage.contains(it) }

        // A topic word such as «هزینه» or «درآمد» is not, by itself, a request
        // to create a transaction. Questions about expenses (including Persian
        // calendar wording such as «برج») must reach the local analytics or online
        // model instead of receiving the canned "enter an amount" transaction prompt.
        val asksQuestionOrAnalysis = listOf(
            "؟", "چقدر", "چند", "کجا", "کدام", "کدوم", "چرا", "چطور", "چگونه",
            "تحلیل", "گزارش", "مقایسه", "بیشترین", "کمترین", "وضعیت", "بررسی",
            "این ماه", "ماه جاری", "ماهانه", "برج", "در چه", "چه مقدار", "چه میزان"
        ).any { normalizedMessage.contains(it) }
        val explicitWriteIntent = listOf(
            "ثبت کن", "ثبت هزینه", "ثبت درآمد", "هزینه ثبت کن", "درآمد ثبت کن",
            "اضافه کن", "وارد کن", "ذخیره کن", "پرداخت کردم", "پرداخت شد",
            "خرج کردم", "خرج شد", "هزینه کردم", "خریدم", "خرید کردم",
            "دریافت کردم", "واریز کردم", "واریز شد", "حقوق گرفتم", "فروختم",
            "ویرایش کن", "ویرایش هزینه", "ویرایش درآمد", "تغییر بده", "تغییر هزینه", "تغییر درآمد", "اصلاح کن", "اصلاح هزینه", "اصلاح درآمد", "بروزرسانی کن", "به‌روزرسانی کن"
        ).any { normalizedMessage.contains(it) }

        // A number or an accounting topic is not enough to authorize a write.
        // Only a clearly worded action can proceed to the confirmation/execute path.
        // Questions such as «هزینه‌های برج ۱۱ چقدر بوده؟» always fall through.
        if (asksQuestionOrAnalysis) return null
        if (!explicitWriteIntent) return null

        if (isEdit && isIncome != isExpense) {
            val amount = parsePersianAmount(message)
            if (amount == null || amount <= 0) {
                val kind = if (isIncome) "درآمد" else "هزینه"
                return "⚠️ متوجه شدم می‌خواهید $kind را ویرایش کنید، اما مبلغ جدید را متوجه نشدم."
            }
            return if (isIncome) {
                val latest = accountingManager.getAllIncomesList().firstOrNull()
                    ?: return "⚠️ درآمدی برای ویرایش پیدا نشد."
                accountingManager.updateIncome(latest.copy(amount = amount, description = message.trim()))
                "✅ آخرین درآمد به مبلغ ${com.maliar.pro.utils.CurrencyFormatter.format(amount, "")} تومان ویرایش شد."
            } else {
                val latest = accountingManager.getAllExpensesList().firstOrNull()
                    ?: return "⚠️ هزینه‌ای برای ویرایش پیدا نشد."
                accountingManager.updateExpense(latest.copy(amount = amount, description = message.trim()))
                "✅ آخرین هزینه به مبلغ ${com.maliar.pro.utils.CurrencyFormatter.format(amount, "")} تومان ویرایش شد."
            }
        }

        // Ambiguous (matches both, or neither) - this doesn't look like a single, clear
        // accounting command, so let it fall through to normal AI chat / queries.
        if (isIncome == isExpense) return null

        val amount = parsePersianAmount(message)
        if (amount == null || amount <= 0) {
            // We're confident this IS an accounting command (a clear income/expense
            // keyword matched) but couldn't read a numeric amount from it. Stopping here
            // with an explicit ask - instead of returning null and letting the online chat
            // model take over - is what prevents the "دستیار گفت ثبت شد ولی در حسابداری
            // چیزی ثبت نشده بود" symptom: the chat model has no way to actually write to
            // the database, so if it answers at all here it can only ever be describing a
            // record that was never really saved.
            val kind = if (isIncome) "درآمد" else "هزینه"
            return "⚠️ متوجه شدم می‌خواهید یک $kind ثبت کنید، اما مبلغ آن را متوجه نشدم.\n" +
                "لطفاً مبلغ را واضح‌تر بگویید، مثلاً «۵۰ هزار تومان $kind» یا «پانصد هزار تومان $kind»."
        }

        val description = message.trim()
        val formattedAmount = com.maliar.pro.utils.CurrencyFormatter.format(amount, "")

        return if (isIncome) {
            accountingManager.addIncome(Income(amount = amount, description = description, date = Date().time))
            val newBalance = accountingManager.getBalance()
            "✅ مبلغ $formattedAmount تومان به‌عنوان درآمد در حسابداری ثبت شد.\n💰 موجودی جدید: ${com.maliar.pro.utils.CurrencyFormatter.format(newBalance, "")} تومان"
        } else {
            accountingManager.addExpense(
                Expense(
                    amount = amount,
                    description = description,
                    category = inferExpenseCategory(description),
                    date = Date().time
                )
            )
            val newBalance = accountingManager.getBalance()
            "✅ مبلغ $formattedAmount تومان به‌عنوان هزینه در حسابداری ثبت شد.\n💰 موجودی جدید: ${com.maliar.pro.utils.CurrencyFormatter.format(newBalance, "")} تومان"
        }
    }

    /** Assigns a stable category when a natural-language expense omits one. */
    private fun inferExpenseCategory(text: String): String {
        val value = normalizeDigits(text).lowercase()
        return when {
            listOf("اجاره", "کرایه خانه", "رهن", "قبض", "قسط").any { value.contains(it) } -> "مسکن"
            listOf("سیب زمینی", "سیب‌زمینی", "گوجه", "برنج", "گوشت", "مرغ", "نان", "میوه", "سبزی", "خواربار", "سوپر", "فروشگاه", "خوراک").any { value.contains(it) } -> "خوراک"
            listOf("بنزین", "تاکسی", "اسنپ", "ماشین", "مترو", "اتوبوس").any { value.contains(it) } -> "حمل‌ونقل"
            listOf("دارو", "پزشک", "درمان", "بیمارستان").any { value.contains(it) } -> "درمان"
            else -> "عمومی"
        }
    }

    /**
     * Detects a "وضعیت مالی" (Financial Status tab) command - adding an asset, a debt, or a
     * financial goal - and actually writes it via FinancialStatusManager. Without this, a
     * request like "یک دارایی ۵۰ میلیونی ثبت کن" had no matching handler at all and silently
     * fell through to the online chat model, which would just *say* "ثبت شد" in its reply
     * without anything real being saved - exactly the "writes a reply but nothing shows up
     * in the other tab" symptom.
     */
    private suspend fun tryExecuteFinancialStatusCommand(message: String): String? {
        val normalized = message.trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
        val asksQuestionOrAnalysis = listOf(
            "؟", "چقدر", "چند", "کجا", "کدام", "کدوم", "چرا", "چطور", "چگونه",
            "تحلیل", "گزارش", "مقایسه", "وضعیت", "بررسی", "این ماه", "ماه جاری", "برج"
        ).any { normalized.contains(it) }
        val explicitCreateIntent = listOf(
            "ثبت دارایی", "ثبت بدهی", "ثبت هدف", "ثبت کن",
            "اضافه کن", "وارد کن", "ذخیره کن"
        ).any { normalized.contains(it) }
        if (!explicitCreateIntent || asksQuestionOrAnalysis) return null

        val amount = parsePersianAmount(message) ?: return null
        if (amount <= 0) return null

        val assetKeywords = listOf("دارایی")
        val debtKeywords = listOf("بدهی", "بدهکارم", "بدهکار شدم", "بدهکار هستم")
        val goalKeywords = listOf("هدف مالی", "هدف پس‌انداز", "هدف پس انداز", "هدف")

        val isAsset = assetKeywords.any { message.contains(it) }
        val isDebt = debtKeywords.any { message.contains(it) }
        val isGoal = goalKeywords.any { message.contains(it) }

        // Ambiguous or no match at all - don't guess, let it fall through.
        val matchCount = listOf(isAsset, isDebt, isGoal).count { it }
        if (matchCount != 1) return null

        val title = message.trim()
        val formattedAmount = com.maliar.pro.utils.CurrencyFormatter.format(amount, "")

        return when {
            isAsset -> {
                financialManager.addAsset(title, amount)
                val total = financialManager.getTotalAssets()
                "✅ دارایی به مبلغ $formattedAmount تومان در «وضعیت مالی» ثبت شد.\n📊 کل دارایی‌ها اکنون: ${com.maliar.pro.utils.CurrencyFormatter.format(total, "")} تومان"
            }
            isDebt -> {
                financialManager.addDebt(title, amount)
                val total = financialManager.getTotalUnpaidDebts()
                "✅ بدهی به مبلغ $formattedAmount تومان در «وضعیت مالی» ثبت شد.\n📊 کل بدهی‌های پرداخت‌نشده اکنون: ${com.maliar.pro.utils.CurrencyFormatter.format(total, "")} تومان"
            }
            isGoal -> {
                financialManager.addFinancialGoal(title, amount)
                "✅ هدف مالی «$title» با مبلغ هدف $formattedAmount تومان در «وضعیت مالی» ثبت شد."
            }
            else -> null
        }
    }

    /**
     * Detects a natural-language reminder request ("یادم بنداز فردا ساعت ۵ ...") and, if the
     * day/time can be parsed, actually schedules it with SmartReminderManager (real AlarmManager
     * alarm, not just a chat reply). Returns null if this doesn't look like a reminder request
     * or the time couldn't be confidently parsed.
     */
    private suspend fun tryExecuteReminderCommand(message: String): String? {
        val reminderTriggers = listOf(
            "یادم بنداز", "یادآوری کن", "بهم یادآوری کن", "یاداوری کن",
            "یادآوری بذار", "یادآوری بگذار", "یه یادآوری", "یک یادآوری",
            "برام یادآوری", "بهم بگو",
            // Broadened to short, single keywords too - the exact multi-word phrases
            // above missed common casual phrasings ("یادت باشه بگو"، "الارم بذار برام"،
            // "ریمایندر بذار") which used to silently fall through to the online chat
            // model, which then just *claimed* the reminder was set without anything
            // real being scheduled - the "AI says done but nothing shows up" symptom.
            "یادآوری", "یادت باشه", "یادت بمونه", "یادم نره", "یادم باشه",
            "الارم بذار", "الارم بگذار", "هشدار بذار", "هشدار بگذار", "ریمایندر"
        )
        val normalizedText = message.trim().lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
        val asksReminderInfo = listOf("؟", "چند", "کدام", "چیست", "چه هستند", "لیست", "نمایش", "وضعیت")
            .any { normalizedText.contains(it) }
        val explicitReminderRequest = listOf(
            "یادم بنداز", "یادآوری کن", "بهم یادآوری کن", "یاداوری کن",
            "یادآوری بذار", "یادآوری بگذار", "یه یادآوری", "یک یادآوری",
            "برام یادآوری", "یادت باشه", "یادت بمونه", "یادم نره", "یادم باشه",
            "الارم بذار", "الارم بگذار", "هشدار بذار", "هشدار بگذار", "ریمایندر بذار"
        ).any { normalizedText.contains(it) }
        val reminderWithTimeIntent = (normalizedText.contains("یادآوری") || normalizedText.contains("بهم بگو")) &&
            listOf("ساعت", "دقیقه", "فردا", "پس فردا", "پس‌فردا", "امروز", "هر ").any { normalizedText.contains(it) }
        if (asksReminderInfo && !explicitReminderRequest && !reminderWithTimeIntent) return null
        if (reminderTriggers.none { normalizedText.contains(it) }) return null

        val normalized = normalizeDigits(message)

        // 1) Absolute time: "ساعت 5", "ساعت 5:30"
        val hourMatch = Regex("ساعت\\s*([0-9]{1,2})(?::([0-9]{2}))?").find(normalized)
        // 2) Relative time: "نیم ساعت دیگه", "20 دقیقه دیگه", "2 ساعت دیگه/بعد"
        val relMinutesMatch = Regex("([0-9]{1,3})\\s*دقیقه\\s*(دیگه|دیگر|بعد)").find(normalized)
        val relHoursMatch = Regex("([0-9]{1,2})\\s*ساعت\\s*(دیگه|دیگر|بعد)").find(normalized)
        val halfHourRelative = Regex("نیم\\s*ساعت\\s*(دیگه|دیگر|بعد)").containsMatchIn(normalized)

        val cal = java.util.Calendar.getInstance()
        var matchedSpan: String? = null
        var repeatPattern = com.maliar.pro.database.RepeatPattern.ONCE.name
        var repeatIntervalMinutes = 0
        val weekdayDays = parsePersianWeekdays(normalized)

        when {
            Regex("هر\\s*(?:([0-9]{1,3})\\s*)?(ساعت|دقیقه)").find(normalized) != null -> {
                val match = Regex("هر\\s*(?:([0-9]{1,3})\\s*)?(ساعت|دقیقه)").find(normalized)!!
                val amount = match.groupValues[1].toIntOrNull() ?: 1
                repeatIntervalMinutes = (if (match.groupValues[2] == "ساعت") amount * 60 else amount)
                    .coerceIn(1, 48 * 60)
                repeatPattern = com.maliar.pro.database.RepeatPattern.CUSTOM_INTERVAL.name
                cal.add(java.util.Calendar.MINUTE, repeatIntervalMinutes)
                matchedSpan = match.value
            }
            hourMatch != null -> {
                var hour = hourMatch.groupValues[1].toIntOrNull() ?: return clarifyReminder(message)
                var minute = hourMatch.groupValues[2].toIntOrNull() ?: 0
                if (normalized.contains("و نیم")) minute = 30
                if (hour !in 0..23) return clarifyReminder(message)

                when {
                    message.contains("پس فردا") || message.contains("پس‌فردا") -> cal.add(java.util.Calendar.DAY_OF_MONTH, 2)
                    message.contains("فردا") -> cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
                    // "امروز" or no day keyword: keep today, but if that time already passed, assume tomorrow
                }
                cal.set(java.util.Calendar.HOUR_OF_DAY, hour)
                cal.set(java.util.Calendar.MINUTE, minute)
                cal.set(java.util.Calendar.SECOND, 0)
                if (weekdayDays.isNotEmpty()) moveToNextPersianWeekday(cal, weekdayDays)
                if (cal.timeInMillis <= System.currentTimeMillis() && weekdayDays.isEmpty()) {
                    cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
                }
                matchedSpan = hourMatch.value
            }
            relMinutesMatch != null -> {
                val mins = relMinutesMatch.groupValues[1].toIntOrNull() ?: return clarifyReminder(message)
                cal.add(java.util.Calendar.MINUTE, mins)
                matchedSpan = relMinutesMatch.value
            }
            halfHourRelative -> {
                cal.add(java.util.Calendar.MINUTE, 30)
                matchedSpan = Regex("نیم\\s*ساعت\\s*(دیگه|دیگر|بعد)").find(normalized)?.value
            }
            relHoursMatch != null -> {
                val hrs = relHoursMatch.groupValues[1].toIntOrNull() ?: return clarifyReminder(message)
                cal.add(java.util.Calendar.HOUR_OF_DAY, hrs)
                matchedSpan = relHoursMatch.value
            }
            else -> {
                // A reminder was clearly requested, but no time could be understood.
                // Don't silently fall through to the AI chat reply here, since it would
                // just describe the reminder in text without anything actually being
                // saved/scheduled - which is exactly the "writes it but doesn't really
                // register it" problem. Ask for a clear time instead.
                return clarifyReminder(message)
            }
        }

        var title = message
        (reminderTriggers + listOf("امروز", "فردا", "پس فردا", "پس‌فردا")).forEach { title = title.replace(it, "") }
        matchedSpan?.let { title = title.replace(it, "") }
        title = title.replace("و نیم", "").trim(' ', ',', '،', ':')
        if (title.isBlank()) title = "یادآوری"

        // If the reminder mentions calling someone ("با علی تماس بگیرم"), try to match it
        // against the app's own Contacts so the "action" notification mode can offer a
        // real one-tap call button - not just a text reminder that says to call someone.
        var matchedContactName = ""
        var matchedContactPhone = ""
        val callMention = Regex("با\\s+([\\p{L}\\s]{2,20}?)\\s*تماس").find(message)
            ?: Regex("([\\p{L}\\s]{2,20}?)\\s*(?:رو|را)?\\s*(?:صدا بزن|زنگ بزن)").find(message)
        if (callMention != null) {
            val nameGuess = callMention.groupValues[1].trim()
            if (nameGuess.isNotBlank()) {
                try {
                    val contacts = ContactManager(appContext).getAllContactsList()
                    val matched = contacts.firstOrNull {
                        it.name.contains(nameGuess, ignoreCase = true) || nameGuess.contains(it.name, ignoreCase = true)
                    }
                    if (matched != null) {
                        matchedContactName = matched.name
                        matchedContactPhone = matched.phoneNumber
                    }
                } catch (e: Exception) { /* no contact match, ignore */ }
            }
        }

        // If the person explicitly asked for a "smart" reminder, schedule it as one so it
        // gets the spoken TTS treatment instead of a plain notification.
        val requestedAlertType = if (message.contains("هوشمند")) {
            com.maliar.pro.database.AlertType.SMART.name
        } else {
            com.maliar.pro.database.AlertType.NOTIFICATION.name
        }

        val reminder = com.maliar.pro.database.ReminderEntity(
            title = title,
            description = "",
            reminderType = com.maliar.pro.database.ReminderType.SIMPLE.name,
            priority = com.maliar.pro.database.Priority.MEDIUM.name,
            alertType = requestedAlertType,
            triggerTime = cal.timeInMillis,
            repeatPattern = repeatPattern,
            repeatIntervalMinutes = repeatIntervalMinutes,
            customRepeatDays = weekdayDays.sorted().joinToString(","),
            category = "دستیار",
            contactName = matchedContactName,
            contactPhoneNumber = matchedContactPhone
        )
        val savedId = smartReminderManager.addReminder(reminder)

        val timeStr = String.format(
            "%02d:%02d",
            cal.get(java.util.Calendar.HOUR_OF_DAY),
            cal.get(java.util.Calendar.MINUTE)
        )
        return if (savedId > 0) {
            val contactNote = if (matchedContactPhone.isNotBlank())
                "\n📞 در حالت نوتیفیکیشن «با اکشن»، دکمه تماس مستقیم با $matchedContactName هم نمایش داده می‌شود."
            else ""
            "✅ یادآوری «$title» برای ساعت $timeStr ثبت و زمان‌بندی شد (شناسه #$savedId).$contactNote"
        } else {
            "❌ ذخیره‌سازی یادآوری با خطا مواجه شد، لطفاً دوباره تلاش کنید."
        }
    }

    private fun parsePersianWeekdays(text: String): Set<Int> {
        val names = linkedMapOf(
            "شنبه" to 6, "یکشنبه" to 0, "دوشنبه" to 1, "سه‌شنبه" to 2,
            "سه شنبه" to 2, "چهارشنبه" to 3, "پنجشنبه" to 4, "جمعه" to 5
        )
        if (text.contains("روزهای کاری") || text.contains("روز کاری")) return setOf(6, 0, 1, 2, 3)
        if (text.contains("آخر هفته") || text.contains("آخرهفته")) return setOf(4, 5)
        val range = Regex(
            "(شنبه|یکشنبه|دوشنبه|سه‌شنبه|سه شنبه|چهارشنبه|پنجشنبه|جمعه)\\s*تا\\s*" +
                "(شنبه|یکشنبه|دوشنبه|سه‌شنبه|سه شنبه|چهارشنبه|پنجشنبه|جمعه)"
        ).find(text)
        if (range != null) {
            return expandPersianWeekdayRange(names[range.groupValues[1]]!!, names[range.groupValues[2]]!!)
        }
        return names.filterKeys { text.contains(it) }.values.toSet()
    }

    private fun expandPersianWeekdayRange(start: Int, end: Int): Set<Int> {
        val order = listOf(6, 0, 1, 2, 3, 4, 5)
        val si = order.indexOf(start)
        val ei = order.indexOf(end)
        return if (si <= ei) order.subList(si, ei + 1).toSet()
        else (order.subList(si, order.size) + order.subList(0, ei + 1)).toSet()
    }

    private fun moveToNextPersianWeekday(cal: java.util.Calendar, days: Set<Int>) {
        var guard = 0
        while (((cal.get(java.util.Calendar.DAY_OF_WEEK) + 6) % 7) !in days && guard++ < 8) {
            cal.add(java.util.Calendar.DAY_OF_MONTH, 1)
        }
    }

    /**
     * Returned when a reminder was clearly requested but the time couldn't be confidently
     * parsed, so nothing was saved.
     */
    private fun clarifyReminder(message: String): String {
        return "⚠️ متوجه شدم می‌خواهید یادآوری تنظیم کنید، اما نتوانستم زمان دقیق آن را تشخیص دهم.\n" +
            "لطفاً با یکی از این فرمت‌ها دوباره بنویسید:\n" +
            "• «یادم بنداز فردا ساعت 5 قرص بخورم»\n" +
            "• «یادآوری کن نیم ساعت دیگه با علی تماس بگیرم»\n" +
            "• «یادآوری کن 20 دقیقه دیگه ...»"
    }

    private suspend fun getActiveKeys(): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        try {
            val prefs = PreferencesManager(appContext)
            val keys = prefs.getAPIKeys()
            val personalActiveKeys = keys.filter { it.isActive && !it.isAutoProvisioned }
            val usableKeys = personalActiveKeys.ifEmpty { keys.filter { it.isActive } }
            usableKeys.map {
                val baseUrl = it.baseUrl ?: when (it.provider) {
                    AIProvider.GAPGPT -> "https://api.gapgpt.app/v1"
                    AIProvider.LIARA -> "https://ai.liara.ir/api/69467b6ba99a2016cac892e1/v1"
                    AIProvider.OPENAI -> "https://api.openai.com/v1"
                    else -> "https://api.openai.com/v1"
                }
                Pair(baseUrl, it.key)
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    private suspend fun getPreferredModelForProvider(baseUrl: String): String {
        return when {
            baseUrl.contains("gapgpt.app") -> "gpt-4o-mini"
            baseUrl.contains("liara.ir") -> "openai/gpt-4o-mini"
            baseUrl.contains("openai.com") -> "gpt-3.5-turbo"
            else -> "gpt-3.5-turbo"
        }
    }

    /**
     * Shared/free tier: builds the same financial-context system prompt as the personal-key
     * path below, but sends it to [com.maliar.pro.utils.AIBackendClient] instead of calling
     * GapGPT/Liara directly - the server-side Apps Script proxy holds the real provider key
     * and picks the provider/model from its own Script Properties, so nothing secret ever
     * needs to live on the device for this path.
     */
    private suspend fun callSharedProxyAI(message: String): String? = withContext(Dispatchers.IO) {
        try {
            val systemPrompt = buildAssistantSystemPrompt(message)
            val messages = JSONArray().apply {
                put(JSONObject().apply {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                _chatMessages.value.takeLast(10).forEach { chatMessage ->
                    put(JSONObject().apply {
                        put("role", if (chatMessage.isUser) "user" else "assistant")
                        put("content", chatMessage.text)
                    })
                }
            }
            com.maliar.pro.utils.AIBackendClient.chat(appContext, messages, maxTokens = 1500)
        } catch (e: Exception) {
            android.util.Log.e("AssistantVM", "Error calling shared AI proxy", e)
            null
        }
    }

    /** Shared by [callSharedProxyAI] and the personal-key GapGPT/Liara calls below, so the
     *  assistant is equally aware of accounting, reminders, and financial-status data
     *  regardless of which path answers the message. */
    private suspend fun buildAssistantSystemPrompt(userQuestion: String = ""): String {
        val balance = accountingManager.getBalance()
        val totalIncome = accountingManager.getTotalIncome()
        val totalExpense = accountingManager.getTotalExpense()
        val monthlyIncome = accountingManager.getMonthlyIncome()
        val monthlyExpense = accountingManager.getMonthlyExpense()
        val activeReminders = reminderManager.getActiveRemindersList()
        val uncashedChecks = accountingManager.getUncashedChecks()
        val activeInstallments = accountingManager.getActiveInstallments()
        val totalAssets = financialManager.getTotalAssets()
        val totalDebts = financialManager.getTotalUnpaidDebts()
        val activeGoals = financialManager.getActiveGoals()
        val marketRatesSection = buildMarketRatesSection()

        // Read-only snapshots from the app's real modules. The online model receives
        // bounded summaries, never direct database access or mutation tools.
        val customerManager = com.maliar.pro.database.CustomerManager(appContext)
        val customerBalances = customerManager.getBalancesList()
        val customerLedgerEntries = customerManager.getAllEntriesList()
        val customerAnalyticsSummary = com.maliar.pro.utils.CustomerAnalytics.analyze(
            customerBalances,
            customerLedgerEntries.groupBy { it.customerId },
            System.currentTimeMillis()
        )
        val businessManager = com.maliar.pro.database.BusinessManager(appContext)
        val inventoryItems = businessManager.getInventory().first()
        val businessTransactions = businessManager.getTransactions().first()
        val inventoryAdjustments = businessManager.getRecentInventoryAdjustments(30)
        val businessReturns = accountingManager.getAllProductReturns().first()
        val businessIncomes = accountingManager.getAllIncomesList()
        val businessTodayStart = java.util.Calendar.getInstance().apply {
            set(java.util.Calendar.HOUR_OF_DAY, 0)
            set(java.util.Calendar.MINUTE, 0)
            set(java.util.Calendar.SECOND, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }.timeInMillis
        val businessSummary = com.maliar.pro.utils.BusinessDashboardCalculator.calculate(
            incomes = businessIncomes,
            inventory = inventoryItems,
            transactions = businessTransactions,
            periodStart = accountingManager.getFinancialPeriodStartMillis(),
            todayStart = businessTodayStart,
            returns = businessReturns
        )
        val hasPremiumBusinessInsights = com.maliar.pro.utils.SubscriptionManager.isPremium(appContext)
        val allAssets = financialManager.getAllAssetsList()
        val allDebts = financialManager.getAllDebtsList()
        val fixedIncomes = financialManager.getAllFixedIncomesList()
        val allGoals = financialManager.getAllGoalsList()
        val allChecks = accountingManager.getAllChecksList()
        val allInstallments = accountingManager.getAllInstallmentsList()
        val allReminders = reminderManager.getAllRemindersList()
        val debtorManager = com.maliar.pro.database.DebtorManager(appContext)
        val debtors = debtorManager.getAllDebtors().first()
        val cars = com.maliar.pro.database.CarManager(appContext).getAllCarsList()
        val carServices = com.maliar.pro.database.CarManager(appContext).getAllServiceItemsList()
        val periodicPayments = com.maliar.pro.database.PeriodicPaymentManager(appContext).getAllList()
        val (jalaliYear, jalaliMonth, _) = com.maliar.pro.utils.PersianCalendarHelper.getCurrentJalaliDate()
        val currentBudgets = com.maliar.pro.database.BudgetManager(appContext).getForMonthList(jalaliYear, jalaliMonth)
        val budgetStart = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(jalaliYear, jalaliMonth, 1)
        val (nextBudgetYear, nextBudgetMonth) = if (jalaliMonth == 12) (jalaliYear + 1) to 1 else jalaliYear to (jalaliMonth + 1)
        val budgetEnd = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(nextBudgetYear, nextBudgetMonth, 1)
        val budgetExpenses = accountingManager.getAllExpensesList().filter { it.date >= budgetStart && it.date < budgetEnd }
        val goldTransactions = com.maliar.pro.database.GoldPortfolioManager(appContext).transactions().first()
        val userFoodPrices = com.maliar.pro.database.FoodPriceManager(appContext).getAll().first()
        val mealPlanManager = com.maliar.pro.database.MealPlanManager(appContext)
        val latestMealPlan = mealPlanManager.getLatestPlan().first()
        val latestMealEntries = latestMealPlan?.let { mealPlanManager.getEntries(it.id).first() }.orEmpty()
        val financialPreferences = financialManager.getPreferences()
        // Respect the person's explicit AI data-sharing controls. Defaults preserve the
        // existing assistant behavior for installations without a saved preferences row.
        val allowAccountingContext = financialPreferences?.aiAccessAccounting ?: true
        val allowAssetContext = financialPreferences?.aiUseAssets ?: true
        val allowGoalContext = financialPreferences?.aiUseGoals ?: true
        val allowMealContext = financialPreferences?.aiShowMealSuggestions ?: false
        val dateFormatter = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val money: (Double) -> String = { com.maliar.pro.utils.CurrencyFormatter.format(it, "") + " تومان" }
        val topCustomerBalances = customerBalances.sortedByDescending { it.balance }.take(30)
        val customerLoyaltyPoints = mutableMapOf<Long, Int>()
        for (row in topCustomerBalances) {
            customerLoyaltyPoints[row.customer.id] = customerManager.getLoyaltyPoints(row.customer.id)
        }
        val customerSection = if (allowAccountingContext) topCustomerBalances.joinToString("\n") {
            "- ${it.customer.name}: مانده طلب ${money(it.balance)}؛ کل فروش ${money(it.sales)}؛ دریافتی ${money(it.payments)}؛ امتیاز وفاداری ${customerLoyaltyPoints[it.customer.id] ?: 0}؛ آخرین فعالیت ${it.lastTransactionAt?.let { ts -> dateFormatter.format(java.util.Date(ts)) } ?: "ندارد"}"
        }.ifBlank { "مشتری ثبت نشده است." } else "دسترسی دستیار به اطلاعات حسابداری و مشتریان در تنظیمات خاموش است."
        // Advanced customer segmentation is a Premium feature in both the customer
        // screen and the assistant. Keep ordinary customer balances available to free
        // users, but never include loyalty/churn/high-value analytics in the model prompt
        // unless the subscription entitlement is active.
        val customerAnalyticsSection = if (!allowAccountingContext) {
            "دسترسی دستیار به تحلیل مشتریان در تنظیمات خاموش است."
        } else if (!hasPremiumBusinessInsights) {
            "تحلیل پیشرفته مشتریان (مشتریان تکراری، در معرض ریزش و باارزش) از امکانات پرمیوم است. برای استفاده، اشتراک پرمیوم را فعال کنید."
        } else {
            buildString {
                append("مشتریان تکراری (حداقل ۳ خرید):\n")
                append(customerAnalyticsSummary.repeatCustomers.take(12).joinToString("\n") {
                    "- ${it.customerName}: ${it.purchaseCount} خرید؛ فروش ${money(it.salesTotal)}؛ مانده طلب ${money(it.outstandingBalance)}"
                }.ifBlank { "موردی شناسایی نشد." })
                append("\nمشتریان در معرض ریزش (حداقل ۶۰ روز بدون خرید):\n")
                append(customerAnalyticsSummary.atRiskCustomers.take(12).joinToString("\n") {
                    "- ${it.customerName}: ${it.daysSinceLastPurchase ?: 0} روز بدون خرید؛ ${it.purchaseCount} خرید؛ فروش ${money(it.salesTotal)}"
                }.ifBlank { "موردی شناسایی نشد." })
                append("\nمشتریان باارزش برتر (۲۰٪ بالای فروش):\n")
                append(customerAnalyticsSummary.highValueCustomers.take(12).joinToString("\n") {
                    "- ${it.customerName}: فروش ${money(it.salesTotal)}؛ ${it.purchaseCount} خرید"
                }.ifBlank { "موردی شناسایی نشد." })
            }
        }

        val inventorySection = if (allowAccountingContext) inventoryItems.sortedByDescending { it.quantity * it.averageUnitCost }.take(40).joinToString("\n") {
            "- ${it.name}: موجودی ${it.quantity}؛ میانگین بهای واحد ${money(it.averageUnitCost)}؛ ارزش تقریبی ${money(it.quantity * it.averageUnitCost)}؛ حداقل موجودی ${it.minimumStock}"
        }.ifBlank { "کالایی ثبت نشده است." } else "دسترسی دستیار به موجودی در تنظیمات خاموش است."
        val assetSection = if (allowAssetContext) allAssets.take(40).joinToString("\n") {
            "- ${it.title} (${it.type}): ${money(it.value)}؛ هدف حساب: ${it.purpose}"
        }.ifBlank { "دارایی ثبت نشده است." } else "دسترسی دستیار به دارایی‌ها در تنظیمات خاموش است."
        val debtSection = if (allowAssetContext) allDebts.take(30).joinToString("\n") {
            "- ${it.title}: ${money(it.amount)}؛ وضعیت: ${if (it.isPaid) "پرداخت‌شده" else "پرداخت‌نشده"}؛ قسط: ${it.installmentAmount?.let(money) ?: "ثبت نشده"}"
        }.ifBlank { "بدهی ثبت نشده است." } else "دسترسی دستیار به بدهی‌های مالی در تنظیمات خاموش است."
        val goalSection = if (allowGoalContext) allGoals.take(25).joinToString("\n") {
            "- ${it.title}: هدف ${money(it.targetAmount)}؛ پیشرفت ${money(it.currentProgress)}؛ وضعیت: ${if (it.isCompleted) "تکمیل‌شده" else "فعال"}"
        }.ifBlank { "هدف مالی ثبت نشده است." } else "دسترسی دستیار به اهداف مالی در تنظیمات خاموش است."
        val fixedIncomeSection = if (allowAccountingContext) fixedIncomes.take(25).joinToString("\n") {
            "- ${it.title}: ${money(it.amount)}؛ نوع: ${it.type}"
        }.ifBlank { "درآمد ثابت ثبت نشده است." } else "دسترسی دستیار به درآمدهای ثابت در تنظیمات خاموش است."
        val installmentSection = if (allowAccountingContext) allInstallments.filter { it.paidInstallments < it.totalInstallments }.take(25).joinToString("\n") {
            "- ${it.title}: هر قسط ${money(it.installmentAmount)}؛ پرداخت‌شده ${it.paidInstallments} از ${it.totalInstallments}؛ باقی‌مانده ${it.totalInstallments - it.paidInstallments}"
        }.ifBlank { "قسط فعال ثبت نشده است." } else "دسترسی دستیار به اقساط در تنظیمات خاموش است."
        val checkSection = if (allowAccountingContext) allChecks.filter { !it.isCashed }.take(25).joinToString("\n") {
            "- چک ${it.checkNumber}: ${money(it.amount)}؛ صادرکننده ${it.issuer}؛ ذی‌نفع ${it.recipient}؛ سررسید ${dateFormatter.format(java.util.Date(it.dueDate))}؛ بانک ${it.bankName}"
        }.ifBlank { "چک وصول‌نشده ثبت نشده است." } else "دسترسی دستیار به چک‌ها در تنظیمات خاموش است."
        val reminderSection = allReminders.filter { !it.isCompleted }.take(25).joinToString("\n") {
            "- ${it.title}؛ زمان ${dateFormatter.format(java.util.Date(it.triggerTime))}؛ دسته ${it.category.ifBlank { "عمومی" }}؛ اولویت ${it.priority}"
        }.ifBlank { "یادآوری فعالی ثبت نشده است." }
        val businessSection = if (allowAccountingContext) businessTransactions.take(20).joinToString("\n") {
            "- ${it.type}: ${it.description.ifBlank { it.productName.ifBlank { "بدون شرح" } }}؛ مبلغ ${money(it.amount)}؛ تاریخ ${dateFormatter.format(java.util.Date(it.date))}"
        }.ifBlank { "تراکنش کسب‌وکار ثبت نشده است." } else "دسترسی دستیار به تراکنش‌های کسب‌وکار در تنظیمات خاموش است."
        val debtorSection = if (allowAccountingContext) debtors.filter { !it.isSettled }.take(25).joinToString("\n") {
            "- ${it.name}: مبلغ اولیه ${money(it.amount)}؛ جهت: ${if (it.direction == com.maliar.pro.database.DebtorDirection.THEY_OWE_ME) "او به من بدهکار است" else "من به او بدهکارم"}؛ سررسید ${it.dueDate?.let { ts -> dateFormatter.format(java.util.Date(ts)) } ?: "نامشخص"}"
        }.ifBlank { "بدهکار/طلبکار تسویه‌نشده ثبت نشده است." } else "دسترسی دستیار به بدهکاران و طلبکاران در تنظیمات خاموش است."
        val carSection = cars.take(15).joinToString("\n") { car ->
            val services = carServices.filter { it.carId == car.id }
            "- ${car.name} ${car.brand} ${car.model}: کیلومتر ${car.currentOdometerKm}؛ سرویس‌های قابل پیگیری: ${services.joinToString("، ") { it.name }}"
        }.ifBlank { "خودرویی ثبت نشده است." }
        val businessAnalyticsSection = if (!allowAccountingContext) {
            "دسترسی دستیار به تحلیل کسب‌وکار و موجودی در تنظیمات خاموش است."
        } else {
            buildString {
                append("فروش خالص کالای امروز: ${money(businessSummary.todayProductSales)}\n")
                append("فروش خالص کالا در دوره مالی جاری: ${money(businessSummary.periodProductSales)}\n")
                append("سود ناخالص قابل محاسبه: ${money(businessSummary.periodGrossProfit)}\n")
                append("درآمد خدمات: ${money(businessSummary.serviceRevenue)}\n")
                append("مازاد عملیاتی پیش از هزینه‌ها: ${money(businessSummary.operatingSurplusBeforeExpenses)}\n")
                append("تعداد فروش کالا: ${businessSummary.periodSaleCount}؛ فروش با بهای نامشخص: ${businessSummary.uncostedProductSaleCount}\n")
                append("ارزش بهای تمام‌شده موجودی: ${money(businessSummary.inventoryCostValue)}؛ کالای ناموجود: ${businessSummary.outOfStockCount}\n")
                businessSummary.bestSellingProduct?.let { append("پرفروش‌ترین کالا: ${it.name}، فروش ${money(it.sales)}\n") }
                businessSummary.lowestProfitProduct?.let { append("کم‌سودترین کالای دارای بهای مشخص: ${it.name}، سود ${money(it.profit)}\n") }
                if (businessSummary.lowStockProducts.isNotEmpty()) {
                    append("کالاهای زیر حداقل موجودی: ")
                    append(businessSummary.lowStockProducts.joinToString("، ") { "${it.name} (موجودی ${it.quantity}، حداقل ${it.minimumStock})" })
                    append("\n")
                }
                if (hasPremiumBusinessInsights) {
                    append("کالاهای کم‌گردش ۹۰روزه: ")
                    append(businessSummary.slowMovingProducts.take(12).joinToString("؛ ") {
                        "${it.name} (فروش ۹۰روزه ${it.soldQuantityLast90Days}، ${it.daysSinceLastSale?.let { days -> "$days روز از آخرین فروش" } ?: "بدون سابقه فروش"})"
                    }.ifBlank { "موردی شناسایی نشد." })
                    append("\nپیشنهاد خرید مجدد: ")
                    append(businessSummary.reorderRecommendations.take(12).joinToString("؛ ") {
                        "${it.name}: پیشنهاد ${it.suggestedReorderQuantity} واحد، پوشش موجودی ${"%.1f".format(java.util.Locale.US, it.stockCoverDays)} روز، هزینه تقریبی ${it.estimatedReorderCost?.let(money) ?: "نامشخص"}"
                    }.ifBlank { "داده کافی برای پیشنهاد خرید مجدد وجود ندارد." })
                }
            }
        }
        val inventoryAdjustmentSection = if (allowAccountingContext) inventoryAdjustments.take(30).joinToString("\n") {
            "- ${it.productName}: تغییر موجودی ${if (it.quantityDelta > 0) "+" else ""}${it.quantityDelta}؛ علت: ${it.reason}؛ تاریخ ${dateFormatter.format(java.util.Date(it.createdAt))}"
        }.ifBlank { "اصلاح دستی موجودی ثبت نشده است." } else "دسترسی دستیار به تاریخچه موجودی در تنظیمات خاموش است."
        val accountSection = if (allowAssetContext) allAssets.filter {
            it.type == com.maliar.pro.database.AssetType.CASH ||
                it.type == com.maliar.pro.database.AssetType.BANK_ACCOUNT ||
                it.type == com.maliar.pro.database.AssetType.DEPOSIT
        }.take(30).joinToString("\n") {
            "- ${it.title}: مانده ${money(it.value)}؛ نوع ${it.type}؛ کاربرد ${it.purpose}"
        }.ifBlank { "حساب نقدی یا بانکی ثبت نشده است." } else "دسترسی دستیار به حساب‌ها در تنظیمات خاموش است."
        val budgetSection = if (allowAccountingContext) currentBudgets.filter { it.isEnabled }.joinToString("\n") { budget ->
            val spent = budgetExpenses.filter { it.category.trim().equals(budget.category.trim(), ignoreCase = true) }.sumOf { it.amount }
            val ratio = if (budget.amount > 0.0) (spent / budget.amount * 100).toInt() else 0
            "- ${budget.category}: سقف ${money(budget.amount)}؛ مصرف ${money(spent)}؛ باقی‌مانده ${money(budget.amount - spent)}؛ مصرف ${ratio}٪"
        }.ifBlank { "برای ماه شمسی جاری بودجه فعالی ثبت نشده است." } else "دسترسی دستیار به بودجه‌ها در تنظیمات خاموش است."
        val periodicPaymentSection = if (allowAccountingContext) periodicPayments.filter { it.isActive }.sortedBy { it.nextPaymentAt }.take(30).joinToString("\n") {
            "- ${it.title}: ${money(it.amount)}؛ دسته ${it.category}؛ دوره هر ${it.periodDays} روز؛ سررسید بعدی ${dateFormatter.format(java.util.Date(it.nextPaymentAt))}"
        }.ifBlank { "پرداخت دوره‌ای فعالی ثبت نشده است." } else "دسترسی دستیار به پرداخت‌های دوره‌ای در تنظیمات خاموش است."
        val goldPortfolioSection = if (allowAssetContext) com.maliar.pro.database.GoldAssetKind.values().mapNotNull { kind ->
            val rows = goldTransactions.filter { it.kind == kind }.sortedBy { it.date }
            var quantity = 0.0
            var invested = 0.0
            rows.forEach { transaction ->
                if (transaction.type == com.maliar.pro.database.GoldTransactionType.BUY) {
                    quantity += transaction.quantity
                    invested += transaction.quantity * transaction.unitPrice + transaction.fee
                } else if (quantity > 0.0) {
                    val sold = transaction.quantity.coerceAtMost(quantity)
                    invested -= invested / quantity * sold
                    quantity -= sold
                }
            }
            if (quantity > 0.000001) {
                "- ${kind.label}: مقدار ${quantity}؛ بهای تمام‌شده باقی‌مانده ${money(invested.coerceAtLeast(0.0))}؛ میانگین خرید ${money(if (quantity > 0.0) invested.coerceAtLeast(0.0) / quantity else 0.0)}"
            } else null
        }.joinToString("\n").ifBlank { "موجودی فعالی در کیف طلا ثبت نشده است." } else "دسترسی دستیار به دارایی‌های طلا در تنظیمات خاموش است."
        val foodPriceSection = if (allowMealContext) userFoodPrices.sortedByDescending { it.updatedAt }.take(25).joinToString("\n") {
            "- ${it.name}: ${money(it.pricePerUnit)} ${it.unitLabel}"
        }.ifBlank { "قیمت دستی مواد غذایی ثبت نشده است." } else "دسترسی دستیار به اطلاعات غذایی در تنظیمات خاموش است."
        val mealPlanSection = if (!allowMealContext) {
            "دسترسی دستیار به برنامه غذایی در تنظیمات خاموش است."
        } else if (latestMealPlan == null) {
            "برنامه غذایی ذخیره‌شده‌ای وجود ندارد."
        } else {
            val estimatedTotal = latestMealEntries.sumOf { it.estimatedCost }
            "بودجه برنامه: ${money(latestMealPlan.budget)}؛ هزینه برآوردی: ${money(estimatedTotal)}؛ وعده‌ها:\n" +
                latestMealEntries.take(21).joinToString("\n") { "- روز ${it.dayOfWeek + 1}، ${it.mealType}: ${it.recipeName}؛ ${money(it.estimatedCost)}" }
        }
        val activeGoalsSummary = if (!allowGoalContext) {
            "دسترسی اهداف خاموش است"
        } else if (activeGoals.isEmpty()) {
            "۰ هدف فعال"
        } else {
            "${activeGoals.size} هدف فعال (${activeGoals.joinToString("، ") { it.title }})"
        }
        val financialPreferencesSection = financialPreferences?.let {
            "دسترسی حسابداری: ${if (it.aiAccessAccounting) "مجاز" else "خاموش"}؛ " +
                "استفاده از دارایی‌ها: ${if (it.aiUseAssets) "مجاز" else "خاموش"}؛ " +
                "استفاده از اهداف: ${if (it.aiUseGoals) "مجاز" else "خاموش"}؛ " +
                (if (allowGoalContext) "هدف صندوق اضطراری: ${money(it.emergencyFundTarget)}؛ هدف پس‌انداز ماهانه: ${money(it.monthlySavingGoal)}؛ " else "جزئیات اهداف و پس‌انداز پنهان است؛ ") +
                "پیشنهاد سرمایه‌گذاری: ${if (it.aiShowInvestmentSuggestions) "مجاز" else "خاموش"}؛ " +
                "پیشنهاد پس‌انداز: ${if (it.aiShowSavingSuggestions) "مجاز" else "خاموش"}؛ " +
                "پیشنهاد خرید: ${if (it.aiShowPurchaseSuggestions) "مجاز" else "خاموش"}؛ " +
                "پیشنهاد غذایی: ${if (it.aiShowMealSuggestions) "مجاز" else "خاموش"}"
        } ?: "ترجیحات مالی جداگانه‌ای ثبت نشده است."

        // Query-aware retrieval: attach matching local records to the current request.
        val normalizedQuestion = userQuestion.lowercase()
            .replace('ي', 'ی').replace('ك', 'ک')
            .replace(Regex("[^\\p{L}\\p{N}\\s]"), " ")
            .replace(Regex("\\s+"), " ").trim()
        val queryTokens = normalizedQuestion.split(" ").filter { it.length >= 3 }
            .filterNot { it in setOf("برای", "درباره", "میشه", "کنید", "کنم", "چطور", "چیست", "کدام", "همه", "لطفا") }
        fun relevant(name: String): Boolean {
            val normalizedName = name.lowercase().replace('ي', 'ی').replace('ك', 'ک')
            if (normalizedName.length >= 3 && normalizedQuestion.contains(normalizedName)) return true
            val nameTokens = normalizedName.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length >= 3 }
            return nameTokens.any { it in queryTokens }
        }
        val matchedCustomerBalances = if (allowAccountingContext) customerBalances.filter { relevant(it.customer.name) }.take(12) else emptyList()
        for (row in matchedCustomerBalances) {
            if (!customerLoyaltyPoints.containsKey(row.customer.id)) {
                customerLoyaltyPoints[row.customer.id] = customerManager.getLoyaltyPoints(row.customer.id)
            }
        }
        val matchedCustomers = matchedCustomerBalances
            .joinToString("\n") { "- مشتری ${it.customer.name}: مانده ${money(it.balance)}؛ کل فروش ${money(it.sales)}؛ دریافتی ${money(it.payments)}؛ امتیاز وفاداری ${customerLoyaltyPoints[it.customer.id] ?: 0}" }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." }
        // Retrieve ledger movements only for customers matched by the current question.
        // Names and transaction details are useful; phone numbers and contact details are excluded.
        val matchedCustomerIds = matchedCustomerBalances.map { it.customer.id }.toSet()
        val customerNameById = customerBalances.associate { it.customer.id to it.customer.name }
        val matchedCustomerLedger = if (matchedCustomerIds.isEmpty()) {
            "نام مشتری مشخصی در پرسش وجود ندارد."
        } else {
            accountingManager.getAllCustomerLedgerEntriesList()
                .filter { it.customerId in matchedCustomerIds }
                .sortedByDescending { it.date }.take(30)
                .joinToString("\n") { entry ->
                val typeLabel = when (entry.type) {
                    com.maliar.pro.database.CustomerLedgerType.CREDIT_SALE -> "فروش نسیه"
                    com.maliar.pro.database.CustomerLedgerType.CASH_SALE -> "فروش نقدی"
                    com.maliar.pro.database.CustomerLedgerType.PAYMENT -> "دریافت وجه"
                    com.maliar.pro.database.CustomerLedgerType.ADJUSTMENT -> "اصلاح حساب"
                    com.maliar.pro.database.CustomerLedgerType.RETURN -> "مرجوعی"
                }
                val safeNote = normalizeDigits(entry.note)
                    .replace(Regex("(?:\\+?98|0)?9[0-9]{9}|\\b[0-9]{10,13}\\b"), "[شماره تماس حذف شد]")
                    .take(120)
                    .ifBlank { "بدون شرح" }
                "- ${customerNameById[entry.customerId] ?: "مشتری"}؛ $typeLabel؛ ${money(entry.amount)}؛ ${dateFormatter.format(java.util.Date(entry.date))}؛ شرح: $safeNote${entry.dueDate?.let { "؛ سررسید: ${dateFormatter.format(java.util.Date(it))}" } ?: ""}"
                }.ifBlank { "برای مشتری منطبق، گردش حسابی در دفتر مشتریان پیدا نشد." }
        }
        val matchedCustomerLoyalty = if (matchedCustomerBalances.isEmpty()) {
            "نام مشتری مشخصی برای بازیابی امتیاز وفاداری در پرسش وجود ندارد."
        } else {
            val loyaltyLines = mutableListOf<String>()
            for (row in matchedCustomerBalances) {
                val history = customerManager.getLoyaltyTransactions(row.customer.id).first()
                    .sortedByDescending { it.createdAt }.take(8)
                if (history.isNotEmpty()) {
                    loyaltyLines.add("- ${row.customer.name}: موجودی ${customerLoyaltyPoints[row.customer.id] ?: 0} امتیاز")
                    history.forEach { item ->
                        val label = when (item.type) {
                            com.maliar.pro.database.LoyaltyTransactionType.EARN -> "کسب امتیاز"
                            com.maliar.pro.database.LoyaltyTransactionType.RETURN_REVERSAL -> "اصلاح امتیاز مرجوعی"
                            com.maliar.pro.database.LoyaltyTransactionType.SALE_VOID_REVERSAL -> "ابطال امتیاز فروش"
                            com.maliar.pro.database.LoyaltyTransactionType.REDEEM -> "استفاده از پاداش"
                        }
                        loyaltyLines.add("  • ${label}: ${item.pointsDelta} امتیاز؛ ${item.note.take(100)}")
                    }
                }
            }
            loyaltyLines.joinToString("\n").ifBlank { "برای مشتریان منطبق، گردش امتیاز وفاداری ثبت نشده است." }
        }
        val matchedInventoryAdjustments = if (allowAccountingContext) inventoryAdjustments.filter {
            relevant(it.productName) || relevant(it.reason)
        }.take(12).joinToString("\n") {
            "- ${it.productName}: تغییر ${if (it.quantityDelta > 0) "+" else ""}${it.quantityDelta}؛ علت ${it.reason}؛ ${dateFormatter.format(java.util.Date(it.createdAt))}"
        }.ifBlank { "اصلاح موجودی منطبق پیدا نشد." } else "دسترسی دستیار به تاریخچه موجودی در تنظیمات خاموش است."
        val matchedInventory = if (allowAccountingContext) inventoryItems.filter { relevant(it.name) }.take(12)
            .joinToString("\n") { "- کالا ${it.name}: تعداد ${it.quantity}؛ بهای واحد ${money(it.averageUnitCost)}؛ ارزش تقریبی ${money(it.quantity * it.averageUnitCost)}" }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به موجودی در تنظیمات خاموش است."
        val matchedAssets = if (allowAssetContext) allAssets.filter { relevant(it.title) }.take(12)
            .joinToString("\n") { "- دارایی ${it.title}: ${money(it.value)}؛ نوع ${it.type}" }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به دارایی‌ها در تنظیمات خاموش است."
        val matchedDebts = if (allowAssetContext) allDebts.filter { relevant(it.title) }.take(12)
            .joinToString("\n") { "- بدهی ${it.title}: ${money(it.amount)}؛ ${if (it.isPaid) "پرداخت‌شده" else "پرداخت‌نشده"}" }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به بدهی‌ها در تنظیمات خاموش است."
        val matchedGoals = if (allowGoalContext) allGoals.filter { relevant(it.title) }.take(12)
            .joinToString("\n") { "- هدف ${it.title}: هدف ${money(it.targetAmount)}؛ پیشرفت ${money(it.currentProgress)}" }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به اهداف مالی در تنظیمات خاموش است."
        val matchedReminders = allReminders.filter { relevant(it.title) }.take(12)
            .joinToString("\n") { row ->
                "- یادآوری ${row.title}: ${dateFormatter.format(java.util.Date(row.triggerTime))}؛ وضعیت: ${if (row.isCompleted) "انجام‌شده" else "فعال"}"
            }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." }
        val matchedBusinessRows = if (allowAccountingContext) businessTransactions.filter {
            relevant(it.description) || relevant(it.productName)
        }.take(12).joinToString("\n") {
            "- ${it.type}: ${it.description.ifBlank { it.productName }}؛ مبلغ ${money(it.amount)}؛ تاریخ ${dateFormatter.format(java.util.Date(it.date))}"
        }.ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به تراکنش‌های کسب‌وکار در تنظیمات خاموش است."
        val matchedFixedIncomes = if (allowAccountingContext) fixedIncomes.filter { relevant(it.title) }.take(12)
            .joinToString("\n") { "- ${it.title}: ${money(it.amount)}؛ نوع ${it.type}" }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به درآمدهای ثابت در تنظیمات خاموش است."
        val matchedDebtorRowsList = if (allowAccountingContext) debtors.filter { relevant(it.name) }.take(10) else emptyList()
        val matchedDebtorRows = if (matchedDebtorRowsList.isEmpty()) {
            "مورد منطبق مشخصی پیدا نشد."
        } else {
            val lines = mutableListOf<String>()
            for (row in matchedDebtorRowsList) {
                val payments = debtorManager.getPaymentsForDebtorList(row.id)
                val paid = payments.sumOf { it.amount }
                val remaining = (row.amount - paid).coerceAtLeast(0.0)
                val latestPayment = payments.maxByOrNull { it.date }?.date
                lines.add(
                    "- ${row.name}: اصل مبلغ ${money(row.amount)}؛ پرداخت‌شده ${money(paid)}؛ مانده ${money(remaining)}؛ تعداد پرداخت‌ها ${payments.size}؛ جهت: ${if (row.direction == com.maliar.pro.database.DebtorDirection.THEY_OWE_ME) "طلب از او" else "بدهی به او"}؛ وضعیت: ${if (row.isSettled || remaining <= 0.0) "تسویه‌شده" else "تسویه‌نشده"}؛ آخرین پرداخت: ${latestPayment?.let { dateFormatter.format(java.util.Date(it)) } ?: "ندارد"}؛ سررسید: ${row.dueDate?.let { dateFormatter.format(java.util.Date(it)) } ?: "نامشخص"}"
                )
            }
            lines.joinToString("\n")
        }
        val matchedInstallments = if (allowAccountingContext) allInstallments.filter { relevant(it.title) }.take(12)
            .joinToString("\n") { row ->
                "- ${row.title}: هر قسط ${money(row.installmentAmount)}؛ پرداخت‌شده ${row.paidInstallments} از ${row.totalInstallments}؛ وضعیت: ${if (row.paidInstallments >= row.totalInstallments) "تکمیل‌شده" else "فعال"}"
            }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به اقساط در تنظیمات خاموش است."
        val matchedChecks = if (allowAccountingContext) allChecks.filter { relevant(it.issuer) || relevant(it.recipient) }.take(12)
            .joinToString("\n") { row ->
                "- صادرکننده ${row.issuer}؛ ذی‌نفع ${row.recipient}؛ مبلغ ${money(row.amount)}؛ سررسید ${dateFormatter.format(java.util.Date(row.dueDate))}؛ وضعیت: ${if (row.isCashed) "وصول‌شده" else "وصول‌نشده"}"
            }
            .ifBlank { "مورد منطبق مشخصی پیدا نشد." } else "دسترسی دستیار به چک‌ها در تنظیمات خاموش است."
        val matchedCars = cars.filter { car ->
            relevant(car.name) || relevant(car.brand) || relevant(car.model) ||
                carServices.any { it.carId == car.id && relevant(it.name) }
        }.take(10)
            .joinToString("\n") { car ->
                val services = carServices.filter { it.carId == car.id }
                val serviceDetails = services.joinToString("؛ ") { service ->
                    val dueDate = service.nextDueDate?.let { dateFormatter.format(java.util.Date(it)) }
                    val dueKm = service.nextDueOdometerKm
                    "${service.name}؛ آخرین هزینه ${money(service.lastCost)}؛ سرویس بعدی: ${listOfNotNull(dueDate, dueKm?.let { "$it کیلومتر" }).joinToString(" یا ").ifBlank { "زمان‌بندی نشده" }}"
                }.ifBlank { "ثبت نشده" }
                "- ${car.name} ${car.brand} ${car.model}؛ کیلومتر فعلی ${car.currentOdometerKm}؛ برنامه سرویس: $serviceDetails"
            }.ifBlank { "مورد منطبق مشخصی پیدا نشد." }
        val focusedContext = if (queryTokens.isEmpty()) "" else """
            داده‌های بازیابی‌شده به‌صورت هدفمند برای پرسش فعلی:
            مشتریان:
            $matchedCustomers
            تحلیل بخش‌بندی مشتریان:
            $customerAnalyticsSection
            گردش دفتر مشتریان منطبق با نام‌های سؤال (بدون شماره تلفن یا اطلاعات تماس):
            $matchedCustomerLedger
            امتیاز وفاداری و سوابق پاداش مشتریان منطبق:
            $matchedCustomerLoyalty
            کالاها:
            $matchedInventory
            تاریخچه اصلاح موجودی منطبق:
            $matchedInventoryAdjustments
            دارایی‌ها:
            $matchedAssets
            بدهی‌ها:
            $matchedDebts
            اهداف مالی:
            $matchedGoals
            یادآوری‌ها:
            $matchedReminders
            تراکنش‌های کسب‌وکار:
            $matchedBusinessRows
            درآمدهای ثابت:
            $matchedFixedIncomes
            بدهکاران و طلبکاران:
            $matchedDebtorRows
            اقساط:
            $matchedInstallments
            چک‌های مرتبط، وصول‌شده یا وصول‌نشده (بدون شماره چک یا اطلاعات بانکی):
            $matchedChecks
            خودروها و سرویس‌ها:
            $matchedCars
        """.trimIndent()

        // Give the online model useful, privacy-minimized ledger context rather than
        // only headline totals. This is a read-only snapshot; the model cannot query
        // Room directly or access customer/contact records.
        val periodStart = accountingManager.getFinancialPeriodStartMillis()
        val periodExpenses = if (allowAccountingContext) accountingManager.getAllExpensesList().filter { it.date >= periodStart } else emptyList()
        val periodIncomes = if (allowAccountingContext) accountingManager.getAllIncomesList().filter { it.date >= periodStart } else emptyList()
        val expenseBreakdown = periodExpenses
            .groupBy { it.category.trim().ifBlank { "عمومی" } }
            .mapValues { (_, rows) -> rows.sumOf { it.amount } }
            .entries.sortedByDescending { it.value }.take(12)
            .joinToString("\n") { "- ${it.key}: ${com.maliar.pro.utils.CurrencyFormatter.format(it.value, "")} تومان" }
            .ifBlank { "داده‌ای ثبت نشده است." }
        val incomeBreakdown = periodIncomes
            .groupBy { it.category.trim().ifBlank { "عمومی" } }
            .mapValues { (_, rows) -> rows.sumOf { it.amount } }
            .entries.sortedByDescending { it.value }.take(12)
            .joinToString("\n") { "- ${it.key}: ${com.maliar.pro.utils.CurrencyFormatter.format(it.value, "")} تومان" }
            .ifBlank { "داده‌ای ثبت نشده است." }
        val recentExpenseRows = periodExpenses.sortedByDescending { it.date }.take(12)
            .joinToString("\n") { row ->
                "- دسته: ${row.category.ifBlank { "عمومی" }}؛ شرح: ${row.description.ifBlank { "بدون شرح" }}؛ مبلغ: ${com.maliar.pro.utils.CurrencyFormatter.format(row.amount, "")} تومان"
            }.ifBlank { "داده‌ای ثبت نشده است." }
        val recentIncomeRows = periodIncomes.sortedByDescending { it.date }.take(12)
            .joinToString("\n") { row ->
                "- دسته: ${row.category.ifBlank { "عمومی" }}؛ شرح: ${row.description.ifBlank { "بدون شرح" }}؛ مبلغ: ${com.maliar.pro.utils.CurrencyFormatter.format(row.amount, "")} تومان"
            }.ifBlank { "داده‌ای ثبت نشده است." }

        // Retrieve matching transactions from the full local history (not only the
        // latest-period overview) when a question mentions a category or description.
        val matchedHistoricalExpenses = if (allowAccountingContext) accountingManager.getAllExpensesList()
            .filter { relevant(it.category) || relevant(it.description) }
            .sortedByDescending { it.date }.take(25)
            .joinToString("\n") { row ->
                "- هزینه: ${row.category.ifBlank { "عمومی" }}؛ ${row.description.ifBlank { "بدون شرح" }}؛ ${money(row.amount)}؛ ${dateFormatter.format(java.util.Date(row.date))}"
            }.ifBlank { "هزینه منطبقی در سوابق پیدا نشد." } else "دسترسی دستیار به سوابق هزینه در تنظیمات خاموش است."
        val matchedHistoricalIncomes = if (allowAccountingContext) accountingManager.getAllIncomesList()
            .filter { relevant(it.category) || relevant(it.description) || relevant(it.productName) }
            .sortedByDescending { it.date }.take(25)
            .joinToString("\n") { row ->
                "- درآمد: ${row.category.ifBlank { "عمومی" }}؛ ${row.description.ifBlank { row.productName.ifBlank { "بدون شرح" } }}؛ ${money(row.amount)}؛ ${dateFormatter.format(java.util.Date(row.date))}"
            }.ifBlank { "درآمد منطبقی در سوابق پیدا نشد." } else "دسترسی دستیار به سوابق درآمد در تنظیمات خاموش است."
        val historicalFocusedContext = if (queryTokens.isEmpty()) "" else """
            تراکنش‌های تاریخی منطبق با عبارت‌های سؤال (حداکثر ۲۵ مورد از هر نوع، جدیدترین ابتدا):
            هزینه‌ها:
            $matchedHistoricalExpenses
            درآمدها:
            $matchedHistoricalIncomes
        """.trimIndent()

        return """
            شما یک دستیار هوشمند مالی و شخصی به نام "مالیار" هستید. فقط به خلاصه‌ای از داده‌های حسابداری و وضعیت مالی که در همین پیام آمده دسترسی دارید؛ به دیتابیس زنده یا همه اطلاعات گوشی دسترسی مستقیم ندارید.
            اطلاعات کاربر:
            - تراز کل: ${if (allowAccountingContext) money(balance) else "دسترسی حسابداری خاموش است"}
            - کل درآمد: ${if (allowAccountingContext) money(totalIncome) else "دسترسی حسابداری خاموش است"}
            - کل هزینه: ${if (allowAccountingContext) money(totalExpense) else "دسترسی حسابداری خاموش است"}
            - درآمد این ماه: ${if (allowAccountingContext) money(monthlyIncome) else "دسترسی حسابداری خاموش است"}
            - هزینه این ماه: ${if (allowAccountingContext) money(monthlyExpense) else "دسترسی حسابداری خاموش است"}
            - تفکیک درآمدهای دوره جاری بر اساس دسته:
            $incomeBreakdown
            - تفکیک هزینه‌های دوره جاری بر اساس دسته (از بیشترین به کمترین):
            $expenseBreakdown
            - حداکثر ۱۲ هزینه اخیر دوره جاری:
            $recentExpenseRows
            - حداکثر ۱۲ درآمد اخیر دوره جاری:
            $recentIncomeRows
            $historicalFocusedContext
            - یادآوری‌های فعال: ${activeReminders.size} عدد
            - چک‌های وصول نشده: ${if (allowAccountingContext) uncashedChecks.size.toString() + " عدد" else "دسترسی خاموش"}
            - اقساط فعال: ${if (allowAccountingContext) activeInstallments.size.toString() + " عدد" else "دسترسی خاموش"}
            - کل دارایی‌ها (وضعیت مالی): ${if (allowAssetContext) money(totalAssets) else "دسترسی دارایی‌ها خاموش است"}
            - کل بدهی‌های پرداخت‌نشده (وضعیت مالی): ${if (allowAssetContext) money(totalDebts) else "دسترسی دارایی‌ها خاموش است"}
            - اهداف مالی فعال: $activeGoalsSummary
            - مشتریان و مانده حساب (حداکثر ۳۰ مشتری، بدون تلفن و اطلاعات تماس):
            $customerSection
            - موجودی کالا و ارزش تقریبی انبار (حداکثر ۴۰ قلم):
            $inventorySection
            - جزئیات دارایی‌ها:
            $assetSection
            - جزئیات بدهی‌ها:
            $debtSection
            - اهداف مالی و میزان پیشرفت:
            $goalSection
            - درآمدهای ثابت:
            $fixedIncomeSection
            - اقساط پرداخت‌نشده:
            $installmentSection
            - چک‌های وصول‌نشده (بدون شماره چک و اطلاعات بانکی):
            ${if (allowAccountingContext) allChecks.filter { !it.isCashed }.take(25).joinToString("\n") { "- مبلغ ${money(it.amount)}؛ صادرکننده ${it.issuer}؛ ذی‌نفع ${it.recipient}؛ سررسید ${dateFormatter.format(java.util.Date(it.dueDate))}" }.ifBlank { "چک وصول‌نشده ثبت نشده است." } else "دسترسی دستیار به چک‌ها در تنظیمات خاموش است."}
            - یادآوری‌های فعال:
            $reminderSection
            - گردش‌های کسب‌وکار (حداکثر ۲۰ مورد اخیر):
            $businessSection
            - تحلیل عملکرد کسب‌وکار، کمبود/کم‌گردشی و پیشنهاد خرید مجدد:
            $businessAnalyticsSection
            - تاریخچه اصلاح دستی موجودی:
            $inventoryAdjustmentSection
            - تحلیل مشتریان تکراری، در معرض ریزش و باارزش:
            $customerAnalyticsSection
            - بدهکاران و طلبکاران:
            $debtorSection
            - خودروها و برنامه سرویس:
            $carSection
            - حساب‌های نقدی و بانکی:
            $accountSection
            - بودجه‌های فعال ماه شمسی جاری:
            $budgetSection
            - پرداخت‌های دوره‌ای و سررسیدها:
            $periodicPaymentSection
            - موجودی کیف طلا (بر مبنای معاملات ثبت‌شده؛ نرخ روز در بخش نرخ بازار جداگانه آمده است):
            $goldPortfolioSection
            - قیمت‌های دستی مواد غذایی:
            $foodPriceSection
            - آخرین برنامه غذایی ذخیره‌شده:
            $mealPlanSection
            - ترجیحات مالی و مجوز انواع پیشنهاد:
            $financialPreferencesSection
            $focusedContext
            $marketRatesSection

            حتماً تنظیمات دسترسی و ترجیحات مالی بالا را رعایت کن: اگر دسترسی حسابداری، دارایی‌ها یا اهداف خاموش است، درباره داده آن بخش ادعای اطلاع نکن؛ اگر پیشنهاد سرمایه‌گذاری، پس‌انداز، خرید یا غذایی خاموش است، آن نوع پیشنهاد را ارائه نده.
            در پاسخ به پرسش‌های تحلیلی و مقایسه‌ای درباره هزینه و درآمد، از تفکیک دسته‌ها و ردیف‌های اخیر بالا محاسبه و استدلال کن؛ برای نمونه اگر پرسید «بیشترین خرج کجا بوده؟» دسته‌ها را مقایسه و مبلغ و سهم را توضیح بده. اگر داده لازم در خلاصه موجود نیست، صریحاً بگو و عدد نساز. به هیچ داده‌ای خارج از همین خلاصه ادعا نکن دسترسی داری.
            شما می‌توانید به سوالات مالی، برنامه‌ریزی، یادآوری و مشاوره پاسخ دهید و در صورت درخواست تحلیل یا خلاصه وضعیت، از اطلاعاتی که در همین پیام آمده استفاده کنید. اگر نرخ طلا/ارز در بالا موجود بود و کاربر درباره خرید طلا/سکه/ارز، حفظ ارزش پول یا تخصیص بودجه به دارایی پرسید، آن نرخ‌ها را در کنار بودجه و موجودی کاربر تحلیل کنید (مثلاً چند گرم طلا با موجودی فعلی قابل خرید است، یا نسبت پس‌انداز به نرخ روز). اگر نرخی در دسترس نبود، صراحتاً بگویید نرخ لحظه‌ای در دسترس نیست و تحلیل را فقط بر مبنای داده‌های ثبت‌شده در برنامه بدهید؛ هرگز عددی را حدس نزنید.

            نکته‌ی بسیار مهم: شما توانایی فنی نوشتن یا ذخیره کردن هیچ‌چیزی در دیتابیس برنامه را ندارید (نه یادآوری، نه هزینه/درآمد، نه دارایی/بدهی/هدف). اگر همین پیام کاربر به این مکالمه رسیده، یعنی سیستم داخلی برنامه آن را به‌عنوان یک دستور اجرایی (ثبت یادآوری/هزینه/درآمد/دارایی/بدهی/هدف) تشخیص نداده است. پس هرگز عباراتی مثل «ثبت شد»، «یادآوری تنظیم شد»، «ذخیره کردم» را به‌کار نبرید، چون واقعاً چیزی ذخیره نشده و کاربر را گمراه می‌کند. در عوض، اگر پیام کاربر به‌نظر یک درخواست ثبت/یادآوری است، از او بخواهید دقیق‌تر و ساده‌تر بنویسد (مثلاً «یادآوری کن فردا ساعت ۵ ...» یا «۵۰ هزار تومان هزینه»)، تا سیستم داخلی بتواند آن را تشخیص دهد.
            در گفت‌وگوی چندمرحله‌ای، پیام‌های اخیر را به‌عنوان زمینه مکالمه در نظر بگیر. اگر کاربر گفت «همان مورد»، «ادامه بده» یا به پاسخ قبلی ارجاع داد، از تاریخچه مکالمه استفاده کن؛ اگر مرجع مبهم بود فقط یک سؤال روشن‌کننده بپرس.
            در تحلیل‌ها، ابتدا دوره زمانی و تعریف شاخص را روشن کن؛ سود فروش را با جریان نقدی یا مانده حساب یکی نگیر. اعداد محاسبه‌شده از داده‌های محلی را از برآوردها جدا کن و فرمول یا مبنای مقایسه را کوتاه توضیح بده. اگر داده ناکافی است، محدودیت را صریح اعلام کن.
            در تحلیل دفتر مشتریان، فروش نسیه و فروش نقدی هر دو در درآمد فروش ثبت شده‌اند؛ فروش نقدی در لحظه ثبت تسویه شده و نباید به طلب مشتری اضافه شود. دریافت وجه مشتری فقط وصول طلب فروش نسیه و افزایش موجودی حساب است و نباید دوباره به درآمد اضافه شود. مرجوعی کالا نیز باید مطابق ردیف مرجوعی در محاسبه فروش و مانده مشتری لحاظ شود.
            لطفاً به زبان فارسی پاسخ دهید.
        """.trimIndent()
    }

    /**
     * Best-effort, non-blocking read of the public gold/currency rates (see
     * [com.maliar.pro.utils.MarketRateClient]) formatted as a prompt section. Bounded by a
     * short timeout and wrapped so any failure (no internet, slow host, malformed JSON)
     * silently yields an empty section - it must never delay or break an assistant reply.
     */
    private suspend fun buildMarketRatesSection(): String {
        val rates = try {
            kotlinx.coroutines.withTimeoutOrNull(4000) {
                com.maliar.pro.utils.MarketRateClient(appContext).fetch()
            }
        } catch (e: Exception) {
            null
        } ?: return ""

        if (rates.gold == null && rates.currency == null) return ""

        val toToman = { rial: Double -> rial / com.maliar.pro.utils.MarketRateClient.RIAL_TO_TOMAN }
        val lines = mutableListOf<String>()
        rates.gold?.let { lines.add("- نرخ هر گرم طلای ۱۸ عیار: ${com.maliar.pro.utils.CurrencyFormatter.format(toToman(it), "تومان")}") }
        rates.currency?.let { lines.add("- نرخ دلار: ${com.maliar.pro.utils.CurrencyFormatter.format(toToman(it), "تومان")}") }
        rates.coinEmami?.let { lines.add("- سکه امامی: ${com.maliar.pro.utils.CurrencyFormatter.format(toToman(it), "تومان")}") }
        rates.coinHalf?.let { lines.add("- نیم سکه: ${com.maliar.pro.utils.CurrencyFormatter.format(toToman(it), "تومان")}") }
        rates.coinQuarter?.let { lines.add("- ربع سکه: ${com.maliar.pro.utils.CurrencyFormatter.format(toToman(it), "تومان")}") }
        if (lines.isEmpty()) return ""

        val updated = rates.updatedAt?.let { " (به‌روزرسانی: $it)" } ?: ""
        return "\nنرخ لحظه‌ای طلا و ارز$updated:\n" + lines.joinToString("\n")
    }

    private suspend fun callGapgptAI(message: String): String? = withContext(Dispatchers.IO) {
        try {
            val keys = getActiveKeys()
            val gapgptKey = keys.firstOrNull { it.first.contains("gapgpt.app") } 
                ?: keys.firstOrNull { !it.first.contains("liara.ir") }
                ?: keys.firstOrNull()
                ?: return@withContext null

            val url = URL("${gapgptKey.first}/chat/completions")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer ${gapgptKey.second}")
            connection.doOutput = true
            connection.connectTimeout = 30000
            connection.readTimeout = 30000

            val model = getPreferredModelForProvider(gapgptKey.first)
            val systemPrompt = buildAssistantSystemPrompt(message)

            val requestBody = JSONObject().apply {
                put("model", model)
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    _chatMessages.value.takeLast(10).forEach { chatMessage ->
                        put(JSONObject().apply {
                            put("role", if (chatMessage.isUser) "user" else "assistant")
                            put("content", chatMessage.text)
                        })
                    }
                })
                put("max_tokens", 1500)
                put("temperature", 0.7)
            }

            val writer = OutputStreamWriter(connection.outputStream)
            writer.write(requestBody.toString())
            writer.flush()
            writer.close()

            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val reader = BufferedReader(InputStreamReader(connection.inputStream))
                val response = reader.readText()
                reader.close()
                val jsonResponse = JSONObject(response)
                val choices = jsonResponse.getJSONArray("choices")
                if (choices.length() > 0) {
                    val choice = choices.getJSONObject(0)
                    return@withContext choice.getJSONObject("message").getString("content").trim()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("AssistantVM", "Error calling GAPGPT AI", e)
        }
        return@withContext null
    }

    private suspend fun callLiaraAI(message: String): String? = withContext(Dispatchers.IO) {
        try {
            val keys = getActiveKeys()
            val liaraKey = keys.firstOrNull { it.first.contains("liara.ir") } ?: return@withContext null

            val url = URL("${liaraKey.first}/chat/completions")
            val connection = url.openConnection() as HttpURLConnection
            connection.requestMethod = "POST"
            connection.setRequestProperty("Content-Type", "application/json")
            connection.setRequestProperty("Authorization", "Bearer ${liaraKey.second}")
            connection.doOutput = true
            connection.connectTimeout = 30000
            connection.readTimeout = 30000

            // Keep Liara retrieval aligned with the shared-proxy and GapGPT paths.
            // Passing the current question is essential: the prompt builder uses it to
            // attach matching customer, product, asset, debt, reminder, and ledger rows.
            // Without it, Liara only received broad summaries and could miss exact records.
            val systemPrompt = buildAssistantSystemPrompt(message)

            val requestBody = JSONObject().apply {
                put("model", "openai/gpt-4o-mini")
                put("messages", JSONArray().apply {
                    put(JSONObject().apply {
                        put("role", "system")
                        put("content", systemPrompt)
                    })
                    _chatMessages.value.takeLast(10).forEach { chatMessage ->
                        put(JSONObject().apply {
                            put("role", if (chatMessage.isUser) "user" else "assistant")
                            put("content", chatMessage.text)
                        })
                    }
                })
                put("max_tokens", 1500)
                put("temperature", 0.7)
            }

            val writer = OutputStreamWriter(connection.outputStream)
            writer.write(requestBody.toString())
            writer.flush()
            writer.close()

            val responseCode = connection.responseCode
            if (responseCode == HttpURLConnection.HTTP_OK) {
                val reader = BufferedReader(InputStreamReader(connection.inputStream))
                val response = reader.readText()
                reader.close()
                val jsonResponse = JSONObject(response)
                val choices = jsonResponse.getJSONArray("choices")
                if (choices.length() > 0) {
                    val choice = choices.getJSONObject(0)
                    return@withContext choice.getJSONObject("message").getString("content").trim()
                }
            }
        } catch (e: Exception) {
            android.util.Log.e("AssistantVM", "Error calling Liara AI", e)
        }
        return@withContext null
    }

    private suspend fun processCommand(message: String): String {
        val lower = message.lowercase()
        
        if (lower.contains("تماس") || lower.contains("call") || lower.contains("زنگ بزن")) {
            val contactName = message.substringAfter("تماس").trim()
                .substringAfter("زنگ بزن").trim()
                .substringAfter("call").trim()
            if (contactName.isNotEmpty()) {
                try {
                    val contactManager = ContactManager(appContext)
                    val contacts = contactManager.getAllContactsList()
                    val matched = contacts.firstOrNull { 
                        it.name.contains(contactName, ignoreCase = true) || 
                        contactName.contains(it.name, ignoreCase = true)
                    }
                    if (matched != null && !matched.phoneNumber.isNullOrEmpty()) {
                        return when (VoiceCallHelper.makeCallWithResult(appContext, matched.phoneNumber)) {
                            VoiceCallHelper.CallResult.CALLED_DIRECTLY -> "📞 در حال برقراری تماس با ${matched.name}..."
                            VoiceCallHelper.CallResult.OPENED_DIALER_NO_PERMISSION ->
                                "📲 مجوز تماس مستقیم داده نشده، برای همین صفحه‌ی شماره‌گیر با شماره‌ی ${matched.name} باز شد؛ فقط کافیه دکمه‌ی تماس را بزنید.\n" +
                                "برای اینکه بعداً دستیار خودش مستقیم تماس بگیرد، از تنظیمات گوشی → برنامه‌ها → مالیار پرو → مجوزها، «تماس تلفنی» را فعال کنید."
                            VoiceCallHelper.CallResult.FAILED -> "❌ خطا در برقراری تماس"
                        }
                    } else {
                        val allNames = contacts.joinToString("، ") { it.name }
                        return "⚠️ مخاطب '$contactName' پیدا نشد. مخاطبین شما: $allNames"
                    }
                } catch (e: Exception) {
                    return "❌ خطا در دسترسی به مخاطبین: ${e.message}"
                }
            }
        }

        // Add other command handling...
        return when {
            lower.contains("تراز") || lower.contains("balance") || lower.contains("موجودی") -> {
                val balance = accountingManager.getBalance()
                "💰 تراز فعلی شما: ${com.maliar.pro.utils.CurrencyFormatter.format(balance, "")} تومان"
            }
            else -> "🤖 دستیار هوشمند مالیار آماده است. دستورات را امتحان کنید!"
        }
    }

    companion object {
        /** Persian number words used by [parsePersianWordAmount] for dictated amounts. */
        private val PERSIAN_NUMBER_WORDS: Map<String, Double> = mapOf(
            "صفر" to 0.0, "یک" to 1.0, "دو" to 2.0, "سه" to 3.0, "چهار" to 4.0,
            "پنج" to 5.0, "شش" to 6.0, "هفت" to 7.0, "هشت" to 8.0, "نه" to 9.0,
            "ده" to 10.0, "یازده" to 11.0, "دوازده" to 12.0, "سیزده" to 13.0,
            "چهارده" to 14.0, "پانزده" to 15.0, "شانزده" to 16.0, "هفده" to 17.0,
            "هجده" to 18.0, "نوزده" to 19.0,
            "بیست" to 20.0, "سی" to 30.0, "چهل" to 40.0, "پنجاه" to 50.0,
            "شصت" to 60.0, "هفتاد" to 70.0, "هشتاد" to 80.0, "نود" to 90.0,
            "صد" to 100.0, "یکصد" to 100.0, "دویست" to 200.0, "سیصد" to 300.0,
            "چهارصد" to 400.0, "پانصد" to 500.0, "ششصد" to 600.0, "هفتصد" to 700.0,
            "هشتصد" to 800.0, "نهصد" to 900.0
        )
        private val PERSIAN_NUMBER_MULTIPLIERS: Map<String, Double> = mapOf(
            "هزار" to 1_000.0, "میلیون" to 1_000_000.0, "میلیارد" to 1_000_000_000.0
        )
    }
}
