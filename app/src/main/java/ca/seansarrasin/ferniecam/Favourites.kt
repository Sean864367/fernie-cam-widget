package ca.seansarrasin.ferniecam

/**
 * Favourite-camera logic (no Android APIs; JVM-unit-tested).
 *
 * vc9: each camera row carries a star toggle; the favourited ids
 * persist in SharedPreferences (glue in StreamPrefs) and the
 * Favourites tab lists only those streams. Ids are stored as one
 * newline-joined, sorted string — the same plain-text style as the
 * local-stream store in Streams.
 */
object Favourites {

    /** Add [id] when absent, remove it when present. */
    fun toggle(ids: Set<String>, id: String): Set<String> =
        if (id in ids) ids - id else ids + id

    /** Stable storage form: sorted, one id per line. */
    fun serialize(ids: Set<String>): String =
        ids.map { it.trim() }.filter { it.isNotEmpty() }.sorted().joinToString("\n")

    /** Inverse of [serialize]; tolerant of null, blanks and duplicates. */
    fun parse(raw: String?): Set<String> {
        if (raw.isNullOrBlank()) return emptySet()
        return raw.split("\n").map { it.trim() }.filter { it.isNotEmpty() }.toSet()
    }

    /** The favourited streams, in the order they appear in [streams]. */
    fun filter(streams: List<CamStream>, ids: Set<String>): List<CamStream> =
        streams.filter { it.id in ids }
}
