@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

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
import kotlinx.coroutines.CompletableDeferred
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
import kotlin.test.assertFalse
import kotlin.test.assertNull

/** A voice message held until its text is known: it goes out once, and holds nothing else up. */
class VoiceNoteForwardTest {
    private val dir = Files.createTempDirectory("held").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val sent = CopyOnWriteArrayList<String>()
    private val cleared = CopyOnWriteArrayList<Int>()
    /** Runs while the notification is being built, after its text is there. */
    @Volatile private var building: suspend () -> Unit = {}
    private val holds = CopyOnWriteArrayList<String>()
    private val lp = strictStub<LibPebble> { method, args ->
        if (method == "markNotificationRead") { cleared += 1; return@strictStub Unit }
        if (method != "sendNotification") throw UnsupportedOperationException("LibPebble.$method")
        sent += (args!![0] as TimelineNotification).content.attributes.filterIsInstance<BaseAttribute.TextAttribute>()
            .single { it.attribute == TimelineAttribute.Body }.text
        holds += "sent"
        Unit
    }
    private val events = MutableSharedFlow<NotificationEvent>()
    private val file = File(dir, "note.ogg").apply { writeText("OggS…") }
    /** The engine answers once this exists. */
    private val go = File(dir, "go")
    private val started = File(dir, "started")
    private var syncDismissals = true
    private lateinit var notifier: WatchNotifier

    private fun start(
        command: String = """sh -c 'touch $started; while [ ! -e $go ]; do sleep 0.02; done; echo Bin gleich da'""",
        voice: StoandlConfig.VoiceBackend = StoandlConfig.VoiceBackend.COMMAND,
        change: (StoandlConfig) -> StoandlConfig = { it },
    ) = runBlocking {
        val config = ConfigStore(change(StoandlConfig.load(File("/nonexistent/stoandl.conf"), logResult = false)
            .copy(notificationPerApp = false, voiceBackend = voice, voiceCommand = command)))
        val routes = NotifRouteTable()
        notifier = WatchNotifier(AtomicReference(lp), routes, null, strictStub(), config,
            NotificationFilters(File(dir, "filters")), AppNamePlacements(File(dir, "app-name")),
            hostSilenced = { building(); false })
        DbusNotificationListenerConnection(
            events, scope, dialerApps = { emptyList() }, dialerNameCache = DialerNameCache(), watchNotifier = { notifier },
            desktopOwner = DesktopNotifOwner(routes, syncDismissals = { syncDismissals }), openActionOn = { false },
            callShown = { flowOf(null) },
            voiceNotes = VoiceNotes(
                VoiceBackends(config, FileSecretStore(File(dir, "secrets")), VoiceModels(scope, dir)), config,
            ) { _, _ -> ShortArray(1600) to 16_000 },
            keepAwake = { holds += "take"; AutoCloseable { holds += "release" } },
        ).init(lp)
        events.subscriptionCount.first { it > 0 }
    }

    @AfterTest
    fun stop() { scope.cancel(); go.writeText(""); dir.deleteRecursively() }

    // No server name: nothing asks the bus.
    private fun note(id: Long = 5, body: String = "Anna: Voice message", voiceNote: String? = file.path) =
        NotificationEvent.Posted(IncomingNotification(UInt32(id), "NeoChat", "Book club", body, voiceNote = voiceNote))

    private fun closed(reason: Long, id: Long = 5) = NotificationEvent.Closed(null, UInt32(id), UInt32(reason))

    private suspend fun until(what: () -> Boolean) = withTimeout(10_000) { while (!what()) delay(10) }

    @Test
    fun `it goes out once with its text, and other notifications pass meanwhile`() = runBlocking {
        start()
        events.emit(note())
        until { started.exists() }
        assertNull(notifier.pendingDescription(0), "a suspend isn't delayed for a text that isn't there")
        events.emit(note(id = 6, body = "Ben: hi", voiceNote = null))
        until { sent.size == 1 }
        go.writeText("")
        until { "release" in holds }
        assertEquals(listOf("Ben: hi", "Anna: Voice message\nBin gleich da"), sent)
        assertEquals(listOf("take", "sent", "sent", "release"), holds, "awake until it is on its way")
    }

    /** NeoChat deletes the file with the notification. */
    @Test
    fun `the file is needed only for a moment`() = runBlocking {
        start()
        events.emit(note())
        until { started.exists() }
        file.delete()
        go.writeText("")
        until { sent.isNotEmpty() }
        assertEquals("Anna: Voice message\nBin gleich da", sent.single())
    }

    @Test
    fun `without a text it is today's notification`() = runBlocking {
        start(command = "false")
        events.emit(note())
        until { "release" in holds }
        file.delete()
        events.emit(note(id = 6))
        until { sent.size == 2 }
        assertEquals(List(2) { "Anna: Voice message" }, sent)
        assertEquals(1, holds.count { it == "take" }, "a file that can't be read holds nothing")
    }

    @Test
    fun `with speech to text off it goes out as ever`() = runBlocking {
        start(voice = StoandlConfig.VoiceBackend.OFF)
        events.emit(note())
        until { sent.isNotEmpty() }
        assertEquals("Anna: Voice message", sent.single())
        assertEquals(listOf("sent"), holds)
    }

    @Test
    fun `one dismissed or replaced on the desktop meanwhile isn't sent`() = runBlocking {
        start()
        events.emit(note(id = 5)); until { started.exists() }
        events.emit(closed(reason = 3))
        events.emit(closed(reason = 1)) // a later report doesn't undo it
        go.writeText("")
        until { "release" in holds }
        assertEquals(emptyList(), sent)
        assertEquals(listOf("take", "release"), holds)
    }

    @Test
    fun `an expired popup, or dismissals that don't sync, still go out`() = runBlocking {
        start()
        events.emit(note()); until { started.exists() }
        events.emit(closed(reason = 1))
        go.writeText("")
        until { sent.size == 1 }
        go.delete(); started.delete(); syncDismissals = false
        events.emit(note(id = 7)); until { started.exists() }
        events.emit(closed(reason = 2, id = 7))
        go.writeText("")
        until { sent.size == 2 }
    }

    @Test
    fun `a notification held back anyway costs no transcription`() = runBlocking {
        start { it.copy(notificationForward = false) }
        events.emit(note())
        events.emit(note(id = 6))
        delay(300)
        assertEquals(emptyList(), sent)
        assertEquals(emptyList(), holds)
        assertFalse(started.exists())
    }

    /** NeoChat keeps one notification per room, so each voice message of a burst closes the one before it. */
    @Test
    fun `one closed meanwhile stops its engine, which the next one gets`() = runBlocking {
        start()
        events.emit(note(id = 5)); until { started.exists() }
        started.delete()
        events.emit(note(id = 6))
        events.emit(closed(reason = 3, id = 5))
        until { started.exists() } // without the first one's engine having answered
        assertEquals(1, holds.count { it == "release" })
        go.writeText("")
        until { sent.isNotEmpty() }
        assertEquals("Anna: Voice message\nBin gleich da", sent.single())
    }

    @Test
    fun `one closed while its notification is being built is cleared from the watch`() = runBlocking {
        go.writeText("")
        val inBuild = CompletableDeferred<Unit>()
        val closed = CompletableDeferred<Unit>()
        building = { inBuild.complete(Unit); closed.await() }
        start()
        events.emit(note())
        withTimeout(10_000) { inBuild.await() }
        events.emit(closed(reason = 2))
        events.emit(closed(reason = 1, id = 9)) // taken once the first is handled
        closed.complete(Unit)
        until { "release" in holds }
        assertEquals(1, sent.size)
        assertEquals(1, cleared.size)
    }
}
