@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import de.yoxcu.stoandl.config.ConfigStore
import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.notification.AppNamePlacement
import de.yoxcu.stoandl.notification.AppNamePlacements
import de.yoxcu.stoandl.notification.NotificationFilters
import de.yoxcu.stoandl.testutil.strictStub
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.entity.BaseAttribute
import io.rebble.libpebblecommon.database.entity.TimelineNotification
import io.rebble.libpebblecommon.packets.blobdb.TimelineAttribute
import kotlinx.coroutines.runBlocking
import java.io.File
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals

/** The text attributes [WatchNotifier] sends: the app-name placement, the banner-title rules for the watch
 *  connected at send time, and the styled-Latin fold, as they reach libpebble3. */
class NotificationTextAttributesTest {
    private val sent = mutableListOf<TimelineNotification>()
    private val lp = strictStub<LibPebble> { method, args ->
        if (method == "sendNotification") { sent += args!![0] as TimelineNotification; Unit }
        else throw UnsupportedOperationException("LibPebble.$method")
    }
    private val nowhere = File("/nonexistent/stoandl-test")

    private fun textOf(req: NotifRequest, placement: AppNamePlacement, banner: Boolean = false): Map<TimelineAttribute, String> {
        val config = StoandlConfig.load(File(nowhere, "stoandl.conf"), logResult = false)
            .copy(notificationPerApp = false, notificationAppName = placement)
        val notifier = WatchNotifier(
            AtomicReference(lp), NotifRouteTable(), null, strictStub(), ConfigStore(config),
            NotificationFilters(File(nowhere, "filters")), AppNamePlacements(File(nowhere, "app-name")),
            bannerTitle = { banner },
        )
        sent.clear()
        runBlocking { notifier.push(req, "test", null) }
        return sent.single().content.attributes.filterIsInstance<BaseAttribute.TextAttribute>()
            .associate { it.attribute to it.text }
    }

    @Test
    fun `header sends the app name as the AppName attribute only`() {
        val text = textOf(NotifRequest("Discover", "Updates ready", "3 apps"), AppNamePlacement.HEADER)
        assertEquals("Discover", text[TimelineAttribute.AppName])
        assertEquals(30u.toUByte(), TimelineAttribute.AppName.id)
        assertEquals(setOf(TimelineAttribute.Title, TimelineAttribute.Body, TimelineAttribute.AppName), text.keys)
        // Small line: LocationName, no AppName.
        val small = textOf(NotifRequest("Discover", "Updates ready", "3 apps"), AppNamePlacement.SMALL)
        assertEquals("Discover", small[TimelineAttribute.LocationName])
        assertEquals(null, small[TimelineAttribute.AppName])
    }

    @Test
    fun `a Time 2 on 4_48 gets the Matrix group's room only as the Sender`() {
        val group = NotifRequest("Matrix", "Alice", "dinner?", subtitle = "Room", sender = "Room")
        val banner = textOf(group, AppNamePlacement.SUBTITLE, banner = true)
        assertEquals(null, banner[TimelineAttribute.Subtitle])
        assertEquals("Alice", banner[TimelineAttribute.Title])
        assertEquals("Room", banner[TimelineAttribute.Sender])
        assertEquals("Matrix", banner[TimelineAttribute.LocationName])
        // Any other watch keeps the room as the subtitle.
        val other = textOf(group, AppNamePlacement.SUBTITLE)
        assertEquals("Room", other[TimelineAttribute.Subtitle])
        assertEquals(null, other[TimelineAttribute.LocationName])
    }

    @Test
    fun `styled Latin reaches the watch as plain letters`() {
        val text = textOf(
            NotifRequest("𝓜𝓪𝓽𝓻𝓲𝔁", "𝐁𝐨𝐛", "𝘪𝘵𝘢𝘭𝘪𝘤 ™", subtitle = "Ｒｏｏｍ", sender = "𝕽𝖔𝖔𝖒"),
            AppNamePlacement.SMALL,
        )
        assertEquals("Bob", text[TimelineAttribute.Title])
        assertEquals("italic ™", text[TimelineAttribute.Body])
        assertEquals("Room", text[TimelineAttribute.Subtitle])
        assertEquals("Room", text[TimelineAttribute.Sender])
        assertEquals("Matrix", text[TimelineAttribute.LocationName])
    }
}
