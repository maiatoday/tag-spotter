package net.maiatoday.tagspotter.feature.gallery

import net.maiatoday.tagspotter.core.model.Spot
import net.maiatoday.tagspotter.core.model.SpotDetails
import net.maiatoday.tagspotter.core.model.SpotOrigin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class SpotSearchFilterTest {

    private fun makeSpot(
        id: Long = 1L,
        category: String = "graffiti",
        tags: List<String> = emptyList(),
        artists: List<String> = emptyList(),
        photographer: String = "",
        ownerUid: String? = null,
        isPublic: Boolean = false,
        origin: SpotOrigin = SpotOrigin.OWN,
        createdAt: Long = 1000L,
        lastEditedAt: Long = createdAt
    ) = Spot(
        id = id,
        latitude = 52.5,
        longitude = 13.4,
        createdAt = createdAt,
        lastEditedAt = lastEditedAt,
        description = "Spot $id",
        tags = tags,
        category = category,
        status = "active",
        artists = artists,
        photographer = photographer,
        ownerUid = ownerUid,
        isPublic = isPublic,
        origin = origin
    )

    @Test
    fun matchesSearchQuery_multiTermAndWithPhotographer() {
        val spot = makeSpot(category = "graffiti", tags = listOf("berlin", "mural"), photographer = "Alice")
        assertTrue(matchesSearchQuery(spot, "graffiti alice"))
        assertTrue(matchesSearchQuery(spot, "mural alice"))
        assertFalse(matchesSearchQuery(spot, "sculpture alice"))
        assertFalse(matchesSearchQuery(spot, "graffiti bob"))
    }

    @Test
    fun matchesSearchQuery_negatedTermsAndByPrefix() {
        val aliceSpot = makeSpot(category = "graffiti", tags = listOf("alice_in_wonderland"), photographer = "Bob")
        val realAliceSpot = makeSpot(category = "graffiti", tags = listOf("mural"), photographer = "Alice")

        // Plain -alice excludes both tag match and photographer match
        assertFalse(matchesSearchQuery(aliceSpot, "-alice"))
        assertFalse(matchesSearchQuery(realAliceSpot, "-alice"))

        // -by:alice only excludes spots photographed by Alice
        assertTrue(matchesSearchQuery(aliceSpot, "-by:alice"))
        assertFalse(matchesSearchQuery(realAliceSpot, "-by:alice"))

        // Positive by:bob matches only Bob's spot
        assertTrue(matchesSearchQuery(aliceSpot, "graffiti by:bob"))
        assertFalse(matchesSearchQuery(realAliceSpot, "graffiti by:bob"))
    }

    @Test
    fun matchesSearchQuery_quotedMultiWordPhotographerName() {
        val spot = makeSpot(category = "sculpture", photographer = "Jane Doe")
        assertTrue(matchesSearchQuery(spot, """by:"Jane Doe""""))
        assertFalse(matchesSearchQuery(spot, """-by:"Jane Doe""""))
        assertTrue(matchesSearchQuery(spot, """sculpture "jane doe""""))
    }

    @Test
    fun matchesSearchQuery_ignoresIncompleteOperatorsWhileTyping() {
        val spot = makeSpot(category = "graffiti", photographer = "Alice")
        assertTrue(matchesSearchQuery(spot, "-"))
        assertTrue(matchesSearchQuery(spot, "by:"))
        assertTrue(matchesSearchQuery(spot, "-by:"))
        assertTrue(matchesSearchQuery(spot, "graffiti -"))
    }

    @Test
    fun matchesSearchQuery_supportsEmojiWithOtherTerms() {
        val spot = makeSpot(category = "graffiti", photographer = "Alice")
        assertTrue(matchesSearchQuery(spot, "🎨 alice"))
        assertFalse(matchesSearchQuery(spot, "🎨 -alice"))
    }

    @Test
    fun derivePublicPhotographers_groupsByUidDisambiguatesNamesAndHandlesBlank() {
        val spots = listOf(
            // Own public spot -> excluded
            SpotDetails(makeSpot(id = 1, photographer = "Me", ownerUid = "viewer", isPublic = true), emptyList(), emptyList()),
            // Alice 1 (two spots, newer name wins)
            SpotDetails(makeSpot(id = 2, photographer = "OldAlice", ownerUid = "uid-111111", isPublic = true, origin = SpotOrigin.PUBLIC_CACHE, lastEditedAt = 100L), emptyList(), emptyList()),
            SpotDetails(makeSpot(id = 3, photographer = "Alice", ownerUid = "uid-111111", isPublic = true, origin = SpotOrigin.PUBLIC_CACHE, lastEditedAt = 200L), emptyList(), emptyList()),
            // Alice 2 (same display name, different UID -> both disambiguated)
            SpotDetails(makeSpot(id = 4, photographer = "Alice", ownerUid = "uid-222222", isPublic = true, origin = SpotOrigin.PUBLIC_CACHE), emptyList(), emptyList()),
            // Blank photographer -> Unknown fallback
            SpotDetails(makeSpot(id = 5, photographer = "", ownerUid = "uid-333333", isPublic = true, origin = SpotOrigin.PUBLIC_CACHE), emptyList(), emptyList()),
            // Unique name
            SpotDetails(makeSpot(id = 6, photographer = "Bob", ownerUid = "uid-444444", isPublic = true, origin = SpotOrigin.PUBLIC_CACHE), emptyList(), emptyList())
        )

        val result = derivePublicPhotographers(spots, currentUserUid = "viewer", hiddenAuthorUids = setOf("uid-444444"))

        assertEquals(4, result.size)
        assertEquals(
            listOf(
                PublicPhotographer("uid-111111", "Alice (uid-11)", spotCount = 2, isHidden = false),
                PublicPhotographer("uid-222222", "Alice (uid-22)", spotCount = 1, isHidden = false),
                PublicPhotographer("uid-444444", "Bob", spotCount = 1, isHidden = true),
                PublicPhotographer("uid-333333", "Unknown (uid-33)", spotCount = 1, isHidden = false)
            ),
            result
        )
    }

    @Test
    fun isHiddenByPublicVisibility_showPublicSpotsOffOverridesPhotographerFilter() {
        val otherPublic = makeSpot(id = 1, ownerUid = "author-a", isPublic = true, origin = SpotOrigin.PUBLIC_CACHE)
        val ownSpot = makeSpot(id = 2, ownerUid = "viewer", isPublic = true, origin = SpotOrigin.OWN)

        // showPublicSpots = false hides other users' public spots even when hiddenPublicAuthorUids is empty
        assertTrue(isHiddenByPublicVisibility(otherPublic, "viewer", showPublicSpots = false, hiddenPublicAuthorUids = emptySet()))
        assertFalse(isHiddenByPublicVisibility(ownSpot, "viewer", showPublicSpots = false, hiddenPublicAuthorUids = setOf("viewer")))

        // showPublicSpots = true hides only authors in hiddenPublicAuthorUids
        assertFalse(isHiddenByPublicVisibility(otherPublic, "viewer", showPublicSpots = true, hiddenPublicAuthorUids = emptySet()))
        assertTrue(isHiddenByPublicVisibility(otherPublic, "viewer", showPublicSpots = true, hiddenPublicAuthorUids = setOf("author-a")))
    }
}
