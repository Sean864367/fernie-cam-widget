package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.ZoneId

class StreamsTest {

    private val indexJson = """
        {
          "streams": [
            {
              "id": "fernie-fox",
              "name": "Fernie — Fernie Fox Hotel",
              "page_url": "https://ferniefoxhotel.com/live-fernie-weather/",
              "captured_at_utc": "2026-12-04T11:01:19Z"
            },
            {
              "id": "lizard-range",
              "name": "Lizard Range",
              "page_url": "https://example.com/cam",
              "captured_at_utc": null
            }
          ]
        }
    """.trimIndent()

    @Test
    fun parseIndex_readsAllStreams() {
        val streams = Streams.parseIndex(indexJson)
        assertEquals(2, streams.size)
        assertEquals("fernie-fox", streams[0].id)
        assertEquals("Fernie — Fernie Fox Hotel", streams[0].name)
        assertEquals(
            "https://raw.githubusercontent.com/Sean864367/fernie-cam-widget/snapshot/fernie-fox.jpg",
            streams[0].imageUrl,
        )
        assertEquals(false, streams[0].removable)
    }

    @Test
    fun parseIndex_readsKind_stillPhotoFlagged() {
        // vc7: the grabber publishes each stream's streams.json "kind" in
        // the index; "image" cameras are still photos, never live video.
        val json = """
            {
              "streams": [
                {
                  "id": "turtle-mountain-bellevue",
                  "name": "Turtle Mountain — Bellevue",
                  "page_url": "https://static.ags.aer.ca/files/turtleMountain/Bellevue.jpg",
                  "kind": "image",
                  "captured_at_utc": "2026-12-07T21:01:19Z"
                },
                {
                  "id": "pass-powderkeg",
                  "name": "Pass Powderkeg",
                  "page_url": "https://www.passpowderkeg.com/home/snowcam/",
                  "kind": "hls",
                  "captured_at_utc": "2026-12-07T21:01:19Z"
                }
              ]
            }
        """.trimIndent()
        val streams = Streams.parseIndex(json)
        assertEquals(2, streams.size)
        assertEquals("image", streams[0].kind)
        assertEquals(true, streams[0].isStillPhoto)
        assertEquals("hls", streams[1].kind)
        assertEquals(false, streams[1].isStillPhoto)
    }

    @Test
    fun parseIndex_missingKind_defaultsToLive() {
        // Indexes published before vc7 carry no kind; those streams are
        // the original live ones, so absence must not flag a still.
        val streams = Streams.parseIndex(indexJson)
        assertEquals(2, streams.size)
        assertTrue(streams.none { it.isStillPhoto })
    }

    @Test
    fun parseIndex_malformedReturnsEmpty() {
        assertTrue(Streams.parseIndex("not json at all").isEmpty())
        assertTrue(Streams.parseIndex("").isEmpty())
        assertTrue(Streams.parseIndex("{}").isEmpty())
    }

    @Test
    fun unescape_handlesUnicodeEscapes() {
        // json.dumps writes the em dash as an escape sequence.
        assertEquals("Fernie — Fox", Streams.unescapeJsonString("Fernie \\u2014 Fox"))
        assertEquals("a\"b", Streams.unescapeJsonString("a\\\"b"))
    }

    @Test
    fun merge_serverWinsIdCollisions_localAppended() {
        val server = Streams.parseIndex(indexJson)
        val local = listOf(
            CamStream("fernie-fox", "Duplicate", "https://x", "https://x", null, true),
            CamStream("local-1", "Mine", "https://y", "https://y", null, true),
        )
        val merged = Streams.merge(server, local)
        assertEquals(3, merged.size)
        assertEquals("Fernie — Fernie Fox Hotel", merged[0].name)
        assertEquals("local-1", merged[2].id)
    }

    @Test
    fun resolveActive_fallbacks() {
        val streams = Streams.parseIndex(indexJson)
        assertEquals("lizard-range", Streams.resolveActive(streams, "lizard-range")?.id)
        assertEquals("fernie-fox", Streams.resolveActive(streams, "missing")?.id)
        assertEquals("fernie-fox", Streams.resolveActive(streams, null)?.id)
        assertNull(Streams.resolveActive(emptyList(), "fernie-fox"))
    }

    @Test
    fun localStore_roundTrip() {
        val local = listOf(
            CamStream("local-abc", "My Cam", "https://cam.example/snap.jpg", "https://cam.example/snap.jpg", null, true),
            CamStream("local-def", "Other", "https://example.com/page", "https://example.com/page", null, true),
        )
        val parsed = Streams.parseLocal(Streams.serializeLocal(local))
        assertEquals(2, parsed.size)
        assertEquals("My Cam", parsed[0].name)
        assertEquals(true, parsed[0].removable)
        assertEquals("https://example.com/page", parsed[1].pageUrl)
    }

    @Test
    fun localStore_flattensTabsAndSkipsBadLines() {
        val messy = listOf(
            CamStream("local-x", "Has\tTab\nNewline", "https://z", "https://z", null, true)
        )
        val parsed = Streams.parseLocal(Streams.serializeLocal(messy))
        assertEquals(1, parsed.size)
        assertEquals("Has Tab Newline", parsed[0].name)
        assertTrue(Streams.parseLocal("garbage line without tabs").isEmpty())
        assertTrue(Streams.parseLocal("").isEmpty())
    }

    @Test
    fun parseCapturedAt_validAndInvalid() {
        val json = """{"captured_at_utc": "2026-12-04T11:01:19Z", "mean_luma": 98.9}"""
        assertEquals(Instant.parse("2026-12-04T11:01:19Z"), SnapshotFetcher.parseCapturedAt(json))
        assertNull(SnapshotFetcher.parseCapturedAt("""{"captured_at_utc": "soon"}"""))
        assertNull(SnapshotFetcher.parseCapturedAt("{}"))
        assertNull(SnapshotFetcher.parseCapturedAt(""))
    }

    @Test
    fun labelFormats_inFernieZone() {
        // Fri Dec 4, 2026, 11:01 UTC = 5:01 AM in America/Edmonton
        // (verified against the JDK tzdata: Edmonton offset is -06:00 then).
        val at = Instant.parse("2026-12-04T11:01:19Z")
        assertEquals("Fri Dec 4, 5:01 AM", SnapshotFetcher.timeText(at, ZoneId.of("America/Edmonton")))
    }

    @Test
    fun ageText_boundaries() {
        val now = Instant.parse("2026-12-04T12:00:00Z")
        assertEquals("just now", SnapshotFetcher.ageText(now.minusSeconds(60), now))
        assertEquals("12 min ago", SnapshotFetcher.ageText(now.minusSeconds(12 * 60), now))
        assertEquals("3 h ago", SnapshotFetcher.ageText(now.minusSeconds(3 * 3600), now))
        assertEquals("2 d ago", SnapshotFetcher.ageText(now.minusSeconds(2 * 24 * 3600), now))
    }

    // ------------------------------------------------------------ vc8

    /** The index exactly as published on the snapshot branch on
     *  Dec 8, 2026 (fetched live; names carry \u2014 escapes verbatim). */
    private val realIndexJson = """
{
  "streams": [
    {
      "id": "fernie-fox",
      "name": "Fernie \u2014 Fernie Fox Hotel",
      "page_url": "https://ferniefoxhotel.com/live-fernie-weather/",
      "kind": "angelcam",
      "captured_at_utc": "2026-12-08T00:54:07Z"
    },
    {
      "id": "fernie-golf",
      "name": "Fernie Golf Club",
      "page_url": "http://184.68.127.82:89/mjpg/video.mjpg",
      "kind": "mjpeg",
      "captured_at_utc": "2026-12-08T00:54:46Z"
    },
    {
      "id": "pass-powderkeg",
      "name": "Pass Powderkeg",
      "page_url": "https://www.passpowderkeg.com/home/snowcam/",
      "kind": "hls",
      "captured_at_utc": "2026-12-07T21:30:17Z"
    },
    {
      "id": "lethbridge-water-tower",
      "name": "Lethbridge Water Tower",
      "page_url": "https://hdontap.com/stream/529396/lethbridge-alberta-watertower-live-webcam/",
      "kind": "hls",
      "captured_at_utc": "2026-12-08T00:55:10Z"
    },
    {
      "id": "whoop-up-drive",
      "name": "Whoop-Up Drive",
      "page_url": "https://westlethbridgeweather.com/camera/",
      "kind": "hls",
      "captured_at_utc": "2026-12-08T00:55:15Z"
    },
    {
      "id": "turtle-mountain-south-peak",
      "name": "Turtle Mountain \u2014 South Peak",
      "page_url": "https://static.ags.aer.ca/files/turtleMountain/SouthPeak.jpg",
      "kind": "image",
      "captured_at_utc": "2026-12-08T00:55:16Z"
    },
    {
      "id": "turtle-mountain-bellevue",
      "name": "Turtle Mountain \u2014 Bellevue",
      "page_url": "https://static.ags.aer.ca/files/turtleMountain/Bellevue.jpg",
      "kind": "image",
      "captured_at_utc": "2026-12-08T00:55:16Z"
    },
    {
      "id": "fernie-alpine-griz",
      "name": "Fernie Alpine \u2014 Griz Cam",
      "page_url": "https://skifernie.com/conditions/mountain-cam/",
      "kind": "youtube",
      "captured_at_utc": "2026-12-08T00:55:17Z"
    },
    {
      "id": "fernie-alpine-cedar-bowl",
      "name": "Fernie Alpine \u2014 Cedar Bowl",
      "page_url": "https://skifernie.com/conditions/mountain-cam/",
      "kind": "image",
      "captured_at_utc": "2026-12-08T00:55:18Z"
    },
    {
      "id": "fernie-alpine-lizard-bowl",
      "name": "Fernie Alpine \u2014 Lizard Bowl",
      "page_url": "https://skifernie.com/conditions/mountain-cam/",
      "kind": "youtube",
      "captured_at_utc": "2026-12-08T00:55:19Z"
    },
    {
      "id": "fernie-alpine-white-pass",
      "name": "Fernie Alpine \u2014 White Pass",
      "page_url": "https://skifernie.com/conditions/mountain-cam/",
      "kind": "youtube",
      "captured_at_utc": "2026-12-08T00:55:20Z"
    },
    {
      "id": "st-eugene",
      "name": "St. Eugene Resort",
      "page_url": "https://www.steugene.ca/webcams-weather/",
      "kind": "youtube",
      "captured_at_utc": "2026-12-08T00:55:21Z"
    }
  ]
}
    """.trimIndent()

    @Test
    fun parseIndex_realPublishedIndex_parsesAllTwelve() {
        // Regression test for the vc7 empty-picker bug: the real index
        // the app downloads must parse to all 12 cams (vc12 added
        // St. Eugene), with exactly the three remaining "image" cameras
        // flagged as still photos and the four YouTube live streams
        // flagged as YouTube — never as stills.
        val streams = Streams.parseIndex(realIndexJson)
        assertEquals(12, streams.size)
        assertEquals(
            listOf(
                "fernie-fox", "fernie-golf", "pass-powderkeg",
                "lethbridge-water-tower", "whoop-up-drive",
                "turtle-mountain-south-peak", "turtle-mountain-bellevue",
                "fernie-alpine-griz", "fernie-alpine-cedar-bowl",
                "fernie-alpine-lizard-bowl", "fernie-alpine-white-pass",
                "st-eugene",
            ),
            streams.map { it.id },
        )
        assertEquals("Fernie — Fernie Fox Hotel", streams[0].name)
        assertEquals(3, streams.count { it.isStillPhoto })
        assertEquals(
            setOf(
                "turtle-mountain-south-peak", "turtle-mountain-bellevue",
                "fernie-alpine-cedar-bowl",
            ),
            streams.filter { it.isStillPhoto }.map { it.id }.toSet(),
        )
        assertEquals(
            setOf(
                "fernie-alpine-griz", "fernie-alpine-lizard-bowl",
                "fernie-alpine-white-pass", "st-eugene",
            ),
            streams.filter { it.isYouTube }.map { it.id }.toSet(),
        )
        assertEquals(9, streams.count { !it.isStillPhoto })
    }

    @Test
    fun parseIndex_fieldOrderDoesNotMatter() {
        // The vc7 regex demanded id, name, page_url, kind in that exact
        // order. A real JSON parser must not care.
        val json = """
            {"streams": [
              {"kind": "image", "captured_at_utc": "2026-12-08T00:55:16Z",
               "page_url": "https://example.com/a.jpg", "name": "A Cam", "id": "a-cam"},
              {"page_url": "https://example.com/b", "id": "b-cam",
               "kind": "hls", "name": "B Cam", "extra_field": 42}
            ]}
        """.trimIndent()
        val streams = Streams.parseIndex(json)
        assertEquals(2, streams.size)
        assertEquals("a-cam", streams[0].id)
        assertEquals(true, streams[0].isStillPhoto)
        assertEquals("b-cam", streams[1].id)
        assertEquals(false, streams[1].isStillPhoto)
    }

    @Test
    fun parseIndex_oneBrokenEntry_doesNotEmptyList() {
        val json = """
            {"streams": [
              {"id": "good-1", "name": "Good One", "page_url": "https://example.com/1"},
              {"id": "broken-no-url", "name": "Missing page_url"},
              {"name": "Missing id", "page_url": "https://example.com/2"},
              "not even an object",
              {"id": "good-2", "name": "Good Two", "page_url": "https://example.com/3", "kind": "image"}
            ]}
        """.trimIndent()
        val streams = Streams.parseIndex(json)
        assertEquals(listOf("good-1", "good-2"), streams.map { it.id })
        assertEquals(true, streams[1].isStillPhoto)
    }

    @Test
    fun resolveServerList_freshWins() {
        val result = Streams.resolveServerList(indexJson, realIndexJson)
        assertEquals(Streams.ServerListSource.FRESH, result.source)
        assertEquals(false, result.freshFailed)
        assertEquals(2, result.streams.size)
    }

    @Test
    fun resolveServerList_freshGarbage_fallsBackToCacheAndFlagsFailure() {
        val result = Streams.resolveServerList("not json", indexJson)
        assertEquals(Streams.ServerListSource.CACHE, result.source)
        assertEquals(true, result.freshFailed)
        assertEquals(2, result.streams.size)
    }

    @Test
    fun resolveServerList_freshMissing_fallsBackToCache() {
        val result = Streams.resolveServerList(null, indexJson)
        assertEquals(Streams.ServerListSource.CACHE, result.source)
        assertEquals(true, result.freshFailed)
    }

    @Test
    fun resolveServerList_freshEmptyStreams_countsAsFailure() {
        val result = Streams.resolveServerList("""{"streams": []}""", indexJson)
        assertEquals(Streams.ServerListSource.CACHE, result.source)
        assertEquals(true, result.freshFailed)
    }

    @Test
    fun resolveServerList_nothingUsable_defaultsAndFlagsFailure() {
        val result = Streams.resolveServerList(null, "garbage")
        assertEquals(Streams.ServerListSource.DEFAULT, result.source)
        assertEquals(true, result.freshFailed)
        assertEquals(Streams.DEFAULT_SERVER_STREAMS, result.streams)
    }

    // ---------------------------------------------------- vc14 row tap

    private fun rowStream(kind: String, metaUrl: String?) = CamStream(
        id = "cam-$kind",
        name = "Cam $kind",
        pageUrl = "https://example.com/",
        imageUrl = "https://example.com/cam.jpg",
        metaUrl = metaUrl,
        removable = metaUrl == null,
        kind = kind,
    )

    @Test
    fun rowTap_liveServerCameras_openLivePlayer() {
        // Sean, Dec 21, 2026: pressing the Fernie Fox Hotel camera
        // must go to the live version. Every live server kind does.
        for (kind in listOf("angelcam", "hls", "mjpeg", "youtube", "live")) {
            assertEquals(
                kind,
                Streams.RowTapAction.OPEN_LIVE_PLAYER,
                Streams.rowTapAction(rowStream(kind, "https://example.com/cam.json")),
            )
        }
        assertEquals(
            Streams.RowTapAction.OPEN_LIVE_PLAYER,
            Streams.rowTapAction(Streams.DEFAULT_SERVER_STREAMS[0]),
        )
    }

    @Test
    fun rowTap_stillPhoto_selectOnly() {
        // Stills have no live video to open (vc7); the press selects
        // them for the widget/wallpaper instead.
        assertEquals(
            Streams.RowTapAction.SELECT_ONLY,
            Streams.rowTapAction(
                rowStream(CamStream.KIND_IMAGE, "https://example.com/cam.json")
            ),
        )
    }

    @Test
    fun rowTap_localStream_selectOnly() {
        // User-added streams have no server meta / in-app player;
        // selecting one for the widget must stay possible.
        assertEquals(
            Streams.RowTapAction.SELECT_ONLY,
            Streams.rowTapAction(rowStream(CamStream.KIND_LIVE, null)),
        )
    }
}
