@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.dbus

import de.yoxcu.stoandl.alarms.AlarmPin
import de.yoxcu.stoandl.alarms.ClockKind
import de.yoxcu.stoandl.pebble.ActionRefused
import de.yoxcu.stoandl.pebble.NotifRequest
import de.yoxcu.stoandl.pebble.NotifRoute
import de.yoxcu.stoandl.pebble.NotifRouteTable
import de.yoxcu.stoandl.testutil.connect
import de.yoxcu.stoandl.testutil.withPrivateBus
import de.yoxcu.stoandl.util.WatchedBus
import io.rebble.libpebblecommon.database.entity.TimelinePin
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.freedesktop.dbus.annotations.DBusInterfaceName
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.interfaces.DBusInterface
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.messages.DBusSignal
import org.freedesktop.dbus.types.UInt64
import org.freedesktop.dbus.types.Variant
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.uuid.Uuid

@DBusInterfaceName("org.kde.kclock.Alarm")
interface AlarmSignals : DBusInterface {
    class ringingChanged(path: String) : DBusSignal(path)
    class nextRingTimeChanged(path: String) : DBusSignal(path)
}

@DBusInterfaceName("org.kde.kclock.Timer")
interface TimerSignals : DBusInterface {
    class ringingChanged(path: String) : DBusSignal(path)
}

@DBusInterfaceName("org.kde.kclock.AlarmModel")
interface AlarmModelSignals : DBusInterface {
    class alarmAdded(path: String, val uuid: String) : DBusSignal(path, uuid)
    class alarmRemoved(path: String, val uuid: String) : DBusSignal(path, uuid)
}

/** [KClockMonitor] against a fake kclockd on a private bus. */
class KClockMonitorTest {
    private abstract class FakeItem(val path: String) : Properties {
        @Volatile var ringing = false
        val asked = CopyOnWriteArrayList<String>()
        abstract fun props(): Map<String, Variant<*>>
        /** Answers nothing, as kclockd while a timer's command runs. */
        @Volatile var busy = false
        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(iface: String, name: String): A = props()[name]?.value as A
        override fun <A : Any?> Set(iface: String, name: String, value: A) = Unit
        override fun GetAll(iface: String) = props().also { while (busy) Thread.sleep(20) }
        override fun getObjectPath() = path
        override fun isRemote() = false
    }

    private class FakeAlarm(private val bus: DBusConnection, path: String = ALARM) : FakeItem(path), KClockAlarm {
        @Volatile var next = 4_000_000_000L
        override fun props(): Map<String, Variant<*>> = mapOf(
            "name" to Variant("Work"), "ringing" to Variant(ringing), "hours" to Variant(7), "minutes" to Variant(5),
            "ringDuration" to Variant(-1), "nextRingTime" to Variant(UInt64(next)),
        )
        fun ring(on: Boolean) { ringing = on; bus.sendMessage(AlarmSignals.ringingChanged(path)) }
        override fun dismiss() { asked += "dismiss"; ring(false) }
        override fun snooze() { asked += "snooze"; ring(false) }
    }

    private class FakeTimer(private val bus: DBusConnection) : FakeItem(TIMER), KClockTimer {
        override fun props(): Map<String, Variant<*>> =
            mapOf("label" to Variant(""), "ringing" to Variant(ringing), "length" to Variant(90))
        fun ring(on: Boolean) { ringing = on; bus.sendMessage(TimerSignals.ringingChanged(path)) }
        override fun dismiss() { asked += "dismiss"; ring(false) }
    }

    private class KClockd(address: String) {
        val bus: DBusConnection = connect(address)
        val alarm = FakeAlarm(bus)
        val timer = FakeTimer(bus)
        fun start() = apply {
            bus.exportObject(alarm.path, alarm)
            bus.exportObject(timer.path, timer)
            bus.requestBusName(KCLOCKD_BUS_NAME)
        }
        fun exit() = bus.disconnect()
    }

    private class Env(val address: String, scope: CoroutineScope) {
        val routes = NotifRouteTable()
        val sent = CopyOnWriteArrayList<NotifRequest>()
        val retracted = CopyOnWriteArrayList<Uuid>()
        val pins = CopyOnWriteArrayList<TimelinePin>()
        @Volatile var pinDeletes = 0
        @Volatile var muted = false
        val monitor = KClockMonitor(
            scope, routes,
            push = { req, owner, token -> sent += req; if (!muted) routes.put(req.itemId!!, NotifRoute(owner, token)) },
            retract = { routes.remove(it); retracted += it },
            pin = AlarmPin({ pins += it }, { pinDeletes++ }),
            holdAwake = { AutoCloseable {} },
            openBus = { WatchedBus(connect(address), CompletableDeferred()) },
        )
        fun card(): Uuid = sent.last().itemId!!
        fun path(): String = routes.get(card())!!.ownerToken!!
    }

    private fun withMonitor(activates: File? = null, alerts: Boolean = true, pin: Boolean = false, body: suspend Env.() -> Unit) =
        withPrivateBus(activates?.let { KCLOCKD_BUS_NAME to it }) { address ->
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
            try {
                runBlocking { Env(address, scope).apply { monitor.apply(alerts, pin) }.body() }
            } finally {
                scope.cancel()
            }
        }

    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(20) }

    @Test
    fun `an alarm rings, is snoozed on the wrist and stopped the next time`() = withMonitor {
        val kclockd = KClockd(address).start()
        // Seen as soon as it is followed, whichever of the two came first.
        kclockd.alarm.ring(true)
        until { sent.size == 1 }
        val req = sent.single()
        assertEquals("Work" to "07:05", req.title to req.body)
        assertEquals(listOf("Snooze", "Stop"), req.actions.map { it.label })
        assertTrue(req.urgent)
        assertEquals(ALARM, path())
        assertTrue(monitor.rings(ClockKind.ALARM))

        monitor.onAction(card(), path(), "snooze")
        until { retracted.size == 1 }
        assertEquals(listOf("snooze"), kclockd.alarm.asked.toList())

        // The card of a ring that ended, also when the alarm rings again.
        assertFailsWith<ActionRefused> { monitor.onAction(req.itemId!!, ALARM, "stop") }
        kclockd.alarm.ring(true)
        until { sent.size == 2 }
        assertFailsWith<ActionRefused> { monitor.onAction(req.itemId!!, ALARM, "snooze") }
        assertEquals(listOf("snooze"), kclockd.alarm.asked.toList())
        monitor.onAction(card(), path(), "stop")
        until { retracted.size == 2 }
        assertEquals(listOf("snooze", "dismiss"), kclockd.alarm.asked.toList())
        kclockd.exit()
    }

    @Test
    fun `a press that crosses the end of the ring asks nothing of KClock`() = withMonitor {
        val kclockd = KClockd(address).start()
        kclockd.alarm.ring(true)
        until { sent.size == 1 }
        kclockd.alarm.ringing = false // its signal is still on the way
        assertFailsWith<ActionRefused> { monitor.onAction(card(), ALARM, "stop") }
        monitor.onDismiss(card(), ALARM)
        assertEquals(0, kclockd.alarm.asked.size)
        kclockd.exit()
    }

    @Test
    fun `a timer rings and the wrist's Dismiss stops it`() = withMonitor {
        val kclockd = KClockd(address).start()
        kclockd.timer.ring(true)
        until { sent.size == 1 }
        assertEquals("Timer" to "1m 30s", sent.single().title to sent.single().body)
        assertEquals(listOf("Stop"), sent.single().actions.map { it.label })
        val card = card()
        // As WatchActionRouter does it: the route is gone before the owner is told.
        routes.remove(card)
        monitor.onDismiss(card, TIMER)
        assertEquals(listOf("dismiss"), kclockd.timer.asked.toList())
        until { !runBlocking { monitor.rings(ClockKind.TIMER, 1.milliseconds) } }
        assertEquals(0, retracted.size, "the watch has removed it already")
        kclockd.exit()
    }

    @Test
    fun `a timer that runs a command alerts before the command has ended`() = withMonitor {
        val kclockd = KClockd(address).start()
        // Known once its start was signalled.
        kclockd.timer.ring(false)
        delay(500)
        kclockd.timer.busy = true
        kclockd.timer.ring(true)
        assertTrue(monitor.rings(ClockKind.TIMER), "in time for KClock's own notification")
        until { sent.size == 1 }
        delay(2_500)
        kclockd.timer.busy = false
        kclockd.timer.ring(false)
        until { retracted.size == 1 }
        assertEquals(1, sent.size)
        kclockd.exit()
    }

    @Test
    fun `kclockd leaving, and turning the alerts off, clear the card`() = withMonitor {
        val first = KClockd(address).start()
        first.alarm.ring(true)
        until { sent.size == 1 }
        first.exit()
        until { retracted.size == 1 }

        // It rings when kclockd is back: found by reading.
        val second = KClockd(address).apply { alarm.ringing = true }.start()
        until { sent.size == 2 }
        // Another switch changes: the same card stays.
        monitor.apply(alerts = true, alarmPin = true)
        until { pins.size == 1 }
        assertEquals(2 to 1, sent.size to retracted.size)
        monitor.onAction(card(), path(), "stop")
        until { retracted.size == 2 }
        second.alarm.ring(true)
        until { sent.size == 3 }
        monitor.apply(alerts = false, alarmPin = false)
        until { retracted.size == 3 && pinDeletes > 1 }
        assertFalse(monitor.rings(ClockKind.ALARM))
        second.exit()
    }

    @Test
    fun `signals from anyone but kclockd are ignored`() = withMonitor {
        val kclockd = KClockd(address).start()
        kclockd.alarm.ring(true)
        until { sent.size == 1 }
        val forger = connect(address)
        forger.sendMessage(AlarmModelSignals.alarmRemoved("/Alarms", ALARM_UUID))
        forger.sendMessage(AlarmSignals.ringingChanged(ALARM))
        delay(500)
        assertEquals(1 to 0, sent.size to retracted.size)
        kclockd.bus.sendMessage(AlarmModelSignals.alarmRemoved("/Alarms", ALARM_UUID))
        until { retracted.size == 1 }
        forger.disconnect()
        kclockd.exit()
    }

    @Test
    fun `the pin follows the next alarm`() = withMonitor(alerts = false, pin = true) {
        val kclockd = KClockd(address).start()
        until { pins.size == 1 }
        assertEquals(4_000_000_000L, pins.last().content.timestamp.instant.epochSeconds)
        val sooner = FakeAlarm(kclockd.bus, "/Alarms/" + "b".repeat(32)).apply { next = 3_900_000_000L }
        kclockd.bus.exportObject(sooner.path, sooner)
        kclockd.bus.sendMessage(AlarmModelSignals.alarmAdded("/Alarms", "{bbbbbbbb-bbbb-bbbb-bbbb-bbbbbbbbbbbb}"))
        until { pins.size == 2 }
        sooner.next = 0
        kclockd.bus.sendMessage(AlarmSignals.nextRingTimeChanged(sooner.path))
        until { pins.size == 3 }
        assertEquals(4_000_000_000L, pins.last().content.timestamp.instant.epochSeconds)
        kclockd.alarm.ring(true)
        delay(300)
        assertEquals(0, sent.size)
        val before = pinDeletes
        kclockd.exit()
        until { pinDeletes == before + 1 }
    }

    @Test
    fun `kclockd is never started`() {
        val marker = File(kotlin.io.path.createTempDirectory("stoandl-activation").toFile(), "activated")
        try {
            withMonitor(activates = marker) {
                delay(700)
                val kclockd = KClockd(address).start()
                kclockd.alarm.ring(true)
                until { sent.size == 1 }
                val card = card()
                kclockd.exit()
                runCatching { monitor.onAction(card, ALARM, "stop") }
                delay(700)
            }
            assertFalse(marker.exists(), "kclockd was D-Bus-activated")
        } finally {
            marker.parentFile.deleteRecursively()
        }
    }

    @Test
    fun `the list, the paths and the properties read as Qt writes them`() {
        val xml = """<node>
            |  <interface name="org.kde.kclock.AlarmModel"><method name="getNextAlarm"/></interface>
            |  <node name="$ID"/>
            |</node>""".trimMargin()
        assertEquals(listOf(ID), childNodes(xml))
        assertEquals(ALARM, kclockPath(ClockKind.ALARM, ALARM_UUID))
        assertNull(ClockKind.of("/Alarms"))
        val item = clockItem(ClockKind.ALARM, mapOf("nextRingTime" to Variant(UInt64(5)), "ringDuration" to Variant(-1), "name" to Variant("")))
        assertEquals(Triple(5L, -1, "Alarm"), Triple(item.nextRing, item.ringMinutes, item.title))
    }

    @Test
    fun `KClock's notifications are told apart by event, in a Flatpak by priority`() {
        fun fdo(event: String, replaces: Boolean = false) = IncomingNotification(
            org.freedesktop.dbus.types.UInt32(1), "Uhr", "Work", "", kdeEvent = kdeEvent(mapOf("x-kde-appname" to Variant("kclockd"), "x-kde-eventId" to Variant(event))),
            replaces = replaces)
        assertEquals(ClockKind.ALARM, kclockRing(fdo("alarm")))
        assertEquals(ClockKind.TIMER, kclockRing(fdo("timerFinished")))
        assertNull(kclockRing(fdo("timer")))
        assertFalse(kclockCountdown(fdo("timer")), "the first one is forwarded as ever")
        assertTrue(kclockCountdown(fdo("timer", replaces = true)))
        assertFalse(kclockCountdown(fdo("alarm", replaces = true)))
        fun portal(app: String, priority: String?) = IncomingNotification(org.freedesktop.dbus.types.UInt32(0), "Clock", "Work", "",
            source = NotifSource.PORTAL, appId = app, priority = priority)
        assertEquals(ClockKind.ALARM, kclockRing(portal("org.kde.kclock", "urgent")))
        assertEquals(ClockKind.TIMER, kclockRing(portal("org.kde.kclock", "high")))
        assertNull(kclockRing(portal("org.kde.kclock", null)))
        assertNull(kclockRing(portal("org.example.other", "urgent")))
    }

    private companion object {
        const val ID = "0123456789abcdef0123456789abcdef"
        const val ALARM = "/Alarms/$ID"
        const val TIMER = "/Timers/$ID"
        const val ALARM_UUID = "{01234567-89ab-cdef-0123-456789abcdef}"
    }
}
