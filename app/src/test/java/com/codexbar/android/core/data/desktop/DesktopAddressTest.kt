package com.codexbar.android.core.data.desktop

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress

class DesktopAddressTest {

    private fun url(input: String) = (DesktopAddress.parse(input) as DesktopAddress.Valid).snapshotUrl.toString()

    @Test
    fun `completes what people type`() {
        assertEquals("http://100.101.102.103:8080/dashboard/v1/snapshot", url(" 100.101.102.103 "))
        assertEquals("http://100.101.102.103:9000/dashboard/v1/snapshot", url("100.101.102.103:9000"))
        assertEquals("http://100.101.102.103:8080/dashboard/v1/snapshot", url("http://100.101.102.103:8080/"))
        assertEquals("http://mac.tail1234.ts.net:8080/dashboard/v1/snapshot", url("mac.tail1234.ts.net"))
        assertEquals("http://my-mac:8080/dashboard/v1/snapshot", url("My-Mac"))
        assertEquals("https://mac.tail1234.ts.net:8443/dashboard/v1/snapshot", url("https://mac.tail1234.ts.net:8443"))
        assertEquals("http://[fd7a:115c:a1e0::1]:8080/dashboard/v1/snapshot", url("[fd7a:115c:a1e0::1]"))
        assertEquals("https://example.com/bar/snapshot", url("https://example.com/bar/snapshot?refresh=1#x"))
    }

    @Test
    fun `knows when two addresses mean the same server`() {
        assertTrue(DesktopAddress.isSameServer("My-Mac", "http://my-mac:8080/"))
        for (other in listOf("my-mac:9090", "https://my-mac:8080", "other-mac", "")) {
            assertFalse(other, DesktopAddress.isSameServer("my-mac", other))
        }
    }

    @Test
    fun `refuses plain HTTP outside the tailnet`() {
        for (address in listOf("192.168.0.10", "http://203.0.113.5:8080", "http://mac.example.com", "evil-ts.net", "ts.net.evil.com")) {
            assertEquals(address, DesktopAddress.NotEncrypted, DesktopAddress.parse(address))
        }
    }

    @Test
    fun `refuses addresses that mean the phone or nothing at all`() {
        for (address in listOf("127.0.0.1:8080", "localhost", "http://0.0.0.0:8080", "https://localhost", "[::1]")) {
            assertEquals(address, DesktopAddress.PointsToPhone, DesktopAddress.parse(address))
        }
        for (address in listOf("", "  ", "ftp://100.101.102.103", "http://", "http://user:pw@100.101.102.103", "a b")) {
            assertEquals(address, DesktopAddress.Malformed, DesktopAddress.parse(address))
        }
    }

    @Test
    fun `knows the exact Tailscale ranges`() {
        fun isTailscale(address: String) = Tailscale.contains(InetAddress.getByName(address))
        assertFalse(isTailscale("100.63.255.255"))
        assertTrue(isTailscale("100.64.0.0"))
        assertTrue(isTailscale("100.127.255.255"))
        assertFalse(isTailscale("100.128.0.0"))
        assertFalse(isTailscale("10.64.0.1"))
        assertTrue(isTailscale("fd7a:115c:a1e0::1"))
        assertFalse(isTailscale("fd7a:115c:a1e1::1"))
    }
}
