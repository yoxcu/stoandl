@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.pebble

import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.SystemAppIDs
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.BacklightDynamicMode
import io.rebble.libpebblecommon.database.entity.BacklightIntensityLevel
import io.rebble.libpebblecommon.database.entity.BacklightPresetMode
import io.rebble.libpebblecommon.database.entity.BacklightTouchWakeMode
import io.rebble.libpebblecommon.database.entity.BoolWatchPref
import io.rebble.libpebblecommon.database.entity.ColorWatchPref
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.database.entity.NumberWatchPref
import io.rebble.libpebblecommon.database.entity.QuickLaunchActionSupport
import io.rebble.libpebblecommon.database.entity.QuickLaunchSetting
import io.rebble.libpebblecommon.database.entity.QuicklaunchWatchPref
import io.rebble.libpebblecommon.database.entity.QuietTimeSchedule
import io.rebble.libpebblecommon.database.entity.QuietTimeSlot
import io.rebble.libpebblecommon.database.entity.QuietTimeSlotWatchPref
import io.rebble.libpebblecommon.database.entity.RgbColorWatchPref
import io.rebble.libpebblecommon.database.entity.ScheduleWatchPref
import io.rebble.libpebblecommon.database.entity.UnknownWatchPrefEnum
import io.rebble.libpebblecommon.database.entity.WatchPref
import io.rebble.libpebblecommon.database.entity.WatchPrefEnum
import io.rebble.libpebblecommon.database.entity.WatchPrefMinFirmware
import io.rebble.libpebblecommon.database.entity.isReadBy
import io.rebble.libpebblecommon.database.entity.isReadOn
import io.rebble.libpebblecommon.database.entity.isTakenBy
import io.rebble.libpebblecommon.database.entity.minFirmware
import io.rebble.libpebblecommon.database.entity.optionMinFirmware
import io.rebble.libpebblecommon.database.entity.retiredBy
import io.rebble.libpebblecommon.database.entity.retiredFrom
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.packets.ProtocolCapsFlag
import io.rebble.libpebblecommon.services.FirmwareVersion
import io.rebble.libpebblecommon.timeline.TimelineColor
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.time.Instant
import kotlin.uuid.Uuid

private val log = KotlinLogging.logger {}

/**
 * Drives the watch's "advanced settings" (the WatchPrefs BlobDB) that the official companion app
 * exposes but the watch itself doesn't — quick-launch button mappings, ambient-light threshold,
 * backlight, vibration patterns, Quiet Time schedules, etc. libpebble3 enumerates every pref ([WatchPref.enumeratePrefs])
 * and syncs a written value to the watch; this maps stoandl's string config/CLI values onto the
 * correct typed [WatchPreference] and applies them via [LibPebble.setWatchPref].
 *
 * [resolveAppUuid]/[appName] bridge quick-launch app references to/from the locker so a button can be
 * mapped by app name as well as UUID.
 *
 * One firmware gate: libpebble3's (the fork's `minFirmware`, read in `WatchPrefItem.value()`) decides
 * whether a key is sent; below its release nothing is, and the record waits for a firmware update.
 * [tooOldFor] only reads that same table, for the messages here, the `needsfw` flag and for skipping pins on
 * connect; it adds no rule of its own. The same goes for an enum option newer than the key (the fork's
 * `optionMinFirmware`: wind in m/s or knots, the vibe scores of 4.38): [optionTooOldFor] reads it, and the option
 * isn't offered to such a watch. Upstream's retry of a key the watch answered DataStale (3c417558) covers the keys
 * without a gate, so the two never act on the same record. The fork's second gate, `retiredBy`, is a
 * capability whose firmware reads the key as something else (`language` on multi-pack firmware);
 * [retiredOn] reads it, and such a pref is neither listed, set nor applied for that watch. The third,
 * `retiredFrom`, is a release from which the watch no longer takes the key from a phone (the weekday and weekend
 * Quiet Time keys from 4.42, where the five `qtSchedule` slots replace them); [retiredFor] reads it, with the same
 * effect for a watch on that release or later. The fourth, `boards`, is the boards whose firmware reads the key
 * (Legacy App Display, the touch keys, Dynamic Backlight, the accent colour); [notOnBoard] reads it, with the same
 * effect for another board.
 *
 * One owner per value: a pref stoandl sets from elsewhere ([hostOwned]: the night-backlight times from the forecast,
 * Dark Mode from the desktop's light/dark style) has its `watch.*` pin skipped and lists with that owner's flag.
 *
 * One rule of stoandl's own, for pins only: from PebbleOS 4.48 a backlight preset other than Advanced sets the
 * backlight keys it bundles ([PRESET_BUNDLE]) on the watch, so [applyConfigured] leaves pins of those keys alone
 * while the preset isn't Advanced: the pinned one, which the watch applies again whenever its pin is sent, else the
 * one the watch shows ([shownPreset]). Applied after a pinned preset they would only turn it back into Advanced;
 * without one they would quietly turn the preset the watch shows into Advanced. A watch whose keys have already
 * left its preset shows Advanced, and the pins apply.
 *
 * The preset the watch shows is also what [list] reports as `lightPreset`'s value, so the rows it gates (Advanced
 * only) unlock as they do on the watch.
 */
class WatchPrefsControl(
    private val libPebble: LibPebble,
    private val resolveAppUuid: (String) -> Uuid?,
    private val appName: (Uuid) -> String?,
    /**
     * Keep an EXISTING `watch.<id>` line in `stoandl.conf` in step with a pref set here.
     *
     * `config.watchPrefs` is re-applied authoritatively on every fresh connect, so without this a pref
     * pinned in the config file silently reverted a GUI/CLI change at the next reconnect — the change
     * appeared to work, then undid itself. Only keys that are ALREADY pinned are rewritten: writing
     * every pref you touch would turn `watch.*` from an opt-in pin list into a full mirror.
     *
     * Null in tests / when there is no config file to keep in step with.
     */
    private val syncPinnedPref: ((id: String, raw: String) -> Unit)? = null,
    /** The connected watch's running firmware, or null when none is connected (or in tests). */
    private val connectedFirmware: () -> FirmwareVersion? = { null },
    /** The connected watch's platform, or null when none is connected (or in tests). */
    private val connectedWatchType: () -> WatchType? = { null },
    /** The connected watch's firmware, else the one the most recently connected watch ran: [list]'s requires
     *  clauses should not change while the watch is away. Null when no watch has been seen. */
    private val lastKnownFirmware: () -> FirmwareVersion? = connectedFirmware,
    /** The connected watch's capabilities, or null when none is connected (or in tests). */
    private val connectedCapabilities: () -> Set<ProtocolCapsFlag>? = { null },
    /** The connected watch's capabilities, else the most recently connected watch's, as [lastKnownFirmware]. */
    private val lastKnownCapabilities: () -> Set<ProtocolCapsFlag>? = connectedCapabilities,
    /** The connected watch's platform, else the most recently connected watch's, as [lastKnownFirmware]. */
    private val lastKnownWatchType: () -> WatchType? = connectedWatchType,
    /** The prefs stoandl sets itself for a watch with these prefs, id → flag ([FROM_WEATHER], [FROM_DESKTOP]):
     *  [applyConfigured] leaves their pins alone and [list] flags them. */
    private val hostOwned: (List<WatchPreference<*>>) -> Map<String, String> = { emptyMap() },
) {
    /** `<id>@<firmware>` pins already reported as too new for the watch, so a reconnect logs them at DEBUG. */
    private val tooNewReported: MutableSet<String> = ConcurrentHashMap.newKeySet()
    /** The pins skipped for a host owner ([hostOwned]) already logged at INFO. */
    private val ownedPinsReported: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** Apply every configured `watch.<id> = value`. Unknown ids / bad values are logged and skipped
     *  (one bad entry never blocks the rest). Called on each connect so config stays authoritative.
     *  A pin the connected firmware is too old for is skipped: that firmware rejects the key. So is one stoandl
     *  sets itself ([hostOwned]: the night-backlight times from the forecast, Dark Mode from the desktop): one
     *  owner for the value. And so are the backlight keys a preset sets on PebbleOS 4.48 and later ([presetOwns]). */
    fun applyConfigured(prefs: Map<String, String>) {
        if (prefs.isEmpty()) return
        val firmware = connectedFirmware()
        val capabilities = connectedCapabilities()
        val watchType = connectedWatchType()
        // The prefs stoandl sets itself, judged by the watch's prefs (unread, the weather rule owns nothing).
        val owned by lazy { hostOwned(loadPrefs().orEmpty()) }
        // The preset that owns the backlight keys, read only for a pin of one of them on 4.48 or later.
        val preset by lazy { presetOf(prefs) }
        prefs.forEach { (id, raw) ->
            val pref = WatchPref.from(id)
            if (pref == null) {
                log.warn { "Unknown watch pref '$id' in config — ignoring (try 'stoandl settings')" }
                return@forEach
            }
            owned[id]?.let { flag ->
                val message = "Not applying watch pref $id: ${OWNER_REASONS[flag] ?: "stoandl sets it"}"
                if (ownedPinsReported.add(id)) log.info { message } else log.debug { message }
                return@forEach
            }
            (retiredFor(pref, firmware) ?: presetOwns(id, raw, firmware) { preset })?.let { why ->
                val message = "Not applying watch pref $id: $why"
                if (tooNewReported.add("$id@${firmware?.stringVersion}")) log.warn { message } else log.debug { message }
                return@forEach
            }
            val notTaken = tooOldFor(pref, firmware) ?: retiredOn(pref, capabilities) ?: notOnBoard(pref, watchType)
            if (notTaken != null) {
                val message = "Not applying watch pref $id: $notTaken"
                if (tooNewReported.add("$id@${firmware?.stringVersion}")) log.info { message } else log.debug { message }
                return@forEach
            }
            try {
                val wp = parse(pref, raw)
                val cannotRun = cannotRun(wp) ?: optionTooOldFor(wp, firmware)
                if (cannotRun != null) {
                    val message = "Not applying watch pref $id: $cannotRun"
                    if (tooNewReported.add("$id@${firmware?.stringVersion}")) log.info { message } else log.debug { message }
                    return@forEach
                }
                libPebble.setWatchPref(wp)
                log.info { "Applied watch pref $id = $raw" }
            } catch (e: Exception) {
                log.warn { "Skipping watch pref $id: ${e.message}" }
            }
        }
    }

    /** Set a single pref now (CLI). Returns a status-prefixed `ok:`/`error:` string. */
    fun setOne(id: String, raw: String): String {
        val pref = WatchPref.from(id) ?: return "error:Unknown watch pref '$id' (see 'stoandl settings')"
        retiredOn(pref, lastKnownCapabilities())?.let { return "error:Not setting $id: $it" }
        retiredFor(pref, lastKnownFirmware())?.let { return "error:Not setting $id: $it" }
        notOnBoard(pref, lastKnownWatchType())?.let { return "error:Not setting $id: $it" }
        return try {
            val wp = parse(pref, raw)
            cannotRun(wp)?.let { return "error:$it" }
            libPebble.setWatchPref(wp)
            // Keep a pinned `watch.<id>` in stoandl.conf in step, else it would revert this on reconnect.
            syncPinnedPref?.invoke(pref.id, raw.trim())
            // The watch `allowed` and `needsfw` judge: the fork's gate holds the record back from it on connect too.
            val firmware = lastKnownFirmware()
            val sync = (tooOldFor(pref, firmware) ?: optionTooOldFor(wp, firmware))
                ?.let { "$it; it syncs once the watch is updated" }
                ?: "syncs to the watch on next connect"
            val audience = gatedAction(wp)?.takeIf { !watchKnown() }?.audience?.let { "; $it" } ?: ""
            "ok:Set ${pref.id} = ${format(pref, wp.valueOrDefault())} ($sync$audience)"
        } catch (e: IllegalArgumentException) {
            "error:${e.message}"
        } catch (e: Exception) {
            log.warn(e) { "setWatchPref($id) failed" }
            "error:${e.message ?: "failed"}"
        }
    }

    /** Every pref that has another value set back to its default; a pinned `watch.<id>` follows, as in
     *  [setOne]. */
    fun resetAll(): String {
        val current = loadPrefs()?.let(::readByLastKnownWatch) ?: return "notready:Watch settings aren't loaded yet"
        val changed = current.filter { it.valueOrDefault() != it.pref.defaultValue }.map { it.pref }
        changed.forEach { pref ->
            libPebble.setWatchPref(defaultOf(pref))
            syncPinnedPref?.invoke(pref.id, confValue(pref, pref.defaultValue))
        }
        log.info { "Reset ${changed.size} watch settings to their defaults: ${changed.map { it.id }}" }
        return "ok:Reset ${changed.size} watch settings to their defaults (syncs to the watch on next connect)"
    }

    /**
     * Tab-separated records in [WatchPrefText.displayOrder] (by section, then as its table lists them): `id \t type \t
     * current \t default \t allowed \t flags \t name \t description \t section \t help \t requires`. `flags` is a comma list: `debug` for an
     * advanced pref, `needsfw` for one the watch's firmware ([lastKnownFirmware]) is too old for, and the owner's flag
     * for one stoandl sets itself ([hostOwned]): `fromweather` for a night-backlight time weather sync sets,
     * `fromdesktop` for Dark Mode while it follows the desktop. A requires clause naming a pref the
     * watch's firmware ([lastKnownFirmware]) is too old for is left out: that firmware ignores it, so it gates
     * nothing. So is one naming a pref only some firmware has while no firmware is known, rather than lock
     * rows that may be the user's to set. A pref the watch ([lastKnownCapabilities]) reads as something else
     * ([retiredOn]) is left out, and so is one its firmware ([lastKnownFirmware]) no longer takes ([retiredFor]):
     * on PebbleOS 4.42 and later the five Quiet Time schedules replace the four weekday and weekend rows. So is one
     * its board ([lastKnownWatchType]) has no use for ([notOnBoard]): a Pebble 2 Duo has no touch rows.
     */
    fun list(): List<String> {
        val loaded = loadPrefs() ?: return emptyList()
        val current = readByLastKnownWatch(loaded)
        val firmware = lastKnownFirmware()
        val owned = hostOwned(current)
        val preset = shownPreset(valuesOf(loaded), lastKnownWatchType())
        return current.sortedWith(compareBy(WatchPrefText.displayOrder) { it.pref }).map { wp ->
            val pref = wp.pref
            val gatedBy = WatchPrefText.requiredPref(pref)?.let { WatchPref.from(it) }
            val gateMissing = gatedBy?.minFirmware != null && (firmware == null || tooOldFor(gatedBy, firmware) != null)
            val requires = if (gateMissing) "" else WatchPrefText.requires(pref)
            listOf(
                pref.id,
                typeName(pref),
                format(pref, if (pref == EnumWatchPref.BacklightPreset) preset else wp.valueOrDefault()),
                format(pref, pref.defaultValue),
                allowed(pref),
                listOfNotNull(
                    "debug".takeIf { pref.isDebugSetting },
                    "needsfw".takeIf { tooOldFor(pref, firmware) != null },
                    owned[pref.id],
                ).joinToString(","),
                WatchPrefText.name(pref),
                describe(pref, quickLaunchNote(pref)),
                WatchPrefText.section(pref),
                WatchPrefText.help(pref),
                requires,
            ).joinToString("\t") { it.replace('\t', ' ') }
        }
    }

    private fun <T> defaultOf(pref: WatchPref<T>): WatchPreference<T> = WatchPreference(pref, pref.defaultValue)

    /** [prefs] without those the last known watch reads as something else, no longer takes ([retiredFor]) or
     *  whose board has no use for ([notOnBoard]); all of them when no watch is known. */
    private fun readByLastKnownWatch(prefs: List<WatchPreference<*>>): List<WatchPreference<*>> {
        val capabilities = lastKnownCapabilities()
        val firmware = lastKnownFirmware()
        val watchType = lastKnownWatchType()
        return prefs.filter { wp ->
            (capabilities == null || wp.pref.isReadBy(capabilities)) && (firmware == null || wp.pref.isTakenBy(firmware)) &&
                (watchType == null || wp.pref.isReadOn(watchType))
        }
    }

    /** The backlight preset in charge for [prefs]' pins: the pinned one, else the one the connected watch shows
     *  ([shownPreset]); null when neither is known (then the bundled pins apply, as on older firmware). */
    private fun presetOf(prefs: Map<String, String>): WatchPrefEnum? {
        val pref = EnumWatchPref.BacklightPreset
        prefs[pref.id]?.let { raw -> runCatching { parseEnum(pref, raw) }.getOrNull()?.let { return it } }
        return shownPreset(valuesOf(loadPrefs() ?: return null), connectedWatchType())
    }

    /** [prefs]' values by pref, null for one the watch has never set (it then has the firmware's default). */
    private fun valuesOf(prefs: List<WatchPreference<*>>): (WatchPref<*>) -> Any? = { pref ->
        prefs.firstOrNull { it.pref == pref }?.value
    }

    private fun loadPrefs(): List<WatchPreference<*>>? =
        runBlocking { withTimeoutOrNull(5_000) { libPebble.watchPrefs.first() } }

    internal companion object {
        /** [hostOwned]'s flag for the night-backlight times while weather sync sets them from the forecast. */
        const val FROM_WEATHER = "fromweather"
        /** [hostOwned]'s flag for Dark Mode while it follows the desktop's light/dark style. */
        const val FROM_DESKTOP = "fromdesktop"
        /** Why a pin of a pref with that flag is skipped. */
        private val OWNER_REASONS = mapOf(
            FROM_WEATHER to "Night backlight follows the sun (weather.backlight_sun_times) sets it from the forecast",
            FROM_DESKTOP to "Follow desktop appearance (appearance.follow_desktop) sets it from this device's light/dark style",
        )

        /** `HH:MM` or `H:MM`, as [parseTime] takes a time. */
        private val TIME = Regex("""(\d{1,2}):(\d{2})""")

        /** A firmware tag as [KnownPebbleDevice][io.rebble.libpebblecommon.connection.KnownPebbleDevice]
         *  stores it (`v4.4.0`), or null when it doesn't parse. */
        fun firmwareOf(tag: String): FirmwareVersion? = FirmwareVersion.from(
            tag, isRecovery = false, gitHash = "", timestamp = Instant.DISTANT_PAST, isDualSlot = false, isSlot0 = false,
        )

        /** Why [firmware] can't take [pref] (it rejects keys newer than its whitelist), or null when it can. */
        fun tooOldFor(pref: WatchPref<*>, firmware: FirmwareVersion?): String? {
            val min = pref.minFirmware ?: return null
            if (firmware == null || min.isMetBy(firmware)) return null
            return "needs PebbleOS $min or later, the watch runs ${firmware.stringVersion}"
        }

        /** Why [firmware] can't take the enum option [wp] sets (it refuses a code newer than it, or resets it to
         *  the default), or null when it can, [wp] is no such option or no firmware is known. */
        fun optionTooOldFor(wp: WatchPreference<*>, firmware: FirmwareVersion?): String? {
            val pref = wp.pref as? EnumWatchPref ?: return null
            val option = wp.value as? WatchPrefEnum ?: return null
            val min = pref.optionMinFirmware(option.code) ?: return null
            if (firmware == null || min.isMetBy(firmware)) return null
            return "${option.displayName} needs PebbleOS $min or later, the watch runs ${firmware.stringVersion}"
        }

        /** Why a watch with [capabilities] doesn't take [pref] (its firmware reads the key as something else),
         *  or null when it does or no watch is known. */
        fun retiredOn(pref: WatchPref<*>, capabilities: Set<ProtocolCapsFlag>?): String? {
            if (capabilities == null || pref.isReadBy(capabilities)) return null
            return when (val capability = pref.retiredBy) {
                ProtocolCapsFlag.SupportsMultipleLanguagePacks ->
                    "the watch keeps several language packs; switch with 'stoandl language use english' (or a pack)"
                else -> "the watch's firmware ($capability) reads the key as something else"
            }
        }

        /** Why [firmware] no longer takes [pref] from a phone (libpebble3's `retiredFrom`), or null when it does or
         *  no firmware is known. */
        fun retiredFor(pref: WatchPref<*>, firmware: FirmwareVersion?): String? {
            if (firmware == null || pref.isTakenBy(firmware)) return null
            return "this watch has Quiet Time schedules (PebbleOS ${pref.retiredFrom} or later); use qtSchedule0 to qtSchedule4"
        }

        /** Why a [type] watch doesn't take [pref] (its firmware build has no such setting), or null when it does or
         *  no watch is known. */
        fun notOnBoard(pref: WatchPref<*>, type: WatchType?): String? {
            if (type == null || pref.isReadOn(type)) return null
            return "a ${type.codename} watch has no such setting"
        }

        /** The first PebbleOS whose backlight preset sets the keys it bundles (3af373d83): before it a preset
         *  picked from a phone is only stored. */
        val PRESET_APPLIES_FROM = WatchPrefMinFirmware(4, 48)

        /**
         * The settings [preset] (not Advanced) gives the keys it bundles on a [type] board, as the firmware's
         * `s_backlight_preset_settings` (unchanged since 4.41): Standard's brightness is the board's
         * CONFIG_BACKLIGHT_STANDARD_INTENSITY (25 on the Round 2's getafix, else 50), which is also every key's
         * default on a watch that has never set it.
         */
        private fun presetSettings(preset: BacklightPresetMode, type: WatchType?): Map<WatchPref<*>, Any> = mapOf(
            BoolWatchPref.AmbientLightSensor to true,
            EnumWatchPref.DynamicBacklightMode to when (preset) {
                BacklightPresetMode.MaxBrightness -> BacklightDynamicMode.Off
                BacklightPresetMode.BatterySaver -> BacklightDynamicMode.Dim
                else -> BacklightDynamicMode.Standard
            },
            EnumWatchPref.BacklightIntensity to when (preset) {
                BacklightPresetMode.MaxBrightness -> BacklightIntensityLevel.Blinding
                BacklightPresetMode.BatterySaver -> BacklightIntensityLevel.Medium
                else -> if (type == WatchType.GABBRO) BacklightIntensityLevel.Medium else BacklightIntensityLevel.High
            },
            NumberWatchPref.BacklightTimeoutMs to if (preset == BacklightPresetMode.MaxBrightness) 5000L else 3000L,
            BoolWatchPref.BacklightMotion to true,
            EnumWatchPref.BacklightTouch to BacklightTouchWakeMode.DoubleTap,
        )

        /** The backlight keys a preset other than Advanced sets (`backlight_set_preset`); it also turns the
         *  backlight on, so a pin of `lightEnabled = false` belongs to it too. */
        val PRESET_BUNDLE: Set<String> = presetSettings(BacklightPresetMode.Standard, null).keys.mapTo(mutableSetOf()) { it.id }

        /**
         * The backlight preset a watch with these [values] shows (`backlight_get_preset`): its stored `lightPreset`
         * while the backlight is on and the keys the preset bundles still hold its settings, else Advanced.
         * [values] gives a pref's value, null where the watch has never set it (it then has the Standard
         * preset's); a key the [type] board doesn't read is left out, as the firmware leaves out Dynamic
         * Backlight where it has none.
         */
        fun shownPreset(values: (WatchPref<*>) -> Any?, type: WatchType?): BacklightPresetMode {
            val stored = when (val value = values(EnumWatchPref.BacklightPreset)) {
                null -> BacklightPresetMode.Standard
                is BacklightPresetMode -> value
                else -> BacklightPresetMode.Advanced // a code past the known ones, which the firmware clamps
            }
            if (stored == BacklightPresetMode.Advanced || values(BoolWatchPref.Backlight) == false) {
                return BacklightPresetMode.Advanced
            }
            val defaults = presetSettings(BacklightPresetMode.Standard, type)
            val drifted = presetSettings(stored, type).any { (pref, setting) ->
                (type == null || pref.isReadOn(type)) && (values(pref) ?: defaults.getValue(pref)) != setting
            }
            return if (drifted) BacklightPresetMode.Advanced else stored
        }

        /**
         * Why the pin `[id] = [raw]` is left to the backlight preset on [firmware], or null when it applies: from
         * [PRESET_APPLIES_FROM] a preset other than Advanced ([preset], read only when it matters) sets [PRESET_BUNDLE]
         * and turns the backlight on. Before it both pins apply (the preset is only stored there).
         */
        fun presetOwns(id: String, raw: String, firmware: FirmwareVersion?, preset: () -> WatchPrefEnum?): String? {
            val bundled = id in PRESET_BUNDLE ||
                (id == BoolWatchPref.Backlight.id && raw.trim().lowercase() in setOf("0", "false", "no", "off"))
            if (!bundled || firmware == null || !PRESET_APPLIES_FROM.isMetBy(firmware)) return null
            val current = preset() as? BacklightPresetMode ?: return null
            if (current == BacklightPresetMode.Advanced) return null
            return "the backlight preset ${current.displayName} sets it (choose Advanced to set it yourself)"
        }

        /** [WatchPrefText.description], the firmware it needs (from libpebble3's `minFirmware`, unless the
         *  description already says so) and [extra], as sentences. stoandl's longer text is [WatchPrefText.help]. */
        fun describe(pref: WatchPref<*>, extra: String? = null): String {
            val description = WatchPrefText.description(pref)
            val needs = pref.minFirmware?.let { "Needs PebbleOS $it or later." }
                ?.takeUnless { description != null && "PebbleOS ${pref.minFirmware}" in description }
            val notes = listOfNotNull(needs, extra)
            if (description.isNullOrBlank()) return notes.joinToString(" ")
            if (notes.isEmpty()) return description
            val sentence = if (description.trimEnd().last() in ".!?") description.trimEnd() else "${description.trimEnd()}."
            return (listOf(sentence) + notes).joinToString(" ")
        }
    }

    // ---- system actions only some watches have ------------------------------------------------------

    private fun watchKnown() = connectedWatchType() != null && connectedFirmware() != null

    /** The gated system action [wp] sets an enabled quick-launch button to, or null. */
    private fun gatedAction(wp: WatchPreference<*>): QuickLaunchActions.Action? =
        (wp.value as? QuickLaunchSetting)?.takeIf { it.enabled }?.uuid?.let { QuickLaunchActions.gated(it) }

    /**
     * Why the connected watch can't run the system action [wp] sets, or null when it can, the action runs
     * everywhere, or no watch is connected to tell. The firmware registers such an action only on some
     * boards; any other watch reads its UUID as an uninstalled app, so nothing would happen (before
     * PebbleOS 4.40 a tap on that button reboots the watch). libpebble3 doesn't send it to such a watch.
     */
    private fun cannotRun(wp: WatchPreference<*>): String? {
        val action = gatedAction(wp) ?: return null
        return QuickLaunchActions.whyNot(action, connectedWatchType() ?: return null, connectedFirmware() ?: return null)
    }

    /** The system actions the connected watch can run (all of them when none is connected). */
    private fun offeredActions(): List<QuickLaunchActions.Action> {
        val type = connectedWatchType()
        val firmware = connectedFirmware()
        if (type == null || firmware == null) return QuickLaunchActions.all
        return QuickLaunchActions.all.filter { QuickLaunchActions.whyNot(it, type, firmware) == null }
    }

    /** For a quick-launch pref with no watch connected to tell: which offered actions only some watches run. */
    private fun quickLaunchNote(pref: WatchPref<*>): String? {
        if (pref !is QuicklaunchWatchPref || watchKnown()) return null
        return QuickLaunchActions.all.filter { it.audience != null }
            .takeIf { it.isNotEmpty() }
            ?.joinToString(" ") { "${it.name}: ${it.audience}." }
    }

    // ---- parsing (string → typed WatchPreference) -------------------------------------------------

    private fun parse(pref: WatchPref<*>, raw: String): WatchPreference<*> = when (pref) {
        is BoolWatchPref -> WatchPreference(pref, parseBool(raw))
        is NumberWatchPref ->
            WatchPreference(pref, if (isTime(pref)) parseTime(pref, raw) else parseNumber(pref, raw))
        is EnumWatchPref -> WatchPreference(pref, parseEnum(pref, raw))
        is QuicklaunchWatchPref -> WatchPreference(pref, parseQuickLaunch(raw))
        is RgbColorWatchPref -> WatchPreference(pref, parseColor(pref, raw))
        is ColorWatchPref -> WatchPreference(pref, parseColorChoice(pref, raw))
        is ScheduleWatchPref -> WatchPreference(pref, parseSchedule(pref, raw))
        is QuietTimeSlotWatchPref -> WatchPreference(pref, parseQuietSlot(pref, raw))
    }

    private fun parseBool(raw: String): Boolean = when (raw.trim().lowercase()) {
        "1", "true", "yes", "on" -> true
        "0", "false", "no", "off" -> false
        else -> throw IllegalArgumentException("'$raw' is not a boolean (use true/false)")
    }

    /** A leading-space unit suffix (e.g. ` ms`), or empty when the pref is unitless. */
    private fun NumberWatchPref.unitSuffix(): String = if (unit.isNotEmpty()) " $unit" else ""

    private fun parseNumber(pref: NumberWatchPref, raw: String): Long {
        val n = raw.trim().toLongOrNull()
            ?: throw IllegalArgumentException("'$raw' is not a number for ${pref.id}")
        if (n < pref.min || n > pref.max) {
            throw IllegalArgumentException("${pref.id} must be ${pref.min}..${pref.max}${pref.unitSuffix()} (got $n)")
        }
        return n
    }

    /** A minute of the day ([isTime]) as `HH:MM` (24 h) or a plain minute count. */
    private fun parseTime(pref: NumberWatchPref, raw: String): Long {
        val t = raw.trim()
        if (t.toLongOrNull() != null) return parseNumber(pref, t)
        val m = TIME.matchEntire(t)
        val hour = m?.groupValues?.get(1)?.toInt()
        val minute = m?.groupValues?.get(2)?.toInt()
        if (hour == null || minute == null || hour > 23 || minute > 59) {
            throw IllegalArgumentException("'$raw' is not a time (HH:MM, 24 h, or minutes after midnight) for ${pref.id}")
        }
        return hour * 60L + minute
    }

    /** One of [pref]'s options, by name, display name or code; or, by its code, the [UnknownWatchPrefEnum] the
     *  watch holds now, so a `watch.<id>` pin [resetAll] or [setOne] wrote for it ([confValue]) reads back. */
    private fun parseEnum(pref: EnumWatchPref, raw: String): WatchPrefEnum {
        val t = raw.trim()
        pref.options.firstOrNull { optionName(it).equals(t, true) || it.displayName.equals(t, true) }
            ?.let { return it }
        t.toUByteOrNull()?.let { code ->
            pref.options.firstOrNull { it.code == code }?.let { return it }
            (currentValue(pref) as? UnknownWatchPrefEnum)?.takeIf { it.code == code }?.let { return it }
        }
        val allowed = pref.options.joinToString(", ") { optionName(it) }
        throw IllegalArgumentException("'$raw' is not valid for ${pref.id}; allowed: $allowed")
    }

    /** The Kotlin constant (`StandardShortPulseLow`) of an option, the code of a value no option has. */
    private fun optionName(option: WatchPrefEnum): String = (option as? Enum<*>)?.name ?: option.code.toString()

    /** The value [pref] has now, or null when the prefs aren't loaded. */
    private fun currentValue(pref: WatchPref<*>): Any? =
        loadPrefs()?.firstOrNull { it.pref == pref }?.valueOrDefault()

    /** [pref]'s options the watch's firmware ([lastKnownFirmware]) takes (all of them when none is known). */
    private fun offeredOptions(pref: EnumWatchPref): List<WatchPrefEnum> {
        val firmware = lastKnownFirmware() ?: return pref.options
        return pref.options.filter { pref.optionMinFirmware(it.code)?.isMetBy(firmware) != false }
    }

    private fun parseQuickLaunch(raw: String): QuickLaunchSetting {
        val t = raw.trim()
        // The watch's own word for off: Disabled up to PebbleOS 4.37, Unassigned since. "Nothing" is an action.
        if (t.isEmpty() || t.lowercase() in setOf("off", "none", "disabled", "unassigned")) {
            return QuickLaunchSetting(enabled = false, uuid = null)
        }
        val uuid = QuickLaunchActions.parse(t) ?: resolveAppUuid(t)
            ?: throw IllegalArgumentException(
                "no system action or single app matching '$t' for quick launch " +
                    "(${QuickLaunchActions.names.joinToString(", ")}, or an app name or UUID)",
            )
        return QuickLaunchSetting(enabled = true, uuid = uuid)
    }

    private fun parseColor(pref: RgbColorWatchPref, raw: String): UInt {
        val t = raw.trim()
        pref.presets.firstOrNull { it.displayName.equals(t, true) }?.let { return it.rgb }
        val hex = t.removePrefix("#").removePrefix("0x").removePrefix("0X")
        val v = hex.toUIntOrNull(16)
            ?: throw IllegalArgumentException("'$raw' is not a color (hex RRGGBB or a preset name) for ${pref.id}")
        return v and 0x00FFFFFFu
    }

    /** The colours [pref] may take: the watch crashes on any other ([ColorWatchPref.availableColors]). */
    private fun choices(pref: ColorWatchPref): List<TimelineColor> = pref.availableColors ?: TimelineColor.entries

    /** One of [pref]'s [choices], by its name (`VividCerulean`) or display name (`Vivid Cerulean`). */
    private fun parseColorChoice(pref: ColorWatchPref, raw: String): TimelineColor {
        val t = raw.trim()
        return choices(pref).firstOrNull {
            it.identifier.equals(t, true) || it.name.equals(t, true) || it.displayName.equals(t, true)
        } ?: throw IllegalArgumentException(
            "'$raw' is not valid for ${pref.id}; allowed: ${choices(pref).joinToString(", ") { it.identifier }}",
        )
    }

    /** A daily `HH:MM-HH:MM` window; an end before the start runs overnight (e.g. `22:00-07:00`). */
    private fun parseSchedule(pref: ScheduleWatchPref, raw: String): QuietTimeSchedule =
        QuietTimeSchedule.parse(raw)
            ?: throw IllegalArgumentException("'$raw' is not a time window (HH:MM-HH:MM, 24 h) for ${pref.id}")

    /**
     * A Quiet Time schedule slot in libpebble3's text form (`QuietTimeSlot.text`): `none`, or `[off ]<days>
     * HH:MM-HH:MM` with `every day`, `weekdays`, `weekends` or day names (`Mon,Wed`). A slot the watch migrated from
     * its old weekday or weekend schedule keeps that schedule's rule while its days stay the same, as on the watch.
     */
    private fun parseQuietSlot(pref: QuietTimeSlotWatchPref, raw: String): QuietTimeSlot =
        QuietTimeSlot.parse(raw, currentValue(pref) as? QuietTimeSlot)
            ?: throw IllegalArgumentException(
                "'$raw' is not a Quiet Time schedule for ${pref.id}; use none or [off ]<days> HH:MM-HH:MM (24 h), " +
                    "where the days are every day, weekdays, weekends or day names such as Mon,Wed",
            )

    // ---- display ---------------------------------------------------------------------------------

    /** A number pref that is a minute of the day ([WatchPrefText.TIME_OF_DAY]): listed as type `time`, `HH:MM`. */
    private fun isTime(pref: WatchPref<*>) = pref is NumberWatchPref && pref.id in WatchPrefText.TIME_OF_DAY

    private fun typeName(pref: WatchPref<*>): String = when (pref) {
        is BoolWatchPref -> "bool"
        is NumberWatchPref -> if (isTime(pref)) "time" else "number"
        is EnumWatchPref -> "enum"
        is QuicklaunchWatchPref -> "quicklaunch"
        is RgbColorWatchPref -> "color"
        // A pick from a fixed list, which is what a client shows an enum as (the "color" type is free RGB).
        is ColorWatchPref -> "enum"
        is ScheduleWatchPref -> "schedule"
        is QuietTimeSlotWatchPref -> "quietslot"
    }

    private fun allowed(pref: WatchPref<*>): String = when (pref) {
        is BoolWatchPref -> "true|false"
        is NumberWatchPref -> if (isTime(pref)) "HH:MM" else "${pref.min}..${pref.max}" + pref.unitSuffix()
        // Human display names (e.g. "Standard - Low"), not the Kotlin constant ("StandardShortPulseLow"),
        // for the CLI/GUI — round-trip-safe because [parseEnum] also accepts the display name and the
        // names are unique within each pref's option list. Pipe-joined (a display name can contain ',').
        // An option newer than the watch's firmware is left out ([offeredOptions]); [parseEnum] still takes it.
        is EnumWatchPref -> offeredOptions(pref).joinToString("|") { it.displayName }
        is QuicklaunchWatchPref -> (listOf("off") + offeredActions().map { it.name } + "<app name or uuid>").joinToString("|")
        is RgbColorWatchPref -> "RRGGBB|" + pref.presets.joinToString("|") { it.displayName }
        is ColorWatchPref -> choices(pref).joinToString("|") { it.displayName }
        is ScheduleWatchPref -> "HH:MM-HH:MM"
        // The grammar [parseQuietSlot] takes, for the CLI: one value, not a list of options.
        is QuietTimeSlotWatchPref -> "none|[off ]<every day|weekdays|weekends|Mon,Tue,…> HH:MM-HH:MM"
    }

    /** [value] as `stoandl.conf`'s `watch.<id>` takes it back ([parse]): unlike [format], no unit suffix and no
     *  app title, which might name more than one app. */
    private fun confValue(pref: WatchPref<*>, value: Any?): String = when (pref) {
        is NumberWatchPref -> if (isTime(pref)) format(pref, value) else value.toString()
        is EnumWatchPref -> optionName(value as WatchPrefEnum)
        is QuicklaunchWatchPref -> (value as QuickLaunchSetting).let { q ->
            val u = q.uuid
            if (!q.enabled || u == null) "off" else QuickLaunchActions.nameOf(u) ?: u.toString()
        }
        is ColorWatchPref -> (value as TimelineColor).identifier
        else -> format(pref, value)
    }

    private fun format(pref: WatchPref<*>, value: Any?): String = when (pref) {
        is BoolWatchPref -> (value as? Boolean)?.toString() ?: "?"
        is NumberWatchPref -> (value as? Long)?.let {
            if (isTime(pref)) String.format(Locale.ROOT, "%02d:%02d", it / 60, it % 60) else "$it" + pref.unitSuffix()
        } ?: "?"
        is EnumWatchPref -> (value as? WatchPrefEnum)?.displayName ?: "?"
        is QuicklaunchWatchPref -> (value as? QuickLaunchSetting)?.let {
            val u = it.uuid
            if (!it.enabled || u == null) "off" else (QuickLaunchActions.nameOf(u) ?: appName(u) ?: u.toString())
        } ?: "off"
        is RgbColorWatchPref -> (value as? UInt)?.let { "0x" + it.toString(16).padStart(6, '0').uppercase() } ?: "?"
        is ColorWatchPref -> (value as? TimelineColor)?.displayName ?: "?"
        is ScheduleWatchPref -> (value as? QuietTimeSchedule)?.encode() ?: "?"
        is QuietTimeSlotWatchPref -> (value as? QuietTimeSlot)?.text() ?: "?"
    }
}

/**
 * The firmware system actions a quick-launch button can run instead of an app: libpebble3's
 * [SystemAppIDs.SYSTEM_SHORTCUTS] (what upstream's picker and its Watch State plugin offer), in its order and
 * with its names, except where stoandl's wording differs ([OVERRIDES]). They have no locker entry, so without
 * this table they parsed as no app at all and listed as a raw UUID (the `qlBack` and `qlSingleClickDown`
 * defaults among them). A name wins over a locker app of the same title; address that app by UUID.
 */
internal object QuickLaunchActions {
    /**
     * [support] is what the firmware needs to have the action (libpebble3's [QuickLaunchActionSupport], null
     * when every watch has it); [audience] says so in words when no watch is connected to check against
     * (from [support] unless [OVERRIDES] words it).
     */
    class Action(val name: String, val uuid: Uuid, audience: String? = null) {
        val support: QuickLaunchActionSupport? = QuickLaunchActionSupport.of(uuid)
        val audience: String? = support?.let { audience ?: "PebbleOS ${it.minFirmware} or later" }
    }

    /** stoandl's name (and audience) where upstream's differs. */
    private class Override(val name: String, val audience: String? = null)

    private val OVERRIDES = mapOf(
        // The firmware's own menu calls it Toggle Touch (PebbleOS 4.39.0, Pebble Time 2 and Pebble Round 2 only).
        SystemAppIDs.TOUCH_TOGGLE_UUID to Override("Toggle Touch", audience = "touch watches only"),
    )

    val all: List<Action> = SystemAppIDs.SYSTEM_SHORTCUTS.map { (uuid, name) ->
        val o = OVERRIDES[uuid]
        Action(o?.name ?: name, uuid, o?.audience)
    } + Action("Nothing", SystemAppIDs.QUICK_LAUNCH_NOTHING_UUID)  // an unassigned hold opens the watch's setup instead

    val names: List<String> = all.map { it.name }

    /** An action by its name (case, spaces, `-` and `_` ignored: `quiet-time`, `AirplaneMode`) or its UUID. */
    fun parse(raw: String): Uuid? {
        val key = squash(raw)
        all.firstOrNull { squash(it.name) == key }?.let { return it.uuid }
        val asUuid = runCatching { Uuid.parse(raw.trim()) }.getOrNull() ?: return null
        return all.firstOrNull { it.uuid == asUuid }?.uuid
    }

    fun nameOf(uuid: Uuid): String? = all.firstOrNull { it.uuid == uuid }?.name

    /** The action [uuid] if only some watches have it. */
    fun gated(uuid: Uuid): Action? = all.firstOrNull { it.uuid == uuid && it.support != null }

    /** Why a [type] watch on [firmware] lacks [action], or null when it has it. */
    fun whyNot(action: Action, type: WatchType, firmware: FirmwareVersion): String? {
        val support = action.support ?: return null
        return when {
            type !in support.watchTypes -> "${action.name} is for ${action.audience ?: "other watches"}; " +
                "the connected watch (${type.codename}) doesn't have it"
            !support.minFirmware.isMetBy(firmware) ->
                "${action.name} needs PebbleOS ${support.minFirmware} or later, the watch runs ${firmware.stringVersion}"
            else -> null
        }
    }

    private fun squash(s: String) = s.filterNot { it.isWhitespace() || it == '-' || it == '_' }.lowercase()
}
