package de.yoxcu.stoandl.calls

import de.yoxcu.stoandl.contacts.ContactResolver
import de.yoxcu.stoandl.dnd.HostDndBackend
import de.yoxcu.stoandl.dnd.HostDndReader
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** call.dnd_allow: which calls still ring the watch while this device is in Do Not Disturb. A wrong answer
 *  is silent either way: a call that should ring doesn't, or DND rings through. */
class DndCallFilterTest {
    private val dir: File = Files.createTempDirectory("vcards").toFile()
    private val contacts = ContactResolver { listOf(dir.path) }
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())

    @AfterTest
    fun cleanUp() { dir.deleteRecursively() }

    private fun filter(
        dnd: suspend () -> Boolean,
        vararg allow: String,
        timeoutMs: Long = 500,
        contacts: ContactResolver = this.contacts,
    ) = DndCallFilter(dnd, { allow.toList() }, contacts, scope, timeoutMs)

    @Test
    fun `outside Do Not Disturb every call rings`() = runBlocking {
        assertTrue(filter({ false }).allowsCall("+49 170 9999999"))
    }

    @Test
    fun `in Do Not Disturb an empty list keeps every call off the watch`() = runBlocking {
        assertFalse(filter({ true }).allowsCall("+49 170 9999999"))
    }

    @Test
    fun `a listed number matches on its last digits`() = runBlocking {
        val f = filter({ true }, "+49 170 1234567")
        assertTrue(f.allowsCall("01701234567"))
        assertTrue(f.allowsCall("+491701234567"))
        assertFalse(f.allowsCall("01707654321"))
    }

    @Test
    fun `a short number matches only all of its digits`() = runBlocking {
        val f = filter({ true }, "+49 170 1234567", "4567")
        assertFalse(f.allowsCall("567"), "a short caller isn't any listed number ending in it")
        assertFalse(f.allowsCall("+49 170 9994567"), "a short entry isn't every caller ending in it")
        assertTrue(f.allowsCall("4567"))
        assertTrue(f.allowsCall("45-67"))
    }

    @Test
    fun `a listed name matches the caller's contact, any case`() = runBlocking {
        File(dir, "alice.vcf").writeText("BEGIN:VCARD\r\nVERSION:3.0\r\nFN:Alice Example\r\nTEL:0170 1234567\r\nEND:VCARD\r\n")
        val f = filter({ true }, "alice example")
        assertTrue(f.allowsCall("+49 170 1234567"))
        assertFalse(f.allowsCall("+49 170 7654321"), "not a contact")
        assertFalse(filter({ true }, "Bob").allowsCall("+49 170 1234567"))
    }

    @Test
    fun `an unreadable Do Not Disturb lets the call ring`() = runBlocking {
        val failing = object : HostDndBackend {
            override val name = "test"
            override fun current(): Boolean = throw IllegalStateException("notification server gone")
            override fun observe(onChange: (Boolean) -> Unit) = Unit
            override fun set(dnd: Boolean) = Unit
            override fun close() = Unit
        }
        val reader = HostDndReader(scope, detect = { failing })
        assertTrue(filter(reader::isOn).allowsCall("+49 170 9999999"))
    }

    @Test
    fun `a slow answer times out to ringing`() = runBlocking {
        val started = System.nanoTime()
        assertTrue(filter({ delay(10_000); true }, timeoutMs = 100).allowsCall("+49 170 9999999"))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }

    @Test
    fun `a contact lookup that won't stop still lets the call ring in time`() = runBlocking {
        // A vCard read blocked in the kernel ignores an interrupt; so does this one.
        val release = CountDownLatch(1)
        val stuck = ContactResolver {
            while (true) try { release.await(); break } catch (_: InterruptedException) {}
            listOf(dir.path)
        }
        try {
            val started = System.nanoTime()
            assertTrue(filter({ true }, "Alice", timeoutMs = 200, contacts = stuck).allowsCall("+49 170 1234567"))
            assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000, "answered within the bound")
        } finally {
            release.countDown()
        }
    }

    @Test
    fun `an app's caller matches by name or ID, never by the digits in the ID`() = runBlocking {
        val id = "@whatsapp_491701234567:example.org"
        fun app(name: String, vararg allow: String) =
            DndCallFilter({ true }, { allow.toList() }, contacts, scope, appCaller = { n -> name.takeIf { n == id } })
        assertTrue(app("Alice Example", " alice example ").allowsCall(id))
        assertTrue(app("", id.uppercase()).allowsCall(id))
        assertFalse(app("Alice Example", "+49 170 1234567", "Bob").allowsCall(id))
        assertFalse(app("", "").allowsCall(id))
        // A modem call goes by its number as before.
        assertTrue(app("Alice Example", "+49 170 1234567").allowsCall("01701234567"))
    }
}
