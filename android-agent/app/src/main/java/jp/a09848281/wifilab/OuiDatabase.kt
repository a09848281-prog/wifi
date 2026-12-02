package jp.a09848281.wifilab
import android.content.Context
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/** Offline-cached IEEE MA-L registry. Only the public database is downloaded. */
object OuiDatabase {
    const val SOURCE_URL = "https://standards-oui.ieee.org/oui/oui.csv"
    private const val CACHE = "ieee-oui.csv"
    private const val PREFS = "oui_registry_cache"
    private const val UPDATED = "updated_at"
    private const val WEEK = 7L * 24L * 60L * 60L * 1000L
    private val busy = AtomicBoolean(false)
    @Volatile private var table: Map<String, String> = emptyMap()
    @Volatile private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                table = load(File(context.filesDir, CACHE))
                initialized = true
            }
        }
    }

    fun lookup(mac: String?): String {
        if (mac.isNullOrBlank()) return ""
        val hex = mac.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }
        if (hex.length < 6) return ""
        for (n in intArrayOf(9, 7, 6)) if (hex.length >= n) table[hex.take(n)]?.let { return it }
        return ""
    }

    fun refreshAsync(context: Context, force: Boolean = false, callback: (String) -> Unit = {}) {
        initialize(context)
        if (!busy.compareAndSet(false, true)) {
            callback("メーカーDB更新は既に実行中です")
            return
        }
        Thread({
            var message = "IEEEメーカーDBはオフラインキャッシュを使用中"
            try {
                val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                if (!force && System.currentTimeMillis() - prefs.getLong(UPDATED, 0L) < WEEK &&
                    prefs.getLong(UPDATED, 0L) > 0L) {
                    message = "IEEEメーカーDB更新済み（キャッシュ）"
                } else {
                    val connection = URL(SOURCE_URL).openConnection() as HttpURLConnection
                    connection.connectTimeout = 6000
                    connection.readTimeout = 8000
                    connection.instanceFollowRedirects = false
                    connection.setRequestProperty("User-Agent", "WiFiScanner/2.0")
                    try {
                        connection.connect()
                        require(connection.responseCode in 200..299) { "IEEE HTTP ${connection.responseCode}" }
                        val temp = File(context.filesDir, "$CACHE.tmp")
                        var size = 0
                        connection.inputStream.use { input ->
                            temp.outputStream().buffered().use { output ->
                                val buffer = ByteArray(8192)
                                while (true) {
                                    val count = input.read(buffer)
                                    if (count < 0) break
                                    size += count
                                    require(size <= 8 * 1024 * 1024) { "DB too large" }
                                    output.write(buffer, 0, count)
                                }
                            }
                        }
                        require(size > 10000) { "IEEE DBが小さすぎます" }
                        val parsed = load(temp)
                        require(parsed.size > 1000) { "IEEE DBの形式を確認できません" }
                        val target = File(context.filesDir, CACHE)
                        if (!temp.renameTo(target)) {
                            target.writeBytes(temp.readBytes())
                            temp.delete()
                        }
                        table = parsed
                        prefs.edit().putLong(UPDATED, System.currentTimeMillis()).apply()
                        message = "IEEEメーカーDB更新完了（${parsed.size}件）"
                    } finally { connection.disconnect() }
                }
            } catch (e: Exception) {
                message = "メーカーDB更新失敗：キャッシュ使用（${e.javaClass.simpleName}）"
                table = load(File(context.filesDir, CACHE))
            } finally {
                busy.set(false)
                android.os.Handler(android.os.Looper.getMainLooper()).post { callback(message) }
            }
        }, "OuiDatabaseRefresh").start()
    }

    private fun load(file: File): Map<String, String> {
        if (!file.isFile || file.length() == 0L) return emptyMap()
        val out = HashMap<String, String>()
        try {
            file.bufferedReader(Charsets.UTF_8).useLines { lines ->
                lines.drop(1).forEach { line ->
                    val c = csv(line)
                    if (c.size < 3 || c[0].trim() !in setOf("MA-L", "MA-M", "MA-S")) return@forEach
                    val assignment = c[1].uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }
                    if (assignment.length in intArrayOf(6, 7, 9) && c[2].isNotBlank()) out[assignment] = c[2].trim().take(100)
                }
            }
        } catch (_: Exception) { return emptyMap() }
        return out
    }

    private fun csv(line: String): List<String> {
        val result = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { field.append('"'); i++ }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> { result.add(field.toString()); field.setLength(0) }
                else -> field.append(ch)
            }
            i++
        }
        result.add(field.toString())
        return result
    }
}