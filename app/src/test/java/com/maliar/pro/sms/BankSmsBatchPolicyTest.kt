package com.maliar.pro.sms

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BankSmsBatchPolicyTest {
    @Test fun allowsOnlyFinalSelectedMessageWhenAllSafetyConditionsHold() {
        assertTrue(
            BankSmsBatchPolicy.canAutoSyncLastBalance(
                enabled = true,
                selectedIndex = 2,
                selectedCount = 3,
                hasParsedBalance = true,
                hasMappedBankAccount = true
            )
        )
    }

    @Test fun rejectsEarlierMessageInBatch() {
        assertFalse(
            BankSmsBatchPolicy.canAutoSyncLastBalance(true, 0, 3, true, true)
        )
    }

    @Test fun rejectsWhenFeatureIsOffOrBalanceIsMissing() {
        assertFalse(BankSmsBatchPolicy.canAutoSyncLastBalance(false, 0, 1, true, true))
        assertFalse(BankSmsBatchPolicy.canAutoSyncLastBalance(true, 0, 1, false, true))
    }

    @Test fun rejectsUnmappedOrNonBankAccount() {
        assertFalse(BankSmsBatchPolicy.canAutoSyncLastBalance(true, 0, 1, true, false))
    }
}
