package com.maliar.pro.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface BankDirectoryDao {
    @Query("SELECT * FROM bank_sms_account_connections ORDER BY bankName, maskedAccount")
    suspend fun getAllConnections(): List<BankSmsAccountConnection>

    @Query("SELECT * FROM bank_sms_account_connections WHERE bankId = :bankId ORDER BY maskedAccount")
    suspend fun getConnectionsForBank(bankId: String): List<BankSmsAccountConnection>

    @Query("SELECT * FROM bank_sms_account_connections WHERE id = :id LIMIT 1")
    suspend fun getConnection(id: String): BankSmsAccountConnection?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveConnection(connection: BankSmsAccountConnection)

    @Query("DELETE FROM bank_sms_account_connections WHERE id = :id")
    suspend fun deleteConnection(id: String)

    @Query("SELECT * FROM bank_sms_personal_templates WHERE bankId = :bankId AND enabled = 1 ORDER BY updatedAt DESC")
    suspend fun getTemplatesForBank(bankId: String): List<BankSmsPersonalTemplate>

    @Query("SELECT * FROM bank_sms_personal_templates WHERE id = :id LIMIT 1")
    suspend fun getTemplate(id: String): BankSmsPersonalTemplate?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun saveTemplate(template: BankSmsPersonalTemplate)

    @Query("UPDATE bank_sms_personal_templates SET enabled = 0, updatedAt = :updatedAt WHERE id = :id")
    suspend fun disableTemplate(id: String, updatedAt: Long = System.currentTimeMillis())

    @Query("DELETE FROM bank_sms_personal_templates WHERE id = :id")
    suspend fun deleteTemplate(id: String)
}
