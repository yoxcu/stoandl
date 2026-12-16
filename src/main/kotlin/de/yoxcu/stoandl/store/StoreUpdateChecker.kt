package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.power.delayUntilWallClock
import io.github.oshai.kotlinlogging.KotlinLogging
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import java.util.Collections
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

private val log = KotlinLogging.logger {}

/**
 * `store.check_updates`: once a day, ask the stores about the apps installed from them ([check]) and say so
 * ([notify], on the watch and the desktop, with an Update button that installs every one through [install])
 * when there are newer versions. Never installs on its own.
 *
 * Always armed, gated live: nothing happens until `store.enabled`, `store.check_updates` and a store in
 * `store.sources` all hold; the first check is 10 minutes after that (a daemon start or the switch turned on),
 * then every 24 hours on the wall clock (an hour after a check every store failed). Turning a switch off stops
 * the wait at once; turning it back on starts the 10 minutes again. Nothing is persisted.
 *
 * A notice goes out only when an update is new to this daemon run (its uuid and version), so an unchanged list
 * stays quiet; a restart may announce one again. Only updates with a build for the watch (or not known not to
 * have one) are announced and installed by the Update button; the others stay listed by `StoreUpdates`. [failed]
 * says why the Update button couldn't start the install (no watch connected, …).
 */
internal class StoreUpdateChecker(
    private val config: StateFlow<StoandlConfig>,
    private val wakeups: () -> Flow<Unit>,
    private val check: suspend () -> UpdatesResult,
    private val notify: suspend (title: String, body: String, onUpdate: () -> Unit) -> Unit,
    private val install: (refs: List<String>) -> String,
    private val failed: (String) -> Unit,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val waitUntil: suspend (deadlineMs: Long) -> Unit = { delayUntilWallClock(it, wakeups()) },
) {
    private val noticed = Collections.synchronizedSet(HashSet<Pair<String, String>>())

    fun start(scope: CoroutineScope): Job = scope.launch {
        while (true) {
            config.first(::enabled)
            if (!waitWhileOn(nowMs() + START_DELAY.inWholeMilliseconds)) continue
            while (true) {
                val next = try {
                    val result = check()
                    announce(result.updates)
                    nowMs() + INTERVAL.inWholeMilliseconds
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    log.warn { "Store: the daily update check failed: ${e.message}; again in an hour" }
                    nowMs() + RETRY.inWholeMilliseconds
                }
                if (!waitWhileOn(next)) break
            }
        }
    }

    /** Notice the installable ones of [updates] when one of them is new to this run. */
    internal suspend fun announce(updates: List<StoreUpdate>) {
        val installable = updates.filter { it.fits != false }
        val fresh = installable.filter { noticed.add(it.uuid to it.latest) }
        if (fresh.isEmpty()) return
        val (title, body) = updateNotice(installable)
        log.info { "Store: $body" }
        val refs = updateRefs(installable)
        notify(title, body) {
            val started = install(refs)
            if (started != "ok:started") failed(started.substringAfter(':'))
        }
    }

    /** Wait until [deadlineMs]; false as soon as a switch goes off first. */
    private suspend fun waitWhileOn(deadlineMs: Long): Boolean = coroutineScope {
        val off = async { config.first { !enabled(it) } }
        val timer = async { waitUntil(deadlineMs) }
        select {
            off.onAwait { false }
            timer.onAwait { true }
        }.also {
            off.cancel()
            timer.cancel()
        }
    }

    companion object {
        val START_DELAY = 10.minutes
        val INTERVAL = 24.hours
        val RETRY = 1.hours

        fun enabled(c: StoandlConfig): Boolean = c.storeEnabled && c.storeCheckUpdates && c.storeSources.isNotEmpty()
    }
}

/** The update notice's title and body: `Quartz 1.81 → 1.82, Clipped 3.2 → 3.3`, at most five named. */
internal fun updateNotice(updates: List<StoreUpdate>): Pair<String, String> {
    val named = updates.take(5).joinToString(", ") { "${it.title} ${it.installed.ifEmpty { "?" }} → ${it.latest}" }
    val more = updates.size - 5
    return "App updates" to (named + if (more > 0) " and $more more" else "")
}

/** The refs `InstallStoreApp` takes for [updates]: each from the store it was installed from. */
internal fun updateRefs(updates: List<StoreUpdate>): List<String> = updates.map { "${it.source.token}:${it.id}" }
