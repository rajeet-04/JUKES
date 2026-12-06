package com.example.juke.home.layout

enum class Origin {
    /** A tap on a card inside the app. */
    CARD,
    /** A link, share or other intent from outside the app. */
    INTENT,
}

/** What the screens do for each action. Methods default to nothing: a screen provides only the ones it can act on. */
interface ActionUi {
    fun play(a: Action.Play) {}
    fun queue(a: Action.Queue) {}
    fun album(a: Action.Album) {}
    fun artist(a: Action.Artist) {}
    fun mix(a: Action.Mix) {}
    fun mood(a: Action.Mood) {}
    fun screen(a: Action.Screen) {}
    fun url(a: Action.Url) {}
    fun playlist(a: Action.Playlist) {}
    fun jam(a: Action.Jam) {}
}

/** The one place actions run. From outside the app only a shared playlist or a Jam may start anything (design section 4). */
class ActionRouter(private val ui: ActionUi) {
    /** false = refused (not allowed from [origin]). */
    fun dispatch(a: Action, origin: Origin): Boolean {
        if (origin == Origin.INTENT && a !is Action.Playlist && a !is Action.Jam) return false
        when (a) {
            is Action.Play -> ui.play(a)
            is Action.Queue -> ui.queue(a)
            is Action.Album -> ui.album(a)
            is Action.Artist -> ui.artist(a)
            is Action.Mix -> ui.mix(a)
            is Action.Mood -> ui.mood(a)
            is Action.Screen -> ui.screen(a)
            is Action.Url -> ui.url(a)
            is Action.Playlist -> ui.playlist(a)
            is Action.Jam -> ui.jam(a)
        }
        return true
    }

    fun dispatch(uri: String, origin: Origin): Boolean = parseAction(uri)?.let { dispatch(it, origin) } ?: false
}
