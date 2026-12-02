package jp.a09848281.wifilab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class Ipv4SubnetTest {
    @Test fun private24Returns254UsableHosts() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(192.toByte(), 168.toByte(), 10, 42), 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.10.1", hosts.first().joinToString(".") { (it.toInt() and 0xff).toString() })
        assertEquals("192.168.10.254", hosts.last().joinToString(".") { (it.toInt() and 0xff).toString() })
    }
    @Test fun doesNotIncludeNetworkOrBroadcast() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 7), 29)
        assertFalse(hosts.any { it.contentEquals(byteArrayOf(10, 0, 0, 0)) })
        assertFalse(hosts.any { it.contentEquals(byteArrayOf(10, 0, 0, 7)) })
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsBroadNetworks() {
        Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 1), 23)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsTinyNetworks() {
        Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 1), 31)
    }
    @Test(expected = IllegalArgumentException::class) fun rejectsNonIpv4Input() {
        Ipv4Subnet.hostAddresses(byteArrayOf(1, 2, 3), 24)
    }
}
