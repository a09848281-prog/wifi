package jp.a09848281.wifilab

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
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
        quotaCard.addView(label("通信量ポリシー（計算機能）"))
        quotaCard.addView(TextView(this).apply {
            text = "初期上限：1 MB / 端末（1,000,000 bytes）\n受信量 + 送信量で判定します。\nこのAndroidのLocalOnlyHotspotはインターネット共有を行わず、接続端末ごとのWAN通信遮断も提供しません。"
            textSize = 12f
            setTextColor(0xFF68778A.toInt())
            setPadding(0, dp(8), 0, dp(8))
        }, matchWrap())
        root.addView(quotaCard, matchWidthWrap().apply { bottomMargin = dp(16) })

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
        startButton.isEnabled = true
        stopButton.isEnabled = false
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
    }
}
