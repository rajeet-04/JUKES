package com.example.juke.home.layout

import com.example.juke.analytics.AnalyticsManager
import com.example.juke.analytics.EventProperty
import com.example.juke.analytics.EventType
import com.example.juke.config.AppliedLayout
import com.example.juke.config.Cfg
import com.example.juke.config.Flags
import com.example.juke.home.HomeSection
import java.util.concurrent.ConcurrentHashMap

/**
 * Section events for Home. Goes through [AnalyticsManager.log], so an opted-out install sends nothing.
 * Impressions and errors are once per process, so scrolling back and forth costs one set lookup and no events.
 */
object HomeTelemetry {
    private const val MAX_POSITION = 20

    internal var emit: (String, Map<String, Any>) -> Unit = { name, props -> AnalyticsManager.log(name, props) }
    private val impressed = ConcurrentHashMap.newKeySet<String>()
    private val errored = ConcurrentHashMap.newKeySet<String>()

    /** A section is on screen (the caller decides it is at least half visible). */
    fun impression(section: HomeSection, slot: Slot, applied: AppliedLayout) {
        if (slot.position > MAX_POSITION || !impressed.add(slot.id)) return
        emit(EventType.SECTION_IMPRESSION, props(section, slot, applied))
        // The treatment counts as seen only when the layout that is on screen is the one the flag chose
        if (applied.layoutId == applied.variant) Flags.expose(Cfg.homeLayout)
    }

    fun click(section: HomeSection, slot: Slot, applied: AppliedLayout, action: String, itemIndex: Int?) {
        val extra = buildMap<String, Any> { put(EventProperty.ACTION, action); itemIndex?.let { put(EventProperty.ITEM_INDEX, it) } }
        emit(EventType.SECTION_CLICK, props(section, slot, applied) + extra)
    }

    /** Once per process per (kind, [dedupe]); [dedupe] is the section unless the caller says otherwise (unknown actions: per verb). [detail] is cut to 100 characters. */
    fun uiError(kind: String, sectionId: String?, layoutId: String, etag: String?, detail: String, dedupe: String? = sectionId) {
        if (!errored.add("$kind/$dedupe")) return
        emit(EventType.UI_ERROR, buildMap {
            put(EventProperty.KIND, kind); put(EventProperty.LAYOUT_ID, layoutId); put(EventProperty.DETAIL, detail.take(100))
            sectionId?.let { put(EventProperty.SECTION_ID, it) }; etag?.let { put("etag", it) }
        })
    }

    /**
     * A node of a section's tree that was dropped, by the decoder or at draw time. Once per process per (layout, kind, node path);
     * carries the node type and the reason. [path] is the node's ids joined by "/".
     */
    fun nodeError(kind: String, nodeType: String, sectionId: String?, path: String, layoutId: String, etag: String?, reason: String) {
        if (!errored.add("$layoutId/$kind/$path")) return
        emit(EventType.UI_ERROR, buildMap {
            put(EventProperty.KIND, kind); put(EventProperty.LAYOUT_ID, layoutId); put(EventProperty.NODE_TYPE, nodeType)
            put(EventProperty.REASON, reason.take(100))
            sectionId?.let { put(EventProperty.SECTION_ID, it) }; etag?.let { put("etag", it) }
        })
    }

    /** What the parser and the crash guard found about the layout that was chosen. */
    fun report(applied: AppliedLayout) = applied.issues.forEach {
        if (it.nodeType != null) nodeError(it.kind, it.nodeType, it.sectionId, it.path.orEmpty(), applied.variant, applied.etag, it.detail)
        else uiError(it.kind, it.sectionId, applied.variant, applied.etag, it.detail)
    }

    private fun props(section: HomeSection, slot: Slot, applied: AppliedLayout): Map<String, Any> = mapOf(
        EventProperty.SECTION_ID to slot.id, EventProperty.SOURCE to slot.source, EventProperty.SHAPE to shape(section),
        EventProperty.POSITION to slot.position, EventProperty.LAYOUT_ID to applied.layoutId, EventProperty.VARIANT to applied.variant,
        EventProperty.ITEMS to items(section),
    )

    internal fun shape(s: HomeSection) = when (s) {
        is HomeSection.QuickPicks -> "quick_picks"; is HomeSection.SpeedDial -> "speed_dial"; is HomeSection.SongRow -> "song_row"
        is HomeSection.LocalRow -> "local_row"; is HomeSection.Releases -> "releases"; is HomeSection.HeroMix -> "hero_mix"
        is HomeSection.Ranked -> "ranked"; is HomeSection.Banner -> "banner"; is HomeSection.RemoteCard -> "remote"
    }

    internal fun items(s: HomeSection) = when (s) {
        is HomeSection.QuickPicks -> s.songs.size; is HomeSection.SpeedDial -> s.tracks.size; is HomeSection.SongRow -> s.songs.size
        is HomeSection.LocalRow -> s.tracks.size; is HomeSection.Releases -> s.albums.size; is HomeSection.HeroMix -> s.songs.size
        is HomeSection.Ranked -> s.songs.size; is HomeSection.Banner -> 1; is HomeSection.RemoteCard -> 1
    }

    internal fun reset() { impressed.clear(); errored.clear() }
}
