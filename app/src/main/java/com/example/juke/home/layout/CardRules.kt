package com.example.juke.home.layout

/** Structure limits of a primitive card (visual spec 3.2). A card that breaks one is dropped whole and reported as `ui_error{kind:"style"}`. */
object CardRules {
    private val PRIMITIVE_ROOTS = setOf("box", "row", "column")
    private val SHELF_ONLY = setOf("wide_card", "chip")

    /** Why [root] may not be drawn, or null. Only `box`/`row`/`column` roots are primitive cards; every other type passes. */
    fun problem(root: UiNode): String? {
        misplaced(root, null)?.let { return it }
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

    private fun misplaced(n: UiNode, parent: String?): String? {
        if (n.type in SHELF_ONLY && parent != "shelf") return "${n.type} only inside a shelf"
        return (n as? UiNode.Container)?.children?.firstNotNullOfOrNull { misplaced(it, n.type) }
    }

    /** The tree as drawn: a primitive root without a `surface` gets `glass`, and `display` text below the root becomes `title.lg`. */
    fun normalize(root: UiNode): UiNode {
        fun demote(n: UiNode): UiNode {
            val st = if (n.style["text"] == "display") n.style + ("text" to "title.lg") else n.style
            return when (n) {
                is UiNode.Container -> n.copy(style = st, children = n.children.map(::demote))
                is UiNode.Leaf -> n.copy(style = st)
            }
        }
        val top = when (root) {
            is UiNode.Container -> root.copy(children = root.children.map(::demote))
            is UiNode.Leaf -> root
        }
        return if (top.type in PRIMITIVE_ROOTS && "surface" !in top.style) (top as UiNode.Container).copy(style = top.style + ("surface" to "glass")) else top
    }
}
