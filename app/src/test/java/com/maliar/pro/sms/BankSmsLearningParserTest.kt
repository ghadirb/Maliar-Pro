package com.maliar.pro.sms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class BankSmsLearningParserTest {
    @Test fun parsesLearnedPersianDigitDepositAndBalance() {
        val rule = BankSmsLearningRule(
            senderKey = BankSmsLearningParser.normalizeSender("Bank Example"),
            senderLabel = "Bank Example",
            amountMarker = "واریز مبلغ",
            direction = "INCOME",
            amountUnit = "RIAL",
            balanceMarker = "مانده"
        )
        val parsed = BankSmsLearningParser.parse(
            "Bank Example",
            "واریز مبلغ ۱,۲۵۰,۰۰۰ ریال؛ مانده ۳,۰۰۰,۰۰۰",
            123L,
            rule
        )
        assertEquals(1_250_000L, parsed?.amount)
        assertEquals(ParsedBankSms.Direction.INCOME, parsed?.direction)
        assertEquals(3_000_000L, parsed?.balanceRial)
    }

    @Test fun parsesLearnedTomanExpenseAndConvertsToRial() {
        val rule = BankSmsLearningRule(
            senderKey = BankSmsLearningParser.normalizeSender("500099"),
            senderLabel = "500099",
            amountMarker = "برداشت",
            direction = "EXPENSE",
            amountUnit = "TOMAN",
            balanceMarker = ""
        )
        val parsed = BankSmsLearningParser.parse(
            "500099",
            "برداشت ۲۵۰,۰۰۰ تومان",
            456L,
            rule
        )
        assertEquals(2_500_000L, parsed?.amount)
        assertEquals(ParsedBankSms.Direction.EXPENSE, parsed?.direction)
        assertNull(parsed?.balanceRial)
    }

    @Test fun rejectsDifferentSender() {
        val rule = BankSmsLearningRule(
            senderKey = BankSmsLearningParser.normalizeSender("500099"),
            senderLabel = "500099",
            amountMarker = "مبلغ",
            direction = "INCOME"
        )
        assertNull(
            BankSmsLearningParser.parse(
                "500098",
                "واریز مبلغ ۱۰۰۰۰۰ ریال",
                1L,
                rule
            )
        )
    }

    @Test fun rejectsMessageWithoutLearnedMarker() {
        val rule = BankSmsLearningRule(
            senderKey = BankSmsLearningParser.normalizeSender("500099"),
            senderLabel = "500099",
            amountMarker = "مبلغ",
            direction = "INCOME"
        )
        assertNull(
            BankSmsLearningParser.parse(
                "500099",
                "پیامک خوش آمدگویی",
                1L,
                rule
            )
        )
    }
}
