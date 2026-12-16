package de.yoxcu.stoandl.store

/**
 * What `stoandl store …` prints, as pure functions of the daemon's answers (the CLI only calls D-Bus), so the
 * layouts can be tested. Each takes the reply after its `ok:`; store text in it reaches the terminal only
 * through [printable].
 */
internal object StoreCliText {
    const val DEFAULT_LIMIT = 20

    /** Store-supplied control characters (ESC, CSI, OSC, …) out of a reply before it is printed; the record
     *  layout's tabs and line breaks stay. */
    private val CONTROLS = Regex("[\\u0000-\\u0008\\u000B-\\u001F\\u007F-\\u009F]")

    fun printable(body: String): String = body.replace("\r\n", "\n").replace(CONTROLS, "")

    /** `store search`'s arguments: words are the query; `--faces`/`--apps`, `--all`/`--board <codename>`,
     *  `--page N` (1-based), `--limit N` (1–50). */
    data class SearchArgs(val query: String, val type: String, val platform: String, val page: Int, val limit: Int) {
        val offset: Int get() = (page - 1) * limit

        /** The same search's next page, as a command line. */
        fun nextPage(): String = buildString {
            append("stoandl store search")
            if (query.isNotEmpty()) append(" ").append(query)
            when (type) {
                "watchface" -> append(" --faces")
                "watchapp" -> append(" --apps")
            }
            when (platform) {
                "" -> {}
                "all" -> append(" --all")
                else -> append(" --board ").append(platform)
            }
            if (limit != DEFAULT_LIMIT) append(" --limit ").append(limit)
            append(" --page ").append(page + 1)
        }
    }

    /** Parse `store search`'s arguments; a string is the usage error. */
    fun parseSearchArgs(args: List<String>): Any {
        var type = ""
        var platform = ""
        var page = 1
        var limit = DEFAULT_LIMIT
        val words = ArrayList<String>()
        var i = 0
        while (i < args.size) {
            when (val a = args[i]) {
                "--faces", "--face", "--watchfaces" -> type = "watchface"
                "--apps", "--app", "--watchapps" -> type = "watchapp"
                "--all" -> platform = "all"
                "--board", "--platform" -> {
                    val b = args.getOrNull(++i)?.trim()?.lowercase()
                    if (b == null || b !in STORE_HARDWARE) return "--board expects one of ${STORE_HARDWARE.joinToString(", ")}"
                    platform = b
                }
                "--page" -> page = args.getOrNull(++i)?.toIntOrNull()?.takeIf { it >= 1 } ?: return "--page expects a number from 1"
                "--limit", "-n" -> limit = args.getOrNull(++i)?.toIntOrNull()?.takeIf { it in 1..50 }
                    ?: return "--limit expects a number from 1 to 50"
                else -> if (a.startsWith("--")) return "Unknown option $a" else words += a
            }
            i++
        }
        return SearchArgs(words.joinToString(" ").trim(), type, platform, page, limit)
    }

    /** A source token's title, or the token for one this CLI doesn't know. */
    private fun title(token: String): String = StoreSourceId.of(token)?.let { StoreSources.of(it).title } ?: token

    /** `store search`'s lines (stdout) and the stores that didn't answer (stderr). [watchName]: the connected
     *  watch, for the header. */
    fun searchText(reply: String, args: SearchArgs, watchName: String?): Pair<List<String>, List<String>> {
        val lines = printable(reply).split('\n')
        val header = lines.first().split('\t')
        val boards = header.getOrElse(0) { "" }.split(',').filter { it.isNotEmpty() }
        val more = header.getOrNull(1) == "yes"
        val totals = header.getOrElse(2) { "" }.split(',').filter { '=' in it }
            .associate { it.substringBefore('=') to it.substringAfter('=') }
        val failed = totals.filterValues { it == "error" }.keys.toList()
        val answered = totals.keys.filter { it !in failed }
        val what = when (args.type) {
            "watchface" -> "Watchfaces"
            "watchapp" -> "Watch apps"
            else -> "Watchfaces and apps"
        }
        val forWhom = when {
            boards.isEmpty() -> "for any watch"
            else -> "for " + (watchName?.let { "$it " }.orEmpty()) + "(${boards.first()}: runs ${boards.joinToString(", ")})"
        }
        val out = ArrayList<String>()
        out += "$what $forWhom · page ${args.page}" + if (args.query.isNotEmpty()) " · \"${args.query}\"" else ""
        val rows = lines.drop(1).filter { it.isNotEmpty() }.map { it.split('\t') }
        if (rows.isEmpty()) out += "No matches"
        val width = rows.maxOfOrNull { it[0].length + 1 + it.getOrElse(1) { "" }.length } ?: 0
        rows.forEach { c -> out += searchRow(c, width) }
        if (more) out += "More: ${args.nextPage()}"
        if (answered.isNotEmpty()) out += "Listings from ${answered.joinToString(" and ") { title(it) }}; apps © their authors."
        return out to failed.map { "${title(it)} didn't answer" }
    }

    private fun searchRow(c: List<String>, width: Int): String {
        val ref = "${c[0]}:${c.getOrElse(1) { "" }}"
        val fits = c.getOrElse(8) { "unknown" }
        val mark = when (fits) {
            "yes" -> "✓"
            "no" -> "✗"
            else -> "?"
        }
        val parts = ArrayList<String>()
        parts += c.getOrElse(4) { "" } + c.getOrElse(5) { "" }.takeIf { it.isNotEmpty() }?.let { " — $it" }.orEmpty()
        parts += "${c.getOrElse(6) { "0" }}♥"
        c.getOrElse(7) { "" }.takeIf { it.isNotEmpty() }?.let { parts += it }
        installedText(c.getOrElse(11) { "" }, c[0])?.let { parts += it }
        c.getOrElse(12) { "" }.takeIf { it.isNotEmpty() }?.let { parts += "update $it" }
        alsoTokens(c.getOrElse(13) { "" }).takeIf { it.isNotEmpty() }?.let { parts += "also ${it.joinToString(", ")}" }
        val note = when (fits) {
            "no" -> " (no build for this watch)"
            "yes" -> ""
            else -> " (compatibility unknown)"
        }
        return "$mark ${ref.padEnd(width)}  ${parts.joinToString(" · ")}$note"
    }

    /** `installed 3.7` (from this store) or `installed 3.7 from file`; null when not installed. */
    private fun installedText(installed: String, source: String): String? {
        if (installed.isEmpty()) return null
        val from = installed.substringBefore(':')
        val version = installed.substringAfter(':')
        return "installed" + (if (version.isNotEmpty()) " $version" else "") + if (from != source) " from $from" else ""
    }

    private fun alsoTokens(also: String): List<String> =
        also.split(';').filter { it.isNotEmpty() }.map { it.substringBefore(':') }.distinct()

    /** `store info`'s lines: the facts, a blank line, the description. */
    fun infoText(reply: String): List<String> {
        val body = printable(reply)
        val c = body.substringBefore('\n').split('\t')
        val description = body.substringAfter('\n', "")
        fun col(i: Int) = c.getOrElse(i) { "" }
        val out = ArrayList<String>()
        fun row(label: String, value: String) {
            if (value.isNotEmpty()) out += "  " + "$label:".padEnd(19) + value
        }
        out += col(4) + (if (col(3).isNotEmpty()) " (${col(3)})" else "")
        row("Author", col(5))
        row("Store", "${title(col(0))}, id ${col(1)}")
        row("Version", buildString {
            append(col(7).ifEmpty { "unknown" })
            installedText(col(11), col(0))?.let { append(" · ").append(it) }
            if (col(12).isNotEmpty()) append(" · update: ${col(11).substringAfter(':')} → ${col(12)}")
        })
        row("Fits this watch", when (col(8)) {
            "yes" -> "yes"
            "no" -> "no"
            else -> "unknown"
        })
        row("Builds", col(9).replace(",", ", ").ifEmpty { "not listed" })
        row("Category", col(15))
        row("Hearts", col(6))
        row("Capabilities", col(16).replace(",", ", "))
        if (col(17).isNotEmpty()) row("Needs a phone app", col(17).replace(",", ", ").replace("ios", "iOS").replace("android", "Android") + " (stoandl can't run it)")
        alsoTokens(col(13)).takeIf { it.isNotEmpty() }?.let { row("Also in", it.joinToString(", ") { t -> title(t) }) }
        row("Website", col(18))
        row("Source code", col(19))
        row("Store page", col(20))
        row("Published", col(14))
        row("Release notes", col(22))
        out += ""
        out += description.trim().ifEmpty { "(no description)" }.lines().map { "  $it" }
        return out
    }

    /** `store updates`' lines; [nowMs] for the age. The refs come from [updateRefsOf]. */
    fun updatesText(reply: String, nowMs: Long): List<String> {
        val lines = printable(reply).split('\n')
        val header = lines.first().split('\t')
        val checked = header.getOrElse(0) { "" }.toLongOrNull()
        val failed = header.getOrElse(1) { "" }.split(',').filter { it.isNotEmpty() }
        val rows = lines.drop(1).filter { it.isNotEmpty() }.map { it.split('\t') }
        val out = ArrayList<String>()
        out += "Checked " + (checked?.let { ago(nowMs - it * 1000) } ?: "at an unknown time") +
            if (failed.isNotEmpty()) " (${failed.joinToString(" and ") { title(it) }} didn't answer)" else ""
        if (rows.isEmpty()) out += "No updates."
        val width = rows.maxOfOrNull { it.getOrElse(1) { "" }.length + 1 + it.getOrElse(2) { "" }.length } ?: 0
        rows.forEach { c ->
            val ref = "${c.getOrElse(1) { "" }}:${c.getOrElse(2) { "" }}"
            out += "  ${ref.padEnd(width)}  ${c.getOrElse(3) { "" }}  ${c.getOrElse(4) { "" }.ifEmpty { "?" }} → ${c.getOrElse(5) { "" }}" +
                if (c.getOrNull(6) == "no") " (no build for this watch)" else ""
        }
        return out
    }

    /** The `source:id` refs of an updates reply's records that the watch can take (not those without a build for it). */
    fun updateRefsOf(body: String): List<String> =
        body.split('\n').drop(1).filter { it.isNotEmpty() }.map { it.split('\t') }.filter { it.getOrNull(6) != "no" }
            .map { "${it.getOrElse(1) { "" }}:${it.getOrElse(2) { "" }}" }

    /** `store`/`store sources`: the state line, then a row per store. [cfg] is `GetConfig` as a map. */
    fun sourcesText(records: List<String>, cfg: Map<String, String>): List<String> {
        val on = cfg["store.enabled"] == "true"
        val chosen = cfg["store.sources"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        val out = ArrayList<String>()
        out += "App store: " + (if (on) "on" else "off") +
            " · stores: " + (chosen.joinToString(", ") { "$it (${title(it)})" }.ifEmpty { "none chosen" }) +
            " · update check: " + (if (cfg["store.check_updates"] == "true") "daily" else "off")
        val rows = records.map { it.split('\t') }
        val idWidth = rows.maxOfOrNull { it[0].length } ?: 0
        val titleWidth = rows.maxOfOrNull { it.getOrElse(1) { "" }.length } ?: 0
        rows.forEach { c ->
            out += "${if (c.getOrNull(2) == "yes") "✓" else " "} ${c[0].padEnd(idWidth)}  ${c.getOrElse(1) { "" }.padEnd(titleWidth)}  " +
                c.getOrElse(3) { "" }.replace(",", ", ")
        }
        if (!on || chosen.isEmpty()) {
            out += "Turn it on: stoandl daemon set store.sources core,rebble (or one of them), then " +
                "stoandl daemon set store.enabled true. Nothing is contacted until you search, open an app or install."
        }
        return out
    }

    /** `stoandl status`'s store line, or null to leave it out; [updates] is a `StoreUpdates(false)` reply. */
    fun statusLine(cfg: Map<String, String>, updates: String?, nowMs: Long): String? {
        if (!cfg.containsKey("store.enabled")) return null
        if (cfg["store.enabled"] != "true") return "Store: off"
        val chosen = cfg["store.sources"].orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (chosen.isEmpty()) return "Store: on, no store chosen (store.sources)"
        val names = chosen.joinToString(", ") { t -> StoreSourceId.of(t)?.let { StoreSources.of(it).shortTitle } ?: t }
        val known = updates?.takeIf { it.startsWith("ok:") }?.removePrefix("ok:")?.let { body ->
            val checked = body.substringBefore('\n').substringBefore('\t').toLongOrNull()
            val n = body.split('\n').drop(1).count { it.isNotEmpty() }
            " · updates: $n" + (checked?.let { " (checked ${ago(nowMs - it * 1000)})" }.orEmpty())
        }
        return "Store: on ($names)" + known.orEmpty()
    }

    /** `just now`, `5 min ago`, `3 h ago`, `2 days ago`. */
    fun ago(ms: Long): String {
        val min = ms / 60_000
        return when {
            min < 1 -> "just now"
            min < 60 -> "$min min ago"
            min < 48 * 60 -> "${min / 60} h ago"
            else -> "${min / (24 * 60)} days ago"
        }
    }
}
