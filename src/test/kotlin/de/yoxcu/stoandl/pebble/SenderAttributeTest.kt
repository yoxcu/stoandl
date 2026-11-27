@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.ext.notifRequestOf
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.BaseAttribute
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineAttribute
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** The Sender attribute is what the watch's notification history groups by (PebbleOS 4.39+); a wrong one
 *  merges unrelated conversations or splits one, and that only shows in the history on the wrist. */
class SenderAttributeTest {
    private val sent = mutableListOf<TimelineNotification>()
    private val lp = strictStub<LibPebble> { method, args ->
        if (method == "sendNotification") { sent += args!![0] as TimelineNotification; Unit }
        else throw UnsupportedOperationException("LibPebble.$method")
    }
    private val nowhere = File("/nonexistent/stoandl-test")
    private val config = StoandlConfig.load(File(nowhere, "stoandl.conf"), logResult = false).copy(notificationPerApp = false)
    private val notifier = WatchNotifier(
        AtomicReference(lp), NotifRouteTable(), null, strictStub(), ConfigStore(config),
        NotificationFilters(File(nowhere, "filters")), AppNamePlacements(File(nowhere, "app-name")),
        hostSilenced = { false },
    )

    private fun senderOf(req: NotifRequest): String? {
        sent.clear()
        runBlocking { notifier.push(req, "matrix", null) }
        return sent.single().content.attributes
            .filterIsInstance<BaseAttribute.TextAttribute>()
            .singleOrNull { it.attribute == TimelineAttribute.Sender }?.text
    }

    @Test
    fun `the sender goes out only when the source names one`() {
        assertEquals("#weekend", senderOf(NotifRequest("Matrix", "Alice", "dinner?", subtitle = "#weekend", sender = "#weekend")))
        assertNull(senderOf(NotifRequest("Matrix", "Alice", "dinner?")))
        assertNull(senderOf(NotifRequest("Matrix", "Alice", "dinner?", sender = "  ")))
        assertEquals("Book club", senderOf(NotifRequest("Matrix", "Alice", "x", sender = " Book club ")))
    }

    @Test
    fun `a long sender is cut to 64 bytes without splitting a character`() {
        val long = "Ä".repeat(40) // 80 bytes of 2-byte characters
        val cut = senderOf(NotifRequest("Matrix", "Alice", "x", sender = long))!!
        assertEquals("Ä".repeat(32), cut)
        val emoji = "a" + "😀".repeat(20) // 1 + 80 bytes; a 4-byte character never ends half sent
        val cutEmoji = senderOf(NotifRequest("Matrix", "Alice", "x", sender = emoji))!!
        assertEquals("a" + "😀".repeat(15), cutEmoji)
    }

    @Test
    fun `an extension's notify passes its sender through`() {
        val params = buildJsonObject { put("title", "Alice"); put("body", "hi"); put("sender", "Book club") }
        assertEquals("Book club", notifRequestOf(params, "matrix").sender)
        assertNull(notifRequestOf(buildJsonObject { put("title", "Alice") }, "matrix").sender)
        assertEquals("matrix", notifRequestOf(buildJsonObject { put("title", "Alice") }, "matrix").appName)
    }
}
