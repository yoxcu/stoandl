package de.yoxcu.stoandl.power

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The watch's remote-wakeup flag: only on a kernel that keeps links, set once, a refusal reported. */
class WakeOnWatchTest {
    private class FakeAccess(var value: Boolean?, val refuse: Boolean = false) : WakeAllowedAccess {
        var sets = 0
        override fun get(devicePath: String) = value
        override fun set(devicePath: String) {
            sets++
            if (refuse) throw IllegalStateException("No such property 'WakeAllowed'")
            value = true
        }
    }

    @Test
    fun `only a kernel that keeps links across suspend counts`() {
        assertTrue(WakeOnWatch.keepsLinksAcrossSuspend("Y\n"))
        assertTrue(WakeOnWatch.keepsLinksAcrossSuspend("1"))
        assertFalse(WakeOnWatch.keepsLinksAcrossSuspend("N\n"))
        assertFalse(WakeOnWatch.keepsLinksAcrossSuspend("0"))
        assertFalse(WakeOnWatch.keepsLinksAcrossSuspend(null)) // no hci_qca parameter: a stock kernel
    }

    @Test
    fun `an unflagged watch is flagged, a flagged one left alone`() {
        val access = FakeAccess(false)
        val wake = WakeOnWatch(access)
        assertEquals(WakeOnWatch.Outcome.SET, wake.ensure("/org/bluez/hci0/dev_X"))
        assertEquals(WakeOnWatch.Outcome.ALREADY, wake.ensure("/org/bluez/hci0/dev_X"))
        assertEquals(1, access.sets)
    }

    @Test
    fun `an unreadable flag is still set`() {
        val access = FakeAccess(null)
        assertEquals(WakeOnWatch.Outcome.SET, WakeOnWatch(access).ensure("/org/bluez/hci0/dev_X"))
    }

    @Test
    fun `a BlueZ that refuses the flag is reported, and asked again on the next connect`() {
        val access = FakeAccess(null, refuse = true)
        val wake = WakeOnWatch(access)
        assertEquals(WakeOnWatch.Outcome.FAILED, wake.ensure("/org/bluez/hci0/dev_X"))
        assertEquals(WakeOnWatch.Outcome.FAILED, wake.ensure("/org/bluez/hci0/dev_X"))
        assertEquals(2, access.sets)
    }
}
