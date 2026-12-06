package com.example.juke.wrapped

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.juke.account.Account
import java.time.LocalDate

/**
 * The whole Wrapped feature's only public surface: a card for the Home list that opens the story.
 *
 * Renders nothing outside 5 to 31 December (local date) or when logged out, and makes no network call
 * until it is opened. To remove Wrapped, delete this package, `res/font/wrapped_archivo.ttf`, and the one
 * line in HomeScreen that calls this.
 */
/** Lets a Home banner (`juke://screen/spun`) open the story: bumped to ask the card to open. */
object SpunLauncher {
    internal val requests = kotlinx.coroutines.flow.MutableStateFlow(0)
    fun open() { requests.value++ }
}

@Composable
fun WrappedHomeCard(modifier: Modifier = Modifier) {
    val today = LocalDate.now()
    if (!WrappedWindow.isOpen(today)) return
    val email by Account.email.collectAsState()
    if (email == null) return
    var open by rememberSaveable { mutableStateOf(false) }
    val asked by SpunLauncher.requests.collectAsState()
    var answered by remember { mutableStateOf(asked) }
    LaunchedEffect(asked) { if (asked != answered) { answered = asked; open = true } }

    Backdrop(
        image = null, accent = W.Coral,
        modifier = modifier.fillMaxWidth().padding(horizontal = 16.dp).height(152.dp).clip(RoundedCornerShape(24.dp))
            .clickable(role = Role.Button, onClickLabel = "Open Spun") { open = true },
    ) {
        Column(Modifier.fillMaxSize().padding(20.dp)) {
            Txt("JUKES", 11.sp, weight = FontWeight.Bold, color = W.Muted, tracking = 0.12f)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.Bottom) {
                Txt("Spun", 52.sp, style = W.Wide, line = 0.9f)
                Txt(" '${today.year % 100}", 22.sp, style = W.Wide, color = W.Coral, line = 1.2f)
            }
            Spacer(Modifier.weight(1f))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Txt("Your ${today.year}, Spun. Here until 31 Dec.", 13.sp, color = W.Soft, modifier = Modifier.weight(1f))
                Pill("Open")
            }
        }
    }
    if (open && WrappedWindow.isOpen(LocalDate.now())) WrappedDialog(today.year, onClose = { open = false })
}
