package com.example.juke.ui.components

import android.graphics.BitmapFactory
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.TextButton
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import com.example.juke.report.ReportImage
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.juke.report.BugReport
import com.example.juke.report.SupportReplies
import com.example.juke.utils.rememberJukeHaptics
import com.example.juke.viewmodels.MusicViewModel
import kotlinx.coroutines.launch

private enum class HelpTab(val label: String) { Request("Request"), Bug("Report a bug"), Answers("Answers") }

/**
 * Home > lightbulb: ask for a feature, report a bug, and read the answers, in one place. Requests and reports are
 * filed as GitHub issues by the Worker; an answer written for one comes back here, to this phone only.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HelpSheet(musicViewModel: MusicViewModel, onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberJukeHaptics()
    val unseenCount by SupportReplies.unseenCount.collectAsStateWithLifecycle()

    var tab by remember { mutableStateOf(if (SupportReplies.unseenReplies(context).isNotEmpty()) HelpTab.Answers else HelpTab.Request) }
    var requestText by remember { mutableStateOf("") }
    var bugText by remember { mutableStateOf("") }
    var withLogs by remember { mutableStateOf(true) }
    var sending by remember { mutableStateOf(false) }
    var requestImage by remember { mutableStateOf<ByteArray?>(null) }
    var bugImage by remember { mutableStateOf<ByteArray?>(null) }
    var pickingFor by remember { mutableStateOf(HelpTab.Request) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        val target = pickingFor
        scope.launch {
            val bytes = ReportImage.prepare(context, uri)
            if (bytes == null) Toast.makeText(context, "Couldn't use that image.", Toast.LENGTH_SHORT).show()
            else if (target == HelpTab.Request) requestImage = bytes else bugImage = bytes
        }
    }
    var entries by remember { mutableStateOf(SupportReplies.entries(context)) }
    // Which answers were new when the sheet opened, so they can be marked even after the tab clears the dot.
    var newIds by remember { mutableStateOf(SupportReplies.unseenReplies(context).map { it.id }.toSet()) }

    LaunchedEffect(Unit) {
        SupportReplies.refresh(context)
        newIds = newIds + SupportReplies.unseenReplies(context).map { it.id }
        entries = SupportReplies.entries(context)
    }
    LaunchedEffect(tab, entries) { if (tab == HelpTab.Answers) SupportReplies.markAllSeen(context) }

    fun send(text: String, kind: String) {
        sending = true
        scope.launch {
            val info = if (kind == "feature") {
                BugReport.appInfo(context, null, false).filterKeys { it in setOf("version", "device", "android") }
            } else {
                val track = musicViewModel.uiState.value.currentTrack
                BugReport.appInfo(context, track?.let { "${it.title} - ${it.artist}" }, musicViewModel.playbackManager.isPlayingFlow.value)
            }
            val issue = BugReport.send(context, text, info, includeLogs = kind != "feature" && withLogs, kind = kind,
                image = if (kind == "feature") requestImage else bugImage)
            sending = false
            if (issue != null) {
                Toast.makeText(context, "Thanks! Sent as #$issue. Answers appear under Answers.", Toast.LENGTH_LONG).show()
                if (kind == "feature") { requestText = ""; requestImage = null } else { bugText = ""; bugImage = null }
                entries = SupportReplies.entries(context)
                tab = HelpTab.Answers
            } else {
                Toast.makeText(context, "Couldn't send it. Check your connection and try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    GlassModalBottomSheet(
        onDismissRequest = { if (!sending) onDismiss() },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 24.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Text("Help & feedback", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HelpTab.entries.forEach { t ->
                    GlassFilterChip(
                        selected = tab == t,
                        onClick = { haptic.click(); tab = t },
                        label = { Text(if (t == HelpTab.Answers && unseenCount > 0) "Answers •$unseenCount" else t.label) }
                    )
                }
            }
            when (tab) {
                HelpTab.Request -> Form(
                    text = requestText, onText = { requestText = it.take(2000) }, sending = sending,
                    hint = "What would you like JUKES to do? You can ask a question too.",
                    note = "Also sent: app version, phone model and Android version. It is public on GitHub, so don't put anything private in it.",
                    image = requestImage,
                    onPick = { pickingFor = HelpTab.Request; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onClearImage = { requestImage = null },
                    onSend = { send(requestText, "feature") }
                )
                HelpTab.Bug -> Form(
                    text = bugText, onText = { bugText = it.take(2000) }, sending = sending,
                    hint = "What went wrong? What were you doing?",
                    note = "Also sent: app version, phone model, Android version, network type, the song playing and Jam status. It is public on GitHub, so don't put anything private in the description.",
                    image = bugImage,
                    onPick = { pickingFor = HelpTab.Bug; picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) },
                    onClearImage = { bugImage = null },
                    onSend = { send(bugText, "bug") }
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text("Include recent app logs", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "Helps find the cause. Tokens and emails are removed, and logs are kept private.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Switch(checked = withLogs, onCheckedChange = { withLogs = it }, enabled = !sending)
                    }
                }
                HelpTab.Answers -> Answers(entries, newIds)
            }
        }
    }
}

@Composable
private fun Form(
    text: String, onText: (String) -> Unit, sending: Boolean, hint: String, note: String,
    image: ByteArray?, onPick: () -> Unit, onClearImage: () -> Unit, onSend: () -> Unit,
    extra: @Composable () -> Unit = {}
) {
    OutlinedTextField(
        value = text, onValueChange = onText,
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        placeholder = { Text(hint) }, enabled = !sending
    )
    extra()
    if (image == null) {
        GlassFilterChip(selected = false, onClick = onPick, enabled = !sending, label = { Text("Add a screenshot") })
    } else {
        val thumb = remember(image) { BitmapFactory.decodeByteArray(image, 0, image.size)?.asImageBitmap() }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            thumb?.let { Image(it, "Attached screenshot", Modifier.size(72.dp).clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop) }
            TextButton(onClick = onClearImage, enabled = !sending) { Text("Remove") }
        }
    }
    Text("Screenshots stay private and are not posted on GitHub, but check that nothing personal is visible.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(note, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    GlassPillButton(
        text = if (sending) "Sending…" else "Send",
        enabled = text.isNotBlank() && !sending,
        modifier = Modifier.fillMaxWidth(),
        onClick = onSend
    )
}

@Composable
private fun Answers(entries: List<com.example.juke.report.HelpEntry>, newIds: Set<String>) {
    if (entries.isEmpty()) {
        Text(
            "Nothing yet. Ask a question or request a feature and the answer shows up here, only on this phone.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        return
    }
    entries.forEach { e ->
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            e.question?.takeIf { it.isNotBlank() }?.let {
                Text(it.take(300), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (e.reply != null) {
                if (e.id in newIds) Text("New", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.SemiBold)
                Text(e.reply, style = MaterialTheme.typography.bodyMedium)
            } else {
                Text("Waiting for an answer", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
