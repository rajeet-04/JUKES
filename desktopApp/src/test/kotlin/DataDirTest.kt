import android.content.Context
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue

/** Tests play, delete and sync: they must never do that to the person's own library and settings. */
class DataDirTest {
    @Test fun testsUseAScratchDataFolder() {
        val build = File("build").canonicalFile
        assertTrue(Context.dataDir.canonicalFile.startsWith(build), "tests are using ${Context.dataDir}")
    }
}
