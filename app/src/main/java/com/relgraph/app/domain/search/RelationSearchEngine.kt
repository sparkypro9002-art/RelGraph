package com.relgraph.app.domain.search

import com.relgraph.app.domain.model.RelationType

data class RelationTypeItem(
    val id: String,
    val forwardLabel: String,
    val inverseLabel: String,
    val category: String,
    val isSymmetric: Boolean,
    val baseType: RelationType,
    val isBuiltIn: Boolean = false
)

/**
 * Pure-Kotlin relation search, alias resolution, and ranking engine (ZERO Android imports).
 */
object RelationSearchEngine {

    const val ALL_CATEGORY = "All"

    private val aliasMap: Map<String, List<String>> = mapOf(
        "dad" to listOf("father", "parent"),
        "papa" to listOf("father", "parent"),
        "appa" to listOf("father", "parent"),
        "mom" to listOf("mother", "parent"),
        "mama" to listOf("mother", "parent"),
        "amma" to listOf("mother", "parent"),
        "bro" to listOf("brother", "sibling"),
        "sis" to listOf("sister", "sibling"),
        "kid" to listOf("child", "son", "daughter"),
        "hubby" to listOf("husband", "spouse"),
        "wife" to listOf("wife", "spouse", "partner"),
        "spouse" to listOf("spouse", "husband", "wife", "partner"),
        "partner" to listOf("partner", "spouse", "co-parent"),
        "in-law" to listOf("in-law", "inlaw"),
        "inlaw" to listOf("in-law", "inlaw"),
        "coparent" to listOf("co-parent", "coparent"),
        "co-parent" to listOf("co-parent", "coparent"),
        "cousin" to listOf("cousin"),
        "uncle" to listOf("uncle"),
        "aunt" to listOf("aunt")
    )

    val builtInCatalog: List<RelationTypeItem> = listOf(
        // Family — Core
        RelationTypeItem("builtin_parent", "Parent of", "Child of", "Family", false, RelationType.PARENT_OF, true),
        RelationTypeItem("builtin_father", "Father of", "Child of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_mother", "Mother of", "Child of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_son", "Son of", "Parent of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_daughter", "Daughter of", "Parent of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_child", "Child of", "Parent of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_sibling", "Sibling of", "Sibling of", "Family", true, RelationType.SIBLING_OF, true),
        RelationTypeItem("builtin_brother", "Brother of", "Sibling of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_sister", "Sister of", "Sibling of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_half_sibling", "Half-sibling of", "Half-sibling of", "Family", true, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_step_sibling", "Step-sibling of", "Step-sibling of", "Family", true, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_spouse", "Spouse of", "Spouse of", "Family", true, RelationType.SPOUSE_OF, true),
        RelationTypeItem("builtin_husband", "Husband of", "Wife of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_wife", "Wife of", "Husband of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_partner", "Partner of", "Partner of", "Family", true, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_co_parent", "Co-parent of", "Co-parent of", "Family", true, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_separated", "Separated from", "Separated from", "Family", true, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_adoptive_parent", "Adoptive parent of", "Adopted child of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_step_parent", "Step-parent of", "Step-child of", "Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_member_of", "Member of", "Has member", "Family", false, RelationType.CUSTOM, true),
        // Extended Family
        RelationTypeItem("builtin_grandparent", "Grandparent of", "Grandchild of", "Extended Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_uncle", "Uncle of", "Nibling of", "Extended Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_aunt", "Aunt of", "Nibling of", "Extended Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_cousin", "Cousin of", "Cousin of", "Extended Family", true, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_parent_in_law", "Parent-in-law of", "Child-in-law of", "Extended Family", false, RelationType.CUSTOM, true),
        RelationTypeItem("builtin_sibling_in_law", "Sibling-in-law of", "Sibling-in-law of", "Extended Family", true, RelationType.CUSTOM, true),
        // Social / Work / School
        RelationTypeItem("builtin_friend", "Friend of", "Friend of", "Social", true, RelationType.FRIEND_OF, true),
        RelationTypeItem("builtin_classmate", "Classmate of", "Classmate of", "School", true, RelationType.CLASSMATE_OF, true),
        RelationTypeItem("builtin_colleague", "Colleague of", "Colleague of", "Work", true, RelationType.COLLEAGUE_OF, true),
        RelationTypeItem("builtin_mentor", "Mentor of", "Mentee of", "Work", false, RelationType.MENTOR_OF, true),
        RelationTypeItem("builtin_neighbor", "Neighbor of", "Neighbor of", "Social", true, RelationType.NEIGHBOR_OF, true)
    )

    fun filterAndRankRelations(
        query: String,
        allTypes: List<RelationTypeItem>,
        selectedCategory: String? = null,
        recentIds: List<String> = emptyList()
    ): List<RelationTypeItem> {
        val categoryFiltered = if (selectedCategory.isNullOrBlank() || selectedCategory.equals(ALL_CATEGORY, ignoreCase = true)) {
            allTypes
        } else {
            allTypes.filter { it.category.equals(selectedCategory.trim(), ignoreCase = true) }
        }

        val cleanedQuery = normalizeText(query)
        val recentRank = recentIds.distinct().withIndex().associate { it.value to it.index }

        if (cleanedQuery.isEmpty()) {
            val recentsFirst = categoryFiltered
                .filter { recentRank.containsKey(it.id) }
                .sortedBy { recentRank[it.id] ?: Int.MAX_VALUE }
            val recentIdSet = recentsFirst.mapTo(mutableSetOf()) { it.id }
            val rest = categoryFiltered
                .filter { it.id !in recentIdSet }
                .sortedBy { it.forwardLabel.lowercase() }
            return recentsFirst + rest
        }

        val compactQuery = compact(cleanedQuery)
        val expandedTerms = expandAliases(cleanedQuery, compactQuery)

        val scored = mutableListOf<Pair<RelationTypeItem, Int>>()
        for (item in categoryFiltered) {
            val score = matchTier(item, cleanedQuery, compactQuery, expandedTerms) ?: continue
            scored.add(item to score)
        }

        return scored
            .sortedWith(
                compareBy<Pair<RelationTypeItem, Int>>(
                    { it.second },
                    { recentRank[it.first.id] ?: Int.MAX_VALUE },
                    { it.first.forwardLabel.lowercase() }
                )
            )
            .map { it.first }
    }

    private fun matchTier(
        item: RelationTypeItem,
        query: String,
        compactQuery: String,
        expandedTerms: List<String>
    ): Int? {
        val fwd = normalizeText(item.forwardLabel)
        val inv = normalizeText(item.inverseLabel)
        val cat = normalizeText(item.category)
        val fwdCompact = compact(fwd)
        val invCompact = compact(inv)
        val catCompact = compact(cat)
        val fwdClean = fwd.removeSuffix(" of").removeSuffix(" from").trim()
        val invClean = inv.removeSuffix(" of").removeSuffix(" from").trim()

        // Tier 0: Exact label match
        if (fwd == query || inv == query || fwdClean == query || invClean == query ||
            fwdCompact == compactQuery || invCompact == compactQuery ||
            compact(fwdClean) == compactQuery || compact(invClean) == compactQuery
        ) {
            return 0
        }

        // Tier 1: Prefix match on forward or inverse label
        if (fwd.startsWith(query) || inv.startsWith(query) ||
            fwdCompact.startsWith(compactQuery) || invCompact.startsWith(compactQuery)
        ) {
            return 1
        }

        // Tier 2: Word-boundary match across forward, inverse, or category
        val wordPattern = Regex("(^|[\\s\\-])${Regex.escape(query)}")
        if (wordPattern.containsMatchIn(fwd) || wordPattern.containsMatchIn(inv) || wordPattern.containsMatchIn(cat)) {
            return 2
        }

        // Tier 3: Substring or compact match
        if (fwd.contains(query) || inv.contains(query) || cat.contains(query) ||
            fwdCompact.contains(compactQuery) || invCompact.contains(compactQuery) || catCompact.contains(compactQuery)
        ) {
            return 3
        }

        // Tier 4+: Ordered alias / synonym match (primary alias term & forward-label prefix ranked highest)
        var bestAliasScore: Int? = null
        expandedTerms.forEachIndexed { idx, term ->
            val tCompact = compact(term)
            val matches = fwd.contains(term) || inv.contains(term) || cat.contains(term) ||
                fwdCompact.contains(tCompact) || invCompact.contains(tCompact)
            if (matches) {
                val sub = when {
                    fwdClean == term || fwd.startsWith(term) -> 0
                    invClean == term || inv.startsWith(term) -> 1
                    else -> 2
                }
                val score = 4 + idx * 3 + sub
                if (bestAliasScore == null || score < bestAliasScore) {
                    bestAliasScore = score
                }
            }
        }
        if (bestAliasScore != null) {
            return bestAliasScore
        }

        return null
    }

    private fun expandAliases(query: String, compactQuery: String): List<String> {
        val result = linkedSetOf<String>()
        aliasMap[query]?.let { result.addAll(it) }
        aliasMap[compactQuery]?.let { result.addAll(it) }
        return result.toList()
    }

    private fun normalizeText(raw: String): String =
        raw.trim().lowercase().replace(Regex("\\s+"), " ")

    private fun compact(raw: String): String =
        raw.replace(Regex("[\\s\\-]+"), "")
}
