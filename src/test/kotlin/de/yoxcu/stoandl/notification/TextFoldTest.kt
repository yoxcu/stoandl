package de.yoxcu.stoandl.notification

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

/** Styled Latin as plain letters, by PebbleOS's own table (`text_resources.c`, fw `ec240e08a`): a watch below
 *  4.44 draws boxes for it, and a fold that went further (NFKC) would rewrite symbols the watch can draw. */
class TextFoldTest {
    @Test
    fun `styled letters and digits fold to plain ones`() {
        assertEquals("bold", foldStyledLatin("𝐛𝐨𝐥𝐝"))
        assertEquals("script", foldStyledLatin("𝓈𝒸𝓇𝒾𝓅𝓉"))
        assertEquals("h", foldStyledLatin("ℎ"))
        assertEquals("A", foldStyledLatin("Ａ"))
        assertEquals("9", foldStyledLatin("𝟗"))
        assertEquals("Å", foldStyledLatin("\u212B"))
        assertEquals("K", foldStyledLatin("\u212A"))
        assertEquals("Hello World 2026", foldStyledLatin("𝐇𝐞𝐥𝐥𝐨 𝕎𝕠𝕣𝕝𝕕 𝟚𝟘𝟚𝟞"))
        assertEquals("Ab0", foldStyledLatin("Ａｂ０"))
    }

    @Test
    fun `the firmware test's vectors`() {
        // tests/fw/applib/test_text_resources.c, styled_latin_draws_plain_glyph (its fullwidth '!' and '~' are
        // the punctuation kept on purpose, below).
        val vectors = mapOf(
            0x1d400 to 'A', 0x1d41a to 'a', 0x1d670 to 'A', 0x1d689 to 'Z', 0x1d68a to 'a', 0x1d6a3 to 'z',
            0x1d7ce to '0', 0x1d7ff to '9', 0x212c to 'B', 0x212b to 'Å', 0x210e to 'h', 0xff21 to 'A',
        )
        for ((cp, plain) in vectors) assertEquals(plain.code, plainLatin(cp), "U+%X".format(cp))
    }

    @Test
    fun `symbols, punctuation and other scripts stay`() {
        for (s in listOf("™", "№", "℃", "，", "？", "！", "～", "𝚨𝛂", "😀", "ü", "中", "plain ASCII", "")) {
            assertEquals(s, foldStyledLatin(s), s)
        }
        val untouched = "Grüße aus Köln"
        assertSame(untouched, foldStyledLatin(untouched))
    }
}
