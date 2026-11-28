package de.yoxcu.stoandl.dnd

import de.yoxcu.stoandl.config.fileEdits
import de.yoxcu.stoandl.util.runCommand
import de.yoxcu.stoandl.util.unwrapVariant
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.time.Duration as JDuration
import java.time.LocalDateTime

private val log = KotlinLogging.logger {}

/**
 * The desktop's "Do Not Disturb" state, abstracted over the two backends Linux desktops actually
 * expose — there is no single cross-DE mechanism:
 *
 *  - **GNOME / Phosh** drive DND through the GSettings key
 *    `org.gnome.desktop.notifications show-banners` (`false` = DND on; the key is inverted). It carries
 *    no D-Bus property, so we read/write via `gsettings` and watch live changes with `gsettings
 *    monitor` (a long-running subprocess that prints a line per change). [GnomeDndBackend]
 *  - **KDE / Plasma (incl. Plasma Mobile)** expose the `Inhibited` boolean property on
 *    `org.freedesktop.Notifications`, settable via `Inhibit()`/`UnInhibit()`. gnome-shell does **not**
 *    implement this property — that absence is exactly how we tell the two DEs apart. It covers only apps'
 *    `Inhibit()` calls, though: the applet's and the quick settings' own Do Not Disturb is
 *    `plasmanotifyrc`'s `[DoNotDisturb] Until` ([plasmaDndOn]), which no D-Bus property reports. [KdeDndBackend]
 *
 * [DndSync] mirrors this to/from the watch's Quiet Time ([io.rebble.libpebblecommon.database.entity.BoolWatchPref.QuietTimeManuallyEnabled]);
 * [HostDndReader] only reads it, for the notifications and calls it silences.
 */
interface HostDndBackend {
    /** Human-readable backend name for logging (e.g. "GNOME", "KDE/Plasma"). */
    val name: String

    /** Picked only because no preferred backend answered: GNOME's GSettings key reads wherever its schema
     *  is installed, Plasma included, so a session whose KDE server wasn't up yet lands on it too. */
    val fallback: Boolean get() = false

    /** Current host DND state, or null if it can't be read (backend not actually present). */
    fun current(): Boolean?

    /** Call [onChange] whenever the host DND state changes. At most one observer per backend. */
    fun observe(onChange: (Boolean) -> Unit)

    /** Push [dnd] to the host. */
    fun set(dnd: Boolean)

    /** Release resources (kill the monitor subprocess / drop the bus connection). */
    fun close()
}

/**
 * Pick whichever host DND backend is actually live on this session, or null if neither is. KDE is
 * probed first (its `Inhibited` property is specific — it throws on gnome-shell), then GNOME (whose
 * GSettings schema may exist even where it isn't honoured, so it's the fallback).
 */
fun detectHostDnd(scope: CoroutineScope): HostDndBackend? {
    KdeDndBackend(scope).let { kde ->
        if (kde.current() != null) return kde
        kde.close()
    }
    GnomeDndBackend(scope).let { gnome ->
        if (gnome.current() != null) return gnome
        gnome.close()
    }
    return null
}

/**
 * Whether this device is in Do Not Disturb right now, read once per question: the one reader behind the
 * notifications stoandl marks silent ([de.yoxcu.stoandl.pebble.WatchNotifier]) and the calls it keeps from
 * ringing ([de.yoxcu.stoandl.calls.DndCallFilter]). It keeps no observer or subprocess, only the backend
 * [detect] found (a KDE backend holds its bus connection). [DndSync] has a backend of its own: it observes
 * and sets the state and holds KDE's inhibition cookie, which a reader must never release.
 *
 * Every read is bounded by [timeoutMs] and counts as off when slower, unreadable or with no backend, so a
 * hung notification server can't hold a notification or a call. A read that finds no state detects the
 * backend again, at most once per [redetectMs] (the session's notification server restarted, or wasn't up
 * yet when the first read came). A [HostDndBackend.fallback] backend is replaced the same way even while it
 * answers, so a Plasma session read before its notification server was up doesn't stay on GNOME's key. One
 * read runs at a time; a question asked meanwhile waits for it.
 */
internal class HostDndReader(
    private val scope: CoroutineScope,
    private val detect: (CoroutineScope) -> HostDndBackend? = ::detectHostDnd,
    private val timeoutMs: Long = READ_TIMEOUT_MS,
    private val redetectMs: Long = REDETECT_MS,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private var backend: HostDndBackend? = null
    private var detectedAtMs: Long? = null
    private var inFlight: Deferred<Boolean>? = null

    /** This device's Do Not Disturb is on. False when it's off or can't be told within [timeoutMs]. */
    suspend fun isOn(): Boolean {
        val read = synchronized(lock) {
            inFlight?.takeIf { it.isActive } ?: scope.async(Dispatchers.IO) { readNow() }.also { inFlight = it }
        }
        return withTimeoutOrNull(timeoutMs) { read.await() } ?: false
    }

    private fun readNow(): Boolean = try {
        if (backend?.fallback == true && redetectDue()) redetect()
        val state = backend?.current()
        if (state != null) state else if (redetectDue()) redetect()?.current() == true else false
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        log.debug { "Do Not Disturb unreadable: ${e.message}" }
        false
    }

    /** No detection yet, or [redetectMs] passed since the last one. */
    private fun redetectDue(): Boolean = detectedAtMs?.let { now() - it >= redetectMs } ?: true

    /** Close the backend in use and detect again: the fresh one, or null when none answers. */
    private fun redetect(): HostDndBackend? {
        val first = detectedAtMs == null
        detectedAtMs = now()
        val old = backend
        old?.close()
        backend = null
        val found = detect(scope)
        backend = found
        // A fallback is detected again every minute it is asked: say only what changed.
        if (first || found?.name != old?.name) {
            log.debug { "Do Not Disturb reader: ${found?.name ?: "no backend on this session"}" }
        }
        return found
    }

    private companion object {
        const val READ_TIMEOUT_MS = 500L
        const val REDETECT_MS = 60_000L
    }
}

// ---- GNOME / Phosh -------------------------------------------------------------------------------

private const val GNOME_SCHEMA = "org.gnome.desktop.notifications"
private const val GNOME_KEY = "show-banners"

/** DND via the inverted `org.gnome.desktop.notifications show-banners` GSettings key. */
class GnomeDndBackend(private val scope: CoroutineScope) : HostDndBackend {
    override val name = "GNOME"
    override val fallback = true
    @Volatile private var monitor: Process? = null

    // show-banners=false means DND is on (banners hidden).
    override fun current(): Boolean? {
        val out = runCommand(listOf("gsettings", "get", GNOME_SCHEMA, GNOME_KEY), 5) ?: return null
        return when (out.trim()) {
            "true" -> false
            "false" -> true
            else -> null
        }
    }

    override fun observe(onChange: (Boolean) -> Unit) {
        scope.launch(Dispatchers.IO) {
            try {
                val p = ProcessBuilder("gsettings", "monitor", GNOME_SCHEMA, GNOME_KEY).start()
                monitor = p
                // Each change prints a line like "show-banners: false".
                p.inputStream.bufferedReader().forEachLine { line ->
                    val v = line.substringAfter(':', "").trim()
                    when (v) {
                        "true" -> onChange(false)
                        "false" -> onChange(true)
                    }
                }
            } catch (e: Exception) {
                log.warn { "gsettings monitor for DND failed: ${e.message}" }
            }
        }
    }

    override fun set(dnd: Boolean) {
        // show-banners is inverted: DND on → banners off.
        runCommand(listOf("gsettings", "set", GNOME_SCHEMA, GNOME_KEY, (!dnd).toString()), 5)
    }

    override fun close() {
        monitor?.destroy()
        monitor = null
    }
}

// ---- KDE / Plasma --------------------------------------------------------------------------------

private const val NOTIF_NAME = "org.freedesktop.Notifications"
private const val NOTIF_PATH = "/org/freedesktop/Notifications"
private const val NOTIF_IFACE = "org.freedesktop.Notifications"

/** The KDE-specific inhibition control on `org.freedesktop.Notifications` (absent on gnome-shell).
 *  Kept separate from [de.yoxcu.stoandl.dbus.FreedesktopNotifications] so the notification-monitor
 *  fallback object isn't forced to implement methods it never serves. */
@DBusInterfaceName("org.freedesktop.Notifications")
private interface KdeNotificationsInhibit : DBusInterface {
    @Suppress("FunctionName")
    fun Inhibit(desktop_entry: String, reason: String, hints: Map<String, Variant<*>>): UInt32
    @Suppress("FunctionName")
    fun UnInhibit(cookie: UInt32)
}

/** Plasma's notification settings, where the applet keeps its Do Not Disturb (`$XDG_CONFIG_HOME/plasmanotifyrc`). */
internal fun plasmaNotifyRc(): File =
    File(System.getenv("XDG_CONFIG_HOME")?.takeIf { it.isNotBlank() } ?: "${System.getProperty("user.home")}/.config", "plasmanotifyrc")

/**
 * The end of Plasma's own Do Not Disturb in [rc] (the text of `plasmanotifyrc`): `[DoNotDisturb] Until`, a local
 * time in KConfig's `yyyy,M,d,h,m,s[.zzz]` (a date a year ahead for "until turned off"). Null when the group or
 * the key is missing (Plasma removes it when DND ends) or it doesn't parse.
 */
internal fun plasmaDndUntil(rc: String?): LocalDateTime? {
    if (rc == null) return null
    var inGroup = false
    for (raw in rc.lineSequence()) {
        val line = raw.trim()
        if (line.startsWith("[")) { inGroup = line == "[DoNotDisturb]"; continue }
        if (!inGroup || !line.startsWith("Until=")) continue
        val parts = line.removePrefix("Until=").split(",").map { it.trim() }
        if (parts.size != 3 && parts.size != 6) return null
        val sec = parts.getOrNull(5)?.toBigDecimalOrNull() ?: java.math.BigDecimal.ZERO
        val n = parts.take(5).map { it.toIntOrNull() ?: return null }
        return runCatching {
            LocalDateTime.of(n[0], n[1], n[2], n.getOrElse(3) { 0 }, n.getOrElse(4) { 0 }, sec.toInt(),
                sec.remainder(java.math.BigDecimal.ONE).movePointRight(9).toInt())
        }.getOrNull()
    }
    return null
}

/** Plasma's own Do Not Disturb is on at [now]: [plasmaDndUntil] is later. */
internal fun plasmaDndOn(rc: String?, now: LocalDateTime): Boolean = plasmaDndUntil(rc)?.isAfter(now) == true

/**
 * DND on KDE's notification server: its `Inhibited` property (apps' `Inhibit()` calls, ours from [set] too) or
 * the applet's own toggle ([plasmaDndOn], from [rc]). [set] inhibits, as the applet's state is Plasma's file.
 */
class KdeDndBackend(
    private val scope: CoroutineScope,
    private val rc: File = plasmaNotifyRc(),
) : HostDndBackend {
    override val name = "KDE/Plasma"
    // Held for the backend lifetime: dropping it tears down the signal handler AND (per the spec)
    // auto-releases any inhibition cookie we hold.
    @Volatile private var conn: DBusConnection? = null
    // Non-null while we are actively inhibiting (DND pushed on by the watch).
    @Volatile private var cookie: UInt32? = null

    private fun connection(): DBusConnection? {
        conn?.let { return it }
        return try {
            DBusConnectionBuilder.forSessionBus().withShared(false).build().also { conn = it }
        } catch (e: Exception) {
            log.debug { "No session bus for KDE DND backend: ${e.message}" }
            null
        }
    }

    override fun current(): Boolean? {
        val c = connection() ?: return null
        val inhibited = try {
            val props = c.getRemoteObject(NOTIF_NAME, NOTIF_PATH, Properties::class.java)
            unwrapVariant(props.Get<Any>(NOTIF_IFACE, "Inhibited")) as? Boolean
        } catch (e: Exception) {
            // gnome-shell (and anything that isn't KDE's server) has no Inhibited property → not KDE.
            log.debug { "Inhibited property unavailable (not a KDE notification server): ${e.message}" }
            null
        } ?: return null
        return inhibited || plasmaDndOn(readRc(), LocalDateTime.now())
    }

    private fun readRc(): String? = try { rc.takeIf { it.isFile }?.readText() } catch (_: Exception) { null }

    // The last state [observe] reported: a property change and a file edit can name the same state.
    @Volatile private var reported: Boolean? = null
    @Volatile private var rcWatch: Job? = null

    private fun report(onChange: (Boolean) -> Unit) {
        val v = current() ?: return
        if (v != reported) { reported = v; onChange(v) }
    }

    override fun observe(onChange: (Boolean) -> Unit) {
        val c = connection() ?: return
        reported = current()
        // The applet's toggle, and its end: an edit of plasmanotifyrc, or the Until time passing (Plasma doesn't
        // rewrite the file then). The wait is monotonic, so on a suspended phone it lands at the first wake
        // after; the reader asks afresh each time and is never late.
        rcWatch?.cancel()
        rcWatch = scope.launch(Dispatchers.IO) {
            fileEdits(rc).onStart { emit(Unit) }.collectLatest {
                report(onChange)
                val left = plasmaDndUntil(readRc())?.let { JDuration.between(LocalDateTime.now(), it).toMillis() }
                if (left != null && left > 0) { delay(left + 1_000); report(onChange) }
            }
        }
        try {
            val rule = DBusMatchRuleBuilder.create()
                .withType("signal")
                .withInterface("org.freedesktop.DBus.Properties")
                .withMember("PropertiesChanged")
                .withPath(NOTIF_PATH)
                .build()
            c.addGenericSigHandler(rule) { msg: DBusSignal ->
                try {
                    val params = msg.getParameters() ?: return@addGenericSigHandler
                    val ifaceName = params.getOrNull(0) as? String
                    if (ifaceName != null && ifaceName != NOTIF_IFACE) return@addGenericSigHandler
                    @Suppress("UNCHECKED_CAST")
                    val changed = params.getOrNull(1) as? Map<String, *>
                    // Some servers invalidate rather than emit the new value; either way the state is the
                    // property and the applet's toggle together, so re-read both.
                    @Suppress("UNCHECKED_CAST")
                    val invalidated = params.getOrNull(2) as? List<String>
                    if (changed?.containsKey("Inhibited") == true || invalidated?.contains("Inhibited") == true) report(onChange)
                } catch (e: Exception) {
                    log.debug { "Notifications PropertiesChanged parse error: ${e.message}" }
                }
            }
        } catch (e: Exception) {
            log.debug { "Failed to subscribe to KDE Inhibited changes: ${e.message}" }
        }
    }

    override fun set(dnd: Boolean) {
        val c = connection() ?: return
        try {
            val inhibit = c.getRemoteObject(NOTIF_NAME, NOTIF_PATH, KdeNotificationsInhibit::class.java)
            if (dnd) {
                if (cookie == null) cookie = inhibit.Inhibit("stoandl", "Quiet Time (Pebble watch)", emptyMap())
            } else {
                cookie?.let { inhibit.UnInhibit(it); cookie = null }
            }
        } catch (e: Exception) {
            log.warn { "Failed to set KDE DND=$dnd: ${e.message}" }
        }
    }

    override fun close() {
        try {
            cookie?.let { c ->
                conn?.getRemoteObject(NOTIF_NAME, NOTIF_PATH, KdeNotificationsInhibit::class.java)?.UnInhibit(c)
            }
        } catch (_: Exception) {
        }
        cookie = null
        rcWatch?.cancel()
        rcWatch = null
        conn?.disconnect()
        conn = null
    }
}
