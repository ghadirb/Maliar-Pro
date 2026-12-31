package com.maliar.pro.bankconnect

import android.content.Context
import com.google.gson.Gson
import com.maliar.pro.database.BankSmsPersonalTemplate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

data class BankSmsRemoteTemplate(
    val id: String = "",
    val bankId: String = "",
    val bankName: String = "",
    val label: String = "",
    val senderKey: String = "",
    val amountMarker: String = "",
    val balanceMarker: String = "",
    val accountMarker: String = "",
    val incomingMarkers: String = "",
    val outgoingMarkers: String = "",
    val amountUnit: String = "UNKNOWN",
    val currencyCode: String = "UNKNOWN",
    val enabled: Boolean = true
)

data class BankSmsRemotePrivacy(
    val smsUpload: Boolean = false,
    val rawSmsStorage: Boolean = false,
    val templateFormat: String = ""
)

data class BankSmsRemoteCatalog(
    val schemaVersion: Int = 0,
    val catalogVersion: Int = 0,
    val updatedAt: String = "",
    val privacy: BankSmsRemotePrivacy = BankSmsRemotePrivacy(),
    val templates: List<BankSmsRemoteTemplate> = emptyList()
)

/**
 * Fetches declarative template metadata only. The request never contains SMS content,
 * account identifiers, device identifiers or any user data. Refresh is manual only.
 */
object BankSmsTemplateCatalogRepository {
    const val CATALOG_URL =
        "https://raw.githubusercontent.com/ghadirb/Maliar-Pro/feature/bank-directory-smart-sms/bank-templates/catalog.json"

    private const val PREFS_NAME = "bank_sms_remote_catalog"
    private const val JSON_KEY = "catalog_json"
    private const val VERSION_KEY = "catalog_version"
    private const val MAX_CATALOG_BYTES = 256 * 1024
    private const val MAX_TEMPLATES = 200
    private val gson = Gson()

    fun cachedVersion(context: Context): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(VERSION_KEY, 0)

    fun getTemplates(context: Context, bankId: String): List<BankSmsPersonalTemplate> {
        val json = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(JSON_KEY, null) ?: return emptyList()
        val catalog = runCatching { gson.fromJson(json, BankSmsRemoteCatalog::class.java) }.getOrNull()
            ?: return emptyList()
        return catalog.templates.asSequence()
            .filter { it.enabled && it.bankId == bankId && isValidTemplate(it) }
            .map { remote ->
                BankSmsPersonalTemplate(
                    id = "remote:" + remote.id,
                    bankId = remote.bankId,
                    bankName = remote.bankName.take(100),
                    label = remote.label.take(120),
                    senderKey = IranianBankDirectory.normalize(remote.senderKey),
                    amountMarker = remote.amountMarker.take(80),
                    balanceMarker = remote.balanceMarker.take(80),
                    accountMarker = remote.accountMarker.take(80),
                    incomingMarkers = remote.incomingMarkers.take(300),
                    outgoingMarkers = remote.outgoingMarkers.take(300),
                    amountUnit = remote.amountUnit,
                    currencyCode = remote.currencyCode,
                    enabled = true
                )
            }.toList()
    }

    suspend fun refresh(context: Context): Int = withContext(Dispatchers.IO) {
        require(CATALOG_URL.startsWith("https://")) { "Catalog endpoint must use HTTPS" }
        val client = OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .callTimeout(15, TimeUnit.SECONDS)
            .build()
        val request = Request.Builder()
            .url(CATALOG_URL)
            .header("Accept", "application/json")
            .header("Cache-Control", "no-cache")
            .get()
            .build()

        client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "HTTP " + response.code }
            val body = response.body ?: error("Empty catalog response")
            val declaredLength = body.contentLength()
            require(declaredLength < 0L || declaredLength <= MAX_CATALOG_BYTES) { "Catalog exceeds size limit" }

            val output = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buffer = ByteArray(8192)
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    require(output.size() + count <= MAX_CATALOG_BYTES) { "Catalog exceeds size limit" }
                    output.write(buffer, 0, count)
                }
            }

            val json = output.toString(Charsets.UTF_8.name())
            val catalog = gson.fromJson(json, BankSmsRemoteCatalog::class.java)
                ?: error("Invalid catalog JSON")
            require(catalog.schemaVersion == 1) { "Unsupported catalog schema" }
            require(catalog.catalogVersion >= 1) { "Invalid catalog version" }
            require(catalog.templates.size <= MAX_TEMPLATES) { "Too many templates" }
            require(!catalog.privacy.smsUpload && !catalog.privacy.rawSmsStorage) {
                "Catalog cannot enable SMS upload or raw SMS storage"
            }
            val validTemplates = catalog.templates.filter { isValidTemplate(it) }
            val sanitized = catalog.copy(templates = validTemplates)
            val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            val currentVersion = prefs.getInt(VERSION_KEY, 0)
            require(catalog.catalogVersion >= currentVersion) { "Catalog downgrade refused" }
            check(
                prefs.edit()
                    .putString(JSON_KEY, gson.toJson(sanitized))
                    .putInt(VERSION_KEY, catalog.catalogVersion)
                    .commit()
            ) { "Unable to persist catalog cache" }
            validTemplates.size
        }
    }

    internal fun isValidTemplate(template: BankSmsRemoteTemplate): Boolean {
        if (!template.id.matches(Regex("""[A-Za-z0-9._-]{1,80}"""))) return false
        if (IranianBankDirectory.find(template.bankId) == null) return false
        if (template.bankName.isBlank() || template.bankName.length > 100) return false
        if (template.label.isBlank() || template.label.length > 120) return false
        if (template.senderKey.length > 120) return false
        if (template.amountMarker.length > 80 ||
            template.balanceMarker.length > 80 ||
            template.accountMarker.length > 80) return false
        if (template.incomingMarkers.length > 300 || template.outgoingMarkers.length > 300) return false
        if (template.amountUnit !in setOf("RIAL", "TOMAN", "UNKNOWN")) return false
        if (template.currencyCode !in setOf("IRR", "USD", "EUR", "AED", "UNKNOWN")) return false
        return true
    }
}
