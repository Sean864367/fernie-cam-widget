package ca.seansarrasin.ferniecam

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class FavouritesTest {

    private fun stream(id: String) = CamStream(
        id = id,
        name = id,
        pageUrl = "https://example.com/$id",
        imageUrl = null,
        metaUrl = null,
        removable = false,
    )

    @Test
    fun toggle_addsThenRemoves() {
        val added = Favourites.toggle(emptySet(), "fernie-fox")
        assertEquals(setOf("fernie-fox"), added)
        assertEquals(emptySet<String>(), Favourites.toggle(added, "fernie-fox"))
    }

    @Test
    fun toggle_keepsOthers() {
        val ids = Favourites.toggle(setOf("a", "b"), "c")
        assertEquals(setOf("a", "b", "c"), ids)
        assertEquals(setOf("a", "c"), Favourites.toggle(ids, "b"))
    }

    @Test
    fun serializeParse_roundTrip_sortedStable() {
        val ids = setOf("whoop-up-drive", "fernie-fox", "pass-powderkeg")
        val raw = Favourites.serialize(ids)
        assertEquals("fernie-fox\npass-powderkeg\nwhoop-up-drive", raw)
        assertEquals(ids, Favourites.parse(raw))
    }

    @Test
    fun parse_nullBlankGarbage_emptyOrNormalised() {
        assertTrue(Favourites.parse(null).isEmpty())
        assertTrue(Favourites.parse("").isEmpty())
        assertTrue(Favourites.parse("  \n \n").isEmpty())
        // Duplicates and stray whitespace collapse to a clean set.
        assertEquals(
            setOf("fernie-fox", "fernie-golf"),
            Favourites.parse(" fernie-fox \nfernie-fox\n\nfernie-golf"),
        )
    }

    @Test
    fun serialize_emptySet_emptyString() {
        assertEquals("", Favourites.serialize(emptySet()))
    }

    @Test
    fun filter_onlyFavourites_inStreamOrder() {
        val streams = listOf("fernie-fox", "fernie-golf", "pass-powderkeg").map { stream(it) }
        val favs = Favourites.filter(streams, setOf("pass-powderkeg", "fernie-fox"))
        assertEquals(listOf("fernie-fox", "pass-powderkeg"), favs.map { it.id })
        assertTrue(Favourites.filter(streams, emptySet()).isEmpty())
        // A favourite id whose stream no longer exists is simply absent.
        assertTrue(Favourites.filter(streams, setOf("gone-cam")).isEmpty())
    }
}
