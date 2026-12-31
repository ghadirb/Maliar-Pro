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

    @Test fun parsesVipaadStructuredSignedAmountAndShortDate() {
        val vipaad = IranianBankDirectory.find("vipaad")!!
        val reference = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(1405, 10, 9)
        val result = BankSmsSmartParser.parse(
            vipaad, "5000114",
            "777.888.18897286.1\n+100,000\n10/08_20:06\nمانده: 23,339,906",
            reference
        )!!
        assertEquals("777.888.18897286.1", result.accountIdentifier)
        assertEquals("••••2861", result.maskedAccount)
        assertEquals(100_000L, result.amount)
        assertEquals("INCOME", result.direction)
        assertEquals("RIAL", result.amountUnit)
        val dateCalendar = java.util.Calendar.getInstance().apply { timeInMillis = result.timestamp }
        val jalaliDate = com.maliar.pro.utils.PersianCalendarHelper.gregorianToJalali(
            dateCalendar.get(java.util.Calendar.YEAR),
            dateCalendar.get(java.util.Calendar.MONTH) + 1,
            dateCalendar.get(java.util.Calendar.DAY_OF_MONTH)
        )
        assertEquals(1405, jalaliDate.first)
        assertEquals(10, jalaliDate.second)
        assertEquals(8, jalaliDate.third)
    }

    @Test fun parsesMellatCompactDateAndDefaultsRialOnlyForStrongFormat() {
        val body = "حساب4441854679\nواریز: 12,000,000+\nمانده: 16,650,000\n0705-1030"
        val received = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(1405, 7, 6)
        val result = BankSmsSmartParser.parse(bank, "Bank Mellat", body, received)!!
        assertEquals("RIAL", result.amountUnit)
        assertEquals(true, result.timestampFromMessage)
        val calendar = java.util.Calendar.getInstance().apply { timeInMillis = result.timestamp }
        val jalali = com.maliar.pro.utils.PersianCalendarHelper.gregorianToJalali(
            calendar.get(java.util.Calendar.YEAR), calendar.get(java.util.Calendar.MONTH) + 1, calendar.get(java.util.Calendar.DAY_OF_MONTH)
        )
        assertEquals(1405, jalali.first)
        assertEquals(7, jalali.second)
        assertEquals(5, jalali.third)
        assertEquals(10, calendar.get(java.util.Calendar.HOUR_OF_DAY))
        assertEquals(30, calendar.get(java.util.Calendar.MINUTE))
    }

    @Test fun keepsCurrencyUnknownForGenericMessagesWithoutUnit() {
        val result = BankSmsSmartParser.parse(
            bank, "Bank Mellat", "برداشت مبلغ 100000", 1L
        )!!
        assertEquals("UNKNOWN", result.amountUnit)
        assertEquals("UNKNOWN", result.currencyCode)
    }

    @Test fun transferDirectionIsAcceptedOnlyWhenOwnAccountIsExplicit() {
        val incoming = BankSmsSmartParser.parse(
            bank, "Bank Mellat", "انتقال از بانک دیگر به حساب شما مبلغ 500000 ریال", 1L
        )
        assertEquals("INCOME", incoming?.direction)
        val outgoing = BankSmsSmartParser.parse(
            bank, "Bank Mellat", "انتقال از حساب شما به حساب مقصد مبلغ 500000 ریال", 1L
        )
        assertEquals("EXPENSE", outgoing?.direction)
        assertNull(BankSmsSmartParser.parse(
            bank, "Bank Mellat", "انتقال به شماره حساب 1234567890 مبلغ 500000 ریال", 1L
        ))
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
