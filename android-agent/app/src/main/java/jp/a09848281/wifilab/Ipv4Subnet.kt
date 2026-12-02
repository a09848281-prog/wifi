package jp.a09848281.wifilab

/** Private IPv4 range helper; discovery is restricted to /24 through /30. */
object Ipv4Subnet {
    fun hostAddresses(address: ByteArray, prefixLength: Int): List<ByteArray> {
        require(address.size == 4) { "IPv4アドレスが必要です" }
        require(prefixLength in 24..30) { "安全のため /24 から /30 のIPv4だけ探索できます" }
        val value = toLong(address)
        val mask = (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
        val network = value and mask
        val broadcast = network or (mask.inv() and 0xFFFF_FFFFL)
        if (broadcast - network <= 1L) return emptyList()
        return (network + 1L until broadcast).map(::fromLong)
    }
    fun contains(localAddress: ByteArray, candidate: ByteArray, prefixLength: Int): Boolean {
        if (localAddress.size != 4 || candidate.size != 4 || prefixLength !in 0..32) return false
        val mask = if (prefixLength == 0) 0L else (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
        return (toLong(localAddress) and mask) == (toLong(candidate) and mask)
    }
    private fun toLong(bytes: ByteArray): Long =
        bytes.fold(0L) { result, byte -> (result shl 8) or (byte.toLong() and 0xFFL) }
    private fun fromLong(host: Long): ByteArray = byteArrayOf(
        ((host ushr 24) and 0xFF).toByte(), ((host ushr 16) and 0xFF).toByte(),
        ((host ushr 8) and 0xFF).toByte(), (host and 0xFF).toByte()
    )
}