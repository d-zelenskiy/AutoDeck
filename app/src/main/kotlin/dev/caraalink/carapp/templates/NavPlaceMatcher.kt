package dev.caraalink.carapp.templates

/**
 * Pure place-name matching for the dashboard's Home/Work shortcuts: after a hosted navigation
 * app receives a `geo:` intent, the runtime looks for the matching saved place in its templates
 * (and optionally the route-start button afterwards).
 */
internal object NavPlaceMatcher {
    enum class PlaceKind { HOME, WORK }

    private val HOME_SYNONYMS = setOf("дом", "домой", "home")
    private val WORK_SYNONYMS = setOf("работа", "work", "на работу")

    private val ROUTE_START_LABELS = setOf(
        // English
        "start", "start navigation", "start route", "start driving", "navigate", "go",
        "let's go", "lets go", "begin", "begin navigation", "route", "build route",
        "directions", "drive", "drive now",
        // Russian
        "начать", "начать маршрут", "начать навигацию", "начать движение", "поехали",
        "поехать", "поехать!", "в путь", "старт", "маршрут", "строить маршрут",
        "построить маршрут", "проложить маршрут", "навигация", "ехать", "поехали!",
        "далее",
    )

    private val SEPARATORS = Regex("[•·|]")
    private val SPACES = Regex("\\s+")

    /**
     * Normalizes a template label or shortcut query: lowercase, take the meaningful segment
     * around bullet/pipe decorations ("• Home | 12 min" → "home"), collapse whitespace and drop
     * trailing exclamation/ellipsis punctuation.
     */
    fun normalize(raw: String): String {
        val segment = raw.split(SEPARATORS).asSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
        return segment.lowercase()
            .replace(SPACES, " ")
            .trim()
            .trimEnd('.', '!', '…')
            .trim()
    }

    private fun homeCandidates(label: String): Set<String> =
        HOME_SYNONYMS + normalize(label).takeIf { it.isNotEmpty() }.let { setOfNotNull(it) }

    private fun workCandidates(label: String): Set<String> =
        WORK_SYNONYMS + normalize(label).takeIf { it.isNotEmpty() }.let { setOfNotNull(it) }

    /** Which saved place a shortcut query targets, if any (by localized label or synonyms). */
    fun placeKind(query: String, homeLabel: String, workLabel: String): PlaceKind? {
        val q = normalize(query)
        if (q.isEmpty()) return null
        return when {
            q in homeCandidates(homeLabel) -> PlaceKind.HOME
            q in workCandidates(workLabel) -> PlaceKind.WORK
            else -> null
        }
    }

    /**
     * Home/Work match only exact candidates (so "Дом культуры" is never Home); generic places
     * match exactly or by containment in either direction once both strings are at least 4 chars.
     */
    fun matches(label: String, query: String, homeLabel: String, workLabel: String): Boolean {
        val l = normalize(label)
        val q = normalize(query)
        if (l.isEmpty() || q.isEmpty()) return false
        when (placeKind(q, homeLabel, workLabel)) {
            PlaceKind.HOME -> return l in homeCandidates(homeLabel)
            PlaceKind.WORK -> return l in workCandidates(workLabel)
            null -> Unit
        }
        if (l == q) return true
        if (l.length < 4 || q.length < 4) return false
        return l.contains(q) || q.contains(l)
    }

    /** True for route-start/navigate button labels (EN/RU). */
    fun isRouteStart(label: String): Boolean {
        val l = normalize(label)
        return l.isNotEmpty() && l in ROUTE_START_LABELS
    }
}
