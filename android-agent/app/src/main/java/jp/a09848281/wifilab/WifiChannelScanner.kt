package jp.a09848281.wifilab
import android.content.Context
import android.net.wifi.ScanResult
import android.net.wifi.WifiManager
import java.util.Locale

object WifiChannelScanner {
    fun start(context: Context): Boolean {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return try { wifi.startScan() } catch (_: SecurityException) { false } catch (_: Exception) { false }
    }
    fun format(context: Context, fresh: Boolean): String {
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        return try {
            val aps = wifi.scanResults.filter { it.frequency > 0 }
                .sortedWith(compareByDescending<ScanResult> { it.level }.thenBy { it.frequency })
            if (aps.isEmpty()) return "AP情報を取得できません。位置情報権限・位置情報サービス・Wi-Fiスキャン制限を確認してください。"
            val counts = aps.groupingBy { channel(it.frequency) }.eachCount().toSortedMap()
            buildString {
                append(if (fresh) "周辺AP（新しいスキャン結果）" else "周辺AP（保存された直近結果）")
                append("：").append(aps.size).append("件\n")
                append("チャンネル混雑：")
                append(counts.entries.joinToString(" / ") { "CH${it.key}:${it.value}" })
                append("\n\n")
                aps.take(40).forEach { ap ->
                    val ssid = ap.SSID.takeIf { it.isNotBlank() } ?: "(SSID非公開)"
                    append(String.format(Locale.JAPAN, "%-24s CH%-3d %4ddBm %5dMHz\n",
                        ssid.take(24), channel(ap.frequency), ap.level, ap.frequency))
                    append("  ").append(ap.BSSID ?: "BSSID不明")
                        .append("  ").append(ap.capabilities.take(80)).append('\n')
                }
                if (aps.size > 40) append("ほか ").append(aps.size - 40).append(" 件\n")
                append("\n※Androidのスキャン頻度制限により、結果が古い場合があります。")
            }
        } catch (_: SecurityException) {
            "AP情報を取得できません：位置情報権限またはWi-Fi権限がありません。"
        } catch (e: Exception) {
            "AP情報を取得できません：${e.javaClass.simpleName}"
        }
    }
    fun channel(frequency: Int): Int = when {
        frequency == 2484 -> 14
        frequency == 5935 -> 2
        frequency in 2412..2472 -> (frequency - 2407) / 5
        frequency in 5000..5895 -> (frequency - 5000) / 5
        frequency in 5955..7115 -> (frequency - 5950) / 5
        else -> 0
    }
}