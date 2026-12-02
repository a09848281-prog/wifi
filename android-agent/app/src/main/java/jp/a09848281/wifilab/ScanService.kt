package jp.a09848281.wifilab

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import org.json.JSONArray
import org.json.JSONObject

class ScanService : Service() {
    @Volatile private var cancelled = false
    @Volatile private var worker: Thread? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationId = 7001

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            cancelled = true
            worker?.interrupt()
            if (worker?.isAlive != true) {
                stopForegroundCompat()
                stopSelfResult(startId)
            }
            return START_NOT_STICKY
        }
        if (worker?.isAlive == true) {
            publish("すでにスキャンを実行中です")
            return START_NOT_STICKY
        }
        cancelled = false
        val mode = intent?.getIntExtra(EXTRA_MODE, MODE_FAST) ?: MODE_FAST
        try {
            startForeground(notificationId, notification("スキャン準備中"))
        } catch (e: Exception) {
            publish("Foreground Serviceを開始できません: ${e.javaClass.simpleName}")
            stopSelfResult(startId)
            return START_NOT_STICKY
        }
        worker = Thread({
            try {
                runScan(mode)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                cancelled = true
                publish("スキャンを停止しました")
            } catch (e: Exception) {
                publish("スキャンエラー: ${e.javaClass.simpleName}")
            } finally {
                worker = null
                mainHandler.post {
                    stopForegroundCompat()
                    stopSelf()
                }
            }
        }, "WiFiScannerWorker").also { it.start() }
        return START_NOT_STICKY
    }

    private fun runScan(mode: Int) {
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
        val localLink = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
        val localAddress = localLink?.address as? Inet4Address
        if (localLink == null || localAddress == null || !localAddress.isSiteLocalAddress) {
            publish("プライベートIPv4 Wi-Fiを確認できません")
            return
        }
        val hosts = try {
            Ipv4Subnet.hostAddresses(localAddress.address, localLink.prefixLength)
                .filterNot { it.contentEquals(localAddress.address) }
        } catch (e: IllegalArgumentException) {
            publish(e.message ?: "探索範囲外")
            return
        }
        val gatewayAddress = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }
            ?.gateway as? Inet4Address
        val gateway = gatewayAddress?.hostAddress ?: "不明"
        val gatewayName = gatewayAddress?.let { reverseName(it) }.orEmpty()
        val deep = mode == MODE_DEEP
        val deadline = System.currentTimeMillis() + if (deep) DEEP_DURATION_MS else SINGLE_RUN_LIMIT_MS
        val found = ConcurrentHashMap<String, JSONObject>()
        var round = 0

        do {
            if (cancelled || Thread.currentThread().isInterrupted) break
            round++
            val roundStart = System.currentTimeMillis()
            val completed = AtomicInteger(0)
            publish("ラウンド $round 開始：対象 " + hosts.size + " アドレス")
            val pool = Executors.newFixedThreadPool(MAX_WORKERS)
            val latch = CountDownLatch(hosts.size)
            try {
                hosts.forEach { bytes ->
                    pool.execute {
                        try {
                            if (!cancelled && !Thread.currentThread().isInterrupted) {
                                probeHost(network, bytes, gateway, gatewayName, mode)?.let { item ->
                                    found[item.optString("ip")] = item
                                }
                            }
                        } catch (_: Exception) {
                        } finally {
                            val count = completed.incrementAndGet()
                            if (count % PROGRESS_INTERVAL == 0 || count == hosts.size) {
                                publish("ラウンド $round：" + count + "/" + hosts.size + " 確認・検出 " + found.size + " 台")
                            }
                            latch.countDown()
                        }
                    }
                }
                val waitMs = minOf(ROUND_TIMEOUT_MS, (deadline - System.currentTimeMillis()).coerceAtLeast(0L))
                try {
                    latch.await(waitMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    // Preserve partial results when the user presses Stop.
                    cancelled = true
                }
            } finally {
                pool.shutdownNow()
                try {
                    pool.awaitTermination(POOL_SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    cancelled = true
                }
            }
            saveResults(found, gateway, gatewayName, mode)
            publish("ラウンド $round 完了：検出 " + found.size + " 台")
            if (!deep || cancelled || System.currentTimeMillis() >= deadline) break
            val elapsed = System.currentTimeMillis() - roundStart
            val pause = (DEEP_INTERVAL_MS - elapsed).coerceAtLeast(1_000L)
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            Thread.sleep(minOf(pause, remaining))
        } while (deep && System.currentTimeMillis() < deadline)
        publish(if (cancelled) "スキャン停止： " + found.size + " 台の結果を保存しました" else "スキャン完了： " + found.size + " 台")
    }

    private fun probeHost(network: Network, bytes: ByteArray, gateway: String, gatewayName: String, mode: Int): JSONObject? {
        val address = InetAddress.getByAddress(bytes)
        val ip = address.hostAddress ?: return null
        val reachable = try { address.isReachable(REACHABILITY_TIMEOUT_MS) } catch (_: Exception) { false }
        val ports = if (mode == MODE_FAST) FAST_PORTS else DETAIL_PORTS
        val openPorts = checkPorts(network, address, ports)
        if (!reachable && openPorts.isEmpty()) return null
        return JSONObject()
            .put("ip", ip)
            .put("hostname", reverseName(address))
            .put("mac", lookupArpMac(ip))
            .put("ports", JSONArray(openPorts))
            .put("gateway", gateway)
            .put("gatewayName", gatewayName)
            .put("lastSeen", System.currentTimeMillis())
    }

    private fun reverseName(address: InetAddress): String = try {
        val name = address.canonicalHostName
        if (name == address.hostAddress) "" else name.take(MAX_HOSTNAME_LENGTH)
    } catch (_: Exception) { "" }

    private fun checkPorts(network: Network, host: InetAddress, ports: List<Int>): List<Int> {
        val open = ArrayList<Int>()
        for (port in ports) {
            if (cancelled || Thread.currentThread().isInterrupted) break
            try {
                network.socketFactory.createSocket().use { socket ->
                    socket.connect(InetSocketAddress(host, port), TCP_CONNECT_TIMEOUT_MS)
                    open.add(port)
                }
            } catch (_: Exception) { }
        }
        return open
    }

    private fun lookupArpMac(ip: String): String = try {
        File("/proc/net/arp").useLines { lines ->
            lines.drop(1).firstOrNull { line ->
                val columns = line.trim().split(Regex("\\s+"))
                columns.size >= 4 && columns[0] == ip && columns[2] != "0x0"
            }?.trim()?.split(Regex("\\s+"))?.getOrNull(3)
                ?.takeIf { it.matches(Regex("(?i)([0-9a-f]{2}:){5}[0-9a-f]{2}")) && it != "00:00:00:00:00:00" }
                .orEmpty()
        }
    } catch (_: Exception) { "" }

    private fun saveResults(found: Map<String, JSONObject>, gateway: String, gatewayName: String, mode: Int) {
        val array = JSONArray()
        found.values.sortedBy { it.optString("ip") }.forEach { array.put(it) }
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val historyKey = HISTORY_PREFIX + gateway.replace(Regex("[^0-9A-Za-z_.-]"), "_")
        val oldHistory = try { JSONArray(prefs.getString(historyKey, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val history = JSONArray()
        history.put(JSONObject().put("savedAt", System.currentTimeMillis()).put("mode", mode)
            .put("gateway", gateway).put("devices", array))
        for (i in 0 until minOf(oldHistory.length(), HISTORY_LIMIT - 1)) {
            oldHistory.optJSONObject(i)?.let { history.put(it) }
        }
        prefs.edit()
            .putString(KEY_RESULTS, array.toString())
            .putString(KEY_GATEWAY, gateway)
            .putString(KEY_GATEWAY_NAME, gatewayName)
            .putString(historyKey, history.toString())
            .apply()
    }

    private fun publish(message: String) {
        sendBroadcast(Intent(ACTION_PROGRESS).setPackage(packageName).putExtra(EXTRA_MESSAGE, message))
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.notify(notificationId, notification(message))
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "Wi-Fiスキャン", NotificationManager.IMPORTANCE_LOW))
        }
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) Notification.Builder(this, CHANNEL_ID)
        else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val stopIntent = Intent(this, ScanService::class.java).setAction(ACTION_STOP)
        val pendingFlags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val stopPending = PendingIntent.getService(this, STOP_REQUEST_CODE, stopIntent, pendingFlags)
        return builder.setContentTitle("WiFi Scanner v1.5")
            .setContentText(text.take(NOTIFICATION_TEXT_LIMIT))
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "停止", stopPending).build())
            .build()
    }

    private fun stopForegroundCompat() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) stopForeground(STOP_FOREGROUND_REMOVE)
        else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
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
        const val KEY_GATEWAY_NAME = "latest_gateway_name"
        private const val CHANNEL_ID = "wifi_scan_channel"
        private const val HISTORY_PREFIX = "history_"
        private const val HISTORY_LIMIT = 10
        private const val MAX_WORKERS = 16
        private const val PROGRESS_INTERVAL = 32
        private const val MAX_HOSTNAME_LENGTH = 128
        private const val NOTIFICATION_TEXT_LIMIT = 120
        private const val STOP_REQUEST_CODE = 7002
        private const val DEEP_DURATION_MS = 10 * 60 * 1000L
        private const val DEEP_INTERVAL_MS = 20_000L
        private const val SINGLE_RUN_LIMIT_MS = 45_000L
        private const val ROUND_TIMEOUT_MS = 18_000L
        private const val POOL_SHUTDOWN_WAIT_MS = 1_000L
        private const val REACHABILITY_TIMEOUT_MS = 350
        private const val TCP_CONNECT_TIMEOUT_MS = 250
        private val FAST_PORTS = listOf(80, 443, 554, 8080)
        private val DETAIL_PORTS = listOf(22, 53, 80, 139, 443, 445, 554, 631, 8080, 8443)
    }
}
