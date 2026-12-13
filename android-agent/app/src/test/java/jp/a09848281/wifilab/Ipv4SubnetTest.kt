package jp.a09848281.wifilab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Ipv4SubnetTest {
    private fun text(bytes: ByteArray) = bytes.joinToString(".") { (it.toInt() and 0xff).toString() }

    @Test fun private24Returns254UsableHosts() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(192.toByte(), 168.toByte(), 10, 42), 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.10.1", text(hosts.first()))
        assertEquals("192.168.10.254", text(hosts.last()))
    }

    @Test fun doesNotIncludeNetworkOrBroadcast() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 7), 29)
        assertFalse(hosts.any { text(it) == "10.0.0.0" })
        assertFalse(hosts.any { text(it) == "10.0.0.7" })
    }

    @Test fun slash30ContainsExactlyTwoUsableAddresses() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(192.toByte(), 168.toByte(), 1, 2), 30)
        assertEquals(listOf("192.168.1.1", "192.168.1.2"), hosts.map(::text))
    }

    @Test fun allAllowedPrefixesStayWithin254Hosts() {
        for (prefix in 24..30) {
            val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(10, 1, 2, 3), prefix)
            assertTrue(hosts.size in 2..254)
        }
    }

    @Test fun slash24FirstAndLastAddressAreCorrect() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(10, 2, 3, 200.toByte()), 24)
        assertEquals("10.2.3.1", text(hosts.first()))
        assertEquals("10.2.3.254", text(hosts.last()))
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBroadNetworks() {
        Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 1), 23)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsTinyNetworks() {
        Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 1), 31)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsNonIpv4Input() {
        Ipv4Subnet.hostAddresses(byteArrayOf(1, 2, 3), 24)
    }

    @Test fun inputArrayIsNotModified() {
        val input = byteArrayOf(10, 0, 0, 8)
        val before = input.copyOf()
        Ipv4Subnet.hostAddresses(input, 29)
        assertTrue(input.contentEquals(before))
    }

    @Test fun resultsAreSortedAscending() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(172.toByte(), 16, 4, 9), 29)
        val numbers = hosts.map { bytes ->
            bytes.fold(0L) { acc, byte -> (acc shl 8) or (byte.toLong() and 0xffL) }
        }
        assertEquals(numbers.sorted(), numbers)
    }
}
