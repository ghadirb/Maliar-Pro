package com.maliar.pro.database

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.flow.first

/** Local, read-only natural-language answers for market quote history. */
object MarketPriceTrendAssistant {
    private val questionTerms = listOf(
        "روند", "نسبت به دفعه قبل", "نسبت به قبل", "تغییر کرده", "تغییر قیمت",
        "چقدر تغییر", "درصد تغییر", "افزایش قیمت", "کاهش قیمت"
    )

    fun isIntent(message: String): Boolean {
        val normalized = normalize(message)
        if (!normalized.contains("قیمت")) return false
        if (listOf("ثبت کن", "اضافه کن", "وارد کن", "ذخیره کن").any { normalized.contains(it) }) return false
        return questionTerms.any { normalized.contains(it) }
    }

    suspend fun answer(message: String, manager: MarketAssistantManager): String {
        val normalized = normalize(message)
        val type = when {
            normalized.contains("عمده") -> "WHOLESALE"
            normalized.contains("خرده") -> "RETAIL"
            else -> return "برای بررسی روند، نوع قیمت را مشخص کنید: عمده یا خرده. این بررسی فقط سوابق ثبت‌شده را می‌خواند."
        }
        val products = manager.products().first()
        val matches = products.filter { product ->
            val name = normalize(product.name)
            name.isNotBlank() && normalized.contains(name)
        }
        if (matches.size != 1) {
            return if (matches.isEmpty()) {
                "نام کالا در سوابق قیمت پیدا نشد. نام دقیق کالای ثبت‌شده را وارد کنید؛ هیچ داده‌ای تغییر نکرد."
            } else {
                "چند کالا با این نام تطبیق دارند: " + matches.take(5).joinToString("، ") { it.name } +
                    ". نام دقیق‌تر را وارد کنید؛ هیچ داده‌ای تغییر نکرد."
            }
        }

        val product = matches.single()
        val quotes = manager.quotes(product.id).first()
        val trend = MarketPriceTrendCalculator.calculate(quotes, type)
        val label = if (type == "WHOLESALE") "عمده" else "خرده"
        if (trend == null) {
            val count = quotes.count { it.priceType == type && it.price.isFinite() && it.price > 0.0 }
            return "برای کالای «\${product.name}» سابقه کافی برای محاسبه روند قیمت $label وجود ندارد. " +
                "تعداد ثبت‌های معتبر: $count؛ حداقل دو ثبت لازم است. هیچ عددی حدس زده نشد."
        }

        val valid = quotes.filter { it.priceType == type && it.price.isFinite() && it.price > 0.0 }
            .sortedWith(compareByDescending<MarketPriceQuote> { it.checkedAt }.thenByDescending { it.id })
            .take(2)
        val current = valid[0]
        val previous = valid[1]
        val direction = when (trend.direction) {
            MarketPriceTrend.Direction.UP -> "افزایش"
            MarketPriceTrend.Direction.DOWN -> "کاهش"
            MarketPriceTrend.Direction.STABLE -> "بدون تغییر"
        }
        val change = com.maliar.pro.utils.CurrencyFormatter.format(kotlin.math.abs(trend.change), "")
        val percent = String.format(Locale.US, "%.1f", kotlin.math.abs(trend.changePercent))
        val currentPrice = com.maliar.pro.utils.CurrencyFormatter.format(current.price, "")
        val previousPrice = com.maliar.pro.utils.CurrencyFormatter.format(previous.price, "")
        val dateFormat = SimpleDateFormat("yyyy/MM/dd HH:mm", Locale.US)
        val currentDate = dateFormat.format(Date(current.checkedAt))
        val previousDate = dateFormat.format(Date(previous.checkedAt))
        return buildString {
            append("روند قیمت $label کالای «\${product.name}» بر اساس دو ثبت معتبر اخیر:\n")
            append("قیمت قبلی: $previousPrice تومان · $previousDate · \${previous.source}\n")
            append("قیمت جدید: $currentPrice تومان · $currentDate · \${current.source}\n")
            append("نتیجه: $direction به میزان $change تومان ($percent٪).\n")
            append("این پاسخ فقط از تاریخچه قیمت بازار محاسبه شده است؛ قیمت معاملات خرید و فروش و موجودی تغییر نکرده‌اند.")
        }
    }

    private fun normalize(value: String): String = value.trim().lowercase()
        .replace('ي', 'ی').replace('ك', 'ک')
        .replace(Regex("[\\u064B-\\u065F\\u0670]"), "")
        .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
        .replace(Regex("\\s+"), " ")
        .trim()
}
