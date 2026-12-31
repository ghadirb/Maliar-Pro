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
        Regex("""(?:شماره\s*حساب|حساب|شبا)\s*[:：]?\s*((?:IR)?[0-9A-Z][0-9A-Z -]{7,29})""", RegexOption.IGNORE_CASE)
    )
    // Vipaad uses a structured dotted account identifier instead of "حساب: ...".
    private val vipaadAccountPattern = Regex("""(?m)^\s*(\d{3}\.\d{3}\.\d{8}\.\d+)\s*$""")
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
        // Transfer direction is inferred only when the message explicitly says the
        // destination/source is the user's own account or card. Generic "انتقال به/از"
        // is not enough and remains rejected as ambiguous.
        val explicitTransferIn = listOf("به حساب شما", "به کارت شما", "به سپرده شما").any { compact.contains(it) }
        val explicitTransferOut = listOf("از حساب شما", "از کارت شما", "از سپرده شما").any { compact.contains(it) }
        val direction = when {
            signed != null && signed.groupValues[1] == "+" && !hasOutgoing -> "INCOME"
            signed != null && signed.groupValues[1] == "-" && !hasIncoming -> "EXPENSE"
            explicitTransferIn && !explicitTransferOut && !hasOutgoing -> "INCOME"
            explicitTransferOut && !explicitTransferIn && !hasIncoming -> "EXPENSE"
            hasIncoming && !hasOutgoing -> "INCOME"
            hasOutgoing && !hasIncoming -> "EXPENSE"
            else -> return null
        }

        val hasVipaadFormat = bank.id == "vipaad" &&
            vipaadAccountPattern.containsMatchIn(normalized) &&
            signed != null && balancePattern.containsMatchIn(normalized)
        val hasMellatFormat = bank.id == "mellat" &&
            accountPatterns.firstOrNull()?.containsMatchIn(normalized) == true &&
            (compact.contains("واریز") || compact.contains("برداشت")) &&
            balancePattern.containsMatchIn(normalized) &&
            (Regex("""(?<![0-9])[0-9]{4}[-_ ][0-9]{4}(?![0-9])""").containsMatchIn(normalized) ||
             BankSmsDateParser.parseTimestamp(normalized, receivedAt).fromMessage)
        val amountUnit = when {
            compact.contains("تومان") || compact.contains("تومن") -> "TOMAN"
            compact.contains("ریال") -> "RIAL"
            template?.amountUnit == "RIAL" -> "RIAL"
            template?.amountUnit == "TOMAN" -> "TOMAN"
            hasVipaadFormat || hasMellatFormat -> "RIAL"
            else -> "UNKNOWN"
        }
        val accountMarker = template?.accountMarker?.takeIf { it.isNotBlank() }
        val accountText = if (bank.id == "vipaad") {
            vipaadAccountPattern.find(normalized)?.groupValues?.getOrNull(1)
                ?: if (accountMarker != null) extractTextAfterMarker(normalized, accountMarker)
                else accountPatterns.firstNotNullOfOrNull { it.find(normalized)?.groupValues?.getOrNull(1) }
        } else if (accountMarker != null) {
            extractTextAfterMarker(normalized, accountMarker)
        } else {
            accountPatterns.firstNotNullOfOrNull { it.find(normalized)?.groupValues?.getOrNull(1) }
        }
        val accountDigits = accountText?.filter { it.isDigit() }.orEmpty()
        val accountMarkerKey = accountMarker?.let { IranianBankDirectory.normalize(it) }.orEmpty()
        val explicitAccountLabel = accountMarker == null || accountMarkerKey.contains("حساب") || accountMarkerKey.contains("شبا")
        // Preserve the bank's full structured account identifier (including Vipaad dots).
        // Only the display mask uses digits; full card PANs are never account identities.
        val stableAccount = accountText?.trim()?.takeIf {
            explicitAccountLabel && accountDigits.length >= 8 && !it.contains('*')
        }
        val maskedAccount = if (stableAccount != null) "••••" + accountDigits.takeLast(4) else null
        val cardText = cardPatterns.firstNotNullOfOrNull { it.find(normalized)?.groupValues?.getOrNull(1) }
        val cardDigits = cardText?.filter { it.isDigit() }.orEmpty()
        val maskedCard = cardDigits.takeIf { it.isNotEmpty() }?.let { "••••" + it.takeLast(4) }

        val balanceMarker = template?.balanceMarker?.takeIf { it.isNotBlank() }
        val balance = if (balanceMarker != null) extractNumberAfterMarker(normalized, balanceMarker)
            else balancePattern.find(normalized)?.groupValues?.getOrNull(1)?.filter { it.isDigit() }?.toLongOrNull()
        val date = parseDate(bank.id, normalized, receivedAt)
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
            currencyCode = template?.currencyCode?.takeIf { it.isNotBlank() }
                ?: if (amountUnit == "UNKNOWN") "UNKNOWN" else "IRR",
            direction = direction,
            transactionType = type,
            balance = balance,
            timestamp = date.first,
            timestampFromMessage = date.second,
            confidence = confidence.coerceAtMost(100),
            source = when {
                template?.id?.startsWith("remote:") == true -> "REMOTE_TEMPLATE"
                template != null -> "PERSONAL_TEMPLATE"
                else -> "BUILT_IN"
            }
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

    private fun parseDate(bankId: String, body: String, fallback: Long): Pair<Long, Boolean> {
        // Mellat compact timestamp: MMDD-HHMM (for example 0705-1030).
        if (bankId == "mellat") {
            val compact = Regex("""(?<![0-9])([0-1][0-9])([0-3][0-9])[-_ ]([0-2][0-9])([0-5][0-9])(?![0-9])""").find(body)
            if (compact != null) {
                val month = compact.groupValues[1].toInt()
                val day = compact.groupValues[2].toInt()
                val hour = compact.groupValues[3].toInt()
                val minute = compact.groupValues[4].toInt()
                val reference = java.util.Calendar.getInstance().apply { timeInMillis = fallback }
                val jalaliYear = com.maliar.pro.utils.PersianCalendarHelper.gregorianToJalali(
                    reference.get(java.util.Calendar.YEAR),
                    reference.get(java.util.Calendar.MONTH) + 1,
                    reference.get(java.util.Calendar.DAY_OF_MONTH)
                ).first
                val candidates = if (month !in 1..12 || hour !in 0..23 || minute !in 0..59) {
                    emptyList()
                } else {
                    (jalaliYear - 1..jalaliYear + 1).mapNotNull { year ->
                        val maxDay = when (month) { in 1..6 -> 31; in 7..11 -> 30; else -> 30 }
                        if (day !in 1..maxDay) return@mapNotNull null
                        runCatching {
                            val (gy, gm, gd) = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorian(year, month, day)
                            if (com.maliar.pro.utils.PersianCalendarHelper.gregorianToJalali(gy, gm, gd) != Triple(year, month, day)) {
                                return@runCatching null
                            }
                            java.util.Calendar.getInstance().apply {
                                clear()
                                isLenient = false
                                set(gy, gm - 1, gd, hour, minute, 0)
                            }.timeInMillis
                        }.getOrNull()
                    }
                }
                val match = candidates.minByOrNull { kotlin.math.abs(it - fallback) }
                if (match != null) return match to true
            }
        }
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
