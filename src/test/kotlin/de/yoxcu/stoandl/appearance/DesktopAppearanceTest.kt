package de.yoxcu.stoandl.appearance

import de.yoxcu.stoandl.util.WatchedBus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The portal's change signal, sent by the fake portal (a test class: the daemon only matches it generically). */
@DBusInterfaceName(PORTAL_SETTINGS)
interface PortalSettingsSignals : DBusInterface {
    class SettingChanged(path: String, namespace: String, key: String, value: Variant<*>) :
        DBusSignal(path, namespace, key, value)
}

/** A Settings portal of interface version 1: `Read` only, its value in a second variant. */
@DBusInterfaceName(PORTAL_SETTINGS)
interface PortalSettingsV1 : DBusInterface {
    fun Read(namespace: String, key: String): Variant<*>
}

/**
 * [PortalDesktopAppearance] over a private bus with a fake Settings portal: the value on start, each
 * SettingChanged of `color-scheme` (and nothing for another key), a version-1 portal through `Read`, and no portal
 * at first, then read once one appears. No timer reads it.
 */
class DesktopAppearanceTest {
    private class FakePortal(@Volatile var scheme: Int) : PortalSettings {
        val reads = AtomicInteger()
        override fun ReadOne(namespace: String, key: String): Variant<*> =
            Variant(UInt32(scheme.toLong())).also { reads.incrementAndGet() }
        override fun Read(namespace: String, key: String): Variant<*> = throw UnsupportedOperationException()
        override fun getObjectPath() = PORTAL_PATH
    }

    private class FakePortalV1(@Volatile var scheme: Int) : PortalSettingsV1 {
        override fun Read(namespace: String, key: String): Variant<*> = Variant(Variant(UInt32(scheme.toLong())))
        override fun getObjectPath() = PORTAL_PATH
    }

    /** A private bus; [body] gets a connection for the portal and its address. */
    private fun withBus(body: (portal: DBusConnection, address: String) -> Unit) {
        val daemon = listOf("/usr/bin/dbus-daemon", "/bin/dbus-daemon").map(::File).firstOrNull { it.canExecute() }
        assumeTrue(daemon != null, "dbus-daemon not installed")
        val dir = kotlin.io.path.createTempDirectory("stoandl-bus").toFile()
        val proc = ProcessBuilder(daemon!!.path, "--session", "--nofork", "--print-address=1", "--address=unix:dir=${dir.path}")
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .start()
        try {
            val address = proc.inputStream.bufferedReader().readLine()
            assumeTrue(!address.isNullOrBlank(), "dbus-daemon didn't start")
            val portal = DBusConnectionBuilder.forAddress(address).withShared(false).build() as DBusConnection
            try {
                body(portal, address)
            } finally {
                portal.disconnect()
            }
        } finally {
            proc.destroy()
            proc.waitFor(5, TimeUnit.SECONDS)
            dir.deleteRecursively()
        }
    }

    /** Collect the flow on a client connection to [address]; [body] gets the next value. */
    private fun follow(address: String, body: suspend (next: suspend () -> Int?, seen: Channel<Int?>) -> Unit) {
        val client = DBusConnectionBuilder.forAddress(address).withShared(false).build() as DBusConnection
        try {
            val appearance = PortalDesktopAppearance(openBus = { WatchedBus(client, CompletableDeferred()) })
            runBlocking {
                val seen = Channel<Int?>(Channel.UNLIMITED)
                val job = launch(Dispatchers.IO) { appearance.colorScheme().collect { seen.send(it) } }
                try {
                    body({ withTimeout(10_000) { seen.receive() } }, seen)
                } finally {
                    job.cancel()
                }
            }
        } finally {
            runCatching { client.disconnect() }
        }
    }

    private fun DBusConnection.changed(namespace: String, key: String, scheme: Int) =
        sendMessage(PortalSettingsSignals.SettingChanged(PORTAL_PATH, namespace, key, Variant(UInt32(scheme.toLong()))))

    @Test
    fun `the color scheme on start and on each change, nothing for other settings and no timer`() = withBus { portal, address ->
        val fake = FakePortal(1)
        portal.exportObject(PORTAL_PATH, fake)
        portal.requestBusName(PORTAL_NAME)
        follow(address) { next, seen ->
            assertEquals(1, next())
            portal.changed(APPEARANCE_NAMESPACE, COLOR_SCHEME, 2)
            assertEquals(2, next())
            // Another setting of the namespace, the same key elsewhere: not ours.
            portal.changed(APPEARANCE_NAMESPACE, "accent-color", 1)
            portal.changed("org.gnome.desktop.interface", COLOR_SCHEME, 1)
            portal.changed(APPEARANCE_NAMESPACE, COLOR_SCHEME, 0)
            assertEquals(0, next())
            // The signal carries the value: no read for it, and none on a timer.
            val reads = fake.reads.get()
            Thread.sleep(1_500)
            assertEquals(1, reads)
            assertEquals(reads, fake.reads.get())
            assertNull(seen.tryReceive().getOrNull())
        }
    }

    @Test
    fun `a version-1 portal is read through Read, its double variant unwrapped`() = withBus { portal, address ->
        portal.exportObject(PORTAL_PATH, FakePortalV1(2))
        portal.requestBusName(PORTAL_NAME)
        follow(address) { next, _ -> assertEquals(2, next()) }
    }

    @Test
    fun `no portal is no preference, and a portal that appears later is read`() = withBus { portal, address ->
        val fake = FakePortal(1)
        follow(address) { next, _ ->
            assertNull(next())
            portal.exportObject(PORTAL_PATH, fake)
            portal.requestBusName(PORTAL_NAME)
            assertEquals(1, next())
        }
    }

    @Test
    fun `a color scheme is a uint32 in up to two variants`() {
        assertEquals(1, PortalDesktopAppearance.colorSchemeOf(UInt32(1)))
        assertEquals(2, PortalDesktopAppearance.colorSchemeOf(Variant(UInt32(2))))
        assertEquals(0, PortalDesktopAppearance.colorSchemeOf(Variant(Variant(UInt32(0)))))
        assertNull(PortalDesktopAppearance.colorSchemeOf(Variant("dark")))
        assertNull(PortalDesktopAppearance.colorSchemeOf(null))
    }
}
