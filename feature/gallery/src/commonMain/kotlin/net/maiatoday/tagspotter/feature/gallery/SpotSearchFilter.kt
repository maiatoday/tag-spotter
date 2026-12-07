package net.maiatoday.tagspotter.feature.gallery

import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails

data class PublicPhotographer(
    val uid: String,
    val displayName: String,
    val spotCount: Int,
    val isHidden: Boolean
)

/**
 * Derives the list of other users' public photographers from [spots], keyed by `ownerUid`.
 * Uses the most recent non-blank `spot.photographer` name per author, falling back to a short UID
 * label when blank and disambiguating duplicate names with a short UID suffix.
 */
fun derivePublicPhotographers(
    spots: List<SpotDetails>,
    currentUserUid: String?,
    hiddenAuthorUids: Set<String>
): List<PublicPhotographer> {
    val grouped = spots
        .filter { it.spot.isOtherUsersPublic(currentUserUid) && !it.spot.ownerUid.isNullOrBlank() }
        .groupBy { it.spot.ownerUid!! }

    if (grouped.isEmpty()) return emptyList()

    val baseNames = grouped.mapValues { (_, authorSpots) ->
        authorSpots
            .sortedWith(compareByDescending<SpotDetails> { it.spot.lastEditedAt }.thenByDescending { it.spot.createdAt })
            .firstNotNullOfOrNull { it.spot.photographer.trim().takeIf { name -> name.isNotEmpty() } }
            .orEmpty()
    }

    val nameCounts = baseNames.values
        .filter { it.isNotEmpty() }
        .groupingBy { it.lowercase() }
        .eachCount()

    return grouped.map { (uid, authorSpots) ->
        val baseName = baseNames[uid].orEmpty()
        val shortUid = uid.take(6)
        val displayName = when {
            baseName.isEmpty() -> "Unknown ($shortUid)"
            (nameCounts[baseName.lowercase()] ?: 0) > 1 -> "$baseName ($shortUid)"
            else -> baseName
        }
        PublicPhotographer(
            uid = uid,
            displayName = displayName,
            spotCount = authorSpots.size,
            isHidden = uid in hiddenAuthorUids
        )
    }.sortedWith(compareBy<PublicPhotographer> { it.displayName.lowercase() }.thenBy { it.uid })
}

/**
 * Returns true if [spot] should be hidden by the public-spots visibility settings.
 * When [showPublicSpots] is false, all other users' public spots are hidden (overriding
 * [hiddenPublicAuthorUids]). When true, only other users' public spots whose `ownerUid`
 * is in [hiddenPublicAuthorUids] are hidden.
 */
fun isHiddenByPublicVisibility(
    spot: Spot,
    currentUserUid: String?,
    showPublicSpots: Boolean,
    hiddenPublicAuthorUids: Set<String>
): Boolean {
    if (!spot.isOtherUsersPublic(currentUserUid)) return false
    if (!showPublicSpots) return true
    val ownerUid = spot.ownerUid
    return !ownerUid.isNullOrBlank() && ownerUid in hiddenPublicAuthorUids
}

private data class SearchToken(
    val term: String,
    val negated: Boolean,
    val photographerOnly: Boolean
)

/**
 * Evaluates a tokenized search [query] against [spot].
 *
 * - Space-separated terms combine with AND semantics (e.g. `graffiti alice`).
 * - Quoted phrases keep spaces intact (e.g. `"jane doe"`, `by:"jane doe"`).
 * - Leading `-` excludes matching spots (e.g. `-alice`, `graffiti -alice`).
 * - `by:<name>` / `photographer:<name>` (and `-by:<name>` / `-photographer:<name>`) target
 *   `spot.photographer` specifically.
 * - Incomplete operators while typing (e.g. `-`, `by:`, `-by:`) are ignored.
 */
fun matchesSearchQuery(spot: Spot, query: String): Boolean {
    if (query.isBlank()) return true
    val tokens = parseSearchTokens(query)
    if (tokens.isEmpty()) return true

    val lowerTags = spot.tags.map { it.lowercase() }
    val lowerCategory = spot.category.lowercase()
    val lowerArtists = spot.artists.map { it.lowercase() }
    val lowerPhotographer = spot.photographer.lowercase()

    return tokens.all { token ->
        val emojiKeywords = EmojiSearchMap.getKeywordsForEmoji(token.term)
        val matched = if (token.photographerOnly) {
            lowerPhotographer.contains(token.term) || emojiKeywords.any { lowerPhotographer.contains(it) }
        } else {
            val matchTags = lowerTags.any { tag ->
                tag.contains(token.term) || emojiKeywords.any { tag.contains(it) }
            }
            val matchCategory = lowerCategory.contains(token.term) || emojiKeywords.any { lowerCategory.contains(it) }
            val matchArtists = lowerArtists.any { artist ->
                artist.contains(token.term) || emojiKeywords.any { artist.contains(it) }
            }
            val matchPhotographer = lowerPhotographer.contains(token.term) || emojiKeywords.any { lowerPhotographer.contains(it) }
            matchTags || matchCategory || matchArtists || matchPhotographer
        }
        if (token.negated) !matched else matched
    }
}

private fun parseSearchTokens(query: String): List<SearchToken> {
    val rawTokens = mutableListOf<String>()
    val current = StringBuilder()
    var inQuotes = false

    for (ch in query.trim()) {
        when {
            ch == '"' -> inQuotes = !inQuotes
            ch.isWhitespace() && !inQuotes -> {
                if (current.isNotEmpty()) {
                    rawTokens.add(current.toString())
                    current.clear()
                }
            }
            else -> current.append(ch)
        }
    }
    if (current.isNotEmpty()) {
        rawTokens.add(current.toString())
    }

    return rawTokens.mapNotNull { raw ->
        var text = raw.trim().lowercase()
        if (text.isEmpty()) return@mapNotNull null

        val negated = text.startsWith("-")
        if (negated) {
            text = text.removePrefix("-").trim()
        }
        if (text.isEmpty()) return@mapNotNull null

        val photographerOnly = text.startsWith("by:") || text.startsWith("photographer:")
        val term = when {
            text.startsWith("by:") -> text.removePrefix("by:").trim()
            text.startsWith("photographer:") -> text.removePrefix("photographer:").trim()
            else -> text
        }
        if (term.isEmpty()) return@mapNotNull null

        SearchToken(
            term = term,
            negated = negated,
            photographerOnly = photographerOnly
        )
    }
}
