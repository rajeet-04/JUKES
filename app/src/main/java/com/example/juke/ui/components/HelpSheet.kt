package com.example.juke.ui.components

import android.widget.Toast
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
            val issue = BugReport.send(context, text, info, includeLogs = kind != "feature" && withLogs, kind = kind)
            sending = false
            if (issue != null) {
                Toast.makeText(context, "Thanks! Sent as #$issue. Answers appear under Answers.", Toast.LENGTH_LONG).show()
                if (kind == "feature") requestText = "" else bugText = ""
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
                    onSend = { send(requestText, "feature") }
                )
                HelpTab.Bug -> Form(
                    text = bugText, onText = { bugText = it.take(2000) }, sending = sending,
                    hint = "What went wrong? What were you doing?",
                    note = "Also sent: app version, phone model, Android version, network type, the song playing and Jam status. It is public on GitHub, so don't put anything private in the description.",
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
    text: String, onText: (String) -> Unit, sending: Boolean, hint: String, note: String, onSend: () -> Unit,
    extra: @Composable () -> Unit = {}
) {
    OutlinedTextField(
        value = text, onValueChange = onText,
        modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp),
        placeholder = { Text(hint) }, enabled = !sending
    )
    extra()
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
