package com.example.juke.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalUriHandler

private const val DOWNLOAD_URL = "https://github.com/rajeet-04/JUKES/releases"

/** Settings row linking to the desktop app. Shown on Android only (the desktop app is the thing it advertises). */
@Composable
fun DesktopAppSection() {
    if (System.getProperty("java.vm.vendor") != "The Android Project") return
    val uriHandler = LocalUriHandler.current
    SettingsLinkRow("JUKE for desktop", "For macOS and Windows, with the same library and playback control") {
        runCatching { uriHandler.openUri(DOWNLOAD_URL) }
    }
    SettingsDivider()
}
