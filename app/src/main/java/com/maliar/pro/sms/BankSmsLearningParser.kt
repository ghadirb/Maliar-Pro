package com.maliar.pro.sms

/**
 * A user-created, local-only rule for a bank SMS format that Maliar does not
 * recognize yet. It stores only the sender key and short text markers selected
 * by the user; the original SMS body is never stored.
 */
data class BankSmsLearningRule(
    val senderKey: String,
    val senderLabel: String,
    val amountMarker: String,
    val direction: String,
    val amountUnit: String = "RIAL",
    val balanceMarker: String = "مانده"
)

object BankSmsLearningParser {
    private val numberPattern = Regex("""[0-9][0-9,٬،.]*""")
    private val accountPattern = Regex("""حساب\s*[:：]?\s*([0-9]{4,18})""")

    fun normalizeSender(sender: String): String =
        normalizeDigits(sender).lowercase()
            .replace(Regex("""[^\p{L}\p{N}]"""), "")

    fun parse(
        sender: String?,
        body: String?,
        timestamp: Long,
        rule: BankSmsLearningRule
    ): ParsedBankSms? {
        val senderText = sender.orEmpty().trim()
        val raw = body.orEmpty().trim()
        if (senderText.isEmpty() || raw.isEmpty() || rule.amountMarker.isBlank()) return null
        if (normalizeSender(senderText) != rule.senderKey) return null

        val normalized = normalizeDigits(raw).replace('ي', 'ی').replace('ك', 'ک')
        val amount = extractNumberAfterMarker(normalized, rule.amountMarker) ?: return null
        if (amount <= 0L) return null

        val multiplier = if (rule.amountUnit.equals("TOMAN", ignoreCase = true)) 10L else 1L
        val amountRial = safeMultiply(amount, multiplier) ?: return null
        val balance = rule.balanceMarker.takeIf { it.isNotBlank() }
            ?.let { extractNumberAfterMarker(normalized, it) }
            ?.let { safeMultiply(it, multiplier) }
        val direction = when (rule.direction.uppercase()) {
            "INCOME" -> ParsedBankSms.Direction.INCOME
            "EXPENSE" -> ParsedBankSms.Direction.EXPENSE
            else -> return null
        }
        val lastFour = accountPattern.find(normalized)?.groupValues?.getOrNull(1)?.takeLast(4)

        return ParsedBankSms(
            sender = senderText,
            amount = amountRial,
            direction = direction,
            timestamp = BankSmsDateParser.parseTimestamp(normalized, timestamp).timestamp,
            accountLastDigits = lastFour,
            balanceRial = balance,
            accountIdentifier = accountPattern.find(normalized)?.groupValues?.getOrNull(1),
            timestampFromMessage = BankSmsDateParser.parseTimestamp(normalized, timestamp).fromMessage
        )
    }

    fun extractNumberAfterMarker(body: String, marker: String): Long? {
        if (marker.isBlank()) return null
        val normalizedBody = normalizeDigits(body).replace('ي', 'ی').replace('ك', 'ک')
        val normalizedMarker = normalizeDigits(marker).replace('ي', 'ی').replace('ك', 'ک')
        val start = normalizedBody.indexOf(normalizedMarker, ignoreCase = true)
        if (start < 0) return null
        val afterMarker = normalizedBody.substring(start + normalizedMarker.length)
        val match = numberPattern.find(afterMarker) ?: return null
        return match.value.filter { it.isDigit() }.toLongOrNull()
    }

    private fun safeMultiply(value: Long, multiplier: Long): Long? =
        if (value > Long.MAX_VALUE / multiplier) null else value * multiplier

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
