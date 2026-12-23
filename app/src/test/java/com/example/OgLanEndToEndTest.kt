package com.example

import com.example.core.engine.HyperVerify
import com.example.core.security.SoftwareEcdsaIdentityProvider
import com.example.core.transport.LanTransferClient
import com.example.core.transport.LanTransferServer
import com.example.core.transport.ReceivedLanFile
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.File
import java.util.Random

class OgLanEndToEndTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun lanTls13Transfer_acceptsStreamsVerifiesAndSanitizesFilename() = runBlocking {
        val staging = tempFolder.newFolder("staging")
        val output = tempFolder.newFolder("received")
        val serverId = SoftwareEcdsaIdentityProvider("server-key")
        val clientId = SoftwareEcdsaIdentityProvider("client-key")

        val payload = ByteArray(600 * 1024).also { Random(42).nextBytes(it) }
        val expectedHash = HyperVerify.computeSha256(ByteArrayInputStream(payload))

        val receivedDeferred = CompletableDeferred<ReceivedLanFile>()
        var serverSas = ""
        var clientSas = ""

        val server = LanTransferServer(
            localDeviceId = "dev-receiver",
            localDisplayName = "Receiver Phone",
            localOsVersion = "Android 15",
            identityProvider = serverId,
            stagingDir = staging,
            outputDir = output,
            onApprovalRequest = { req ->
                serverSas = req.sasCode
                assertEquals("evil.bin", req.fileName)
                true
            },
            onFileReceived = { received ->
                receivedDeferred.complete(received)
            }
        )
        val port = server.start(0)
        assertTrue("Expected bound ephemeral port > 0", port > 0)

        try {
            val sendResult = LanTransferClient.sendStream(
                host = "127.0.0.1",
                port = port,
                localDeviceId = "dev-sender",
                localDisplayName = "Sender Phone",
                localOsVersion = "Android 15",
                identityProvider = clientId,
                fileName = "../../evil.bin",
                mimeType = "application/octet-stream",
                totalSizeBytes = payload.size.toLong(),
                sha256Hex = expectedHash,
                chunkSizeBytes = 262_144L,
                openInputStream = { ByteArrayInputStream(payload) },
                onSasReady = { clientSas = it }
            )
            assertTrue(
                "Expected send success, got: ${sendResult.exceptionOrNull()} | serverErr=${server.status.value.lastError}",
                sendResult.isSuccess
            )
            val received = receivedDeferred.await()

            assertEquals(expectedHash, received.sha256Hex)
            assertEquals(serverSas, clientSas)
            assertTrue(serverSas.matches(Regex("^\\d{6}$")))
            assertTrue(received.savedFile.canonicalPath.startsWith(output.canonicalPath + File.separator))
            assertArrayEquals(payload, received.savedFile.readBytes())
        } finally {
            server.stop()
        }
    }

    @Test
    fun lanTls13Transfer_declineWritesNoFile() = runBlocking {
        val staging = tempFolder.newFolder("staging_decline")
        val output = tempFolder.newFolder("received_decline")
        val server = LanTransferServer(
            localDeviceId = "dev-receiver",
            localDisplayName = "Receiver Phone",
            localOsVersion = "Android 15",
            identityProvider = SoftwareEcdsaIdentityProvider("srv-dec"),
            stagingDir = staging,
            outputDir = output,
            onApprovalRequest = { false },
            onFileReceived = {}
        )
        val port = server.start(0)
        try {
            val data = "hello world".toByteArray()
            val hash = HyperVerify.computeSha256(ByteArrayInputStream(data))
            val result = LanTransferClient.sendStream(
                host = "127.0.0.1",
                port = port,
                localDeviceId = "dev-sender",
                localDisplayName = "Sender Phone",
                localOsVersion = "Android 15",
                identityProvider = SoftwareEcdsaIdentityProvider("cli-dec"),
                fileName = "declined.txt",
                mimeType = "text/plain",
                totalSizeBytes = data.size.toLong(),
                sha256Hex = hash,
                chunkSizeBytes = 262_144L,
                openInputStream = { ByteArrayInputStream(data) }
            )
            assertTrue(result.isFailure)
            val declineMsg = result.exceptionOrNull()?.message.orEmpty()
            assertTrue("Expected decline reason, got: $declineMsg", declineMsg.contains("declined", ignoreCase = true))
            assertEquals(0, output.listFiles()?.size ?: 0)
        } finally {
            server.stop()
        }
    }

    @Test
    fun lanTls13Transfer_corruptedByteFailsHyperVerifyAndCleansStaging() = runBlocking {
        val staging = tempFolder.newFolder("staging_corrupt")
        val output = tempFolder.newFolder("received_corrupt")
        val server = LanTransferServer(
            localDeviceId = "dev-receiver",
            localDisplayName = "Receiver Phone",
            localOsVersion = "Android 15",
            identityProvider = SoftwareEcdsaIdentityProvider("srv-cor"),
            stagingDir = staging,
            outputDir = output,
            onApprovalRequest = { true },
            onFileReceived = {}
        )
        val port = server.start(0)
        try {
            val data = "integrity check payload".toByteArray()
            val hash = HyperVerify.computeSha256(ByteArrayInputStream(data))
            val result = LanTransferClient.sendStream(
                host = "127.0.0.1",
                port = port,
                localDeviceId = "dev-sender",
                localDisplayName = "Sender Phone",
                localOsVersion = "Android 15",
                identityProvider = SoftwareEcdsaIdentityProvider("cli-cor"),
                fileName = "tampered.txt",
                mimeType = "text/plain",
                totalSizeBytes = data.size.toLong(),
                sha256Hex = hash,
                chunkSizeBytes = 262_144L,
                openInputStream = { ByteArrayInputStream(data) },
                corruptFirstByteForTest = true
            )
            assertTrue(result.isFailure)
            val corruptMsg = result.exceptionOrNull()?.message.orEmpty()
            assertTrue(
                "Expected SHA-256 failure, got: $corruptMsg",
                corruptMsg.contains("SHA-256", ignoreCase = true) || corruptMsg.contains("integrity", ignoreCase = true)
            )
            assertFalse(File(output, "tampered.txt").exists())
            assertEquals(0, staging.listFiles()?.size ?: 0)
        } finally {
            server.stop()
        }
    }
}
