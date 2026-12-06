package com.example.juke.ui.screens.home.remote

import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.juke.home.YtmMoods
import com.example.juke.home.layout.NodeRenderer
import com.example.juke.ui.screens.MoodChips
import com.example.juke.ui.screens.MoodChipsPlaceholder
import com.example.juke.wrapped.WrappedHomeCard

/** What the mood row needs from Home's state; HomeScreen provides it around the list. Null (not provided) draws nothing. */
internal class MoodChrome(val moods: List<YtmMoods.Mood>, val selected: String?, val onClick: (YtmMoods.Mood) -> Unit)

internal val LocalMoodChrome = staticCompositionLocalOf<MoodChrome?> { null }

/** `chips` (source `ytm_moods`) and `spun_card`: the app's own mood row and Wrapped card, placed by the layout. */
internal object Chrome {
    val chips = NodeRenderer {
        val draw: @Composable () -> Unit = {
            LocalMoodChrome.current?.let { c -> if (c.moods.isEmpty()) MoodChipsPlaceholder() else MoodChips(c.moods, c.selected, c.onClick) }
        }
        draw
    }

    val spun = NodeRenderer {
        val draw: @Composable () -> Unit = { WrappedHomeCard(Modifier.padding(top = 4.dp, bottom = 24.dp)) }
        draw
    }
}
