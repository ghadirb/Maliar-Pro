package com.maliar.pro.database

import com.maliar.pro.utils.PersianCalendarHelper
import org.junit.Assert.assertEquals
import org.junit.Test

class FinancialReportTrendBucketsTest {

    @Test
    fun monthlyBucketsFollowJalaliMonthBoundariesIncludingEsfandLeapDay() {
        val anchor = PersianCalendarHelper.jalaliToGregorianMillis(1404, 1, 1)

        val ranges = FinancialReportTrendBuckets.ranges(ReportPeriod.MONTHLY, 3, anchor)

        assertEquals(3, ranges.size)
        assertEquals(
            PersianCalendarHelper.jalaliToGregorianMillis(1403, 10, 1),
            ranges[0].first
        )
        assertEquals(
            PersianCalendarHelper.jalaliToGregorianMillis(1403, 11, 1),
            ranges[0].second
        )
        assertEquals(
            PersianCalendarHelper.jalaliToGregorianMillis(1403, 11, 1),
            ranges[1].first
        )
        assertEquals(
            PersianCalendarHelper.jalaliToGregorianMillis(1403, 12, 1),
            ranges[1].second
        )
        assertEquals(
            PersianCalendarHelper.jalaliToGregorianMillis(1403, 12, 1),
            ranges[2].first
        )
        assertEquals(
            PersianCalendarHelper.jalaliToGregorianMillis(1404, 1, 1),
            ranges[2].second
        )
        assertEquals(30L * DAY_MILLIS, ranges[2].second - ranges[2].first)
    }

    @Test
    fun yearlyBucketsUseActualJalaliYearLengths() {
        val anchor = PersianCalendarHelper.jalaliToGregorianMillis(1405, 1, 1)

        val ranges = FinancialReportTrendBuckets.ranges(ReportPeriod.YEARLY, 2, anchor)

        assertEquals(2, ranges.size)
        assertEquals(
            366L * DAY_MILLIS,
            ranges[0].second - ranges[0].first
        )
        assertEquals(
            365L * DAY_MILLIS,
            ranges[1].second - ranges[1].first
        )
    }

    @Test
    fun dailyAndWeeklyBucketsRemainContiguousRollingWindows() {
        val anchor = 1_700_000_000_000L

        val daily = FinancialReportTrendBuckets.ranges(ReportPeriod.DAILY, 3, anchor)
        val weekly = FinancialReportTrendBuckets.ranges(ReportPeriod.WEEKLY, 2, anchor)

        assertEquals(3, daily.size)
        assertEquals(DAY_MILLIS, daily[0].second - daily[0].first)
        assertEquals(daily[0].second, daily[1].first)
        assertEquals(7L * DAY_MILLIS, weekly[0].second - weekly[0].first)
        assertEquals(weekly[0].second, weekly[1].first)
    }

    private companion object {
        const val DAY_MILLIS = 24L * 60 * 60 * 1000
    }
}
