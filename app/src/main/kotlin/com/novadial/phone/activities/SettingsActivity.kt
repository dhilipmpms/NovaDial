package com.novadial.phone.activities

import android.widget.Toast
import android.graphics.Color
import androidx.core.content.ContextCompat
import com.novadial.phone.BuildConfig
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.view.Menu
import androidx.activity.result.contract.ActivityResultContracts
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import org.fossify.commons.dialogs.ChangeDateTimeFormatDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.canUseFullScreenIntent
import org.fossify.commons.extensions.openFullScreenIntentSettings
import org.fossify.commons.helpers.*
import com.novadial.phone.models.Events
import org.fossify.commons.helpers.TAB_CALL_HISTORY
import org.fossify.commons.helpers.TAB_CONTACTS
import org.fossify.commons.helpers.TAB_FAVORITES
import org.fossify.commons.helpers.TAB_LAST_USED
import org.fossify.commons.helpers.isNougatPlus
import org.fossify.commons.helpers.isQPlus
import org.fossify.commons.helpers.isTiramisuPlus
import org.fossify.commons.models.RadioItem
import com.novadial.phone.R
import com.novadial.phone.databinding.ActivitySettingsBinding
import com.novadial.phone.dialogs.ExportCallHistoryDialog
import com.novadial.phone.dialogs.ManageVisibleTabsDialog
import com.novadial.phone.extensions.*
import com.novadial.phone.helpers.AccountUtils
import com.novadial.phone.helpers.FrequentContactsShortcutHelper
import com.novadial.phone.helpers.ContactsCache
import com.novadial.phone.helpers.RecentsHelper
import com.novadial.phone.helpers.RingtoneVolumeHelper
import com.novadial.phone.models.RecentCall
import java.util.Locale
import kotlin.system.exitProcess
import org.fossify.commons.dialogs.ConfirmationDialog

class SettingsActivity : SimpleActivity() {
    companion object {
        private const val CALL_HISTORY_FILE_TYPE = "application/json"
        private val IMPORT_CALL_HISTORY_FILE_TYPES = buildList {
            add("application/json")
            if (!isQPlus()) {
                // Workaround for https://github.com/FossifyOrg/Messages/issues/88
                add("application/octet-stream")
            }
        }
        private const val PICK_IMPORT_CONTACTS_INTENT = 3
        private const val PICK_EXPORT_CONTACTS_INTENT = 4

        // Fossify's CustomizationActivity closes itself when "Main color" is tapped if the package
        // isn't org.fossify.* and appRunCount exceeds this value (issue #80)
        private const val CUSTOMIZATION_MAX_RUN_COUNT = 50
    }

    private var appRunCountBeforeCustomization: Int? = null

    private val binding by viewBinding(ActivitySettingsBinding::inflate)
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
        explicitNulls = false
    }
    private val getContent =
        registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
            if (uri != null) {
                toast(R.string.importing)
                importCallHistory(uri)
            }
        }

    private val saveDocument = registerForActivityResult(ActivityResultContracts.CreateDocument(CALL_HISTORY_FILE_TYPE)) { uri ->
        if (uri != null) {
            toast(R.string.exporting)
            RecentsHelper(this).getRecentCalls(queryLimit = Int.MAX_VALUE) { recents ->
                exportCallHistory(recents, uri)
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        setupOptionsMenu()
        refreshMenuItems()

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(settingsNestedScrollview))
            setupMaterialScrollListener(binding.settingsNestedScrollview, binding.settingsAppbar)
        }
    }

    override fun onResume() {
        super.onResume()
        restoreAppRunCountAfterCustomization()
        ensureValidAppIconColor()
        setupTopAppBar(binding.settingsAppbar, NavigationIcon.Arrow)

        setupCustomizeColors()
        setupNovaAppearance()
        setupUseEnglish()
        setupLanguage()
        setupDefaultDialer()
        setupFullScreenCalls()
        setupManageBlockedNumbers()
        setupCallRecordings()
        setupManageSpeedDial()
        setupChangeDateTimeFormat()
        setupFontSize()
        setupManageShownTabs()
        setupDefaultTab()
        setupOnContactClick()
        setupDialPadOpen()
        setupGroupSubsequentCalls()
        setupFrequentContactsShortcuts()
        setupStartNameWithSurname()
        setupCustomContactNameFormat()
        setupFormatPhoneNumbers()
        setupDefaultContactAccount()
        setupVibrateOnConnect()
        setupVibrateOnDisconnect()
        setupAvatarShape()
        setupColorfulAvatars()
        setupDialpadVibrations()
        setupDialpadNumbers()
        setupDialpadBeeps()
        setupShowCallConfirmation()
        setupDisableProximitySensor()
        setupShowAudioRouteButtons()
        setupShowFloatingCallButton()
        setupUseSystemCallNotification()
        setupDisableSwipeToAnswer()
        setupAlwaysShowFullscreen()
        setupMaxVolumeIncoming()
        setupCallsExport()
        setupCallsImport()
        setupExportContacts()
        setupImportContacts()
        updateTextColors(binding.settingsHolder)

        binding.apply {
            arrayOf(
                settingsColorCustomizationSectionLabel,
                settingsGeneralSettingsLabel,
                settingsStartupLabel,
                settingsCallsLabel,
                settingsAvatarSectionLabel,
                settingsDialpadSectionLabel,
                settingsMigrationSectionLabel
            ).forEach {
                it.setTextColor(getProperPrimaryColor())
            }
        }
    }

    private fun setupExportContacts() {
        binding.settingsExportContactsHolder.setOnClickListener {
            tryExportContacts()
        }
    }

    private fun setupImportContacts() {
        binding.settingsImportContactsHolder.setOnClickListener {
            tryImportContacts()
        }
    }

    private fun tryImportContacts() {
        if (isQPlus()) {
            Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "text/x-vcard"

                try {
                    startActivityForResult(this, PICK_IMPORT_CONTACTS_INTENT)
                } catch (e: android.content.ActivityNotFoundException) {
                    toast(org.fossify.commons.R.string.system_service_disabled, android.widget.Toast.LENGTH_LONG)
                } catch (e: Exception) {
                    showErrorToast(e)
                }
            }
        } else {
            handlePermission(PERMISSION_READ_STORAGE) {
                if (it) {
                    importContacts()
                }
            }
        }
    }

    private fun importContacts() {
        org.fossify.commons.dialogs.FilePickerDialog(this) {
            showImportContactsDialog(it) { refreshNeeded ->
                if (refreshNeeded) {
                    onContactsImportCompleted()
                }
            }
        }
    }

    private fun tryExportContacts() {
        if (isQPlus()) {
            com.novadial.phone.dialogs.ExportContactsDialog(this, config.lastExportPath, true) { file, ignoredContactSources ->
                this.ignoredExportContactSources = ignoredContactSources

                Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    type = "text/x-vcard"
                    putExtra(Intent.EXTRA_TITLE, file.name)
                    addCategory(Intent.CATEGORY_OPENABLE)

                    try {
                        startActivityForResult(this, PICK_EXPORT_CONTACTS_INTENT)
                    } catch (e: android.content.ActivityNotFoundException) {
                        toast(org.fossify.commons.R.string.no_app_found, android.widget.Toast.LENGTH_LONG)
                    } catch (e: Exception) {
                        showErrorToast(e)
                    }
                }
            }
        } else {
            handlePermission(PERMISSION_WRITE_STORAGE) {
                if (it) {
                    com.novadial.phone.dialogs.ExportContactsDialog(this, config.lastExportPath, false) { file, ignoredContactSources ->
                        getFileOutputStream(file.toFileDirItem(this), true) { outputStream ->
                            exportContactsTo(ignoredContactSources, outputStream)
                        }
                    }
                }
            }
        }
    }

    private fun exportContactsTo(ignoredContactSources: HashSet<String>, outputStream: java.io.OutputStream?) {
        org.fossify.commons.helpers.ContactsHelper(this).getContacts(getAll = true, ignoredContactSources = ignoredContactSources) { contacts ->
            if (contacts.isEmpty()) {
                toast(org.fossify.commons.R.string.no_entries_for_exporting)
            } else {
                com.novadial.phone.helpers.VcfExporter().exportContacts(
                    context = this,
                    outputStream = outputStream,
                    contacts = contacts,
                    showExportingToast = true
                ) { result ->
                    toast(
                        when (result) {
                            com.novadial.phone.helpers.VcfExporter.ExportResult.EXPORT_OK -> org.fossify.commons.R.string.exporting_successful
                            com.novadial.phone.helpers.VcfExporter.ExportResult.EXPORT_PARTIAL -> org.fossify.commons.R.string.exporting_some_entries_failed
                            else -> org.fossify.commons.R.string.exporting_failed
                        }
                    )
                }
            }
        }
    }

    private fun onContactsImportCompleted() {
        ContactsCache.invalidate()
        org.greenrobot.eventbus.EventBus.getDefault().post(Events.ContactsUpdated())
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        if (requestCode == PICK_IMPORT_CONTACTS_INTENT && resultCode == RESULT_OK && resultData?.data != null) {
            tryImportContactsFromFile(resultData.data!!) { refreshNeeded ->
                if (refreshNeeded) {
                    onContactsImportCompleted()
                }
            }
        } else if (requestCode == PICK_EXPORT_CONTACTS_INTENT && resultCode == RESULT_OK && resultData?.data != null) {
            try {
                val outputStream = contentResolver.openOutputStream(resultData.data!!)
                exportContactsTo(ignoredExportContactSources, outputStream)
            } catch (e: Exception) {
                showErrorToast(e)
            }
        }
    }

    private var ignoredExportContactSources = HashSet<String>()

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        updateMenuItemColors(menu)
        return super.onCreateOptionsMenu(menu)
    }

    private fun setupOptionsMenu() {
        binding.settingsToolbar.setOnMenuItemClickListener { menuItem ->
            when (menuItem.itemId) {
                R.id.calling_accounts -> launchAccountsConfiguration()
                else -> return@setOnMenuItemClickListener false
            }
            return@setOnMenuItemClickListener true
        }
    }

    private fun refreshMenuItems() {
        binding.settingsToolbar.menu.apply {
            findItem(R.id.calling_accounts).isVisible = canLaunchAccountsConfiguration()
        }
    }

    private fun setupCustomizeColors() {
        binding.settingsColorCustomizationHolder.setOnClickListener {
            capAppRunCountForCustomization()
            startCustomizationActivity()
        }
    }

    private fun capAppRunCountForCustomization() {
        val runCount = baseConfig.appRunCount
        if (runCount > CUSTOMIZATION_MAX_RUN_COUNT) {
            appRunCountBeforeCustomization = runCount
            baseConfig.appRunCount = CUSTOMIZATION_MAX_RUN_COUNT
        }
    }

    private fun restoreAppRunCountAfterCustomization() {
        appRunCountBeforeCustomization?.let {
            baseConfig.appRunCount = it
            appRunCountBeforeCustomization = null
        }
    }

    private fun migrateObsoleteThemesIfNeeded() {
        if (!config.isSystemThemeEnabled) {
            val darkRedPrimary = ContextCompat.getColor(this, org.fossify.commons.R.color.theme_dark_red_primary_color)
            val isDarkRed = config.primaryColor == darkRedPrimary
            val isCustom = config.customPrimaryColor != 0 || config.customBackgroundColor != 0
            if (!isDarkRed && !isCustom) {
                config.isSystemThemeEnabled = true
            }
        }
    }

    private fun setupNovaAppearance() {
        migrateObsoleteThemesIfNeeded()
        binding.apply {
            settingsDynamicColors.isChecked = config.novaDynamicColors
            settingsDynamicColorsHolder.setOnClickListener {
                settingsDynamicColors.toggle()
                config.novaDynamicColors = settingsDynamicColors.isChecked
                recreate()
            }

            settingsAmoledBlack.isChecked = config.novaAmoledBlack
            val toggleAmoled = {
                if (!config.novaAmoledBlack) {
                    ConfirmationDialog(
                        activity = this@SettingsActivity,
                        message = getString(R.string.amoled_notice),
                        positive = R.string.enable,
                        negative = org.fossify.commons.R.string.cancel
                    ) {
                        settingsAmoledBlack.isChecked = true
                        config.novaAmoledBlack = true
                        config.backgroundColor = Color.BLACK
                        recreate()
                    }
                } else {
                    settingsAmoledBlack.isChecked = false
                    config.novaAmoledBlack = false
                    config.backgroundColor = ContextCompat.getColor(this@SettingsActivity, org.fossify.commons.R.color.theme_dark_background_color)
                    recreate()
                }
            }

            settingsAmoledBlackHolder.setOnClickListener {
                toggleAmoled()
            }
            settingsAmoledBlack.setOnClickListener {
                settingsAmoledBlack.isChecked = config.novaAmoledBlack
                toggleAmoled()
            }
        }
    }

    private fun setupUseEnglish() {
        binding.apply {
            settingsUseEnglishHolder.beVisibleIf((config.wasUseEnglishToggled || Locale.getDefault().language != "en") && !isTiramisuPlus())
            settingsUseEnglish.isChecked = config.useEnglish
            settingsUseEnglishHolder.setOnClickListener {
                settingsUseEnglish.toggle()
                config.useEnglish = settingsUseEnglish.isChecked
                exitProcess(0)
            }
        }
    }

    private fun setupLanguage() {
        binding.apply {
            settingsLanguage.text = Locale.getDefault().displayLanguage
            settingsLanguageHolder.beVisibleIf(isTiramisuPlus())
            settingsLanguageHolder.setOnClickListener {
                launchChangeAppLanguageIntent()
            }
        }
    }

    private fun setupDefaultDialer() {
        binding.apply {
            if (isNovaDialDefaultDialer()) {
                settingsDefaultDialer.text = getString(R.string.default_phone_app_status_yes)
            } else {
                settingsDefaultDialer.text = getString(R.string.default_phone_app_status_no)
            }
            settingsDefaultDialerHolder.setOnClickListener {
                if (!isNovaDialDefaultDialer()) {
                    launchSetDefaultDialerIntentSafe()
                }
            }
        }
    }

    // Since Android 14 a dialer installed outside the Play Store must be allowed full-screen
    // notifications by hand. Without it an incoming call is only a heads-up that Android hides after
    // a few seconds, and nothing told the user why.
    private fun setupFullScreenCalls() {
        binding.apply {
            settingsFullScreenCallsHolder.beVisibleIf(Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
            val allowed = canUseFullScreenIntent()
            settingsFullScreenCalls.text = getString(
                if (allowed) R.string.full_screen_incoming_calls_on else R.string.full_screen_incoming_calls_off
            )
            settingsFullScreenCallsHolder.setOnClickListener {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    openFullScreenIntentSettings(BuildConfig.APPLICATION_ID)
                }
            }
        }
    }

    private fun setupCallRecordings() {
        binding.settingsCallRecordingSetupHolder.setOnClickListener {
            startActivity(Intent(this@SettingsActivity, CallRecordingSettingsActivity::class.java))
        }
    }

    private fun setupManageBlockedNumbers() {
        binding.apply {
            settingsManageBlockedNumbersLabel.text = getString(R.string.manage_blocked_numbers)
            settingsManageBlockedNumbersHolder.beVisibleIf(isNougatPlus())
            settingsManageBlockedNumbersHolder.setOnClickListener {
                Intent(this@SettingsActivity, ManageBlockedNumbersActivity::class.java).apply {
                    startActivity(this)
                }
            }
        }
    }

    private fun setupManageSpeedDial() {
        binding.settingsManageSpeedDialHolder.setOnClickListener {
            Intent(this, ManageSpeedDialActivity::class.java).apply {
                startActivity(this)
            }
        }
    }

    private fun setupChangeDateTimeFormat() {
        binding.settingsChangeDateTimeFormatHolder.setOnClickListener {
            ChangeDateTimeFormatDialog(this) {}
        }
    }

    private fun setupFontSize() {
        binding.settingsFontSize.text = getFontSizeText()
        binding.settingsFontSizeHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(FONT_SIZE_SMALL, getString(R.string.small)),
                RadioItem(FONT_SIZE_MEDIUM, getString(R.string.medium)),
                RadioItem(FONT_SIZE_LARGE, getString(R.string.large)),
                RadioItem(FONT_SIZE_EXTRA_LARGE, getString(R.string.extra_large))
            )

            RadioGroupDialog(this@SettingsActivity, items, config.fontSize) {
                config.fontSize = it as Int
                binding.settingsFontSize.text = getFontSizeText()
            }
        }
    }

    private fun setupManageShownTabs() {
        binding.settingsManageTabsHolder.setOnClickListener {
            ManageVisibleTabsDialog(this)
        }
    }

    private fun setupDefaultTab() {
        binding.settingsDefaultTab.text = getDefaultTabText()
        binding.settingsDefaultTabHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(TAB_CONTACTS, getString(R.string.contacts_tab)),
                RadioItem(TAB_FAVORITES, getString(R.string.favorites_tab)),
                RadioItem(TAB_CALL_HISTORY, getString(R.string.call_history_tab)),
                RadioItem(TAB_LAST_USED, getString(R.string.last_used_tab))
            )

            RadioGroupDialog(this@SettingsActivity, items, config.defaultTab) {
                config.defaultTab = it as Int
                binding.settingsDefaultTab.text = getDefaultTabText()
            }
        }
    }

    private fun getDefaultTabText() = getString(
        when (baseConfig.defaultTab) {
            TAB_CONTACTS -> R.string.contacts_tab
            TAB_FAVORITES -> R.string.favorites_tab
            TAB_CALL_HISTORY -> R.string.call_history_tab
            else -> R.string.last_used_tab
        }
    )

    private fun setupOnContactClick() {
        binding.settingsOnContactClick.text = getOnContactClickText()
        binding.settingsOnContactClickHolder.setOnClickListener {
            val items = arrayListOf(
                RadioItem(ON_CLICK_CALL_CONTACT, getString(org.fossify.commons.R.string.call_contact)),
                RadioItem(ON_CLICK_VIEW_CONTACT, getString(org.fossify.commons.R.string.view_contact))
            )

            RadioGroupDialog(this@SettingsActivity, items, config.onContactClick) {
                config.onContactClick = it as Int
                binding.settingsOnContactClick.text = getOnContactClickText()
            }
        }
    }

    private fun getOnContactClickText() = getString(
        when (config.onContactClick) {
            ON_CLICK_CALL_CONTACT -> org.fossify.commons.R.string.call_contact
            else -> org.fossify.commons.R.string.view_contact
        }
    )

    private fun setupDialPadOpen() {
        binding.apply {
            settingsOpenDialpadAtLaunch.isChecked = config.openDialPadAtLaunch
            settingsOpenDialpadAtLaunchHolder.setOnClickListener {
                settingsOpenDialpadAtLaunch.toggle()
                config.openDialPadAtLaunch = settingsOpenDialpadAtLaunch.isChecked
            }
        }
    }

    private fun setupGroupSubsequentCalls() {
        binding.apply {
            settingsGroupSubsequentCalls.isChecked = config.groupSubsequentCalls
            settingsGroupSubsequentCallsHolder.setOnClickListener {
                settingsGroupSubsequentCalls.toggle()
                config.groupSubsequentCalls = settingsGroupSubsequentCalls.isChecked
            }
        }
    }

    private fun setupFrequentContactsShortcuts() {
        binding.apply {
            settingsFrequentContactsShortcuts.isChecked = config.showFrequentContactsShortcuts
            settingsFrequentContactsShortcutsHolder.setOnClickListener {
                settingsFrequentContactsShortcuts.toggle()
                config.showFrequentContactsShortcuts = settingsFrequentContactsShortcuts.isChecked
                FrequentContactsShortcutHelper.refresh(this@SettingsActivity)
            }
        }
    }

    private fun setupStartNameWithSurname() {
        binding.apply {
            settingsStartNameWithSurname.isChecked = config.startNameWithSurname
            settingsStartNameWithSurnameHolder.setOnClickListener {
                settingsStartNameWithSurname.toggle()
                config.startNameWithSurname = settingsStartNameWithSurname.isChecked
                invalidateContactNameCaches()
            }
        }
    }

    private fun setupCustomContactNameFormat() {
        binding.apply {
            settingsCustomContactNameFormat.isChecked = config.useCustomContactNameFormat
            settingsContactNameFormatHolder.beVisibleIf(config.useCustomContactNameFormat)

            settingsCustomContactNameFormatHolder.setOnClickListener {
                settingsCustomContactNameFormat.toggle()
                val isChecked = settingsCustomContactNameFormat.isChecked
                config.useCustomContactNameFormat = isChecked
                settingsContactNameFormatHolder.beVisibleIf(isChecked)
                invalidateContactNameCaches()
            }

            settingsContactNameFormat.text = getContactNameFormatText()
            settingsContactNameFormatHolder.setOnClickListener {
                val items = arrayListOf(
                    RadioItem(FORMAT_FIRST_SURNAME, getString(R.string.format_first_surname)),
                    RadioItem(FORMAT_SURNAME_COMMA_FIRST, getString(R.string.format_surname_comma_first)),
                    RadioItem(FORMAT_SURNAME_FIRST, getString(R.string.format_surname_first)),
                    RadioItem(FORMAT_SURNAME_FIRST_MIDDLE, getString(R.string.format_surname_first_middle)),
                    RadioItem(FORMAT_FIRST_MIDDLE_SURNAME, getString(R.string.format_first_middle_surname))
                )

                RadioGroupDialog(this@SettingsActivity, items, config.customContactNameFormat) {
                    config.customContactNameFormat = it as Int
                    settingsContactNameFormat.text = getContactNameFormatText()
                    invalidateContactNameCaches()
                }
            }
        }
    }

    private fun getContactNameFormatText(): String {
        return getString(
            when (config.customContactNameFormat) {
                FORMAT_FIRST_SURNAME -> R.string.format_first_surname
                FORMAT_SURNAME_COMMA_FIRST -> R.string.format_surname_comma_first
                FORMAT_SURNAME_FIRST -> R.string.format_surname_first
                FORMAT_SURNAME_FIRST_MIDDLE -> R.string.format_surname_first_middle
                FORMAT_FIRST_MIDDLE_SURNAME -> R.string.format_first_middle_surname
                else -> R.string.format_first_surname
            }
        )
    }

    private fun invalidateContactNameCaches() {
        ContactsCache.invalidate()
        RecentsHelper(this).invalidateCache()
    }

    private fun setupFormatPhoneNumbers() {
        binding.settingsFormatPhoneNumbers.isChecked = config.formatPhoneNumbers
        binding.settingsFormatPhoneNumbersHolder.setOnClickListener {
            binding.settingsFormatPhoneNumbers.toggle()
            config.formatPhoneNumbers = binding.settingsFormatPhoneNumbers.isChecked
        }
    }

    private fun setupDefaultContactAccount() {
        // Label from the same lookup the contact editor uses, so the row shows the account new contacts start on.
        val currentAccounts = AccountUtils.getAvailableAccounts(this)
        binding.settingsDefaultContactAccount.text = currentAccounts[defaultContactAccountIndex(currentAccounts)].label
        binding.settingsDefaultContactAccountHolder.setOnClickListener {
            val accounts = AccountUtils.getAvailableAccounts(this)
            val items = ArrayList(accounts.mapIndexed { index, account -> RadioItem(index, account.label) })
            RadioGroupDialog(this@SettingsActivity, items, defaultContactAccountIndex(accounts)) {
                val selected = accounts[it as Int]
                config.defaultContactAccountName = selected.name
                config.defaultContactAccountType = selected.type
                binding.settingsDefaultContactAccount.text = selected.label
                if (AccountUtils.isLocalOrSim(selected)) {
                    AccountUtils.getSystemCloudDefaultAccount(this)?.let { cloud ->
                        toast(getString(R.string.local_save_blocked_by_cloud_default, cloud.name), Toast.LENGTH_LONG)
                    }
                }
            }
        }
    }

    private fun defaultContactAccountIndex(accounts: List<AccountUtils.ContactAccount>): Int {
        val cloudDefault = AccountUtils.getSystemCloudDefaultAccount(this)
        return AccountUtils.indexForNewContact(
            accounts,
            config.defaultContactAccountName,
            config.defaultContactAccountType,
            config.hasDefaultContactAccount,
            cloudDefault?.name,
            cloudDefault?.type
        )
    }

    private fun setupDialpadVibrations() {
        binding.apply {
            settingsDialpadVibration.isChecked = config.dialpadVibration
            settingsDialpadVibrationHolder.setOnClickListener {
                settingsDialpadVibration.toggle()
                config.dialpadVibration = settingsDialpadVibration.isChecked
            }
        }
    }

    private fun setupDialpadNumbers() {
        binding.apply {
            settingsHideDialpadNumbers.isChecked = config.hideDialpadNumbers
            settingsHideDialpadNumbersHolder.setOnClickListener {
                settingsHideDialpadNumbers.toggle()
                config.hideDialpadNumbers = settingsHideDialpadNumbers.isChecked
            }
        }
    }

    private fun setupDialpadBeeps() {
        binding.apply {
            settingsDialpadBeeps.isChecked = config.dialpadBeeps
            settingsDialpadBeepsHolder.setOnClickListener {
                settingsDialpadBeeps.toggle()
                config.dialpadBeeps = settingsDialpadBeeps.isChecked
            }
        }
    }

    private fun setupShowCallConfirmation() {
        binding.apply {
            settingsShowCallConfirmation.isChecked = config.showCallConfirmation
            settingsShowCallConfirmationHolder.setOnClickListener {
                settingsShowCallConfirmation.toggle()
                config.showCallConfirmation = settingsShowCallConfirmation.isChecked
            }
        }
    }

    private fun setupDisableProximitySensor() {
        binding.apply {
            settingsDisableProximitySensor.isChecked = config.disableProximitySensor
            settingsDisableProximitySensorHolder.setOnClickListener {
                settingsDisableProximitySensor.toggle()
                config.disableProximitySensor = settingsDisableProximitySensor.isChecked
            }
        }
    }

    private fun setupShowAudioRouteButtons() {
        binding.apply {
            settingsShowAudioRouteButtons.isChecked = config.showAudioRouteButtons
            settingsShowAudioRouteButtonsHolder.setOnClickListener {
                settingsShowAudioRouteButtons.toggle()
                config.showAudioRouteButtons = settingsShowAudioRouteButtons.isChecked
            }
        }
    }

    private fun setupShowFloatingCallButton() {
        binding.apply {
            settingsShowFloatingCallButton.isChecked = config.showFloatingCallButton
            settingsShowFloatingCallButtonHolder.setOnClickListener {
                settingsShowFloatingCallButton.toggle()
                config.showFloatingCallButton = settingsShowFloatingCallButton.isChecked
            }
        }
    }

    private fun setupUseSystemCallNotification() {
        binding.apply {
            settingsUseSystemCallNotificationHolder.beVisibleIf(isSPlus())
            settingsUseSystemCallNotification.isChecked = config.useSystemCallNotification
            settingsUseSystemCallNotificationHolder.setOnClickListener {
                settingsUseSystemCallNotification.toggle()
                config.useSystemCallNotification = settingsUseSystemCallNotification.isChecked
            }
        }
    }

    private fun setupDisableSwipeToAnswer() {
        binding.apply {
            settingsDisableSwipeToAnswer.isChecked = config.disableSwipeToAnswer
            settingsDisableSwipeToAnswerHolder.setOnClickListener {
                settingsDisableSwipeToAnswer.toggle()
                config.disableSwipeToAnswer = settingsDisableSwipeToAnswer.isChecked
            }
        }
    }

    private fun setupAlwaysShowFullscreen() {
        binding.apply {
            settingsAlwaysShowFullscreen.isChecked = config.alwaysShowFullscreen
            settingsAlwaysShowFullscreenHolder.setOnClickListener {
                settingsAlwaysShowFullscreen.toggle()
                config.alwaysShowFullscreen = settingsAlwaysShowFullscreen.isChecked
            }
        }
    }

    private fun setupMaxVolumeIncoming() {
        binding.apply {
            settingsMaxVolumeIncoming.isChecked = config.maxRingtoneVolumeIncoming
            settingsMaxVolumeIncomingHolder.setOnClickListener {
                settingsMaxVolumeIncoming.toggle()
                val isChecked = settingsMaxVolumeIncoming.isChecked
                config.maxRingtoneVolumeIncoming = isChecked
                if (!isChecked) {
                    RingtoneVolumeHelper.restoreVolume(this@SettingsActivity)
                }
            }
        }
    }

    private fun setupVibrateOnConnect() {
        binding.apply {
            settingsVibrateOnConnect.isChecked = config.vibrateOnConnect
            settingsVibrateOnConnectHolder.setOnClickListener {
                settingsVibrateOnConnect.toggle()
                config.vibrateOnConnect = settingsVibrateOnConnect.isChecked
            }
        }
    }

    private fun setupVibrateOnDisconnect() {
        binding.apply {
            settingsVibrateOnDisconnect.isChecked = config.vibrateOnDisconnect
            settingsVibrateOnDisconnectHolder.setOnClickListener {
                settingsVibrateOnDisconnect.toggle()
                config.vibrateOnDisconnect = settingsVibrateOnDisconnect.isChecked
            }
        }
    }

    private fun setupAvatarShape() {
        binding.apply {
            settingsAvatarShape.text = com.novadial.phone.helpers.AvatarShapeHelper.getShapeName(config.avatarShape)
            settingsAvatarShapeHolder.setOnClickListener {
                val items = arrayListOf(
                    RadioItem(0, "Squircle"),
                    RadioItem(1, "Circle"),
                    RadioItem(2, "Square"),
                    RadioItem(3, "Soft Cookie")
                )
                RadioGroupDialog(this@SettingsActivity, items, config.avatarShape) {
                    config.avatarShape = it as Int
                    settingsAvatarShape.text = com.novadial.phone.helpers.AvatarShapeHelper.getShapeName(config.avatarShape)
                }
            }
        }
    }

    private fun setupColorfulAvatars() {
        binding.apply {
            settingsColorfulAvatars.isChecked = config.colorfulAvatars
            settingsColorfulAvatarsHolder.setOnClickListener {
                settingsColorfulAvatars.toggle()
                config.colorfulAvatars = settingsColorfulAvatars.isChecked
            }
        }
    }

    private fun setupCallsExport() {
        binding.settingsExportCallsHolder.setOnClickListener {
            ExportCallHistoryDialog(this) { filename ->
                saveDocument.launch("$filename.json")
            }
        }
    }

    private fun setupCallsImport() {
        binding.settingsImportCallsHolder.setOnClickListener {
            getContent.launch(IMPORT_CALL_HISTORY_FILE_TYPES.toTypedArray())
        }
    }

    private fun importCallHistory(uri: Uri) {
        try {
            val jsonString = contentResolver.openInputStream(uri)!!.use { inputStream ->
                inputStream.bufferedReader().readText()
            }

            val objects = json.decodeFromString<List<RecentCall>>(jsonString)

            if (objects.isEmpty()) {
                toast(R.string.no_entries_for_importing)
                return
            }

            RecentsHelper(this).restoreRecentCalls(this, objects) {
                runOnUiThread {
                    toast(R.string.importing_successful)
                }
            }
        } catch (_: SerializationException) {
            toast(R.string.invalid_file_format)
        } catch (_: IllegalArgumentException) {
            toast(R.string.invalid_file_format)
        } catch (e: Exception) {
            showErrorToast(e)
        }
    }

    private fun exportCallHistory(recents: List<RecentCall>, uri: Uri) {
        if (recents.isEmpty()) {
            runOnUiThread {
                toast(R.string.no_entries_for_exporting)
            }
        } else {
            try {
                val outputStream = contentResolver.openOutputStream(uri)!!

                val jsonString = json.encodeToString(recents)
                outputStream.use {
                    it.write(jsonString.toByteArray())
                }
                runOnUiThread {
                    toast(R.string.exporting_successful)
                }
            } catch (e: Exception) {
                runOnUiThread {
                    showErrorToast(e)
                }
            }
        }
    }
}
