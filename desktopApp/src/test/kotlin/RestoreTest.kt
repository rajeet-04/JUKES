import android.app.Application
import com.example.juke.database.toEntity
import com.example.juke.models.Track
import com.example.juke.network.JukesApi
import com.example.juke.network.SpotifyApi
import com.example.juke.services.MusicService
import com.example.juke.services.PlaybackManager
import kotlinx.coroutines.runBlocking
import androidx.core.content.edit
import javax.sound.sampled.AudioFileFormat
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioInputStream
import javax.sound.sampled.AudioSystem
import kotlin.test.BeforeTest
import kotlin.test.Test

class RestoreTest {
    /** The scratch library starts empty: give it a queue's worth of playable tracks. */
    @BeforeTest fun seed(): Unit = runBlocking {
        val wav = java.io.File(android.content.Context.dataDir, "restore.wav")
        val format = AudioFormat(8000f, 16, 1, true, false)
        val frames = 60 * 8000L
        AudioSystem.write(AudioInputStream(ByteArray((frames * 2).toInt()).inputStream(), format, frames), AudioFileFormat.Type.WAVE, wav)
        com.example.juke.database.MusicDatabase.getDatabase(Application.instance).trackDao().insertTracks(List(300) {
            Track(uuid = "restore-$it", title = "Restore $it", artist = "Test", durationSec = 60, localUri = wav.path).toEntity()
        })
    }

    @Test fun restoreMissingFile() = runBlocking {
        val app = Application.instance; JukesApi.init(app)
        val dao = com.example.juke.database.MusicDatabase.getDatabase(app).trackDao()
        val hit = SpotifyApi.search("Blinding Lights The Weeknd", listOf("track")).tracks!!.items.first()
        val src = MusicService(app).streamTrack(SpotifyApi.spotifyTrackToSong(hit)).toEntity()
        val ghost = src.copy(uuid = "ghost-test", localUri = System.getProperty("ghostUri") ?: "/nonexistent/ghost.mp3")
        dao.insertTrack(ghost)
        app.getSharedPreferences("playback_state_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("queue_track_ids", "ghost-test"); putInt("queue_start_index", 0); putLong("playback_position", 30000L); putBoolean("has_saved_state", true) }
        val t0 = System.currentTimeMillis()
        val pm = PlaybackManager.getInstance(app); pm.initialize()
        try { repeat(400) { kotlinx.coroutines.delay(500); if (pm.getDuration() > 0 && true) { println("RESTORE2 ready after ${System.currentTimeMillis() - t0}ms uri=${pm.currentTrackNow?.localUri}"); return@runBlocking } }
            println("RESTORE2 never ready (200s)") } finally { dao.deleteTracks(listOf("ghost-test")) }
    }

    @Test fun viewModelHydration() = runBlocking {
        val app = Application.instance; JukesApi.init(app)
        val t0 = System.currentTimeMillis()
        com.example.juke.services.PlaylistImportManager.get(app).resume()
        com.example.juke.jam.JamSession.resume(app)
        var vm: com.example.juke.viewmodels.MusicViewModel? = null
        javax.swing.SwingUtilities.invokeAndWait { vm = com.example.juke.viewmodels.MusicViewModel(app) }
        println("VMH constructed +${System.currentTimeMillis() - t0}ms")
        repeat(600) { kotlinx.coroutines.delay(250); val s = vm!!.uiState.value; if (s.currentTrack != null) { println("VMH track shown +${System.currentTimeMillis() - t0}ms queue=${s.queue.size}"); return@runBlocking } }
        println("VMH never shown")
    }

    @Test fun restoreTiming() = runBlocking {
        val app = Application.instance; JukesApi.init(app)
        val db = com.example.juke.database.MusicDatabase.getDatabase(app)
        val ids = db.trackDao().getAllTracks().map { it.uuid }
        println("RESTORE library=${ids.size}")
        val big = List(System.getProperty("qsize")?.toInt() ?: 300) { ids[it % ids.size] }
        app.getSharedPreferences("playback_state_prefs", android.content.Context.MODE_PRIVATE).edit {
            putString("queue_track_ids", big.joinToString(",")); putInt("queue_start_index", 40); putLong("playback_position", 30000L); putBoolean("has_saved_state", true) }
        val t0 = System.currentTimeMillis()
        val pm = PlaybackManager.getInstance(app)
        pm.initialize()
        repeat(240) { kotlinx.coroutines.delay(500); if (pm.hasRestoredState.value && pm.getDuration() > 0) { println("RESTORE ready after ${System.currentTimeMillis() - t0}ms dur=${pm.getDuration()}")
            // restored = loaded but never played: change speed, then press play
            val p0 = pm.getCurrentPosition(); pm.setPlaybackSpeed(1.5f); kotlinx.coroutines.delay(1500)
            println("RSPEED after speed: playing=${pm.isPlayingFlow.value} pos=$p0 -> ${pm.getCurrentPosition()}")
            pm.togglePlayPause(); kotlinx.coroutines.delay(2500)
            println("RSPEED after play: playing=${pm.isPlayingFlow.value} pos=${pm.getCurrentPosition()}")
            pm.setPlaybackSpeed(1f); pm.release()
            return@runBlocking } }
        println("RESTORE never ready restored=${pm.hasRestoredState.value}")
    }
}
