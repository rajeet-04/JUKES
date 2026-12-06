package com.example.juke.ui.screens.home.remote

import com.example.juke.home.layout.NodeRenderer
import com.example.juke.home.layout.RendererRegistry

/** Every node renderer by `type`: the primitives, the card types, shelves and the two chrome nodes. */
internal object RemoteRenderers {
    fun all(reg: () -> RendererRegistry): Map<String, NodeRenderer> = Primitives.all(reg) + mapOf(
        "tile" to Tile.renderer, "wide_card" to WideCard.renderer, "hero" to Hero.hero, "banner" to Hero.banner,
        "chip" to Chip.renderer, "text_block" to TextBlock.renderer, "shelf" to Shelf.renderer(reg),
        "chips" to Chrome.chips, "spun_card" to Chrome.spun,
    )
}
