package com.maliar.pro.database

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MarketPriceTrendAssistantIntentTest {
    @Test fun recognizesTrendQuestions() {
        assertTrue(MarketPriceTrendAssistant.isIntent("قیمت عمده کالای لپ‌تاپ نسبت به دفعه قبل چقدر تغییر کرده؟"))
        assertTrue(MarketPriceTrendAssistant.isIntent("روند قیمت خرده کالای گوشی را بررسی کن"))
    }

    @Test fun doesNotTreatManualPriceWritesAsTrendQuestions() {
        assertFalse(MarketPriceTrendAssistant.isIntent("قیمت عمده کالای لپ‌تاپ را ۲۵ میلیون تومان ثبت کن"))
        assertFalse(MarketPriceTrendAssistant.isIntent("قیمت خرده کالای گوشی را ۱۵ میلیون تومان اضافه کن"))
    }

    @Test fun ignoresUnrelatedMessages() {
        assertFalse(MarketPriceTrendAssistant.isIntent("موجودی کالای لپ‌تاپ چقدر است؟"))
        assertFalse(MarketPriceTrendAssistant.isIntent("قیمت کالای لپ‌تاپ"))
    }
}
