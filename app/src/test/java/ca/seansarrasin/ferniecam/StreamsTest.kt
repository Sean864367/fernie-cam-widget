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
}
