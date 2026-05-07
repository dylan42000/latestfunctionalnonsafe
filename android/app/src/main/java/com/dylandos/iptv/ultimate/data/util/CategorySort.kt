package com.dylandos.iptv.ultimate.data.util

import com.dylandos.iptv.ultimate.data.model.XtreamCategory

/**
 * US / English / North-American priority keywords.
 *
 * If a category name contains any of these tokens (case-insensitive) it is
 * promoted to the front of the list so American / English content is always
 * the first thing users see in Live TV, Movies, Series, and the Guide.
 *
 * Deliberately NOT matching bare "NA" because it would falsely match names
 * like "NBA", "Canal+", "NAT GEO", etc.
 */
private val US_EN_TOKENS = listOf(
    "| US",       // e.g. "Sports | US"
    "| USA",
    "| EN",
    "| ENG",
    "(US)",
    "(USA)",
    "(EN)",
    "(ENG)",
    " US ",
    " USA ",
    " ENG ",
    "ENGLISH",
    "NORTH AMERICA",
    "NORTH AMERICAN",
    "AMERICAN",
    "UNITED STATES",
    // starts-with guards (handled by prefix check below)
)

/** Category names that START with these are also promoted. */
private val US_EN_PREFIXES = listOf(
    "US ", "USA ", "EN ", "ENG ", "US-", "USA-", "EN-",
    "US:", "USA:", "EN:", "ENG:", "US|", "USA|"
)

/** Returns `true` when a category should be sorted to the top. */
fun XtreamCategory.isUsEnPriority(): Boolean {
    val upper = categoryName.uppercase()
    if (US_EN_PREFIXES.any { upper.startsWith(it) }) return true
    if (US_EN_TOKENS.any { upper.contains(it) }) return true
    // Exact single-word match for very short names like "US", "EN", "ENG", "USA"
    if (upper.trim() in setOf("US", "USA", "EN", "ENG", "ENGLISH", "AMERICAN")) return true
    return false
}

/**
 * Sorts a category list so US/English/NA entries come first (preserving
 * relative order within each group), followed by everything else.
 *
 * @param hiddenCategoryIds  set of category_id strings to remove entirely
 * @param usEnFirst          when `true` the US/EN promotion is applied
 */
fun sortCategories(
    categories: List<XtreamCategory>,
    hiddenCategoryIds: Set<String> = emptySet(),
    usEnFirst: Boolean = true
): List<XtreamCategory> {
    val visible = if (hiddenCategoryIds.isEmpty()) categories
                  else categories.filter { it.categoryId !in hiddenCategoryIds }
    return if (!usEnFirst) visible
    else {
        val priority = visible.filter { it.isUsEnPriority() }
        val rest     = visible.filter { !it.isUsEnPriority() }
        priority + rest
    }
}
