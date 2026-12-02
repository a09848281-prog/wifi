package jp.a09848281.wifilab

import android.Manifest
import android.app.Activity
import android.content.*
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var results: TextView
    private lateinit var networkInfo: TextView
    private lateinit var mode: RadioGroup
    private lateinit var authorizedCheck: CheckBox

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ScanService.ACTION_PROGRESS) return
            val message = intent.getStringExtra(ScanService.EXTRA_MESSAGE) ?: "スキャン中"
            runOnUiThread {
                status.text = message
                if (message.contains("完了") || message.contains("停止") || message.contains("エラー")) showSavedResults()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        registerScanReceiver()
        refreshNetworkInfo()
        showSavedResults()
        requestNotificationPermissionIfNeeded()
    }

    override fun onResume() {
        super.onResume()
        if (::networkInfo.isInitialized) refreshNetworkInfo()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(24, 28, 24, 24)
            setBackgroundColor(0xFFF4F7FB.toInt())
        }
        root.addView(TextView(this).apply {
            text = "WiFi Scanner"
            textSize = 27f
            setTextColor(0xFF182230.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "接続中の許可済みWi-Fiを診断"
            textSize = 13f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, 6, 0, 18)
        })

        val networkCard = card()
        networkCard.addView(label("現在のネットワーク"))
        networkInfo = TextView(this).apply {
            textSize = 14f
            setTextColor(0xFF182230.toInt())
            setPadding(0, 8, 0, 8)
        }
        networkCard.addView(networkInfo, match())
        root.addView(networkCard, match().apply { bottomMargin = 14 })

        val scanCard = card()
        scanCard.addView(label("スキャンモード"))
        mode = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        mode.addView(radio("高速スキャン", MODE_FAST, true))
        mode.addView(radio("詳細スキャン（限定TCPポート確認）", MODE_DETAIL))
        mode.addView(radio("超じっくりスキャン（最大10分）", MODE_DEEP))
        scanCard.addView(mode, match())
        authorizedCheck = CheckBox(this).apply {
            text = "このWi-Fiは自分が管理する、または調査許可を得ています"
            textSize = 13f
        }
        scanCard.addView(authorizedCheck, match())
        status = TextView(this).apply {
            text = "待機中"
            textSize = 13f
            setTextColor(0xFF315B91.toInt())
            setPadding(0, 12, 0, 12)
        }
        scanCard.addView(status, match())

        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "スキャン開始"
            setOnClickListener { startScan() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(Button(this).apply {
            text = "停止"
            setOnClickListener { stopScan() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        scanCard.addView(buttons, match())
        root.addView(scanCard, match().apply { bottomMargin = 14 })

        val resultCard = card()
        resultCard.addView(label("調査結果"))
        results = TextView(this).apply {
            text = "まだスキャン結果はありません。"
            textSize = 13f
            setTextColor(0xFF243247.toInt())
            typeface = android.graphics.Typeface.MONOSPACE
            setPadding(0, 10, 0, 10)
        }
        resultCard.addView(results, match())
        val exportButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        exportButtons.addView(Button(this).apply {
            text = "JSON共有"
            setOnClickListener { shareResults(true) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        exportButtons.addView(Button(this).apply {
            text = "CSV共有"
            setOnClickListener { shareResults(false) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        resultCard.addView(exportButtons, match())
        root.addView(resultCard, match())

        val scroll = ScrollView(this).apply { isFillViewport = true }
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun refreshNetworkInfo() { networkInfo.text = currentNetworkSummary() }

    private fun currentNetworkSummary(): String {
        return try {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork ?: return "Wi-Fi未接続"
        val caps = cm.getNetworkCapabilities(network)
        if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return "Wi-Fi未接続"
        val lp = cm.getLinkProperties(network)
        val ipv4 = lp?.linkAddresses?.firstOrNull { it.address is java.net.Inet4Address }
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }
            ?.gateway?.hostAddress ?: "不明"
        "接続中\nIP: ${ipv4?.address?.hostAddress ?: "不明"}\nGateway: ${gateway}\nDNS: ${lp?.dnsServers?.joinToString { it.hostAddress } ?: "不明"}"
    } catch (_: SecurityException) {
        "ネットワーク情報へのアクセスが許可されていません"
    } catch (_: Exception) {
        "ネットワーク情報を取得できません"
        }
    }

    private fun startScan() {
        if (!authorizedCheck.isChecked) {
            status.text = "調査対象の管理者から許可を得ていることを確認してください。"
            return
        }
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = cm.activeNetwork
        if (network == null || cm.getNetworkCapabilities(network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) {
            status.text = "Wi-Fiに接続してから開始してください。"
            return
        }
        val selected = when (mode.checkedRadioButtonId) {
            MODE_DETAIL -> ScanService.MODE_DETAIL
            MODE_DEEP -> ScanService.MODE_DEEP
            else -> ScanService.MODE_FAST
        }
        try {
            val intent = Intent(this, ScanService::class.java).putExtra(ScanService.EXTRA_MODE, selected)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            status.text = "スキャン開始要求を送信しました"
        } catch (e: Exception) {
            status.text = "開始できません: ${e.javaClass.simpleName}"
        }
    }

    private fun stopScan() {
        try {
            startService(Intent(this, ScanService::class.java).setAction(ScanService.ACTION_STOP))
            status.text = "停止要求を送信しました"
        } catch (e: Exception) {
            status.text = "停止要求を送れません: ${e.javaClass.simpleName}"
        }
    }

    private fun showSavedResults() {
        if (!::results.isInitialized) return
        val prefs = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
        val raw = prefs.getString(ScanService.KEY_RESULTS, null)
        if (raw.isNullOrBlank()) {
            results.text = "まだスキャン結果はありません。"
            return
        }
        results.text = try {
            val array = JSONArray(raw)
            val gateway = prefs.getString(ScanService.KEY_GATEWAY, "不明") ?: "不明"
            val gatewayName = prefs.getString(ScanService.KEY_GATEWAY_NAME, "") ?: ""
            buildString {
                append("🌳 ネットワークツリー（論理表示）\n")
                append("📡 Gateway: ").append(gatewayName.ifBlank { "名称不明" }).append(" / ").append(gateway).append('\n')
                append("└── 検出端末 ").append(array.length()).append(" 台\n")
                for (i in 0 until array.length()) {
                    val item = array.optJSONObject(i) ?: continue
                    append(if (i == array.length() - 1) "    └── " else "    ├── ")
                    append(item.optString("hostname").ifBlank { "名称不明" })
                    append(" [").append(item.optString("ip", "不明")).append(']')
                    item.optString("mac").takeIf { it.isNotBlank() }?.let { append(" MAC: ").append(it) }
                    val ports = item.optJSONArray("ports")
                    if (ports != null && ports.length() > 0) {
                        append(" TCP:")
                        for (p in 0 until ports.length()) append(' ').append(ports.optInt(p))
                    }
                    append('\n')
                }
                append("\n※機器名/MACは取得できた場合のみ表示。機種・OSの確定情報ではありません。")
            }
        } catch (_: Exception) { "保存済みデータを読み取れませんでした。" }
    }

    private fun shareResults(asJson: Boolean) {
        val prefs = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
        val raw = prefs.getString(ScanService.KEY_RESULTS, null)
        if (raw.isNullOrBlank()) {
            status.text = "共有できるスキャン結果がありません"
            return
        }
        val content = try {
            val array = JSONArray(raw)
            if (asJson) {
                JSONObject().put("appVersion", "1.5")
                    .put("gateway", prefs.getString(ScanService.KEY_GATEWAY, ""))
                    .put("createdAt", System.currentTimeMillis())
                    .put("devices", array).toString(2)
            } else {
                buildString {
                    append("ip,hostname,mac,gateway,ports,last_seen\n")
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val columns = listOf(
                            item.optString("ip"), item.optString("hostname"), item.optString("mac"),
                            item.optString("gateway"),
                            item.optJSONArray("ports")?.let { p -> (0 until p.length()).joinToString(";") { p.optInt(it).toString() } } ?: "",
                            item.optLong("lastSeen").toString()
                        )
                        append(columns.joinToString(",") { csvCell(it) }).append('\n')
                    }
                }
            }
        } catch (_: Exception) {
            status.text = "結果を変換できませんでした"
            return
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, if (asJson) "WiFi Scanner JSON" else "WiFi Scanner CSV")
            putExtra(Intent.EXTRA_TEXT, content)
        }
        try { startActivity(Intent.createChooser(send, "スキャン結果を共有")) }
        catch (_: Exception) { status.text = "共有アプリを開けませんでした" }
    }

    private fun csvCell(value: String): String {
        val trimmed = value.trimStart()
        val safe = if (trimmed.startsWith("=") || trimmed.startsWith("+") ||
            trimmed.startsWith("-") || trimmed.startsWith("@")) "'$value" else value
        return "\"" + safe.replace("\"", "\"\"").replace("\r", " ").replace("\n", " ") + "\""
    }

    private fun registerScanReceiver() {
        val filter = IntentFilter(ScanService.ACTION_PROGRESS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
        else {
            @Suppress("DEPRECATION")
            registerReceiver(receiver, filter)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
        }
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQUEST_NOTIFICATIONS && grantResults.firstOrNull() != PackageManager.PERMISSION_GRANTED) {
            status.text = "通知は許可されていません。Androidのタスク管理画面では実行状態を確認できます。"
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(16, 14, 16, 14)
        setBackgroundColor(0xFFFFFFFF.toInt())
    }
    private fun label(value: String) = TextView(this).apply {
        text = value; textSize = 12f; setTextColor(0xFF68778A.toInt())
    }
    private fun radio(value: String, id: Int, checked: Boolean = false) = RadioButton(this).apply {
        text = value; this.id = id; isChecked = checked; textSize = 14f
    }
    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) { }
        super.onDestroy()
    }

    companion object {
        private const val MODE_FAST = 1
        private const val MODE_DETAIL = 2
        private const val MODE_DEEP = 3
        private const val REQUEST_NOTIFICATIONS = 42
    }
}
