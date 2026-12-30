package com.maliar.pro.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankSmsParserTest {
    @Test fun parsesPersianDigitDeposit() {
        val result = BankSmsParser.parse("Bank Mellat", "حساب1234567890 واریز1,250,000 مانده3,000,000", 123L)
        assertEquals(1_250_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.INCOME, result?.direction)
        assertEquals(125_000.0, result!!.amountToman, 0.001)
    }

    @Test fun parsesArabicDigitPurchaseAsExpense() {
        val result = BankSmsParser.parse("Bank Mellat", "حساب1234567890 خرید کارت مبلغ ٢٥٠,٠٠٠ ریال مانده 500,000", 456L)
        assertEquals(250_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.EXPENSE, result?.direction)
    }

    @Test fun parsesVipaadSignedDepositFormat() {
        val body = """
            777.888.18897286.1
            +100,000
            10/08_20:06
            مانده: 23,339,906
        """.trimIndent()
        val result = BankSmsParser.parse("5000114", body, 789L)
        assertEquals(100_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.INCOME, result?.direction)
        assertEquals(10_000.0, result!!.amountToman, 0.001)
        assertEquals(23_339_906L, result.balanceRial)
        assertEquals(2_333_990.6, result.balanceToman!!, 0.001)
    }

    @Test fun parsesBankMellatNamedSenderAndCompactLabels() {
        val body = """
            حساب9570689091
            برداشت1,200,000
            مانده115,263,714
            05/10/08-20:47
        """.trimIndent()
        val result = BankSmsParser.parse("Bank Mellat", body, 1234L)
        assertEquals(1_200_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.EXPENSE, result?.direction)
        assertEquals("9091", result?.accountLastDigits)
        assertEquals(120_000.0, result!!.amountToman, 0.001)
        assertEquals(115_263_714L, result.balanceRial)
        assertEquals(11_526_371.4, result.balanceToman!!, 0.001)
    }

    @Test fun acceptsPersianBankMellatSenderName() {
        val body = "حساب1234567890 برداشت500,000 مانده9,000,000"
        val result = BankSmsParser.parse("بانک ملت", body, 1234L)
        assertEquals(ParsedBankSms.Direction.EXPENSE, result?.direction)
        assertEquals(50_000.0, result!!.amountToman, 0.001)
    }

    @Test fun ignoresMellatPackageActivationFeeNotice() {
        val body = "مشتری گرامی، بسته پیامک با آبونمان و بسته پیامک زیر 300 هزار ریال برای همه حساب های شما با کارمزد 600000 ریال به ازای هر حساب فعال گردید."
        assertNull(BankSmsParser.parse("Bank Mellat", body, 765L))
    }

    @Test fun parsesBankFeeOnlyWhenDebitIsExplicit() {
        val body = "حساب9570689091 کارمزد600,000 از حساب شما کسر شد مانده115,263,714"
        val result = BankSmsParser.parse("Bank Mellat", body, 766L)
        assertEquals(600_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.EXPENSE, result?.direction)
        assertEquals(60_000.0, result!!.amountToman, 0.001)
    }

    @Test fun ignoresOneTimePassword() {
        assertNull(BankSmsParser.parse("50001", "رمز پویا خرید شما ۱۲۳۴۵۶", 789L))
    }

    @Test fun ignoresNonBankMessage() {
        assertNull(BankSmsParser.parse("Friend", "دوستت پرداخت مبلغ 100000 را انجام داد", 789L))
    }

    @Test fun ignoresTelecomAndBillingSenders() {
        val senders = listOf(
            "SoratHesab", "farasood", "MCI shop", "HAMRAH_AVAL", "Mokhaberat",
            "MCI simcart", "E-Charge", "985000310404+", "BaIrancell", "Irancelle To"
        )
        senders.forEach { sender ->
            assertNull("$sender must not be treated as a bank", BankSmsParser.parse(
                sender, "واریز به حساب مبلغ ۱,۲۵۰,۰۰۰ ریال مانده ۳,۰۰۰,۰۰۰", 789L
            ))
        }
    }

    @Test fun ignoresUnknownNamedSenderEvenWhenBodyLooksFinancial() {
        assertNull(BankSmsParser.parse(
            "ServiceCenter", "واریز به حساب مبلغ ۱۰۰۰۰۰ ریال مانده ۵۰۰۰۰۰", 789L
        ))
    }

    @Test fun ignoresAmbiguousIncomeAndExpenseMessage() {
        assertNull(BankSmsParser.parse(
            "50001", "واریز به حساب و برداشت از کارت مبلغ ۱۰۰۰۰۰ ریال", 789L
        ))
    }
    
    @Test fun parsesExactUserVipaadExample() {
        val body = """
            777.888.18897286.1
            +100,000
            10/08_20:06
            مانده: 23,339,906
        """.trimIndent()
        val result = BankSmsParser.parse("5000114", body, 789L)
        assertEquals(100_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.INCOME, result?.direction)
        assertEquals(23_339_906L, result?.balanceRial)
    }

    @Test fun parsesExactUserMellatDepositExample() {
        val body = """
            حساب4441854679
            واریز10,000,000
            مانده11,345,607
            05/10/09-10:19
        """.trimIndent()
        val result = BankSmsParser.parse("Bank Mellat", body, 1000L)
        assertEquals(10_000_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.INCOME, result?.direction)
        assertEquals("4679", result?.accountLastDigits)
        assertEquals(11_345_607L, result?.balanceRial)
    }

    @Test fun parsesExactUserMellatWithdrawalExample() {
        val body = """
            حساب9570689091
            برداشت7,400,000
            مانده91,967,148
            05/10/09-12:01
        """.trimIndent()
        val result = BankSmsParser.parse("Bank Mellat", body, 2000L)
        assertEquals(7_400_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.EXPENSE, result?.direction)
        assertEquals("9091", result?.accountLastDigits)
        assertEquals(91_967_148L, result?.balanceRial)
    }

    @Test fun rejectsUnknownNumericSenderEvenIfMessageLooksFinancial() {
        assertNull(BankSmsParser.parse("50001", "واریز به حساب مبلغ ۱,۲۵۰,۰۰۰ ریال مانده ۳,۰۰۰,۰۰۰", 123L))
    }

    @Test fun parsesMellatDateAndSenderlessFormats() {
        val body = "حساب4441854679\\nواریز10,000,000\\nمانده11,345,607\\n05/10/09-10:19"
        val result = BankSmsParser.parse("", body, System.currentTimeMillis())
        assertEquals("Bank Mellat", result?.sender)
        assertEquals("4441854679", result?.accountIdentifier)
        assertEquals(true, result?.timestampFromMessage)
        val jalali = java.util.Calendar.getInstance().apply { timeInMillis = result!!.timestamp }
        assertEquals(1405, com.maliar.pro.utils.PersianCalendarHelper.gregorianToJalali(
            jalali.get(java.util.Calendar.YEAR), jalali.get(java.util.Calendar.MONTH) + 1,
            jalali.get(java.util.Calendar.DAY_OF_MONTH)
        ).first)
    }

    @Test fun parsesVipaadDateAndSenderlessAccountIdentifier() {
        val body = "777.888.18897286.1\\n+100,000\\n10/08_20:06\\nمانده: 23,339,906"
        val reference = com.maliar.pro.utils.PersianCalendarHelper.jalaliToGregorianMillis(1405, 10, 9)
        val result = BankSmsParser.parse(null, body, reference)
        assertEquals("5000114", result?.sender)
        assertEquals("777.888.18897286.1", result?.accountIdentifier)
        assertEquals(true, result?.timestampFromMessage)
        val jalali = com.maliar.pro.utils.PersianCalendarHelper.gregorianMillisToJalali(result!!.timestamp)
        assertEquals(1405, jalali.first)
        assertEquals(10, jalali.second)
        assertEquals(8, jalali.third)
    }

    @Test fun invalidEmbeddedDateFallsBackToInboxTimestamp() {
        val result = BankSmsParser.parse("Bank Mellat",
            "حساب4441854679 واریز10,000 مانده20,000 05/19/99-44:77", 123456L)
        assertEquals(123456L, result?.timestamp)
        assertEquals(false, result?.timestampFromMessage)
    }

    @Test fun قبضWordAloneDoesNotRejectARealBankTransaction() {
        val result = BankSmsParser.parse("Bank Mellat",
            "حساب4441854679 برداشت7,000 بابت قبض مانده20,000 05/10/09-10:19", 123456L)
        assertEquals(ParsedBankSms.Direction.EXPENSE, result?.direction)
    }

}

// Focused CI trigger for the explicit bank-fee debit regression cases.

// Trigger focused CI after explicit unlinked expense support.
