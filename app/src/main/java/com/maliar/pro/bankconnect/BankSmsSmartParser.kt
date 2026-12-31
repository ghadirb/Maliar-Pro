package com.maliar.pro.bankconnect

import com.maliar.pro.database.BankSmsPersonalTemplate
import com.maliar.pro.sms.BankSmsDateParser
import java.text.NumberFormat
import java.util.Locale

data class SmartBankSmsResult(
    val bankId: String,
    val bankName: String,
    val sender: String,
    val accountIdentifier: String?,
    val maskedAccount: String?,
    val maskedCard: String?,
    val amount: Long,
    val amountUnit: String,
    val currencyCode: String,
    val direction: String,
    val transactionType: String,
    val balance: Long?,
    val timestamp: Long,
    val timestampFromMessage: Boolean,
    val confidence: Int,
    val source: String
) {
    fun amountLabel(): String = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(amount) + " " + unitLabel(amountUnit)
    fun balanceLabel(): String = balance?.let { NumberFormat.getNumberInstance(Locale("fa", "IR")).format(it) + " " + unitLabel(amountUnit) }
        ?: "در پیامک موجود نیست"

    private fun unitLabel(unit: String): String = when (unit) {
        "RIAL" -> "ریال"
        "TOMAN" -> "تومان"
        else -> "واحد نامشخص"
    }
}

object BankSmsSmartParser {
    private val otpWords = listOf("رمز پویا", "رمز یکبار", "کد تایید", "کد تأیید", "رمز دوم", "رمز یک‌بار")
    private val serviceWords = listOf("آبونمان", "بسته اینترنت", "شارژ سیم", "شارژ اینترنت", "تمدید بسته")
    private val genericAmount = Regex("""(?:مبلغ|واریز|برداشت|خرید|پرداخت|کارمزد|کسر)\s*[:：]?\s*([0-9][0-9,٬،.]*)""")
    private val signedAmount = Regex("""(?m)^\s*([+-])\s*([0-9][0-9,٬،.]*)\s*$""")
    private val accountPatterns = listOf(
        Regex("""(?:شماره\s*حساب|حساب|شبا)\s*[:：]?\s*([0-9][0-9 -]{7,25})""")
    )
    private val cardPatterns = listOf(
        Regex("""(?:شماره\s*کارت|کارت)\s*[:：]?\s*([0-9][0-9 -]{7,25}|\*{2,}[0-9]{4})""")
    )
    private val balancePattern = Regex("""(?:مانده|موجودی)\s*[:：]?\s*([0-9][0-9,٬،.]*)""")

    fun parse(
        bank: IranianBank,
        sender: String?,
        body: String?,
        receivedAt: Long,
        templates: List<BankSmsPersonalTemplate> = emptyList()
    ): SmartBankSmsResult? {
        val raw = body?.trim().orEmpty()
        if (raw.isEmpty() || raw.length > 12_000) return null
        val normalized = normalizeDigits(raw).replace('ي', 'ی').replace('ك', 'ک')
        val compact = normalized.lowercase()
        if (otpWords.any { compact.contains(it) } || serviceWords.any { compact.contains(it) }) return null

        val senderText = sender.orEmpty().trim().take(120)
        val senderKey = IranianBankDirectory.normalize(senderText)
        val template = templates.firstOrNull {
            it.enabled && it.bankId == bank.id && it.senderKey.isNotBlank() && it.senderKey == senderKey
        } ?: templates.singleOrNull { it.enabled && it.bankId == bank.id && it.senderKey.isBlank() }

        val templateAmount = template?.amountMarker?.takeIf { it.isNotBlank() }
            ?.let { extractNumberAfterMarker(normalized, it) }
        val signed = signedAmount.find(normalized)
        val generic = genericAmount.find(normalized)
        val amount = templateAmount
            ?: signed?.groupValues?.getOrNull(2)?.filter { it.isDigit() }?.toLongOrNull()
            ?: generic?.groupValues?.getOrNull(1)?.filter { it.isDigit() }?.toLongOrNull()
            ?: return null
        if (amount <= 0L) return null

        val incomingWords = template?.incomingMarkers?.split('|')?.filter { it.isNotBlank() }
            ?: listOf("واریز", "دریافت", "وصول", "بستانکار", "به حساب شما نشست")
        val outgoingWords = template?.outgoingMarkers?.split('|')?.filter { it.isNotBlank() }
            ?: listOf("برداشت", "خرید", "پرداخت", "کارمزد", "کسر", "بدهکار", "از حساب شما")
        val hasIncoming = incomingWords.any { compact.contains(normalizeDigits(it).lowercase()) }
        val hasOutgoing = outgoingWords.any { compact.contains(normalizeDigits(it).lowercase()) }
        val direction = when {
            signed != null && signed.groupValues[1] == "+" && !hasOutgoing -> "INCOME"
            signed != null && signed.groupValues[1] == "-" && !hasIncoming -> "EXPENSE"
            hasIncoming && !hasOutgoing -> "INCOME"
            hasOutgoing && !hasIncoming -> "EXPENSE"
            else -> return null
        }

        val amountUnit = when {
            compact.contains("تومان") || compact.contains("تومن") -> "TOMAN"
            compact.contains("ریال") -> "RIAL"
            template?.amountUnit == "RIAL" -> "RIAL"
            template?.amountUnit == "TOMAN" -> "TOMAN"
            else -> "UNKNOWN"
        }
        val accountMarker = template?.accountMarker?.takeIf { it.isNotBlank() }
        val accountText = if (accountMarker != null) extractTextAfterMarker(normalized, accountMarker) else
            accountPatterns.firstNotNullOfOrNull { it.find(normalized)?.groupValues?.getOrNull(1) }
        val accountDigits = accountText?.filter { it.isDigit() }.orEmpty()
        val accountMarkerKey = accountMarker?.let { IranianBankDirectory.normalize(it) }.orEmpty()
        val explicitAccountLabel = accountMarker == null || accountMarkerKey.contains("حساب") || accountMarkerKey.contains("شبا")
        // Card PANs are not account identities: one bank account can have several cards.
        val stableAccount = accountDigits.takeIf {
            explicitAccountLabel && it.length >= 8 && accountText?.contains('*') != true
        }
        val maskedAccount = if (stableAccount != null) "••••" + stableAccount.takeLast(4) else null
        val cardText = cardPatterns.firstNotNullOfOrNull { it.find(normalized)?.groupValues?.getOrNull(1) }
        val cardDigits = cardText?.filter { it.isDigit() }.orEmpty()
        val maskedCard = cardDigits.takeIf { it.isNotEmpty() }?.let { "••••" + it.takeLast(4) }

        val balanceMarker = template?.balanceMarker?.takeIf { it.isNotBlank() }
        val balance = if (balanceMarker != null) extractNumberAfterMarker(normalized, balanceMarker)
            else balancePattern.find(normalized)?.groupValues?.getOrNull(1)?.filter { it.isDigit() }?.toLongOrNull()
        val date = parseDate(normalized, receivedAt)
        val type = when {
            compact.contains("کارمزد") -> "کارمزد"
            compact.contains("خرید") -> "خرید"
            compact.contains("پرداخت") -> "پرداخت"
            compact.contains("انتقال") -> "انتقال"
            direction == "INCOME" -> "واریز"
            else -> "برداشت"
        }
        var confidence = 45
        if (templateAmount != null) confidence += 20 else if (generic != null || signed != null) confidence += 15
        if (hasIncoming.xor(hasOutgoing) || signed != null) confidence += 15
        if (amountUnit != "UNKNOWN") confidence += 10
        if (stableAccount != null) confidence += 10
        if (date.second) confidence += 5
        return SmartBankSmsResult(
            bankId = bank.id,
            bankName = bank.name,
            sender = senderText,
            accountIdentifier = stableAccount,
            maskedAccount = maskedAccount,
            maskedCard = maskedCard,
            amount = amount,
            amountUnit = amountUnit,
            currencyCode = template?.currencyCode?.takeIf { it.isNotBlank() } ?: "IRR",
            direction = direction,
            transactionType = type,
            balance = balance,
            timestamp = date.first,
            timestampFromMessage = date.second,
            confidence = confidence.coerceAtMost(100),
            source = if (templateAmount != null) "PERSONAL_TEMPLATE" else "BUILT_IN"
        )
    }

    fun extractNumberAfterMarker(body: String, marker: String): Long? {
        if (marker.isBlank() || marker.length > 80) return null
        val safeMarker = Regex.escape(normalizeDigits(marker).replace('ي', 'ی').replace('ك', 'ک'))
        val match = Regex("$safeMarker\\s*[:：]?\\s*([0-9][0-9,٬،.]*)", RegexOption.IGNORE_CASE)
            .find(normalizeDigits(body).replace('ي', 'ی').replace('ك', 'ک'))
        return match?.groupValues?.getOrNull(1)?.filter { it.isDigit() }?.toLongOrNull()
    }

    private fun extractTextAfterMarker(body: String, marker: String): String? {
        if (marker.isBlank() || marker.length > 80) return null
        val safeMarker = Regex.escape(marker)
        return Regex("$safeMarker\\s*[:：]?\\s*([0-9*][0-9*\\s-]{3,25})", RegexOption.IGNORE_CASE)
            .find(body)?.groupValues?.getOrNull(1)?.trim()
    }

    private fun parseDate(body: String, fallback: Long): Pair<Long, Boolean> {
        val explicit = Regex("""(?<![0-9])(14[0-9]{2})/([0-9]{1,2})/([0-9]{1,2})\s+([0-9]{1,2}):([0-9]{2})(?![0-9])""").find(body)
        if (explicit != null) {
            val year = explicit.groupValues[1].toInt()
            val month = explicit.groupValues[2].toInt()
            val day = explicit.groupValues[3].toInt()
            val hour = explicit.groupValues[4].toInt()
            val minute = explicit.groupValues[5].toInt()
            if (month in 1..12 && day in 1..31 && hour in 0..23 && minute in 0..59) {
                val result = runCatching {
                    val (gy, gm, gd) = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorian(year, month, day)
                    val calendar = java.util.Calendar.getInstance().apply {
                        clear()
                        isLenient = false
                        set(gy, gm - 1, gd, hour, minute, 0)
                    }
                    calendar.timeInMillis
                }.getOrNull()
                if (result != null) return result to true
            }
        }
        val parsed = BankSmsDateParser.parseTimestamp(body, fallback)
        return parsed.timestamp to parsed.fromMessage
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(when (ch) {
                in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                '٬', '،' -> ','
                else -> ch
            })
        }
    }
}
