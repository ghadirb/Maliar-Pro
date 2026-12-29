package com.maliar.pro.ui.sms

import android.Manifest
import android.content.pm.PackageManager
import android.database.Cursor
import android.os.Bundle
import android.provider.Telephony
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.google.android.material.card.MaterialCardView
import com.maliar.pro.sms.BankSmsParser
import com.maliar.pro.sms.ParsedBankSms
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Experimental, user-initiated SMS import preview. No receiver, worker, database write,
 * network call, or background polling is used in this prototype.
 */
class BankSmsImportActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private lateinit var status: TextView

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) readAndPreview() else {
            status.text = "مجوز خواندن پیامک داده نشد. هیچ پیامکی خوانده نشده است."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "آزمایش پیامک بانکی"
        buildScreen()
    }

    private fun buildScreen() {
        val scroll = ScrollView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(24))
            layoutDirection = View.LAYOUT_DIRECTION_RTL
        }
        scroll.addView(content)
        setContentView(scroll)

        val heading = TextView(this).apply {
            text = "پیش‌نمایش تشخیص پیامک بانکی"
            textSize = 20f
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        content.addView(heading)

        val privacy = TextView(this).apply {
            text = "این نسخه آزمایشی فقط پس از لمس دکمه و تأیید مجوز، پیامک‌های صندوق ورودی را روی همین گوشی بررسی می‌کند. متن پیامک‌ها ذخیره یا به اینترنت ارسال نمی‌شود. هیچ تراکنشی خودکار در حسابداری ثبت نخواهد شد."
            textSize = 14f
            setPadding(0, dp(10), 0, dp(14))
        }
        content.addView(privacy)

        val scan = Button(this).apply {
            text = "بررسی پیامک‌های بانکی"
            setOnClickListener { requestAndScan() }
        }
        content.addView(scan)

        status = TextView(this).apply {
            text = "برای شروع، دکمه بالا را بزنید."
            textSize = 14f
            setPadding(0, dp(14), 0, dp(10))
        }
        content.addView(status)
    }

    private fun requestAndScan() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            readAndPreview()
            return
        }
        AlertDialog.Builder(this)
            .setTitle("اجازه خواندن پیامک‌ها")
            .setMessage("برای پیدا کردن تراکنش‌های بانکی، اندروید مجوز خواندن پیامک‌ها را درخواست می‌کند. دسترسی فقط هنگام فشردن دکمه بررسی استفاده می‌شود؛ پیامک‌ها به سرور ارسال نمی‌شوند و در برنامه ذخیره نمی‌شوند.")
            .setNegativeButton("انصراف", null)
            .setPositiveButton("ادامه") { _, _ ->
                permissionLauncher.launch(Manifest.permission.READ_SMS)
            }
            .show()
    }

    private fun readAndPreview() {
        status.text = "در حال بررسی محلی پیامک‌ها..."
        content.removeViews(4, (content.childCount - 4).coerceAtLeast(0))
        val cutoff = System.currentTimeMillis() - 90L * 24L * 60L * 60L * 1000L
        val matches = mutableListOf<ParsedBankSms>()
        try {
            val projection = arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE)
            val cursor: Cursor? = contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                projection,
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(cutoff.toString()),
                "${Telephony.Sms.DATE} DESC"
            )
            cursor?.use {
                val addressIndex = it.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIndex = it.getColumnIndex(Telephony.Sms.BODY)
                val dateIndex = it.getColumnIndex(Telephony.Sms.DATE)
                while (it.moveToNext()) {
                    val parsed = BankSmsParser.parse(
                        it.getString(addressIndex),
                        it.getString(bodyIndex),
                        it.getLong(dateIndex)
                    )
                    if (parsed != null) matches += parsed
                }
            }
        } catch (_: SecurityException) {
            status.text = "دسترسی خواندن پیامک‌ها در دسترس نیست."
            return
        } catch (_: RuntimeException) {
            status.text = "خواندن پیامک‌ها در این گوشی ممکن نشد."
            return
        }

        status.text = "تعداد تراکنش‌های احتمالی شناسایی‌شده در ۹۰ روز اخیر: ${matches.size}\nاین موارد فقط پیش‌نمایش هستند و هنوز در حسابداری ثبت نشده‌اند."
        if (matches.isEmpty()) {
            addResultText("پیامک بانکی قابل تشخیصی پیدا نشد. ممکن است قالب پیامک بانک شما هنوز پشتیبانی نشود.")
            return
        }
        matches.sortedByDescending { it.timestamp }.forEach { addTransactionCard(it) }
    }

    private fun addTransactionCard(item: ParsedBankSms) {
        val isIncome = item.direction == ParsedBankSms.Direction.INCOME
        val card = MaterialCardView(this).apply {
            radius = dp(14).toFloat()
            cardElevation = dp(2).toFloat()
            setContentPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val text = TextView(this).apply {
            gravity = Gravity.RIGHT
            textSize = 14f
            val direction = if (isIncome) "واریز احتمالی" else "برداشت/خرید احتمالی"
            val amount = NumberFormat.getNumberInstance(Locale("fa", "IR")).format(item.amount)
            val date = SimpleDateFormat("yyyy/MM/dd  HH:mm", Locale("fa", "IR")).format(Date(item.timestamp))
            text = "$direction\nمبلغ: $amount\nفرستنده: ${item.sender.ifBlank { "نامشخص" }}\nتاریخ: $date"
        }
        card.addView(text)
        content.addView(card)
    }

    private fun addResultText(value: String) {
        content.addView(TextView(this).apply {
            text = value
            textSize = 14f
            setPadding(0, dp(12), 0, dp(12))
        })
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
}
