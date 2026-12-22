package de.yoxcu.stoandl.notification

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** The chats muted from the wrist: a wrong match silences somebody else, and it only shows as silence. */
class ChatMutesTest {
    private val dir = Files.createTempDirectory("chatmutes").toFile()
    private val file = File(dir, "conf/notification-chat-mutes.json")
    private var now = Instant.parse("2026-12-22T10:00:00Z")
    private fun open() = ChatMutes(file) { now }

    @AfterTest fun clean() { dir.deleteRecursively() }

    private val club = ChatKey("NeoChat", "Book club")

    @Test
    fun `exactly one chat of one app is muted, until the time is up`() {
        val mutes = open()
        mutes.mute(club, now + 1.hours)
        assertEquals(now + 1.hours, mutes.mutedUntil(club))
        for (other in listOf(ChatKey("Matrix", "Book club"), ChatKey("NeoChat", "Book club 2"), ChatKey("NeoChat", "book club"),
            ChatKey("NeoChatBook", " club"))) {
            assertNull(mutes.mutedUntil(other), "$other")
            assertNotEquals(club.id, other.id)
        }
        now += 61.minutes
        assertNull(mutes.mutedUntil(club))
        assertEquals(emptyList(), mutes.list())
    }

    @Test
    fun `a restart keeps it, readable by its owner only, and an ended one goes`() {
        open().apply { mute(club, now + 1.hours); mute(ChatKey("Spacebar", "Ann"), now + 10.minutes) }
        assertEquals("rw-------", PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath())))
        now += 20.minutes
        val again = open()
        assertEquals(Instant.parse("2026-12-22T11:00:00Z"), again.mutedUntil(club))
        assertEquals(listOf("${club.id}\tNeoChat\tBook club\t1797937200"), again.list())
        again.mute(ChatKey("Matrix", "Ben"), now + 1.hours)
        assertTrue("Ann" !in file.readText(), "an ended mute doesn't stay on disk")
        file.writeText("not json")
        assertEquals(emptyList(), open().list())
    }

    @Test
    fun `it is lifted by its key, or by its name when only one has it`() {
        val mutes = open()
        val other = ChatKey("Matrix", "Book club")
        mutes.mute(club, now + 1.hours); mutes.mute(other, now + 2.hours)
        assertTrue(mutes.unmute("Book club").startsWith("error:'Book club' is muted in NeoChat and Matrix"))
        assertEquals("ok:Unmuted Book club", mutes.unmute(club.id))
        assertNull(mutes.mutedUntil(club))
        assertEquals("ok:Unmuted Book club", mutes.unmute(" book CLUB "))
        assertEquals("error:No muted chat 'Book club'", mutes.unmute("Book club"))
        assertEquals(emptyList(), open().list())
    }

    @Test
    fun `a name with a tab or line break stays one record`() {
        val mutes = open()
        mutes.mute(ChatKey("App", "a\tb\nc"), now + 1.hours)
        assertEquals(listOf("App", "a b c"), mutes.list().single().split('\t').subList(1, 3))
    }

    @Test
    fun `one that can't be stored isn't muted`() {
        File(dir, "conf").writeText("a file where the directory should be")
        val mutes = open()
        assertFails { mutes.mute(club, now + 1.hours) }
        assertNull(mutes.mutedUntil(club))
    }
}
