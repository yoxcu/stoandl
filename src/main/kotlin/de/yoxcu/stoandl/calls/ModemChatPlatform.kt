package de.yoxcu.stoandl.calls

import de.yoxcu.stoandl.dbus.MM_BUS_NAME
import de.yoxcu.stoandl.dbus.MM_MESSAGING_IFACE
import de.yoxcu.stoandl.dbus.MM_MODEM_IFACE
import de.yoxcu.stoandl.dbus.MM_MODEM_STATE_ENABLED
import de.yoxcu.stoandl.dbus.MM_OBJECT_PATH
import de.yoxcu.stoandl.dbus.ModemMessaging
import de.yoxcu.stoandl.dbus.ModemSms
import de.yoxcu.stoandl.power.NoWakeups
import de.yoxcu.stoandl.power.delayUntilWallClock
import de.yoxcu.stoandl.util.WatchedBus
import de.yoxcu.stoandl.util.openWatchedSystemBus
import de.yoxcu.stoandl.util.unwrapVariant
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.chat.ChatAvailability
import io.rebble.libpebblecommon.chat.ChatPlatform
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import org.freedesktop.dbus.DBusAsyncReply
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.DBusSigHandler
import org.freedesktop.dbus.interfaces.ObjectManager
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.messages.Error as DBusError
import org.freedesktop.dbus.types.Variant
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

/**
 * The watch's Send Text app (libpebble3's Chat) over ModemManager's SMS (system bus): [send] creates the message
 * on the modem's `Messaging` interface, sends it and deletes it from the modem again, so nothing piles up in its
 * store. The messages are the modem's own, not an SMS app's, so they never show in Spacebar's or Chatty's
 * history.
 *
 * [availability] is [ChatAvailability.Ready] while a modem with the Messaging interface is enabled, else
 * [ChatAvailability.Unsupported] (no ModemManager, no modem, no Messaging, the modem off), and
 * [ChatAvailability.NeedsPermission] for [refusalHold] after polkit refused a message (or until the modem
 * changes): nothing can retry while the app is off the watch, so a refusal is not held for good. It follows
 * ModemManager's own signals (a modem or interface added or removed, a modem's State, ModemManager starting or
 * stopping), not a poll. libpebble3 keeps the watch's replies record, and so the app, only while Ready.
 *
 * Built only while `chat.enabled` is on; [start] opens its own system-bus connection, as
 * [de.yoxcu.stoandl.dbus.ModemManagerCallMonitor] does, and reconnects when it drops.
 */
internal class ModemChatPlatform(
    private val scope: CoroutineScope,
    private val openBus: () -> WatchedBus = ::openWatchedSystemBus,
    /** How long a Send may take before it counts as failed. The watch says "Sending…" after 4 s and gets the
     *  outcome later as a notification (libpebble3's ChatManager). */
    private val sendTimeout: Duration = 60.seconds,
    private val reconnectDelay: Duration = 5.seconds,
    /** How long a polkit refusal keeps the app off the watch before the next message may try again. */
    private val refusalHold: Duration = 10.minutes,
) : ChatPlatform {
    private val log = KotlinLogging.logger {}

    private val _availability = MutableStateFlow(ChatAvailability.Unsupported)
    override val availability: StateFlow<ChatAvailability> = _availability.asStateFlow()

    @Volatile private var conn: DBusConnection? = null
    /** The modem messages go out on: the first enabled one with Messaging, by path. */
    @Volatile private var modemPath: String? = null
    /** Until when (epoch ms) a polkit refusal on [modemPath] holds; 0 for none. */
    @Volatile private var refusedUntilMs = 0L
    private val changed = Channel<Unit>(Channel.CONFLATED)

    // ChatManager's starred-contact seed sets its "seeded" flag for good on the first answer; Linux has no starred
    // contacts, so the favourites are only what the user adds (`stoandl chat add`, the GUI).
    override suspend fun starredContacts(): List<Pair<String, String>> = emptyList()

    fun start() {
        scope.launch(Dispatchers.IO) {
            while (isActive) {
                try {
                    follow()
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "Send Text: ModemManager connection failed: ${e.message}" }
                }
                conn?.let { runCatching { it.disconnect() } }
                conn = null
                update(null)
                if (isActive) delay(reconnectDelay)
            }
        }
    }

    private suspend fun follow() = coroutineScope {
        val bus = openBus()
        val c = bus.conn
        conn = c
        val handler = DBusSigHandler<DBusSignal> { changed.trySend(Unit) }
        // A modem's other properties (SignalQuality, AccessTechnologies…) change all the time and none is read here,
        // so only a State change re-reads the modems.
        val stateHandler = DBusSigHandler<DBusSignal> { if (changesState(it)) changed.trySend(Unit) }
        // No sender in any rule: dbus-java matches a sender against the unique name, so a well-known one never fires.
        listOf(
            DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus.ObjectManager")
                .withPath(MM_OBJECT_PATH).build() to handler,
            DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus.Properties")
                .withMember("PropertiesChanged").withArg0123(0, MM_MODEM_IFACE).build() to stateHandler,
            DBusMatchRuleBuilder.create().withType("signal").withInterface("org.freedesktop.DBus")
                .withMember("NameOwnerChanged").withArg0123(0, MM_BUS_NAME).build() to handler,
        ).forEach { (rule, h) -> c.addGenericSigHandler(rule, h) }
        // Subscribed before the first read, so a change between the two isn't missed.
        val reader = launch {
            while (true) {
                update(readyModem(c))
                changed.receive()
            }
        }
        try {
            bus.awaitDisconnect()
            log.warn { "Send Text: system-bus connection lost, reconnecting…" }
        } finally {
            reader.cancel()
        }
    }

    private fun readyModem(c: DBusConnection): String? = try {
        readyModem(c.getRemoteObject(MM_BUS_NAME, MM_OBJECT_PATH, ObjectManager::class.java).GetManagedObjects())
    } catch (e: Exception) {
        log.debug { "Send Text: no modem list (${e.message})" }
        null
    }

    private fun update(modem: String?) {
        if (modem != modemPath) {
            modemPath = modem
            refusedUntilMs = 0
            if (modem != null) log.info { "Send Text: ready on $modem" } else log.info { "Send Text: no enabled modem that can send" }
        }
        _availability.value = when {
            modem == null -> ChatAvailability.Unsupported
            System.currentTimeMillis() < refusedUntilMs -> ChatAvailability.NeedsPermission
            else -> ChatAvailability.Ready
        }
    }

    override suspend fun send(number: String, text: String): Boolean {
        val c = conn
        val modem = modemPath
        if (c == null || modem == null) {
            log.warn { "Send Text: no modem to send on" }
            return false
        }
        return withContext(Dispatchers.IO) {
            val messaging = c.getRemoteObject(MM_BUS_NAME, modem, ModemMessaging::class.java)
            val sms = try {
                val props = mapOf("number" to Variant(ChatControl.smsNumber(number)), "text" to Variant(text))
                call(c, messaging, "Create", CREATE_TIMEOUT, props)?.reply as? DBusPath
            } catch (e: ModemError) {
                failed("Create", e)
                return@withContext false
            }
            if (sms == null) {
                log.warn { "Send Text: the modem didn't create the SMS within $CREATE_TIMEOUT" }
                return@withContext false
            }
            try {
                val sent = call(c, c.getRemoteObject(MM_BUS_NAME, sms.path, ModemSms::class.java), "Send", sendTimeout) != null
                if (sent) log.info { "Send Text: SMS sent (${text.length} chars)" }
                else log.warn { "Send Text: the modem didn't confirm the SMS within $sendTimeout" }
                sent
            } catch (e: ModemError) {
                failed("Send", e)
                false
            } finally {
                try {
                    messaging.Delete(sms)
                } catch (e: Exception) {
                    log.debug { "Send Text: couldn't delete ${sms.path} from the modem: ${e.message}" }
                }
            }
        }
    }

    /** [method] on [obj], waiting up to [timeout]: its reply, or null without one in time; a D-Bus error throws
     *  [ModemError]. Read from the reply message, not through a proxy: dbus-java keeps an error's name only for
     *  the few it has a class for, never ModemManager's, so a proxy's exception can't tell a polkit refusal. */
    private suspend fun call(c: DBusConnection, obj: DBusInterface, method: String, timeout: Duration, vararg args: Any): DBusAsyncReply<*>? {
        val reply = try {
            c.callMethodAsync(obj, method, *args)
        } catch (e: DBusExecutionException) {
            throw ModemError(e.javaClass.name, e.message)
        }
        val deadline = System.nanoTime() + timeout.inWholeNanoseconds
        val answer = runInterruptible {
            while (!reply.call.hasReply()) {
                val left = (deadline - System.nanoTime()) / 1_000_000
                if (left <= 0) return@runInterruptible null
                // getReply swallows an interrupt (it re-sets the flag), so a cancellation is checked here.
                if (Thread.interrupted()) throw InterruptedException()
                reply.call.getReply(left)
            }
            reply.call.getReply()
        } ?: return null
        if (answer is DBusError) throw ModemError(answer.name.orEmpty(), answer.exception.message)
        return reply
    }

    private fun failed(step: String, e: ModemError) {
        log.warn { "Send Text: $step failed: ${e.name} ${e.message}" }
        if (isRefusal(e.name)) {
            val until = System.currentTimeMillis() + refusalHold.inWholeMilliseconds
            refusedUntilMs = until
            update(modemPath)
            // Re-checked once the hold is over (a later refusal holds on, by its own deadline).
            scope.launch {
                delayUntilWallClock(until, NoWakeups)
                update(modemPath)
            }
        }
    }

    /** A D-Bus error a ModemManager call answered, by its [name]. */
    private class ModemError(val name: String, message: String?) : Exception(message)

    internal companion object {
        /** The first modem, by path, that has the Messaging interface and is enabled ([MM_MODEM_STATE_ENABLED] or
         *  beyond: registered, connected…), from ModemManager's GetManagedObjects. */
        fun readyModem(objects: Map<DBusPath, Map<String, Map<String, Variant<*>>>>): String? =
            objects.entries.filter { (_, ifaces) ->
                val state = (unwrapVariant(ifaces[MM_MODEM_IFACE]?.get("State")) as? Number)?.toInt()
                MM_MESSAGING_IFACE in ifaces && state != null && state >= MM_MODEM_STATE_ENABLED
            }.map { it.key.path }.minOrNull()

        /** How long Create may take: dbus-java's own default for a blocking call. */
        private val CREATE_TIMEOUT = 20.seconds

        /** polkit's refusal, by the D-Bus error's name, as ModemManager reports it (`…Error.Core.Unauthorized`) or
         *  the bus, for a policy that denies the call itself. */
        fun isRefusal(errorName: String): Boolean =
            errorName.endsWith(".Unauthorized") || errorName == "org.freedesktop.DBus.Error.AccessDenied"

        /** Whether a modem's PropertiesChanged ([signal]: interface, changed, invalidated) touches its State; an
         *  unreadable one counts as a change, so it is re-read rather than missed. */
        fun changesState(signal: DBusSignal): Boolean = try {
            val params = signal.parameters
            (params.getOrNull(1) as? Map<*, *>)?.containsKey("State") == true || (params.getOrNull(2) as? List<*>)?.contains("State") == true
        } catch (e: Exception) {
            true
        }
    }
}
