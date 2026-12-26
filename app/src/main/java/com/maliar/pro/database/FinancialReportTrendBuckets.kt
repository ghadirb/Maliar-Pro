package com.maliar.pro.database

import com.maliar.pro.utils.PersianCalendarHelper
import java.util.Calendar

/**
 * Calendar-aligned ranges for financial report trend charts.
 *
 * Monthly and yearly buckets follow Jalali calendar boundaries rather than fixed
 * 30/365-day durations. Daily and weekly trends remain rolling windows.
 */
internal object FinancialReportTrendBuckets {
    fun ranges(period: ReportPeriod, buckets: Int, anchorEnd: Long): List<Pair<Long, Long>> {
        if (buckets <= 0) return emptyList()
        return when (period) {
            ReportPeriod.MONTHLY -> monthlyRanges(buckets, anchorEnd)
            ReportPeriod.YEARLY -> yearlyRanges(buckets, anchorEnd)
            ReportPeriod.DAILY, ReportPeriod.WEEKLY -> {
                val duration = if (period == ReportPeriod.DAILY) DAY_MILLIS else 7L * DAY_MILLIS
                (buckets - 1 downTo 0).map { index ->
                    val end = anchorEnd - index * duration
                    (end - duration) to end
                }
            }
        }
    }

    private fun monthlyRanges(buckets: Int, anchorEnd: Long): List<Pair<Long, Long>> {
        val (year, month, _) = PersianCalendarHelper.gregorianMillisToJalali(anchorEnd - 1L)
        return (buckets - 1 downTo 0).map { offset ->
            val absoluteMonth = year * 12 + (month - 1) - offset
            val bucketYear = Math.floorDiv(absoluteMonth, 12)
            val bucketMonth = Math.floorMod(absoluteMonth, 12) + 1
            val nextYear = if (bucketMonth == 12) bucketYear + 1 else bucketYear
            val nextMonth = if (bucketMonth == 12) 1 else bucketMonth + 1
            PersianCalendarHelper.jalaliToGregorianMillis(bucketYear, bucketMonth, 1) to
                PersianCalendarHelper.jalaliToGregorianMillis(nextYear, nextMonth, 1)
        }
    }

    private fun yearlyRanges(buckets: Int, anchorEnd: Long): List<Pair<Long, Long>> {
        val (year, _, _) = PersianCalendarHelper.gregorianMillisToJalali(anchorEnd - 1L)
        return (buckets - 1 downTo 0).map { offset ->
            val bucketYear = year - offset
            PersianCalendarHelper.jalaliToGregorianMillis(bucketYear, 1, 1) to
                PersianCalendarHelper.jalaliToGregorianMillis(bucketYear + 1, 1, 1)
        }
    }

    private const val DAY_MILLIS = 24L * 60 * 60 * 1000
}
