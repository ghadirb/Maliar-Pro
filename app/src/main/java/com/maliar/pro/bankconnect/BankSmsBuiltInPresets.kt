package com.maliar.pro.bankconnect

enum class BankSmsPresetEvidence { PREVIOUS_IMPORTER_TESTED, SYNTHETIC_ONLY, GENERIC_FALLBACK }

data class BankSmsBuiltInPreset(
    val bankId: String,
    val title: String,
    val description: String,
    val evidence: BankSmsPresetEvidence
)

/**
 * Describes which built-in layout the parser expects for selected banks.
 * Presets are data labels; they never contain real SMS bodies or real account details.
 */
object BankSmsBuiltInPresets {
    private val presets = listOf(
        BankSmsBuiltInPreset(
            bankId = "mellat",
            title = "ملت — شناسه حساب، واریز/برداشت، مانده و تاریخ فشرده",
            description = "پشتیبانی از تاریخ YY/MM/DD-HH:mm و MMDD-HHMM؛ واحد ریال فقط در قالب قوی ملت پیش‌فرض می‌شود. قالب در واردکننده قبلی آزمایش شده و باید در موتور جدید دوباره تأیید شود.",
            evidence = BankSmsPresetEvidence.PREVIOUS_IMPORTER_TESTED
        ),
        BankSmsBuiltInPreset(
            bankId = "vipaad",
            title = "ویپاد — شناسه ساختاری و مبلغ امضادار",
            description = "شناسه نقطه‌دار، مبلغ +/−، تاریخ کوتاه و مانده؛ واحد ریال در قالب ساختاری کامل.",
            evidence = BankSmsPresetEvidence.PREVIOUS_IMPORTER_TESTED
        ),
        BankSmsBuiltInPreset("melli", "ملی — واریز/برداشت، مبلغ و مانده", "الگوی اولیه مبتنی بر نشانه‌های بانکی؛ نیازمند تأیید نمونه‌های بیشتر.", BankSmsPresetEvidence.SYNTHETIC_ONLY),
        BankSmsBuiltInPreset("saderat", "صادرات — تراکنش و تاریخ شمسی", "الگوی اولیه؛ نیازمند تأیید نمونه‌های بیشتر.", BankSmsPresetEvidence.SYNTHETIC_ONLY),
        BankSmsBuiltInPreset("tejarat", "تجارت — مبلغ، جهت و مانده", "الگوی اولیه؛ نیازمند تأیید نمونه‌های بیشتر.", BankSmsPresetEvidence.SYNTHETIC_ONLY),
        BankSmsBuiltInPreset("saman", "سامان — خرید و پرداخت", "الگوی اولیه؛ نیازمند تأیید نمونه‌های بیشتر.", BankSmsPresetEvidence.SYNTHETIC_ONLY),
        BankSmsBuiltInPreset("pasargad", "پاسارگاد — انتقال و مانده", "الگوی اولیه؛ نیازمند تأیید نمونه‌های بیشتر.", BankSmsPresetEvidence.SYNTHETIC_ONLY),
        BankSmsBuiltInPreset("resalat", "رسالت — واریز و مانده", "الگوی اولیه؛ نیازمند تأیید نمونه‌های بیشتر.", BankSmsPresetEvidence.SYNTHETIC_ONLY)
    )

    fun forBank(bankId: String): List<BankSmsBuiltInPreset> =
        presets.filter { it.bankId == bankId }

    fun hasSpecificPreset(bankId: String): Boolean = presets.any { it.bankId == bankId }
}
