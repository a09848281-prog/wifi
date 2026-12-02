package jp.a09848281.wifilab

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Evidence-based labels. Open ports alone never claim an exact model. */
object DeviceClassifier {
    fun apply(device: JSONObject): JSONObject {
        val vendor = OuiDatabase.lookup(device.optString("mac"))
        val upnp = device.optJSONObject("upnp") ?: JSONObject()
        val snmp = device.optJSONObject("snmp") ?: JSONObject()
        val services = device.optJSONArray("services") ?: JSONArray()
        val banners = device.optJSONArray("banners") ?: JSONArray()
        val serviceText = buildString {
            for (i in 0 until services.length()) append(' ').append(services.optJSONObject(i)?.optString("type").orEmpty())
        }.lowercase(Locale.US)
        val bannerText = buildString {
            for (i in 0 until banners.length()) append(' ').append(banners.optString(i))
        }.lowercase(Locale.US)
        val hostname = device.optString("hostname").lowercase(Locale.US)
        val manufacturer = upnp.optString("manufacturer").takeIf { it.isNotBlank() } ?: vendor
        // sysDescr is an OS/software description, not a model number.
        val model = sequenceOf(upnp.optString("modelName"), upnp.optString("modelNumber"))
            .firstOrNull { it.isNotBlank() }.orEmpty()
        val ports = device.optJSONArray("ports") ?: JSONArray()
        val open = (0 until ports.length()).map { ports.optInt(it) }.toSet()
        val evidence = JSONArray()
        var type = "ネットワーク端末"
        var os = "不明（応答情報が不足）"
        var confidence = "低"
        fun addEvidence(value: String) { if (value.isNotBlank()) evidence.put(value) }

        when {
            serviceText.contains("_ipp._tcp") || serviceText.contains("_printer._tcp") || open.any { it == 631 || it == 9100 } -> {
                type = "プリンター候補"; addEvidence("印刷サービスを検出")
            }
            serviceText.contains("_airplay._tcp") || serviceText.contains("_companion-link._tcp") -> {
                type = "Apple系メディア／端末候補"; addEvidence("Apple系mDNSサービス")
            }
            serviceText.contains("_googlecast._tcp") -> {
                type = "Chromecast／Google Cast対応機器候補"; addEvidence("Google Castサービス")
            }
            upnp.optString("deviceType").contains("InternetGatewayDevice", true) ||
                upnp.optString("deviceType").contains("WANDevice", true) -> {
                type = "ルーター／ゲートウェイ"; addEvidence("UPnPデバイス種別")
            }
            open.any { it == 445 || it == 139 } -> {
                type = "ファイル共有端末"; addEvidence("SMB/NetBIOSポート")
            }
            open.contains(554) -> {
                type = "カメラ／RTSP機器候補"; addEvidence("RTSPポート")
            }
        }

        when {
            snmp.optString("sysDescr").contains("windows", true) -> {
                os = "Windows（SNMP応答による推定）"; confidence = "高"; addEvidence("SNMP sysDescr")
            }
            snmp.optString("sysDescr").contains("linux", true) || snmp.optString("sysDescr").contains("unix", true) -> {
                os = "Linux／Unix系（SNMP応答による推定）"; confidence = "高"; addEvidence("SNMP sysDescr")
            }
            serviceText.contains("_airplay._tcp") || serviceText.contains("_companion-link._tcp") || manufacturer.contains("Apple", true) -> {
                os = "Apple系OS（iOS／macOS／tvOS等の区別不可）"; confidence = "中"; addEvidence("Appleメーカー／サービス情報")
            }
            serviceText.contains("_googlecast._tcp") -> {
                os = "Google Cast／Android TV系候補"; confidence = "中"; addEvidence("Google Castサービス")
            }
            hostname.contains("android") || serviceText.contains("_android") -> {
                os = "Android系候補"; confidence = "低"; addEvidence("ホスト名／サービス名")
            }
            open.any { it == 445 || it == 139 } -> {
                os = "Windows／Samba系候補（区別不可）"; confidence = "低"; addEvidence("SMB/NetBIOS応答ポート")
            }
            bannerText.contains("openssh") || bannerText.contains("linux") -> {
                os = "Linux／Unix系候補"; confidence = "低"; addEvidence("SSH／サービスバナー")
            }
        }

        if (manufacturer.isNotBlank()) addEvidence("メーカー情報：" + manufacturer)
        if (upnp.optString("modelName").isNotBlank()) addEvidence("UPnP modelName")
        if (upnp.optString("modelNumber").isNotBlank()) addEvidence("UPnP modelNumber")
        if (snmp.optString("sysName").isNotBlank()) addEvidence("SNMP sysName")
        if (snmp.optString("sysObjectID").isNotBlank()) addEvidence("SNMP sysObjectID")
        if (model.isNotBlank() && confidence == "低") confidence = "中"

        return device.put("manufacturer", manufacturer)
            .put("deviceType", type).put("osGuess", os).put("modelGuess", model)
            .put("confidence", confidence).put("evidence", evidence)
    }
}