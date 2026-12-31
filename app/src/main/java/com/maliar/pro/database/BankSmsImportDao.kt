package com.maliar.pro.database

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Update

/** Minimal local audit row; it stores no SMS body or sender text. */
@Entity(tableName = "bank_sms_import_records")
data class BankSmsImportRecord(
    @PrimaryKey val fingerprint: String,
    val accountId: Long?,
    val transactionTimestamp: Long,
    val transactionImported: Boolean,
    val recordedAt: Long = System.currentTimeMillis()
)

/** Last bank balance explicitly accepted by the user for each linked bank account. */
@Entity(tableName = "bank_sms_account_sync")
data class BankSmsAccountSyncState(
    @PrimaryKey val accountId: Long,
    val lastBalanceTimestamp: Long,
    val balanceToman: Double
)

@Dao
interface BankSmsImportDao {
    @Query("SELECT * FROM bank_sms_import_records WHERE fingerprint = :fingerprint LIMIT 1")
    suspend fun getRecord(fingerprint: String): BankSmsImportRecord?

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertRecord(record: BankSmsImportRecord): Long

    @Update
    suspend fun updateRecord(record: BankSmsImportRecord)

    @Query("SELECT * FROM bank_sms_account_sync WHERE accountId = :accountId LIMIT 1")
    suspend fun getAccountSyncState(accountId: Long): BankSmsAccountSyncState?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveAccountSyncState(state: BankSmsAccountSyncState)
}
