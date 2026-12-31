import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Density
import com.example.juke.ui.screens.home.CoverFade
import org.jetbrains.skia.Bitmap
import kotlin.test.Test
import kotlin.test.assertTrue

/** The caption fade on a song card must leave the artwork visible on 1x screens, where a card is 148 px. */
@OptIn(ExperimentalComposeUiApi::class)
class CoverFadeTest {
    @Test fun theTopOfACardStaysClearAtOneTimesDensity() {
        val scene = ImageComposeScene(148, 148, Density(1f)) {
            Box(Modifier.fillMaxSize().background(Color.White)) { Box(Modifier.fillMaxSize().background(CoverFade)) }
        }
        val img = Bitmap.makeFromImage(scene.render(0))
        scene.close()
        val top = img.getColor(74, 10) and 0xFF
        assertTrue(top > 240, "the artwork is blacked out near the top: $top of 255")
    }
}
