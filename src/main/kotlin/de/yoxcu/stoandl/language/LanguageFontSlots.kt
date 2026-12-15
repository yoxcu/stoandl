package de.yoxcu.stoandl.language

import de.yoxcu.stoandl.util.CacheDirs
import de.yoxcu.stoandl.util.LenientJson
import de.yoxcu.stoandl.util.writeTextAtomic
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.endpointmanager.WatchLanguagePack
import kotlinx.serialization.Serializable
import java.io.File

private val log = KotlinLogging.logger {}

/**
 * The English font packs ([isEnglishFontPack]) this daemon added to a watch's slots, per watch serial. The
 * firmware lists a fonts-only slot with no locale, name or version (`language_pack_protocol.c`), so without
 * this record `language list` couldn't mark it, a second install of the same pack would take another slot and
 * `language remove en_TW` would find nothing. Kept in `~/.cache/stoandl/language-font-slots.json`: losing it
 * only makes those slots nameless again.
 *
 * A record names the slot only while the watch still lists a fonts-only pack there: [reconcile] drops it once
 * the slot is empty or holds a translation.
 */
internal class LanguageFontSlots(private val file: File = File(CacheDirs.root(), "language-font-slots.json")) {
    @Serializable
    data class Slot(val locale: String, val name: String, val version: Int)

    private var bySerial: MutableMap<String, MutableMap<Int, Slot>>? = null

    /** The recorded slots of watch [serial] that [packs] (its list now) still shows fonts-only, by slot. */
    @Synchronized
    fun reconcile(serial: String, packs: List<WatchLanguagePack>): Map<Int, Slot> {
        val slots = all()[serial] ?: return emptyMap()
        val fontsOnly = packs.filter { !it.hasTranslation }.map { it.slot }.toSet()
        if (slots.keys.removeAll { it !in fontsOnly }) {
            if (slots.isEmpty()) all().remove(serial)
            save()
        }
        return slots.toMap()
    }

    /** Watch [serial]'s font pack [s] is in [slot]. */
    @Synchronized
    fun record(serial: String, slot: Int, s: Slot) {
        all().getOrPut(serial) { HashMap() }[slot] = s
        save()
    }

    /** Watch [serial]'s [slot] was emptied. */
    @Synchronized
    fun forget(serial: String, slot: Int) {
        val slots = all()[serial] ?: return
        if (slots.remove(slot) == null) return
        if (slots.isEmpty()) all().remove(serial)
        save()
    }

    private fun all(): MutableMap<String, MutableMap<Int, Slot>> = bySerial ?: load().also { bySerial = it }

    private fun load(): MutableMap<String, MutableMap<Int, Slot>> {
        val text = runCatching { file.takeIf { it.isFile }?.readText() }.getOrNull() ?: return HashMap()
        return try {
            LenientJson.decodeFromString<Map<String, Map<Int, Slot>>>(text)
                .mapValuesTo(HashMap()) { (_, v) -> v.toMutableMap() }
        } catch (e: Exception) {
            log.warn { "Ignoring an unreadable $file: ${e.message}" }
            HashMap()
        }
    }

    private fun save() {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeTextAtomic(LenientJson.encodeToString<Map<String, Map<Int, Slot>>>(all()))
        }.onFailure { log.warn { "Couldn't keep the language font slots in $file: ${it.message}" } }
    }
}
