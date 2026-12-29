package com.maliar.pro.sms

/**
 * Local-only parser for an explicitly requested bank SMS import preview.
 * It never persists or transmits message contents.
 */
data class ParsedBankSms(
    val sender: String,
    val amount: Long,
    val direction: Direction,
    val timestamp: Long
) {
    enum class Direction { INCOME, EXPENSE }
}

object BankSmsParser {
    private val amountPatterns = listOf(
        Regex("""مبلغ\s*[:：]?\s*([0-9][0-9,٬،.]*)"""),
        Regex("""(?:واریز|برداشت|خرید|پرداخت|انتقال\s*وجه)[^0-9]{0,24}([0-9][0-9,٬،.]*)""")
    )
    private val transactionWords = listOf("واریز", "برداشت", "خرید", "پرداخت", "دریافت", "وصول", "انتقال وجه", "کسر")
    private val bankWords = listOf("بانک", "کارت", "حساب", "مانده", "شبا", "واریز", "برداشت")

    fun parse(sender: String?, body: String?, timestamp: Long): ParsedBankSms? {
        val raw = body?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val normalized = normalizeDigits(raw)
        val lower = normalized.lowercase()
        if (listOf("رمز پویا", "رمز یکبار", "کد تایید", "کد تأیید", "رمز دوم").any { lower.contains(it) }) return null
        if (transactionWords.none { lower.contains(it) }) return null
        val senderText = sender.orEmpty()
        val looksBankRelated = bankWords.any { lower.contains(it) } ||
            senderText.matches(Regex("""\d{3,6}"""))
        if (!looksBankRelated) return null

        val amountText = amountPatterns.firstNotNullOfOrNull { pattern ->
            pattern.find(lower)?.groupValues?.getOrNull(1)
        } ?: return null
        val amount = amountText.filter { it.isDigit() }.toLongOrNull() ?: return null
        if (amount <= 0L) return null

        val direction = when {
            listOf("واریز", "دریافت", "وصول").any { lower.contains(it) } -> ParsedBankSms.Direction.INCOME
            listOf("برداشت", "خرید", "پرداخت", "کسر").any { lower.contains(it) } -> ParsedBankSms.Direction.EXPENSE
            else -> return null
        }
        return ParsedBankSms(senderText, amount, direction, timestamp)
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
}
