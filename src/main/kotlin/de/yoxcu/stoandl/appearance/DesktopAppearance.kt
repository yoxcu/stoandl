package de.yoxcu.stoandl.appearance

import de.yoxcu.stoandl.util.WatchedBus
import de.yoxcu.stoandl.util.openWatchedSessionBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.errors.ServiceUnknown
import org.freedesktop.dbus.errors.UnknownMethod
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.Variant

private val log = KotlinLogging.logger {}

internal const val PORTAL_NAME = "org.freedesktop.portal.Desktop"
internal const val PORTAL_PATH = "/org/freedesktop/portal/desktop"
internal const val PORTAL_SETTINGS = "org.freedesktop.portal.Settings"
internal const val APPEARANCE_NAMESPACE = "org.freedesktop.appearance"
internal const val COLOR_SCHEME = "color-scheme"

/** The Settings portal's reads. `ReadOne` is version 2; `Read`, all versions have, wraps the value in a second
 *  variant. */
@DBusInterfaceName(PORTAL_SETTINGS)
interface PortalSettings : DBusInterface {
    fun ReadOne(namespace: String, key: String): Variant<*>
    fun Read(namespace: String, key: String): Variant<*>
}

/**
 * The desktop's light/dark preference: `org.freedesktop.appearance color-scheme` from the Settings portal
 * (`org.freedesktop.portal.Desktop`), which GNOME, Plasma (Mobile) and Phosh all serve. 0 is no preference (GNOME's
 * and Phosh's light style), 1 prefers dark, 2 prefers light; what each means for the watch is [AppearanceSync]'s.
 */
fun interface DesktopAppearance {
    /** The `color-scheme` now, then each change of it; null while no portal answers. Follows the portal while
     *  collected, on its own session-bus connection, without polling. */
    fun colorScheme(): Flow<Int?>
}

/**
 * [DesktopAppearance] over the session bus. One private connection ([WatchedBus]) per collection, which waits in
 * [WatchedBus.awaitDisconnect]; a lost bus ends the flow. Both rules leave out a sender: dbus-java matches a sender
 * against the unique name, so a well-known one never fires. A read never starts the portal: it asks only one that
 * owns its name (NameHasOwner), since a portal D-Bus-activated before the session has imported its environment
 * (`XDG_CURRENT_DESKTOP`) would pick the wrong backends for every app. A desktop without a running portal gets one
 * INFO line and no retry: the NameOwnerChanged rule reads it once the session starts it.
 */
class PortalDesktopAppearance(private val openBus: () -> WatchedBus = ::openWatchedSessionBus) : DesktopAppearance {
    override fun colorScheme(): Flow<Int?> = callbackFlow {
        val bus = openBus()
        val conn = bus.conn
        val reads = Channel<Unit>(Channel.CONFLATED)
        val subscriptions = mutableListOf<AutoCloseable>()
        try {
            val changed = DBusSigHandler<DBusSignal> { sig ->
                val p = sig.parameters ?: return@DBusSigHandler
                if (p.getOrNull(0) != APPEARANCE_NAMESPACE || p.getOrNull(1) != COLOR_SCHEME) return@DBusSigHandler
                trySend(colorSchemeOf(p.getOrNull(2)))
            }
            subscriptions += conn.addGenericSigHandler(
                DBusMatchRuleBuilder.create().withType("signal").withInterface(PORTAL_SETTINGS)
                    .withMember("SettingChanged").build(), changed,
            )
            subscriptions += conn.addGenericSigHandler(
                DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus")
                    .withMember("NameOwnerChanged").withArg0123(0, PORTAL_NAME).build(),
                DBusSigHandler<DBusSignal> { sig ->
                    if (!(sig.parameters?.getOrNull(2) as? String).isNullOrEmpty()) reads.trySend(Unit)
                },
            )
        } catch (e: Exception) {
            log.debug { "Can't follow the desktop appearance: ${e.message}" }
        }
        // Subscribed before the first read, so a change between the two isn't missed. A read is the portal's
        // value now: on start and when the portal (re)appears.
        reads.trySend(Unit)
        launch {
            var reported = false
            for (r in reads) {
                val value = read(conn)
                if (value == NO_PORTAL) {
                    if (!reported) log.info { "No desktop appearance portal running ($PORTAL_NAME); the watch's Dark Mode stays as it is until one starts" }
                    reported = true
                    send(null)
                } else {
                    send(value)
                }
            }
        }
        launch {
            bus.awaitDisconnect()
            close()
        }
        awaitClose {
            subscriptions.forEach { runCatching { it.close() } }
            runCatching { conn.disconnect() }
        }
    }.flowOn(Dispatchers.IO)

    /** The `color-scheme` the portal holds, null when it has none, [NO_PORTAL] when no portal runs (never started
     *  here) or answers. */
    private fun read(conn: DBusConnection): Int? = try {
        val bus = conn.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
        if (!bus.NameHasOwner(PORTAL_NAME)) {
            NO_PORTAL
        } else {
            val settings = conn.getRemoteObject(PORTAL_NAME, PORTAL_PATH, PortalSettings::class.java)
            val value = try {
                settings.ReadOne(APPEARANCE_NAMESPACE, COLOR_SCHEME)
            } catch (_: UnknownMethod) {
                settings.Read(APPEARANCE_NAMESPACE, COLOR_SCHEME)
            }
            colorSchemeOf(value)
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: ServiceUnknown) {
        NO_PORTAL
    } catch (e: Exception) {
        log.debug { "Desktop appearance read failed: ${e.message}" }
        null
    }

    internal companion object {
        /** [read]'s answer when no portal answers (no `color-scheme` value has it). */
        const val NO_PORTAL = -1

        /** A `color-scheme` value: a `uint32`, maybe inside one or two variants (`Read` adds one); null for
         *  anything else. */
        fun colorSchemeOf(value: Any?): Int? {
            var v = value
            while (v is Variant<*>) v = v.value
            return (v as? Number)?.toInt()
        }
    }
}
