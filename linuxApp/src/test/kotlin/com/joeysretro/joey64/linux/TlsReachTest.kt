package com.joeysretro.joey64.linux

import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetSocketAddress
import java.security.KeyStore
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import kotlin.concurrent.thread

/**
 * Item 12 section 9: the trimmed Linux runtime must still do HTTPS to every
 * endpoint the shared online code uses (cacerts + the EC provider stay in
 * the jlink image; see linuxApp/runtime-modules.txt). The local test proves
 * an ECDSA handshake works with this runtime's providers; the live test
 * reaches each endpoint host and is skipped unless JOEY64_TLS_LIVE=1 (CI
 * and offline runs skip it).
 */
class TlsReachTest {
    @get:Rule val tmp = TemporaryFolder()

    /** Every host in the design's endpoint table (section 9). */
    private val hosts = listOf(
        "retroachievements.org",
        "media.retroachievements.org",
        "joey64-rooms.joeysretrohandhelds.workers.dev",
        "joey64-reports.joeysretrohandhelds.workers.dev",
        "raw.githubusercontent.com",
        "api.screenscraper.fr",
        "api.github.com",
    )

    @Test fun localEcdsaHandshake() {
        val ks = File(tmp.root, "ec.p12")
        val keytool = File(System.getProperty("java.home"), "bin/keytool").absolutePath
        val proc = ProcessBuilder(
            keytool, "-genkeypair", "-alias", "ec", "-keyalg", "EC", "-groupname", "secp256r1",
            "-sigalg", "SHA256withECDSA", "-dname", "CN=localhost", "-validity", "1",
            "-keystore", ks.absolutePath, "-storetype", "PKCS12", "-storepass", "changeit",
            "-keypass", "changeit",
        ).redirectErrorStream(true).start()
        val out = proc.inputStream.readBytes().decodeToString()
        assertTrue("keytool EC keypair: $out", proc.waitFor() == 0)

        val store = KeyStore.getInstance("PKCS12").apply {
            ks.inputStream().use { load(it, "changeit".toCharArray()) }
        }
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).apply {
            init(store, "changeit".toCharArray())
        }
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(store)
        }
        val serverCtx = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, null, null) }
        val clientCtx = SSLContext.getInstance("TLS").apply { init(null, tmf.trustManagers, null) }

        val server = serverCtx.serverSocketFactory.createServerSocket(0)
        val serving = thread {
            server.accept().use { (it as SSLSocket).startHandshake() }
        }
        clientCtx.socketFactory.createSocket().use { socket ->
            socket.connect(InetSocketAddress("127.0.0.1", server.localPort), 5_000)
            (socket as SSLSocket).startHandshake()
            assertTrue(socket.session.isValid)
            assertTrue(
                "ECDSA cipher suite expected, got ${socket.session.cipherSuite}",
                socket.session.cipherSuite.contains("ECDSA") || socket.session.cipherSuite.contains("TLS_AES"),
            )
        }
        serving.join(5_000)
        server.close()
    }

    @Test fun liveEndpointsReachable() {
        assumeTrue(
            "live TLS check only with JOEY64_TLS_LIVE=1",
            System.getenv("JOEY64_TLS_LIVE") == "1",
        )
        val ctx = SSLContext.getDefault()
        for (host in hosts) {
            ctx.socketFactory.createSocket().use { socket ->
                socket.connect(InetSocketAddress(host, 443), 10_000)
                val ssl = socket as SSLSocket
                ssl.sslParameters = ssl.sslParameters.apply { serverNames = listOf(
                    javax.net.ssl.SNIHostName(host),
                ) }
                ssl.startHandshake()
                assertTrue("$host handshake", ssl.session.isValid)
            }
        }
    }
}
