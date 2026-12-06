package com.example.juke.config

import android.content.Context
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import java.util.concurrent.ConcurrentHashMap

enum class Source { OVERRIDE, POSTHOG, CACHE, DEFAULT }

/**
 * Typed settings with compiled defaults. Values are a frozen snapshot of what was stored at [init]: a new PostHog answer
 * or override only shows on the next cold start. [get] never blocks and never throws.
 */
object Flags {
    private const val MAX_PAYLOAD = 4096
    /** A boolean PostHog flag at 100% that is never deleted: proves an answer is real. */
    const val SENTINEL = "jukes-config"


    private var store: FlagStore? = null
    @Volatile private var frozen = StoredConfig()
    /** What is persisted; differs from [frozen] once an answer or override arrives this session. */
    private var latest = StoredConfig()
    @Volatile private var analyticsOn = true
    private var registry: List<Flag<*>> = emptyList()
    private val exposed = ConcurrentHashMap.newKeySet<String>()
    /** Test hook; production sends straight to PostHog (this is not a trackEvent event, so no logging rules apply). */
    internal var capture: (String, Map<String, Any>) -> Unit = { name, props -> com.posthog.PostHog.capture(name, properties = props) }
    private val resolved = ConcurrentHashMap<String, Pair<Any, Source>>()

    /** Every declared flag, for Power Tools, the expiry test and answer validation. */
    val all: List<Flag<*>> get() = Cfg.all

    fun init(context: Context) = init(SharedPrefsFlagStore(context), com.example.juke.analytics.AnalyticsManager.isEnabled(context))

    internal fun init(store: FlagStore, analyticsOn: Boolean, registry: List<Flag<*>> = all) {
        this.store = store
        this.registry = registry
        this.analyticsOn = analyticsOn
        frozen = store.read() ?: StoredConfig()
        latest = frozen
        resolved.clear()
        exposed.clear()
    }

    /**
     * Call where the flag's effect becomes visible. Once per process per PostHog flag, for experiment flags whose value
     * came from PostHog, reporting the variant that was applied (not PostHog's current answer).
     */
    fun expose(flag: Flag<*>) {
        if (!analyticsOn || !flag.experiment || source(flag).let { it != Source.POSTHOG && it != Source.CACHE }) return
        val name = flagName(flag.remote)
        if (!exposed.add(name)) return
        val response = when (flag.remote) {
            is Remote.Variant -> get(flag).toString()
            is Remote.Field -> frozen.answer?.flags?.get(name)?.variant ?: "true"
        }
        capture("\$feature_flag_called", mapOf("\$feature_flag" to name, "\$feature_flag_response" to response))
    }

    /** The stored override (applies on the next cold start), or null. */
    fun overrideOf(flag: Flag<*>): JsonElement? = latest.overrides[flag.key]

    /** null clears. Applies on the next cold start. */
    @Synchronized
    fun setOverride(flag: Flag<*>, value: Any?) {
        val raw: JsonElement? = when (value) {
            null -> null
            is Boolean -> JsonPrimitive(value)
            is Number -> JsonPrimitive(value)
            else -> JsonPrimitive(value.toString())
        }
        update { it.copy(overrides = if (raw == null) it.overrides - flag.key else it.overrides + (flag.key to raw)) }
    }

    /**
     * PostHog.onFeatureFlags. Keeps the previous answer when this one is an error or lacks the sentinel (PostHog returns
     * no flags over quota; that must not reset everyone to defaults). Applies on the next cold start.
     */
    fun onPostHogFlags(a: PostHogAnswer) {
        if (a.errorsLoading || a.flags[SENTINEL] == null) return
        val stored = StoredAnswer(java.time.Instant.now().toString(), com.example.juke.BuildConfig.VERSION_CODE, a.flags)
        update { c ->
            val good = registry.mapNotNull { f -> rawFor(f.remote, stored)?.takeIf { f.parse(it) != null }?.let { f.key to it } }
            c.copy(answer = stored, lastGood = c.lastGood + good)
        }
    }

    @Synchronized
    private fun update(f: (StoredConfig) -> StoredConfig) {
        latest = f(latest)
        store?.write(latest)
    }

    @Suppress("UNCHECKED_CAST")
    operator fun <T : Any> get(flag: Flag<T>): T = pick(flag).first as T

    fun source(flag: Flag<*>): Source = pick(flag).second

    private fun pick(flag: Flag<*>): Pair<Any, Source> = resolved.getOrPut(flag.key) { resolve(flag, frozen) }

    /** What [get] will return after the next cold start, given everything stored so far (used to prefetch for it). */
    @Suppress("UNCHECKED_CAST")
    fun <T : Any> next(flag: Flag<T>): T = resolve(flag, latest).first as T

    private fun resolve(flag: Flag<*>, c: StoredConfig): Pair<Any, Source> {
        c.overrides[flag.key]?.let { flag.parse(it) }?.let { return it to Source.OVERRIDE }
        if (!analyticsOn) return flag.default to Source.DEFAULT
        val raw = rawFor(flag.remote, c.answer)
        if (raw == null) {
            if (flag.key in c.pins) update { it.copy(pins = it.pins - flag.key) } // flag gone: the pin goes too
            return flag.default to Source.DEFAULT
        }
        if (flag.experiment) {
            val gen = ((c.answer?.flags?.get(flagName(flag.remote))?.payload as? JsonObject)?.get("gen") as? JsonPrimitive)?.intOrNull
            c.pins[flag.key]?.takeIf { it.gen == gen }?.let { flag.parse(it.value) }?.let { return it to Source.POSTHOG }
            flag.parse(raw)?.let { v -> update { it.copy(pins = it.pins + (flag.key to Pin(raw, gen))) }; return v to Source.POSTHOG }
        }
        flag.parse(raw)?.let { return it to Source.POSTHOG }
        c.lastGood[flag.key]?.let { flag.parse(it) }?.let { return it to Source.CACHE }
        return flag.default to Source.DEFAULT
    }

    private fun flagName(r: Remote) = when (r) { is Remote.Field -> r.flag; is Remote.Variant -> r.flag }

    /** null = absent. An oversized payload field counts as present but invalid ([JsonNull] fails every parse). */
    private fun rawFor(remote: Remote, answer: StoredAnswer?): JsonElement? {
        val r = answer?.flags?.get(flagName(remote)) ?: return null
        return when (remote) {
            is Remote.Variant -> r.variant?.let { JsonPrimitive(it) }
            is Remote.Field -> {
                val payload = r.payload as? JsonObject ?: return null
                if (payload.toString().length > MAX_PAYLOAD) JsonNull else payload[remote.field]
            }
        }
    }
}
