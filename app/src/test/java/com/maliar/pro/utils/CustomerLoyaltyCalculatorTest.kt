package com.maliar.pro.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class CustomerLoyaltyCalculatorTest {
    @Test fun awardsOnePointPerHundredThousandTomanOfNetSale() {
        assertEquals(0, CustomerLoyaltyCalculator.pointsForSale(99_999.0))
        assertEquals(1, CustomerLoyaltyCalculator.pointsForSale(100_000.0))
        assertEquals(2, CustomerLoyaltyCalculator.pointsForSale(299_999.0))
    }

    @Test fun partialReturnsReverseOnlyThePointsNoLongerSupportedByNetRevenue() {
        assertEquals(1, CustomerLoyaltyCalculator.pointsToReverse(
            saleAmount = 250_000.0, previouslyReturnedRevenue = 0.0,
            currentReturnedRevenue = 100_000.0, originallyEarnedPoints = 2,
            alreadyReversedPoints = 0
        ))
        assertEquals(1, CustomerLoyaltyCalculator.pointsToReverse(
            saleAmount = 250_000.0, previouslyReturnedRevenue = 100_000.0,
            currentReturnedRevenue = 100_000.0, originallyEarnedPoints = 2,
            alreadyReversedPoints = 1
        ))
    }

    @Test fun neverReversesMoreThanAwardedAndHandlesFullyReturnedSale() {
        assertEquals(2, CustomerLoyaltyCalculator.pointsToReverse(
            saleAmount = 200_000.0, previouslyReturnedRevenue = 0.0,
            currentReturnedRevenue = 200_000.0, originallyEarnedPoints = 2,
            alreadyReversedPoints = 0
        ))
        assertEquals(0, CustomerLoyaltyCalculator.pointsToReverse(
            saleAmount = 100_000.0, previouslyReturnedRevenue = 100_000.0,
            currentReturnedRevenue = 0.0, originallyEarnedPoints = 1,
            alreadyReversedPoints = 1
        ))
    }
}
