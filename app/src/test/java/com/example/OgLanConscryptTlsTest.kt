package com.example

import com.example.core.security.OspTlsConfig
import com.example.core.transport.LanTlsContextFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OgLanConscryptTlsTest {

    @Test
    fun lanTls13Handshake_succeedsUnderConscrypt() {
        val serverCtx = LanTlsContextFactory.createServerSslContext("OG Share Conscrypt")
        val clientCtx = LanTlsContextFactory.createPeerToPeerClientSslContext()

        val ss = serverCtx.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        var serverErr: String? = null
        var clientErr: String? = null
        var negotiatedProto = ""
        var negotiatedCipher = ""

        val t = Thread {
            try {
                val s = ss.accept() as SSLSocket
                OspTlsConfig.applyStrictPolicy(s)
                s.startHandshake()
                OspTlsConfig.verifyNegotiatedSession(s)
                negotiatedProto = s.session.protocol
                negotiatedCipher = s.session.cipherSuite
                s.close()
            } catch (e: Throwable) {
                serverErr = e.toString()
            }
        }.apply { start() }

        try {
            val c = clientCtx.socketFactory.createSocket("127.0.0.1", ss.localPort) as SSLSocket
            OspTlsConfig.applyStrictPolicy(c)
            c.startHandshake()
            OspTlsConfig.verifyNegotiatedSession(c)
            c.close()
        } catch (e: Throwable) {
            clientErr = e.toString()
        } finally {
            t.join(3000)
            ss.close()
        }

        assertTrue(
            "serverCtx=${serverCtx.provider.name} serverErr=$serverErr clientErr=$clientErr",
            serverErr == null && clientErr == null
        )
        assertEquals("TLSv1.3", negotiatedProto)
        assertTrue(negotiatedCipher in OspTlsConfig.ALLOWED_CIPHER_SUITES)
    }
}
