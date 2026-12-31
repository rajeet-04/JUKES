package com.example.juke.services

import android.util.Log
import com.example.juke.ambient.Levels
import com.example.juke.ambient.levelsFromRms
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import com.sun.jna.Pointer
import java.io.File
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.cbrt

/**
 * One libmpv instance. Every mpv call and every callback happens on its own thread, so callers can use
 * it from anywhere and [post] a block to run in order with playback events.
 */
class MpvPlayer(options: Map<String, String> = emptyMap()) : AutoCloseable {
    /** What one [load] reports. A later load or [stop] drops it, so a replaced song never calls back. */
    interface Events {
        fun ready(durMs: Long)
        fun progress(posMs: Long, bufferedUntilMs: Long, playing: Boolean)
        fun ended()
        fun failed(message: String)
    }

    /** Bass / treble / energy of what is playing, read only while [levelsWanted] says so. */
    @Volatile var onLevels: ((Levels) -> Unit)? = null
    @Volatile var levelsWanted: () -> Boolean = { true }

    private val mpv = lib
    private val handle: Pointer = create(options)
    private val tasks = ConcurrentLinkedQueue<() -> Unit>()
    @Volatile private var closed = false

    // Owned by the player thread.
    private var events: Events? = null
    private var entry = -1L
    private var started = -1L
    private var loaded = false
    private var pendingSeek: Long? = null
    private var boostDb = 0.0
    private var bassDb = 0.0
    private var chain = ""

    private val thread = Thread(::loop, "mpv").apply { isDaemon = true; start() }

    fun post(block: () -> Unit) {
        if (closed) return
        tasks += block
        mpv.mpv_wakeup(handle)
    }

    fun load(uri: String, startMs: Long, play: Boolean, listener: Events) = post {
        events = listener
        loaded = false
        pendingSeek = null
        applyChain()
        set("start", if (startMs > 0) (startMs / 1000.0).toString() else "none")
        set("pause", if (play) "no" else "yes")
        command("loadfile", uri, "replace")
        entry = get("playlist/0/id")?.toLongOrNull() ?: -1L
    }

    fun stop() = post { events = null; loaded = false; command("stop") }
    fun play() = post { set("pause", "no") }
    fun pause() = post { set("pause", "yes") }
    fun seek(ms: Long) = post { if (loaded) seekNow(ms) else pendingSeek = ms }
    fun setSpeed(speed: Float) = post { set("speed", speed.toString()) }
    /** [volume] is linear amplitude, 0..1. mpv's own scale is cubic. */
    fun setVolume(volume: Float) = post { set("volume", (100 * cbrt(volume.coerceIn(0f, 1f).toDouble())).toString()) }

    /** Booster lifts everything by [boostDb]; bass lifts 32, 64 and 125 Hz by up to [bassDb]. */
    fun setEffects(boostDb: Double, bassDb: Double) = post {
        this.boostDb = boostDb
        this.bassDb = bassDb
        if (!loaded) return@post applyChain()
        // Changed in place: rebuilding the chain mid-song would hiccup on every step of a slider drag.
        BASS_BANDS.forEachIndexed { i, _ -> command("af-command", "bass$i", "g", bandGain(i).toString()) }
        command("af-command", "boost", "volume", "${boostDb}dB")
    }

    override fun close() {
        if (closed) return
        closed = true
        mpv.mpv_wakeup(handle)
        thread.join(3000)
    }

    // ---- player thread --------------------------------------------------------------------------
    private fun seekNow(ms: Long) = command("seek", (ms / 1000.0).toString(), "absolute+exact")

    private fun bandGain(i: Int) = bassDb * (1 - i / 3.0)

    private fun applyChain() {
        val bands = BASS_BANDS.mapIndexed { i, hz -> "@bass$i:lavfi=[equalizer=f=$hz:t=o:w=1:g=${bandGain(i)}]" }
        val next = (listOf("lavfi=[aformat=sample_fmts=flt:channel_layouts=stereo]") + bands + "@boost:lavfi=[volume=volume=${boostDb}dB]" + METER).joinToString(",")
        if (next != chain) { chain = next; set("af", next) }
    }

    private fun loop() {
        while (!closed) {
            try {
                while (true) (tasks.poll() ?: break)()
                var event = mpv.mpv_wait_event(handle, 0.03)
                while (event.getInt(0) != EVENT_NONE) { handle(event); event = mpv.mpv_wait_event(handle, 0.0) }
                poll()
            } catch (t: Throwable) {
                Log.e(TAG, "player task failed", t)
            }
        }
        mpv.mpv_terminate_destroy(handle)
    }

    private fun handle(event: Pointer) {
        val data = event.getPointer(16)
        when (event.getInt(0)) {
            EVENT_START_FILE -> started = data.getLong(0)
            EVENT_FILE_LOADED -> if (started == entry) {
                loaded = true
                pendingSeek?.let { pendingSeek = null; seekNow(it) }
                events?.ready(ms("duration"))
            }
            EVENT_END_FILE -> {
                if (data.getLong(8) != entry) return
                val listener = events ?: return
                when (data.getInt(0)) {
                    END_EOF -> { events = null; loaded = false; listener.ended() }
                    END_ERROR -> { events = null; loaded = false; listener.failed(mpv.mpv_error_string(data.getInt(4))) }
                }
            }
        }
    }

    private var lastPoll = 0L
    private fun poll() {
        val listener = events ?: return
        val now = System.currentTimeMillis()
        if (!loaded || now - lastPoll < 30) return
        lastPoll = now
        if (get("time-pos") == null) return
        val playing = get("pause") == "no"
        listener.progress(ms("time-pos"), ms("demuxer-cache-time"), playing)
        val sink = onLevels ?: return
        if (!playing || !levelsWanted()) return
        val full = level(3) ?: return
        sink(levelsFromRms(full, level(4) ?: return, level(5) ?: return))
    }

    private fun level(channel: Int): Float? {
        val s = get("af-metadata/lv/by-key/lavfi.astats.$channel.RMS_level") ?: return null
        return s.toFloatOrNull() ?: if ("inf" in s) -120f else null
    }

    private fun ms(name: String): Long = ((get(name)?.toDoubleOrNull() ?: 0.0) * 1000).toLong()

    private fun get(name: String): String? {
        val p = mpv.mpv_get_property_string(handle, name) ?: return null
        return p.getString(0, "UTF-8").also { mpv.mpv_free(p) }
    }

    private fun set(name: String, value: String) {
        val r = mpv.mpv_set_property_string(handle, name, value)
        if (r < 0) Log.w(TAG, "set $name=$value: ${mpv.mpv_error_string(r)}")
    }

    private fun command(vararg args: String) {
        val r = mpv.mpv_command(handle, arrayOf(*args, null))
        if (r < 0) Log.w(TAG, "${args.joinToString(" ")}: ${mpv.mpv_error_string(r)}")
    }

    private fun create(options: Map<String, String>): Pointer {
        val h = mpv.mpv_create() ?: error("mpv_create failed")
        val defaults = mapOf("vid" to "no", "audio-display" to "no", "ytdl" to "no", "idle" to "yes",
            "input-media-keys" to "no", "audio-client-name" to "JUKE")
        (defaults + options).forEach { (k, v) -> mpv.mpv_set_option_string(h, k, v) }
        val r = mpv.mpv_initialize(h)
        check(r >= 0) { "mpv_initialize: ${mpv.mpv_error_string(r)}" }
        return h
    }

    private interface Mpv : Library {
        fun mpv_create(): Pointer?
        fun mpv_initialize(h: Pointer): Int
        fun mpv_terminate_destroy(h: Pointer)
        fun mpv_set_option_string(h: Pointer, name: String, value: String): Int
        fun mpv_set_property_string(h: Pointer, name: String, value: String): Int
        fun mpv_get_property_string(h: Pointer, name: String): Pointer?
        fun mpv_free(p: Pointer)
        fun mpv_command(h: Pointer, args: Array<String?>): Int
        fun mpv_wait_event(h: Pointer, timeout: Double): Pointer
        fun mpv_wakeup(h: Pointer)
        fun mpv_error_string(error: Int): String
    }

    private interface CLib : Library { fun setlocale(category: Int, locale: String): String? }

    companion object {
        private const val TAG = "Mpv"
        private const val EVENT_NONE = 0
        private const val EVENT_START_FILE = 6
        private const val EVENT_END_FILE = 7
        private const val EVENT_FILE_LOADED = 8
        private const val END_EOF = 0
        private const val END_ERROR = 4
        private val BASS_BANDS = listOf(32, 64, 125)

        /**
         * Measures without changing the sound: copies of the signal (mono, lows, highs) are appended as
         * extra channels, astats reads them, and only the original two channels go on to the speaker.
         * The filters match the one-pole ones Android uses in LevelAnalyzer.
         */
        private const val METER = "@lv:lavfi=[asplit=4[out][f][l][h];[f]pan=mono|c0=0.5*c0+0.5*c1[f1];" +
            "[l]pan=mono|c0=0.5*c0+0.5*c1,lowpass=f=150:p=1[l1];[h]pan=mono|c0=0.5*c0+0.5*c1,highpass=f=2500:p=1[h1];" +
            "[out][f1][l1][h1]amerge=inputs=4,astats=metadata=1:reset=1,pan=stereo|c0=c0|c1=c1]"

        private val lib: Mpv by lazy {
            // mpv refuses to start unless LC_NUMERIC is "C", and AWT sets the user's locale.
            if (!Platform.isWindows()) Native.load("c", CLib::class.java).setlocale(if (Platform.isMac()) 4 else 1, "C")
            val names = when {
                Platform.isMac() -> listOf("libmpv.2.dylib", "/opt/homebrew/lib/libmpv.2.dylib", "/usr/local/lib/libmpv.2.dylib")
                Platform.isWindows() -> listOf("libmpv-2", "mpv-2")
                // distros ship only the versioned name; the bare one needs the -dev package
                else -> listOf("mpv", "libmpv.so.2", "libmpv.so.1")
            }
            // a copy shipped inside the app wins over whatever the system has
            val bundled = System.getProperty("compose.application.resources.dir")?.let { dir ->
                names.filter { !File(it).isAbsolute }.map { File(dir, if (Platform.isWindows()) "$it.dll" else it) }.filter { it.isFile }.map { it.absolutePath }
            }.orEmpty()
            var failure: Throwable? = null
            for (name in bundled + names) {
                try { return@lazy Native.load(name, Mpv::class.java, mapOf(Library.OPTION_STRING_ENCODING to "UTF-8")) }
                catch (e: UnsatisfiedLinkError) { failure = e }
            }
            throw UnsatisfiedLinkError("libmpv not found (install mpv / libmpv2): ${failure?.message}")
        }

        val isAvailable: Boolean get() = runCatching { lib }.isSuccess
    }
}
