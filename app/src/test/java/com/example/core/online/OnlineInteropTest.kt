package com.example.core.online

import com.example.core.security.OspCryptoUtils
import com.example.core.security.SoftwareEcdsaIdentityProvider
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.BufferedReader
import java.io.File
import java.net.URI
import java.util.Collections
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlin.random.Random

/**
 * Runs the Android online client against the real backend and the website's own client library over real
 * sockets. Needs Node 22.18+ and `npm ci` in backend/; set OG_INTEROP=1 (as CI does) to require it.
 */
@RunWith(RobolectricTestRunner::class)
class OnlineInteropTest {
    private class MemorySource(override val name: String, private val bytes: ByteArray) : OnlineSource {
        override val size = bytes.size.toLong()
        override val mimeType = "application/octet-stream"
        override fun read(offset: Long, buffer: ByteArray) {
            bytes.copyInto(buffer, 0, offset.toInt(), offset.toInt() + buffer.size)
        }
    }

    private class MemoryTrust : OnlineTrustStore {
        var ids = emptySet<String>()
        override suspend fun load() = ids
        override suspend fun save(deviceIds: Set<String>) {
            ids = deviceIds
        }
    }

    private lateinit var website: Process
    private lateinit var output: BufferedReader
    private val events = LinkedBlockingQueue<Map<String, Any?>>()
    private lateinit var url: String
    private val clients = ArrayList<OnlineClient>()

    @Before
    fun startServer() {
        val backend = listOf(File("../backend"), File("backend")).firstOrNull { File(it, "package.json").exists() }
        val available = backend != null && File(backend, "node_modules/ws").exists()
        if (System.getenv("OG_INTEROP") == "1") assertTrue("backend dependencies are missing", available)
        assumeTrue(available)
        website = ProcessBuilder("node", "test/interop-peer.ts").directory(backend).redirectError(ProcessBuilder.Redirect.INHERIT).start()
        output = website.inputStream.bufferedReader()
        thread(isDaemon = true) {
            runCatching { output.forEachLine { line -> if (line.startsWith("{")) events += OnlineJson.decode(line) } }
        }
        url = event("ready").text("url")
    }

    @After
    fun stopServer() {
        runBlocking { clients.forEach { it.close() } }
        if (::website.isInitialized) website.destroy()
    }

    private fun tell(vararg command: Pair<String, Any?>) {
        website.outputStream.write((OnlineJson.encode(command.toMap()) + "\n").toByteArray())
        website.outputStream.flush()
    }

    /** Next event of this type; anything reported as an error fails the test. */
    private fun event(type: String): Map<String, Any?> {
        val skipped = ArrayList<Map<String, Any?>>()
        while (true) {
            val next = events.poll(30, TimeUnit.SECONDS) ?: throw AssertionError("No '$type' from the website; saw $skipped")
            if (next["event"] == type) return next
            if (next["event"] == "error") throw AssertionError("Website error: $next")
            skipped += next
        }
    }

    private class Device(val client: OnlineClient, val received: MutableMap<String, ByteArray>, val discarded: MutableList<String>)

    private fun device(trust: MemoryTrust = MemoryTrust(), direct: DirectConnector? = null): Device {
        val received = Collections.synchronizedMap(HashMap<String, ByteArray>())
        val discarded = Collections.synchronizedList(ArrayList<String>())
        val client = OnlineClient(
            identity = SoftwareEcdsaIdentityProvider(),
            network = OkHttpOnlineNetwork(),
            direct = direct, // WebRTC needs Android; the relay path runs here.
            sinks = { name, size, _ ->
                val bytes = ByteArray(size.toInt())
                object : OnlineSink {
                    override fun write(offset: Long, bytes2: ByteArray) {
                        bytes2.copyInto(bytes, offset.toInt())
                    }

                    override fun commit(): String = name.also { received[name] = bytes }
                    override fun discard() {
                        discarded += name
                    }
                }
            },
            trustStore = trust,
            config = OnlineConfig(URI(url), deviceName = "Kotlin phone", osVersion = "JVM")
        )
        clients += client
        return Device(client, received, discarded)
    }

    private suspend fun OnlineClient.until(what: String, check: (OnlineSnapshot) -> Boolean): OnlineSnapshot =
        try {
            withTimeout(30_000) {
                while (!check(state.value)) delay(10)
                state.value
            }
        } catch (timeout: kotlinx.coroutines.TimeoutCancellationException) {
            throw AssertionError("Timed out waiting for $what in ${state.value}", timeout)
        }

    private suspend fun OnlineClient.online() {
        connect()
        until("sign-in") { it.server == OnlineServerState.ONLINE }
    }

    private suspend fun OnlineClient.linked(): OnlinePeerSnapshot =
        until("link") { it.session?.peers?.singleOrNull()?.link == OnlineLinkState.CONNECTED }.session!!.peers.single()

    private fun OnlineSnapshot.transfers() = session?.peers?.singleOrNull()?.transfers.orEmpty()

    @Test
    fun codeSession_needsMatchingSecurityCode_thenSendsBothWays() = runBlocking {
        val phone = device()
        phone.client.online()
        tell("cmd" to "create", "kind" to "pair")
        phone.client.joinWithCode(event("created").text("code"))
        val peer = phone.client.linked()
        val linked = event("linked")
        assertFalse(peer.verified)
        assertEquals(linked["sas"], peer.securityCode)
        assertEquals("Website", peer.name)

        val refused = runCatching { phone.client.send(peer.id, listOf(MemorySource("x", ByteArray(1)))) }
        assertEquals("UNVERIFIED", (refused.exceptionOrNull() as OnlineException).code)

        phone.client.confirmSecurityCode(peer.id)
        tell("cmd" to "confirm")
        val big = Random.nextBytes(20 * 1024 * 1024 + 321)
        phone.client.send(peer.id, listOf(MemorySource("../big \u202Efile.bin", big), MemorySource("empty.txt", ByteArray(0))))
        val received = listOf(event("received"), event("received")).associateBy { it.text("name") }
        assertEquals(OspCryptoUtils.sha256Hex(big), received.getValue("big _file.bin")["sha256"])
        assertEquals(0L, received.getValue("empty.txt").long("size"))
        assertEquals("completed", event("finished")["status"])
        val sent = phone.client.until("confirmation") { it.transfers().singleOrNull()?.status == OnlineTransferStatus.COMPLETED }.transfers().single()
        assertEquals(big.size.toLong(), sent.doneBytes)
        assertTrue(sent.averageBytesPerSecond > 0)

        tell("cmd" to "send", "files" to listOf(mapOf("name" to "back.bin", "size" to 9_000_001), mapOf("name" to "nothing", "size" to 0)))
        val expected = event("sending").objects("files").associate { it.text("name") to it.text("sha256") }
        val offer = phone.client.until("offer") { it.transfers().size == 2 }.transfers().last()
        assertEquals(OnlineTransferStatus.OFFERED, offer.status)
        assertTrue("nothing is stored before approval", phone.received.isEmpty())
        phone.client.accept(peer.id, offer.id)
        phone.client.until("receipt") { it.transfers().last().status == OnlineTransferStatus.COMPLETED }
        assertEquals(expected, phone.received.mapValues { OspCryptoUtils.sha256Hex(it.value) })
    }

    @Test
    fun inviteLink_verifiesBothSides_andResumesAfterTheConnectionIsCut() = runBlocking {
        val phone = device()
        phone.client.online()
        phone.client.createSession(room = false)
        val session = phone.client.state.value.session!!
        assertTrue(session.inviteOpen)
        tell("cmd" to "join", "link" to session.invite!!.toUri("https://site.example"))
        phone.client.until("join request") { it.session?.pending?.size == 1 }
        phone.client.decide(phone.client.state.value.session!!.pending.single().deviceId, approved = true)
        val peer = phone.client.linked()
        assertTrue(peer.verified)
        assertTrue(event("linked")["verified"] == true)

        // Website receives, and cuts the link part-way.
        tell("cmd" to "dropAt", "bytes" to 5 * 1024 * 1024)
        val outgoing = Random.nextBytes(24 * 1024 * 1024 + 5)
        phone.client.send(peer.id, listOf(MemorySource("up.bin", outgoing)))
        event("dropped")
        assertEquals(OspCryptoUtils.sha256Hex(outgoing), event("received")["sha256"])
        phone.client.until("sent") { it.transfers().last().status == OnlineTransferStatus.COMPLETED }

        // Website sends, and cuts the link part-way.
        tell("cmd" to "dropAt", "bytes" to 5 * 1024 * 1024)
        tell("cmd" to "send", "files" to listOf(mapOf("name" to "down.bin", "size" to 24 * 1024 * 1024 + 7)))
        val expected = event("sending").objects("files").single().text("sha256")
        val id = phone.client.until("offer") { it.transfers().size == 2 }.transfers().last().id
        phone.client.accept(peer.id, id)
        event("dropped")
        phone.client.until("received") { it.transfers().last().status == OnlineTransferStatus.COMPLETED }
        assertEquals(expected, OspCryptoUtils.sha256Hex(phone.received.getValue("down.bin")))
        assertTrue(phone.discarded.isEmpty())
    }

    @Test
    fun remoteAccess_isDeniedUntilGranted_andTwoPhonesCanPauseAndCancel() = runBlocking {
        val phone = device()
        phone.client.online()
        phone.client.createSession(room = true)
        tell("cmd" to "join", "link" to phone.client.state.value.session!!.invite!!.toUri(null))
        phone.client.until("join request") { it.session?.pending?.size == 1 }
        phone.client.decide(phone.client.state.value.session!!.pending.single().deviceId, approved = true)
        val peer = phone.client.linked()
        event("linked")
        assertEquals("FORBIDDEN", (runCatching { phone.client.browse(peer.id) }.exceptionOrNull() as OnlineException).code)
        tell("cmd" to "share", "files" to listOf(mapOf("name" to "shared.bin", "size" to 70_000)))
        event("shared")
        val catalog = phone.client.browse(peer.id)
        assertEquals("shared.bin", catalog.files.single().name)
        phone.client.fetch(peer.id, catalog.files.map { it.id })
        phone.client.until("download") { it.transfers().lastOrNull()?.status == OnlineTransferStatus.COMPLETED }
        assertEquals(70_000, phone.received.getValue("shared.bin").size)
        phone.client.leave()

        val second = device()
        second.client.online()
        phone.client.createSession(room = false)
        val invite = phone.client.state.value.session!!.invite!!
        val joining = thread { runBlocking { second.client.joinWithInvite(invite) } }
        phone.client.until("join request") { it.session?.pending?.size == 1 }
        phone.client.decide(phone.client.state.value.session!!.pending.single().deviceId, approved = true)
        joining.join()
        val other = phone.client.linked()
        val here = second.client.linked()
        assertEquals(other.securityCode, here.securityCode)
        val id = phone.client.send(other.id, listOf(MemorySource("long.bin", ByteArray(60 * 1024 * 1024))))
        second.client.until("offer") { it.transfers().size == 1 }
        phone.client.pause(other.id, id)
        second.client.accept(here.id, id)
        delay(300)
        assertEquals(OnlineTransferStatus.PAUSED, second.client.state.value.transfers().single().status)
        assertEquals(0L, second.client.state.value.transfers().single().doneBytes)
        phone.client.resume(other.id, id)
        second.client.until("progress") { it.transfers().single().doneBytes > 0 }
        second.client.cancel(here.id, id)
        phone.client.until("cancel") { it.transfers().single().status == OnlineTransferStatus.CANCELLED }
        second.client.until("clean-up") { second.discarded == listOf("long.bin") }
        assertTrue(second.received.isEmpty())
    }

    @Test
    fun hostDecline_andWrongCode_areReported() = runBlocking {
        val host = device()
        val guest = device()
        host.client.online()
        guest.client.online()
        assertTrue(runCatching { guest.client.joinWithCode("00000000") }.exceptionOrNull() is OnlineException)
        host.client.createSession(room = false)
        val code = host.client.state.value.session!!.numericCode!!
        var failure: Throwable? = null
        val joining = thread { failure = runCatching { runBlocking { guest.client.joinWithCode(code) } }.exceptionOrNull() }
        host.client.until("join request") { it.session?.pending?.size == 1 }
        assertTrue(guest.client.state.value.waitingForApproval)
        host.client.decide(host.client.state.value.session!!.pending.single().deviceId, approved = false)
        joining.join()
        assertEquals("DECLINED", (failure as OnlineException).code)
        assertFalse(guest.client.state.value.waitingForApproval)
    }

    @Test
    fun choicesMadeWhileTheConnectionIsDown_reachTheOtherSide() = runBlocking {
        val phone = device()
        phone.client.online()
        tell("cmd" to "create", "kind" to "pair")
        phone.client.joinWithInvite(OnlineInvite.parse(event("created").text("link"))!!)
        val peer = phone.client.linked()
        event("linked")
        suspend fun cut(how: String) {
            tell("cmd" to how)
            phone.client.until("the drop") { it.session?.peers?.single()?.link != OnlineLinkState.CONNECTED }
        }
        suspend fun download(count: Int): String {
            tell("cmd" to "send", "files" to listOf(mapOf("name" to "down$count.bin", "size" to 60 * 1024 * 1024)))
            val id = phone.client.until("offer") { it.transfers().size == count }.transfers().last().id
            phone.client.pause(peer.id, id)
            phone.client.accept(peer.id, id)
            delay(300)
            return id
        }

        val resumed = download(1)
        cut("cut")
        phone.client.resume(peer.id, resumed)
        phone.client.until("the resumed download") { it.transfers().last().status == OnlineTransferStatus.COMPLETED }
        assertEquals("completed", event("finished")["status"])

        val cancelled = phone.client.send(peer.id, listOf(MemorySource("up.bin", ByteArray(60 * 1024 * 1024))))
        phone.client.pause(peer.id, cancelled)
        delay(300)
        cut("cut")
        phone.client.cancel(peer.id, cancelled)
        assertEquals("cancelled", event("finished")["status"])

        download(3)
        cut("reload")
        val lost = phone.client.until("files that are gone") { it.transfers().last().status.finished }.transfers().last()
        assertEquals(OnlineTransferStatus.FAILED, lost.status)
    }

    @Test
    fun webRtcThatThrows_fallsBackToTheRelay() = runBlocking {
        val broken = object : DirectConnector {
            override fun open(iceServers: List<DirectConnector.IceServer>, channels: Int, listener: DirectConnector.Listener): DirectConnector.Connection =
                throw IllegalStateException("No WebRTC here")
        }
        val host = device(direct = broken)
        val guest = device(direct = broken)
        host.client.online()
        guest.client.online()
        host.client.createSession(room = false)
        val invite = host.client.state.value.session!!.invite!!
        val joining = thread { runBlocking { guest.client.joinWithInvite(invite) } }
        host.client.until("join request") { it.session?.pending?.size == 1 }
        host.client.decide(host.client.state.value.session!!.pending.single().deviceId, approved = true)
        joining.join()
        assertTrue(host.client.linked().verified && guest.client.linked().verified)
    }

    @Test
    fun hostIsToldWhenTheGuestStoppedWaiting() = runBlocking {
        val host = device()
        val guest = device()
        host.client.online()
        guest.client.online()
        host.client.createSession(room = false)
        val code = host.client.state.value.session!!.numericCode!!
        val joining = thread { runCatching { runBlocking { guest.client.joinWithCode(code) } } }
        host.client.until("join request") { it.session?.pending?.size == 1 }
        guest.client.cancelWaiting()
        joining.join()
        host.client.decide(host.client.state.value.session!!.pending.single().deviceId, approved = true)
        host.client.until("the guest to leave") { it.session == null }
        assertEquals(null, guest.client.state.value.session)
    }
}
