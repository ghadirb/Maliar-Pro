package com.maliar.pro.bankconnect

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankSmsTemplateCatalogValidationTest {
    @Test fun acceptsBoundedDeclarativeTemplateForKnownBank() {
        assertTrue(
            BankSmsTemplateCatalogRepository.isValidTemplate(
                BankSmsRemoteTemplate(
                    id = "mellat-template-1",
                    bankId = "mellat",
                    bankName = "بانک ملت",
                    label = "قالب پایه ملت",
                    senderKey = "bankmellat",
                    amountMarker = "مبلغ",
                    balanceMarker = "مانده",
                    accountMarker = "حساب",
                    incomingMarkers = "واریز|دریافت",
                    outgoingMarkers = "برداشت|خرید",
                    amountUnit = "RIAL",
                    currencyCode = "IRR"
                )
            )
        )
    }

    @Test fun rejectsUnknownBankAndUnboundedFields() {
        val valid = BankSmsRemoteTemplate(
            id = "test-1", bankId = "mellat", bankName = "بانک ملت", label = "قالب تست",
            senderKey = "bankmellat", amountMarker = "مبلغ", balanceMarker = "مانده",
            accountMarker = "حساب", incomingMarkers = "واریز", outgoingMarkers = "برداشت",
            amountUnit = "RIAL", currencyCode = "IRR"
        )
        assertFalse(BankSmsTemplateCatalogRepository.isValidTemplate(valid.copy(bankId = "unknown")))
        assertFalse(BankSmsTemplateCatalogRepository.isValidTemplate(valid.copy(amountMarker = "x".repeat(81))))
        assertFalse(BankSmsTemplateCatalogRepository.isValidTemplate(valid.copy(incomingMarkers = "x".repeat(301))))
        assertFalse(BankSmsTemplateCatalogRepository.isValidTemplate(valid.copy(currencyCode = "SCRIPT")))
    }

    @Test fun markerTextIsNotAnExecutablePattern() {
        val template = BankSmsRemoteTemplate(
            id = "literal-marker", bankId = "mellat", bankName = "بانک ملت", label = "قالب متن",
            senderKey = "bankmellat", amountMarker = ".*", balanceMarker = "", accountMarker = "",
            incomingMarkers = "واریز", outgoingMarkers = "برداشت", amountUnit = "UNKNOWN",
            currencyCode = "UNKNOWN"
        )
        assertTrue(BankSmsTemplateCatalogRepository.isValidTemplate(template))
        assertFalse(
            BankSmsSmartParser.extractNumberAfterMarker(
                "واریز مبلغ 100000", template.amountMarker
            ) != null
        )
    }
}
