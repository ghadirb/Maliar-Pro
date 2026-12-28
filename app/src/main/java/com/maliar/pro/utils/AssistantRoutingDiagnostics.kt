package com.maliar.pro.utils

import android.content.Context

/**
 * Privacy-preserving, on-device assistant routing counters.
 *
 * Only aggregate response-source counts are stored. No prompts, answers, names,
 * transaction values, account identifiers, or financial records are collected.
 * Nothing is uploaded or transmitted.
 */
class AssistantRoutingDiagnostics(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        PREFS_NAME, Context.MODE_PRIVATE
    )

    fun record(source: String) {
        val key = when (source) {
            "local" -> KEY_LOCAL
            "online" -> KEY_ONLINE
            "fallback" -> KEY_FALLBACK
            "system" -> KEY_SYSTEM
            else -> KEY_UNKNOWN
        }
        synchronized(LOCK) {
            preferences.edit().putLong(key, preferences.getLong(key, 0L) + 1L).apply()
        }
    }

    fun summary(): String {
        val local = preferences.getLong(KEY_LOCAL, 0L)
        val online = preferences.getLong(KEY_ONLINE, 0L)
        val fallback = preferences.getLong(KEY_FALLBACK, 0L)
        val system = preferences.getLong(KEY_SYSTEM, 0L)
        val unknown = preferences.getLong(KEY_UNKNOWN, 0L)
        val total = local + online + fallback + system + unknown
        return "گزارش مسیر پاسخ‌های دستیار (آمار محلی همین دستگاه)\n" +
            "• پاسخ از محاسبات و داده‌های برنامه: $local\n" +
            "• پاسخ مدل آنلاین: $online\n" +
            "• پاسخ جایگزین پس از ناموفق بودن مدل آنلاین: $fallback\n" +
            "• پیام‌های سیستمی: $system\n" +
            "• موارد نامشخص: $unknown\n" +
            "• مجموع پاسخ‌ها: $total\n\n" +
            "حریم خصوصی: فقط شمارنده‌ها ذخیره می‌شوند؛ متن سؤال و پاسخ، نام اشخاص، مبلغ‌ها و اطلاعات مالی ثبت یا ارسال نمی‌شوند."
    }

    companion object {
        private const val PREFS_NAME = "maliar_assistant_routing_metrics"
        private const val KEY_LOCAL = "local_count"
        private const val KEY_ONLINE = "online_count"
        private const val KEY_FALLBACK = "fallback_count"
        private const val KEY_SYSTEM = "system_count"
        private const val KEY_UNKNOWN = "unknown_count"
        private val LOCK = Any()
    }
}
