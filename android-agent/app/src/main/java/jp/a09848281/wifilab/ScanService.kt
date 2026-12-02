package jp.a09848281.wifilab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import java.net.Inet4Address
import java.net.InetAddress
import java.net.Socket
import java.io.File
import java.util.Collections
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

class ScanService : Service() {
    @Volatile private var cancelled = false
    @Volatile private var worker: Thread? = null
    private val notificationId = 7001

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelled = true
            worker?.interrupt()
            stopForegroundCompat()
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) return START_NOT_STICKY
        cancelled = false
        val mode = intent?.getIntExtra(EXTRA_MODE, MODE_FAST) ?: MODE_FAST
        try {
            startForeground(notificationId, notification("スキャン準備中"))
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        worker = Thread { runScan(mode) }.also { it.name = "WiFiScannerWorker"; it.start() }
        return START_NOT_STICKY
    }

    private fun runScan(mode: Int) {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork
            val caps = network?.let { cm.getNetworkCapabilities(it) }
            if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
                publish("Wi-Fi接続がありません")
                return
            }
            val lp = cm.getLinkProperties(network)
            if (lp == null) {
                publish("ネットワーク詳細を取得できません")
                return
            }
            val link = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
            if (link == null || !(link.address as Inet4Address).isSiteLocalAddress) {
                publish("プライベートIPv4 Wi-Fiを確認できません")
                return
            }
            val local = link.address as Inet4Address
            val hosts = try { Ipv4Subnet.hostAddresses(local.address, link.prefixLength) }
                catch (e: IllegalArgumentException) { publish(e.message ?: "探索範囲外"); return }
            val gatewayAddress = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway
            val gateway = gatewayAddress?.hostAddress ?: "不明"
            val gatewayName = try { gatewayAddress?.canonicalHostName?.takeIf { it != gateway } ?: "" } catch (_: Exception) { "" }
            val deep = mode == MODE_DEEP
            val deadline = System.currentTimeMillis() + if (deep) DEEP_DURATION_MS else SINGLE_RUN_LIMIT_MS
            val rounds = if (deep) Int.MAX_VALUE else 1
            val found = Collections.synchronizedMap(LinkedHashMap<String, JSONObject>())
            var round = 0
            while (!cancelled && round < rounds && System.currentTimeMillis() < deadline) {
                round++
                val roundStart = System.currentTimeMillis()
                publish("ラウンド $round：${hosts.size} アドレスを確認中")
                val pool = Executors.newFixedThreadPool(12)
                val latch = java.util.concurrent.CountDownLatch(hosts.size)
                hosts.forEach { bytes ->
                    pool.execute {
                        try {
                            if (cancelled || Thread.currentThread().isInterrupted) return@execute
                            val address = InetAddress.getByAddress(bytes)
                            val reachable = try { address.isReachable(450) } catch (_: Exception) { false }
                            val hostname = try {
                                val reverse = address.canonicalHostName
                                if (reverse == address.hostAddress) "" else reverse.take(128)
                            } catch (_: Exception) { "" }
                            val probePorts = if (mode == MODE_DETAIL || deep) DETAIL_PORTS else FAST_PORTS
                            val ports = checkPorts(address, probePorts)
                            if (reachable || hostname.isNotBlank() || ports.isNotEmpty()) {
                                val item = JSONObject()
                                    .put("ip", address.hostAddress ?: "")
                                    .put("hostname", hostname)
                                    .put("mac", lookupArpMac(address.hostAddress ?: ""))
                                    .put("ports", JSONArray(ports))
                                    .put("gateway", gateway)
                                    .put("gatewayName", gatewayName)
                                    .put("lastSeen", System.currentTimeMillis())
                                synchronized(found) { found[address.hostAddress ?: ""] = item }
                            }
                        } catch (_: Exception) {
                        } finally {
                            latch.countDown()
                        }
                    }
                }
                try { latch.await(18, TimeUnit.SECONDS) } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                } finally {
                    pool.shutdownNow()
                }
                saveResults(found, gateway)
                publish("ラウンド $round 完了：検出 ${found.size} 台")
                if (!deep) break
                val elapsed = System.currentTimeMillis() - roundStart
                val pause = (DEEP_INTERVAL_MS - elapsed).coerceAtLeast(1000L)
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0) break
                try { Thread.sleep(minOf(pause, remaining)) } catch (_: InterruptedException) { break }
            }
            publish(if (cancelled) "スキャンを停止しました。結果は保存済みです。" else "スキャン完了：${found.size} 台")
        } catch (e: Exception) {
            publish("スキャンエラー: ${e.javaClass.simpleName}")
        } finally {
            stopForegroundCompat()
            stopSelf()
        }
    }

    private fun lookupArpMac(ip: String): String {
        return try {
            File("/proc/net/arp").useLines { lines ->
                lines.drop(1).firstOrNull { line ->
                    val columns = line.trim().split(Regex("\\s+"))
                    columns.size >= 4 && columns[0] == ip && columns[2] != "0x0"
                }?.trim()?.split(Regex("\\s+"))?.getOrNull(3)
                    ?.takeIf { it.matches(Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")) && it != "00:00:00:00:00:00" }
                    .orEmpty()
            }
        } catch (_: Exception) { "" }
    }

    private fun checkPorts(host: InetAddress, ports: List<Int>): List<Int> {
        val open = ArrayList<Int>()
        for (port in ports) {
            if (cancelled || Thread.currentThread().isInterrupted) break
            try {
                Socket().use { socket ->
                    socket.connect(java.net.InetSocketAddress(host, port), 180)
                    open.add(port)
                }
            } catch (_: Exception) { }
        }
        return open
    }

    private fun saveResults(found: Map<String, JSONObject>, gateway: String) {
        val array = JSONArray()
        synchronized(found) { found.values.forEach { array.put(it) } }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val historyKey = "history_" + gateway.replace(Regex("[^0-9A-Za-z_.-]"), "_")
        val oldHistory = try { JSONArray(prefs.getString(historyKey, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val history = JSONArray()
        history.put(JSONObject().put("savedAt", System.currentTimeMillis()).put("devices", array))
        for (i in 0 until minOf(oldHistory.length(), 19)) history.put(oldHistory.getJSONObject(i))
        prefs.edit()
            .putString(KEY_RESULTS, array.toString())
            .putString(KEY_GATEWAY, gateway)
            .putString(historyKey, history.toString())
            .apply()
    }

    private fun publish(message: String) {
        val intent = Intent(ACTION_PROGRESS).setPackage(packageName).putExtra(EXTRA_MESSAGE, message)
        sendBroadcast(intent)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification(message))
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Wi-Fiスキャン", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL_ID) else Notification.Builder(this)
        val stopIntent = Intent(this, ScanService::class.java).setAction(ACTION_STOP)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0
        val stopPending = PendingIntent.getService(this, 7002, stopIntent, pendingFlags)
        return builder.setContentTitle("WiFi Scanner")
            .setContentText(text.take(120))
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "停止", stopPending).build())
            .build()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
    }

    override fun onDestroy() {
        cancelled = true
        worker?.interrupt()
        super.onDestroy()
    }

    companion object {
        const val ACTION_PROGRESS = "jp.a09848281.wifilab.SCAN_PROGRESS"
        const val ACTION_STOP = "jp.a09848281.wifilab.STOP_SCAN"
        const val EXTRA_MESSAGE = "message"
        const val EXTRA_MODE = "mode"
        const val MODE_FAST = 1
        const val MODE_DETAIL = 2
        const val MODE_DEEP = 3
        const val PREFS = "network_scan_history"
        const val KEY_RESULTS = "latest_results"
        const val KEY_GATEWAY = "latest_gateway"
        private const val CHANNEL_ID = "wifi_scan_channel"
        private const val DEEP_DURATION_MS = 10 * 60 * 1000L
        private const val DEEP_INTERVAL_MS = 20_000L
        private const val SINGLE_RUN_LIMIT_MS = 45_000L
        private val FAST_PORTS = listOf(80, 443, 554, 8080)
        private val DETAIL_PORTS = listOf(22, 53, 80, 139, 443, 445, 554, 631, 8000, 8080, 8443, 9100)
    }
}
