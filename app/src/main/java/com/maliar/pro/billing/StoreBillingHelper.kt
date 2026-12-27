package com.maliar.pro.billing

import android.app.Activity
import ir.myket.billingclient.IabHelper
import ir.myket.billingclient.util.IabResult
import ir.myket.billingclient.util.Inventory
import ir.myket.billingclient.util.Purchase

/**
 * Shared implementation used by the Bazaar and Myket flavors. Products remain owned
 * until the backend verifies their token; only then are they consumed. This prevents a
 * paid but interrupted purchase from being lost before premium access is granted.
 */
internal class StoreBillingHelper(private val publicKey: () -> String) {
    private var helper: IabHelper? = null
    private val purchasesByToken = mutableMapOf<String, Purchase>()
    private var operationInProgress = false

    fun connect(
        activity: Activity,
        onReady: (Boolean) -> Unit,
        onPendingPurchase: (PurchaseResult.Success) -> Unit
    ) {
        // Activity recreation or a repeated connection must not leak the old service.
        disconnect()
        val key = publicKey()
        if (key.isBlank()) {
            onReady(false)
            return
        }
        val instance = IabHelper(activity, key)
        helper = instance
        try {
            instance.startSetup { result: IabResult ->
                if (!result.isSuccess) {
                    onReady(false)
                    return@startSetup
                }
                onReady(true)
                recoverPendingPurchases(onPendingPurchase)
            }
        } catch (exception: Exception) {
            helper = null
            instance.dispose()
            onReady(false)
        }
    }

    fun disconnect() {
        helper?.dispose()
        helper = null
        purchasesByToken.clear()
        operationInProgress = false
    }

    fun purchase(activity: Activity, sku: String, payload: String, onResult: (PurchaseResult) -> Unit) {
        val current = helper
        if (current == null) {
            onResult(PurchaseResult.Failed("اتصال به فروشگاه برقرار نشده است"))
            return
        }
        if (operationInProgress) {
            onResult(PurchaseResult.Failed("عملیات قبلی فروشگاه هنوز کامل نشده است؛ چند لحظه بعد دوباره تلاش کنید"))
            return
        }
        operationInProgress = true
        try {
            current.launchPurchaseFlow(activity, sku, { result: IabResult, purchase: Purchase? ->
                operationInProgress = false
                when {
                    result.isFailure -> onResult(PurchaseResult.Failed(result.message ?: "خرید ناموفق بود"))
                    purchase == null -> onResult(PurchaseResult.Failed("پاسخ نامعتبر از فروشگاه"))
                    else -> {
                        purchasesByToken[purchase.token] = purchase
                        onResult(purchase.toResult())
                    }
                }
            }, payload)
        } catch (exception: Exception) {
            operationInProgress = false
            onResult(PurchaseResult.Failed("شروع عملیات خرید ممکن نشد؛ لطفاً دوباره تلاش کنید"))
        }
    }

    fun consume(purchaseToken: String, onResult: (Boolean) -> Unit) {
        val current = helper ?: run {
            onResult(false)
            return
        }
        if (operationInProgress) {
            onResult(false)
            return
        }
        val cached = purchasesByToken[purchaseToken]
        if (cached != null) {
            consumePurchase(current, cached, onResult)
            return
        }
        operationInProgress = true
        try {
            current.queryInventoryAsync(true, listOf(BazaarBillingHelper.SKU_MONTHLY, BazaarBillingHelper.SKU_YEARLY)) {
                    result: IabResult, inventory: Inventory? ->
                operationInProgress = false
                val purchase = if (result.isSuccess && inventory != null) {
                    listOf(BazaarBillingHelper.SKU_MONTHLY, BazaarBillingHelper.SKU_YEARLY)
                        .mapNotNull { inventory.getPurchase(it) }
                        .firstOrNull { it.token == purchaseToken }
                } else null
                if (purchase == null) onResult(false) else consumePurchase(current, purchase, onResult)
            }
        } catch (exception: Exception) {
            operationInProgress = false
            onResult(false)
        }
    }

    private fun recoverPendingPurchases(onPendingPurchase: (PurchaseResult.Success) -> Unit) {
        val current = helper ?: return
        if (operationInProgress) return
        operationInProgress = true
        try {
            current.queryInventoryAsync(true, listOf(BazaarBillingHelper.SKU_MONTHLY, BazaarBillingHelper.SKU_YEARLY)) {
                    result: IabResult, inventory: Inventory? ->
                operationInProgress = false
                if (result.isFailure || inventory == null) return@queryInventoryAsync
                listOf(BazaarBillingHelper.SKU_MONTHLY, BazaarBillingHelper.SKU_YEARLY).forEach { sku ->
                    inventory.getPurchase(sku)?.let { purchase ->
                        purchasesByToken[purchase.token] = purchase
                        onPendingPurchase(purchase.toResult())
                    }
                }
            }
        } catch (exception: Exception) {
            operationInProgress = false
        }
    }

    private fun consumePurchase(current: IabHelper, purchase: Purchase, onResult: (Boolean) -> Unit) {
        if (operationInProgress) {
            onResult(false)
            return
        }
        operationInProgress = true
        try {
            current.consumeAsync(purchase) { _, result ->
                operationInProgress = false
                if (result.isSuccess) purchasesByToken.remove(purchase.token)
                onResult(result.isSuccess)
            }
        } catch (exception: Exception) {
            operationInProgress = false
            onResult(false)
        }
    }

    private fun Purchase.toResult() = PurchaseResult.Success(sku = sku, purchaseToken = token, orderId = orderId)
}
