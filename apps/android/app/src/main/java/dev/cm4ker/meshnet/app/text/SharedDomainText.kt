package dev.cm4ker.meshnet.app.text

import dev.cm4ker.meshnet.core.domainChannelHashtagSecretHex
import dev.cm4ker.meshnet.core.domainDecodeLookalikes
import dev.cm4ker.meshnet.core.domainEmojiOnlyCount
import dev.cm4ker.meshnet.core.domainFirstEmojiGrapheme
import dev.cm4ker.meshnet.core.domainParsePastedKeyJson
import dev.cm4ker.meshnet.core.domainParseReplyHead
import org.json.JSONObject

data class SharedReplyHead(
    val mention: String?,
    val gap: String,
    val quote: String?,
    val body: String
)

data class ParsedPastedKey(
    val keyHex: String,
    val name: String? = null,
    val kind: Int? = null,
    val isChannelSecret: Boolean = false
)

/**
 * Direct thin bridge to shared Rust `meshcore-domain` text & key utilities (`domain_ffi.rs`).
 */
object SharedDomainText {
    fun decodeLookalikes(text: String): String {
        if (text.isEmpty()) return text
        return domainDecodeLookalikes(text)
    }

    fun parseReplyHead(text: String): SharedReplyHead? {
        if (text.isEmpty()) return null
        val first = text[0]
        if (first != '@' && first != '>') return null
        return domainParseReplyHead(text)?.let { h ->
            SharedReplyHead(
                mention = h.name,
                gap = h.gap,
                quote = h.quote,
                body = h.body
            )
        }
    }

    fun emojiOnlyCount(text: String): Int? =
        domainEmojiOnlyCount(text)?.toInt()

    fun firstEmojiGrapheme(name: String): String? =
        if (name.isEmpty()) null else domainFirstEmojiGrapheme(name)

    fun parsePastedKey(raw: String): ParsedPastedKey? {
        val t = raw.trim()
        if (t.isEmpty()) return null
        val rawJson = domainParsePastedKeyJson(t) ?: return null
        val root = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        root.optJSONObject("contact")?.let { c ->
            val key = c.optString("public_key", "").trim().lowercase()
            if (key.length == 64) {
                return ParsedPastedKey(
                    keyHex = key,
                    name = if (c.isNull("name")) null else c.optString("name", "").trim().ifBlank { null },
                    kind = if (c.has("kind") && !c.isNull("kind")) c.optInt("kind") else null,
                    isChannelSecret = false
                )
            }
        }
        root.optJSONObject("channel")?.let { ch ->
            val sec = ch.optString("secret_hex", "").trim().lowercase()
            if (sec.length == 32) {
                return ParsedPastedKey(
                    keyHex = sec,
                    name = if (ch.isNull("name")) null else ch.optString("name", "").trim().ifBlank { null },
                    isChannelSecret = true
                )
            }
        }
        return null
    }

    fun hashtagChannelSecretHex(rawName: String): String =
        domainChannelHashtagSecretHex(rawName)
}
