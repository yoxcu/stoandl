package de.yoxcu.stoandl.appearance

import de.yoxcu.stoandl.pebble.WatchPrefsControl
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.DarkModeSetting
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import java.lang.reflect.Proxy
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/**
 * The desktop's light/dark style on the watch's Dark Mode: one way, only on a real change of the desktop's
 * preference, never Scheduled; a watch older than 4.48 gets the record too, for libpebble3's gate to hold back.
 */
class AppearanceSyncTest {
    private val written = CopyOnWriteArrayList<WatchPreference<*>>()
    private var firmware: FirmwareVersion? = null
    /** The fake portal: what a collector of [DesktopAppearance.colorScheme] sees, the last value replayed. */
    private val desktop = MutableSharedFlow<Int?>(replay = 1, extraBufferCapacity = 16)
    // Unconfined: an emission reaches the follower before tryEmit returns.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    @AfterTest
    fun tearDown() = scope.cancel()

    private fun follower() = AppearanceSync(fakeLibPebble(), scope, { desktop }, { firmware }).also { it.start() }

    private fun flip(colorScheme: Int?) = check(desktop.tryEmit(colorScheme))

    private fun writes() = written.map { it.pref to it.value }

    @Test
    fun `dark is On, light and no preference (GNOME's light) are Off, anything else leaves the watch alone`() {
        assertEquals(DarkModeSetting.On, AppearanceSync.darkModeFor(1))
        assertEquals(DarkModeSetting.Off, AppearanceSync.darkModeFor(2))
        assertEquals(DarkModeSetting.Off, AppearanceSync.darkModeFor(0))
        listOf(3, 42, -1, null).forEach { assertNull(AppearanceSync.darkModeFor(it), "$it") }
    }

    @Test
    fun `turning it on pushes the desktop's style once`() {
        flip(1)
        val first = follower()
        assertEquals(listOf(EnumWatchPref.DarkMode to DarkModeSetting.On), writes())

        // Turned off and on again (a fresh follower): pushed again, the desktop is the truth.
        first.stop()
        follower()
        assertEquals(2, written.size)
    }

    /** GNOME and Phosh: Default (light) is 0, Dark is 1, and the watch follows both ways. */
    @Test
    fun `GNOME's light style turns Dark Mode off`() {
        flip(0)
        val sync = follower()
        assertEquals(listOf(EnumWatchPref.DarkMode to DarkModeSetting.Off), writes())
        flip(1)
        flip(0)
        assertEquals(listOf<Any?>(DarkModeSetting.Off, DarkModeSetting.On, DarkModeSetting.Off), written.map { it.value })
        // 0 and 2 are both light: no flip between them.
        flip(2)
        assertEquals(3, written.size)
        assertEquals(DarkModeSetting.Off, sync.applied)
    }

    @Test
    fun `no portal at the start writes nothing`() {
        flip(null)
        follower()
        assertEquals(emptyList(), writes())
    }

    @Test
    fun `the same style again is swallowed, a real flip is written`() {
        flip(2)
        val sync = follower()
        flip(2)
        flip(2)
        assertEquals(listOf(EnumWatchPref.DarkMode to DarkModeSetting.Off), writes())
        flip(1)
        assertEquals(DarkModeSetting.On, written.last().value)
        assertEquals(DarkModeSetting.On, sync.applied)
        assertEquals(2, written.size)
    }

    /** Dark Mode changed on the wrist isn't seen; it stays until the desktop changes its style, never Scheduled. */
    @Test
    fun `a wrist change is kept until the desktop flips`() {
        flip(1)
        follower()
        // The wrist switches to Off (or Scheduled): the desktop repeating dark, or its portal going away and
        // coming back, is no flip.
        flip(1)
        flip(null)
        flip(1)
        assertEquals(1, written.size)
        flip(2)
        flip(1)
        assertEquals(listOf<Any?>(DarkModeSetting.On, DarkModeSetting.Off, DarkModeSetting.On), written.map { it.value })
    }

    /** libpebble3's firmware gate holds the record back from a watch below 4.48 and syncs it after the update, so
     *  the follower writes it all the same: nothing to re-send once the watch is updated. */
    @Test
    fun `a connected watch older than 4_48 gets the record for libpebble3 to hold`() {
        firmware = WatchPrefsControl.firmwareOf("v4.47.3")
        flip(1)
        val sync = follower()
        assertEquals(listOf(EnumWatchPref.DarkMode to DarkModeSetting.On), writes())
        assertEquals(DarkModeSetting.On, sync.applied)

        // Updated (or no watch connected): the next flip is written the same way.
        firmware = WatchPrefsControl.firmwareOf("v4.48.3")
        flip(2)
        firmware = null
        flip(1)
        assertEquals(listOf<Any?>(DarkModeSetting.On, DarkModeSetting.Off, DarkModeSetting.On), written.map { it.value })
    }

    @Test
    fun `stopped, it writes nothing and leaves the watch as it is`() {
        flip(1)
        val sync = follower()
        sync.stop()
        flip(2)
        assertEquals(listOf<Any?>(DarkModeSetting.On), written.map { it.value })
    }

    private fun fakeLibPebble(): LibPebble =
        Proxy.newProxyInstance(LibPebble::class.java.classLoader, arrayOf(LibPebble::class.java)) { proxy, method, args ->
            when (method.name) {
                "setWatchPref" -> written.add(args!![0] as WatchPreference<*>).let { null }
                "toString" -> "fake LibPebble"
                "hashCode" -> System.identityHashCode(proxy)
                "equals" -> proxy === args?.firstOrNull()
                else -> throw UnsupportedOperationException("LibPebble.${method.name}")
            }
        } as LibPebble
}
