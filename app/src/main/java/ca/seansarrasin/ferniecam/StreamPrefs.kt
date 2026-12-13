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
    private const val KEY_FAVOURITES = "favourite_ids"

    fun localStreams(context: Context): List<CamStream> =
        Streams.parseLocal(prefs(context).getString(KEY_LOCAL, "") ?: "")

    fun saveLocalStreams(context: Context, streams: List<CamStream>) {
        prefs(context).edit()
            .putString(KEY_LOCAL, Streams.serializeLocal(streams.filter { it.removable }))
            .apply()
    }

    /** The favourited stream ids (vc9 star toggles). */
    fun favouriteIds(context: Context): Set<String> =
        Favourites.parse(prefs(context).getString(KEY_FAVOURITES, null))

    fun saveFavouriteIds(context: Context, ids: Set<String>) {
        prefs(context).edit()
            .putString(KEY_FAVOURITES, Favourites.serialize(ids))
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
    fun loadStreams(context: Context, nowMillis: Long): List<CamStream> =
        Streams.merge(loadServerList(context, nowMillis).streams, localStreams(context))

    /**
     * Download the fresh index and resolve it against the cache,
     * reporting where the list came from and whether the fresh fetch
     * failed (vc8: the picker surfaces that instead of failing
     * silently). A usable fresh index replaces the cached copy.
     * Blocking; call off the main thread.
     */
    fun loadServerList(context: Context, nowMillis: Long): Streams.ServerList {
        val freshJson = SnapshotFetcher.download(Streams.indexUrl(nowMillis))
            ?.toString(Charsets.UTF_8)
        val result = Streams.resolveServerList(freshJson, cachedIndexJson(context))
        if (result.source == Streams.ServerListSource.FRESH && freshJson != null) {
            saveIndexJson(context, freshJson)
        }
        return result
    }

    /**
     * The list that can be shown instantly, with no network at all:
     * the cached index if one was ever saved, otherwise the bundled
     * defaults — merged with the user's local streams. The picker
     * renders this first (vc8) so the screen is never held hostage by
     * snapshot downloads.
     */
    fun loadCachedOrDefaults(context: Context): List<CamStream> {
        val cached = cachedIndexJson(context)?.let { Streams.parseIndex(it) }
        val server = if (!cached.isNullOrEmpty()) cached else Streams.DEFAULT_SERVER_STREAMS
        return Streams.merge(server, localStreams(context))
    }

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
