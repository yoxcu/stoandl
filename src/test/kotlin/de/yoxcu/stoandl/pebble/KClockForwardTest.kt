@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.alarms.ClockKind
import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.contacts.DialerNameCache
import de.yoxcu.stoandl.dbus.IncomingNotification
import de.yoxcu.stoandl.dbus.NotificationEvent
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.secret.FileSecretStore
import de.yoxcu.stoandl.testutil.strictStub
import de.yoxcu.stoandl.voice.VoiceBackends
import de.yoxcu.stoandl.voice.VoiceModels
import de.yoxcu.stoandl.voice.VoiceNotes
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.BaseAttribute
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineAttribute
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.types.UInt32
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** KClock's own notifications next to the alerts from its D-Bus interface: one alert per ring. */
class KClockForwardTest {
    private val dir = Files.createTempDirectory("kclock").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sent = CopyOnWriteArrayList<String>()
    private val events = MutableSharedFlow<NotificationEvent>()
    /** What the watch has from the interface. */
    private val onWatch = CopyOnWriteArrayList<ClockKind>()

    init {
        val lp = strictStub<LibPebble> { method, args ->
            if (method != "sendNotification") throw UnsupportedOperationException("LibPebble.$method")
            sent += (args!![0] as TimelineNotification).content.attributes.filterIsInstance<BaseAttribute.TextAttribute>()
                .single { it.attribute == TimelineAttribute.Body }.text
            Unit
        }
        val config = ConfigStore(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false).copy(notificationPerApp = false))
        val routes = NotifRouteTable()
        val notifier = WatchNotifier(AtomicReference(lp), routes, null, strictStub(), config,
            NotificationFilters(File(dir, "filters")), AppNamePlacements(File(dir, "app-name")))
        DbusNotificationListenerConnection(
            events, scope, dialerApps = { emptyList() }, dialerNameCache = DialerNameCache(), watchNotifier = { notifier },
            desktopOwner = DesktopNotifOwner(routes), openActionOn = { false }, callShown = { flowOf(null) },
            voiceNotes = VoiceNotes(VoiceBackends(config, FileSecretStore(File(dir, "secrets")), VoiceModels(scope, dir)), config),
            clockRings = { it in onWatch },
        ).init(lp)
        runBlocking { events.subscriptionCount.first { it > 0 } }
    }

    @AfterTest
    fun stop() { scope.cancel(); dir.deleteRecursively() }

    private suspend fun post(event: String, body: String, replaces: Boolean = false) = events.emit(NotificationEvent.Posted(
        IncomingNotification(UInt32(7), "Clock", "Work", body, kdeEvent = "kclockd/$event", replaces = replaces)))

    private suspend fun sentSoon(vararg bodies: String) {
        withTimeout(10_000) { while (sent.size < bodies.size) delay(10) }
        delay(100)
        assertEquals(bodies.toList(), sent.toList())
    }

    @Test
    fun `a ring the watch has isn't sent again, any other is`(): Unit = runBlocking {
        onWatch += ClockKind.ALARM
        post("alarm", "07:00")
        post("timerFinished", "done")
        sentSoon("done")
        onWatch.clear()
        post("alarm", "07:10")
        sentSoon("done", "07:10")
    }

    @Test
    fun `a running timer's countdown is sent once, not every second`(): Unit = runBlocking {
        post("timer", "10:00")
        post("timer", "9:59", replaces = true)
        post("timer", "9:58", replaces = true)
        sentSoon("10:00")
    }
}
