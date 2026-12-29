package com.maliar.pro.utils

import android.content.Context
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.net.Uri
import android.text.Layout
import android.text.StaticLayout
import android.text.TextDirectionHeuristics
import android.text.TextPaint
import java.util.Locale

/** Creates a Persian RTL invoice/pro-forma PDF without writing or changing accounting records. */
object CustomerInvoicePdfExporter {
    data class InvoiceData(
        val documentTitle: String,
        val documentNumber: String,
        val customerName: String,
        val customerPhone: String,
        val itemName: String,
        val quantity: Double,
        val unitPrice: Double,
        val discount: Double,
        val total: Double,
        val date: String,
        val note: String = ""
    )

    fun write(context: Context, uri: Uri, data: InvoiceData) {
        val document = PdfDocument()
        try {
            val width = 595
            val height = 842
            val margin = 42f
            val textWidth = width - margin.toInt() * 2
            val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = android.graphics.Color.BLACK
                textSize = 15f
                typeface = Typeface.create("sans-serif", Typeface.NORMAL)
            }
            val content = buildString {
                appendLine(data.documentTitle)
                appendLine("شماره سند: ${data.documentNumber}")
                appendLine("تاریخ: ${data.date}")
                appendLine("نام مشتری: ${data.customerName}")
                if (data.customerPhone.isNotBlank()) appendLine("شماره تماس: ${data.customerPhone}")
                appendLine("")
                appendLine("شرح کالا/خدمت: ${data.itemName}")
                appendLine("تعداد: ${formatNumber(data.quantity)}")
                appendLine("قیمت واحد: ${formatMoney(data.unitPrice)} تومان")
                appendLine("مبلغ قبل از تخفیف: ${formatMoney(data.unitPrice * data.quantity)} تومان")
                appendLine("تخفیف: ${formatMoney(data.discount)} تومان")
                appendLine("مبلغ نهایی: ${formatMoney(data.total)} تومان")
                appendLine("")
                appendLine("توضیحات: ${data.note.ifBlank { "—" }}")
                appendLine("")
                appendLine(if (data.documentTitle.contains("پیش")) "این سند پیش‌فاکتور است و ثبت مالی یا دریافت وجه محسوب نمی‌شود." else "این فاکتور بر اساس فروش ثبت‌شده در مالیار تهیه شده است.")
                appendLine("")
                appendLine("امضا و مهر فروشنده: ........................................")
            }
            val layout = StaticLayout.Builder.obtain(content, 0, content.length, paint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setTextDirection(TextDirectionHeuristics.RTL)
                .setIncludePad(true)
                .setLineSpacing(8f, 1.15f)
                .build()
            val pageContentHeight = height - 100
            val pageCount = ((layout.height + pageContentHeight - 1) / pageContentHeight).coerceAtLeast(1)
            repeat(pageCount) { pageIndex ->
                val page = document.startPage(PdfDocument.PageInfo.Builder(width, height, pageIndex + 1).create())
                val canvas = page.canvas
                canvas.save()
                canvas.translate(margin, 42f)
                canvas.clipRect(0f, (pageIndex * pageContentHeight).toFloat(), textWidth.toFloat(), ((pageIndex + 1) * pageContentHeight).toFloat())
                canvas.translate(0f, -(pageIndex * pageContentHeight).toFloat())
                layout.draw(canvas)
                canvas.restore()
                paint.textSize = 10f
                paint.textAlign = Paint.Align.CENTER
                canvas.drawText("مالیار پرو · صفحه ${pageIndex + 1} از $pageCount", width / 2f, height - 24f, paint)
                document.finishPage(page)
            }
            context.contentResolver.openOutputStream(uri)?.use { output -> document.writeTo(output) }
                ?: error("امکان نوشتن فایل PDF وجود ندارد.")
        } finally {
            document.close()
        }
    }

    private fun formatMoney(value: Double): String =
        String.format(Locale.US, "%,.0f", value)

    private fun formatNumber(value: Double): String =
        if (value % 1.0 == 0.0) String.format(Locale.US, "%,.0f", value)
        else String.format(Locale.US, "%,.2f", value)
}
