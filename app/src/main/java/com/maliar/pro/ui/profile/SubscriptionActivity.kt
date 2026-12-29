package com.maliar.pro.ui.profile

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.maliar.pro.R
import com.maliar.pro.billing.BazaarBillingHelper
import com.maliar.pro.billing.MyketBillingHelper
import com.maliar.pro.billing.PurchaseResult
import com.maliar.pro.billing.StoreChannel
import com.maliar.pro.utils.SubscriptionManager
import kotlinx.coroutines.launch

/** Lets a user refresh, purchase, and recover their premium entitlement. */
class SubscriptionActivity : AppCompatActivity() {
    private var storeChannel = StoreChannel.DIRECT
    private var storeReady = false
    private var statusLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_subscription)
        SubscriptionManager.trackEvent(this, "premium_screen_view")

        storeChannel = SubscriptionManager.detectStoreChannel(this)
        connectToStoreIfNeeded()
        findViewById<android.view.View>(R.id.monthlyPlanButton).setOnClickListener {
            startCheckout(SubscriptionManager.Plan.MONTHLY)
        }
        findViewById<android.view.View>(R.id.yearlyPlanButton).setOnClickListener {
            startCheckout(SubscriptionManager.Plan.YEARLY)
        }
        findViewById<android.view.View>(R.id.startTrialButton).setOnClickListener { startTrial() }
        findViewById<android.view.View>(R.id.refreshStatusButton).setOnClickListener {
            refreshStatus(showToast = true)
        }
        refreshStatus(showToast = false)
    }

    private fun connectToStoreIfNeeded() {
        when (storeChannel) {
            StoreChannel.BAZAAR -> BazaarBillingHelper.connect(this, { storeReady = it }, ::verifyAndGrantStorePurchase)
            StoreChannel.MYKET -> MyketBillingHelper.connect(this, { storeReady = it }, ::verifyAndGrantStorePurchase)
            StoreChannel.DIRECT -> Unit
        }
    }

    override fun onDestroy() {
        when (storeChannel) {
            StoreChannel.BAZAAR -> BazaarBillingHelper.disconnect()
            StoreChannel.MYKET -> MyketBillingHelper.disconnect()
            StoreChannel.DIRECT -> Unit
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        refreshStatus(showToast = false)
    }

    private fun refreshStatus(showToast: Boolean) {
        val statusView = findViewById<TextView>(R.id.statusText)
        findViewById<android.view.View>(R.id.startTrialButton).isEnabled = false
        lifecycleScope.launch {
            statusLoaded = SubscriptionManager.refreshFromServer(this@SubscriptionActivity)
            renderStatus(statusView)
            if (showToast) Toast.makeText(this@SubscriptionActivity, "وضعیت اشتراک به‌روزرسانی شد", Toast.LENGTH_SHORT).show()
        }
    }

    private fun renderStatus(statusView: TextView) {
        val prefs = com.maliar.pro.utils.PreferencesManager(this)
        val trialButton = findViewById<android.view.View>(R.id.startTrialButton)
        val trialStatus = findViewById<TextView>(R.id.trialStatusText)
        val trialActive = prefs.getTrialUntil() > System.currentTimeMillis()
        val alreadyPremium = prefs.getPremiumUntil() > System.currentTimeMillis()
        val trialEligible = statusLoaded && !prefs.hasUsedTrial() && !trialActive && !alreadyPremium
        trialButton.visibility = if (trialEligible) android.view.View.VISIBLE else android.view.View.GONE
        trialButton.isEnabled = statusLoaded && !trialActive && !alreadyPremium
        trialStatus.text = when {
            !statusLoaded -> "برای بررسی شرایط دوره آزمایشی، اتصال اینترنت را برقرار و وضعیت را تازه‌سازی کنید."
            trialActive -> "دوره آزمایشی شما فعال است؛ تا پایان آن به امکانات پرمیوم دسترسی دارید."
            alreadyPremium -> "اشتراک پرمیوم شما فعال است."
            prefs.hasUsedTrial() -> "دوره آزمایشی قبلاً استفاده شده است. می‌توانید اشتراک ماهانه یا سالانه تهیه کنید."
            else -> "۷ روز استفاده رایگان از امکانات پرمیوم؛ بدون پرداخت در زمان شروع."
        }
        statusView.text = SubscriptionManager.premiumExpiryLabel(this)
            ?: if (SubscriptionManager.hasPersonalKey(this)) {
                "کلید هوش مصنوعی شخصی فعال است. هزینه مصرف API طبق تعرفه ارائه‌دهنده، بر عهده شماست."
            } else {
                "${SubscriptionManager.remainingFreeLifetime(this)} از ${SubscriptionManager.FREE_AI_LIFETIME_LIMIT} پیام اولیه رایگان باقی مانده است."
            }
    }

    private fun startTrial() {
        SubscriptionManager.trackEvent(this, "trial_start_attempt")
        val button = findViewById<android.view.View>(R.id.startTrialButton)
        button.isEnabled = false
        lifecycleScope.launch {
            val started = SubscriptionManager.startFreeTrial(this@SubscriptionActivity)
            statusLoaded = SubscriptionManager.refreshFromServer(this@SubscriptionActivity)
            SubscriptionManager.trackEvent(this@SubscriptionActivity, if (started) "trial_start_success" else "trial_start_failed")
            renderStatus(findViewById(R.id.statusText))
            Toast.makeText(
                this@SubscriptionActivity,
                if (started) "دوره آزمایشی ۷ روزه فعال شد" else "شروع دوره آزمایشی ممکن نشد؛ اتصال اینترنت را بررسی و وضعیت را تازه‌سازی کنید.",
                Toast.LENGTH_LONG
            ).show()
            button.isEnabled = true
        }
    }

    private fun startCheckout(plan: SubscriptionManager.Plan) {
        SubscriptionManager.trackEvent(this, if (plan == SubscriptionManager.Plan.MONTHLY) "purchase_monthly_click" else "purchase_yearly_click")
        when (storeChannel) {
            StoreChannel.DIRECT -> startDirectCheckout(plan)
            StoreChannel.BAZAAR, StoreChannel.MYKET -> startStoreCheckout(plan)
        }
    }

    private fun startStoreCheckout(plan: SubscriptionManager.Plan) {
        if (!storeReady) {
            Toast.makeText(this, "اتصال به فروشگاه برقرار نشده است. دوباره تلاش کنید.", Toast.LENGTH_LONG).show()
            return
        }
        val deviceId = com.maliar.pro.utils.PreferencesManager(this).getOrCreateDeviceId()
        val sku = when (plan) {
            SubscriptionManager.Plan.MONTHLY -> BazaarBillingHelper.SKU_MONTHLY
            SubscriptionManager.Plan.YEARLY -> BazaarBillingHelper.SKU_YEARLY
        }
        val onResult: (PurchaseResult) -> Unit = { result ->
            when (result) {
                is PurchaseResult.Success -> verifyAndGrantStorePurchase(result)
                is PurchaseResult.Cancelled -> Unit
                is PurchaseResult.Failed -> Toast.makeText(this, "خرید ناموفق بود: ${result.message}", Toast.LENGTH_LONG).show()
            }
        }
        when (storeChannel) {
            StoreChannel.BAZAAR -> BazaarBillingHelper.purchase(this, sku, deviceId, onResult)
            StoreChannel.MYKET -> MyketBillingHelper.purchase(this, sku, deviceId, onResult)
            StoreChannel.DIRECT -> Unit
        }
    }

    /** Server verification comes before consumption, so an interrupted purchase survives. */
    private fun verifyAndGrantStorePurchase(result: PurchaseResult.Success) {
        val plan = when (result.sku) {
            BazaarBillingHelper.SKU_MONTHLY -> SubscriptionManager.Plan.MONTHLY
            BazaarBillingHelper.SKU_YEARLY -> SubscriptionManager.Plan.YEARLY
            else -> {
                Toast.makeText(this, "شناسه محصول خریداری‌شده ناشناخته است؛ لطفاً با پشتیبانی تماس بگیرید.", Toast.LENGTH_LONG).show()
                return
            }
        }
        lifecycleScope.launch {
            val verified = SubscriptionManager.verifyStorePurchase(this@SubscriptionActivity, storeChannel, plan, result.purchaseToken)
            if (verified) {
                statusLoaded = true
                SubscriptionManager.trackEvent(this@SubscriptionActivity, "purchase_verified")
                when (storeChannel) {
                    StoreChannel.BAZAAR -> BazaarBillingHelper.consume(result.purchaseToken) { }
                    StoreChannel.MYKET -> MyketBillingHelper.consume(result.purchaseToken) { }
                    StoreChannel.DIRECT -> Unit
                }
            }
            renderStatus(findViewById(R.id.statusText))
            Toast.makeText(
                this@SubscriptionActivity,
                if (verified) "پرداخت با موفقیت تایید شد" else "تایید پرداخت ناموفق بود؛ خرید برای بررسی دوباره نگه داشته شد",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun startDirectCheckout(plan: SubscriptionManager.Plan) {
        lifecycleScope.launch {
            val paymentUrl = SubscriptionManager.requestPayment(this@SubscriptionActivity, plan)
            if (paymentUrl != null) {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(paymentUrl)))
            } else {
                Toast.makeText(this@SubscriptionActivity, "اتصال به درگاه پرداخت برقرار نشد.", Toast.LENGTH_LONG).show()
            }
        }
    }
}