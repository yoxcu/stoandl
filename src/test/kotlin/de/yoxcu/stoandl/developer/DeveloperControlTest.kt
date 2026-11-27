package de.yoxcu.stoandl.developer

import io.rebble.libpebblecommon.connection.ConnectedPebble
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * libpebble3 keeps a started developer connection across reconnects by itself, so a second start (the
 * autostart hook on the next connect, or `developer start` again) must not reach `startDevConnection`:
 * that launches a second server job next to the first. And a failed bind has to show, or the switch reads
 * on while nothing listens on port 9000.
 */
class DeveloperControlTest {
    private class FakeDev : ConnectedPebble.DevConnection {
        var starts = 0
        override val devConnectionActive = MutableStateFlow(false)
        override val devConnectionError = MutableStateFlow<String?>(null)
        override suspend fun startDevConnection(forceLan: Boolean) {
            starts++
            devConnectionActive.value = true
        }
        override suspend fun stopDevConnection() {
            devConnectionActive.value = false
        }
    }

    private val dev = FakeDev()
    private val control = DeveloperControl { dev }

    @Test
    fun `a start while it runs leaves it alone`() {
        assertEquals("ok:9000", control.start())
        assertEquals("ok:9000", control.start())
        assertEquals(1, dev.starts)
    }

    @Test
    fun `a start after a stop starts it again`() {
        control.start()
        control.stop()
        assertEquals("ok:9000", control.start())
        assertEquals(2, dev.starts)
    }

    @Test
    fun `status maps the error`() {
        assertEquals("ok:inactive", control.status())
        dev.devConnectionActive.value = true
        assertEquals("ok:active", control.status())
        dev.devConnectionActive.value = false
        dev.devConnectionError.value = "Address already in use\nat sun.nio.ch.Net.bind"
        assertEquals("error:Address already in use", control.status())
    }

    @Test
    fun `no watch is notready`() {
        val none = DeveloperControl { null }
        assertEquals("notready:No watch connected", none.start())
        assertEquals("notready:No watch connected", none.status())
    }
}
