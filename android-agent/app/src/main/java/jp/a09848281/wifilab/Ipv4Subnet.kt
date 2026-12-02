package jp.a09848281.wifilab

/**
 * Builds a bounded list of private IPv4 host addresses for an explicitly
 * connected LAN. It never scans networks broader than /24.
 */
object Ipv4Subnet {
    fun hostAddresses(address: ByteArray, prefixLength: Int): List<ByteArray> {
        require(address.size == 4) { "IPv4アドレスが必要です" }
        require(prefixLength in 24..30) {
            "安全のため /24 から /30 のIPv4ネットワークだけ探索できます"
        }

        val value = address.fold(0L) { result, byte ->
            (result shl 8) or (byte.toLong() and 0xFFL)
        }
        val mask = (0xFFFF_FFFFL shl (32 - prefixLength)) and 0xFFFF_FFFFL
        val network = value and mask
        val broadcast = network or (mask.inv() and 0xFFFF_FFFFL)

        if (broadcast - network <= 1L) return emptyList()

        return (network + 1L until broadcast).map { host ->
            byteArrayOf(
                ((host ushr 24) and 0xFF).toByte(),
                ((host ushr 16) and 0xFF).toByte(),
                ((host ushr 8) and 0xFF).toByte(),
                (host and 0xFF).toByte()
            )
        }
    }
}
