package com.example.core.online

import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import com.example.core.transport.OspTransportRoute
import com.example.data.local.OgPreferences
import com.example.ui.screens.OnlineModeUiState
import com.example.ui.screens.OnlineSessionActions
import com.example.ui.screens.OnlineSessionSection
import com.example.ui.theme.OgShareTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class OnlineAndroidTest {
    @get:Rule
    val compose = createComposeRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val transfer = OnlineTransferSnapshot(
        id = "t1", sending = false, fileNames = listOf("photo.jpg"), totalBytes = 1000, doneBytes = 0,
        status = OnlineTransferStatus.OFFERED, pausedByMe = false, bytesPerSecond = 0.0, etaSeconds = null,
        averageBytesPerSecond = 0.0, route = null, error = null, savedTo = emptyList()
    )
    private val peer = OnlinePeerSnapshot(
        id = "p", name = "Laptop", platform = "web", role = OnlineRole.SENDER, link = OnlineLinkState.CONNECTED, linkError = null,
        route = OspTransportRoute.ENCRYPTED_RELAY, securityCode = "123456", verified = false, saved = false, sharedFileCount = 0,
        transfers = emptyList()
    )
    private val session = OnlineSessionSnapshot(
        id = "s", isRoom = false, role = OnlineRole.HOST, numericCode = "12345678", roomCode = null,
        invite = OnlineInvite("session-1", "token-token-1234", "secretsecretsecretsecret"),
        inviteExpiresAtMs = System.currentTimeMillis() + 60_000, pending = emptyList(), peers = emptyList()
    )

    @Test
    fun section_showsInvite_thenSecurityCode_thenTransfers() {
        var state by mutableStateOf(OnlineSnapshot(server = OnlineServerState.ONLINE))
        var calls = 0
        val actions = OnlineSessionActions({ calls++ }, { _, _ -> }, { _, _ -> }, {}, {}, {})
        compose.setContent {
            OgShareTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    OnlineSessionSection(state, null, true, emptyMap(), actions, {})
                }
            }
        }
        compose.onNodeWithTag("online_create_btn").performClick()
        assertEquals(1, calls)

        state = state.copy(session = session)
        compose.onNodeWithTag("online_session_code").performScrollTo().assertTextEquals("1234 5678")

        state = state.copy(session = session.copy(peers = listOf(peer)))
        compose.onNodeWithTag("online_security_code").performScrollTo().assertTextEquals("123 456")
        compose.onNodeWithTag("online_send_btn").assertDoesNotExist()

        state = state.copy(session = session.copy(peers = listOf(peer.copy(verified = true, transfers = listOf(transfer)))))
        compose.onNodeWithTag("online_send_btn").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("VIA ENCRYPTED RELAY").assertExists()
        compose.onNodeWithText("Accept").performScrollTo().performClick()
        assertEquals(2, calls)
    }

    @Test
    fun uiState_neverClaimsAConnectionThatDoesNotExist() {
        fun note(prefs: OgPreferences, online: OnlineSnapshot = OnlineSnapshot()) = OnlineModeUiState.from(prefs, online, null, null, null)
        assertTrue(note(OgPreferences()).connectionNote.contains("No online server connected"))
        assertTrue(note(OgPreferences(onlineEnabled = true)).connectionNote.contains("No online server connected"))
        val connecting = note(
            OgPreferences(onlineEnabled = true, onlineServerUrl = "wss://x.example"),
            OnlineSnapshot(server = OnlineServerState.CONNECTING, serverProblem = "The server could not be reached")
        )
        assertEquals("Connecting… Last attempt: The server could not be reached.", connecting.connectionNote)
    }

    @Test
    fun manifest_requestsNoCameraOrMicrophone_andOpensInviteLinks() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val declared = context.packageManager.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertFalse(declared.any { it.endsWith(".CAMERA") || it.endsWith(".RECORD_AUDIO") })
        val open = android.content.Intent(android.content.Intent.ACTION_VIEW, Uri.parse("ogshare://online#s=a"))
            .addCategory(android.content.Intent.CATEGORY_BROWSABLE)
        assertEquals("com.example.MainActivity", context.packageManager.resolveActivity(open, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo?.name)
    }

    @Test
    fun invites_roundTrip_andRejectAnythingElse() {
        val invite = session.invite!!
        assertEquals(invite, OnlineInvite.parse(invite.toUri(null)))
        assertEquals(invite, OnlineInvite.parse(invite.toUri("https://site.example/")))
        assertTrue(invite.toUri("https://site.example/").startsWith("https://site.example/connect#"))
        assertNull(OnlineInvite.parse("ogshare://online#s=session-1&t=token-token-1234"))
        assertNull(OnlineInvite.parse("ogshare://turbo?v=1"))
    }

    @Test
    fun receivedFiles_neverOverwrite_andPartialFilesAreRemoved() {
        fun save(text: String): String = FolderSink(folder.root, "a.txt", 5).run {
            write(2, text.drop(2).toByteArray())
            write(0, text.take(2).toByteArray())
            commit()
        }
        val first = java.io.File(save("hello"))
        val second = java.io.File(save("world"))
        assertEquals("hello", first.readText())
        assertEquals("world", second.readText())
        assertEquals("a (1).txt", second.name)
        FolderSink(folder.root, "b.txt", 5).apply { write(0, ByteArray(5)) }.discard()
        assertEquals(setOf("a.txt", "a (1).txt"), folder.root.list()!!.toSet())
        repeat(2) { // The name is 304 bytes long; the disk allows 255.
            val saved = java.io.File(FolderSink(folder.root, OnlineTransfers.safeName("\u0939".repeat(100) + ".pdf"), 1).run { write(0, ByteArray(1)); commit() })
            assertEquals("pdf", saved.extension)
            assertTrue(saved.isFile)
        }
        assertEquals("STORAGE", (runCatching { FolderSink(folder.root, "c", Long.MAX_VALUE) }.exceptionOrNull() as OnlineException).code)
    }
}
