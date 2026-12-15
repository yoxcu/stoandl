package de.yoxcu.stoandl.appearance

import de.yoxcu.stoandl.pebble.WatchPrefsControl
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.connection.LibPebble
import io.rebble.libpebblecommon.database.dao.WatchPreference
import io.rebble.libpebblecommon.database.entity.DarkModeSetting
import io.rebble.libpebblecommon.database.entity.EnumWatchPref
import io.rebble.libpebblecommon.services.FirmwareVersion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.time.Duration.Companion.seconds

private val log = KotlinLogging.logger {}

/**
 * Follows the desktop's light/dark style ([DesktopAppearance]) on the watch's Dark Mode
 * ([EnumWatchPref.DarkMode], PebbleOS 4.48 and later): `appearance.follow_desktop`. Modelled on `DndSync`, one way
 * only.
 *
 * **One value, [applied]:** the Dark Mode stoandl last wrote. A desktop change is written only when it maps
 * ([darkModeFor]) to something other than [applied], so the portal repeating a value writes nothing, and a change
 * made on the wrist stays until the desktop really flips: the watch's own value is never read. Nothing is written
 * on a reconnect (libpebble3 syncs the stored record), never Scheduled, and nothing while no portal answers.
 *
 * The desktop is the source of truth at the start: its first value is pushed once, so turning the follower on
 * (a fresh [AppearanceSync]) brings the watch in line, and so does a stoandl start ([applied] is not kept across
 * one). [stop] leaves the watch on its last value.
 *
 * The write goes straight to [LibPebble.setWatchPref], never through `WatchPrefsControl.setOne`, which would
 * rewrite a pinned `watch.darkMode` in `stoandl.conf` on every theme flip; such a pin is skipped while following
 * (the `fromdesktop` flag). A connected watch older than 4.48 gets the record too: libpebble3's firmware gate holds
 * it back until the watch is updated, as for any pref.
 */
class AppearanceSync(
    private val libPebble: LibPebble,
    parentScope: CoroutineScope,
    private val desktop: DesktopAppearance,
    /** The connected watch's firmware, or null when none is connected. */
    private val connectedFirmware: () -> FirmwareVersion?,
    private val retryDelay: kotlin.time.Duration = 5.seconds,
) {
    private val scope = CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]))
    /** The Dark Mode stoandl last wrote; null before the first write. */
    @Volatile var applied: DarkModeSetting? = null
        private set

    fun start() {
        scope.launch {
            while (isActive) {
                try {
                    desktop.colorScheme().collect(::onDesktop)
                    log.info { "Desktop appearance: session bus connection lost, reconnecting" }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "Desktop appearance: ${e.message}" }
                }
                delay(retryDelay)
            }
        }
    }

    /** Stop following; the watch keeps the Dark Mode it has. */
    fun stop() = scope.cancel()

    private fun onDesktop(colorScheme: Int?) {
        val wanted = darkModeFor(colorScheme) ?: return
        if (wanted == applied) return
        applied = wanted
        val held = WatchPrefsControl.tooOldFor(EnumWatchPref.DarkMode, connectedFirmware())
        log.info {
            "Desktop appearance → watch Dark Mode ${wanted.displayName}" +
                (held?.let { " ($it; it syncs once the watch is updated)" } ?: "")
        }
        libPebble.setWatchPref(WatchPreference(EnumWatchPref.DarkMode, wanted))
    }

    internal companion object {
        /** The portal's `color-scheme` as the watch's Dark Mode: 1 (prefer dark) is On, and 2 (prefer light) and 0
         *  are Off: GNOME and Phosh report their light (default) style as 0, which libadwaita draws light too. An
         *  unknown value or none (no portal) leaves the watch alone. */
        fun darkModeFor(colorScheme: Int?): DarkModeSetting? = when (colorScheme) {
            1 -> DarkModeSetting.On
            0, 2 -> DarkModeSetting.Off
            else -> null
        }
    }
}
