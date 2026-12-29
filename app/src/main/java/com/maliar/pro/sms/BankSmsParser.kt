package com.maliar.pro.sms

/**
 * Conservative local-only parser for an explicitly requested bank SMS preview.
 * It never persists or transmits message contents. False negatives are preferred
 * over importing billing, telecom, and marketing messages as bank transactions.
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
        Regex("""(?:واریز|برداشت|خرید|انتقال\s*وجه)[^0-9]{0,24}([0-9][0-9,٬،.]*)""")
    )
    // Some bank SMS gateways (including the tested Vipaad format) put a signed
    // amount on its own line and the post-transaction balance on another line.
    private val signedAmountPattern = Regex("""(?m)^\s*([+-])\s*([0-9][0-9,٬،.]*)\s*$""")

    // These are telecom, billing, recharge, or service senders—not bank senders.
    private val excludedSenderTokens = listOf(
        "sorat hesab", "sorathesab", "farasood", "mci shop", "hamrah aval",
        "mokhaberat", "mci simcart", "e-charge", "985000310404",
        "bairancell", "irancelle to", "irancell"
    )

    private val otpWords = listOf("رمز پویا", "رمز یکبار", "کد تایید", "کد تأیید", "رمز دوم")
    private val incomeWords = listOf("واریز", "دریافت", "وصول")
    private val expenseWords = listOf("برداشت", "خرید", "کسر")
    private val bankContextWords = listOf(
        "به حساب", "به کارت", "از حساب", "از کارت", "کارت به کارت",
        "شماره کارت", "خرید کارت", "مانده حساب", "موجودی", "تراکنش", "شبا", "انتقال وجه"
    )

    fun parse(sender: String?, body: String?, timestamp: Long): ParsedBankSms? {
        val raw = body?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val normalized = normalizeDigits(raw)
        val lower = normalized.lowercase()
        if (otpWords.any { lower.contains(it) }) return null

        val senderText = sender.orEmpty().trim()
        val senderKey = senderText.lowercase()
            .replace('_', ' ')
            .replace('-', ' ')
            .replace(Regex("""\s+"""), " ")
        if (excludedSenderTokens.any { senderKey.contains(it) }) return null

        // Require a numeric SMS short code/number. Arbitrary named service senders
        // are deliberately not accepted as banks.
        val senderDigits = normalizeDigits(senderText).filter { it.isDigit() }
        if (senderDigits.length !in 3..12 || senderText.any { it.isLetter() }) return null

        val hasIncome = incomeWords.any { lower.contains(it) }
        val hasExpense = expenseWords.any { lower.contains(it) }
        val signedAmount = signedAmountPattern.find(lower)
        val signedFormatHasBalance = signedAmount != null &&
            Regex("""مانده\s*[:：]?""").containsMatchIn(lower)

        val amountText: String
        val direction: ParsedBankSms.Direction
        if (signedFormatHasBalance) {
            // Accept the signed-line format only alongside a balance field;
            // this avoids interpreting arbitrary signed numbers as transactions.
            amountText = signedAmount!!.groupValues[2]
            direction = when (signedAmount.groupValues[1]) {
                "+" -> ParsedBankSms.Direction.INCOME
                "-" -> ParsedBankSms.Direction.EXPENSE
                else -> return null
            }
        } else {
            if (!hasIncome && !hasExpense) return null
            if (bankContextWords.none { lower.contains(it) }) return null
            amountText = amountPatterns.firstNotNullOfOrNull { pattern ->
                pattern.find(lower)?.groupValues?.getOrNull(1)
            } ?: return null
            direction = when {
                hasIncome && !hasExpense -> ParsedBankSms.Direction.INCOME
                hasExpense && !hasIncome -> ParsedBankSms.Direction.EXPENSE
                // Ambiguous messages containing both directions are not imported.
                else -> return null
            }
        }
        val amount = amountText.filter { it.isDigit() }.toLongOrNull() ?: return null
        if (amount <= 0L) return null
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
