package ca.seansarrasin.ferniecam

/**
 * Stream model + pure list logic (no Android APIs; JVM-unit-tested).
 *
 * Two kinds of streams:
 *  - Server streams: frames are extracted server-side (GitHub Actions) and
 *    published to the repo's `snapshot` branch as <id>.jpg + <id>.json,
 *    listed in index.json. The Fernie Fox Hotel cam is the preloaded one.
 *  - Local streams: added by the user in the app (name + URL). If the URL is
 *    a snapshot image the app fetches it directly; if it is a webpage the
 *    widget shows a tap-through placeholder — webpage streams only get real
 *    frames once they are added to the server-side streams.json config.
 */
data class CamStream(
    val id: String,
    val name: String,
    val pageUrl: String,
    val imageUrl: String?,
    val metaUrl: String?,
    val removable: Boolean,
    /** Source kind from streams.json ("angelcam"/"hls"/"mjpeg"/"image"). */
    val kind: String = KIND_LIVE,
) {
    /**
     * True for the still-photo cameras (kind "image"): they republish a
     * still JPEG periodically and have NO live video. The UI must label
     * them as still photos, never as live (Sean's vc7 ruling, Dec 7,
     * 2026 — the six stills stay in the app only while honestly labelled).
     */
    val isStillPhoto: Boolean get() = kind == KIND_IMAGE

    companion object {
        /** streams.json kind for still-photo cameras. */
        const val KIND_IMAGE = "image"

        /** Default for entries that carry no kind: a live video stream. */
        const val KIND_LIVE = "live"
    }
}

object Streams {

    const val SNAPSHOT_BASE =
        "https://raw.githubusercontent.com/Sean864367/fernie-cam-widget/snapshot"

    val DEFAULT_SERVER_STREAMS: List<CamStream> = listOf(
        CamStream(
            id = "fernie-fox",
            name = "Fernie — Fernie Fox Hotel",
            pageUrl = "https://ferniefoxhotel.com/live-fernie-weather/",
            imageUrl = "$SNAPSHOT_BASE/fernie-fox.jpg",
            metaUrl = "$SNAPSHOT_BASE/fernie-fox.json",
            removable = false,
        )
    )

    fun indexUrl(nowMillis: Long): String = "$SNAPSHOT_BASE/index.json?t=$nowMillis"

    /** Undo JSON string escapes (\" \\ \/ \n \t \uXXXX) produced by json.dumps. */
    fun unescapeJsonString(s: String): String {
        val out = StringBuilder()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '\\' && i + 1 < s.length) {
                when (val n = s[i + 1]) {
                    'n' -> { out.append('\n'); i += 2 }
                    't' -> { out.append('\t'); i += 2 }
                    'r' -> { out.append('\r'); i += 2 }
                    'u' -> {
                        if (i + 5 < s.length + 1 && i + 6 <= s.length) {
                            val hex = s.substring(i + 2, i + 6)
                            val code = hex.toIntOrNull(16)
                            if (code != null) { out.append(code.toChar()); i += 6 } else { out.append(n); i += 2 }
                        } else { out.append(n); i += 2 }
                    }
                    else -> { out.append(n); i += 2 }
                }
            } else {
                out.append(c); i += 1
            }
        }
        return out.toString()
    }

    private val INDEX_ENTRY = Regex(
        "\\{\\s*\"id\"\\s*:\\s*\"([^\"]+)\"\\s*,\\s*\"name\"\\s*:\\s*\"([^\"]+)\"\\s*," +
            "\\s*\"page_url\"\\s*:\\s*\"([^\"]+)\"" +
            "(?:\\s*,\\s*\"kind\"\\s*:\\s*\"([^\"]+)\")?"
    )

    /** Parse the server index.json into server streams. Malformed input → empty list. */
    fun parseIndex(json: String): List<CamStream> {
        return try {
            INDEX_ENTRY.findAll(json).map { m ->
                val id = unescapeJsonString(m.groupValues[1])
                CamStream(
                    id = id,
                    name = unescapeJsonString(m.groupValues[2]),
                    pageUrl = unescapeJsonString(m.groupValues[3]),
                    imageUrl = "$SNAPSHOT_BASE/$id.jpg",
                    metaUrl = "$SNAPSHOT_BASE/$id.json",
                    removable = false,
                    kind = m.groupValues.getOrNull(4)?.takeIf { it.isNotEmpty() }
                        ?.let { unescapeJsonString(it) }
                        ?: CamStream.KIND_LIVE,
                )
            }.toList()
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Server streams first (they win id collisions), then local streams. */
    fun merge(server: List<CamStream>, local: List<CamStream>): List<CamStream> {
        val serverIds = server.map { it.id }.toSet()
        return server + local.filter { it.id !in serverIds }
    }

    /** The stream the widget should show: the selected one, else the first available. */
    fun resolveActive(streams: List<CamStream>, activeId: String?): CamStream? =
        streams.firstOrNull { it.id == activeId } ?: streams.firstOrNull()

    // ------------------------------------------------------------ local store
    // Local streams persist as one line each: id \t name \t url
    // (tabs/newlines in user input are flattened on save).

    private fun flatten(s: String): String =
        s.replace('\t', ' ').replace('\n', ' ').replace('\r', ' ').trim()

    fun serializeLocal(streams: List<CamStream>): String =
        streams.joinToString("\n") { "${flatten(it.id)}\t${flatten(it.name)}\t${flatten(it.pageUrl)}" }

    fun parseLocal(raw: String): List<CamStream> {
        if (raw.isBlank()) return emptyList()
        return raw.split("\n").mapNotNull { line ->
            val parts = line.split("\t")
            if (parts.size != 3) return@mapNotNull null
            val (id, name, url) = parts
            if (id.isBlank() || url.isBlank()) return@mapNotNull null
            CamStream(
                id = id,
                name = if (name.isBlank()) url else name,
                pageUrl = url,
                imageUrl = url, // app tries it as an image; webpages fall back to placeholder
                metaUrl = null,
                removable = true,
            )
        }
    }

    /** A URL the app can attempt as a direct frame source. */
    fun isHttpUrl(s: String): Boolean =
        s.startsWith("https://") || s.startsWith("http://")
}
