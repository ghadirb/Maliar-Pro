package com.maliar.pro.sms

/**
 * Conservative, local-only parser for explicitly requested bank SMS imports.
 * Amounts from Iranian bank messages are expressed in Rials; accounting values
 * in Maliar are in Tomans, so [ParsedBankSms.amountToman] performs that conversion.
 * Unknown named senders and telecom/service senders are rejected.
 */
data class ParsedBankSms(
    val sender: String,
    /** Original amount from the bank SMS, in Rials. */
    val amount: Long,
    val direction: Direction,
    val timestamp: Long,
    /** Last four account digits, when the SMS contains an account number. */
    val accountLastDigits: String? = null,
    /** Current account balance stated by the bank, in Rials, when present. */
    val balanceRial: Long? = null,
    val accountIdentifier: String? = null,
    val timestampFromMessage: Boolean = false
) {
    enum class Direction { INCOME, EXPENSE }

    val amountToman: Double
        get() = amount.toDouble() / 10.0

    val balanceToman: Double?
        get() = balanceRial?.toDouble()?.div(10.0)
}

object BankSmsParser {
    private val amountPatterns = listOf(
        Regex("""مبلغ\s*[:：]?\s*([0-9][0-9,٬،.]*)"""),
        Regex("""(?:واریز|برداشت|خرید|پرداخت|کارمزد|کسر|انتقال\s*وجه)\s*[:：]?\s*([0-9][0-9,٬،.]*)""")
    )
    // Some bank SMS gateways put a signed amount on its own line and the balance
    // on another line (for example the tested Vipaad message).
    private val signedAmountPattern = Regex("""(?m)^\s*([+-])\s*([0-9][0-9,٬،.]*)\s*$""")
    private val balancePattern = Regex("""مانده\s*[:：]?\s*([0-9][0-9,٬،.]*)""")
    private val accountPattern = Regex("""حساب\s*[:：]?\s*([0-9]{4,18})""")
    private val vipaadAccountPattern = Regex("""(?m)^\s*(\d{3}\.\d{3}\.\d{8}\.\d+)\s*$""")

    // Explicit deny-list for telecom, recharge, billing, and non-bank service senders.
    private val excludedSenderTokens = setOf(
        "sorathesab", "farasood", "mcishop", "hamrahaval", "mokhaberat",
        "mcisimcart", "echarge", "985000310404", "bairancell", "irancelleto", "irancell"
    )

    // Exact normalized names only. Numeric senders are allow-listed individually:
    // a generic short-code must never be treated as a bank merely because its SMS
    // contains numbers, a balance, or financial-looking words.
    private val knownNumericBankSenders = setOf("5000114") // Vipaad

    private val nonTransactionPhrases = listOf(
        "صورتحساب", "صورت حساب", "آبونمان", "بسته پیامک",
        "فعال گردید", "فعال شد", "شارژ سیم", "شارژ اینترنت",
        "بسته اینترنت", "خرید شارژ", "تمدید بسته"
    )

    private val knownNamedBankSenders = setOf(
        "bankmellat", "بانکملت",
        "bankmelli", "بانکملی",
        "banksaderat", "بانکصادرات",
        "banktejarat", "بانکتجارت",
        "banksepah", "بانکسپه",
        "bankrefah", "بانکرفاه",
        "bankmaskan", "بانکمسکن",
        "bankkeshavarzi", "بانککشاورزی",
        "bankpasargad", "بانکپاسارگاد",
        "bankparsian", "بانکپارسیان",
        "banksaman", "بانکسامان",
        "bankshahr", "بانکشهر",
        "bankayandeh", "بانکآینده",
        "bankday", "بانکدی",
        "banksina", "بانکسینا",
        "bankeghtesadnovin", "بانکاقتصادنوین",
        "bankgardeshgari", "بانکگردشگری",
        "bankkarafarin", "بانککارآفرین",
        "bankiran zamin".replace(" ", ""), "بانکایرانزمین",
        "postbank", "پستبانک",
        "bankmehriran", "بانکمهرايران", "بانکمهرايران",
        "bankresalat", "بانکرسالت",
        "bankhekmatiran", "بانکحکمتایرانیان",
        "bankmelal", "بانکملل"
    )

    private val otpWords = listOf("رمز پویا", "رمز یکبار", "کد تایید", "کد تأیید", "رمز دوم")
    private val incomeWords = listOf("واریز", "دریافت", "وصول", "بستانکار")
    private val expenseWords = listOf("برداشت", "خرید", "کسر", "پرداخت", "بدهکار")
    private val bankContextWords = listOf(
        "حساب", "کارت", "مانده", "موجودی", "تراکنش", "شبا", "انتقال وجه"
    )

    fun parse(sender: String?, body: String?, timestamp: Long): ParsedBankSms? {
        val raw = body?.trim().orEmpty()
        if (raw.isEmpty()) return null
        val normalized = normalizeDigits(raw)
            .replace('ي', 'ی')
            .replace('ك', 'ک')
        val lower = normalized.lowercase()
        if (otpWords.any { lower.contains(it) }) return null
        // Billing, subscription, recharge and service notices are not bank
        // transactions, even when their text contains an amount or fee.
        if (nonTransactionPhrases.any { lower.contains(it) }) return null

        var senderText = sender.orEmpty().trim()
        if (senderText.isBlank()) {
            senderText = when {
                vipaadAccountPattern.containsMatchIn(normalized) &&
                    signedAmountPattern.containsMatchIn(normalized) &&
                    Regex("""[0-9]{1,2}/[0-9]{1,2}[_ ][0-9]{2}:[0-9]{2}""").containsMatchIn(normalized) &&
                    balancePattern.containsMatchIn(normalized) -> "5000114"
                Regex("""حساب\s*[:：]?\s*[0-9]{10}""").containsMatchIn(normalized) &&
                    Regex("""(?:واریز|برداشت)\s*[:：]?\s*[0-9][0-9,٬،.]*""").containsMatchIn(normalized) &&
                    Regex("""[0-9]{2}/[0-9]{2}/[0-9]{2}[-_ ][0-9]{2}:[0-9]{2}""").containsMatchIn(normalized) &&
                    balancePattern.containsMatchIn(normalized) -> "Bank Mellat"
                else -> return null
            }
        }
        val senderCanonical = senderText.lowercase()
            .replace(Regex("""[^\p{L}\p{N}]"""), "")
        if (senderCanonical.isEmpty()) return null
        if (excludedSenderTokens.any { senderCanonical.contains(it) }) return null

        val senderDigits = normalizeDigits(senderText).filter { it.isDigit() }
        val recognizedNumericBank = senderDigits in knownNumericBankSenders
        val recognizedBankName = senderCanonical in knownNamedBankSenders
        if (!recognizedNumericBank && !recognizedBankName) return null

        val hasIncome = incomeWords.any { lower.contains(it) }
        val hasExpense = expenseWords.any { lower.contains(it) }
        val signedAmount = signedAmountPattern.find(lower)
        val signedFormatHasBalance = signedAmount != null && balancePattern.containsMatchIn(lower)

        val amountText: String
        val direction: ParsedBankSms.Direction
        if (signedFormatHasBalance) {
            amountText = signedAmount!!.groupValues[2]
            direction = when (signedAmount.groupValues[1]) {
                "+" -> ParsedBankSms.Direction.INCOME
                "-" -> ParsedBankSms.Direction.EXPENSE
                else -> return null
            }
        } else {
            if (!hasIncome && !hasExpense) return null
            if (hasIncome == hasExpense) return null
            if (bankContextWords.none { lower.contains(it) }) return null
            amountText = amountPatterns.firstNotNullOfOrNull { pattern ->
                pattern.find(lower)?.groupValues?.getOrNull(1)
            } ?: return null
            direction = if (hasIncome) {
                ParsedBankSms.Direction.INCOME
            } else {
                ParsedBankSms.Direction.EXPENSE
            }
        }

        val amount = amountText.filter { it.isDigit() }.toLongOrNull() ?: return null
        if (amount <= 0L) return null
        val accountIdentifier = vipaadAccountPattern.find(normalized)?.groupValues?.getOrNull(1)
            ?: accountPattern.find(normalized)?.groupValues?.getOrNull(1)
        val lastFour = accountIdentifier?.filter { it.isDigit() }?.takeLast(4)
        val dateResult = BankSmsDateParser.parseTimestamp(normalized, timestamp)
        val balance = balancePattern.find(lower)?.groupValues?.getOrNull(1)
            ?.filter { it.isDigit() }
            ?.toLongOrNull()

        return ParsedBankSms(
            sender = senderText,
            amount = amount,
            direction = direction,
            timestamp = dateResult.timestamp,
            accountLastDigits = lastFour,
            balanceRial = balance,
            accountIdentifier = accountIdentifier,
            timestampFromMessage = dateResult.fromMessage
        )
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
