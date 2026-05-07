package com.dylandos.iptv.ultimate.data.filter

import android.content.Context
import androidx.datastore.preferences.core.*
import com.dylandos.iptv.ultimate.data.model.XtreamCategory
import com.dylandos.iptv.ultimate.data.model.XtreamChannel
import com.dylandos.iptv.ultimate.data.model.XtreamMovie
import com.dylandos.iptv.ultimate.data.model.XtreamSeries
import com.dylandos.iptv.ultimate.ui.screens.settings.dataStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * DYLANDOS IPTV ULTIMATE — Content Filter Repository
 *
 * Filters channels, movies, and series by IPTV stream-name prefix.
 *
 * Common prefix formats:
 *   US|  USA|  UK|  GB|  CA|  AU|  EN|  ENG|  NA|  [US]  (US)  US:
 *
 * Two modes:
 *   WHITELIST — only show streams whose prefix is in the allowed set
 *   BLACKLIST — hide streams whose prefix is in the blocked set
 *
 * "Show untagged" controls streams with no detectable prefix.
 *
 * Usage — call filterChannels / filterMovies / filterSeries in your ViewModel
 * after the raw list comes back from the Xtream API.
 */
@Singleton
class ContentFilterRepository @Inject constructor(
    @ApplicationContext private val context: Context
) {

    companion object {
        // English / North America default whitelist for US users
        val DEFAULT_EN_PREFIXES: Set<String> = setOf(
            "US|", "USA|", "US:", "[US]", "(US)",
            "EN|", "ENG|", "ENGLISH|",
            "NA|", "NAM|",
            "CA|", "CAN|",
            "AU|", "AUS|",
            "NZ|",
            "UK|", "GB|", "GBR|",
            "IE|"
        )

        /** Full set of known prefixes for auto-detection UI */
        val KNOWN_PREFIXES: Set<String> = setOf(
            "US|", "USA|", "EN|", "ENG|", "NA|", "CA|", "UK|", "GB|",
            "AU|", "NZ|", "IE|", "FR|", "FRA|", "DE|", "DEU|", "GER|",
            "ES|", "ESP|", "SPA|", "PT|", "POR|", "IT|", "ITA|",
            "MX|", "MEX|", "AR|", "ARG|", "BR|", "BRA|",
            "NL|", "HOL|", "BE|", "CH|", "AT|",
            "PL|", "POL|", "CZ|", "SK|", "HU|", "RO|",
            "RU|", "RUS|", "UA|", "BY|",
            "TR|", "TUR|", "GR|", "RS|", "HR|", "BA|",
            "SE|", "SWE|", "NO|", "NOR|", "DK|", "DEN|", "FI|", "FIN|",
            "IN|", "IND|", "PK|", "PAK|", "BD|", "LK|",
            "AE|", "UAE|", "SA|", "SAU|", "KW|", "QA|", "BH|", "OM|",
            "EG|", "MA|", "DZ|", "TN|", "LY|",
            "NG|", "GH|", "KE|", "ZA|", "ZAF|",
            "JP|", "JPN|", "KR|", "KOR|", "CN|", "CHN|", "TW|", "HK|",
            "TH|", "VN|", "PH|", "ID|", "MY|", "SG|",
            "IL|", "ISR|", "IR|", "IRN|"
        )

        private val KEY_FILTER_ENABLED  = booleanPreferencesKey("content_filter_enabled")
        private val KEY_FILTER_MODE     = stringPreferencesKey("content_filter_mode")   // WHITELIST | BLACKLIST
        private val KEY_ALLOWED_PREFIXES = stringPreferencesKey("content_filter_allowed")
        private val KEY_BLOCKED_PREFIXES = stringPreferencesKey("content_filter_blocked")
        private val KEY_SHOW_UNTAGGED   = booleanPreferencesKey("content_filter_show_untagged")
    }

    // ── Settings Flow ──────────────────────────────────────────────────────────

    val filterSettings: Flow<FilterSettings> = context.dataStore.data.map { prefs ->
        FilterSettings(
            isEnabled = prefs[KEY_FILTER_ENABLED] ?: false,
            mode = try {
                FilterMode.valueOf(prefs[KEY_FILTER_MODE] ?: FilterMode.WHITELIST.name)
            } catch (_: IllegalArgumentException) { FilterMode.WHITELIST },
            allowedPrefixes = (prefs[KEY_ALLOWED_PREFIXES] ?: DEFAULT_EN_PREFIXES.joinToString(","))
                .split(",").filter { it.isNotBlank() }.toSet(),
            blockedPrefixes = (prefs[KEY_BLOCKED_PREFIXES] ?: "")
                .split(",").filter { it.isNotBlank() }.toSet(),
            showUntagged = prefs[KEY_SHOW_UNTAGGED] ?: true
        )
    }

    suspend fun saveSettings(settings: FilterSettings) {
        context.dataStore.edit { prefs ->
            prefs[KEY_FILTER_ENABLED]  = settings.isEnabled
            prefs[KEY_FILTER_MODE]     = settings.mode.name
            prefs[KEY_ALLOWED_PREFIXES] = settings.allowedPrefixes.joinToString(",")
            prefs[KEY_BLOCKED_PREFIXES] = settings.blockedPrefixes.joinToString(",")
            prefs[KEY_SHOW_UNTAGGED]   = settings.showUntagged
        }
    }

    // ── Filtering ─────────────────────────────────────────────────────────────

    /** Filter a list of live TV channels. Returns all if filter is disabled. */
    suspend fun filterChannels(channels: List<XtreamChannel>): List<XtreamChannel> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return channels
        return channels.filter { matchesFilter(it.name, settings) }
    }

    /** Filter a list of movies. Returns all if filter is disabled. */
    suspend fun filterMovies(movies: List<XtreamMovie>): List<XtreamMovie> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return movies
        return movies.filter { matchesFilter(it.name, settings) }
    }

    /** Filter a list of series. Returns all if filter is disabled. */
    suspend fun filterSeries(series: List<XtreamSeries>): List<XtreamSeries> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return series
        return series.filter { matchesFilter(it.name, settings) }
    }

    /** Filter a category list — removes categories whose name prefix doesn't match. */
    suspend fun filterCategories(categories: List<XtreamCategory>): List<XtreamCategory> {
        val settings = filterSettings.first()
        if (!settings.isEnabled) return categories
        return categories.filter { matchesFilter(it.categoryName, settings) }
    }

    /**
     * Scans a list of channel/stream names and returns a map of
     * detected prefix → count, sorted by count descending.
     * Used by the Filter Setup UI to show only prefixes present in the user's list.
     */
    fun detectPrefixes(names: List<String>): Map<String, Int> {
        val counts = mutableMapOf<String, Int>()
        names.forEach { name ->
            val prefix = extractPrefix(name)
            if (prefix != null) counts[prefix] = (counts[prefix] ?: 0) + 1
        }
        return counts.entries
            .sortedByDescending { it.value }
            .associate { it.key to it.value }
    }

    // ── Private helpers ────────────────────────────────────────────────────────

    private fun matchesFilter(name: String, settings: FilterSettings): Boolean {
        val prefix = extractPrefix(name)
        return if (prefix == null) {
            settings.showUntagged
        } else {
            when (settings.mode) {
                FilterMode.WHITELIST -> settings.allowedPrefixes.any { it.equals(prefix, ignoreCase = true) }
                FilterMode.BLACKLIST -> settings.blockedPrefixes.none { it.equals(prefix, ignoreCase = true) }
            }
        }
    }

    private val rePipe    = Regex("^([A-Z]{2,4})\\|",     RegexOption.IGNORE_CASE)
    private val reColon   = Regex("^([A-Z]{2,4}):",       RegexOption.IGNORE_CASE)
    private val reBracket = Regex("^\\[([A-Z]{2,4})\\]",  RegexOption.IGNORE_CASE)
    private val reParen   = Regex("^\\(([A-Z]{2,4})\\)",  RegexOption.IGNORE_CASE)

    internal fun extractPrefix(name: String): String? {
        if (name.isBlank()) return null
        rePipe.find(name)?.let    { return it.groupValues[1].uppercase() + "|" }
        reColon.find(name)?.let   { return it.groupValues[1].uppercase() + ":" }
        reBracket.find(name)?.let { return "[${it.groupValues[1].uppercase()}]" }
        reParen.find(name)?.let   { return "(${it.groupValues[1].uppercase()})" }
        return null
    }
}

// ── Data classes ────────────────────────────────────────────────────────────

data class FilterSettings(
    val isEnabled: Boolean = false,
    val mode: FilterMode = FilterMode.WHITELIST,
    val allowedPrefixes: Set<String> = ContentFilterRepository.DEFAULT_EN_PREFIXES,
    val blockedPrefixes: Set<String> = emptySet(),
    val showUntagged: Boolean = true
)

enum class FilterMode { WHITELIST, BLACKLIST }
