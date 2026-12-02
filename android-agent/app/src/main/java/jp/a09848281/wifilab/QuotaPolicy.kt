package jp.a09848281.wifilab

/**
 * Pure policy calculation shared by the Android host UI and its tests.
 * This does not enforce a network filter; it only evaluates byte counters.
 */
data class UsageSnapshot(
    val receivedBytes: Long,
    val transmittedBytes: Long
)

data class QuotaDecision(
    val usedBytes: Long,
    val limitBytes: Long,
    val remainingBytes: Long,
    val reached: Boolean
)

object QuotaPolicy {
    const val BYTES_PER_MB: Long = 1_000_000L

    fun megabytesToBytes(megabytes: Double): Long {
        require(megabytes.isFinite() && megabytes > 0.0) {
            "上限は0より大きい数値にしてください"
        }
        val bytes = megabytes * BYTES_PER_MB
        require(bytes <= Long.MAX_VALUE.toDouble()) {
            "上限が大きすぎます"
        }
        return bytes.toLong().coerceAtLeast(1L)
    }

    fun evaluate(snapshot: UsageSnapshot, limitBytes: Long): QuotaDecision {
        require(snapshot.receivedBytes >= 0L) { "受信量は0以上である必要があります" }
        require(snapshot.transmittedBytes >= 0L) { "送信量は0以上である必要があります" }
        require(limitBytes > 0L) { "上限は0より大きい必要があります" }

        val used = Math.addExact(snapshot.receivedBytes, snapshot.transmittedBytes)
        return QuotaDecision(
            usedBytes = used,
            limitBytes = limitBytes,
            remainingBytes = (limitBytes - used).coerceAtLeast(0L),
            reached = used >= limitBytes
        )
    }
}
