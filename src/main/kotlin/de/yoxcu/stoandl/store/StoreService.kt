package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.pebble.WatchTasks
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.metadata.WatchType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.cancellation.CancellationException

private val log = KotlinLogging.logger {}

/**
 * The store's D-Bus surface (`StoreSources`, `SearchStore`, `StoreDetails`, `StoreImage`, `InstallStoreApp`,
 * `StoreUpdates`) and the daily check's `checkUpdates`. Every method but [sources] answers [storeRefusal] first,
 * before any I/O, while the store is off or no store is chosen; each reads the live config ([config]) per call.
 * The lookups run in [scope] (the catalog's and the pictures' too); a D-Bus worker only waits for them, and never
 * past a bound below the clients' slow timeout: a picture [IMAGE_WAIT_MS], an update check [CHECK_WAIT_MS],
 * after which the answer is `pending:` and the work goes on.
 *
 * [installed] is the locker as the store sees it: each installed app's uuid (lowercase) to where it came from.
 * [board] is the watch searches and fits are for (the connected one, else the one last connected).
 */
internal class StoreService(
    private val config: () -> StoandlConfig,
    private val catalog: StoreCatalog,
    private val images: StoreImages,
    private val install: StoreInstall,
    private val watchTasks: WatchTasks,
    private val board: () -> WatchType?,
    private val watchConnected: () -> Boolean,
    private val installed: suspend () -> Map<String, InstalledApp>,
    private val scope: CoroutineScope,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val imageWaitMs: Long = IMAGE_WAIT_MS,
    private val checkWaitMs: Long = CHECK_WAIT_MS,
) {
    @Volatile private var lastCheck: UpdatesResult? = null
    private val checkLock = Any()
    /** The update check in flight, or the last one for [CHECK_REUSE_MS] after it ended, with when it ended. */
    private var checking: Deferred<Result<UpdatesResult>>? = null
    private var checkEndedMs = 0L
    @Volatile private var lastChosen: List<StoreSourceId> = StoreSources.chosen(config()).map { it.id }

    /** `StoreSources`: `id \t title \t chosen(yes|no) \t hosts(comma)`, the configured stores first in their
     *  order, then the rest. Answers while the store is off (the GUI's turn-on picker). */
    fun sources(): List<String> {
        val listed = config().storeSources
        val order = listed.map(StoreSources::of) + StoreSources.all.filter { it.id !in listed }
        return order.map { s ->
            listOf(s.id.token, s.title, if (s.id in listed) "yes" else "no", StoreHosts.hostsOf(s).joinToString(","))
                .joinToString("\t")
        }
    }

    /** `SearchStore`: `ok:<boards> \t <more> \t <totals>` and a record per row, or `disabled:`/`error:`. */
    fun search(type: String, query: String, platform: String, limit: Int, offset: Int): String {
        val cfg = config()
        storeRefusal(cfg)?.let { return it }
        val itemType = if (type.isBlank()) null else StoreItemType.parse(type)
            ?: return "error:Unknown type $type (watchface, watchapp or empty for both)"
        val (boards, fitsFor) = when (val p = platformOf(platform)) {
            is Platform.Bad -> return p.answer
            is Platform.Ok -> p.boards to p.fitsFor
        }
        val sources = StoreSources.chosen(cfg)
        return runBlocking {
            val result = try {
                catalog.search(sources, query, itemType, boards, fitsFor, offset, limit)
            } catch (e: StoreException) {
                return@runBlocking "error:${e.message}"
            }
            val have = installed()
            val header = listOf(
                result.boards.joinToString(","),
                if (result.more) "yes" else "no",
                sources.joinToString(",") { s -> "${s.id.token}=${result.totals[s.id]?.toString() ?: "error"}" },
            ).joinToString("\t")
            val records = result.rows.map { row ->
                val inst = have[row.uuid.lowercase()]
                searchRecord(row, inst, rowUpdate(row, inst))
            }
            "ok:" + (listOf(header) + records).joinToString("\n")
        }
    }

    /** `StoreDetails`: `ok:<record>\n<description>`, `notfound:`, `disabled:` or `error:`. */
    fun details(ref: String, platform: String): String {
        val cfg = config()
        storeRefusal(cfg)?.let { return it }
        val parsed = parseStoreRef(ref) ?: return "error:Not a store id or link: $ref"
        val watch = when (val p = platformOf(platform)) {
            is Platform.Bad -> return p.answer
            is Platform.Ok -> p.fitsFor
        }
        val chosen = StoreSources.chosen(cfg)
        return runBlocking {
            val have = installed()
            when (val r = resolveStoreRef(catalog, parsed, chosen, have, watch, force = false)) {
                is Resolved.Found -> "ok:" + detailOf(r.source, r.app, watch, have, chosen)
                is Resolved.NotFound -> "notfound:${r.text}"
                is Resolved.Refused -> "error:${r.text}"
            }
        }
    }

    /** `StoreImage`: `ok:data:<mime>;base64,…`, `none:`, `disabled:`, or `pending:` while the fetch (which goes
     *  on) takes longer than [IMAGE_WAIT_MS]: ask again. */
    fun image(url: String): String {
        val cfg = config()
        storeRefusal(cfg)?.let { return it }
        val fetch = images.fetch(StoreSources.chosen(cfg), url.trim())
        val uri = runBlocking { withTimeoutOrNull(imageWaitMs) { listOf(fetch.await()) } } ?: return "pending:"
        return uri.single()?.let { "ok:$it" } ?: "none:"
    }

    /** `InstallStoreApp`: starts the `sideload` task, or says why not, before any network call. */
    fun install(refs: List<String>): String {
        val cfg = config()
        storeRefusal(cfg)?.let { return it }
        val list = refs.map { it.trim() }.filter { it.isNotEmpty() }
        if (list.isEmpty() || list.size > MAX_REFS) return "error:Give between 1 and $MAX_REFS apps"
        list.firstOrNull { parseStoreRef(it) == null }?.let { return "error:Not a store id or link: $it" }
        if (!watchConnected()) return "notready:No watch connected"
        log.info { "InstallStoreApp: ${list.joinToString(" ")}" }
        return watchTasks.start(WatchTasks.Kind.SIDELOAD, "Looking up ${list.first()}", taskLimitMs(list.size)) { install.run(list) }
    }

    /**
     * `StoreUpdates`: [check] runs a check now (or joins the one running, or takes one that ended in the last
     * [CHECK_REUSE_MS]), `pending:` when it takes longer than [CHECK_WAIT_MS] (it goes on: ask again); else the
     * last result, with no request. Either way the updates are the ones still pending in the locker as it is now:
     * an app updated or removed since the check isn't listed.
     */
    fun updates(check: Boolean): String {
        storeRefusal(config())?.let { return it }
        return runBlocking {
            val result = if (check) {
                val outcome = withTimeoutOrNull(checkWaitMs) { checkJob().await() }
                    ?: return@runBlocking "pending:Still checking; ask again for the result"
                outcome.getOrElse { return@runBlocking "error:${it.message}" }
            } else lastCheck ?: return@runBlocking "none:Not checked yet"
            val current = stillPending(result, installed())
            "ok:" + (listOf("${current.checkedAtMs / 1000}\t${current.failed.joinToString(",") { it.token }}") +
                current.updates.map(::updatesRecord)).joinToString("\n")
        }
    }

    /**
     * Ask each chosen store about the apps installed from it (their ids only: Core in bulk, Rebble one at a time)
     * and keep the result for `StoreUpdates(false)`, sharing the check in flight with every other caller (the
     * daily checker, a client's Check now). No store app, no request. Throws [StoreException] when every store
     * asked failed; a store that failed beside one that answered is in `failed`.
     */
    suspend fun checkUpdates(): UpdatesResult = checkJob().await().getOrThrow()

    private fun checkJob(): Deferred<Result<UpdatesResult>> = synchronized(checkLock) {
        checking?.takeIf { it.isActive || nowMs() - checkEndedMs < CHECK_REUSE_MS }
            ?: scope.async {
                try {
                    Result.success(runCheck())
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Result.failure(e)
                } finally {
                    synchronized(checkLock) { checkEndedMs = nowMs() }
                }
            }.also { checking = it }
    }

    private suspend fun runCheck(): UpdatesResult {
        val cfg = config()
        storeRefusal(cfg)?.let { throw StoreException(it.substringAfter(':')) }
        val chosen = StoreSources.chosen(cfg)
        val fromStore = installed().filter { (_, app) -> app.storeId != null && chosen.any { it.id.token == app.from } }
        val failed = ArrayList<StoreSourceId>()
        val updates = ArrayList<StoreUpdate>()
        val asked = chosen.filter { s -> fromStore.values.any { it.from == s.id.token } }
        val watch = board()
        for (s in asked) {
            val mine = fromStore.filter { it.value.from == s.id.token }
            val latest = try {
                catalog.latest(s, mine.values.mapNotNull { it.storeId })
            } catch (e: StoreException) {
                log.warn { "Store: the update check of ${s.title} failed: ${e.message}" }
                failed += s.id
                continue
            }
            for ((uuid, inst) in mine) {
                val app = latest[inst.storeId?.lowercase()] ?: continue
                val newer = updateFor(s.id, app.version, inst) ?: continue
                updates += StoreUpdate(uuid, s.id, app.id, app.title, inst.version.orEmpty(), newer, StoreCompat.fits(watch, app.binaries))
            }
        }
        if (asked.isNotEmpty() && failed.size == asked.size) {
            throw StoreException(asked.joinToString(" and ") { it.title } + " didn't answer")
        }
        val result = UpdatesResult(nowMs(), failed, updates.sortedBy { it.title.lowercase() })
        lastCheck = result
        log.info { "Store: update check: ${updates.size} update(s)" + if (failed.isEmpty()) "" else ", ${failed.joinToString { it.token }} didn't answer" }
        return result
    }

    /** Forget every cached answer and picture, and the last update check. */
    fun clearCaches() {
        catalog.clear()
        images.clear()
        lastCheck = null
        synchronized(checkLock) { if (checking?.isActive != true) checking = null }
    }

    /** A store key changed: the caches go when the store was turned off or a store left `store.sources`. */
    fun configChanged(cfg: StoandlConfig) {
        val now = StoreSources.chosen(cfg).map { it.id }
        val before = lastChosen
        lastChosen = now
        if (now.isEmpty() || before.any { it !in now }) {
            clearCaches()
            log.info { if (now.isEmpty()) "App store off" else "App store: ${now.joinToString(", ") { it.token }}" }
        } else if (now != before) {
            log.info { "App store: ${now.joinToString(", ") { it.token }}" }
        }
    }

    // ---- internals ----------------------------------------------------------------------------------

    private sealed interface Platform {
        data class Ok(val boards: List<String>, val fitsFor: WatchType?) : Platform
        data class Bad(val answer: String) : Platform
    }

    /** `""`: the watch's boards, fits for it; `all`: no filter, fits for the watch; a codename: that board. */
    private fun platformOf(platform: String): Platform {
        val p = platform.trim().lowercase()
        return when {
            p.isEmpty() -> board().let { Platform.Ok(StoreCompat.boardsFor(it), it) }
            p == "all" -> Platform.Ok(emptyList(), board())
            else -> WatchType.entries.firstOrNull { it.codename == p }?.let { Platform.Ok(StoreCompat.boardsFor(it), it) }
                ?: Platform.Bad("error:Unknown board $platform (${STORE_HARDWARE.joinToString(", ")})")
        }
    }

    /** A search row's update: the version of the hit from the store the installed copy came from. */
    private fun rowUpdate(row: StoreRow, inst: InstalledApp?): String? {
        if (inst == null) return null
        val from = (listOf(row.offer) + row.also).firstOrNull { it.source.token == inst.from } ?: return null
        return updateFor(from.source, from.hit.version, inst)
    }

    private suspend fun detailOf(
        source: StoreSource, app: StoreApp, watch: WatchType?, have: Map<String, InstalledApp>, chosen: List<StoreSource>,
    ): String {
        val inst = have[app.uuid.lowercase()]
        val update = when {
            inst == null -> null
            inst.from == source.id.token -> updateFor(source.id, app.version, inst)
            else -> {
                // Installed from another chosen store: that store's latest, one more lookup (the user opened the page).
                val other = StoreSourceId.of(inst.from)?.let(StoreSources::of)?.takeIf { it in chosen }
                val id = inst.storeId
                if (other == null || id == null) null
                else (catalog.details(other, id, watch) as? DetailResult.Found)?.let { updateFor(other.id, it.app.version, inst) }
            }
        }
        val also = catalog.seenHits(app.uuid).filterKeys { it != source.id && chosen.any { s -> s.id == it } }
            .map { (src, hit) -> Offer(src, hit, StoreCompat.fits(watch, hit.binaries)) }
        return detailRecord(source.id, app, StoreCompat.fits(watch, app.binaries), inst, update, also)
    }

    companion object {
        /** [result]'s updates still pending in [have]: the app still from that store, not yet on that version. */
        internal fun stillPending(result: UpdatesResult, have: Map<String, InstalledApp>): UpdatesResult =
            result.copy(updates = result.updates.mapNotNull { u ->
                val inst = have[u.uuid] ?: return@mapNotNull null
                if (inst.from != u.source.token || inst.version == u.latest) null else u.copy(installed = inst.version.orEmpty())
            })

        /** How long a D-Bus call waits for a picture before `pending:`. */
        const val IMAGE_WAIT_MS = 3_000L
        /** How long a D-Bus call waits for an update check before `pending:`, below the clients' 120 s. */
        const val CHECK_WAIT_MS = 90_000L
        /** A check that ended this recently answers a new Check now (and a client asking again after `pending:`). */
        const val CHECK_REUSE_MS = 30_000L
        const val MAX_REFS = 50
        const val PER_APP_MS = 5 * 60_000L
        const val MAX_TASK_MS = 30 * 60_000L

        /** An install task's time limit for [n] apps: [PER_APP_MS] each, at most [MAX_TASK_MS]. */
        fun taskLimitMs(n: Int): Long = minOf(MAX_TASK_MS, n * PER_APP_MS)
    }
}
