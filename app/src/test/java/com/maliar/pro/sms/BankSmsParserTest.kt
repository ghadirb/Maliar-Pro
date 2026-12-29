package com.maliar.pro.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankSmsParserTest {
    @Test fun parsesPersianDigitDeposit() {
        val result = BankSmsParser.parse("50001", "واریز به حساب مبلغ ۱,۲۵۰,۰۰۰ ریال مانده ۳,۰۰۰,۰۰۰", 123L)
        assertEquals(1_250_000L, result?.amount)
        assertEquals(ParsedBankSms.Direction.INCOME, result?.direction)
    }

    @Test fun parsesArabicDigitPurchaseAsExpense() {
        val result = BankSmsParser.parse("50001", "خرید کارت مبلغ ٢٥٠,٠٠٠ ریال", 456L)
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

    @Test fun ignoresNamedSenderEvenWhenBodyLooksFinancial() {
        assertNull(BankSmsParser.parse(
            "ServiceCenter", "واریز به حساب مبلغ ۱۰۰۰۰۰ ریال", 789L
        ))
    }

    @Test fun ignoresAmbiguousIncomeAndExpenseMessage() {
        assertNull(BankSmsParser.parse(
            "50001", "واریز به حساب و برداشت از کارت مبلغ ۱۰۰۰۰۰ ریال", 789L
        ))
    }
}
