package de.yoxcu.stoandl.calendar

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.database.entity.CalendarEntity
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

private val log = KotlinLogging.logger {}

/**
 * What libpebble3 last stored with each calendar, by platformId, for when its row is gone. libpebble3 keeps a
 * calendar's enabled flag, pin icon and colour on its row, and deletes the row whenever a sync doesn't list the
 * calendar: `calendar.enabled` off, a CalDAV discovery that failed once, a source removed and added again. It
 * carries them to a new row only from one deleted in the same sync with the same name, so the calendar came
 * back enabled, with the calendar icon and, until its file was read again, no colour.
 *
 * [LinuxSystemCalendar] calls [remember] with libpebble3's rows on every enumeration (before the sync that
 * may delete one) and offers a calendar's remembered values for its new row; libpebble3 takes them only when
 * it inserts the row, so the row stays the one source of truth while it exists. Only calendars with something
 * to remember are kept (disabled, an icon, a colour), in `<configDir>/calendar-memory.json`.
 */
internal class CalendarMemory(private val file: File?) {
    @Serializable
    internal data class Remembered(val enabled: Boolean = true, val iconCode: String? = null, val color: Int = 0) {
        val isDefault: Boolean get() = enabled && iconCode == null && color == 0
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val serializer = MapSerializer(String.serializer(), Remembered.serializer())
    @Volatile private var byPlatformId: Map<String, Remembered> = load()

    operator fun get(platformId: String): Remembered? = byPlatformId[platformId]

    /** Take [rows] (libpebble3's calendars as stored now) over what is remembered for them; a calendar not
     *  among them keeps what it had. Written only when something changed. */
    @Synchronized
    fun remember(rows: List<CalendarEntity>) {
        val now = rows.associate { it.platformId to Remembered(it.enabled, it.iconCode, it.color) }
        val next = (byPlatformId - now.keys) + now.filterValues { !it.isDefault }
        if (next == byPlatformId) return
        byPlatformId = next
        save(next)
    }

    private fun load(): Map<String, Remembered> = try {
        if (file?.isFile == true) json.decodeFromString(serializer, file.readText()) else emptyMap()
    } catch (e: Exception) {
        log.warn { "Calendar memory in $file unreadable (${e.message}); starting without it" }
        emptyMap()
    }

    private fun save(map: Map<String, Remembered>) {
        val file = file ?: return
        try {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, file.name + ".tmp")
            tmp.writeText(json.encodeToString(serializer, map))
            try {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            } catch (e: Exception) {
                Files.move(tmp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
            }
        } catch (e: Exception) {
            log.warn { "Could not save the calendar memory to $file: ${e.message}" }
        }
    }
}
