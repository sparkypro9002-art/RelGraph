package com.relgraph.app

import com.relgraph.app.domain.model.RelationType
import com.relgraph.app.domain.search.RelationSearchEngine
import com.relgraph.app.domain.search.RelationTypeItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RelationSearchEngineTest {

    private val catalog = RelationSearchEngine.builtInCatalog

    @Test
    fun matchesForwardInverseAndCategoryCaseInsensitively() {
        val fwd = RelationSearchEngine.filterAndRankRelations("  father ", catalog)
        assertEquals("builtin_father", fwd.first().id)

        val inv = RelationSearchEngine.filterAndRankRelations("mentee", catalog)
        assertTrue(inv.any { it.id == "builtin_mentor" })

        val cat = RelationSearchEngine.filterAndRankRelations("school", catalog)
        assertTrue(cat.any { it.id == "builtin_classmate" })
    }

    @Test
    fun matchesAliasesAndHyphenNormalizedTerms() {
        assertEquals("builtin_father", RelationSearchEngine.filterAndRankRelations("dad", catalog).first().id)
        assertEquals("builtin_father", RelationSearchEngine.filterAndRankRelations("papa", catalog).first().id)
        assertEquals("builtin_father", RelationSearchEngine.filterAndRankRelations("appa", catalog).first().id)
        assertEquals("builtin_mother", RelationSearchEngine.filterAndRankRelations("mom", catalog).first().id)
        assertEquals("builtin_brother", RelationSearchEngine.filterAndRankRelations("bro", catalog).first().id)
        assertEquals("builtin_sister", RelationSearchEngine.filterAndRankRelations("sis", catalog).first().id)
        assertTrue(RelationSearchEngine.filterAndRankRelations("kid", catalog).any { it.id == "builtin_child" })
        assertEquals("builtin_husband", RelationSearchEngine.filterAndRankRelations("hubby", catalog).first().id)
        assertTrue(RelationSearchEngine.filterAndRankRelations("inlaw", catalog).any { it.forwardLabel.contains("in-law") })
        assertEquals("builtin_co_parent", RelationSearchEngine.filterAndRankRelations("coparent", catalog).first().id)
    }

    @Test
    fun ranksExactBeforePrefixBeforeWordBoundaryBeforeSubstring() {
        val items = listOf(
            RelationTypeItem("sub", "MyFriendOf", "Other", "Social", true, RelationType.CUSTOM),
            RelationTypeItem("word", "Best Friend", "Other", "Social", true, RelationType.CUSTOM),
            RelationTypeItem("prefix", "Friendship", "Other", "Social", true, RelationType.CUSTOM),
            RelationTypeItem("exact", "Friend of", "Friend of", "Social", true, RelationType.FRIEND_OF)
        )
        val ranked = RelationSearchEngine.filterAndRankRelations("friend", items)
        assertEquals(listOf("exact", "prefix", "word", "sub"), ranked.map { it.id })
    }

    @Test
    fun categoryFilterRecentsFirstAndEmptyOnUnmatchedQuery() {
        val filtered = RelationSearchEngine.filterAndRankRelations(
            query = "of",
            allTypes = catalog,
            selectedCategory = "Work"
        )
        assertTrue(filtered.isNotEmpty())
        assertTrue(filtered.all { it.category == "Work" })

        val blankWithRecents = RelationSearchEngine.filterAndRankRelations(
            query = "   ",
            allTypes = catalog,
            selectedCategory = null,
            recentIds = listOf("builtin_mentor", "builtin_friend", "builtin_mentor")
        )
        assertEquals("builtin_mentor", blankWithRecents[0].id)
        assertEquals("builtin_friend", blankWithRecents[1].id)
        assertEquals(catalog.size, blankWithRecents.size)

        val unmatched = RelationSearchEngine.filterAndRankRelations("zzzz_nonexistent_xyz", catalog)
        assertTrue(unmatched.isEmpty())
    }
}
