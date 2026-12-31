package com.maliar.pro.bankconnect

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IranianBankDirectoryTest {
    @Test fun mapsHistoricalMergedBankNamesToCurrentBank() {
        assertEquals("melli", IranianBankDirectory.detect("بانک آینده")?.id)
        assertEquals("melli", IranianBankDirectory.detect("مؤسسه اعتباری نور")?.id)
        assertEquals("sepah", IranianBankDirectory.detect("بانک قوامین")?.id)
        assertEquals("sepah", IranianBankDirectory.detect("بانک حکمت ایرانیان")?.id)
    }

    @Test fun keepsDistinctDigitalBrandPages() {
        assertEquals("blubank", IranianBankDirectory.detect("بلوبانک؛ خرید ۱۰۰۰۰۰")?.id)
        assertEquals("vipaad", IranianBankDirectory.detect("ویپاد؛ برداشت ۱۰۰۰۰۰")?.id)
    }

    @Test fun ambiguousMessageDoesNotGuessBank() {
        assertNull(IranianBankDirectory.detect("بانک ملت و بانک تجارت"))
    }

    @Test fun directoryHasStableUniqueIdentifiers() {
        val ids = IranianBankDirectory.banks.map { it.id }
        assertEquals(ids.size, ids.distinct().size)
        assertNull(IranianBankDirectory.find("ayandeh"))
    }
}
