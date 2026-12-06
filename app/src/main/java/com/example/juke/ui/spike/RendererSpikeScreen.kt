package com.example.juke.ui.spike

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.unit.dp
import com.example.juke.home.HomeSection
import com.example.juke.ui.components.GlassButton
import com.example.juke.ui.components.GlassTopAppBar
import com.example.juke.ui.icons.JukeIcons
import com.example.juke.ui.screens.home.kit.BannerCard
import com.example.juke.ui.screens.home.kit.CoverCard
import com.example.juke.ui.screens.home.kit.SectionHeader
import kotlinx.coroutines.channels.Channel
import androidx.compose.runtime.withFrameNanos

private const val TAG = "RendererSpike"
private const val ROUNDS = 10

@Composable
private fun NativeSample() {
    Column {
        SectionHeader(SpikeSample.SHELF_TITLE)
        LazyRow(contentPadding = PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            items(SpikeSample.tiles) { CoverCard(it.title, it.subtitle, it.image, "${it.title}, ${it.subtitle}") {} }
        }
        Spacer(Modifier.height(12.dp))
        BannerCard(HomeSection.Banner("spun", SpikeSample.HERO_TITLE, SpikeSample.HERO_BODY, SpikeSample.HERO_IMAGE, SpikeSample.HERO_BUTTON, "juke://screen/spun")) {}
    }
}

@Composable
private fun OwnSample() = Render(remember { decodeNode(SpikeSample.ownJson) })

private val candidates: List<Pair<String, @Composable () -> Unit>> = buildList {
    add("native" to { NativeSample() })
    add("own" to { OwnSample() })
    add("divkit" to { DivKitSample() })
}

/** Reports nanoTime from this composable's first composition to its first layout pass, then to its first draw (View children included). */
@Composable
private fun Measured(onLayout: (Long) -> Unit, onDraw: (Long) -> Unit, content: @Composable () -> Unit) {
    val t0 = remember { System.nanoTime() }
    val done = remember { BooleanArray(2) }
    Box(
        Modifier
            .onGloballyPositioned { if (!done[0]) { done[0] = true; onLayout(System.nanoTime() - t0) } }
            .drawWithContent { drawContent(); if (!done[1]) { done[1] = true; onDraw(System.nanoTime() - t0) } }
    ) { content() }
}

private val lay = mutableListOf<MutableList<Long>>()
private var lastLayout = 0L

private fun median(v: List<Long>) = v.sorted()[v.size / 2] / 1e6

@Composable
fun RendererSpikeScreen(onNavigateBack: () -> Unit) {
    var running by remember { mutableStateOf(true) }
    var cur by remember { mutableIntStateOf(-1) }
    var mount by remember { mutableIntStateOf(0) }
    val signal = remember { Channel<Long>(Channel.CONFLATED) }
    LaunchedEffect(running) {
        if (!running) return@LaunchedEffect
        val ms = candidates.map { mutableListOf<Long>() }
        lay.clear(); repeat(candidates.size) { lay += mutableListOf<Long>() }
        var d = 0L
        repeat(20) { val t = System.nanoTime(); decodeNode(SpikeSample.ownJson); d = d + (System.nanoTime() - t) }
        Log.i(TAG, "own decode avg(20)=%.2fms".format(d / 20 / 1e6))
        repeat(ROUNDS) { round ->
            // Rotate who goes first each round so no candidate always follows the same one.
            candidates.indices.map { (it + round) % candidates.size }.forEach { c ->
                mount++; cur = c
                ms[c] += signal.receive()
                lay[c] += lastLayout
                cur = -1
                withFrameNanos { }
            }
        }
        candidates.forEachIndexed { i, (name, _) ->
            Log.i(TAG, "$name draw median=%.1fms first=%.1fms | layout median=%.1fms first=%.1fms | draw all=%s".format(median(ms[i]), ms[i][0] / 1e6, median(lay[i]), lay[i][0] / 1e6, ms[i].map { "%.1f".format(it / 1e6) }))
        }
        running = false
    }
    Column(Modifier.fillMaxSize()) {
        GlassTopAppBar(
            title = { Text("Renderer spike") },
            navigationIcon = { IconButton(onClick = onNavigateBack) { Icon(JukeIcons.Back, "Back", tint = MaterialTheme.colorScheme.onSurface) } }
        )
        if (running) {
            Text("Measuring…", Modifier.padding(16.dp))
            if (cur >= 0) key(mount) { Measured({ lastLayout = it }, { signal.trySend(it) }, candidates[cur].second) }
        } else {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 120.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                candidates.forEach { (name, content) ->
                    Text(name, Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                    content()
                }
                Text("own: JSON-only card from primitives", Modifier.padding(start = 24.dp, top = 8.dp), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                Box(Modifier.padding(horizontal = 16.dp)) { Render(remember { decodeNode(SpikeSample.primitiveJson) }) }
                GlassButton(onClick = { running = true }, Modifier.padding(horizontal = 16.dp)) { Text("Measure again") }
            }
        }
    }
}
