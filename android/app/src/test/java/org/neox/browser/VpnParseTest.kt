package org.neox.browser

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class VpnParseTest {
    private val conf = """
        [Interface]
        PrivateKey = yAnz5TF+lXXJte14tji3zlMNq+hd2rYUIgJBgB3fBmk=
        Address = 10.8.0.2/32
        DNS = 10.8.0.1
        ExcludedApplications = com.example.other

        [Peer]
        PublicKey = xTIBA5rboUvnH4htodjb6e697QjLERt1NAB4mZqp8Dg=
        AllowedIPs = 0.0.0.0/0, ::/0
        Endpoint = 203.0.113.5:51820
    """.trimIndent()

    @Test fun onlyNeoxLimitsTheTunnelToThisApp() {
        val c = VpnController.parse(conf, onlyThisApp = true, packageName = "org.neox.browser")
        assertEquals(setOf("org.neox.browser"), c.`interface`.includedApplications)
        assertTrue(c.`interface`.excludedApplications.isEmpty())
    }

    @Test fun wholePhoneKeepsTheFileAsItIs() {
        val c = VpnController.parse(conf, onlyThisApp = false, packageName = "org.neox.browser")
        assertTrue(c.`interface`.includedApplications.isEmpty())
        assertEquals(setOf("com.example.other"), c.`interface`.excludedApplications)
        assertEquals(1, c.peers.size)
    }

    @Test fun notAConfigIsRefused() {
        for (bad in listOf("hello", "[Peer]\nPublicKey = x")) {
            try { VpnController.parse(bad, true, "org.neox.browser"); fail(bad) } catch (_: Exception) {}
        }
    }
}
