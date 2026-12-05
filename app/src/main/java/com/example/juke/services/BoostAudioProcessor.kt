package com.example.juke.services

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.util.UnstableApi
import com.example.juke.audio.LoudnessMeter
import com.example.juke.audio.LoudnessResult
import com.example.juke.audio.TrackRef
import java.nio.ByteBuffer
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh
import kotlin.math.withSign

/**
 * Volume + bass boost applied to the PCM inside ExoPlayer's own audio sink, so it works on every
 * device. The platform LoudnessEnhancer/BassBoost effects attach fine on some phones (iQOO/vivo)
 * but the vendor audio stack ignores them, which is why the boost was inaudible.
 *
 * gain: linear PCM gain with a soft knee (no harsh clipping). bass: low-shelf biquad at 120 Hz.
 * normalize: one static gain per track from its measured loudness ([gainProvider]), switched exactly
 * at the track boundary (Media3 flushes the processors with the new period) and never moved
 * mid-song, so the song's own loud and quiet parts are left alone. While it is on, the track is also
 * measured (BS.1770) and the result handed to [onMeasured] after a (nearly) full play.
 * evenOut: the old slow AGC ("night mode"): steers short-term RMS toward a fixed level, which
 * flattens dynamics on purpose; gain is capped and frozen on near-silence.
 */
@UnstableApi
class BoostAudioProcessor : BaseAudioProcessor() {

    @Volatile private var gainDb = 0f
    @Volatile private var bassDb = 0f
    @Volatile private var stable = false
    @Volatile private var normalize = false
    private var rmsPow = 0f
    @Volatile private var agcGain = 1f

    // Per-channel biquad state: x1, x2, y1, y2
    private var state = FloatArray(0)
    private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
    private var coefBassDb = Float.NaN
    private var sampleRate = 44100
    private var passThrough = ByteArray(0)
    private var frame = FloatArray(2)

    fun configure(enabled: Boolean, gainDb: Float, bassDb: Float, normalize: Boolean = false, evenOut: Boolean = false) {
        this.stable = evenOut
        this.gainDb = if (enabled) gainDb else 0f
        this.bassDb = if (enabled) bassDb else 0f
        if (normalize != this.normalize) {
            this.normalize = normalize
            refreshTrackGain()
        }
    }

    // ---- Per-track normalization ----

    /** Static normalization gain (dB) for a track; called on the audio thread, must not block. */
    @Volatile var gainProvider: ((TrackRef) -> Float)? = null
    /** A finished measurement; called on the audio thread, hand off before doing any I/O. */
    @Volatile var onMeasured: ((TrackRef, LoudnessResult) -> Unit)? = null

    private val trackLock = Any()
    private var trackId: String? = null
    private var trackRef: TrackRef? = null
    private var trackDurationSec = 0f
    private var meter: LoudnessMeter? = null
    @Volatile private var trackGainTarget = 1f
    private var trackGain = 1f

    /** Applied normalization gain for the current track, in dB (for display). */
    val currentTrackGainDb: Float get() = (20.0 * kotlin.math.log10(trackGainTarget.toDouble())).toFloat()

    /** Re-read the current track's gain (level or target changed) and glide to it over ~300 ms. */
    fun refreshTrackGain() {
        trackGainTarget = targetFor(synchronized(trackLock) { trackRef })
    }

    /** Playback ended with no next track: keep the measurement of the one that just finished. */
    fun finishTrack() = synchronized(trackLock) {
        finishMeasurement()
        trackId = null
        trackRef = null
    }

    private fun targetFor(ref: TrackRef?): Float {
        if (!normalize || ref == null) return 1f
        val db = gainProvider?.invoke(ref) ?: 0f
        return 10.0.pow(db / 20.0).toFloat()
    }

    private fun finishMeasurement() {
        val m = meter ?: return
        meter = null
        val id = trackId ?: return
        val secs = m.measuredSeconds
        // Only (nearly) whole plays: a skipped or seeked-through track would give a partial number.
        val enough = if (trackDurationSec > 0f) secs >= 0.8f * trackDurationSec else secs >= 60f
        if (secs < 30f || !enough) return
        m.result()?.let { r -> onMeasured?.invoke(trackRef ?: TrackRef(id, null), r) }
    }

    override fun onFlush(streamMetadata: androidx.media3.common.audio.AudioProcessor.StreamMetadata) {
        var ref: TrackRef? = null
        var durationSec = 0f
        val uid = streamMetadata.periodUid
        if (uid != null && !streamMetadata.timeline.isEmpty) {
            val tl = streamMetadata.timeline
            val idx = tl.getIndexOfPeriod(uid)
            if (idx != C.INDEX_UNSET) {
                val windowIndex = tl.getPeriod(idx, Timeline.Period()).windowIndex
                val w = tl.getWindow(windowIndex, Timeline.Window())
                ref = trackRefAt(tl, windowIndex)
                if (w.durationMs != C.TIME_UNSET) durationSec = w.durationMs / 1000f
            }
        }
        synchronized(trackLock) {
            val id = ref?.mediaId
            if (id == null || id == trackId) {
                // Seek or reconfigure within the same track: keep measuring; the duration check drops
                // measurements that skipped too much.
                if (meter != null && meterChannels != inputAudioFormat.channelCount) meter = null
                return
            }
            finishMeasurement()
            trackId = id
            trackRef = ref
            trackDurationSec = durationSec
            meter = null
            // New track: start right at its own gain, no glide from the previous one.
            trackGainTarget = targetFor(ref)
            trackGain = trackGainTarget
        }
    }

    override fun onReset() = synchronized(trackLock) {
        finishMeasurement()
        trackId = null
        trackRef = null
    }

    private var meterChannels = 0

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) {
            throw androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException(inputAudioFormat)
        }
        state = FloatArray(inputAudioFormat.channelCount * 4)
        coefBassDb = Float.NaN
        rmsPow = 0f
        agcGain = 1f
        sampleRate = inputAudioFormat.sampleRate
        return inputAudioFormat
    }

    override fun isActive() = super.isActive()

    private fun updateCoefficients(db: Float, sampleRate: Int) {
        coefBassDb = db
        val a = 10.0.pow(db / 40.0)
        val w0 = 2.0 * PI * 120.0 / sampleRate
        val cosW = cos(w0)
        val alpha = sin(w0) / 2.0 * sqrt(2.0)
        val tsa = 2.0 * sqrt(a) * alpha
        val a0 = (a + 1) + (a - 1) * cosW + tsa
        b0 = (a * ((a + 1) - (a - 1) * cosW + tsa) / a0).toFloat()
        b1 = (2 * a * ((a - 1) - (a + 1) * cosW) / a0).toFloat()
        b2 = (a * ((a + 1) - (a - 1) * cosW - tsa) / a0).toFloat()
        a1 = (-2 * ((a - 1) + (a + 1) * cosW) / a0).toFloat()
        a2 = ((a + 1) + (a - 1) * cosW - tsa).toFloat() / a0.toFloat()
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val size = inputBuffer.remaining()
        val g = gainDb
        val bass = bassDb
        val agc = stable
        val norm = normalize
        if (g < 0.05f && bass < 0.05f && !agc && !norm) {
            // Copy first: the reused output buffer can be the buffer we were handed, and put(self) throws.
            // The scratch array is reused so idle pass-through doesn't allocate on every buffer.
            if (passThrough.size < size) passThrough = ByteArray(size)
            inputBuffer.get(passThrough, 0, size)
            val out = replaceOutputBuffer(size)
            out.put(passThrough, 0, size)
            out.flip()
            return
        }
        val out = replaceOutputBuffer(size)
        val channels = inputAudioFormat.channelCount
        if (frame.size != channels) frame = FloatArray(channels)
        if (abs(bass - coefBassDb) > 0.01f || coefBassDb.isNaN()) updateCoefficients(bass, sampleRate)
        val lin = 10.0.pow(g / 20.0).toFloat()
        // ~400 ms RMS window; gain falls fast (60 ms) and recovers slowly (1.5 s)
        val rmsK = 1f - exp(-1f / (0.4f * sampleRate))
        val downK = 1f - exp(-1f / (0.06f * sampleRate))
        val upK = 1f - exp(-1f / (1.5f * sampleRate))
        val glideK = 1f - exp(-1f / (0.1f * sampleRate))
        val softClip = g >= 0.05f || bass >= 0.05f || agc
        synchronized(trackLock) {
        val m = if (norm && trackId != null) {
            meter ?: LoudnessMeter(sampleRate, channels).also { meter = it; meterChannels = channels }
        } else null
        val target = trackGainTarget
        while (inputBuffer.remaining() >= 2 * channels) {
            var energy = 0f
            for (ch in 0 until channels) frame[ch] = inputBuffer.short / 32768f
            m?.add(frame)
            for (ch in 0 until channels) {
                var x = frame[ch]
                if (bass >= 0.05f) {
                    val i = ch * 4
                    val y = b0 * x + b1 * state[i] + b2 * state[i + 1] - a1 * state[i + 2] - a2 * state[i + 3]
                    state[i + 1] = state[i]; state[i] = x
                    state[i + 3] = state[i + 2]; state[i + 2] = y
                    x = y
                }
                frame[ch] = x
                energy += x * x
            }
            var gain = lin
            if (norm) {
                trackGain += glideK * (target - trackGain)
                gain *= trackGain
            }
            if (agc) {
                rmsPow += rmsK * (energy / channels - rmsPow)
                val rms = sqrt(rmsPow)
                // target -16 dBFS RMS; boost capped at +12 dB, cut capped at -12 dB; no boost under -55 dB
                val want = if (rms < 0.0018f) agcGain else (TARGET_RMS / rms).coerceIn(0.25f, 4f)
                agcGain += (if (want < agcGain) downK else upK) * (want - agcGain)
                gain *= agcGain
            }
            for (ch in 0 until channels) {
                var x = frame[ch] * gain
                if (softClip) {
                    val ax = abs(x)
                    if (ax > 0.8f) x = (0.8f + 0.2f * tanh((ax - 0.8f) / 0.2f)).withSign(x)
                }
                out.putShort((x * 32767f).toInt().coerceIn(-32768, 32767).toShort())
            }
        }
        }
        out.flip()
    }

    companion object {
        private const val TARGET_RMS = 0.158f // -16 dBFS
        /** MediaMetadata extra naming the album a queued song came from (Spotify album id). */
        const val EXTRA_ALBUM_KEY = "juke_album_key"

        /** The song at [windowIndex] and, when 3+ queue neighbours share its album, that run. */
        fun trackRefAt(tl: Timeline, windowIndex: Int): TrackRef {
            val window = Timeline.Window()
            fun item(i: Int) = tl.getWindow(i, window).mediaItem
            fun album(i: Int) = item(i).mediaMetadata.extras?.getString(EXTRA_ALBUM_KEY)
            fun plain(i: Int) = item(i).let { TrackRef(it.mediaId, it.localConfiguration?.uri?.toString(), albumKey = album(i)) }
            val run = albumRun(windowIndex, tl.windowCount, ::album)
            val self = plain(windowIndex)
            return if (run == null) self else self.copy(albumRun = run.map(::plain))
        }

        /** Indices of the contiguous same-album run around [index], if it is at least 3 long. */
        fun albumRun(index: Int, count: Int, albumOf: (Int) -> String?): IntRange? {
            val album = albumOf(index) ?: return null
            var first = index
            while (first > 0 && albumOf(first - 1) == album) first--
            var last = index
            while (last < count - 1 && albumOf(last + 1) == album) last++
            return (first..last).takeIf { last - first + 1 >= com.example.juke.audio.GainPlanner.MIN_ALBUM_SIZE }
        }
    }
}
