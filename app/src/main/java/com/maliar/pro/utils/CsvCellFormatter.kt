package com.maliar.pro.utils

/**
 * Escapes user-controlled text for a CSV cell and prevents spreadsheet formula execution.
 *
 * Quoting alone is not sufficient: Excel and other spreadsheet apps may evaluate cells
 * beginning with =, +, - or @ even when the value is enclosed in quotes.
 */
internal object CsvCellFormatter {
    fun format(value: String): String {
        val safeValue = if (value.firstOrNull() in setOf('=', '+', '-', '@', '\t', '\r')) {
            "'$value"
        } else {
            value
        }
        return "\"\u0024{safeValue.replace("\"", "\"\"")}\""
    }
}
