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
import android.net.wifi.WifiManager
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
    @Volatile private var latestStartId = 0
    private val mainHandler = Handler(Looper.getMainLooper())
    private val notificationId = 7001

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        latestStartId = startId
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
            publish("既にスキャンを実行中です")
            return START_NOT_STICKY
        }

        cancelled = false
        val mode = intent?.getIntExtra(EXTRA_MODE, MODE_FAST) ?: MODE_FAST
        val community = intent?.getStringExtra(EXTRA_SNMP_COMMUNITY).orEmpty().take(64)
        try {
            startForeground(notificationId, notification("スキャン準備中"))
        } catch (e: Exception) {
            publish("Foreground Service開始失敗: " + e.javaClass.simpleName)
            stopSelfResult(startId)
            return START_NOT_STICKY
        }

        lateinit var runner: Thread
        runner = Thread({
            try {
                runScan(mode, community)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                cancelled = true
                publish("停止しました。取得済み情報を保存します")
            } catch (e: Exception) {
                publish("スキャンエラー: " + e.javaClass.simpleName)
            } finally {
                mainHandler.post {
                    // Old worker finalizers must never stop a newer scan.
                    if (worker === runner) {
                        worker = null
                        stopForegroundCompat()
                        stopSelfResult(latestStartId)
                    }
                }
            }
        }, "WiFiScannerWorker")
        worker = runner
        runner.start()
        return START_NOT_STICKY
    }

    private fun runScan(mode: Int, community: String) {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        val caps = network?.let { cm.getNetworkCapabilities(it) }
        if (network == null || caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            publish("Wi-Fi接続がありません")
            return
        }
        val lp = cm.getLinkProperties(network) ?: run {
            publish("ネットワーク情報を取得できません")
            return
        }
        val localLink = lp.linkAddresses.firstOrNull { it.address is Inet4Address }
        val localAddress = localLink?.address as? Inet4Address
        val gatewayAddress = lp.routes.firstOrNull { it.isDefaultRoute && it.gateway is Inet4Address }?.gateway as? Inet4Address
        val gateway = gatewayAddress?.hostAddress ?: "不明"
        val gatewayName = gatewayAddress?.let { reverseName(it) }.orEmpty()
        val hosts = if (localLink != null && localAddress != null && localAddress.isSiteLocalAddress) {
            try {
                Ipv4Subnet.hostAddresses(localAddress.address, localLink.prefixLength)
                    .filterNot { it.contentEquals(localAddress.address) }
            } catch (e: IllegalArgumentException) {
                publish("IPv4範囲探索を省略: " + (e.message ?: "対象外範囲"))
                emptyList()
            }
        } else {
            publish("IPv4探索なし。mDNSによるローカルサービス探索を行います")
            emptyList()
        }

        val found = ConcurrentHashMap<String, JSONObject>()
        val deep = mode == MODE_DEEP
        val scanDeadline = System.currentTimeMillis() + if (deep) DEEP_DURATION_MS else SINGLE_RUN_LIMIT_MS
        OuiDatabase.initialize(this)
        OuiDatabase.refreshAsync(this)

        var multicastLock: WifiManager.MulticastLock? = null
        try {
            val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
            multicastLock = wifi.createMulticastLock("WiFiScannerDiscovery").apply {
                setReferenceCounted(false)
                acquire()
            }
        } catch (_: Exception) {}
        try {
            if (!cancelled) {
                publish("mDNS/DNS-SDサービスを探索中…")
                DiscoveryEngine.discoverMdns(this) { cancelled }.forEach { mergeDevice(found, it) }
            }
            if (!cancelled && localAddress != null && localLink != null) {
                publish("UPnP/SSDP機器を探索中…")
                DiscoveryEngine.discoverSsdp(network, localAddress.address, localLink.prefixLength, lp.interfaceName) {
                    cancelled
                }.forEach { mergeDevice(found, it) }
            }
        } finally {
            try { if (multicastLock?.isHeld == true) multicastLock?.release() } catch (_: Exception) {}
        }

        if (cm.activeNetwork != network) {
            publish("Wi-Fiネットワークが切り替わったため中止しました")
            cancelled = true
        }

        var round = 0
        var completeSweep = false
        do {
            if (cancelled || Thread.currentThread().isInterrupted) break
            if (cm.activeNetwork != network) {
                cancelled = true
                publish("Wi-Fiネットワークが切り替わったため中止しました")
                break
            }
            round++
            val startedAt = System.currentTimeMillis()
            val completed = AtomicInteger(0)
            publish("ラウンド " + round + "：IPv4対象 " + hosts.size + " 件 / 発見済み " + found.size + " 台")
            if (hosts.isEmpty()) {
                // No complete IPv4 sweep occurred. Old records must remain unconfirmed.
                break
            }
            val pool = Executors.newFixedThreadPool(MAX_WORKERS)
            val latch = CountDownLatch(hosts.size)
            try {
                hosts.forEach { bytes ->
                    pool.execute {
                        try {
                            if (!cancelled && !Thread.currentThread().isInterrupted) {
                                probeHost(network, bytes, gateway, gatewayName, mode)?.let { mergeDevice(found, it) }
                            }
                        } catch (_: Exception) {
                        } finally {
                            val count = completed.incrementAndGet()
                            if (count % PROGRESS_INTERVAL == 0 || count == hosts.size) {
                                publish("ラウンド " + round + "：" + count + "/" + hosts.size + " 確認 / " + found.size + " 台")
                            }
                            latch.countDown()
                        }
                    }
                }
                val waitMs = minOf(ROUND_TIMEOUT_MS, (scanDeadline - System.currentTimeMillis()).coerceAtLeast(0L))
                val finished = try {
                    latch.await(waitMs, TimeUnit.MILLISECONDS)
                } catch (_: InterruptedException) {
                    cancelled = true
                    false
                }
                if (finished && !cancelled && completed.get() == hosts.size && cm.activeNetwork == network) {
                    completeSweep = true
                }
            } finally {
                pool.shutdownNow()
                try { pool.awaitTermination(POOL_SHUTDOWN_WAIT_MS, TimeUnit.MILLISECONDS) }
                catch (_: InterruptedException) { cancelled = true }
            }
            publish("ラウンド " + round + " 完了：" + found.size + " 台")
            if (!deep || cancelled || System.currentTimeMillis() >= scanDeadline) break
            val elapsed = System.currentTimeMillis() - startedAt
            val pause = (DEEP_INTERVAL_MS - elapsed).coerceAtLeast(1000L)
            val remaining = scanDeadline - System.currentTimeMillis()
            if (remaining > 0L) Thread.sleep(minOf(pause, remaining))
        } while (deep && System.currentTimeMillis() < scanDeadline)

        // Banner/SNMP requests are deliberately bounded so identification cannot monopolize the service.
        val devices = found.values.sortedBy { it.optString("ip") }
        for ((index, item) in devices.withIndex()) {
            if (cancelled || Thread.currentThread().isInterrupted) break
            val ip = item.optString("ip")
            val address = try { InetAddress.getByName(ip) } catch (_: Exception) { null }
            if (address is Inet4Address && index < MAX_IDENTIFICATION_TARGETS) {
                val ports = item.optJSONArray("ports") ?: JSONArray()
                if (mode != MODE_FAST && ports.length() > 0) {
                    val bannerPorts = JSONArray()
                    for (portIndex in 0 until ports.length()) {
                        if (ports.optInt(portIndex) in setOf(22, 80, 554, 8080)) bannerPorts.put(ports.optInt(portIndex))
                    }
                    item.put("banners", DiscoveryEngine.collectBanners(network, ip, bannerPorts))
                    if (ports.toString().contains("139") || ports.toString().contains("445")) {
                        val name = DiscoveryEngine.queryNetbios(network, ip)
                        if (name.isNotBlank()) {
                            item.put("netbiosName", name)
                            if (item.optString("hostname").isBlank()) item.put("hostname", name)
                        }
                    }
                }
                if (community.isNotBlank() && index < MAX_SNMP_TARGETS && !cancelled) {
                    SnmpClient.query(network, address, community, SNMP_TIMEOUT_MS)?.let { item.put("snmp", it) }
                }
            }
            DeviceClassifier.apply(item)
            if (index % 8 == 0) publish("機器情報を分析中 " + (index + 1) + "/" + devices.size)
        }
        if (cm.activeNetwork != network) {
            cancelled = true
            found.clear()
            publish("Wi-Fiネットワークが切り替わったため結果を未確認にしました")
        }
        saveResults(found, gateway, gatewayName, mode, completeSweep && !cancelled && cm.activeNetwork == network)
        publish(if (cancelled) "停止：" + found.size + " 台の情報を保存しました"
            else "スキャン完了：" + found.size + " 台（オンライン／オフライン候補を更新）")
    }

    private fun probeHost(network: Network, bytes: ByteArray, gateway: String, gatewayName: String, mode: Int): JSONObject? {
        val address = InetAddress.getByAddress(bytes)
        val ip = address.hostAddress ?: return null
        val reachable = try { address.isReachable(REACHABILITY_TIMEOUT_MS) } catch (_: Exception) { false }
        val ports = if (mode == MODE_FAST) FAST_PORTS else DETAIL_PORTS
        val openPorts = checkPorts(network, address, ports)
        if (!reachable && openPorts.isEmpty()) return null
        return JSONObject().put("ip", ip).put("hostname", reverseName(address))
            .put("mac", lookupArpMac(ip)).put("ports", JSONArray(openPorts))
            .put("gateway", gateway).put("gatewayName", gatewayName)
            .put("lastSeen", System.currentTimeMillis())
            .put("source", if (reachable) "IPv4応答/TCP" else "TCP応答")
    }

    private fun mergeDevice(map: ConcurrentHashMap<String, JSONObject>, candidate: JSONObject) {
        val ip = candidate.optString("ip").trim()
        if (ip.isBlank()) return
        val current = map.putIfAbsent(ip, candidate) ?: return
        synchronized(current) {
            val keys = candidate.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val incoming = candidate.opt(key)
                when (incoming) {
                    is JSONArray -> {
                        val target = current.optJSONArray(key) ?: JSONArray().also { current.put(key, it) }
                        val seen = (0 until target.length()).map { target.opt(it).toString() }.toMutableSet()
                        for (i in 0 until incoming.length()) {
                            val value = incoming.opt(i)
                            if (seen.add(value.toString())) target.put(value)
                        }
                    }
                    is JSONObject -> {
                        val target = current.optJSONObject(key) ?: JSONObject().also { current.put(key, it) }
                        val childKeys = incoming.keys()
                        while (childKeys.hasNext()) {
                            val childKey = childKeys.next()
                            if (!target.has(childKey) || target.optString(childKey).isBlank()) {
                                target.put(childKey, incoming.opt(childKey))
                            }
                        }
                    }
                    else -> if (!current.has(key) || current.optString(key).isBlank()) current.put(key, incoming)
                }
            }
        }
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
            } catch (_: Exception) {}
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

    private fun saveResults(
        found: Map<String, JSONObject>, gateway: String, gatewayName: String,
        mode: Int, completeSweep: Boolean
    ) {
        val prefs = getSharedPreferences(PREFS, MODE_PRIVATE)
        val oldGateway = prefs.getString(KEY_GATEWAY, "") ?: ""
        val previous = if (oldGateway == gateway) {
            try { JSONArray(prefs.getString(KEY_RESULTS, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        } else JSONArray()
        val merged = LinkedHashMap<String, JSONObject>()
        for (i in 0 until previous.length()) {
            val old = previous.optJSONObject(i) ?: continue
            val ip = old.optString("ip")
            if (ip.isNotBlank()) {
                old.put("online", false)
                    .put("status", if (completeSweep) "オフライン候補（今回応答なし）" else "未確認（スキャン未完了）")
                merged[ip] = old
            }
        }
        found.forEach { (ip, item) ->
            synchronized(item) {
                item.put("online", true).put("status", "オンライン")
                    .put("lastSeen", if (item.optLong("lastSeen") > 0) item.optLong("lastSeen") else System.currentTimeMillis())
                merged[ip] = item
            }
        }
        val array = JSONArray()
        merged.values.sortedWith(compareByDescending<JSONObject> { it.optBoolean("online") }.thenBy { it.optString("ip") })
            .take(MAX_SAVED_DEVICES).forEach { array.put(it) }
        val historyKey = HISTORY_PREFIX + gateway.replace(Regex("[^0-9A-Za-z_.-]"), "_")
        val oldHistory = try { JSONArray(prefs.getString(historyKey, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        val history = JSONArray()
        history.put(JSONObject().put("savedAt", System.currentTimeMillis()).put("mode", mode)
            .put("gateway", gateway).put("completeSweep", completeSweep).put("devices", array))
        for (i in 0 until minOf(oldHistory.length(), HISTORY_LIMIT - 1)) {
            oldHistory.optJSONObject(i)?.let { history.put(it) }
        }
        prefs.edit().putString(KEY_RESULTS, array.toString())
            .putString(KEY_GATEWAY, gateway).putString(KEY_GATEWAY_NAME, gatewayName)
            .putString(historyKey, history.toString()).apply()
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
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0)
        val stopPending = PendingIntent.getService(this, STOP_REQUEST_CODE, stopIntent, flags)
        return builder.setContentTitle("WiFi Scanner v2.0").setContentText(text.take(NOTIFICATION_TEXT_LIMIT))
            .setSmallIcon(android.R.drawable.stat_sys_download_done).setOngoing(true)
            .addAction(Notification.Action.Builder(android.R.drawable.ic_media_pause, "停止", stopPending).build()).build()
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
        const val EXTRA_SNMP_COMMUNITY = "snmp_community"
        const val MODE_FAST = 1
        const val MODE_DETAIL = 2
        const val MODE_DEEP = 3
        const val PREFS = "network_scan_history"
        const val KEY_RESULTS = "latest_results"
        const val KEY_GATEWAY = "latest_gateway"
        const val KEY_GATEWAY_NAME = "latest_gateway_name"
        const val HISTORY_PREFIX = "history_"
        const val HISTORY_LIMIT = 10
        private const val CHANNEL_ID = "wifi_scan_channel"
        private const val MAX_SAVED_DEVICES = 512
        private const val MAX_IDENTIFICATION_TARGETS = 16
        private const val MAX_SNMP_TARGETS = 16
        private const val MAX_WORKERS = 16
        private const val PROGRESS_INTERVAL = 32
        private const val MAX_HOSTNAME_LENGTH = 128
        private const val NOTIFICATION_TEXT_LIMIT = 120
        private const val STOP_REQUEST_CODE = 7002
        private const val DEEP_DURATION_MS = 10 * 60 * 1000L
        private const val DEEP_INTERVAL_MS = 20_000L
        private const val SINGLE_RUN_LIMIT_MS = 45_000L
        private const val ROUND_TIMEOUT_MS = 45_000L
        private const val POOL_SHUTDOWN_WAIT_MS = 1_000L
        private const val REACHABILITY_TIMEOUT_MS = 350
        private const val TCP_CONNECT_TIMEOUT_MS = 250
        private const val SNMP_TIMEOUT_MS = 500
        private val FAST_PORTS = listOf(80, 443, 554, 8080)
        private val DETAIL_PORTS = listOf(21, 22, 25, 80, 110, 139, 143, 443, 445, 554, 631, 8080, 8443)
    }
}