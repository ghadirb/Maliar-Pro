package com.maliar.pro.utils

/**
 * Escapes user-controlled text for a CSV cell and prevents spreadsheet formula execution.
 *
 * Quoting alone is not sufficient: spreadsheet apps may evaluate cells beginning with
 * =, +, - or @ even when the value is enclosed in quotes.
 */
internal object CsvCellFormatter {
    fun format(value: String): String {
        val firstMeaningful = value.dropWhile { it == ' ' || it == '\t' || it == '\r' || it == '\n' }
            .firstOrNull()
        val safeValue = if (firstMeaningful in setOf('=', '+', '-', '@')) "'" + value else value
        return "\"" + safeValue.replace("\"", "\"\"") + "\""
    }
}
