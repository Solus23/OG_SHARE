package com.example.ui.screens

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Hub
import androidx.compose.material.icons.filled.SyncAlt
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.example.core.online.OnlineCatalog
import com.example.core.online.OnlineClient
import com.example.core.online.OnlineInvite
import com.example.core.online.OnlineLinkState
import com.example.core.online.OnlinePeerSnapshot
import com.example.core.online.OnlineRole
import com.example.core.online.OnlineSessionSnapshot
import com.example.core.online.OnlineSnapshot
import com.example.core.online.OnlineTransferSnapshot
import com.example.core.online.OnlineTransferStatus
import com.example.core.transport.OspTransportRoute
import com.example.ui.components.NeoCard
import com.example.ui.components.NeoInsetPanel
import com.example.ui.components.OgPrimaryButton
import com.example.ui.components.OgSecondaryButton
import com.example.ui.components.OgSectionHeader
import com.example.ui.components.QrCodeView
import com.example.ui.components.StatusBadge
import com.example.ui.components.StatusTone
import com.example.ui.components.formatBytes
import com.example.ui.theme.JetBrainsMono
import com.example.ui.theme.OgTheme

class OnlineSessionActions(
    val run: (suspend OnlineClient.() -> Unit) -> Unit,
    val send: (peerId: String, uris: List<Uri>) -> Unit,
    val share: (peerId: String, uris: List<Uri>) -> Unit,
    val browse: (peerId: String) -> Unit,
    val joinInvite: () -> Unit,
    val dismissInvite: () -> Unit
)

/** Online sessions: invite, approve, verify, transfer. Shown only while online mode has something to offer. */
@Composable
fun OnlineSessionSection(
    state: OnlineSnapshot,
    invite: OnlineInvite?,
    onlineReady: Boolean,
    catalogs: Map<String, OnlineCatalog>,
    actions: OnlineSessionActions,
    onCopyNotice: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val session = state.session
    Column(modifier = modifier.fillMaxWidth().testTag("online_session_section"), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OgSectionHeader(title = if (session?.isRoom == true) "Online Room" else "Online Session")
        state.notice?.let { Note(it) }
        if (invite != null) {
            Prompt(
                title = "Join this online session?",
                detail = when {
                    !onlineReady -> "Turn on online mode and connect to a server first."
                    session != null -> "Joining ends your current session."
                    else -> "You opened an invitation link."
                },
                accept = "Join",
                acceptEnabled = onlineReady,
                onAccept = actions.joinInvite,
                onDecline = actions.dismissInvite
            )
        }
        state.incomingInvite?.let { incoming ->
            Prompt(
                title = "${incoming.hostName} invites you",
                detail = "This is one of your saved devices.",
                accept = "Join",
                onAccept = { actions.run { acceptIncomingInvite() } },
                onDecline = { actions.run { dismissIncomingInvite() } }
            )
        }
        when {
            session != null -> {
                SessionCard(session, state.webUrl, actions, onCopyNotice)
                session.peers.forEach { PeerCard(it, session, catalogs[it.id], actions) }
            }
            state.waitingForApproval -> NeoCard(modifier = Modifier.fillMaxWidth()) {
                Text("Waiting for the host to approve this device…", style = MaterialTheme.typography.bodyMedium)
                TextButton(onClick = { actions.run { cancelWaiting() } }) { Text("Cancel") }
            }
            onlineReady -> StartCard(state, actions)
        }
    }
}

@Composable
private fun Note(text: String) {
    Text(text = text, style = MaterialTheme.typography.bodySmall, color = OgTheme.colors.mutedText)
}

@Composable
private fun Prompt(title: String, detail: String, accept: String, acceptEnabled: Boolean = true, onAccept: () -> Unit, onDecline: () -> Unit) {
    NeoCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Note(detail)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OgPrimaryButton(text = accept, onClick = onAccept, enabled = acceptEnabled)
                TextButton(onClick = onDecline) { Text("Not now") }
            }
        }
    }
}

@Composable
private fun StartCard(state: OnlineSnapshot, actions: OnlineSessionActions) {
    var code by rememberSaveable { mutableStateOf("") }
    NeoCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            OgPrimaryButton(
                text = "Connect a Device",
                icon = Icons.Filled.SyncAlt,
                onClick = { actions.run { createSession(room = false) } },
                modifier = Modifier.fillMaxWidth().testTag("online_create_btn")
            )
            OgSecondaryButton(
                text = "Create an Online Room",
                icon = Icons.Filled.Hub,
                onClick = { actions.run { createSession(room = true) } },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = code,
                onValueChange = { code = it.take(12) },
                label = { Text("Code from the other device") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                trailingIcon = {
                    TextButton(enabled = code.isNotBlank(), onClick = { actions.run { joinWithCode(code) } }) { Text("Join") }
                },
                modifier = Modifier.fillMaxWidth().testTag("online_code_input")
            )
            state.contacts.forEach { contact ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(contact.name, style = MaterialTheme.typography.labelLarge)
                        Note(if (contact.online) "Saved device · online" else "Saved device · offline")
                    }
                    TextButton(enabled = contact.online, onClick = { actions.run { inviteContact(contact.id) } }) { Text("Invite") }
                    TextButton(onClick = { actions.run { removeContact(contact.id) } }) { Text("Remove") }
                }
            }
        }
    }
}

@Composable
private fun SessionCard(session: OnlineSessionSnapshot, webUrl: String?, actions: OnlineSessionActions, onCopyNotice: (String) -> Unit) {
    val context = LocalContext.current
    NeoCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            val invite = session.invite
            if (session.inviteOpen && invite != null) {
                val link = invite.toUri(webUrl)
                QrCodeView(payload = link, contentDescriptionText = "QR code to join this online session")
                Text(
                    text = if (session.isRoom) session.roomCode.orEmpty() else session.numericCode.orEmpty().chunked(4).joinToString(" "),
                    style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMono),
                    modifier = Modifier.testTag("online_session_code")
                )
                Note("Scan the code, open the link, or type the code on the other device.")
                OgSecondaryButton(
                    text = "Share Invitation Link",
                    onClick = {
                        val share = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, link)
                        share.clipData = ClipData.newPlainText("OG Share", link)
                        runCatching { context.startActivity(Intent.createChooser(share, null)) }
                            .onFailure { onCopyNotice("No app can share this link.") }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
            } else if (session.peers.isEmpty()) {
                Note(if (session.canManage) "The invitation has expired. Leave and create a new one." else "Waiting for other devices…")
            }
            session.pending.forEach { request ->
                NeoInsetPanel(modifier = Modifier.fillMaxWidth()) {
                    Text("${request.name} wants to join", style = MaterialTheme.typography.labelLarge)
                    Row {
                        TextButton(onClick = { actions.run { decide(request.deviceId, approved = true) } }) { Text("Approve") }
                        if (session.isRoom) {
                            TextButton(onClick = { actions.run { decide(request.deviceId, approved = true, viewOnly = true) } }) { Text("Receive only") }
                        }
                        TextButton(onClick = { actions.run { decide(request.deviceId, approved = false) } }) { Text("Decline") }
                    }
                }
            }
            TextButton(onClick = { actions.run { leave() } }, modifier = Modifier.testTag("online_leave_btn")) {
                Text(if (session.role == OnlineRole.HOST) "End session" else "Leave session")
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PeerCard(peer: OnlinePeerSnapshot, session: OnlineSessionSnapshot, catalog: OnlineCatalog?, actions: OnlineSessionActions) {
    val sendPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { actions.send(peer.id, it) }
    val sharePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { actions.share(peer.id, it) }
    val connected = peer.link == OnlineLinkState.CONNECTED
    NeoCard(modifier = Modifier.fillMaxWidth()) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(peer.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
                StatusBadge(
                    label = when {
                        connected && peer.route == OspTransportRoute.ENCRYPTED_RELAY -> "VIA ENCRYPTED RELAY"
                        connected -> "DIRECT"
                        peer.link == OnlineLinkState.FAILED -> "NOT CONNECTED"
                        peer.link == OnlineLinkState.WAITING -> "OFFLINE"
                        else -> "CONNECTING"
                    },
                    tone = if (connected) StatusTone.SUCCESS else StatusTone.WARNING
                )
            }
            if (!connected) peer.linkError?.let { Note("$it. Retrying while the session is open.") }
            if (connected && !peer.verified) {
                NeoInsetPanel(modifier = Modifier.fillMaxWidth()) {
                    Text("Does ${peer.name} show the same code?", style = MaterialTheme.typography.labelLarge)
                    Text(
                        text = peer.securityCode.orEmpty().chunked(3).joinToString(" "),
                        style = MaterialTheme.typography.headlineSmall.copy(fontFamily = JetBrainsMono),
                        modifier = Modifier.testTag("online_security_code")
                    )
                    Row {
                        TextButton(onClick = { actions.run { confirmSecurityCode(peer.id) } }) { Text("Codes match") }
                        TextButton(onClick = { actions.run { leave() } }) { Text("They differ") }
                    }
                }
            }
            if (peer.verified) {
                if (session.role != OnlineRole.VIEWER) {
                    OgPrimaryButton(
                        text = "Send Files",
                        enabled = connected,
                        onClick = { sendPicker.launch(arrayOf("*/*")) },
                        modifier = Modifier.fillMaxWidth().testTag("online_send_btn")
                    )
                }
                FlowRow {
                    if (peer.sharedFileCount > 0) {
                        TextButton(onClick = { actions.run { stopSharingFiles(peer.id) } }) { Text("Stop sharing ${peer.sharedFileCount} files") }
                    } else if (session.role != OnlineRole.VIEWER) {
                        TextButton(onClick = { sharePicker.launch(arrayOf("*/*")) }) { Text("Share for 10 min") }
                    }
                    TextButton(enabled = connected, onClick = { actions.browse(peer.id) }) { Text("Browse shared files") }
                    if (!peer.saved) TextButton(onClick = { actions.run { saveContact(peer.id) } }) { Text("Save device") }
                    if (session.role == OnlineRole.HOST && session.isRoom) {
                        TextButton(onClick = { actions.run { removePeer(peer.id) } }) { Text("Remove from room") }
                    }
                }
                catalog?.takeIf { it.expiresAtMs > System.currentTimeMillis() }?.files?.forEach { file ->
                    Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text("${file.name} · ${formatBytes(file.size)}", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        TextButton(enabled = connected, onClick = { actions.run { fetch(peer.id, listOf(file.id)) } }) { Text("Download") }
                    }
                }
            }
            peer.transfers.asReversed().forEach { TransferRow(peer.id, it, actions) }
        }
    }
}

@Composable
private fun TransferRow(peerId: String, transfer: OnlineTransferSnapshot, actions: OnlineSessionActions) {
    NeoInsetPanel(modifier = Modifier.fillMaxWidth()) {
        val name = transfer.fileNames.singleOrNull() ?: "${transfer.fileNames.size} files"
        Text("${if (transfer.sending) "Sending" else "Receiving"} $name", style = MaterialTheme.typography.labelLarge)
        Note(describe(transfer))
        if (!transfer.status.finished && transfer.status != OnlineTransferStatus.OFFERED && transfer.totalBytes > 0) {
            LinearProgressIndicator(
                progress = { transfer.doneBytes.toFloat() / transfer.totalBytes },
                modifier = Modifier.fillMaxWidth()
            )
        }
        if (transfer.status.finished) return@NeoInsetPanel
        Row {
            if (!transfer.sending && transfer.status == OnlineTransferStatus.OFFERED) {
                TextButton(onClick = { actions.run { accept(peerId, transfer.id) } }) { Text("Accept") }
                TextButton(onClick = { actions.run { reject(peerId, transfer.id) } }) { Text("Decline") }
            } else {
                if (transfer.pausedByMe) TextButton(onClick = { actions.run { resume(peerId, transfer.id) } }) { Text("Resume") }
                else TextButton(onClick = { actions.run { pause(peerId, transfer.id) } }) { Text("Pause") }
                TextButton(onClick = { actions.run { cancel(peerId, transfer.id) } }) { Text("Cancel") }
            }
        }
    }
}

internal fun describe(transfer: OnlineTransferSnapshot): String {
    val total = formatBytes(transfer.totalBytes)
    val progress = "${formatBytes(transfer.doneBytes)} of $total"
    return when (transfer.status) {
        OnlineTransferStatus.OFFERED -> if (transfer.sending) "$total · waiting for the other device" else total
        OnlineTransferStatus.ACTIVE -> listOfNotNull(
            progress,
            transfer.bytesPerSecond.takeIf { it > 0 }?.let { "${formatBytes(it.toLong())}/s" },
            transfer.etaSeconds?.let { if (it < 60) "$it s left" else "${(it + 59) / 60} min left" }
        ).joinToString(" · ")
        OnlineTransferStatus.PAUSED -> "$progress · " + if (transfer.pausedByMe) "paused" else "paused by the other device"
        OnlineTransferStatus.INTERRUPTED -> "$progress · connection lost, resumes by itself"
        OnlineTransferStatus.COMPLETED -> "$total · verified" +
            (if (transfer.averageBytesPerSecond > 0) " · ${formatBytes(transfer.averageBytesPerSecond.toLong())}/s average" else "") +
            when {
                transfer.sending -> ""
                transfer.savedTo.all { it.startsWith("content:") } -> " · saved to Downloads/OG Share"
                else -> " · saved to ${transfer.savedTo.first().substringBeforeLast('/')}"
            }
        OnlineTransferStatus.FAILED -> "Failed: ${transfer.error ?: "the transfer stopped"}"
        OnlineTransferStatus.CANCELLED -> "Cancelled"
        OnlineTransferStatus.REJECTED -> "Declined"
    }
}
