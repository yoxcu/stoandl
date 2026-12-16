@file:OptIn(kotlin.uuid.ExperimentalUuidApi::class)

package de.yoxcu.stoandl.store

import de.yoxcu.stoandl.config.StoandlConfig
import de.yoxcu.stoandl.util.CacheDirs
import io.github.oshai.kotlinlogging.KotlinLogging
import io.rebble.libpebblecommon.disk.pbw.PbwApp
import io.rebble.libpebblecommon.disk.pbw.bestVariantFor
import io.rebble.libpebblecommon.metadata.WatchType
import io.rebble.libpebblecommon.web.LockerEntry
import kotlinx.coroutines.CancellationException
import kotlinx.io.files.Path
import java.io.File

private val log = KotlinLogging.logger {}

/** The watch a store install goes to: its board and the name it is shown by. */
internal data class InstallTarget(val watchType: WatchType, val name: String)

/** What the install reads from a downloaded .pbw: its uuid, and whether it has a build [runs] for a board. */
internal class PbwFacts(val uuid: String, val runs: (WatchType) -> Boolean)

/** [file]'s facts through libpebble3's own parser; it throws for a file that isn't a .pbw. */
internal fun pbwFacts(file: File): PbwFacts {
    val pbw = PbwApp(Path(file.absolutePath))
    return PbwFacts(pbw.info.uuid.lowercase()) { pbw.bestVariantFor(it) != null }
}

/**
 * `InstallStoreApp`'s work, run as the `sideload` watch task: for each ref in turn, find the app in its store
 * (fresh, for the watch's board), refuse what stoandl can't install, download its .pbw (each hop checked),
 * check it is the app and has a build the watch runs, and hand it to libpebble3 as a real locker entry
 * (the fork's `installStoreApp`, [installer]): the locker entry is then the one record of the app's store.
 * A fresh install opens on the watch; an update doesn't (the watch takes the new build the next time the app
 * opens). The `running:` text follows each phase through [progress]. The temporary .pbw is always deleted.
 */
internal class StoreInstall(
    private val config: () -> StoandlConfig,
    private val catalog: StoreCatalog,
    private val transport: StoreTransport,
    private val watch: () -> InstallTarget?,
    private val installed: suspend () -> Map<String, InstalledApp>,
    private val installer: suspend (entry: LockerEntry, pbw: File, loadOnWatch: Boolean) -> Boolean,
    private val iconNote: (File) -> String,
    private val progress: (String) -> Unit,
    private val workDir: () -> File = { CacheDirs.runtime("store") },
    private val inspect: (File) -> PbwFacts = ::pbwFacts,
) {
    /** One ref's outcome: [kind] `ok`, `none` or `error`; [label] names it in a several-app summary. */
    private data class Outcome(val kind: String, val text: String, val label: String) {
        val ok get() = kind == "ok"
    }

    /** Install [refs] in order; the task's result (`ok:`, `none:` or `error:`). */
    suspend fun run(refs: List<String>): String {
        val outcomes = ArrayList<Outcome>()
        for ((i, ref) in refs.withIndex()) {
            val prefix = if (refs.size > 1) "${i + 1} of ${refs.size}: " else ""
            val target = watch()
            if (target == null) {
                outcomes += Outcome("error", "the watch disconnected", ref)
                break
            }
            outcomes += try {
                one(ref, target) { progress(prefix + it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: StoreException) {
                Outcome("error", e.message ?: "failed", ref)
            } catch (e: IllegalArgumentException) {
                Outcome("error", e.message ?: "failed", ref)
            } catch (e: Exception) {
                log.warn(e) { "Store: installing $ref failed" }
                Outcome("error", e.message ?: e::class.simpleName ?: "failed", ref)
            }
        }
        return summary(refs.size, outcomes)
    }

    private fun summary(n: Int, outcomes: List<Outcome>): String {
        if (n == 1 && outcomes.size == 1) return outcomes[0].let { "${it.kind}:${it.text}" }
        val done = outcomes.count { it.ok }
        val failed = outcomes.filterNot { it.ok }
        return if (failed.isEmpty() && outcomes.size == n) "ok:$done of $n: " + outcomes.joinToString("; ") { it.text }
        else "error:$done of $n done; " + failed.joinToString("; ") { "${it.label}: ${it.text}" }
    }

    private suspend fun one(ref: String, target: InstallTarget, say: (String) -> Unit): Outcome {
        say("Looking up $ref")
        val parsed = parseStoreRef(ref) ?: return Outcome("error", "Not a store id or link: $ref", ref)
        val chosen = StoreSources.chosen(config())
        val have = installed()
        val (source, app) = when (val r = resolveStoreRef(catalog, parsed, chosen, have, target.watchType, force = true)) {
            is Resolved.Found -> r.source to r.app
            is Resolved.NotFound -> return Outcome("none", r.text, ref)
            is Resolved.Refused -> return Outcome("error", r.text, ref)
        }
        val title = app.title
        if (app.type != StoreItemType.FACES.wire && app.type != StoreItemType.APPS.wire) {
            return Outcome("error", "$title is a ${app.type.ifEmpty { "kind of app stoandl doesn't know" }}; " +
                "stoandl installs those only from a .pbw file", title)
        }
        val url = app.pbwUrl?.takeIf { StoreHosts.allowed(source, StoreHosts.Kind.PBW, it) }
        val version = app.version
        if (url == null || version == null) return Outcome("error", "$title has no download in ${source.title}", title)
        // parseApp keeps only a real uuid: it names the temporary file, so nothing else may.
        val uuid = canonicalUuid(app.uuid) ?: return Outcome("error", "$title has no uuid in ${source.title}", title)
        val before = have[uuid]
        if (before != null && before.from == source.id.token && before.version == version) {
            return Outcome("ok", "$title $version is already installed from ${source.title}", title)
        }
        if (StoreCompat.fits(target.watchType, app.binaries) == false) {
            return Outcome("error", "$title has no build for ${target.name} (it has ${app.binaries.joinToString(", ")}; " +
                "${target.name} runs ${StoreCompat.boardsFor(target.watchType).joinToString(", ")})", title)
        }

        val dir = workDir().apply { mkdirs() }
        val out = File(dir, "$uuid.pbw")
        try {
            say("Downloading $title $version")
            val throttle = ProgressThrottle { read, total ->
                say("Downloading $title $version " + if (total != null && total > 0) "(${read * 100 / total}%)" else "(${read / 1024} KB)")
            }
            transport.download(source, url, out, MAX_PBW_BYTES, throttle::onProgress)
            log.info { "Store: downloaded $title $version from ${source.id.token} (${out.length() / 1024} KB)" }

            val facts = runCatching { inspect(out) }.getOrElse { return Outcome("error", "the download of $title isn't a .pbw", title) }
            if (facts.uuid != uuid) return Outcome("error", "the download isn't $title (it is ${facts.uuid})", title)
            if (!facts.runs(target.watchType)) return Outcome("error", "$title's download has no build for ${target.name}", title)

            val entry = storeLockerEntry(app, source)
            say("Installing $title $version")
            val note = iconNote(out)
            val confirmed = installer(entry, out, before == null)
            val text = buildString {
                append(
                    if (before != null && before.from == source.id.token) "Updated $title ${before.version ?: "?"} → $version"
                    else "Installed $title $version from ${source.title}"
                )
                when {
                    before == null || before.from == source.id.token -> {}
                    before.from == "file" -> append(" (replaces the copy from a .pbw file)")
                    else -> append(" (replaces the copy from ${StoreSourceId.of(before.from)?.let { StoreSources.of(it).title } ?: "another store"})")
                }
                append(note)
                if (!confirmed) append(" — the watch hasn't confirmed it yet")
            }
            log.info { "Store: $text" }
            return Outcome("ok", text, title)
        } finally {
            out.delete()
        }
    }

    companion object {
        /** The largest .pbw the store install downloads. */
        const val MAX_PBW_BYTES = 16L * 1024 * 1024
    }
}

/** `<title> didn't answer: <why>`, without repeating a title [why] already starts with. */
internal fun didntAnswer(source: StoreSource, why: String): String =
    if (why.startsWith(source.title)) why else "${source.title} didn't answer: $why"

/** A download's progress, passed on at most every 10 % (or every 64 KiB while the size isn't known). */
internal class ProgressThrottle(private val report: (read: Long, total: Long?) -> Unit) {
    private var lastStep = -1L

    fun onProgress(read: Long, total: Long?) {
        val step = if (total != null && total > 0) read * 10 / total else read / UNKNOWN_STEP
        if (step > lastStep) {
            lastStep = step
            report(read, total)
        }
    }

    private companion object {
        const val UNKNOWN_STEP = 64 * 1024L
    }
}
