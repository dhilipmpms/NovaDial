package com.novadial.phone.dialogs

import androidx.appcompat.app.AlertDialog
import org.fossify.commons.extensions.*
import org.fossify.commons.helpers.ContactsHelper
import org.fossify.commons.helpers.MyContactsContentProvider
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.ContactSource
import com.novadial.phone.R
import com.novadial.phone.activities.SimpleActivity
import com.novadial.phone.adapters.FilterContactSourcesAdapter
import com.novadial.phone.databinding.DialogFilterContactSourcesBinding
import com.novadial.phone.extensions.config
import com.novadial.phone.extensions.getAccountTypeLabels
import com.novadial.phone.extensions.getContactCountsBySource

class FilterContactSourcesDialog(val activity: SimpleActivity, private val callback: () -> Unit) {
    private val binding by activity.viewBinding(DialogFilterContactSourcesBinding::inflate)

    private var dialog: AlertDialog? = null
    private var contactSources = ArrayList<ContactSource>()
    private var contactCounts = emptyMap<String, Int>()
    private var isContactSourcesReady = false
    private var isContactsReady = false

    init {
        val contactHelper = ContactsHelper(activity)
        contactHelper.getContactSources { contactSources ->
            contactSources.mapTo(this@FilterContactSourcesDialog.contactSources) { it.copy() }
            isContactSourcesReady = true
            processDataIfReady()
        }

        contactHelper.getContacts(getAll = true, showOnlyContactsWithNumbers = true) {
            val allContacts = ArrayList<Contact>()
            it.mapTo(allContacts) { contact -> contact.copy() }
            val privateCursor = activity.getMyContactsCursor(favoritesOnly = false, withPhoneNumbersOnly = true)
            val privateContacts = MyContactsContentProvider.getContacts(activity, privateCursor)
            allContacts.addAll(privateContacts)
            contactCounts = activity.getContactCountsBySource(allContacts)
            isContactsReady = true
            processDataIfReady()
        }
    }

    // called from different background threads
    @Synchronized
    private fun processDataIfReady() {
        if (!isContactSourcesReady) {
            return
        }

        val contactSourcesWithCount = ArrayList<ContactSource>()
        for (contactSource in contactSources) {
            val count = if (isContactsReady) {
                contactCounts[contactSource.getFullIdentifier()] ?: 0
            } else {
                -1
            }
            contactSourcesWithCount.add(contactSource.copy(count = count))
        }

        contactSources.clear()
        contactSources.addAll(contactSourcesWithCount)

        val ignoredSources = activity.config.ignoredContactSources
        val selectedIdentifiers = contactSourcesWithCount.map { it.getFullIdentifier() }.toSet() - ignoredSources
        val accountTypeLabels = activity.getAccountTypeLabels(contactSourcesWithCount)
        activity.runOnUiThread {
            binding.filterContactSourcesList.adapter =
                FilterContactSourcesAdapter(activity, contactSourcesWithCount, selectedIdentifiers, accountTypeLabels)

            if (dialog == null) {
                activity.getAlertDialogBuilder()
                    .setPositiveButton(R.string.ok) { _, _ -> confirmContactSources() }
                    .setNegativeButton(R.string.cancel, null)
                    .apply {
                        activity.setupDialogStuff(binding.root, this) { alertDialog ->
                            dialog = alertDialog
                        }
                    }
            }
        }
    }

    private fun confirmContactSources() {
        val selectedContactSources = (binding.filterContactSourcesList.adapter as FilterContactSourcesAdapter).getSelectedContactSources()
        val ignoredContactSources = contactSources.filter { !selectedContactSources.contains(it) }
            .map { it.getFullIdentifier() }
            .toHashSet()

        if (activity.config.ignoredContactSources != ignoredContactSources) {
            activity.config.ignoredContactSources = ignoredContactSources
            callback()
        }
        dialog?.dismiss()
    }
}
