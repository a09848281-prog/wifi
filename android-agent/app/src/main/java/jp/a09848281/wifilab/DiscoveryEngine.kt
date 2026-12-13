package jp.a09848281.wifilab

import android.content.Context
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.Socket
import java.net.URL
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import org.json.JSONArray
import org.json.JSONObject

/** Read-only local discovery. UPnP descriptions are fetched only from numeric private IPv4 hosts on the same subnet. */
object DiscoveryEngine {
    private val mdnsTypes = listOf(
        "_http._tcp.", "_ipp._tcp.", "_printer._tcp.", "_airplay._tcp.",
        "_googlecast._tcp.", "_smb._tcp.", "_device-info._tcp."
    )

    fun discoverMdns(context: Context, cancelled: () -> Boolean): List<JSONObject> {
        val manager = context.getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return emptyList()
        val found = ConcurrentHashMap<String, JSONObject>()
        val listeners = ArrayList<NsdManager.DiscoveryListener>()
        val seen = ConcurrentHashMap.newKeySet<String>()
        for (type in mdnsTypes) {
            if (cancelled()) break
            val listener = object : NsdManager.DiscoveryListener {
                override fun onDiscoveryStarted(regType: String) {}
                override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                    try { manager.stopServiceDiscovery(this) } catch (_: Exception) {}
                }
                override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) {}
                override fun onDiscoveryStopped(serviceType: String) {}
                override fun onServiceLost(serviceInfo: NsdServiceInfo) {}
                override fun onServiceFound(serviceInfo: NsdServiceInfo) {
                    val key = serviceInfo.serviceName + "|" + serviceInfo.serviceType
                    if (!seen.add(key)) return
                    try {
                        manager.resolveService(serviceInfo, object : NsdManager.ResolveListener {
                            override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) {}
                            override fun onServiceResolved(info: NsdServiceInfo) {
                                val host = info.host?.hostAddress ?: return
                                val service = JSONObject()
                                    .put("name", info.serviceName.take(128))
                                    .put("type", info.serviceType.take(80))
                                    .put("port", info.port)
                                try {
                                    info.attributes.forEach { (k, v) ->
                                        service.put("txt_" + k.take(40), v.toString(Charsets.UTF_8).take(180))
                                    }
                                } catch (_: Exception) {}
                                val item = found.getOrPut(host) {
                                    JSONObject().put("ip", host).put("hostname", info.serviceName.take(128))
                                        .put("services", JSONArray()).put("source", "mDNS/DNS-SD")
                                }
                                synchronized(item) { item.optJSONArray("services")?.put(service) }
                            }
                        })
                    } catch (_: Exception) {}
                }
            }
            try {
                manager.discoverServices(type, NsdManager.PROTOCOL_DNS_SD, listener)
                listeners.add(listener)
            } catch (_: Exception) {}
        }
        val until = System.currentTimeMillis() + 4500L
        while (!cancelled() && System.currentTimeMillis() < until) {
            try { Thread.sleep(100L) }
            catch (_: InterruptedException) { Thread.currentThread().interrupt(); break }
        }
        listeners.forEach { try { manager.stopServiceDiscovery(it) } catch (_: Exception) {} }
        return found.values.toList()
    }

    fun discoverSsdp(
        network: Network, localAddress: ByteArray, prefixLength: Int,
        interfaceName: String?, cancelled: () -> Boolean
    ): List<JSONObject> {
        val found = LinkedHashMap<String, JSONObject>()
        try {
            MulticastSocket().use { socket ->
                network.bindSocket(socket)
                socket.soTimeout = 250
                try { interfaceName?.let { java.net.NetworkInterface.getByName(it) }?.let { socket.networkInterface = it } }
                catch (_: Exception) {}
                val destination = InetAddress.getByName("239.255.255.250")
                listOf("ssdp:all", "upnp:rootdevice").forEach { target ->
                    val request = ("M-SEARCH * HTTP/1.1\r\n" +
                        "HOST: 239.255.255.250:1900\r\n" +
                        "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: $target\r\n\r\n")
                        .toByteArray(Charsets.US_ASCII)
                    socket.send(DatagramPacket(request, request.size, destination, 1900))
                }
                val deadline = System.currentTimeMillis() + 3500L
                val buffer = ByteArray(8192)
                while (!cancelled() && System.currentTimeMillis() < deadline) {
                    try {
                        val packet = DatagramPacket(buffer, buffer.size)
                        socket.receive(packet)
                        val address = packet.address as? Inet4Address ?: continue
                        if (!address.isSiteLocalAddress || !Ipv4Subnet.contains(localAddress, address.address, prefixLength)) continue
                        val headers = parseHeaders(String(packet.data, packet.offset, packet.length, Charsets.ISO_8859_1))
                        val ip = address.hostAddress ?: continue
                        val location = headers["location"]
                        val key = ip + "|" + (headers["usn"] ?: location.orEmpty())
                        if (found.containsKey(key)) continue
                        val item = JSONObject().put("ip", ip).put("source", "SSDP/UPnP")
                        headers["server"]?.let { item.put("ssdpServer", it.take(220)) }
                        headers["usn"]?.let { item.put("upnpUsn", it.take(220)) }
                        if (!location.isNullOrBlank()) {
                            val description = fetchUpnp(network, location, localAddress, prefixLength)
                            if (description.length() > 0) item.put("upnp", description)
                        }
                        found[key] = item
                    } catch (_: java.net.SocketTimeoutException) {
                    } catch (_: Exception) {
                        if (cancelled()) break
                    }
                }
            }
        } catch (_: Exception) {}
        return found.values.toList()
    }

    private fun parseHeaders(raw: String): Map<String, String> {
        val result = HashMap<String, String>()
        raw.lineSequence().drop(1).forEach { line ->
            val index = line.indexOf(':')
            if (index > 0) result[line.substring(0, index).trim().lowercase(Locale.US)] =
                line.substring(index + 1).trim().take(500)
        }
        return result
    }

    private fun fetchUpnp(network: Network, location: String, local: ByteArray, prefix: Int): JSONObject {
        val result = JSONObject()
        var connection: java.net.HttpURLConnection? = null
        try {
            val url = URL(location)
            if (url.protocol != "http" || url.userInfo != null) return result
            // Do not resolve arbitrary hostnames here: an SSDP response cannot make us contact DNS or public URLs.
            if (!url.host.matches(Regex("[0-9]{1,3}(\\.[0-9]{1,3}){3}"))) return result
            if (url.port == 0 || url.port > 65535) return result
            val host = InetAddress.getByName(url.host) as? Inet4Address ?: return result
            if (!host.isSiteLocalAddress || !Ipv4Subnet.contains(local, host.address, prefix)) return result
            connection = network.openConnection(url) as? java.net.HttpURLConnection ?: return result
            connection.connectTimeout = 1500
            connection.readTimeout = 1500
            connection.instanceFollowRedirects = false
            connection.setRequestProperty("User-Agent", "WiFiScanner/2.0")
            if (connection.responseCode !in 200..299) return result
            val xml = connection.inputStream.use { input ->
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(2048)
                while (output.size() < 65536) {
                    val read = input.read(buffer, 0, minOf(buffer.size, 65536 - output.size()))
                    if (read < 0) break
                    output.write(buffer, 0, read)
                }
                output.toString("UTF-8")
            }
            listOf("friendlyName", "manufacturer", "modelName", "modelNumber",
                "modelDescription", "deviceType", "serialNumber").forEach { tag ->
                val regex = Regex("<$tag(?:\\s[^>]*)?>(.*?)</$tag>",
                    setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                val value = regex.find(xml)?.groupValues?.getOrNull(1)
                if (!value.isNullOrBlank()) result.put(tag, decodeXml(value).take(240))
            }
        } catch (_: Exception) {
        } finally {
            try { connection?.disconnect() } catch (_: Exception) {}
        }
        return result
    }

    private fun decodeXml(value: String): String = value
        .replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
        .replace("&quot;", "\"").replace("&apos;", "'")
        .replace(Regex("<[^>]+>"), "").trim()

    fun collectBanners(network: Network, ip: String, ports: JSONArray): JSONArray {
        val found = JSONArray()
        for (i in 0 until ports.length()) {
            val port = ports.optInt(i)
            if (port !in setOf(21, 22, 25, 80, 110, 143, 554, 631, 8080)) continue
            val banner = readBanner(network, ip, port)
            if (banner.isNotBlank()) found.put("$port: $banner")
        }
        return found
    }

    private fun readBanner(network: Network, ip: String, port: Int): String {
        return try {
            Socket().use { socket ->
                network.bindSocket(socket)
                socket.connect(InetSocketAddress(ip, port), 450)
                socket.soTimeout = 650
                if (port == 80 || port == 8080) {
                    socket.getOutputStream().write(
                        "HEAD / HTTP/1.0\r\nHost: $ip\r\nUser-Agent: WiFiScanner/2.0\r\nConnection: close\r\n\r\n".toByteArray(Charsets.US_ASCII)
                    )
                    socket.getOutputStream().flush()
                }
                val data = ByteArray(1400)
                val count = try { socket.getInputStream().read(data) } catch (_: Exception) { -1 }
                if (count <= 0) return ""
                String(data, 0, count, Charsets.ISO_8859_1).lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotBlank() && it.none { ch -> ch.code < 0x20 && ch != '\t' } }
                    .take(5).joinToString(" | ").take(300)
            }
        } catch (_: Exception) { "" }
    }

    fun queryNetbios(network: Network, ip: String, timeoutMs: Int = 450): String {
        return try {
            val wildcard = ByteArray(16) { 0x20 }
            wildcard[0] = '*'.code.toByte()
            val encoded = buildString {
                wildcard.forEach { byte ->
                    val value = byte.toInt() and 0xff
                    append(('A'.code + ((value ushr 4) and 0xf)).toChar())
                    append(('A'.code + (value and 0xf)).toChar())
                }
            }
            val request = ByteArrayOutputStream().apply {
                write(byteArrayOf(0x51, 0x4a, 0, 0, 0, 1, 0, 0, 0, 0, 0, 0))
                write(32)
                write(encoded.toByteArray(Charsets.US_ASCII))
                write(byteArrayOf(0, 0, 0x21, 0, 1))
            }.toByteArray()
            val data = ByteArray(2048)
            DatagramSocket().use { socket ->
                network.bindSocket(socket)
                socket.soTimeout = timeoutMs
                socket.send(DatagramPacket(request, request.size, InetAddress.getByName(ip), 137))
                val response = DatagramPacket(data, data.size)
                socket.receive(response)
                parseNetbiosName(data.copyOf(response.length))
            }
        } catch (_: Exception) { "" }
    }

    private fun parseNetbiosName(packet: ByteArray): String {
        fun skipName(start: Int): Int {
            var position = start
            var hops = 0
            while (position < packet.size && hops++ < 20) {
                val length = packet[position].toInt() and 0xff
                if (length == 0) return position + 1
                if ((length and 0xc0) == 0xc0) return if (position + 1 < packet.size) position + 2 else packet.size
                if (length > 63 || position + 1 + length > packet.size) return packet.size
                position += 1 + length
            }
            return packet.size
        }
        if (packet.size < 12) return ""
        val questions = ((packet[4].toInt() and 0xff) shl 8) or (packet[5].toInt() and 0xff)
        val answers = ((packet[6].toInt() and 0xff) shl 8) or (packet[7].toInt() and 0xff)
        var position = 12
        repeat(questions) {
            position = skipName(position) + 4
            if (position > packet.size) return ""
        }
        repeat(answers) {
            position = skipName(position)
            if (position + 10 > packet.size) return ""
            val type = ((packet[position].toInt() and 0xff) shl 8) or (packet[position + 1].toInt() and 0xff)
            val length = ((packet[position + 8].toInt() and 0xff) shl 8) or (packet[position + 9].toInt() and 0xff)
            position += 10
            if (length < 1 || position + length > packet.size) return ""
            if (type == 0x21) {
                val count = packet[position].toInt() and 0xff
                var namePosition = position + 1
                repeat(count) {
                    if (namePosition + 18 > position + length) return ""
                    val name = String(packet, namePosition, 15, Charsets.ISO_8859_1).trim()
                    val suffix = packet[namePosition + 15].toInt() and 0xff
                    val flags = ((packet[namePosition + 16].toInt() and 0xff) shl 8) or (packet[namePosition + 17].toInt() and 0xff)
                    if (name.isNotBlank() && suffix == 0 && (flags and 0x8000) == 0) return name.take(64)
                    namePosition += 18
                }
            }
            position += length
        }
        return ""
    }
}