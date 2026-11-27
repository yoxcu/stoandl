package de.yoxcu.stoandl.contacts

import io.github.oshai.kotlinlogging.KotlinLogging
import java.io.File

/**
 * DE-agnostic caller-ID resolution by reading vCard files. There is no contacts D-Bus API
 * shared across GNOME (evolution-data-server) and Plasma/KDE (Akonadi/KPeople); the common
 * denominator both export — and that Plasma Mobile's `kpeoplevcard` backend stores natively in
 * `~/.local/share/kpeoplevcard/` (`.vcard` files under `own/`, plus a folder per synced address book) — is vCard.
 * So we parse `.vcf`/`.vcard` directly, walking folders recursively like KPeopleVCard does.
 *
 * Numbers are matched digits-only by suffix ([sameNumber]), so a stored `0151 23456789` resolves an incoming
 * `+4915123456789` and vice versa. Files are re-read when their size/mtime changes.
 */
class ContactResolver(
    /** Read live off the daemon's config store, so editing `contacts.vcard_paths` re-points the resolver
     *  without a restart — the file-signature check below then re-reads the new set on the next lookup. */
    private val vcardPathsOf: () -> List<String>,
) {
    private val vcardPaths: List<String> get() = vcardPathsOf()

    private val log = KotlinLogging.logger {}

    // normalized (digits-only) number -> display name
    @Volatile private var index: Map<String, String> = emptyMap()
    @Volatile private var signature: String = "<unloaded>"

    val enabled: Boolean get() = vcardPaths.isNotEmpty()

    fun resolve(number: String): String? {
        if (!enabled) return null
        reloadIfChanged()
        val n = normalize(number)
        if (n.isEmpty()) return null
        index[n]?.let { return it }
        return index.entries.firstOrNull { (k, _) -> sameNumber(k, n) }?.value
    }

    /** Build the index ahead of the first [resolve], which an incoming call would otherwise wait for. */
    fun preload() {
        if (enabled) reloadIfChanged()
    }

    private fun reloadIfChanged() {
        val files = vcardFiles()
        val sig = files.joinToString("|") { "${it.path}:${it.lastModified()}:${it.length()}" }
        if (sig == signature) return
        val newIndex = HashMap<String, String>()
        files.forEach { f ->
            try {
                parseVcards(f.readText(), newIndex)
            } catch (e: Exception) {
                log.warn { "Failed to parse vCard ${f.path}: ${e.message}" }
            }
        }
        index = newIndex
        signature = sig
        log.info { "Contact index loaded: ${newIndex.size} number(s) from ${files.size} file(s)" }
    }

    private fun vcardFiles(): List<File> = vcardPaths.flatMap { p ->
        val f = File(p)
        when {
            f.isDirectory -> vcardFilesUnder(f)
            f.isFile -> listOf(f)
            else -> emptyList()
        }
    }

    private fun parseVcards(text: String, out: MutableMap<String, String>) {
        // Unfold RFC 6350 folded lines (a continuation line begins with a space or tab).
        val unfolded = text.replace(Regex("\\r?\\n[ \\t]"), "")
        var fn: String? = null
        val tels = mutableListOf<String>()
        unfolded.lineSequence().forEach { line ->
            when {
                line.startsWith("END:VCARD", ignoreCase = true) -> {
                    fn?.let { name -> tels.forEach { t -> normalize(t).takeIf { it.isNotEmpty() }?.let { out[it] = name } } }
                    fn = null; tels.clear()
                }
                line.startsWith("BEGIN:VCARD", ignoreCase = true) -> { fn = null; tels.clear() }
                line.startsWith("FN", ignoreCase = true) ->
                    line.substringAfter(':', "").trim().takeIf { it.isNotEmpty() }?.let { fn = it }
                line.startsWith("TEL", ignoreCase = true) -> {
                    var v = line.substringAfter(':', "").trim()
                    if (v.startsWith("tel:", ignoreCase = true)) v = v.substring(4)
                    if (v.isNotEmpty()) tels.add(v)
                }
            }
        }
    }

    companion object {
        private const val SUFFIX_LEN = 9
        private const val MAX_DEPTH = 8

        private fun normalize(s: String): String = s.filter { it.isDigit() }

        /**
         * [a] and [b] are the same phone number: their digits agree on the last [SUFFIX_LEN] (all of the
         * shorter one's, when it has fewer), so `+49 170 1234567` and `01701234567` match: the country code
         * against the trunk 0. Spaces, dashes and brackets don't count; a number without digits matches none.
         * With [shortIsSuffix] false a number shorter than [SUFFIX_LEN] digits matches only the same digits,
         * for a list that lets a caller through (`567` mustn't stand for every number ending in it).
         */
        fun sameNumber(a: String, b: String, shortIsSuffix: Boolean = true): Boolean {
            val x = normalize(a)
            val y = normalize(b)
            if (x.isEmpty() || y.isEmpty()) return false
            if (!shortIsSuffix && minOf(x.length, y.length) < SUFFIX_LEN) return x == y
            return x.endsWith(y.takeLast(SUFFIX_LEN)) || y.endsWith(x.takeLast(SUFFIX_LEN))
        }

        /**
         * The vCard files under [dir], sorted: `*.vcf` and `*.vcard` (case-insensitive) at any depth up to
         * [MAX_DEPTH], skipping hidden files and folders. Matching the extension at the end of the name
         * skips vdirsyncer's temp files (`<name>.vcf<random>`); symlinked folders aren't followed, so a
         * link loop can't trap the walk.
         */
        internal fun vcardFilesUnder(dir: File): List<File> =
            dir.walkTopDown()
                .maxDepth(MAX_DEPTH)
                .onEnter { it == dir || (!it.name.startsWith(".") && !java.nio.file.Files.isSymbolicLink(it.toPath())) }
                .filter { it.isFile && !it.name.startsWith(".") && it.name.substringAfterLast('.', "").lowercase() in VCARD_EXTENSIONS }
                .sortedBy { it.path }
                .toList()

        private val VCARD_EXTENSIONS = setOf("vcf", "vcard")
    }
}
