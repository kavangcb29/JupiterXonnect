package dev.jupiter.xonnect.protocol

import java.io.ByteArrayOutputStream
import java.text.Normalizer

/**
 * Sanitizes and compacts UTF-8 strings for the Jupiter 125 TFT/RLCD cluster.
 *
 * The stock firmware replaces non-[A-Za-z0-9 ] characters with 'X' and emojis with '@'.
 * We map common separators ('-', '/', '|', '·', etc.) to spaces first so track titles
 * and street names stay readable instead of showing 'X'.
 */
object JupiterTextSanitizer {

    private val EMOJI_OR_SYMBOL_REGEX = Regex(
        "[\\p{So}\\p{Cn}\\x{1F300}-\\x{1F6FF}\\x{1F900}-\\x{1F9FF}\\x{1FA70}-\\x{1FAFF}\\x{2600}-\\x{26FF}\\x{200D}]"
    )

    private val COMBINING_MARKS_REGEX = Regex("\\p{M}+")
    private val ZERO_WIDTH_AND_BIDI_REGEX = Regex("[\\u200B-\\u200F\\u202A-\\u202E\\u2066-\\u2069]")
    private val UNICODE_SPACE_REGEX = Regex("[\\u00A0\\u2007\\u2009\\u202F]")

    private val SEPARATOR_TO_SPACE = setOf('-', '_', '/', '|', '•', '·', ',', ';', ':', '&', '+', '(', ')', '[', ']') + setOf('\u2014', '\u2013', '~', '=', '!', '?', '*')
    private val DROPPED_PUNCTUATION = setOf('\'', '\u2019', '\u2018', '"', '\u201C', '\u201D', '\u00B4', '.', '`')

    private val SHORT_REPLACEMENTS = listOf(
        Regex("\\bRoundabout\\b", RegexOption.IGNORE_CASE) to "Rdbt",
        Regex("\\bTurn sharp left\\b", RegexOption.IGNORE_CASE) to "SH LFT",
        Regex("\\bTurn sharp right\\b", RegexOption.IGNORE_CASE) to "SH RGT",
        Regex("\\bTurn slight left\\b", RegexOption.IGNORE_CASE) to "SL LFT",
        Regex("\\bTurn slight right\\b", RegexOption.IGNORE_CASE) to "SL RGT",
        Regex("\\bTurn left\\b", RegexOption.IGNORE_CASE) to "LFT",
        Regex("\\bTurn right\\b", RegexOption.IGNORE_CASE) to "RGT",
        Regex("\\bMake a U-turn\\b", RegexOption.IGNORE_CASE) to "UTURN",
        Regex("\\bKeep left\\b", RegexOption.IGNORE_CASE) to "KP LFT",
        Regex("\\bKeep right\\b", RegexOption.IGNORE_CASE) to "KP RGT",
        Regex("\\bContinue straight\\b", RegexOption.IGNORE_CASE) to "STRT",
        Regex("\\btoward\\b", RegexOption.IGNORE_CASE) to "twd",
        Regex("\\bonto\\b", RegexOption.IGNORE_CASE) to "on",
        Regex("\\bRoad\\b", RegexOption.IGNORE_CASE) to "Rd",
        Regex("\\bStreet\\b", RegexOption.IGNORE_CASE) to "St",
        Regex("\\bAvenue\\b", RegexOption.IGNORE_CASE) to "Ave",
        Regex("\\bHighway\\b", RegexOption.IGNORE_CASE) to "Hwy",
        Regex("\\bCross\\b", RegexOption.IGNORE_CASE) to "Crs",
        Regex("\\bMain\\b", RegexOption.IGNORE_CASE) to "Mn",
        Regex("\\bCircle\\b", RegexOption.IGNORE_CASE) to "Cir",
        Regex("\\bJunction\\b", RegexOption.IGNORE_CASE) to "Jct",
    )

    fun sanitize(input: String, maxBytes: Int = 17, replaceSeparatorsWithSpace: Boolean = true): String {
        if (input.isBlank()) return ""
        val noBidi = ZERO_WIDTH_AND_BIDI_REGEX.replace(input, "")
        val asciiSpaces = UNICODE_SPACE_REGEX.replace(noBidi, " ")
        val deAccented = COMBINING_MARKS_REGEX.replace(
            Normalizer.normalize(asciiSpaces, Normalizer.Form.NFD),
            "",
        )
        val withEmoji = EMOJI_OR_SYMBOL_REGEX.replace(deAccented, "@")
        val sb = StringBuilder(withEmoji.length)
        for (ch in withEmoji) {
            when {
                ch in 'A'..'Z' || ch in 'a'..'z' || ch in '0'..'9' || ch == ' ' || ch == '@' -> sb.append(ch)
                replaceSeparatorsWithSpace && ch in SEPARATOR_TO_SPACE -> sb.append(' ')
                ch in DROPPED_PUNCTUATION -> Unit
                else -> sb.append('X')
            }
        }
        val collapsed = sb.toString().trim().replace(Regex("\\s+"), " ")
        return truncateUtf8String(collapsed, maxBytes)
    }

    fun compressNavigation(input: String): String {
        var text = input.trim()
        for ((pattern, replacement) in SHORT_REPLACEMENTS) {
            text = pattern.replace(text, replacement)
        }
        return sanitize(text, maxBytes = 64)
    }

    /**
     * Produces a sliding 17-char window for long song titles or street names so the rider
     * can read the full text across 2.5s refresh ticks without mid-word truncation.
     */
    fun rollingWindow(cleanText: String, windowWidth: Int = 17, tickIndex: Int = 0): String {
        val text = cleanText.trim()
        if (text.length <= windowWidth) return text
        val padded = "$text   "
        val step = (tickIndex * 4) % padded.length
        val doubled = padded + padded
        return doubled.substring(step, step + windowWidth).trimEnd()
    }

    fun truncateUtf8Bytes(text: String, maxBytes: Int): ByteArray {
        val out = ByteArrayOutputStream(maxBytes)
        for (ch in text) {
            val enc = ch.toString().toByteArray(Charsets.UTF_8)
            if (out.size() + enc.size > maxBytes) break
            out.write(enc)
        }
        return out.toByteArray()
    }

    private fun truncateUtf8String(text: String, maxBytes: Int): String =
        String(truncateUtf8Bytes(text, maxBytes), Charsets.UTF_8)
}
