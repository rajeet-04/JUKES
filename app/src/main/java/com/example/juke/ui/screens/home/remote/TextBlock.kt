package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.UiNode
import com.example.juke.home.layout.parseAction

/**
 * `text_block`: an optional title over a body. `plain` (default) sits on the ambient field at the SectionHeader inset;
 * `glass` is inside BannerCard's chain. Title 2 lines in `title.lg` (`title.md` on glass, as BannerCard), body 6 lines.
 */
internal object TextBlock {
    val renderer = NodeRenderer { n ->
        val d = (n as UiNode.Leaf).data
        val body = d["body"] ?: return@NodeRenderer null
        val title = d["title"]
        val glass = n.style["surface"]?.takeIf { it.startsWith("glass") }
        val action = n.action?.let(::parseAction)
        val inner: @Composable () -> Unit = {
            Column(Modifier.padding(if (glass != null) 16.dp else 0.dp)) {
                if (title != null) Text(title, Modifier.semantics { heading() }, style = Tok.textStyle(n.style["text"], if (glass != null) "title.md" else "title.lg"), color = Tok.color(null, "on_surface"), maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(body, style = Tok.textStyle(null, "body"), color = Tok.color(null, "muted"), maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
        }
        val draw: @Composable () -> Unit = {
            if (glass != null) GlassCardRoot(glass, action, title ?: body, inner)
            else {
                val run = LocalCardActions.current
                val tap = if (action != null) Modifier.clickable(role = Role.Button, onClickLabel = title ?: body) { run(action) } else Modifier
                Column(Modifier.then(tap).padding(start = 24.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)) { inner() }
            }
        }
        draw
    }
}
