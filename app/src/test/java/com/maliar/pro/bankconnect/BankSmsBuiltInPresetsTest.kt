package com.maliar.pro.bankconnect

import org.junit.Assert.assertEquals
import org.junit.Test

class BankSmsBuiltInPresetsTest {
    @Test fun hasSeparateEvidenceForMellatAndVipaadProfiles() {
        val mellat = BankSmsBuiltInPresets.forBank("mellat").single()
        val vipaad = BankSmsBuiltInPresets.forBank("vipaad").single()
        assertEquals(BankSmsPresetEvidence.PREVIOUS_IMPORTER_TESTED, mellat.evidence)
        assertEquals(BankSmsPresetEvidence.PREVIOUS_IMPORTER_TESTED, vipaad.evidence)
    }

    @Test fun labelsSyntheticOnlyProfilesAsNeedingConfirmation() {
        val melli = BankSmsBuiltInPresets.forBank("melli").single()
        assertEquals(BankSmsPresetEvidence.SYNTHETIC_ONLY, melli.evidence)
        assertEquals(false, BankSmsBuiltInPresets.hasSpecificPreset("unknown-bank"))
    }
}
