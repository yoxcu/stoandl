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
 * preference, never Scheduled, never to a watch older than 4.48.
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
    fun `dark is On, light is Off, and no preference or anything else leaves the watch alone`() {
        assertEquals(DarkModeSetting.On, AppearanceSync.darkModeFor(1))
        assertEquals(DarkModeSetting.Off, AppearanceSync.darkModeFor(2))
        listOf(0, 3, 42, -1, null).forEach { assertNull(AppearanceSync.darkModeFor(it), "$it") }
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

    @Test
    fun `no preference at the start writes nothing`() {
        flip(0)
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
        // The wrist switches to Off (or Scheduled): the desktop repeating dark, or going to no preference and
        // back, is no flip.
        flip(1)
        flip(0)
        flip(1)
        assertEquals(1, written.size)
        flip(2)
        flip(1)
        assertEquals(listOf<Any?>(DarkModeSetting.On, DarkModeSetting.Off, DarkModeSetting.On), written.map { it.value })
    }

    @Test
    fun `nothing is written to a connected watch older than 4_48`() {
        firmware = WatchPrefsControl.firmwareOf("v4.47.3")
        flip(1)
        val sync = follower()
        flip(2)
        assertEquals(emptyList(), writes())
        assertNull(sync.applied)

        // Updated: the next flip is written (with no watch connected too: it syncs on the next connect).
        firmware = WatchPrefsControl.firmwareOf("v4.48.3")
        flip(1)
        firmware = null
        flip(2)
        assertEquals(listOf<Any?>(DarkModeSetting.On, DarkModeSetting.Off), written.map { it.value })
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
