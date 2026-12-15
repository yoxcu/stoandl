package de.yoxcu.stoandl.notification

/**
 * Styled Latin letters and digits as plain ones: what PebbleOS 4.44 and later draw by themselves when a font
 * lacks the styled glyph (`prv_plain_latin_codepoint`, `text_resources.c`, fw `ec240e08a`), done on the host so a
 * Time Steel on 4.4.3 or a Core watch below 4.44 shows "bold" for 𝐛𝐨𝐥𝐝 instead of boxes. The firmware's own
 * mapping, not NFKC, which would also turn ™ into "TM" and № into "No":
 *
 * - Mathematical Alphanumeric Symbols U+1D400–U+1D6A3, 13 styles of A–Z then a–z, by `(cp - 0x1D400) % 52`
 *   (the reserved holes in that block, whose letters live in Letterlike Symbols, fold the same way);
 * - their digits U+1D7CE–U+1D7FF, five styles of 0–9, by `% 10`;
 * - the Letterlike Symbols that are styled Latin letters ([LETTERLIKE_LATIN]: ℂ, ℎ, ℝ, the Kelvin sign K, the
 *   Ångström sign Å, …);
 * - fullwidth A–Z, a–z and 0–9 (U+FF21–FF3A, U+FF41–FF5A, U+FF10–FF19). Unlike the firmware, which draws every
 *   fullwidth ASCII form plainly only when no font has it, the fullwidth punctuation stays: Chinese and Japanese
 *   text uses it, and their language packs have the glyphs.
 *
 * Everything else, Greek math letters included, is left as it is.
 */
fun foldStyledLatin(text: String): String {
    if (text.none { it.isSurrogate() || it.code in 0x2100..0x2149 || it.code in 0xFF10..0xFF5A }) return text
    val out = StringBuilder(text.length)
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        out.appendCodePoint(plainLatin(cp))
        i += Character.charCount(cp)
    }
    return out.toString()
}

/** The plain form of one styled Latin code point, or [cp] itself. */
internal fun plainLatin(cp: Int): Int = when (cp) {
    in 0x1D400..0x1D6A3 -> ((cp - 0x1D400) % 52).let { if (it < 26) 'A'.code + it else 'a'.code + it - 26 }
    in 0x1D7CE..0x1D7FF -> '0'.code + (cp - 0x1D7CE) % 10
    in 0xFF21..0xFF3A -> 'A'.code + cp - 0xFF21
    in 0xFF41..0xFF5A -> 'a'.code + cp - 0xFF41
    in 0xFF10..0xFF19 -> '0'.code + cp - 0xFF10
    in 0x2100 until 0x2100 + LETTERLIKE_LATIN.length ->
        LETTERLIKE_LATIN[cp - 0x2100].takeIf { it != '\u0000' }?.code ?: cp
    else -> cp
}

/** The firmware's `s_letterlike_latin`: U+2100 + index → its plain letter, NUL where the symbol isn't a styled
 *  letter (℃, №, ™, ℗ and the rest stay). */
private val LETTERLIKE_LATIN: String = CharArray(0x4A).also { t ->
    mapOf(
        0x02 to 'C', 0x0a to 'g', 0x0b to 'H', 0x0c to 'H', 0x0d to 'H', 0x0e to 'h', 0x10 to 'I',
        0x11 to 'I', 0x12 to 'L', 0x13 to 'l', 0x15 to 'N', 0x19 to 'P', 0x1a to 'Q', 0x1b to 'R',
        0x1c to 'R', 0x1d to 'R', 0x24 to 'Z', 0x28 to 'Z', 0x2a to 'K', 0x2b to 'Å', 0x2c to 'B',
        0x2d to 'C', 0x2f to 'e', 0x30 to 'E', 0x31 to 'F', 0x33 to 'M', 0x34 to 'o', 0x39 to 'i',
        0x45 to 'D', 0x46 to 'd', 0x47 to 'e', 0x48 to 'i', 0x49 to 'j',
    ).forEach { (i, c) -> t[i] = c }
}.concatToString()
