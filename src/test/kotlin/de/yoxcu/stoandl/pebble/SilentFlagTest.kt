@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.dnd.HostDndBackend
import de.yoxcu.stoandl.dnd.HostDndReader
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineItemFlag
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** This device's Do Not Disturb marks what goes to the watch SILENT, which the watch (or libpebble3, for a
 *  watch without watch prefs) acts on; a wrong flag either buzzes through DND or hides an alarm. */
class SilentFlagTest {
    private val sent = mutableListOf<TimelineNotification>()
    private val lp = strictStub<LibPebble> { method, args ->
        if (method == "sendNotification") { sent += args!![0] as TimelineNotification; Unit }
        else throw UnsupportedOperationException("LibPebble.$method")
    }
    private val nowhere = File("/nonexistent/stoandl-test")
    private val config = StoandlConfig.load(File(nowhere, "stoandl.conf"), logResult = false).copy(notificationPerApp = false)

    private fun notifier(silenced: suspend () -> Boolean) = WatchNotifier(
        AtomicReference(lp), NotifRouteTable(), null, strictStub(), ConfigStore(config),
        NotificationFilters(File(nowhere, "filters")), AppNamePlacements(File(nowhere, "app-name")),
        hostSilenced = silenced,
    )

    private fun pushed(silenced: suspend () -> Boolean, req: NotifRequest, owner: String = "desktop"): Set<TimelineItemFlag> {
        runBlocking { notifier(silenced).push(req, owner, null) }
        return sent.single().content.flags.toSet()
    }

    @Test
    fun `a notification during Do Not Disturb goes out silent`() {
        assertTrue(TimelineItemFlag.SILENT in pushed({ true }, NotifRequest("Chat", "Alice", "dinner?")))
    }

    @Test
    fun `outside Do Not Disturb it carries no flag`() {
        assertEquals(emptySet(), pushed({ false }, NotifRequest("Chat", "Alice", "dinner?")))
    }

    @Test
    fun `an urgent one alerts through Do Not Disturb, and the state isn't even read`() {
        var asked = false
        val flags = pushed({ asked = true; true }, NotifRequest("Clock", "Alarm", urgent = true))
        assertFalse(TimelineItemFlag.SILENT in flags)
        assertFalse(asked)
    }

    @Test
    fun `an unreadable state counts as off`() {
        val unreadable = object : HostDndBackend {
            override val name = "test"
            override fun current(): Boolean? = null
            override fun observe(onChange: (Boolean) -> Unit) = Unit
            override fun set(dnd: Boolean) = Unit
            override fun close() = Unit
        }
        val reader = HostDndReader(CoroutineScope(Dispatchers.IO + SupervisorJob()), detect = { unreadable })
        assertFalse(TimelineItemFlag.SILENT in pushed(reader::isOn, NotifRequest("Chat", "Bob", "hi")))
    }

    @Test
    fun `an extension's notification is silenced too`() {
        val flags = pushed({ true }, NotifRequest("Matrix", "Alice", "dinner?", subtitle = "#weekend"), owner = "ext:matrix")
        assertTrue(TimelineItemFlag.SILENT in flags)
    }
}
