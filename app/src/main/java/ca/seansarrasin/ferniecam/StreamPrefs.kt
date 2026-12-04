package ca.seansarrasin.ferniecam

import android.content.Context

/** SharedPreferences glue: local (user-added) streams, the active stream id,
 *  and a cached copy of the server index so the widget works offline. */
object StreamPrefs {

    private const val PREFS = "streams"

    /** The preferences file name (the wallpaper engine listens on it). */
    const val PREFS_NAME = PREFS
    private const val KEY_LOCAL = "local_streams"
    private const val KEY_ACTIVE = "active_id"
    private const val KEY_INDEX = "server_index_json"

    fun localStreams(context: Context): List<CamStream> =
        Streams.parseLocal(prefs(context).getString(KEY_LOCAL, "") ?: "")

    fun saveLocalStreams(context: Context, streams: List<CamStream>) {
        prefs(context).edit()
            .putString(KEY_LOCAL, Streams.serializeLocal(streams.filter { it.removable }))
            .apply()
    }

    fun activeId(context: Context): String? =
        prefs(context).getString(KEY_ACTIVE, null)

    fun setActiveId(context: Context, id: String) {
        prefs(context).edit().putString(KEY_ACTIVE, id).apply()
    }

    fun cachedIndexJson(context: Context): String? =
        prefs(context).getString(KEY_INDEX, null)

    fun saveIndexJson(context: Context, json: String) {
        prefs(context).edit().putString(KEY_INDEX, json).apply()
    }

    /**
     * The merged stream list: fresh server index if it can be fetched,
     * otherwise the cached index, otherwise the bundled defaults — always
     * merged with the user's local streams. Blocking; call off the main thread.
     */
    fun loadStreams(context: Context, nowMillis: Long): List<CamStream> {
        val freshJson = SnapshotFetcher.download(Streams.indexUrl(nowMillis))
            ?.toString(Charsets.UTF_8)
        val serverStreams: List<CamStream> = when {
            freshJson != null && Streams.parseIndex(freshJson).isNotEmpty() -> {
                saveIndexJson(context, freshJson)
                Streams.parseIndex(freshJson)
            }
            else -> {
                val cached = cachedIndexJson(context)
                val parsed = cached?.let { Streams.parseIndex(it) } ?: emptyList()
                if (parsed.isNotEmpty()) parsed else Streams.DEFAULT_SERVER_STREAMS
            }
        }
        return Streams.merge(serverStreams, localStreams(context))
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
