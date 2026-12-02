package jp.a09848281.wifilab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class QuotaPolicyTest {
    @Test
    fun oneMegabyteUsesDecimalBytes() {
        assertEquals(1_000_000L, QuotaPolicy.megabytesToBytes(1.0))
    }

    @Test
    fun receivedAndTransmittedBytesAreAdded() {
        val result = QuotaPolicy.evaluate(
            UsageSnapshot(receivedBytes = 600_000L, transmittedBytes = 399_999L),
            1_000_000L
        )
        assertEquals(999_999L, result.usedBytes)
        assertEquals(1L, result.remainingBytes)
        assertFalse(result.reached)
    }

    @Test
    fun quotaTripsAtExactBoundary() {
        val result = QuotaPolicy.evaluate(
            UsageSnapshot(receivedBytes = 600_000L, transmittedBytes = 400_000L),
            1_000_000L
        )
        assertEquals(1_000_000L, result.usedBytes)
        assertEquals(0L, result.remainingBytes)
        assertTrue(result.reached)
    }

    @Test(expected = IllegalArgumentException::class)
    fun negativeCountersAreRejected() {
        QuotaPolicy.evaluate(UsageSnapshot(-1L, 0L), 1_000_000L)
    }
}
