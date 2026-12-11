package com.kimjisub.launchpad.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File
import java.security.MessageDigest
import java.security.cert.CertificateFactory
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

class PackServerTrustTest {
    @Test
    fun bundledRootIsRestrictedToTheExactPackHost() {
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/xml/network_security_config.xml"))
        val base = config.getElementsByTagName("base-config").item(0) as Element
        assertEquals("false", base.getAttribute("cleartextTrafficPermitted"))
        assertEquals(listOf("system"), sources(base))
        val domains = config.getElementsByTagName("domain-config")
        assertEquals(1, domains.length)
        val pack = domains.item(0) as Element
        val hosts = pack.getElementsByTagName("domain")
        assertEquals(1, hosts.length)
        val host = hosts.item(0) as Element
        assertEquals("unipack.unipad.io", host.textContent.trim())
        assertEquals("false", host.getAttribute("includeSubdomains"))
        assertEquals(listOf("system", "@raw/isrg_root_x1"), sources(pack))
    }

    @Test
    fun debugOverlayKeepsThePackServerTrustAnchor() {
        val config = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/debug/res/xml/network_security_config.xml"))
        val base = config.getElementsByTagName("base-config").item(0) as Element
        assertEquals(listOf("system"), sources(base))
        val domains = config.getElementsByTagName("domain-config")
        assertEquals(1, domains.length)
        val pack = domains.item(0) as Element
        assertEquals("false", pack.getAttribute("cleartextTrafficPermitted"))
        val hosts = pack.getElementsByTagName("domain")
        assertEquals(1, hosts.length)
        val host = hosts.item(0) as Element
        assertEquals("unipack.unipad.io", host.textContent.trim())
        assertEquals("false", host.getAttribute("includeSubdomains"))
        assertEquals(listOf("system", "@raw/isrg_root_x1"), sources(pack))
    }

    @Test
    fun bundledRootMatchesTheOfficialX1Certificate() {
        val certificate = File("src/main/res/raw/isrg_root_x1.crt").inputStream().use {
            CertificateFactory.getInstance("X.509").generateCertificate(it)
        }
        val sha256 = MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }
        assertEquals("96bcec06264976f37460779acf28c5a7cfe8a3c0aae11a8ffcee05c0bddf08c6", sha256)
        assertFalse(File("src/main/res/raw/isrg_root_x2.pem").exists())
    }

    private fun sources(element: Element): List<String> {
        val nodes = element.getElementsByTagName("certificates")
        return (0 until nodes.length).map { (nodes.item(it) as Element).getAttribute("src") }
    }
}
