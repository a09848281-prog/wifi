package jp.a09848281.wifilab

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IdentificationAndNetworkTest {
    @Test fun printerCandidateUsesServiceEvidence() {
        val device = JSONObject()
            .put("services", JSONArray().put(JSONObject().put("type", "_ipp._tcp.")))
            .put("ports", JSONArray())
        val result = DeviceClassifier.apply(device)
        assertEquals("プリンター候補", result.getString("deviceType"))
        assertTrue(result.getJSONArray("evidence").length() > 0)
    }

    @Test fun sysDescrIsNotPresentedAsExactModel() {
        val device = JSONObject().put("snmp", JSONObject().put("sysDescr", "Linux embedded router 5.10"))
        val result = DeviceClassifier.apply(device)
        assertTrue(result.getString("osGuess").contains("Linux"))
        assertEquals("", result.getString("modelGuess"))
        assertEquals("高", result.getString("confidence"))
    }

    @Test fun upnpModelIsUsedAsCandidateNotAsGuaranteedExactIdentity() {
        val device = JSONObject().put("upnp", JSONObject()
            .put("manufacturer", "Example Networks")
            .put("modelName", "Router-X"))
        val result = DeviceClassifier.apply(device)
        assertEquals("Router-X", result.getString("modelGuess"))
        assertEquals("Example Networks", result.getString("manufacturer"))
        assertEquals("中", result.getString("confidence"))
    }

    @Test fun ouiCsvParsesAllRegistrySizesQuotedFieldsAndMultilineAddresses() {
        val csv = """Registry,Assignment,Organization Name,Organization Address
MA-L,AABBCC,"Example, Inc.","Road, Town"
MA-M,AABBCCD,"Medium Vendor","Address
Suite 2"
MA-S,AABBCCD12,"Small ""Devices"" Co.","Address"
"""
        val parsed = OuiDatabase.parseCsv(csv)
        assertEquals("Example, Inc.", parsed["AABBCC"])
        assertEquals("Medium Vendor", parsed["AABBCCD"])
        assertEquals("Small \"Devices\" Co.", parsed["AABBCCD12"])
    }

    @Test fun ouiLookupPrefersMostSpecificAssignment() {
        val registry = mapOf(
            "AABBCC" to "MA-L vendor",
            "AABBCCD" to "MA-M vendor",
            "AABBCCD12" to "MA-S vendor"
        )
        assertEquals("MA-S vendor", OuiDatabase.lookupIn(registry, "AA:BB:CC:D1:2F:44"))
        assertEquals("MA-M vendor", OuiDatabase.lookupIn(registry, "AA:BB:CC:D1:FF:44"))
        assertEquals("MA-L vendor", OuiDatabase.lookupIn(registry, "AA:BB:CC:FF:FF:44"))
    }

    @Test fun ouiParserRejectsNonCsvResponses() {
        assertTrue(OuiDatabase.parseCsv("<html>temporary error</html>").isEmpty())
    }

    @Test fun channelMappingCovers2Ghz5GhzAnd6Ghz() {
        assertEquals(1, WifiChannelScanner.channel(2412))
        assertEquals(14, WifiChannelScanner.channel(2484))
        assertEquals(36, WifiChannelScanner.channel(5180))
        assertEquals(1, WifiChannelScanner.channel(5955))
        assertEquals(0, WifiChannelScanner.channel(1234))
    }

    @Test fun subnetContainsOnlyMatchingPrefix() {
        val local = byteArrayOf(192.toByte(), 168.toByte(), 12, 2)
        assertTrue(Ipv4Subnet.contains(local, byteArrayOf(192.toByte(), 168.toByte(), 12, 250.toByte()), 24))
        assertTrue(!Ipv4Subnet.contains(local, byteArrayOf(192.toByte(), 168.toByte(), 13, 1), 24))
    }
}