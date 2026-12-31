package com.maliar.pro.bankconnect

import com.maliar.pro.database.BankSmsPersonalTemplate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankSmsSmartParserTest {
    private val bank = IranianBankDirectory.find("mellat")!!

    @Test fun parsesPersianDigitsDepositWithFullAccountAndBalance() {
        val result = BankSmsSmartParser.parse(
            bank, "Bank Mellat",
            "حساب 1234567890\nواریز مبلغ ۱,۲۵۰,۰۰۰ ریال\nمانده: ۹,۰۰۰,۰۰۰ ریال\n1405/10/09 10:19",
            1000L
        )!!
        assertEquals(1_250_000L, result.amount)
        assertEquals("INCOME", result.direction)
        assertEquals("1234567890", result.accountIdentifier)
        assertEquals(9_000_000L, result.balance)
        assertEquals("RIAL", result.amountUnit)
        assertEquals(true, result.timestampFromMessage)
    }

    @Test fun parsesTomanExpenseUsingPersonalTemplate() {
        val template = BankSmsPersonalTemplate(
            id = "t1", bankId = "mellat", bankName = "بانک ملت", label = "الگوی شخصی",
            senderKey = IranianBankDirectory.normalize("MellatExample"),
            amountMarker = "برداشت مبلغ", balanceMarker = "مانده", accountMarker = "حساب",
            incomingMarkers = "واریز|دریافت", outgoingMarkers = "برداشت|خرید",
            amountUnit = "TOMAN", currencyCode = "IRR"
        )
        val result = BankSmsSmartParser.parse(
            bank, "MellatExample",
            "حساب 1234567890\nبرداشت مبلغ 250,000 تومان\nمانده 1,000,000 تومان",
            2000L, listOf(template)
        )!!
        assertEquals(250_000L, result.amount)
        assertEquals("EXPENSE", result.direction)
        assertEquals("TOMAN", result.amountUnit)
        assertEquals(1_000_000L, result.balance)
        assertEquals("PERSONAL_TEMPLATE", result.source)
    }

    @Test fun rejectsOtpAndAmbiguousDirections() {
        assertNull(BankSmsSmartParser.parse(bank, "Bank Mellat", "رمز پویا خرید 123456", 1L))
        assertNull(BankSmsSmartParser.parse(
            bank, "Bank Mellat", "واریز به حساب و برداشت از کارت مبلغ 100000 ریال", 1L
        ))
    }

    @Test fun maskedCardNeverBecomesStableAccountIdentity() {
        val result = BankSmsSmartParser.parse(
            bank, "Bank Mellat", "کارت ****1234 خرید مبلغ 100000 ریال", 1L
        )!!
        assertNull(result.accountIdentifier)
        assertNull(result.maskedAccount)
        assertEquals("••••1234", result.maskedCard)
    }

    @Test fun fullCardNumberIsNeverUsedAsBankAccountIdentity() {
        val result = BankSmsSmartParser.parse(
            bank, "Bank Mellat", "کارت 1234567890123456 خرید مبلغ 100000 ریال", 1L
        )!!
        assertNull(result.accountIdentifier)
        assertNull(result.maskedAccount)
        assertEquals("••••3456", result.maskedCard)
    }

    @Test fun refusesAmbiguousUnitInsteadOfGuessingRialsOrTomans() {
        val result = BankSmsSmartParser.parse(
            bank, "Bank Mellat", "حساب 1234567890 برداشت مبلغ 100000", 1L
        )!!
        assertEquals("UNKNOWN", result.amountUnit)
    }

    @Test fun templateMarkersAreLiteralAndBounded() {
        assertNull(BankSmsSmartParser.extractNumberAfterMarker("واریز مبلغ 100000", ".*"))
        assertNull(BankSmsSmartParser.extractNumberAfterMarker("واریز مبلغ 100000", "x".repeat(81)))
    }
}
