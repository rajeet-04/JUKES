import com.example.juke.services.MpvPlayer
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CopyOnWriteArrayList
import org.junit.Assume.assumeTrue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** The real libmpv with no sound card (ao=null), on generated tones. Skipped where libmpv is not installed. */
class MpvPlayerTest {
    private val players = ArrayList<MpvPlayer>()
    private fun player(options: Map<String, String> = mapOf("ao" to "null")): MpvPlayer {
        assumeTrue("libmpv is not installed", MpvPlayer.isAvailable)
        return MpvPlayer(options).also { players += it }
    }
    @AfterTest fun close() = players.forEach { it.close() }

    private class Seen : MpvPlayer.Events {
        @Volatile var durMs = 0L
        @Volatile var posMs = -1L
        @Volatile var playing = false
        val ended = CopyOnWriteArrayList<Unit>()
        val errors = CopyOnWriteArrayList<String>()
        override fun ready(durMs: Long) { this.durMs = durMs }
        override fun progress(posMs: Long, bufferedUntilMs: Long, playing: Boolean) { this.posMs = posMs; this.playing = playing }
        override fun ended() { ended += Unit }
        override fun failed(message: String) { errors += message }
    }

    private fun tone(hz: Int, seconds: Int): String {
        val rate = 44_100
        val data = ByteBuffer.allocate(seconds * rate * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until seconds * rate) { val s = (sin(2 * PI * hz * i / rate) * 8000).toInt().toShort(); data.putShort(s); data.putShort(s) }
        val head = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        head.put("RIFF".toByteArray()).putInt(36 + data.capacity()).put("WAVEfmt ".toByteArray()).putInt(16)
            .putShort(1).putShort(2).putInt(rate).putInt(rate * 4).putShort(4).putShort(16).put("data".toByteArray()).putInt(data.capacity())
        val f = File.createTempFile("tone$hz-", ".wav").apply { deleteOnExit(); writeBytes(head.array() + data.array()) }
        return f.absolutePath
    }

    private fun waitFor(what: String, ms: Long = 5000, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!ok()) { assertTrue(System.currentTimeMillis() < end, "timed out waiting for $what"); Thread.sleep(20) }
    }

    @Test fun playsFromTheStartPositionAndPauses() {
        val p = player(); val seen = Seen()
        p.load(tone(440, 20), 5_000, true, seen)
        waitFor("playback") { seen.playing && seen.posMs > 5_500 }
        assertEquals(20_000, seen.durMs)
        p.pause(); waitFor("pause") { !seen.playing }
        val held = seen.posMs; Thread.sleep(500)
        assertTrue(abs(seen.posMs - held) < 60, "moved while paused: $held -> ${seen.posMs}")
        p.setSpeed(1.5f); Thread.sleep(500)
        assertTrue(!seen.playing, "a speed change started playback")
    }

    /** Jam seeks right after it loads, before the file is open. */
    @Test fun aSeekDuringLoadingIsNotLost() {
        val p = player(); val seen = Seen()
        p.load(tone(440, 20), 0, true, seen)
        p.seek(12_000)
        waitFor("the seek") { seen.posMs > 12_000 }
    }

    @Test fun reportsTheEndOnce() {
        val p = player(); val seen = Seen()
        p.load(tone(440, 1), 0, true, seen)
        waitFor("end") { seen.ended.isNotEmpty() }
        Thread.sleep(300)
        assertEquals(1, seen.ended.size)
    }

    @Test fun aReplacedSongReportsNothingMore() {
        val p = player(); val first = Seen(); val second = Seen()
        p.load(tone(440, 20), 0, true, first)
        p.load(tone(880, 20), 0, true, second)
        waitFor("second song") { second.posMs > 300 }
        assertTrue(first.ended.isEmpty() && first.errors.isEmpty(), "old song reported ${first.ended.size} ends, ${first.errors}")
    }

    @Test fun reportsAnUnplayableFile() {
        val p = player(); val seen = Seen()
        p.load("/nonexistent.m4a", 0, true, seen)
        waitFor("error") { seen.errors.isNotEmpty() }
    }

    @Test fun measuresBassAndTreble() {
        val p = player()
        var bass = 0f; var treble = 0f
        p.onLevels = { l -> bass = l.bass; treble = l.treble }
        p.load(tone(80, 20), 0, true, Seen())
        waitFor("bass") { bass > 0.3f && bass > treble * 3 }
        p.load(tone(8000, 20), 0, true, Seen())
        waitFor("treble") { treble > 0.3f && treble > bass * 3 }
    }

    @Test fun bassBoostRaisesTheBassWithoutMovingThePosition() {
        val p = player(); val seen = Seen()
        var bass = 0f
        p.onLevels = { l -> bass = l.bass }
        p.load(tone(64, 30), 0, true, seen)
        waitFor("playback") { seen.posMs > 1_000 && bass > 0f }
        val flat = bass; val before = seen.posMs
        p.setEffects(boostDb = 0.0, bassDb = 6.0)
        waitFor("louder bass") { bass > flat * 1.15f }
        assertTrue(seen.posMs >= before, "position jumped back: $before -> ${seen.posMs}")
    }

    /** The volume slider is linear in amplitude, as it was with JavaFX (mpv's own scale is cubic). */
    @Test fun halfVolumeIsHalfTheAmplitude() {
        fun rms(volume: Float): Double {
            val out = File.createTempFile("out", ".wav").apply { deleteOnExit() }
            val p = player(mapOf("ao" to "pcm", "ao-pcm-file" to out.absolutePath, "audio-format" to "s16")); val seen = Seen()
            p.setVolume(volume)
            p.load(tone(440, 1), 0, true, seen)
            waitFor("end") { seen.ended.isNotEmpty() }
            p.close()
            val b = ByteBuffer.wrap(out.readBytes()).order(ByteOrder.LITTLE_ENDIAN).apply { position(100) }.asShortBuffer()
            var sum = 0.0; var n = 0
            while (b.hasRemaining()) { val v = b.get().toDouble(); sum += v * v; n++ }
            return sqrt(sum / n)
        }
        val ratio = rms(0.5f) / rms(1f)
        assertTrue(ratio in 0.45..0.55, "half volume gave $ratio of full")
    }
}
