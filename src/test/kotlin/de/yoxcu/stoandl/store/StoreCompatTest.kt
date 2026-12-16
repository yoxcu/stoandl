package de.yoxcu.stoandl.store

import io.rebble.libpebblecommon.metadata.WatchType
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** A watch fits an app when it runs one of the app's builds, by libpebble3's variant table: not only its own board. */
class StoreCompatTest {
    @Test
    fun `a watch runs the builds of the boards its variants name`() {
        assertEquals(true, StoreCompat.fits(WatchType.EMERY, listOf("basalt")), "Time 2 runs a basalt build")
        assertEquals(true, StoreCompat.fits(WatchType.EMERY, listOf("aplite")), "and an aplite one")
        assertEquals(false, StoreCompat.fits(WatchType.EMERY, listOf("chalk", "gabbro")))
        assertEquals(true, StoreCompat.fits(WatchType.FLINT, listOf("diorite")), "Pebble 2 Duo runs diorite")
        assertEquals(true, StoreCompat.fits(WatchType.GABBRO, listOf("chalk")), "Round 2 runs chalk")
        assertEquals(false, StoreCompat.fits(WatchType.APLITE, listOf("basalt")), "the original Pebble runs aplite only")
        assertEquals(true, StoreCompat.fits(WatchType.BASALT, listOf("aplite", "basalt")))
    }

    @Test
    fun `no builds listed, or no watch, is unknown`() {
        assertNull(StoreCompat.fits(WatchType.EMERY, emptyList()))
        assertNull(StoreCompat.fits(null, listOf("basalt")))
    }

    @Test
    fun `the search's boards are the watch's variants, best first`() {
        assertEquals(listOf("emery", "basalt", "diorite", "aplite"), StoreCompat.boardsFor(WatchType.EMERY))
        assertEquals(listOf("gabbro", "chalk"), StoreCompat.boardsFor(WatchType.GABBRO))
        assertEquals(emptyList(), StoreCompat.boardsFor(null))
    }
}
