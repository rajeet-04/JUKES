import com.example.juke.ambient.Levels
import com.example.juke.ambient.levelsFromRms
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AmbientLevelsTest {
    @Test fun silenceIsSilent() = assertEquals(Levels.Silent, levelsFromRms(-120f, -120f, -120f))

    @Test fun valuesStayInRange() {
        val l = levelsFromRms(6f, 6f, 6f)
        assertTrue(l.energy in 0f..1f && l.bass in 0f..1f && l.treble in 0f..1f, "$l")
    }
}
