package jp.a09848281.wifilab

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.AtomicFile
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Offline-cached IEEE MAC assignment registry.
 * Supports MA-L, MA-M and MA-S. Only public registry data is downloaded.
 */
object OuiDatabase {
    private const val CACHE = "ieee-oui-v2.csv"
    private const val LEGACY_CACHE = "ieee-oui.csv"
    private const val PREFS = "oui_registry_cache"
    private const val UPDATED = "updated_at"
    private const val CACHE_VERSION_KEY = "cache_version"
    private const val CACHE_VERSION = 2
    private const val WEEK = 7L * 24L * 60L * 60L * 1000L
    private const val MAX_DOWNLOAD_BYTES = 6 * 1024 * 1024
    private const val MIN_ENTRIES_PER_REGISTRY = 500
    private const val MIN_TOTAL_ENTRIES = 10_000

    private data class RegistrySource(
        val registry: String,
        val ieeeUrl: String,
        val mirrorUrl: String
    )

    private val sources = listOf(
        RegistrySource(
            "MA-L",
            "https://standards-oui.ieee.org/oui/oui.csv",
            "https://raw.githubusercontent.com/runZeroInc/mac-tracker/main/data/ieee/oui.csv"
        ),
        RegistrySource(
            "MA-M",
            "https://standards-oui.ieee.org/oui28/mam.csv",
            "https://raw.githubusercontent.com/runZeroInc/mac-tracker/main/data/ieee/mam.csv"
        ),
        RegistrySource(
            "MA-S",
            "https://standards-oui.ieee.org/oui36/oui36.csv",
            "https://raw.githubusercontent.com/runZeroInc/mac-tracker/main/data/ieee/oui36.csv"
        )
    )

    private val busy = AtomicBoolean(false)

    @Volatile
    private var table: Map<String, String> = emptyMap()

    @Volatile
    private var initialized = false

    fun initialize(context: Context) {
        if (initialized) return
        synchronized(this) {
            if (!initialized) {
                val current = load(File(context.filesDir, CACHE))
                table = if (current.isNotEmpty()) current
                else load(File(context.filesDir, LEGACY_CACHE))
                initialized = true
            }
        }
    }

    fun lookup(mac: String?): String = lookupIn(table, mac)

    internal fun lookupIn(source: Map<String, String>, mac: String?): String {
        if (mac.isNullOrBlank()) return ""
        val hex = mac.uppercase(Locale.US).filter {
            it in '0'..'9' || it in 'A'..'F'
        }
        if (hex.length < 6) return ""
        for (length in intArrayOf(9, 7, 6)) {
            if (hex.length >= length) {
                source[hex.take(length)]?.let { return it }
            }
        }
        return ""
    }

    fun refreshAsync(context: Context, force: Boolean = false, callback: (String) -> Unit = {}) {
        val appContext = context.applicationContext
        initialize(appContext)

        if (!busy.compareAndSet(false, true)) {
            Handler(Looper.getMainLooper()).post {
                callback("メーカーDB更新は既に実行中です")
            }
            return
        }

        Thread({
            var message = "保存済みメーカーDBを使用中（" + table.size + "件）"
            try {
                val prefs = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                val updatedAt = prefs.getLong(UPDATED, 0L)
                val version = prefs.getInt(CACHE_VERSION_KEY, 0)
                val fresh = updatedAt > 0L &&
                    System.currentTimeMillis() - updatedAt < WEEK

                if (!force && version >= CACHE_VERSION && fresh && table.isNotEmpty()) {
                    message = "メーカーDBは最新です（" + table.size + "件／7日以内に確認済み）"
                } else {
                    val merged = LinkedHashMap<String, String>()
                    val registryCounts = ArrayList<String>()

                    for (source in sources) {
                        val entries = downloadRegistry(source)
                        merged.putAll(entries)
                        registryCounts.add(source.registry + ":" + entries.size)
                    }

                    require(merged.size >= MIN_TOTAL_ENTRIES) {
                        "取得件数が少なすぎます（" + merged.size + "件）"
                    }

                    writeCacheAtomically(File(appContext.filesDir, CACHE), toCacheCsv(merged))
                    table = merged.toMap()
                    prefs.edit()
                        .putLong(UPDATED, System.currentTimeMillis())
                        .putInt(CACHE_VERSION_KEY, CACHE_VERSION)
                        .apply()

                    message = "メーカーDB更新完了：" + merged.size + "件（" +
                        registryCounts.joinToString(" / ") + "）"
                }
            } catch (error: Exception) {
                val cached = load(File(appContext.filesDir, CACHE))
                    .ifEmpty { load(File(appContext.filesDir, LEGACY_CACHE)) }
                if (cached.isNotEmpty()) table = cached

                val reason = describeError(error)
                message = if (table.isNotEmpty()) {
                    "更新失敗：" + reason + "。保存済みDB " + table.size + "件を継続使用します"
                } else {
                    "更新失敗：" + reason + "。ネット接続を確認して再試行してください"
                }
            } finally {
                busy.set(false)
                Handler(Looper.getMainLooper()).post { callback(message) }
            }
        }, "OuiDatabaseRefresh").start()
    }

    private fun downloadRegistry(source: RegistrySource): Map<String, String> {
        var ieeeError: Exception? = null
        try {
            return validateRegistry(source.registry, downloadText(source.ieeeUrl))
        } catch (error: Exception) {
            ieeeError = error
        }

        try {
            return validateRegistry(source.registry, downloadText(source.mirrorUrl))
        } catch (mirrorError: Exception) {
            throw IOException(
                source.registry + "取得失敗（IEEE: " + describeError(ieeeError) +
                    "／予備: " + describeError(mirrorError) + "）",
                mirrorError
            )
        }
    }

    private fun validateRegistry(registry: String, csvText: String): Map<String, String> {
        val parsed = parseCsv(csvText)
        val expectedLength = when (registry) {
            "MA-L" -> 6
            "MA-M" -> 7
            "MA-S" -> 9
            else -> throw IOException("未対応の登録種別：" + registry)
        }
        val entries = parsed.filterKeys { it.length == expectedLength }
        require(entries.size >= MIN_ENTRIES_PER_REGISTRY) {
            registry + "のデータ件数が不足しています（" + entries.size + "件）"
        }
        return entries
    }

    private fun downloadText(address: String): String {
        val connection = URL(address).openConnection() as HttpURLConnection
        connection.connectTimeout = 10_000
        connection.readTimeout = 15_000
        connection.instanceFollowRedirects = true
        connection.useCaches = false
        connection.requestMethod = "GET"
        connection.setRequestProperty("User-Agent", "WiFiScanner/2.1 Android")
        connection.setRequestProperty("Accept", "text/csv,text/plain,*/*")

        try {
            val response = connection.responseCode
            if (response !in 200..299) throw IOException("HTTP " + response)

            val bytes = ByteArrayOutputStream()
            connection.inputStream.use { input ->
                val buffer = ByteArray(8192)
                var total = 0
                while (true) {
                    val count = input.read(buffer)
                    if (count < 0) break
                    total += count
                    if (total > MAX_DOWNLOAD_BYTES) {
                        throw IOException("DBファイルが上限サイズを超えています")
                    }
                    bytes.write(buffer, 0, count)
                }
            }

            val text = String(bytes.toByteArray(), Charsets.UTF_8).removePrefix("\uFEFF")
            require(text.isNotBlank() && !text.trimStart().startsWith("<")) {
                "CSVではない応答を受信しました"
            }
            return text
        } finally {
            connection.disconnect()
        }
    }

    /**
     * Parses the full CSV document so quoted commas and newlines are preserved.
     * Also used by unit tests to verify every supported IEEE registry.
     */
    internal fun parseCsv(text: String): Map<String, String> {
        if (text.isBlank()) return emptyMap()
        require(text.length <= 12 * 1024 * 1024) { "CSVが大きすぎます" }

        val rows = parseCsvRows(text)
        val header = rows.firstOrNull() ?: return emptyMap()
        if (header.size < 3 ||
            header[0].removePrefix("\uFEFF").trim() != "Registry" ||
            header[1].trim() != "Assignment" ||
            header[2].trim() != "Organization Name"
        ) {
            return emptyMap()
        }

        val result = LinkedHashMap<String, String>()
        for (row in rows.drop(1)) {
            if (row.size < 3) continue
            val expectedLength = when (row[0].trim()) {
                "MA-L" -> 6
                "MA-M" -> 7
                "MA-S" -> 9
                else -> continue
            }
            val assignment = row[1].uppercase(Locale.US).filter {
                it in '0'..'9' || it in 'A'..'F'
            }
            val vendor = row[2].trim().take(100)
            if (assignment.length == expectedLength && vendor.isNotBlank()) {
                result[assignment] = vendor
            }
        }
        return result
    }

    private fun parseCsvRows(text: String): List<List<String>> {
        val rows = ArrayList<List<String>>()
        val row = ArrayList<String>()
        val field = StringBuilder()
        var quoted = false
        var index = 0

        fun finishRow() {
            row.add(field.toString())
            field.setLength(0)
            if (row.any { it.isNotBlank() }) rows.add(row.toList())
            row.clear()
        }

        while (index < text.length) {
            val character = text[index]
            if (quoted) {
                when {
                    character == '"' && index + 1 < text.length && text[index + 1] == '"' -> {
                        field.append('"')
                        index++
                    }
                    character == '"' -> quoted = false
                    else -> field.append(character)
                }
            } else {
                when (character) {
                    '"' -> if (field.length == 0) quoted = true else field.append(character)
                    ',' -> {
                        row.add(field.toString())
                        field.setLength(0)
                    }
                    '\r' -> {
                        finishRow()
                        if (index + 1 < text.length && text[index + 1] == '\n') index++
                    }
                    '\n' -> finishRow()
                    else -> field.append(character)
                }
            }
            index++
        }

        if (quoted) throw IllegalArgumentException("CSVの引用符が閉じていません")
        if (field.isNotEmpty() || row.isNotEmpty()) finishRow()
        return rows
    }

    private fun toCacheCsv(entries: Map<String, String>): String = buildString {
        append("Registry,Assignment,Organization Name,Organization Address\n")
        entries.entries
            .sortedWith(
                compareByDescending<Map.Entry<String, String>> { it.key.length }
                    .thenBy { it.key }
            )
            .forEach { entry ->
                val registry = when (entry.key.length) {
                    6 -> "MA-L"
                    7 -> "MA-M"
                    9 -> "MA-S"
                    else -> return@forEach
                }
                append(registry).append(',')
                append(entry.key).append(',')
                append(csvEscape(entry.value)).append(',')
                append('\n')
            }
    }

    private fun csvEscape(value: String): String {
        val escaped = value.replace("\"", "\"\"")
        return if (escaped.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) {
            "\"" + escaped + "\""
        } else {
            escaped
        }
    }

    private fun writeCacheAtomically(target: File, content: String) {
        val atomic = AtomicFile(target)
        var output: FileOutputStream? = null
        try {
            output = atomic.startWrite()
            output.write(content.toByteArray(Charsets.UTF_8))
            output.flush()
            output.fd.sync()
            atomic.finishWrite(output)
        } catch (error: Exception) {
            if (output != null) atomic.failWrite(output)
            throw error
        }
    }

    private fun load(file: File): Map<String, String> {
        if (!file.exists()) return emptyMap()
        return try {
            val content = AtomicFile(file).openRead().bufferedReader(Charsets.UTF_8).use {
                it.readText()
            }
            parseCsv(content)
        } catch (_: Exception) {
            emptyMap()
        }
    }

    private fun describeError(error: Throwable?): String {
        if (error == null) return "原因不明"
        val detail = error.message?.trim()?.takeIf { it.isNotEmpty() }?.take(140)
        return if (detail == null) error.javaClass.simpleName
        else error.javaClass.simpleName + "：" + detail
    }
}
