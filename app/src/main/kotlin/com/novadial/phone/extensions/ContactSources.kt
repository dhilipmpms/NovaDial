package com.novadial.phone.extensions

import android.accounts.AccountManager
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract.RawContacts
import org.fossify.commons.extensions.getIntValue
import org.fossify.commons.extensions.getStringValueOrNull
import org.fossify.commons.extensions.queryCursor
import org.fossify.commons.helpers.SMT_PRIVATE
import org.fossify.commons.models.contacts.Contact
import org.fossify.commons.models.contacts.ContactSource

/**
 * Returns the number of contacts per [ContactSource.getFullIdentifier]. [Contact.source] contains only the account
 * name, which can be shared by multiple accounts, so the account types have to be looked up.
 */
fun Context.getContactCountsBySource(contacts: List<Contact>): Map<String, Int> {
    val identifiers = HashMap<Int, String>()
    val projection = arrayOf(RawContacts._ID, RawContacts.ACCOUNT_NAME, RawContacts.ACCOUNT_TYPE)
    queryCursor(RawContacts.CONTENT_URI, projection) { cursor ->
        val name = cursor.getStringValueOrNull(RawContacts.ACCOUNT_NAME).orEmpty()
        val type = cursor.getStringValueOrNull(RawContacts.ACCOUNT_TYPE).orEmpty()
        identifiers[cursor.getIntValue(RawContacts._ID)] = ContactSource(name, type, name).getFullIdentifier()
    }

    return contacts
        .groupingBy { if (it.isPrivate()) SMT_PRIVATE else identifiers[it.id].orEmpty() }
        .eachCount()
}

/**
 * Returns the user visible names of the account types used by [contactSources], for example "Google" for "com.google".
 * Some apps use the same name for their account type, the app name is added in that case.
 */
fun Context.getAccountTypeLabels(contactSources: List<ContactSource>): Map<String, String> {
    val types = contactSources.map { it.type }.toSet()
    val authenticators = AccountManager.get(this).authenticatorTypes.filter { it.type in types }
    val appNames = authenticators.associate { it.type to getAppName(it.packageName) }
    val labels = authenticators.associate {
        val label = packageManager.getText(it.packageName, it.labelId, null)?.toString()
        it.type to (label?.ifBlank { null } ?: appNames[it.type] ?: it.type)
    }

    val labelCounts = labels.values.groupingBy { it }.eachCount()
    return labels.mapValues { (type, label) ->
        if (labelCounts.getValue(label) > 1) "$label (${appNames[type] ?: type})" else label
    }
}

private fun Context.getAppName(packageName: String): String? {
    return try {
        packageManager.getApplicationLabel(packageManager.getApplicationInfo(packageName, 0)).toString()
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }
}
