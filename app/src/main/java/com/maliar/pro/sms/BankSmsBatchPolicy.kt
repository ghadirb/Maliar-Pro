package com.maliar.pro.sms

/**
 * Conservative policy for syncing a bank balance from an explicitly shared batch.
 * The share payload does not reliably contain the original SMS timestamp, so only
 * the final item selected by the user can be considered the newest candidate.
 */
object BankSmsBatchPolicy {
    fun canAutoSyncLastBalance(
        enabled: Boolean,
        selectedIndex: Int,
        selectedCount: Int,
        hasParsedBalance: Boolean,
        hasMappedBankAccount: Boolean
    ): Boolean {
        return enabled &&
            selectedCount > 0 &&
            selectedIndex == selectedCount - 1 &&
            hasParsedBalance &&
            hasMappedBankAccount
    }
}
