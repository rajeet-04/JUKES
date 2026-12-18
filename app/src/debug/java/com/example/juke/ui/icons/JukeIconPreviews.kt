package com.example.juke.ui.icons

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.LayoutDirection

@Preview(name = "JUKE glyphs · light", showBackground = true)
@Composable
private fun LightIconPreview() = JukeIconSheet(dark = false)

@Preview(name = "JUKE glyphs · dark", showBackground = true)
@Composable
private fun DarkIconPreview() = JukeIconSheet(dark = true)

@Preview(name = "JUKE glyphs · RTL", showBackground = true)
@Composable
private fun RtlIconPreview() {
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
        JukeIconSheet(dark = false)
    }
}
