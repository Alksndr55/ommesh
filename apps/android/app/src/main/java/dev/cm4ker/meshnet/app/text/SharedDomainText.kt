package dev.cm4ker.meshnet.app.text

import dev.cm4ker.meshnet.core.domainDecodeLookalikes
import dev.cm4ker.meshnet.core.domainParseReplyHead

data class SharedReplyHead(
    val mention: String?,
    val gap: String,
    val quote: String?,
    val body: String
)

/**
 * Thin bridge to the shared Rust `meshcore-domain` text layer (`domain_ffi.rs`),
 * keeping a graceful fallback for host JVM unit tests where Android `.so` is absent.
 */
object SharedDomainText {
    fun decodeLookalikes(text: String): String {
        if (text.isEmpty()) return text
        return try {
            domainDecodeLookalikes(text)
        } catch (_: UnsatisfiedLinkError) {
            text
        } catch (_: NoClassDefFoundError) {
            text
        }
    }

    fun parseReplyHead(text: String): SharedReplyHead? {
        if (text.isEmpty()) return null
        val first = text[0]
        if (first != '@' && first != '>') return null
        return try {
            domainParseReplyHead(text)?.let { h ->
                SharedReplyHead(
                    mention = h.name,
                    gap = h.gap,
                    quote = h.quote,
                    body = h.body
                )
            }
        } catch (_: UnsatisfiedLinkError) {
            fallbackParseReplyHead(text)
        } catch (_: NoClassDefFoundError) {
            fallbackParseReplyHead(text)
        }
    }

    private val FALLBACK_QUOTED = Regex("^@\\[([^\\]\\n]{1,32})\\]([ \\n])>([^\\n]+)\\n([\\s\\S]*)$")
    private val FALLBACK_NAMED = Regex("^@\\[([^\\]\\n]{1,32})\\](:? ?)(\\S[\\s\\S]*)$")
    private val FALLBACK_DM_QUOTE = Regex("^>([^\\n]+)\\n([\\s\\S]*)$")

    private fun fallbackParseReplyHead(text: String): SharedReplyHead? {
        if (text.startsWith("@[")) {
            FALLBACK_QUOTED.matchEntire(text)?.let { m ->
                return SharedReplyHead(
                    mention = m.groupValues[1],
                    gap = m.groupValues[2],
                    quote = m.groupValues[3],
                    body = m.groupValues[4]
                )
            }
            FALLBACK_NAMED.matchEntire(text)?.let { m ->
                return SharedReplyHead(
                    mention = m.groupValues[1],
                    gap = m.groupValues[2],
                    quote = null,
                    body = m.groupValues[3]
                )
            }
            return null
        }
        FALLBACK_DM_QUOTE.matchEntire(text)?.let { m ->
            return SharedReplyHead(
                mention = null,
                gap = "",
                quote = m.groupValues[1],
                body = m.groupValues[2]
            )
        }
        return null
    }
}
