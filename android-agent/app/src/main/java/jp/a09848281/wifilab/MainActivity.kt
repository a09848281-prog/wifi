package jp.a09848281.wifilab

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.*
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.*
import org.json.JSONArray
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var summary: TextView
    private lateinit var networkInfo: TextView
    private lateinit var snmpCommunity: EditText
    private lateinit var authorizedCheck: CheckBox
    private lateinit var tree: ExpandableListView
    private lateinit var apInfo: TextView
    private lateinit var ouiInfo: TextView
    private lateinit var ouiRefreshButton: Button
    private val treeAdapter by lazy { DeviceTreeAdapter() }
    private var pendingApScan = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                ScanService.ACTION_PROGRESS -> {
                    val message = intent.getStringExtra(ScanService.EXTRA_MESSAGE) ?: "スキャン中"
                    runOnUiThread {
                        status.text = message
                        if (message.contains("完了") || message.contains("停止") || message.contains("エラー")) {
                            showSavedResults()
                        }
                    }
                }
                WifiManager.SCAN_RESULTS_AVAILABLE_ACTION -> {
                    val updated = intent.getBooleanExtra(WifiManager.EXTRA_RESULTS_UPDATED, false)
                    runOnUiThread { showApResults(updated) }
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        registerReceivers()
        refreshNetworkInfo()
        showSavedResults()
        requestNotificationPermissionIfNeeded()
        OuiDatabase.initialize(this)
        refreshOuiDatabase(force = false)
    }

    override fun onResume() {
        super.onResume()
        if (::networkInfo.isInitialized) refreshNetworkInfo()
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(20, 24, 20, 24)
            setBackgroundColor(0xFFF3F6FA.toInt())
        }
        root.addView(TextView(this).apply {
            text = "WiFi Scanner 2.1"
            textSize = 27f
            setTextColor(0xFF182230.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        })
        root.addView(TextView(this).apply {
            text = "許可されたローカルWi-Fiの端末・サービス・メーカー情報を調査"
            textSize = 13f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, 6, 0, 16)
        })

        val networkCard = card()
        networkCard.addView(label("現在のネットワーク"))
        networkInfo = TextView(this).apply {
            textSize = 13f
            setTextColor(0xFF182230.toInt())
            setPadding(0, 8, 0, 8)
        }
        networkCard.addView(networkInfo, match())
        root.addView(networkCard, match().apply { bottomMargin = 12 })

        val scanCard = card()
        scanCard.addView(label("スキャンモード"))
        val mode = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        mode.addView(radio("高速スキャン", MODE_FAST, true))
        mode.addView(radio("詳細スキャン（サービス・バナーも確認）", MODE_DETAIL))
        mode.addView(radio("超じっくりスキャン（最大10分）", MODE_DEEP))
        scanCard.addView(mode, match())
        scanCard.addView(label("SNMP読み取り（任意）"))
        snmpCommunity = EditText(this).apply {
            hint = "既に設定済みの読み取りコミュニティのみ入力"
            textSize = 13f
            setSingleLine(true)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            filters = arrayOf(android.text.InputFilter.LengthFilter(64))
        }
        scanCard.addView(snmpCommunity, match())
        scanCard.addView(TextView(this).apply {
            text = "※入力値は保存しません。未入力ならSNMP照会は行いません。総当たりや既定値の試行はしません。"
            textSize = 11f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, 2, 0, 8)
        })
        authorizedCheck = CheckBox(this).apply {
            text = "このWi-Fiは自分が管理する、または調査許可を得ています"
            textSize = 12f
        }
        scanCard.addView(authorizedCheck, match())
        status = TextView(this).apply {
            text = "待機中"
            textSize = 13f
            setTextColor(0xFF315B91.toInt())
            setPadding(0, 10, 0, 10)
        }
        scanCard.addView(status, match())
        val scanButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        scanButtons.addView(Button(this).apply {
            text = "スキャン開始"
            setOnClickListener { startScan(mode.checkedRadioButtonId) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        scanButtons.addView(Button(this).apply {
            text = "停止"
            setOnClickListener { stopScan() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        scanCard.addView(scanButtons, match())
        root.addView(scanCard, match().apply { bottomMargin = 12 })

        val resultCard = card()
        resultCard.addView(label("端末マップ（グループをタップして展開）"))
        summary = TextView(this).apply {
            text = "まだ検出結果はありません"
            textSize = 12f
            setTextColor(0xFF475569.toInt())
            setPadding(0, 8, 0, 8)
        }
        resultCard.addView(summary, match())
        tree = ExpandableListView(this).apply {
            setAdapter(treeAdapter)
            dividerHeight = 1
            setGroupIndicator(null)
            isNestedScrollingEnabled = true
            isVerticalScrollBarEnabled = true
            setOnTouchListener { child, event ->
                when (event.actionMasked) {
                    MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE ->
                        child.parent?.requestDisallowInterceptTouchEvent(true)
                    MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                        child.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
        }
        resultCard.addView(tree, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(480)
        ))
        val resultButtons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        resultButtons.addView(Button(this).apply {
            text = "JSON共有"
            setOnClickListener { shareResults(true) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        resultButtons.addView(Button(this).apply {
            text = "CSV共有"
            setOnClickListener { shareResults(false) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        resultCard.addView(resultButtons, match())
        resultCard.addView(Button(this).apply {
            text = "前回スキャンと比較"
            setOnClickListener { compareHistory() }
        }, match())
        root.addView(resultCard, match().apply { bottomMargin = 12 })

        val apCard = card()
        apCard.addView(label("周辺Wi-Fiアクセスポイント"))
        apInfo = TextView(this).apply {
            text = "まだAP情報を取得していません"
            textSize = 12f
            setTextColor(0xFF243247.toInt())
            setPadding(0, 8, 0, 8)
        }
        apCard.addView(apInfo, match())
        apCard.addView(Button(this).apply {
            text = "周辺AP・チャンネルを調査"
            setOnClickListener { startApScan() }
        }, match())
        root.addView(apCard, match().apply { bottomMargin = 12 })

        val dbCard = card()
        dbCard.addView(label("メーカー識別データベース"))
        ouiInfo = TextView(this).apply {
            text = "IEEE OUIデータベースを確認中"
            textSize = 12f
            setTextColor(0xFF475569.toInt())
            setPadding(0, 8, 0, 8)
        }
        dbCard.addView(ouiInfo, match())
        ouiRefreshButton = Button(this).apply {
            text = "IEEEメーカーDBを更新"
            setOnClickListener { refreshOuiDatabase(force = true) }
        }
        dbCard.addView(ouiRefreshButton, match())
        root.addView(dbCard, match())

        val scroll = ScrollView(this).apply { isFillViewport = true }
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun refreshOuiDatabase(force: Boolean) {
        if (!::ouiRefreshButton.isInitialized || !::ouiInfo.isInitialized) return
        ouiRefreshButton.isEnabled = false
        ouiRefreshButton.text = "メーカーDB更新中…"
        ouiInfo.text = "IEEE公開DBを確認・取得しています…"

        OuiDatabase.refreshAsync(this, force = force) { message ->
            if (isFinishing || isDestroyed) return@refreshAsync
            ouiInfo.text = message
            ouiRefreshButton.isEnabled = true
            ouiRefreshButton.text = "IEEEメーカーDBを更新"
            reclassifySavedResults()
        }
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
        val ipv6 = lp?.linkAddresses?.filter { it.address is java.net.Inet6Address }
            ?.map { it.address.hostAddress ?: "" }?.filter { it.isNotBlank() }?.take(4).orEmpty()
        val gateway = lp?.routes?.firstOrNull { it.isDefaultRoute && it.gateway is java.net.Inet4Address }
            ?.gateway?.hostAddress ?: "不明"
        buildString {
            append("接続中\nIPv4: ").append(ipv4?.address?.hostAddress ?: "なし")
            append("\nIPv6: ").append(if (ipv6.isEmpty()) "なし／取得不可" else ipv6.joinToString("\n      "))
            append("\nGateway: ").append(gateway)
            append("\nDNS: ").append(lp?.dnsServers?.joinToString { it.hostAddress ?: "" } ?: "不明")
        }
    } catch (_: SecurityException) {
        "ネットワーク情報へのアクセスが許可されていません"
    } catch (_: Exception) {
        "ネットワーク情報を取得できません"
        }
    }

    private fun startScan(modeId: Int) {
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
        val selected = when (modeId) {
            MODE_DETAIL -> ScanService.MODE_DETAIL
            MODE_DEEP -> ScanService.MODE_DEEP
            else -> ScanService.MODE_FAST
        }
        try {
            val intent = Intent(this, ScanService::class.java)
                .putExtra(ScanService.EXTRA_MODE, selected)
                .putExtra(ScanService.EXTRA_SNMP_COMMUNITY, snmpCommunity.text.toString().trim())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent) else startService(intent)
            status.text = "スキャン開始要求を送信しました"
        } catch (e: Exception) {
            status.text = "開始できません: " + e.javaClass.simpleName
        }
    }

    private fun stopScan() {
        try {
            startService(Intent(this, ScanService::class.java).setAction(ScanService.ACTION_STOP))
            status.text = "停止要求を送信しました"
        } catch (e: Exception) {
            status.text = "停止要求を送れません: " + e.javaClass.simpleName
        }
    }

    private fun showSavedResults() {
        if (!::tree.isInitialized) return
        val prefs = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
        val raw = prefs.getString(ScanService.KEY_RESULTS, null)
        if (raw.isNullOrBlank()) {
            summary.text = "まだスキャン結果はありません"
            treeAdapter.update(JSONArray())
            return
        }
        try {
            val array = JSONArray(raw)
            val gateway = prefs.getString(ScanService.KEY_GATEWAY, "不明") ?: "不明"
            val online = (0 until array.length()).count { array.optJSONObject(it)?.optBoolean("online") == true }
            val offlineCandidate = (0 until array.length()).count {
                array.optJSONObject(it)?.optString("status")?.startsWith("オフライン候補") == true
            }
            val unconfirmed = array.length() - online - offlineCandidate
            summary.text = "Gateway: " + gateway + " ／ 合計 " + array.length() +
                "台 ／ オンライン " + online + "台 ／ オフライン候補 " + offlineCandidate + "台 ／ 未確認 " + unconfirmed + "台"
            treeAdapter.update(array)
            for (i in 0 until treeAdapter.groupCount) tree.expandGroup(i)
        } catch (_: Exception) {
            summary.text = "保存データを読み取れませんでした"
            treeAdapter.update(JSONArray())
        }
    }

    private fun reclassifySavedResults() {
        val prefs = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
        val raw = prefs.getString(ScanService.KEY_RESULTS, null) ?: return
        try {
            val array = JSONArray(raw)
            for (i in 0 until array.length()) {
                array.optJSONObject(i)?.let { DeviceClassifier.apply(it) }
            }
            prefs.edit().putString(ScanService.KEY_RESULTS, array.toString()).apply()
            showSavedResults()
        } catch (_: Exception) {}
    }

    private fun compareHistory() {
        val prefs = getSharedPreferences(ScanService.PREFS, MODE_PRIVATE)
        val gateway = prefs.getString(ScanService.KEY_GATEWAY, "") ?: ""
        if (gateway.isBlank()) {
            showMessage("履歴なし", "まず一度スキャンしてください。")
            return
        }
        val key = ScanService.HISTORY_PREFIX + gateway.replace(Regex("[^0-9A-Za-z_.-]"), "_")
        val history = try { JSONArray(prefs.getString(key, "[]") ?: "[]") } catch (_: Exception) { JSONArray() }
        if (history.length() < 2) {
            showMessage("比較できません", "比較には同じGatewayで2回以上のスキャンが必要です。")
            return
        }
        val currentSnapshot = history.optJSONObject(0) ?: JSONObject()
        val previousSnapshot = history.optJSONObject(1) ?: JSONObject()
        val current = toMap(currentSnapshot.optJSONArray("devices") ?: JSONArray())
        val previous = toMap(previousSnapshot.optJSONArray("devices") ?: JSONArray())
        val newlySeen = current.keys - previous.keys
        val onlineNow = current.keys.filter {
            current[it]?.optBoolean("online") == true && previous[it]?.optBoolean("online") != true
        }
        val offlineNow = current.keys.intersect(previous.keys).filter {
            current[it]?.optString("status")?.startsWith("オフライン候補") == true &&
                previous[it]?.optBoolean("online") == true
        }
        val df = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        val currentDate = df.format(Date(currentSnapshot.optLong("savedAt")))
        val previousDate = df.format(Date(previousSnapshot.optLong("savedAt")))
        val text = buildString {
            append("今回：").append(currentDate).append("\n前回：").append(previousDate).append("\n\n")
            append("新しく確認：").append(newlySeen.size).append("台\n")
            newlySeen.sorted().forEach { append("  + ").append(it).append('\n') }
            append("\nオンライン化：").append(onlineNow.size).append("台\n")
            onlineNow.sorted().forEach { append("  ↑ ").append(it).append('\n') }
            append("\nオフライン候補化：").append(offlineNow.size).append("台\n")
            offlineNow.sorted().forEach { append("  ↓ ").append(it).append('\n') }
            if (currentSnapshot.optBoolean("completeSweep") != true) {
                append("\n※今回のスキャンは全範囲を確認できていません。未検出端末をオフラインと断定しないでください。")
            }
        }
        showMessage("前回スキャンとの比較", text)
    }

    private fun toMap(array: JSONArray): Map<String, JSONObject> {
        val result = LinkedHashMap<String, JSONObject>()
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val ip = item.optString("ip")
            if (ip.isNotBlank()) result[ip] = item
        }
        return result
    }

    private fun startApScan() {
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            pendingApScan = true
            requestPermissions(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION), REQUEST_LOCATION)
            return
        }
        val location = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && !location.isLocationEnabled) {
            apInfo.text = "Androidの位置情報サービスをONにしてから再試行してください。"
            return
        }
        pendingApScan = true
        val started = WifiChannelScanner.start(this)
        apInfo.text = if (started) "周辺APをスキャン中…" else
            "新しいスキャンを開始できませんでした。保存済み結果を表示します。\n" +
                WifiChannelScanner.format(this, false)
        if (!started) pendingApScan = false
    }

    private fun showApResults(fresh: Boolean) {
        apInfo.text = WifiChannelScanner.format(this, fresh)
        pendingApScan = false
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
                JSONObject().put("appVersion", "2.0.0")
                    .put("gateway", prefs.getString(ScanService.KEY_GATEWAY, ""))
                    .put("createdAt", System.currentTimeMillis()).put("devices", array).toString(2)
            } else {
                buildString {
                    append("ip,status,hostname,manufacturer,model,os,mac,ports,last_seen,source\n")
                    for (i in 0 until array.length()) {
                        val item = array.optJSONObject(i) ?: continue
                        val ports = item.optJSONArray("ports")?.let { p ->
                            (0 until p.length()).joinToString(";") { p.optInt(it).toString() }
                        } ?: ""
                        val columns = listOf(
                            item.optString("ip"), item.optString("status"), item.optString("hostname"),
                            item.optString("manufacturer"), item.optString("modelGuess"), item.optString("osGuess"),
                            item.optString("mac"), ports, item.optLong("lastSeen").toString(), item.optString("source")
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

    private fun registerReceivers() {
        val filter = IntentFilter(ScanService.ACTION_PROGRESS).apply {
            addAction(WifiManager.SCAN_RESULTS_AVAILABLE_ACTION)
        }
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
            status.text = "通知は許可されていません。進捗通知が表示されない場合があります。"
        } else if (requestCode == REQUEST_LOCATION) {
            if (grantResults.firstOrNull() == PackageManager.PERMISSION_GRANTED && pendingApScan) {
                startApScan()
            } else {
                pendingApScan = false
                apInfo.text = "周辺AP調査には位置情報権限が必要です。"
            }
        }
    }

    private inner class DeviceTreeAdapter : BaseExpandableListAdapter() {
        private val online = ArrayList<JSONObject>()
        private val offline = ArrayList<JSONObject>()
        private val unknown = ArrayList<JSONObject>()

        fun update(array: JSONArray) {
            online.clear()
            offline.clear()
            unknown.clear()
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                when {
                    item.optBoolean("online") -> online.add(item)
                    item.optString("status").startsWith("オフライン候補") -> offline.add(item)
                    else -> unknown.add(item)
                }
            }
            notifyDataSetChanged()
        }

        override fun getGroupCount() = 3
        override fun getChildrenCount(groupPosition: Int) = when (groupPosition) {
            0 -> online.size
            1 -> offline.size
            else -> unknown.size
        }
        override fun getGroup(groupPosition: Int): Any = when (groupPosition) {
            0 -> "オンライン (" + online.size + ")"
            1 -> "オフライン候補 (" + offline.size + ")"
            else -> "未確認 (" + unknown.size + ")"
        }
        override fun getChild(groupPosition: Int, childPosition: Int): Any = when (groupPosition) {
            0 -> online[childPosition]
            1 -> offline[childPosition]
            else -> unknown[childPosition]
        }
        override fun getGroupId(groupPosition: Int) = groupPosition.toLong()
        override fun getChildId(groupPosition: Int, childPosition: Int) = groupPosition * 10000L + childPosition
        override fun hasStableIds() = false
        override fun isChildSelectable(groupPosition: Int, childPosition: Int) = true

        override fun getGroupView(groupPosition: Int, isExpanded: Boolean, convertView: View?, parent: ViewGroup): View {
            return (convertView as? TextView ?: TextView(this@MainActivity)).apply {
                text = getGroup(groupPosition).toString()
                textSize = 15f
                setTextColor(0xFF182230.toInt())
                setTypeface(null, android.graphics.Typeface.BOLD)
                setPadding(12, 15, 12, 15)
                setBackgroundColor(0xFFE8EEF5.toInt())
            }
        }

        override fun getChildView(
            groupPosition: Int, childPosition: Int, isLastChild: Boolean,
            convertView: View?, parent: ViewGroup
        ): View {
            val item = getChild(groupPosition, childPosition) as JSONObject
            val upnp = item.optJSONObject("upnp") ?: JSONObject()
            val snmp = item.optJSONObject("snmp") ?: JSONObject()
            val title = item.optString("hostname").ifBlank { item.optString("netbiosName") }
                .ifBlank { upnp.optString("friendlyName") }.ifBlank { item.optString("ip") }
            val ports = item.optJSONArray("ports")?.let { p ->
                (0 until p.length()).joinToString(",") { p.optInt(it).toString() }
            } ?: ""
            val serviceNames = item.optJSONArray("services")?.let { a ->
                (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("type") }.distinct().joinToString(",")
            } ?: ""
            val evidence = item.optJSONArray("evidence")?.let { a ->
                (0 until a.length()).map { a.optString(it) }.joinToString("\n")
            } ?: ""
            val banners = item.optJSONArray("banners")?.let { a ->
                (0 until a.length()).map { a.optString(it) }.joinToString("\n")
            } ?: ""
            val detail = buildString {
                append("端末: ").append(title).append('\n')
                append("IP: ").append(item.optString("ip")).append("  状態: ").append(item.optString("status")).append('\n')
                append("メーカー: ").append(item.optString("manufacturer").ifBlank { "不明" }).append('\n')
                append("機種候補: ").append(item.optString("modelGuess").ifBlank { "不明" }).append('\n')
                if (upnp.optString("modelDescription").isNotBlank()) append("説明: ").append(upnp.optString("modelDescription")).append('\n')
                append("OS候補: ").append(item.optString("osGuess").ifBlank { "不明" })
                    .append("（信頼度: ").append(item.optString("confidence", "低")).append("）\n")
                append("MAC: ").append(item.optString("mac").ifBlank { "取得不可" }).append('\n')
                append("TCPポート: ").append(ports.ifBlank { "なし／未確認" }).append('\n')
                if (serviceNames.isNotBlank()) append("mDNSサービス: ").append(serviceNames).append('\n')
                if (item.optString("ssdpServer").isNotBlank()) append("UPnP/SSDP: ").append(item.optString("ssdpServer")).append('\n')
                if (item.optString("netbiosName").isNotBlank()) append("NetBIOS名: ").append(item.optString("netbiosName")).append('\n')
                if (snmp.optString("sysName").isNotBlank()) append("SNMP名: ").append(snmp.optString("sysName")).append('\n')
                if (snmp.optString("sysDescr").isNotBlank()) append("SNMP説明: ").append(snmp.optString("sysDescr")).append('\n')
                if (banners.isNotBlank()) append("サービス応答: \n").append(banners).append('\n')
                if (evidence.isNotBlank()) append("推定根拠:\n").append(evidence).append('\n')
                append("最終確認: ").append(if (item.optLong("lastSeen") > 0)
                    DateFormat.getDateTimeInstance().format(Date(item.optLong("lastSeen"))) else "不明")
            }
            return (convertView as? TextView ?: TextView(this@MainActivity)).apply {
                this.text = detail
                textSize = 12f
                setTextColor(0xFF243247.toInt())
                setPadding(20, 12, 12, 12)
                setBackgroundColor(0xFFFFFFFF.toInt())
            }
        }
    }

    private fun showMessage(title: String, message: String) {
        AlertDialog.Builder(this).setTitle(title).setMessage(message)
            .setPositiveButton("閉じる", null).show()
    }
    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(14, 12, 14, 12)
        setBackgroundColor(0xFFFFFFFF.toInt())
    }
    private fun label(value: String) = TextView(this).apply {
        text = value; textSize = 12f; setTextColor(0xFF68778A.toInt())
    }
    private fun radio(value: String, id: Int, checked: Boolean = false) = RadioButton(this).apply {
        text = value; this.id = id; isChecked = checked; textSize = 13f
    }
    private fun match() = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    override fun onDestroy() {
        try { unregisterReceiver(receiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    companion object {
        private const val MODE_FAST = 1
        private const val MODE_DETAIL = 2
        private const val MODE_DEEP = 3
        private const val REQUEST_NOTIFICATIONS = 42
        private const val REQUEST_LOCATION = 43
    }
}