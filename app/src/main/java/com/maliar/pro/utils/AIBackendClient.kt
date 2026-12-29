package com.maliar.pro.utils

import android.content.Context
import android.util.Base64
import com.maliar.pro.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Single client for the server-side AI proxy. Provider credentials are deliberately
 * absent from the APK; the server selects the provider and injects its secret key.
 */
object AIBackendClient {
    private const val CONNECT_TIMEOUT_MS = 20_000
    private const val READ_TIMEOUT_MS = 60_000

    private fun endpoint(path: String): String {
        val root = BuildConfig.AI_BACKEND_URL.trimEnd('/')
        return if (root.contains("script.google.com", ignoreCase = true)) {
            val route = when (path) {
                "/ai/chat" -> "aiChat"
                "/ai/stt" -> "aiStt"
                "/ai/tts" -> "aiTts"
                else -> path.trim('/').replace('/', '_')
            }
            root + if (root.contains("?")) "&path=$route" else "?path=$route"
        } else {
            root + path
        }
    }

    private fun open(context: Context, path: String): HttpURLConnection? {
        val root = BuildConfig.AI_BACKEND_URL.trimEnd('/')
        if (root.isBlank() || root.contains("CHANGE-ME", ignoreCase = true)) return null
        return (URL(endpoint(path)).openConnection() as HttpURLConnection).apply {
            requestMethod = "POST"
            doOutput = true
            connectTimeout = CONNECT_TIMEOUT_MS
            readTimeout = READ_TIMEOUT_MS
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json")
            setRequestProperty("X-Maliar-Device-Id", PreferencesManager(context).getOrCreateDeviceId())
        }
    }

    suspend fun chat(
        context: Context,
        messages: JSONArray,
        maxTokens: Int = 500,
        temperature: Double = 0.7
    ): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = open(context, "/ai/chat") ?: return@runCatching null
            val body = JSONObject()
                .put("deviceId", PreferencesManager(context).getOrCreateDeviceId())
                .put("messages", messages)
                .put("maxTokens", maxTokens)
                .put("temperature", temperature)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val raw = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
            val json = runCatching { JSONObject(raw) }.getOrNull()
            val text = json?.optString("text")?.trim().orEmpty()
            if (status in 200..299 && text.isNotBlank()) return@runCatching text
            when (json?.optString("error")) {
                "ai_provider_not_configured" -> "سرویس هوش مصنوعی مالیار روی سرور پیکربندی نشده است؛ مدیر سامانه باید کلید سرویس را در تنظیمات محرمانه سرور ثبت کند. نیازی به کلید شخصی در گوشی نیست."
                "ai_daily_limit_reached" -> "سهمیه رایگان هوش مصنوعی تمام شده است؛ برای استفاده بیشتر اشتراک پرمیوم را فعال کنید."
                "unknown_path" -> "مسیر هوش مصنوعی روی سرور فعال نیست؛ اسکریپت مرکزی باید به‌روزرسانی شود."
                else -> "سرور مالیار پاسخ هوش مصنوعی دریافت نکرد (کد HTTP: $status). تنظیمات سرویس‌دهنده و اتصال سرور باید بررسی شود."
            }
        }.getOrElse { e ->
            android.util.Log.e("AIBackendClient", "Shared AI request failed", e)
            "ارتباط اینترنت با سرور هوش مصنوعی برقرار نشد. اتصال را بررسی و دوباره تلاش کنید."
        }
    }

    suspend fun transcribe(context: Context, audioFile: File): String? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = open(context, "/ai/stt") ?: return@runCatching null
            val encoded = Base64.encodeToString(audioFile.readBytes(), Base64.NO_WRAP)
            val body = JSONObject()
                .put("deviceId", PreferencesManager(context).getOrCreateDeviceId())
                .put("audioBase64", encoded)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) return@runCatching null
            JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optString("text").trim().takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    suspend fun synthesize(context: Context, text: String): File? = withContext(Dispatchers.IO) {
        runCatching {
            val connection = open(context, "/ai/tts") ?: return@runCatching null
            val body = JSONObject()
                .put("deviceId", PreferencesManager(context).getOrCreateDeviceId())
                .put("text", text)
            connection.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
            if (connection.responseCode !in 200..299) return@runCatching null
            val encoded = JSONObject(connection.inputStream.bufferedReader().use { it.readText() })
                .optString("audioBase64").takeIf { it.isNotBlank() } ?: return@runCatching null
            File(context.cacheDir, "reminder_tts_${System.currentTimeMillis()}.mp3").also {
                it.writeBytes(Base64.decode(encoded, Base64.DEFAULT))
                if (it.length() == 0L) it.delete()
            }.takeIf { it.exists() && it.length() > 0 }
        }.getOrNull()
    }
}
