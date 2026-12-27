package com.novadial.phone.activities

import android.annotation.SuppressLint
import android.util.Log
import android.app.Activity
import android.app.role.RoleManager
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.provider.Settings
import android.telecom.TelecomManager
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.viewpager.widget.ViewPager
import com.google.android.material.snackbar.Snackbar
import me.grantland.widget.AutofitHelper
import org.fossify.commons.dialogs.ChangeViewTypeDialog
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.dialogs.PermissionRequiredDialog
import org.fossify.commons.dialogs.RadioGroupDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.*
import org.fossify.commons.models.FAQItem
import org.fossify.commons.models.RadioItem
import org.fossify.commons.models.contacts.Contact
import com.novadial.phone.BuildConfig
import com.novadial.phone.R
import com.novadial.phone.adapters.ViewPagerAdapter
import com.novadial.phone.databinding.ActivityMainBinding
import com.novadial.phone.dialogs.ChangeSortingDialog
import com.novadial.phone.dialogs.FilterContactSourcesDialog
import com.novadial.phone.extensions.clearMissedCalls
import com.novadial.phone.extensions.config
import com.novadial.phone.extensions.powerManager
import com.novadial.phone.extensions.ensureValidAppIconColor
import com.novadial.phone.extensions.handleFullScreenNotificationsPermission
import com.novadial.phone.extensions.launchCreateNewContactIntent
import com.novadial.phone.extensions.updateBottomTabHighlight
import com.novadial.phone.fragments.ContactsFragment
import com.novadial.phone.fragments.FavoritesFragment
import com.novadial.phone.fragments.MyViewPagerFragment
import com.novadial.phone.fragments.RecentsFragment
import com.novadial.phone.helpers.FrequentContactsShortcutHelper
import com.novadial.phone.helpers.OPEN_DIAL_PAD_AT_LAUNCH
import com.novadial.phone.helpers.ContactsCache
import com.novadial.phone.helpers.RecentsHelper
import com.novadial.phone.helpers.tabsList
import com.novadial.phone.helpers.CallLogWatcher
import com.novadial.phone.models.Events
import org.greenrobot.eventbus.EventBus
import org.greenrobot.eventbus.Subscribe
import org.greenrobot.eventbus.ThreadMode

class MainActivity : SimpleActivity() {
    override var isSearchBarEnabled = true

    companion object {
        var appStartTime = 0L
    }

    private val binding by viewBinding(ActivityMainBinding::inflate)

    private var werePermissionsHandled = false
    private var launchedDialer = false
    private var storedShowTabs = 0
    private var storedFontSize = 0
    private var storedStartNameWithSurname = false
    private var userLeftApp = false
    private var storedGroupSubsequentCalls = true
    // Replaced as a whole, never changed in place: contacts load on a background thread while the
    // Recents list reads this on the main thread, and emptying it mid-read crashed the app.
    @Volatile
    var cachedContacts: List<Contact> = emptyList()
        private set

    // Fires once every NovaDial screen (call screen and dialpad included) has been in the background ~0.7 s:
    // Home, app switches and other apps opened from here count, permission prompts don't.
    private val appBackgroundObserver = object : DefaultLifecycleObserver {
        override fun onStop(owner: LifecycleOwner) {
            // Turning the screen off also stops the app; that alone shouldn't change the tab.
            if (powerManager.isInteractive) {
                userLeftApp = true
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        appStartTime = System.currentTimeMillis()
        Log.d("StartupPerf", "[APP_START] Activity onCreate started at $appStartTime")
        super.onCreate(savedInstanceState)
        setContentView(binding.root)
        ensureValidAppIconColor()
        appLaunched(BuildConfig.APPLICATION_ID)
        setupOptionsMenu()
        refreshMenuItems()
        setupEdgeToEdge(padBottomImeAndSystem = listOf(binding.mainTabsHolder))

        CallLogWatcher.ensureRegistered(this)
        EventBus.getDefault().register(this)
        ProcessLifecycleOwner.get().lifecycle.addObserver(appBackgroundObserver)
        launchedDialer = savedInstanceState?.getBoolean(OPEN_DIAL_PAD_AT_LAUNCH) ?: false

        if (isNovaDialDefaultDialer()) {
            config.defaultDialerPromptDismissed = false
            checkContactPermissions()

            val needsOverlayPrompt = config.showFloatingCallButton && !config.wasOverlaySnackbarConfirmed
            if (needsOverlayPrompt && !Settings.canDrawOverlays(this)) {
                val snackbar = Snackbar.make(
                    binding.mainHolder,
                    R.string.allow_displaying_over_other_apps,
                    Snackbar.LENGTH_INDEFINITE
                ).setAction(R.string.ok) {
                    config.wasOverlaySnackbarConfirmed = true
                    startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
                }

                snackbar.setBackgroundTint(getProperBackgroundColor().darkenColor())
                snackbar.setTextColor(getProperTextColor())
                snackbar.setActionTextColor(getProperTextColor())
                snackbar.show()
            }

            handleFullScreenNotificationsPermission { granted ->
                if (!granted) {
                    toast(org.fossify.commons.R.string.notifications_disabled)
                }
            }
        } else {
            checkContactPermissions()
            if (!config.defaultDialerPromptDismissed) {
                showDefaultDialerDialog()
            }
        }

        if (isQPlus() && (config.blockUnknownNumbers || config.blockHiddenNumbers)) {
            setDefaultCallerIdApp()
        }

        setupTabs()
        Contact.sorting = config.sorting
    }

    override fun onResume() {
        super.onResume()
        Log.d("StartupPerf", "Activity startup time (onCreate to onResume): ${System.currentTimeMillis() - appStartTime}ms")
        if (storedShowTabs != config.showTabs) {
            config.lastUsedViewPagerPage = 0
            System.exit(0)
            return
        }

        updateMenuColors()
        val properPrimaryColor = getNovaAccentColor()
        val dialpadIcon = resources.getColoredDrawableWithColor(R.drawable.ic_dialpad_vector, properPrimaryColor.getContrastColor())
        binding.mainDialpadButton.setImageDrawable(dialpadIcon)

        val addContactIcon = resources.getColoredDrawableWithColor(R.drawable.ic_person_add_vector, properPrimaryColor.getContrastColor())
        binding.mainAddContactButton.setImageDrawable(addContactIcon)


        updateTextColors(binding.mainHolder)
        binding.mainHolder.setBackgroundColor(getNovaBackgroundColor())
        setupTabColors()

        getAllFragments().forEach {
            it?.setupColors(getProperTextColor(), getProperPrimaryColor(), getProperPrimaryColor())
        }

        val configStartNameWithSurname = config.startNameWithSurname
        if (storedStartNameWithSurname != configStartNameWithSurname) {
            getContactsFragment()?.startNameWithSurnameChanged(configStartNameWithSurname)
            getFavoritesFragment()?.startNameWithSurnameChanged(configStartNameWithSurname)
            storedStartNameWithSurname = config.startNameWithSurname
        }

        // Settings' "Group subsequent calls" switch changes how Recents lists calls.
        if (storedGroupSubsequentCalls != config.groupSubsequentCalls) {
            storedGroupSubsequentCalls = config.groupSubsequentCalls
            getRecentsFragment()?.refreshItems(invalidate = true)
        }

        if (!binding.mainMenu.isSearchOpen) {
            refreshItems(true)
        }

        val configFontSize = config.fontSize
        if (storedFontSize != configFontSize) {
            getAllFragments().forEach {
                it?.fontSizeChanged()
            }
        }

        // The activity survives Home and app switches, so apply "Tab to open at app start" on the way back too.
        // For "Last used tab" getDefaultTab() returns the page saved in onPause, so nothing moves.
        if (userLeftApp) {
            userLeftApp = false
            binding.mainTabsHolder.getTabAt(getDefaultTab())?.select()
        }

        checkShortcuts()
        clearMissedCallsIfRecentsShown()
    }

    // The missed-call notification reaches a running MainActivity here; it always shows Call History.
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == Intent.ACTION_VIEW && config.showTabs and TAB_CALL_HISTORY > 0) {
            userLeftApp = false
            binding.mainTabsHolder.getTabAt(getTabIndexOf(TAB_CALL_HISTORY))?.select()
        }
    }

    // tabSelectedAction doesn't fire for a tab that is already selected, so missed calls viewed on an
    // already-open Recents tab were never marked as seen. Telecom then re-reported every one of them
    // after a reboot (issue #99).
    private fun clearMissedCallsIfRecentsShown() {
        if (config.showTabs and TAB_CALL_HISTORY > 0 && binding.viewPager.currentItem == getTabIndexOf(TAB_CALL_HISTORY)) {
            clearMissedCalls()
        }
    }

    override fun onPause() {
        super.onPause()
        storedShowTabs = config.showTabs
        storedStartNameWithSurname = config.startNameWithSurname
        config.lastUsedViewPagerPage = binding.viewPager.currentItem
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, resultData: Intent?) {
        super.onActivityResult(requestCode, resultCode, resultData)
        // we don't really care about the result, the app can work without being the default Dialer too
        if (requestCode == REQUEST_CODE_SET_DEFAULT_DIALER) {
            checkContactPermissions()
        } else if (requestCode == REQUEST_CODE_SET_DEFAULT_CALLER_ID && resultCode != Activity.RESULT_OK) {
            toast(R.string.must_make_default_caller_id_app, length = Toast.LENGTH_LONG)
            baseConfig.blockUnknownNumbers = false
            baseConfig.blockHiddenNumbers = false
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(OPEN_DIAL_PAD_AT_LAUNCH, launchedDialer)
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        refreshItems()
    }

    override fun onBackPressedCompat(): Boolean {
        return if (binding.mainMenu.isSearchOpen) {
            binding.mainMenu.closeSearch()
            true
        } else {
            false
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        EventBus.getDefault().unregister(this)
        ProcessLifecycleOwner.get().lifecycle.removeObserver(appBackgroundObserver)
    }

    private fun refreshMenuItems() {
        val currentFragment = getCurrentFragment()
        binding.mainMenu.requireToolbar().menu.apply {
            findItem(R.id.clear_call_history).isVisible = currentFragment == getRecentsFragment()
            findItem(R.id.sort).isVisible = currentFragment != getRecentsFragment()
            findItem(R.id.filter).isVisible = currentFragment != getRecentsFragment()
            findItem(R.id.create_new_contact).isVisible = currentFragment == getContactsFragment()
            findItem(R.id.change_view_type).isVisible = currentFragment == getFavoritesFragment()
            findItem(R.id.column_count).isVisible = currentFragment == getFavoritesFragment() && config.viewType == VIEW_TYPE_GRID
        }

        val isContactsTab = currentFragment == getContactsFragment()
        binding.mainAddContactButton.beVisibleIf(isContactsTab)
        binding.mainDialpadButton.beGoneIf(isContactsTab)
    }


    private fun setupOptionsMenu() {
        binding.mainMenu.apply {
            requireToolbar().inflateMenu(R.menu.menu)
            toggleHideOnScroll(false)
            setupMenu()

            onSearchClosedListener = {
                getAllFragments().forEach {
                    it?.onSearchQueryChanged("")
                }
            }

            onSearchTextChangedListener = { text ->
                getCurrentFragment()?.onSearchQueryChanged(text)
            }

            requireToolbar().setOnMenuItemClickListener { menuItem ->
                when (menuItem.itemId) {
                    R.id.clear_call_history -> clearCallHistory()
                    R.id.create_new_contact -> launchCreateNewContactIntent()
                    R.id.sort -> showSortingDialog(showCustomSorting = getCurrentFragment() is FavoritesFragment)
                    R.id.filter -> showFilterDialog()
                    R.id.settings -> launchSettings()
                    R.id.change_view_type -> changeViewType()
                    R.id.column_count -> changeColumnCount()
                    R.id.call_recordings -> startActivity(Intent(applicationContext, RecordingsActivity::class.java))
                    R.id.about -> launchAbout()
                    else -> return@setOnMenuItemClickListener false
                }
                return@setOnMenuItemClickListener true
            }
        }
    }

    private fun changeColumnCount() {
        val items = ArrayList<RadioItem>()
        for (i in 1..CONTACTS_GRID_MAX_COLUMNS_COUNT) {
            items.add(RadioItem(i, resources.getQuantityString(R.plurals.column_counts, i, i)))
        }

        val currentColumnCount = config.contactsGridColumnCount
        RadioGroupDialog(this, ArrayList(items), currentColumnCount) {
            val newColumnCount = it as Int
            if (currentColumnCount != newColumnCount) {
                config.contactsGridColumnCount = newColumnCount
                getFavoritesFragment()?.columnCountChanged()
            }
        }
    }

    private fun changeViewType() {
        ChangeViewTypeDialog(this) {
            refreshMenuItems()
            getFavoritesFragment()?.refreshItems()
        }
    }

    private fun updateMenuColors() {
        binding.mainMenu.updateColors()
    }

    private fun checkContactPermissions() {
        handlePermission(PERMISSION_READ_CONTACTS) {
            werePermissionsHandled = true
            if (it) {
                handlePermission(PERMISSION_WRITE_CONTACTS) {
                    handlePermission(PERMISSION_GET_ACCOUNTS) {
                        initFragments()
                    }
                }
            } else {
                initFragments()
            }            
        }
    }

    private fun clearCallHistory() {
        val confirmationText = "${getString(R.string.clear_history_confirmation)}\n\n${getString(R.string.cannot_be_undone)}"
        ConfirmationDialog(this, confirmationText) {
            RecentsHelper(this).removeAllRecentCalls(this) {
                runOnUiThread {
                    getRecentsFragment()?.refreshItems(invalidate = true)
                }
            }
        }
    }

    private fun checkShortcuts() {
        // Dialpad + most-called contacts, shown when long-pressing the app icon.
        FrequentContactsShortcutHelper.refresh(this)
    }

    private fun setupTabColors() {
        val activeView = binding.mainTabsHolder.getTabAt(binding.viewPager.currentItem)?.customView
        updateBottomTabHighlight(activeView, true, getSelectedTabDrawableIds()[binding.viewPager.currentItem])

        getInactiveTabIndexes(binding.viewPager.currentItem).forEach { index ->
            val inactiveView = binding.mainTabsHolder.getTabAt(index)?.customView
            updateBottomTabHighlight(inactiveView, false, getDeselectedTabDrawableIds()[index])
        }

        val bottomBarColor = getBottomNavigationBackgroundColor()
        binding.mainTabsHolder.setBackgroundColor(bottomBarColor)
    }

    private fun getInactiveTabIndexes(activeIndex: Int) = (0 until binding.mainTabsHolder.tabCount).filter { it != activeIndex }

    private fun getSelectedTabDrawableIds(): List<Int> {
        val showTabs = config.showTabs
        val icons = mutableListOf<Int>()
        for (tab in tabsList) {
            if (showTabs and tab != 0) {
                val icon = when (tab) {
                    TAB_FAVORITES -> R.drawable.ic_star_vector
                    TAB_CALL_HISTORY -> R.drawable.ic_clock_filled_vector
                    TAB_CONTACTS -> R.drawable.ic_person_vector
                    else -> 0
                }
                if (icon != 0) {
                    icons.add(icon)
                }
            }
        }
        return icons
    }

    private fun getDeselectedTabDrawableIds(): ArrayList<Int> {
        val showTabs = config.showTabs
        val icons = ArrayList<Int>()
        for (tab in tabsList) {
            if (showTabs and tab != 0) {
                val icon = when (tab) {
                    TAB_FAVORITES -> R.drawable.ic_star_outline_vector
                    TAB_CALL_HISTORY -> R.drawable.ic_clock_vector
                    TAB_CONTACTS -> R.drawable.ic_person_outline_vector
                    else -> 0
                }
                if (icon != 0) {
                    icons.add(icon)
                }
            }
        }
        return icons
    }

    private fun initFragments() {
        binding.viewPager.offscreenPageLimit = 2
        binding.viewPager.addOnPageChangeListener(object : ViewPager.OnPageChangeListener {
            override fun onPageScrollStateChanged(state: Int) {}

            override fun onPageScrolled(position: Int, positionOffset: Float, positionOffsetPixels: Int) {}

            override fun onPageSelected(position: Int) {
                binding.mainTabsHolder.getTabAt(position)?.select()
                getAllFragments().forEach {
                    it?.finishActMode()
                }
                refreshMenuItems()
            }
        })

        // selecting the proper tab sometimes glitches, add an extra selector to make sure we have it right
        binding.mainTabsHolder.onGlobalLayout {
            Handler().postDelayed({
                var wantedTab = getDefaultTab()

                // open the Recents tab if we got here by clicking a missed call notification
                if (intent.action == Intent.ACTION_VIEW && config.showTabs and TAB_CALL_HISTORY > 0) {
                    wantedTab = getTabIndexOf(TAB_CALL_HISTORY)
                }

                binding.mainTabsHolder.getTabAt(wantedTab)?.select()
                clearMissedCallsIfRecentsShown()
                refreshMenuItems()
            }, 100L)
        }

        binding.mainDialpadButton.setOnClickListener {
            launchDialpad()
        }

        binding.mainAddContactButton.setOnClickListener {
            launchCreateNewContactIntent()
        }


        binding.viewPager.onGlobalLayout {
            refreshMenuItems()
        }

        if (config.openDialPadAtLaunch && !launchedDialer) {
            launchDialpad()
            launchedDialer = true
        }
    }

    private fun setupTabs() {
        binding.viewPager.adapter = null
        binding.mainTabsHolder.removeAllTabs()
        tabsList.forEachIndexed { index, value ->
            if (config.showTabs and value != 0) {
                binding.mainTabsHolder.newTab().setCustomView(R.layout.item_bottom_tab).apply {
                    customView?.findViewById<ImageView>(R.id.tab_item_icon)?.setImageDrawable(getTabIcon(index))
                    customView?.findViewById<TextView>(R.id.tab_item_label)?.text = getTabLabel(index)
                    AutofitHelper.create(customView?.findViewById(R.id.tab_item_label))
                    binding.mainTabsHolder.addTab(this)
                }
            }
        }

        binding.mainTabsHolder.onTabSelectionChanged(
            tabUnselectedAction = {
                updateBottomTabHighlight(it.customView, false, getDeselectedTabDrawableIds()[it.position])
            },
            tabSelectedAction = {
                getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                binding.viewPager.currentItem = it.position
                updateBottomTabHighlight(it.customView, true, getSelectedTabDrawableIds()[it.position])

                val recentsPosition = getTabIndexOf(TAB_CALL_HISTORY)
                if (it.position == recentsPosition && config.showTabs and TAB_CALL_HISTORY > 0) {
                    clearMissedCalls()
                }
            }
        )

        binding.mainTabsHolder.beGoneIf(binding.mainTabsHolder.tabCount == 1)
        storedShowTabs = config.showTabs
        storedStartNameWithSurname = config.startNameWithSurname
        storedGroupSubsequentCalls = config.groupSubsequentCalls
    }

    private fun getTabIcon(position: Int): Drawable {
        val tab = tabsList.getOrNull(position)
        val drawableId = when (tab) {
            TAB_FAVORITES -> R.drawable.ic_star_vector
            TAB_CALL_HISTORY -> R.drawable.ic_clock_vector
            TAB_CONTACTS -> R.drawable.ic_person_vector
            else -> R.drawable.ic_star_vector
        }

        return resources.getColoredDrawableWithColor(drawableId, getProperTextColor())
    }

    private fun getTabLabel(position: Int): String {
        val tab = tabsList.getOrNull(position)
        val stringId = when (tab) {
            TAB_FAVORITES -> R.string.favorites_tab
            TAB_CALL_HISTORY -> R.string.call_history_tab
            TAB_CONTACTS -> R.string.contacts_tab
            else -> R.string.favorites_tab
        }

        return resources.getString(stringId)
    }

    private fun refreshItems(openLastTab: Boolean = false) {
        if (isDestroyed || isFinishing) {
            return
        }

        binding.apply {
            if (viewPager.adapter == null) {
                viewPager.adapter = ViewPagerAdapter(this@MainActivity)
                viewPager.currentItem = if (openLastTab) config.lastUsedViewPagerPage else getDefaultTab()
                viewPager.onGlobalLayout {
                    refreshFragments()
                }
            } else {
                refreshFragments()
            }
        }
    }

    private fun launchDialpad() {
        Intent(applicationContext, DialpadActivity::class.java).apply {
            startActivity(this)
        }
    }



    fun refreshFragments() {
        cacheContacts()
        getContactsFragment()?.refreshItems()
        getFavoritesFragment()?.refreshItems()
        getRecentsFragment()?.refreshItems()
    }

    fun getTabIndexOf(tabMask: Int): Int {
        val showTabs = config.showTabs
        var index = 0
        for (tab in tabsList) {
            if (showTabs and tab != 0) {
                if (tab == tabMask) {
                    return index
                }
                index++
            }
        }
        return 0
    }

    private fun getAllFragments(): ArrayList<MyViewPagerFragment<*>?> {
        val showTabs = config.showTabs
        val fragments = arrayListOf<MyViewPagerFragment<*>?>()
        for (tab in tabsList) {
            if (showTabs and tab > 0) {
                val fragment = when (tab) {
                    TAB_FAVORITES -> getFavoritesFragment()
                    TAB_CALL_HISTORY -> getRecentsFragment()
                    TAB_CONTACTS -> getContactsFragment()
                    else -> null
                }
                if (fragment != null) {
                    fragments.add(fragment)
                }
            }
        }
        return fragments
    }

    private fun getCurrentFragment(): MyViewPagerFragment<*>? = getAllFragments().getOrNull(binding.viewPager.currentItem)

    private fun getContactsFragment(): ContactsFragment? = findViewById(R.id.contacts_fragment)

    private fun getFavoritesFragment(): FavoritesFragment? = findViewById(R.id.favorites_fragment)

    private fun getRecentsFragment(): RecentsFragment? = findViewById(R.id.recents_fragment)

    private fun getDefaultTab(): Int {
        return when (config.defaultTab) {
            TAB_LAST_USED -> if (config.lastUsedViewPagerPage < binding.mainTabsHolder.tabCount) config.lastUsedViewPagerPage else 0
            TAB_CONTACTS -> getTabIndexOf(TAB_CONTACTS)
            TAB_FAVORITES -> getTabIndexOf(TAB_FAVORITES)
            TAB_CALL_HISTORY -> getTabIndexOf(TAB_CALL_HISTORY)
            else -> 0
        }
    }

    private fun launchSettings() {
        hideKeyboard()
        startActivity(Intent(applicationContext, SettingsActivity::class.java))
    }

    private fun launchAbout() {
        val licenses = LICENSE_GLIDE or LICENSE_INDICATOR_FAST_SCROLL or LICENSE_AUTOFITTEXTVIEW

        val faqItems = arrayListOf(
            FAQItem(R.string.faq_1_title, R.string.faq_1_text),
            FAQItem(R.string.faq_2_title, R.string.faq_2_text),
            FAQItem(R.string.faq_3_title, R.string.faq_3_text),
            FAQItem(R.string.faq_9_title_commons, R.string.faq_9_text_commons)
        )

        if (!resources.getBoolean(R.bool.hide_google_relations)) {
            faqItems.add(FAQItem(R.string.faq_2_title_commons, R.string.faq_2_text_commons))
            faqItems.add(FAQItem(R.string.faq_6_title_commons, R.string.faq_6_text_commons))
        }

        val intent = Intent(this, AboutActivity::class.java).apply {
            putExtra(APP_NAME, getString(R.string.app_name))
            putExtra(APP_LICENSES, licenses)
            putExtra(APP_VERSION_NAME, BuildConfig.VERSION_NAME)
            putExtra(APP_PACKAGE_NAME, BuildConfig.APPLICATION_ID)
            putExtra(APP_FAQ, faqItems)
        }
        startActivity(intent)
    }

    private fun showSortingDialog(showCustomSorting: Boolean) {
        ChangeSortingDialog(this, showCustomSorting) {
            getFavoritesFragment()?.refreshItems {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }

            getContactsFragment()?.refreshItems {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }
        }
    }

    private fun showFilterDialog() {
        FilterContactSourcesDialog(this) {
            getFavoritesFragment()?.refreshItems {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }

            getContactsFragment()?.refreshItems {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }

            getRecentsFragment()?.refreshItems {
                if (binding.mainMenu.isSearchOpen) {
                    getCurrentFragment()?.onSearchQueryChanged(binding.mainMenu.getCurrentQuery())
                }
            }
        }
    }

    fun cacheContacts() {
        ContactsCache.getContacts(this) { contacts ->
            cachedContacts = contacts
        }
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun refreshCallLog(event: Events.RefreshCallLog) {
        getRecentsFragment()?.refreshItems(invalidate = false)
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onNewCallLogAdded(event: Events.NewCallLogAdded) {
        getRecentsFragment()?.addNewCallLogEntry(event.newCall)
    }

    @Subscribe(threadMode = ThreadMode.MAIN)
    fun onContactsUpdated(event: Events.ContactsUpdated) {
        ContactsCache.getContacts(this, forceRefresh = true) {
            runOnUiThread {
                cacheContacts()
                getContactsFragment()?.refreshItems(invalidate = true)
                getFavoritesFragment()?.refreshItems(invalidate = true)
                getRecentsFragment()?.refreshItems(invalidate = false)
            }
        }
    }
}
