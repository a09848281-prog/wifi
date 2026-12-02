package jp.a09848281.wifilab

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class Ipv4SubnetTest {
    @Test
    fun createsHostsInside24AndExcludesNetworkAndBroadcast() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(192.toByte(), 168.toByte(), 1, 22), 24)
        assertEquals(254, hosts.size)
        assertEquals("192.168.1.1", hosts.first().joinToString(".") { (it.toInt() and 0xFF).toString() })
        assertEquals("192.168.1.254", hosts.last().joinToString(".") { (it.toInt() and 0xFF).toString() })
    }

    @Test
    fun supportsSmallerSubnets() {
        val hosts = Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 1), 30)
        assertEquals(2, hosts.size)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBroadSubnet() {
        Ipv4Subnet.hostAddresses(byteArrayOf(10, 0, 0, 1), 23)
    }
}
