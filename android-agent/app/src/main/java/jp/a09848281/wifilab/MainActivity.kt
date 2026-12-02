package jp.a09848281.wifilab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import java.util.concurrent.TimeUnit
import java.util.concurrent.Executors
import java.util.concurrent.ExecutorService
import java.util.concurrent.CountDownLatch
import java.util.Collections
import java.net.InetAddress
import java.net.Inet4Address
import android.net.NetworkCapabilities
import java.util.Calendar
import android.provider.Settings
import android.net.ConnectivityManager
import android.content.Intent
import android.app.usage.NetworkStatsManager
import android.app.admin.DevicePolicyManager
import android.app.AppOpsManager
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private lateinit var wifiManager: WifiManager
    private lateinit var statusView: TextView
    private lateinit var ssidView: TextView
    private lateinit var passwordView: TextView
    private lateinit var startButton: Button
    private lateinit var stopButton: Button
    private lateinit var helpView: TextView
    private lateinit var permissionView: TextView
    private lateinit var usageView: TextView
    private lateinit var scanStatusView: TextView
    private lateinit var scanResultsView: TextView
    private lateinit var quotaView: TextView
    private lateinit var quotaInput: android.widget.EditText
    private val preferences by lazy { getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE) }
    private var usageQueryInProgress = false
    private var scanInProgress = false
    private var scanExecutor: ExecutorService? = null

    private var reservation: WifiManager.LocalOnlyHotspotReservation? = null
    private var permissionRequestInProgress = false
    private val mainHandler = Handler(Looper.getMainLooper())

    private val hotspotCallback = object : WifiManager.LocalOnlyHotspotCallback() {
        override fun onStarted(value: WifiManager.LocalOnlyHotspotReservation) {
            runOnUiThread {
                if (isFinishing || isDestroyed) {
                    value.close()
                    return@runOnUiThread
                }
                reservation?.close()
                reservation = value
                showCredentials(value)
                statusView.text = "● ローカルWi-Fi 起動中"
                statusView.setTextColor(0xFF16865B.toInt())
                startButton.isEnabled = false
                stopButton.isEnabled = true
                helpView.text = "接続端末同士とこのAndroid端末のローカル通信に使えます。通常のインターネット共有ではありません。"
            }
        }

        override fun onStopped() {
            runOnUiThread {
                reservation = null
                clearCredentials()
                statusView.text = "● 停止しました"
                statusView.setTextColor(0xFF68778A.toInt())
                startButton.isEnabled = true
                stopButton.isEnabled = false
                helpView.text = "OSまたはユーザー操作でアクセスポイントが停止しました。必要なら再度開始してください。"
            }
        }

        override fun onFailed(reason: Int) {
            runOnUiThread {
                reservation = null
                clearCredentials()
                statusView.text = "● 起動できませんでした（code=$reason）"
                statusView.setTextColor(0xFFC43F4B.toInt())
                startButton.isEnabled = true
                stopButton.isEnabled = false
                helpView.text = "Wi-Fi状態、他のテザリング利用、端末の同時接続制限、権限を確認してください。"
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        wifiManager = applicationContext.getSystemService(Context.WIFI_SERVICE) as WifiManager
        buildUi()
        renderInitialState()
        refreshPermissionStatus()
    }

    override fun onResume() {
        super.onResume()
        if (::permissionView.isInitialized) refreshPermissionStatus()
    }

    private fun buildUi() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(24), dp(20), dp(24))
            setBackgroundColor(0xFFF4F7FB.toInt())
        }

        val title = TextView(this).apply {
            text = "WiFi Lab Host"
            textSize = 25f
            setTextColor(0xFF182230.toInt())
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        root.addView(title, matchWrap())

        val subtitle = TextView(this).apply {
            text = "Galaxy A22 5G · Android 13 対応プロトタイプ"
            textSize = 13f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, dp(6), 0, dp(18))
        }
        root.addView(subtitle, matchWrap())

        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        statusView = TextView(this).apply {
            textSize = 16f
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            setTextColor(0xFF68778A.toInt())
        }
        card.addView(statusView, matchWrap())

        val description = TextView(this).apply {
            text = "Androidの公開APIで作成できるローカル専用アクセスポイントを管理します。"
            textSize = 12f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, dp(8), 0, dp(14))
        }
        card.addView(description, matchWrap())

        ssidView = makeInfoText()
        passwordView = makeInfoText()
        card.addView(label("SSID"))
        card.addView(ssidView, matchWrap())
        card.addView(label("接続パスワード"))
        card.addView(passwordView, matchWrap())

        val copyButton = Button(this).apply {
            text = "接続情報をコピー"
            setOnClickListener { copyCredentials() }
        }
        card.addView(copyButton, matchWrap())

        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        startButton = Button(this).apply {
            text = "Wi-Fiを開始"
            setOnClickListener { requestPermissionThenStart() }
        }
        stopButton = Button(this).apply {
            text = "停止"
            isEnabled = false
            setOnClickListener { stopHotspot() }
        }
        buttons.addView(startButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            marginEnd = dp(6)
        })
        buttons.addView(stopButton, LinearLayout.LayoutParams(0, dp(52), 1f).apply {
            marginStart = dp(6)
        })
        card.addView(buttons, matchWrap())
        root.addView(card, matchWidthWrap().apply { bottomMargin = dp(16) })

        val quotaCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        quotaCard.addView(label("通信量ポリシー（設定値の保存）"))
        quotaView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF182230.toInt())
            setPadding(0, dp(8), 0, dp(8))
        }
        quotaCard.addView(quotaView, matchWrap())
        quotaInput = android.widget.EditText(this).apply {
            hint = "1台あたりの上限 MB（例：1）"
            inputType = android.text.InputType.TYPE_CLASS_NUMBER or
                android.text.InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
        }
        quotaCard.addView(quotaInput, matchWrap())
        quotaCard.addView(Button(this).apply {
            text = "通信量上限を保存"
            setOnClickListener { saveQuotaLimit() }
        }, matchWrap())
        quotaCard.addView(TextView(this).apply {
            text = "受信 + 送信の合計で判定するための設定値です。現状のLocalOnlyHotspot APIは接続端末ごとのカウンターや遮断機能を提供しないため、この値は保存のみで実際の通信制限は行いません。"
            textSize = 11f
            setTextColor(0xFF8A98A9.toInt())
            setPadding(0, dp(8), 0, 0)
        }, matchWrap())
        root.addView(quotaCard, matchWidthWrap().apply { bottomMargin = dp(16) })

        val capabilityCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        capabilityCard.addView(label("権限・端末能力チェック"))
        permissionView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF43536A.toInt())
            setPadding(0, dp(10), 0, dp(10))
        }
        capabilityCard.addView(permissionView, matchWrap())
        capabilityCard.addView(Button(this).apply {
            text = "使用状況アクセス設定を開く"
            setOnClickListener { openUsageAccessSettings() }
        }, matchWrap())
        capabilityCard.addView(Button(this).apply {
            text = "権限状態を再確認"
            setOnClickListener { refreshPermissionStatus() }
        }, matchWrap())
        root.addView(capabilityCard, matchWidthWrap().apply { bottomMargin = dp(14) })

        val usageCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        usageCard.addView(label("このAndroid端末本体のWi-Fi通信量"))
        usageView = TextView(this).apply {
            text = "未取得"
            textSize = 13f
            setTextColor(0xFF182230.toInt())
            setPadding(0, dp(10), 0, dp(10))
        }
        usageCard.addView(usageView, matchWrap())
        usageCard.addView(Button(this).apply {
            text = "今日の端末通信量を取得"
            setOnClickListener { loadDeviceWifiUsage() }
        }, matchWrap())
        usageCard.addView(TextView(this).apply {
            text = "これはGalaxy A22本体全体のWi-Fi統計です。アクセスポイントに接続した別端末ごとの通信量ではありません。"
            textSize = 11f
            setTextColor(0xFF8A98A9.toInt())
            setPadding(0, dp(8), 0, 0)
        }, matchWrap())
        root.addView(usageCard, matchWidthWrap().apply { bottomMargin = dp(14) })

        val scanCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            setBackgroundColor(0xFFFFFFFF.toInt())
        }
        scanCard.addView(label("Network Mapper：接続中Wi-Fiの端末探索"))
        scanStatusView = TextView(this).apply {
            text = "未スキャン"
            textSize = 12f
            setTextColor(0xFF43536A.toInt())
            setPadding(0, dp(8), 0, dp(8))
        }
        scanCard.addView(scanStatusView, matchWrap())
        scanCard.addView(Button(this).apply {
            text = "現在接続中のWi-Fiを探索"
            setOnClickListener { scanCurrentWifiLan() }
        }, matchWrap())
        scanResultsView = TextView(this).apply {
            text = "この機能は、A22がクライアントとして接続しているプライベートWi-Fiの応答端末を調べます。自分が開始したLocalOnlyHotspotの接続端末一覧を読む機能ではありません。"
            textSize = 11f
            setTextColor(0xFF8A98A9.toInt())
            setPadding(0, dp(8), 0, 0)
        }
        scanCard.addView(scanResultsView, matchWrap())
        root.addView(scanCard, matchWidthWrap().apply { bottomMargin = dp(14) })

        helpView = TextView(this).apply {
            textSize = 12f
            setTextColor(0xFF36598E.toInt())
            setPadding(dp(14), dp(12), dp(14), dp(12))
            setBackgroundColor(0xFFEAF1FF.toInt())
        }
        root.addView(helpView, matchWidthWrap())
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun makeInfoText() = TextView(this).apply {
        text = "—"
        textSize = 15f
        setTextColor(0xFF182230.toInt())
        setPadding(0, dp(5), 0, dp(10))
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private fun label(value: String) = TextView(this).apply {
        text = value
        textSize = 11f
        setTextColor(0xFF68778A.toInt())
        setPadding(0, dp(12), 0, 0)
    }

    private fun renderInitialState() {
        statusView.text = "● 停止中"
        ssidView.text = "—"
        passwordView.text = "—"
        helpView.text = "開始を押すとAndroidの近くのデバイス向けローカルWi-Fiを作成します。"
        quotaInput.setText(preferences.getString(KEY_QUOTA_MB, "1") ?: "1")
        refreshQuotaLabel()
        startButton.isEnabled = true
        stopButton.isEnabled = false
    }

    private fun hasUsageAccess(): Boolean {
        return try {
            val appOps = getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                android.os.Process.myUid(),
                packageName
            ) == AppOpsManager.MODE_ALLOWED
        } catch (_: RuntimeException) {
            false
        }
    }

    private fun refreshPermissionStatus() {
        if (!::permissionView.isInitialized) return
        val nearby = if (hasRequiredPermission()) "許可済み" else "未許可"
        val usage = if (hasUsageAccess()) "許可済み" else "未許可"
        val isOwner = try {
            val policy = getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            policy.isDeviceOwnerApp(packageName)
        } catch (_: RuntimeException) {
            false
        }
        val ownerText = if (isOwner) "Device Owner有効" else "通常アプリ（Device Ownerではありません）"
        permissionView.text = "Android API：" + Build.VERSION.SDK_INT +
            "\n付近のデバイス：" + nearby +
            "\n使用状況アクセス：" + usage +
            "\n端末管理権限：" + ownerText +
            "\nroot：このアプリはrootを要求・使用しません"
    }

    private fun openUsageAccessSettings() {
        try {
            startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))
        } catch (_: Exception) {
            Toast.makeText(this, "使用状況アクセス設定を開けませんでした。設定アプリから許可してください。", Toast.LENGTH_LONG).show()
        }
    }

    private fun loadDeviceWifiUsage() {
        if (usageQueryInProgress) return
        if (!hasUsageAccess()) {
            usageView.text = "使用状況アクセスが未許可です。上の設定ボタンから許可してください。"
            return
        }
        usageQueryInProgress = true
        usageView.text = "今日の端末Wi-Fi統計を取得しています..."
        Thread {
            try {
                val manager = getSystemService(Context.NETWORK_STATS_SERVICE) as NetworkStatsManager
                val endTime = System.currentTimeMillis()
                val startCalendar = Calendar.getInstance().apply {
                    set(Calendar.HOUR_OF_DAY, 0)
                    set(Calendar.MINUTE, 0)
                    set(Calendar.SECOND, 0)
                    set(Calendar.MILLISECOND, 0)
                }
                val summary = manager.querySummaryForDevice(
                    ConnectivityManager.TYPE_WIFI,
                    null,
                    startCalendar.timeInMillis,
                    endTime
                )
                val rxBytes = summary.rxBytes
                val txBytes = summary.txBytes
                mainHandler.post {
                    usageQueryInProgress = false
                    usageView.text = "本日（端末全体）\n受信：" + formatBytes(rxBytes) +
                        "\n送信：" + formatBytes(txBytes) +
                        "\n合計：" + formatBytes(Math.addExact(rxBytes, txBytes))
                }
            } catch (_: SecurityException) {
                mainHandler.post {
                    usageQueryInProgress = false
                    usageView.text = "統計へのアクセスが拒否されました。使用状況アクセスを確認してください。"
                }
            } catch (error: Exception) {
                mainHandler.post {
                    usageQueryInProgress = false
                    usageView.text = "通信統計を取得できませんでした：" + error.javaClass.simpleName
                }
            }
        }.start()
    }

    private fun formatBytes(bytes: Long): String {
        val value = bytes.coerceAtLeast(0L)
        return when {
            value < 1_000L -> value.toString() + " B"
            value < 1_000_000L -> String.format(java.util.Locale.US, "%.1f KB", value / 1_000.0)
            else -> String.format(java.util.Locale.US, "%.2f MB", value / 1_000_000.0)
        }
    }

    private fun scanCurrentWifiLan() {
        if (scanInProgress) return
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val wifiNetwork = connectivity.allNetworks.firstOrNull { network ->
            connectivity.getNetworkCapabilities(network)
                ?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
        }
        if (wifiNetwork == null) {
            scanStatusView.text = "Wi-Fi未接続"
            scanResultsView.text = "A22を探索したいWi-Fiに接続してから実行してください。"
            return
        }

        val properties = connectivity.getLinkProperties(wifiNetwork)
        val linkAddress = properties?.linkAddresses?.firstOrNull {
            it.address is Inet4Address
        }
        if (linkAddress == null) {
            scanStatusView.text = "IPv4情報を取得できません"
            scanResultsView.text = "このネットワークではIPv4アドレスを確認できませんでした。"
            return
        }

        val ownAddress = linkAddress.address as Inet4Address
        if (!ownAddress.isSiteLocalAddress) {
            scanStatusView.text = "プライベートLANではありません"
            scanResultsView.text = "安全のためプライベートIPv4ネットワークだけを探索します。"
            return
        }

        val candidates = try {
            Ipv4Subnet.hostAddresses(ownAddress.address, linkAddress.prefixLength)
                .filterNot { it.contentEquals(ownAddress.address) }
        } catch (error: IllegalArgumentException) {
            scanStatusView.text = "探索範囲を制限しました"
            scanResultsView.text = error.message ?: "対応するIPv4サブネットを確認できません。"
            return
        }

        if (candidates.isEmpty()) {
            scanStatusView.text = "探索できる端末がありません"
            return
        }

        scanInProgress = true
        scanStatusView.text = "探索中：最大 " + candidates.size + " アドレス"
        scanResultsView.text = "応答を確認しています。少しお待ちください。"

        val executor = Executors.newFixedThreadPool(24)
        scanExecutor = executor
        val found = Collections.synchronizedList(mutableListOf<String>())
        val latch = CountDownLatch(candidates.size)

        candidates.forEach { bytes ->
            executor.execute {
                try {
                    val address = InetAddress.getByAddress(bytes)
                    if (address.isReachable(350)) {
                        found.add(address.hostAddress ?: "不明なIPv4")
                    }
                } catch (_: Exception) {
                    // A filtered or unreachable host is not reported as online.
                } finally {
                    latch.countDown()
                }
            }
        }

        Thread {
            try {
                latch.await(12, TimeUnit.SECONDS)
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            } finally {
                executor.shutdownNow()
                mainHandler.post {
                    scanInProgress = false
                    scanExecutor = null
                    val results = found.toList().sorted()
                    scanStatusView.text = "探索終了：応答 " + results.size + " 台"
                    scanResultsView.text = if (results.isEmpty()) {
                        "応答した端末はありません。端末側Firewall、AP分離、ICMP応答制限などで検出できない場合があります。全端末の検出を保証するものではありません。"
                    } else {
                        results.joinToString(separator = "\n") { "• " + it } +
                            "\n\n応答端末のみ表示しています。MACアドレスや正確な機種名はAndroidの通常権限では取得できない場合があります。"
                    }
                }
            }
        }.start()
    }

    private fun saveQuotaLimit() {
        val megabytes = quotaInput.text.toString().trim().toDoubleOrNull()
        if (megabytes == null) {
            Toast.makeText(this, "MBの数値を入力してください。", Toast.LENGTH_SHORT).show()
            return
        }
        try {
            val bytes = QuotaPolicy.megabytesToBytes(megabytes)
            val stored = String.format(java.util.Locale.US, "%.3f", megabytes)
            preferences.edit().putString(KEY_QUOTA_MB, stored).apply()
            refreshQuotaLabel()
            Toast.makeText(this, "上限 " + formatBytes(bytes) + " を保存しました（実遮断は未対応）。", Toast.LENGTH_LONG).show()
        } catch (error: IllegalArgumentException) {
            Toast.makeText(this, error.message ?: "上限値を確認してください。", Toast.LENGTH_SHORT).show()
        } catch (_: ArithmeticException) {
            Toast.makeText(this, "上限値が大きすぎます。", Toast.LENGTH_SHORT).show()
        }
    }

    private fun refreshQuotaLabel() {
        if (!::quotaView.isInitialized) return
        val megabytes = preferences.getString(KEY_QUOTA_MB, "1")?.toDoubleOrNull() ?: 1.0
        val bytes = try {
            QuotaPolicy.megabytesToBytes(megabytes)
        } catch (_: IllegalArgumentException) {
            QuotaPolicy.BYTES_PER_MB
        }
        quotaView.text = "設定上限：" + megabytes + " MB（" + formatBytes(bytes) + "）\n状態：ローカル保存済み／別端末への強制適用なし"
    }

    private fun hasRequiredPermission(): Boolean {
        val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
        return checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED
    }

    private fun requestPermissionThenStart() {
        if (reservation != null) return
        if (permissionRequestInProgress) return
        if (!hasRequiredPermission()) {
            permissionRequestInProgress = true
            val permission = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Manifest.permission.NEARBY_WIFI_DEVICES
            } else {
                Manifest.permission.ACCESS_FINE_LOCATION
            }
            requestPermissions(arrayOf(permission), REQUEST_WIFI_PERMISSION)
            return
        }
        startHotspot()
    }

    @SuppressLint("MissingPermission")
    private fun startHotspot() {
        if (reservation != null) return
        startButton.isEnabled = false
        statusView.text = "● 起動要求中..."
        statusView.setTextColor(0xFFA96512.toInt())
        helpView.text = "Android OSにアクセスポイントの開始を要求しています。"
        try {
            wifiManager.startLocalOnlyHotspot(hotspotCallback, mainHandler)
        } catch (securityError: SecurityException) {
            startButton.isEnabled = true
            statusView.text = "● 権限がありません"
            helpView.text = "付近のデバイス権限を許可してから再試行してください。"
        } catch (stateError: IllegalStateException) {
            startButton.isEnabled = true
            statusView.text = "● 現在開始できません"
            helpView.text = stateError.message ?: "Wi-Fi状態を確認してください。"
        }
    }

    @Suppress("DEPRECATION")
    private fun showCredentials(value: WifiManager.LocalOnlyHotspotReservation) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val config = value.softApConfiguration
                ssidView.text = config.ssid ?: "SSIDを取得できません"
                passwordView.text = config.passphrase ?: "パスワードなし"
            } else {
                val config = value.wifiConfiguration
                ssidView.text = config?.SSID?.removeSurrounding("\"") ?: "SSIDを取得できません"
                passwordView.text = config?.preSharedKey?.removeSurrounding("\"") ?: "パスワードを取得できません"
            }
        } catch (error: SecurityException) {
            ssidView.text = "取得不可"
            passwordView.text = "取得不可"
            helpView.text = "OSのセキュリティ制限により接続情報を読み取れませんでした。"
        }
    }

    private fun clearCredentials() {
        ssidView.text = "—"
        passwordView.text = "—"
    }

    private fun copyCredentials() {
        val ssid = ssidView.text.toString()
        val password = passwordView.text.toString()
        if (ssid == "—" || ssid == "取得不可") {
            Toast.makeText(this, "アクセスポイントが起動していません。", Toast.LENGTH_SHORT).show()
            return
        }
        val text = "SSID: $ssid\nPassword: $password"
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("WiFi Lab connection", text))
        Toast.makeText(this, "接続情報をコピーしました。", Toast.LENGTH_SHORT).show()
    }

    private fun stopHotspot() {
        try {
            reservation?.close()
        } catch (error: RuntimeException) {
            Toast.makeText(this, "停止時にエラーが発生しました。", Toast.LENGTH_SHORT).show()
        } finally {
            reservation = null
            clearCredentials()
            statusView.text = "● 停止要求済み"
            statusView.setTextColor(0xFF68778A.toInt())
            startButton.isEnabled = true
            stopButton.isEnabled = false
            helpView.text = "アクセスポイントの停止をOSへ要求しました。"
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQUEST_WIFI_PERMISSION) return
        permissionRequestInProgress = false
        if (grantResults.isNotEmpty() && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
            startHotspot()
        } else {
            statusView.text = "● 権限が拒否されました"
            helpView.text = "付近のデバイス権限が必要です。Androidのアプリ設定から許可できます。"
            startButton.isEnabled = true
        }
    }

    override fun onDestroy() {
        reservation?.close()
        reservation = null
        scanExecutor?.shutdownNow()
        scanExecutor = null
        super.onDestroy()
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private fun matchWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )
    private fun matchWidthWrap() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    )

    companion object {
        private const val REQUEST_WIFI_PERMISSION = 1001
        private const val PREFERENCES_NAME = "wifi_lab_preferences"
        private const val KEY_QUOTA_MB = "per_device_quota_mb"
    }
}
