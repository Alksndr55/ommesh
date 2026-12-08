package dev.cm4ker.meshnet.app.session

import android.content.SharedPreferences
import dev.cm4ker.meshnet.app.model.ContactRecord
import dev.cm4ker.meshnet.app.model.DomainHelpers
import dev.cm4ker.meshnet.app.model.SessionSnapshot
import dev.cm4ker.meshnet.app.model.SessionStatus
import dev.cm4ker.meshnet.app.text.OmmeshI18n
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

enum class KeepReason(val i18nKey: String) {
    FAVOURITE("contacts.keep.favourite"),
    YOURS("contacts.keep.yours"),
    CHAT("contacts.keep.chat");

    fun label(lang: String = OmmeshI18n.currentLang): String = OmmeshI18n.t(i18nKey, lang = lang)
}

data class KeptContact(
    val contact: ContactRecord,
    val reason: KeepReason
)

data class TidyPlan(
    /** Stale contacts eligible for removal, longest-unheard first. */
    val remove: List<ContactRecord>,
    /** Equally stale contacts protected because they are starred, owned/managed, or have a chat. */
    val kept: List<KeptContact>
)

data class RadioMemoryUse(
    val used: Int,
    val max: Int
)

/**
 * 1-to-1 port of `apps/web/src/lib/tidy.ts` and `apps/web/src/lib/cleanUp.ts`:
 * Keeps a radio's contact table from filling up by computing stale removal candidates while
 * strictly protecting favourites, active direct chats with messages, and owned/managed nodes
 * (signed-in, polled status history, or saved admin password).
 */
object TidyRuleManager {
    const val DAY_MS = 24L * 3600L * 1000L
    const val RULE_EVERY_MS = 24L * 3600L * 1000L
    const val INITIAL_CONNECT_DELAY_MS = 5_000L
    const val HOURLY_CHECK_MS = 3600L * 1000L
    const val MEMORY_WARN_RATIO = 0.9

    /** Supported auto-tidy day options (`null` = off). */
    val TIDY_DAY_OPTIONS: List<Int> = listOf(7, 14, 30, 60, 90)

    fun isFavouriteContact(contact: ContactRecord): Boolean = (contact.flags and 1) != 0

    fun isNodeType(type: Int): Boolean = type == 2 || type == 3 || type == 4

    /** Canonical Rust `heard_at` in ms (`meshcore_domain::tidy::contact_heard_at_ms`). */
    fun heardAtMs(contact: ContactRecord): Long = DomainHelpers.contactHeardAtMs(contact)

    /** Canonical Rust `last_word` in ms (`meshcore_domain::tidy::contact_last_word_ms`). */
    fun lastWordMs(contact: ContactRecord, nowMs: Long = System.currentTimeMillis()): Long =
        DomainHelpers.contactLastWordMs(contact, nowMs)

    /**
     * Repeaters, rooms, and sensors you have signed in to, polled status from, or saved a password for
     * (`isYours` in `apps/web/src/lib/tidy.ts`).
     */
    fun isYours(
        snapshot: SessionSnapshot,
        savedPasswordKeys: Set<String>,
        contact: ContactRecord
    ): Boolean {
        if (!isNodeType(contact.type)) return false
        val key = contact.publicKey.lowercase(Locale.ROOT)
        return snapshot.logins.containsKey(key) ||
            snapshot.statusHistory.containsKey(key) ||
            savedPasswordKeys.any { it.equals(key, ignoreCase = true) }
    }

    /** Lowercased public keys of contacts with at least one message in local chat history. */
    fun chatKeys(snapshot: SessionSnapshot): Set<String> {
        val keys = HashSet<String>()
        for ((convId, list) in snapshot.messages) {
            if (list.isEmpty() || !convId.startsWith("c:")) continue
            keys.add(convId.substring(2).lowercase(Locale.ROOT))
        }
        return keys
    }

    /** Why [contact] is protected from clean-up, or `null` when it may be removed. */
    fun keepReason(
        snapshot: SessionSnapshot,
        savedPasswordKeys: Set<String>,
        chats: Set<String>,
        contact: ContactRecord
    ): KeepReason? {
        if (isFavouriteContact(contact)) return KeepReason.FAVOURITE
        if (isYours(snapshot, savedPasswordKeys, contact)) return KeepReason.YOURS
        if (contact.publicKey.lowercase(Locale.ROOT) in chats) return KeepReason.CHAT
        return null
    }

    /**
     * Computes which contacts would be removed vs kept for a clean-up threshold of [days]
     * via Rust `meshcore_domain::tidy::compute_tidy_plan`.
     * Passing `days == 0` evaluates every contact regardless of last-word timestamp.
     */
    fun computePlan(
        snapshot: SessionSnapshot,
        savedPasswordKeys: Set<String>,
        days: Int,
        nowMs: Long = System.currentTimeMillis()
    ): TidyPlan {
        if (snapshot.contacts.isEmpty()) return TidyPlan(emptyList(), emptyList())
        val chats = chatKeys(snapshot)
        val byKey = HashMap<String, ContactRecord>(snapshot.contacts.size)
        val arr = JSONArray()
        for (c in snapshot.contacts) {
            val k = c.publicKey.lowercase(Locale.ROOT)
            byKey[c.publicKey] = c
            val item = JSONObject()
                .put("key", c.publicKey)
                .put("kind", c.type.coerceIn(0, 255))
                .put("flags", c.flags.coerceIn(0, 255))
                .put("lastAdvert", c.lastAdvert.coerceIn(0L, UInt.MAX_VALUE.toLong()))
                .put("lastMod", c.lastMod.coerceIn(0L, UInt.MAX_VALUE.toLong()))
                .put("unsaved", false)
                .put("isYours", isYours(snapshot, savedPasswordKeys, c))
                .put("hasChat", k in chats)
            c.lastHeardAt?.let { item.put("lastHeardAt", it) }
            arr.put(item)
        }
        val raw = DomainHelpers.computeTidyPlanJson(arr.toString(), days, nowMs)
        val obj = runCatching { JSONObject(raw) }.getOrNull()
            ?: return TidyPlan(emptyList(), emptyList())
        val remove = ArrayList<ContactRecord>()
        val removeArr = obj.optJSONArray("remove")
        if (removeArr != null) {
            for (i in 0 until removeArr.length()) {
                val key = removeArr.optString(i)
                byKey[key]?.let { remove.add(it) }
            }
        }
        val kept = ArrayList<KeptContact>()
        val keptArr = obj.optJSONArray("kept")
        if (keptArr != null) {
            for (i in 0 until keptArr.length()) {
                val entry = keptArr.optJSONObject(i) ?: continue
                val contact = byKey[entry.optString("key")] ?: continue
                val reason = when (entry.optString("reason")) {
                    "favourite" -> KeepReason.FAVOURITE
                    "yours" -> KeepReason.YOURS
                    "chat" -> KeepReason.CHAT
                    else -> continue
                }
                kept.add(KeptContact(contact, reason))
            }
        }
        return TidyPlan(remove = remove, kept = kept)
    }

    fun memoryUse(snapshot: SessionSnapshot): RadioMemoryUse? {
        val max = snapshot.deviceInfo?.maxContacts ?: 0
        if (max <= 0) return null
        return RadioMemoryUse(used = snapshot.contacts.size, max = max)
    }

    fun isMemoryTight(snapshot: SessionSnapshot, contactsFull: Boolean = false): Boolean {
        val use = memoryUse(snapshot)
        return DomainHelpers.isMemoryTight(use?.used ?: 0, use?.max ?: 0, contactsFull)
    }

    /** Reads the set of lowercased node keys that have saved passwords in `ommesh_prefs`. */
    fun readSavedPasswordKeys(prefs: SharedPreferences, contacts: List<ContactRecord>): Set<String> {
        val out = HashSet<String>()
        for (c in contacts) {
            val k = c.publicKey.trim().lowercase(Locale.ROOT)
            if (k.isNotEmpty() && prefs.contains("node_pwd_$k")) {
                out.add(k)
            }
        }
        return out
    }

    /** Pure check for whether the auto-tidy rule should run now (Rust `meshcore_domain::tidy`). */
    fun shouldRunAutoRule(
        days: Int?,
        lastRunAtMs: Long,
        force: Boolean,
        nowMs: Long
    ): Boolean = DomainHelpers.shouldRunAutoTidy(days, lastRunAtMs, force, nowMs)

    fun getTidyDays(radioKey: String?): Int? =
        if (radioKey.isNullOrEmpty()) null else AppSettingsStore.current.tidyRuleDays(radioKey)

    fun setTidyDays(radioKey: String, days: Int?) {
        if (radioKey.isEmpty()) return
        AppSettingsStore.setTidyRuleDays(radioKey, days)
    }

    /**
     * Starts the automatic tidy scheduler (`startTidyRule` in `apps/web/src/lib/cleanUp.ts`):
     * runs 5 s after a radio reaches [SessionStatus.READY], every 24 h while connected, and
     * immediately when [contactsFullSignal] emits `true`. Returns a stop lambda.
     */
    fun startAutoTidy(
        snapshotFlow: StateFlow<SessionSnapshot>,
        prefs: SharedPreferences,
        onRemoveContacts: suspend (keys: List<String>) -> Unit,
        contactsFullFlow: StateFlow<Boolean>? = null,
        scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    ): () -> Unit {
        var lastRuleAt = 0L
        var running = false
        var wasReady = false
        var wasFull = false
        var connectDelayJob: Job? = null

        suspend fun runRule(force: Boolean) {
            if (running) return
            val snap = snapshotFlow.value
            if (snap.status != SessionStatus.READY) return
            val radioKey = snap.selfInfo?.publicKey?.takeIf { it.isNotEmpty() } ?: return
            val days = AppSettingsStore.current.tidyRuleDays(radioKey)
            val nowMs = System.currentTimeMillis()
            if (!shouldRunAutoRule(days, lastRuleAt, force, nowMs)) return
            running = true
            lastRuleAt = nowMs
            try {
                val saved = readSavedPasswordKeys(prefs, snap.contacts)
                val plan = computePlan(snap, saved, days!!, nowMs)
                if (plan.remove.isNotEmpty()) {
                    onRemoveContacts(plan.remove.map { it.publicKey })
                }
            } finally {
                running = false
            }
        }

        val snapJob = scope.launch {
            snapshotFlow.collect { snap ->
                val nowReady = snap.status == SessionStatus.READY
                if (nowReady && !wasReady) {
                    lastRuleAt = 0L
                    connectDelayJob?.cancel()
                    connectDelayJob = launch {
                        delay(INITIAL_CONNECT_DELAY_MS)
                        runRule(force = false)
                    }
                }
                wasReady = nowReady
            }
        }

        val fullJob = contactsFullFlow?.let { flow ->
            scope.launch {
                flow.collect { full ->
                    if (full && !wasFull) {
                        runRule(force = true)
                    }
                    wasFull = full
                }
            }
        }

        val tickerJob = scope.launch {
            while (isActive) {
                delay(HOURLY_CHECK_MS)
                runRule(force = false)
            }
        }

        return {
            connectDelayJob?.cancel()
            snapJob.cancel()
            fullJob?.cancel()
            tickerJob.cancel()
        }
    }
}
