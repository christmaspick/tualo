package com.example.xvideodownloader

import java.text.Normalizer
import java.util.Locale

private val pieces =
    Regex("""[\u3400-\u9fff\uf900-\ufaff]+|[\p{L}\p{N}&&[^\u3400-\u9fff\uf900-\ufaff]]+""")

private fun tokens(text: String) =
    pieces
        .findAll(Normalizer.normalize(text, Normalizer.Form.NFKC).lowercase(Locale.ROOT))
        .map { it.value }
        .toList()

internal fun hasHan(text: String) =
    text.any { it in '\u3400'..'\u9fff' || it in '\uf900'..'\ufaff' }

internal class KeywordRanker(query: String) {
    private val words = tokens(query)
    private val phrase = words.joinToString(" ")
    private val singleHan = words.size == 1 && hasHan(phrase)
    private val compact = phrase.replace(" ", "")

    private fun exactAlias(hit: MediaResult) = hit.title.split(" · ").any { tokens(it) == words }

    private fun matches(word: String, field: List<String>): Boolean {
        if (hasHan(word)) return field.any { it.contains(word) }
        return field.any { it == word || (word.length >= 3 && it == word + "s") }
    }

    fun score(hit: MediaResult): Int {
        if (words.isEmpty()) return 0
        if (MediaIndex.CARDS.label in hit.providers && exactAlias(hit)) return 119
        val title = tokens(hit.title)
        val line = title.joinToString(" ")
        if (line == phrase) return 120
        if (" $line ".contains(" $phrase ")) return 108
        if (singleHan && line.replace(" ", "").contains(compact)) return 100
        if (words.all { matches(it, title) }) return 90
        // Use only provider tags as secondary evidence, never snippets or tracking URLs.
        val tags = tokens(hit.tags)
        if (tags.isNotEmpty() && tags.size <= 20 && words.all { matches(it, title) || it in tags })
            return 70
        return 0
    }

    fun primary(hit: MediaResult): Boolean {
        val value = score(hit)
        if (value < 90) return false
        // Archive titles often mention a venue or series unrelated to the visual subject.
        return value == 120 || hit.providers.any { it != MediaIndex.ARCHIVE.label }
    }

    fun rank(groups: Map<MediaIndex, List<MediaResult>>): List<MediaResult> {
        val relevant =
            groups
                .filter { (source, items) -> source != MediaIndex.CARDS || items.any(::exactAlias) }
                .mapValues { (_, items) ->
                    items
                        .map { it to score(it) }
                        .filter { it.second > 0 }
                        .sortedByDescending { it.second }
                        .take(24)
                        .map { it.first }
                }
        val ranked =
            mergeMedia(relevant).sortedByDescending {
                score(it) + minOf(6, (it.providers.size - 1) * 3)
            }
        val seen = mutableSetOf<Pair<Boolean, String>>()
        return ranked.filter { it.thumb.isBlank() || seen.add(it.video to it.thumb) }
    }
}
