package ca.seansarrasin.ferniecam

import org.json.JSONObject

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
     * 2026 — the stills stay in the app only while honestly labelled).
     */
    val isStillPhoto: Boolean get() = kind == KIND_IMAGE

    /**
     * True for the YouTube live-stream cameras (kind "youtube", vc12):
     * genuine live video, played in-app through the embedded YouTube
     * player (see YoutubeLive / PlayerActivity). Their published
     * snapshot is the stream's current live thumbnail, grabbed
     * server-side. They are LIVE cameras for labelling purposes.
     */
    val isYouTube: Boolean get() = kind == KIND_YOUTUBE

    companion object {
        /** streams.json kind for still-photo cameras. */
        const val KIND_IMAGE = "image"

        /** streams.json kind for YouTube live-stream cameras (vc12). */
        const val KIND_YOUTUBE = "youtube"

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

    /**
     * Parse the server index.json into server streams.
     *
     * vc8: this is a real JSON parse (org.json), per entry. The vc7-and-
     * earlier hand-rolled regex demanded the fields in one exact order
     * (id, name, page_url, kind) — any grabber-side field reordering or
     * insertion would have silently produced an empty list. Here the
     * field order does not matter, unknown fields are ignored, and one
     * malformed entry is skipped instead of emptying the whole list.
     * Only wholly unparseable input (or a missing/empty "streams"
     * array) yields an empty list.
     */
    fun parseIndex(json: String): List<CamStream> {
        return try {
            val entries = JSONObject(json).optJSONArray("streams")
                ?: return emptyList()
            val out = ArrayList<CamStream>(entries.length())
            for (i in 0 until entries.length()) {
                val entry = entries.optJSONObject(i) ?: continue
                try {
                    val id = entry.optString("id").trim()
                    val pageUrl = entry.optString("page_url").trim()
                    if (id.isEmpty() || pageUrl.isEmpty()) continue
                    val name = entry.optString("name").trim()
                    val kind = entry.optString("kind").trim()
                    out += CamStream(
                        id = id,
                        name = if (name.isEmpty()) id else name,
                        pageUrl = pageUrl,
                        imageUrl = "$SNAPSHOT_BASE/$id.jpg",
                        metaUrl = "$SNAPSHOT_BASE/$id.json",
                        removable = false,
                        kind = if (kind.isEmpty()) CamStream.KIND_LIVE else kind,
                    )
                } catch (e: Exception) {
                    // One bad entry must never empty the whole list.
                    continue
                }
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** Where the server stream list came from. */
    enum class ServerListSource { FRESH, CACHE, DEFAULT }

    /**
     * The resolved server list plus its provenance. [freshFailed] is
     * true when the freshly downloaded index was missing, unparseable
     * or empty — the picker shows a visible error (with retry) in that
     * case instead of failing silently (vc8).
     */
    data class ServerList(
        val streams: List<CamStream>,
        val source: ServerListSource,
        val freshFailed: Boolean,
    )

    /**
     * Pick the server list: a usable fresh index wins; otherwise the
     * cached index; otherwise the bundled defaults. Pure logic so the
     * fallback ladder is unit-tested off-device.
     */
    fun resolveServerList(freshJson: String?, cachedJson: String?): ServerList {
        val fresh = freshJson?.let { parseIndex(it) } ?: emptyList()
        if (fresh.isNotEmpty()) {
            return ServerList(fresh, ServerListSource.FRESH, freshFailed = false)
        }
        val cached = cachedJson?.let { parseIndex(it) } ?: emptyList()
        if (cached.isNotEmpty()) {
            return ServerList(cached, ServerListSource.CACHE, freshFailed = true)
        }
        return ServerList(DEFAULT_SERVER_STREAMS, ServerListSource.DEFAULT, freshFailed = true)
    }

    /** Server streams first (they win id collisions), then local streams. */
    fun merge(server: List<CamStream>, local: List<CamStream>): List<CamStream> {
        val serverIds = server.map { it.id }.toSet()
        return server + local.filter { it.id !in serverIds }
    }

    /** The stream the widget should show: the selected one, else the first available. */
    fun resolveActive(streams: List<CamStream>, activeId: String?): CamStream? =
        streams.firstOrNull { it.id == activeId } ?: streams.firstOrNull()

    /** What pressing a camera's row in the picker does (vc14). */
    enum class RowTapAction { OPEN_LIVE_PLAYER, SELECT_ONLY }

    /**
     * vc14 (Sean, Dec 21, 2026: the Fernie Fox Hotel camera "is still
     * not going to the live version when I press the tab"): pressing a
     * live camera's row opens its live player immediately — vc13 made
     * the player start fast but left the row press as select-only, so
     * the press itself never went live; only the small LIVE badge and
     * the hero picture opened the player. Still-photo cameras keep
     * select-only (they have no live video to open — vc7 honest
     * labelling; their badge/hero still opens the source page), and
     * user-added local streams keep select-only (no server meta, so
     * no in-app player; selecting one for the widget must stay
     * possible). The caller still makes the pressed camera the
     * widget/wallpaper camera before opening the player.
     */
    fun rowTapAction(stream: CamStream): RowTapAction =
        if (!stream.isStillPhoto && stream.metaUrl != null) {
            RowTapAction.OPEN_LIVE_PLAYER
        } else {
            RowTapAction.SELECT_ONLY
        }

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
