package com.maliar.pro.utils

import org.junit.Assert.assertEquals
import org.junit.Test

class CsvCellFormatterTest {

    @Test
    fun quotesAndEscapesEmbeddedQuotes() {
        assertEquals("\"سلام \"\"دوست من\"\"\"", CsvCellFormatter.format("سلام \"دوست من\""))
    }

    @Test
    fun prefixesSpreadsheetFormulaTriggers() {
        listOf("=1+1", "+SUM(A1:A2)", "-1+2", "@SUM(A1:A2)").forEach { value ->
            assertEquals("\"'" + value + "\"", CsvCellFormatter.format(value))
        }
    }

    @Test
    fun detectsFormulaAfterLeadingWhitespace() {
        assertEquals("\"'  =1+1\"", CsvCellFormatter.format("  =1+1"))
        assertEquals("\"'\t@SUM(A1)\"", CsvCellFormatter.format("\t@SUM(A1)"))
    }

    @Test
    fun leavesOrdinaryTextUnchanged() {
        assertEquals("\"عنوان فیلم\"", CsvCellFormatter.format("عنوان فیلم"))
        assertEquals("\"\"", CsvCellFormatter.format(""))
    }
}
