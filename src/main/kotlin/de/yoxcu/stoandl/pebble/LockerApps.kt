package de.yoxcu.stoandl.pebble

import io.rebble.libpebblecommon.connection.ConnectedPebble
import io.rebble.libpebblecommon.locker.AppType
import io.rebble.libpebblecommon.locker.LockerWrapper
import kotlin.uuid.Uuid

// The locker as the Control methods that name an app see it: the query match `LaunchApp`, `RemoveApp`,
// `SetAppOrder` and `SetAppHidden` share, the `ListApps` flags, what `SetAppHidden` answers, and whether a
// launch was confirmed.

/** [query] against [all]: by exact UUID, else exact (case-insensitive) title, else title substring. May
 *  return 0, 1 or many. */
internal fun matchApps(all: List<LockerWrapper>, query: String): List<LockerWrapper> {
    val asUuid = runCatching { Uuid.parse(query) }.getOrNull()
    if (asUuid != null) return all.filter { it.properties.id == asUuid }
    val exact = all.filter { it.properties.title.equals(query, ignoreCase = true) }
    if (exact.isNotEmpty()) return exact
    return all.filter { it.properties.title.contains(query, ignoreCase = true) }
}

/** The one app a query names, or the answer that refuses it. */
internal sealed interface AppPick {
    data class One(val app: LockerWrapper) : AppPick
    data class Refused(val answer: String) : AppPick
}

/** [matchApps] narrowed to one app: `notfound:` for none, `ambiguous:` (each title and uuid) for several. */
internal fun pickApp(all: List<LockerWrapper>, query: String): AppPick {
    val matches = matchApps(all, query)
    return when {
        matches.isEmpty() -> AppPick.Refused("notfound:No app matching '$query'")
        matches.size > 1 -> AppPick.Refused(
            "ambiguous:" + matches.joinToString("; ") { "${it.properties.title} (${it.properties.id})" },
        )
        else -> AppPick.One(matches.single())
    }
}

/** The `ListApps` flags of [app], comma-joined: `active` when it is the [activeFace], then what the locker
 *  says of it. System apps are always on the watch, so they count as synced (they carry no sync flag); a
 *  system app is never hidden (upstream's `setAppHiddenInLauncher` ignores them). */
internal fun appFlags(app: LockerWrapper, activeFace: Uuid?): String = buildList {
    if (app.properties.id == activeFace) add("active")
    when (app) {
        is LockerWrapper.NormalApp -> {
            if (app.sideloaded) add("sideloaded")
            if (app.configurable) add("config")
            if (app.sync) add("synced")
            if (app.hiddenInLauncher) add("hidden")
        }
        is LockerWrapper.SystemApp -> {
            add("system")
            add("synced")
        }
    }
}.joinToString(",")

/** What `SetAppHidden` answers for [app], and whether it calls libpebble3's `setAppHiddenInLauncher` ([apply]). */
internal data class LauncherVisibility(val answer: String, val apply: Boolean)

/**
 * `SetAppHidden(app, hidden)`. Only a third-party watchapp: upstream's call silently does nothing for a system
 * app, a hidden watchface would leave the watchface list and the default-face choice, and a plugin-only pbw
 * is never on the watch. An app not synced yet keeps the flag in its locker entry, which goes to the watch
 * with it.
 */
internal fun launcherVisibility(app: LockerWrapper, hidden: Boolean): LauncherVisibility {
    val title = app.properties.title
    fun refuse(why: String) = LauncherVisibility("error:$why", apply = false)
    return when {
        app is LockerWrapper.SystemApp -> refuse("$title is a system app: the watch keeps it in its launcher")
        app.properties.type == AppType.Watchface ->
            refuse("$title is a watchface: only watchapps can be hidden from the watch launcher")
        app.properties.type != AppType.Watchapp || app !is LockerWrapper.NormalApp ->
            refuse("$title isn't a watchapp, so it isn't in the watch launcher")
        app.hiddenInLauncher == hidden -> LauncherVisibility(
            "ok:$title is already ${if (hidden) "hidden from" else "shown in"} the watch launcher", apply = false,
        )
        else -> LauncherVisibility(
            "ok:$title is ${if (hidden) "hidden from" else "shown in"} the watch launcher" +
                if (app.sync) "" else " (it isn't on the watch yet: stored, applied once it syncs)",
            apply = true,
        )
    }
}

/** Whether every watch a launch of [uuid] went to runs it now that the launch returned. libpebble3 waits at
 *  most 10 s for each watch's AppRunStateStart and returns without one: some relaunches (a system face on an
 *  aplite) are never acked, though the app may well have opened. False for no watches (nothing ran). A watch
 *  that dropped meanwhile answers with the last app it reported. */
internal fun launchConfirmed(uuid: Uuid, watches: List<ConnectedPebble.AppRunState>): Boolean =
    watches.isNotEmpty() && watches.all { it.runningApp.value == uuid }

/** `LaunchApp`'s answer: `ok:` either way, saying so when the watch didn't confirm it. */
internal fun launchAnswer(title: String, confirmed: Boolean): String =
    if (confirmed) "ok:Launched $title" else "ok:Launched $title (no confirmation from the watch)"
