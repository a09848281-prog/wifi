package jp.a09848281.wifilab

import android.Manifest
import android.app.Activity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var results: TextView
    private lateinit var mode: RadioGroup
    private lateinit var authorizedCheck: CheckBox
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != ScanService.ACTION_PROGRESS) return
            val message = intent.getStringExtra(ScanService.EXTRA_MESSAGE) ?: "スキャン中"
            runOnUiThread { status.text = message; if (message.contains("完了") || message.contains("停止")) showSavedResults() }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        registerScanReceiver()
        showSavedResults()
        requestNotificationPermissionIfNeeded()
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
            text = "接続中のWi-Fiを調査 · Android単体で動作"
            textSize = 13f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, 6, 0, 18)
        })
        val networkCard = card()
        networkCard.addView(label("現在のネットワーク"))
        networkCard.addView(TextView(this).apply {
            text = currentNetworkSummary()
            textSize = 14f
            setTextColor(0xFF182230.toInt())
            setPadding(0, 8, 0, 8)
        })
        root.addView(networkCard, match().apply { bottomMargin = 14 })
        val scanCard = card()
        scanCard.addView(label("スキャンモード"))
        mode = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        mode.addView(radio("高速スキャン", MODE_FAST, true))
        mode.addView(radio("詳細スキャン（ポート・サービス確認）", MODE_DETAIL))
        mode.addView(radio("超じっくりスキャン（最大10分）", MODE_DEEP))
        scanCard.addView(mode, match())
        authorizedCheck = CheckBox(this).apply {
            text = "自分が管理する、または調査許可を得たWi-Fiです"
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
        }, LinearLayout.LayoutParams(0, -2, 1f))
        buttons.addView(Button(this).apply {
            text = "停止"
            setOnClickListener { stopScan() }
        }, LinearLayout.LayoutParams(0, -2, 1f))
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
        }, LinearLayout.LayoutParams(0, -2, 1f))
        exportButtons.addView(Button(this).apply {
            text = "CSV共有"
            setOnClickListener { shareResults(false) }
        }, LinearLayout.LayoutParams(0, -2, 1f))
        resultCard.addView(exportButtons, match())
        val scroll = ScrollView(this)
        scroll.addView(root)
        root.addView(resultCard, match())
        setContentView(scroll)
    }

    private fun currentNetworkSummary(): String {
        return try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
            val network = cm.activeNetwork ?: return "Wi-Fi未接続"
            val caps = cm.getNetworkCapabilities(network)
            if (caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) return "Wi-Fi未接続"
            val lp = cm.getLinkProperties(network)
            val ipv4 = lp?.linkAddresses?.firstOrNull { it.address is java.net.Inet4Address }
            val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute }?.gateway?.hostAddress ?: "不明"
            "接続中\nIP: ${ipv4?.address?.hostAddress ?: "不明"}\nルーター/Gateway: $gateway\nDNS: ${lp?.dnsServers?.joinToString { it.hostAddress } ?: "不明"}"
        } catch (_: Exception) { "ネットワーク情報を取得できません" }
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
        val intent = Intent(this, ScanService::class.java).putExtra(ScanService.EXTRA_MODE, selected)
        try {
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(intent) else startService(intent)
            status.text = "スキャン開始要求を送信しました"
        } catch (e: Exception) {
            status.text = "開始できません: ${e.javaClass.simpleName}"
        }
    }

    private fun stopScan() {
        startService(Intent(this, ScanService::class.java).setAction(ScanService.ACTION_STOP))
        status.text = "停止要求を送信しました"
    }

    private fun showSavedResults() {
        val raw = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE).getString(ScanService.KEY_RESULTS, null)
        if (raw.isNullOrBlank()) return
        results.text = try {
            val array = JSONArray(raw)
            buildString {
                append("🌳 ネットワークツリー（ゲートウェイ起点の整理表示）\n")
                val prefs = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
                val gateway = if (array.length() > 0) array.getJSONObject(0).optString("gateway", prefs.getString(ScanService.KEY_GATEWAY, "不明")) else prefs.getString(ScanService.KEY_GATEWAY, "不明") ?: "不明"
                val routerName = if (array.length() > 0) array.getJSONObject(0).optString("gatewayName", "") else ""
                append("📡 ルーター: ").append(routerName.ifBlank { "名称不明" })
                    .append(" / ").append(gateway).append("\n")
                append("└── 検出端末 ").append(array.length()).append(" 台\n")
                for (i in 0 until array.length()) {
                    val item = array.getJSONObject(i)
                    append(if (i == array.length() - 1) "    └── " else "    ├── ")
                    append(item.optString("hostname").ifBlank { "名称不明" })
                    append("  [").append(item.optString("ip")).append("]")
                    val mac = item.optString("mac", "")
                    if (mac.isNotBlank()) append("  MAC: ").append(mac)
                    val ports = item.optJSONArray("ports")
                    if (ports != null && ports.length() > 0) {
                        append("  ports:")
                        for (p in 0 until ports.length()) append(" ").append(ports.optInt(p))
                    }
                    append("\n")
                }
                append("\n名称・MACは取得できた場合のみ表示。ツリーは論理的な整理表示で、物理配線を示しません。")
            }
        } catch (_: Exception) { "保存済みデータを読み取れませんでした。" }
    }

    private fun shareResults(asJson: Boolean) {
        val raw = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
            .getString(ScanService.KEY_RESULTS, null)
        if (raw.isNullOrBlank()) {
            status.text = "共有できるスキャン結果がありません"
            return
        }
        val content = try {
            val array = JSONArray(raw)
            if (asJson) {
                JSONObject().put("createdAt", System.currentTimeMillis())
                    .put("devices", array).toString(2)
            } else {
                buildString {
                    append("ip,hostname,mac,gateway,ports,last_seen\n")
                    for (i in 0 until array.length()) {
                        val item = array.getJSONObject(i)
                        val columns = listOf(
                            item.optString("ip"), item.optString("hostname"),
                            item.optString("mac"), item.optString("gateway"),
                            item.optJSONArray("ports")?.let { p -> (0 until p.length()).joinToString(";") { p.optInt(it).toString() } } ?: "",
                            item.optLong("lastSeen").toString()
                        )
                        append(columns.joinToString(",") { it.replace(",", " ").replace("\n", " ") })
                        append('\n')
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
        startActivity(Intent.createChooser(send, "スキャン結果を共有"))
    }

    private fun registerScanReceiver() {
        val filter = IntentFilter(ScanService.ACTION_PROGRESS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(receiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(receiver, filter)
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 42)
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
    private fun match() = LinearLayout.LayoutParams(-1, -2)

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    companion object {
        private const val MODE_FAST = 1
        private const val MODE_DETAIL = 2
        private const val MODE_DEEP = 3
    }
}
