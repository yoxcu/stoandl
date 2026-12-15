package de.yoxcu.stoandl.notification

import de.yoxcu.stoandl.pebble.CustomVibes
import de.yoxcu.stoandl.pebble.STYLE_RESET_WORDS
import de.yoxcu.stoandl.pebble.iconWithoutTinyVariant
import de.yoxcu.stoandl.pebble.listedIcon
import de.yoxcu.stoandl.pebble.normalizeColor
import de.yoxcu.stoandl.pebble.normalizeIcon
import de.yoxcu.stoandl.pebble.normalizeVibe
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.database.asMillisecond
import io.rebble.libpebblecommon.database.dao.NotificationAppRealDao
import io.rebble.libpebblecommon.database.entity.MuteState
import io.rebble.libpebblecommon.database.entity.NotificationAppItem
import kotlinx.coroutines.runBlocking
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val log = KotlinLogging.logger {}

/**
 * Per-app notification settings over libpebble3's [NotificationAppItem] store (the same store the
 * daemon lazily fills as desktop apps notify, in `PebbleIntegration`'s notification listener). Lets
 * the CLI list tracked apps and set their mute state — `always`, the day-of-week schedules
 * `weekdays`/`weekends`, a temporary mute (`1h`/`30m`/`2d`), or `never`. Mute is enforced host-side
 * before a notification is sent; when watch sync is on, these same records appear in the watch's
 * Notifications settings menu and wrist toggles write back into this DAO.
 *
 * Methods return a status-prefixed string as the other controls do (`ok:<msg>` / `notfound:<msg>` /
 * `ambiguous:<msg>` / `error:<msg>`). App lookups match a substring of the app name or package
 * (case-insensitive), erroring on zero or multiple matches — the same ergonomics as `repair`.
 */
class NotificationAppsControl internal constructor(
    private val dao: NotificationAppRealDao,
    // Per-app overrides of notification.app_name (stoandl's own file, keyed like the DAO's packageName).
    private val appNames: AppNamePlacements,
    // The user's named vibes, so `setStyle` takes them like the built-ins.
    private val customVibes: suspend () -> CustomVibes = { emptyMap() },
) {
    /** Each entry tab-separated: `name \t muteLabel \t color \t icon \t vibe \t lastNotifiedEpoch \t appName
     *  \t images` (empty string for an unset style field; `appName` is the app's own placement token, empty
     *  when it follows `notification.app_name`; `images` is `off` when the app's pictures are off, empty when
     *  it follows `notification.images`). One row per known app. */
    fun list(): List<String> = try {
        val now = Clock.System.now()
        runBlocking { dao.allApps() }.map { app ->
            listOf(
                app.name,
                muteLabel(app, now),
                app.colorName.orEmpty(),
                listedIcon(app.iconCode),
                app.vibePatternName.orEmpty(),
                app.lastNotified.instant.epochSeconds.toString(),
                appNames.get(app.packageName)?.token.orEmpty(),
                if (app.sendImages) "" else "off",
            ).joinToString("\t")
        }
    } catch (e: Exception) {
        log.warn(e) { "notif list failed" }
        emptyList()
    }

    fun setMute(query: String, spec: String): String = try {
        val now = Clock.System.now()
        val parsed = parseSpec(spec, now) ?: return "error:Unknown mute '$spec' (use always|weekdays|weekends|never or a duration like 1h/30m/2d)"
        resolveSingle(query) { app ->
            runBlocking { dao.insertOrReplace(parsed.applyTo(app, now)) }
            "ok:${describe(app.name, parsed)}"
        }
    } catch (e: Exception) {
        log.warn(e) { "notif setMute failed" }
        "error:${e.message ?: "failed"}"
    }

    /**
     * Set a per-app background [color] name, [icon] (a TimelineIcon enum name like
     * `NotificationSlack`), and/or [vibe] (a DefaultVibePattern name like `Double`, or a CSV of on/off
     * ms). Applied to the app's outgoing notifications host-side. For each value: an empty string
     * leaves it unchanged; `default`/`none`/`clear` resets it. A name the watch can't show is refused
     * (an icon also when the watch has no small version of it), and nothing is changed.
     */
    fun setStyle(query: String, color: String, icon: String, vibe: String): String = try {
        resolveSingle(query) { app ->
            val newColor = resolveStyle(color, app.colorName, ::normalizeColor)
                ?: return@resolveSingle unknown("colour", color)
            val newIcon = resolveStyle(icon, app.iconCode, ::normalizeIcon)
                ?: return@resolveSingle iconWithoutTinyVariant(icon)
                    ?.let { "error:Icon '${it.name}' has no small version on the watch (stoandl notif styles lists those that do)" }
                    ?: unknown("icon", icon)
            val custom = runBlocking { customVibes() }
            val newVibe = resolveStyle(vibe, app.vibePatternName) { normalizeVibe(it, custom) }
                ?: return@resolveSingle unknown("vibration", vibe)
            runBlocking { dao.updateAppState(app.packageName, newVibe.value, newColor.value, newIcon.value) }
            "ok:Updated style for ${app.name} (color=${newColor.value ?: "default"}, icon=${newIcon.value ?: "default"}, vibe=${newVibe.value ?: "default"})"
        }
    } catch (e: Exception) {
        log.warn(e) { "notif setStyle failed" }
        "error:${e.message ?: "failed"}"
    }

    /**
     * Set where the app matching [query] shows its name on the watch: `small`, `subtitle`, `header` or `off` (see
     * [AppNamePlacement]). `default` (or empty, `none`, `clear`) drops the override, so the app follows
     * `notification.app_name` again. Applies from the app's next notification.
     */
    fun setAppName(query: String, placement: String): String = try {
        val reset = placement.trim().lowercase() in setOf("", "default", "none", "clear")
        val parsed = if (reset) null else AppNamePlacement.parse(placement)
            ?: return "error:Unknown app-name placement '$placement' (use ${AppNamePlacement.TOKENS}|default)"
        resolveSingle(query) { app ->
            appNames.set(app.packageName, parsed)
            if (parsed == null) "ok:App name for ${app.name} follows notification.app_name"
            else "ok:App name for ${app.name}: ${parsed.token}"
        }
    } catch (e: Exception) {
        log.warn(e) { "notif setAppName failed" }
        "error:${e.message ?: "failed"}"
    }

    /**
     * Turn pictures off for the app matching [query] (`off`), or back to following `notification.images`
     * (`on`/`default`). Stored in libpebble3's per-app `sendImages` column; the global key still has to be
     * on for any picture to go out. Applies from the app's next notification.
     */
    fun setImages(query: String, mode: String): String = try {
        val send = parseImagesMode(mode) ?: return "error:Unknown images setting '${mode.trim()}' (use on|off|default)"
        resolveSingle(query) { app ->
            runBlocking { dao.updateAppSendImages(app.packageName, send) }
            if (send) "ok:Images for ${app.name} follow notification.images" else "ok:Images for ${app.name}: off"
        }
    } catch (e: Exception) {
        log.warn(e) { "notif setImages failed" }
        "error:${e.message ?: "failed"}"
    }

    /** Resolve [query] to exactly one tracked app and run [onMatch], or return the empty/ambiguous
     *  status string. Shared by [setMute], [setStyle], [setAppName] and [setImages]. */
    private fun resolveSingle(query: String, onMatch: (NotificationAppItem) -> String): String {
        val matches = runBlocking { dao.allApps() }.resolve(query)
        return when {
            matches.isEmpty() -> "notfound:No tracked app matching '$query'"
            matches.size > 1 -> ambiguous(matches)
            else -> onMatch(matches.first())
        }
    }

    /** A style value to store: [Kept] wrapping the stored value (null = the default), or null when
     *  [arg] names nothing the watch can show. */
    private fun resolveStyle(arg: String, current: String?, normalize: (String) -> String?): Kept? =
        when (arg.trim().lowercase()) {
            "" -> Kept(current)
            in STYLE_RESET_WORDS -> Kept(null)
            else -> normalize(arg)?.let(::Kept)
        }

    private class Kept(val value: String?)

    private fun unknown(what: String, arg: String) =
        "error:Unknown $what '${arg.trim()}' (stoandl notif styles lists them)"

    private fun NotificationAppItem.matches(query: String): Boolean =
        name.contains(query, ignoreCase = true) || packageName.contains(query, ignoreCase = true)

    /**
     * Resolve [query] to tracked apps. An **exact** (case-insensitive) name or package match wins
     * outright, so an app whose name is also a substring of another (e.g. `whatsapp` vs `whatsapps`)
     * can be targeted by typing it in full; otherwise fall back to substring matches (which may be
     * ambiguous). Returns the candidate list for the caller's empty/one/many handling.
     */
    private fun List<NotificationAppItem>.resolve(query: String): List<NotificationAppItem> {
        val exact = filter {
            it.name.equals(query, ignoreCase = true) || it.packageName.equals(query, ignoreCase = true)
        }
        return exact.ifEmpty { filter { it.matches(query) } }
    }

    /** Ambiguous-match status: list the candidates and hint that the full exact name selects one. */
    private fun ambiguous(matches: List<NotificationAppItem>): String =
        "ambiguous:" + matches.joinToString("; ") { it.name } +
            " — type an app's exact name to pick just that one"

    private data class MuteSpec(val state: MuteState, val expiration: Instant?) {
        fun applyTo(app: NotificationAppItem, now: Instant): NotificationAppItem = app.withMute(state, expiration, now)
    }

    private fun parseSpec(spec: String, now: Instant): MuteSpec? = when (val s = spec.trim().lowercase()) {
        "", "always", "on", "mute" -> MuteSpec(MuteState.Always, null)
        "never", "off", "unmute" -> MuteSpec(MuteState.Never, null)
        "weekdays" -> MuteSpec(MuteState.Weekdays, null)
        "weekends" -> MuteSpec(MuteState.Weekends, null)
        else -> parseDuration(s)?.let { MuteSpec(MuteState.Always, now + it) }
    }

    private fun describe(target: String, spec: MuteSpec): String = when {
        spec.expiration != null -> "Muted $target until ${spec.expiration} (temporary)"
        spec.state == MuteState.Never -> "Unmuted $target"
        spec.state == MuteState.Always -> "Muted $target"
        else -> "Muted $target on ${spec.state.name.lowercase()}"
    }

    private fun muteLabel(app: NotificationAppItem, now: Instant): String {
        val exp = app.muteExpiration?.instant
        if (exp != null) return if (exp > now) "muted-until $exp" else "never"
        return app.muteState.name.lowercase()
    }

    companion object {
        /** `notif images` argument → the per-app `sendImages` value: `on`/`default` (and the reset words) follow
         *  the global switch, `off` turns the app's pictures off; null for anything else. */
        internal fun parseImagesMode(mode: String): Boolean? = when (mode.trim().lowercase()) {
            "off", "false", "no" -> false
            "on", "true", "yes", "", in STYLE_RESET_WORDS -> true
            else -> null
        }

        private val DURATION_RE = Regex("""^(\d+)\s*([smhd])$""")

        /** Parse `90s`/`30m`/`2h`/`1d` into a [Duration]; null if not a recognised duration. */
        internal fun parseDuration(s: String): Duration? {
            val m = DURATION_RE.matchEntire(s.trim().lowercase()) ?: return null
            val n = m.groupValues[1].toLongOrNull() ?: return null
            return when (m.groupValues[2]) {
                "s" -> n.seconds
                "m" -> n.minutes
                "h" -> n.hours
                "d" -> n.days
                else -> null
            }
        }
    }
}

/** [this] app with mute [state] until [until] (null: no end), as set at [now]: every mute write (the CLI's
 *  `notif mute`, the wrist's Mute action) goes through here. */
internal fun NotificationAppItem.withMute(state: MuteState, until: Instant?, now: Instant): NotificationAppItem = copy(
    muteState = state,
    muteExpiration = until?.asMillisecond(),
    stateUpdated = now.asMillisecond(),
)
