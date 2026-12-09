package dev.cm4ker.meshnet.app.session

import dev.cm4ker.meshnet.app.model.ChannelRecord
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

internal data class MappedBackupSettings(val values: JSONObject, val skippedScoped: Boolean)
private val channelSetting = Regex("""^([^:]+:(?:[0-9a-fA-F]+/)?)(?:ch:)([0-9]+)$""")
private val channelSecret = Regex("[0-9a-f]{32}")

/** Slots are local to the radio. Trust its observed channel list, not writes still in flight. */
internal fun mapBackupSettings(
    settings: JSONObject, channels: JSONArray?, observed: List<ChannelRecord>, sameRadio: Boolean
): MappedBackupSettings {
    fun valid(s: String) = channelSecret.matches(s) && s.any { it != '0' }
    val source = mutableMapOf<Int, MutableList<String>>()
    for (i in 0 until (channels?.length() ?: 0)) {
        val c = channels?.optJSONObject(i) ?: continue
        val slot = c.optInt("slot", -1)
        if (slot in 0..255) source.getOrPut(slot) { mutableListOf() }
            .add(c.optString("secret").lowercase(Locale.ROOT))
    }
    val dest = observed.groupBy { it.secret.lowercase(Locale.ROOT) }
    val out = JSONObject()
    var skipped = false
    for (name in settings.keys()) {
        val m = channelSetting.matchEntire(name)
        val mapped = when {
            // Per-contact settings and pins belong to their original identity.
            !sameRadio && ':' in name -> null
            m == null -> name
            else -> {
                val secret = source[m.groupValues[2].toIntOrNull()]?.singleOrNull()
                val slot = secret?.takeIf(::valid)?.let { dest[it]?.singleOrNull()?.index }
                slot?.let { m.groupValues[1] + "ch:" + it }
            }
        }
        if (mapped == null) skipped = true else out.put(mapped, settings.get(name))
    }
    return MappedBackupSettings(out, skipped)
}
