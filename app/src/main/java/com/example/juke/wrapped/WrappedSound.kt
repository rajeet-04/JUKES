package com.example.juke.wrapped

import android.content.Context
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.net.Uri
import android.util.Log
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import com.example.juke.database.MusicDatabase
import com.example.juke.models.SpotifyTrack
import com.example.juke.network.AlexaBackendApi
import com.example.juke.network.SpotifyApi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/*
 * Background music for the story. It has its own small player, never the app's queue or PlaybackService, so
 * nothing played here is counted as listening (it would otherwise feed next year's Wrapped).
 */

/** 30 s of a song: a downloaded or cached copy, or the backend's audio, cut a third of the way in. */
internal data class Clip(val uri: String, val startMs: Long, val endMs: Long, val headers: Map<String, String> = emptyMap())

internal object WrappedAudio {
    private val found = ConcurrentHashMap<SongRef, Clip>()
    private val missing = ConcurrentHashMap.newKeySet<SongRef>()

    /**
     * The clip for [song], or null when neither this phone nor the backend has it. Kept for the process.
     * The same sources the app plays from: the song's Spotify entry (in the market chosen in Settings) for the
     * exact title, artists and length, then the JUKES backend's YouTube audio for it.
     */
    suspend fun clipFor(context: Context, song: SongRef): Clip? {
        found[song]?.let { return it }
        if (song in missing) return null
        return try {
            (local(context, song) ?: backend(song)).also { if (it != null) found[song] = it else missing += song }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null // a network failure is not a miss: the next open tries again
        }
    }

    /** The user's own copy first: the exact version they played, and no network. Read only. */
    private suspend fun local(context: Context, song: SongRef): Clip? = withContext(Dispatchers.IO) {
        MusicDatabase.getDatabase(context).trackDao().searchTracksLight(song.title, 25)
            .filter { e -> (song.spotifyId != null && e.spotifyId == song.spotifyId) || sameSong(e.title, e.artist, song) }
            .firstNotNullOfOrNull { e ->
                val path = e.localUri ?: return@firstNotNullOfOrNull null
                val uri = when {
                    path.startsWith("content://") -> path
                    path.startsWith("/") && File(path).isFile -> Uri.fromFile(File(path)).toString()
                    else -> return@firstNotNullOfOrNull null
                }
                val start = clipStartMs(e.durationSec)
                Clip(uri, start, start + 30_000)
            }
    }

    /** The song on Spotify, by id or else by search, in the app's market; null when Spotify has no such song. */
    private suspend fun spotify(song: SongRef): SpotifyTrack? {
        song.spotifyId?.let { id -> SpotifyApi.getTracks(listOf(id)).firstOrNull { it.id == id }?.let { return it } }
        val main = song.artist.substringBefore(',').trim()
        return SpotifyApi.search("${song.title} $main", listOf("track")).tracks?.items.orEmpty()
            .firstOrNull { sameSong(it.name, it.artists.joinToString(", ") { a -> a.name }, song) }
    }

    /** The backend's audio for the song (a finished file, not the live stream, so the clip can start mid-song). */
    private suspend fun backend(song: SongRef): Clip? {
        if (!AlexaBackendApi.isConfigured) return null
        val track = spotify(song)
        val title = track?.name ?: song.title
        val artist = track?.artists?.joinToString(", ") { it.name } ?: song.artist
        val seconds = track?.durationMs?.div(1000)
        // live = false: no "preparing" banner in the app's player, and the server answers with the whole file.
        val req = AlexaBackendApi.getDownloadRequest(title, artist, seconds, live = false)
        // Without a length from Spotify the cut point is a guess that fits any song over a minute.
        val start = seconds?.let(::clipStartMs) ?: 30_000L
        return Clip(req.url, start, start + 30_000, req.headers)
    }
}

private const val TAG = "WrappedSound"
private const val PREFS = "wrapped"
private const val MUTED = "music_muted"

internal fun loadMuted(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(MUTED, false)
internal fun saveMuted(context: Context, muted: Boolean) =
    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(MUTED, muted).apply()

/** One of the two players: while one plays, the other holds the next song, already buffered. */
private class Deck(val player: ExoPlayer) {
    val volume = Animatable(0f)
    var clip: Clip? = null

    fun load(context: Context, c: Clip) {
        val item = MediaItem.Builder().setUri(c.uri).setClippingConfiguration(
            MediaItem.ClippingConfiguration.Builder().setStartPositionMs(c.startMs).setEndPositionMs(c.endMs).build()
        ).build()
        val http = DefaultHttpDataSource.Factory().setDefaultRequestProperties(c.headers)
        player.setMediaSource(DefaultMediaSourceFactory(DefaultDataSource.Factory(context, http)).createMediaSource(item))
        player.prepare() // buffers while paused, so it starts at once when its card comes
        clip = c
    }
}

/**
 * Plays [soundPlan]'s song for the card at [page], crossfading when it changes. The next new song is loaded on the
 * other player while this one plays, so the change is immediate. Takes transient audio focus, so the app's own
 * player pauses and resumes after Wrapped. Silent while [muted], while the app is in the background, and in calls.
 */
@Composable
internal fun Soundtrack(r: WrappedReport, page: Int, muted: Boolean, chosen: SongRef? = null) {
    val context = LocalContext.current.applicationContext
    val plan = remember(r) { soundPlan(r) }
    val clips = remember(r) { mutableStateMapOf<SongRef, Clip>() }
    LaunchedEffect(r) {
        soundtrack(r).forEach { song -> launch { WrappedAudio.clipFor(context, song)?.let { clips[song] = it } } }
    }
    // The genres' own songs, for tapping: looked up from the card before the genres card, not at every open.
    val soundAt = remember(r) { cardsFor(r).indexOf(Card.Sound) }
    val nearGenres = soundAt >= 0 && page >= soundAt - 1
    LaunchedEffect(nearGenres) {
        if (nearGenres) r.topGenres.mapNotNull { it.song }.distinct().filter { it !in clips }
            .forEach { song -> launch { WrappedAudio.clipFor(context, song)?.let { clips[song] = it } } }
    }
    LaunchedEffect(chosen) {
        chosen?.takeIf { it !in clips }?.let { song -> WrappedAudio.clipFor(context, song)?.let { clips[song] = it } }
    }

    val owner = LocalLifecycleOwner.current
    val lifecycle by owner.lifecycle.currentStateFlow.collectAsState()
    val audible = !muted && lifecycle.isAtLeast(Lifecycle.State.STARTED)
    var interrupted by remember { mutableStateOf(false) }
    LaunchedEffect(audible) { interrupted = false }

    val decks = remember {
        List(2) {
            Deck(ExoPlayer.Builder(context).build().apply {
                // Focus is handled below (transient), not by ExoPlayer, which would take it for good.
                setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(), false)
                repeatMode = Player.REPEAT_MODE_ONE
                volume = 0f
                addListener(object : Player.Listener {
                    override fun onPlayerError(error: PlaybackException) { Log.w(TAG, "clip failed: ${error.errorCodeName}") }
                })
            })
        }
    }
    val focus = remember { Focus(context) { lost -> interrupted = lost } }
    DisposableEffect(Unit) { onDispose { decks.forEach { it.player.release() }; focus.abandon() } }
    decks.forEach { d -> LaunchedEffect(d) { snapshotFlow { d.volume.value }.collect { d.player.volume = it } } }
    // Going to the background pauses Compose's frame clock, so the effect below never sees the app stop and the music
    // would play on. Pause straight from the lifecycle instead. Focus stays held, so the app's own player doesn't
    // start up in the background either; [stops] restarts the effect (and the fade-in) when the app comes back.
    var stops by remember { mutableIntStateOf(0) }
    DisposableEffect(owner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) { decks.forEach { it.player.pause() }; stops++ }
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }

    val i = page.coerceIn(0, (plan.size - 1).coerceAtLeast(0))
    val song = chosen ?: plan.getOrNull(i)
    val clip = song?.let { clips[it] }
    val next = plan.drop(i + 1).firstOrNull { it != null && it != song }?.let { clips[it] }
    LaunchedEffect(clip, next, audible, interrupted, stops) {
        if (!audible) {
            coroutineScope { decks.forEach { d -> launch { d.volume.animateTo(0f, tween(300)); d.player.pause() } } }
            focus.abandon()
            return@LaunchedEffect
        }
        if (interrupted) { decks.forEach { it.player.pause(); it.volume.snapTo(0f) }; return@LaunchedEffect }
        // This card's song, or (not found yet) whatever is audible now, so it runs on.
        val on = decks.firstOrNull { clip != null && it.clip == clip }
            ?: clip?.let { c -> (decks.firstOrNull { !it.player.isPlaying } ?: decks.minBy { it.volume.value }).also { it.load(context, c) } }
            ?: decks.firstOrNull { it.player.isPlaying }
            ?: return@LaunchedEffect
        if (!focus.request()) return@LaunchedEffect
        if (!on.player.isPlaying) {
            Log.d(TAG, "playing '${song?.title}' from ${on.clip?.uri?.substringBefore(':')}")
            on.volume.snapTo(0f) // fade in, also when coming back from the background
        }
        on.player.play()
        coroutineScope {
            decks.filter { it !== on }.forEach { d -> launch { d.volume.animateTo(0f, tween(700)); d.player.pause() } }
            on.volume.animateTo(1f, tween(700))
        }
        // Ready the next new song on the other player, buffered and paused.
        val spare = decks.first { it !== on }
        if (next != null && spare.clip != next) spare.load(context, next)
    }
}

/** Transient focus: the app's player pauses for Wrapped and resumes when it is abandoned. */
private class Focus(context: Context, private val onChange: (lost: Boolean) -> Unit) {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var held = false
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT)
        .setAudioAttributes(
            android.media.AudioAttributes.Builder()
                .setUsage(android.media.AudioAttributes.USAGE_MEDIA)
                .setContentType(android.media.AudioAttributes.CONTENT_TYPE_MUSIC).build()
        )
        .setOnAudioFocusChangeListener { change ->
            if (change == AudioManager.AUDIOFOCUS_LOSS) held = false // someone else took it for good
            onChange(change < 0) // losses are negative, a gain is positive
        }
        .build()

    fun request(): Boolean {
        if (!held) held = audio.requestAudioFocus(request) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return held
    }

    fun abandon() {
        if (held) audio.abandonAudioFocusRequest(request)
        held = false
    }
}
