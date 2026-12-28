package dev.caraalink.carapp.fauto.assistant

import java.util.Locale
import kotlin.math.max
import kotlin.math.min

data class ContactEntry(val id: Long, val name: String, val number: String)
data class ContactMatch(val contact: ContactEntry, val score: Int)

/**
 * Pure contact-name matching for voice calls. Handles Russian dative/inflected forms
 * ("Маме" -> "Мама", "Дмитрию" -> "Дмитрий"), multi-token and reversed names, and
 * small typos. Kept free of Android types so it can be unit tested on the JVM.
 */
object ContactMatcher {
    private val PUNCT = Regex("[^\\p{L}\\p{N}]+")
    private val SPACES = Regex("\\s+")

    /** Russian case/possessive endings, longest first so "ами" is tried before "и". */
    private val ENDINGS = listOf(
        "ами", "ями", "ого", "его", "ому", "ему", "ыми", "ими", "ою", "ею",
        "ой", "ей", "ом", "ем", "ую", "юю", "ая", "яя",
        "ах", "ях", "ам", "ям", "ий", "ия", "ие", "ии", "ию",
        "а", "я", "ы", "и", "у", "ю", "е", "о", "ь", "й",
    ).sortedByDescending { it.length }

    private const val MIN_STEM = 2

    fun normalizeName(text: String): String = text
        .lowercase(Locale.ROOT)
        .replace('ё', 'е')
        .replace(PUNCT, " ")
        .trim()
        .replace(SPACES, " ")

    private fun stem(token: String): String {
        if (token.length <= MIN_STEM) return token
        val ending = ENDINGS.firstOrNull { token.length - it.length >= MIN_STEM && token.endsWith(it) }
        val raw = if (ending != null) token.dropLast(ending.length) else token
        return raw.takeIf { it.length >= MIN_STEM } ?: token
    }

    private fun tokensOf(normalized: String): List<String> =
        normalized.split(' ').filter { it.isNotBlank() }

    private fun levenshtein(a: String, b: String, maxDist: Int): Int {
        if (a == b) return 0
        if (kotlin.math.abs(a.length - b.length) > maxDist) return maxDist + 1
        var prev = IntArray(b.length + 1) { it }
        var curr = IntArray(b.length + 1)
        for (i in 1..a.length) {
            curr[0] = i
            var rowMin = curr[0]
            for (j in 1..b.length) {
                val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                curr[j] = min(min(curr[j - 1] + 1, prev[j] + 1), prev[j - 1] + cost)
                if (curr[j] < rowMin) rowMin = curr[j]
            }
            if (rowMin > maxDist) return maxDist + 1
            val tmp = prev
            prev = curr
            curr = tmp
        }
        return prev[b.length]
    }

    private fun fuzzyLimit(len: Int): Int = when {
        len >= 8 -> 2
        len >= 5 -> 1
        else -> 0
    }

    private fun tokenScore(q: String, c: String): Int {
        if (q.isEmpty() || c.isEmpty()) return 0
        if (q == c) return 100
        val qs = stem(q)
        val cs = stem(c)
        if (qs == cs && qs.length >= MIN_STEM) return 85
        if (q.length >= 3 && (c.startsWith(q) || q.startsWith(c))) return 60
        if (qs.length >= 3 && cs.length >= 3 && (cs.startsWith(qs) || qs.startsWith(cs))) return 55
        val limit = fuzzyLimit(max(q.length, c.length))
        if (limit > 0) {
            val d = levenshtein(q, c, limit)
            if (d <= limit) return if (d == 1) 50 else 40
            if (qs.length >= 4 && cs.length >= 4) {
                val sd = levenshtein(qs, cs, limit)
                if (sd <= limit) return if (sd == 1) 45 else 35
            }
        }
        return 0
    }

    private val PHONE_QUERY = Regex("^[+\\d\\s\\-()]+$")

    private fun canonicalPhoneDigits(text: String): String {
        val digits = text.filter { it.isDigit() }
        // Treat Russian leading 8 as +7 for local mobile numbers.
        return if (digits.length == 11 && digits.startsWith("8")) "7" + digits.substring(1) else digits
    }

    private fun phoneQueryDigits(query: String): String? {
        val t = query.trim()
        if (t.isEmpty() || !PHONE_QUERY.matches(t)) return null
        val digits = canonicalPhoneDigits(t)
        return digits.takeIf { it.isNotEmpty() }
    }

    private fun phoneScore(queryDigits: String, phoneNumber: String): Int {
        val numberDigits = canonicalPhoneDigits(phoneNumber)
        if (numberDigits.isEmpty() || queryDigits.length < 3) return 0
        if (numberDigits == queryDigits) return 100
        if (queryDigits.endsWith(numberDigits) && numberDigits.length >= 3) return 90
        if (numberDigits.endsWith(queryDigits)) return 95
        if (numberDigits.contains(queryDigits)) return 85
        return 0
    }

    /**
     * Best score for [query] against [candidateName] (and optional [phoneNumber]):
     * 100 exact normalized full name / exact phone, 95 reversed token order or phone suffix,
     * 85 per-token stem match / phone substring, 80 exact token, 60/55 prefix, 50/40 fuzzy.
     * Returns 0 when nothing matches.
     */
    fun score(query: String, candidateName: String, phoneNumber: String? = null): Int {
        val queryPhone = phoneQueryDigits(query)
        if (queryPhone != null) {
            if (phoneNumber != null && queryPhone.length >= 3) {
                val byPhone = phoneScore(queryPhone, phoneNumber)
                if (byPhone > 0) return byPhone
            }
            return 0
        }
        val qn = normalizeName(query)
        val cn = normalizeName(candidateName)
        if (qn.isEmpty() || cn.isEmpty()) return 0
        if (qn == cn) return 100

        val qTokens = tokensOf(qn)
        val cTokens = tokensOf(cn)

        if (qTokens.size == cTokens.size && qTokens.size > 1 && qTokens.sorted() == cTokens.sorted()) {
            return 95
        }

        // Full-string stem comparison for single-token queries ("маме" vs "мама").
        if (qTokens.size == 1 && cTokens.size == 1) {
            return tokenScore(qTokens[0], cTokens[0])
        }
        if (qTokens.size == 1) {
            val best = cTokens.maxOf { tokenScore(qTokens[0], it) }
            return if (best == 100) 80 else best
        }

        // Multi-token query: every query token must match some candidate token.
        // Exact token hits count as 80 (full-name exact is handled above).
        var total = 0
        var matchedAll = true
        for (qt in qTokens) {
            var best = 0
            for (ct in cTokens) {
                val s = tokenScore(qt, ct).let { if (it == 100) 80 else it }
                if (s > best) best = s
            }
            if (best == 0) {
                matchedAll = false
                break
            }
            total += best
        }
        if (matchedAll) return total / qTokens.size
        return 0
    }

    /** Ranked contacts (score > 0), deduplicated by contact id, best first then by name. */
    fun match(query: String, contacts: List<ContactEntry>, limit: Int = 5): List<ContactEntry> {
        if (query.isBlank() || contacts.isEmpty() || limit <= 0) return emptyList()
        val bestById = LinkedHashMap<Long, ContactMatch>()
        for (contact in contacts) {
            val s = score(query, contact.name, contact.number)
            if (s <= 0) continue
            val existing = bestById[contact.id]
            if (existing == null || s > existing.score) {
                bestById[contact.id] = ContactMatch(contact, s)
            }
        }
        return bestById.values
            .sortedWith(compareByDescending<ContactMatch> { it.score }.thenBy { normalizeName(it.contact.name) })
            .take(limit)
            .map { it.contact }
    }
}
