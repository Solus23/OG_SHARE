package com.example.core.online

import com.example.core.protocol.OspProtocol
import com.example.core.security.OspCryptoUtils
import com.example.core.transport.OspTransportRoute
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import java.nio.ByteBuffer
import java.util.BitSet

/** A readable file offered by this device. Reads may come from several threads. */
interface OnlineSource {
    val name: String
    val size: Long
    val mimeType: String

    /** Fills [buffer] from [offset]; throws if the file can no longer be read in full. */
    fun read(offset: Long, buffer: ByteArray)
}

/** Destination of one received file. Offsets are written in any order, never concurrently. */
interface OnlineSink {
    fun write(offset: Long, bytes: ByteArray)

    /** Makes the verified file visible to the user and returns its location. */
    fun commit(): String
    fun discard()
}

fun interface OnlineSinkFactory {
    fun create(name: String, size: Long, mimeType: String): OnlineSink
}

enum class OnlineTransferStatus(val finished: Boolean = false) {
    OFFERED, ACTIVE, PAUSED, INTERRUPTED,
    COMPLETED(true), FAILED(true), CANCELLED(true), REJECTED(true)
}

/** Immutable view for the UI. Every number is measured from acknowledged data. */
data class OnlineTransferSnapshot(
    val id: String,
    val sending: Boolean,
    val fileNames: List<String>,
    val totalBytes: Long,
    val doneBytes: Long,
    val status: OnlineTransferStatus,
    val pausedByMe: Boolean,
    val bytesPerSecond: Double,
    val etaSeconds: Long?,
    val averageBytesPerSecond: Double,
    val route: OspTransportRoute?,
    val error: String?,
    val savedTo: List<String>
)

data class OnlineSharedFile(val id: String, val name: String, val size: Long)
data class OnlineCatalog(val files: List<OnlineSharedFile>, val expiresAtMs: Long)

private const val BLOCK = 1024 * 1024
private const val SLICE = 60 * 1024
private const val HEADER = 17
private const val SEND_WINDOW = 12 // Stays below OkHttp's 16 MiB per-socket queue limit.
private const val RECEIVE_LIMIT = 32
private const val FILES_PER_MESSAGE = 100
private const val MAX_FILES = 2000
private const val REOFFER_MS = 10_000L

private fun blocksIn(size: Long): Int = ((size + BLOCK - 1) / BLOCK).toInt()

private class TransferFile(val name: String, val size: Long, val mimeType: String, val source: OnlineSource? = null) {
    val blocks = blocksIn(size)
    val hashes = arrayOfNulls<ByteArray>(blocks)

    /** Blocks stored (receiving) or acknowledged (sending). */
    val done = BitSet()
    var next = 0
    var generation = 0
    var started = false
    var ended = false
    var verified = false
    var redone = false
    var root: String? = null
    val partial = HashMap<Int, Partial>()
    val writing = Mutex()
    var sink: OnlineSink? = null
    var savedTo: String? = null

    class Partial(val bytes: ByteArray, val hash: ByteArray, var filled: Int = 0)

    fun blockSize(block: Int): Int = minOf(BLOCK.toLong(), size - block.toLong() * BLOCK).toInt()

    fun doneBytes(): Long = done.stream().mapToLong { blockSize(it).toLong() }.sum()

    /** Integrity root: SHA-256 over the concatenated SHA-256 of every 1 MiB block. */
    fun rootHash(): ByteArray {
        val all = ByteBuffer.allocate(32 * blocks)
        hashes.forEach { all.put(it!!) }
        return OspCryptoUtils.sha256Bytes(all.array())
    }

    fun restart() {
        next = 0
        generation++
        ended = false
        done.clear()
    }
}

private class Transfer(val id: String, var ref: Long?, val sending: Boolean, val totalBytes: Long, val expectedFiles: Int) {
    val files = ArrayList<TransferFile>()
    var status = OnlineTransferStatus.OFFERED
    var done = 0L
    var error: String? = null
    val pausedBy = HashSet<String>()
    var approved = false
    var known = sending
    var auto = false
    var storing = 0
    var replyTo: String? = null
    var route: OspTransportRoute? = null
    private val samples = ArrayDeque<Pair<Long, Long>>()
    private var activeSince = 0L
    private var activeNanos = 0L

    fun moveTo(next: OnlineTransferStatus) {
        val now = System.nanoTime()
        if (activeSince != 0L && next != OnlineTransferStatus.ACTIVE) {
            activeNanos += now - activeSince
            activeSince = 0L
            samples.clear()
        } else if (activeSince == 0L && next == OnlineTransferStatus.ACTIVE) {
            activeSince = now
        }
        status = next
    }

    fun progress(bytes: Long) {
        done += bytes
        samples.addLast(System.nanoTime() to bytes)
    }

    /** Throughput over the last four seconds of acknowledged bytes. */
    fun speed(): Double {
        val now = System.nanoTime()
        while (samples.isNotEmpty() && now - samples.first().first > 4_000_000_000L) samples.removeFirst()
        if (status != OnlineTransferStatus.ACTIVE || samples.size < 2) return 0.0
        return samples.drop(1).sumOf { it.second } / maxOf(0.25, (now - samples.first().first) / 1e9)
    }

    fun averageSpeed(): Double {
        val nanos = activeNanos + if (activeSince != 0L) System.nanoTime() - activeSince else 0L
        return if (nanos > 0) done / (nanos / 1e9) else 0.0
    }

    fun snapshot(): OnlineTransferSnapshot {
        val speed = speed()
        return OnlineTransferSnapshot(
            id = id, sending = sending, fileNames = files.map { it.name }, totalBytes = totalBytes, doneBytes = done,
            status = status, pausedByMe = ME in pausedBy, bytesPerSecond = speed,
            etaSeconds = if (speed > 0) ((totalBytes - done) / speed).toLong() + 1 else null,
            averageBytesPerSecond = averageSpeed(), route = route, error = error,
            savedTo = files.mapNotNull { it.savedTo }
        )
    }
}

private const val ME = "me"
private const val PEER = "peer"

/**
 * All transfers with one peer. Survives link loss: when the link returns, the sender offers again and the
 * receiver answers with the blocks it already has. Confined to [scope]'s single thread; hashing and file
 * access run elsewhere.
 */
internal class OnlineTransfers(
    private val scope: CoroutineScope,
    private val link: () -> OnlineLink,
    private val sinks: OnlineSinkFactory,
    private val maySend: () -> Boolean,
    private val peerMaySend: () -> Boolean,
    private val trusted: () -> Boolean,
    private val onFinished: (OnlineTransferSnapshot) -> Unit,
    private val onChange: () -> Unit
) {
    private class Grant(val expiresAtMs: Long, val files: Map<String, OnlineSource>)

    private val transfers = LinkedHashMap<String, Transfer>()
    private var nextRef = 1L
    private val unacked = HashSet<Triple<Long?, Int, Int>>()
    private val pumps = HashMap<Lane, Job>()
    private var sleepers = ArrayList<CompletableDeferred<Unit>>()
    private var activeLanes = 1
    private var adaptJob: Job? = null
    private var reofferJob: Job? = null
    private var turn = 0
    private var grant: Grant? = null
    private val requests = HashMap<String, CompletableDeferred<Any>>()

    val sharedFileCount: Int get() = activeGrant()?.files?.size ?: 0
    val hasActive: Boolean get() = transfers.values.any { !it.status.finished && it.approvedOrSending() }

    private fun Transfer.approvedOrSending() = sending || approved

    fun snapshots(): List<OnlineTransferSnapshot> = transfers.values.filter { it.known }.map { it.snapshot() }

    private fun find(id: String) = transfers[id] ?: throw OnlineException("NOT_FOUND", "That transfer no longer exists")
    private fun unfinished() = transfers.values.filter { !it.status.finished }
    private fun sendable() = transfers.values.filter { it.sending && it.status == OnlineTransferStatus.ACTIVE }

    private fun requireTrust() {
        if (!trusted()) throw OnlineException("UNVERIFIED", "Compare the security code with the other device first")
    }

    private fun setStatus(t: Transfer, status: OnlineTransferStatus, error: String? = null) {
        if (t.status.finished) return
        t.moveTo(status)
        t.error = error
        onChange()
        wake()
    }

    private suspend fun tell(message: Map<String, Any?>) = link().sendControl(message)
    private fun post(message: Map<String, Any?>) = scope.launch { tell(message) }

    fun linkChanged(state: OnlineLinkState) {
        unacked.clear()
        reofferJob?.cancel()
        if (state == OnlineLinkState.CONNECTED) {
            activeLanes = 1
            // The peer may have missed how a transfer ended. It ignores this for transfers it knows are over.
            transfers.values.filter { it.sending && it.status in setOf(OnlineTransferStatus.CANCELLED, OnlineTransferStatus.FAILED) }.forEach(::postCancel)
            val (outgoing, incoming) = unfinished().partition { it.sending }
            incoming.forEach { it.ref = null } // Valid again once the peer re-offers it on this link.
            if (outgoing.isNotEmpty()) scope.launch { outgoing.forEach { if (!it.status.finished) sendOffer(it) } }
            reofferJob = scope.launch {
                delay(REOFFER_MS)
                unfinished().filter { !it.sending && it.ref == null }
                    .forEach { finish(it, OnlineTransferStatus.FAILED, "The other device no longer has these files open") }
            }
            return
        }
        for (t in unfinished()) {
            if (state == OnlineLinkState.CLOSED) {
                finish(t, OnlineTransferStatus.FAILED, "The session ended before the transfer finished")
            } else if (t.status in setOf(OnlineTransferStatus.ACTIVE, OnlineTransferStatus.OFFERED, OnlineTransferStatus.INTERRUPTED)) {
                setStatus(t, OnlineTransferStatus.INTERRUPTED, link().error)
            }
            t.files.forEach { file ->
                file.partial.clear()
                if (t.sending) file.started = false
            }
        }
        requests.values.forEach { it.completeExceptionally(OnlineException("OFFLINE", "The connection dropped")) }
        requests.clear()
    }

    // Sending

    fun send(sources: List<OnlineSource>, replyTo: String? = null): String {
        requireTrust()
        if (!maySend()) throw OnlineException("FORBIDDEN", "Your role in this room does not allow sending")
        if (sources.isEmpty() || sources.size > MAX_FILES) throw OnlineException("BAD_REQUEST", "Choose between 1 and $MAX_FILES files")
        val t = Transfer(OnlineCrypto.randomId(16), nextRef++, true, sources.sumOf { it.size }, sources.size)
        sources.mapTo(t.files) { TransferFile(it.name, it.size, it.mimeType, it) }
        t.replyTo = replyTo
        transfers[t.id] = t
        onChange()
        if (link().state == OnlineLinkState.CONNECTED) scope.launch { sendOffer(t) }
        return t.id
    }

    private suspend fun sendOffer(t: Transfer) {
        tell(
            mapOf(
                "t" to "offer", "id" to t.id, "ref" to t.ref, "count" to t.files.size, "bytes" to t.totalBytes,
                "replyTo" to t.replyTo, "paused" to (ME in t.pausedBy)
            )
        )
        t.files.chunked(FILES_PER_MESSAGE).forEach { batch ->
            tell(
                mapOf(
                    "t" to "files", "id" to t.id,
                    "files" to batch.map { mapOf("name" to it.name.take(255), "size" to it.size, "type" to it.mimeType.take(100)) }
                )
            )
        }
    }

    /** The receiver is ready. `have` lists [file, firstBlock, endBlock) ranges already on its disk. */
    private fun accepted(t: Transfer, have: List<*>) {
        for (file in t.files) {
            file.restart()
            file.started = true
            if (file.verified) file.next = file.blocks
        }
        for (range in have) {
            val (f, from, to) = (range as? List<*>)?.map { (it as? Number)?.toInt() ?: 0 }?.takeIf { it.size == 3 } ?: continue
            val file = t.files.getOrNull(f) ?: continue
            if (from in 0 until to) file.done.set(from, minOf(to, file.blocks))
        }
        t.done = t.files.sumOf { it.doneBytes() }
        refresh(t)
        wake()
    }

    private fun refresh(t: Transfer) {
        if (t.status.finished) return
        t.route = link().route ?: t.route
        setStatus(
            t,
            when {
                t.pausedBy.isNotEmpty() -> OnlineTransferStatus.PAUSED
                link().state == OnlineLinkState.CONNECTED -> OnlineTransferStatus.ACTIVE
                else -> OnlineTransferStatus.INTERRUPTED
            }
        )
    }

    private fun wake() {
        val waiting = sleepers
        sleepers = ArrayList()
        waiting.forEach { it.complete(Unit) }
        pump()
    }

    private class Work(val transfer: Transfer, val fileIndex: Int, val file: TransferFile, val block: Int)

    /** Next block to transmit, taken round-robin so simultaneous transfers share the link fairly. */
    private fun nextBlock(): Work? {
        val sending = sendable()
        for (i in sending.indices) {
            val t = sending[(turn + i) % sending.size]
            val f = t.files.indexOfFirst { it.started && it.next < it.blocks }
            if (f >= 0) {
                turn = (turn + i + 1) % sending.size
                val file = t.files[f]
                return Work(t, f, file, file.next++)
            }
            t.files.indices.forEach { maybeEnd(t, it) }
        }
        return null
    }

    /** Starts sender loops up to the adaptive lane count. */
    private fun pump() {
        val current = link()
        if (current.state != OnlineLinkState.CONNECTED || sendable().isEmpty()) return
        current.lanes.drop(1).take(activeLanes).forEachIndexed { index, lane ->
            if (pumps[lane]?.isActive == true) return@forEachIndexed
            pumps.values.removeAll { !it.isActive }
            pumps[lane] = scope.launch {
                try {
                    pumpLane(lane, index)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    if (lane in link().lanes) link().lost(error.message)
                }
            }
        }
        adapt()
    }

    private suspend fun pumpLane(lane: Lane, index: Int) {
        fun live() = link().state == OnlineLinkState.CONNECTED && lane in link().lanes
        while (live() && index < activeLanes) {
            val work = if (unacked.size < SEND_WINDOW) nextBlock() else null
            if (work == null) {
                if (sendable().isEmpty()) return
                CompletableDeferred<Unit>().also { sleepers += it }.await()
                continue
            }
            val file = work.file
            val block = work.block
            val generation = file.generation
            val stored = file.done.get(block) // Already on the peer's disk; only its hash is needed for the root.
            if (stored && file.hashes[block] != null) continue
            val bytes = ByteArray(file.blockSize(block))
            val hash = try {
                withContext(Dispatchers.IO) {
                    file.source!!.read(block.toLong() * BLOCK, bytes)
                    OspCryptoUtils.sha256Bytes(bytes)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                cancel(work.transfer, OnlineTransferStatus.FAILED, "${file.name} can no longer be read")
                continue
            }
            if (!live() || file.generation != generation) continue
            file.hashes[block] = hash
            if (stored) {
                maybeEnd(work.transfer, work.fileIndex)
                continue
            }
            if (work.transfer.status.finished) continue
            unacked += Triple(work.transfer.ref, work.fileIndex, block)
            var at = 0
            while (at < bytes.size) {
                val length = minOf(SLICE, bytes.size - at)
                val plain = ByteBuffer.allocate(HEADER + (if (at == 0) 32 else 0) + length)
                plain.put(1).putInt(work.transfer.ref!!.toInt()).putInt(work.fileIndex).putInt(block).putInt(at)
                if (at == 0) plain.put(hash)
                plain.put(bytes, at, length)
                lane.send(plain.array())
                at += length
            }
        }
    }

    /** Adds relay lanes while that measurably raises throughput and backs off when it does not. */
    private fun adapt() {
        if (adaptJob?.isActive == true || link().lanes.size <= 2) return
        adaptJob = scope.launch {
            var previous = 0.0
            var hold = 0
            while (true) {
                delay(1500)
                val sending = sendable()
                if (sending.isEmpty() || link().state != OnlineLinkState.CONNECTED) return@launch
                val speed = sending.sumOf { it.speed() }
                when {
                    hold > 0 -> hold--
                    speed > previous * 1.1 && activeLanes < link().lanes.size - 1 -> activeLanes++
                    speed < previous * 0.8 && activeLanes > 1 -> {
                        activeLanes--
                        hold = 5
                    }
                }
                previous = speed
                scope.launch { wake() }
            }
        }
    }

    private fun maybeEnd(t: Transfer, f: Int) {
        val file = t.files[f]
        if (!file.started || file.ended || file.verified || file.next < file.blocks) return
        if (file.done.cardinality() < file.blocks || file.hashes.any { it == null }) return
        file.ended = true
        val root = OspCryptoUtils.encodeBase64(file.rootHash())
        file.root = root
        post(mapOf("t" to "end", "id" to t.id, "f" to f, "root" to root))
    }

    // Receiving

    suspend fun accept(id: String) {
        val t = find(id)
        if (t.sending || t.status != OnlineTransferStatus.OFFERED) return
        requireTrust()
        t.approved = true
        sendAccept(t)
    }

    private suspend fun sendAccept(t: Transfer) {
        val have = ArrayList<List<Int>>()
        t.files.forEachIndexed { f, file ->
            var from = file.done.nextSetBit(0)
            while (from >= 0 && have.size < 1500) {
                val to = file.done.nextClearBit(from)
                have += listOf(f, from, to)
                from = file.done.nextSetBit(to)
            }
        }
        refresh(t)
        tell(mapOf("t" to "accept", "id" to t.id, "have" to have))
    }

    fun reject(id: String) {
        val t = find(id)
        if (t.sending || t.status.finished) return
        post(mapOf("t" to "reject", "id" to t.id))
        finish(t, OnlineTransferStatus.REJECTED)
    }

    fun data(plain: ByteArray) {
        val header = ByteBuffer.wrap(plain)
        header.get()
        val ref = header.int.toLong() and 0xffffffffL
        val f = header.int
        val block = header.int
        val at = header.int
        val t = transfers.values.firstOrNull { !it.sending && !it.status.finished && it.ref == ref }
        if (t == null || !t.approved) return // Cancelled while data was in flight.
        val file = t.files.getOrNull(f)
        if (file == null || block !in 0 until file.blocks) return link().lost("Peer sent data outside the offered files")
        if (at == 0) {
            val hash = ByteArray(32).also(header::get)
            file.partial[block] = TransferFile.Partial(ByteArray(file.blockSize(block)), hash)
        }
        val part = file.partial[block]
        val length = header.remaining()
        if (part == null || part.filled != at || length > part.bytes.size - at ||
            t.storing + t.files.sumOf { it.partial.size } > RECEIVE_LIMIT
        ) {
            return link().lost("Peer sent an invalid block")
        }
        header.get(part.bytes, at, length)
        part.filled += length
        if (part.filled < part.bytes.size) return
        file.partial.remove(block)
        t.storing++
        scope.launch {
            try {
                store(t, f, file, block, part)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                cancel(t, OnlineTransferStatus.FAILED, error.message ?: "${file.name} could not be saved")
            } finally {
                t.storing--
            }
        }
    }

    private suspend fun store(t: Transfer, f: Int, file: TransferFile, block: Int, part: TransferFile.Partial) = file.writing.withLock {
        if (t.status.finished) return@withLock
        if (!file.done.get(block)) {
            withContext(Dispatchers.IO) {
                if (!OspCryptoUtils.constantTimeEquals(OspCryptoUtils.sha256Bytes(part.bytes), part.hash)) {
                    throw OnlineException("INTEGRITY", "${file.name} failed its integrity check")
                }
                openSink(file).write(block.toLong() * BLOCK, part.bytes)
            }
            file.done.set(block)
            file.hashes[block] = part.hash
            t.progress(part.bytes.size.toLong())
        }
        tell(mapOf("t" to "ack", "id" to t.id, "f" to f, "b" to block))
    }

    private fun openSink(file: TransferFile): OnlineSink =
        file.sink ?: sinks.create(file.name, file.size, file.mimeType).also { file.sink = it }

    private suspend fun fileEnded(t: Transfer, f: Int, root: String) {
        val file = t.files[f]
        file.writing.withLock {
            if (file.verified || t.status.finished) return@withLock
            if (file.done.cardinality() == file.blocks &&
                OspCryptoUtils.constantTimeEquals(file.rootHash(), OspCryptoUtils.decodeBase64(root))
            ) {
                file.savedTo = withContext(Dispatchers.IO) { openSink(file).commit() }
                file.verified = true
            }
        }
        if (file.verified) {
            tell(mapOf("t" to "ok", "id" to t.id, "f" to f))
            if (t.files.all { it.verified }) finish(t, OnlineTransferStatus.COMPLETED)
            return
        }
        if (t.status.finished) return
        // Typically the source changed between two connections. Fetch this file again, once.
        if (file.redone) return cancel(t, OnlineTransferStatus.FAILED, "${file.name} failed its integrity check")
        file.redone = true
        t.done -= file.doneBytes()
        file.done.clear()
        tell(mapOf("t" to "redo", "id" to t.id, "f" to f))
    }

    // Both directions

    fun pause(id: String) {
        val t = find(id)
        if (t.status.finished) return
        t.pausedBy += ME
        post(mapOf("t" to "pause", "id" to t.id))
        if (t.status == OnlineTransferStatus.ACTIVE) refresh(t)
    }

    fun resume(id: String) {
        val t = find(id)
        if (!t.pausedBy.remove(ME)) return
        post(mapOf("t" to "resume", "id" to t.id))
        if (t.status == OnlineTransferStatus.PAUSED) refresh(t)
    }

    fun cancel(id: String) = cancel(find(id), OnlineTransferStatus.CANCELLED)

    private fun cancel(t: Transfer, status: OnlineTransferStatus, error: String? = null) {
        if (t.status.finished) return
        finish(t, status, error)
        postCancel(t)
    }

    private fun postCancel(t: Transfer) {
        post(mapOf("t" to "cancel", "id" to t.id, "failed" to (t.status == OnlineTransferStatus.FAILED), "reason" to t.error))
    }

    private fun finish(t: Transfer, status: OnlineTransferStatus, error: String? = null) {
        if (t.status.finished) return
        setStatus(t, status, error)
        if (t.sending) unacked.removeAll { it.first == t.ref }
        else t.files.filter { !it.verified }.forEach { file ->
            file.partial.clear()
            scope.launch(Dispatchers.IO) { file.writing.withLock { runCatching { file.sink?.discard() } } }
        }
        onFinished(t.snapshot())
        wake()
    }

    suspend fun control(message: Map<String, Any?>) {
        val type = message.text("t")
        if (type == "offer") return offered(message)
        if (type in setOf("browse", "fetch", "catalog", "denied")) return remoteAccess(type, message)
        val t = transfers[message.text("id")] ?: return
        val f = (message["f"] as? Number)?.toInt()
        val file = f?.let(t.files::getOrNull)
        when (type) {
            "files" -> filesListed(t, message.objects("files"))
            "accept" -> if (t.sending && !t.status.finished) accepted(t, message["have"] as? List<*> ?: emptyList<Any>())
            "reject" -> if (t.sending) finish(t, OnlineTransferStatus.REJECTED)
            "ack" -> {
                val block = message.int("b")
                if (!t.sending || t.status.finished || file == null || !file.started || block !in 0 until file.next) return
                // A block can be confirmed twice after a reconnect. Each confirmation frees its place in the window.
                unacked -= Triple(t.ref, f, block)
                if (file.done.get(block)) return wake()
                file.done.set(block)
                t.progress(file.blockSize(block).toLong())
                maybeEnd(t, f)
                wake()
            }
            "end" -> if (!t.sending && file != null && t.approved) scope.launch {
                try {
                    fileEnded(t, f, message.text("root"))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    cancel(t, OnlineTransferStatus.FAILED, error.message ?: "${file.name} could not be saved")
                }
            }
            "ok" -> if (t.sending && file?.root != null) {
                file.verified = true
                if (t.files.all { it.verified }) finish(t, OnlineTransferStatus.COMPLETED)
            }
            "redo" -> if (t.sending && !t.status.finished && file != null) {
                t.done -= file.doneBytes()
                file.restart()
                file.hashes.fill(null)
                wake()
            }
            "pause" -> {
                t.pausedBy += PEER
                if (t.status == OnlineTransferStatus.ACTIVE) refresh(t)
            }
            "resume" -> {
                t.pausedBy -= PEER
                if (t.status == OnlineTransferStatus.PAUSED) refresh(t)
            }
            "cancel" -> finish(
                t,
                if (message["failed"] == true) OnlineTransferStatus.FAILED else OnlineTransferStatus.CANCELLED,
                (message["reason"] as? String)?.take(200)
            )
        }
    }

    private suspend fun offered(message: Map<String, Any?>) {
        val id = message.text("id")
        val known = transfers[id]
        if (known != null) { // The link came back.
            if (known.sending) return
            if (known.status == OnlineTransferStatus.COMPLETED) return sendAccept(known) // The final confirmation was lost.
            if (known.status.finished) {
                postCancel(known)
                return
            }
            known.ref = message.long("ref")
            if (!known.known) known.files.clear() // The connection dropped inside the list, which now starts over.
            if (message["paused"] == true) known.pausedBy += PEER else known.pausedBy -= PEER
            tell(mapOf("t" to if (ME in known.pausedBy) "pause" else "resume", "id" to id)) // Either may have been missed.
            return if (known.approved) sendAccept(known) else setStatus(known, OnlineTransferStatus.OFFERED)
        }
        val count = message.int("count")
        val bytes = message.long("bytes")
        if (count !in 1..MAX_FILES || bytes < 0 || !id.matches(Regex("[\\w-]{8,64}"))) throw OnlineException("BAD_REQUEST", "Peer sent an invalid offer")
        if (!peerMaySend() || unfinished().size >= 32) {
            tell(mapOf("t" to "reject", "id" to id))
            return
        }
        val t = Transfer(id, message.long("ref"), false, bytes, count)
        transfers[id] = t
        (message["replyTo"] as? String)?.let(requests::remove)?.let { request ->
            t.auto = true
            request.complete(id)
        }
    }

    private suspend fun filesListed(t: Transfer, files: List<Map<String, Any?>>) {
        if (t.sending || t.known) return
        for (entry in files) {
            val size = entry.long("size")
            if (size < 0 || size > Int.MAX_VALUE.toLong() * BLOCK || t.files.size >= t.expectedFiles) throw OnlineException("BAD_REQUEST", "Peer sent an invalid file list")
            t.files += TransferFile(safeName(entry.text("name")), size, entry.text("type").take(100))
        }
        if (t.files.size < t.expectedFiles) return
        if (t.files.sumOf { it.size } != t.totalBytes) throw OnlineException("BAD_REQUEST", "Peer sent an invalid file list")
        t.known = true
        onChange()
        if (t.auto && trusted()) accept(t.id)
    }

    // Remote file access: off unless the user grants it, limited to chosen files, read-only and time-boxed.

    private fun activeGrant(): Grant? {
        if ((grant?.expiresAtMs ?: 0) <= System.currentTimeMillis()) grant = null
        return grant
    }

    fun share(sources: List<OnlineSource>, ttlSeconds: Long) {
        requireTrust()
        grant = Grant(System.currentTimeMillis() + ttlSeconds.coerceIn(60, 1800) * 1000, sources.associateBy { OnlineCrypto.randomId(12) })
        onChange()
    }

    fun unshare() {
        grant = null
        onChange()
    }

    private suspend fun request(message: Map<String, Any?>): Any {
        if (link().state != OnlineLinkState.CONNECTED) throw OnlineException("OFFLINE", "Not connected")
        val id = OnlineCrypto.randomId(12)
        val reply = CompletableDeferred<Any>()
        requests[id] = reply
        tell(message + ("rid" to id))
        return try {
            withTimeout(15_000) { reply.await() }
        } catch (_: TimeoutCancellationException) {
            throw OnlineException("OFFLINE", "The other device did not answer")
        } finally {
            requests.remove(id)
        }
    }

    /** Lists the files the peer currently shares with this device. */
    suspend fun browse(): OnlineCatalog = request(mapOf("t" to "browse")) as OnlineCatalog

    /** Downloads shared files and returns the transfer ID. */
    suspend fun fetch(fileIds: List<String>): String = request(mapOf("t" to "fetch", "files" to fileIds)) as String

    private suspend fun remoteAccess(type: String, message: Map<String, Any?>) {
        val rid = message.text("rid")
        when (type) {
            "denied" -> requests.remove(rid)?.completeExceptionally(OnlineException("FORBIDDEN", "The other device is not sharing files right now"))
            "catalog" -> requests.remove(rid)?.complete(
                OnlineCatalog(
                    message.objects("files").map { OnlineSharedFile(it.text("id"), safeName(it.text("name")), it.long("size")) },
                    message.long("expiresAtMs")
                )
            )
            else -> {
                val active = activeGrant()?.takeIf { trusted() && maySend() }
                val wanted = (message["files"] as? List<*>).orEmpty().map { active?.files?.get(it) }
                when {
                    active == null || (type == "fetch" && (wanted.isEmpty() || null in wanted)) -> tell(mapOf("t" to "denied", "rid" to rid))
                    type == "fetch" -> send(wanted.filterNotNull(), replyTo = rid)
                    else -> tell(
                        mapOf(
                            "t" to "catalog", "rid" to rid, "expiresAtMs" to active.expiresAtMs,
                            "files" to active.files.entries.take(200).map { (id, file) -> mapOf("id" to id, "name" to file.name.take(200), "size" to file.size) }
                        )
                    )
                }
            }
        }
    }

    companion object {
        private val invisible = Regex("[\\p{Cc}\\p{Cf}]")

        /** Strips paths, control and bidi characters so a peer cannot choose where or how a file appears. */
        fun safeName(name: String): String = OspProtocol.sanitizeFileName(name.replace('\u0000', '_').replace(invisible, "_"))
    }
}
