package com.cardesk.launcher.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NetaLocationBridgeParsersTest {

    @Test
    fun parseGgaAndRmc_enrichesFix() {
        val acc = NetaLocationParsers.NmeaAccumulator()
        val rmc = acc.feed("\$GPRMC,123519,A,4807.038,N,01131.000,E,022.4,084.4,230394,003.1,W*6A")
        assertNotNull(rmc)
        val gga = acc.feed("\$GPGGA,123519,4807.038,N,01131.000,E,1,08,0.9,545.4,M,46.9,M,,*47")
        assertNotNull(gga)
        assertEquals(48.1173, gga!!.lat, 0.0001)
        assertEquals(11.5166667, gga.lon, 0.0001)
        assertEquals(545.4, gga.altitudeMeters!!, 0.01)
        assertEquals(8, gga.satellites)
        assertEquals(0.9f * 4f, gga.accuracyMeters, 0.01f)
        assertEquals(22.4f * 0.514444f, gga.speedMps!!, 0.01f)
        assertEquals(84.4f, gga.bearingDeg!!, 0.01f)
    }

    @Test
    fun parseGgaDongguan() {
        val acc = NetaLocationParsers.NmeaAccumulator()
        val fix = acc.feed("\$GPGGA,123519,2252.9728,N,11354.2320,E,1,12,0.8,25.0,M,-2.0,M,,*6E")
        assertNotNull(fix)
        assertEquals(22.88288, fix!!.lat, 0.00001)
        assertEquals(113.9038667, fix.lon, 0.00001)
        assertEquals(3.2f, fix.accuracyMeters, 0.01f)
    }

    @Test
    fun parseGgaZeroQuality_isIgnored() {
        val acc = NetaLocationParsers.NmeaAccumulator()
        val line = "\$GPGGA,123519,2252.9728,N,11354.2320,E,0,00,99.9,25.0,M,,M,,*" + nmeaChecksum(
            "GPGGA,123519,2252.9728,N,11354.2320,E,0,00,99.9,25.0,M,,M,,"
        )
        assertNull(acc.feed(line))
    }

    @Test
    fun parseBadChecksum_isIgnored() {
        val acc = NetaLocationParsers.NmeaAccumulator()
        assertNull(acc.feed("\$GPGGA,123519,2252.9728,N,11354.2320,E,1,12,0.8,25.0,M,-2.0,M,,*00"))
    }

    @Test
    fun parseFactoryXml_floatAttributes() {
        val xml = """
            <map>
                <float name="latitude" value="22.88288" />
                <float name="longitude" value="113.92308" />
                <float name="accuracy" value="8.5" />
                <long name="update_time" value="1766587083000" />
            </map>
        """.trimIndent()
        val parsed = NetaLocationParsers.parseFactoryXml(xml, 1766587000000L)
        assertNotNull(parsed)
        assertEquals(22.88288, parsed!!.lat, 0.00001)
        assertEquals(113.92308, parsed.lon, 0.00001)
        assertEquals(8.5f, parsed.accuracyMeters!!, 0.01f)
        assertEquals(1766587083000L, parsed.timeMs)
    }

    @Test
    fun parseFactoryXml_jsonString() {
        val xml = """
            <map>
                <string name="lastLocation">{&quot;lat&quot;:22.8931,&quot;lon&quot;:113.9038,&quot;accuracy&quot;:6.68,&quot;time&quot;:1766587083000}</string>
            </map>
        """.trimIndent()
        val parsed = NetaLocationParsers.parseFactoryXml(xml, 1766587000000L)
        assertNotNull(parsed)
        assertEquals(22.8931, parsed!!.lat, 0.00001)
        assertEquals(113.9038, parsed.lon, 0.00001)
        assertEquals(6.68f, parsed.accuracyMeters!!, 0.01f)
        assertEquals(1766587083000L, parsed.timeMs)
    }

    @Test
    fun parseFactoryXml_prefersCurrentOverHome() {
        val xml = """
            <map>
                <float name="home_lat" value="39.9" />
                <float name="home_lon" value="116.4" />
                <float name="latitude" value="22.88288" />
                <float name="longitude" value="113.92308" />
            </map>
        """.trimIndent()
        val parsed = NetaLocationParsers.parseFactoryXml(xml, 1766587000000L)
        assertNotNull(parsed)
        assertEquals(22.88288, parsed!!.lat, 0.00001)
        assertEquals(113.92308, parsed.lon, 0.00001)
    }

    @Test
    fun parseFactoryXml_rejectsInvalid() {
        val xml = """
            <map>
                <float name="latitude" value="0" />
                <float name="longitude" value="0" />
            </map>
        """.trimIndent()
        assertNull(NetaLocationParsers.parseFactoryXml(xml, 1L))
        assertTrue(NetaLocationParsers.isValidLatLon(22.8, 113.9))
    }

    private fun nmeaChecksum(body: String): String {
        var x = 0
        for (c in body) x = x xor c.code
        return "%02X".format(x)
    }
}
