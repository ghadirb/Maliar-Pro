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

    @Test fun ignoresOneTimePassword() {
        assertNull(BankSmsParser.parse("50001", "رمز پویا خرید شما ۱۲۳۴۵۶", 789L))
    }

    @Test fun ignoresNonBankMessage() {
        assertNull(BankSmsParser.parse("Friend", "دوستت پرداخت مبلغ 100000 را انجام داد", 789L))
    }
}
