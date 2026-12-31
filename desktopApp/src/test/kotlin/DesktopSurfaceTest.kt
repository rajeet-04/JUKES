import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import com.example.juke.ui.theme.LocalHazeState
import com.example.juke.ui.theme.glassIsLive
import com.example.juke.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeSource
import org.jetbrains.skia.Bitmap
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** Desktop draws flat surfaces: blur and refraction cost too much GPU on a window that redraws whole. */
@OptIn(ExperimentalComposeUiApi::class)
class DesktopSurfaceTest {
    @Test fun surfacesDoNotBlurOrBendWhatIsBehindThem() {
        var live = true
        val scene = ImageComposeScene(240, 240, Density(1f)) {
            val haze = remember { HazeState() }
            CompositionLocalProvider(LocalHazeState provides haze) {
                live = glassIsLive()
                Box(Modifier.fillMaxSize().hazeSource(haze)) {
                    Row(Modifier.fillMaxSize()) {
                        repeat(12) { Box(Modifier.size(20.dp, 240.dp).background(if (it % 2 == 0) Color.White else Color(0xFF1C3FFF))) }
                    }
                }
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Box(Modifier.size(140.dp).liquidGlass(RoundedCornerShape(32.dp), Color.White.copy(alpha = 0.04f), source = haze))
                }
            }
        }
        var t = System.nanoTime()
        repeat(4) { t += 100_000_000; scene.render(t) }
        val img = Bitmap.makeFromImage(scene.render(t + 100_000_000))
        scene.close()
        // stripes change colour at x = 120; under the pane that edge must stay a hard step
        val step = abs(((img.getColor(119, 120) shr 16) and 0xFF) - ((img.getColor(120, 120) shr 16) and 0xFF))
        assertFalse(live, "live glass must be off on desktop")
        assertTrue(step > 40, "the edge under the pane is smeared: step $step")
    }
}
