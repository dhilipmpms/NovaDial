package com.novadial.phone.activities

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentProviderOperation
import android.content.ContentUris
import android.content.ContentValues
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.media.RingtoneManager
import android.net.Uri
import android.os.Bundle
import android.provider.ContactsContract
import android.provider.ContactsContract.CommonDataKinds.Email
import android.provider.ContactsContract.CommonDataKinds.Nickname
import android.provider.ContactsContract.CommonDataKinds.Note
import android.provider.ContactsContract.CommonDataKinds.StructuredPostal
import android.provider.ContactsContract.Data
import android.provider.MediaStore
import android.telecom.VideoProfile
import android.util.TypedValue
import android.view.LayoutInflater
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.addCallback
import androidx.appcompat.app.AlertDialog
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.bumptech.glide.Glide
import com.google.android.material.shape.MaterialShapeDrawable
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import java.io.File
import org.fossify.commons.dialogs.ConfirmationAdvancedDialog
import org.fossify.commons.dialogs.ConfirmationDialog
import org.fossify.commons.extensions.adjustAlpha
import org.fossify.commons.extensions.adjustForContrast
import org.fossify.commons.extensions.applyColorFilter
import org.fossify.commons.extensions.beGone
import org.fossify.commons.extensions.beGoneIf
import org.fossify.commons.extensions.beVisible
import org.fossify.commons.extensions.beVisibleIf
import org.fossify.commons.extensions.formatPhoneNumber
import org.fossify.commons.extensions.getAlertDialogBuilder
import org.fossify.commons.extensions.getContrastColor
import org.fossify.commons.extensions.getProperBackgroundColor
import org.fossify.commons.extensions.getProperTextColor
import org.fossify.commons.extensions.hasPermission
import org.fossify.commons.extensions.hideKeyboard
import org.fossify.commons.extensions.launchSendSMSIntent
import org.fossify.commons.extensions.setupDialogStuff
import org.fossify.commons.extensions.toast
import org.fossify.commons.extensions.updateTextColors
import org.fossify.commons.extensions.viewBinding
import org.fossify.commons.helpers.LocalContactsHelper
import org.fossify.commons.helpers.NavigationIcon
import org.fossify.commons.helpers.PERMISSION_WRITE_CONTACTS
import org.fossify.commons.helpers.SimpleContactsHelper
import org.fossify.commons.helpers.ensureBackgroundThread
import com.novadial.phone.R
import com.novadial.phone.databinding.ActivityContactDetailsBinding
import com.novadial.phone.databinding.DialogEditContactBinding
import com.novadial.phone.databinding.ItemContactEmailBinding
import com.novadial.phone.databinding.ItemContactPhoneNumberBinding
import com.novadial.phone.databinding.ItemEditEmailBinding
import com.novadial.phone.databinding.ItemEditPhoneNumberBinding
import com.novadial.phone.extensions.config
import com.novadial.phone.extensions.getFormattedContactName
import com.novadial.phone.extensions.getNameToDisplay
import com.novadial.phone.extensions.startCallWithConfirmationCheck
import com.novadial.phone.helpers.ContactsCache
import com.novadial.phone.helpers.DetailEdits
import com.novadial.phone.helpers.DetailRow
import com.novadial.phone.models.Events
import org.greenrobot.eventbus.EventBus
import java.io.ByteArrayOutputStream

private const val FAVORITE_STAR_COLOR = 0xFFFFC107.toInt()
private const val NOT_FAVORITE_STAR_ALPHA = 0.6f

class ContactDetailsActivity : SimpleActivity() {
    private val binding by viewBinding(ActivityContactDetailsBinding::inflate)
    private var contactId: Long = -1L
    private var rawContactId: Long = -1L
    // Account of the raw contact that edits are written to; empty means device storage.
    private var rawContactAccountName: String = ""
    private var rawContactAccountType: String = ""
    private var contactName: String = ""
    private var isFavorite = false
    // Stored in the app's own database ("Phone storage (not visible by other apps)"), not the system provider.
    private var isPrivateContact = false
    private var selectedPhotoUri: Uri? = null

    private var firstName: String = ""
    private var middleName: String = ""
    private var surname: String = ""
    private var currentPhotoUriString: String = ""

    private var isNewContact = false
    private var autoEditPending = false
    private var isContactLoaded = false
    private var loadGeneration = 0
    private var isSavingContact = false
    private var prefillName = ""
    private var prefillPhone = ""

    private val phoneNumbersList = ArrayList<PhoneNumberData>()

    // Emails, nickname, address and notes as stored, so the editor shows them and a save changes only
    // what was edited (see DetailEdits).
    private var emailRows: List<DetailRow> = emptyList()
    private var nicknameRow: DetailRow? = null
    private var addressRow: DetailRow? = null
    private var noteRow: DetailRow? = null

    /** An email row in the editor; [dataIds] is empty for one being added. */
    private class EmailEdit(val dataIds: List<Long>, var value: String, var type: Int, var label: String)

    data class PhoneNumberData(
        val dataId: Long = -1L,
        var number: String,
        var type: Int = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE,
        var label: String = ""
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(binding.root)

        isNewContact = intent.getBooleanExtra(EXTRA_IS_NEW_CONTACT, false)
        autoEditPending = intent.getBooleanExtra(EXTRA_AUTO_EDIT, false)
        prefillName = intent.getStringExtra(EXTRA_PREFILL_NAME)
            ?: intent.getStringExtra(ContactsContract.Intents.Insert.NAME)
            ?: intent.getStringExtra("name")
            ?: ""
        prefillPhone = intent.getStringExtra(EXTRA_PREFILL_PHONE)
            ?: intent.getStringExtra(EXTRA_PHONE_NUMBER)
            ?: intent.getStringExtra(ContactsContract.Intents.Insert.PHONE)
            ?: intent.getStringExtra("phone")
            ?: intent.getStringExtra("phone_number")
            ?: ""

        contactId = intent.getLongExtra(EXTRA_CONTACT_ID, -1L)
        if (contactId == -1L) {
            val rawIdExtra = intent.getIntExtra(EXTRA_RAW_ID, -1)
            if (rawIdExtra != -1) {
                contactId = rawIdExtra.toLong()
            }
        }

        val lookupKeyExtra = intent.getStringExtra(EXTRA_LOOKUP_KEY)
        if (contactId == -1L && !lookupKeyExtra.isNullOrEmpty()) {
            try {
                val lookupUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_LOOKUP_URI, lookupKeyExtra)
                contentResolver.query(lookupUri, arrayOf(ContactsContract.Contacts._ID), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        contactId = cursor.getLong(0)
                    }
                }
            } catch (e: Exception) {
                // Ignore lookup error
            }
        }

        if (contactId == -1L && intent.data != null && (intent.data?.scheme == "content" || intent.data?.authority == ContactsContract.AUTHORITY)) {
            try {
                contentResolver.query(intent.data!!, arrayOf(ContactsContract.Contacts._ID), null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        contactId = cursor.getLong(0)
                    }
                }
            } catch (e: Exception) {
                // Ignore lookup error
            }
        }

        val phoneNumber = intent.getStringExtra(EXTRA_PHONE_NUMBER) ?: prefillPhone
        // A new-contact request must create a contact, not edit whichever contact already has this number.
        if (contactId == -1L && !isNewContact && !phoneNumber.isNullOrEmpty()) {
            try {
                val uri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(phoneNumber))
                val projection = arrayOf(ContactsContract.PhoneLookup._ID)
                contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val idIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup._ID)
                        if (idIdx >= 0) {
                            contactId = cursor.getLong(idIdx)
                        }
                    }
                }
            } catch (e: Exception) {
                // Ignore lookup error
            }
        }

        if (contactId == -1L && !isNewContact && prefillName.isEmpty() && prefillPhone.isEmpty()) {
            toast("Contact not found")
            finish()
            return
        }

        if (contactId == -1L) {
            isNewContact = true
            firstName = prefillName
            contactName = prefillName
            if (prefillPhone.isNotEmpty()) {
                phoneNumbersList.clear()
                phoneNumbersList.add(PhoneNumberData(number = prefillPhone))
            }
        }

        binding.apply {
            setupEdgeToEdge(padBottomSystem = listOf(contactDetailsScrollView))
            setupMaterialScrollListener(contactDetailsScrollView, contactDetailsAppbar)
        }

        val bgColor = getNovaBackgroundColor()
        binding.contactDetailsCoordinator.setBackgroundColor(bgColor)
        binding.contactDetailsAppbar.setBackgroundColor(bgColor)
        binding.contactDetailsToolbar.setBackgroundColor(bgColor)
        binding.contactDetailsScrollView.setBackgroundColor(Color.TRANSPARENT)

        val accentColor = getNovaAccentColor()
        val callBtnBgColor = accentColor.adjustForContrast(bgColor)
        binding.callActionIcon.backgroundTintList = ColorStateList.valueOf(callBtnBgColor)
        binding.callActionIcon.applyColorFilter(bgColor.getContrastColor())

        setupActions()
        updateTextColors(binding.contactDetailsCoordinator)

        val headerTextColor = bgColor.getContrastColor()
        val headerSecondaryTextColor = headerTextColor.adjustAlpha(0.7f)
        binding.contactName.setTextColor(headerTextColor)
        binding.contactNumber.setTextColor(headerSecondaryTextColor)
        binding.callActionText.setTextColor(headerTextColor)
        binding.messageActionText.setTextColor(headerTextColor)
        binding.videoCallActionText.setTextColor(headerTextColor)

        val cardBgColor = if (config.novaAmoledBlack) {
            Color.parseColor("#151515")
        } else {
            resources.getColor(R.color.nova_card, theme)
        }
        binding.phoneNumbersCard.backgroundTintList = ColorStateList.valueOf(cardBgColor)
        binding.emailsCard.backgroundTintList = ColorStateList.valueOf(cardBgColor)
        binding.socialAppsCard.backgroundTintList = ColorStateList.valueOf(cardBgColor)
        binding.contactSettingsCard.backgroundTintList = ColorStateList.valueOf(cardBgColor)

        val cardTextColor = cardBgColor.getContrastColor()
        val cardSecondaryTextColor = cardTextColor.adjustAlpha(0.7f)
        val cardHeaderColor = accentColor.adjustForContrast(cardBgColor)

        binding.phoneNumbersTitle.setTextColor(cardHeaderColor)
        binding.socialAppsIcon.applyColorFilter(cardHeaderColor)
        binding.socialAppsTitle.setTextColor(cardHeaderColor)
        binding.contactSettingsIcon.applyColorFilter(cardHeaderColor)
        binding.contactSettingsTitle.setTextColor(cardHeaderColor)

        binding.whatsappText.setTextColor(cardTextColor)
        binding.telegramText.setTextColor(cardTextColor)

        binding.editContactTitle.setTextColor(cardTextColor)
        binding.editContactSubtitle.setTextColor(cardSecondaryTextColor)
        binding.editContactIcon.applyColorFilter(cardTextColor)

        binding.customRingtoneTitle.setTextColor(cardTextColor)
        binding.customRingtoneSubtitle.setTextColor(cardSecondaryTextColor)
        binding.customRingtoneIcon.applyColorFilter(cardTextColor)

        binding.shareContactTitle.setTextColor(cardTextColor)
        binding.shareContactSubtitle.setTextColor(cardSecondaryTextColor)
        binding.shareContactIcon.applyColorFilter(cardTextColor)

        binding.qrCodeTitle.setTextColor(cardTextColor)
        binding.qrCodeSubtitle.setTextColor(cardSecondaryTextColor)
        binding.qrCodeIcon.applyColorFilter(cardTextColor)

        binding.deleteContactTitle.setTextColor(cardTextColor)
        binding.deleteContactSubtitle.setTextColor(cardSecondaryTextColor)
        binding.deleteContactIcon.applyColorFilter(Color.parseColor("#FF453A"))

        val dividerColor = cardTextColor.adjustAlpha(0.15f)
        binding.divider1.setBackgroundColor(dividerColor)
        binding.divider2.setBackgroundColor(dividerColor)
        binding.divider3.setBackgroundColor(dividerColor)
        binding.divider4.setBackgroundColor(dividerColor)

        binding.messageActionIcon.backgroundTintList = ColorStateList.valueOf(cardBgColor)
        binding.messageActionIcon.applyColorFilter(headerTextColor)
        binding.videoCallActionIcon.backgroundTintList = ColorStateList.valueOf(cardBgColor)
        binding.videoCallActionIcon.applyColorFilter(headerTextColor)

        // onResume() loads the contact; loading here too ran two loaders at once that overwrite the same fields.
        if (isNewContact || autoEditPending || contactId == -1L) {
            autoEditPending = false
            showEditContactDialog()
        }
    }

    override fun onResume() {
        super.onResume()
        setupTopAppBar(binding.contactDetailsAppbar, NavigationIcon.Arrow)
        setupToolbarMenu()
        loadContactData()
    }

    /**
     * The star is in this screen's own toolbar, which invalidateOptionsMenu() does not redraw, so
     * it is updated here: yellow and filled for a favourite, a grey outline otherwise.
     */
    private fun updateFavoriteIcon(menu: Menu = binding.contactDetailsToolbar.menu) {
        val item = menu.findItem(R.id.action_favorite) ?: return
        item.setIcon(
            if (isFavorite) R.drawable.ic_star_vector else org.fossify.commons.R.drawable.ic_star_outline_vector
        )
        val color = if (isFavorite) FAVORITE_STAR_COLOR else getProperTextColor().adjustAlpha(NOT_FAVORITE_STAR_ALPHA)
        item.icon?.mutate()?.applyColorFilter(color)
    }

    private fun setupToolbarMenu() {
        binding.contactDetailsToolbar.menu.clear()
        binding.contactDetailsToolbar.inflateMenu(R.menu.menu_contact_details)
        updateFavoriteIcon()
        binding.contactDetailsToolbar.menu.findItem(R.id.action_edit)?.icon?.applyColorFilter(getProperTextColor())

        binding.contactDetailsToolbar.setOnMenuItemClickListener { menuItem ->
            onOptionsItemSelected(menuItem)
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.menu_contact_details, menu)
        updateFavoriteIcon(menu)
        menu.findItem(R.id.action_edit)?.icon?.applyColorFilter(getProperTextColor())
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            R.id.action_favorite -> {
                toggleFavorite()
                return true
            }
            R.id.action_edit -> {
                showEditContactDialog()
                return true
            }
            R.id.action_delete -> {
                askConfirmDeleteContact()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun setupActions() {
        binding.apply {
            callAction.setOnClickListener {
                val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
                if (primaryNumber.isNotEmpty()) {
                    startCallWithConfirmationCheck(primaryNumber, this@ContactDetailsActivity.contactName)
                } else {
                    toast(R.string.no_phone_number_found)
                }
            }

            messageAction.setOnClickListener {
                val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
                if (primaryNumber.isNotEmpty()) {
                    launchSendSMSIntent(primaryNumber)
                }
            }

            videoCallAction.setOnClickListener {
                val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
                if (primaryNumber.isNotEmpty()) {
                    launchVideoCall(primaryNumber)
                }
            }

            whatsappButton.setOnClickListener {
                val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
                if (primaryNumber.isNotEmpty()) {
                    launchWhatsApp(primaryNumber)
                }
            }

            telegramButton.setOnClickListener {
                val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
                if (primaryNumber.isNotEmpty()) {
                    launchTelegram(primaryNumber)
                }
            }

            editContactRow.setOnClickListener {
                showEditContactDialog()
            }

            customRingtoneRow.setOnClickListener {
                pickCustomRingtone()
            }

            callScreenBgRow.setOnClickListener {
                showCallScreenBgOptions()
            }

            shareContactRow.setOnClickListener {
                shareContact()
            }

            qrCodeRow.setOnClickListener {
                showContactQRCode()
            }

            deleteContactRow.setOnClickListener {
                askConfirmDeleteContact()
            }
        }
    }

    private fun askConfirmDeleteContact() {
        if (contactId == -1L) return
        val question = String.format(getString(R.string.deletion_confirmation), "\"$contactName\"")
        ConfirmationDialog(this, question) {
            handlePermission(PERMISSION_WRITE_CONTACTS) { hasPerm ->
                if (hasPerm) {
                    deleteCurrentContact()
                }
            }
        }
    }

    private fun deleteCurrentContact() {
        binding.progressIndicator.beVisible()
        ensureBackgroundThread {
            try {
                if (isPrivateContact) {
                    LocalContactsHelper(this).deleteContactIds(mutableListOf(contactId))
                } else {
                    val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
                    contentResolver.delete(contactUri, null, null)
                }

                ContactsCache.invalidate()
                com.novadial.phone.helpers.RecentsHelper(this).invalidateCache()
                EventBus.getDefault().post(Events.ContactsUpdated(contactId))

                runOnUiThread {
                    toast("Contact deleted")
                    finish()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    binding.progressIndicator.beGone()
                    toast("Failed to delete contact: ${e.message}")
                }
            }
        }
    }

    private fun loadContactData() {
        // The loader rewrites the fields the editor reads, so the editor waits for this load to finish.
        // shortcut: an older load can still be writing fields while a newer one runs; load into locals and
        // assign them on the UI thread if two loads starting close together ever shows up.
        isContactLoaded = false
        val generation = ++loadGeneration
        // A contact being created has no row yet; querying contacts/-1 fails and showed "Failed to load contact".
        if (contactId == -1L) return
        ensureBackgroundThread {
            try {
                // 1. Contact main record
                val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
                val contactProjection = arrayOf(
                    ContactsContract.Contacts._ID,
                    ContactsContract.Contacts.DISPLAY_NAME,
                    ContactsContract.Contacts.STARRED,
                    ContactsContract.Contacts.PHOTO_URI,
                    ContactsContract.Contacts.CUSTOM_RINGTONE
                )
                val contactCursor = contentResolver.query(contactUri, contactProjection, null, null, null)
                val contactExists = contactCursor?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val nameIndex = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME)
                        val starredIndex = cursor.getColumnIndex(ContactsContract.Contacts.STARRED)
                        val photoUriIndex = cursor.getColumnIndex(ContactsContract.Contacts.PHOTO_URI)
                        
                        contactName = if (nameIndex >= 0) cursor.getString(nameIndex) ?: "" else ""
                        isFavorite = if (starredIndex >= 0) cursor.getInt(starredIndex) == 1 else false
                        currentPhotoUriString = if (photoUriIndex >= 0) cursor.getString(photoUriIndex) ?: "" else ""
                        true
                    } else {
                        false
                    }
                } ?: false
                if (!contactExists) {
                    val privateContact = LocalContactsHelper(this).getContactWithId(contactId.toInt())
                    if (privateContact != null) {
                        isPrivateContact = true
                        contactName = privateContact.getNameToDisplay(this)
                        isFavorite = privateContact.starred == 1
                        currentPhotoUriString = privateContact.photoUri
                        phoneNumbersList.clear()
                        privateContact.phoneNumbers.mapTo(phoneNumbersList) {
                            PhoneNumberData(number = it.value, type = it.type, label = it.label)
                        }
                        runOnUiThread {
                            if (generation == loadGeneration) bindUI()
                        }
                        return@ensureBackgroundThread
                    }
                    // Deleted since it was opened (stale shortcut or call history entry): close like onCreate does.
                    runOnUiThread {
                        if (generation == loadGeneration) {
                            toast("Contact not found")
                            finish()
                        }
                    }
                    return@ensureBackgroundThread
                }

                // 2. Raw Contact ID lookup
                rawContactId = -1L
                rawContactAccountName = ""
                rawContactAccountType = ""
                val rawUri = ContactsContract.RawContacts.CONTENT_URI
                val rawProjection = arrayOf(
                    ContactsContract.RawContacts._ID,
                    ContactsContract.RawContacts.ACCOUNT_NAME,
                    ContactsContract.RawContacts.ACCOUNT_TYPE
                )
                val rawSelection = "${ContactsContract.RawContacts.CONTACT_ID} = ?"
                val rawArgs = arrayOf(contactId.toString())
                contentResolver.query(rawUri, rawProjection, rawSelection, rawArgs, RAW_CONTACTS_ORDER)?.use { cursor ->
                    // The copy an app such as Telegram keeps can come first; show and save to one that takes edits.
                    val typeColumn = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                    val types = ArrayList<String?>()
                    while (cursor.moveToNext()) types.add(if (typeColumn >= 0) cursor.getString(typeColumn) else null)
                    val editable = com.novadial.phone.helpers.AccountUtils.editableIndex(
                        types,
                        com.novadial.phone.helpers.AccountUtils.writableAccountTypes(),
                        com.novadial.phone.helpers.AccountUtils.preferredAccountType(
                            this@ContactDetailsActivity,
                            config.defaultContactAccountType,
                            config.hasDefaultContactAccount
                        )
                    )
                    if (cursor.moveToPosition(editable)) {
                        val rawIdIdx = cursor.getColumnIndex(ContactsContract.RawContacts._ID)
                        if (rawIdIdx >= 0) {
                            rawContactId = cursor.getLong(rawIdIdx)
                        }
                        val accountNameIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_NAME)
                        val accountTypeIdx = cursor.getColumnIndex(ContactsContract.RawContacts.ACCOUNT_TYPE)
                        rawContactAccountName = if (accountNameIdx >= 0) cursor.getString(accountNameIdx) ?: "" else ""
                        rawContactAccountType = if (accountTypeIdx >= 0) cursor.getString(accountTypeIdx) ?: "" else ""
                        if (com.novadial.phone.helpers.AccountUtils.isDeviceStorage(rawContactAccountType)) {
                            rawContactAccountName = ""
                            rawContactAccountType = ""
                        }
                    }
                }

                // 3. Structured Name (First, Middle, Surname)
                firstName = ""
                middleName = ""
                surname = ""
                val nameDataUri = ContactsContract.Data.CONTENT_URI
                val nameProjection = arrayOf(
                    ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME,
                    ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME,
                    ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME,
                    ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME
                )
                val nameSelection = "${ContactsContract.Data.CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
                val nameArgs = arrayOf(contactId.toString(), ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                contentResolver.query(nameDataUri, nameProjection, nameSelection, nameArgs, null)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val givenIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME)
                        val middleIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME)
                        val familyIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME)
                        val displayIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME)

                        firstName = if (givenIdx >= 0) cursor.getString(givenIdx) ?: "" else ""
                        middleName = if (middleIdx >= 0) cursor.getString(middleIdx) ?: "" else ""
                        surname = if (familyIdx >= 0) cursor.getString(familyIdx) ?: "" else ""

                        val rawFallback = if (displayIdx >= 0) cursor.getString(displayIdx) ?: contactName else contactName
                        contactName = getFormattedContactName(firstName, middleName, surname, rawFallback, this@ContactDetailsActivity)
                    }
                }

                // 4. Phone Numbers & Types
                phoneNumbersList.clear()
                val rawPhoneNumbers = ArrayList<PhoneNumberData>()
                val phoneDataUri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                val phoneProjection = arrayOf(
                    ContactsContract.Data._ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL
                )
                val phoneSelection = "${ContactsContract.Data.CONTACT_ID} = ?"
                val phoneArgs = arrayOf(contactId.toString())
                contentResolver.query(phoneDataUri, phoneProjection, phoneSelection, phoneArgs, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(ContactsContract.Data._ID)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                    val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                    while (cursor.moveToNext()) {
                        val dId = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                        val num = if (numIdx >= 0) cursor.getString(numIdx) ?: "" else ""
                        val pType = if (typeIdx >= 0) cursor.getInt(typeIdx) else ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        val pLabel = if (labelIdx >= 0) cursor.getString(labelIdx) ?: "" else ""

                        if (num.isNotEmpty()) {
                            rawPhoneNumbers.add(PhoneNumberData(dId, num, pType, pLabel))
                        }
                    }
                }

                // Deduplicate by canonical phone number so ContactDetailsActivity displays each unique number only once
                for (pData in rawPhoneNumbers) {
                    val existingIndex = phoneNumbersList.indexOfFirst { existing ->
                        com.novadial.phone.extensions.arePhoneNumbersCanonicalEqual(pData.number, existing.number)
                    }
                    if (existingIndex == -1) {
                        phoneNumbersList.add(pData)
                    } else {
                        if (pData.number.contains("+") && !phoneNumbersList[existingIndex].number.contains("+")) {
                            phoneNumbersList[existingIndex] = pData
                        }
                    }
                }

                // 5. Emails, nickname, address and notes
                loadDetailRows()

                runOnUiThread {
                    // An older load finishing after a newer one started must not unlock the editor.
                    if (generation == loadGeneration) bindUI()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    binding.progressIndicator.beGone()
                    if (generation == loadGeneration) toast("Failed to load contact")
                }
            }
        }
    }

    private fun bindUI() {
        isContactLoaded = true
        binding.progressIndicator.beGone()
        invalidateOptionsMenu()
        updateFavoriteIcon()

        // Editing, ringtone and call screen background only work on system provider contacts.
        listOf(binding.editContactRow, binding.divider1, binding.customRingtoneRow, binding.divider2, binding.callScreenBgRow)
            .forEach { it.beGoneIf(isPrivateContact) }
        binding.contactDetailsToolbar.menu.findItem(R.id.action_edit)?.isVisible = !isPrivateContact

        binding.contactName.text = if (contactName.isNotEmpty()) contactName else getString(R.string.unknown_caller)
        val primaryNum = phoneNumbersList.firstOrNull()?.number ?: ""
        val formattedPrimary = if (config.formatPhoneNumbers) primaryNum.formatPhoneNumber() else primaryNum
        binding.contactNumber.text = formattedPrimary

        SimpleContactsHelper(this).loadContactImage(currentPhotoUriString, binding.contactImage, contactName)

        // Bind phone numbers list
        binding.phoneNumbersContainer.removeAllViews()
        if (phoneNumbersList.isEmpty()) {
            binding.phoneNumbersCard.beGone()
        } else {
            binding.phoneNumbersCard.beVisible()
            val cardBgColor = if (config.novaAmoledBlack) {
                Color.parseColor("#151515")
            } else {
                resources.getColor(R.color.nova_card, theme)
            }
            val cardTextColor = cardBgColor.getContrastColor()
            val cardSecondaryTextColor = cardTextColor.adjustAlpha(0.7f)
            val accentColor = getNovaAccentColor()

            for (pData in phoneNumbersList) {
                val itemBinding = ItemContactPhoneNumberBinding.inflate(layoutInflater, binding.phoneNumbersContainer, false)
                val displayNumber = if (config.formatPhoneNumbers) pData.number.formatPhoneNumber() else pData.number
                itemBinding.phoneNumberText.text = displayNumber
                itemBinding.phoneNumberText.setTextColor(cardTextColor)
                itemBinding.phoneTypeText.text = getPhoneTypeName(pData.type, pData.label)
                itemBinding.phoneTypeText.setTextColor(cardSecondaryTextColor)
                itemBinding.phoneCallIcon.applyColorFilter(accentColor.adjustForContrast(cardBgColor))
                itemBinding.phoneSmsIcon.applyColorFilter(cardSecondaryTextColor)

                itemBinding.phoneCallIcon.setOnClickListener {
                    startCallWithConfirmationCheck(pData.number, contactName)
                }

                itemBinding.phoneSmsIcon.setOnClickListener {
                    launchSendSMSIntent(pData.number)
                }

                binding.phoneNumbersContainer.addView(itemBinding.root)
            }
        }

        bindEmails()
        updateRingtoneSubtitle()
        updateCallScreenBgSubtitle()

        if (autoEditPending || (isNewContact && contactId == -1L)) {
            autoEditPending = false
            showEditContactDialog()
        }
    }

    private fun loadDetailRows() {
        val kinds = listOf(
            Email.CONTENT_ITEM_TYPE,
            Nickname.CONTENT_ITEM_TYPE,
            StructuredPostal.CONTENT_ITEM_TYPE,
            Note.CONTENT_ITEM_TYPE
        )
        val found = kinds.associateWith { ArrayList<Pair<Long, DetailRow>>() }
        // DATA1 is the value, DATA2 the type and DATA3 the custom label for all four kinds.
        val projection = arrayOf(Data._ID, Data.MIMETYPE, Data.DATA1, Data.DATA2, Data.DATA3)
        val selection = "${Data.CONTACT_ID} = ? AND ${Data.MIMETYPE} IN (${kinds.joinToString { "?" }})"
        val args = arrayOf(contactId.toString()) + kinds
        val order = "${Data.IS_PRIMARY} DESC, ${Data._ID}"
        contentResolver.query(Data.CONTENT_URI, projection, selection, args, order)?.use { cursor ->
            while (cursor.moveToNext()) {
                val row = DetailRow(
                    dataIds = emptyList(),
                    value = cursor.getString(2) ?: "",
                    type = if (cursor.isNull(3)) 0 else cursor.getInt(3),
                    label = cursor.getString(4) ?: ""
                )
                found[cursor.getString(1)]?.add(cursor.getLong(0) to row)
            }
        }
        emailRows = DetailEdits.group(found.getValue(Email.CONTENT_ITEM_TYPE))
        nicknameRow = DetailEdits.group(found.getValue(Nickname.CONTENT_ITEM_TYPE)).firstOrNull()
        addressRow = DetailEdits.group(found.getValue(StructuredPostal.CONTENT_ITEM_TYPE)).firstOrNull()
        noteRow = DetailEdits.group(found.getValue(Note.CONTENT_ITEM_TYPE)).firstOrNull()
    }

    private fun bindEmails() {
        binding.emailsContainer.removeAllViews()
        binding.emailsCard.beVisibleIf(emailRows.isNotEmpty())
        if (emailRows.isEmpty()) return
        val cardBgColor = if (config.novaAmoledBlack) {
            Color.parseColor("#151515")
        } else {
            resources.getColor(R.color.nova_card, theme)
        }
        val cardTextColor = cardBgColor.getContrastColor()
        val accentColor = getNovaAccentColor().adjustForContrast(cardBgColor)
        for (row in emailRows) {
            val itemBinding = ItemContactEmailBinding.inflate(layoutInflater, binding.emailsContainer, false)
            itemBinding.emailText.text = row.value
            itemBinding.emailText.setTextColor(cardTextColor)
            itemBinding.emailTypeText.text = getEmailTypeName(row.type, row.label)
            itemBinding.emailTypeText.setTextColor(cardTextColor.adjustAlpha(0.7f))
            itemBinding.emailSendIcon.applyColorFilter(accentColor)
            itemBinding.emailSendIcon.setOnClickListener { sendEmailTo(row.value) }
            binding.emailsContainer.addView(itemBinding.root)
        }
    }

    private fun sendEmailTo(address: String) {
        try {
            startActivity(Intent(Intent.ACTION_SENDTO, Uri.fromParts("mailto", address, null)))
        } catch (e: ActivityNotFoundException) {
            toast(R.string.no_app_found)
        }
    }

    // Custom labels are kept as written ("Home1"); "INTERNET" only says it is an email address.
    private fun getEmailTypeName(type: Int, label: String): String = when (type) {
        Email.TYPE_HOME -> getString(R.string.home)
        Email.TYPE_WORK -> getString(R.string.work)
        Email.TYPE_OTHER -> getString(R.string.other)
        Email.TYPE_MOBILE -> getString(R.string.mobile)
        else -> label.takeIf { it.isNotBlank() && !it.equals("INTERNET", ignoreCase = true) }
            ?: getString(R.string.email)
    }

    /** Applies [plan] for one kind of detail; new values go to [rawId]. */
    private fun addDetailOps(
        ops: ArrayList<ContentProviderOperation>,
        rawId: Long,
        mimeType: String,
        plan: List<DetailEdits.Op>
    ) {
        val hasType = mimeType != Note.CONTENT_ITEM_TYPE
        fun ContentProviderOperation.Builder.withDetail(value: String, type: Int, label: String) = apply {
            withValue(Data.DATA1, value)
            if (hasType) {
                withValue(Data.DATA2, type)
                withValue(Data.DATA3, if (type == 0) label else null)
            }
            if (mimeType == StructuredPostal.CONTENT_ITEM_TYPE) {
                // The address is edited as one line: clear the parts so the provider rebuilds them
                // from it instead of keeping the old street and city.
                listOf(
                    StructuredPostal.STREET, StructuredPostal.POBOX, StructuredPostal.NEIGHBORHOOD,
                    StructuredPostal.CITY, StructuredPostal.REGION, StructuredPostal.POSTCODE, StructuredPostal.COUNTRY
                ).forEach { withValue(it, null) }
            }
        }
        for (op in plan) {
            when (op) {
                is DetailEdits.Op.Update -> op.dataIds.forEach { id ->
                    ops.add(
                        ContentProviderOperation.newUpdate(Data.CONTENT_URI)
                            .withSelection("${Data._ID} = ?", arrayOf(id.toString()))
                            .withDetail(op.value, op.type, op.label)
                            .build()
                    )
                }
                is DetailEdits.Op.Delete -> ops.add(
                    ContentProviderOperation.newDelete(Data.CONTENT_URI)
                        .withSelection("${Data._ID} IN (${op.dataIds.joinToString()})", null)
                        .build()
                )
                is DetailEdits.Op.Insert -> ops.add(
                    ContentProviderOperation.newInsert(Data.CONTENT_URI)
                        .withValue(Data.RAW_CONTACT_ID, rawId)
                        .withValue(Data.MIMETYPE, mimeType)
                        .withDetail(op.value, op.type, op.label)
                        .build()
                )
            }
        }
    }

    private fun getPhoneTypeName(type: Int, label: String): String {
        return when (type) {
            ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> "Mobile"
            ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> "Home"
            ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> "Work"
            ContactsContract.CommonDataKinds.Phone.TYPE_OTHER -> "Other"
            ContactsContract.CommonDataKinds.Phone.TYPE_CUSTOM -> label.ifEmpty { "Custom" }
            else -> "Mobile"
        }
    }

    private fun updateRingtoneSubtitle() {
        ensureBackgroundThread {
            val ringtoneUriString = getContactRingtoneUri()
            val ringtoneTitle = if (ringtoneUriString.isNullOrEmpty()) {
                "Default"
            } else {
                try {
                    RingtoneManager.getRingtone(this, Uri.parse(ringtoneUriString))?.getTitle(this) ?: "Default"
                } catch (e: Exception) {
                    "Default"
                }
            }
            runOnUiThread {
                binding.customRingtoneSubtitle.text = ringtoneTitle
            }
        }
    }

    private fun getContactRingtoneUri(): String? {
        val uri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
        val projection = arrayOf(ContactsContract.Contacts.CUSTOM_RINGTONE)
        return try {
            contentResolver.query(uri, projection, null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (e: Exception) {
            null
        }
    }

    private fun toggleFavorite() {
        ensureBackgroundThread {
            try {
                if (isPrivateContact) {
                    LocalContactsHelper(this).toggleFavorites(arrayOf(contactId.toInt()), !isFavorite)
                } else {
                    val values = ContentValues().apply {
                        put(ContactsContract.Contacts.STARRED, if (isFavorite) 0 else 1)
                    }
                    val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
                    contentResolver.update(contactUri, values, null, null)
                }
                isFavorite = !isFavorite
                ContactsCache.invalidate()
                runOnUiThread {
                    invalidateOptionsMenu()
                    updateFavoriteIcon()
                    toast(if (isFavorite) "Added to favorites" else "Removed from favorites")
                }
            } catch (e: Exception) {
                // Ignore
            }
        }
    }

    private var editDialog: AlertDialog? = null
    private var editPhotoImageView: ImageView? = null
    private var editCallerBgImageView: ImageView? = null
    private var selectedCallerBgUri: Uri? = null
    private var lastPhotoIntentUri: Uri? = null
    private var isPhotoRemoved = false

    private fun trySetPhoto() {
        val items = ArrayList<String>()
        items.add(getString(R.string.take_photo))
        items.add(getString(R.string.choose_photo))
        val hasPhoto = currentPhotoUriString.isNotEmpty() || selectedPhotoUri != null
        if (hasPhoto && !isPhotoRemoved) {
            items.add(getString(R.string.remove_photo))
        }

        getAlertDialogBuilder()
            .setTitle(R.string.change_photo)
            .setItems(items.toTypedArray()) { _, which ->
                when (items[which]) {
                    getString(R.string.take_photo) -> startTakePhotoIntent()
                    getString(R.string.choose_photo) -> startChoosePhotoIntent()
                    getString(R.string.remove_photo) -> removeContactPhoto()
                }
            }
            .show()
    }

    private fun startTakePhotoIntent() {
        val photoFile = getCachePhoto()
        lastPhotoIntentUri = getCachePhotoUri(photoFile)
        val intent = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            putExtra(MediaStore.EXTRA_OUTPUT, lastPhotoIntentUri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        try {
            startActivityForResult(intent, REQUEST_CODE_TAKE_PHOTO)
        } catch (e: Exception) {
            toast("No camera app available")
        }
    }

    private fun startChoosePhotoIntent() {
        hideKeyboard()

        val openDocIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(openDocIntent, REQUEST_CODE_PICK_PHOTO)
        } catch (e: Exception) {
            val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            try {
                startActivityForResult(getContentIntent, REQUEST_CODE_PICK_PHOTO)
            } catch (e2: Exception) {
                toast("No photo picker available")
            }
        }
    }

    private fun removeContactPhoto() {
        isPhotoRemoved = true
        selectedPhotoUri = null
        editPhotoImageView?.let {
            SimpleContactsHelper(this).loadContactImage("", it, "")
        }
    }

    private fun startCropPhotoIntent(primaryUri: Uri?, backupUri: Uri?) {
        if (primaryUri == null) {
            toast(R.string.could_not_access_contacts)
            return
        }

        var imageUri = primaryUri
        var bitmap: Bitmap? = null
        try {
            bitmap = MediaStore.Images.Media.getBitmap(contentResolver, primaryUri)
        } catch (_: Exception) {}
        if (bitmap == null) {
            imageUri = backupUri
            try {
                bitmap = MediaStore.Images.Media.getBitmap(contentResolver, backupUri) ?: return
            } catch (e: Exception) {
                toast("Failed to load image")
                return
            }

            val newFile = getCachePhoto()
            val fos = newFile.outputStream()
            bitmap.compress(Bitmap.CompressFormat.JPEG, 100, fos)
            imageUri = getCachePhotoUri(newFile)
        }

        hideKeyboard()
        lastPhotoIntentUri = getCachePhotoUri()
        val cropIntent = Intent("com.android.camera.action.CROP").apply {
            setDataAndType(imageUri, "image/*")
            putExtra(MediaStore.EXTRA_OUTPUT, lastPhotoIntentUri)
            putExtra("outputX", 512)
            putExtra("outputY", 512)
            putExtra("aspectX", 1)
            putExtra("aspectY", 1)
            putExtra("crop", "true")
            putExtra("scale", "true")
            putExtra("scaleUpIfNeeded", "true")
            clipData = ClipData("Attachment", arrayOf("text/primaryUri-list"), ClipData.Item(lastPhotoIntentUri))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }

        try {
            startActivityForResult(cropIntent, REQUEST_CODE_CROP_PHOTO)
        } catch (e: ActivityNotFoundException) {
            isPhotoRemoved = false
            selectedPhotoUri = imageUri
            editPhotoImageView?.setImageURI(imageUri)
        } catch (e: Exception) {
            isPhotoRemoved = false
            selectedPhotoUri = imageUri
            editPhotoImageView?.setImageURI(imageUri)
        }
    }

    private fun getCachePhoto(): File {
        val imagesDir = File(cacheDir, "photos")
        if (!imagesDir.exists()) {
            imagesDir.mkdirs()
        }
        return File(imagesDir, "crop_photo.jpeg")
    }

    private fun getCachePhotoUri(file: File = getCachePhoto()): Uri {
        return FileProvider.getUriForFile(this, "${packageName}.provider", file)
    }

    private fun showEditContactDialog() {
        if (contactId != -1L && !isContactLoaded) {
            // Editing before the contact loads shows empty fields, and saving them wipes its name and numbers.
            // bindUI() opens the editor once loading finishes.
            autoEditPending = true
            return
        }
        handlePermission(PERMISSION_WRITE_CONTACTS) { hasPerm ->
            if (!hasPerm) {
                toast(R.string.no_contacts_permission)
                return@handlePermission
            }

            val dialogBinding = DialogEditContactBinding.inflate(layoutInflater)
            selectedPhotoUri = null
            selectedCallerBgUri = null
            isPhotoRemoved = false

            val dialogBgColor = getProperBackgroundColor()
            val dialogTextColor = dialogBgColor.getContrastColor()
            val dialogHintColor = dialogTextColor.adjustAlpha(0.5f)
            val dialogAccentColor = getNovaAccentColor().adjustForContrast(dialogBgColor)

            dialogBinding.root.setBackgroundColor(dialogBgColor)
            dialogBinding.editContactDialogTitle.text = if (contactId == -1L || isNewContact) "Create New Contact" else "Edit Contact"
            dialogBinding.editContactDialogTitle.setTextColor(dialogTextColor)

            dialogBinding.nameHeader.setTextColor(dialogAccentColor)
            dialogBinding.accountHeader.setTextColor(dialogAccentColor)
            dialogBinding.phoneNumbersHeader.setTextColor(dialogAccentColor)
            dialogBinding.detailsHeader.setTextColor(dialogAccentColor)
            dialogBinding.emailsHeader.setTextColor(dialogAccentColor)
            dialogBinding.addEmailButton.setTextColor(dialogAccentColor)
            dialogBinding.changePhotoButton.setTextColor(dialogAccentColor)
            dialogBinding.changeCallerBgButton.setTextColor(dialogAccentColor)
            dialogBinding.addPhoneNumberButton.setTextColor(dialogAccentColor)

            val editTexts = listOf(
                dialogBinding.editFirstName,
                dialogBinding.editMiddleName,
                dialogBinding.editSurname,
                dialogBinding.editNickname,
                dialogBinding.editAddress,
                dialogBinding.editNotes
            )
            for (et in editTexts) {
                et.setTextColor(dialogTextColor)
                et.setHintTextColor(dialogHintColor)
            }

            dialogBinding.cancelEditButton.setTextColor(dialogTextColor.adjustAlpha(0.7f))
            dialogBinding.saveContactButton.backgroundTintList = ColorStateList.valueOf(dialogAccentColor)
            dialogBinding.saveContactButton.setTextColor(dialogAccentColor.getContrastColor())

            // Pre-fill Name
            dialogBinding.editFirstName.setText(firstName)
            dialogBinding.editMiddleName.setText(middleName)
            dialogBinding.editSurname.setText(surname)

            // Setup Account Selection Spinner
            // New contacts start on the default account from settings. Existing contacts show
            // the account their edits are written to, even if it is not a selectable account.
            val initialAccountName = if (contactId == -1L) config.defaultContactAccountName else rawContactAccountName
            val initialAccountType = if (contactId == -1L) config.defaultContactAccountType else rawContactAccountType
            val availableAccounts = com.novadial.phone.helpers.AccountUtils.getAvailableAccounts(this).let {
                if (contactId == -1L) it else com.novadial.phone.helpers.AccountUtils.withAccount(it, initialAccountName, initialAccountType)
            }
            val accountAdapter = ArrayAdapter(
                this,
                android.R.layout.simple_spinner_dropdown_item,
                availableAccounts.map { it.label }
            )
            dialogBinding.editAccountSpinner.adapter = accountAdapter
            val initialAccountIndex = if (contactId == -1L) {
                val systemCloudDefault = com.novadial.phone.helpers.AccountUtils.getSystemCloudDefaultAccount(this)
                com.novadial.phone.helpers.AccountUtils.indexForNewContact(
                    availableAccounts,
                    initialAccountName,
                    initialAccountType,
                    config.hasDefaultContactAccount,
                    systemCloudDefault?.name,
                    systemCloudDefault?.type
                )
            } else {
                com.novadial.phone.helpers.AccountUtils.indexOfAccount(
                    availableAccounts,
                    initialAccountName,
                    initialAccountType
                )
            }
            dialogBinding.editAccountSpinner.setSelection(initialAccountIndex)

            // Pre-fill Photo
            SimpleContactsHelper(this).loadContactImage(currentPhotoUriString, dialogBinding.editContactPhoto, contactName)
            editPhotoImageView = dialogBinding.editContactPhoto

            dialogBinding.editContactPhoto.setOnClickListener { trySetPhoto() }
            dialogBinding.changePhotoButton.setOnClickListener { trySetPhoto() }

            // Pre-fill Caller Screen Wallpaper Photo
            editCallerBgImageView = dialogBinding.editCallerBgPhoto
            val existingBg = if (contactId != -1L) config.getContactCustomBackground(contactId) else null
            if (!existingBg.isNullOrEmpty()) {
                try {
                    Glide.with(this).load(existingBg).into(dialogBinding.editCallerBgPhoto)
                } catch (_: Exception) {}
            }

            dialogBinding.changeCallerBgButton.setOnClickListener {
                startPickCallerBgIntent()
            }

            // Populate Phone Numbers list rows in Edit Dialog
            val editPhoneList = ArrayList<PhoneNumberData>()
            for (p in phoneNumbersList) {
                editPhoneList.add(p.copy())
            }
            if (editPhoneList.isEmpty()) {
                editPhoneList.add(PhoneNumberData(number = "", type = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE))
            }

            fun rebuildEditPhoneRows() {
                dialogBinding.editPhoneNumbersContainer.removeAllViews()
                for ((index, phoneData) in editPhoneList.withIndex()) {
                    val rowBinding = ItemEditPhoneNumberBinding.inflate(layoutInflater, dialogBinding.editPhoneNumbersContainer, false)
                    rowBinding.editPhoneNumber.setText(phoneData.number)
                    rowBinding.editPhoneNumber.setTextColor(dialogTextColor)
                    rowBinding.editPhoneNumber.setHintTextColor(dialogHintColor)

                    // Setup Spinner
                    val typeOptions = listOf("Mobile", "Home", "Work", "Other")
                    val spinnerAdapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, typeOptions)
                    rowBinding.editPhoneTypeSpinner.adapter = spinnerAdapter

                    val selectedPos = when (phoneData.type) {
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE -> 0
                        ContactsContract.CommonDataKinds.Phone.TYPE_HOME -> 1
                        ContactsContract.CommonDataKinds.Phone.TYPE_WORK -> 2
                        else -> 3
                    }
                    rowBinding.editPhoneTypeSpinner.setSelection(selectedPos)

                    rowBinding.editPhoneTypeSpinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                            phoneData.type = when (pos) {
                                0 -> ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                                1 -> ContactsContract.CommonDataKinds.Phone.TYPE_HOME
                                2 -> ContactsContract.CommonDataKinds.Phone.TYPE_WORK
                                else -> ContactsContract.CommonDataKinds.Phone.TYPE_OTHER
                            }
                        }
                        override fun onNothingSelected(parent: AdapterView<*>?) {}
                    }

                    rowBinding.removePhoneButton.setOnClickListener {
                        if (editPhoneList.size > 1) {
                            editPhoneList.removeAt(index)
                            rebuildEditPhoneRows()
                        } else {
                            editPhoneList[0].number = ""
                            rowBinding.editPhoneNumber.setText("")
                        }
                    }

                    dialogBinding.editPhoneNumbersContainer.addView(rowBinding.root)
                }
            }

            rebuildEditPhoneRows()

            dialogBinding.addPhoneNumberButton.setOnClickListener {
                editPhoneList.add(PhoneNumberData(number = "", type = ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE))
                rebuildEditPhoneRows()
            }

            // Emails: every one the contact has, each with its own type or custom label.
            val isExisting = contactId != -1L
            val editEmailList = ArrayList<EmailEdit>()
            if (isExisting) emailRows.forEach { editEmailList.add(EmailEdit(it.dataIds, it.value, it.type, it.label)) }
            if (editEmailList.isEmpty()) editEmailList.add(EmailEdit(emptyList(), "", Email.TYPE_HOME, ""))

            fun collectEditEmails() {
                for (i in 0 until dialogBinding.editEmailsContainer.childCount) {
                    val rowBinding = ItemEditEmailBinding.bind(dialogBinding.editEmailsContainer.getChildAt(i))
                    if (i < editEmailList.size) {
                        editEmailList[i].value = rowBinding.editEmailAddress.text.toString().trim()
                    }
                }
            }

            fun rebuildEditEmailRows() {
                dialogBinding.editEmailsContainer.removeAllViews()
                for ((index, emailEdit) in editEmailList.withIndex()) {
                    val container = dialogBinding.editEmailsContainer
                    val rowBinding = ItemEditEmailBinding.inflate(layoutInflater, container, false)
                    rowBinding.editEmailAddress.setText(emailEdit.value)
                    rowBinding.editEmailAddress.setTextColor(dialogTextColor)
                    rowBinding.editEmailAddress.setHintTextColor(dialogHintColor)

                    // The standard types, plus the row's own custom label or Mobile so it is kept as is.
                    val options = arrayListOf(
                        Email.TYPE_HOME to "", Email.TYPE_WORK to "", Email.TYPE_OTHER to ""
                    )
                    if (emailEdit.type == 0 || emailEdit.type == Email.TYPE_MOBILE) {
                        options.add(emailEdit.type to emailEdit.label)
                    }
                    rowBinding.editEmailTypeSpinner.adapter = ArrayAdapter(
                        this,
                        android.R.layout.simple_spinner_dropdown_item,
                        options.map { getEmailTypeName(it.first, it.second) }
                    )
                    rowBinding.editEmailTypeSpinner.setSelection(
                        options.indexOfFirst {
                            it.first == emailEdit.type && (it.first != 0 || it.second == emailEdit.label)
                        }.coerceAtLeast(0)
                    )
                    val listener = object : AdapterView.OnItemSelectedListener {
                        override fun onItemSelected(parent: AdapterView<*>?, view: View?, pos: Int, id: Long) {
                            emailEdit.type = options[pos].first
                            emailEdit.label = options[pos].second
                        }
                        override fun onNothingSelected(parent: AdapterView<*>?) {}
                    }
                    rowBinding.editEmailTypeSpinner.onItemSelectedListener = listener

                    rowBinding.removeEmailButton.setOnClickListener {
                        collectEditEmails()
                        if (editEmailList.size > 1) {
                            editEmailList.removeAt(index)
                        } else {
                            editEmailList[0].value = ""
                        }
                        rebuildEditEmailRows()
                    }
                    dialogBinding.editEmailsContainer.addView(rowBinding.root)
                }
            }

            rebuildEditEmailRows()

            dialogBinding.addEmailButton.setOnClickListener {
                collectEditEmails()
                editEmailList.add(EmailEdit(emptyList(), "", Email.TYPE_HOME, ""))
                rebuildEditEmailRows()
            }

            if (isExisting) {
                dialogBinding.editNickname.setText(nicknameRow?.value.orEmpty())
                dialogBinding.editAddress.setText(addressRow?.value.orEmpty())
                dialogBinding.editNotes.setText(noteRow?.value.orEmpty())
            }

            dialogBinding.cancelEditButton.setOnClickListener {
                editDialog?.dismiss()
                if (contactId == -1L) {
                    finish()
                }
            }

            dialogBinding.saveContactButton.setOnClickListener {
                if (isSavingContact) return@setOnClickListener
                isSavingContact = true
                dialogBinding.saveContactButton.isEnabled = false
                dialogBinding.cancelEditButton.isEnabled = false

                // Collect edited phone values from child views
                for (i in 0 until dialogBinding.editPhoneNumbersContainer.childCount) {
                    val rowView = dialogBinding.editPhoneNumbersContainer.getChildAt(i)
                    val rowBinding = ItemEditPhoneNumberBinding.bind(rowView)
                    val num = rowBinding.editPhoneNumber.text.toString().trim()
                    if (i < editPhoneList.size) {
                        editPhoneList[i].number = num
                    }
                }

                val newFirstName = dialogBinding.editFirstName.text.toString().trim()
                val newMiddleName = dialogBinding.editMiddleName.text.toString().trim()
                val newSurname = dialogBinding.editSurname.text.toString().trim()

                val selectedAccountIndex = dialogBinding.editAccountSpinner.selectedItemPosition
                // For an existing contact, only send an account when the user picked a different one,
                // so saving other edits does not rewrite the account on every linked raw contact.
                val accountChanged = contactId == -1L || selectedAccountIndex != initialAccountIndex
                val selectedAccount = if (accountChanged && selectedAccountIndex >= 0 && selectedAccountIndex < availableAccounts.size) {
                    availableAccounts[selectedAccountIndex]
                } else null

                // Android 16+ refuses device/SIM saves while the system default account is cloud.
                // Explain and offer the system setting instead of failing with a provider error.
                val cloudDefault = com.novadial.phone.helpers.AccountUtils.getSystemCloudDefaultAccount(this)
                if (selectedAccount != null && cloudDefault != null &&
                    com.novadial.phone.helpers.AccountUtils.isLocalOrSim(selectedAccount)
                ) {
                    isSavingContact = false
                    dialogBinding.saveContactButton.isEnabled = true
                    dialogBinding.cancelEditButton.isEnabled = true
                    showLocalSaveBlockedDialog(cloudDefault.name)
                    return@setOnClickListener
                }

                val accountName = selectedAccount?.name?.ifEmpty { null }
                val accountType = selectedAccount?.type?.ifEmpty { null }

                val nickname = dialogBinding.editNickname.text.toString().trim()
                collectEditEmails()
                val emails = editEmailList.map { DetailRow(it.dataIds, it.value, it.type, it.label) }
                val address = dialogBinding.editAddress.text.toString().trim()
                val notes = dialogBinding.editNotes.text.toString().trim()

                if (contactId == -1L) {
                    saveNewContact(
                        newFirstName, newMiddleName, newSurname, editPhoneList, selectedPhotoUri,
                        accountName, accountType, nickname, emails, address, notes
                    )
                } else {
                    saveContactEdits(
                        newFirstName, newMiddleName, newSurname, editPhoneList, selectedPhotoUri,
                        accountName, accountType, nickname, emails, address, notes
                    )
                }
                editDialog?.dismiss()
            }

            getAlertDialogBuilder()
                .setPositiveButton(org.fossify.commons.R.string.save, null)
                .setNegativeButton(org.fossify.commons.R.string.cancel, null)
                .apply {
                setupDialogStuff(dialogBinding.root, this) { alertDialog ->
                    editDialog = alertDialog
                    // Set here so a save that fails validation does not close the dialog.
                    alertDialog.getButton(AlertDialog.BUTTON_POSITIVE)
                        .setOnClickListener { dialogBinding.saveContactButton.performClick() }
                    alertDialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                        .setOnClickListener { dialogBinding.cancelEditButton.performClick() }
                    // Shrink above the keyboard, and never drop typed changes on a back swipe or stray tap.
                    keepAboveKeyboard(alertDialog)
                    fitBackgroundToContent(alertDialog, dialogBgColor)
                    alertDialog.setCanceledOnTouchOutside(false)
                    var openedState = ""
                    dialogBinding.root.post { openedState = editDialogState(dialogBinding.root) }
                    alertDialog.onBackPressedDispatcher.addCallback(alertDialog) {
                        if (editDialogState(dialogBinding.root) == openedState) {
                            dialogBinding.cancelEditButton.performClick()
                        } else {
                            ConfirmationAdvancedDialog(
                                this@ContactDetailsActivity,
                                messageId = org.fossify.commons.R.string.save_before_closing,
                                positive = org.fossify.commons.R.string.save,
                                negative = org.fossify.commons.R.string.discard
                            ) { save ->
                                val form = dialogBinding
                                val button = if (save) form.saveContactButton else form.cancelEditButton
                                button.performClick()
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Keeps the edit dialog, and so its Save and Cancel buttons, above the keyboard. The dialog
     * shrinks for the keyboard, but sized to its content it kept the smaller height after the
     * keyboard closed, cutting the buttons off, so it is measured again when the keyboard hides.
     */
    private fun keepAboveKeyboard(dialog: AlertDialog) {
        val window = dialog.window ?: return
        window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        val decor = window.decorView
        var keyboardShown = false
        decor.viewTreeObserver.addOnGlobalLayoutListener {
            val shown = ViewCompat.getRootWindowInsets(decor)?.isVisible(WindowInsetsCompat.Type.ime()) == true
            if (keyboardShown && !shown) {
                decor.post { window.setLayout(window.attributes.width, WindowManager.LayoutParams.WRAP_CONTENT) }
            }
            keyboardShown = shown
        }
    }

    /**
     * Draws the dialog's rounded box behind its content only, in the form's colour. The dialog's
     * own background filled its whole window, which with the keyboard up can reach below the
     * buttons, so it showed as empty space there, and in a different grey from the form.
     */
    private fun fitBackgroundToContent(dialog: AlertDialog, color: Int) {
        val window = dialog.window ?: return
        val dialogBackground = window.decorView.background ?: return
        val insets = Rect().also { dialogBackground.getPadding(it) }
        val shape = (dialogBackground as? InsetDrawable)?.drawable as? MaterialShapeDrawable
        val radius = shape?.topLeftCornerResolvedSize ?: (DIALOG_CORNER_RADIUS_DP * resources.displayMetrics.density)
        val transparent = ColorDrawable(Color.TRANSPARENT)
        window.setBackgroundDrawable(InsetDrawable(transparent, insets.left, insets.top, insets.right, insets.bottom))
        dialog.findViewById<View>(androidx.appcompat.R.id.parentPanel)?.apply {
            background = GradientDrawable().apply {
                setColor(color)
                cornerRadius = radius
            }
            clipToOutline = true // the form's own square background would cover the round corners
        }
    }

    /** Everything the edit dialog shows, to tell whether anything was changed before closing it. */
    private fun editDialogState(root: View): String {
        val parts = ArrayList<String>()
        fun walk(view: View) {
            if (view is TextView) parts.add(view.text.toString())
            if (view is ViewGroup) for (i in 0 until view.childCount) walk(view.getChildAt(i))
        }
        walk(root)
        parts.add("$selectedPhotoUri|$isPhotoRemoved|$selectedCallerBgUri")
        return parts.joinToString("\u0000")
    }

    private fun showLocalSaveBlockedDialog(cloudAccountName: String) {
        ConfirmationDialog(
            activity = this,
            message = getString(R.string.local_save_blocked_by_cloud_default, cloudAccountName),
            positive = R.string.change_default_account,
            negative = org.fossify.commons.R.string.cancel
        ) {
            try {
                startActivity(Intent(ContactsContract.Settings.ACTION_SET_DEFAULT_ACCOUNT))
            } catch (e: Exception) {
                toast(R.string.default_account_settings_unavailable)
            }
        }
    }

    private fun saveContactEdits(
        newGivenName: String,
        newMiddleName: String,
        newFamilyName: String,
        newPhoneNumbers: List<PhoneNumberData>,
        newPhotoUri: Uri?,
        accountName: String? = null,
        accountType: String? = null,
        nickname: String? = null,
        emails: List<DetailRow> = emptyList(),
        address: String? = null,
        notes: String? = null
    ) {
        binding.progressIndicator.beVisible()
        ensureBackgroundThread {
            try {
                val ops = ArrayList<ContentProviderOperation>()

                val targetRawId = if (rawContactId != -1L) rawContactId else getRawContactIdForContact(contactId)

                // Retrieve all RawContact IDs associated with this aggregate contactId
                val rawContactIds = ArrayList<Long>()
                val writableRawIds = ArrayList<Long>()
                val writable = com.novadial.phone.helpers.AccountUtils.writableAccountTypes()
                val rawUri = ContactsContract.RawContacts.CONTENT_URI
                val rawProjection = arrayOf(ContactsContract.RawContacts._ID, ContactsContract.RawContacts.ACCOUNT_TYPE)
                val rawSelection = "${ContactsContract.RawContacts.CONTACT_ID} = ?"
                val rawArgs = arrayOf(contactId.toString())
                contentResolver.query(rawUri, rawProjection, rawSelection, rawArgs, RAW_CONTACTS_ORDER)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(ContactsContract.RawContacts._ID)
                    while (cursor.moveToNext()) {
                        if (idIdx >= 0) {
                            rawContactIds.add(cursor.getLong(idIdx))
                            if (com.novadial.phone.helpers.AccountUtils.isWritable(cursor.getString(1), writable)) {
                                writableRawIds.add(cursor.getLong(idIdx))
                            }
                        }
                    }
                }
                if (rawContactIds.isEmpty() && targetRawId != -1L) {
                    rawContactIds.add(targetRawId)
                }
                // New details go to the copy shown in the editor, never to one an app such as Telegram keeps.
                val primaryRawId = targetRawId.takeIf { it in rawContactIds }
                    ?: writableRawIds.firstOrNull()
                    ?: rawContactIds.firstOrNull()
                    ?: targetRawId

                // 0. Update Account parameters if provided. An app's copy keeps its account: moving it
                // would upload the app's entries as a new contact.
                if (!accountName.isNullOrEmpty() || !accountType.isNullOrEmpty()) {
                    for (rId in writableRawIds) {
                        val accountUpdateBuilder = ContentProviderOperation.newUpdate(ContactsContract.RawContacts.CONTENT_URI)
                            .withSelection("${ContactsContract.RawContacts._ID}=?", arrayOf(rId.toString()))
                        if (!accountName.isNullOrBlank()) {
                            accountUpdateBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_NAME, accountName)
                        } else {
                            accountUpdateBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
                        }
                        if (!accountType.isNullOrBlank()) {
                            accountUpdateBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, accountType)
                        } else {
                            accountUpdateBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                        }
                        ops.add(accountUpdateBuilder.build())
                    }
                }

                // 1. Update/Insert StructuredName for all constituent RawContacts
                var hasAnyNameRow = false
                for (rId in rawContactIds) {
                    val nameDataUri = ContactsContract.Data.CONTENT_URI
                    val nameSelection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
                    val nameArgs = arrayOf(rId.toString(), ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)

                    contentResolver.query(nameDataUri, arrayOf(ContactsContract.Data._ID), nameSelection, nameArgs, null)?.use { cursor ->
                        while (cursor.moveToNext()) {
                            hasAnyNameRow = true
                            val dataId = cursor.getLong(0)
                            val builder = ContentProviderOperation.newUpdate(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, dataId))
                                .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, newGivenName)
                                .withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, newMiddleName)
                                .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, newFamilyName)
                                .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, listOf(newGivenName, newMiddleName, newFamilyName).filter { it.isNotBlank() }.joinToString(" "))
                            ops.add(builder.build())
                        }
                    }
                }

                if (!hasAnyNameRow && primaryRawId != -1L) {
                    val builder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                        .withValue(ContactsContract.Data.RAW_CONTACT_ID, primaryRawId)
                        .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, newGivenName)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, newMiddleName)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, newFamilyName)
                        .withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, listOf(newGivenName, newMiddleName, newFamilyName).filter { it.isNotBlank() }.joinToString(" "))
                    ops.add(builder.build())
                }

                // Emails, nickname, address and notes: change only what was edited, keeping types and
                // labels. Each used to be deleted and replaced by the typed text, losing the rest.
                if (primaryRawId != -1L) {
                    addDetailOps(ops, primaryRawId, Email.CONTENT_ITEM_TYPE, DetailEdits.planList(emailRows, emails))
                    listOfNotNull(
                        DetailEdits.planSingle(nicknameRow, nickname.orEmpty(), Nickname.TYPE_DEFAULT)
                            ?.let { Nickname.CONTENT_ITEM_TYPE to it },
                        DetailEdits.planSingle(addressRow, address.orEmpty(), StructuredPostal.TYPE_HOME)
                            ?.let { StructuredPostal.CONTENT_ITEM_TYPE to it },
                        DetailEdits.planSingle(noteRow, notes.orEmpty(), 0)?.let { Note.CONTENT_ITEM_TYPE to it }
                    ).forEach { (mimeType, op) -> addDetailOps(ops, primaryRawId, mimeType, listOf(op)) }
                }

                // 2. Manage Phone Numbers (Update existing, Insert new, Delete removed)
                val existingPhoneRows = ArrayList<PhoneNumberData>()
                val existingPhoneUri = ContactsContract.CommonDataKinds.Phone.CONTENT_URI
                val existingPhoneProjection = arrayOf(
                    ContactsContract.Data._ID,
                    ContactsContract.CommonDataKinds.Phone.NUMBER,
                    ContactsContract.CommonDataKinds.Phone.TYPE,
                    ContactsContract.CommonDataKinds.Phone.LABEL
                )
                val existingPhoneSelection = "${ContactsContract.Data.CONTACT_ID} = ?"
                val existingPhoneArgs = arrayOf(contactId.toString())
                contentResolver.query(existingPhoneUri, existingPhoneProjection, existingPhoneSelection, existingPhoneArgs, null)?.use { cursor ->
                    val idIdx = cursor.getColumnIndex(ContactsContract.Data._ID)
                    val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                    val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)

                    while (cursor.moveToNext()) {
                        val dId = if (idIdx >= 0) cursor.getLong(idIdx) else -1L
                        val num = if (numIdx >= 0) cursor.getString(numIdx) ?: "" else ""
                        val pType = if (typeIdx >= 0) cursor.getInt(typeIdx) else ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                        val pLabel = if (labelIdx >= 0) cursor.getString(labelIdx) ?: "" else ""

                        if (num.isNotEmpty() && dId != -1L) {
                            existingPhoneRows.add(PhoneNumberData(dId, num, pType, pLabel))
                        }
                    }
                }

                val newNumbersNonEmpty = newPhoneNumbers.filter { it.number.isNotEmpty() }
                val matchedExistingDataIds = HashSet<Long>()

                for (edited in newNumbersNonEmpty) {
                    val editedCanonical = com.novadial.phone.extensions.getCanonicalPhoneNumber(edited.number)

                    val matchingRow = existingPhoneRows.firstOrNull { existing ->
                        existing.dataId !in matchedExistingDataIds &&
                                (edited.dataId == existing.dataId || (editedCanonical.isNotEmpty() && com.novadial.phone.extensions.getCanonicalPhoneNumber(existing.number) == editedCanonical))
                    }

                    if (matchingRow != null) {
                        matchedExistingDataIds.add(matchingRow.dataId)
                        if (edited.number != matchingRow.number || edited.type != matchingRow.type) {
                            val updateOp = ContentProviderOperation.newUpdate(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, matchingRow.dataId))
                                .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, edited.number)
                                .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, edited.type)
                            ops.add(updateOp.build())
                        }
                    } else if (primaryRawId != -1L) {
                        val insertOp = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValue(ContactsContract.Data.RAW_CONTACT_ID, primaryRawId)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, edited.number)
                            .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, edited.type)
                        ops.add(insertOp.build())
                    }
                }

                // Delete any existing phone row that was not matched (including duplicate database rows for the same number)
                for (existing in existingPhoneRows) {
                    if (existing.dataId !in matchedExistingDataIds) {
                        val deleteOp = ContentProviderOperation.newDelete(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, existing.dataId))
                        ops.add(deleteOp.build())
                    }
                }

                // 3. Update Contact Photo if newly picked or remove photo if requested
                if (isPhotoRemoved) {
                    for (rId in rawContactIds) {
                        val photoSelection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
                        val photoArgs = arrayOf(rId.toString(), ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE)
                        ops.add(ContentProviderOperation.newDelete(ContactsContract.Data.CONTENT_URI).withSelection(photoSelection, photoArgs).build())
                    }
                } else if (newPhotoUri != null && primaryRawId != -1L) {
                    try {
                        val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, newPhotoUri)
                        val stream = ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)
                        val photoBytes = stream.toByteArray()

                        var hasAnyPhotoRow = false
                        for (rId in rawContactIds) {
                            val photoSelection = "${ContactsContract.Data.RAW_CONTACT_ID} = ? AND ${ContactsContract.Data.MIMETYPE} = ?"
                            val photoArgs = arrayOf(rId.toString(), ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE)

                            contentResolver.query(ContactsContract.Data.CONTENT_URI, arrayOf(ContactsContract.Data._ID), photoSelection, photoArgs, null)?.use { cursor ->
                                while (cursor.moveToNext()) {
                                    hasAnyPhotoRow = true
                                    val photoDataId = cursor.getLong(0)
                                    val photoOp = ContentProviderOperation.newUpdate(ContentUris.withAppendedId(ContactsContract.Data.CONTENT_URI, photoDataId))
                                        .withValue(ContactsContract.CommonDataKinds.Photo.PHOTO, photoBytes)
                                    ops.add(photoOp.build())
                                }
                            }
                        }

                        if (!hasAnyPhotoRow) {
                            val photoOp = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                                .withValue(ContactsContract.Data.RAW_CONTACT_ID, primaryRawId)
                                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE)
                                .withValue(ContactsContract.CommonDataKinds.Photo.PHOTO, photoBytes)
                            ops.add(photoOp.build())
                        }
                    } catch (e: Exception) {
                        // Ignore photo load errors
                    }
                }

                if (ops.isNotEmpty()) {
                    contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                }

                if (selectedCallerBgUri != null && contactId != -1L) {
                    saveCallScreenBgToInternalStorage(contactId, selectedCallerBgUri)
                }

                ContactsCache.invalidate()
                com.novadial.phone.helpers.RecentsHelper(this).invalidateCache()
                EventBus.getDefault().post(Events.ContactsUpdated(contactId))
                EventBus.getDefault().post(Events.RefreshCallLog)

                runOnUiThread {
                    isSavingContact = false
                    try {
                        Glide.with(applicationContext).clear(binding.contactImage)
                    } catch (e: Exception) {
                        // Ignore
                    }
                    toast("Contact saved")
                    loadContactData()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    isSavingContact = false
                    binding.progressIndicator.beGone()
                    toast("Failed to save contact: ${e.message}")
                }
            }
        }
    }

    private fun saveNewContact(
        newGivenName: String,
        newMiddleName: String,
        newFamilyName: String,
        newPhoneNumbers: List<PhoneNumberData>,
        newPhotoUri: Uri?,
        accountName: String? = null,
        accountType: String? = null,
        nickname: String? = null,
        emails: List<DetailRow> = emptyList(),
        address: String? = null,
        notes: String? = null
    ) {
        binding.progressIndicator.beVisible()
        ensureBackgroundThread {
            try {
                val ops = ArrayList<ContentProviderOperation>()
                val rawContactInsertIndex = ops.size

                val rawContactBuilder = ContentProviderOperation.newInsert(ContactsContract.RawContacts.CONTENT_URI)
                if (!accountType.isNullOrBlank()) {
                    rawContactBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, accountType)
                } else {
                    rawContactBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_TYPE, null as String?)
                }
                if (!accountName.isNullOrBlank()) {
                    rawContactBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_NAME, accountName)
                } else {
                    rawContactBuilder.withValue(ContactsContract.RawContacts.ACCOUNT_NAME, null as String?)
                }
                ops.add(rawContactBuilder.build())

                val nameBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                    .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                    .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredName.CONTENT_ITEM_TYPE)

                if (newGivenName.isNotBlank()) nameBuilder.withValue(ContactsContract.CommonDataKinds.StructuredName.GIVEN_NAME, newGivenName)
                if (newMiddleName.isNotBlank()) nameBuilder.withValue(ContactsContract.CommonDataKinds.StructuredName.MIDDLE_NAME, newMiddleName)
                if (newFamilyName.isNotBlank()) nameBuilder.withValue(ContactsContract.CommonDataKinds.StructuredName.FAMILY_NAME, newFamilyName)

                val fullName = listOf(newGivenName, newMiddleName, newFamilyName).filter { it.isNotBlank() }.joinToString(" ")
                nameBuilder.withValue(ContactsContract.CommonDataKinds.StructuredName.DISPLAY_NAME, fullName)
                ops.add(nameBuilder.build())

                if (!nickname.isNullOrBlank()) {
                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Nickname.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.Nickname.NAME, nickname)
                            .build()
                    )
                }

                for (email in emails.filter { it.value.isNotBlank() }) {
                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Email.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.Email.ADDRESS, email.value.trim())
                            .withValue(ContactsContract.CommonDataKinds.Email.TYPE, email.type)
                            .withValue(
                                ContactsContract.CommonDataKinds.Email.LABEL,
                                if (email.type == 0) email.label else null
                            )
                            .build()
                    )
                }

                if (!address.isNullOrBlank()) {
                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.StructuredPostal.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.StructuredPostal.FORMATTED_ADDRESS, address)
                            .withValue(ContactsContract.CommonDataKinds.StructuredPostal.TYPE, ContactsContract.CommonDataKinds.StructuredPostal.TYPE_HOME)
                            .build()
                    )
                }

                if (!notes.isNullOrBlank()) {
                    ops.add(
                        ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Note.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.Note.NOTE, notes)
                            .build()
                    )
                }

                for (pData in newPhoneNumbers) {
                    if (pData.number.isNotBlank()) {
                        val phoneBuilder = ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                            .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                            .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Phone.CONTENT_ITEM_TYPE)
                            .withValue(ContactsContract.CommonDataKinds.Phone.NUMBER, pData.number)
                            .withValue(ContactsContract.CommonDataKinds.Phone.TYPE, pData.type)

                        if (pData.label.isNotBlank()) {
                            phoneBuilder.withValue(ContactsContract.CommonDataKinds.Phone.LABEL, pData.label)
                        }
                        ops.add(phoneBuilder.build())
                    }
                }

                if (!isPhotoRemoved && newPhotoUri != null) {
                    try {
                        val bitmap = MediaStore.Images.Media.getBitmap(contentResolver, newPhotoUri)
                        val stream = ByteArrayOutputStream()
                        bitmap.compress(Bitmap.CompressFormat.JPEG, 90, stream)
                        val photoBytes = stream.toByteArray()
                        ops.add(
                            ContentProviderOperation.newInsert(ContactsContract.Data.CONTENT_URI)
                                .withValueBackReference(ContactsContract.Data.RAW_CONTACT_ID, rawContactInsertIndex)
                                .withValue(ContactsContract.Data.MIMETYPE, ContactsContract.CommonDataKinds.Photo.CONTENT_ITEM_TYPE)
                                .withValue(ContactsContract.CommonDataKinds.Photo.PHOTO, photoBytes)
                                .build()
                        )
                    } catch (e: Exception) {
                        // Ignore photo load errors
                    }
                }

                val results = contentResolver.applyBatch(ContactsContract.AUTHORITY, ops)
                var newId: Long = -1L
                val rawUri = results.firstOrNull()?.uri
                if (rawUri != null) {
                    try {
                        val rId = ContentUris.parseId(rawUri)
                        val rawProjection = arrayOf(ContactsContract.RawContacts.CONTACT_ID)
                        var attempts = 0
                        while (newId <= 0L && attempts < 10) {
                            contentResolver.query(ContactsContract.RawContacts.CONTENT_URI, rawProjection, "${ContactsContract.RawContacts._ID} = ?", arrayOf(rId.toString()), null)?.use { cursor ->
                                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                                    newId = cursor.getLong(0)
                                }
                            }
                            if (newId <= 0L) {
                                Thread.sleep(50)
                                attempts++
                            }
                        }
                    } catch (e: Exception) {
                        // Ignore
                    }
                }

                if (newId <= 0L) {
                    val firstNumber = newPhoneNumbers.firstOrNull { it.number.isNotBlank() }?.number
                    if (!firstNumber.isNullOrEmpty()) {
                        try {
                            val lookupUri = Uri.withAppendedPath(ContactsContract.PhoneLookup.CONTENT_FILTER_URI, Uri.encode(firstNumber))
                            contentResolver.query(lookupUri, arrayOf(ContactsContract.PhoneLookup._ID), null, null, null)?.use { cursor ->
                                if (cursor.moveToFirst() && !cursor.isNull(0)) {
                                    newId = cursor.getLong(0)
                                }
                            }
                        } catch (e: Exception) {
                            // Ignore
                        }
                    }
                }

                if (selectedCallerBgUri != null && newId > 0L) {
                    saveCallScreenBgToInternalStorage(newId, selectedCallerBgUri)
                }

                ContactsCache.invalidate()
                com.novadial.phone.helpers.RecentsHelper(this).invalidateCache()
                EventBus.getDefault().post(Events.ContactsUpdated(if (newId > 0L) newId else -1L))
                EventBus.getDefault().post(Events.RefreshCallLog)

                runOnUiThread {
                    isSavingContact = false
                    toast("Contact created")
                    if (newId > 0L) {
                        contactId = newId
                        isNewContact = false
                        loadContactData()
                    } else {
                        finish()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    isSavingContact = false
                    binding.progressIndicator.beGone()
                    toast("Failed to create contact: ${e.message}")
                }
            }
        }
    }

    private fun getRawContactIdForContact(cId: Long): Long {
        val rawUri = ContactsContract.RawContacts.CONTENT_URI
        val rawProjection = arrayOf(ContactsContract.RawContacts._ID)
        val rawSelection = "${ContactsContract.RawContacts.CONTACT_ID} = ?"
        val rawArgs = arrayOf(cId.toString())
        return contentResolver.query(rawUri, rawProjection, rawSelection, rawArgs, RAW_CONTACTS_ORDER)?.use { cursor ->
            if (cursor.moveToFirst()) cursor.getLong(0) else -1L
        } ?: -1L
    }

    private fun pickCustomRingtone() {
        val intent = Intent(RingtoneManager.ACTION_RINGTONE_PICKER).apply {
            putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_RINGTONE)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_DEFAULT, true)
            putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, true)
            val currentRingtone = getContactRingtoneUri()
            if (currentRingtone != null) {
                putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, Uri.parse(currentRingtone))
            }
        }
        try {
            startActivityForResult(intent, REQUEST_CODE_PICK_RINGTONE)
        } catch (e: Exception) {
            toast("No app found to pick ringtone")
        }
    }

    private fun launchWhatsApp(phoneNumber: String) {
        val number = phoneNumber.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("https://api.whatsapp.com/send?phone=$number"))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("WhatsApp is not installed")
        }
    }

    private fun launchTelegram(phoneNumber: String) {
        val number = phoneNumber.filter { it.isDigit() || it == '+' }
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse("tg://resolve?phone=$number"))
        try {
            startActivity(intent)
        } catch (e: Exception) {
            toast("Telegram is not installed")
        }
    }

    private fun launchVideoCall(phoneNumber: String) {
        val intent = Intent(Intent.ACTION_VIEW, Uri.fromParts("tel", phoneNumber, null)).apply {
            putExtra("android.telecom.extra.START_CALL_WITH_VIDEO_STATE", VideoProfile.STATE_BIDIRECTIONAL)
        }
        if (intent.resolveActivity(packageManager) != null) {
            startActivity(intent)
        } else {
            toast(R.string.no_video_call_app)
        }
    }

    private fun shareContact() {
        ensureBackgroundThread {
            try {
                val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
                val vCardText = "BEGIN:VCARD\nVERSION:3.0\nFN:$contactName\nTEL;TYPE=CELL:$primaryNumber\nEND:VCARD"

                val vCardFile = File(cacheDir, "$contactName.vcf")
                vCardFile.writeText(vCardText)

                val shareUri = FileProvider.getUriForFile(this, "$packageName.provider", vCardFile)

                val intent = Intent(Intent.ACTION_SEND).apply {
                    type = "text/x-vcard"
                    putExtra(Intent.EXTRA_STREAM, shareUri)
                    putExtra(Intent.EXTRA_SUBJECT, contactName)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                runOnUiThread {
                    startActivity(Intent.createChooser(intent, "Share Contact"))
                }
            } catch (e: Exception) {
                runOnUiThread {
                    toast("Failed to share contact")
                }
            }
        }
    }

    private fun showContactQRCode() {
        ensureBackgroundThread {
            val primaryNumber = phoneNumbersList.firstOrNull()?.number ?: ""
            val vCardText = "BEGIN:VCARD\nVERSION:3.0\nFN:$contactName\nTEL;TYPE=CELL:$primaryNumber\nEND:VCARD"

            val qrBitmap = generateQRCode(vCardText, 500, 500)
            runOnUiThread {
                if (qrBitmap != null) {
                    displayQRCodeDialog(qrBitmap, primaryNumber)
                } else {
                    toast("Failed to generate contact QR Code")
                }
            }
        }
    }

    private fun generateQRCode(text: String, width: Int, height: Int): Bitmap? {
        return try {
            val bitMatrix = MultiFormatWriter().encode(text, BarcodeFormat.QR_CODE, width, height)
            val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            for (x in 0 until width) {
                for (y in 0 until height) {
                    bitmap.setPixel(x, y, if (bitMatrix.get(x, y)) Color.BLACK else Color.WHITE)
                }
            }
            bitmap
        } catch (e: Exception) {
            null
        }
    }

    private fun displayQRCodeDialog(qrBitmap: Bitmap, phoneNumber: String) {
        val dialogView = layoutInflater.inflate(R.layout.dialog_qr_code, null)
        val qrImageView = dialogView.findViewById<ImageView>(R.id.qr_image_view)
        val nameTextView = dialogView.findViewById<org.fossify.commons.views.MyTextView>(R.id.qr_contact_name)
        val phoneTextView = dialogView.findViewById<org.fossify.commons.views.MyTextView>(R.id.qr_contact_phone)
        val closeButton = dialogView.findViewById<androidx.appcompat.widget.AppCompatButton>(R.id.qr_close_button)

        qrImageView.setImageBitmap(qrBitmap)
        nameTextView.text = contactName
        phoneTextView.text = phoneNumber

        val dialogBgColor = getProperBackgroundColor()
        val dialogTextColor = dialogBgColor.getContrastColor()
        val dialogSecondaryTextColor = dialogTextColor.adjustAlpha(0.7f)
        val dialogAccentColor = getNovaAccentColor().adjustForContrast(dialogBgColor)

        dialogView.setBackgroundColor(dialogBgColor)

        val topIconContainer = dialogView.findViewById<android.widget.FrameLayout>(R.id.qr_dialog_top_icon_container)
        val topIcon = dialogView.findViewById<ImageView>(R.id.qr_dialog_top_icon)
        val titleView = dialogView.findViewById<org.fossify.commons.views.MyTextView>(R.id.qr_dialog_title)

        topIconContainer?.backgroundTintList = ColorStateList.valueOf(dialogAccentColor)
        topIcon?.applyColorFilter(dialogAccentColor.getContrastColor())
        titleView?.setTextColor(dialogTextColor)

        nameTextView.setTextColor(dialogTextColor)
        phoneTextView.setTextColor(dialogSecondaryTextColor)

        closeButton.backgroundTintList = ColorStateList.valueOf(dialogAccentColor)
        closeButton.setTextColor(dialogAccentColor.getContrastColor())

        getAlertDialogBuilder().apply {
            setupDialogStuff(dialogView, this) { alertDialog ->
                closeButton.setOnClickListener {
                    alertDialog.dismiss()
                }
            }
        }
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == Activity.RESULT_OK) {
            when (requestCode) {
                REQUEST_CODE_PICK_CALL_SCREEN_BG -> {
                    val bgUri = data?.data
                    if (bgUri != null && contactId != -1L) {
                        saveCallScreenBgToInternalStorage(contactId, bgUri)
                        toast("Call screen background updated")
                    }
                    return
                }
                REQUEST_CODE_PICK_CALLER_BG -> {
                    val bgUri = data?.data
                    if (bgUri != null) {
                        selectedCallerBgUri = bgUri
                        editCallerBgImageView?.setImageURI(bgUri)
                    }
                    return
                }
                REQUEST_CODE_PICK_PHOTO -> {
                    val sourceUri = data?.data
                    if (sourceUri != null) {
                        val localCopyUri = copySourceUriToTempPhotoFile(sourceUri)
                        if (localCopyUri != null) {
                            startCropPhotoIntent(localCopyUri, localCopyUri)
                        } else {
                            toast("Failed to load image")
                        }
                    }
                    return
                }
                REQUEST_CODE_CROP_PHOTO -> {
                    val cropUri = lastPhotoIntentUri
                    if (cropUri != null) {
                        isPhotoRemoved = false
                        selectedPhotoUri = cropUri
                        editPhotoImageView?.setImageURI(cropUri)
                    }
                    return
                }
                REQUEST_CODE_TAKE_PHOTO -> {
                    startCropPhotoIntent(lastPhotoIntentUri, data?.data)
                    return
                }
            }
        }

        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode == Activity.RESULT_OK) {
            when (requestCode) {
                REQUEST_CODE_PICK_RINGTONE -> {
                    val ringtoneUri = data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
                    ensureBackgroundThread {
                        try {
                            val values = ContentValues().apply {
                                put(ContactsContract.Contacts.CUSTOM_RINGTONE, ringtoneUri?.toString())
                            }
                            val contactUri = ContentUris.withAppendedId(ContactsContract.Contacts.CONTENT_URI, contactId)
                            contentResolver.update(contactUri, values, null, null)
                            runOnUiThread {
                                toast("Custom ringtone updated")
                                updateRingtoneSubtitle()
                            }
                        } catch (e: Exception) {
                            runOnUiThread {
                                toast("Failed to update ringtone")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun updateCallScreenBgSubtitle() {
        val bgUri = if (contactId != -1L) config.getContactCustomBackground(contactId) else null
        val subtitleText = if (!bgUri.isNullOrEmpty()) {
            getString(R.string.custom_background_set)
        } else {
            getString(R.string.use_default_background)
        }
        binding.callScreenBgSubtitle.text = subtitleText
    }

    private fun showCallScreenBgOptions() {
        if (contactId == -1L) return
        val items = ArrayList<String>()
        items.add(getString(R.string.choose_from_gallery))
        val existingBg = config.getContactCustomBackground(contactId)
        if (!existingBg.isNullOrEmpty()) {
            items.add(getString(R.string.remove_background))
        }

        getAlertDialogBuilder()
            .setTitle(R.string.call_screen_background)
            .setItems(items.toTypedArray()) { _, which ->
                when (items[which]) {
                    getString(R.string.choose_from_gallery) -> startPickCallScreenBgIntent()
                    getString(R.string.remove_background) -> removeCallScreenBg()
                }
            }
            .show()
    }

    private fun startPickCallScreenBgIntent() {
        hideKeyboard()
        val openDocIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(openDocIntent, REQUEST_CODE_PICK_CALL_SCREEN_BG)
        } catch (e: Exception) {
            val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            try {
                startActivityForResult(getContentIntent, REQUEST_CODE_PICK_CALL_SCREEN_BG)
            } catch (e2: Exception) {
                toast("No photo picker available")
            }
        }
    }

    private fun startPickCallerBgIntent() {
        hideKeyboard()
        val openDocIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
        }
        try {
            startActivityForResult(openDocIntent, REQUEST_CODE_PICK_CALLER_BG)
        } catch (e: Exception) {
            val getContentIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
                addCategory(Intent.CATEGORY_OPENABLE)
                type = "image/*"
            }
            try {
                startActivityForResult(getContentIntent, REQUEST_CODE_PICK_CALLER_BG)
            } catch (e2: Exception) {
                toast("No photo picker available")
            }
        }
    }

    private fun copySourceUriToTempPhotoFile(sourceUri: Uri): Uri? {
        return try {
            try {
                contentResolver.takePersistableUriPermission(sourceUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
            } catch (_: Exception) {}

            val tempFile = File(cacheDir, "photos/picked_source_temp.jpeg")
            if (tempFile.parentFile?.exists() != true) {
                tempFile.parentFile?.mkdirs()
            }
            contentResolver.openInputStream(sourceUri)?.use { input ->
                tempFile.outputStream().use { output ->
                    input.copyTo(output)
                }
            }
            getCachePhotoUri(tempFile)
        } catch (e: Exception) {
            null
        }
    }

    private fun removeCallScreenBg() {
        if (contactId != -1L) {
            saveCallScreenBgToInternalStorage(contactId, null)
            toast("Call screen background removed")
        }
    }

    private fun saveCallScreenBgToInternalStorage(contactId: Long, sourceUri: Uri?) {
        ensureBackgroundThread {
            val bgDir = File(filesDir, "call_backgrounds")
            if (!bgDir.exists()) {
                bgDir.mkdirs()
            }
            val bgFile = File(bgDir, "call_bg_$contactId.jpg")

            if (sourceUri == null) {
                if (bgFile.exists()) {
                    bgFile.delete()
                }
                config.setContactCustomBackground(contactId, null)
            } else {
                try {
                    try {
                        contentResolver.takePersistableUriPermission(sourceUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    } catch (_: Exception) {}

                    contentResolver.openInputStream(sourceUri)?.use { input ->
                        bgFile.outputStream().use { output ->
                            input.copyTo(output)
                        }
                    }
                    val savedUriStr = Uri.fromFile(bgFile).toString()
                    config.setContactCustomBackground(contactId, savedUriStr)
                } catch (e: Exception) {
                    config.setContactCustomBackground(contactId, sourceUri.toString())
                }
            }
            runOnUiThread {
                updateCallScreenBgSubtitle()
            }
        }
    }

    companion object {
        // Load and save must agree on which raw contact is "first" (the one edits are written to).
        private const val RAW_CONTACTS_ORDER = "${ContactsContract.RawContacts._ID} ASC"
        const val EXTRA_CONTACT_ID = "contact_id"
        const val EXTRA_RAW_ID = "raw_id"
        const val EXTRA_LOOKUP_KEY = "lookup_key"
        const val EXTRA_PHONE_NUMBER = "extra_phone_number"
        const val EXTRA_AUTO_EDIT = "extra_auto_edit"
        const val EXTRA_IS_NEW_CONTACT = "extra_is_new_contact"
        const val EXTRA_PREFILL_NAME = "extra_prefill_name"
        const val EXTRA_PREFILL_PHONE = "extra_prefill_phone"
        private const val REQUEST_CODE_PICK_RINGTONE = 1001
        private const val REQUEST_CODE_PICK_PHOTO = 1002
        private const val REQUEST_CODE_PICK_CALLER_BG = 1003
        private const val REQUEST_CODE_TAKE_PHOTO = 1004
        private const val REQUEST_CODE_CROP_PHOTO = 1005
        private const val REQUEST_CODE_PICK_CALL_SCREEN_BG = 1006
    }
}

// Material 3 dialogs round their corners by 28dp; used when the dialog's own shape can't be read.
private const val DIALOG_CORNER_RADIUS_DP = 28f
