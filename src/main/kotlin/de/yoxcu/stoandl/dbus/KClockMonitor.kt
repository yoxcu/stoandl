@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.dbus

import de.yoxcu.stoandl.alarms.AlarmPin
import de.yoxcu.stoandl.alarms.ClockItem
import de.yoxcu.stoandl.alarms.ClockKind
import de.yoxcu.stoandl.alarms.KClockEvent
import de.yoxcu.stoandl.alarms.KClockRings
import de.yoxcu.stoandl.pebble.ActionRefused
import de.yoxcu.stoandl.pebble.NotifAction
import de.yoxcu.stoandl.pebble.NotifOwner
import de.yoxcu.stoandl.pebble.NotifRequest
import de.yoxcu.stoandl.pebble.NotifRouteTable
import de.yoxcu.stoandl.power.NoWakeups
import de.yoxcu.stoandl.power.delayWallClock
import de.yoxcu.stoandl.util.DbusCallError
import de.yoxcu.stoandl.util.WatchedBus
import de.yoxcu.stoandl.util.callWithReply
import de.yoxcu.stoandl.util.openWatchedSessionBus
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.packets.blobdb.TimelineIcon
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.Introspectable
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid

internal const val KCLOCKD_BUS_NAME = "org.kde.kclockd"

@DBusInterfaceName("org.kde.kclock.Alarm")
interface KClockAlarm : DBusInterface {
    fun dismiss()
    fun snooze()
}

@DBusInterfaceName("org.kde.kclock.Timer")
interface KClockTimer : DBusInterface {
    fun dismiss()
}

/**
 * KClock's (KDE's clock) ringing alarms and timers on the watch, over kclockd's session-bus interface;
 * [KClockRings] has the logic. With the session locked kclockd opens a full-screen window instead of posting a
 * notification, so the notification monitor never sees that ring. Follows signals only, no polling.
 *
 * org.kde.kclockd is D-Bus activatable, so every call goes to its owner's unique name: stoandl never starts it.
 *
 * A ring is an urgent notification through [push] (WatchNotifier.push), owned by this [NotifOwner], its route's
 * token being the alarm's object path. Stop dismisses it in KClock, and so does the wrist's Dismiss: KClock takes a
 * closed notification for a dismissal too, and an alarm that rings on after a Dismiss would surprise.
 */
internal class KClockMonitor(
    private val scope: CoroutineScope,
    private val routes: NotifRouteTable,
    private val push: suspend (req: NotifRequest, ownerId: String, token: String) -> Unit,
    private val retract: suspend (Uuid) -> Unit,
    private val pin: AlarmPin,
    private val holdAwake: (why: String) -> AutoCloseable,
    private val wakeups: () -> Flow<Unit> = { NoWakeups },
    private val openBus: () -> WatchedBus = ::openWatchedSessionBus,
    private val readTimeout: Duration = 20.seconds,
    /** Shorter than [RING_WAIT]: kclockd answers nothing while it runs a finished timer's command. */
    private val timerReadTimeout: Duration = 2.seconds,
    private val callTimeout: Duration = 5.seconds,
    private val reconnectDelay: Duration = 5.seconds,
) : NotifOwner {
    override val id = "stoandl.kclock"
    private val log = KotlinLogging.logger {}

    @Volatile private var session: Session? = null

    /** Follow KClock for what is on ([alerts]: rings on the watch, [alarmPin]: the next alarm's pin), and clear from
     *  the watch what isn't. A card for something that still rings stays over a restart of this. */
    @Synchronized
    fun apply(alerts: Boolean, alarmPin: Boolean) {
        val before = session?.job
        val next = if (alerts || alarmPin) Session(alerts, alarmPin) else null
        session = next
        val job = scope.launch(Dispatchers.IO) {
            before?.cancelAndJoin()
            if (!alerts) clearAllBut(emptySet())
            if (!alarmPin) pin.set(null)
            next?.run()
        }
        next?.job = job
    }

    /** Whether the watch gets a ring of this [kind] from here, so KClock's own notification for it must not follow. */
    suspend fun rings(kind: ClockKind, wait: Duration = RING_WAIT): Boolean =
        session?.takeIf { it.alerts }?.rings?.rings(kind, wait) == true

    override suspend fun onAction(itemId: Uuid, token: String?, actionId: String) = when (actionId) {
        SNOOZE -> ask(itemId, token, "snooze")
        STOP -> ask(itemId, token, "dismiss")
        else -> error("unknown action '$actionId'")
    }

    override suspend fun onReply(itemId: Uuid, token: String?, text: String): Unit = error("an alarm takes no reply")

    override suspend fun onDismiss(itemId: Uuid, token: String?) {
        try {
            ask(itemId, token, "dismiss")
        } catch (e: ActionRefused) {
            log.info { "Not stopping KClock for the dismissed $itemId: ${e.message}" }
        }
    }

    private suspend fun ask(itemId: Uuid, token: String?, method: String) {
        val s = session ?: throw ActionRefused(NOT_RINGING, "KClock isn't followed any more")
        withContext(Dispatchers.IO) { s.ask(itemId, token ?: "", method) }
    }

    /** The routes are the record of which cards are on the watch, also over a restart. */
    private suspend fun clearAllBut(paths: Set<String>) {
        while (true) clear(routes.findItem(id) { it !in paths } ?: return)
    }

    /** Nothing to clear once it was dismissed on the wrist, or if it was never sent (its app is muted). */
    private suspend fun clear(itemId: Uuid) {
        if (routes.get(itemId) != null) retract(itemId)
    }

    private suspend fun show(path: String, itemId: Uuid, item: ClockItem) {
        val stop = NotifAction(STOP, "Stop")
        push(
            NotifRequest(
                appName = kclockName(),
                title = item.title,
                body = when (item.kind) {
                    ClockKind.ALARM -> "%02d:%02d".format(item.hours, item.minutes)
                    ClockKind.TIMER -> item.lengthS.seconds.toString()
                },
                actions = if (item.kind == ClockKind.ALARM) listOf(NotifAction(SNOOZE, "Snooze"), stop) else listOf(stop),
                iconCode = TimelineIcon.AlarmClock.name,
                vibeName = RING_VIBE,
                itemId = itemId,
                urgent = true,
            ),
            id, path,
        )
    }

    private inner class Session(val alerts: Boolean, alarmPin: Boolean) {
        @Volatile var job: Job? = null
        @Volatile private var conn: DBusConnection? = null
        private lateinit var work: CoroutineScope

        val rings: KClockRings = KClockRings(
            alerts = alerts,
            find = ::find,
            read = ::read,
            show = ::show,
            clear = ::clear,
            cardOf = { path -> routes.findItem(id) { it == path } },
            clearAllBut = ::clearAllBut,
            startRingTimer = { path, ring, after ->
                val timer = work.launch {
                    delayWallClock(after, wakeups())
                    post(KClockEvent.RingOver(path, ring))
                }
                AutoCloseable { timer.cancel() }
            },
            onNext = { if (alarmPin) pin.set(it) },
            holdAwake = { holdAwake("a KClock alarm or timer rings") },
        )

        private fun post(event: KClockEvent) = rings.post(event)

        suspend fun run() = coroutineScope {
            work = this
            launch { rings.run() }
            while (isActive) {
                try {
                    follow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "KClock: session-bus connection failed: ${e.message}" }
                } finally {
                    conn?.let { runCatching { it.disconnect() } }
                    conn = null
                }
                post(KClockEvent.BusLost)
                delay(reconnectDelay)
            }
        }

        private suspend fun follow() {
            val bus = openBus()
            val c = bus.conn
            conn = c
            // dbus-java runs these on its one signal thread, in bus order; posting keeps that order. No sender in the
            // rules (dbus-java matches a well-known one against the unique name), so it is checked: here or, for
            // kclockd's, by KClockRings.
            c.addGenericSigHandler(
                DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus")
                    .withMember("NameOwnerChanged").withArg0123(0, KCLOCKD_BUS_NAME).build(),
                DBusSigHandler<DBusSignal> { sig ->
                    val p = sig.parameters
                    if (sig.source == "org.freedesktop.DBus" && p?.getOrNull(0) == KCLOCKD_BUS_NAME) {
                        post(KClockEvent.Owner((p.getOrNull(2) as? String)?.takeIf { it.isNotEmpty() }))
                    }
                },
            )
            for (kind in kinds()) {
                on(c, kind.iface) { sig ->
                    if (ClockKind.of(sig.path) == kind) {
                        post(KClockEvent.Changed(sig.source, sig.path, ringing = sig.name == "ringingChanged"))
                    }
                }
                on(c, kind.iface + "Model") { sig ->
                    val path = (sig.parameters?.getOrNull(0) as? String)?.let { kclockPath(kind, it) }
                    when {
                        path == null -> {}
                        sig.name == "alarmAdded" -> post(KClockEvent.Changed(sig.source, path, ringing = false))
                        sig.name == "alarmRemoved" || sig.name == "timerRemoved" -> post(KClockEvent.Removed(sig.source, path))
                    }
                }
            }
            // Subscribed before the first read, so a change between the two isn't missed. GetNameOwner starts nothing.
            val owner = try {
                c.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java).GetNameOwner(KCLOCKD_BUS_NAME)
            } catch (e: Exception) {
                null // not running
            }
            post(KClockEvent.Owner(owner, read = true))
            bus.awaitDisconnect()
            log.warn { "KClock: session-bus connection lost, reconnecting…" }
        }

        private fun on(c: DBusConnection, iface: String, handle: (DBusSignal) -> Unit) {
            c.addGenericSigHandler(DBusMatchRuleBuilder.create().withType("signal").withInterface(iface).build(),
                DBusSigHandler<DBusSignal> { handle(it) })
        }

        /** The pin needs the alarms only. */
        private fun kinds() = if (alerts) ClockKind.entries else listOf(ClockKind.ALARM)

        /** kclockd has no method that lists its alarms; KClock itself reads them from the introspection too. */
        private fun find(owner: String) {
            work.launch {
                val paths = kinds().flatMap { kind ->
                    try {
                        val c = conn ?: return@launch
                        val list = c.getRemoteObject(owner, kind.root, Introspectable::class.java)
                        childNodes(callWithReply(c, list, "Introspect", readTimeout)?.reply as? String ?: "").map { "${kind.root}/$it" }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        log.warn { "KClock: couldn't list ${kind.root}: ${e.message}" }
                        emptyList()
                    }
                }
                log.debug { "KClock: ${paths.size} alarm(s) and timer(s) at $owner" }
                post(KClockEvent.Found(owner, paths))
            }
        }

        private fun read(owner: String, path: String) {
            work.launch {
                post(try {
                    val timeout = if (ClockKind.of(path) == ClockKind.TIMER) timerReadTimeout else readTimeout
                    KClockEvent.Item(owner, path, get(owner, path, timeout))
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val gone = (e as? DbusCallError)?.name?.substringAfterLast('.') in GONE
                    if (!gone) log.warn { "KClock: couldn't read $path: ${e.message}" }
                    KClockEvent.Item(owner, path, null, gone)
                })
            }
        }

        private suspend fun get(owner: String, path: String, timeout: Duration): ClockItem {
            val kind = ClockKind.of(path) ?: error("not an alarm or timer")
            val c = conn ?: error("no connection")
            val props = c.getRemoteObject(owner, path, Properties::class.java)
            val answer = callWithReply(c, props, "GetAll", timeout, kind.iface) ?: error("no answer")
            return clockItem(kind, answer.reply as Map<*, *>)
        }

        suspend fun ask(itemId: Uuid, path: String, method: String) {
            val owner = rings.owner
            val c = conn
            val kind = ClockKind.of(path)
            if (owner == null || c == null || kind == null || !rings.isRinging(path, itemId)) {
                throw ActionRefused(NOT_RINGING, "it doesn't ring any more")
            }
            try {
                // Asked again right before: dismissing a one-time alarm that doesn't ring can still turn it off, snoozed or not.
                if (!get(owner, path, callTimeout).ringing) throw ActionRefused(NOT_RINGING, "it stopped ringing meanwhile")
                val target = when (kind) {
                    ClockKind.ALARM -> c.getRemoteObject(owner, path, KClockAlarm::class.java)
                    ClockKind.TIMER -> c.getRemoteObject(owner, path, KClockTimer::class.java)
                }
                callWithReply(c, target, method, callTimeout) ?: error("no answer from kclockd")
            } catch (e: DbusCallError) {
                if (e.name.substringAfterLast('.') in GONE) throw ActionRefused(NOT_RINGING, "it is gone")
                throw e
            }
            log.info { "KClock: $method from the watch for $path" }
        }
    }

    private companion object {
        const val SNOOZE = "snooze"
        const val STOP = "stop"
        const val NOT_RINGING = "Not ringing"
        /** Five long buzzes, on/off in ms. */
        const val RING_VIBE = "800,300,800,300,800,300,800,300,800"
        /** From kclockd's notification to its `ringingChanged`: it wakes the screen and pauses the players between. */
        val RING_WAIT = 3.seconds
        /** Errors that mean the alarm, or kclockd, is no longer there. */
        val GONE = setOf("UnknownObject", "UnknownInterface", "ServiceUnknown", "NameHasNoOwner")
    }
}

/** KClock's name, as its sandboxed notifications have it: one entry for per-app settings. */
private fun kclockName(): String = DesktopAppNames.nameOf(KCLOCK_APP_ID).takeIf { it != KCLOCK_APP_ID } ?: "Clock"

private const val KCLOCK_APP_ID = "org.kde.kclock"

/** The object of the alarm or timer with [uuid], which kclockd's signals spell "{…-…}" and its paths don't. */
internal fun kclockPath(kind: ClockKind, uuid: String): String = "${kind.root}/${uuid.filter { it.isLetterOrDigit() }}"

/** The names of the objects right below the one whose introspection [xml] is. */
internal fun childNodes(xml: String): List<String> =
    Regex("""<node\s+name="(\w+)"""").findAll(xml).map { it.groupValues[1] }.toList()

/** An alarm or timer from its properties. */
internal fun clockItem(kind: ClockKind, props: Map<*, *>): ClockItem {
    fun number(key: String) = (props[key]?.let(::unwrapVariant) as? Number)?.toLong() ?: 0
    return ClockItem(
        kind = kind,
        name = dictString(props, if (kind == ClockKind.ALARM) "name" else "label").orEmpty(),
        ringing = dictBool(props, "ringing"),
        hours = number("hours").toInt(),
        minutes = number("minutes").toInt(),
        ringMinutes = number("ringDuration").toInt(),
        nextRing = number("nextRingTime"),
        lengthS = number("length").toInt(),
    )
}

/**
 * Which ring this notification of KClock's is for; null for any other. kclockd names its events in KNotification's
 * hints; in a Flatpak it goes through the portal, which has only the priority: urgent for an alarm, high for a
 * finished timer.
 */
internal fun kclockRing(n: IncomingNotification): ClockKind? = when {
    n.kdeEvent == "kclockd/alarm" -> ClockKind.ALARM
    n.kdeEvent == "kclockd/timerFinished" -> ClockKind.TIMER
    n.source == NotifSource.PORTAL && n.appId == KCLOCK_APP_ID -> when (n.priority) {
        "urgent" -> ClockKind.ALARM
        "high" -> ClockKind.TIMER
        else -> null
    }
    else -> null
}

/** An update of kclockd's notification for a running timer, which it posts anew every second with the time left. The
 *  watch can't change a notification, so each one would be a new alert there. */
internal fun kclockCountdown(n: IncomingNotification): Boolean = n.kdeEvent == "kclockd/timer" && n.replaces
