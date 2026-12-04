package dev.dsh.pocket

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MarkdownTest {
    @Test
    fun parsesAPipeTableWithAlignment() {
        val blocks = parseMarkdown("""
            | Name | Count | Note |
            | :--- | :---: | ---: |
            | a | 1 | left |
            | b | 2 | right |
        """.trimIndent())
        val table = blocks.single() as MarkdownBlock.Table
        assertEquals(listOf("Name", "Count", "Note"), table.headers)
        assertEquals(listOf(MarkdownAlign.LEFT, MarkdownAlign.CENTER, MarkdownAlign.RIGHT), table.alignments)
        assertEquals(2, table.rows.size)
        assertEquals(listOf("b", "2", "right"), table.rows[1])
    }

    @Test
    fun acceptsTablesWithoutOuterPipes() {
        val table = parseMarkdown("A | B\n--- | ---\n1 | 2").single() as MarkdownBlock.Table
        assertEquals(listOf("A", "B"), table.headers)
        assertEquals(listOf("1", "2"), table.rows.single())
    }

    @Test
    fun aPipeWithoutADividerStaysAParagraph() {
        val blocks = parseMarkdown("a | b\nnot a divider")
        assertTrue(blocks.single() is MarkdownBlock.Paragraph)
    }
}
