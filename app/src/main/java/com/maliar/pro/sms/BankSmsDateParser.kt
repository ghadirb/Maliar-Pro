package com.maliar.pro.sms

import com.maliar.pro.utils.PersianCalendarHelper
import java.util.Calendar
import kotlin.math.abs

/** Parses date/time layouts used by supported Iranian bank SMS formats. */
object BankSmsDateParser {
    data class Result(val timestamp: Long, val fromMessage: Boolean)

    // Mellat: YY/MM/DD-HH:mm (e.g. 05/10/09-10:19 => 1405/10/09).
    private val mellatDate = Regex("""(?<![0-9])([0-9]{2})/([0-9]{2})/([0-9]{2})[-_ ]([0-9]{2}):([0-9]{2})(?![0-9])""")
    // Vipaad: MM/DD_HH:mm (e.g. 10/08_20:06 => 8 Dey, year inferred).
    private val shortDate = Regex("""(?<![0-9])([0-9]{1,2})/([0-9]{1,2})[_ ]([0-9]{2}):([0-9]{2})(?![0-9])""")

    fun parseTimestamp(body: String, fallbackTimestamp: Long): Result {
        val normalized = normalizeDigits(body)
        val mellat = mellatDate.find(normalized)
        if (mellat != null) {
            val year = 1400 + mellat.groupValues[1].toInt()
            val month = mellat.groupValues[2].toInt()
            val day = mellat.groupValues[3].toInt()
            val hour = mellat.groupValues[4].toInt()
            val minute = mellat.groupValues[5].toInt()
            return build(year, month, day, hour, minute)
                ?.let { Result(it, true) } ?: Result(fallbackTimestamp, false)
        }

        val short = shortDate.find(normalized)
        if (short != null) {
            val month = short.groupValues[1].toInt()
            val day = short.groupValues[2].toInt()
            val hour = short.groupValues[3].toInt()
            val minute = short.groupValues[4].toInt()
            val reference = Calendar.getInstance().apply { timeInMillis = fallbackTimestamp }
            val referenceYear = PersianCalendarHelper.gregorianToJalali(
                reference.get(Calendar.YEAR), reference.get(Calendar.MONTH) + 1,
                reference.get(Calendar.DAY_OF_MONTH)
            ).first
            val candidates = (referenceYear - 1..referenceYear + 1).mapNotNull {
                build(it, month, day, hour, minute)
            }
            return candidates.minByOrNull { abs(it - fallbackTimestamp) }
                ?.let { Result(it, true) } ?: Result(fallbackTimestamp, false)
        }
        return Result(fallbackTimestamp, false)
    }

    private fun build(year: Int, month: Int, day: Int, hour: Int, minute: Int): Long? {
        if (month !in 1..12 || hour !in 0..23 || minute !in 0..59) return null
        val maxDay = when (month) { in 1..6 -> 31; in 7..11 -> 30; else -> 30 }
        if (day !in 1..maxDay) return null
        return runCatching {
            val (gy, gm, gd) = PersianCalendarHelper.jalaliToGregorian(year, month, day)
            if (PersianCalendarHelper.gregorianToJalali(gy, gm, gd) != Triple(year, month, day)) return null
            Calendar.getInstance().apply {
                clear()
                isLenient = false
                set(gy, gm - 1, gd, hour, minute, 0)
            }.timeInMillis
        }.getOrNull()
    }

    private fun normalizeDigits(value: String): String = buildString(value.length) {
        value.forEach { ch ->
            append(when (ch) {
                in '۰'..'۹' -> ('0'.code + ch.code - '۰'.code).toChar()
                in '٠'..'٩' -> ('0'.code + ch.code - '٠'.code).toChar()
                else -> ch
            })
        }
    }
}
