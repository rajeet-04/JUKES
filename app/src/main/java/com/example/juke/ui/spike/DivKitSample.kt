package com.example.juke.ui.spike

import android.content.Context
import android.net.Uri
import android.util.Log
import android.view.ContextThemeWrapper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import com.example.juke.ui.theme.isGlassDark
import coil.imageLoader
import coil.request.ImageRequest
import com.yandex.div.DivDataTag
import com.yandex.div.core.Div2Context
import com.yandex.div.core.DivActionHandler
import com.yandex.div.core.DivConfiguration
import com.yandex.div.core.DivViewFacade
import com.yandex.div.core.images.BitmapSource
import com.yandex.div.core.images.DivCachedImage
import com.yandex.div.core.images.DivImageDownloadCallback
import com.yandex.div.core.images.DivImageLoader
import com.yandex.div.core.images.LoadReference
import com.yandex.div.core.view2.Div2View
import com.yandex.div.data.DivParsingEnvironment
import com.yandex.div.json.ParsingErrorLogger
import com.yandex.div.json.expressions.ExpressionResolver
import com.yandex.div2.DivAction
import com.yandex.div2.DivData
import org.json.JSONObject

/** Spike (b): the same sample as DivKit JSON, hosted in AndroidView. Colors are baked in from the app theme (DivKit cannot see Compose tokens). */
private class CoilDivLoader(val ctx: Context) : DivImageLoader {
    override fun loadImage(imageUrl: String, callback: DivImageDownloadCallback): LoadReference {
        val req = ImageRequest.Builder(ctx).data(imageUrl).allowHardware(false)
            .target(onSuccess = { callback.onSuccess(DivCachedImage.Drawable(it, BitmapSource.NETWORK)) }, onError = { callback.onError(null) })
            .build()
        val d = ctx.imageLoader.enqueue(req)
        return LoadReference { d.dispose() }
    }
}

/** Only juke:// reaches the app; everything else, including DivKit's own typed actions and div-action://, is dropped. */
private class JukeOnlyHandler : DivActionHandler() {
    override fun handleAction(action: DivAction, view: DivViewFacade, resolver: ExpressionResolver): Boolean {
        val url: Uri? = action.url?.evaluate(resolver)
        if (url?.scheme == "juke") Log.d("RendererSpike", "div action $url") else Log.d("RendererSpike", "div action dropped $url")
        return true
    }
}

private var cached: Div2Context? = null
/** One Div2Context per activity, as a real integration would; its creation lands in the first mount only. */
private fun div2Context(a: ComponentActivity): Div2Context = cached ?: Div2Context(
    a as ContextThemeWrapper,
    DivConfiguration.Builder(CoilDivLoader(a)).actionHandler(JukeOnlyHandler()).build(),
    lifecycleOwner = a,
).also { cached = it }

private fun hex(c: Color) = "#%08X".format(c.toArgb())

private fun divJson(onSurface: String, variant: String, primary: String, onPrimary: String, glass: String): String {
    fun text(t: String, size: Int, weight: String, color: String, lines: Int, extra: String = "") =
        """{ "type": "text", "text": "$t", "font_size": $size, "font_weight": "$weight", "text_color": "$color", "max_lines": $lines, "ellipsize": "end" $extra }"""
    val tiles = SpikeSample.tiles.joinToString(",") {
        """{ "type": "container", "orientation": "overlap", "width": { "type": "fixed", "value": 148 }, "height": { "type": "fixed", "value": 148 },
            "border": { "corner_radius": 24 },
            "action": { "log_id": "tile", "url": "juke://noop" },
            "items": [
              { "type": "image", "image_url": "${it.image}", "scale": "fill", "width": { "type": "match_parent" }, "height": { "type": "match_parent" } },
              { "type": "container", "orientation": "vertical", "width": { "type": "match_parent" }, "height": { "type": "match_parent" },
                "background": [ { "type": "gradient", "angle": 180, "color_map": [ { "color": "#00000000", "position": 0.41 }, { "color": "#D9000000", "position": 1.0 } ] } ] },
              { "type": "container", "orientation": "vertical", "alignment_vertical": "bottom", "width": { "type": "match_parent" }, "height": { "type": "wrap_content" }, "paddings": { "left": 12, "right": 12, "bottom": 12 },
                "items": [ ${text(it.title, 14, "bold", "#FFFFFFFF", 1)}, ${text(it.subtitle, 12, "medium", "#C7FFFFFF", 1)} ] }
            ] }"""
    }
    return """{ "log_id": "spike", "states": [ { "state_id": 0, "div": {
      "type": "container", "orientation": "vertical", "width": { "type": "match_parent" }, "height": { "type": "wrap_content" },
      "items": [
        ${text(SpikeSample.SHELF_TITLE, 20, "medium", onSurface, 1, """, "line_height": 26, "margins": { "left": 24, "right": 16, "top": 16, "bottom": 12 }""")},
        { "type": "gallery", "orientation": "horizontal", "item_spacing": 12, "paddings": { "left": 16, "right": 16 }, "height": { "type": "wrap_content" }, "items": [ $tiles ] },
        { "type": "container", "orientation": "horizontal", "margins": { "left": 16, "right": 16, "top": 12 }, "paddings": { "left": 16, "right": 16, "top": 16, "bottom": 16 },
          "width": { "type": "match_parent" }, "height": { "type": "wrap_content" }, "content_alignment_vertical": "center",
          "background": [ { "type": "solid", "color": "$glass" } ], "border": { "corner_radius": 24, "stroke": { "color": "#40FFFFFF", "width": 1 } },
          "action": { "log_id": "hero", "url": "juke://screen/spun" },
          "items": [
            { "type": "image", "image_url": "${SpikeSample.HERO_IMAGE}", "scale": "fill", "width": { "type": "fixed", "value": 112 }, "height": { "type": "fixed", "value": 112 }, "border": { "corner_radius": 16 } },
            { "type": "container", "orientation": "vertical", "width": { "type": "match_parent" }, "height": { "type": "wrap_content" }, "margins": { "left": 16 },
              "items": [
                ${text(SpikeSample.HERO_TITLE, 16, "bold", onSurface, 2)},
                ${text(SpikeSample.HERO_BODY, 14, "regular", variant, 3)},
                { "type": "text", "text": "${SpikeSample.HERO_BUTTON}", "font_size": 14, "font_weight": "medium", "text_color": "$onPrimary", "alignment_horizontal": "start", "width": { "type": "wrap_content" },
                  "height": { "type": "fixed", "value": 48 }, "paddings": { "left": 24, "right": 24 }, "margins": { "top": 10 }, "text_alignment_vertical": "center",
                  "background": [ { "type": "solid", "color": "$primary" } ], "border": { "corner_radius": 24 },
                  "action": { "log_id": "hero_button", "url": "juke://screen/spun" } }
              ] }
          ] }
      ] } } ] }"""
}

private fun parse(s: String): DivData = DivData(DivParsingEnvironment(ParsingErrorLogger.ASSERT), JSONObject(s))

@Composable
fun DivKitSample() {
    val activity = LocalContext.current as ComponentActivity
    val cs = MaterialTheme.colorScheme
    val glass = if (isGlassDark()) "#29FFFFFF" else "#E6FFFFFF"
    val data = remember { parse(divJson(hex(cs.onSurface), hex(cs.onSurfaceVariant), hex(cs.primary.copy(alpha = 0.88f)), hex(cs.onPrimary), glass)) }
    AndroidView(modifier = Modifier.fillMaxWidth(), factory = { Div2View(div2Context(activity)).also { it.setData(data, DivDataTag("spike")) } })
}
