package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CamAreasTest {

    private fun stream(id: String, removable: Boolean = false) = CamStream(
        id = id,
        name = id,
        pageUrl = "https://example.com/$id",
        imageUrl = null,
        metaUrl = null,
        removable = removable,
    )

    /** The real published list, in streams.json order (vc12: 12 cams). */
    private val realTwelve = listOf(
        "fernie-fox", "fernie-golf", "pass-powderkeg",
        "lethbridge-water-tower", "whoop-up-drive",
        "turtle-mountain-south-peak", "turtle-mountain-bellevue",
        "fernie-alpine-griz", "fernie-alpine-cedar-bowl",
        "fernie-alpine-lizard-bowl", "fernie-alpine-white-pass",
        "st-eugene",
    ).map { stream(it) }

    @Test
    fun group_realTwelve_fern6Crowsnest3Lethbridge2Cranbrook1() {
        val groups = CamAreas.group(realTwelve)
        assertEquals(
            listOf("Fernie", "Crowsnest Pass", "Lethbridge", "Cranbrook"),
            groups.map { it.title },
        )
        assertEquals(6, groups[0].streams.size)
        assertEquals(3, groups[1].streams.size)
        assertEquals(2, groups[2].streams.size)
        assertEquals(1, groups[3].streams.size)
        assertEquals("st-eugene", groups[3].streams[0].id)
    }

    @Test
    fun group_preservesInputOrderWithinArea() {
        val groups = CamAreas.group(realTwelve)
        assertEquals(
            listOf(
                "fernie-fox", "fernie-golf", "fernie-alpine-griz",
                "fernie-alpine-cedar-bowl", "fernie-alpine-lizard-bowl",
                "fernie-alpine-white-pass",
            ),
            groups[0].streams.map { it.id },
        )
        assertEquals(
            listOf(
                "pass-powderkeg", "turtle-mountain-south-peak",
                "turtle-mountain-bellevue",
            ),
            groups[1].streams.map { it.id },
        )
    }

    @Test
    fun group_emptyList_noGroups() {
        assertTrue(CamAreas.group(emptyList()).isEmpty())
    }

    @Test
    fun group_localStream_yourCameras_lastGroup() {
        val groups = CamAreas.group(realTwelve + stream("local-ab12cd34", removable = true))
        assertEquals("Your cameras", groups.last().title)
        assertEquals(listOf("local-ab12cd34"), groups.last().streams.map { it.id })
    }

    @Test
    fun group_unknownId_moreCameras_neverDropped() {
        val groups = CamAreas.group(listOf(stream("some-future-cam")))
        assertEquals(1, groups.size)
        assertEquals("More cameras", groups[0].title)
        assertEquals("some-future-cam", groups[0].streams[0].id)
    }

    @Test
    fun areaTitleFor_knownPrefixes() {
        assertEquals("Fernie", CamAreas.areaTitleFor(stream("fernie-golf")))
        assertEquals("Crowsnest Pass", CamAreas.areaTitleFor(stream("pass-powderkeg")))
        assertEquals("Crowsnest Pass", CamAreas.areaTitleFor(stream("turtle-mountain-bellevue")))
        assertEquals("Lethbridge", CamAreas.areaTitleFor(stream("lethbridge-water-tower")))
        assertEquals("Lethbridge", CamAreas.areaTitleFor(stream("whoop-up-drive")))
        assertEquals("Cranbrook", CamAreas.areaTitleFor(stream("st-eugene")))
    }
}
