package de.yoxcu.stoandl.dbus

import de.yoxcu.stoandl.util.openWatchedSessionBus
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.base.AbstractConnectionBase
import org.freedesktop.dbus.connections.transports.AbstractTransport
import org.freedesktop.dbus.connections.transports.TransportConnection
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.messages.Message
import org.freedesktop.dbus.messages.MethodCall
import org.freedesktop.dbus.messages.MethodReturn
import org.freedesktop.dbus.spi.message.IMessageReader
import org.freedesktop.dbus.spi.message.IMessageWriter
import org.freedesktop.dbus.types.UInt32
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.util.concurrent.ConcurrentHashMap

private val log = KotlinLogging.logger {}

private const val NOTIFICATIONS_OBJECT_PATH = "/org/freedesktop/Notifications"
private const val NOTIFICATIONS_NAME = "org.freedesktop.Notifications"
private const val NOTIFICATIONS_IFACE = "org.freedesktop.Notifications"
private const val NOTIFY_MEMBER = "Notify"
private const val PORTAL_IMPL_IFACE = "org.freedesktop.impl.portal.Notification"
private const val GTK_IFACE = "org.gtk.Notifications"
private const val DBUS_NAME = "org.freedesktop.DBus"

/** Bound on Notify calls awaiting their reply (a reply that never comes, e.g. across an owner change). */
private const val MAX_PENDING = 256
private const val PENDING_MAX_AGE_MS = 30_000L

@DBusInterfaceName("org.freedesktop.DBus.Monitoring")
private interface DBusMonitoring : DBusInterface {
    fun BecomeMonitor(rules: Array<String>, flags: UInt32)
}

/** Which interface a notification was posted on — decides how a wrist action is delivered back. */
enum class NotifSource {
    /** `org.freedesktop.Notifications.Notify`: [IncomingNotification.id] is the server-assigned id. */
    FDO,
    /** `org.freedesktop.impl.portal.Notification.AddNotification` (sandboxed apps). Plasma >= 6.7 draws
     *  these inside plasmashell (`plasmanotify`) and never calls `Notify`, so this is the only place they
     *  are visible. */
    PORTAL,
    /** `org.gtk.Notifications.AddNotification` (GApplication apps and xdg-desktop-portal-gnome on GNOME). */
    GTK,
}

data class IncomingNotification(
    /** FDO: the id the notification server assigned. 0 for PORTAL/GTK (they use [appId] + [portalId]). */
    val id: UInt32,
    val appName: String,
    val summary: String,
    val body: String,
    val source: NotifSource = NotifSource.FDO,
    /** FDO: unique bus name of the server that assigned [id] (null if unresolved). */
    val owner: String? = null,
    /** PORTAL/GTK: the app id; FDO: the `desktop-entry` hint, else KNotifications' `x-kde-appname` (a KDE daemon
     *  without a GUI has no desktop entry, and its [appName] is translated), if any. */
    val appId: String? = null,
    /** PORTAL/GTK: the app's own notification id. */
    val portalId: String? = null,
    /** PORTAL: the bus name the portal frontend addressed (the backend that shows it). */
    val backend: String? = null,
    /** FDO: the notification's actions as (key, label), in order. */
    val actions: List<Pair<String, String>> = emptyList(),
    /** FDO: the `transient` hint — a passing notice the server keeps out of its history. */
    val transient: Boolean = false,
    /** FDO: a picture the notification is about, as a `file:` URI or path: the first image file in the
     *  `x-kde-urls` hint (KNotification `setUrls`, e.g. Spectacle's screenshot). Sender avatars
     *  (`image-data`, `image-path`, portal/GTK icons) are deliberately not taken. */
    val attachment: String? = null,
    /** FDO: a voice message the notification is about, as a `file:` URI or path: NeoChat's private hint
     *  `x-neochat-voice-message`, an Ogg/Opus file that lives as long as the notification. */
    val voiceNote: String? = null,
    /** Critical urgency: FDO `urgency` hint 2, portal/GTK priority `urgent` (alarms, incoming calls). */
    val urgent: Boolean = false,
    /** What kind of event it is, by the notification spec's `category` hint (or the portal's key), e.g.
     *  `call.incoming`. */
    val category: String? = null,
    /** FDO: which of its events a KDE app's notification is for, `component/event` from KNotification's
     *  `x-kde-appname` and `x-kde-eventId` hints, e.g. `kclockd/alarm`. */
    val kdeEvent: String? = null,
    /** FDO: it takes the place of an earlier one (`replaces_id`). */
    val replaces: Boolean = false,
    /** PORTAL/GTK: the priority it asks for (`low`, `normal`, `high`, `urgent`), if any. */
    val priority: String? = null,
)

/** What the passive monitor reports. */
sealed interface NotificationEvent {
    data class Posted(val notification: IncomingNotification) : NotificationEvent
    /** The notification server closed FDO notification [id] ([reason] per the spec: 1 expired, 2 dismissed,
     *  3 closed by CloseNotification, 4 undefined). */
    data class Closed(val owner: String?, val id: UInt32, val reason: UInt32) : NotificationEvent
    /** An app withdrew a PORTAL/GTK notification. */
    data class Removed(val source: NotifSource, val appId: String, val portalId: String) : NotificationEvent
    /** org.freedesktop.Notifications has a new owner (or none): every FDO id seen so far is stale. Also
     *  sent with the current owner each time the monitor (re)connects. The monitor itself never needs it:
     *  its rules follow the name. */
    data class OwnerChanged(val owner: String?) : NotificationEvent
}

private data class PendingNotify(
    val appName: String,
    val summary: String,
    val body: String,
    val appId: String?,
    val actions: List<Pair<String, String>>,
    val transient: Boolean,
    val attachment: String?,
    val voiceNote: String?,
    val urgent: Boolean,
    val category: String?,
    val kdeEvent: String?,
    /** It updates a notification already shown (`replaces_id`). */
    val replaces: Boolean,
    val atMs: Long,
)

/** The notification last posted under one app name and title. */
private data class LastSeen(val atMs: Long, val body: String)

/** Unwrap D-Bus [Variant]s (possibly nested) to their value. */
internal fun unwrapVariant(v: Any?): Any? {
    var x = v
    while (x is Variant<*>) x = x.getValue()
    return x
}

/** The `as` actions argument of Notify (key, label, key, label, …) as pairs. dbus-java hands `as` over as a
 *  List or an array depending on the path; both are accepted. A trailing unpaired key is dropped. */
internal fun parseNotifyActions(raw: Any?): List<Pair<String, String>> {
    val flat: List<String> = when (raw) {
        is List<*> -> raw.map { it?.toString() ?: "" }
        is Array<*> -> raw.map { it?.toString() ?: "" }
        else -> return emptyList()
    }
    return flat.chunked(2).filter { it.size == 2 && it[0].isNotEmpty() }.map { it[0] to it[1] }
}

/** A string-valued entry of an `a{sv}` map (Notify hints, a portal/GTK notification dict). */
internal fun dictString(dict: Any?, key: String): String? =
    ((dict as? Map<*, *>)?.get(key)?.let(::unwrapVariant) as? String)?.takeIf { it.isNotEmpty() }

/** File types the image pipeline decodes, by extension. */
private val IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "gif", "bmp")

/** The first local image file among a Notify's `x-kde-urls` (KNotification `setUrls`), or null. */
internal fun imageAttachment(hints: Any?): String? {
    val urls = when (val v = (hints as? Map<*, *>)?.get("x-kde-urls")?.let(::unwrapVariant)) {
        is List<*> -> v
        is Array<*> -> v.asList()
        else -> return null
    }
    return urls.asSequence().filterIsInstance<String>().firstOrNull { u ->
        (u.startsWith("file:") || u.startsWith("/")) &&
            u.substringAfterLast('/').substringAfterLast('.', "").lowercase() in IMAGE_EXTENSIONS
    }
}

/** The local voice message file a Notify names ([IncomingNotification.voiceNote]), or null. */
internal fun voiceNoteFile(hints: Any?): String? =
    dictString(hints, "x-neochat-voice-message")?.takeIf { it.startsWith("file:") || it.startsWith("/") }

/** A boolean entry of an `a{sv}` map. The spec types hints like `transient` as `b`; some senders use an integer. */
internal fun dictBool(dict: Any?, key: String): Boolean =
    when (val v = (dict as? Map<*, *>)?.get(key)?.let(::unwrapVariant)) {
        is Boolean -> v
        is Number -> v.toLong() != 0L
        else -> false
    }

/** A KNotification's `component/event` ([IncomingNotification.kdeEvent]), or null. */
internal fun kdeEvent(hints: Any?): String? =
    dictString(hints, "x-kde-appname")?.let { app -> dictString(hints, "x-kde-eventId")?.let { "$app/$it" } }

/** A Notify's `urgency` hint (a byte) is 2, critical. */
internal fun criticalUrgency(hints: Any?): Boolean =
    ((hints as? Map<*, *>)?.get("urgency")?.let(::unwrapVariant) as? Number)?.toInt() == 2

/** A portal/GTK notification dict asks for urgent priority (`priority` "urgent", or GLib's older `urgent` flag). */
internal fun urgentPriority(dict: Any?): Boolean =
    dictString(dict, "priority") == "urgent" || dictBool(dict, "urgent")

/**
 * Suppresses the second sighting of one notification that reaches the bus twice:
 * - GNOME: xdg-desktop-portal-gnome forwards a portal notification to `org.gtk.Notifications` with the
 *   same (app_id, id);
 * - Plasma <= 6.6: xdg-desktop-portal-kde turns it into a `Notify` whose `desktop-entry` hint is the app id.
 * The first sighting wins; a key is remembered for [windowMs].
 */
internal class CrossSourceDedupe(private val windowMs: Long = 2_000L) {
    private val seen = LinkedHashMap<String, Long>()

    @Synchronized fun admitPortalOrGtk(appId: String, id: String, title: String, nowMs: Long): Boolean {
        prune(nowMs)
        val key = "id|$appId|$id"
        val prev = seen[key]
        if (prev != null && nowMs - prev < windowMs) return false
        seen[key] = nowMs
        seen["title|$appId|$title"] = nowMs
        return true
    }

    @Synchronized fun admitFdo(desktopEntry: String?, title: String, nowMs: Long): Boolean {
        if (desktopEntry == null) return true
        prune(nowMs)
        val prev = seen["title|$desktopEntry|$title"] ?: return true
        return nowMs - prev >= windowMs
    }

    private fun prune(nowMs: Long) {
        if (seen.size < 64) return
        seen.entries.removeIf { nowMs - it.value >= windowMs }
    }
}

/**
 * The display name of an app id (`org.kde.neochat` → `NeoChat`) from its `.desktop` file, so a portal or
 * GTK notification gets the same per-app mute entry as the app's `Notify` ones. Falls back to the id.
 */
internal object DesktopAppNames {
    private val cache = ConcurrentHashMap<String, String>()

    fun nameOf(appId: String): String = cache.getOrPut(appId) { lookup(appId) ?: appId }

    private fun lookup(appId: String): String? {
        if (appId.isEmpty() || appId.contains('/')) return null
        val home = System.getProperty("user.home")
        val dataHome = System.getenv("XDG_DATA_HOME")?.takeIf { it.isNotEmpty() } ?: "$home/.local/share"
        val dataDirs = (System.getenv("XDG_DATA_DIRS")?.takeIf { it.isNotEmpty() } ?: "/usr/local/share:/usr/share")
            .split(':')
        val roots = listOf(dataHome) + dataDirs +
            listOf("$dataHome/flatpak/exports/share", "/var/lib/flatpak/exports/share")
        for (root in roots) {
            val f = File(root, "applications/$appId.desktop")
            if (!f.isFile) continue
            return runCatching { desktopName(f.readLines()) }.getOrNull()
        }
        return null
    }

    /** `Name=` of the `[Desktop Entry]` group (unlocalised). */
    internal fun desktopName(lines: List<String>): String? {
        var inEntry = false
        for (raw in lines) {
            val line = raw.trim()
            if (line.startsWith("[")) { inEntry = line == "[Desktop Entry]"; continue }
            if (inEntry && line.startsWith("Name=")) return line.removePrefix("Name=").trim().takeIf { it.isNotEmpty() }
        }
        return null
    }
}

/** A pending Notify call: serials count per connection, so the caller is part of the key. */
private data class CallKey(val caller: String, val serial: Long)

/**
 * The monitor's bookkeeping, apart from the D-Bus message types so it can be tested on its own:
 * - Notify calls are recorded by (caller, serial); the server's reply carries the id it assigned, and only
 *   then is the notification emitted. The reply goes to the caller (its destination) with the call's
 *   serial as reply-serial, so the key also tells two apps' calls with the same serial apart.
 * - portal / GTK AddNotification and RemoveNotification calls (no reply needed: the app picks the id);
 * - NotificationClosed from the notification server, and NameOwnerChanged for its name.
 * The bus only passes on replies and NotificationClosed from whoever owns org.freedesktop.Notifications
 * at that moment (the monitor's rules name the well-known name), so the sender of either is the server
 * that assigned the id. One instance lives across monitor reconnects.
 */
internal class NotificationMonitorState(
    private val emit: (NotificationEvent) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
) {
    private val pending = ConcurrentHashMap<CallKey, PendingNotify>()
    private val lastSeen = ConcurrentHashMap<String, LastSeen>()
    private val crossDedupe = CrossSourceDedupe()

    fun onNotifyCall(caller: String?, serial: Long, params: Array<Any?>?) {
        if (caller == null || params == null || params.size < 5) return
        val summary = params[3] as? String ?: ""
        if (summary.isEmpty()) return
        val now = nowMs()
        if (pending.size >= MAX_PENDING) pending.entries.removeIf { now - it.value.atMs > PENDING_MAX_AGE_MS }
        if (pending.size >= MAX_PENDING) pending.clear()
        pending[CallKey(caller, serial)] = PendingNotify(
            appName = params[0] as? String ?: "",
            summary = summary,
            body = params[4] as? String ?: "",
            appId = dictString(params.getOrNull(6), "desktop-entry") ?: dictString(params.getOrNull(6), "x-kde-appname"),
            actions = parseNotifyActions(params.getOrNull(5)),
            transient = dictBool(params.getOrNull(6), "transient"),
            attachment = imageAttachment(params.getOrNull(6)),
            voiceNote = voiceNoteFile(params.getOrNull(6)),
            urgent = criticalUrgency(params.getOrNull(6)),
            category = dictString(params.getOrNull(6), "category"),
            kdeEvent = kdeEvent(params.getOrNull(6)),
            replaces = (params[1] as? Number)?.toLong()?.let { it != 0L } == true,
            atMs = now,
        )
    }

    /** A method_return from [server] to [caller] answering its call [replySerial]. [params] is read only for
     *  a Notify reply: the server answers many other calls. */
    fun onReturn(server: String?, caller: String?, replySerial: Long, params: () -> Array<Any?>?) {
        if (caller == null) return
        val p = pending.remove(CallKey(caller, replySerial)) ?: return
        val id = when (val rawId = params()?.firstOrNull() ?: return) {
            is UInt32 -> rawId
            is Long   -> UInt32(rawId)
            is Int    -> UInt32(rawId.toLong())
            else      -> return
        }
        val now = nowMs()
        // Our own "desktop-only" alerts carry a matching direct watch notification, so don't
        // bridge them (otherwise the watch would show the alert twice).
        if (p.appName == STOANDL_DESKTOP_ONLY_APP) return
        // Plasma <= 6.6 turns a portal notification (already bridged) into a Notify as well.
        if (!crossDedupe.admitFdo(p.appId, p.summary, now)) return
        val prev = lastSeen.put("${p.appName}|${p.summary}", LastSeen(now, p.body))
        if (lastSeen.size > 512) lastSeen.entries.removeIf { now - it.value.atMs > 1_000L }
        // One notification seen twice, or updated in quick steps. Two texts under one title at once are neither:
        // Spacebar posts everything that came in while the modem was off in one go, each as "Message from Anna".
        val repeated = prev != null && now - prev.atMs < 200L && (p.replaces || p.body == prev.body)
        if (!repeated) {
            emit(NotificationEvent.Posted(IncomingNotification(
                id, p.appName, p.summary, p.body,
                source = NotifSource.FDO, owner = server, appId = p.appId, actions = p.actions,
                transient = p.transient, attachment = p.attachment, voiceNote = p.voiceNote,
                urgent = p.urgent, category = p.category, kdeEvent = p.kdeEvent, replaces = p.replaces,
            )))
        }
    }

    fun onAddNotification(source: NotifSource, backend: String?, params: Array<Any?>?) {
        if (params == null || params.size < 3) return
        val appId = params[0] as? String ?: return
        val id = params[1] as? String ?: return
        val dict = unwrapVariant(params[2])
        val title = dictString(dict, "title") ?: return
        val body = dictString(dict, "body") ?: ""
        if (!crossDedupe.admitPortalOrGtk(appId, id, title, nowMs())) return
        emit(NotificationEvent.Posted(IncomingNotification(
            id = UInt32(0), appName = DesktopAppNames.nameOf(appId), summary = title, body = body,
            source = source, appId = appId, portalId = id,
            backend = if (source == NotifSource.PORTAL) backend else null,
            urgent = urgentPriority(dict),
            category = dictString(dict, "category"),
            priority = dictString(dict, "priority"),
        )))
    }

    fun onRemoveNotification(source: NotifSource, params: Array<Any?>?) {
        val appId = params?.getOrNull(0) as? String ?: return
        val id = params.getOrNull(1) as? String ?: return
        emit(NotificationEvent.Removed(source, appId, id))
    }

    /** NameOwnerChanged for org.freedesktop.Notifications. Nothing to rebuild: the rules follow the name. A
     *  restart passes through "no owner" (gone, then appeared); only a hand-over changes it directly. */
    fun onOwnerChanged(oldOwner: String?, newOwner: String?) {
        when {
            oldOwner == newOwner -> return
            oldOwner == null -> log.info { "Notification server appeared: $newOwner" }
            newOwner == null -> log.info { "Notification server gone: $oldOwner" }
            else -> log.info { "Notification server changed: $oldOwner → $newOwner" }
        }
        emit(NotificationEvent.OwnerChanged(newOwner))
    }

    fun onClosed(server: String?, params: Array<Any?>?) {
        val id = params?.getOrNull(0) as? UInt32 ?: return
        val reason = params.getOrNull(1) as? UInt32 ?: UInt32(4)
        emit(NotificationEvent.Closed(server, id, reason))
    }
}

/** Wraps the transport reader: hands each monitored message to [state], then on to dbus-java. */
private class InterceptingReader(
    private val inner: IMessageReader,
    private val state: NotificationMonitorState,
    private val failedKinds: MutableSet<String>,
) : IMessageReader {

    override fun readMessage(): Message? {
        val msg = inner.readMessage() ?: return null
        try {
            when (msg) {
                is MethodCall -> onCall(msg)
                is MethodReturn -> state.onReturn(msg.getSource(), msg.getDestination(), msg.getReplySerial()) { msg.getParameters() }
                is DBusSignal -> onSignal(msg)
            }
        } catch (e: Exception) {
            // A message we can't read is silent otherwise: say so once per kind.
            val kind = "${msg.javaClass.simpleName} ${msg.getInterface()}.${msg.getName()}"
            if (failedKinds.add(kind)) log.warn(e) { "Notification monitor could not read a $kind" }
        }
        return msg
    }

    private fun onCall(msg: MethodCall) {
        val iface = msg.getInterface()
        val source = when (iface) {
            PORTAL_IMPL_IFACE -> NotifSource.PORTAL
            GTK_IFACE -> NotifSource.GTK
            else -> null
        }
        when {
            iface == NOTIFICATIONS_IFACE && msg.getName() == NOTIFY_MEMBER ->
                state.onNotifyCall(msg.getSource(), msg.getSerial(), msg.getParameters())
            source != null && msg.getName() == "AddNotification" ->
                state.onAddNotification(source, msg.getDestination(), msg.getParameters())
            source != null && msg.getName() == "RemoveNotification" ->
                state.onRemoveNotification(source, msg.getParameters())
        }
    }

    private fun onSignal(msg: DBusSignal) {
        val iface = msg.getInterface()
        val member = msg.getName()
        when {
            // The rule has no sender key (dbus-broker never passes a sender-narrowed arg0 NameOwnerChanged
            // rule to a monitor); the bus sets the sender, so this check is what keeps a peer from forging it.
            iface == DBUS_NAME && member == "NameOwnerChanged" && msg.getSource() == DBUS_NAME -> {
                val params = msg.getParameters() ?: return
                if (params.getOrNull(0) != NOTIFICATIONS_NAME) return
                state.onOwnerChanged(
                    (params.getOrNull(1) as? String)?.takeIf { it.isNotEmpty() },
                    (params.getOrNull(2) as? String)?.takeIf { it.isNotEmpty() },
                )
            }
            iface == NOTIFICATIONS_IFACE && member == "NotificationClosed" ->
                state.onClosed(msg.getSource(), msg.getParameters())
        }
    }

    override fun isClosed() = inner.isClosed()
    override fun close() = inner.close()
}

fun monitorNotifications(): Flow<NotificationEvent> = callbackFlow {
    launch {
        // Kept across reconnects: the dedupe windows and the Notify calls still awaiting their reply.
        val state = NotificationMonitorState(emit = { event -> trySend(event) })
        val failedKinds = ConcurrentHashMap.newKeySet<String>()

        // Reflected accessors — reused across reconnect iterations.
        val getTransportMethod = AbstractConnectionBase::class.java
            .getDeclaredMethod("getTransport")
            .also { it.isAccessible = true }
        val writerField = TransportConnection::class.java
            .getDeclaredField("writer")
            .also { it.isAccessible = true }
        val readerField = TransportConnection::class.java
            .getDeclaredField("reader")
            .also { it.isAccessible = true }

        while (isActive) {
            val monitorBus = try {
                openWatchedSessionBus()
            } catch (e: Exception) {
                log.warn { "BecomeMonitor: cannot open DBus connection: ${e.message}" }
                delay(2000)
                continue
            }
            val monitorConn = monitorBus.conn
            var tc: TransportConnection? = null
            var originalWriter: IMessageWriter? = null
            try {
                monitorConn.addFallback(NOTIFICATIONS_OBJECT_PATH, object : FreedesktopNotifications {
                    override fun isRemote() = false
                    override fun getObjectPath() = NOTIFICATIONS_OBJECT_PATH

                    // Notifications are emitted by InterceptingReader on MethodReturn so we
                    // have the real daemon-assigned ID. This handler is intentionally a no-op.
                    override fun Notify(
                        app_name: String, replaces_id: UInt32, app_icon: String,
                        summary: String, body: String, actions: List<String>,
                        hints: Map<String, Variant<*>>, expire_timeout: Int,
                    ): UInt32 = UInt32(0)

                    override fun CloseNotification(id: UInt32) {}
                    override fun GetCapabilities(): List<String> = emptyList()
                    override fun GetServerInformation(): Array<String> = arrayOf("stoandl", "stoandl", "1.0", "1.2")
                })

                val monitoring = monitorConn.getRemoteObject(
                    "org.freedesktop.DBus", "/org/freedesktop/DBus", DBusMonitoring::class.java,
                )

                // The current server, for the log and DesktopNotifOwner; the rules don't depend on it. Must
                // happen before BecomeMonitor — the monitor connection can no longer make normal method calls
                // afterwards. A server that takes the name in between is caught up by DesktopNotifOwner from
                // the owner of its first notification.
                val daemonOwner = try {
                    val dbus = monitorConn.getRemoteObject(
                        "org.freedesktop.DBus", "/org/freedesktop/DBus",
                        org.freedesktop.dbus.interfaces.DBus::class.java,
                    )
                    dbus.GetNameOwner(NOTIFICATIONS_NAME)
                } catch (e: Exception) {
                    // Normal at login, before the shell takes the name; NameOwnerChanged announces it.
                    log.info { "No owner of $NOTIFICATIONS_NAME yet (${e.message}) — waiting for a notification server" }
                    null
                }
                if (daemonOwner != null) log.info { "Notification server: $daemonOwner" }
                trySend(NotificationEvent.OwnerChanged(daemonOwner))

                val transport = getTransportMethod.invoke(monitorConn) as AbstractTransport
                tc = transport.getTransportConnection()

                // Install intercepting reader *before* BecomeMonitor so that the Notify call
                // serial is captured before the matching MethodReturn can arrive.
                val originalReader = tc.getReader()
                readerField.set(tc, InterceptingReader(originalReader, state, failedKinds))

                // Replies and NotificationClosed only from the notification server. A well-known sender key
                // matches whoever is the name's primary owner when the message is sent (dbus-daemon and
                // dbus-broker both resolve it per message, for monitors too), so these rules follow the server
                // through login and restarts, and catch the reply to the Notify that bus-activated it. An
                // unnarrowed method_return rule would receive *every* reply on the bus — a firehose that makes
                // the bus drop the monitor for falling behind (EOF on the transport). NameOwnerChanged has no
                // sender key: dbus-broker never delivers a sender='org.freedesktop.DBus' + arg0 rule to a
                // monitor (it files it per name, and monitors only read the wildcard and sender registries).
                monitoring.BecomeMonitor(
                    arrayOf(
                        "type='method_call',interface='$NOTIFICATIONS_IFACE',member='$NOTIFY_MEMBER'",
                        "type='method_call',interface='$PORTAL_IMPL_IFACE',member='AddNotification'",
                        "type='method_call',interface='$PORTAL_IMPL_IFACE',member='RemoveNotification'",
                        "type='method_call',interface='$GTK_IFACE',member='AddNotification'",
                        "type='method_call',interface='$GTK_IFACE',member='RemoveNotification'",
                        "type='method_return',sender='$NOTIFICATIONS_NAME'",
                        "type='signal',sender='$NOTIFICATIONS_NAME',interface='$NOTIFICATIONS_IFACE',member='NotificationClosed'",
                        "type='signal',interface='$DBUS_NAME',member='NameOwnerChanged',arg0='$NOTIFICATIONS_NAME'",
                    ),
                    UInt32(0),
                )

                // Install no-op writer after BecomeMonitor so the BecomeMonitor call itself
                // goes through. BecomeMonitor connections must never write back to the daemon.
                originalWriter = writerField.get(tc) as IMessageWriter
                writerField.set(tc, object : IMessageWriter {
                    override fun writeMessage(msg: Message?) {}
                    override fun isClosed(): Boolean = false
                    override fun close() {}
                })

                log.info { "Notification monitor: BecomeMonitor active" }

                monitorBus.awaitDisconnect()
                if (isActive) log.warn { "BecomeMonitor connection lost, reconnecting..." }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log.warn { "BecomeMonitor error: ${e.message}" }
            } finally {
                if (tc != null && originalWriter != null) {
                    try { writerField.set(tc, originalWriter) } catch (_: Exception) {}
                }
                try { monitorConn.disconnect() } catch (_: Exception) {}
            }
            if (isActive) delay(1000)
        }
    }

    awaitClose { log.info { "DBus notification monitor stopping" } }
}
