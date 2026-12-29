package com.maliar.pro.ui.profile

import android.app.AlertDialog
import android.app.NotificationManager
import android.Manifest
import android.content.pm.PackageManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.navigation.fragment.findNavController
import com.maliar.pro.R
import com.maliar.pro.databinding.FragmentSettingsBinding
import com.maliar.pro.ui.sms.BankSmsImportActivity
import com.maliar.pro.utils.AutoBackupWorker
import com.maliar.pro.utils.BackupManager
import com.maliar.pro.utils.FinancialInsightWorker
import com.maliar.pro.utils.PreferencesManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class SettingsFragment : Fragment() {

    private lateinit var binding: FragmentSettingsBinding
    private val prefs by lazy { PreferencesManager(requireContext()) }

    // Must be registered before the fragment reaches CREATED - a property initializer
    // (runs during construction) is early enough, an onViewCreated call would not be.
    private val backupLauncher = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) performBackup(uri)
    }
    private val restoreLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) confirmAndRestore(uri)
    }

    private val bankSmsPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!isAdded) return@registerForActivityResult
        requireContext().getSharedPreferences("bank_sms_import", Context.MODE_PRIVATE)
            .edit().putBoolean("enabled", granted).apply()
        renderBankSmsSettings()
        Toast.makeText(
            requireContext(),
            if (granted) "اجازه بررسی پیامک بانکی فعال شد؛ خواندن فقط با درخواست شما انجام می‌شود."
            else "مجوز پیامک داده نشد؛ قابلیت غیرفعال باقی ماند.",
            Toast.LENGTH_LONG
        ).show()
    }

    private var renderingBankSmsSwitch = false

    /** Result callback for [deviceCredentialLauncher]; see MainActivity's identical field
     *  for why this legacy KeyguardManager path exists alongside the BiometricManager one. */
    private var onDeviceCredentialResult: ((Boolean) -> Unit)? = null
    private val deviceCredentialLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        val success = result.resultCode == android.app.Activity.RESULT_OK
        onDeviceCredentialResult?.invoke(success)
        onDeviceCredentialResult = null
    }
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        binding = FragmentSettingsBinding.inflate(inflater, container, false)
        return binding.root
    }

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        setupSubscriptionSetting()
        setupNotificationSettings()
        setupBackgroundServiceSetting()
        setupBackupSettings()
        setupBiometricLock()
        setupMarketRates()
        setupBankSmsSettings()

        binding.supportCard.setOnClickListener {
            findNavController().navigate(R.id.action_profileFragment_to_supportFragment)
        }

        setupThemeModeToggle()
    }

    private fun setupThemeModeToggle() {
        val currentMode = prefs.getThemeMode()
        val buttonId = when (currentMode) {
            PreferencesManager.ThemeMode.SYSTEM -> R.id.themeModeSystemButton
            PreferencesManager.ThemeMode.LIGHT -> R.id.themeModeLightButton
            PreferencesManager.ThemeMode.DARK -> R.id.themeModeDarkButton
        }
        binding.themeModeToggle.check(buttonId)
        binding.themeModeToggle.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (!isChecked) return@addOnButtonCheckedListener
            val mode = when (checkedId) {
                R.id.themeModeLightButton -> PreferencesManager.ThemeMode.LIGHT
                R.id.themeModeDarkButton -> PreferencesManager.ThemeMode.DARK
                else -> PreferencesManager.ThemeMode.SYSTEM
            }
            prefs.setThemeMode(mode)
        }
    }

    private fun setupMarketRates() {
        binding.marketRatesEndpointInput.setText(prefs.getMarketRatesEndpoint())
        binding.marketRatesTokenInput.setText(prefs.getMarketRatesToken())

        fun runFetch(persistCustomEndpoint: Boolean) {
            if (persistCustomEndpoint) {
                val endpoint = binding.marketRatesEndpointInput.text.toString().trim()
                if (endpoint.isNotEmpty() && !endpoint.startsWith("https://")) {
                    binding.marketRatesStatusText.text = "فقط آدرس HTTPS معتبر وارد کنید."
                    return
                }
                prefs.setMarketRatesEndpoint(endpoint)
                prefs.setMarketRatesToken(binding.marketRatesTokenInput.text.toString())
            }
            binding.fetchMarketRatesButton.isEnabled = false
            binding.marketRatesStatusText.text = "در حال دریافت نرخ..."
            viewLifecycleOwner.lifecycleScope.launch {
                val rates = withContext(Dispatchers.IO) {
                    com.maliar.pro.utils.MarketRateClient(requireContext()).fetch()
                }
                if (!isAdded) return@launch
                binding.fetchMarketRatesButton.isEnabled = true
                binding.marketRatesStatusText.text = if (rates == null) {
                    "دریافت نرخ ممکن نشد؛ کش قبلی هم در دسترس نیست."
                } else {
                    "طلا: ${rates.gold ?: "-"} | دلار: ${rates.currency ?: "-"} | سکه امامی: ${rates.coinEmami ?: "-"}"
                }
            }
        }

        binding.fetchMarketRatesButton.setOnClickListener { runFetch(persistCustomEndpoint = true) }
        // Show the automatically-fetched (or cached) rate as soon as the screen opens, so
        // the user can see it's already working with no address entered.
        runFetch(persistCustomEndpoint = false)

        val currentThreshold = prefs.getMarketSwingThresholdPercent()
        binding.marketSwingThresholdSlider.value = currentThreshold.coerceIn(2f, 10f)
        binding.marketSwingThresholdLabel.text = "${currentThreshold.toInt()}٪"
        binding.marketSwingThresholdSlider.addOnChangeListener { _, value, _ ->
            prefs.setMarketSwingThresholdPercent(value)
            binding.marketSwingThresholdLabel.text = "${value.toInt()}٪"
        }
    }

    private fun setupBiometricLock() {
        binding.biometricLockSwitch.isChecked = prefs.isBiometricLockEnabled()
        binding.biometricLockSwitch.setOnCheckedChangeListener { _, enabled ->
            if (!enabled) {
                prefs.setBiometricLockEnabled(false)
                return@setOnCheckedChangeListener
            }
            // Try fingerprint first, then fall back to the phone's own PIN/pattern/password
            // if that fails for any reason - see MainActivity.authenticateAppIfNeeded() for
            // why (a broken vendor fingerprint HAL/binder reporting "available" but then
            // failing is a known issue on cheap/unofficial devices, e.g. a G-Plus P10
            // running Android 10).
            tryBiometricAuth(
                authenticators = BiometricManager.Authenticators.BIOMETRIC_WEAK,
                subtitle = "برای تأیید، اثر انگشت خود را وارد کنید",
                onSuccess = { prefs.setBiometricLockEnabled(true) },
                onUnavailable = { fallBackToDeviceCredential() }
            )
        }
    }

    /** Second-line fallback: the phone's own lock-screen confirmation, launched directly
     *  via [android.app.KeyguardManager] rather than through BiometricManager/
     *  BiometricPrompt. Needed because on at least one reported device (a G-Plus P10 on
     *  Android 10), *both* BIOMETRIC_WEAK and a BiometricPrompt-based DEVICE_CREDENTIAL
     *  check reported unavailable even with a working fingerprint and an active pattern
     *  lock - pointing at a broken/incomplete BiometricManager implementation on that
     *  firmware rather than the device actually lacking a secure lock screen.
     *  KeyguardManager.createConfirmDeviceCredentialIntent() is a much older (API 21+)
     *  OS-level API that hands off straight to the system's own lock-screen confirmation
     *  UI, bypassing BiometricManager entirely. */
    private fun fallBackToDeviceCredential() {
        val keyguardManager = requireContext().getSystemService(Context.KEYGUARD_SERVICE) as? android.app.KeyguardManager
        val intent = try {
            if (keyguardManager?.isDeviceSecure == true) {
                keyguardManager.createConfirmDeviceCredentialIntent("فعال‌سازی قفل مالیار", "قفل صفحه گوشی را تأیید کنید")
            } else null
        } catch (e: RuntimeException) {
            null
        }
        if (intent == null) {
            binding.biometricLockSwitch.isChecked = false
            Toast.makeText(
                requireContext(),
                "نه اثر انگشت و نه قفل صفحه‌ای روی این دستگاه در دسترس نیست، پس قفل مالیار را نمی‌توان فعال کرد.",
                Toast.LENGTH_LONG
            ).show()
            return
        }
        onDeviceCredentialResult = { success ->
            if (success) {
                prefs.setBiometricLockEnabled(true)
            } else {
                binding.biometricLockSwitch.isChecked = false
            }
        }
        try {
            deviceCredentialLauncher.launch(intent)
        } catch (e: RuntimeException) {
            onDeviceCredentialResult = null
            binding.biometricLockSwitch.isChecked = false
            Toast.makeText(requireContext(), "قفل صفحه‌ای این دستگاه در دسترس نیست.", Toast.LENGTH_LONG).show()
        }
    }

    /** One authenticate attempt with one [authenticators] value (see the equivalent helper
     *  in MainActivity for why authenticators are never combined here). Falls through to
     *  [onUnavailable] - not a crash - for a broken/absent authenticator so the caller can
     *  chain to the next one. */
    private fun tryBiometricAuth(
        authenticators: Int,
        subtitle: String,
        onSuccess: () -> Unit,
        onUnavailable: () -> Unit
    ) {
        try {
            val availability = BiometricManager.from(requireContext()).canAuthenticate(authenticators)
            if (availability != BiometricManager.BIOMETRIC_SUCCESS) {
                onUnavailable()
                return
            }
            val executor = ContextCompat.getMainExecutor(requireContext())
            BiometricPrompt(this, executor, object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSuccess()
                }
                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    binding.biometricLockSwitch.isChecked = false
                }
            }).authenticate(
                BiometricPrompt.PromptInfo.Builder()
                    .setTitle("فعال‌سازی قفل مالیار")
                    .setSubtitle(subtitle)
                    .setAllowedAuthenticators(authenticators)
                    .build()
            )
        } catch (_: RuntimeException) {
            onUnavailable()
        }
    }

    override fun onResume() {
        super.onResume()
        // Coming back from SubscriptionActivity after a payment - reflect the new status
        // right away instead of showing the stale one from before the person left.
        renderSubscriptionStatus()
        if (this::binding.isInitialized) renderBankSmsSettings()
    }

    private fun setupBankSmsSettings() {
        renderBankSmsSettings()
        binding.bankSmsPermissionSwitch.setOnCheckedChangeListener { _, enabled ->
            if (renderingBankSmsSwitch) return@setOnCheckedChangeListener
            val smsPrefs = requireContext().getSharedPreferences("bank_sms_import", Context.MODE_PRIVATE)
            if (!enabled) {
                smsPrefs.edit().putBoolean("enabled", false).apply()
                renderBankSmsSettings()
                return@setOnCheckedChangeListener
            }

            val permissionGranted = ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED
            if (permissionGranted) {
                smsPrefs.edit().putBoolean("enabled", true).apply()
                renderBankSmsSettings()
                return@setOnCheckedChangeListener
            }

            // Do not leave the switch looking enabled while the Android permission dialog
            // is pending. The feature becomes active only after an affirmative OS response.
            renderBankSmsSettings()
            AlertDialog.Builder(requireContext())
                .setTitle("فعال‌سازی بررسی پیامک بانکی")
                .setMessage(
                    "برای شناسایی واریزها و برداشت‌ها، مالیار به مجوز خواندن پیامک نیاز دارد. " +
                        "این مجوز فقط برای بررسی‌ای استفاده می‌شود که خودتان آغاز می‌کنید؛ " +
                        "پیامک‌ها در پس‌زمینه خوانده یا به اینترنت ارسال نمی‌شوند."
                )
                .setNegativeButton("فعلاً نه", null)
                .setPositiveButton("درخواست مجوز") { _, _ ->
                    bankSmsPermissionLauncher.launch(Manifest.permission.READ_SMS)
                }
                .show()
        }

        binding.bankSmsPermissionSettingsButton.setOnClickListener {
            val intent = Intent(
                android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                Uri.parse("package:${requireContext().packageName}")
            )
            startActivity(intent)
        }

        binding.bankSmsImportButton.setOnClickListener {
            val enabled = requireContext()
                .getSharedPreferences("bank_sms_import", Context.MODE_PRIVATE)
                .getBoolean("enabled", false)
            val granted = ContextCompat.checkSelfPermission(
                requireContext(), Manifest.permission.READ_SMS
            ) == PackageManager.PERMISSION_GRANTED
            if (!enabled || !granted) {
                Toast.makeText(
                    requireContext(),
                    "ابتدا گزینه اجازه بررسی پیامک بانکی را فعال کنید.",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnClickListener
            }
            startActivity(Intent(requireContext(), BankSmsImportActivity::class.java))
        }
    }

    private fun renderBankSmsSettings() {
        if (!isAdded || !this::binding.isInitialized) return
        val context = requireContext()
        val permissionGranted = ContextCompat.checkSelfPermission(
            context, Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        val smsPrefs = context.getSharedPreferences("bank_sms_import", Context.MODE_PRIVATE)
        val enabled = smsPrefs.getBoolean("enabled", false) && permissionGranted
        if (!permissionGranted && smsPrefs.getBoolean("enabled", false)) {
            smsPrefs.edit().putBoolean("enabled", false).apply()
        }

        renderingBankSmsSwitch = true
        binding.bankSmsPermissionSwitch.isChecked = enabled
        renderingBankSmsSwitch = false
        binding.bankSmsPermissionStatus.text = when {
            enabled ->
                "فعال است و مجوز اندروید داده شده؛ خواندن پیامک فقط پس از لمس دکمه بررسی انجام می‌شود."
            permissionGranted ->
                "قابلیت در مالیار خاموش است. مجوز اندروید هنوز وجود دارد؛ برای لغو کامل، از مدیریت مجوز گوشی استفاده کنید."
            else ->
                "غیرفعال است و هنوز مجوز خواندن پیامک داده نشده است."
        }
        binding.bankSmsImportButton.isEnabled = enabled
    }

    private fun setupSubscriptionSetting() {
        renderSubscriptionStatus()
        binding.manageSubscriptionButton.setOnClickListener {
            startActivity(Intent(requireContext(), com.maliar.pro.ui.profile.SubscriptionActivity::class.java))
        }
    }

    private fun renderSubscriptionStatus() {
        val context = requireContext()
        val premiumLabel = com.maliar.pro.utils.SubscriptionManager.premiumExpiryLabel(context)
        binding.subscriptionStatusText.text = when {
            premiumLabel != null -> premiumLabel
            com.maliar.pro.utils.SubscriptionManager.hasPersonalKey(context) ->
                "شما از کلید هوش مصنوعی شخصی خودتان استفاده می‌کنید - بدون محدودیت."
            else -> {
                val remaining = com.maliar.pro.utils.SubscriptionManager.remainingFreeLifetime(context)
                "$remaining از ${com.maliar.pro.utils.SubscriptionManager.FREE_AI_LIFETIME_LIMIT} پیام رایگان اولیه باقی مانده"
            }
        }
    }

    /** This is intentionally opt-in: no automatic start on app launch or device boot. */
    private fun setupBackgroundServiceSetting() {
        binding.backgroundServiceSwitch.isChecked = prefs.isBackgroundServiceEnabled()
        binding.backgroundServiceSwitch.setOnCheckedChangeListener { _, enabled ->
            prefs.setBackgroundServiceEnabled(enabled)
            if (enabled) {
                com.maliar.pro.services.MaliarBackgroundService.start(requireContext())
                Toast.makeText(requireContext(), "حالت پایداری یادآوری فعال شد", Toast.LENGTH_SHORT).show()
            } else {
                com.maliar.pro.services.MaliarBackgroundService.stop(requireContext())
                Toast.makeText(requireContext(), "حالت پایداری یادآوری غیرفعال شد", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun setupNotificationSettings() {
        // Only two real states now: reminders fire completely silently, or with the full
        // action notification (انجام شد / تعویق / تماس). The old "ساده" middle option never
        // matched what people expected from a notification "type" and was removed - anyone
        // with it saved from before just lands on the "با نوتیفیکیشن" option below.
        val notificationMode = prefs.getNotificationMode()
        when (notificationMode) {
            "none" -> binding.noneNotification.isChecked = true
            else -> binding.actionNotification.isChecked = true
        }

        binding.notificationModeGroup.setOnCheckedChangeListener { _, checkedId ->
            val mode = when (checkedId) {
                binding.noneNotification.id -> "none"
                else -> "action"
            }
            prefs.setNotificationMode(mode)

            if (mode == "none") {
                // The point of this mode is that it takes effect immediately, not just for
                // the next reminder - so any reminder notification already on screen right
                // now is cleared too. Only the reminder channel is touched, so the always-on
                // background-service notification (a separate feature) is left alone.
                val notificationManager = requireContext()
                    .getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                    notificationManager.activeNotifications
                        .filter { it.notification.channelId == com.maliar.pro.MaliarProApplication.REMINDER_CHANNEL_ID }
                        .forEach { notificationManager.cancel(it.id) }
                }
                Toast.makeText(requireContext(), "نوتیفیکیشن‌های یادآوری غیرفعال و پاک شدند", Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(requireContext(), "نوتیفیکیشن یادآوری فعال شد", Toast.LENGTH_SHORT).show()
            }
        }
    }

    /**
     * Backup uses Storage Access Framework (ACTION_CREATE_DOCUMENT / ACTION_OPEN_DOCUMENT)
     * instead of a hand-built Google Drive integration - the system picker that opens
     * already lets the person choose "Google Drive" (or any other cloud app / plain device
     * storage) as the target on its own, with no OAuth setup needed here at all.
     */
    private fun setupBackupSettings() {
        binding.backupNowButton.setOnClickListener {
            val fileName = "maliar-pro-backup-${SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())}.zip"
            backupLauncher.launch(fileName)
        }
        binding.restoreButton.setOnClickListener {
            restoreLauncher.launch(arrayOf("application/zip", "application/octet-stream", "*/*"))
        }

        binding.autoBackupSwitch.isChecked = prefs.isAutoBackupEnabled()
        binding.autoBackupSwitch.setOnCheckedChangeListener { _, isChecked ->
            if (isChecked && prefs.getLastBackupUri() == null) {
                Toast.makeText(requireContext(), "اول یک‌بار «تهیه پشتیبان» را بزنید تا مقصد ذخیره شود", Toast.LENGTH_LONG).show()
                binding.autoBackupSwitch.isChecked = false
                return@setOnCheckedChangeListener
            }
            prefs.setAutoBackupEnabled(isChecked)
            if (isChecked) {
                AutoBackupWorker.schedule(requireContext())
                Toast.makeText(requireContext(), "پشتیبان‌گیری خودکار روزانه فعال شد", Toast.LENGTH_SHORT).show()
            } else {
                AutoBackupWorker.cancel(requireContext())
            }
        }

        binding.financialInsightsSwitch.isChecked = prefs.isFinancialInsightsEnabled()
        binding.financialInsightsSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setFinancialInsightsEnabled(isChecked)
            if (isChecked) {
                FinancialInsightWorker.schedule(requireContext(), runImmediately = true)
                Toast.makeText(requireContext(), "پیشنهادهای هوشمند مالی فعال شد", Toast.LENGTH_SHORT).show()
            } else {
                FinancialInsightWorker.cancel(requireContext())
            }
        }
        setupInsightSubToggles()

        setupAutoDueReminders()
        setupFinancialPeriodStartDay()
        setupQuietHours()
    }

    /** Wires the eight independent insight-type switches to their own preference flags -
     *  each is a plain on/off with no extra logic, since [FinancialInsightWorker] already
     *  re-checks every flag on its own each run. */
    private fun setupInsightSubToggles() {
        binding.insightPeriodicPaymentSwitch.isChecked = prefs.isInsightPeriodicPaymentEnabled()
        binding.insightPeriodicPaymentSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightPeriodicPaymentEnabled(isChecked)
        }

        binding.insightInstallmentSwitch.isChecked = prefs.isInsightInstallmentEnabled()
        binding.insightInstallmentSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightInstallmentEnabled(isChecked)
        }

        binding.insightDebtSwitch.isChecked = prefs.isInsightDebtEnabled()
        binding.insightDebtSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightDebtEnabled(isChecked)
        }

        binding.insightBudgetSwitch.isChecked = prefs.isInsightBudgetEnabled()
        binding.insightBudgetSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightBudgetEnabled(isChecked)
        }

        binding.insightGoalSwitch.isChecked = prefs.isInsightGoalEnabled()
        binding.insightGoalSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightGoalEnabled(isChecked)
        }

        binding.insightCategorySwingSwitch.isChecked = prefs.isInsightCategorySwingEnabled()
        binding.insightCategorySwingSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightCategorySwingEnabled(isChecked)
        }

        binding.insightMarketSwitch.isChecked = prefs.isInsightMarketEnabled()
        binding.insightMarketSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightMarketEnabled(isChecked)
        }

        binding.insightSavingsSwitch.isChecked = prefs.isInsightSavingsEnabled()
        binding.insightSavingsSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightSavingsEnabled(isChecked)
        }

        binding.insightProjectionSwitch.isChecked = prefs.isInsightProjectionEnabled()
        binding.insightProjectionSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setInsightProjectionEnabled(isChecked)
        }
    }

    private fun setupAutoDueReminders() {
        binding.autoDueRemindersSwitch.isChecked = prefs.isAutoDueRemindersEnabled()
        binding.autoDueReminderDaysInput.setText(prefs.getAutoDueReminderDaysBefore().toString())

        binding.autoDueRemindersSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setAutoDueRemindersEnabled(isChecked)
            if (isChecked) {
                com.maliar.pro.utils.DueDateReminderWorker.schedule(requireContext())
                Toast.makeText(requireContext(), "یادآوری خودکار سررسیدها فعال شد", Toast.LENGTH_SHORT).show()
            } else {
                com.maliar.pro.utils.DueDateReminderWorker.cancel(requireContext())
            }
        }

        binding.autoDueReminderDaysInput.setOnFocusChangeListener { _, hasFocus ->
            if (hasFocus) return@setOnFocusChangeListener
            val days = binding.autoDueReminderDaysInput.text.toString().toIntOrNull()
            if (days != null) {
                prefs.setAutoDueReminderDaysBefore(days)
            } else {
                binding.autoDueReminderDaysInput.setText(prefs.getAutoDueReminderDaysBefore().toString())
            }
        }
    }

    private fun setupFinancialPeriodStartDay() {
        binding.financialPeriodStartDayInput.setText(prefs.getFinancialPeriodStartDay().toString())
        binding.savePeriodStartDayButton.setOnClickListener {
            val day = binding.financialPeriodStartDayInput.text.toString().toIntOrNull()
            if (day == null || day !in 1..31) {
                Toast.makeText(requireContext(), "روز باید بین ۱ تا ۳۱ باشد", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            prefs.setFinancialPeriodStartDay(day)
            val message = if (day == 1) {
                "دوره مالی از اول هر ماه شمسی محاسبه می‌شود"
            } else {
                "دوره مالی از روز $day هر ماه شمسی محاسبه می‌شود"
            }
            Toast.makeText(requireContext(), message, Toast.LENGTH_LONG).show()
        }
    }

    private fun setupQuietHours() {
        fun formatMinutes(minutes: Int): String = String.format("%02d:%02d", minutes / 60, minutes % 60)

        binding.quietHoursSwitch.isChecked = prefs.isQuietHoursEnabled()
        binding.quietHoursStartButton.text = "از ${formatMinutes(prefs.getQuietHoursStartMinutes())}"
        binding.quietHoursEndButton.text = "تا ${formatMinutes(prefs.getQuietHoursEndMinutes())}"

        binding.quietHoursSwitch.setOnCheckedChangeListener { _, isChecked ->
            prefs.setQuietHoursEnabled(isChecked)
        }

        binding.quietHoursStartButton.setOnClickListener {
            val current = prefs.getQuietHoursStartMinutes()
            com.maliar.pro.ui.common.MaliarTimePickerDialog.show(requireContext(), current / 60, current % 60) { hour, minute ->
                val newStart = hour * 60 + minute
                prefs.setQuietHoursRange(newStart, prefs.getQuietHoursEndMinutes())
                binding.quietHoursStartButton.text = "از ${formatMinutes(newStart)}"
            }
        }

        binding.quietHoursEndButton.setOnClickListener {
            val current = prefs.getQuietHoursEndMinutes()
            com.maliar.pro.ui.common.MaliarTimePickerDialog.show(requireContext(), current / 60, current % 60) { hour, minute ->
                val newEnd = hour * 60 + minute
                prefs.setQuietHoursRange(prefs.getQuietHoursStartMinutes(), newEnd)
                binding.quietHoursEndButton.text = "تا ${formatMinutes(newEnd)}"
            }
        }
    }

    private fun performBackup(uri: Uri) {
        // A picked document Uri only grants temporary access by default - persisting it is
        // what lets the daily auto-backup worker reuse it later without asking again.
        try {
            requireContext().contentResolver.takePersistableUriPermission(
                uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            )
        } catch (e: Exception) { /* some providers don't support persisting - backup itself still works now */ }

        setBackupStatus("⏳ در حال تهیه پشتیبان…")
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { BackupManager.backupToUri(requireContext(), uri) }
            if (ok) {
                prefs.setLastBackupUri(uri.toString())
                setBackupStatus("✅ پشتیبان با موفقیت ذخیره شد.")
            } else {
                setBackupStatus("❌ تهیه پشتیبان با خطا مواجه شد.")
            }
        }
    }

    private fun confirmAndRestore(uri: Uri) {
        AlertDialog.Builder(requireContext())
            .setTitle("بازیابی اطلاعات")
            .setMessage("با این کار تمام اطلاعات فعلی برنامه (حسابداری، یادآوری‌ها، مخاطبین) با اطلاعات داخل این فایل پشتیبان جایگزین می‌شود و برنامه بسته می‌شود. ادامه می‌دهید؟")
            .setPositiveButton("بله، بازیابی کن") { _, _ -> performRestore(uri) }
            .setNegativeButton("لغو", null)
            .show()
    }

    private fun performRestore(uri: Uri) {
        setBackupStatus("⏳ در حال بازیابی…")
        viewLifecycleOwner.lifecycleScope.launch {
            val ok = withContext(Dispatchers.IO) { BackupManager.restoreFromUri(requireContext(), uri) }
            if (ok) {
                // The live Room connection was closed as part of the restore - continuing
                // to use it (or reopening it) in this same process risks reading a half-
                // swapped database, so the app must fully restart before anything touches
                // it again.
                AlertDialog.Builder(requireContext())
                    .setTitle("بازیابی انجام شد")
                    .setMessage("اطلاعات با موفقیت بازیابی شد. برای دیدن تغییرات، برنامه الان بسته می‌شود - دوباره آن را باز کنید.")
                    .setCancelable(false)
                    .setPositiveButton("باشه") { _, _ ->
                        android.os.Process.killProcess(android.os.Process.myPid())
                    }
                    .show()
            } else {
                setBackupStatus("❌ بازیابی ناموفق بود. فایل انتخاب‌شده معتبر نیست.")
            }
        }
    }

    private fun setBackupStatus(text: String) {
        binding.backupStatusText.visibility = View.VISIBLE
        binding.backupStatusText.text = text
    }
}
