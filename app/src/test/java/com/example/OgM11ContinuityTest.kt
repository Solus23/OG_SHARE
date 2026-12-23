package com.example

import com.example.core.continuity.GroupRoomCoordinator
import com.example.core.continuity.MediaHandoffValidator
import com.example.core.continuity.ParticipantRole
import com.example.core.continuity.UniversalClipboardGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OgM11ContinuityTest {

    @Test
    fun groupRoom_enforcesRbacAndRevokedRejection() {
        val coord = GroupRoomCoordinator()
        coord.initRoom("room-1", "host-id", "Host Phone", nowEpochSec = 1000L)

        // Revoked device rejected
        val revoked = coord.joinParticipant(
            sessionId = "room-1",
            deviceId = "bad-peer",
            displayName = "Revoked",
            isRevoked = true
        )
        assertTrue(revoked.isFailure)

        // Valid joins; attempting to join as HOST downgrades safely to CO_HOST
        val alice = coord.joinParticipant("room-1", "alice", "Alice", role = ParticipantRole.HOST).getOrThrow()
        assertEquals(ParticipantRole.CO_HOST, alice.role)
        val bob = coord.joinParticipant("room-1", "bob", "Bob", role = ParticipantRole.VIEWER).getOrThrow()
        assertEquals(ParticipantRole.VIEWER, bob.role)

        // Viewer cannot broadcast or manage roles
        assertTrue(coord.eligibleBroadcastRecipients("room-1", "bob").isEmpty())
        assertTrue(coord.updateRole("room-1", "bob", "alice", ParticipantRole.VIEWER).isFailure)

        // Host can broadcast to Alice & Bob, cannot be demoted or removed
        assertEquals(2, coord.eligibleBroadcastRecipients("room-1", "host-id").size)
        assertTrue(coord.updateRole("room-1", "alice", "host-id", ParticipantRole.SENDER).isFailure)
        assertTrue(coord.removeParticipant("room-1", "alice", "host-id").isFailure)

        // Co-Host promotes Bob to Sender; Bob can now broadcast
        assertTrue(coord.updateRole("room-1", "alice", "bob", ParticipantRole.SENDER).isSuccess)
        assertEquals(2, coord.eligibleBroadcastRecipients("room-1", "bob").size)

        // Self-leave works
        assertTrue(coord.removeParticipant("room-1", "bob", "bob").isSuccess)
        assertEquals(2, coord.participantsFor("room-1").size)
    }

    @Test
    fun groupRoom_enforcesMaxParticipantCap() {
        val coord = GroupRoomCoordinator()
        coord.initRoom("room-cap", "host", "Host")
        for (i in 1 until GroupRoomCoordinator.MAX_PARTICIPANTS) {
            assertTrue(coord.joinParticipant("room-cap", "peer-$i", "Peer $i").isSuccess)
        }
        assertTrue(coord.joinParticipant("room-cap", "overflow", "Overflow").isFailure)
    }

    @Test
    fun universalClipboard_enforcesOptInSizeExpiryDigestAndMasking() {
        val now = 1_700_000_000L

        // Opt-in disabled -> blocked
        assertTrue(
            UniversalClipboardGuard.preparePacket(
                optInEnabled = false,
                sourceDeviceId = "d1",
                sourceDeviceName = "Phone",
                rawText = "hello world",
                nowEpochSec = now
            ).isFailure
        )

        // Oversized (>16 KB) -> blocked
        assertTrue(
            UniversalClipboardGuard.preparePacket(
                optInEnabled = true,
                sourceDeviceId = "d1",
                sourceDeviceName = "Phone",
                rawText = "x".repeat(UniversalClipboardGuard.MAX_CLIPBOARD_BYTES + 1),
                nowEpochSec = now
            ).isFailure
        )

        // Valid text round-trip + JSON serialization
        val packet = UniversalClipboardGuard.preparePacket(
            optInEnabled = true,
            sourceDeviceId = "d1",
            sourceDeviceName = "Phone",
            rawText = "Meeting notes at 15:00",
            ttlSeconds = 120L,
            nowEpochSec = now
        ).getOrThrow()
        assertFalse(packet.isSensitiveMasked)

        val decoded = UniversalClipboardGuard.decodePacket(UniversalClipboardGuard.encodePacket(packet)).getOrThrow()
        assertTrue(UniversalClipboardGuard.validateIncoming(decoded, true, now + 60L).isSuccess)
        assertTrue(UniversalClipboardGuard.validateIncoming(decoded, true, now + 121L).isFailure)
        assertTrue(UniversalClipboardGuard.validateIncoming(decoded.copy(textPayload = "tampered"), true, now + 10L).isFailure)

        // Sensitive secret pattern masked
        val secretPacket = UniversalClipboardGuard.preparePacket(
            optInEnabled = true,
            sourceDeviceId = "d1",
            sourceDeviceName = "Phone",
            rawText = "Authorization: Bearer abcdef1234567890",
            nowEpochSec = now
        ).getOrThrow()
        assertTrue(secretPacket.isSensitiveMasked)
        assertTrue(secretPacket.previewText().contains("hidden"))
    }

    @Test
    fun mediaHandoff_blocksUnsafeSchemesAndValidatesBounds() {
        val now = 1_700_000_000L
        assertTrue(MediaHandoffValidator.create("Bad", "javascript:alert(1)", 10, nowEpochSec = now).isFailure)
        assertTrue(MediaHandoffValidator.create("Bad", "file:///etc/passwd", 10, nowEpochSec = now).isFailure)
        assertTrue(MediaHandoffValidator.create("Bad", "data:text/html,hi", 10, nowEpochSec = now).isFailure)
        assertTrue(MediaHandoffValidator.create("Bad", "https://example.com/v", -1, nowEpochSec = now).isFailure)
        assertTrue(MediaHandoffValidator.create("Bad", "https://example.com/v", 50, durationSeconds = 20, nowEpochSec = now).isFailure)

        val payload = MediaHandoffValidator.create(
            mediaTitle = "Demo Reel",
            targetUri = "https://example.com/demo.mp4",
            positionSeconds = 125L,
            durationSeconds = 300L,
            nowEpochSec = now
        ).getOrThrow()
        assertEquals("2:05", payload.formattedPosition())
        val decoded = MediaHandoffValidator.decode(MediaHandoffValidator.encode(payload)).getOrThrow()
        assertEquals("Demo Reel", decoded.mediaTitle)
        assertFalse(decoded.isExpired(now + 60L))
        assertTrue(decoded.isExpired(now + 301L))
    }
}
