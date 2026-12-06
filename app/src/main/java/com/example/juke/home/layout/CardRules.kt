package com.example.juke.home.layout

/** Structure limits of a primitive card (visual spec 3.2). A card that breaks one is dropped whole and reported as `ui_error{kind:"style"}`. */
object CardRules {
    private val PRIMITIVE_ROOTS = setOf("box", "row", "column")

    /** Why [root] may not be drawn, or null. Only `box`/`row`/`column` roots are primitive cards; every other type passes. The decoder applies it to every top-level node; the renderer asks again as a guard. */
    fun problem(root: UiNode): String? {
        if (root.type !in PRIMITIVE_ROOTS) return null
        var pills = 0; var images = 0; var text = false; var found: String? = null
        fun walk(n: UiNode, depth: Int) {
            if (found != null) return
            if (depth > 4) { found = "deeper than 4 levels"; return }
            if (depth > 0 && "surface" in n.style) { found = "surface below the root"; return }
            when (n.type) {
                "button" -> if ((n.style["kind"] ?: "pill") == "pill") pills++
                "image" -> images++
                "text" -> if ((n as? UiNode.Leaf)?.data?.get("text").isNullOrBlank().not()) text = true
            }
            if (n is UiNode.Container) {
                if (n.children.size > if (n.type == "shelf") 20 else 12) { found = "more than ${if (n.type == "shelf") 20 else 12} children"; return }
                n.children.forEach { walk(it, depth + 1) }
            }
        }
        walk(root, 0)
        return found ?: when {
            pills > 1 -> "more than 1 pill button"
            images > 2 -> "more than 2 images"
            !text -> "no text"
            else -> null
        }
    }

    /** The tree as drawn: a primitive root without a `surface` gets `glass`. */
    fun normalize(root: UiNode): UiNode =
        if (root is UiNode.Container && root.type in PRIMITIVE_ROOTS && "surface" !in root.style) root.copy(style = root.style + ("surface" to "glass")) else root
}
