package jp.a09848281.wifilab

import android.net.Network
import java.io.ByteArrayOutputStream
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import org.json.JSONObject

/** SNMPv2c GET-only. Requires an operator-provided read-only community; no guessing or SET. */
object SnmpClient {
    fun query(network: Network, host: InetAddress, community: String, timeoutMs: Int = 500): JSONObject? {
        if (community.isBlank() || community.length > 64 || community.any { it.code < 0x20 || it.code > 0x7e }) return null
        return try {
            val request = buildRequest(community)
            val buffer = ByteArray(4096)
            DatagramSocket().use { socket ->
                network.bindSocket(socket)
                socket.soTimeout = timeoutMs
                socket.send(DatagramPacket(request, request.size, host, 161))
                val response = DatagramPacket(buffer, buffer.size)
                socket.receive(response)
                parseResponse(buffer.copyOf(response.length))
            }
        } catch (_: Exception) { null }
    }

    private fun buildRequest(community: String): ByteArray {
        val oids = listOf("1.3.6.1.2.1.1.1.0", "1.3.6.1.2.1.1.5.0", "1.3.6.1.2.1.1.2.0")
        val bindings = oids.fold(ByteArray(0)) { acc, oid ->
            acc + tlv(0x30, tlv(0x06, encodeOid(oid)) + tlv(0x05, byteArrayOf()))
        }
        val pdu = tlv(0xA0, integer(0x223344) + integer(0) + integer(0) + tlv(0x30, bindings))
        return tlv(0x30, integer(1) + tlv(0x04, community.toByteArray(Charsets.US_ASCII)) + pdu)
    }

    private fun integer(value: Int): ByteArray {
        var current = value
        val output = ByteArrayOutputStream()
        do {
            output.write(current and 0xff)
            current = current ushr 8
        } while (current != 0 && output.size() < 4)
        val bytes = output.toByteArray().reversedArray()
        val encoded = if ((bytes[0].toInt() and 0x80) != 0) byteArrayOf(0) + bytes else bytes
        return tlv(0x02, encoded)
    }

    private fun encodeOid(oid: String): ByteArray {
        val parts = oid.split('.').map { it.toLong() }
        require(parts.size >= 2 && parts[0] in 0..2 && parts[1] >= 0)
        val output = ByteArrayOutputStream()
        writeBase128(output, parts[0] * 40 + parts[1])
        parts.drop(2).forEach { require(it >= 0); writeBase128(output, it) }
        return output.toByteArray()
    }

    private fun writeBase128(out: ByteArrayOutputStream, value: Long) {
        var v = value
        val parts = ArrayList<Int>()
        parts.add((v and 0x7f).toInt())
        v = v ushr 7
        while (v > 0) {
            parts.add(((v and 0x7f) or 0x80).toInt())
            v = v ushr 7
        }
        for (index in parts.indices.reversed()) out.write(parts[index])
    }

    private fun tlv(tag: Int, value: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        output.write(tag)
        when {
            value.size < 128 -> output.write(value.size)
            value.size <= 255 -> { output.write(0x81); output.write(value.size) }
            else -> { output.write(0x82); output.write((value.size ushr 8) and 0xff); output.write(value.size and 0xff) }
        }
        output.write(value)
        return output.toByteArray()
    }

    private fun parseResponse(bytes: ByteArray): JSONObject? {
        val outer = BerReader(bytes).readExpected(0x30) ?: return null
        val top = BerReader(outer)
        top.readAny() ?: return null
        top.readAny() ?: return null
        val pdu = top.readExpected(0xA2) ?: return null
        val pduReader = BerReader(pdu)
        pduReader.readAny() ?: return null
        val errorStatus = pduReader.readAny() ?: return null
        if (errorStatus.first != 0x02 || errorStatus.second.any { it.toInt() != 0 }) return null
        pduReader.readAny() ?: return null
        val varList = pduReader.readExpected(0x30) ?: return null
        val listReader = BerReader(varList)
        val result = JSONObject()
        while (listReader.hasRemaining()) {
            val binding = listReader.readExpected(0x30) ?: return null
            val bindingReader = BerReader(binding)
            val oid = bindingReader.readExpected(0x06) ?: continue
            val value = bindingReader.readAny() ?: continue
            val key = decodeOid(oid)
            val text = when (value.first) {
                0x04 -> value.second.toString(Charsets.UTF_8)
                    .filter { it == '\t' || it == '\n' || it == '\r' || it >= ' ' }.take(300)
                0x06 -> decodeOid(value.second)
                else -> ""
            }
            when (key) {
                "1.3.6.1.2.1.1.1.0" -> result.put("sysDescr", text)
                "1.3.6.1.2.1.1.5.0" -> result.put("sysName", text)
                "1.3.6.1.2.1.1.2.0" -> result.put("sysObjectID", text)
            }
        }
        return result.takeIf { it.length() > 0 }
    }

    private fun decodeOid(bytes: ByteArray): String {
        if (bytes.isEmpty()) return ""
        val values = ArrayList<Long>()
        var current = 0L
        for (byte in bytes) {
            current = (current shl 7) or (byte.toInt() and 0x7f).toLong()
            if ((byte.toInt() and 0x80) == 0) { values.add(current); current = 0L }
            if (values.size > 32) break
        }
        if (values.isEmpty()) return ""
        val first = values.removeAt(0)
        val root = when { first < 40 -> 0; first < 80 -> 1; else -> 2 }
        return (listOf(root.toString(), (first - root * 40).toString()) + values.map { it.toString() }).joinToString(".")
    }

    private class BerReader(private val data: ByteArray) {
        private var offset = 0
        fun hasRemaining() = offset < data.size
        fun readExpected(tag: Int): ByteArray? {
            val item = readAny() ?: return null
            return if (item.first == tag) item.second else null
        }
        fun readAny(): Pair<Int, ByteArray>? {
            if (offset + 2 > data.size) return null
            val tag = data[offset++].toInt() and 0xff
            var length = data[offset++].toInt() and 0xff
            if ((length and 0x80) != 0) {
                val count = length and 0x7f
                if (count !in 1..2 || offset + count > data.size) return null
                length = 0
                repeat(count) { length = (length shl 8) or (data[offset++].toInt() and 0xff) }
            }
            if (length < 0 || length > data.size - offset) return null
            val value = data.copyOfRange(offset, offset + length)
            offset += length
            return tag to value
        }
    }
}