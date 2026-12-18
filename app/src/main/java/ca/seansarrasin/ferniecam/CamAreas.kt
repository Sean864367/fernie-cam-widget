package ca.seansarrasin.ferniecam

/**
 * Area grouping for the camera picker (no Android APIs; JVM-unit-tested).
 *
 * vc9: the picker groups the server cameras under their areas —
 * Fernie (6), Crowsnest Pass (3), Lethbridge (2) — instead of one flat
 * list. vc12 adds Cranbrook (1: St. Eugene Resort). The area comes
 * from the stream id, which the server config (streams.json) controls;
 * user-added streams form "Your cameras" and any future id that
 * matches nothing lands in "More cameras" — a stream is never dropped
 * for not matching a known area.
 */
object CamAreas {

    const val FERNIE = "Fernie"
    const val CROWSNEST_PASS = "Crowsnest Pass"
    const val LETHBRIDGE = "Lethbridge"
    const val CRANBROOK = "Cranbrook"
    const val YOUR_CAMERAS = "Your cameras"
    const val MORE_CAMERAS = "More cameras"

    /** Display order of the area sections. */
    private val ORDER =
        listOf(FERNIE, CROWSNEST_PASS, LETHBRIDGE, CRANBROOK, YOUR_CAMERAS, MORE_CAMERAS)

    data class Group(val title: String, val streams: List<CamStream>)

    fun areaTitleFor(stream: CamStream): String = when {
        stream.removable -> YOUR_CAMERAS
        stream.id.startsWith("fernie-") -> FERNIE
        stream.id.startsWith("pass-") -> CROWSNEST_PASS
        stream.id.startsWith("turtle-mountain-") -> CROWSNEST_PASS
        stream.id.startsWith("lethbridge-") -> LETHBRIDGE
        stream.id.startsWith("whoop-up-") -> LETHBRIDGE
        stream.id.startsWith("st-eugene") -> CRANBROOK
        else -> MORE_CAMERAS
    }

    /**
     * Group [streams] by area in display order, preserving the input
     * order inside each area. Empty areas are omitted. O(n).
     */
    fun group(streams: List<CamStream>): List<Group> {
        val byTitle = LinkedHashMap<String, MutableList<CamStream>>()
        for (stream in streams) {
            byTitle.getOrPut(areaTitleFor(stream)) { mutableListOf() }.add(stream)
        }
        return ORDER.mapNotNull { title ->
            byTitle[title]?.let { Group(title, it.toList()) }
        }
    }
}
