package de.yoxcu.stoandl.dnd

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The one Do Not Disturb read behind silent notifications and the call filter: it must answer fast, and
 *  "off" whenever it can't tell, or a hung notification server would hold every notification and call. */
class HostDndReaderTest {
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    private class Backend(override val fallback: Boolean = false, val read: () -> Boolean?) : HostDndBackend {
        val reads = AtomicInteger()
        var closed = false
        override val name = "test"
        override fun current(): Boolean? { reads.incrementAndGet(); return read() }
        override fun observe(onChange: (Boolean) -> Unit) = Unit
        override fun set(dnd: Boolean) = Unit
        override fun close() { closed = true }
    }

    @Test
    fun `reads the state from the detected backend, detecting once`() = runBlocking {
        var dnd = true
        val detects = AtomicInteger()
        val reader = HostDndReader(scope, detect = { detects.incrementAndGet(); Backend { dnd } })
        assertTrue(reader.isOn())
        dnd = false
        assertFalse(reader.isOn())
        assertEquals(1, detects.get())
    }

    @Test
    fun `no state re-detects at most once a minute`() = runBlocking {
        var now = 0L
        val made = mutableListOf<Backend>()
        val reader = HostDndReader(scope, detect = { Backend { null }.also { made += it } }, now = { now })
        assertFalse(reader.isOn())
        assertFalse(reader.isOn())
        now = 59_000
        assertFalse(reader.isOn())
        assertEquals(1, made.size)
        now = 61_000
        assertFalse(reader.isOn())
        assertEquals(2, made.size)
        assertTrue(made[0].closed, "the old backend is closed")
    }

    @Test
    fun `a fallback picked while the preferred server was down gives way to it`() = runBlocking {
        // Plasma at boot: plasmashell isn't on the bus yet, so detection lands on GNOME's key ("off").
        var now = 0L
        var kdeUp = false
        val gnome = mutableListOf<Backend>()
        val reader = HostDndReader(scope, detect = {
            if (kdeUp) Backend { true } else Backend(fallback = true) { false }.also { gnome += it }
        }, now = { now })
        assertFalse(reader.isOn())
        kdeUp = true
        now = 30_000
        assertFalse(reader.isOn(), "no detection within the minute")
        assertEquals(1, gnome.size)
        now = 61_000
        assertTrue(reader.isOn(), "the KDE server answers once it is up")
        assertTrue(gnome[0].closed, "the fallback is closed")
        now = 200_000
        assertTrue(reader.isOn())
        assertEquals(1, gnome.size, "a preferred backend that answers is kept")
    }

    @Test
    fun `no backend on the session is off`() = runBlocking {
        assertFalse(HostDndReader(scope, detect = { null }).isOn())
    }

    @Test
    fun `a failing read is off`() = runBlocking {
        assertFalse(HostDndReader(scope, detect = { Backend { throw IllegalStateException("bus gone") } }).isOn())
    }

    @Test
    fun `a slow read is off within the bound, and questions meanwhile share it`() = runBlocking {
        val slow = Backend { Thread.sleep(1_500); true }
        val reader = HostDndReader(scope, detect = { slow }, timeoutMs = 200)
        val started = System.nanoTime()
        val answers = List(3) { async { reader.isOn() } }.awaitAll()
        assertEquals(listOf(false, false, false), answers)
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000, "answered within the bound")
        assertEquals(1, slow.reads.get(), "one read at a time")
    }
}
